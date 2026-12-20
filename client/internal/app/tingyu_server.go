package app

// Desktop wiring for a remote tingyu-server source: add/update the source
// after a live /info check, sync it through sources.Manager, write favourites,
// lyrics and play reports back to the server, and lazily cache server-side
// lyrics locally when a remote track has none.

import (
	"context"
	"errors"
	"net/url"
	"strings"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/sources"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
)

// AddTingyuServerSource validates the address and token, tests /info, stores
// the token in the Keychain and creates or updates the source row.
func (a *application) AddTingyuServerSource(values model.SourceFormValues) {
	go a.addTingyuServerSource(values)
}

func (a *application) addTingyuServerSource(values model.SourceFormValues) {
	if a.lib == nil || !a.lib.Writable() || a.sourceMgr == nil || a.creds == nil {
		a.setFormMessage("只读模式：本次以 TINGYU_READ_ONLY=1 打开，不能添加来源；去掉该变量后重试")
		return
	}
	id := strings.TrimSpace(values.Editing)
	if id == "" {
		id = newSourceID()
	}
	baseURL, err := sources.NormalizeTingyuServerURL(values.URL)
	if err != nil {
		a.setFormMessage(err.Error())
		return
	}
	token := strings.TrimSpace(values.ServerToken)
	if token == "" && strings.TrimSpace(values.Editing) != "" {
		stored, found, readErr := a.creds.TingyuServerToken(id)
		if readErr != nil {
			a.setFormMessage("读取听屿服务端令牌失败：" + readErr.Error())
			return
		}
		if found {
			token = stored
		}
	}
	if token == "" {
		a.setFormMessage("请填写听屿服务端访问令牌")
		return
	}
	adapter, err := sources.NewTingyuServer(sources.TingyuServerOptions{
		SourceID: id,
		BaseURL:  baseURL,
		Token:    token,
		HTTP:     sources.NewHTTPClient(20 * time.Second),
		Logf:     a.logf,
	})
	if err != nil {
		a.setFormMessage(err.Error())
		return
	}
	started := time.Now()
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	info, err := adapter.TestConnection(ctx)
	cancel()
	if err != nil {
		a.logf("sources: tingyu_server test failed: %v", err)
		a.setFormMessage(err.Error())
		return
	}
	a.logf("sources: tingyu_server connection ok in %s: v%s, %d tracks",
		time.Since(started).Round(time.Millisecond), info.Version, info.Tracks)

	name := strings.TrimSpace(values.Name)
	if name == "" {
		if parsed, parseErr := url.Parse(baseURL); parseErr == nil && parsed.Host != "" {
			name = parsed.Host
		} else {
			name = "听屿服务端"
		}
	}
	source := library.Source{
		ID:         id,
		Name:       name,
		Kind:       sources.KindTingyuServer,
		ServerURL:  baseURL,
		SyncStatus: "未同步",
	}
	if existing, found, lookupErr := a.sourceMgr.Source(context.Background(), id); lookupErr == nil && found && existing.Kind == sources.KindTingyuServer {
		source.TrackCount = existing.TrackCount
		source.LastSyncedAt = existing.LastSyncedAt
	}
	if err := a.creds.SetTingyuServerToken(id, token); err != nil {
		a.setFormMessage("保存令牌到钥匙串失败：" + err.Error())
		return
	}
	if err := a.lib.UpsertSource(context.Background(), source); err != nil {
		a.setFormMessage("保存来源失败：" + err.Error())
		return
	}
	a.sourceMgr.Invalidate(id)
	a.logf("sources: saved tingyu_server source %s (%s)", name, baseURL)
	a.reloadSources()
	a.closeForm()
	a.syncRemote(source)
}

// tingyuServerFor resolves a track whose library path belongs to a
// tingyu_server source. ok is false for tracks from other sources.
func (a *application) tingyuServerFor(track library.Track) (*sources.TingyuServer, string, bool, error) {
	if !strings.HasPrefix(track.FilePath, sources.TingyuServerURIScheme) {
		return nil, "", false, nil
	}
	remoteID, err := sources.ParseTingyuTrackPath(track.FilePath)
	if err != nil {
		return nil, "", false, err
	}
	if a.sourceMgr == nil {
		return nil, "", true, errors.New("来源层不可用")
	}
	source, found, err := a.sourceMgr.Source(context.Background(), track.SourceID)
	if err != nil {
		return nil, "", true, err
	}
	if !found || source.Kind != sources.KindTingyuServer {
		return nil, "", false, nil
	}
	adapter, err := a.sourceMgr.Adapter(context.Background(), source)
	if err != nil {
		return nil, "", true, err
	}
	server, ok := adapter.(*sources.TingyuServer)
	if !ok {
		return nil, "", true, errors.New("来源适配器不是听屿服务端")
	}
	return server, remoteID, true, nil
}

// LoadRemoteLyrics implements model.RemoteLyricActions.
func (a *application) LoadRemoteLyrics(track library.Track) {
	a.fetchRemoteLyrics(track)
}

// maybeFetchRemoteLyrics lazily fetches server lyrics for a playing track
// whose local lyrics are still empty.
func (a *application) maybeFetchRemoteLyrics(track library.Track) {
	if strings.TrimSpace(track.Lyrics) != "" || !strings.HasPrefix(track.FilePath, sources.TingyuServerURIScheme) {
		return
	}
	a.fetchRemoteLyrics(track)
}

func (a *application) fetchRemoteLyrics(track library.Track) {
	if a.lib == nil || strings.TrimSpace(track.Lyrics) != "" {
		return
	}
	if !strings.HasPrefix(track.FilePath, sources.TingyuServerURIScheme) {
		return
	}
	a.remoteLyricMu.Lock()
	if a.remoteLyricInflight == nil {
		a.remoteLyricInflight = map[string]bool{}
	}
	if a.remoteLyricLoaded == nil {
		a.remoteLyricLoaded = map[string]bool{}
	}
	if a.remoteLyricInflight[track.ID] || a.remoteLyricLoaded[track.ID] {
		a.remoteLyricMu.Unlock()
		return
	}
	a.remoteLyricInflight[track.ID] = true
	a.remoteLyricMu.Unlock()
	go func() {
		defer func() {
			a.remoteLyricMu.Lock()
			delete(a.remoteLyricInflight, track.ID)
			a.remoteLyricLoaded[track.ID] = true
			a.remoteLyricMu.Unlock()
		}()
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		server, remoteID, ok, err := a.tingyuServerFor(track)
		if err != nil {
			a.logf("sources: tingyu_server lyrics resolve %q: %v", track.Title, err)
			return
		}
		if !ok {
			return
		}
		lyrics, err := server.FetchLyrics(ctx, remoteID)
		if err != nil {
			a.logf("sources: tingyu_server lyrics fetch %q: %v", track.Title, err)
			return
		}
		if strings.TrimSpace(lyrics) == "" {
			return
		}
		if a.lib.Writable() {
			writeCtx, writeCancel := context.WithTimeout(context.Background(), 5*time.Second)
			if _, err := a.lib.ReplaceLyrics(writeCtx, track.ID, lyrics, track.Lyrics); err != nil {
				a.logf("sources: tingyu_server lyrics cache %q: %v", track.Title, err)
			}
			writeCancel()
		}
		a.logf("sources: tingyu_server lyrics loaded for %q (%d bytes)", track.Title, len(lyrics))
		a.updateWindow(func() { a.model.State().SetRemoteLyrics(track.ID, lyrics) })
	}()
}

// reportServerPlayed records a play on the server once per track start. It
// mirrors the controller's local RecordPlay and never blocks playback.
func (a *application) reportServerPlayed(track library.Track, snapshotDuration time.Duration) {
	if a.reportedServerPlayID == track.ID {
		return
	}
	a.reportedServerPlayID = track.ID
	if !strings.HasPrefix(track.FilePath, sources.TingyuServerURIScheme) {
		return
	}
	duration := track.Duration
	if duration <= 0 && snapshotDuration > 0 {
		duration = snapshotDuration
	}
	durationMs := int64(duration / time.Millisecond)
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		server, remoteID, ok, err := a.tingyuServerFor(track)
		if err != nil {
			a.logf("sources: tingyu_server play report resolve %q: %v", track.Title, err)
			return
		}
		if !ok {
			return
		}
		if err := server.ReportPlayed(ctx, remoteID, durationMs); err != nil {
			a.logf("sources: tingyu_server play report %q failed: %v", track.Title, err)
			return
		}
		a.logf("sources: tingyu_server play reported for %q", track.Title)
	}()
}

// syncTingyuServerFavorite writes a favourite toggle back to the server.
func (a *application) syncTingyuServerFavorite(track library.Track, favorite bool) {
	server, remoteID, ok, err := a.tingyuServerFor(track)
	if err != nil {
		a.logf("sources: tingyu_server favorite resolve %q: %v", track.Title, err)
		return
	}
	if !ok {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := server.SetFavorite(ctx, remoteID, favorite); err != nil {
		a.logf("sources: tingyu_server favorite %q failed: %v", track.Title, err)
		return
	}
	a.logf("sources: tingyu_server favorite %q=%v", track.Title, favorite)
}

// syncTingyuServerLyrics writes manually saved lyrics through to the server.
func (a *application) syncTingyuServerLyrics(track library.Track, lyrics, previous string) error {
	server, remoteID, ok, err := a.tingyuServerFor(track)
	if err != nil {
		return err
	}
	if !ok {
		return nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	changed, err := server.SaveLyrics(ctx, remoteID, lyrics, previous)
	if err != nil {
		return err
	}
	a.logf("sources: tingyu_server lyrics saved for %q (changed=%v)", track.Title, changed)
	return nil
}
