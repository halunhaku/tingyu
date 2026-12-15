package metadata

import (
	"context"
	"encoding/base64"
	"errors"
	"net/url"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

// Kugou is a lyrics source (kugou_music_provider.dart): a public search
// endpoint that returns candidates carrying an id + accesskey pair, and a
// download endpoint that returns the LRC base64-encoded. No key or account is
// needed. Songs the keyword search misses (copyright-restricted titles) are
// recovered through a song search that supplies their hash.
type Kugou struct {
	HTTP *HTTP
	// SearchEndpoint overrides the lyric search URL (tests).
	SearchEndpoint string
	// DownloadEndpoint overrides the lyric download URL (tests).
	DownloadEndpoint string
	// SongEndpoint overrides the song search URL used to recover a hash for
	// songs the lyric search misses (tests).
	SongEndpoint string
}

// Kugou public endpoints.
const (
	KugouSearchEndpoint   = "https://krcs.kugou.com/search"
	KugouDownloadEndpoint = "https://lyrics.kugou.com/download"
	KugouSongEndpoint     = "http://mobilecdn.kugou.com/api/v3/search/song"
)

func (k *Kugou) searchEndpoint() string {
	if strings.TrimSpace(k.SearchEndpoint) != "" {
		return k.SearchEndpoint
	}
	return KugouSearchEndpoint
}

func (k *Kugou) downloadEndpoint() string {
	if strings.TrimSpace(k.DownloadEndpoint) != "" {
		return k.DownloadEndpoint
	}
	return KugouDownloadEndpoint
}

func (k *Kugou) songEndpoint() string {
	if strings.TrimSpace(k.SongEndpoint) != "" {
		return k.SongEndpoint
	}
	return KugouSongEndpoint
}

// NewKugou builds the provider over an optional HTTP client.
func NewKugou(client *HTTP) *Kugou { return &Kugou{HTTP: client} }

// Name is the provider id stored in logs and results.
func (*Kugou) Name() string { return "kugou" }

// kugouHit is one lyric candidate returned by the search endpoint.
type kugouHit struct {
	ID        string
	AccessKey string
	Title     string
	Artist    string
	Duration  time.Duration
	UGC       bool
}

// Search queries the lyric search endpoint and returns download-ready
// candidates. When the keyword search finds nothing, it retries with the hash
// recovered from the song search endpoint.
func (k *Kugou) Search(ctx context.Context, query SearchQuery, limit int) ([]Candidate, error) {
	keyword := kugouKeyword(query)
	if keyword == "" {
		return nil, nil
	}
	if limit <= 0 {
		limit = 1
	}
	hits, err := k.searchLyrics(ctx, keyword, "", 0)
	if err != nil {
		return nil, err
	}
	if len(hits) == 0 {
		if hash, duration, songErr := k.songHash(ctx, query); songErr == nil && hash != "" {
			hits, err = k.searchLyrics(ctx, keyword, hash, duration)
			if err != nil {
				return nil, err
			}
		}
	}
	return k.candidates(hits, limit), nil
}

// Lyrics downloads and decodes the candidate's LRC. Without a candidate it
// searches by the query and downloads the best match.
func (k *Kugou) Lyrics(ctx context.Context, query LyricsQuery, candidate *Candidate) (string, error) {
	id, accesskey := "", ""
	if candidate != nil {
		id, accesskey = splitKugouSourceID(candidate.SourceID)
	}
	if id == "" || accesskey == "" {
		hit, err := k.bestHit(ctx, query)
		if err != nil {
			return "", err
		}
		if hit == nil {
			return "", nil
		}
		id, accesskey = hit.ID, hit.AccessKey
	}
	return k.download(ctx, id, accesskey)
}

func (k *Kugou) searchLyrics(ctx context.Context, keyword, hash string, duration time.Duration) ([]kugouHit, error) {
	http := k.HTTP
	if http == nil {
		http = &HTTP{}
	}
	params := url.Values{
		"ver":     {"1"},
		"man":     {"yes"},
		"client":  {"mobi"},
		"keyword": {keyword},
	}
	if hash != "" {
		params.Set("hash", hash)
		params.Set("album_audio_id", "")
	}
	if duration > 0 {
		params.Set("duration", strconv.FormatInt(int64(duration/time.Millisecond), 10))
	}
	body, err := http.getJSON(ctx, k.Name(), k.searchEndpoint(), params, nil)
	if err != nil {
		return nil, err
	}
	entries := listValue(body["candidates"])
	hits := make([]kugouHit, 0, len(entries))
	for _, entry := range entries {
		hit := mapValue(entry)
		id := stringValue(hit["id"])
		accesskey := stringValue(hit["accesskey"])
		if id == "" || accesskey == "" {
			continue
		}
		hits = append(hits, kugouHit{
			ID:        id,
			AccessKey: accesskey,
			Title:     stringValue(hit["song"]),
			Artist:    stringValue(hit["singer"]),
			Duration:  time.Duration(numberValue(hit["duration"]) * float64(time.Millisecond)),
			UGC:       stringValue(hit["product_from"]) == "ugc",
		})
	}
	return hits, nil
}

// songHash recovers the hash (and duration) of the best song match, used to
// re-run the lyric search for titles the keyword search cannot find.
func (k *Kugou) songHash(ctx context.Context, query SearchQuery) (string, time.Duration, error) {
	keyword := buildSearchQuery(query)
	if keyword == "" {
		return "", 0, nil
	}
	http := k.HTTP
	if http == nil {
		http = &HTTP{}
	}
	body, err := http.getJSON(ctx, k.Name(), k.songEndpoint(), url.Values{
		"format":   {"json"},
		"keyword":  {keyword},
		"page":     {"1"},
		"pagesize": {"5"},
		"showtype": {"1"},
	}, nil)
	if err != nil {
		return "", 0, err
	}
	for _, entry := range listValue(mapValue(body["data"])["info"]) {
		song := mapValue(entry)
		hash := stringValue(song["hash"])
		if hash == "" {
			continue
		}
		return hash, time.Duration(numberValue(song["duration"]) * float64(time.Second)), nil
	}
	return "", 0, nil
}

func (k *Kugou) bestHit(ctx context.Context, query LyricsQuery) (*kugouHit, error) {
	keyword := kugouKeyword(SearchQuery{Title: query.Title, Artist: query.Artist, Album: query.Album})
	if keyword == "" {
		return nil, nil
	}
	hits, err := k.searchLyrics(ctx, keyword, "", query.Duration)
	if err != nil {
		return nil, err
	}
	if len(hits) == 0 {
		hash, duration, songErr := k.songHash(ctx, SearchQuery{Title: query.Title, Artist: query.Artist, Album: query.Album})
		if songErr == nil && hash != "" {
			hits, err = k.searchLyrics(ctx, keyword, hash, duration)
			if err != nil {
				return nil, err
			}
		}
	}
	return pickKugouHit(hits, query), nil
}

func (k *Kugou) candidates(hits []kugouHit, limit int) []Candidate {
	out := make([]Candidate, 0, len(hits))
	for _, hit := range hits {
		out = append(out, Candidate{
			Provider: k.Name(),
			Title:    hit.Title,
			Artist:   hit.Artist,
			Duration: hit.Duration,
			SourceID: hit.ID + ":" + hit.AccessKey,
		})
		if len(out) >= limit {
			break
		}
	}
	return out
}

func (k *Kugou) download(ctx context.Context, id, accesskey string) (string, error) {
	http := k.HTTP
	if http == nil {
		http = &HTTP{}
	}
	body, err := http.getJSON(ctx, k.Name(), k.downloadEndpoint(), url.Values{
		"ver":       {"1"},
		"client":    {"pc"},
		"id":        {id},
		"accesskey": {accesskey},
		"fmt":       {"lrc"},
		"charset":   {"utf8"},
	}, nil)
	if err != nil {
		return "", err
	}
	if status := numberValue(body["status"]); status != 0 && status != 200 {
		return "", &UpstreamError{Provider: k.Name(), URL: k.downloadEndpoint(), Err: errors.New("lyrics unavailable")}
	}
	content := strings.TrimSpace(stringValue(body["content"]))
	if content == "" {
		return "", nil
	}
	raw, err := base64.StdEncoding.DecodeString(content)
	if err != nil || !utf8.Valid(raw) {
		return "", &UpstreamError{Provider: k.Name(), URL: k.downloadEndpoint(), Err: errors.New("invalid lyrics encoding")}
	}
	text := strings.TrimPrefix(string(raw), "\ufeff")
	if strings.TrimSpace(text) == "" {
		return "", nil
	}
	return (&OpenCC{}).ToSimplified(text), nil
}

// pickKugouHit ranks the candidates: title and artist identity first, then
// non-UGC, then the closest duration.
func pickKugouHit(hits []kugouHit, query LyricsQuery) *kugouHit {
	if len(hits) == 0 {
		return nil
	}
	best := hits[0]
	bestScore := scoreKugouHit(best, query)
	for _, hit := range hits[1:] {
		if score := scoreKugouHit(hit, query); score > bestScore {
			best, bestScore = hit, score
		}
	}
	return &best
}

func scoreKugouHit(hit kugouHit, query LyricsQuery) float64 {
	score := 0.0
	if lyricTitleMatch(query.Title, hit.Title) {
		score += 100
	}
	if !IsPlaceholderArtist(query.Artist) && lyricArtistMatch(query.Artist, hit.Artist) {
		score += 80
	}
	if !hit.UGC {
		score += 20
	}
	if query.Duration > 0 && hit.Duration > 0 {
		delta := hit.Duration - query.Duration
		if delta < 0 {
			delta = -delta
		}
		if delta <= 5*time.Second {
			score += 40
		}
		score -= float64(delta) / float64(time.Second)
	}
	return score
}

func kugouKeyword(query SearchQuery) string {
	title := strings.TrimSpace(query.Title)
	if title == "" {
		return ""
	}
	if artist := strings.TrimSpace(query.Artist); artist != "" && !IsPlaceholderArtist(artist) {
		return artist + " - " + title
	}
	return title
}

func splitKugouSourceID(sourceID string) (id, accesskey string) {
	if i := strings.IndexByte(sourceID, ':'); i >= 0 {
		return sourceID[:i], sourceID[i+1:]
	}
	return sourceID, ""
}
