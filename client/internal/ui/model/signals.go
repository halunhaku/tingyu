package model

import (
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// stateSignals holds the MyGo 1.0 reactive signals paired with State.
// Every view binding subscribes to these signals instead of polling on every frame.
type stateSignals struct {
	page     *ui.Signal[string]
	onboard  *ui.Signal[bool]
	settings *ui.Signal[Settings]
	desktop  *ui.Signal[tokens.Desktop]

	playerVer  *ui.Signal[uint64]
	dataVer    *ui.Signal[uint64]
	overlayVer *ui.Signal[uint64]
	tickWake   *ui.Signal[uint64]

	queueSelected  *ui.Signal[int]
	detailSelected *ui.Signal[int]
	lyricsSelected *ui.Signal[int]
	albumsSelected *ui.Signal[string]
	artistSelected *ui.Signal[string]

	paletteOpen     *ui.Signal[bool]
	matchOpen       *ui.Signal[bool]
	lyricSearchOpen *ui.Signal[bool]
	sourceFormOpen  *ui.Signal[bool]
}

func (s *State) initSignals() {
	if s.sig.page != nil {
		return
	}
	s.sig = stateSignals{
		page:            ui.NewSignal(s.page),
		onboard:         ui.NewSignal(s.ShouldOnboard()),
		settings:        ui.NewSignal(s.settings),
		desktop:         ui.NewSignal(s.desktop),
		playerVer:       ui.NewSignal(uint64(1)),
		dataVer:         ui.NewSignal(uint64(1)),
		overlayVer:      ui.NewSignal(uint64(1)),
		tickWake:        ui.NewSignal(uint64(1)),
		queueSelected:   ui.NewSignal(s.queueSelected),
		detailSelected:  ui.NewSignal(s.detailSelected),
		lyricsSelected:  ui.NewSignal(-1),
		albumsSelected:  ui.NewSignal(""),
		artistSelected:  ui.NewSignal(""),
		paletteOpen:     ui.NewSignal(s.palette.Open),
		matchOpen:       ui.NewSignal(s.match.Open),
		lyricSearchOpen: ui.NewSignal(s.lyricSearch.Open),
		sourceFormOpen:  ui.NewSignal(s.sourceForm.Open),
	}
}

// PageSignal follows the active page.
func (s *State) PageSignal() *ui.Signal[string] {
	s.initSignals()
	return s.sig.page
}

// OnboardSignal follows ShouldOnboard().
func (s *State) OnboardSignal() *ui.Signal[bool] {
	s.initSignals()
	return s.sig.onboard
}

// SettingsSignal follows the appearance settings.
func (s *State) SettingsSignal() *ui.Signal[Settings] {
	s.initSignals()
	return s.sig.settings
}

// DesktopSignal follows the desktop appearance (Omarchy theme & Hyprland rounding).
func (s *State) DesktopSignal() *ui.Signal[tokens.Desktop] {
	s.initSignals()
	return s.sig.desktop
}

// PlayerVersion subscribes the caller to playback/queue/volume/scrub updates.
func (s *State) PlayerVersion() uint64 {
	s.initSignals()
	return s.sig.playerVer.Get()
}

// BumpPlayer notifies playback subscribers.
func (s *State) BumpPlayer() {
	s.initSignals()
	s.sig.playerVer.Set(s.sig.playerVer.Peek() + 1)
}

// DataVersion subscribes the caller to library, source, scan, playlist, and page-content updates.
func (s *State) DataVersion() uint64 {
	s.initSignals()
	return s.sig.dataVer.Get()
}

// BumpData notifies content subscribers and refreshes derived signals.
func (s *State) BumpData() {
	s.initSignals()
	s.sig.onboard.Set(s.ShouldOnboard())
	s.sig.dataVer.Set(s.sig.dataVer.Peek() + 1)
}

// OverlayVersion subscribes the caller to palette, match, lyric-search, and source-form updates.
func (s *State) OverlayVersion() uint64 {
	s.initSignals()
	return s.sig.overlayVer.Get()
}

// BumpOverlay notifies overlay/dialog subscribers and syncs open flags.
func (s *State) BumpOverlay() {
	s.initSignals()
	s.sig.paletteOpen.Set(s.palette.Open)
	s.sig.matchOpen.Set(s.match.Open)
	s.sig.lyricSearchOpen.Set(s.lyricSearch.Open)
	s.sig.sourceFormOpen.Set(s.sourceForm.Open)
	s.sig.overlayVer.Set(s.sig.overlayVer.Peek() + 1)
}

// syncPage updates page signal and overlay/data signals after navigation.
func (s *State) syncPage() {
	s.initSignals()
	s.sig.page.Set(s.page)
	s.sig.onboard.Set(s.ShouldOnboard())
	s.sig.detailSelected.Set(s.detailSelected)
	s.sig.dataVer.Set(s.sig.dataVer.Peek() + 1)
}

// PaletteOpenSignal follows palette visibility.
func (s *State) PaletteOpenSignal() *ui.Signal[bool] {
	s.initSignals()
	return s.sig.paletteOpen
}

// MatchOpenSignal follows the match dialog visibility.
func (s *State) MatchOpenSignal() *ui.Signal[bool] {
	s.initSignals()
	return s.sig.matchOpen
}

// LyricSearchOpenSignal follows the lyric search dialog visibility.
func (s *State) LyricSearchOpenSignal() *ui.Signal[bool] {
	s.initSignals()
	return s.sig.lyricSearchOpen
}

// SourceFormOpenSignal follows the remote source form visibility.
func (s *State) SourceFormOpenSignal() *ui.Signal[bool] {
	s.initSignals()
	return s.sig.sourceFormOpen
}

// QueueSelectedSignal tracks the keyboard-selected row in the queue list (-1 for none).
func (s *State) QueueSelectedSignal() *ui.Signal[int] {
	s.initSignals()
	return s.sig.queueSelected
}

// QueueSelected returns the chosen queue row index (-1 for none).
func (s *State) QueueSelected() int {
	s.initSignals()
	return s.sig.queueSelected.Peek()
}

// SetQueueSelected sets the chosen queue row index.
func (s *State) SetQueueSelected(row int) {
	s.initSignals()
	s.queueSelected = row
	s.sig.queueSelected.Set(row)
}

// DetailSelectedSignal tracks the keyboard-selected row in album/artist detail lists (-1 for none).
func (s *State) DetailSelectedSignal() *ui.Signal[int] {
	s.initSignals()
	return s.sig.detailSelected
}

// DetailSelected returns the chosen detail row index (-1 for none).
func (s *State) DetailSelected() int {
	s.initSignals()
	return s.sig.detailSelected.Peek()
}

// SetDetailSelected sets the chosen detail row index.
func (s *State) SetDetailSelected(row int) {
	s.initSignals()
	s.detailSelected = row
	s.sig.detailSelected.Set(row)
}

// LyricsSelectedSignal tracks the active/selected lyric row.
func (s *State) LyricsSelectedSignal() *ui.Signal[int] {
	s.initSignals()
	return s.sig.lyricsSelected
}

// AlbumsSelectedSignal tracks the selected album key in the albums grid.
func (s *State) AlbumsSelectedSignal() *ui.Signal[string] {
	s.initSignals()
	return s.sig.albumsSelected
}

// ArtistsSelectedSignal tracks the selected artist key in the artists list.
func (s *State) ArtistsSelectedSignal() *ui.Signal[string] {
	s.initSignals()
	return s.sig.artistSelected
}

// TickWakeVersion subscribes the shell tick pump to pagination or debounce requests.
func (s *State) TickWakeVersion() uint64 {
	s.initSignals()
	return s.sig.tickWake.Get()
}

// WakeTick nudges the shell tick pump without bumping unrelated content signals.
func (s *State) WakeTick() {
	s.initSignals()
	s.sig.tickWake.Set(s.sig.tickWake.Peek() + 1)
}

// HasPendingWork reports whether async page loads or debounce timers need another Tick soon.
func (s *State) HasPendingWork() bool {
	if s.stale {
		return true
	}
	if s.live != nil && s.live.Revision() != s.revision {
		return true
	}
	if s.search.Pending() || s.search.NeedsResults() || s.palette.Pending() {
		return true
	}
	if !s.Settled() {
		return true
	}
	return false
}
