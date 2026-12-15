package components

import (
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// Palette is the Cmd+K command palette: one query field, grouped results
// (songs, albums, artists, shortcuts), 5 per group, arrow keys and Enter.
func Palette(d Design, s *model.State) {
	c := ui.Current()
	d.Overlay(s.PaletteOpenSignal(), s.ClosePalette, func() {
		p := s.Palette()
		var cancelDebounce func()
		ui.OnCleanup(func() {
			if cancelDebounce != nil {
				cancelDebounce()
			}
		})
		panel := ui.Column().Style(
			style.Width(tokens.SearchPaletteWide),
			style.MaxHeight(520),
			style.Radius(d.Radius(tokens.RadiusXL)),
			style.BorderWidth(1),
			style.BorderColor(d.RimColor()),
			style.Padding(tokens.Space16),
			style.Gap(tokens.Space10),
		).Material(d.RegularGlass())

		panel.Children(func() {
			d.SearchBoxSynced(&p.Input, s.OverlayVersion, "命令面板", "搜索歌曲、专辑、艺术家，或输入命令", 0, true,
				func() {
					p.OnInput(c.Now())
					if cancelDebounce != nil {
						cancelDebounce()
					}
					cancelDebounce = c.After(tokens.SearchDebounceTime, func() {
						s.Tick(c.Now())
					})
				},
				func() { s.ActivatePalette() },
				func(k ui.TextKey) bool {
					switch {
					case k.Mods == 0 && k.Key == ui.KeyDown:
						p.Move(1)
						s.BumpOverlay()
						return true
					case k.Mods == 0 && k.Key == ui.KeyUp:
						p.Move(-1)
						s.BumpOverlay()
						return true
					case k.Mods == 0 && k.Key == ui.KeyEscape:
						s.ClosePalette()
						return true
					case k.Mods == 0 && k.Key == ui.KeyEnter:
						s.ActivatePalette()
						return true
					}
					return false
				})
			ui.ScrollView().Style(style.Grow(1)).Children(func() {
				ui.Column().Style(style.Gap(2)).Children(func() {
					ui.Dynamic(func() {
						_ = s.OverlayVersion()
						lastGroup := ""
						for i, item := range p.Items {
							if item.Group != lastGroup {
								lastGroup = item.Group
								ui.Row().Style(style.Padding(tokens.Space8, tokens.Space6)).Children(func() {
									d.Text(tokens.Overline, item.Group).Style(style.TextColor(d.P.TextTertiary))
									ui.Spacer()
									if item.Group == "快捷入口" {
										d.Textf(tokens.Overline, "%d 项", len(model.Commands)).Style(style.TextColor(d.P.TextTertiary))
									}
								})
							}
							index := i
							selected := index == p.Selected
							rowBg := style.Hover(style.Background(d.P.Hover))
							if selected {
								rowBg = style.Background(d.P.Selected)
							}
							row := ui.Row().Style(
								style.Width(style.Fill),
								style.Align(style.Center),
								style.Gap(tokens.Space10),
								style.Padding(tokens.Space10, tokens.Space12),
								style.Radius(d.Radius(tokens.RadiusMD)),
								style.Cursor(style.CursorPointer),
								rowBg,
							)
							if selected {
								row.DrawOver(func(painter *ui.Painter, r ui.Rect) {
									painter.Fill(ui.Rect{X: r.X + 3, Y: r.Y + (r.H-18)/2, W: 3, H: 18}, d.P.Accent, 1.5)
								})
							}
							row.OnClick(func() {
								p.Selected = index
								s.ActivatePalette()
							})
							row.Children(func() {
								switch item.Kind {
								case model.PaletteSong:
									CoverFor(d, s, item.Track.CoverArtPath, 28)
								case model.PaletteAlbum:
									CoverFor(d, s, item.Album.Cover, 28)
								default:
									ui.Box().Style(style.Width(28), style.Height(28), style.Radius(d.Radius(tokens.RadiusSM)), style.Background(d.P.SurfaceSunken), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
										icon := IconSearch
										if item.Kind == model.PaletteCommand {
											icon = IconPlay
										}
										ui.Icon(icon).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.TextSecondary))
									})
								}
								ui.Column().Style(style.Gap(1), style.Grow(1)).Children(func() {
									d.Text(tokens.Body, item.Label).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
									if item.Detail != "" {
										d.Text(tokens.Small, item.Detail).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
									}
								})
								if item.Shortcut != "" {
									KeyHint(d, item.Shortcut)
								}
							})
						}
						if len(p.Items) == 0 {
							ui.Row().Style(style.Padding(tokens.Space16)).Children(func() {
								d.Text(tokens.Small, "没有匹配的结果").Style(style.TextColor(d.P.TextSecondary))
							})
						}
					})
				})
			})
			ui.Box().Style(style.Height(1), style.Width(style.Fill), style.Background(d.HairlineColor()))
			ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8), style.Padding(tokens.Space6, 2)).Children(func() {
				d.Text(tokens.Overline, "↑↓ 选择 · Enter 打开 · Esc 关闭").Style(style.TextColor(d.P.TextTertiary))
				ui.Spacer()
				ui.Text(func() string {
					_ = s.OverlayVersion()
					return ItemCount(len(p.Items))
				}).Style(style.FontSize(11), style.FontWeight(600), style.TextColor(d.P.TextTertiary))
			})
		})
	})
}
