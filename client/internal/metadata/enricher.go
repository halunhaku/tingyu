package metadata

import (
	"context"
	"strings"
	"sync/atomic"
	"time"

	"github.com/halunhaku/tingyu/client/internal/titleparse"
)

// suspiciousTitle aborts enrichment: an artist's name stored as the title
// would poison every query (metadata_enricher.dart's guard, kept because the
// remote sources do produce rows like this).
const suspiciousTitle = "周杰伦"

// searchLimit is how many hits one search asks for: enough for the scorer to
// see the studio recording and the live/cover versions around it.
const searchLimit = 8

// Enricher is the pipeline of metadata_enricher.dart: title cleaning, primary
// search (QQ), lyrics (LRCLIB then Netease), cover (primary, Netease, iTunes),
// with the AI fallback cleaning file names no source resolves.
//
// Every source is optional. A nil searcher, lyric provider, cover lookup or AI
// client is skipped, which is how a partial configuration stays silent instead
// of erroring.
type Enricher struct {
	Primary        Searcher
	Fallback       Searcher
	Lyrics         LyricsProvider
	FallbackLyrics LyricsProvider
	Cover          CoverLookup
	MoreLyrics     []LyricSource
	Log            func(format string, args ...any)

	// ai is set through SetAI because the settings page can change it while a
	// pass runs: a plain field would be a data race.
	ai atomic.Pointer[AIClient]
}

// SetAI installs (or clears) the AI fallback. Safe while passes run.
func (e *Enricher) SetAI(client *AIClient) { e.ai.Store(client) }

// currentAI returns the installed fallback.
func (e *Enricher) currentAI() *AIClient { return e.ai.Load() }

// Input is what the library already knows about a track.
type Input struct {
	Title  string
	Artist string
	Album  string
	Lyrics string
	// HasCover means a cover file already exists, so no cover is fetched.
	HasCover bool
	Duration time.Duration
	// FillMissingDuration allows a search hit's duration to fill a zero
	// duration in the library (remote sources report none).
	FillMissingDuration bool
}

// Result is what should be written back. Empty strings and a zero duration mean
// "keep what the library has".
type Result struct {
	Title    string
	Artist   string
	Album    string
	Lyrics   string
	CoverURL string
	Duration time.Duration

	// Changed reports at least one field to write.
	Changed bool
	// Skipped reports nothing to do: complete metadata, a suspicious title, or
	// no source answered with anything better.
	Skipped bool
	// Offline reports that every failed request never reached its upstream, so
	// the caller shows "skipped" rather than an error (plan §6 M5).
	Offline bool
	// Sources lists the providers that contributed, for the log and the
	// acceptance record.
	Sources []string
}

// probe records upstream failures and classifies them.
type probe struct {
	log     func(format string, args ...any)
	network int
	other   int
}

func (p *probe) fail(err error) bool {
	if err == nil {
		return false
	}
	if IsNetwork(err) {
		p.network++
	} else {
		p.other++
	}
	if p.log != nil {
		p.log("metadata: %v", err)
	}
	return true
}

// Enrich runs the pipeline. It returns an error only for a programming
// mistake (a nil enricher); upstream failures come back as Skipped/Offline,
// because enrichment is best-effort and the caller must never show a dialog
// for a dead endpoint.
func (e *Enricher) Enrich(ctx context.Context, in Input) (Result, error) {
	result := Result{}
	if e == nil {
		return result, nil
	}
	p := &probe{log: e.Log}

	parsed := titleparse.ParseFilename(in.Title)
	queryTitle := strings.TrimSpace(parsed.Title)
	artist := strings.TrimSpace(in.Artist)
	if IsPlaceholderArtist(artist) {
		artist = parsed.Artist
	}
	album := strings.TrimSpace(in.Album)
	if IsPlaceholderAlbum(album) {
		album = parsed.Album
	}
	if queryTitle == "" || queryTitle == artist || queryTitle == suspiciousTitle {
		result.Skipped = true
		return result, nil
	}

	// A file name that still looks like one gets the cleaned form written back
	// even when no source is queried.
	title := ""
	if looksMessy(in.Title) {
		title = queryTitle
	}
	if artist != in.Artist && !IsPlaceholderArtist(artist) {
		result.Artist = artist
	}
	if album != in.Album && !IsPlaceholderAlbum(album) {
		result.Album = album
	}
	if title != "" {
		result.Title = title
	}

	// duration is the library's, updated by the first hit that knows better:
	// every downstream query — LRCLIB above all — needs it to pick a recording.
	duration := in.Duration
	needsDuration := in.FillMissingDuration && in.Duration <= 0
	needsLyrics := strings.TrimSpace(in.Lyrics) == ""
	needsSearch := !in.HasCover || needsDuration || IsPlaceholderArtist(in.Artist) || IsPlaceholderAlbum(in.Album)
	if !needsSearch && in.HasCover && !needsLyrics {
		result.Changed = result.Title != "" || result.Artist != "" || result.Album != ""
		result.Skipped = !result.Changed
		return result, nil
	}

	// addSource keeps the provenance list readable: one entry per provider.
	addSource := func(name string) {
		name = strings.TrimSpace(name)
		if name == "" {
			return
		}
		for _, existing := range result.Sources {
			if existing == name {
				return
			}
		}
		result.Sources = append(result.Sources, name)
	}

	query := SearchQuery{Title: queryTitle, Artist: artist, Album: album}

	// fillFromHit folds what a hit knows and the library does not into the
	// local variables *and* the result. Writing only the result is why lyrics
	// used to miss: the lyric query kept the placeholder artist, the placeholder
	// album and a zero duration.
	fillFromHit := func(hit Candidate) {
		if IsPlaceholderArtist(artist) && strings.TrimSpace(hit.Artist) != "" {
			artist = hit.Artist
			result.Artist = hit.Artist
		}
		if IsPlaceholderAlbum(album) && strings.TrimSpace(hit.Album) != "" {
			album = hit.Album
			result.Album = hit.Album
		}
		if duration <= 0 && hit.Duration > 0 {
			duration = hit.Duration
		}
		query = SearchQuery{Title: queryTitle, Artist: artist, Album: album}
	}

	var candidate *Candidate
	searchBest := func(searcher Searcher, want SearchQuery) *Candidate {
		if searcher == nil {
			return nil
		}
		hits, err := searcher.Search(ctx, want, searchLimit)
		p.fail(err)
		return pickBestCandidate(want, hits, duration)
	}
	// adopt records the hit that won: its provider, its cover, and — when the
	// row's title and artist were stored the wrong way round — the corrected
	// title and artist, which is the only way such a row is ever repaired.
	adopt := func(searcher Searcher, hit *Candidate, rewritten bool) {
		if rewritten {
			if value := strings.TrimSpace(hit.Title); value != "" {
				queryTitle = value
				result.Title = value
			}
			if value := strings.TrimSpace(hit.Artist); value != "" {
				artist = value
				result.Artist = value
			}
			if value := strings.TrimSpace(hit.Album); value != "" {
				album = value
				result.Album = value
			}
			if duration <= 0 && hit.Duration > 0 {
				duration = hit.Duration
			}
			query = SearchQuery{Title: queryTitle, Artist: artist, Album: album}
		} else {
			fillFromHit(*hit)
		}
		candidate = hit
		if !in.HasCover && result.CoverURL == "" && hit.CoverURL != "" {
			result.CoverURL = hit.CoverURL
		}
		addSource(searcher.Name())
	}

	if needsSearch {
		hit := searchBest(e.Primary, query)
		if hit == nil {
			// A title still carrying "(feat. ...)" or a Latin subtitle is
			// searched again without it: the credit is not part of the name the
			// catalogue indexes.
			if cleaned := cleanSearchTitle(queryTitle); cleaned != "" && cleaned != strings.TrimSpace(queryTitle) {
				hit = searchBest(e.Primary, SearchQuery{Title: cleaned, Artist: artist, Album: album})
			}
		}
		if hit != nil {
			adopt(e.Primary, hit, false)
		}
	}

	// A row whose title and artist were stored the wrong way round
	// (title="房东的猫", artist="树人的梦境 (The tree's dreamscape)") is searched again with the two
	// swapped. An ambiguous file name, or a placeholder album next to two real
	// names, is enough to try — that is what the rows already in the library
	// look like.
	swapAllowed := parsed.AmbiguousOrder ||
		(!IsPlaceholderArtist(in.Artist) && strings.TrimSpace(in.Title) != "" && IsPlaceholderAlbum(in.Album))
	if candidate == nil && needsSearch && swapAllowed && !IsPlaceholderArtist(artist) {
		swapQuery := SearchQuery{Title: cleanSearchTitle(artist), Artist: cleanSearchTitle(queryTitle)}
		if hit := searchBest(e.Primary, swapQuery); hit != nil {
			adopt(e.Primary, hit, true)
		}
	}

	// AI fallback: primary search found nothing matching, so let the model
	// repair the file name and retry the search once with its answer.
	if candidate == nil && e.currentAI() != nil && (looksMessy(in.Title) || IsPlaceholderArtist(in.Artist)) {
		cleaned, aiErr := e.currentAI().CleanFilenames(ctx, []AIInput{{ID: "1", Filename: in.Title}})
		if !p.fail(aiErr) {
			if hit, ok := cleaned["1"]; ok && hit.Title != "" {
				queryTitle = hit.Title
				result.Title = hit.Title
				if hit.Artist != "" {
					artist = hit.Artist
					result.Artist = hit.Artist
				}
				if hit.Album != "" {
					album = hit.Album
					result.Album = hit.Album
				}
				query = SearchQuery{Title: queryTitle, Artist: artist, Album: album}
				addSource("ai")
				if found := searchBest(e.Primary, query); found != nil {
					adopt(e.Primary, found, false)
				}
			}
		}
	}

	// Netease is the metadata fallback as well as the lyric fallback: when the
	// primary found nothing, its artist, album, cover and duration still beat
	// placeholders. It keeps its own candidate because its lyrics endpoint needs
	// the id; the same search serves the lyric and cover steps below.
	var fallbackCandidate *Candidate
	fallbackSearched := false
	fallbackSwapped := false
	needFallbackSearch := func() *Candidate {
		if fallbackSearched || e.Fallback == nil {
			return fallbackCandidate
		}
		fallbackSearched = true
		hit := searchBest(e.Fallback, query)
		if hit == nil {
			if cleaned := cleanSearchTitle(queryTitle); cleaned != "" && cleaned != strings.TrimSpace(queryTitle) {
				hit = searchBest(e.Fallback, SearchQuery{Title: cleaned, Artist: artist, Album: album})
			}
		}
		if hit == nil && swapAllowed && !IsPlaceholderArtist(artist) {
			hit = searchBest(e.Fallback, SearchQuery{Title: cleanSearchTitle(artist), Artist: cleanSearchTitle(queryTitle)})
			if hit != nil {
				fallbackSwapped = true
			}
		}
		fallbackCandidate = hit
		return fallbackCandidate
	}
	if candidate == nil && needsSearch && e.Fallback != nil {
		if hit := needFallbackSearch(); hit != nil {
			if fallbackSwapped {
				if value := strings.TrimSpace(hit.Title); value != "" {
					queryTitle = value
					result.Title = value
				}
				if value := strings.TrimSpace(hit.Artist); value != "" {
					artist = value
					result.Artist = value
				}
				if value := strings.TrimSpace(hit.Album); value != "" {
					album = value
					result.Album = value
				}
				if duration <= 0 && hit.Duration > 0 {
					duration = hit.Duration
				}
				query = SearchQuery{Title: queryTitle, Artist: artist, Album: album}
			} else {
				fillFromHit(*hit)
			}
			if !in.HasCover && result.CoverURL == "" && hit.CoverURL != "" {
				result.CoverURL = hit.CoverURL
			}
			addSource(e.Fallback.Name())
		}
	}

	// Lyrics, in the order that costs the least and hits the most: the primary
	// source's own lyric endpoint (QQ, whose search hit already carries the id),
	// then LRCLIB with the metadata just learnt, then Netease, then the extra
	// sources (QQ search fallback, Kugou).
	if needsLyrics {
		lyricsQuery := LyricsQuery{Title: queryTitle, Artist: artist, Album: album, Duration: duration}
		lyrics := ""
		if candidate != nil && candidate.SourceID != "" {
			if provider, ok := e.Primary.(LyricsProvider); ok {
				text, err := provider.Lyrics(ctx, lyricsQuery, candidate)
				p.fail(err)
				if text != "" {
					lyrics = text
					addSource(provider.Name())
				}
			}
		}
		if lyrics == "" && e.Lyrics != nil {
			text, err := e.Lyrics.Lyrics(ctx, lyricsQuery, nil)
			p.fail(err)
			if text != "" {
				lyrics = text
				addSource(e.Lyrics.Name())
			}
		}
		if lyrics == "" && e.FallbackLyrics != nil {
			if hit := needFallbackSearch(); hit != nil {
				text, err := e.FallbackLyrics.Lyrics(ctx, lyricsQuery, hit)
				p.fail(err)
				if text != "" {
					lyrics = text
					addSource(e.FallbackLyrics.Name())
				}
			}
		}
		if lyrics == "" {
			text, source, err := findExtraLyrics(ctx, e.MoreLyrics, lyricsQuery)
			p.fail(err)
			if text != "" {
				lyrics = text
				addSource(source)
			}
		}
		result.Lyrics = lyrics
	}

	// Cover fallbacks: Netease, then iTunes.
	if !in.HasCover && result.CoverURL == "" && e.Fallback != nil {
		if hit := needFallbackSearch(); hit != nil && hit.CoverURL != "" {
			result.CoverURL = hit.CoverURL
			addSource(e.Fallback.Name())
		}
	}
	if !in.HasCover && result.CoverURL == "" && e.Cover != nil {
		url, err := e.Cover.CoverURL(ctx, SearchQuery{Title: queryTitle, Artist: artist, Album: album})
		p.fail(err)
		if url != "" {
			result.CoverURL = url
			addSource(e.Cover.Name())
		}
	}

	if needsDuration && duration > 0 {
		result.Duration = duration
	}
	if result.Duration > 0 && len(result.Sources) == 0 {
		addSource("duration")
	}

	result.Changed = result.Title != "" || result.Artist != "" || result.Album != "" ||
		result.Lyrics != "" || result.CoverURL != "" || result.Duration > 0
	// Offline means "the network was unreachable", not "nothing was written":
	// the file-name cleaning above is local, and a caller can be offline and
	// still have cleaned a title. Both facts are reported so the UI can say
	// "offline: only the local file-name cleanup landed" instead of claiming a
	// full enrichment.
	result.Offline = p.network > 0 && p.other == 0
	if !result.Changed {
		result.Skipped = true
	}
	return result, nil
}

// FetchLyrics runs the lyrics half of the pipeline for explicit search terms.
// The manual-match dialog needs exactly this: the user picked the metadata, so
// only the lyric document is still missing.
func (e *Enricher) FetchLyrics(ctx context.Context, query LyricsQuery) (string, error) {
	if e == nil {
		return "", nil
	}
	var firstErr error
	if e.Lyrics != nil {
		text, err := e.Lyrics.Lyrics(ctx, query, nil)
		if err != nil {
			firstErr = err
		}
		if text != "" {
			return text, nil
		}
	}
	if e.FallbackLyrics != nil && e.Fallback != nil {
		search := SearchQuery{Title: query.Title, Artist: query.Artist, Album: query.Album}
		hits, err := e.Fallback.Search(ctx, search, searchLimit)
		if err != nil {
			if firstErr == nil {
				firstErr = err
			}
		} else if hit := pickBestCandidate(search, hits, query.Duration); hit != nil {
			text, err := e.FallbackLyrics.Lyrics(ctx, query, hit)
			if err != nil && firstErr == nil {
				firstErr = err
			}
			if text != "" {
				return text, nil
			}
		}
	}
	text, _, extraErr := findExtraLyrics(ctx, e.MoreLyrics, query)
	if text != "" {
		return text, nil
	}
	if firstErr == nil {
		firstErr = extraErr
	}
	return "", firstErr
}

// Candidates lists search hits for the manual-match dialog: both search
// sources, deduplicated by title/artist/album, in provider order.
func (e *Enricher) Candidates(ctx context.Context, query SearchQuery, limit int) ([]Candidate, error) {
	if e == nil {
		return nil, nil
	}
	if limit <= 0 {
		limit = 10
	}
	seen := map[string]bool{}
	out := make([]Candidate, 0, limit)
	for _, searcher := range []Searcher{e.Primary, e.Fallback} {
		if searcher == nil {
			continue
		}
		hits, err := searcher.Search(ctx, query, limit)
		if err != nil {
			if IsNetwork(err) {
				return out, err
			}
			continue
		}
		for _, hit := range hits {
			key := strings.ToLower(hit.Title + "\x00" + hit.Artist + "\x00" + hit.Album)
			if seen[key] {
				continue
			}
			seen[key] = true
			out = append(out, hit)
			if len(out) >= limit {
				return out, nil
			}
		}
	}
	return out, nil
}

// looksMessy reports a title that is still a file name: an audio extension, a
// separator, or a dot (metadata_enricher.dart's _looksMessy).
func looksMessy(title string) bool {
	lower := strings.ToLower(strings.TrimSpace(title))
	for _, suffix := range []string{".mp3", ".flac", ".m4a"} {
		if strings.HasSuffix(lower, suffix) {
			return true
		}
	}
	return strings.ContainsAny(title, "-_.")
}
