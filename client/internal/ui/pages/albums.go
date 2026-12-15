package pages

import (
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// AlbumGrid renders album cards in an adaptive grid (as many 150-wide columns
// as fit). A card's cover opens the album; its play button plays the album.
func AlbumGrid(d components.Design, s *model.State, list *model.AlbumList) {
	items := func() []model.Album {
		_ = s.DataVersion()
		return list.Items()
	}
	ui.GridView(items, func(a model.Album) string { return a.Key }, func(album model.Album, r ui.ListRow) {
		idx := r.Index()
		if idx >= len(list.Items())-4 {
			list.RequestMore()
		}
		card := ui.Column().Style(
			style.Width(style.Fill),
			style.Gap(tokens.Space8),
			style.Cursor(style.CursorPointer),
			style.Pressed(style.Scale(0.98)),
		).Group().Focusable().OnClick(func() { s.OpenAlbum(album) })
		card.Children(func() {
			components.CoverFill(d, s, album.Cover, d.Radius(tokens.RadiusLG)).Style(
				d.CoverShadow(),
				style.GroupHover(d.CoverHoverShadow()),
			)
			ui.Row().Style(style.Width(style.Fill), style.Align(style.Center), style.Gap(tokens.Space4)).Children(func() {
				ui.Column().Style(style.Gap(2), style.Grow(1), style.MinWidth(0)).Children(func() {
					d.Text(tokens.Body, album.Name).Style(style.FontWeight(500), style.TextColor(d.P.TextPrimary), style.SingleLine(true))
					meta := album.Artist + " · " + model.FormatCount(album.TrackCount(), "首")
					d.Text(tokens.Small, meta).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
				})
				play := d.GhostIconButton(components.IconPlay, 28, tokens.IconInline, d.P.TextSecondary, "播放专辑 "+album.Name)
				play.Tooltip("播放专辑")
				play.OnClick(func() {
					PlayAll(s, s.AlbumTracks(album))
				})
			})
		})
	}).CellSize(150, 238).
		Select(s.AlbumsSelectedSignal()).
		ItemLabel(func(a model.Album) string { return a.Name }).
		OnActivate(func(a model.Album) { s.OpenAlbum(a) }).
		Style(style.Grow(1))
}

// Albums is the album browser.
func Albums(d components.Design, s *model.State) {
	list := s.Albums()
	PageDynamic(d, s,
		func() string { return "专辑" },
		func() string {
			_ = s.DataVersion()
			return albumSummary(list)
		},
		nil,
		nil,
		func() {
			stateKind := ui.NewMemo(func() string {
				_ = s.DataVersion()
				if s.LoadErr() != nil {
					return "error"
				}
				if list.Total() == 0 {
					return "empty"
				}
				return "grid"
			})
			ui.Dynamic(func() {
				switch stateKind.Get() {
				case "error":
					components.ErrorState(d, "无法打开曲库", s.LoadErr().Error(), s.DBPath())
				case "empty":
					components.Empty(d, components.IconMusic, "还没有专辑",
						"扫描一个音乐目录后，曲目会按「艺术家 + 专辑」自动归并。", func() {
							AddDirectoryButton(d, s)
						})
				default:
					AlbumGrid(d, s, list)
				}
			})
		},
	)
}

func albumSummary(list *model.AlbumList) string {
	if list.Total() <= 0 {
		return ""
	}
	return model.FormatCount(list.Total(), "张")
}

// AlbumDetail is one album: cover, metadata and its tracks.
func AlbumDetail(d components.Design, s *model.State) {
	detail := s.AlbumDetail()
	back := s.Back
	if detail == nil {
		Page(d, s, "专辑", "", back, nil, func() {
			components.Empty(d, components.IconMusic, "没有可显示的专辑", "回到专辑列表重新选择。", nil)
		})
		return
	}
	album := detail.Album
	actions := func() {
		d.PrimaryButton("播放").OnClick(func() {
			if det := s.AlbumDetail(); det != nil {
				PlayAll(s, det.Tracks)
			}
		})
		components.AddToPlaylistButton(d, s, detail.Tracks)
	}
	years := ""
	if album.Year > 0 {
		years = " · " + itoa(album.Year)
	}
	subtitle := album.Artist + years + " · " + model.FormatCount(album.TrackCount(), "首") + " · " + model.FormatTotal(album.Duration)
	Page(d, s, album.Name, subtitle, back, actions, func() {
		ui.Row().Style(style.Gap(tokens.Space24), style.Align(style.End), style.Height(168)).Children(func() {
			components.Cover(d, s, album.Cover, 160, d.Radius(tokens.RadiusLG)).Style(d.CoverShadow())
			ui.Column().Style(style.Gap(tokens.Space6), style.Grow(1)).Children(func() {
				d.Text(tokens.H3, album.Artist).Style(style.TextColor(d.P.TextPrimary))
				d.Text(tokens.Small, subtitle).Style(style.TextColor(d.P.TextSecondary))
				ui.Row().Style(style.Gap(tokens.Space8)).Children(func() {
					d.Button("在艺人中查看").OnClick(func() {
						if artist := s.ArtistByName(album.Artist); artist != nil {
							s.OpenArtist(*artist)
						}
					})
				})
			})
		})
		ui.Dynamic(func() {
			_ = s.DataVersion()
			_ = s.PlayerVersion()
			det := s.AlbumDetail()
			if det == nil || len(det.Tracks) == 0 {
				components.Empty(d, components.IconMusic, "没有可播放的曲目", "这张专辑的曲目不在曲库中。", nil)
				return
			}
			tracks := det.Tracks
			type detailRow struct {
				row   int
				track library.Track
			}
			rows := make([]detailRow, len(tracks))
			for i, tr := range tracks {
				rows[i] = detailRow{row: i, track: tr}
			}
			ui.List(rows, func(r detailRow) int { return r.row }, func(item detailRow, _ ui.ListRow) {
				track := item.track
				components.TrackRow(d, s, track, s.Player().Track != nil && s.Player().Track.ID == track.ID, func() {
					PlayFrom(s, tracks, item.row)
				})
			}).Select(s.DetailSelectedSignal()).
				RowLabel(func(r detailRow) string { return r.track.Title }).
				OnActivate(func(item detailRow) {
					PlayFrom(s, tracks, item.row)
				}).
				Style(style.Grow(1))
		})
	})
}

func itoa(v int) string {
	if v == 0 {
		return "0"
	}
	var buf [12]byte
	i := len(buf)
	for v > 0 {
		i--
		buf[i] = byte('0' + v%10)
		v /= 10
	}
	return string(buf[i:])
}
