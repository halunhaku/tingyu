package components

import (
	"math"
	"time"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// CoverMatch is the shared identity of the transport's cover and the stage's
// large cover: a Hero approximation through MyGo's matched transitions.
type CoverMatch struct{ ID string }

// Cover draws a track's cover art with a subtle 1px hairline rim so dark covers
// never dissolve into dark surfaces and light covers stay crisp on paper.
func Cover(d Design, s *model.State, name string, size, radius float32) ui.Element {
	if s != nil {
		if bitmap := s.CoverBitmap(name); bitmap != nil {
			return ui.Image(bitmap).Fit(ui.Cover).Style(
				style.Width(size),
				style.Height(size),
				style.Radius(radius),
				style.BorderWidth(1),
				style.BorderColor(d.RimColor()),
			)
		}
	}
	box := ui.Box().Style(
		style.Width(size),
		style.Height(size),
		style.Radius(radius),
		ui.GradientFill(ui.LinearGradient{
			From:  d.P.SurfaceRaised,
			To:    d.P.CoverPlaceholder,
			Angle: 145,
		}),
		style.BorderWidth(1),
		style.BorderColor(d.RimColor()),
		style.Align(style.Center),
		style.Justify(style.Center),
	)
	box.Children(func() {
		ui.Icon(IconMusic).Style(style.FontSize(size*0.34), style.TextColor(d.P.TextTertiary.Alpha(0.75)))
	})
	return box
}

// CoverFill draws a cover that takes its parent's width and keeps a square
// aspect, for the album grid's cards.
func CoverFill(d Design, s *model.State, name string, radius float32) ui.Element {
	if s != nil {
		if bitmap := s.CoverBitmap(name); bitmap != nil {
			return ui.Image(bitmap).Fit(ui.Cover).Style(
				style.Width(style.Fill),
				style.Height(style.Auto),
				style.AspectRatio(1),
				style.Radius(radius),
				style.BorderWidth(1),
				style.BorderColor(d.RimColor()),
			)
		}
	}
	box := ui.Box().Style(
		style.Width(style.Fill),
		style.AspectRatio(1),
		style.Radius(radius),
		ui.GradientFill(ui.LinearGradient{
			From:  d.P.SurfaceRaised,
			To:    d.P.CoverPlaceholder,
			Angle: 145,
		}),
		style.BorderWidth(1),
		style.BorderColor(d.RimColor()),
		style.Align(style.Center),
		style.Justify(style.Center),
	)
	box.Children(func() {
		ui.Icon(IconMusic).Style(style.FontSize(34), style.TextColor(d.P.TextTertiary.Alpha(0.75)))
	})
	return box
}

// CoverFor is Cover for a track.
func CoverFor(d Design, s *model.State, name string, size float32) ui.Element {
	return Cover(d, s, name, size, d.Radius(tokens.RadiusSM))
}

// NowPlayingBars is the small accent equalizer drawn beside the current row.
// When playing (and motion is not reduced), its three bars breathe smoothly.
func NowPlayingBars(d Design, playing bool) {
	c := ui.Current()
	reduceMotion := ui.NewMemo(func() bool { return c.Preferences().ReduceMotion })
	ui.Dynamic(func() {
		still := !playing || reduceMotion.Get()
		if still {
			color := d.P.Accent
			heights := []float32{6, 12, 9}
			if !playing {
				heights = []float32{4, 4, 4}
				color = d.P.TextDisabled
			}
			ui.Row().Style(style.Align(style.End), style.Gap(2), style.Height(tokens.IconCompact)).Children(func() {
				for _, h := range heights {
					ui.Box().Style(style.Width(2), style.Height(h), style.Radius(1), style.Background(color))
				}
			})
			return
		}
		phase := ui.Loop(1100*time.Millisecond, ui.Linear)
		eq := ui.Box().Style(style.Width(10), style.Height(tokens.IconCompact))
		ui.Effect(func() {
			_ = phase.Get()
			eq.Repaint()
		})
		eq.Draw(func(p *ui.Painter, r ui.Rect) {
			t := float64(phase.Peek()) * 2 * math.Pi
			offsets := [3]float64{0, 2.1, 4.2}
			for i, off := range offsets {
				v := 0.5 + 0.5*math.Sin(t+off)
				h := float32(4 + v*10)
				p.Fill(ui.Rect{
					X: r.X + float32(i)*4,
					Y: r.Y + r.H - h,
					W: 2,
					H: h,
				}, d.P.Accent, 1)
			}
		})
	})
}
