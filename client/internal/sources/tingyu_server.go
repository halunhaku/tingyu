package sources

// Tingyu Server source: a desktop client attached to a remote tingyu-server
// (the router / Tailscale deployment). The server owns the library; this
// adapter mirrors its tracks into local SQLite, downloads artwork into the
// local content-addressed cover cache with the Bearer token, and plays audio
// by handing libmpv the server's Range-capable /stream URL plus the token as
// an Authorization header (Go never proxies the audio bytes).
//
// Contract: docs/server-api.md. Every library path is synthesised as
// `tingyu://<PathEscape(remoteTrackID)>`, so IsRemotePath always recognizes
// it and a router-local filesystem path can never be mistaken for a local
// file by the desktop client.

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/halunhaku/tingyu/client/internal/images"
	"github.com/halunhaku/tingyu/client/internal/library"
)

const (
	// TingyuServerURIScheme prefixes every library path owned by this source.
	TingyuServerURIScheme = "tingyu://"

	tingyuServerPageSize     = 500
	tingyuServerMaxPageSize  = 500
	tingyuServerCoverWorkers = 4
	tingyuServerMaxBody      = 32 << 20
	tingyuServerMaxCover     = 24 << 20
)

const (
	tingyuServerBlankURLMessage     = "请填写听屿服务端地址"
	tingyuServerInvalidURLMessage   = "听屿服务端地址无效：需要 http(s):// 开头的完整地址"
	tingyuServerBasePathMessage     = "听屿服务端地址只能是服务根地址，不能包含路径、查询参数或片段"
	tingyuServerUserInfoMessage     = "听屿服务端地址不能包含用户名或密码"
	tingyuServerHTTPSRequiredMsg    = "公网地址必须使用 https://；明文 http:// 仅允许局域网或 Tailscale 地址"
	tingyuServerBlankTokenMessage   = "请填写听屿服务端访问令牌"
	tingyuServerUnauthorizedMessage = "听屿服务端访问令牌无效或已过期，请更新令牌后重试"
	tingyuServerUnreachableMessage  = "无法连接听屿服务端"
)

// TingyuServerInfo is what GET /api/v1/info reports after auth succeeds.
type TingyuServerInfo struct {
	Version    string
	Tracks     int64
	Albums     int64
	Artists    int64
	Playlists  int64
	Sources    int64
	ActiveJobs int
}

// TingyuServerScanJob is the job stub returned by POST /api/v1/scan.
type TingyuServerScanJob struct {
	ID     string
	Type   string
	Status string
}

// TingyuServerOptions configure a Tingyu Server adapter.
type TingyuServerOptions struct {
	SourceID string
	BaseURL  string
	Token    string
	HTTP     *http.Client
	// Covers receives downloaded artwork under its content-addressed name so
	// the desktop UI and media sessions can read local cover files.
	Covers *images.Store
	Logf   func(string, ...any)
}

// TingyuServer is one configured tingyu_server source.
type TingyuServer struct {
	sourceID string
	baseURL  string
	token    string
	http     *http.Client
	covers   *images.Store
	logf     func(string, ...any)
}

// NewTingyuServer validates the base URL and builds the adapter.
func NewTingyuServer(options TingyuServerOptions) (*TingyuServer, error) {
	base, err := NormalizeTingyuServerURL(options.BaseURL)
	if err != nil {
		return nil, err
	}
	token := strings.TrimSpace(options.Token)
	if token == "" {
		return nil, newError(KindAuth, "%s", tingyuServerBlankTokenMessage)
	}
	client := options.HTTP
	if client == nil {
		client = newHTTPClient(webdavTimeout)
	}
	return &TingyuServer{
		sourceID: options.SourceID,
		baseURL:  base,
		token:    token,
		http:     client,
		covers:   options.Covers,
		logf:     options.Logf,
	}, nil
}

// Kind is sources.KindTingyuServer.
func (t *TingyuServer) Kind() string { return KindTingyuServer }

// SourceID is the music_sources row.
func (t *TingyuServer) SourceID() string { return t.sourceID }

// BaseURL is the normalized server root.
func (t *TingyuServer) BaseURL() string { return t.baseURL }

// NormalizeTingyuServerURL trims and validates a server base URL. Only the
// server root is accepted (no non-empty path, userinfo, query or fragment).
// Cleartext http:// is limited to LAN, Tailscale, loopback and LAN-style
// hostnames; public hosts must use https://.
func NormalizeTingyuServerURL(raw string) (string, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", newError(KindOther, "%s", tingyuServerBlankURLMessage)
	}
	parsed, err := url.Parse(trimmed)
	if err != nil || parsed.Host == "" || (parsed.Scheme != "http" && parsed.Scheme != "https") {
		return "", newError(KindOther, "%s", tingyuServerInvalidURLMessage)
	}
	if parsed.User != nil {
		return "", newError(KindOther, "%s", tingyuServerUserInfoMessage)
	}
	if parsed.RawQuery != "" || parsed.Fragment != "" || (parsed.Path != "" && parsed.Path != "/") {
		return "", newError(KindOther, "%s", tingyuServerBasePathMessage)
	}
	host := parsed.Hostname()
	if host == "" {
		return "", newError(KindOther, "%s", tingyuServerInvalidURLMessage)
	}
	if parsed.Scheme == "http" && !IsAllowedTingyuCleartextHost(host) {
		return "", newError(KindOther, "%s", tingyuServerHTTPSRequiredMsg)
	}
	parsed.Path = ""
	parsed.RawPath = ""
	parsed.RawQuery = ""
	parsed.Fragment = ""
	parsed.User = nil
	parsed.Host = strings.ToLower(parsed.Host)
	return strings.TrimRight(parsed.String(), "/"), nil
}

// IsAllowedTingyuCleartextHost reports whether cleartext http:// is allowed
// for host: RFC1918, Tailscale 100.64.0.0/10, loopback (127/8, localhost,
// ::1), single-label LAN names and .local/.lan/.ts.net names.
func IsAllowedTingyuCleartextHost(rawHost string) bool {
	host := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(rawHost), "."))
	if host == "" {
		return false
	}
	if host == "localhost" || host == "::1" || host == "ts.net" {
		return true
	}
	if ip := net.ParseIP(host); ip != nil {
		if v4 := ip.To4(); v4 != nil {
			a, b := int(v4[0]), int(v4[1])
			switch {
			case a == 10 || a == 127:
				return true
			case a == 172 && b >= 16 && b <= 31:
				return true
			case a == 192 && b == 168:
				return true
			case a == 100 && b >= 64 && b <= 127:
				return true
			}
			return false
		}
		return ip.IsLoopback()
	}
	if strings.HasSuffix(host, ".ts.net") || strings.HasSuffix(host, ".local") || strings.HasSuffix(host, ".lan") {
		return true
	}
	// Single-label hostnames are LAN/mDNS/router names.
	if !strings.Contains(host, ".") && !strings.Contains(host, ":") {
		return true
	}
	return false
}

// TingyuTrackPath builds the library file_path_or_url for a remote track ID.
func TingyuTrackPath(remoteID string) string {
	return TingyuServerURIScheme + url.PathEscape(strings.TrimSpace(remoteID))
}

// ParseTingyuTrackPath extracts the remote track ID from a library path.
func ParseTingyuTrackPath(filePathOrURL string) (string, error) {
	if !strings.HasPrefix(filePathOrURL, TingyuServerURIScheme) {
		return "", newError(KindParse, "无效的听屿服务端曲目地址")
	}
	escaped := strings.TrimPrefix(filePathOrURL, TingyuServerURIScheme)
	if escaped == "" {
		return "", newError(KindParse, "无效的听屿服务端曲目地址")
	}
	id, err := url.PathUnescape(escaped)
	if err != nil || strings.TrimSpace(id) == "" {
		return "", newError(KindParse, "无效的听屿服务端曲目地址")
	}
	return id, nil
}

// TestConnection validates the server URL and token with GET /api/v1/info.
func (t *TingyuServer) TestConnection(ctx context.Context) (TingyuServerInfo, error) {
	data, err := t.doJSON(ctx, http.MethodGet, "/api/v1/info", nil, nil)
	if err != nil {
		return TingyuServerInfo{}, err
	}
	var payload struct {
		Version string `json:"version"`
		Counts  struct {
			Tracks    int64 `json:"tracks"`
			Albums    int64 `json:"albums"`
			Artists   int64 `json:"artists"`
			Playlists int64 `json:"playlists"`
			Sources   int64 `json:"sources"`
		} `json:"counts"`
		ActiveJobs int `json:"active_jobs"`
	}
	if err := json.Unmarshal(data, &payload); err != nil {
		return TingyuServerInfo{}, newError(KindParse, "听屿服务端返回了无法解析的数据")
	}
	return TingyuServerInfo{
		Version:    payload.Version,
		Tracks:     payload.Counts.Tracks,
		Albums:     payload.Counts.Albums,
		Artists:    payload.Counts.Artists,
		Playlists:  payload.Counts.Playlists,
		Sources:    payload.Counts.Sources,
		ActiveJobs: payload.ActiveJobs,
	}, nil
}

type tingyuServerTrack struct {
	ID           string  `json:"id"`
	SourceID     string  `json:"source_id"`
	Title        string  `json:"title"`
	Artist       string  `json:"artist"`
	Album        string  `json:"album"`
	DurationMs   int64   `json:"duration_ms"`
	TrackNumber  int     `json:"track_number"`
	DiscNumber   int     `json:"disc_number"`
	Year         int     `json:"year"`
	Genre        string  `json:"genre"`
	Bitrate      int     `json:"bitrate"`
	SampleRate   int     `json:"sample_rate"`
	FileFormat   string  `json:"file_format"`
	FilePath     string  `json:"file_path"`
	FileSize     int64   `json:"file_size"`
	LastModified *string `json:"last_modified"`
	CoverArtPath string  `json:"cover_art_path"`
	CoverArtURL  string  `json:"cover_art_url"`
	IsFavorite   bool    `json:"is_favorite"`
}

type tingyuServerTrackPage struct {
	Items  []tingyuServerTrack `json:"items"`
	Total  int                 `json:"total"`
	Limit  int                 `json:"limit"`
	Offset int                 `json:"offset"`
}

func (t *TingyuServer) fetchTrackPage(ctx context.Context, limit, offset int) (tingyuServerTrackPage, error) {
	if limit <= 0 || limit > tingyuServerMaxPageSize {
		limit = tingyuServerPageSize
	}
	query := url.Values{}
	query.Set("limit", fmt.Sprintf("%d", limit))
	query.Set("offset", fmt.Sprintf("%d", offset))
	data, err := t.doJSON(ctx, http.MethodGet, "/api/v1/tracks", query, nil)
	if err != nil {
		return tingyuServerTrackPage{}, err
	}
	var page tingyuServerTrackPage
	if err := json.Unmarshal(data, &page); err != nil {
		return tingyuServerTrackPage{}, newError(KindParse, "听屿服务端返回了无法解析的曲库分页")
	}
	return page, nil
}

// Scan pages through GET /api/v1/tracks until total is reached. Any mid-scan
// failure or early empty page marks the result Truncated so the merge keeps
// unscanned local tracks instead of treating a partial listing as deletion.
func (t *TingyuServer) Scan(ctx context.Context, progress Progress) (ScanResult, error) {
	result := ScanResult{Tracks: make([]library.ScannedTrack, 0, 64)}
	raw := make([]tingyuServerTrack, 0, 64)
	offset := 0
	total := 0
	for {
		if ctx.Err() != nil {
			result.Cancelled = true
			break
		}
		page, err := t.fetchTrackPage(ctx, tingyuServerPageSize, offset)
		if err != nil {
			if ctx.Err() != nil {
				result.Cancelled = true
				break
			}
			if IsAuth(err) || offset == 0 {
				return result, err
			}
			result.Truncated = true
			result.TruncationReason = "曲库分页不完整：" + err.Error()
			break
		}
		if offset == 0 {
			total = page.Total
		}
		if len(page.Items) == 0 {
			if offset < total {
				result.Truncated = true
				result.TruncationReason = fmt.Sprintf("服务端分页提前结束（已获取 %d / %d）", offset, total)
			}
			break
		}
		raw = append(raw, page.Items...)
		offset += len(page.Items)
		if progress != nil {
			last := page.Items[len(page.Items)-1]
			progress(len(raw), last.Title)
		}
		if offset >= total {
			break
		}
		if len(page.Items) < tingyuServerPageSize {
			result.Truncated = true
			result.TruncationReason = fmt.Sprintf("服务端分页不完整（已获取 %d / %d）", offset, total)
			break
		}
	}
	if total > 0 && offset < total && !result.Truncated && !result.Cancelled {
		result.Truncated = true
		result.TruncationReason = fmt.Sprintf("服务端分页不完整（已获取 %d / %d）", offset, total)
	}

	items := make([]tingyuServerTrack, 0, len(raw))
	tracks := make([]library.ScannedTrack, 0, len(raw))
	for _, item := range raw {
		item.ID = strings.TrimSpace(item.ID)
		if item.ID == "" {
			result.Skipped++
			continue
		}
		items = append(items, item)
		tracks = append(tracks, scannedTrackFromServer(item))
	}
	t.downloadCovers(ctx, items, tracks)
	if ctx.Err() != nil {
		result.Cancelled = true
	}
	result.Tracks = tracks
	return result, nil
}

func scannedTrackFromServer(item tingyuServerTrack) library.ScannedTrack {
	track := library.ScannedTrack{
		FilePathOrURL: TingyuTrackPath(item.ID),
		Title:         item.Title,
		Artist:        item.Artist,
		Album:         item.Album,
		Duration:      time.Duration(item.DurationMs) * time.Millisecond,
		TrackNumber:   item.TrackNumber,
		DiscNumber:    item.DiscNumber,
		Year:          item.Year,
		Genre:         item.Genre,
		Bitrate:       item.Bitrate,
		SampleRate:    item.SampleRate,
		FileFormat:    item.FileFormat,
		FileSize:      item.FileSize,
		CoverArtURL:   item.CoverArtURL,
		IsFavorite:    item.IsFavorite,
	}
	if item.LastModified != nil {
		if parsed, err := time.Parse(time.RFC3339Nano, strings.TrimSpace(*item.LastModified)); err == nil {
			track.LastModified = parsed
		}
	}
	return track
}

// downloadCovers fetches artwork for tracks that have one on the server using
// a small worker pool. A single failed cover is logged and never blocks the
// scan; tracks keep whichever cover path was successfully written.
func (t *TingyuServer) downloadCovers(ctx context.Context, items []tingyuServerTrack, tracks []library.ScannedTrack) {
	if t.covers == nil || strings.TrimSpace(t.covers.Dir) == "" || len(items) == 0 {
		return
	}
	count := 0
	jobs := make(chan int, len(items))
	for i, item := range items {
		if strings.TrimSpace(item.CoverArtPath) == "" && strings.TrimSpace(item.CoverArtURL) == "" {
			continue
		}
		jobs <- i
		count++
	}
	close(jobs)
	if count == 0 {
		return
	}
	workers := tingyuServerCoverWorkers
	if workers > count {
		workers = count
	}
	var wg sync.WaitGroup
	for w := 0; w < workers; w++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for i := range jobs {
				if ctx.Err() != nil {
					return
				}
				name, err := t.fetchCover(ctx, items[i].ID)
				if err != nil {
					if t.logf != nil {
						t.logf("sources: tingyu_server: cover %s failed: %v", items[i].ID, err)
					}
					continue
				}
				if name != "" {
					tracks[i].CoverArtPath = name
				}
			}
		}()
	}
	wg.Wait()
}

func (t *TingyuServer) fetchCover(ctx context.Context, remoteID string) (string, error) {
	target := t.endpoint("/api/v1/tracks/" + url.PathEscape(remoteID) + "/cover")
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return "", wrapError(KindOther, err, "构建封面请求失败")
	}
	req.Header.Set("Authorization", "Bearer "+t.token)
	resp, err := t.http.Do(req)
	if err != nil {
		if ctx.Err() != nil {
			return "", ctx.Err()
		}
		return "", wrapError(KindNetwork, err, tingyuServerUnreachableMessage)
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusNotFound {
		return "", nil
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 64<<10))
		return "", tingyuServerStatusError(resp.StatusCode, body)
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, tingyuServerMaxCover+1))
	if err != nil {
		if ctx.Err() != nil {
			return "", ctx.Err()
		}
		return "", wrapError(KindNetwork, err, "读取封面失败")
	}
	if len(data) > tingyuServerMaxCover {
		return "", newError(KindParse, "封面文件过大")
	}
	if len(data) == 0 {
		return "", nil
	}
	name, _, err := t.covers.Save(data)
	if err != nil {
		return "", wrapError(KindOther, err, "保存封面缓存失败")
	}
	return name, nil
}

// Open returns the server's /stream URL plus the Bearer header mpv sends with
// every Range request. No bytes pass through Go.
func (t *TingyuServer) Open(ctx context.Context, filePathOrURL string) (Playable, error) {
	remoteID, err := ParseTingyuTrackPath(filePathOrURL)
	if err != nil {
		return Playable{}, err
	}
	if strings.TrimSpace(t.token) == "" {
		return Playable{}, newError(KindAuth, "%s", tingyuServerBlankTokenMessage)
	}
	return Playable{
		URI:     t.endpoint("/api/v1/tracks/" + url.PathEscape(remoteID) + "/stream"),
		Headers: map[string]string{"Authorization": "Bearer " + t.token},
	}, nil
}

// FetchLyrics reads the track's lyrics from the server (GET /tracks/{id}/lyrics).
func (t *TingyuServer) FetchLyrics(ctx context.Context, remoteID string) (string, error) {
	remoteID = strings.TrimSpace(remoteID)
	if remoteID == "" {
		return "", newError(KindOther, "曲目缺少远程 ID")
	}
	data, err := t.doJSON(ctx, http.MethodGet, "/api/v1/tracks/"+url.PathEscape(remoteID)+"/lyrics", nil, nil)
	if err != nil {
		return "", err
	}
	var payload struct {
		Lyrics string `json:"lyrics"`
	}
	if err := json.Unmarshal(data, &payload); err != nil {
		return "", newError(KindParse, "听屿服务端返回了无法解析的歌词数据")
	}
	return payload.Lyrics, nil
}

// SaveLyrics writes lyrics back to the server (PUT /tracks/{id}/lyrics) with
// optimistic concurrency through previous_lyrics.
func (t *TingyuServer) SaveLyrics(ctx context.Context, remoteID, lyrics, previous string) (bool, error) {
	remoteID = strings.TrimSpace(remoteID)
	if remoteID == "" {
		return false, newError(KindOther, "曲目缺少远程 ID")
	}
	body := map[string]any{"lyrics": lyrics, "previous_lyrics": previous}
	data, err := t.doJSON(ctx, http.MethodPut, "/api/v1/tracks/"+url.PathEscape(remoteID)+"/lyrics", nil, body)
	if err != nil {
		return false, err
	}
	var payload struct {
		Changed bool `json:"changed"`
	}
	if err := json.Unmarshal(data, &payload); err != nil {
		return false, newError(KindParse, "听屿服务端返回了无法解析的保存结果")
	}
	return payload.Changed, nil
}

// SetFavorite writes the favourite flag on the server (POST/DELETE /favorites/{id}).
func (t *TingyuServer) SetFavorite(ctx context.Context, remoteID string, favorite bool) error {
	remoteID = strings.TrimSpace(remoteID)
	if remoteID == "" {
		return newError(KindOther, "曲目缺少远程 ID")
	}
	method := http.MethodDelete
	if favorite {
		method = http.MethodPost
	}
	_, err := t.doJSON(ctx, method, "/api/v1/favorites/"+url.PathEscape(remoteID), nil, nil)
	return err
}

// ReportPlayed records a play on the server (POST /tracks/{id}/played).
func (t *TingyuServer) ReportPlayed(ctx context.Context, remoteID string, durationMs int64) error {
	remoteID = strings.TrimSpace(remoteID)
	if remoteID == "" {
		return newError(KindOther, "曲目缺少远程 ID")
	}
	body := map[string]any{}
	if durationMs > 0 {
		body["duration_ms"] = durationMs
	}
	_, err := t.doJSON(ctx, http.MethodPost, "/api/v1/tracks/"+url.PathEscape(remoteID)+"/played", nil, body)
	return err
}

// TriggerScan starts a server-side scan job (POST /api/v1/scan).
func (t *TingyuServer) TriggerScan(ctx context.Context) (TingyuServerScanJob, error) {
	data, err := t.doJSON(ctx, http.MethodPost, "/api/v1/scan", nil, map[string]any{})
	if err != nil {
		return TingyuServerScanJob{}, err
	}
	var payload struct {
		Job struct {
			ID     string `json:"id"`
			Type   string `json:"type"`
			Status string `json:"status"`
		} `json:"job"`
	}
	if err := json.Unmarshal(data, &payload); err != nil {
		return TingyuServerScanJob{}, newError(KindParse, "听屿服务端返回了无法解析的任务数据")
	}
	return TingyuServerScanJob{ID: payload.Job.ID, Type: payload.Job.Type, Status: payload.Job.Status}, nil
}

func (t *TingyuServer) endpoint(path string) string {
	return t.baseURL + path
}

func (t *TingyuServer) doJSON(ctx context.Context, method, path string, query url.Values, body any) ([]byte, error) {
	target := t.endpoint(path)
	if len(query) > 0 {
		target += "?" + query.Encode()
	}
	var reader io.Reader
	if body != nil {
		encoded, err := json.Marshal(body)
		if err != nil {
			return nil, wrapError(KindOther, err, "编码请求失败")
		}
		reader = bytes.NewReader(encoded)
	}
	req, err := http.NewRequestWithContext(ctx, method, target, reader)
	if err != nil {
		return nil, wrapError(KindOther, err, "构建请求失败")
	}
	req.Header.Set("Authorization", "Bearer "+t.token)
	req.Header.Set("Accept", "application/json")
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := t.http.Do(req)
	if err != nil {
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		return nil, wrapError(KindNetwork, err, tingyuServerUnreachableMessage)
	}
	defer resp.Body.Close()
	data, err := io.ReadAll(io.LimitReader(resp.Body, tingyuServerMaxBody+1))
	if err != nil {
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		return nil, wrapError(KindNetwork, err, "读取听屿服务端响应失败")
	}
	if len(data) > tingyuServerMaxBody {
		return nil, newError(KindParse, "听屿服务端响应过大")
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, tingyuServerStatusError(resp.StatusCode, data)
	}
	return data, nil
}

func tingyuServerStatusError(status int, body []byte) error {
	var envelope struct {
		Error struct {
			Code    string `json:"code"`
			Message string `json:"message"`
		} `json:"error"`
	}
	_ = json.Unmarshal(body, &envelope)
	code := strings.TrimSpace(envelope.Error.Code)
	message := strings.TrimSpace(envelope.Error.Message)
	kind := KindOther
	switch {
	case status == http.StatusUnauthorized || code == "unauthorized":
		kind = KindAuth
		if message == "" {
			message = tingyuServerUnauthorizedMessage
		}
	case status == http.StatusTooManyRequests || code == "source_rate_limited":
		kind = KindRateLimited
	case status == http.StatusNotFound || strings.HasSuffix(code, "_not_found") || code == "not_found" || code == "track_file_missing":
		kind = KindNotFound
	}
	if message == "" {
		switch status {
		case http.StatusUnauthorized:
			message = tingyuServerUnauthorizedMessage
		case http.StatusForbidden:
			message = "听屿服务端拒绝写入（HTTP 403）"
		case http.StatusNotFound:
			message = "听屿服务端找不到请求的资源（HTTP 404）"
		case http.StatusConflict:
			message = "听屿服务端状态冲突（HTTP 409）"
		case http.StatusUnprocessableEntity:
			message = "听屿服务端上游来源认证失败（HTTP 422）"
		case http.StatusTooManyRequests:
			message = "听屿服务端请求过于频繁（HTTP 429），请稍候再试"
		default:
			message = fmt.Sprintf("听屿服务端返回错误（HTTP %d）", status)
		}
	}
	return &Error{Kind: kind, Message: message}
}
