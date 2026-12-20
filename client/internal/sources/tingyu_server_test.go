package sources

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/halunhaku/tingyu/client/internal/images"
	"github.com/halunhaku/tingyu/client/internal/library"
)

func TestTingyuServerURLValidation(t *testing.T) {
	allowed := map[string]string{
		"http://100.84.76.16:8787":         "http://100.84.76.16:8787",
		" http://192.168.1.2:8787/ ":       "http://192.168.1.2:8787",
		"http://10.0.0.5:8787":             "http://10.0.0.5:8787",
		"http://172.16.5.5:8787":           "http://172.16.5.5:8787",
		"http://127.0.0.1:8787":            "http://127.0.0.1:8787",
		"http://localhost:8787":            "http://localhost:8787",
		"http://[::1]:8787":                "http://[::1]:8787",
		"http://istoreos:8787":             "http://istoreos:8787",
		"http://router.local:8787":         "http://router.local:8787",
		"http://box.lan:8787":              "http://box.lan:8787",
		"http://host.tail1234.ts.net:8787": "http://host.tail1234.ts.net:8787",
		"https://example.com":              "https://example.com",
		"HTTPS://Example.COM/":             "https://example.com",
	}
	for raw, want := range allowed {
		got, err := NormalizeTingyuServerURL(raw)
		if err != nil {
			t.Errorf("NormalizeTingyuServerURL(%q) = error %v, want %q", raw, err, want)
			continue
		}
		if got != want {
			t.Errorf("NormalizeTingyuServerURL(%q) = %q, want %q", raw, got, want)
		}
	}
	rejected := []string{
		"",
		"   ",
		"http://example.com:8787",
		"http://8.8.8.8:8787",
		"http://172.32.0.1:8787",
		"http://100.128.0.1:8787",
		"http://192.169.0.1:8787",
		"ftp://100.84.76.16:8787",
		"http://100.84.76.16:8787/api/v1",
		"https://example.com/api/v1",
		"http://user:pass@100.84.76.16:8787",
		"http://100.84.76.16:8787?token=x",
		"http://100.84.76.16:8787#frag",
		"not a url",
	}
	for _, raw := range rejected {
		if got, err := NormalizeTingyuServerURL(raw); err == nil {
			t.Errorf("NormalizeTingyuServerURL(%q) = %q, want rejection", raw, got)
		}
	}
}

func TestTingyuServerTestConnectionPaginationAndCoverCache(t *testing.T) {
	const token = "test-token"
	var coverAuthMissing int
	var mu sync.Mutex
	items := make([]map[string]any, 0, 501)
	for i := 0; i < 501; i++ {
		item := map[string]any{
			"id":           fmt.Sprintf("src-router::/mnt/music/song-%03d.flac", i),
			"source_id":    "src-router",
			"title":        fmt.Sprintf("歌 %03d", i),
			"artist":       "歌手",
			"album":        "专辑",
			"duration_ms":  180000 + i,
			"track_number": 1,
			"file_format":  "flac",
			"file_size":    1000 + i,
			"is_favorite":  i == 1,
		}
		if i == 0 {
			item["cover_art_path"] = "abc.jpg"
		}
		if i == 1 {
			item["cover_art_url"] = "https://example.com/cover.jpg"
		}
		items = append(items, item)
	}
	mux := http.NewServeMux()
	mux.HandleFunc("/api/v1/info", func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer "+token {
			w.WriteHeader(http.StatusUnauthorized)
			_, _ = io.WriteString(w, `{"error":{"code":"unauthorized","message":"bad token"}}`)
			return
		}
		_, _ = io.WriteString(w, `{"version":"0.3.0","counts":{"tracks":501,"albums":1,"artists":1,"playlists":2,"sources":1},"active_jobs":0}`)
	})
	mux.HandleFunc("/api/v1/tracks", func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer "+token {
			w.WriteHeader(http.StatusUnauthorized)
			_, _ = io.WriteString(w, `{"error":{"code":"unauthorized","message":"bad token"}}`)
			return
		}
		offset := 0
		limit := 500
		_, _ = fmt.Sscanf(r.URL.Query().Get("offset"), "%d", &offset)
		_, _ = fmt.Sscanf(r.URL.Query().Get("limit"), "%d", &limit)
		if limit <= 0 || limit > 500 {
			limit = 500
		}
		end := offset + limit
		if offset > len(items) {
			offset = len(items)
		}
		if end > len(items) {
			end = len(items)
		}
		page := map[string]any{
			"items":  items[offset:end],
			"total":  len(items),
			"limit":  limit,
			"offset": offset,
		}
		_ = json.NewEncoder(w).Encode(page)
	})
	mux.HandleFunc("/api/v1/tracks/{id}/cover", func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer "+token {
			mu.Lock()
			coverAuthMissing++
			mu.Unlock()
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		id := r.PathValue("id")
		switch {
		case strings.Contains(id, "song-000"):
			_, _ = io.WriteString(w, "cover-bytes-zero")
		case strings.Contains(id, "song-001"):
			_, _ = io.WriteString(w, "cover-bytes-one")
		default:
			w.WriteHeader(http.StatusNotFound)
			_, _ = io.WriteString(w, `{"error":{"code":"cover_not_found","message":"no cover"}}`)
		}
	})
	server := httptest.NewServer(mux)
	defer server.Close()

	coversDir := t.TempDir()
	store := &images.Store{Dir: coversDir}
	adapter, err := NewTingyuServer(TingyuServerOptions{
		SourceID: "src-router",
		BaseURL:  server.URL,
		Token:    token,
		HTTP:     server.Client(),
		Covers:   store,
	})
	if err != nil {
		t.Fatalf("NewTingyuServer: %v", err)
	}
	info, err := adapter.TestConnection(context.Background())
	if err != nil {
		t.Fatalf("TestConnection: %v", err)
	}
	if info.Version != "0.3.0" || info.Tracks != 501 || info.Playlists != 2 || info.Sources != 1 {
		t.Fatalf("info = %+v", info)
	}

	var progressCalls int
	result, err := adapter.Scan(context.Background(), func(done int, title string) {
		progressCalls++
		if done <= 0 || title == "" {
			t.Errorf("progress = %d %q", done, title)
		}
	})
	if err != nil {
		t.Fatalf("Scan: %v", err)
	}
	if len(result.Tracks) != 501 {
		t.Fatalf("tracks = %d, want 501", len(result.Tracks))
	}
	if !result.Authoritative() {
		t.Fatalf("scan not authoritative: skipped=%d cancelled=%v truncated=%v reason=%q",
			result.Skipped, result.Cancelled, result.Truncated, result.TruncationReason)
	}
	if progressCalls != 2 {
		t.Fatalf("progress calls = %d, want 2 pages", progressCalls)
	}
	first := result.Tracks[0]
	if !strings.HasPrefix(first.FilePathOrURL, TingyuServerURIScheme) {
		t.Fatalf("path = %q", first.FilePathOrURL)
	}
	if !IsRemotePath(first.FilePathOrURL) {
		t.Fatalf("synthetic path not recognised as remote: %q", first.FilePathOrURL)
	}
	remoteID, err := ParseTingyuTrackPath(first.FilePathOrURL)
	if err != nil {
		t.Fatalf("ParseTingyuTrackPath: %v", err)
	}
	if remoteID != "src-router::/mnt/music/song-000.flac" {
		t.Fatalf("remoteID = %q", remoteID)
	}
	if first.Title != "歌 000" || first.Album != "专辑" || first.Duration != 180*time.Second || first.FileFormat != "flac" {
		t.Fatalf("track mapping = %+v", first)
	}
	if result.Tracks[1].IsFavorite != true || result.Tracks[0].IsFavorite != false {
		t.Fatalf("favourites not mapped: %v %v", result.Tracks[0].IsFavorite, result.Tracks[1].IsFavorite)
	}
	if first.CoverArtPath == "" || result.Tracks[1].CoverArtPath == "" {
		t.Fatalf("covers not downloaded: %q %q", first.CoverArtPath, result.Tracks[1].CoverArtPath)
	}
	for _, name := range []string{first.CoverArtPath, result.Tracks[1].CoverArtPath} {
		if _, err := os.Stat(filepath.Join(coversDir, name)); err != nil {
			t.Fatalf("cover file %q missing: %v", name, err)
		}
	}
	if stats := store.Stats(); stats.Saved != 2 {
		t.Fatalf("store stats = %+v, want 2 saved", stats)
	}
	mu.Lock()
	missing := coverAuthMissing
	mu.Unlock()
	if missing != 0 {
		t.Fatalf("cover requests without bearer = %d", missing)
	}
}

func TestTingyuServerScanTruncatesOnMidFailureOrShortPage(t *testing.T) {
	const token = "tok"
	items := make([]map[string]any, 0, 600)
	for i := 0; i < 600; i++ {
		items = append(items, map[string]any{
			"id": fmt.Sprintf("src-1::/music/%d.flac", i), "title": fmt.Sprintf("T%d", i),
		})
	}
	mux := http.NewServeMux()
	mux.HandleFunc("/api/v1/tracks", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Query().Get("offset") == "0" {
			_ = json.NewEncoder(w).Encode(map[string]any{"items": items[:500], "total": 600, "limit": 500, "offset": 0})
			return
		}
		w.WriteHeader(http.StatusInternalServerError)
		_, _ = io.WriteString(w, `{"error":{"code":"internal_error","message":"boom"}}`)
	})
	server := httptest.NewServer(mux)
	defer server.Close()
	adapter, err := NewTingyuServer(TingyuServerOptions{SourceID: "s", BaseURL: server.URL, Token: token, HTTP: server.Client()})
	if err != nil {
		t.Fatal(err)
	}
	result, err := adapter.Scan(context.Background(), nil)
	if err != nil {
		t.Fatalf("mid-scan failure should be truncated result, got err %v", err)
	}
	if !result.Truncated || result.Authoritative() {
		t.Fatalf("result not truncated: %+v", result)
	}
	if len(result.Tracks) != 500 || result.TruncationReason == "" {
		t.Fatalf("partial tracks = %d reason = %q", len(result.Tracks), result.TruncationReason)
	}

	// A short page whose total claims more rows is also non-authoritative.
	short := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_ = json.NewEncoder(w).Encode(map[string]any{
			"items": items[:2], "total": 10, "limit": 500, "offset": 0,
		})
	}))
	defer short.Close()
	second, err := NewTingyuServer(TingyuServerOptions{SourceID: "s", BaseURL: short.URL, Token: token, HTTP: short.Client()})
	if err != nil {
		t.Fatal(err)
	}
	shortResult, err := second.Scan(context.Background(), nil)
	if err != nil {
		t.Fatalf("short page scan: %v", err)
	}
	if !shortResult.Truncated || len(shortResult.Tracks) != 2 || shortResult.Authoritative() {
		t.Fatalf("short-page result = %+v", shortResult)
	}

	// 401 is an auth failure, not a silent empty snapshot.
	unauth := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusUnauthorized)
		_, _ = io.WriteString(w, `{"error":{"code":"unauthorized","message":"无效令牌"}}`)
	}))
	defer unauth.Close()
	third, err := NewTingyuServer(TingyuServerOptions{SourceID: "s", BaseURL: unauth.URL, Token: token, HTTP: unauth.Client()})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := third.Scan(context.Background(), nil); !IsAuth(err) {
		t.Fatalf("401 scan error = %v, want KindAuth", err)
	}
	if _, err := third.TestConnection(context.Background()); !IsAuth(err) {
		t.Fatalf("401 info error = %v, want KindAuth", err)
	}
}

func TestTingyuServerOpenAndManagerResolve(t *testing.T) {
	const token = "secret-token"
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = io.WriteString(w, `{"version":"0.3.0","counts":{"tracks":1,"albums":0,"artists":0,"playlists":0,"sources":0}}`)
	}))
	defer server.Close()

	adapter, err := NewTingyuServer(TingyuServerOptions{SourceID: "src-server", BaseURL: server.URL, Token: token, HTTP: server.Client()})
	if err != nil {
		t.Fatal(err)
	}
	remoteID := "src-router::/mnt/music/周杰伦/晴天.flac"
	path := TingyuTrackPath(remoteID)
	playable, err := adapter.Open(context.Background(), path)
	if err != nil {
		t.Fatalf("Open: %v", err)
	}
	wantURI := server.URL + "/api/v1/tracks/" + url.PathEscape(remoteID) + "/stream"
	if playable.URI != wantURI {
		t.Fatalf("URI = %q, want %q", playable.URI, wantURI)
	}
	if playable.Headers["Authorization"] != "Bearer "+token {
		t.Fatalf("headers = %+v", playable.Headers)
	}

	// Manager wiring: source row with server_url, token in the credential
	// store, Resolve returns the stream URI plus Bearer header.
	lib := newLibraryFixture(t)
	creds := NewCredentials(NewMemoryStore())
	source := library.Source{
		ID: "src-server", Name: "软路由", Kind: KindTingyuServer,
		ServerURL: server.URL, SyncStatus: "未同步",
	}
	seedSource(t, lib, source)
	if err := creds.SetTingyuServerToken(source.ID, token); err != nil {
		t.Fatalf("set token: %v", err)
	}
	stored := storedSource(t, lib, source.ID)
	if stored.ServerURL != server.URL || stored.Kind != KindTingyuServer {
		t.Fatalf("stored source = %+v", stored)
	}
	manager, err := NewManager(lib, creds, ManagerOptions{HTTP: server.Client()})
	if err != nil {
		t.Fatal(err)
	}
	track := library.Track{ID: library.TrackID(source.ID, path), SourceID: source.ID, FilePath: path}
	resolved, err := manager.Resolve(context.Background(), track)
	if err != nil {
		t.Fatalf("Resolve: %v", err)
	}
	if resolved.URI != wantURI || resolved.Headers["Authorization"] != "Bearer "+token {
		t.Fatalf("resolved = %+v", resolved)
	}
	// Deleting the source must drop the token from the credential store.
	if err := creds.DeleteTingyuServerToken(source.ID); err != nil {
		t.Fatal(err)
	}
	if _, found, err := creds.TingyuServerToken(source.ID); err != nil || found {
		t.Fatalf("token still stored after delete: found=%v err=%v", found, err)
	}
}

func TestTingyuServerWriteThroughMethods(t *testing.T) {
	const token = "write-token"
	remoteID := "src-router::/mnt/music/周杰伦/七里香/01 我的地盘.flac"
	type call struct {
		method string
		path   string
		body   string
		auth   string
	}
	var mu sync.Mutex
	calls := []call{}
	record := func(r *http.Request, body []byte) {
		mu.Lock()
		defer mu.Unlock()
		calls = append(calls, call{method: r.Method, path: r.URL.Path, body: string(body), auth: r.Header.Get("Authorization")})
	}
	mux := http.NewServeMux()
	mux.HandleFunc("/api/v1/tracks/{id}/lyrics", func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		record(r, body)
		if r.PathValue("id") != remoteID {
			t.Errorf("path id = %q, want %q", r.PathValue("id"), remoteID)
		}
		if r.Method == http.MethodGet {
			_, _ = io.WriteString(w, `{"track_id":"x","lyrics":"[00:01]歌词"}`)
			return
		}
		var payload struct {
			Lyrics         string `json:"lyrics"`
			PreviousLyrics string `json:"previous_lyrics"`
		}
		if err := json.Unmarshal(body, &payload); err != nil {
			t.Fatalf("lyrics put body: %v", err)
		}
		if payload.Lyrics != "new" || payload.PreviousLyrics != "old" {
			t.Errorf("lyrics payload = %+v", payload)
		}
		_, _ = io.WriteString(w, `{"track_id":"x","changed":true}`)
	})
	favoriteMethods := []string{}
	mux.HandleFunc("/api/v1/favorites/{id}", func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		record(r, body)
		mu.Lock()
		favoriteMethods = append(favoriteMethods, r.Method)
		mu.Unlock()
		if r.PathValue("id") != remoteID {
			t.Errorf("favorite id = %q, want %q", r.PathValue("id"), remoteID)
		}
		_, _ = io.WriteString(w, `{"track_id":"x","is_favorite":true}`)
	})
	mux.HandleFunc("/api/v1/tracks/{id}/played", func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		record(r, body)
		if r.PathValue("id") != remoteID {
			t.Errorf("played id = %q", r.PathValue("id"))
		}
		var payload struct {
			DurationMs int64 `json:"duration_ms"`
		}
		_ = json.Unmarshal(body, &payload)
		if payload.DurationMs != 241000 {
			t.Errorf("duration_ms = %d", payload.DurationMs)
		}
		_, _ = io.WriteString(w, `{"track_id":"x","play_count":4,"last_played_at":"2026-12-19T00:00:00Z","duration_backfilled":false}`)
	})
	mux.HandleFunc("/api/v1/scan", func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		record(r, body)
		_, _ = io.WriteString(w, `{"job":{"id":"job-1","type":"scan","status":"queued"}}`)
	})
	server := httptest.NewServer(mux)
	defer server.Close()
	adapter, err := NewTingyuServer(TingyuServerOptions{SourceID: "s", BaseURL: server.URL, Token: token, HTTP: server.Client()})
	if err != nil {
		t.Fatal(err)
	}
	ctx := context.Background()
	lyrics, err := adapter.FetchLyrics(ctx, remoteID)
	if err != nil || lyrics != "[00:01]歌词" {
		t.Fatalf("FetchLyrics = %q, %v", lyrics, err)
	}
	changed, err := adapter.SaveLyrics(ctx, remoteID, "new", "old")
	if err != nil || !changed {
		t.Fatalf("SaveLyrics = %v, %v", changed, err)
	}
	if err := adapter.SetFavorite(ctx, remoteID, true); err != nil {
		t.Fatalf("SetFavorite(true): %v", err)
	}
	if err := adapter.SetFavorite(ctx, remoteID, false); err != nil {
		t.Fatalf("SetFavorite(false): %v", err)
	}
	if err := adapter.ReportPlayed(ctx, remoteID, 241000); err != nil {
		t.Fatalf("ReportPlayed: %v", err)
	}
	job, err := adapter.TriggerScan(ctx)
	if err != nil || job.ID != "job-1" || job.Type != "scan" || job.Status != "queued" {
		t.Fatalf("TriggerScan = %+v, %v", job, err)
	}
	mu.Lock()
	defer mu.Unlock()
	if len(calls) != 6 {
		t.Fatalf("calls = %d: %+v", len(calls), calls)
	}
	for _, c := range calls {
		if c.auth != "Bearer "+token {
			t.Fatalf("call %+v missing bearer", c)
		}
	}
	sort.Strings(favoriteMethods)
	if len(favoriteMethods) != 2 {
		t.Fatalf("favorite methods = %+v", favoriteMethods)
	}
	for _, c := range calls {
		if strings.HasSuffix(c.path, "/played") && !strings.Contains(c.body, "duration_ms") {
			t.Fatalf("played body = %q", c.body)
		}
	}
}
