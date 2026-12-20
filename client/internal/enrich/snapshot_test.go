package enrich

import (
	"context"
	"errors"
	"sync"
	"testing"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/metadata"
)

type guardedLibrary struct {
	*fakeLibrary
}

func (g *guardedLibrary) ApplyEnrichmentUnchanged(_ context.Context, expected library.Track, fields library.EnrichmentFields) (bool, error) {
	g.mu.Lock()
	defer g.mu.Unlock()
	current, ok := g.tracks[expected.ID]
	if !ok {
		return false, errors.New("unknown track")
	}
	if current.Title != expected.Title || current.Artist != expected.Artist || current.Album != expected.Album ||
		current.Lyrics != expected.Lyrics || current.CoverArtPath != expected.CoverArtPath || current.CoverArtURL != expected.CoverArtURL {
		return false, library.ErrEnrichmentChanged
	}
	current.Title = firstNonEmpty(fields.Title, current.Title)
	current.Artist = firstNonEmpty(fields.Artist, current.Artist)
	current.Album = firstNonEmpty(fields.Album, current.Album)
	current.Lyrics = firstNonEmpty(fields.Lyrics, current.Lyrics)
	current.CoverArtPath = firstNonEmpty(fields.CoverArtPath, current.CoverArtPath)
	current.CoverArtURL = firstNonEmpty(fields.CoverArtURL, current.CoverArtURL)
	g.tracks[expected.ID] = current
	return !fields.Empty(), nil
}

func TestAutomaticEnrichUsesSnapshotGuard(t *testing.T) {
	original := library.Track{ID: "a", Title: "Original", Artist: "未知艺术家", Album: "未知专辑"}
	fake := newFakeLibrary(original)
	guarded := &guardedLibrary{fakeLibrary: fake}
	svc := newService(t, guarded, &metadata.Enricher{Primary: &fakeSearcher{hit: metadata.Candidate{
		Title: "Original", Artist: "Found Artist", Album: "Found Album",
	}}}, 1)
	// A manual edit lands while the network lookup is in flight.
	fake.tracks["a"] = library.Track{ID: "a", Title: "Manual", Artist: "未知艺术家", Album: "未知专辑"}
	result := svc.EnrichTrack(context.Background(), original)
	if !errors.Is(result.Err, library.ErrEnrichmentChanged) {
		t.Fatalf("result.Err = %v, want ErrEnrichmentChanged", result.Err)
	}
	if got := fake.tracks["a"]; got.Title != "Manual" || got.Artist != "未知艺术家" {
		t.Fatalf("manual edit overwritten: %+v", got)
	}
}

func TestInflightKeySeparatesManualOverrides(t *testing.T) {
	base := library.Track{ID: "a", Title: "ordinary", Artist: "artist", Album: "album"}
	overridden := base
	overridden.Title = "manual title"
	if inflightKey(base) == inflightKey(overridden) {
		t.Fatal("manual override shares inflight key with ordinary task")
	}
}

func TestConcurrentOverridesDoNotShareInflight(t *testing.T) {
	original := library.Track{ID: "a", Title: "ordinary", Artist: "artist", Album: "album"}
	lib := newFakeLibrary(original)
	searcher := &fakeSearcher{delay: 60 * time.Millisecond, hit: metadata.Candidate{Title: "Hit", Artist: "Hit Artist"}}
	svc := newService(t, lib, &metadata.Enricher{Primary: searcher}, 1)
	var wg sync.WaitGroup
	for _, title := range []string{"ordinary", "manual title"} {
		wg.Add(1)
		go func(title string) {
			defer wg.Done()
			track := original
			track.Title = title
			_ = svc.EnrichTrack(context.Background(), track)
		}(title)
	}
	wg.Wait()
	if calls := searcher.calls.Load(); calls != 2 {
		t.Fatalf("searcher calls = %d, want 2 (override must not join ordinary request)", calls)
	}
}
