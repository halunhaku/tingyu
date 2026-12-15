package components

import (
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// TableOptions configures one track list.
type TableOptions struct {
	State      *model.State
	List       *model.TrackList
	ShowSource bool
	// Lead turns the table into one scrolling list: it builds the content
	// above the column header, which then scrolls with the rows instead of
	// staying fixed.
	Lead func()
	// PlaylistID, when set, makes the rows a playlist's: their menu offers
	// 移出歌单 and the two reorder steps, and the list is in saved order.
	PlaylistID string
}

// tableColumns is one row's fixed column rhythm (§10-4):
// 序号 22 + 封面 44 + 曲名 330 + 艺术家 170 + 专辑 210 + 弹性 + 时长 56 + 收藏 30.
type tableColumns struct {
	index, cover, title, artist, album, source, duration, favorite float32
}

func (c tableColumns) total() float32 {
	return c.index + c.cover + c.title + c.artist + c.album + c.source + c.duration + c.favorite
}

func tableColumnsFor(avail float32, showSource bool) tableColumns {
	c := tableColumns{
		index:    tokens.TableIndex,
		cover:    tokens.TableCoverCol,
		title:    tokens.TableTitle,
		artist:   tokens.TableArtist,
		album:    tokens.TableAlbum,
		duration: tokens.TableDuration,
		favorite: tokens.TableFavorite,
	}
	if showSource {
		c.source = tokens.TableSource
	}
	if avail <= 0 {
		return c
	}
	if avail < c.total() {
		c.album = 0
	}
	if avail < c.total() {
		c.source = 0
	}
	if avail < c.total() {
		c.artist = 0
	}
	if avail < c.total() {
		c.title = avail - (c.total() - c.title)
		if c.title < 160 {
			c.title = 160
		}
	}
	return c
}

type tableEntryKind int

const (
	entryTrack tableEntryKind = iota
	entryLead
	entryHeader
)

type tableEntryKey struct {
	kind   tableEntryKind
	rowKey model.RowKey
}

type tableEntry struct {
	kind  tableEntryKind
	key   tableEntryKey
	row   int
	track library.Track
}

// TrackTable is the shared track list: a fixed header whose labels sort, and a
// virtualised list of rows (only the visible ones are built).
func TrackTable(d Design, opts TableOptions) {
	c := ui.Current()
	list := opts.List
	state := opts.State
	pageScroll := opts.Lead != nil
	leadRows := 0
	if opts.Lead != nil {
		leadRows = 1
	}
	headerRow := pageScroll
	trackOffset := leadRows
	if headerRow {
		trackOffset++
	}

	sizeReader := c.Size()
	widthMemo := ui.NewMemo(func() float32 {
		return sizeReader.Get().Width - d.SidebarWidth() - 2*d.PagePadding()
	})
	colsMemo := ui.NewMemo(func() tableColumns {
		return tableColumnsFor(widthMemo.Get(), opts.ShowSource)
	})

	header := func() {
		ui.Dynamic(func() {
			cols := colsMemo.Get()
			_ = list.Version()
			row := ui.Row().Style(
				style.Width(style.Fill),
				style.Height(tokens.TableHeaderHeight),
				style.Padding(0, tokens.Space2, 0, tokens.Space2),
				style.Align(style.Center),
				style.BorderWidth(0, 0, 1, 0),
				style.BorderColor(d.HairlineColor()),
			)
			row.Children(func() {
				ui.Box().Style(style.Width(cols.index))
				ui.Box().Style(style.Width(cols.cover))
				sortHeader(d, list, model.SortTitle, "曲名", cols.title, false, false)
				if cols.artist > 0 {
					sortHeader(d, list, model.SortArtist, "艺术家", cols.artist, false, false)
				}
				if cols.album > 0 {
					sortHeader(d, list, model.SortAlbum, "专辑", cols.album, false, false)
				}
				ui.Spacer()
				if opts.ShowSource && cols.source > 0 {
					headerLabel(d, "来源", cols.source)
				}
				sortHeader(d, list, model.SortDuration, "时长", cols.duration, false, true)
				headerLabel(d, "", cols.favorite)
			})
		})
	}

	entries := func() []tableEntry {
		_ = list.Version()
		items := list.Items()
		out := make([]tableEntry, 0, len(items)+trackOffset)
		if opts.Lead != nil {
			out = append(out, tableEntry{kind: entryLead, key: tableEntryKey{kind: entryLead}})
		}
		if headerRow {
			out = append(out, tableEntry{kind: entryHeader, key: tableEntryKey{kind: entryHeader}})
		}
		for i, tr := range items {
			rk := list.RowKeyFor(i)
			out = append(out, tableEntry{
				kind:  entryTrack,
				key:   tableEntryKey{kind: entryTrack, rowKey: rk},
				row:   i,
				track: tr,
			})
		}
		return out
	}

	selKey := ui.NewSignal(tableEntryKey{})
	ui.Watch(selKey.Get, func(k, prev tableEntryKey) {
		if k == prev {
			return
		}
		if k.kind == entryTrack {
			list.SetSelectedByKey(k.rowKey)
		} else {
			list.SetSelected(-1)
		}
	})
	ui.Watch(list.SelectedKeySignal().Get, func(rk, prev model.RowKey) {
		if rk == prev {
			return
		}
		if rk.ID == "" {
			selKey.Set(tableEntryKey{})
		} else {
			selKey.Set(tableEntryKey{kind: entryTrack, rowKey: rk})
		}
	})

	var tableEl ui.Element
	trackRow := func(rowTrack library.Track, row int, lr ui.ListRow) {
		isCurrent := ui.NewMemo(func() bool {
			_ = state.PlayerVersion()
			return state.Player().Track != nil && state.Player().Track.ID == rowTrack.ID
		})
		rowElement := ui.Row().Style(
			style.Width(style.Fill),
			style.Height(d.RowHeight()),
			style.Align(style.Center),
			style.Padding(0, tokens.Space2, 0, tokens.Space2),
			style.Radius(d.Radius(tokens.RadiusSM)),
			style.Cursor(style.CursorPointer),
			style.Dynamic(func() style.Attr {
				switch {
				case lr.Selected():
					return style.Of(style.Background(d.P.SurfaceRaised), style.BorderWidth(1), style.BorderColor(d.P.Border))
				case isCurrent.Get():
					return style.Background(d.P.AccentSoft)
				default:
					return style.Hover(style.Background(d.P.Hover))
				}
			}),
		)
		rowElement.DrawOver(func(p *ui.Painter, r ui.Rect) {
			if !lr.Selected() || !tableEl.Valid() || !tableEl.FocusVisible() {
				return
			}
			p.FocusRing(ui.Rect{X: r.X + 2, Y: r.Y + 2, W: r.W - 4, H: r.H - 4}, d.Radius(tokens.RadiusXS))
		})
		rowElement.OnClick(func() {
			list.SetSelected(row)
			playFrom(state, list, row)
		})
		rowElement.ContextMenu(func(m *ui.Menu) {
			rowMenu(m, state, rowTrack, opts, row)
		})
		rowElement.Children(func() {
			ui.Dynamic(func() {
				cols := colsMemo.Get()
				lead := ui.Box().Style(style.Width(cols.index), style.Align(style.Center), style.Justify(style.Center))
				lead.Children(func() {
					ui.Show(isCurrent.Get, func() {
						ui.Dynamic(func() {
							_ = state.PlayerVersion()
							NowPlayingBars(d, state.Player().Snapshot.Playing)
						})
					}, func() {
						ui.Icon(IconPlay).Style(style.FontSize(11), style.TextColor(d.P.TextTertiary))
					})
				})
				ui.Box().Style(style.Width(cols.cover)).Children(func() {
					tableCoverCell(d, state, rowTrack)
				})
				title := ui.Row().Style(style.Width(cols.title), style.Padding(0, tokens.Space4, 0, tokens.Space4), style.Align(style.Center))
				title.Children(func() {
					d.Text(tokens.Body, rowTrack.Title).Style(
						style.SingleLine(true),
						style.FontWeight(func() style.Weight {
							if isCurrent.Get() {
								return 600
							}
							return 400
						}),
						style.TextColor(func() style.Color {
							if isCurrent.Get() {
								return d.P.Accent
							}
							return d.P.TextPrimary
						}),
					)
				})
				if cols.artist > 0 {
					cellText(d, rowTrack.Artist, cols.artist, d.P.TextSecondary)
				}
				if cols.album > 0 {
					cellText(d, rowTrack.Album, cols.album, d.P.TextTertiary)
				}
				ui.Spacer()
				if opts.ShowSource && cols.source > 0 {
					cellText(d, state.SourceName(rowTrack.SourceID), cols.source, d.P.TextTertiary)
				}
				ui.Row().Style(style.Width(cols.duration), style.Justify(style.End)).Children(func() {
					d.Text(tokens.Num, model.FormatDuration(rowTrack.Duration)).Style(style.TextColor(d.P.TextTertiary))
				})
				favoriteCell(d, state, rowTrack, cols.favorite)
			})
		})
	}

	ui.Column().Style(
		style.Width(widthMemo.Get),
		style.Grow(1),
		style.Gap(0),
	).Children(func() {
		if !pageScroll {
			header()
		}
		table := ui.List(entries, func(e tableEntry) tableEntryKey { return e.key }, func(entry tableEntry, lr ui.ListRow) {
			switch entry.kind {
			case entryLead:
				if opts.Lead != nil {
					ui.Column().Style(style.Width(style.Fill)).Children(opts.Lead)
				}
			case entryHeader:
				header()
			case entryTrack:
				trackRow(entry.track, entry.row, lr)
			}
		}).Select(selKey).
			RowLabel(func(e tableEntry) string {
				if e.kind == entryTrack {
					return e.track.Title
				}
				return ""
			}).
			OnActivate(func(entry tableEntry) {
				if entry.kind == entryTrack {
					list.SetSelected(entry.row)
					playFrom(state, list, entry.row)
				}
			}).
			EndReached(func(int) {
				list.MaybeRequestMoreAt(trackOffset)
			}).
			Style(style.Grow(1))
		table.FocusRing(false)
		tableEl = table.Element
		list.SetViewportHooks(table.Visible, table.AtEnd)
		ui.OnCleanup(func() {
			list.SetViewportHooks(nil, nil)
		})
	})
}

// tableCoverCell is the table's cover: 30 DIP in a 44 DIP column, radius 4.
func tableCoverCell(d Design, state *model.State, track library.Track) {
	if bitmap := state.CoverBitmap(track.CoverArtPath); bitmap != nil {
		ui.Image(bitmap).Fit(ui.Cover).Style(
			style.Width(tokens.TableCover),
			style.Height(tokens.TableCover),
			style.Radius(d.Radius(tokens.RadiusXS)),
			style.BorderWidth(1),
			style.BorderColor(d.RimColor()),
		)
	} else {
		ui.Box().Style(
			style.Width(tokens.TableCover),
			style.Height(tokens.TableCover),
			style.Radius(d.Radius(tokens.RadiusXS)),
			style.Background(d.P.CoverPlaceholder),
			style.BorderWidth(1),
			style.BorderColor(d.RimColor()),
			style.Align(style.Center),
			style.Justify(style.Center),
		).Children(func() {
			ui.Icon(IconMusic).Style(style.FontSize(12), style.TextColor(d.P.TextTertiary.Alpha(0.65)))
		})
	}
}

func sortHeader(d Design, list *model.TrackList, field model.SortField, label string, width float32, grow, alignEnd bool) {
	attrs := []style.Attr{
		style.Align(style.Center),
		style.Gap(tokens.Space4),
		style.Padding(0, tokens.Space4, 0, tokens.Space4),
		style.Cursor(style.CursorPointer),
	}
	if alignEnd {
		attrs = append(attrs, style.Justify(style.End))
	}
	if grow {
		attrs = append(attrs, style.Grow(1))
	} else {
		attrs = append(attrs, style.Width(width))
	}
	e := ui.Row().Style(attrs...).Focusable()
	active := list.Sort() == field
	e.OnClick(func() {
		asc := true
		if list.Sort() == field {
			asc = !list.Asc()
		}
		list.SetSort(field, asc)
	})
	e.Children(func() {
		color := d.P.TextTertiary
		if active {
			color = d.P.TextPrimary
		}
		d.Text(tokens.Overline, label).Style(style.TextColor(color))
		if active {
			arrow := "↑"
			if !list.Asc() {
				arrow = "↓"
			}
			d.Text(tokens.Overline, arrow).Style(style.TextColor(d.P.Accent))
		}
	})
}

func headerLabel(d Design, label string, width float32) {
	ui.Row().Style(style.Width(width), style.Align(style.Center)).Children(func() {
		if label != "" {
			d.Text(tokens.Overline, label).Style(style.TextColor(d.P.TextTertiary))
		}
	})
}

func cellText(d Design, text string, width float32, color style.Color) {
	ui.Row().Style(style.Width(width), style.Padding(0, tokens.Space4, 0, tokens.Space4), style.Align(style.Center)).Children(func() {
		d.Text(tokens.Small, text).Style(style.TextColor(color), style.SingleLine(true))
	})
}

func playFrom(state *model.State, list *model.TrackList, row int) {
	all := state.AllOf(list)
	if len(all) == 0 {
		return
	}
	if row < 0 || row >= len(all) {
		row = 0
	}
	state.Play(all, row)
}

func favoriteCell(d Design, state *model.State, track library.Track, width float32) {
	label := "收藏此曲"
	icon := IconHeart
	color := d.P.TextTertiary
	if track.IsFavorite {
		label = "取消收藏此曲"
		icon = IconHeartOn
		color = d.P.Accent
	}
	cell := ui.Box().Style(style.Width(width), style.Align(style.Center), style.Justify(style.Center))
	cell.Children(func() {
		button := ui.Button("").Style(
			style.Width(width),
			style.Height(28),
			style.Padding(2),
			style.Radius(14),
			style.Background(style.Transparent),
			style.BorderWidth(0),
			style.BorderColor(style.Transparent),
			style.Cursor(style.CursorPointer),
			style.Hover(style.Background(d.P.Hover)),
			style.Pressed(style.Scale(0.88)),
		).Label(label).Tooltip(label)
		button.Children(func() {
			ui.Icon(icon).Style(style.FontSize(tokens.IconCompact), style.TextColor(color))
		})
		button.OnClick(func() {
			state.ToggleFavorite(track)
		})
	})
}

func rowMenu(m *ui.Menu, state *model.State, track library.Track, opts TableOptions, row int) {
	trackMenu(m, state, track, opts.PlaylistID, opts.List, row)
}

// TrackContextMenu fills the common song menu for every song row.
func TrackContextMenu(m *ui.Menu, state *model.State, track library.Track) {
	trackMenu(m, state, track, "", nil, -1)
}

func trackMenu(m *ui.Menu, state *model.State, track library.Track, playlistID string, list *model.TrackList, row int) {
	m.Item("播放").OnClick(func() {
		state.Play([]library.Track{track}, 0)
	})
	label := "收藏"
	if track.IsFavorite {
		label = "取消收藏"
	}
	m.Item(label).OnClick(func() {
		state.ToggleFavorite(track)
	})
	addToPlaylistItem(m, state, []library.Track{track})
	if playlistID != "" {
		m.Separator()
		m.Item("移出歌单").OnClick(func() {
			state.RemoveFromPlaylist(row)
		})
		m.Item("上移").Disabled(row <= 0).OnClick(func() {
			state.MovePlaylistItem(row, row-1)
		})
		m.Item("下移").Disabled(row >= list.Total()-1).OnClick(func() {
			state.MovePlaylistItem(row, row+1)
		})
	}
	m.Item("匹配歌曲与歌词…").OnClick(func() {
		state.OpenMatch(track)
	})

	m.Separator()
	reveal := m.Item("显示所在文件夹")
	if track.FilePath == "" || track.FilePath[0] != '/' {
		reveal.Disabled(true)
	}
	reveal.OnClick(func() {
		if actions := state.Actions(); actions != nil {
			actions.RevealInFinder(track)
		}
	})
}

func addToPlaylistItem(m *ui.Menu, state *model.State, tracks []library.Track) {
	playlists := state.Playlists()
	if len(playlists) == 0 {
		m.Item("添加到播放列表…").Disabled(true)
		return
	}
	m.Submenu("添加到播放列表", func(sub *ui.Menu) {
		for _, playlist := range playlists {
			playlist := playlist
			sub.Item(playlist.Name).OnClick(func() {
				state.AddToPlaylist(playlist.ID, tracks)
			})
		}
	})
}

// AddToPlaylistButton is the album/stage 「加入歌单」 control.
func AddToPlaylistButton(d Design, state *model.State, tracks []library.Track) {
	ui.Dynamic(func() {
		_ = state.DataVersion()
		playlists := state.Playlists()
		if len(playlists) == 0 {
			d.Button("加入歌单").OnClick(func() {
				state.SetNotice("还没有歌单：先在「歌单」页新建一个，再把曲目加进去")
			})
			return
		}
		ui.MenuButton("加入歌单", func(m *ui.Menu) {
			for _, playlist := range playlists {
				playlist := playlist
				m.Item(playlist.Name).OnClick(func() {
					state.AddToPlaylist(playlist.ID, tracks)
				})
			}
		}).Style(style.Radius(d.Radius(tokens.RadiusSM)), style.FontSize(12), style.Height(tokens.ToolbarControl))
	})
}

// TrackRow is the lighter row of the queue, album/artist details and search
// results: cover, title, subtitle and duration, chosen with a click.
func TrackRow(d Design, s *model.State, track library.Track, current bool, onClick func()) ui.Element {
	bgAttr := style.Hover(style.Background(d.P.Hover))
	if current {
		bgAttr = style.Background(d.P.AccentSoft)
	}
	row := ui.Row().Style(
		style.Width(style.Fill),
		style.Height(tokens.TableRowHeight),
		style.Align(style.Center),
		style.Gap(tokens.Space10),
		style.Padding(tokens.Space8, tokens.Space10),
		style.Radius(d.Radius(tokens.RadiusSM)),
		style.Cursor(style.CursorPointer),
		bgAttr,
	)
	if current {
		row.DrawOver(func(p *ui.Painter, r ui.Rect) {
			p.Fill(ui.Rect{X: r.X + 2, Y: r.Y + (r.H-18)/2, W: 3, H: 18}, d.P.Accent, 1.5)
		})
	}
	if onClick != nil {
		row.OnClick(onClick)
	}
	row.ContextMenu(func(m *ui.Menu) {
		TrackContextMenu(m, s, track)
	})
	row.Children(func() {
		CoverFor(d, s, track.CoverArtPath, tokens.TableCover)
		ui.Column().Style(style.Grow(1), style.Gap(2)).Children(func() {
			titleColor := d.P.TextPrimary
			weight := style.Weight(400)
			if current {
				titleColor = d.P.Accent
				weight = 600
			}
			d.Text(tokens.Body, track.Title).Style(style.SingleLine(true), style.FontWeight(weight), style.TextColor(titleColor))
			d.Text(tokens.Small, model.TrackSubtitle(track)).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
		})
		if current {
			NowPlayingBars(d, s.Player().Snapshot.Playing)
		}
		d.Text(tokens.Num, model.FormatDuration(track.Duration)).Style(style.TextColor(d.P.TextTertiary))
	})
	return row
}
