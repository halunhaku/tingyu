package pages

import (
	"cmp"
	"slices"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// Library is the song library (§4.3): the page header, the "最近添加" shelf of
// recent albums, the track table and the honest footer.
func Library(d components.Design, s *model.State) {
	c := ui.Current()
	list := s.Library()
	sizeReader := c.Size()
	query := list.Query()

	actions := func() {
		ui.Show(func() bool { return sizeReader.Get().Width >= 1000 }, func() {
			d.SearchBoxSynced(&query, list.Version, "搜索曲库", "筛选当前列表", 200, false,
				func() { list.SetQuery(query) }, nil, nil)
		})
		SortMenu(d, list)
		ui.Show(func() bool {
			_ = s.DataVersion()
			return s.HasMultipleSources()
		}, func() {
			SourceMenu(d, s, list)
		})
		d.PrimaryButton("播放全部").OnClick(func() {
			PlayAll(s, s.AllOf(list))
		})
		AddDirectoryButton(d, s)
	}

	PageDynamic(d, s,
		func() string { return "曲库" },
		func() string {
			_ = s.DataVersion()
			_ = list.Version()
			return librarySummary(s, list.Total())
		},
		nil,
		actions,
		func() {
			ui.Dynamic(func() {
				_ = s.DataVersion()
				ScanPanel(d, s.Scan())
			})
			stateKind := ui.NewMemo(func() string {
				_ = s.DataVersion()
				_ = list.Version()
				if s.LoadErr() != nil {
					return "error"
				}
				if list.Total() == 0 {
					if q := list.Query(); q != "" {
						return "empty-query:" + q
					}
					if sf := s.SourceFilter(); sf != "" {
						return "empty-source:" + sf
					}
					return "empty"
				}
				if list.Loaded() == 0 && list.Loading() {
					return "loading"
				}
				return "table"
			})
			ui.Dynamic(func() {
				_ = stateKind.Get()
				if s.LoadErr() != nil {
					components.ErrorState(d, "无法打开曲库", s.LoadErr().Error(), s.DBPath())
					return
				}
				if list.Total() == 0 {
					if q := list.Query(); q != "" {
						components.Empty(d, components.IconSearch, "没有匹配「"+q+"」的曲目",
							"换个关键词，或清除筛选回到整个曲库。", func() {
								d.PrimaryButton("清除筛选").OnClick(func() {
									query = ""
									list.SetQuery("")
								})
							})
						return
					}
					if s.SourceFilter() != "" {
						components.Empty(d, components.IconSearch, "这个来源没有曲目",
							"换一个来源，或在来源页同步这个目录。", func() {
								d.Button("显示全部来源").OnClick(func() { list.SetSource("") })
							})
					} else {
						components.Empty(d, components.IconMusic, "曲库是空的",
							"点「添加目录…」选一个音乐文件夹，扫描后会出现在这里。", func() {
								AddDirectoryButton(d, s)
							})
					}
					return
				}
				if list.Loaded() == 0 && list.Loading() {
					components.Skeleton(d, 6, d.RowHeight())
					return
				}
				components.TrackTable(d, components.TableOptions{
					State:      s,
					List:       list,
					ShowSource: s.HasMultipleSources(),
					Lead: func() {
						RecentShelf(d, s)
					},
				})
				ui.Dynamic(func() {
					_ = list.Version()
					components.Pager(d, list, "按"+list.Sort().String()+"排序")
				})
			})
		},
	)
}

func librarySummary(s *model.State, total int) string {
	if total <= 0 {
		return ""
	}
	line := model.FormatCount(total, "首")
	if name := s.SourceName(s.SourceFilter()); s.SourceFilter() != "" && name != "" {
		line += " · " + name
	}
	if albums := s.Counts().Albums; albums > 0 {
		line += " · " + model.FormatCount(albums, "张专辑")
	}
	return line
}

const shelfRows = 3 * model.PageSize

// RecentShelf is the responsive "最近添加" shelf (§4.3).
func RecentShelf(d components.Design, s *model.State) {
	c := ui.Current()
	sizeReader := c.Size()
	ui.Dynamic(func() {
		recent := s.Recent()
		_ = recent.Version()
		if !recent.Done() && !recent.Loading() && recent.Loaded() < shelfRows && recent.Total() > recent.Loaded() {
			c.After(0, func() { recent.RequestRowsUpTo(shelfRows) })
		}
		size := sizeReader.Get()
		compact := size.Height < 710
		avail := size.Width - d.SidebarWidth() - 2*d.PagePadding()
		gap := tokens.Space20
		target := tokens.CoverShelf
		if compact {
			gap, target = tokens.Space12, 184
		}
		count := max(1, int((avail+gap)/(target+gap)))
		cardWidth := min(target+40, (avail+gap)/float32(count)-gap)
		albums := recentAlbums(s, count)
		if len(albums) == 0 {
			return
		}
		ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
			d.Text(tokens.H3, "最近添加").Style(style.TextColor(d.P.TextPrimary))
			ui.Spacer()
			d.Text(tokens.Caption, "全部专辑 ›").Focusable().Style(
				style.TextColor(d.P.TextSecondary),
				style.Cursor(style.CursorPointer),
				style.Hover(style.TextColor(d.P.Accent)),
			).OnClick(func() { s.OpenPage(model.PageAlbums) })
		})
		ui.Box().Style(style.Height(tokens.Space12))
		ui.Row().Style(style.Width(style.Fill), style.Gap(gap)).Children(func() {
			for _, album := range albums {
				album := album
				if compact {
					ui.Row().Style(style.Width(cardWidth), style.Align(style.Center), style.Gap(tokens.Space8),
						style.Radius(d.Radius(tokens.RadiusSM)), style.Cursor(style.CursorPointer),
						style.Hover(style.Background(d.P.Hover))).Group().Focusable().OnClick(func() { s.OpenAlbum(album) }).Children(func() {
						shelfCover(d, s, album, 44)
						ui.Column().Style(style.Grow(1), style.MinWidth(0)).Children(func() {
							d.Text(tokens.Caption, album.Name).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
							d.Text(tokens.Label, album.Artist).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
						})
					})
					continue
				}
				card := ui.Column().Style(
					style.Width(cardWidth),
					style.Gap(tokens.Space6),
					style.Cursor(style.CursorPointer),
					style.Pressed(style.Scale(0.98)),
				).Group().Focusable()
				card.OnClick(func() { s.OpenAlbum(album) })
				card.Children(func() {
					shelfCover(d, s, album, cardWidth)
					d.Text(tokens.Caption, album.Name).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
					ui.Text(album.Artist).Style(style.FontSize(12), style.LineHeight(1.3), style.TextColor(d.P.TextSecondary), style.SingleLine(true))
				})
			}
		})
		ui.Box().Style(style.Height(tokens.Space16))
	})
}

func shelfCover(d components.Design, s *model.State, album model.Album, size float32) {
	ui.Box().Style(style.NoShrink(true), style.Width(size), style.Height(size)).Children(func() {
		components.Cover(d, s, album.Cover, size, d.Radius(tokens.RadiusMD)).Style(
			d.CoverShadow(),
			style.GroupHover(d.CoverHoverShadow()),
		)
		badge := ui.Box().Style(
			style.Position(style.Absolute),
			style.Right(8),
			style.Bottom(8),
			style.Width(28),
			style.Height(28),
			style.Radius(14),
			ui.GradientFill(ui.LinearGradient{
				From:  d.P.AccentHover,
				To:    d.P.AccentPressed,
				Angle: 145,
			}),
			style.Shadow(style.BoxShadow{X: 0, Y: 4, Blur: 12, Spread: -2, Color: style.RGBA(0, 0, 0, 0.35)}),
			style.Align(style.Center),
			style.Justify(style.Center),
			style.Opacity(0),
			style.GroupHover(style.Opacity(1)),
		)
		badge.OnClick(func() {
			PlayAll(s, s.AlbumTracks(album))
		})
		badge.Children(func() {
			ui.Icon(components.IconPlay).Style(style.FontSize(13), style.TextColor(d.P.OnAccent))
		})
	})
}

func recentAlbums(s *model.State, want int) []model.Album {
	list := s.Recent()
	rows := slices.Clone(list.Items())
	slices.SortStableFunc(rows, func(a, b library.Track) int {
		if c := b.DateAdded.Compare(a.DateAdded); c != 0 {
			return c
		}
		if c := cmp.Compare(a.Title, b.Title); c != 0 {
			return c
		}
		return cmp.Compare(a.ID, b.ID)
	})
	out := make([]model.Album, 0, want)
	seen := map[string]bool{}
	for _, track := range rows {
		if len(out) >= want {
			break
		}
		if track.CoverArtPath == "" || track.Album == "" || seen[track.Album] {
			continue
		}
		seen[track.Album] = true
		out = append(out, model.Album{
			Key:    track.Album,
			Name:   track.Album,
			Artist: track.Artist,
			Year:   track.Year,
			Cover:  track.CoverArtPath,
		})
	}
	return out
}

// Favorites is the favourites page, reusing the library table for songs and a
// cover grid for the albums those songs belong to.
func Favorites(d components.Design, s *model.State) {
	list := s.Favorites()
	viewSig := ui.NewSignal(s.FavoriteView())
	ui.Watch(s.DataVersion, func(_, _ uint64) {
		if v := s.FavoriteView(); v != viewSig.Peek() {
			viewSig.Set(v)
		}
	})
	actions := func() {
		ui.Segmented(viewSig, "歌曲", "专辑").OnChange(func() {
			s.SetFavoriteView(viewSig.Peek())
		}).Style(style.Radius(d.Radius(tokens.RadiusSM)), style.FontSize(13))
		ui.Show(func() bool { return viewSig.Get() == 0 }, func() {
			SortMenu(d, list)
			d.PrimaryButton("播放全部").OnClick(func() {
				PlayAll(s, s.AllOf(list))
			})
		})
	}
	PageDynamic(d, s,
		func() string { return "收藏" },
		func() string {
			_ = s.DataVersion()
			return favoritesSummary(s)
		},
		nil,
		actions,
		func() {
			ui.Dynamic(func() {
				_ = s.DataVersion()
				_ = list.Version()
				view := viewSig.Get()
				if s.LoadErr() != nil {
					components.ErrorState(d, "无法打开曲库", s.LoadErr().Error(), s.DBPath())
					return
				}
				if view == 1 {
					albums := s.FavoriteAlbums()
					if albums.Total() == 0 {
						components.Empty(d, components.IconHeart, "还没有收藏的专辑",
							"收藏的单曲会自动归入它所在的专辑。", nil)
						return
					}
					AlbumGrid(d, s, albums)
					return
				}
				if list.Total() == 0 {
					components.Empty(d, components.IconHeart, "还没有收藏的歌曲",
						"点击曲目右侧的 ♥ 即可收藏，写入 tracks.is_favorite 并立即生效。", func() {
							d.PrimaryButton("去曲库").OnClick(func() { s.OpenPage(model.PageLibrary) })
						})
					return
				}
				components.TrackTable(d, components.TableOptions{State: s, List: list})
				components.Pager(d, list, "")
			})
		},
	)
}

func favoritesSummary(s *model.State) string {
	return model.FormatCount(s.FavoriteAlbums().Total(), "张专辑")
}
