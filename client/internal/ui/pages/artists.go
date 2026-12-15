package pages

import (
	"strings"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// Artists is the artist browser, a virtualised list of rows fed by the SQL
// aggregate (one page at a time, near the end of the loaded rows).
func Artists(d components.Design, s *model.State) {
	PageDynamic(d, s,
		func() string { return "艺术家" },
		func() string {
			_ = s.DataVersion()
			if s.Artists().Total() > 0 {
				return model.FormatCount(s.Artists().Total(), "位")
			}
			return ""
		},
		nil,
		nil,
		func() {
			stateKind := ui.NewMemo(func() string {
				_ = s.DataVersion()
				if s.LoadErr() != nil {
					return "error"
				}
				if s.Artists().Total() == 0 {
					return "empty"
				}
				return "list"
			})
			ui.Dynamic(func() {
				switch stateKind.Get() {
				case "error":
					components.ErrorState(d, "无法打开曲库", s.LoadErr().Error(), s.DBPath())
				case "empty":
					components.Empty(d, components.IconMusic, "还没有艺术家",
						"扫描一个音乐目录后，曲目会按艺术家归并。", func() {
							AddDirectoryButton(d, s)
						})
				default:
					items := func() []model.Artist {
						_ = s.DataVersion()
						return s.Artists().Items()
					}
					ui.List(items, func(a model.Artist) string { return a.Key }, func(artist model.Artist, r ui.ListRow) {
						if r.Index() >= len(s.Artists().Items())-4 {
							s.Artists().RequestMore()
						}
						row := ui.Row().Style(
							style.Width(style.Fill),
							style.Align(style.Center),
							style.Gap(tokens.Space12),
							style.Padding(tokens.Space8, tokens.Space10),
							style.Radius(d.Radius(tokens.RadiusMD)),
							style.Cursor(style.CursorPointer),
							style.Hover(style.Background(d.P.Hover)),
						).Focusable()
						row.OnClick(func() { s.OpenArtist(artist) })
						row.Children(func() {
							components.Cover(d, s, artist.Cover, 44, 22).Style(d.CoverShadow())
							ui.Column().Style(style.Gap(2), style.Grow(1)).Children(func() {
								d.Text(tokens.Body, artist.Name).Style(style.FontWeight(500), style.TextColor(d.P.TextPrimary), style.SingleLine(true))
								d.Textf(tokens.Small, "%d 首 · %d 张专辑 · %s",
									artist.Count, artist.Albums, model.FormatTotal(artist.Duration)).
									Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
							})
							play := d.GhostIconButton(components.IconPlay, 30, tokens.IconCompact, d.P.TextSecondary, "播放 "+artist.Name)
							play.Tooltip("播放全部")
							play.OnClick(func() {
								PlayAll(s, s.ArtistTracks(artist))
							})
						})
					}).Select(s.ArtistsSelectedSignal()).
						RowLabel(func(a model.Artist) string { return a.Name }).
						OnActivate(func(a model.Artist) { s.OpenArtist(a) }).
						EndReached(func(int) { s.Artists().RequestMore() }).
						Style(style.Grow(1))
				}
			})
		},
	)
}

// ArtistDetail is one artist: play all, an album rail and the tracks, which
// collapse to 20 rows until 「全部展开」.
func ArtistDetail(d components.Design, s *model.State) {
	detail := s.ArtistDetail()
	back := s.Back
	if detail == nil {
		Page(d, s, "艺术家", "", back, nil, func() {
			components.Empty(d, components.IconMusic, "没有可显示的艺术家", "回到艺术家列表重新选择。", nil)
		})
		return
	}
	artist := detail.Artist
	actions := func() {
		d.PrimaryButton("播放全部").OnClick(func() {
			PlayAll(s, s.ArtistTracks(artist))
		})
		if artist.Count > 20 {
			ui.Dynamic(func() {
				_ = s.DataVersion()
				label := "全部展开"
				if s.ArtistExpanded() {
					label = "收起"
				}
				d.Button(label).OnClick(s.ToggleArtistExpanded)
			})
		}
	}
	Page(d, s, artist.Name, model.FormatCount(artist.Count, "首"), back, actions, func() {
		ui.Row().Style(style.Gap(tokens.Space16), style.Align(style.Center)).Children(func() {
			components.Cover(d, s, artist.Cover, 88, 44).Style(d.CoverShadow())
			ui.Column().Style(style.Gap(tokens.Space4)).Children(func() {
				d.Textf(tokens.Body, "%d 张专辑 · %d 首", artist.Albums, artist.Count).
					Style(style.TextColor(d.P.TextPrimary))
				d.Text(tokens.Small, model.FormatTotal(artist.Duration)).Style(style.TextColor(d.P.TextSecondary))
			})
		})
		ui.Dynamic(func() {
			_ = s.DataVersion()
			det := s.ArtistDetail()
			if det == nil {
				return
			}
			albums := det.Albums.Items()
			if len(albums) > 0 {
				components.SectionTitle(d, "专辑", "")
				ui.ScrollView().Style(style.Direction(style.Horizontal), style.Overflow(style.ScrollX), style.Gap(tokens.Space12), style.Height(176)).Children(func() {
					for _, album := range albums {
						album := album
						ui.Column().Style(style.Width(128), style.Gap(tokens.Space6)).Children(func() {
							card := ui.Column().Style(style.Width(style.Fill), style.Gap(tokens.Space4), style.Cursor(style.CursorPointer)).Focusable().OnClick(func() { s.OpenAlbum(album) })
							card.Children(func() {
								components.CoverFill(d, s, album.Cover, d.Radius(tokens.RadiusMD))
								d.Text(tokens.Small, album.Name).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
							})
						})
					}
				})
			}
		})
		components.SectionTitle(d, "全部曲目", "")
		ui.Dynamic(func() {
			_ = s.DataVersion()
			_ = s.PlayerVersion()
			det := s.ArtistDetail()
			if det == nil {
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
					PlayFrom(s, s.ArtistTracks(artist), item.row)
				})
			}).Select(s.DetailSelectedSignal()).
				RowLabel(func(r detailRow) string { return r.track.Title }).
				OnActivate(func(item detailRow) {
					PlayFrom(s, s.ArtistTracks(artist), item.row)
				}).
				Style(style.Grow(1))
		})
	})
}

// ArtistsHeaderInitial is the fallback avatar text for an artist without a
// cover: the first rune of the name.
func ArtistsHeaderInitial(name string) string {
	name = strings.TrimSpace(name)
	if name == "" {
		return "?"
	}
	for _, r := range name {
		return string(r)
	}
	return "?"
}
