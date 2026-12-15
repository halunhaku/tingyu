package pages

import (
	"strings"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// Search is the search page: 250 ms debounce, four groups of SQL matches with
// previews and 「查看全部」, and a 40-per-page list for a single scope.
func Search(d components.Design, s *model.State) {
	c := ui.Current()
	search := s.Search()
	var cancelDebounce func()
	ui.OnCleanup(func() {
		if cancelDebounce != nil {
			cancelDebounce()
		}
	})

	scopeSig := ui.NewSignal(search.Scope)
	ui.Watch(s.DataVersion, func(_, _ uint64) {
		if search.Scope != scopeSig.Peek() {
			scopeSig.Set(search.Scope)
		}
	})

	actions := func() {
		ui.Show(func() bool {
			_ = s.DataVersion()
			return search.Query != ""
		}, func() {
			d.Button("清除").OnClick(func() {
				search.SetQuery("")
				s.BumpData()
			})
		})
	}
	PageDynamic(d, s,
		func() string { return "搜索" },
		func() string {
			_ = s.DataVersion()
			return searchHeadline(search)
		},
		nil,
		actions,
		func() {
			d.SearchBoxSynced(&search.Input, s.DataVersion, "曲库搜索", "搜索歌曲、专辑、艺术家、歌单", 0, true,
				func() {
					search.OnInput(c.Now())
					s.BumpData()
					if cancelDebounce != nil {
						cancelDebounce()
					}
					if search.Pending() {
						cancelDebounce = c.After(model.SearchDebounceTime, func() {
							s.Tick(c.Now())
						})
					}
				},
				func() { s.PlaySearchHit() }, nil).Style(style.Width(style.Fill))

			ui.Segmented(scopeSig, model.ScopeLabels...).OnChange(func() {
				search.ShowScope(scopeSig.Peek())
				s.BumpData()
			}).Style(style.Radius(d.Radius(tokens.RadiusSM)), style.FontSize(13))

			ui.Dynamic(func() {
				_ = s.DataVersion()
				if strings.TrimSpace(search.Input) == "" {
					recentSearches(d, s)
					return
				}
				if search.NeedsResults() || search.Query != strings.TrimSpace(search.Input) {
					ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8), style.Padding(tokens.Space12)).Children(func() {
						ui.Spinner()
						d.Text(tokens.Small, "正在搜索…").Style(style.TextColor(d.P.TextSecondary))
					})
					return
				}
				results := search.Results()
				if results.SongTotal+results.AlbumTotal+results.ArtistTotal+results.PlaylistTotal == 0 {
					components.Empty(d, components.IconSearch, "没有找到匹配的结果",
						"换一个关键词，或清除搜索。", func() {
							d.Button("清除搜索").OnClick(func() {
								search.SetQuery("")
								s.BumpData()
							})
						})
					return
				}
				switch search.Scope {
				case model.ScopeSongs:
					songsTable(d, s)
				case model.ScopeAlbums:
					albumsResults(d, s)
				case model.ScopeArtists:
					artistsResults(d, s)
				case model.ScopePlaylists:
					playlistsResults(d, s)
				default:
					allResults(d, s, results)
				}
			})
		},
	)
}

func searchHeadline(search *model.SearchState) string {
	if search.Query == "" {
		return ""
	}
	return "“" + search.Query + "”"
}

func recentSearches(d components.Design, s *model.State) {
	search := s.Search()
	ui.Column().Style(style.Gap(tokens.Space10), style.Padding(tokens.Space8, 0, tokens.Space8, 0)).Children(func() {
		ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
			d.Text(tokens.H3, "最近搜索").Style(style.TextColor(d.P.TextPrimary))
			ui.Spacer()
			if len(search.Recent()) > 0 {
				d.Button("清除").OnClick(func() {
					search.ForgetRecent()
					s.BumpData()
				})
			}
		})
		if len(search.Recent()) == 0 {
			d.Text(tokens.Small, "输入关键词搜索歌曲、专辑、艺术家与歌单。").Style(style.TextColor(d.P.TextSecondary))
			return
		}
		ui.Row().Style(style.Gap(tokens.Space8), style.Wrap(true)).Children(func() {
			for _, term := range search.Recent() {
				term := term
				ui.Button(term).Style(style.Radius(d.Radius(tokens.RadiusFull)), style.FontSize(12)).OnClick(func() {
					search.SetQuery(term)
					s.Tick(s.Now())
					s.BumpData()
				})
			}
		})
	})
}

func songsTable(d components.Design, s *model.State) {
	search := s.Search()
	list := search.OwnSongs()
	components.TrackTable(d, components.TableOptions{State: s, List: list})
	components.Pager(d, list, "")
}

func albumsResults(d components.Design, s *model.State) {
	list := s.Search().OwnAlbums()
	albums := list.Items()
	ui.ScrollView().Style(style.Grow(1)).Children(func() {
		ui.Column().Style(style.Gap(tokens.Space4)).Children(func() {
			for i, album := range albums {
				album := album
				if i >= len(albums)-4 {
					list.RequestMore()
				}
				row := ui.Row().Style(
					style.Width(style.Fill),
					style.Align(style.Center),
					style.Gap(tokens.Space12),
					style.Padding(tokens.Space8, tokens.Space6),
					style.Radius(d.Radius(tokens.RadiusSM)),
					style.Hover(style.Background(d.P.Hover)),
				).Focusable()
				row.OnClick(func() { s.OpenAlbum(album) })
				row.Children(func() {
					components.Cover(d, s, album.Cover, 44, d.Radius(tokens.RadiusSM))
					ui.Column().Style(style.Gap(2), style.Grow(1)).Children(func() {
						d.Text(tokens.Body, album.Name).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
						d.Text(tokens.Small, album.Artist+" · "+model.FormatCount(album.TrackCount(), "首")).
							Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
					})
					play := ui.Button("").Style(style.Padding(5), style.Radius(d.Radius(tokens.RadiusXS))).
						Label("播放专辑 " + album.Name).Tooltip("播放专辑")
					play.Children(func() {
						ui.Icon(components.IconPlay).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.TextSecondary))
					})
					play.OnClick(func() {
						PlayAll(s, s.AlbumTracks(album))
					})
				})
			}
			components.LoadMore(d, len(albums), list.Total(), list.Done(), list.Loading(), func() {
				list.RequestMore()
				s.BumpData()
			})
		})
	})
}

func artistsResults(d components.Design, s *model.State) {
	list := s.Search().OwnArtists()
	artists := list.Items()
	ui.ScrollView().Style(style.Grow(1)).Children(func() {
		ui.Column().Style(style.Gap(tokens.Space4)).Children(func() {
			for i, artist := range artists {
				artist := artist
				if i >= len(artists)-4 {
					list.RequestMore()
				}
				row := ui.Row().Style(
					style.Width(style.Fill),
					style.Align(style.Center),
					style.Gap(tokens.Space12),
					style.Padding(tokens.Space8, tokens.Space6),
					style.Radius(d.Radius(tokens.RadiusSM)),
					style.Hover(style.Background(d.P.Hover)),
				).Focusable()
				row.OnClick(func() { s.OpenArtist(artist) })
				row.Children(func() {
					components.Cover(d, s, artist.Cover, 44, 22)
					ui.Column().Style(style.Gap(2), style.Grow(1)).Children(func() {
						d.Text(tokens.Body, artist.Name).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
						d.Textf(tokens.Small, "%d 首 · %d 张专辑", artist.Count, artist.Albums).
							Style(style.TextColor(d.P.TextSecondary))
					})
				})
			}
			components.LoadMore(d, len(artists), list.Total(), list.Done(), list.Loading(), func() {
				list.RequestMore()
				s.BumpData()
			})
		})
	})
}

func playlistsResults(d components.Design, s *model.State) {
	search := s.Search()
	rows := search.PlaylistRows()
	ui.ScrollView().Style(style.Grow(1)).Children(func() {
		ui.Column().Style(style.Gap(tokens.Space4)).Children(func() {
			for _, playlist := range rows {
				playlist := playlist
				row := ui.Row().Style(
					style.Width(style.Fill),
					style.Align(style.Center),
					style.Gap(tokens.Space12),
					style.Padding(tokens.Space8, tokens.Space6),
					style.Radius(d.Radius(tokens.RadiusSM)),
					style.Hover(style.Background(d.P.Hover)),
				).Focusable()
				row.OnClick(func() { s.OpenPlaylist(playlist) })
				row.Children(func() {
					ui.Box().Style(style.Width(44), style.Height(44), style.Radius(d.Radius(tokens.RadiusSM)), style.Background(d.P.SurfaceSunken), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
						ui.Icon(components.IconQueue).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.TextSecondary))
					})
					ui.Column().Style(style.Gap(2), style.Grow(1)).Children(func() {
						d.Text(tokens.Body, playlist.Name).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
						d.Textf(tokens.Small, "%d 首", playlist.TrackCount).Style(style.TextColor(d.P.TextSecondary))
					})
				})
			}
			components.LoadMore(d, len(rows), len(search.Results().Playlists),
				!search.HasMorePlaylists(), false, func() {
					search.RequestMorePlaylists()
					s.BumpData()
				})
		})
	})
}

func allResults(d components.Design, s *model.State, results model.SearchResults) {
	ui.ScrollView().Style(style.Grow(1)).Children(func() {
		ui.Column().Style(style.Gap(tokens.Space16)).Children(func() {
			groupHeader(d, "歌曲", results.SongTotal, func() {
				s.Search().ShowScope(model.ScopeSongs)
				s.BumpData()
			})
			songs := results.Songs
			for i, track := range songs {
				i, track := i, track
				components.TrackRow(d, s, track, s.Player().Track != nil && s.Player().Track.ID == track.ID, func() {
					PlayFrom(s, songs, i)
				}).Focusable()
			}
			if len(songs) == 0 {
				emptyGroup(d, "没有匹配的歌曲")
			}
			groupHeader(d, "专辑", results.AlbumTotal, func() {
				s.Search().ShowScope(model.ScopeAlbums)
				s.BumpData()
			})
			if len(results.Albums) == 0 {
				emptyGroup(d, "没有匹配的专辑")
			}
			ui.ScrollView().Style(style.Direction(style.Horizontal), style.Overflow(style.ScrollX), style.Gap(tokens.Space12), style.Height(178)).Children(func() {
				for _, album := range results.Albums {
					album := album
					card := ui.Column().Style(style.Width(132), style.Gap(tokens.Space6), style.Cursor(style.CursorPointer)).Focusable().OnClick(func() { s.OpenAlbum(album) })
					card.Children(func() {
						components.CoverFill(d, s, album.Cover, d.Radius(tokens.RadiusMD))
						d.Text(tokens.Small, album.Name).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
						d.Text(tokens.Overline, album.Artist).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
					})
				}
			})
			groupHeader(d, "艺术家", results.ArtistTotal, func() {
				s.Search().ShowScope(model.ScopeArtists)
				s.BumpData()
			})
			if len(results.Artists) == 0 {
				emptyGroup(d, "没有匹配的艺术家")
			}
			for _, artist := range results.Artists {
				artist := artist
				row := ui.Row().Style(
					style.Width(style.Fill),
					style.Align(style.Center),
					style.Gap(tokens.Space10),
					style.Padding(tokens.Space6, tokens.Space4),
					style.Radius(d.Radius(tokens.RadiusSM)),
					style.Hover(style.Background(d.P.Hover)),
				).Focusable()
				row.OnClick(func() { s.OpenArtist(artist) })
				row.Children(func() {
					components.Cover(d, s, artist.Cover, 36, 18)
					d.Text(tokens.Body, artist.Name).Style(style.TextColor(d.P.TextPrimary), style.Grow(1), style.SingleLine(true))
					d.Textf(tokens.Small, "%d 首", artist.Count).Style(style.TextColor(d.P.TextSecondary))
				})
			}
			groupHeader(d, "歌单", results.PlaylistTotal, func() {
				s.Search().ShowScope(model.ScopePlaylists)
				s.BumpData()
			})
			if len(results.Playlists) == 0 {
				emptyGroup(d, "没有匹配的歌单")
			}
			for _, playlist := range results.Playlists {
				playlist := playlist
				row := ui.Row().Style(
					style.Width(style.Fill),
					style.Align(style.Center),
					style.Gap(tokens.Space10),
					style.Padding(tokens.Space6, tokens.Space4),
					style.Radius(d.Radius(tokens.RadiusSM)),
					style.Hover(style.Background(d.P.Hover)),
				).Focusable()
				row.OnClick(func() { s.OpenPlaylist(playlist) })
				row.Children(func() {
					ui.Icon(components.IconQueue).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.TextSecondary))
					d.Text(tokens.Body, playlist.Name).Style(style.TextColor(d.P.TextPrimary), style.Grow(1), style.SingleLine(true))
					d.Textf(tokens.Small, "%d 首", playlist.TrackCount).Style(style.TextColor(d.P.TextSecondary))
				})
			}
		})
	})
}

func emptyGroup(d components.Design, text string) {
	d.Text(tokens.Small, text).Style(style.TextColor(d.P.TextTertiary))
}

func groupHeader(d components.Design, title string, total int, more func()) {
	ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
		d.Text(tokens.H3, title).Style(style.TextColor(d.P.TextPrimary))
		if total >= 0 {
			d.Textf(tokens.Small, "%d 项", total).Style(style.TextColor(d.P.TextSecondary))
		}
		ui.Spacer()
		if more != nil && total > model.PreviewSize {
			d.Button("查看全部").OnClick(more)
		}
	})
}
