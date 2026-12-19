package server

import (
	"encoding/json"
	"errors"
	"io"
	"math"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
)

// Error codes are the stable machine-readable codes of docs/server-api.md.
const (
	errInvalidRequest       = "invalid_request"
	errValidation           = "validation_error"
	errInvalidOrder         = "invalid_order"
	errUnauthorized         = "unauthorized"
	errForbidden            = "forbidden"
	errReadOnly             = "read_only"
	errNotFound             = "not_found"
	errTrackNotFound        = "track_not_found"
	errPlaylistNotFound     = "playlist_not_found"
	errSourceNotFound       = "source_not_found"
	errCoverNotFound        = "cover_not_found"
	errJobNotFound          = "job_not_found"
	errSessionNotFound      = "session_not_found"
	errTrackFileMissing     = "track_file_missing"
	errPlaylistTrackMissing = "playlist_track_not_found"
	errMethodNotAllowed     = "method_not_allowed"
	errLyricsConflict       = "lyrics_conflict"
	errJobConflict          = "job_conflict"
	errScanInProgress       = "scan_in_progress"
	errJobNotRunning        = "job_not_running"
	errPayloadTooLarge      = "payload_too_large"
	errRangeNotSatisfiable  = "range_not_satisfiable"
	errSourceAuthFailed     = "source_auth_failed"
	errAINotConfigured      = "ai_not_configured"
	errAINotRecognized      = "ai_not_recognized"
	errSourceRateLimited    = "source_rate_limited"
	errInternal             = "internal_error"
	errUpstream             = "upstream_error"
	errSourceUnreachable    = "source_unreachable"
	errScanFailed           = "scan_failed"
	errLibraryUnavailable   = "library_unavailable"
	errUpstreamTimeout      = "upstream_timeout"
)

type errorBody struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

type errorEnvelope struct {
	Error errorBody `json:"error"`
}

// writeJSON writes a JSON response. For HEAD requests the headers are sent
// without a body.
func writeJSON(w http.ResponseWriter, r *http.Request, status int, payload any) {
	data, err := json.Marshal(payload)
	if err != nil {
		data = []byte(`{"error":{"code":"internal_error","message":"响应编码失败"}}`)
		status = http.StatusInternalServerError
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Content-Length", strconv.Itoa(len(data)))
	w.WriteHeader(status)
	if r == nil || r.Method != http.MethodHead {
		_, _ = w.Write(data)
	}
}

// writeError writes the unified error envelope.
func writeError(w http.ResponseWriter, r *http.Request, status int, code, message string) {
	writeJSON(w, r, status, errorEnvelope{Error: errorBody{Code: code, Message: message}})
}

var errBodyTooLarge = errors.New("request body too large")

// readBody reads at most limit bytes; an over-limit body reports errBodyTooLarge.
func readBody(r *http.Request, limit int64) ([]byte, error) {
	data, err := io.ReadAll(io.LimitReader(r.Body, limit+1))
	if err != nil {
		return nil, err
	}
	if int64(len(data)) > limit {
		return nil, errBodyTooLarge
	}
	return data, nil
}

// decodeJSONInto decodes a JSON request body, ignoring unknown fields. When
// allowEmpty is true a missing/blank body is accepted and leaves dst untouched.
func decodeJSONInto(r *http.Request, dst any, allowEmpty bool) error {
	const maxJSONBody = 1 << 20
	data, err := readBody(r, maxJSONBody)
	if err != nil {
		return err
	}
	if len(strings.TrimSpace(string(data))) == 0 {
		if allowEmpty {
			return nil
		}
		return io.EOF
	}
	if err := json.Unmarshal(data, dst); err != nil {
		return err
	}
	return nil
}

// parseLimitOffset parses the shared pagination parameters.
func parseLimitOffset(r *http.Request, defaultLimit, maxLimit int) (int, int, *requestError) {
	limit := defaultLimit
	if raw := r.URL.Query().Get("limit"); raw != "" {
		value, err := strconv.Atoi(raw)
		if err != nil {
			return 0, 0, &requestError{http.StatusBadRequest, errInvalidRequest, "limit 必须是整数"}
		}
		if value < 1 || value > maxLimit {
			return 0, 0, &requestError{http.StatusBadRequest, errValidation, "limit 必须在 1 到 " + strconv.Itoa(maxLimit) + " 之间"}
		}
		limit = value
	}
	offset := 0
	if raw := r.URL.Query().Get("offset"); raw != "" {
		value, err := strconv.Atoi(raw)
		if err != nil {
			return 0, 0, &requestError{http.StatusBadRequest, errInvalidRequest, "offset 必须是整数"}
		}
		if value < 0 {
			return 0, 0, &requestError{http.StatusBadRequest, errValidation, "offset 必须是非负整数"}
		}
		offset = value
	}
	return limit, offset, nil
}

// parseBoolQuery parses an optional boolean query parameter.
func parseBoolQuery(r *http.Request, name string) (bool, *requestError) {
	raw := strings.TrimSpace(r.URL.Query().Get(name))
	if raw == "" {
		return false, nil
	}
	value, err := strconv.ParseBool(raw)
	if err != nil {
		return false, &requestError{http.StatusBadRequest, errInvalidRequest, name + " 必须是布尔值"}
	}
	return value, nil
}

func parsePositiveInt(raw string, min, max int) (int, error) {
	value, err := strconv.Atoi(strings.TrimSpace(raw))
	if err != nil || value < min || value > max {
		return 0, errors.New("out of range")
	}
	return value, nil
}

func writeJSONDecodeError(w http.ResponseWriter, r *http.Request, err error) {
	if err == errBodyTooLarge {
		writeError(w, r, http.StatusRequestEntityTooLarge, errPayloadTooLarge, "请求体过大")
		return
	}
	writeError(w, r, http.StatusBadRequest, errInvalidRequest, "请求体不是有效的 JSON")
}

type requestError struct {
	status  int
	code    string
	message string
}

func (e *requestError) write(w http.ResponseWriter, r *http.Request) {
	writeError(w, r, e.status, e.code, e.message)
}

func badValidation(message string) *requestError {
	return &requestError{http.StatusBadRequest, errValidation, message}
}

func badRequest(message string) *requestError {
	return &requestError{http.StatusBadRequest, errInvalidRequest, message}
}

// --- JSON models ------------------------------------------------------

func formatTime(t time.Time) string {
	if t.IsZero() {
		return ""
	}
	return t.UTC().Format(time.RFC3339Nano)
}

func timePtr(t time.Time) *string {
	if t.IsZero() {
		return nil
	}
	value := formatTime(t)
	return &value
}

func durationMs(d time.Duration) int64 {
	return int64(math.Round(float64(d) / float64(time.Millisecond)))
}

type trackJSON struct {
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
	Lyrics       string  `json:"lyrics"`
	IsFavorite   bool    `json:"is_favorite"`
	DateAdded    string  `json:"date_added"`
	PlayCount    int64   `json:"play_count"`
	LastPlayedAt *string `json:"last_played_at"`
}

func trackJSONOf(t library.Track, includeLyrics bool) trackJSON {
	lyrics := ""
	if includeLyrics {
		lyrics = t.Lyrics
	}
	return trackJSON{
		ID:           t.ID,
		SourceID:     t.SourceID,
		Title:        t.Title,
		Artist:       t.Artist,
		Album:        t.Album,
		DurationMs:   durationMs(t.Duration),
		TrackNumber:  t.TrackNumber,
		DiscNumber:   t.DiscNumber,
		Year:         t.Year,
		Genre:        t.Genre,
		Bitrate:      t.Bitrate,
		SampleRate:   t.SampleRate,
		FileFormat:   t.FileFormat,
		FilePath:     t.FilePath,
		FileSize:     t.FileSize,
		LastModified: timePtr(t.LastModified),
		CoverArtPath: t.CoverArtPath,
		CoverArtURL:  t.CoverArtURL,
		Lyrics:       lyrics,
		IsFavorite:   t.IsFavorite,
		DateAdded:    formatTime(t.DateAdded),
		PlayCount:    t.PlayCount,
		LastPlayedAt: timePtr(t.LastPlayedAt),
	}
}

func tracksJSONOf(tracks []library.Track, includeLyrics bool) []trackJSON {
	out := make([]trackJSON, 0, len(tracks))
	for _, track := range tracks {
		out = append(out, trackJSONOf(track, includeLyrics))
	}
	return out
}

type pageEnvelope[T any] struct {
	Items  []T `json:"items"`
	Total  int `json:"total"`
	Limit  int `json:"limit"`
	Offset int `json:"offset"`
}

type albumJSON struct {
	Name         string  `json:"name"`
	Artist       string  `json:"artist"`
	Year         int     `json:"year"`
	TrackCount   int     `json:"track_count"`
	DurationMs   int64   `json:"duration_ms"`
	CoverArtPath string  `json:"cover_art_path"`
	CoverTrackID *string `json:"cover_track_id"`
}

type artistJSON struct {
	Name         string  `json:"name"`
	TrackCount   int     `json:"track_count"`
	AlbumCount   int     `json:"album_count"`
	DurationMs   int64   `json:"duration_ms"`
	CoverArtPath string  `json:"cover_art_path"`
	CoverTrackID *string `json:"cover_track_id"`
}

type playlistJSON struct {
	ID         string `json:"id"`
	Name       string `json:"name"`
	CreatedAt  string `json:"created_at"`
	TrackCount int    `json:"track_count"`
}

func playlistJSONOf(p library.Playlist) playlistJSON {
	return playlistJSON{
		ID:         p.ID,
		Name:       p.Name,
		CreatedAt:  formatTime(p.CreatedAt),
		TrackCount: p.TrackCount,
	}
}

type sourceJSON struct {
	ID               string  `json:"id"`
	Name             string  `json:"name"`
	Kind             string  `json:"kind"`
	LocalFolderPath  string  `json:"local_folder_path"`
	WebDAVURL        string  `json:"webdav_url"`
	WebDAVUsername   string  `json:"webdav_username"`
	WebDAVRootPath   string  `json:"webdav_root_path"`
	QuarkFolderFID   string  `json:"quark_folder_fid"`
	QuarkFolderPath  string  `json:"quark_folder_path"`
	QuarkAccountName string  `json:"quark_account_name"`
	SyncStatus       string  `json:"sync_status"`
	LastSyncedAt     *string `json:"last_synced_at"`
	TrackCount       int64   `json:"track_count"`
}

func sourceJSONOf(s library.Source) sourceJSON {
	return sourceJSON{
		ID:               s.ID,
		Name:             s.Name,
		Kind:             s.Kind,
		LocalFolderPath:  s.LocalFolderPath,
		WebDAVURL:        s.WebDAVURL,
		WebDAVUsername:   s.WebDAVUsername,
		WebDAVRootPath:   s.WebDAVRootPath,
		QuarkFolderFID:   s.QuarkFolderFID,
		QuarkFolderPath:  s.QuarkFolderPath,
		QuarkAccountName: s.QuarkAccountName,
		SyncStatus:       s.SyncStatus,
		LastSyncedAt:     timePtr(s.LastSyncedAt),
		TrackCount:       s.TrackCount,
	}
}
