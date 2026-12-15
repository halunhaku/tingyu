package components

import (
	"fmt"
	"net/url"

	s "github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// AppMark uses the approved Sound Island brand glyph with a sculpted gradient badge.
func AppMark(d Design, size, iconSize float32) ui.Element {
	radius := d.Radius(tokens.RadiusSM)
	if size >= 40 {
		radius = d.Radius(tokens.RadiusMD)
	}
	return ui.Box().Style(
		s.Width(size),
		s.Height(size),
		s.Radius(radius),
		ui.GradientFill(ui.LinearGradient{
			From:  d.P.AccentHover,
			To:    d.P.AccentPressed,
			Angle: 145,
		}),
		s.Shadow(s.BoxShadow{X: 0, Y: 4, Blur: 12, Spread: -4, Color: d.P.Accent.Alpha(0.45)}),
		s.Align(s.Center),
		s.Justify(s.Center),
	).Children(func() {
		ui.Icon(IconBrand).Style(s.FontSize(iconSize), s.TextColor(d.P.OnAccent))
	})
}

// Header is a page title with an optional back button and trailing actions
// (§10-8): the title is 28/700, the metadata 13 on its own line, and every
// control to the right is 32 high with radius 8.
func Header(d Design, title, subtitle string, back func(), actions func()) {
	ui.Row().Style(s.Width(s.Fill), s.Align(s.Center), s.Gap(tokens.Space12), s.Height(tokens.PageHeaderHeight)).Children(func() {
		if back != nil {
			d.GhostIconButton(IconBack, tokens.ToolbarControl, tokens.IconNormal, d.P.TextSecondary, "返回").OnClick(back)
		}
		ui.Column().Style(s.Gap(3), s.Justify(s.Center)).Children(func() {
			d.Text(tokens.H1, title).Style(s.TextColor(d.P.TextPrimary), s.SingleLine(true))
			if subtitle != "" {
				d.Text(tokens.Small, subtitle).Style(s.TextColor(d.P.TextSecondary), s.SingleLine(true))
			}
		})
		ui.Spacer()
		if actions != nil {
			ui.Row().Style(s.Align(s.Center), s.Gap(tokens.Space8)).Children(actions)
		}
	})
}

// Empty is the empty state every list page uses (§4.4, §10-13): a 56 DIP icon
// tile, a 20/600 title, at most two lines of 13, and the page's main action.
func Empty(d Design, icon *ui.SVG, title, text string, actions func()) {
	ui.Column().Style(s.Grow(1), s.Justify(s.Center), s.Align(s.Center), s.Gap(tokens.Space12)).Children(func() {
		ui.Box().Style(
			s.Width(tokens.EmptyIcon),
			s.Height(tokens.EmptyIcon),
			s.Radius(d.Radius(tokens.RadiusLG)),
			s.Background(d.P.SurfaceRaised),
			s.BorderWidth(1),
			s.BorderColor(d.P.Border),
			d.CardShadow(),
			s.Align(s.Center),
			s.Justify(s.Center),
		).Children(func() {
			ui.Icon(icon).Style(s.FontSize(26), s.TextColor(d.P.TextTertiary))
		})
		d.Text(tokens.H2, title).Style(s.TextColor(d.P.TextPrimary))
		if text != "" {
			ui.Text(text).Style(s.FontSize(13), s.LineHeight(1.55), s.TextColor(d.P.TextSecondary), s.TextAlign(s.Center), s.MaxWidth(tokens.ErrorCard))
		}
		if actions != nil {
			ui.Row().Style(s.Gap(tokens.Space8), s.Padding(tokens.Space4, 0, 0, 0)).Children(actions)
		}
	})
}

// Notice shows a dismissible banner above the content. Kernel notices say what
// is missing instead of pretending the action worked.
func Notice(d Design, message string, dismiss func()) {
	if message == "" {
		return
	}
	bg := tokens.Blend(d.P.Canvas, d.P.AccentSoft)
	color := d.P.Accent
	border := d.P.Accent.Alpha(0.25)
	if len(message) >= len("需内核支持") && message[:len("需内核支持")] == "需内核支持" {
		bg = d.P.SurfaceSunken
		color = d.P.TextSecondary
		border = d.P.Border
	}
	e := ui.Row().Style(
		s.Align(s.Center),
		s.Gap(tokens.Space8),
		s.Padding(tokens.Space10, tokens.Space12),
		s.Radius(d.Radius(tokens.RadiusMD)),
		s.Background(bg),
		s.BorderWidth(1),
		s.BorderColor(border),
	)
	e.Children(func() {
		ui.Icon(IconInfo).Style(s.FontSize(tokens.IconCompact), s.TextColor(color))
		ui.Text(message).Style(s.FontSize(12), s.TextColor(color), s.Grow(1))
		if dismiss != nil {
			d.GhostIconButton(IconClose, 24, tokens.IconInline, d.P.TextSecondary, "关闭提示").OnClick(dismiss)
		}
	})
}

// Pager is the library's pagination footer: one count rule, and one page per
// explicit click (the accessibility path; the scroll gate also exists).
func Pager(d Design, list *model.TrackList, hint string) {
	ui.Dynamic(func() {
		_ = list.Version()
		total := list.Total()
		if total == 0 {
			return
		}
		loaded := list.Loaded()
		ui.Row().Style(s.Align(s.Center), s.Gap(tokens.Space10), s.Padding(tokens.Space8, 0, tokens.Space8, 0)).Children(func() {
			if list.Done() {
				d.Textf(tokens.Num, "已全部加载 · 共 %d 首", total).Style(s.TextColor(d.P.TextTertiary))
				if hint != "" {
					ui.Spacer()
					d.Text(tokens.Num, hint).Style(s.TextColor(d.P.TextTertiary))
				}
				return
			}
			d.Textf(tokens.Num, "已显示 %d / 共 %d 首", loaded, total).Style(s.TextColor(d.P.TextSecondary))
			if list.Loading() {
				ui.Spinner()
				d.Text(tokens.Small, "正在加载…").Style(s.TextColor(d.P.TextSecondary))
				return
			}
			d.Button("加载更多").OnClick(list.RequestMore)
		})
	})
}

// LoadMore is the footer of a list that is not a TrackList (albums, artists,
// playlists): the same one rule as Pager — the progress while more items come,
// the single "已全部加载 · 共 N 项" once they are all here — and one page per
// click. The scroll gates live with the lists themselves.
func LoadMore(d Design, loaded, total int, done, loading bool, more func()) {
	if total == 0 {
		return
	}
	ui.Row().Style(s.Align(s.Center), s.Gap(tokens.Space10), s.Padding(tokens.Space8, 0, tokens.Space8, 0)).Children(func() {
		if done || loaded >= total {
			d.Textf(tokens.Num, "已全部加载 · 共 %d 项", total).Style(s.TextColor(d.P.TextTertiary))
			return
		}
		d.Textf(tokens.Num, "已显示 %d / 共 %d 项", loaded, total).Style(s.TextColor(d.P.TextSecondary))
		if loading {
			ui.Spinner()
			d.Text(tokens.Small, "正在加载…").Style(s.TextColor(d.P.TextSecondary))
			return
		}
		if more != nil {
			d.Button("加载更多").OnClick(more)
		}
	})
}

// Skeleton is the loading state of a list (§4.4, §10-13): 8 DIP bars, radius 4,
// a 1400 ms shimmer, one per row, inside a block as tall as the rows they stand
// in for. The desktop's Reduce Motion leaves a static skeleton (§4.5).
func Skeleton(d Design, rows int, height float32) {
	c := ui.Current()
	if rows <= 0 {
		return
	}
	reduceMotion := ui.NewMemo(func() bool { return c.Preferences().ReduceMotion })
	// The widths step with the row's own rhythm, so the skeleton reads as a
	// table rather than as a stack of identical bars.
	widths := []float32{0.62, 0.44, 0.52, 0.36, 0.58, 0.40}
	ui.Dynamic(func() {
		still := reduceMotion.Get()
		ui.Column().Style(s.Grow(1), s.Gap(tokens.Space12)).Children(func() {
			for i := 0; i < rows; i++ {
				width := widths[i%len(widths)]
				row := ui.Row().Style(s.Width(s.Fill), s.Height(height), s.Align(s.Center))
				row.Children(func() {
					bar := ui.Box().Style(s.Height(8), s.Width(s.Percent(width*100)), s.Radius(d.Radius(tokens.RadiusXS)), s.Background(d.P.SkeletonBase))
					if !still {
						shimmer(d, bar, i)
					}
				})
			}
		})
	})
}

// shimmer paints the moving highlight over one skeleton bar.
func shimmer(d Design, bar ui.Element, _ int) {
	phaseAnim := ui.Loop(tokens.DurationShimmer, ui.Linear)
	ui.Effect(func() {
		_ = phaseAnim.Get()
		bar.Repaint()
	})
	bar.DrawOver(func(p *ui.Painter, r ui.Rect) {
		phase := phaseAnim.Peek()
		clamp01 := func(v float32) float32 {
			if v < 0 {
				return 0
			}
			if v > 1 {
				return 1
			}
			return v
		}
		clear := d.P.SkeletonBase.Alpha(0)
		lit := d.P.SkeletonHighlight.Alpha(0.9)
		from := clamp01(phase - 0.18)
		mid := clamp01(phase)
		to := clamp01(phase + 0.18)
		if from == mid {
			mid = float32(0)
		}
		if mid == to {
			to = 1
		}
		p.FillGradient(r, ui.LinearGradient{Angle: 90, Stops: []ui.GradientStop{
			{Color: clear, At: from},
			{Color: lit, At: mid},
			{Color: clear, At: to},
		}}, d.Radius(tokens.RadiusXS))
	})
}

// Stat is the statistics rhythm of §4.3: the 11/600 label over its tabular
// value. 来源's bottom row and the settings counts use the same pair, so the
// numbers read the same wherever they appear.
func Stat(d Design, label string, value any) {
	ui.Column().Style(s.Gap(tokens.Space4)).Children(func() {
		d.Text(tokens.Overline, label).Style(s.TextColor(d.P.TextTertiary))
		tokens.Tabular(d.Textf(tokens.H3, "%v", value)).Style(s.TextColor(d.P.TextSecondary))
	})
}

// SectionTitle is a settings group title.
func SectionTitle(d Design, title, subtitle string) {
	ui.Column().Style(s.Gap(4)).Children(func() {
		d.Text(tokens.H3, title).Style(s.TextColor(d.P.TextPrimary))
		if subtitle != "" {
			d.Text(tokens.Small, subtitle).Style(s.TextColor(d.P.TextSecondary))
		}
	})
}

// SettingRow is a labelled row with a control at the right.
func SettingRow(d Design, title, detail string, control func()) {
	ui.Row().Style(s.Align(s.Center), s.Gap(tokens.Space16), s.Padding(tokens.Space8, 0, tokens.Space8, 0)).Children(func() {
		ui.Column().Style(s.Gap(3), s.Grow(1)).Children(func() {
			d.Text(tokens.Body, title).Style(s.TextColor(d.P.TextPrimary))
			if detail != "" {
				d.Text(tokens.Small, detail).Style(s.TextColor(d.P.TextSecondary))
			}
		})
		if control != nil {
			ui.Row().Style(s.Gap(tokens.Space8)).Children(control)
		}
	})
}

// KeyHint prints a shortcut as a muted chip.
func KeyHint(d Design, keys string) {
	if keys == "" {
		return
	}
	ui.Row().Style(
		s.Padding(tokens.Space6, 2),
		s.Radius(d.Radius(tokens.RadiusXS)),
		s.Background(d.P.SurfaceSunken),
		s.BorderWidth(1),
		s.BorderColor(d.RimColor()),
	).Children(func() {
		d.Text(tokens.Overline, keys).Style(s.TextColor(d.P.TextTertiary))
	})
}

// StatRow is a read-only label/value line in settings.
func StatRow(d Design, label, value string) {
	ui.Row().Style(s.Align(s.Center), s.Gap(tokens.Space16), s.Padding(tokens.Space6, 0, tokens.Space6, 0)).Children(func() {
		d.Text(tokens.Small, label).Style(s.TextColor(d.P.TextSecondary), s.Width(160))
		d.Text(tokens.Body, value).Style(s.TextColor(d.P.TextPrimary), s.Grow(1))
	})
}

// PathRow is a path with a copy button.
func PathRow(d Design, state *model.State, label, path string) {
	c := ui.Current()
	ui.Row().Style(s.Align(s.Center), s.Gap(tokens.Space16), s.Padding(tokens.Space6, 0, tokens.Space6, 0)).Children(func() {
		d.Text(tokens.Small, label).Style(s.TextColor(d.P.TextSecondary), s.Width(160))
		d.Text(tokens.Small, path).Style(s.TextColor(d.P.TextPrimary), s.Grow(1), s.SingleLine(true))
		if path != "" {
			d.Button("复制").OnClick(func() {
				c.WriteClipboard(path)
			})
		}
	})
	_ = state
}

// Count is "N 首"/"N 张" as muted metadata.
func Count(d Design, n int, unit string) {
	tokens.Tabular(d.Textf(tokens.Small, "%d %s", n, unit)).Style(s.TextColor(d.P.TextSecondary))
}

// ErrorCard is the failure surface of §4.4/§10-13: 440 wide, the raised surface
// with a danger border, the reason, and up to two actions.
func ErrorCard(d Design, title, message string, actions func()) {
	ui.Column().Style(
		s.Width(tokens.ErrorCard),
		s.Padding(tokens.Space20),
		s.Gap(tokens.Space12),
		s.Radius(d.Radius(tokens.RadiusLG)),
		s.Background(d.P.SurfaceRaised),
		s.BorderWidth(1),
		s.BorderColor(d.P.Danger.Alpha(0.55)),
		d.CardShadow(),
	).Children(func() {
		ui.Row().Style(s.Align(s.Center), s.Gap(tokens.Space8)).Children(func() {
			ui.Icon(IconInfo).Style(s.FontSize(tokens.IconCompact), s.TextColor(d.P.Danger))
			d.Text(tokens.H3, title).Style(s.TextColor(d.P.Danger))
		})
		ui.Text(message).Style(s.FontSize(13), s.LineHeight(1.55), s.TextColor(d.P.TextSecondary))
		if actions != nil {
			ui.Row().Style(s.Gap(tokens.Space8)).Children(actions)
		}
	})
}

// ErrorState is a page-level failure (the library could not be opened): the
// error card, centred, with the two actions the page really has — show the
// directory in the file manager, or copy its path.
func ErrorState(d Design, title, message, path string) {
	c := ui.Current()
	ui.Column().Style(s.Grow(1), s.Justify(s.Center), s.Align(s.Center), s.Gap(tokens.Space16)).Children(func() {
		ErrorCard(d, title, message, func() {
			if dir := parentDir(path); dir != "" {
				d.Button("打开所在文件夹").OnClick(func() {
					c.OpenURL((&url.URL{Scheme: "file", Path: dir}).String())
				})
			}
			d.PrimaryButton("复制路径").OnClick(func() {
				c.WriteClipboard(path)
			})
		})
		if path != "" {
			d.Text(tokens.Num, path).Style(s.TextColor(d.P.TextTertiary), s.SingleLine(true), s.MaxWidth(tokens.ErrorCard))
		}
		ui.Text("曲库暂未更改。请检查数据文件是否存在，以及是否有访问权限。").Style(s.FontSize(11), s.TextColor(d.P.TextTertiary), s.TextAlign(s.Center), s.MaxWidth(tokens.ErrorCard))
	})
}

// parentDir is the directory of a database path, for "show in Finder".
func parentDir(path string) string {
	for i := len(path) - 1; i > 0; i-- {
		if path[i] == '/' {
			return path[:i]
		}
	}
	return ""
}

// ProgressBar is a filled meter drawn from the desktop tokens.
func ProgressBar(d Design, fraction float64) {
	if fraction < 0 {
		fraction = 0
	}
	if fraction > 1 {
		fraction = 1
	}
	ui.Box().Style(s.Height(4), s.Width(s.Fill), s.Radius(d.Radius(tokens.RadiusFull)), s.Background(d.P.SurfaceSunken)).Children(func() {
		ui.Box().Style(s.Width(s.Percent(float32(fraction*100))), s.Height(4), s.Radius(d.Radius(tokens.RadiusFull)), s.Background(d.P.Accent))
	})
}

// SourceRow is one source line in settings: name, kind and track count.
func SourceRow(d Design, sourceName, kind string, tracks int64) {
	ui.Row().Style(s.Align(s.Center), s.Gap(tokens.Space10), s.Padding(tokens.Space6, 0, tokens.Space6, 0)).Children(func() {
		ui.Box().Style(s.Width(30), s.Height(30), s.Radius(d.Radius(tokens.RadiusSM)), s.Background(d.P.SurfaceSunken), s.Align(s.Center), s.Justify(s.Center)).Children(func() {
			ui.Icon(IconFolder).Style(s.FontSize(tokens.IconCompact), s.TextColor(d.P.TextSecondary))
		})
		ui.Column().Style(s.Gap(2), s.Grow(1)).Children(func() {
			d.Text(tokens.Body, sourceName).Style(s.TextColor(d.P.TextPrimary), s.SingleLine(true))
			d.Textf(tokens.Small, "%s · %d 首", kind, tracks).Style(s.TextColor(d.P.TextSecondary))
		})
	})
}

// ItemCount formats the "N 项" footer of the palette.
func ItemCount(n int) string { return fmt.Sprintf("%d 项", n) }
