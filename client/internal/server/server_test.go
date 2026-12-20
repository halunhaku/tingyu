package server

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"image"
	"image/color"
	"image/png"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/metadata"
	"github.com/halunhaku/tingyu/client/internal/sourcemock"
	"github.com/halunhaku/tingyu/client/internal/sources"
)

const testToken = "test-token-123456"

type testEnv struct {
	srv     *Server
	http    *httptest.Server
	dataDir string
	token   string
}

func newTestEnv(t *testing.T) *testEnv {
	t.Helper()
	dataDir := t.TempDir()
	srv, err := New(Config{
		DataDir:   dataDir,
		AuthToken: testToken,
		SecretKey: "test-secret-key-for-unit-tests",
		Version:   "test-1.0",
	})
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	ts := httptest.NewServer(srv.Handler())
	env := &testEnv{srv: srv, http: ts, dataDir: dataDir, token: testToken}
	t.Cleanup(func() {
		ts.Close()
		_ = srv.Close()
	})
	return env
}

func doRequest(t *testing.T, env *testEnv, method, path, token, body string) (*http.Response, []byte) {
	t.Helper()
	var reader io.Reader
	if body != "" {
		reader = strings.NewReader(body)
	}
	req, err := http.NewRequest(method, env.http.URL+path, reader)
	if err != nil {
		t.Fatalf("%s %s: %v", method, path, err)
	}
	if body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := env.http.Client().Do(req)
	if err != nil {
		t.Fatalf("%s %s: %v", method, path, err)
	}
	data, err := io.ReadAll(resp.Body)
	_ = resp.Body.Close()
	if err != nil {
		t.Fatalf("read body %s %s: %v", method, path, err)
	}
	return resp, data
}

func decodeJSON(t *testing.T, data []byte, dst any) {
	t.Helper()
	if err := json.Unmarshal(data, dst); err != nil {
		t.Fatalf("decode json %q: %v", string(data), err)
	}
}

func expectError(t *testing.T, resp *http.Response, data []byte, status int, code string) {
	t.Helper()
	if resp.StatusCode != status {
		t.Fatalf("status = %d, want %d; body=%s", resp.StatusCode, status, string(data))
	}
	var envelope errorEnvelope
	decodeJSON(t, data, &envelope)
	if envelope.Error.Code != code {
		t.Fatalf("error.code = %q, want %q (message=%q)", envelope.Error.Code, code, envelope.Error.Message)
	}
}

type testJob struct {
	ID         string          `json:"id"`
	Type       string          `json:"type"`
	Status     string          `json:"status"`
	CreatedAt  string          `json:"created_at"`
	StartedAt  *string         `json:"started_at"`
	FinishedAt *string         `json:"finished_at"`
	Progress   jobProgressJSON `json:"progress"`
	Result     json.RawMessage `json:"result"`
	Error      *jobErrorJSON   `json:"error"`
}

func pollJob(t *testing.T, env *testEnv, jobID string) testJob {
	t.Helper()
	deadline := time.Now().Add(8 * time.Second)
	var last testJob
	for time.Now().Before(deadline) {
		resp, data := doRequest(t, env, http.MethodGet, "/api/v1/jobs/"+jobID, env.token, "")
		if resp.StatusCode != http.StatusOK {
			t.Fatalf("get job status = %d body=%s", resp.StatusCode, data)
		}
		decodeJSON(t, data, &last)
		if last.Status != jobQueued && last.Status != jobRunning {
			return last
		}
		time.Sleep(20 * time.Millisecond)
	}
	t.Fatalf("job %s did not finish; last status=%q", jobID, last.Status)
	return last
}

// --- media fixtures ---------------------------------------------------

func writeTestFLAC(t *testing.T, path, title, artist, album string) []byte {
	t.Helper()
	const sampleRate = 44100
	const seconds = 2
	streamInfo := make([]byte, 34)
	binary.BigEndian.PutUint16(streamInfo[0:2], 4096)
	binary.BigEndian.PutUint16(streamInfo[2:4], 4096)
	packed := uint64(sampleRate)<<44 | uint64(1)<<41 | uint64(15)<<36 | uint64(sampleRate*seconds)
	binary.BigEndian.PutUint64(streamInfo[10:18], packed)
	var comment strings.Builder
	_ = binary.Write(&comment, binary.LittleEndian, uint32(4))
	comment.WriteString("test")
	entries := []string{
		"TITLE=" + title,
		"ARTIST=" + artist,
		"ALBUM=" + album,
		"TRACKNUMBER=1/2",
		"DATE=2024",
		"GENRE=Pop",
	}
	_ = binary.Write(&comment, binary.LittleEndian, uint32(len(entries)))
	for _, entry := range entries {
		_ = binary.Write(&comment, binary.LittleEndian, uint32(len(entry)))
		comment.WriteString(entry)
	}
	picture := make([]byte, 0, 96)
	picture = binary.BigEndian.AppendUint32(picture, 3)
	picture = binary.BigEndian.AppendUint32(picture, 9)
	picture = append(picture, "image/png"...)
	picture = binary.BigEndian.AppendUint32(picture, 0)
	picture = binary.BigEndian.AppendUint32(picture, 64)
	picture = binary.BigEndian.AppendUint32(picture, 64)
	picture = binary.BigEndian.AppendUint32(picture, 24)
	picture = binary.BigEndian.AppendUint32(picture, 0)
	png := append([]byte{0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a}, bytes.Repeat([]byte{1, 2, 3, 4}, 14)...)
	picture = binary.BigEndian.AppendUint32(picture, uint32(len(png)))
	picture = append(picture, png...)
	var out []byte
	out = append(out, "fLaC"...)
	out = append(out, testMetaBlock(0, streamInfo, false)...)
	out = append(out, testMetaBlock(4, []byte(comment.String()), false)...)
	out = append(out, testMetaBlock(6, picture, true)...)
	if err := os.WriteFile(path, out, 0o644); err != nil {
		t.Fatal(err)
	}
	return out
}

func testMetaBlock(blockType byte, body []byte, last bool) []byte {
	head := byte(blockType)
	if last {
		head |= 0x80
	}
	out := []byte{head, byte(len(body) >> 16), byte(len(body) >> 8), byte(len(body))}
	return append(out, body...)
}

func testRiffChunk(id string, body []byte) []byte {
	out := append([]byte(id), 0, 0, 0, 0)
	binary.LittleEndian.PutUint32(out[4:8], uint32(len(body)))
	out = append(out, body...)
	if len(body)%2 == 1 {
		out = append(out, 0)
	}
	return out
}

func writeTestWAV(t *testing.T, path, title, artist, album string) []byte {
	t.Helper()
	const sampleRate = 44100
	const channels = 2
	const bits = 16
	byteRate := sampleRate * channels * bits / 8
	data := make([]byte, byteRate/10)
	var fmtChunk []byte
	fmtChunk = binary.LittleEndian.AppendUint16(fmtChunk, 1)
	fmtChunk = binary.LittleEndian.AppendUint16(fmtChunk, channels)
	fmtChunk = binary.LittleEndian.AppendUint32(fmtChunk, sampleRate)
	fmtChunk = binary.LittleEndian.AppendUint32(fmtChunk, uint32(byteRate))
	fmtChunk = binary.LittleEndian.AppendUint16(fmtChunk, channels*bits/8)
	fmtChunk = binary.LittleEndian.AppendUint16(fmtChunk, bits)
	encoded := func(value string) []byte { return append([]byte(value), 0) }
	info := append([]byte("INFO"), testRiffChunk("INAM", encoded(title))...)
	info = append(info, testRiffChunk("IART", encoded(artist))...)
	info = append(info, testRiffChunk("IPRD", encoded(album))...)
	body := append(testRiffChunk("fmt ", fmtChunk), testRiffChunk("data", data)...)
	body = append(body, testRiffChunk("LIST", info)...)
	out := append([]byte("RIFF\x00\x00\x00\x00WAVE"), body...)
	binary.LittleEndian.PutUint32(out[4:8], uint32(len(out)-8))
	if err := os.WriteFile(path, out, 0o644); err != nil {
		t.Fatal(err)
	}
	return out
}

type testMedia struct {
	root      string
	flacPath  string
	wavPath   string
	flacBytes []byte
	wavBytes  []byte
	flacTitle string
	wavTitle  string
}

func createTestMedia(t *testing.T) testMedia {
	t.Helper()
	root := filepath.Join(t.TempDir(), "音乐 目录")
	if err := os.MkdirAll(root, 0o755); err != nil {
		t.Fatal(err)
	}
	flacPath := filepath.Join(root, "01 我的地盘.flac")
	wavPath := filepath.Join(root, "02 第二首.wav")
	flacTitle := "测试歌曲"
	wavTitle := "第二首歌"
	flacBytes := writeTestFLAC(t, flacPath, flacTitle, "测试歌手", "测试专辑")
	wavBytes := writeTestWAV(t, wavPath, wavTitle, "第二歌手", "第二专辑")
	return testMedia{
		root: root, flacPath: flacPath, wavPath: wavPath,
		flacBytes: flacBytes, wavBytes: wavBytes,
		flacTitle: flacTitle, wavTitle: wavTitle,
	}
}

func scanTestLibrary(t *testing.T, env *testEnv, media testMedia) (string, testJob) {
	t.Helper()
	body := fmt.Sprintf(`{"name":"测试库","path":%q}`, media.root)
	resp, data := doRequest(t, env, http.MethodPost, "/api/v1/sources/local", env.token, body)
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("add local source status = %d body=%s", resp.StatusCode, data)
	}
	var source sourceJSON
	decodeJSON(t, data, &source)
	if source.ID == "" || source.Kind != "local" || source.SyncStatus != "未同步" || source.LastSyncedAt != nil || source.TrackCount != 0 {
		t.Fatalf("unexpected source: %+v", source)
	}
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/sources/"+source.ID+"/scan", env.token, "")
	if resp.StatusCode != http.StatusAccepted {
		t.Fatalf("scan status = %d body=%s", resp.StatusCode, data)
	}
	var scanResponse struct {
		Job testJob `json:"job"`
	}
	decodeJSON(t, data, &scanResponse)
	if scanResponse.Job.Type != "scan" || scanResponse.Job.ID == "" {
		t.Fatalf("unexpected job: %+v", scanResponse.Job)
	}
	finished := pollJob(t, env, scanResponse.Job.ID)
	if finished.Status != jobSucceeded {
		t.Fatalf("scan job status = %q error=%+v result=%s", finished.Status, finished.Error, string(finished.Result))
	}
	return source.ID, finished
}

func tracksByTitle(t *testing.T, env *testEnv) map[string]trackJSON {
	t.Helper()
	resp, data := doRequest(t, env, http.MethodGet, "/api/v1/tracks?limit=500", env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("list tracks status = %d body=%s", resp.StatusCode, data)
	}
	var page pageEnvelope[trackJSON]
	decodeJSON(t, data, &page)
	out := map[string]trackJSON{}
	for _, track := range page.Items {
		out[track.Title] = track
	}
	return out
}

// --- tests ------------------------------------------------------------

func TestHealthAuthAndCORS(t *testing.T) {
	env := newTestEnv(t)

	resp, data := doRequest(t, env, http.MethodGet, "/api/v1/health", "", "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("health status = %d body=%s", resp.StatusCode, data)
	}
	var health map[string]string
	decodeJSON(t, data, &health)
	if health["status"] != "ok" {
		t.Fatalf("health body = %v", health)
	}

	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/info", "", "")
	if resp.Header.Get("WWW-Authenticate") != "Bearer" {
		t.Fatalf("missing WWW-Authenticate")
	}
	expectError(t, resp, data, http.StatusUnauthorized, errUnauthorized)

	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/info", "wrong-token", "")
	expectError(t, resp, data, http.StatusUnauthorized, errUnauthorized)

	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/info", env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("info status = %d body=%s", resp.StatusCode, data)
	}
	var info struct {
		Version string `json:"version"`
		Counts  struct {
			Tracks    int `json:"tracks"`
			Albums    int `json:"albums"`
			Artists   int `json:"artists"`
			Playlists int `json:"playlists"`
			Sources   int `json:"sources"`
		} `json:"counts"`
		ActiveJobs int `json:"active_jobs"`
	}
	decodeJSON(t, data, &info)
	if info.Version != "test-1.0" || info.Counts.Tracks != 0 || info.ActiveJobs != 0 {
		t.Fatalf("unexpected info: %+v", info)
	}

	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/tracks", env.token, "")
	if resp.Header.Get("Access-Control-Allow-Origin") != "*" {
		t.Fatalf("missing CORS header")
	}
	expectError(t, resp, data, http.StatusMethodNotAllowed, errMethodNotAllowed)

	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/does-not-exist", env.token, "")
	expectError(t, resp, data, http.StatusNotFound, errNotFound)

	// Preflight is answered without auth.
	req, err := http.NewRequest(http.MethodOptions, env.http.URL+"/api/v1/tracks", nil)
	if err != nil {
		t.Fatal(err)
	}
	optResp, err := env.http.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	_ = optResp.Body.Close()
	if optResp.StatusCode != http.StatusNoContent {
		t.Fatalf("OPTIONS status = %d", optResp.StatusCode)
	}
}

func TestLibraryScanStreamPlaylistsLyrics(t *testing.T) {
	env := newTestEnv(t)
	media := createTestMedia(t)

	// Adding the same directory twice updates the existing source in place.
	sourceID, scanJob := scanTestLibrary(t, env, media)
	var scanResult struct {
		Sources []sourceScanResultJSON `json:"sources"`
	}
	if err := json.Unmarshal(scanJob.Result, &scanResult); err != nil {
		t.Fatalf("scan result: %v (%s)", err, string(scanJob.Result))
	}
	if len(scanResult.Sources) != 1 {
		t.Fatalf("scan sources = %+v", scanResult.Sources)
	}
	src := scanResult.Sources[0]
	if src.SourceID != sourceID || src.Scanned != 2 || src.Added != 2 || src.TrackCount != 2 || !src.Authoritative || src.Skipped != 0 || src.Message != "" {
		t.Fatalf("unexpected source scan result: %+v", src)
	}
	if !strings.Contains(src.Status, "已同步") {
		t.Fatalf("unexpected scan status: %q", src.Status)
	}
	resp, data := doRequest(t, env, http.MethodPost, "/api/v1/sources/local", env.token, fmt.Sprintf(`{"name":"改名后的库","path":%q}`, media.root))
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("re-add local source status = %d body=%s", resp.StatusCode, data)
	}
	var updatedSource sourceJSON
	decodeJSON(t, data, &updatedSource)
	if updatedSource.ID != sourceID || updatedSource.Name != "改名后的库" {
		t.Fatalf("unexpected updated source: %+v", updatedSource)
	}

	// Job queries and cancellation conflict.
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/jobs?status=succeeded&type=scan", env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("list jobs status = %d body=%s", resp.StatusCode, data)
	}
	var jobList struct {
		Items []testJob `json:"items"`
		Total int       `json:"total"`
	}
	decodeJSON(t, data, &jobList)
	if jobList.Total == 0 || len(jobList.Items) == 0 {
		t.Fatalf("expected scan job in list: %s", data)
	}
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/jobs/"+scanJob.ID+"/cancel", env.token, "")
	expectError(t, resp, data, http.StatusConflict, errJobNotRunning)

	// Scan all endpoint succeeds with no sources work left.
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/scan", env.token, "")
	if resp.StatusCode != http.StatusAccepted {
		t.Fatalf("scan all status = %d body=%s", resp.StatusCode, data)
	}
	var scanAllResp struct {
		Job testJob `json:"job"`
	}
	decodeJSON(t, data, &scanAllResp)
	finishedAll := pollJob(t, env, scanAllResp.Job.ID)
	if finishedAll.Status != jobSucceeded {
		t.Fatalf("scan all status = %q error=%+v", finishedAll.Status, finishedAll.Error)
	}

	// Library browse and search.
	tracks := tracksByTitle(t, env)
	trackA, ok := tracks[media.flacTitle]
	if !ok {
		t.Fatalf("missing track %q in %v", media.flacTitle, tracks)
	}
	trackB, ok := tracks[media.wavTitle]
	if !ok {
		t.Fatalf("missing track %q in %v", media.wavTitle, tracks)
	}
	if trackA.Lyrics != "" || trackA.CoverArtPath == "" || trackA.DurationMs == 0 || trackA.FileFormat != "flac" {
		t.Fatalf("unexpected trackA: %+v", trackA)
	}
	if trackB.FileFormat != "wav" || trackB.Album != "第二专辑" {
		t.Fatalf("unexpected trackB: %+v", trackB)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/tracks?limit=1", env.token, "")
	var page pageEnvelope[trackJSON]
	decodeJSON(t, data, &page)
	if resp.StatusCode != http.StatusOK || page.Total != 2 || page.Limit != 1 || len(page.Items) != 1 {
		t.Fatalf("tracks page = %+v", page)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/tracks?q="+url.QueryEscape("测试歌曲"), env.token, "")
	decodeJSON(t, data, &page)
	if page.Total != 1 || page.Items[0].ID != trackA.ID {
		t.Fatalf("track search = %+v", page)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/tracks?album="+url.QueryEscape("测试专辑")+"&artist="+url.QueryEscape("测试歌手"), env.token, "")
	decodeJSON(t, data, &page)
	if page.Total != 1 || page.Items[0].ID != trackA.ID {
		t.Fatalf("track album filter = %+v", page)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/tracks?favorite=true", env.token, "")
	decodeJSON(t, data, &page)
	if page.Total != 0 || len(page.Items) != 0 {
		t.Fatalf("favorite filter initially = %+v", page)
	}

	// Track detail uses an encoded path segment.
	trackPath := "/api/v1/tracks/" + url.PathEscape(trackA.ID)
	resp, data = doRequest(t, env, http.MethodGet, trackPath, env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("track detail status = %d body=%s", resp.StatusCode, data)
	}
	var detail trackJSON
	decodeJSON(t, data, &detail)
	if detail.ID != trackA.ID || detail.Title != media.flacTitle {
		t.Fatalf("track detail = %+v", detail)
	}

	// Albums and artists.
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/albums?limit=50", env.token, "")
	var albumPage pageEnvelope[albumJSON]
	decodeJSON(t, data, &albumPage)
	if resp.StatusCode != http.StatusOK || albumPage.Total != 2 {
		t.Fatalf("albums = %s", data)
	}
	var albumA albumJSON
	for _, album := range albumPage.Items {
		if album.Name == "测试专辑" {
			albumA = album
		}
	}
	if albumA.CoverArtPath == "" || albumA.CoverTrackID == nil || *albumA.CoverTrackID != trackA.ID {
		t.Fatalf("unexpected albumA: %+v", albumA)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/albums/tracks?album="+url.QueryEscape("测试专辑")+"&artist="+url.QueryEscape("测试歌手"), env.token, "")
	decodeJSON(t, data, &page)
	if resp.StatusCode != http.StatusOK || page.Total != 1 || page.Items[0].ID != trackA.ID {
		t.Fatalf("album tracks = %s", data)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/albums/tracks", env.token, "")
	expectError(t, resp, data, http.StatusBadRequest, errValidation)

	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/artists", env.token, "")
	var artistPage pageEnvelope[artistJSON]
	decodeJSON(t, data, &artistPage)
	if resp.StatusCode != http.StatusOK || artistPage.Total != 2 {
		t.Fatalf("artists = %s", data)
	}
	var artistA artistJSON
	for _, artist := range artistPage.Items {
		if artist.Name == "测试歌手" {
			artistA = artist
		}
	}
	if artistA.CoverTrackID == nil || *artistA.CoverTrackID != trackA.ID {
		t.Fatalf("unexpected artistA: %+v", artistA)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/artists/tracks?artist="+url.QueryEscape("测试歌手"), env.token, "")
	decodeJSON(t, data, &page)
	if resp.StatusCode != http.StatusOK || page.Total != 1 || page.Items[0].ID != trackA.ID {
		t.Fatalf("artist tracks = %s", data)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/artists/tracks", env.token, "")
	expectError(t, resp, data, http.StatusBadRequest, errValidation)

	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/search?q="+url.QueryEscape("第二首歌"), env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("search status = %d body=%s", resp.StatusCode, data)
	}
	var searchResult struct {
		Query   string       `json:"query"`
		Tracks  []trackJSON  `json:"tracks"`
		Albums  []albumJSON  `json:"albums"`
		Artists []artistJSON `json:"artists"`
	}
	decodeJSON(t, data, &searchResult)
	if searchResult.Query != "第二首歌" || len(searchResult.Tracks) != 1 || searchResult.Tracks[0].ID != trackB.ID {
		t.Fatalf("search result = %+v", searchResult)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/search?q=", env.token, "")
	decodeJSON(t, data, &searchResult)
	if resp.StatusCode != http.StatusOK || searchResult.Tracks == nil || len(searchResult.Tracks) != 0 {
		t.Fatalf("empty search = %s", data)
	}

	// Audio stream: full, Range, invalid Range, HEAD and query token.
	streamPath := trackPath + "/stream"
	resp, data = doRequest(t, env, http.MethodGet, streamPath, env.token, "")
	if resp.StatusCode != http.StatusOK || !bytes.Equal(data, media.flacBytes) {
		t.Fatalf("full stream status=%d len=%d want=%d", resp.StatusCode, len(data), len(media.flacBytes))
	}
	if resp.Header.Get("Content-Type") != "audio/flac" || resp.Header.Get("Accept-Ranges") != "bytes" {
		t.Fatalf("stream headers = %v", resp.Header)
	}
	if resp.Header.Get("Content-Length") != fmt.Sprint(len(media.flacBytes)) {
		t.Fatalf("stream Content-Length = %q", resp.Header.Get("Content-Length"))
	}

	req, err := http.NewRequest(http.MethodGet, env.http.URL+streamPath, nil)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+env.token)
	req.Header.Set("Range", "bytes=0-15")
	rangeResp, err := env.http.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	rangeBody, _ := io.ReadAll(rangeResp.Body)
	_ = rangeResp.Body.Close()
	if rangeResp.StatusCode != http.StatusPartialContent {
		t.Fatalf("range status = %d body=%s", rangeResp.StatusCode, rangeBody)
	}
	if rangeResp.Header.Get("Content-Range") != fmt.Sprintf("bytes 0-15/%d", len(media.flacBytes)) {
		t.Fatalf("Content-Range = %q", rangeResp.Header.Get("Content-Range"))
	}
	if rangeResp.Header.Get("Content-Length") != "16" || !bytes.Equal(rangeBody, media.flacBytes[:16]) {
		t.Fatalf("range body mismatch: len=%d", len(rangeBody))
	}

	req, err = http.NewRequest(http.MethodGet, env.http.URL+streamPath, nil)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+env.token)
	req.Header.Set("Range", "bytes=9999999-")
	invalidResp, err := env.http.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	invalidBody, _ := io.ReadAll(invalidResp.Body)
	_ = invalidResp.Body.Close()
	expectError(t, invalidResp, invalidBody, http.StatusRequestedRangeNotSatisfiable, errRangeNotSatisfiable)
	if invalidResp.Header.Get("Content-Range") != fmt.Sprintf("bytes */%d", len(media.flacBytes)) {
		t.Fatalf("416 Content-Range = %q", invalidResp.Header.Get("Content-Range"))
	}

	req, err = http.NewRequest(http.MethodHead, env.http.URL+streamPath, nil)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+env.token)
	headResp, err := env.http.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	headBody, _ := io.ReadAll(headResp.Body)
	_ = headResp.Body.Close()
	if headResp.StatusCode != http.StatusOK || len(headBody) != 0 || headResp.Header.Get("Content-Length") != fmt.Sprint(len(media.flacBytes)) {
		t.Fatalf("HEAD stream status=%d len=%d headers=%v", headResp.StatusCode, len(headBody), headResp.Header)
	}

	resp, data = doRequest(t, env, http.MethodGet, streamPath+"?token="+url.QueryEscape(env.token), "", "")
	if resp.StatusCode != http.StatusOK || !bytes.Equal(data, media.flacBytes) {
		t.Fatalf("query token stream status=%d len=%d", resp.StatusCode, len(data))
	}
	resp, data = doRequest(t, env, http.MethodGet, streamPath+"?token=wrong", "", "")
	expectError(t, resp, data, http.StatusUnauthorized, errUnauthorized)

	// Cover endpoint: ETag, immutable caching, 304 and query token.
	coverPath := trackPath + "/cover"
	resp, data = doRequest(t, env, http.MethodGet, coverPath, env.token, "")
	if resp.StatusCode != http.StatusOK || len(data) == 0 {
		t.Fatalf("cover status=%d len=%d body=%s", resp.StatusCode, len(data), data)
	}
	wantETag := `"` + trackA.CoverArtPath + `"`
	if resp.Header.Get("ETag") != wantETag || resp.Header.Get("Cache-Control") != coverCacheControl || resp.Header.Get("Content-Type") != "image/png" {
		t.Fatalf("cover headers = %v", resp.Header)
	}
	req, err = http.NewRequest(http.MethodGet, env.http.URL+coverPath+"?token="+url.QueryEscape(env.token), nil)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("If-None-Match", wantETag)
	notModified, err := env.http.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	nmBody, _ := io.ReadAll(notModified.Body)
	_ = notModified.Body.Close()
	if notModified.StatusCode != http.StatusNotModified || len(nmBody) != 0 {
		t.Fatalf("cover 304 status=%d len=%d", notModified.StatusCode, len(nmBody))
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/tracks/"+url.PathEscape(trackB.ID)+"/cover", env.token, "")
	expectError(t, resp, data, http.StatusNotFound, errCoverNotFound)

	// Favorites.
	favPath := "/api/v1/favorites/" + url.PathEscape(trackA.ID)
	resp, data = doRequest(t, env, http.MethodPost, favPath, env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("favorite add status=%d body=%s", resp.StatusCode, data)
	}
	var favResult struct {
		TrackID    string `json:"track_id"`
		IsFavorite bool   `json:"is_favorite"`
	}
	decodeJSON(t, data, &favResult)
	if favResult.TrackID != trackA.ID || !favResult.IsFavorite {
		t.Fatalf("favorite add = %+v", favResult)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/tracks?favorite=true", env.token, "")
	decodeJSON(t, data, &page)
	if page.Total != 1 || page.Items[0].ID != trackA.ID {
		t.Fatalf("favorite filter = %+v", page)
	}
	resp, data = doRequest(t, env, http.MethodDelete, favPath, env.token, "")
	decodeJSON(t, data, &favResult)
	if resp.StatusCode != http.StatusOK || favResult.IsFavorite {
		t.Fatalf("favorite remove = %+v", favResult)
	}
	resp, data = doRequest(t, env, http.MethodDelete, favPath, env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("favorite remove idempotent status=%d body=%s", resp.StatusCode, data)
	}

	// Played record and duration backfill refusal.
	playedPath := trackPath + "/played"
	resp, data = doRequest(t, env, http.MethodPost, playedPath, env.token, `{"duration_ms":1234}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("played status=%d body=%s", resp.StatusCode, data)
	}
	if !strings.Contains(string(data), `"play_count":1`) || strings.Contains(string(data), `"last_played_at":null`) || !strings.Contains(string(data), `"duration_backfilled":false`) {
		t.Fatalf("played response = %s", data)
	}
	resp, data = doRequest(t, env, http.MethodPost, playedPath, env.token, "")
	if resp.StatusCode != http.StatusOK || !strings.Contains(string(data), `"play_count":2`) {
		t.Fatalf("played empty body status=%d body=%s", resp.StatusCode, data)
	}
	resp, data = doRequest(t, env, http.MethodPost, playedPath, env.token, `{"duration_ms":0}`)
	expectError(t, resp, data, http.StatusBadRequest, errValidation)
	resp, data = doRequest(t, env, http.MethodGet, trackPath, env.token, "")
	decodeJSON(t, data, &detail)
	if detail.PlayCount != 2 || detail.LastPlayedAt == nil {
		t.Fatalf("track after played = %+v", detail)
	}

	// Playlists: create, add duplicates, reorder, remove, rename, delete.
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/playlists", env.token, `{"name":" 通勤 "}`)
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("create playlist status=%d body=%s", resp.StatusCode, data)
	}
	var playlist playlistJSON
	decodeJSON(t, data, &playlist)
	if playlist.Name != "通勤" || playlist.TrackCount != 0 || !strings.HasPrefix(playlist.ID, "pl-") {
		t.Fatalf("created playlist = %+v", playlist)
	}
	playlistPath := "/api/v1/playlists/" + playlist.ID
	addBody := fmt.Sprintf(`{"track_ids":[%q,%q,%q]}`, trackA.ID, trackB.ID, trackA.ID)
	resp, data = doRequest(t, env, http.MethodPost, playlistPath+"/tracks", env.token, addBody)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("add playlist tracks status=%d body=%s", resp.StatusCode, data)
	}
	var addResult struct {
		PlaylistID string `json:"playlist_id"`
		Added      int    `json:"added"`
		TrackCount int    `json:"track_count"`
	}
	decodeJSON(t, data, &addResult)
	if addResult.PlaylistID != playlist.ID || addResult.Added != 3 || addResult.TrackCount != 3 {
		t.Fatalf("add playlist tracks = %+v", addResult)
	}
	resp, data = doRequest(t, env, http.MethodPost, playlistPath+"/tracks", env.token, `{"track_ids":["missing::/nope"]}`)
	expectError(t, resp, data, http.StatusNotFound, errTrackNotFound)
	resp, data = doRequest(t, env, http.MethodPost, playlistPath+"/tracks", env.token, `{}`)
	expectError(t, resp, data, http.StatusBadRequest, errValidation)

	resp, data = doRequest(t, env, http.MethodGet, playlistPath, env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("get playlist status=%d body=%s", resp.StatusCode, data)
	}
	var playlistDetail struct {
		ID         string      `json:"id"`
		Name       string      `json:"name"`
		TrackCount int         `json:"track_count"`
		Tracks     []trackJSON `json:"tracks"`
	}
	decodeJSON(t, data, &playlistDetail)
	if playlistDetail.TrackCount != 3 || len(playlistDetail.Tracks) != 3 ||
		playlistDetail.Tracks[0].ID != trackA.ID || playlistDetail.Tracks[1].ID != trackB.ID || playlistDetail.Tracks[2].ID != trackA.ID {
		t.Fatalf("playlist detail = %+v", playlistDetail)
	}
	if playlistDetail.Tracks[0].Lyrics != "" {
		t.Fatalf("playlist track lyrics should be empty in list")
	}

	reorderBody := fmt.Sprintf(`{"track_ids":[%q,%q,%q]}`, trackB.ID, trackA.ID, trackA.ID)
	resp, data = doRequest(t, env, http.MethodPut, playlistPath+"/order", env.token, reorderBody)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("reorder status=%d body=%s", resp.StatusCode, data)
	}
	resp, data = doRequest(t, env, http.MethodPut, playlistPath+"/order", env.token, `{"track_ids":["bad"]}`)
	expectError(t, resp, data, http.StatusBadRequest, errInvalidOrder)
	resp, data = doRequest(t, env, http.MethodGet, playlistPath, env.token, "")
	decodeJSON(t, data, &playlistDetail)
	if playlistDetail.Tracks[0].ID != trackB.ID || playlistDetail.Tracks[1].ID != trackA.ID || playlistDetail.Tracks[2].ID != trackA.ID {
		t.Fatalf("playlist after reorder = %+v", playlistDetail)
	}

	var removeResult struct {
		PlaylistID   string `json:"playlist_id"`
		TrackID      string `json:"track_id"`
		RemovedIndex int    `json:"removed_index"`
		TrackCount   int    `json:"track_count"`
	}
	resp, data = doRequest(t, env, http.MethodDelete, playlistPath+"/tracks/"+url.PathEscape(trackA.ID)+"?position=1", env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("remove playlist track status=%d body=%s", resp.StatusCode, data)
	}
	decodeJSON(t, data, &removeResult)
	if removeResult.RemovedIndex != 1 || removeResult.TrackCount != 2 {
		t.Fatalf("remove playlist track = %+v", removeResult)
	}
	resp, data = doRequest(t, env, http.MethodDelete, playlistPath+"/tracks/"+url.PathEscape(trackA.ID)+"?position=0", env.token, "")
	expectError(t, resp, data, http.StatusNotFound, errPlaylistTrackMissing)
	resp, data = doRequest(t, env, http.MethodDelete, playlistPath+"/tracks/"+url.PathEscape(trackA.ID), env.token, "")
	if resp.StatusCode != http.StatusOK || !strings.Contains(string(data), `"track_count":1`) {
		t.Fatalf("remove remaining track status=%d body=%s", resp.StatusCode, data)
	}
	resp, data = doRequest(t, env, http.MethodPatch, playlistPath, env.token, `{"name":"新名字"}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("rename playlist status=%d body=%s", resp.StatusCode, data)
	}
	decodeJSON(t, data, &playlist)
	if playlist.Name != "新名字" {
		t.Fatalf("renamed playlist = %+v", playlist)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/playlists", env.token, "")
	var playlistList struct {
		Items []playlistJSON `json:"items"`
		Total int            `json:"total"`
	}
	decodeJSON(t, data, &playlistList)
	if resp.StatusCode != http.StatusOK || playlistList.Total != 1 || len(playlistList.Items) != 1 {
		t.Fatalf("playlist list = %s", data)
	}
	resp, data = doRequest(t, env, http.MethodDelete, playlistPath, env.token, "")
	if resp.StatusCode != http.StatusOK || !strings.Contains(string(data), `"items":1`) {
		t.Fatalf("delete playlist status=%d body=%s", resp.StatusCode, data)
	}
	resp, data = doRequest(t, env, http.MethodGet, playlistPath, env.token, "")
	expectError(t, resp, data, http.StatusNotFound, errPlaylistNotFound)

	// Lyrics read/write and optimistic concurrency.
	lyricsPath := trackPath + "/lyrics"
	resp, data = doRequest(t, env, http.MethodPut, lyricsPath, env.token, `{"lyrics":"[00:00.00]第一行"}`)
	if resp.StatusCode != http.StatusOK || !strings.Contains(string(data), `"changed":true`) {
		t.Fatalf("put lyrics status=%d body=%s", resp.StatusCode, data)
	}
	resp, data = doRequest(t, env, http.MethodGet, lyricsPath, env.token, "")
	var lyricsResult struct {
		TrackID string `json:"track_id"`
		Lyrics  string `json:"lyrics"`
	}
	decodeJSON(t, data, &lyricsResult)
	if resp.StatusCode != http.StatusOK || lyricsResult.TrackID != trackA.ID || lyricsResult.Lyrics != "[00:00.00]第一行" {
		t.Fatalf("get lyrics = %+v", lyricsResult)
	}
	resp, data = doRequest(t, env, http.MethodPut, lyricsPath, env.token, `{"lyrics":"[00:00.00]第一行"}`)
	if resp.StatusCode != http.StatusOK || !strings.Contains(string(data), `"changed":false`) {
		t.Fatalf("same lyrics status=%d body=%s", resp.StatusCode, data)
	}
	resp, data = doRequest(t, env, http.MethodPut, lyricsPath, env.token, `{"lyrics":"新歌词","previous_lyrics":"错误旧值"}`)
	expectError(t, resp, data, http.StatusConflict, errLyricsConflict)
	resp, data = doRequest(t, env, http.MethodPut, lyricsPath, env.token, `{"lyrics":"新歌词","previous_lyrics":"[00:00.00]第一行"}`)
	if resp.StatusCode != http.StatusOK || !strings.Contains(string(data), `"changed":true`) {
		t.Fatalf("update lyrics with previous status=%d body=%s", resp.StatusCode, data)
	}
	resp, data = doRequest(t, env, http.MethodPut, lyricsPath, env.token, `{"lyrics":"   "}`)
	expectError(t, resp, data, http.StatusBadRequest, errValidation)
	// List endpoints omit lyrics, detail returns them.
	tracks = tracksByTitle(t, env)
	if tracks[media.flacTitle].Lyrics != "" {
		t.Fatalf("list lyrics should be empty")
	}
	resp, data = doRequest(t, env, http.MethodGet, trackPath, env.token, "")
	decodeJSON(t, data, &detail)
	if detail.Lyrics != "新歌词" {
		t.Fatalf("detail lyrics = %q", detail.Lyrics)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/tracks/"+url.PathEscape("missing::/nope")+"/lyrics", env.token, "")
	expectError(t, resp, data, http.StatusNotFound, errTrackNotFound)

	// Missing local file maps to track_file_missing.
	if err := os.Remove(media.wavPath); err != nil {
		t.Fatal(err)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/tracks/"+url.PathEscape(trackB.ID)+"/stream", env.token, "")
	expectError(t, resp, data, http.StatusNotFound, errTrackFileMissing)
}

func TestAISettingsMaskedAndEnrichSuggestion(t *testing.T) {
	env := newTestEnv(t)
	media := createTestMedia(t)
	_, _ = scanTestLibrary(t, env, media)
	tracks := tracksByTitle(t, env)
	trackA := tracks[media.flacTitle]

	resp, data := doRequest(t, env, http.MethodGet, "/api/v1/settings/ai", env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("get ai settings status=%d body=%s", resp.StatusCode, data)
	}
	var settings aiSettingsJSON
	decodeJSON(t, data, &settings)
	if settings.Enabled || settings.Preset != "deepseek" || settings.BaseURL == "" || settings.Model == "" || settings.HasAPIKey {
		t.Fatalf("default ai settings = %+v", settings)
	}
	var rawMap map[string]any
	decodeJSON(t, data, &rawMap)
	if _, has := rawMap["api_key"]; has {
		t.Fatalf("GET settings leaked api_key field: %s", data)
	}

	secret := "sk-secret-value-123"
	putBody := fmt.Sprintf(`{"enabled":true,"preset":"deepseek","base_url":"https://api.example.test/v1","model":"test-model","api_key":%q}`, secret)
	resp, data = doRequest(t, env, http.MethodPut, "/api/v1/settings/ai", env.token, putBody)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("put ai settings status=%d body=%s", resp.StatusCode, data)
	}
	decodeJSON(t, data, &settings)
	if !settings.Enabled || !settings.HasAPIKey || settings.BaseURL != "https://api.example.test/v1" || settings.Model != "test-model" {
		t.Fatalf("updated ai settings = %+v", settings)
	}
	if strings.Contains(string(data), secret) || strings.Contains(string(data), `"api_key"`) {
		t.Fatalf("PUT settings leaked key: %s", data)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/settings/ai", env.token, "")
	if strings.Contains(string(data), secret) || !strings.Contains(string(data), `"has_api_key":true`) {
		t.Fatalf("GET settings leaked or masked wrong: %s", data)
	}
	settingsFile, err := os.ReadFile(filepath.Join(env.dataDir, "server-settings.json"))
	if err != nil {
		t.Fatalf("settings file: %v", err)
	}
	if strings.Contains(string(settingsFile), secret) || strings.Contains(string(settingsFile), `"apiKey"`) {
		t.Fatalf("settings file leaked key: %s", settingsFile)
	}
	credsFile, err := os.ReadFile(filepath.Join(env.dataDir, "credentials.enc"))
	if err != nil {
		t.Fatalf("credentials file: %v", err)
	}
	if bytes.Contains(credsFile, []byte(secret)) {
		t.Fatalf("credential file stored plaintext key")
	}

	resp, data = doRequest(t, env, http.MethodPut, "/api/v1/settings/ai", env.token, `{"base_url":"not a url","model":"x"}`)
	expectError(t, resp, data, http.StatusBadRequest, errValidation)

	// Mock AI endpoint for suggestion-only recognition.
	var gotAuth string
	aiServer := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotAuth = r.Header.Get("Authorization")
		w.Header().Set("Content-Type", "application/json")
		_, _ = io.WriteString(w, `{"choices":[{"message":{"content":"[{\"id\":\"1\",\"title\":\"识别歌名\",\"artist\":\"识别歌手\",\"album\":\"识别专辑\"}]"}}]}`)
	}))
	defer aiServer.Close()
	update := fmt.Sprintf(`{"base_url":%q,"model":"mock-model"}`, aiServer.URL+"/v1")
	resp, data = doRequest(t, env, http.MethodPut, "/api/v1/settings/ai", env.token, update)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("update ai endpoint status=%d body=%s", resp.StatusCode, data)
	}
	decodeJSON(t, data, &settings)
	if !settings.HasAPIKey || settings.Model != "mock-model" {
		t.Fatalf("partial update lost key/model: %+v", settings)
	}
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/tracks/"+url.PathEscape(trackA.ID)+"/enrich/ai", env.token, `{"apply":false}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("enrich ai status=%d body=%s", resp.StatusCode, data)
	}
	var suggestion struct {
		TrackID    string           `json:"track_id"`
		Suggestion aiSuggestionJSON `json:"suggestion"`
		Applied    bool             `json:"applied"`
		Result     any              `json:"result"`
	}
	decodeJSON(t, data, &suggestion)
	if suggestion.TrackID != trackA.ID || suggestion.Applied || suggestion.Result != nil ||
		suggestion.Suggestion.Title != "识别歌名" || suggestion.Suggestion.Artist != "识别歌手" || suggestion.Suggestion.Album != "识别专辑" {
		t.Fatalf("enrich suggestion = %s", data)
	}
	if gotAuth != "Bearer "+secret {
		t.Fatalf("AI Authorization header = %q", gotAuth)
	}

	// Clearing the key is explicit with "", and disabling yields ai_not_configured.
	resp, data = doRequest(t, env, http.MethodPut, "/api/v1/settings/ai", env.token, `{"api_key":""}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("clear key status=%d body=%s", resp.StatusCode, data)
	}
	decodeJSON(t, data, &settings)
	if settings.HasAPIKey {
		t.Fatalf("api key should be cleared: %+v", settings)
	}
	resp, data = doRequest(t, env, http.MethodPut, "/api/v1/settings/ai", env.token, `{"enabled":false}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("disable ai status=%d body=%s", resp.StatusCode, data)
	}
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/tracks/"+url.PathEscape(trackA.ID)+"/enrich/ai", env.token, `{"apply":false}`)
	expectError(t, resp, data, http.StatusUnprocessableEntity, errAINotConfigured)
}

// --- Quark Cookie push ------------------------------------------------

func newQuarkMockEnv(t *testing.T) (*testEnv, *sourcemock.Quark) {
	t.Helper()
	env := newTestEnv(t)
	mock := sourcemock.NewQuark(sourcemock.QuarkOptions{
		Session: "mock-session",
		Entries: map[string][]sourcemock.QuarkEntry{
			"0":        {{FID: "folder-1", Name: "华语", Folder: true}},
			"folder-1": nil,
		},
	})
	server := httptest.NewServer(mock)
	t.Cleanup(server.Close)
	mock.SetBaseURL(server.URL)
	client, err := sources.NewQuarkClient(sources.QuarkOptions{
		HTTP:        server.Client(),
		PCBaseURL:   server.URL + "/api",
		CDNBaseURL:  server.URL + "/cdn",
		FolderDelay: time.Millisecond,
		Retry:       sources.NoRetry,
	})
	if err != nil {
		t.Fatalf("NewQuarkClient: %v", err)
	}
	env.srv.quark = client
	return env, mock
}

func TestQuarkCookiePushCreatesPendingSourceAndSavesFolder(t *testing.T) {
	env, _ := newQuarkMockEnv(t)

	resp, data := doRequest(t, env, http.MethodPost, "/api/v1/sources/quark/cookie", env.token,
		`{"cookie":"__pus=mock-session; __puus=rotated"}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("push cookie status=%d body=%s", resp.StatusCode, data)
	}
	var pushed struct {
		SessionID   string `json:"session_id"`
		SourceID    string `json:"source_id"`
		AccountName string `json:"account_name"`
		Status      string `json:"status"`
	}
	decodeJSON(t, data, &pushed)
	if pushed.Status != "confirmed" || !strings.HasPrefix(pushed.SessionID, "qr-") ||
		!strings.HasPrefix(pushed.SourceID, "src-") || pushed.AccountName == "" {
		t.Fatalf("unexpected push response: %+v", pushed)
	}

	resp, data = doRequest(t, env, http.MethodGet,
		"/api/v1/sources/"+pushed.SourceID+"/quark/folders?parent_fid=0", env.token, "")
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("list folders status=%d body=%s", resp.StatusCode, data)
	}
	var listing struct {
		ParentFID string `json:"parent_fid"`
		Folders   []struct {
			FID  string `json:"fid"`
			Name string `json:"name"`
		} `json:"folders"`
	}
	decodeJSON(t, data, &listing)
	if listing.ParentFID != "0" || len(listing.Folders) != 1 ||
		listing.Folders[0].FID != "folder-1" || listing.Folders[0].Name != "华语" {
		t.Fatalf("unexpected folders: %s", data)
	}

	resp, data = doRequest(t, env, http.MethodPut,
		"/api/v1/sources/"+pushed.SourceID+"/quark/folders", env.token,
		`{"folder_fid":"folder-1","folder_path":"/华语","name":"夸克曲库"}`)
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("save folder status=%d body=%s", resp.StatusCode, data)
	}
	var saved sourceJSON
	decodeJSON(t, data, &saved)
	if saved.ID != pushed.SourceID || saved.Kind != sources.KindQuark ||
		saved.QuarkFolderFID != "folder-1" || saved.QuarkFolderPath != "/华语" ||
		saved.Name != "夸克曲库" || saved.QuarkAccountName != pushed.AccountName {
		t.Fatalf("unexpected saved source: %+v", saved)
	}

	cookie, ok, err := env.srv.creds.QuarkCookie(pushed.SourceID)
	if err != nil || !ok || !strings.Contains(cookie, "__pus=mock-session") {
		t.Fatalf("stored cookie missing: ok=%v cookie=%q err=%v", ok, cookie, err)
	}
}

func TestQuarkCookiePushReloginUpdatesCredential(t *testing.T) {
	env, _ := newQuarkMockEnv(t)
	ctx := context.Background()
	existing := library.Source{
		ID:               "src-existing",
		Name:             "我的夸克",
		Kind:             sources.KindQuark,
		QuarkFolderFID:   "folder-1",
		QuarkFolderPath:  "/华语",
		QuarkAccountName: "旧账号",
		SyncStatus:       "已同步",
		TrackCount:       2,
	}
	if err := env.srv.lib.UpsertSource(ctx, existing); err != nil {
		t.Fatalf("seed source: %v", err)
	}
	if err := env.srv.creds.SetQuarkCookie("src-existing", "__pus=old-session; __puus=old"); err != nil {
		t.Fatalf("seed cookie: %v", err)
	}

	resp, data := doRequest(t, env, http.MethodPost, "/api/v1/sources/quark/cookie", env.token,
		`{"cookie":"__pus=mock-session; __puus=fresh","source_id":"src-existing"}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("relogin status=%d body=%s", resp.StatusCode, data)
	}
	var updated struct {
		SourceID    string `json:"source_id"`
		AccountName string `json:"account_name"`
		Status      string `json:"status"`
	}
	decodeJSON(t, data, &updated)
	if updated.SourceID != "src-existing" || updated.Status != "updated" || updated.AccountName == "" {
		t.Fatalf("unexpected relogin response: %+v", updated)
	}

	cookie, ok, err := env.srv.creds.QuarkCookie("src-existing")
	if err != nil || !ok || !strings.Contains(cookie, "__pus=mock-session") || strings.Contains(cookie, "old-session") {
		t.Fatalf("cookie not replaced: ok=%v cookie=%q err=%v", ok, cookie, err)
	}

	source, found, err := env.srv.lookupSource(ctx, "src-existing")
	if err != nil || !found {
		t.Fatalf("lookup source: found=%v err=%v", found, err)
	}
	if source.QuarkAccountName != updated.AccountName || source.Name != "我的夸克" ||
		source.QuarkFolderFID != "folder-1" || source.QuarkFolderPath != "/华语" || source.TrackCount != 2 {
		t.Fatalf("unexpected updated source row: %+v", source)
	}
}

func TestQuarkCookiePushErrors(t *testing.T) {
	env, _ := newQuarkMockEnv(t)

	resp, data := doRequest(t, env, http.MethodPost, "/api/v1/sources/quark/cookie", "",
		`{"cookie":"__pus=mock-session"}`)
	expectError(t, resp, data, http.StatusUnauthorized, errUnauthorized)

	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/sources/quark/cookie", env.token,
		`{"cookie":"   "}`)
	expectError(t, resp, data, http.StatusBadRequest, errValidation)

	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/sources/quark/cookie", env.token,
		`{"cookie":"__pus=wrong-session"}`)
	expectError(t, resp, data, http.StatusUnprocessableEntity, errSourceAuthFailed)

	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/sources/quark/cookie", env.token,
		`{"cookie":"__pus=mock-session","source_id":"src-missing"}`)
	expectError(t, resp, data, http.StatusNotFound, errSourceNotFound)
}

func TestWebUIStaticAndAuthIsolation(t *testing.T) {
	env := newTestEnv(t)

	assetCases := []struct {
		path        string
		contentType string
	}{
		{"/", "text/html"},
		{"/index.html", "text/html"},
		{"/style.css", "text/css"},
		{"/app.js", "javascript"},
		{"/favicon.svg", "image/svg+xml"},
		{"/assets/qrcode.js", "javascript"},
	}
	for _, tc := range assetCases {
		req, err := http.NewRequest(http.MethodGet, env.http.URL+tc.path, nil)
		if err != nil {
			t.Fatalf("new request %s: %v", tc.path, err)
		}
		resp, err := env.http.Client().Do(req)
		if err != nil {
			t.Fatalf("GET %s: %v", tc.path, err)
		}
		body, _ := io.ReadAll(resp.Body)
		_ = resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			t.Fatalf("GET %s status = %d, want 200; body=%s", tc.path, resp.StatusCode, string(body))
		}
		if ct := resp.Header.Get("Content-Type"); !strings.Contains(ct, tc.contentType) {
			t.Fatalf("GET %s Content-Type = %q, want contains %q", tc.path, ct, tc.contentType)
		}
		if tc.path == "/" || tc.path == "/index.html" {
			if cc := resp.Header.Get("Cache-Control"); cc != "no-cache" {
				t.Fatalf("GET %s Cache-Control = %q, want no-cache", tc.path, cc)
			}
			text := string(body)
			if !strings.Contains(text, "听屿") || !strings.Contains(strings.ToLower(text), "tingyu") {
				t.Fatalf("GET %s body missing Tingyu title marker", tc.path)
			}
		}
	}

	// HEAD on the shell returns headers without a body.
	req, _ := http.NewRequest(http.MethodHead, env.http.URL+"/", nil)
	resp, err := env.http.Client().Do(req)
	if err != nil {
		t.Fatalf("HEAD /: %v", err)
	}
	headBody, _ := io.ReadAll(resp.Body)
	_ = resp.Body.Close()
	if resp.StatusCode != http.StatusOK || len(headBody) != 0 {
		t.Fatalf("HEAD / status=%d bodyLen=%d, want 200/0", resp.StatusCode, len(headBody))
	}
	if !strings.Contains(resp.Header.Get("Content-Type"), "text/html") {
		t.Fatalf("HEAD / Content-Type = %q", resp.Header.Get("Content-Type"))
	}

	// API endpoints keep strict Bearer auth.
	resp, data := doRequest(t, env, http.MethodGet, "/api/v1/info", "", "")
	expectError(t, resp, data, http.StatusUnauthorized, errUnauthorized)

	// Non-GET requests to the shell still require auth, then return JSON 405.
	resp, data = doRequest(t, env, http.MethodPost, "/", "", "")
	expectError(t, resp, data, http.StatusUnauthorized, errUnauthorized)
	resp, data = doRequest(t, env, http.MethodPost, "/", env.token, "")
	expectError(t, resp, data, http.StatusMethodNotAllowed, errMethodNotAllowed)

	// Unknown /api paths return JSON 404, never the HTML shell.
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/nonexistent", env.token, "")
	expectError(t, resp, data, http.StatusNotFound, errNotFound)
	if !strings.Contains(resp.Header.Get("Content-Type"), "application/json") {
		t.Fatalf("unknown api Content-Type = %q, want application/json", resp.Header.Get("Content-Type"))
	}
	if strings.Contains(strings.ToLower(string(data)), "<!doctype html") {
		t.Fatalf("unknown api fell back to HTML shell: %s", string(data))
	}

	// Static shell paths do not expose any data without auth beyond the shell;
	// arbitrary non-static paths still need auth.
	resp, data = doRequest(t, env, http.MethodGet, "/unknown-page", "", "")
	expectError(t, resp, data, http.StatusUnauthorized, errUnauthorized)
}

// --- Multi-source enrich & manual metadata editing ---------------------

type stubSearcher struct {
	name  string
	hitFn func(metadata.SearchQuery) metadata.Candidate
}

func (s *stubSearcher) Name() string { return s.name }

func (s *stubSearcher) Search(_ context.Context, query metadata.SearchQuery, _ int) ([]metadata.Candidate, error) {
	if s.hitFn == nil {
		return nil, nil
	}
	hit := s.hitFn(query)
	if hit.Title == "" {
		return nil, nil
	}
	if hit.Provider == "" {
		hit.Provider = s.name
	}
	return []metadata.Candidate{hit}, nil
}

type stubLyricsProvider struct {
	name string
	text string
}

func (p *stubLyricsProvider) Name() string { return p.name }

func (p *stubLyricsProvider) Lyrics(context.Context, metadata.LyricsQuery, *metadata.Candidate) (string, error) {
	return p.text, nil
}

func testCoverServer(t *testing.T) *httptest.Server {
	t.Helper()
	img := image.NewRGBA(image.Rect(0, 0, 12, 12))
	for y := 0; y < 12; y++ {
		for x := 0; x < 12; x++ {
			img.SetRGBA(x, y, color.RGBA{R: 220, G: 60, B: 80, A: 255})
		}
	}
	var buf bytes.Buffer
	if err := png.Encode(&buf, img); err != nil {
		t.Fatal(err)
	}
	data := buf.Bytes()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "image/png")
		_, _ = w.Write(data)
	}))
	t.Cleanup(server.Close)
	return server
}

func installStubEnricher(env *testEnv, coverURL string, lyrics string) {
	enricher := env.srv.enricher
	enricher.Primary = &stubSearcher{
		name: "qqmusic",
		hitFn: func(query metadata.SearchQuery) metadata.Candidate {
			return metadata.Candidate{
				Title:    query.Title,
				Artist:   "周杰伦",
				Album:    "叶惠美",
				CoverURL: coverURL,
			}
		},
	}
	enricher.Fallback = nil
	enricher.Lyrics = &stubLyricsProvider{name: "lrclib", text: lyrics}
	enricher.FallbackLyrics = nil
	enricher.Cover = nil
	enricher.MoreLyrics = nil
	enricher.SetAI(nil)
}

func TestMultiSourceEnrichTrackWithoutAI(t *testing.T) {
	env := newTestEnv(t)
	media := createTestMedia(t)
	_, _ = scanTestLibrary(t, env, media)
	tracks := tracksByTitle(t, env)
	trackB := tracks[media.wavTitle]

	// A remote-style row: placeholder tags, no cover and no lyrics.
	resp, data := doRequest(t, env, http.MethodPatch, "/api/v1/tracks/"+url.PathEscape(trackB.ID), env.token,
		`{"artist":"未知艺术家","album":"未知专辑"}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("patch placeholders status=%d body=%s", resp.StatusCode, data)
	}

	coverSrv := testCoverServer(t)
	installStubEnricher(env, coverSrv.URL+"/cover.png", "[00:01.00]多源歌词")

	// Default AI settings are disabled: the endpoint must work without AI.
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/tracks/"+url.PathEscape(trackB.ID)+"/enrich", env.token, `{}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("enrich status=%d body=%s", resp.StatusCode, data)
	}
	var body struct {
		Track  trackJSON        `json:"track"`
		Result enrichResultJSON `json:"result"`
	}
	decodeJSON(t, data, &body)
	if !body.Result.Changed || body.Result.Offline || body.Result.Skipped {
		t.Fatalf("unexpected result: %+v", body.Result)
	}
	if body.Result.Fields.Artist != "周杰伦" || body.Result.Fields.Album != "叶惠美" ||
		body.Result.Fields.Lyrics != "[00:01.00]多源歌词" || body.Result.Fields.CoverArtPath == "" {
		t.Fatalf("unexpected fields: %+v", body.Result.Fields)
	}
	if len(body.Result.Sources) == 0 || body.Result.Sources[0] != "qqmusic" {
		t.Fatalf("sources = %v", body.Result.Sources)
	}
	if body.Track.Artist != "周杰伦" || body.Track.Album != "叶惠美" ||
		body.Track.Lyrics != "[00:01.00]多源歌词" || body.Track.CoverArtPath == "" ||
		body.Track.CoverArtURL != coverSrv.URL+"/cover.png" {
		t.Fatalf("updated track = %+v", body.Track)
	}
	resp, data = doRequest(t, env, http.MethodGet, "/api/v1/tracks/"+url.PathEscape(trackB.ID)+"/cover", env.token, "")
	if resp.StatusCode != http.StatusOK || len(data) == 0 {
		t.Fatalf("cover after enrich status=%d len=%d body=%s", resp.StatusCode, len(data), data)
	}
}

func TestMultiSourceEnrichBatchJob(t *testing.T) {
	env := newTestEnv(t)
	media := createTestMedia(t)
	sourceID, _ := scanTestLibrary(t, env, media)
	tracks := tracksByTitle(t, env)
	for _, title := range []string{media.flacTitle, media.wavTitle} {
		id := tracks[title].ID
		resp, data := doRequest(t, env, http.MethodPatch, "/api/v1/tracks/"+url.PathEscape(id), env.token,
			`{"artist":"未知艺术家","album":"未知专辑"}`)
		if resp.StatusCode != http.StatusOK {
			t.Fatalf("patch %s status=%d body=%s", title, resp.StatusCode, data)
		}
	}

	// Negative limit is rejected.
	resp, data := doRequest(t, env, http.MethodPost, "/api/v1/enrich/batch", env.token, `{"limit":-1}`)
	expectError(t, resp, data, http.StatusBadRequest, errValidation)

	// A queued enrich_batch job blocks a second request.
	blocker, reqErr := env.srv.jobs.create("enrich_batch", nil)
	if reqErr != nil {
		t.Fatalf("create blocker: %+v", reqErr)
	}
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/enrich/batch", env.token, `{}`)
	expectError(t, resp, data, http.StatusConflict, errJobConflict)
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/jobs/"+url.PathEscape(blocker.id)+"/cancel", env.token, "")
	if resp.StatusCode != http.StatusAccepted {
		t.Fatalf("cancel blocker status=%d body=%s", resp.StatusCode, data)
	}

	coverSrv := testCoverServer(t)
	installStubEnricher(env, coverSrv.URL+"/cover.png", "[00:01.00]批量歌词")

	body := fmt.Sprintf(`{"limit":0,"source_id":%q}`, sourceID)
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/enrich/batch", env.token, body)
	if resp.StatusCode != http.StatusAccepted {
		t.Fatalf("enrich batch status=%d body=%s", resp.StatusCode, data)
	}
	var started struct {
		Job testJob `json:"job"`
	}
	decodeJSON(t, data, &started)
	if started.Job.Type != "enrich_batch" || started.Job.ID == "" || started.Job.Status != jobQueued {
		t.Fatalf("unexpected start job: %+v", started.Job)
	}
	finished := pollJob(t, env, started.Job.ID)
	if finished.Status != jobSucceeded {
		t.Fatalf("batch status=%q error=%+v result=%s", finished.Status, finished.Error, string(finished.Result))
	}
	if finished.Progress.Total != 2 || finished.Progress.Done != 2 {
		t.Fatalf("progress = %+v", finished.Progress)
	}
	var result enrichBatchResultJSON
	if err := json.Unmarshal(finished.Result, &result); err != nil {
		t.Fatalf("batch result: %v (%s)", err, string(finished.Result))
	}
	if result.Total != 2 || result.Attempted != 2 || result.Changed != 2 ||
		result.Covers != 1 || result.Lyrics != 2 || result.Failed != 0 || result.Skipped != 0 {
		t.Fatalf("unexpected batch result: %+v", result)
	}
	if !strings.Contains(result.Message, "共处理 2 首，补全 2 首") {
		t.Fatalf("message = %q", result.Message)
	}
	after := tracksByTitle(t, env)
	for _, title := range []string{media.flacTitle, media.wavTitle} {
		track := after[title]
		if track.Artist != "周杰伦" || track.Album != "叶惠美" {
			t.Fatalf("track %s not enriched: %+v", title, track)
		}
	}
	if after[media.wavTitle].CoverArtPath == "" {
		t.Fatalf("missing cover was not fetched: %+v", after[media.wavTitle])
	}
}

func TestPatchTrackMetadata(t *testing.T) {
	env := newTestEnv(t)
	media := createTestMedia(t)
	_, _ = scanTestLibrary(t, env, media)
	track := tracksByTitle(t, env)[media.flacTitle]
	if track.CoverArtPath == "" {
		t.Fatalf("fixture track has no embedded cover: %+v", track)
	}
	coverSrv := testCoverServer(t)
	coverURL := coverSrv.URL + "/manual.png"
	path := "/api/v1/tracks/" + url.PathEscape(track.ID)

	resp, data := doRequest(t, env, http.MethodPatch, path, env.token,
		fmt.Sprintf(`{"title":" 晴天 ","artist":"周杰伦","album":"叶惠美","cover_art_url":%q}`, coverURL))
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("patch status=%d body=%s", resp.StatusCode, data)
	}
	var updated trackJSON
	decodeJSON(t, data, &updated)
	if updated.Title != "晴天" || updated.Artist != "周杰伦" || updated.Album != "叶惠美" {
		t.Fatalf("patched metadata = %+v", updated)
	}
	if updated.CoverArtURL != coverURL || updated.CoverArtPath != "" {
		t.Fatalf("cover fields = path %q url %q", updated.CoverArtPath, updated.CoverArtURL)
	}

	// The cover endpoint follows the external URL once the stale cached path is gone.
	client := &http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	req, err := http.NewRequest(http.MethodGet, env.http.URL+path+"/cover", nil)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+env.token)
	coverResp, err := client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	_ = coverResp.Body.Close()
	if coverResp.StatusCode != http.StatusFound || coverResp.Header.Get("Location") != coverURL {
		t.Fatalf("cover redirect status=%d location=%q", coverResp.StatusCode, coverResp.Header.Get("Location"))
	}

	// Partial patch keeps the other fields; clearing the URL leaves an empty URL.
	resp, data = doRequest(t, env, http.MethodPatch, path, env.token, `{"artist":"新歌手"}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("partial patch status=%d body=%s", resp.StatusCode, data)
	}
	decodeJSON(t, data, &updated)
	if updated.Artist != "新歌手" || updated.Title != "晴天" || updated.Album != "叶惠美" || updated.CoverArtURL != coverURL {
		t.Fatalf("partial patch = %+v", updated)
	}
	resp, data = doRequest(t, env, http.MethodPatch, path, env.token, `{"cover_art_url":""}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("clear cover url status=%d body=%s", resp.StatusCode, data)
	}
	decodeJSON(t, data, &updated)
	if updated.CoverArtURL != "" {
		t.Fatalf("cover url not cleared: %q", updated.CoverArtURL)
	}

	resp, data = doRequest(t, env, http.MethodPatch, path, env.token, `{"title":"   "}`)
	expectError(t, resp, data, http.StatusBadRequest, errValidation)
	resp, data = doRequest(t, env, http.MethodPatch, "/api/v1/tracks/"+url.PathEscape("missing::/nope"), env.token, `{"artist":"x"}`)
	expectError(t, resp, data, http.StatusNotFound, errTrackNotFound)
}

func TestWebDAVSourceInputValidation(t *testing.T) {
	env := newTestEnv(t)
	cases := []struct {
		name string
		body string
	}{
		{"userinfo", `{"name":"dav","url":"https://user:password@dav.example.com/dav/","username":"user","password":"pw"}`},
		{"query", `{"name":"dav","url":"https://dav.example.com/dav/?next=/x","username":"user","password":"pw"}`},
		{"fragment", `{"name":"dav","url":"https://dav.example.com/dav/#frag","username":"user","password":"pw"}`},
		{"absolute_root_path", `{"name":"dav","url":"https://dav.example.com/dav/","username":"user","password":"pw","root_path":"https://evil.example.com/steal/"}`},
		{"scheme_relative_root_path", `{"name":"dav","url":"https://dav.example.com/dav/","username":"user","password":"pw","root_path":"//evil.example.com/steal/"}`},
	}
	for _, tc := range cases {
		resp, data := doRequest(t, env, http.MethodPost, "/api/v1/sources/webdav", env.token, tc.body)
		if resp.StatusCode != http.StatusBadRequest {
			t.Errorf("%s: status=%d body=%s, want 400", tc.name, resp.StatusCode, data)
			continue
		}
		expectError(t, resp, data, http.StatusBadRequest, errValidation)
	}
}

func TestLocalSourcePathPolicy(t *testing.T) {
	env := newTestEnv(t)
	// Without TINGYU_MUSIC_DIRS system directories are refused.
	resp, data := doRequest(t, env, http.MethodPost, "/api/v1/sources/local", env.token, `{"name":"etc","path":"/etc"}`)
	expectError(t, resp, data, http.StatusBadRequest, errValidation)
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/sources/local", env.token, `{"name":"root","path":"/"}`)
	expectError(t, resp, data, http.StatusBadRequest, errValidation)

	// With TINGYU_MUSIC_DIRS only that directory (or a child) is allowed.
	allowed := t.TempDir()
	child := filepath.Join(allowed, "music")
	if err := os.MkdirAll(child, 0o755); err != nil {
		t.Fatal(err)
	}
	outside := t.TempDir()
	env.srv.cfg.MusicDirs = []string{allowed}
	if err := env.srv.validateLocalSourcePath(child); err != nil {
		t.Fatalf("child of allowed dir rejected: %v", err)
	}
	if err := env.srv.validateLocalSourcePath(outside); err == nil {
		t.Fatal("outside dir accepted under TINGYU_MUSIC_DIRS")
	}
	// A symlink inside the allowed dir pointing outside must also be rejected.
	escape := filepath.Join(allowed, "escape")
	if err := os.Symlink(outside, escape); err == nil {
		if err := env.srv.validateLocalSourcePath(escape); err == nil {
			t.Fatal("symlink escaping TINGYU_MUSIC_DIRS accepted")
		}
	}
	resp, data = doRequest(t, env, http.MethodPost, "/api/v1/sources/local", env.token, fmt.Sprintf(`{"name":"out","path":%q}`, outside))
	expectError(t, resp, data, http.StatusBadRequest, errValidation)
}

func TestHealthHeadAndWebSecurityHeaders(t *testing.T) {
	env := newTestEnv(t)
	req, err := http.NewRequest(http.MethodHead, env.http.URL+"/api/v1/health", nil)
	if err != nil {
		t.Fatal(err)
	}
	resp, err := env.http.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	_ = resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("HEAD health status = %d, want 200", resp.StatusCode)
	}

	webResp, err := env.http.Client().Get(env.http.URL + "/")
	if err != nil {
		t.Fatal(err)
	}
	_ = webResp.Body.Close()
	if webResp.StatusCode != http.StatusOK {
		t.Fatalf("GET / status = %d", webResp.StatusCode)
	}
	csp := webResp.Header.Get("Content-Security-Policy")
	if !strings.Contains(csp, "default-src 'self'") || !strings.Contains(csp, "script-src 'self'") || !strings.Contains(csp, "frame-ancestors 'none'") || !strings.Contains(csp, "img-src 'self' http: https: data:") || !strings.Contains(csp, "media-src 'self'") {
		t.Fatalf("unexpected CSP: %q", csp)
	}
	if webResp.Header.Get("Referrer-Policy") != "no-referrer" || webResp.Header.Get("X-Frame-Options") != "DENY" {
		t.Fatalf("security headers = referrer %q frame %q", webResp.Header.Get("Referrer-Policy"), webResp.Header.Get("X-Frame-Options"))
	}
}

func TestPatchTrackRejectsNonHTTPSCoverURL(t *testing.T) {
	env := newTestEnv(t)
	media := createTestMedia(t)
	_, _ = scanTestLibrary(t, env, media)
	track := tracksByTitle(t, env)[media.flacTitle]
	path := "/api/v1/tracks/" + url.PathEscape(track.ID)
	for _, body := range []string{
		`{"cover_art_url":"javascript:alert(1)"}`,
		`{"cover_art_url":"file:///etc/passwd"}`,
		`{"cover_art_url":"//evil.example.com/x.png"}`,
		`{"cover_art_url":"not a url"}`,
	} {
		resp, data := doRequest(t, env, http.MethodPatch, path, env.token, body)
		expectError(t, resp, data, http.StatusBadRequest, errValidation)
	}
	resp, data := doRequest(t, env, http.MethodPatch, path, env.token, `{"cover_art_url":"https://example.com/cover.png"}`)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("valid https cover status=%d body=%s", resp.StatusCode, data)
	}
}

func TestGracefulShutdownCancelsActiveStreamQuickly(t *testing.T) {
	env := newTestEnv(t)
	upstreamStarted := make(chan struct{})
	upstreamDone := make(chan struct{})
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		close(upstreamStarted)
		w.Header().Set("Content-Type", "audio/wav")
		w.WriteHeader(http.StatusOK)
		if flusher, ok := w.(http.Flusher); ok {
			flusher.Flush()
		}
		<-r.Context().Done()
		close(upstreamDone)
	}))
	defer upstream.Close()

	ctx := context.Background()
	lib := env.srv.Library()
	sourceID := "src-shutdown-stream"
	if err := lib.UpsertSource(ctx, library.Source{
		ID: sourceID, Name: "remote", Kind: sources.KindWebDAV,
		WebDAVURL: upstream.URL + "/dav/", WebDAVUsername: "user", SyncStatus: "ok",
	}); err != nil {
		t.Fatalf("UpsertSource: %v", err)
	}
	if err := env.srv.creds.SetWebDAVPassword(sourceID, "pw"); err != nil {
		t.Fatalf("SetWebDAVPassword: %v", err)
	}
	trackURL := upstream.URL + "/dav/slow.wav"
	if _, err := lib.MergeScan(ctx, sourceID, []library.ScannedTrack{{
		FilePathOrURL: trackURL, Title: "Slow", Artist: "A", Album: "B", FileFormat: "wav",
	}}, false); err != nil {
		t.Fatalf("MergeScan: %v", err)
	}
	trackID := library.TrackID(sourceID, trackURL)

	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	httpServer := &http.Server{
		Handler:     env.srv.Handler(),
		BaseContext: func(net.Listener) context.Context { return env.srv.Context() },
	}
	go func() { _ = httpServer.Serve(listener) }()

	streamDone := make(chan struct{})
	go func() {
		defer close(streamDone)
		req, err := http.NewRequest(http.MethodGet, "http://"+listener.Addr().String()+
			"/api/v1/tracks/"+url.PathEscape(trackID)+"/stream?token="+testToken, nil)
		if err != nil {
			return
		}
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			return
		}
		_, _ = io.Copy(io.Discard, resp.Body)
		_ = resp.Body.Close()
	}()
	select {
	case <-upstreamStarted:
	case <-time.After(3 * time.Second):
		t.Fatal("upstream stream request did not start")
	}

	started := time.Now()
	env.srv.Cancel()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	shutdownErr := httpServer.Shutdown(shutdownCtx)
	cancel()
	if shutdownErr != nil {
		_ = httpServer.Close()
		t.Fatalf("http Shutdown: %v", shutdownErr)
	}
	if err := env.srv.Close(); err != nil {
		t.Fatalf("server Close: %v", err)
	}
	elapsed := time.Since(started)
	if elapsed > 3*time.Second {
		t.Fatalf("shutdown took %v, want <= 3s", elapsed)
	}
	select {
	case <-upstreamDone:
	case <-time.After(2 * time.Second):
		t.Fatal("upstream request was not cancelled by shutdown")
	}
	select {
	case <-streamDone:
	case <-time.After(2 * time.Second):
		t.Fatal("client stream did not finish after shutdown")
	}
}
