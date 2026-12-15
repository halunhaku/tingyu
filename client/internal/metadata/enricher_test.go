package metadata

import (
	"context"
	"strings"
	"testing"
	"time"
)

// searchMock is a Searcher that records every query and answers with fixed hits
// or a per-query answer. It is deliberately *not* a LyricsProvider, which is
// how a plain source behaves.
type searchMock struct {
	name    string
	hits    []Candidate
	answer  func(SearchQuery) []Candidate
	queries []SearchQuery
	limits  []int
}

func (m *searchMock) Name() string {
	if m.name == "" {
		return "mock"
	}
	return m.name
}

func (m *searchMock) Search(_ context.Context, query SearchQuery, limit int) ([]Candidate, error) {
	m.queries = append(m.queries, query)
	m.limits = append(m.limits, limit)
	if m.answer != nil {
		return m.answer(query), nil
	}
	return m.hits, nil
}

// lyricMock is a source that also serves lyrics (QQ music, Kugou): the search
// hit carries the id the lyric call needs.
type lyricMock struct {
	*searchMock
	text    string
	fetched []string
	lookups []LyricsQuery
}

func newLyricMock(name string, hits ...Candidate) *lyricMock {
	return &lyricMock{searchMock: &searchMock{name: name, hits: hits}}
}

func (m *lyricMock) Lyrics(_ context.Context, query LyricsQuery, candidate *Candidate) (string, error) {
	m.lookups = append(m.lookups, query)
	id := ""
	if candidate != nil {
		id = candidate.SourceID
	}
	m.fetched = append(m.fetched, id)
	return m.text, nil
}

// lyricRecorder is a plain LyricsProvider, LRCLIB shaped.
type lyricRecorder struct {
	name    string
	text    string
	lookups []LyricsQuery
}

func (l *lyricRecorder) Name() string { return l.name }

func (l *lyricRecorder) Lyrics(_ context.Context, query LyricsQuery, _ *Candidate) (string, error) {
	l.lookups = append(l.lookups, query)
	return l.text, nil
}

// A Quark row knows nothing: unknown artist, "夸克曲库" album, no duration. The
// metadata the search finds has to reach the lyric query, otherwise LRCLIB is
// asked for "月光 (未知艺术家) (夸克曲库)" and answers nothing.
func TestEnrichBackfillsMetadataIntoTheLyricQuery(t *testing.T) {
	found := Candidate{
		Provider: "qqmusic", Title: "树人的梦境", Artist: "房东的猫", Album: "春生",
		SourceID: "mid-1", Duration: 269 * time.Second,
	}
	quark := Input{Title: "树人的梦境", Artist: UnknownArtist, Album: QuarkAlbum, FillMissingDuration: true}

	t.Run("the primary lyric endpoint uses the search candidate", func(t *testing.T) {
		primary := newLyricMock("qqmusic", found)
		primary.text = "[00:01.00]树人的梦境"
		lrclib := &lyricRecorder{name: "lrclib", text: "[00:09.00]wrong recording"}
		enricher := &Enricher{Primary: primary, Lyrics: lrclib}

		result, err := enricher.Enrich(context.Background(), quark)
		if err != nil {
			t.Fatal(err)
		}
		if result.Lyrics != "[00:01.00]树人的梦境" {
			t.Fatalf("lyrics %q, want the primary source's document", result.Lyrics)
		}
		if len(primary.fetched) != 1 || primary.fetched[0] != "mid-1" {
			t.Fatalf("lyric lookups %v, want one for the search hit's id", primary.fetched)
		}
		if len(lrclib.lookups) != 0 {
			t.Fatalf("LRCLIB was asked although the primary had the lyrics: %+v", lrclib.lookups)
		}
		asked := primary.lookups[0]
		if asked.Artist != "房东的猫" || asked.Album != "春生" || asked.Duration != 269*time.Second {
			t.Fatalf("lyric query %+v still carries the placeholders", asked)
		}
		if result.Artist != "房东的猫" || result.Album != "春生" || result.Duration != 269*time.Second {
			t.Fatalf("result %+v was not written back", result)
		}
	})

	t.Run("LRCLIB receives the backfilled fields", func(t *testing.T) {
		primary := newLyricMock("qqmusic", found)
		lrclib := &lyricRecorder{name: "lrclib", text: "[00:05.00]树人的梦境"}
		enricher := &Enricher{Primary: primary, Lyrics: lrclib}

		result, err := enricher.Enrich(context.Background(), quark)
		if err != nil {
			t.Fatal(err)
		}
		if result.Lyrics != "[00:05.00]树人的梦境" {
			t.Fatalf("lyrics %q", result.Lyrics)
		}
		if len(lrclib.lookups) != 1 {
			t.Fatalf("%d LRCLIB lookups, want 1: %+v", len(lrclib.lookups), lrclib.lookups)
		}
		asked := lrclib.lookups[0]
		if asked.Title != "树人的梦境" || asked.Artist != "房东的猫" || asked.Album != "春生" || asked.Duration != 269*time.Second {
			t.Fatalf("LRCLIB query %+v is missing the enriched title/artist/album/duration", asked)
		}
	})
}

// The catalogue's first hit is often a concert take. The studio recording must
// win even when the source returns the live version first.
func TestEnrichPrefersTheStudioRecordingOverTheLiveVersion(t *testing.T) {
	live := Candidate{
		Provider: "qqmusic", Title: "晴天 (Live)", Artist: "周杰伦", Album: "演唱会",
		SourceID: "live", CoverURL: "https://y.gtimg.cn/live.jpg", Duration: 311 * time.Second,
	}
	studio := Candidate{
		Provider: "qqmusic", Title: "晴天", Artist: "周杰伦", Album: "叶惠美",
		SourceID: "studio", CoverURL: "https://y.gtimg.cn/studio.jpg", Duration: 269 * time.Second,
	}
	primary := &searchMock{name: "qqmusic", hits: []Candidate{live, studio}}
	enricher := &Enricher{Primary: primary}

	result, err := enricher.Enrich(context.Background(), Input{Title: "晴天", Artist: "周杰伦", Album: "HQ"})
	if err != nil {
		t.Fatal(err)
	}
	if result.Album != "叶惠美" {
		t.Fatalf("album %q, want the studio release", result.Album)
	}
	if !strings.Contains(result.CoverURL, "studio") {
		t.Fatalf("cover %q, want the studio cover", result.CoverURL)
	}
	if len(primary.limits) == 0 || primary.limits[0] != searchLimit {
		t.Fatalf("search asked for %v hits, want %d", primary.limits, searchLimit)
	}
}

// The library's own titles are written without punctuation and with feature
// credits the catalogue does not index.
func TestTitleMatchingToleratesPunctuationAndFeatureCredits(t *testing.T) {
	cases := []struct{ library, hit string }{
		{"爸 我回来了", "爸，我回来了"},
		{"我落泪.情绪零碎", "我落泪·情绪零碎"},
		{"珊瑚海 (feat. 梁心颐)", "珊瑚海"},
		{"树人的梦境 (The tree's dreamscape)", "树人的梦境"},
	}
	for _, tc := range cases {
		t.Run(tc.library, func(t *testing.T) {
			if !(Candidate{Title: tc.hit}).MatchesTitle(tc.library) {
				t.Fatalf("%q does not match the library title %q", tc.hit, tc.library)
			}
			score := ScoreCandidate(SearchQuery{Title: tc.library, Artist: "周杰伦"}, Candidate{Title: tc.hit, Artist: "周杰伦"}, 0)
			if want := scoreTitleCleaned + scoreArtistExact; score < want {
				t.Fatalf("score %d, want at least %d", score, want)
			}
		})
	}

	// The "(feat. ...)" credit is dropped from the second search, because that
	// is the name the catalogue indexes.
	surfer := Candidate{
		Provider: "qqmusic", Title: "珊瑚海", Artist: "周杰伦", Album: "十一月的萧邦",
		SourceID: "surf",
	}
	primary := newLyricMock("qqmusic")
	primary.text = "[00:01.00]珊瑚海"
	primary.answer = func(query SearchQuery) []Candidate {
		if strings.Contains(strings.ToLower(query.Title), "feat") {
			return nil
		}
		if query.Title == surfer.Title {
			return []Candidate{surfer}
		}
		return nil
	}
	enricher := &Enricher{Primary: primary}
	result, err := enricher.Enrich(context.Background(), Input{
		Title: "珊瑚海 (feat. 梁心颐)", Artist: "周杰伦", Album: "十一月的萧邦",
	})
	if err != nil {
		t.Fatal(err)
	}
	if result.Lyrics != "[00:01.00]珊瑚海" {
		t.Fatalf("lyrics %q, want the hit's document", result.Lyrics)
	}
	if len(primary.queries) != 2 {
		t.Fatalf("searches %+v, want the original title and the cleaned one", primary.queries)
	}
	if primary.queries[1].Title != "珊瑚海" {
		t.Fatalf("second search %q, want the cleaned title", primary.queries[1].Title)
	}
}

// Rows already in the library can have the title and the artist the wrong way
// round. The pipeline has to notice and correct them.
func TestEnrichSwapsATitleAndArtistStoredTheWrongWayRound(t *testing.T) {
	cases := []struct {
		name      string
		input     Input
		hit       Candidate
		wantTitle string
		wantArtst string
		wantAlbum string
	}{
		{
			name:      "quark row",
			input:     Input{Title: "房东的猫", Artist: "树人的梦境 (The tree's dreamscape)", Album: QuarkAlbum},
			hit:       Candidate{Provider: "qqmusic", Title: "树人的梦境", Artist: "房东的猫", Album: "春生", SourceID: "a"},
			wantTitle: "树人的梦境",
			wantArtst: "房东的猫",
			wantAlbum: "春生",
		},
		{
			name:      "quality tag album",
			input:     Input{Title: "陈粒", Artist: "清透", Album: "HQ"},
			hit:       Candidate{Provider: "qqmusic", Title: "清透", Artist: "陈粒", Album: "洄游", SourceID: "b"},
			wantTitle: "清透",
			wantArtst: "陈粒",
			wantAlbum: "洄游",
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			hit := tc.hit
			primary := &searchMock{name: "qqmusic", answer: func(query SearchQuery) []Candidate {
				if query.Title == hit.Title && query.Artist == hit.Artist {
					return []Candidate{hit}
				}
				return nil
			}}
			enricher := &Enricher{Primary: primary}

			result, err := enricher.Enrich(context.Background(), tc.input)
			if err != nil {
				t.Fatal(err)
			}
			if result.Title != tc.wantTitle || result.Artist != tc.wantArtst || result.Album != tc.wantAlbum {
				t.Fatalf("result %+v, want title=%q artist=%q album=%q",
					result, tc.wantTitle, tc.wantArtst, tc.wantAlbum)
			}
			if len(primary.queries) < 2 {
				t.Fatalf("searches %+v, want a second, swapped one", primary.queries)
			}
			swapped := primary.queries[len(primary.queries)-1]
			if swapped.Title != tc.wantTitle || swapped.Artist != tc.input.Title {
				t.Fatalf("swapped query %+v, want title=%q artist=%q", swapped, tc.wantTitle, tc.input.Title)
			}
		})
	}
}

// When the primary source has nothing, Netease still knows the artist, the
// album, the cover and the duration.
func TestEnrichUsesNeteaseForMetadataWhenThePrimaryMisses(t *testing.T) {
	primary := &searchMock{name: "qqmusic"}
	fallback := &searchMock{name: "netease", hits: []Candidate{{
		Provider: "netease", Title: "晴天", Artist: "周杰伦", Album: "叶惠美",
		CoverURL: "https://p1.music.126.net/a.jpg?param=800y800", SourceID: "7",
		Duration: 269 * time.Second,
	}}}
	enricher := &Enricher{Primary: primary, Fallback: fallback}

	result, err := enricher.Enrich(context.Background(), Input{
		Title: "晴天", Artist: UnknownArtist, Album: QuarkAlbum, FillMissingDuration: true,
	})
	if err != nil {
		t.Fatal(err)
	}
	if result.Artist != "周杰伦" {
		t.Fatalf("artist %q, want the Netease answer", result.Artist)
	}
	if result.Album != "叶惠美" {
		t.Fatalf("album %q, want the Netease answer", result.Album)
	}
	if result.CoverURL == "" {
		t.Fatal("the Netease cover was not used")
	}
	if result.Duration != 269*time.Second {
		t.Fatalf("duration %v, want the Netease answer", result.Duration)
	}
	if len(fallback.limits) == 0 || fallback.limits[0] != searchLimit {
		t.Fatalf("fallback asked for %v hits, want %d", fallback.limits, searchLimit)
	}
}

// The audio quality tags the library's own parser leaves behind are not album
// names: they must be treated as missing so the album gets fetched.
func TestQualityTagsArePlaceholderAlbums(t *testing.T) {
	for _, album := range []string{"HQ", "SQ", "FLAC", "Hi-Res", "无损", "320k", "高品质", ""} {
		if !IsPlaceholderAlbum(album) {
			t.Fatalf("%q is not treated as a placeholder album", album)
		}
	}
	if IsPlaceholderAlbum("叶惠美") {
		t.Fatal("a real album was treated as a placeholder")
	}
}

// The automatic extra-lyrics acceptance used to compare raw identities, which
// killed every hit that spells the feature credit out or lists all artists.
func TestExtraLyricsAcceptsFeatureAndMultiArtistCredits(t *testing.T) {
	source := &lyricTestSource{hits: []Candidate{{
		Title: "珊瑚海 (feat. 梁心颐)", Artist: "周杰伦 / 梁心颐", SourceID: "feature",
		Duration: 260 * time.Second,
	}}}
	enricher := &Enricher{MoreLyrics: []LyricSource{{Searcher: source, Lyrics: source}}}
	text, err := enricher.FetchLyrics(context.Background(), LyricsQuery{
		Title: "珊瑚海", Artist: "周杰伦", Duration: 260 * time.Second,
	})
	if err != nil || text != "lyrics" || len(source.fetched) != 1 || source.fetched[0] != "feature" {
		t.Fatalf("text=%q fetched=%v error=%v", text, source.fetched, err)
	}
}
