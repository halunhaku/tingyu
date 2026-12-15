package pages

import (
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// Page is the common frame of every page: page padding, header and notice.
func Page(d components.Design, s *model.State, title, subtitle string, back func(), actions func(), body func()) {
	PageDynamic(d, s, func() string { return title }, func() string { return subtitle }, back, actions, body)
}

// PageDynamic is Page with reactive title and subtitle functions.
func PageDynamic(d components.Design, s *model.State, title, subtitle func() string, back func(), actions func(), body func()) {
	c := ui.Current()
	sizeReader := c.Size()
	ui.Column().Style(
		style.Width(func() float32 { return sizeReader.Get().Width - d.SidebarWidth() }),
		style.Grow(1),
		style.MinHeight(0),
		style.Overflow(style.Clip),
		style.Padding(tokens.Space16, d.PagePadding()),
		style.Gap(tokens.Space10),
	).Children(func() {
		ui.Row().Style(style.Width(style.Fill), style.Align(style.Center), style.Gap(tokens.Space12), style.Height(tokens.PageHeaderHeight)).Children(func() {
			if back != nil {
				d.GhostIconButton(components.IconBack, tokens.ToolbarControl, tokens.IconNormal, d.P.TextSecondary, "返回").OnClick(back)
			}
			ui.Column().Style(style.Gap(3), style.Justify(style.Center)).Children(func() {
				ui.Text(title).Style(style.FontSize(28), style.FontWeight(700), style.LineHeight(1.18), style.LetterSpacing(-0.4), style.TextColor(d.P.TextPrimary), style.SingleLine(true))
				ui.Show(func() bool { return subtitle() != "" }, func() {
					ui.Text(subtitle).Style(style.FontSize(13), style.FontWeight(400), style.LineHeight(1.55), style.TextColor(d.P.TextSecondary), style.SingleLine(true))
				})
			})
			ui.Spacer()
			if actions != nil {
				ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(actions)
			}
		})
		ui.Dynamic(func() {
			_ = s.DataVersion()
			components.Notice(d, s.Notice(), s.DismissNotice)
			if s.Error() != "" {
				ui.Row().Style(style.Width(style.Fill), style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
					ui.Icon(components.IconInfo).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.Danger))
					d.Text(tokens.Small, s.Error()).Style(style.TextColor(d.P.Danger), style.Wrap(true), style.Grow(1), style.MinWidth(0))
					if src, ok := s.FirstErrorSource(); ok {
						d.Button("重新登录").OnClick(func() {
							startSourceRelogin(s, src)
						})
					}
				})
			}
		})
		body()
	})
}

// ScanPanel shows the running scan or its last outcome.
func ScanPanel(d components.Design, scan model.ScanState) {
	if !scan.Running && scan.Status == "" && scan.Error == "" {
		return
	}
	ui.Column().Style(style.Gap(tokens.Space6), style.Padding(tokens.Space12, tokens.Space10), style.Radius(d.Radius(tokens.RadiusMD)), style.Background(d.P.SurfaceRaised), style.BorderWidth(1), style.BorderColor(d.P.Border)).Children(func() {
		if scan.Running {
			ui.Row().Style(style.Gap(tokens.Space8), style.Align(style.Center)).Children(func() {
				ui.Spinner()
				if scan.SourceName != "" {
					d.Textf(tokens.Small, "正在同步「%s」· 已发现 %d 首", scan.SourceName, scan.Done).
						Style(style.TextColor(d.P.TextPrimary))
				} else if scan.Total > 0 {
					d.Textf(tokens.Small, "正在扫描 %d/%d", scan.Done, scan.Total).Style(style.TextColor(d.P.TextPrimary))
				} else {
					d.Text(tokens.Small, "正在扫描…").Style(style.TextColor(d.P.TextPrimary))
				}
				d.Text(tokens.Small, scan.Path).Style(style.TextColor(d.P.TextTertiary), style.SingleLine(true), style.Grow(1))
			})
			if scan.Total > 0 {
				components.ProgressBar(d, float64(scan.Done)/float64(scan.Total))
			}
			return
		}
		text, color := scan.Status, d.P.TextSecondary
		if scan.Error != "" {
			text, color = scan.Error, d.P.Danger
		}
		if text != "" {
			d.Text(tokens.Small, text).Style(style.TextColor(color), style.Wrap(true))
		}
	})
}

// SortMenu is the library's sort control: five fields and both directions.
func SortMenu(d components.Design, list *model.TrackList) {
	ui.Dynamic(func() {
		_ = list.Version()
		label := "排序：" + list.Sort().String()
		if !list.Asc() {
			label += " ↓"
		}
		ui.MenuButton(label, func(m *ui.Menu) {
			for field := model.SortTitle; field <= model.SortAdded; field++ {
				field := field
				m.Item(field.String()).Checked(list.Sort() == field).OnClick(func() {
					list.SetSort(field, list.Asc())
				})
			}
			m.Separator()
			m.Item("升序").Checked(list.Asc()).OnClick(func() {
				list.SetSort(list.Sort(), true)
			})
			m.Item("降序").Checked(!list.Asc()).OnClick(func() {
				list.SetSort(list.Sort(), false)
			})
		}).Style(style.Radius(d.Radius(tokens.RadiusSM)), style.FontSize(13))
	})
}

// SourceMenu filters a list by source.
func SourceMenu(d components.Design, s *model.State, list *model.TrackList) {
	ui.Dynamic(func() {
		_ = s.DataVersion()
		_ = list.Version()
		label := "全部来源"
		for _, source := range s.Sources() {
			if source.ID == s.SourceFilter() {
				label = source.Name
			}
		}
		ui.MenuButton(label, func(m *ui.Menu) {
			m.Item("全部来源").Checked(s.SourceFilter() == "").OnClick(func() {
				list.SetSource("")
			})
			for _, source := range s.Sources() {
				source := source
				m.Item(source.Name).Checked(s.SourceFilter() == source.ID).OnClick(func() {
					list.SetSource(source.ID)
				})
			}
		}).Style(style.Radius(d.Radius(tokens.RadiusSM)), style.FontSize(13))
	})
}

// PlayAll starts a list from its first row.
func PlayAll(s *model.State, tracks []library.Track) {
	if len(tracks) == 0 {
		return
	}
	if actions := s.Actions(); actions != nil {
		_ = actions.PlayTracks(tracks, 0)
		s.SetQueue(tracks, 0)
	}
}

// PlayFrom starts a list at a row, with the queue rotated so that row is first.
func PlayFrom(s *model.State, tracks []library.Track, row int) {
	if len(tracks) == 0 {
		return
	}
	if row < 0 || row >= len(tracks) {
		row = 0
	}
	rotated := append(append([]library.Track{}, tracks[row:]...), tracks[:row]...)
	if actions := s.Actions(); actions != nil {
		_ = actions.PlayTracks(tracks, row)
		s.SetQueue(rotated, 0)
	}
}

// AddDirectoryButton is the shared "添加目录…" action.
func AddDirectoryButton(d components.Design, s *model.State) ui.Element {
	return d.Button("添加目录…").OnClick(func() {
		if actions := s.Actions(); actions != nil {
			actions.ChooseDirectory()
		}
	})
}
