package server

import (
	"context"
	"encoding/json"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/metadata"
)

const maxLyricsBytes = 2 << 20

func (s *Server) handleGetLyrics(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	track, found, err := lib.Track(r.Context(), id)
	if err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"track_id": id,
		"lyrics":   track.Lyrics,
	})
}

func (s *Server) handlePutLyrics(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	track, found, err := lib.Track(r.Context(), id)
	if err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	const maxBody = 16 << 20
	data, err := readBody(r, maxBody)
	if err != nil {
		if err == errBodyTooLarge {
			writeError(w, r, http.StatusRequestEntityTooLarge, errPayloadTooLarge, "歌词文本超过 2 MiB 上限")
			return
		}
		writeError(w, r, http.StatusBadRequest, errInvalidRequest, "读取请求体失败")
		return
	}
	var body struct {
		Lyrics         string  `json:"lyrics"`
		PreviousLyrics *string `json:"previous_lyrics"`
	}
	if err := json.Unmarshal(data, &body); err != nil {
		writeError(w, r, http.StatusBadRequest, errInvalidRequest, "请求体不是有效的 JSON")
		return
	}
	if len(body.Lyrics) > maxLyricsBytes {
		writeError(w, r, http.StatusRequestEntityTooLarge, errPayloadTooLarge, "歌词文本超过 2 MiB 上限")
		return
	}
	if strings.TrimSpace(body.Lyrics) == "" || strings.ContainsRune(body.Lyrics, 0) {
		writeError(w, r, http.StatusBadRequest, errValidation, "歌词不能为空或包含无效字符")
		return
	}
	previous := track.Lyrics
	if body.PreviousLyrics != nil {
		if track.Lyrics != *body.PreviousLyrics {
			writeError(w, r, http.StatusConflict, errLyricsConflict, "歌词已被修改，请重新打开后重试")
			return
		}
		previous = *body.PreviousLyrics
	}
	changed, err := lib.ReplaceLyrics(r.Context(), id, body.Lyrics, previous)
	if err != nil {
		if strings.Contains(err.Error(), "只读") {
			writeError(w, r, http.StatusForbidden, errReadOnly, "只读模式不能保存歌词")
			return
		}
		writeError(w, r, http.StatusConflict, errLyricsConflict, err.Error())
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"track_id": id,
		"changed":  changed,
	})
}

type lyricMatchResponse struct {
	TrackID  string  `json:"track_id"`
	Changed  bool    `json:"changed"`
	Provider *string `json:"provider"`
	Lyrics   string  `json:"lyrics"`
	Message  string  `json:"message"`
}

func (s *Server) handleMatchLyrics(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	track, found, err := lib.Track(r.Context(), id)
	if err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	if s.browser == nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "歌词浏览器未初始化")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	query := metadata.LyricsQuery{
		Title:    track.Title,
		Artist:   track.Artist,
		Album:    track.Album,
		Duration: track.Duration,
	}
	hits, failed := s.browser.Search(ctx, query)
	var chosen *metadata.LyricCandidate
	var lyricsText string
	for i := range hits {
		hit := hits[i]
		if !acceptedLyricCandidate(query, hit) {
			continue
		}
		text, previewErr := s.browser.Preview(ctx, query, hit)
		if previewErr != nil {
			continue
		}
		if strings.TrimSpace(text) == "" {
			continue
		}
		chosen = &hits[i]
		lyricsText = text
		break
	}
	if chosen == nil {
		message := "未找到匹配歌词"
		if len(failed) > 0 {
			message = "未找到匹配歌词；暂时无法查询：" + sourceLabels(failed)
		}
		writeJSON(w, r, http.StatusOK, lyricMatchResponse{
			TrackID:  id,
			Changed:  false,
			Provider: nil,
			Lyrics:   track.Lyrics,
			Message:  message,
		})
		return
	}
	if lyricsText == track.Lyrics {
		writeJSON(w, r, http.StatusOK, lyricMatchResponse{
			TrackID:  id,
			Changed:  false,
			Provider: nil,
			Lyrics:   track.Lyrics,
			Message:  "歌词与当前内容一致",
		})
		return
	}
	changed, err := lib.ApplyEnrichment(ctx, id, library.EnrichmentFields{Lyrics: lyricsText})
	if err != nil {
		s.logger.Error("match lyrics write", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "保存匹配歌词失败")
		return
	}
	if !changed {
		writeJSON(w, r, http.StatusOK, lyricMatchResponse{
			TrackID:  id,
			Changed:  false,
			Provider: nil,
			Lyrics:   track.Lyrics,
			Message:  "歌词与当前内容一致",
		})
		return
	}
	provider := chosen.Candidate.Provider
	writeJSON(w, r, http.StatusOK, lyricMatchResponse{
		TrackID:  id,
		Changed:  true,
		Provider: &provider,
		Lyrics:   lyricsText,
		Message:  "",
	})
}

func acceptedLyricCandidate(query metadata.LyricsQuery, hit metadata.LyricCandidate) bool {
	if strings.Contains(hit.Note, "歌名或版本不同") || strings.Contains(hit.Note, "歌手不同") {
		return false
	}
	if query.Duration > 0 && hit.Candidate.Duration > 0 {
		delta := query.Duration - hit.Candidate.Duration
		if delta < 0 {
			delta = -delta
		}
		if delta > 5*time.Second {
			return false
		}
	}
	return true
}

func sourceLabels(sources []string) string {
	labels := make([]string, 0, len(sources))
	for _, source := range sources {
		switch source {
		case "qqmusic":
			labels = append(labels, "QQ 音乐")
		case "netease":
			labels = append(labels, "网易云")
		case "kugou":
			labels = append(labels, "酷狗")
		case "lrclib":
			labels = append(labels, "LRCLIB")
		default:
			labels = append(labels, source)
		}
	}
	return strings.Join(labels, "、")
}

type lyricCandidateJSON struct {
	Provider   string `json:"provider"`
	Title      string `json:"title"`
	Artist     string `json:"artist"`
	Album      string `json:"album"`
	CoverURL   string `json:"cover_url"`
	SourceID   string `json:"source_id"`
	DurationMs int64  `json:"duration_ms"`
	Score      int    `json:"score"`
	Note       string `json:"note"`
	Text       string `json:"text"`
}

func (s *Server) handleLyricsSearch(w http.ResponseWriter, r *http.Request) {
	if s.browser == nil {
		writeError(w, r, http.StatusServiceUnavailable, errLibraryUnavailable, "歌词搜索不可用")
		return
	}
	title := strings.TrimSpace(r.URL.Query().Get("title"))
	if title == "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "缺少 title 参数")
		return
	}
	artist := strings.TrimSpace(r.URL.Query().Get("artist"))
	album := strings.TrimSpace(r.URL.Query().Get("album"))
	var durationMsValue int64
	if raw := strings.TrimSpace(r.URL.Query().Get("duration_ms")); raw != "" {
		value, err := strconv.ParseInt(raw, 10, 64)
		if err != nil {
			writeError(w, r, http.StatusBadRequest, errInvalidRequest, "duration_ms 必须是整数")
			return
		}
		if value < 0 {
			writeError(w, r, http.StatusBadRequest, errValidation, "duration_ms 必须是非负整数")
			return
		}
		durationMsValue = value
	}
	includeText, reqErr := parseBoolQuery(r, "include_text")
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	query := metadata.LyricsQuery{
		Title:    title,
		Artist:   artist,
		Album:    album,
		Duration: time.Duration(durationMsValue) * time.Millisecond,
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	hits, failed := s.browser.Search(ctx, query)
	if includeText {
		for i := range hits {
			if strings.TrimSpace(hits[i].Text) != "" {
				continue
			}
			text, err := s.browser.Preview(ctx, query, hits[i])
			if err == nil {
				hits[i].Text = text
			}
		}
	}
	items := make([]lyricCandidateJSON, 0, len(hits))
	for _, hit := range hits {
		candidate := hit.Candidate
		items = append(items, lyricCandidateJSON{
			Provider:   candidate.Provider,
			Title:      candidate.Title,
			Artist:     candidate.Artist,
			Album:      candidate.Album,
			CoverURL:   candidate.CoverURL,
			SourceID:   candidate.SourceID,
			DurationMs: durationMs(candidate.Duration),
			Score:      hit.Score,
			Note:       hit.Note,
			Text:       hit.Text,
		})
	}
	if failed == nil {
		failed = []string{}
	}
	sort.Strings(failed)
	writeJSON(w, r, http.StatusOK, map[string]any{
		"query": map[string]any{
			"title":       title,
			"artist":      artist,
			"album":       album,
			"duration_ms": durationMsValue,
		},
		"items":          items,
		"failed_sources": failed,
		"total":          len(items),
	})
}
