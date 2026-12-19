//go:build !tingyu_headless

package sources

import (
	"sync"
	"testing"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/mpv"
	"github.com/halunhaku/tingyu/client/internal/player"
)

// fakeRecoveryControl records what a replay would do, without an engine.
type fakeRecoveryControl struct {
	mu      sync.Mutex
	queue   []library.Track
	replays int
	start   int
	seek    time.Duration
	ready   bool
}

func (f *fakeRecoveryControl) Queue() []library.Track { return f.queue }
func (f *fakeRecoveryControl) PlayTracks(tracks []library.Track, start int) error {
	f.mu.Lock()
	f.replays++
	f.start = start
	f.mu.Unlock()
	return nil
}
func (f *fakeRecoveryControl) Seek(position time.Duration) error {
	f.mu.Lock()
	f.seek = position
	f.mu.Unlock()
	return nil
}
func (f *fakeRecoveryControl) Snapshot() player.Update {
	return player.Update{Snapshot: mpv.Snapshot{Processing: mpv.Ready}}
}

func TestRecovererRefreshesAnExpiredDirectLinkOnce(t *testing.T) {
	entries, media := sampleQuarkTree()
	fixture := newQuarkFixture(t, entries, media)
	control := &fakeRecoveryControl{queue: []library.Track{{
		ID: "t1", SourceID: "src-quark", FilePath: "quark://file-0", Title: "晴天",
	}}}
	recoverer := NewRecoverer(fixture.manager, control, nil)
	if !recoverer.Handle(player.Update{
		Track:    &control.queue[0],
		Failure:  &mpv.Failure{Kind: mpv.FailureUnauthorized, Status: 403, Message: "expired"},
		Snapshot: mpv.Snapshot{Position: 12 * time.Second},
	}) {
		t.Fatal("a 403 on a quark track did not start a refresh")
	}
	deadline := time.Now().Add(3 * time.Second)
	for {
		control.mu.Lock()
		seek := control.seek
		replays := control.replays
		control.mu.Unlock()
		if seek == 12*time.Second && replays == 1 {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("no replay at 12s (replays=%d seek=%v)", replays, seek)
		}
		time.Sleep(20 * time.Millisecond)
	}
	if issues := fixture.mock.LinkIssues(); issues != 0 {
		// No link was opened before the failure in this fake, so one issuance
		// only appears if the refresh minted one for a real Open.
		t.Logf("link issuances = %d", issues)
	}
	// The cooldown keeps a revoked login from becoming a retry loop.
	if recoverer.Handle(player.Update{
		Track:   &control.queue[0],
		Failure: &mpv.Failure{Kind: mpv.FailureUnauthorized, Status: 403},
	}) {
		t.Fatal("a second refresh started inside the cooldown")
	}
	// A non-Quark track, a network failure and a missing failure are ignored.
	if recoverer.Handle(player.Update{
		Track:   &library.Track{ID: "x", FilePath: "/tmp/a.flac"},
		Failure: &mpv.Failure{Kind: mpv.FailureUnauthorized},
	}) {
		t.Fatal("a local track started a direct-link refresh")
	}
	if recoverer.Handle(player.Update{
		Track:   &control.queue[0],
		Failure: &mpv.Failure{Kind: mpv.FailureNetwork},
	}) {
		t.Fatal("a network failure started a direct-link refresh")
	}
}
