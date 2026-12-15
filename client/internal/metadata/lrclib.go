package metadata

import (
	"context"
	"errors"
	"net/url"
	"strconv"
	"strings"
	"time"
	"unicode"
)

// LRCLIB is the primary lyrics source (lrclib_provider.dart): timed lyrics by
// title/artist/album/duration, no key, no account. It asks clients to send a
// recognisable User-Agent.
type LRCLIB struct {
	HTTP *HTTP
	// Endpoint overrides the public lookup URL (tests).
	Endpoint string
	// SearchEndpoint overrides the search fallback URL in tests.
	SearchEndpoint string
}

// LRCLIBEndpoint is the public get endpoint.
const LRCLIBEndpoint = "https://lrclib.net/api/get"

func (l *LRCLIB) endpoint() string {
	if strings.TrimSpace(l.Endpoint) != "" {
		return l.Endpoint
	}
	return LRCLIBEndpoint
}

// NewLRCLIB builds the provider.
func NewLRCLIB(client *HTTP) *LRCLIB { return &LRCLIB{HTTP: client} }

// Name is the provider id.
func (*LRCLIB) Name() string { return "lrclib" }

// Lyrics fetches a lyric document, preferring the synced LRC over plain text.
func (l *LRCLIB) Lyrics(ctx context.Context, query LyricsQuery, _ *Candidate) (string, error) {
	title := strings.TrimSpace(query.Title)
	if title == "" {
		return "", nil
	}
	params := url.Values{"track_name": {title}}
	if artist := strings.TrimSpace(query.Artist); artist != "" && !IsPlaceholderArtist(artist) {
		params.Set("artist_name", artist)
	}
	if album := strings.TrimSpace(query.Album); album != "" && !IsPlaceholderAlbum(album) {
		params.Set("album_name", album)
	}
	if query.Duration > 0 {
		params.Set("duration", strconv.Itoa(int(query.Duration/time.Second)))
	}
	http := l.HTTP
	if http == nil {
		http = &HTTP{}
	}
	body, err := http.getJSON(ctx, l.Name(), l.endpoint(), params, nil)
	if err == nil {
		if lyrics := lrclibText(body); lyrics != "" {
			return lyrics, nil
		}
	} else {
		var upstream *UpstreamError
		// Search can survive an unavailable exact lookup (400/404) or an
		// upstream fault. Do not amplify rate limits, cancellation or a
		// network outage with another request.
		if !errors.As(err, &upstream) || (upstream.Status != 400 && upstream.Status != 404 && upstream.Status < 500) {
			return "", err
		}
	}
	if ctx.Err() != nil {
		return "", ctx.Err()
	}
	artist := strings.TrimSpace(query.Artist)
	if IsPlaceholderArtist(artist) {
		return "", err // A title alone cannot safely identify the recording.
	}
	endpoint := strings.TrimSpace(l.SearchEndpoint)
	if endpoint == "" {
		endpoint = "https://lrclib.net/api/search"
		if strings.TrimSpace(l.Endpoint) != "" {
			if custom, parseErr := url.Parse(l.Endpoint); parseErr == nil {
				custom.Path, custom.RawQuery = "/api/search", ""
				endpoint = custom.String()
			}
		}
	}
	value, searchErr := http.getJSONValue(ctx, l.Name(), endpoint, url.Values{
		"track_name": {title}, "artist_name": {artist},
	}, nil)
	if searchErr != nil {
		return "", searchErr
	}
	entries, ok := value.([]any)
	if !ok {
		return "", &UpstreamError{Provider: l.Name(), URL: endpoint, Err: errors.New("expected JSON array")}
	}
	best, bestScore := "", -1.0
	for _, entry := range entries {
		hit := mapValue(entry)
		if instrumental, _ := hit["instrumental"].(bool); instrumental {
			continue
		}
		hitTitle := stringValue(hit["trackName"])
		if !lyricTitleMatch(title, hitTitle) {
			continue
		}
		var delta float64
		if query.Duration > 0 {
			duration := numberValue(hit["duration"])
			delta = duration - query.Duration.Seconds()
			if delta < 0 {
				delta = -delta
			}
			if duration <= 0 || delta > 5 {
				continue
			}
		}
		hitArtist := stringValue(hit["artistName"])
		// Artist matches by name, by multi-artist containment, or — when the
		// title is right and the duration close — a Chinese/English alias such
		// as 周杰伦 vs Jay Chou (never a same-script cover singer).
		if !lyricArtistMatch(artist, hitArtist) && !(query.Duration > 0 && delta <= 5 && artistScriptDiffer(artist, hitArtist)) {
			continue
		}
		text := lrclibText(hit)
		if text == "" {
			continue
		}
		score := 100.0
		if query.Duration > 0 {
			score -= delta * 10
		}
		if !IsPlaceholderAlbum(query.Album) && lyricIdentity(stringValue(hit["albumName"])) == lyricIdentity(query.Album) {
			score += 5
		}
		if strings.TrimSpace(stringValue(hit["syncedLyrics"])) != "" {
			score += 100
		}
		if score > bestScore {
			best, bestScore = text, score
		}
	}
	if best != "" {
		return best, nil
	}
	return "", err
}

// Ignore punctuation and script differences, but retain version words such as
// Live or Remix so a different recording is never accepted by substring.
func lyricIdentity(value string) string {
	value = (&OpenCC{}).ToSimplified(strings.ToLower(value))
	return strings.Map(func(r rune) rune {
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			return r
		}
		return -1
	}, value)
}

func lrclibText(body map[string]any) string {
	converter := &OpenCC{}
	if synced := strings.TrimSpace(stringValue(body["syncedLyrics"])); synced != "" {
		return converter.ToSimplified(synced)
	}
	if plain := strings.TrimSpace(stringValue(body["plainLyrics"])); plain != "" {
		return converter.ToSimplified(plain)
	}
	return ""
}

// lyricTitleMatch reports whether a hit title belongs to the requested
// recording: normalized equality, or equality after a "(feat. ...)" feature
// credit is dropped. Version words such as "(Live)" or "(Remix)" are kept, so
// a different recording is never accepted.
func lyricTitleMatch(queryTitle, hitTitle string) bool {
	if lyricIdentity(queryTitle) == lyricIdentity(hitTitle) {
		return true
	}
	return lyricIdentity(stripFeatureCredit(queryTitle)) == lyricIdentity(stripFeatureCredit(hitTitle))
}

// stripFeatureCredit cuts a feature credit ("feat.", "ft.", "featuring") and
// everything after it, including an enclosing bracket, so "珊瑚海 (feat. 梁心颐)"
// and "珊瑚海" compare equal.
func stripFeatureCredit(value string) string {
	out := strings.TrimSpace(value)
	lower := strings.ToLower(out)
	for _, marker := range []string{"feat.", "featuring", "ft.", "feat ", "ft "} {
		if i := strings.Index(lower, marker); i >= 0 {
			prefix := strings.TrimSpace(out[:i])
			for _, open := range []string{"(", "（", "["} {
				if strings.HasSuffix(prefix, open) {
					prefix = strings.TrimSpace(prefix[:len(prefix)-len(open)])
					break
				}
			}
			return prefix
		}
	}
	return out
}

// lyricArtistMatch reports whether a hit artist matches the requested artist:
// normalized equality, or a multi-artist hit such as "周杰伦 / 梁心颐" that
// contains the requested artist.
func lyricArtistMatch(queryArtist, hitArtist string) bool {
	if lyricIdentity(queryArtist) == lyricIdentity(hitArtist) {
		return true
	}
	for _, part := range splitArtists(hitArtist) {
		if lyricIdentity(part) == lyricIdentity(queryArtist) {
			return true
		}
	}
	for _, part := range splitArtists(queryArtist) {
		if lyricIdentity(part) == lyricIdentity(hitArtist) {
			return true
		}
	}
	return false
}

func splitArtists(value string) []string {
	return strings.FieldsFunc(value, func(r rune) bool {
		switch r {
		case '/', '\\', '、', ',', '，', ';', '；', '&', '+', '|':
			return true
		}
		return false
	})
}

// artistScriptDiffer reports whether two artist names are written in different
// scripts (one Han, the other Latin). Only then is an otherwise-unmatched
// artist accepted on the strength of title and duration.
func artistScriptDiffer(a, b string) bool {
	return (hasCJK(a) && hasLatin(b) && !hasCJK(b)) || (hasCJK(b) && hasLatin(a) && !hasCJK(a))
}

func hasCJK(value string) bool {
	for _, r := range value {
		if unicode.Is(unicode.Han, r) {
			return true
		}
	}
	return false
}

func hasLatin(value string) bool {
	for _, r := range value {
		if unicode.Is(unicode.Latin, r) {
			return true
		}
	}
	return false
}
