// Package enrich turns metadata results into library writes and cover files.
//
// It is the layer app/data/enrichment_service.dart was: internal/metadata only
// fetches, internal/library only writes rows, and this package owns the
// decisions between them — which fields to apply, when to save a cover, how
// many tracks one session may enrich, and what "offline" means for the UI.
//
// The in-flight map is the Dart service's _inFlight: the automatic pass, the
// playback trigger and the manual trigger for the same track share one
// request, so a library open cannot multiply traffic to the upstreams.
package enrich

import (
	"context"
	"errors"
	"strings"
	"sync"

	"github.com/halunhaku/tingyu/client/internal/images"
	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/metadata"
)

// DefaultSessionQuota is how many tracks one session enriches automatically
// (plan §2.4 #34: at most 60, so opening a large library cannot hammer the
// upstreams). A manual pass and the match dialog are not limited.
const DefaultSessionQuota = 60

// Library is the write side this service needs.
type Library interface {
	EnrichmentTargets(ctx context.Context, limit int) ([]library.EnrichmentTarget, error)
	ApplyEnrichment(ctx context.Context, id string, fields library.EnrichmentFields) (bool, error)
	ReferencedCovers(ctx context.Context) (map[string]bool, error)
}

// Result is one track's outcome.
type Result struct {
	TrackID string
	Title   string
	Changed bool
	Offline bool
	Skipped bool
	Sources []string
	// Fields is what was written (empty when nothing was).
	Fields library.EnrichmentFields
	Err    error
}

// Summary counts one pass.
type Summary struct {
	Attempted int
	Changed   int
	Offline   int
	Skipped   int
	Failed    int
	Covers    int
	Lyrics    int
}

// Stats are the service's lifetime counters, which the settings page and the
// acceptance record quote.
type Stats struct {
	Attempted int
	Changed   int
	Offline   int
	Skipped   int
	Failed    int
	Covers    int
	Lyrics    int
	// SessionUsed is how much of the automatic quota is gone.
	SessionUsed  int
	SessionQuota int
}

// Service performs enrichment.
type Service struct {
	Library  Library
	Enricher *metadata.Enricher
	Covers   *images.Store
	Fetcher  *images.Fetcher
	Log      func(format string, args ...any)
	// Quota bounds automatic enrichment; zero uses DefaultSessionQuota and a
	// negative value disables the automatic pass entirely.
	Quota int

	mu       sync.Mutex
	inflight map[string]*call
	stats    Stats
}

type call struct {
	done   chan struct{}
	result Result
}

// EnrichTrack enriches one track. Concurrent calls for the same id share one
// request. An upstream failure never becomes an error the UI must show: it
// lands in Result.Offline or Result.Err for the log only.
func (s *Service) EnrichTrack(ctx context.Context, track library.Track) Result {
	return s.enrichTrack(ctx, track, track)
}

// EnrichTrackWithSnapshot runs the no-AI match using track's (possibly
// overridden) search names but writes back only if the row still matches the
// expected database snapshot.
func (s *Service) EnrichTrackWithSnapshot(ctx context.Context, track, expected library.Track) Result {
	if expected.ID == "" || expected.ID != track.ID {
		expected = track
	}
	return s.enrichTrack(ctx, track, expected)
}

func (s *Service) enrichTrack(ctx context.Context, track, expected library.Track) Result {
	if s == nil || s.Library == nil || s.Enricher == nil {
		return Result{TrackID: track.ID, Title: track.Title, Err: errors.New("enrich: service is not configured")}
	}
	key := inflightKey(track)
	s.mu.Lock()
	if s.inflight == nil {
		s.inflight = map[string]*call{}
	}
	if running, ok := s.inflight[key]; ok {
		s.mu.Unlock()
		select {
		case <-running.done:
			return running.result
		case <-ctx.Done():
			return Result{TrackID: track.ID, Title: track.Title, Err: ctx.Err()}
		}
	}
	running := &call{done: make(chan struct{})}
	s.inflight[key] = running
	s.mu.Unlock()

	result := s.enrichConfirmed(ctx, track, nil, expected)

	s.mu.Lock()
	delete(s.inflight, key)
	s.stats.Attempted++
	switch {
	case result.Err != nil:
		s.stats.Failed++
	default:
		if result.Changed {
			s.stats.Changed++
			if result.Fields.CoverArtPath != "" {
				s.stats.Covers++
			}
			if result.Fields.Lyrics != "" {
				s.stats.Lyrics++
			}
		}
		if result.Offline {
			// Offline and Changed are independent: a file-name cleanup can
			// land while every request failed.
			s.stats.Offline++
		} else if !result.Changed {
			s.stats.Skipped++
		}
	}
	s.mu.Unlock()

	running.result = result
	close(running.done)
	return result
}

// inflightKey keeps requests with different search names separate: a manual
// title/artist/album override must not join (and receive the result of) the
// ordinary task for the same track id.
func inflightKey(track library.Track) string {
	return track.ID + "\x00" + track.Title + "\x00" + track.Artist + "\x00" + track.Album
}

// EnrichRecognized searches using explicitly confirmed AI names, preserving them
// even when a metadata provider suggests different tags. Existing assets stay.
func (s *Service) EnrichRecognized(ctx context.Context, track library.Track, names metadata.AIResult) Result {
	expected := track
	track.Title = strings.TrimSpace(names.Title)
	if strings.TrimSpace(names.Artist) != "" {
		track.Artist = strings.TrimSpace(names.Artist)
	}
	if strings.TrimSpace(names.Album) != "" {
		track.Album = strings.TrimSpace(names.Album)
	}
	return s.enrichConfirmed(ctx, track, &names, expected)
}

func (s *Service) enrichConfirmed(ctx context.Context, track library.Track, confirmed *metadata.AIResult, expected ...library.Track) Result {
	result := Result{TrackID: track.ID, Title: track.Title}
	enriched, err := s.Enricher.Enrich(ctx, metadata.Input{
		Title:               track.Title,
		Artist:              track.Artist,
		Album:               track.Album,
		Lyrics:              track.Lyrics,
		HasCover:            track.CoverArtPath != "" || track.CoverArtURL != "",
		Duration:            track.Duration,
		FillMissingDuration: track.Duration <= 0,
	})
	if err != nil {
		result.Err = err
		return result
	}
	result.Offline = enriched.Offline
	result.Sources = enriched.Sources
	result.Skipped = enriched.Skipped
	if !enriched.Changed && confirmed == nil {
		return result
	}
	fields := library.EnrichmentFields{
		Title:    enriched.Title,
		Artist:   enriched.Artist,
		Album:    enriched.Album,
		Lyrics:   enriched.Lyrics,
		Duration: enriched.Duration,
	}
	if confirmed != nil {
		fields.Title, fields.Artist, fields.Album = track.Title, track.Artist, track.Album
	}
	if enriched.CoverURL != "" && s.Fetcher != nil {
		name, _, err := s.Fetcher.Cover(ctx, enriched.CoverURL)
		if err != nil {
			// The cover is the one field that can fail alone; the rest still
			// lands, and the failure is logged rather than shown.
			s.logf("enrich: cover for %q: %v", track.Title, err)
		} else if name != "" {
			fields.CoverArtPath = name
			fields.CoverArtURL = enriched.CoverURL
		}
	}
	if fields.Empty() {
		return result
	}
	if ctx.Err() != nil {
		result.Err = ctx.Err()
		return result
	}
	var changed bool
	if guarded, ok := s.Library.(interface {
		ApplyEnrichmentUnchanged(context.Context, library.Track, library.EnrichmentFields) (bool, error)
	}); ok {
		snapshot := track
		if len(expected) > 0 {
			snapshot = expected[0]
		}
		changed, err = guarded.ApplyEnrichmentUnchanged(ctx, snapshot, fields)
	} else {
		changed, err = s.Library.ApplyEnrichment(ctx, track.ID, fields)
	}
	if err != nil {
		result.Err = err
		return result
	}
	result.Changed = changed
	result.Fields = fields
	if changed {
		s.logf("enrich: %s %q → title=%q artist=%q album=%q lyrics=%d cover=%q sources=%v",
			track.ID, track.Title, fields.Title, fields.Artist, fields.Album,
			len(fields.Lyrics), fields.CoverArtPath, result.Sources)
	}
	return result
}

// Pass is a progress snapshot of EnrichTargets.
type Pass struct {
	Done     int
	Total    int
	Current  string
	Summary  Summary
	Finished bool
	// Stopped is why the pass stopped early: "quota" or "cancelled".
	Stopped string
}

// EnrichTargets runs an automatic pass over the tracks that need it, up to the
// session quota. progress (optional) is called after every track and once at
// the end; cancel (optional) is polled before each track.
func (s *Service) EnrichTargets(ctx context.Context, limit int, progress func(Pass), cancel func() bool) Summary {
	return s.enrichTargets(ctx, limit, progress, cancel, true)
}

// EnrichAllTargets is an explicit user pass, independent of the automatic quota.
func (s *Service) EnrichAllTargets(ctx context.Context, limit int, progress func(Pass), cancel func() bool) Summary {
	return s.enrichTargets(ctx, limit, progress, cancel, false)
}

func (s *Service) enrichTargets(ctx context.Context, limit int, progress func(Pass), cancel func() bool, automatic bool) Summary {
	summary := Summary{}
	if s == nil || s.Library == nil || s.Enricher == nil {
		return summary
	}
	quota := s.Quota
	if quota == 0 {
		quota = DefaultSessionQuota
	}
	if automatic && quota < 0 {
		return summary
	}
	targets, err := s.Library.EnrichmentTargets(ctx, limit)
	if err != nil {
		s.logf("enrich: read targets: %v", err)
		return summary
	}
	pass := Pass{Total: len(targets)}
	report := func() {
		if progress != nil {
			progress(pass)
		}
	}
	report()
	for _, target := range targets {
		if cancel != nil && cancel() {
			pass.Stopped = "cancelled"
			pass.Finished = true
			report()
			return summary
		}
		s.mu.Lock()
		used := s.stats.SessionUsed
		quotaReached := used >= quota
		s.mu.Unlock()
		if automatic && quotaReached {
			pass.Stopped = "quota"
			pass.Finished = true
			report()
			return summary
		}
		if automatic {
			s.mu.Lock()
			s.stats.SessionUsed++
			s.mu.Unlock()
		}

		pass.Current = target.Track.Title
		report() // Show the current track before waiting for network providers.
		result := s.EnrichTrack(ctx, target.Track)
		summary.Attempted++
		switch {
		case result.Err != nil:
			summary.Failed++
		default:
			if result.Changed {
				summary.Changed++
				if result.Fields.CoverArtPath != "" {
					summary.Covers++
				}
				if result.Fields.Lyrics != "" {
					summary.Lyrics++
				}
			}
			if result.Offline {
				summary.Offline++
			} else if !result.Changed {
				summary.Skipped++
			}
		}
		pass.Done++
		pass.Current = target.Track.Title
		pass.Summary = summary
		report()
	}
	pass.Finished = true
	report()
	return summary
}

// ManualMatch only writes reviewed fields. Empty lyrics preserve the current text.
func (s *Service) ManualMatch(ctx context.Context, track library.Track, title, artist, album, coverURL, lyrics string) Result {
	result := Result{TrackID: track.ID, Title: track.Title}
	if s == nil || s.Library == nil || s.Enricher == nil {
		result.Err = errors.New("enrich: service is not configured")
		return result
	}
	fields := library.EnrichmentFields{
		Title:  strings.TrimSpace(title),
		Artist: strings.TrimSpace(artist),
		Album:  strings.TrimSpace(album),
	}
	if coverURL != "" {
		if s.Fetcher == nil {
			result.Err = errors.New("enrich: no cover fetcher")
			return result
		}
		name, _, err := s.Fetcher.Cover(ctx, coverURL)
		if err != nil {
			s.logf("enrich: manual cover %q: %v", coverURL, err)
		} else if name != "" {
			fields.CoverArtPath = name
			fields.CoverArtURL = coverURL
		}
	}
	fields.Lyrics = lyrics
	var changed bool
	var err error
	if guarded, ok := s.Library.(interface {
		ApplyEnrichmentUnchanged(context.Context, library.Track, library.EnrichmentFields) (bool, error)
	}); ok {
		changed, err = guarded.ApplyEnrichmentUnchanged(ctx, track, fields)
	} else {
		changed, err = s.Library.ApplyEnrichment(ctx, track.ID, fields)
	}
	if err != nil {
		result.Err = err
		return result
	}
	result.Changed = changed
	result.Fields = fields
	result.Skipped = !changed
	if changed {
		s.logf("enrich: manual match %q → title=%q artist=%q album=%q cover=%q lyrics=%d",
			track.Title, fields.Title, fields.Artist, fields.Album, fields.CoverArtPath, len(fields.Lyrics))
	}
	return result
}

// PruneCovers removes cover files no track references any more and returns how
// many went. The library deletion path calls this too; enrichment adds new
// files, so a pass over an edited library can drop the ones it replaced.
func (s *Service) PruneCovers(ctx context.Context) (int, error) {
	if s == nil || s.Library == nil || s.Covers == nil {
		return 0, nil
	}
	keep, err := s.Library.ReferencedCovers(ctx)
	if err != nil {
		return 0, err
	}
	return s.Covers.Prune(keep)
}

// Stats returns the counters.
func (s *Service) Stats() Stats {
	if s == nil {
		return Stats{}
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	stats := s.stats
	stats.SessionQuota = s.Quota
	if stats.SessionQuota == 0 {
		stats.SessionQuota = DefaultSessionQuota
	}
	return stats
}

// CoverStore returns the store (nil-safe) so the UI can show its counters.
func (s *Service) CoverStore() *images.Store {
	if s == nil {
		return nil
	}
	return s.Covers
}

// FetcherStats returns the download counters.
func (s *Service) FetcherStats() images.FetchStats {
	if s == nil || s.Fetcher == nil {
		return images.FetchStats{}
	}
	return s.Fetcher.Stats()
}

func (s *Service) logf(format string, args ...any) {
	if s != nil && s.Log != nil {
		s.Log(format, args...)
	}
}
