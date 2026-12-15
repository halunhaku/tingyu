// Package metadata is the M5 enrichment pipeline: four public metadata sources
// (QQ 音乐, 网易云音乐, iTunes, LRCLIB), OpenCC traditional→simplified lyrics,
// and an optional OpenAI-compatible AI fallback for file names no source can
// resolve.
//
// It is a translation of app/lib/sources/scraper/* (plan §2.4 #32/#33): the
// same search→detail→lyrics steps, the same placeholder rules, the same
// best-effort contract. Nothing here touches the database or the filesystem;
// internal/enrich writes the results back.
//
// Every source is optional at construction time. A source that needs an API
// key (only the AI does) is configured at run time and skipped silently when
// it is missing — plan §6 M5: "若某个源需要密钥/账号，做成可配置并在缺失时静默跳过".
package metadata

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"

	"github.com/halunhaku/tingyu/client/internal/titleparse"
)

// Placeholders the library schema uses for unknown metadata (merge.go).
const (
	UnknownArtist = "未知艺术家"
	UnknownAlbum  = "未知专辑"
	WebDAVAlbum   = "WebDAV 曲库"
	QuarkAlbum    = "夸克曲库"
)

// DefaultTimeout bounds one upstream request. The Flutter providers use 8–15 s.
const DefaultTimeout = 12 * time.Second

// maxBody bounds one JSON response.
const maxBody = 4 << 20

// Candidate is one search hit, in a shape the sources share.
type Candidate struct {
	Provider string
	Title    string
	Artist   string
	Album    string
	CoverURL string
	SourceID string
	Duration time.Duration
}

// MatchesTitle is the old client's loose rule — either title contains the
// other, so "夜曲" matches "夜曲 (Live)" — but judged on the normalized forms:
// HTML entities decoded, punctuation and case ignored, a "(feat. ...)" credit
// and a purely Latin parenthetical subtitle dropped. It answers "could these be
// the same song"; ScoreCandidate answers "which of them is the recording".
func (c Candidate) MatchesTitle(other string) bool {
	_, ok := titleCandidateScore(other, c.Title)
	return ok
}

// SearchQuery is what the user (or the library) is looking for.
type SearchQuery struct {
	Title  string
	Artist string
	Album  string
}

// LyricsQuery is the LRCLIB-style lookup: title, artist, album and duration.
type LyricsQuery struct {
	Title    string
	Artist   string
	Album    string
	Duration time.Duration
}

// Searcher finds candidate tracks.
type Searcher interface {
	Name() string
	Search(ctx context.Context, query SearchQuery, limit int) ([]Candidate, error)
}

// LyricsProvider fetches an LRC/plain lyric document.
type LyricsProvider interface {
	Name() string
	Lyrics(ctx context.Context, query LyricsQuery, candidate *Candidate) (string, error)
}

// CoverLookup finds a cover URL for an album (iTunes' API is album-shaped).
type CoverLookup interface {
	Name() string
	CoverURL(ctx context.Context, query SearchQuery) (string, error)
}

// UpstreamError describes one failed request. Network marks a failure that
// never reached the server — what the UI calls "offline" and swallows.
type UpstreamError struct {
	Provider string
	URL      string
	Status   int
	Network  bool
	Err      error
}

func (e *UpstreamError) Error() string {
	if e.Status != 0 {
		return fmt.Sprintf("%s: %s: HTTP %d", e.Provider, e.URL, e.Status)
	}
	if e.Err != nil {
		return fmt.Sprintf("%s: %s: %v", e.Provider, e.URL, e.Err)
	}
	return fmt.Sprintf("%s: %s: failed", e.Provider, e.URL)
}

func (e *UpstreamError) Unwrap() error { return e.Err }

// IsNetwork reports whether err is a failure that never reached the upstream.
func IsNetwork(err error) bool {
	var upstream *UpstreamError
	if errors.As(err, &upstream) {
		return upstream.Network
	}
	return false
}

// HTTP is the shared client of the sources. A nil Client uses a 12 s default.
type HTTP struct {
	Client *http.Client
	UA     string
}

func (h *HTTP) client() *http.Client {
	if h != nil && h.Client != nil {
		return h.Client
	}
	return &http.Client{Timeout: DefaultTimeout}
}

func (h *HTTP) userAgent() string {
	if h != nil && strings.TrimSpace(h.UA) != "" {
		return h.UA
	}
	return DefaultUserAgent
}

// DefaultUserAgent identifies the client to LRCLIB, which asks for one.
const DefaultUserAgent = "Tingyu/1.0 (https://github.com/halunhaku/tingyu)"

// getJSON fetches a URL and decodes the body as a JSON object. It never fails
// silently: the caller decides whether the failure is worth reporting, and the
// error carries whether it was a network failure.
func (h *HTTP) getJSON(ctx context.Context, provider, endpoint string, params url.Values, headers map[string]string) (map[string]any, error) {
	value, err := h.getJSONValue(ctx, provider, endpoint, params, headers)
	if err != nil {
		return nil, err
	}
	body, ok := value.(map[string]any)
	if !ok {
		return nil, &UpstreamError{Provider: provider, URL: endpoint, Err: errors.New("expected JSON object")}
	}
	return body, nil
}

func (h *HTTP) getJSONValue(ctx context.Context, provider, endpoint string, params url.Values, headers map[string]string) (any, error) {
	target := endpoint
	if len(params) > 0 {
		target += "?" + params.Encode()
	}
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return nil, &UpstreamError{Provider: provider, URL: endpoint, Err: err}
	}
	request.Header.Set("User-Agent", h.userAgent())
	request.Header.Set("Accept", "application/json")
	for key, value := range headers {
		request.Header.Set(key, value)
	}
	response, err := h.client().Do(request)
	if err != nil {
		return nil, &UpstreamError{Provider: provider, URL: endpoint, Network: true, Err: err}
	}
	defer response.Body.Close()
	body, err := io.ReadAll(io.LimitReader(response.Body, maxBody))
	if err != nil {
		return nil, &UpstreamError{Provider: provider, URL: endpoint, Network: true, Err: err}
	}
	if response.StatusCode == http.StatusNotFound {
		return nil, &UpstreamError{Provider: provider, URL: endpoint, Status: response.StatusCode}
	}
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		return nil, &UpstreamError{Provider: provider, URL: endpoint, Status: response.StatusCode}
	}
	// Upstream content types are unreliable (QQ sends application/x-javascript,
	// Netease text/plain, iTunes text/javascript), so the body is parsed rather
	// than trusted.
	var decoded any
	if err := json.Unmarshal(body, &decoded); err != nil {
		return nil, &UpstreamError{Provider: provider, URL: endpoint, Err: fmt.Errorf("not JSON: %w", err)}
	}
	return decoded, nil
}

// buildSearchQuery is buildMetadataSearchQuery: placeholders never reach the
// upstream, because a remote source's album is often "夸克曲库".
func buildSearchQuery(query SearchQuery) string {
	parts := make([]string, 0, 3)
	title := strings.TrimSpace(query.Title)
	if title == "" {
		return ""
	}
	parts = append(parts, title)
	if artist := strings.TrimSpace(query.Artist); artist != "" && artist != UnknownArtist {
		parts = append(parts, artist)
	}
	if album := strings.TrimSpace(query.Album); album != "" && !isPlaceholderAlbum(album) {
		parts = append(parts, album)
	}
	return strings.Join(parts, " ")
}

func isPlaceholderAlbum(album string) bool {
	switch strings.TrimSpace(album) {
	case "", UnknownAlbum, WebDAVAlbum, QuarkAlbum:
		return true
	}
	// "Album" values that are only an audio quality tag (HQ, SQ, FLAC,
	// Hi-Res, 无损, 320k ...) say nothing about the release, so the enricher
	// must treat them as missing and fetch a real album.
	return titleparse.IsNoiseAlbum(album)
}

// IsPlaceholderArtist reports an artist the library could not read.
func IsPlaceholderArtist(artist string) bool {
	value := strings.TrimSpace(artist)
	return value == "" || value == UnknownArtist
}

// IsPlaceholderAlbum reports an album the library could not read, including the
// two source placeholders and the audio quality tags the library's own parser
// can leave behind ("HQ", "FLAC", "无损" ...).
func IsPlaceholderAlbum(album string) bool { return isPlaceholderAlbum(album) }

// The weights ScoreCandidate adds up. A title that cannot be the same song is
// rejected outright (scoreTitleMissing); everything else is a sum, so a "Live"
// recording that also matches artist and duration still loses to the studio one.
const (
	scoreTitleExact     = 100
	scoreTitleCleaned   = 85
	scoreTitleContained = 45
	scoreTitleMissing   = -1

	scoreArtistExact    = 60
	scoreArtistContains = 45
	scoreArtistMiss     = -40

	scoreDurationClose = 40
	scoreDurationNear  = 20
	scoreDurationFar   = -30

	scoreVersionPenalty = -50
)

// versionMarkers are the words that name a different recording of the same
// song: a concert take, an accompaniment, a cover, a remix, a ringtone.
var versionMarkers = []string{
	"live", "现场", "演唱会", "伴奏", "instrumental", "karaoke", "ktv",
	"翻唱", "cover", "dj", "remix", "铃声", "纯音乐",
}

// parentheticalPattern matches one bracketed group: "(x)", "（x）", "[x]", "【x】".
var parentheticalPattern = regexp.MustCompile(`[（(\[【][^）)\]】]*[）)\]】]`)

var repeatedSpace = regexp.MustCompile(`\s+`)

// ScoreCandidate ranks one search hit against what is wanted. A negative score
// means the hit is not the requested recording at all; every other score is a
// sum of the title, artist, duration and version evidence.
//
// The version term is the one that keeps a studio recording: when the wanted
// title names no version, a hit whose title or album says Live, 伴奏, karaoke,
// 翻唱, remix ... is penalised, so the original wins by default.
func ScoreCandidate(query SearchQuery, hit Candidate, expectedDuration time.Duration) int {
	title, ok := titleCandidateScore(query.Title, hit.Title)
	if !ok {
		return scoreTitleMissing
	}
	score := title + artistCandidateScore(query.Artist, hit.Artist) + durationCandidateScore(expectedDuration, hit.Duration)
	if !hasVersionMarker(query.Title) && (hasVersionMarker(hit.Title) || hasVersionMarker(hit.Album)) {
		score += scoreVersionPenalty
	}
	return score
}

// pickBestCandidate returns the best acceptable hit of a multi-candidate
// search, or nil when none of them is the requested recording. Taking hits[0]
// is what let a Live version hijack the studio original.
func pickBestCandidate(query SearchQuery, hits []Candidate, expectedDuration time.Duration) *Candidate {
	best := 0
	var chosen *Candidate
	for i := range hits {
		score := ScoreCandidate(query, hits[i], expectedDuration)
		if score > best {
			best, chosen = score, &hits[i]
		}
	}
	return chosen
}

// titleCandidateScore judges a hit title against the wanted one: equality on
// the normalized form, equality after the release suffixes are dropped, or a
// loose containment. It reports false when the two cannot be the same song.
func titleCandidateScore(queryTitle, hitTitle string) (int, bool) {
	wanted := lyricIdentity(html.UnescapeString(queryTitle))
	found := lyricIdentity(html.UnescapeString(hitTitle))
	if wanted == "" || found == "" {
		return 0, false
	}
	if wanted == found {
		return scoreTitleExact, true
	}
	strippedWanted := lyricIdentity(stripReleaseSuffix(queryTitle))
	strippedFound := lyricIdentity(stripReleaseSuffix(hitTitle))
	if strippedWanted != "" && strippedWanted == strippedFound {
		return scoreTitleCleaned, true
	}
	if strings.Contains(found, wanted) || strings.Contains(wanted, found) {
		return scoreTitleContained, true
	}
	if strippedWanted != "" && strippedFound != "" &&
		(strings.Contains(strippedFound, strippedWanted) || strings.Contains(strippedWanted, strippedFound)) {
		return scoreTitleContained, true
	}
	return 0, false
}

// artistCandidateScore rewards the artist the library asked for. A multi-artist
// credit such as "周杰伦 / 梁心颐" still counts as a match; a different singer
// costs, but not enough to reject a hit whose title is unmistakable.
func artistCandidateScore(queryArtist, hitArtist string) int {
	if IsPlaceholderArtist(queryArtist) || strings.TrimSpace(hitArtist) == "" {
		return 0
	}
	if lyricIdentity(queryArtist) == lyricIdentity(hitArtist) {
		return scoreArtistExact
	}
	if lyricArtistMatch(queryArtist, hitArtist) {
		return scoreArtistContains
	}
	return scoreArtistMiss
}

// durationCandidateScore keeps a same-length recording and rejects a clearly
// different one (an edit, a medley, the wrong song).
func durationCandidateScore(expected, hit time.Duration) int {
	if expected <= 0 || hit <= 0 {
		return 0
	}
	delta := expected - hit
	if delta < 0 {
		delta = -delta
	}
	switch {
	case delta <= 3*time.Second:
		return scoreDurationClose
	case delta <= 8*time.Second:
		return scoreDurationNear
	case delta > 20*time.Second:
		return scoreDurationFar
	}
	return 0
}

// hasVersionMarker reports whether a title or album names a version of a song
// rather than the song itself.
func hasVersionMarker(value string) bool {
	lower := strings.ToLower(value)
	for _, marker := range versionMarkers {
		if strings.Contains(lower, marker) {
			return true
		}
	}
	return false
}

// cleanSearchTitle is the title to send upstream: HTML entities decoded, the
// feature credit and a purely Latin parenthetical subtitle dropped. Version
// words stay, because they identify the recording the row wants.
func cleanSearchTitle(value string) string { return stripReleaseSuffix(value) }

// stripReleaseSuffix removes the parts of a title that name the release rather
// than the song: a "(feat. ...)" credit, and a bracketed subtitle written
// without Chinese ("树人的梦境 (The tree's dreamscape)"). A bracket carrying a
// version word such as "(Live)" is kept, because that is another recording.
func stripReleaseSuffix(value string) string {
	out := stripFeatureCredit(html.UnescapeString(value))
	out = parentheticalPattern.ReplaceAllStringFunc(out, func(match string) string {
		if hasVersionMarker(match) {
			return match
		}
		inner := strings.Trim(match, "（）()[]【】")
		if hasCJK(inner) {
			return match
		}
		return " "
	})
	return strings.TrimSpace(repeatedSpace.ReplaceAllString(out, " "))
}

// mapValue reads a nested object, tolerating the "wrong" type upstreams send.
func mapValue(value any) map[string]any {
	if object, ok := value.(map[string]any); ok {
		return object
	}
	return nil
}

// listValue reads a nested array.
func listValue(value any) []any {
	if list, ok := value.([]any); ok {
		return list
	}
	return nil
}

func stringValue(value any) string {
	if text, ok := value.(string); ok {
		return strings.TrimSpace(text)
	}
	return ""
}

func numberValue(value any) float64 {
	switch typed := value.(type) {
	case float64:
		return typed
	case int:
		return float64(typed)
	case json.Number:
		if parsed, err := typed.Float64(); err == nil {
			return parsed
		}
	}
	return 0
}
