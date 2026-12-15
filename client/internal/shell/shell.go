// Package shell is the M4 window: sidebar, page dispatch, transport, command
// palette and the keyboard shortcuts. It holds no window, no database handle
// and no engine; the app package wires its actions to the playback kernel.
package shell

import (
	"strconv"
	"time"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/metadata"
	"github.com/halunhaku/tingyu/client/internal/player"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/pages"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// Window sizes. The assembly opens the window with these; the minimum is the
// acceptance floor (900×600).
const (
	DefaultWidth  = 1200
	DefaultHeight = 760
	MinimumWidth  = 900
	MinimumHeight = 600
)

// Actions are what the view can ask the app to do (the model's interface, kept
// here so the app keeps implementing shell.Actions as it did in M1).
type Actions = model.Actions

// ScanState is what the view shows about a scan.
type ScanState = model.ScanState

// Model is the state the window shows.
type Model struct {
	state *model.State
}

// New builds a model over the library's read side. loadErr means the library
// could not be opened at all; the window explains it instead of showing a
// blank table.
func New(backend model.Backend, live model.Live, dbPath string, loadErr error) *Model {
	return &Model{state: model.New(backend, live, dbPath, loadErr)}
}

// State exposes the view state for the assembly (menus, acceptance hooks).
func (m *Model) State() *model.State { return m.state }

// SetActions installs the callbacks.
func (m *Model) SetActions(actions Actions) { m.state.SetActions(actions) }

// Invalidate asks the next frame to re-read the library (the app calls it
// after a write it performed itself; writes made elsewhere are seen through
// the revision).
func (m *Model) Invalidate() { m.state.Invalidate() }

// SetSources replaces the source list.
func (m *Model) SetSources(sources []library.Source) { m.state.SetSources(sources) }

// SetPlayer applies a playback update and records the queue.
func (m *Model) SetPlayer(update player.Update) {
	m.state.SetPlayer(update)
	if update.Track != nil && len(m.state.Queue()) == 0 {
		// A queue the UI did not start (media keys) still shows something.
		m.state.SetQueue([]library.Track{*update.Track}, update.Index)
	}
}

// SetQueue records the queue the controller was given.
func (m *Model) SetQueue(queue []library.Track, index int) { m.state.SetQueue(queue, index) }

// --- M5 metadata state (see internal/ui/model/enrichment.go) ---------

// SetMetadataActions installs the enrichment callbacks.
func (m *Model) SetMetadataActions(actions model.MetadataActions) {
	m.state.SetMetadataActions(actions)
}

// SetEnrichment replaces the metadata panel's snapshot.
func (m *Model) SetEnrichment(view model.EnrichmentView) { m.state.SetEnrichment(view) }

// SetAISettings installs the AI fallback configuration.
func (m *Model) SetAISettings(settings metadata.AISettings, errMsg string) {
	m.state.SetAISettings(settings, errMsg)
}

// SetLogf installs the model's logger.
func (m *Model) SetLogf(logf func(format string, args ...any)) { m.state.SetLogf(logf) }

// SetMatchCandidates fills the manual-match dialog.
func (m *Model) SetMatchCandidates(candidates []model.MatchCandidate, errMsg string) {
	m.state.SetMatchCandidates(candidates, errMsg)
}

// MatchApplied closes the dialog after a successful write.
func (m *Model) MatchApplied(message string) { m.state.MatchApplied(message) }

// MatchFailed reports a write failure in the dialog.
func (m *Model) MatchFailed(message string) { m.state.MatchFailed(message) }

// --- M3 remote-source state (see internal/ui/model/sourceform.go) -----

// OpenSourceForm opens the add/re-login panel.
func (m *Model) OpenSourceForm(kind, editing string) { m.state.OpenSourceForm(kind, editing) }

// CloseSourceForm hides it.
func (m *Model) CloseSourceForm() { m.state.CloseSourceForm() }

// SetSourceFormBusy marks the form busy and shows a message.
func (m *Model) SetSourceFormBusy(busy bool, message string) {
	m.state.SetSourceFormBusy(busy, message)
}

// SetSourceFormMessage replaces the form's message line.
func (m *Model) SetSourceFormMessage(message string) { m.state.SetSourceFormMessage(message) }

// SetSourceQR shows the QR image and phase sentence.
func (m *Model) SetSourceQR(bitmap *ui.Bitmap, phase string) { m.state.SetSourceQR(bitmap, phase) }

// SourceForm exposes the form state.
func (m *Model) SourceForm() *model.SourceForm { return m.state.SourceForm() }

// SetSourceError records that a source needs a re-login.
func (m *Model) SetSourceError(sourceID, message string) {
	m.state.SetSourceError(sourceID, message)
}

// ClearSourceError drops a source's error.
func (m *Model) ClearSourceError(sourceID string) { m.state.ClearSourceError(sourceID) }

// SetScan updates the scan panel.
func (m *Model) SetScan(state ScanState) { m.state.SetScan(state) }

// SetStatus sets the line beside a page title.
func (m *Model) SetStatus(status string) { m.state.SetStatus(status) }

// SetError sets the error line.
func (m *Model) SetError(message string) { m.state.SetError(message) }

// SetCoversDir is where content-addressed cover files live.
func (m *Model) SetCoversDir(dir string) { m.state.SetCoversDir(dir) }

// ConfigureDataDir loads settings.json and records whether writes are allowed.
func (m *Model) ConfigureDataDir(dataDir string, writable bool) {
	m.state.ConfigureDataDir(dataDir, writable)
}

// SetDesktop records the desktop environment's appearance. The app reads it
// once before the window exists and again whenever the poller sees a change.
func (m *Model) SetDesktop(d tokens.Desktop) { m.state.SetDesktop(d) }

// Desktop returns the desktop's appearance the frame is drawn with.
func (m *Model) Desktop() tokens.Desktop { return m.state.Desktop() }

// Scan returns the scan state (the app uses it for logging).
func (m *Model) Scan() ScanState { return m.state.Scan() }

// Volume returns the volume the view shows.
func (m *Model) Volume() float64 { return m.state.Volume() }

// Revision returns the library revision the view last showed.
func (m *Model) Revision() uint64 { return m.state.Revision() }

// View builds the window once in MyGo 1.0's retained engine; state changes
// drive targeted signal updates without tearing down the whole tree.
func (m *Model) View() {
	c := ui.Current()
	s := m.state
	handleShortcuts(s)

	// Keep the window's native widget theme aligned with settings and desktop look.
	ui.Effect(func() {
		st := s.SettingsSignal().Get()
		_ = s.DesktopSignal().Get()
		components.ApplyTheme(st.ThemeMode, st.Compact(), s.Appearance())
	})

	// Schedule ticks only while async SQL page loads or debounces are in flight.
	var cancelTick func()
	var ticking bool
	var pump func()
	runTick := func() {
		if ticking {
			return
		}
		ticking = true
		defer func() { ticking = false }()
		s.Tick(c.Now())
	}
	pump = func() {
		if cancelTick != nil {
			cancelTick()
			cancelTick = nil
		}
		if s.HasPendingWork() {
			cancelTick = c.After(16*time.Millisecond, func() {
				cancelTick = nil
				runTick()
				pump()
			})
		}
	}
	ui.OnCleanup(func() {
		if cancelTick != nil {
			cancelTick()
		}
	})
	type tickKey struct {
		wake, data, overlay uint64
		page                string
	}
	ui.Watch(func() tickKey {
		return tickKey{
			wake:    s.TickWakeVersion(),
			data:    s.DataVersion(),
			overlay: s.OverlayVersion(),
			page:    s.PageSignal().Get(),
		}
	}, func(_, _ tickKey) {
		if !s.HasPendingWork() {
			return
		}
		runTick()
		pump()
	})
	// Kick off initial tick if the model wasn't warmed ahead of View().
	if s.HasPendingWork() {
		cancelTick = c.After(0, func() {
			cancelTick = nil
			runTick()
			pump()
		})
	}

	designMemo := ui.NewMemo(func() components.Design {
		st := s.SettingsSignal().Get()
		_ = s.DesktopSignal().Get()
		dark := st.Dark(s.SystemDark(c.Theme().Dark))
		return components.DesignFor(dark, st.Compact(), s.Appearance())
	})
	isStageMemo := ui.NewMemo(func() bool {
		return s.PageSignal().Get() == model.PageStage
	})

	ui.Dynamic(func() {
		d := designMemo.Get()
		if s.OnboardSignal().Get() {
			pages.Onboarding(d, s)
			return
		}
		if isStageMemo.Get() {
			pages.Stage(d, s)
			components.Palette(d, s)
			components.MatchDialog(d, s)
			components.LyricSearchDialog(d, s)
			return
		}

		root := c.Root().Style(style.Background(d.P.Canvas))
		root.Draw(func(p *ui.Painter, r ui.Rect) {
			Ambient(d, s, p, r)
		})
		ui.Effect(func() {
			_ = s.PlayerVersion()
			root.Repaint()
		})
		ui.Row().Style(style.Width(style.Fill), style.Height(style.Fill), style.Align(style.Stretch)).Children(func() {
			sidebar(d, s)
			ui.Column().Style(style.Grow(1), style.Height(style.Fill)).Children(func() {
				ui.Dynamic(func() {
					page(d, s, s.PageSignal().Get())
				})
				components.Transport(d, s)
			})
		})
		components.Palette(d, s)
		components.MatchDialog(d, s)
		components.LyricSearchDialog(d, s)
	})
}

func page(d components.Design, s *model.State, current string) {
	switch current {
	case model.PageLibrary:
		pages.Library(d, s)
	case model.PageFavorites:
		pages.Favorites(d, s)
	case model.PageAlbums:
		pages.Albums(d, s)
	case model.PageArtists:
		pages.Artists(d, s)
	case model.PagePlaylists:
		pages.Playlists(d, s)
	case model.PagePlaylistDetail:
		pages.PlaylistDetail(d, s)
	case model.PageSearch:
		pages.Search(d, s)
	case model.PageSettings:
		pages.Settings(d, s)
	case model.PageSources:
		pages.Sources(d, s)
	case model.PageQueue:
		pages.Queue(d, s)
	case model.PageLyrics:
		pages.Lyrics(d, s)
	case model.PageAlbumDetail:
		pages.AlbumDetail(d, s)
	case model.PageArtistDetail:
		pages.ArtistDetail(d, s)
	default:
		pages.Library(d, s)
	}
}

// Ambient paints the current cover's colour field under the shell, letting a
// quiet Oklab-tinted radial atmosphere breathe across the upper canvas and
// behind the frosted sidebar.
func Ambient(d components.Design, s *model.State, p *ui.Painter, r ui.Rect) {
	track := s.Player().Track
	if track == nil {
		return
	}
	if bitmap := s.CoverBitmap(track.CoverArtPath); bitmap != nil {
		p.Image(bitmap, ambientCoverRect(r), ui.Cover)
		p.Fill(r, d.P.Canvas.Alpha(tokens.SidebarAmbientWash), 0)
	}
	if !s.Settings().CoverTint {
		return
	}
	from, to := s.StageColors(track.CoverArtPath, d.P.Dark)
	sideW := d.SidebarWidth()
	mainRect := ui.Rect{X: r.X + sideW, Y: r.Y, W: max(0, r.W-sideW), H: r.H}
	// Cover the main canvas cleanly with Canvas, then layer a whisper-quiet
	// top radial bloom derived from the current cover art.
	p.Fill(mainRect, d.P.Canvas, 0)
	bloomAlpha := float32(0.14)
	secondaryAlpha := float32(0.07)
	if d.P.Dark {
		bloomAlpha = 0.22
		secondaryAlpha = 0.12
	}
	p.FillRadialGradient(mainRect, ui.RadialGradient{
		Center: ui.Point{X: 0.18, Y: -0.10},
		Radius: 0.85,
		Stops: []ui.GradientStop{
			{At: 0, Color: from.Alpha(bloomAlpha)},
			{At: 0.55, Color: to.Alpha(secondaryAlpha)},
			{At: 1, Color: style.Transparent},
		},
	}, 0)
}

func ambientCoverRect(r ui.Rect) ui.Rect {
	return ui.Rect{
		X: r.X - 200,
		Y: r.Y - 280,
		W: max(980, r.W+400),
		H: max(980, r.H+320),
	}
}

// sidebar is the navigation column of §10-1/§10-2.
func sidebar(d components.Design, s *model.State) {
	column := ui.Column().Style(
		style.Width(d.SidebarWidth()),
		style.Height(style.Fill),
		style.Padding(tokens.Space16, tokens.Space20),
		style.Gap(0),
		style.BorderColor(d.HairlineColor()),
		style.BorderWidth(0, 1, 0, 0),
	).Material(d.ClearGlass(0.35))

	column.Children(func() {
		brand(d)
		ui.Box().Style(style.Height(tokens.Space16))
		query := s.SidebarQuery()
		focus := s.TakeSearchFocus()
		d.SearchBoxSynced(&query, s.DataVersion, "侧栏搜索", "搜索歌曲、专辑", 0, focus,
			func() { s.SetSidebarQuery(query) }, nil, nil).
			Tooltip("搜索（" + model.ShortcutLabel("⌘K") + " 命令面板，" + model.ShortcutLabel("⌘F") + " 聚焦）")
		ui.Box().Style(style.Height(tokens.Space16))
		ui.ScrollView().Style(style.Grow(1)).Children(func() {
			ui.Column().Style(style.Gap(0)).Children(func() {
				groupLabel(d, "资料库", func() int { return 0 })
				navItem(d, s, components.IconLibrary, "曲库", model.PageLibrary, func() int {
					_ = s.DataVersion()
					return int(s.Counts().Tracks)
				})
				navItem(d, s, components.IconHeart, "收藏", model.PageFavorites, func() int {
					_ = s.Favorites().Version()
					return s.Favorites().Total()
				})
				navItem(d, s, components.IconAlbum, "专辑", model.PageAlbums, nil)
				navItem(d, s, components.IconArtist, "艺术家", model.PageArtists, nil)
				navItem(d, s, components.IconPlaylist, "歌单", model.PagePlaylists, nil)
				navItem(d, s, components.IconSearch, "搜索", model.PageSearch, nil)

				ui.Box().Style(style.Height(tokens.Space20))
				sourcesHeader := ui.Row().Style(
					style.Width(style.Fill),
					style.Height(24),
					style.Padding(0, tokens.Space10, 0, tokens.Space10),
					style.Radius(d.Radius(tokens.RadiusSM)),
					style.Align(style.Center),
					style.Gap(tokens.Space6),
					style.Cursor(style.CursorPointer),
					style.Hover(style.Background(d.P.Hover)),
				).Tooltip("管理音乐来源").OnClick(func() {
					s.OpenPage(model.PageSources)
				})
				sourcesHeader.Children(func() {
					d.Text(tokens.Overline, "来源").Style(style.TextColor(d.P.TextTertiary))
					ui.Spacer()
					ui.Show(func() bool {
						_ = s.DataVersion()
						return len(s.Sources()) > 0
					}, func() {
						tokens.Tabular(ui.Text(func() string {
							_ = s.DataVersion()
							return strconv.Itoa(len(s.Sources()))
						})).Style(style.FontSize(11), style.FontWeight(500), style.LineHeight(1.30), style.LetterSpacing(0.2), style.TextColor(d.P.TextTertiary))
					})
				})
				ui.Dynamic(func() {
					_ = s.DataVersion()
					sourceRow := func(label, detail string, count int64, onClick func()) {
						row := ui.Row().Style(
							style.Width(style.Fill),
							style.Height(30),
							style.Padding(0, tokens.Space10, 0, tokens.Space10),
							style.Gap(tokens.Space8),
							style.Radius(d.Radius(tokens.RadiusSM)),
							style.Align(style.Center),
							style.Cursor(style.CursorPointer),
							style.Hover(style.Background(d.P.Hover)),
							style.Pressed(style.Scale(0.98)),
						).Focusable()
						if onClick != nil {
							row.OnClick(onClick)
						}
						row.Children(func() {
							ui.Icon(components.SourceIcon(detail)).Style(style.FontSize(tokens.IconInline), style.TextColor(d.P.TextTertiary))
							d.Text(tokens.Small, label).Style(style.TextColor(d.P.TextSecondary), style.Grow(1), style.SingleLine(true))
							if count > 0 {
								tokens.Tabular(d.Textf(tokens.NumSm, "%d", count)).Style(style.TextColor(d.P.TextTertiary))
							}
						})
					}
					if len(s.Sources()) == 0 {
						ui.Row().Style(style.Height(30), style.Padding(0, tokens.Space10, 0, tokens.Space10), style.Align(style.Center)).Children(func() {
							d.Text(tokens.Small, "尚未添加来源").Style(style.TextColor(d.P.TextTertiary))
						})
					}
					for _, source := range s.Sources() {
						source := source
						sourceRow(source.Name, source.Kind, source.TrackCount, func() {
							s.Library().SetSource(source.ID)
							s.OpenPage(model.PageLibrary)
						})
					}
				})

				ui.Box().Style(style.Height(tokens.Space20))
				groupLabel(d, "歌单", func() int {
					_ = s.DataVersion()
					return len(s.Playlists())
				})
				ui.Dynamic(func() {
					_ = s.DataVersion()
					for _, playlist := range s.Playlists() {
						playlist := playlist
						row := ui.Row().Style(
							style.Width(style.Fill),
							style.Height(30),
							style.Padding(0, tokens.Space10, 0, tokens.Space10),
							style.Gap(tokens.Space8),
							style.Radius(d.Radius(tokens.RadiusSM)),
							style.Align(style.Center),
							style.Cursor(style.CursorPointer),
							style.Hover(style.Background(d.P.Hover)),
							style.Pressed(style.Scale(0.98)),
						).Focusable()
						row.OnClick(func() { s.OpenPlaylist(playlist) })
						row.Children(func() {
							ui.Icon(components.IconQueue).Style(style.FontSize(tokens.IconInline), style.TextColor(d.P.TextTertiary))
							d.Text(tokens.Small, playlist.Name).Style(style.TextColor(d.P.TextSecondary), style.Grow(1), style.SingleLine(true))
							tokens.Tabular(d.Textf(tokens.NumSm, "%d", playlist.TrackCount)).
								Style(style.TextColor(d.P.TextTertiary))
						})
					}
					if len(s.Playlists()) == 0 {
						row := ui.Row().Style(
							style.Width(style.Fill),
							style.Height(30),
							style.Padding(0, tokens.Space10, 0, tokens.Space10),
							style.Gap(tokens.Space8),
							style.Radius(d.Radius(tokens.RadiusSM)),
							style.Align(style.Center),
							style.Cursor(style.CursorPointer),
							style.Hover(style.Background(d.P.Hover)),
							style.Pressed(style.Scale(0.98)),
						).Focusable()
						row.OnClick(func() {
							s.BeginCreatePlaylist()
							s.OpenPage(model.PagePlaylists)
						})
						row.Children(func() {
							ui.Icon(components.IconQueue).Style(style.FontSize(tokens.IconInline), style.TextColor(d.P.TextTertiary))
							d.Text(tokens.Small, "还没有歌单").Style(style.TextColor(d.P.TextTertiary), style.Grow(1))
							ui.Icon(components.IconPlus).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.TextTertiary))
						})
					}
				})
			})
		})
		ui.Box().Style(style.Height(1), style.Width(style.Fill), style.Background(d.HairlineColor()))
		ui.Box().Style(style.Height(tokens.Space10))
		navItem(d, s, components.IconSettings, "设置", model.PageSettings, nil)
		ui.Box().Style(style.Height(tokens.Space12))
	})
}

func brand(d components.Design) {
	ui.Row().Style(style.Height(tokens.SidebarItem), style.Gap(tokens.Space10), style.Align(style.Center)).Children(func() {
		components.AppMark(d, 30, tokens.IconCompact)
		d.Text(tokens.H3, "听屿").Style(style.TextColor(d.P.TextPrimary))
	})
}

func groupLabel(d components.Design, label string, count func() int) {
	ui.Row().Style(style.Height(24), style.Padding(0, tokens.Space10, 0, tokens.Space10), style.Align(style.Center), style.Gap(tokens.Space6)).
		Children(func() {
			d.Text(tokens.Overline, label).Style(style.TextColor(d.P.TextTertiary))
			ui.Spacer()
			if count != nil {
				ui.Show(func() bool { return count() > 0 }, func() {
					tokens.Tabular(ui.Text(func() string { return strconv.Itoa(count()) })).Style(style.FontSize(11), style.FontWeight(500), style.LineHeight(1.30), style.LetterSpacing(0.2), style.TextColor(d.P.TextTertiary))
				})
			}
		})
}

func navItem(d components.Design, s *model.State, icon *ui.SVG, label, pageID string, count func() int) {
	isActive := ui.NewMemo(func() bool {
		return s.PageSignal().Get() == pageID
	})
	row := ui.Row().Style(
		style.Width(style.Fill),
		style.Height(tokens.SidebarItem),
		style.Padding(0, tokens.Space10, 0, tokens.Space12),
		style.Gap(tokens.Space10),
		style.Radius(d.Radius(tokens.RadiusSM)),
		style.Align(style.Center),
		style.Cursor(style.CursorPointer),
		style.Pressed(style.Scale(0.98)),
		style.Dynamic(func() style.Attr {
			if isActive.Get() {
				return style.Background(d.P.AccentSoft)
			}
			return style.Hover(style.Background(d.P.Hover))
		}),
	).Focusable()
	row.DrawOver(func(p *ui.Painter, r ui.Rect) {
		if !isActive.Peek() {
			return
		}
		p.Fill(ui.Rect{
			X: r.X + tokens.Space4,
			Y: r.Y + (r.H-16)/2,
			W: 3,
			H: 16,
		}, d.P.Accent, 1.5)
	})
	ui.Effect(func() {
		_ = isActive.Get()
		row.Repaint()
	})
	row.OnClick(func() { s.OpenPage(pageID) })
	row.Children(func() {
		colorFn := func() style.Color {
			if isActive.Get() {
				return d.P.Accent
			}
			return d.P.TextSecondary
		}
		ui.Icon(icon).Style(style.FontSize(tokens.IconCompact), style.TextColor(colorFn))
		d.Text(tokens.Body, label).Style(style.TextColor(colorFn), style.Grow(1))
		if count != nil {
			ui.Show(func() bool { return count() > 0 }, func() {
				tokens.Tabular(ui.Text(func() string { return strconv.Itoa(count()) })).Style(style.FontSize(11), style.FontWeight(500), style.LineHeight(1.30), style.LetterSpacing(0.2), style.TextColor(d.P.TextTertiary))
			})
		}
	})
}

func handleShortcuts(s *model.State) {
	ui.Shortcut(ui.Cmd, ui.KeyK, func() {
		if s.Palette().Open {
			s.ClosePalette()
			return
		}
		s.OpenPalette()
	})
	ui.Shortcut(ui.Cmd, ui.KeyF, func() {
		if s.Page() != model.PageSearch {
			s.OpenPage(model.PageSearch)
		}
		s.RequestSearchFocus()
	})
	ui.Shortcut(ui.Cmd, ui.KeyComma, func() { s.OpenPage(model.PageSettings) })
	ui.Shortcut(ui.Cmd, ui.Key1, func() { s.OpenPage(model.PageLibrary) })
	ui.Shortcut(ui.Cmd, ui.Key2, func() { s.OpenPage(model.PageSearch) })
	ui.Shortcut(ui.Cmd, ui.Key3, func() { s.OpenPage(model.PageFavorites) })
	ui.Shortcut(ui.Cmd, ui.Key4, func() { s.OpenPage(model.PageSources) })
	ui.Shortcut(ui.Cmd|ui.Shift, ui.KeyP, func() { s.OpenStage() })
	ui.Shortcut(ui.Cmd, ui.KeyL, func() { s.OpenPage(model.PageLyrics) })
	ui.Shortcut(ui.Cmd, ui.KeyU, func() { s.OpenPage(model.PageQueue) })
	ui.Shortcut(0, ui.KeyEscape, func() {
		switch {
		case s.LyricSearch().Open:
			s.CloseLyricSearch()
		case s.Palette().Open:
			s.ClosePalette()
		case s.Page() == model.PageStage:
			s.CloseStage()
		}
	})
	ui.Shortcut(0, ui.KeySpace, func() {
		if a := s.Actions(); a != nil {
			_ = a.TogglePlayPause()
		}
	})
	ui.Shortcut(ui.Cmd, ui.KeyLeft, func() {
		if a := s.Actions(); a != nil {
			_ = a.Previous()
		}
	})
	ui.Shortcut(ui.Cmd, ui.KeyRight, func() {
		if a := s.Actions(); a != nil {
			_ = a.Next()
		}
	})
	ui.Shortcut(ui.Cmd|ui.Shift, ui.KeyLeft, func() { seekBy(s, -10*time.Second) })
	ui.Shortcut(ui.Cmd|ui.Shift, ui.KeyRight, func() { seekBy(s, 10*time.Second) })
	ui.Shortcut(ui.Cmd, ui.KeyUp, func() { volumeBy(s, 0.05) })
	ui.Shortcut(ui.Cmd, ui.KeyDown, func() { volumeBy(s, -0.05) })
}

func seekBy(s *model.State, delta time.Duration) {
	update := s.Player()
	if update.Track == nil {
		return
	}
	target := update.Snapshot.Position + delta
	if target < 0 {
		target = 0
	}
	if update.Snapshot.Duration > 0 && target > update.Snapshot.Duration {
		target = update.Snapshot.Duration
	}
	if a := s.Actions(); a != nil {
		_ = a.Seek(target)
	}
}

func volumeBy(s *model.State, delta float64) {
	volume := s.Volume() + delta
	if volume < 0 {
		volume = 0
	}
	if volume > 1 {
		volume = 1
	}
	s.SetVolume(volume)
	if a := s.Actions(); a != nil {
		_ = a.SetVolume(volume)
	}
}

// Formatting helpers kept for the M1 tests that call them.
func formatDuration(d time.Duration) string { return model.FormatDuration(d) }
