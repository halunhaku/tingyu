package pages

import (
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

type playlistsPage struct {
	confirmOpen *ui.Signal[bool]
	deleting    *ui.Signal[library.Playlist]
}

func playlistsView(s *model.State) *playlistsPage {
	if v, ok := s.Transient("playlists").(*playlistsPage); ok {
		return v
	}
	v := &playlistsPage{
		confirmOpen: ui.NewSignal(false),
		deleting:    ui.NewSignal(library.Playlist{}),
	}
	s.SetTransient("playlists", v)
	return v
}

func playlistDeleteDialog(s *model.State, v *playlistsPage) {
	ui.AlertDialog(
		v.confirmOpen,
		func() string { return "删除歌单「" + v.deleting.Get().Name + "」？" },
		"歌单里的曲目本身不会被删除。",
		ui.AlertButton{Label: "取消"},
		ui.AlertButton{
			Label:       "确认删除",
			Destructive: true,
			OnClick: func() {
				s.DeletePlaylist(v.deleting.Peek())
			},
		},
	)
}

// Playlists is the playlist browser: real rows from SQL, create/rename/delete,
// and a row click that opens the playlist's items.
func Playlists(d components.Design, s *model.State) {
	view := playlistsView(s)
	actions := func() {
		d.Button("新建歌单").OnClick(s.BeginCreatePlaylist)
	}
	PageDynamic(d, s,
		func() string { return "歌单" },
		func() string {
			_ = s.DataVersion()
			if n := len(s.Playlists()); n > 0 {
				return model.FormatCount(n, "个")
			}
			return ""
		},
		nil,
		actions,
		func() {
			playlistDeleteDialog(s, view)
			editKey := ui.NewMemo(func() string {
				_ = s.DataVersion()
				id, ok := s.PlaylistEditID()
				if !ok {
					return ""
				}
				return "edit:" + id + ":" + s.PlaylistEditTitle()
			})
			ui.Dynamic(func() {
				if editKey.Get() != "" {
					playlistNameField(d, s, "保存")
				}
			})
			ui.Dynamic(func() {
				_ = s.DataVersion()
				playlists := s.Playlists()
				if len(playlists) == 0 {
					components.Empty(d, components.IconQueue, "还没有歌单",
						"新建一个歌单，再从曲库、专辑或播放舞台把曲目加进来。", func() {
							d.Button("新建歌单").OnClick(s.BeginCreatePlaylist)
						})
					return
				}
				ui.ScrollView().Style(style.Grow(1)).Children(func() {
					ui.Column().Style(style.Gap(tokens.Space4)).Children(func() {
						for _, playlist := range playlists {
							playlist := playlist
							row := ui.Row().Style(
								style.Width(style.Fill),
								style.Align(style.Center),
								style.Gap(tokens.Space12),
								style.Padding(tokens.Space10, tokens.Space8),
								style.Radius(d.Radius(tokens.RadiusSM)),
								style.Hover(style.Background(d.P.Hover)),
							).Focusable()
							row.OnClick(func() { s.OpenPlaylist(playlist) })
							row.Children(func() {
								ui.Box().Style(style.Width(44), style.Height(44), style.Radius(d.Radius(tokens.RadiusMD)), style.Background(d.P.SurfaceSunken), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
									ui.Icon(components.IconQueue).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.TextSecondary))
								})
								ui.Column().Style(style.Gap(2), style.Grow(1)).Children(func() {
									d.Text(tokens.Body, playlist.Name).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
									d.Textf(tokens.Small, "%d 首", playlist.TrackCount).Style(style.TextColor(d.P.TextSecondary))
								})
								menu := ui.Button("").Style(style.Width(28), style.Height(28), style.Padding(2), style.Radius(d.Radius(tokens.RadiusXS))).
									Label("歌单操作").Tooltip("歌单操作")
								menu.Children(func() {
									ui.Icon(components.IconMore).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.TextSecondary))
								})
								menu.Menu(func(m *ui.Menu) {
									m.Item("打开").OnClick(func() {
										s.OpenPlaylist(playlist)
									})
									m.Item("重命名…").OnClick(func() {
										s.BeginRenamePlaylist(playlist)
									})
									m.Item("删除歌单…").OnClick(func() {
										view.deleting.Set(playlist)
										view.confirmOpen.Set(true)
									})
								})
							})
						}
					})
				})
			})
		},
	)
}

func playlistNameField(d components.Design, s *model.State, confirm string) {
	value := s.PlaylistEditValue()
	if value == nil {
		return
	}
	sig := components.BindString(value, nil)
	ui.Row().Style(
		style.Align(style.Center),
		style.Gap(tokens.Space8),
		style.Padding(tokens.Space12, tokens.Space10),
		style.Radius(d.Radius(tokens.RadiusMD)),
		style.Background(d.P.SurfaceRaised),
		style.BorderWidth(1),
		style.BorderColor(d.P.Border),
	).Children(func() {
		d.Text(tokens.Small, s.PlaylistEditTitle()).Style(style.TextColor(d.P.TextSecondary))
		ui.TextInput(sig).Placeholder("歌单名称").
			OnChange(func() { *value = sig.Peek() }).
			OnSubmit(func() {
				*value = sig.Peek()
				s.CommitPlaylistEdit()
			}).
			OnTextKey(func(k ui.TextKey) bool {
				switch {
				case k.Mods == 0 && k.Key == ui.KeyEnter:
					*value = sig.Peek()
					s.CommitPlaylistEdit()
					return true
				case k.Mods == 0 && k.Key == ui.KeyEscape:
					s.CancelPlaylistEdit()
					return true
				}
				return false
			}).Label(s.PlaylistEditTitle()).Style(style.Grow(1)).AutoFocus()
		d.Button(confirm).OnClick(func() {
			*value = sig.Peek()
			s.CommitPlaylistEdit()
		})
		d.Button("取消").OnClick(s.CancelPlaylistEdit)
	})
}

// PlaylistDetail is one playlist: its items in saved order, play/reorder tools
// and the rename/delete actions.
func PlaylistDetail(d components.Design, s *model.State) {
	detail := s.PlaylistDetail()
	back := s.Back
	if detail == nil {
		Page(d, s, "歌单", "", back, nil, func() {
			components.Empty(d, components.IconQueue, "没有可显示的歌单", "回到歌单列表重新选择。", nil)
		})
		return
	}
	list := s.PlaylistTracks()
	view := playlistsView(s)
	actions := func() {
		d.Button("播放全部").OnClick(func() {
			PlayAll(s, s.AllOf(list))
		})
		d.Button("随机播放").OnClick(func() {
			PlayShuffled(s, list)
		})
		d.Button("重命名").OnClick(func() {
			if det := s.PlaylistDetail(); det != nil {
				s.BeginRenamePlaylist(det.Playlist)
			}
		})
		d.Button("删除歌单").OnClick(func() {
			if det := s.PlaylistDetail(); det != nil {
				view.deleting.Set(det.Playlist)
				view.confirmOpen.Set(true)
			}
		})
	}
	PageDynamic(d, s,
		func() string {
			_ = s.DataVersion()
			if det := s.PlaylistDetail(); det != nil {
				return det.Playlist.Name
			}
			return "歌单"
		},
		func() string {
			_ = s.DataVersion()
			if det := s.PlaylistDetail(); det != nil {
				return model.FormatCount(det.Playlist.TrackCount, "首")
			}
			return ""
		},
		back,
		actions,
		func() {
			playlistDeleteDialog(s, view)
			editKey := ui.NewMemo(func() string {
				_ = s.DataVersion()
				det := s.PlaylistDetail()
				if det == nil {
					return ""
				}
				if id, ok := s.PlaylistEditID(); ok && id == det.Playlist.ID {
					return "edit:" + id + ":" + s.PlaylistEditTitle()
				}
				return ""
			})
			ui.Dynamic(func() {
				if editKey.Get() != "" {
					playlistNameField(d, s, "保存")
				}
			})
			hasRows := ui.NewMemo(func() bool {
				_ = list.Version()
				return list.Total() > 0
			})
			ui.Show(hasRows.Get, func() {
				components.TrackTable(d, components.TableOptions{
					State:      s,
					List:       list,
					PlaylistID: detail.Playlist.ID,
				})
				components.Pager(d, list, "")
			}, func() {
				components.Empty(d, components.IconQueue, "这个歌单还是空的",
					"到曲库、专辑或播放舞台，用「添加到播放列表」把曲目加进来。", func() {
						d.Button("去曲库").OnClick(func() { s.OpenPage(model.PageLibrary) })
					})
			})
		},
	)
}

// PlayShuffled starts a list with random order.
func PlayShuffled(s *model.State, list *model.TrackList) {
	if !s.Shuffle() {
		s.ToggleShuffle()
	}
	PlayAll(s, s.AllOf(list))
}
