package pages

import (
	"time"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

type stageView struct {
	seek    float64
	pressed bool
	scrub   model.Scrubber
}

// stageMetrics adapts the stage layout from standard desktop windows up to
// wide/fullscreen displays (1080p/1440p/4K) while preserving the 1200x800
// reference proportions.
type stageMetrics struct {
	contentWidth   float32
	topBarWidth    float32
	sidePad        float32
	gap            float32
	leftWidth      float32
	coverSize      float32
	lyricActivePx  float32
	lyricNormalPx  float32
	lyricBarHeight float32
	lyricRowHeight float32
	lyricLines     int
	lyricBefore    int
	upNextRows     int
}

func computeStageMetrics(sz ui.Size) stageMetrics {
	w, h := sz.Width, sz.Height
	if w <= 0 {
		w = 1200
	}
	if h <= 0 {
		h = 800
	}

	sidePad := tokens.StagePadding
	if w < 1000 {
		sidePad = tokens.Space32
	}
	avail := w - sidePad*2
	if avail < 640 {
		avail = max(320, w-tokens.Space32*2)
	}

	m := stageMetrics{
		contentWidth:   avail,
		topBarWidth:    avail,
		sidePad:        sidePad,
		gap:            tokens.StageContentGap,
		leftWidth:      tokens.StageCoverMax,
		lyricActivePx:  22,
		lyricNormalPx:  15,
		lyricBarHeight: 26,
		lyricRowHeight: 34,
		lyricLines:     8,
		lyricBefore:    3,
		upNextRows:     3,
	}

	// Wide / fullscreen desktop displays (e.g. 1920x1080, 2560x1440, 4K):
	// cap and center the stage so cover, lyrics, and up-next stay balanced
	// instead of stretching 1800px+ across the screen.
	if w >= 1560 {
		const maxContent float32 = 1380
		const maxTopBar float32 = 1520
		if m.contentWidth > maxContent {
			m.contentWidth = maxContent
		}
		if m.topBarWidth > maxTopBar {
			m.topBarWidth = maxTopBar
		}
		if w >= 2100 && h >= 1150 {
			m.leftWidth = 480
			m.gap = 96
			m.lyricActivePx = 28
			m.lyricNormalPx = 18
			m.lyricBarHeight = 32
			m.lyricRowHeight = 44
			m.lyricLines = 11
			m.lyricBefore = 4
			m.upNextRows = 4
		} else {
			m.leftWidth = 440
			m.gap = 88
			m.lyricActivePx = 26
			m.lyricNormalPx = 17
			m.lyricBarHeight = 30
			m.lyricRowHeight = 40
			m.lyricLines = 10
			m.lyricBefore = 4
			m.upNextRows = 3
		}
	}

	// Keep the left column proportionate on narrower windows too.
	maxLeft := m.contentWidth * 0.44
	if maxLeft > 180 && m.leftWidth > maxLeft {
		m.leftWidth = maxLeft
	}
	cover := min(m.leftWidth, h-360)
	if cover < 180 {
		cover = 180
	}
	m.coverSize = cover
	return m
}

func stageState(s *model.State) *stageView {
	if v, ok := s.Transient("stage").(*stageView); ok {
		return v
	}
	v := &stageView{}
	s.SetTransient("stage", v)
	return v
}

// Stage is the full-window now-playing page of §4.3 / §10-9 / §10-10.
func Stage(d components.Design, s *model.State) {
	c := ui.Current()
	sizeReader := c.Size()
	v := stageState(s)

	trackKey := ui.NewMemo(func() string {
		_ = s.PlayerVersion()
		_ = s.SettingsSignal().Get()
		tr := s.Player().Track
		if tr == nil {
			return ""
		}
		fav := "0"
		if tr.IsFavorite {
			fav = "1"
		}
		return tr.ID + "|" + tr.Title + "|" + tr.Artist + "|" + tr.CoverArtPath + "|" + fav
	})

	ui.Dynamic(func() {
		_ = trackKey.Get()
		update := s.Player()
		track := update.Track

		coverName := ""
		if track != nil {
			coverName = track.CoverArtPath
		}
		rawFrom, rawTo := s.StageColors(coverName, d.P.Dark)
		from := rawFrom.MixOklab(d.P.Canvas, tokens.StageAtmosphere)
		to := rawTo.MixOklab(d.P.Canvas, tokens.StageAtmosphere)
		tinted := s.Settings().CoverTint && coverName != ""

		root := ui.Column().Style(
			style.Width(style.Fill),
			style.Height(style.Fill),
			ui.GradientFill(ui.LinearGradient{From: from, To: to, Angle: 160}),
		)
		root.Draw(func(p *ui.Painter, r ui.Rect) {
			if !tinted {
				return
			}
			if thumb := s.CoverThumb(coverName); thumb != nil {
				sz := sizeReader.Peek()
				p.Image(thumb, ui.Rect{X: 0, Y: 0, W: sz.Width, H: sz.Height}, ui.Cover)
				p.Fill(r, d.P.Canvas.Alpha(tokens.StageAmbientWash), 0)
			}
			// Dual radial ambient halos for luminous depth without muddying contrast.
			haloA, haloB := float32(0.18), float32(0.12)
			if d.P.Dark {
				haloA, haloB = 0.28, 0.20
			}
			p.FillRadialGradient(r, ui.RadialGradient{
				Center: ui.Point{X: 0.26, Y: 0.44},
				Radius: 0.62,
				Stops: []ui.GradientStop{
					{At: 0, Color: rawFrom.Alpha(haloA)},
					{At: 0.65, Color: rawFrom.Alpha(haloA * 0.25)},
					{At: 1, Color: style.Transparent},
				},
			}, 0)
			p.FillRadialGradient(r, ui.RadialGradient{
				Center: ui.Point{X: 0.80, Y: 0.26},
				Radius: 0.58,
				Stops: []ui.GradientStop{
					{At: 0, Color: rawTo.Alpha(haloB)},
					{At: 1, Color: style.Transparent},
				},
			}, 0)
		})
		layoutMemo := ui.NewMemo(func() stageMetrics {
			return computeStageMetrics(sizeReader.Get())
		})
		root.Children(func() {
			ui.Dynamic(func() {
				m := layoutMemo.Get()
				stageTopBar(d, s, track, m)
				if track == nil {
					components.Empty(d, components.IconMusic, "未在播放", "从曲库中选一首歌开始播放。", func() {
						d.PrimaryButton("去曲库").OnClick(func() { s.OpenPage(model.PageLibrary) })
					})
					return
				}
				ui.Row().Style(
					style.Width(style.Fill),
					style.Grow(1),
					style.Padding(tokens.Space24, m.sidePad, tokens.Space40, m.sidePad),
					style.Align(style.Center),
					style.Justify(style.Center),
				).Children(func() {
					ui.Row().Style(
						style.Width(m.contentWidth),
						style.Height(style.Fill),
						style.Gap(m.gap),
						style.Align(style.Center),
					).Children(func() {
						stageLeftColumn(d, s, v, track, m, rawFrom, tinted)
						stageRightColumn(d, s, m)
					})
				})
			})
		})
	})
}

func stageTopBar(d components.Design, s *model.State, track *library.Track, m stageMetrics) {
	ui.Row().Style(style.Width(style.Fill), style.Height(tokens.StageTopBar), style.Padding(0, m.sidePad), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
		ui.Row().Style(style.Width(m.topBarWidth), style.Height(tokens.StageTopBar), style.Gap(tokens.Space8), style.Align(style.Center)).Children(func() {
			back := d.GlassIconButton(components.IconBack, 34, tokens.IconCompact, d.P.TextSecondary, "返回")
			back.Tooltip("关闭（Esc）")
			back.OnClick(s.CloseStage)
			ui.Box().Style(style.Width(tokens.Space6))
			d.Text(tokens.Overline, "正在播放").Style(style.TextColor(d.P.TextTertiary))
			ui.Spacer()
			if track == nil {
				return
			}
			label := "收藏"
			icon := components.IconHeart
			color := d.P.TextSecondary
			if track.IsFavorite {
				label = "取消收藏"
				icon = components.IconHeartOn
				color = d.P.Accent
			}
			fav := d.GlassIconButton(icon, 34, tokens.IconCompact, color, label)
			fav.OnClick(func() {
				s.ToggleFavorite(*track)
			})
			match := d.GlassIconButton(components.IconSearch, 34, tokens.IconCompact, d.P.TextSecondary, "匹配歌曲与歌词")
			match.Tooltip("匹配歌曲与歌词…")
			match.OnClick(func() {
				s.OpenMatch(*track)
			})
			closeStage := d.GlassIconButton(components.IconClose, 34, tokens.IconCompact, d.P.TextSecondary, "关闭舞台")
			closeStage.Tooltip("关闭（Esc）")
			closeStage.OnClick(s.CloseStage)
		})
	})
}

func stageIconButton(d components.Design, icon *ui.SVG, color style.Color, size float32, label string) ui.Element {
	return d.GhostIconButton(icon, size, size*0.52, color, label)
}

func stageLeftColumn(d components.Design, s *model.State, v *stageView, track *library.Track, m stageMetrics, glow style.Color, tinted bool) {
	ui.Column().Style(style.Width(m.leftWidth), style.Gap(0), style.Align(style.Start)).Children(func() {
		shadows := []style.BoxShadow{
			{X: 0, Y: 30, Blur: 64, Spread: -18, Color: style.RGBA(0, 0, 0, 0.45)},
			{X: 0, Y: 8, Blur: 20, Spread: -6, Color: style.RGBA(0, 0, 0, 0.25)},
		}
		if tinted {
			glowAlpha := float32(0.24)
			if d.P.Dark {
				glowAlpha = 0.34
			}
			shadows = append(shadows, style.BoxShadow{X: 0, Y: 20, Blur: 52, Spread: -14, Color: glow.Alpha(glowAlpha)})
		}
		components.Cover(d, s, track.CoverArtPath, m.coverSize, d.Radius(tokens.RadiusLG)).Style(
			style.Shadow(shadows[0], shadows[1:]...),
			ui.Animate(&ui.Transition{
				Match:     components.CoverMatch{ID: track.ID},
				Position:  true,
				Size:      true,
				Animation: ui.Animation{Duration: tokens.DurationStage, Ease: ui.EaseOut},
			}),
		)
		ui.Box().Style(style.Height(tokens.Space24))
		d.Text(tokens.Display, track.Title).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true), style.TextAlign(style.Start))
		ui.Box().Style(style.Height(tokens.Space6))
		artistLine := track.Artist
		if track.Album != "" {
			artistLine = track.Artist + " · " + track.Album
		}
		d.Text(tokens.Body, artistLine).Style(
			style.TextColor(d.P.TextSecondary),
			style.SingleLine(true),
			style.Cursor(style.CursorPointer),
			style.Hover(style.TextColor(d.P.TextPrimary)),
		).OnClick(func() {
			if found := s.ArtistByName(track.Artist); found != nil {
				s.OpenArtist(*found)
			}
		})
		ui.Dynamic(func() {
			_ = s.PlayerVersion()
			if fail := s.Player().Failure; fail != nil {
				ui.Box().Style(style.Height(tokens.Space8))
				d.Text(tokens.Small, "播放失败："+fail.Message).Style(style.TextColor(d.P.Danger), style.Wrap(true))
				d.Button("重试此曲").OnClick(func() {
					PlayAll(s, []library.Track{*track})
				})
			}
		})
		ui.Box().Style(style.Height(tokens.Space24))
		stageProgress(d, s, v, track, m.leftWidth)
		ui.Box().Style(style.Height(tokens.Space20))
		stageControls(d, s, m.leftWidth)
	})
}

func stageProgress(d components.Design, s *model.State, v *stageView, track *library.Track, width float32) {
	seekFrac := ui.NewSignal(0.0)
	currentEnd := func() float64 {
		duration := s.Player().Snapshot.Duration
		if duration <= 0 {
			duration = track.Duration
		}
		end := duration.Seconds()
		if end <= 0 {
			return 1
		}
		return end
	}

	var slider ui.Element
	ui.Watch(s.PlayerVersion, func(_, _ uint64) {
		if !v.pressed {
			end := currentEnd()
			pos := s.Player().Snapshot.Position.Seconds()
			v.seek = pos
			frac := pos / end
			if frac < 0 {
				frac = 0
			}
			if frac > 1 {
				frac = 1
			}
			seekFrac.Set(frac)
		}
	})

	slider = ui.SliderBase(seekFrac, 0.0, 1.0).Style(style.Width(width), style.Height(24), style.Padding(0, 6, 0, 6)).Label("播放进度")
	ui.Effect(func() {
		_ = seekFrac.Get()
		slider.Repaint()
	})
	slider.Draw(func(p *ui.Painter, r ui.Rect) {
		frac := float32(seekFrac.Peek())
		if frac < 0 || frac > 1 {
			frac = 0
		}
		center := r.Y + r.H/2
		railColor := d.P.Border
		if d.P.Dark {
			railColor = style.RGBA(255, 255, 255, 0.14)
		}
		p.Fill(ui.Rect{X: r.X, Y: center - 2, W: r.W, H: 4}, railColor, 2)
		p.Fill(ui.Rect{X: r.X, Y: center - 2, W: r.W * frac, H: 4}, d.P.Accent, 2)
		p.Fill(ui.Rect{X: r.X + r.W*frac - 6, Y: center - 6, W: 12, H: 12}, d.P.Accent, 6)
	})
	slider.OnPress(func(down bool) {
		end := currentEnd()
		v.seek = seekFrac.Peek() * end
		if down {
			v.pressed = true
			_, _ = v.scrub.Seek(v.seek, end, true, false)
			return
		}
		v.pressed = false
		if target, ok := v.scrub.Seek(v.seek, end, false, false); ok {
			if a := s.Actions(); a != nil {
				_ = a.Seek(target)
			}
		}
	})
	slider.OnChange(func() {
		end := currentEnd()
		v.seek = seekFrac.Peek() * end
		if target, ok := v.scrub.Seek(v.seek, end, v.pressed, true); ok {
			if a := s.Actions(); a != nil {
				_ = a.Seek(target)
			}
		}
	})

	ui.Row().Style(style.Width(width)).Children(func() {
		tokens.Tabular(ui.Text(func() string {
			_ = s.PlayerVersion()
			if v.pressed {
				return model.FormatDuration(time.Duration(seekFrac.Get() * currentEnd() * float64(time.Second)))
			}
			return model.FormatDuration(s.Player().Snapshot.Position)
		})).Style(style.FontSize(12), style.FontWeight(500), style.LineHeight(1.30), style.LetterSpacing(0.2), style.TextColor(d.P.TextTertiary))
		ui.Spacer()
		tokens.Tabular(ui.Text(func() string {
			_ = s.PlayerVersion()
			duration := s.Player().Snapshot.Duration
			if duration <= 0 {
				duration = track.Duration
			}
			return model.FormatDuration(duration)
		})).Style(style.FontSize(12), style.FontWeight(500), style.LineHeight(1.30), style.LetterSpacing(0.2), style.TextColor(d.P.TextTertiary))
	})
}

func stageControls(d components.Design, s *model.State, width float32) {
	ui.Row().Style(style.Width(width), style.Gap(tokens.Space20), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
		shuffleLabel := func() string {
			_ = s.PlayerVersion()
			return "随机播放：" + model.ShuffleLabel(s.Shuffle())
		}
		hoverBg := d.P.Hover
		if d.P.Dark {
			hoverBg = style.RGBA(255, 255, 255, 0.10)
		}
		shuffle := ui.Button("").Style(
			style.Width(34),
			style.Height(34),
			style.Padding(0),
			style.Radius(17),
			style.BorderWidth(0),
			style.BorderColor(style.Transparent),
			style.Align(style.Center),
			style.Justify(style.Center),
			style.Cursor(style.CursorPointer),
			style.Pressed(style.Scale(0.92)),
			style.Dynamic(func() style.Attr {
				_ = s.PlayerVersion()
				if s.Shuffle() {
					return style.Background(d.P.AccentSoft)
				}
				return style.Of(style.Background(style.Transparent), style.Hover(style.Background(hoverBg)))
			}),
		).Label(shuffleLabel).Tooltip(shuffleLabel)
		shuffle.Children(func() {
			ui.Icon(components.IconShuffle).Style(style.FontSize(16), style.TextColor(func() style.Color {
				_ = s.PlayerVersion()
				if s.Shuffle() {
					return d.P.Accent
				}
				return d.P.TextTertiary
			}))
		})
		shuffle.OnClick(s.ToggleShuffle)

		prev := stageIconButton(d, components.IconPrev, d.P.TextPrimary, 38, "上一首")
		prev.OnClick(func() {
			if a := s.Actions(); a != nil {
				_ = a.Previous()
			}
		})

		playingMemo := ui.NewMemo(func() bool {
			_ = s.PlayerVersion()
			return s.Player().Snapshot.Playing
		})
		playLabel := func() string {
			if playingMemo.Get() {
				return "暂停"
			}
			return "播放"
		}
		play := ui.Button("").Style(
			style.Width(54),
			style.Height(54),
			style.Padding(0),
			style.Radius(27),
			style.BorderWidth(0),
			style.BorderColor(style.Transparent),
			ui.GradientFill(ui.LinearGradient{
				From:  d.P.AccentHover,
				To:    d.P.AccentPressed,
				Angle: 145,
			}),
			style.Shadow(style.BoxShadow{X: 0, Y: 8, Blur: 22, Spread: -4, Color: d.P.Accent.Alpha(0.55)}),
			style.Align(style.Center),
			style.Justify(style.Center),
			style.Cursor(style.CursorPointer),
			style.Pressed(style.Scale(0.93)),
		).Label(playLabel).Tooltip(playLabel)
		play.Children(func() {
			ui.Icon(func() *ui.SVG {
				if playingMemo.Get() {
					return components.IconPause
				}
				return components.IconPlay
			}).Style(style.FontSize(22), style.TextColor(d.P.OnAccent))
		})
		play.OnClick(func() {
			if a := s.Actions(); a != nil {
				_ = a.TogglePlayPause()
			}
		})

		next := stageIconButton(d, components.IconNext, d.P.TextPrimary, 38, "下一首")
		next.OnClick(func() {
			if a := s.Actions(); a != nil {
				_ = a.Next()
			}
		})

		repeatLabel := func() string {
			_ = s.PlayerVersion()
			return "循环：" + model.RepeatLabel(s.Repeat())
		}
		repeatTip := func() string {
			_ = s.PlayerVersion()
			return "当前：" + model.RepeatLabel(s.Repeat())
		}
		repeat := ui.Button("").Style(
			style.Width(34),
			style.Height(34),
			style.Padding(0),
			style.Radius(17),
			style.BorderWidth(0),
			style.BorderColor(style.Transparent),
			style.Align(style.Center),
			style.Justify(style.Center),
			style.Cursor(style.CursorPointer),
			style.Pressed(style.Scale(0.92)),
			style.Dynamic(func() style.Attr {
				_ = s.PlayerVersion()
				if s.Repeat() != 0 {
					return style.Background(d.P.AccentSoft)
				}
				return style.Of(style.Background(style.Transparent), style.Hover(style.Background(hoverBg)))
			}),
		).Label(repeatLabel).Tooltip(repeatTip)
		repeat.Children(func() {
			ui.Icon(components.IconRepeat).Style(style.FontSize(16), style.TextColor(func() style.Color {
				_ = s.PlayerVersion()
				if s.Repeat() != 0 {
					return d.P.Accent
				}
				return d.P.TextTertiary
			}))
		})
		repeat.OnClick(func() {
			if a := s.Actions(); a != nil {
				s.SetRepeat(a.CycleRepeat())
			}
		})
	})
}

func stageRightColumn(d components.Design, s *model.State, m stageMetrics) {
	ui.Column().Style(style.Grow(1), style.Height(style.Fill), style.Justify(style.Center), style.Gap(0)).Children(func() {
		ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
			d.Text(tokens.Overline, "歌词").Style(style.TextColor(d.P.TextTertiary))
			ui.Spacer()
			d.Text(tokens.NumSm, "LRC · 行级").Style(style.TextColor(d.P.TextTertiary))
		})
		ui.Box().Style(style.Height(tokens.Space20))
		stageLyricWindow(d, s, m)
		ui.Box().Style(style.Height(tokens.Space24))
		stageUpNext(d, s, m)
	})
}

func stageLyricWindow(d components.Design, s *model.State, m stageMetrics) {
	ui.Dynamic(func() {
		_ = s.PlayerVersion()
		_, lyrics, ok := s.CurrentLyrics()
		if !ok || (len(lyrics.Lines) == 0 && lyrics.Plain == "") {
			d.Textf(tokens.Small, "这首歌没有歌词；可按 %s 打开歌词页。", model.ShortcutLabel("⌘L")).
				Style(style.TextColor(d.P.TextTertiary), style.Wrap(true))
			return
		}
		if len(lyrics.Lines) == 0 {
			ui.Text(lyrics.Plain).Style(style.FontSize(m.lyricNormalPx), style.LineHeight(1.9), style.TextColor(d.P.TextSecondary))
			return
		}
		position := s.Player().Snapshot.Position
		current := -1
		if lyrics.Synced {
			current = lyrics.Current(position)
		}
		first := 0
		if current > 0 {
			first = max(0, current-m.lyricBefore)
		}
		last := min(len(lyrics.Lines), first+m.lyricLines)
		for i := first; i < last; i++ {
			line := lyrics.Lines[i]
			if i == current {
				row := ui.Row().Style(style.Width(style.Fill), style.Gap(tokens.Space12), style.Align(style.Center), style.Padding(tokens.Space8, 0, tokens.Space8, 0))
				row.Children(func() {
					ui.Box().Style(
						style.Width(3),
						style.Height(m.lyricBarHeight),
						style.Radius(1.5),
						style.Background(d.P.Accent),
						style.Shadow(style.BoxShadow{X: 0, Y: 0, Blur: 10, Spread: 0, Color: d.P.Accent.Alpha(0.55)}),
					)
					if s.LyricsMode() == model.LyricsWords && model.WordsAvailable(line) {
						stageWordLine(d, line, position, m.lyricActivePx)
						return
					}
					d.Text(tokens.LyricActive, line.Text).Style(
						style.FontSize(m.lyricActivePx),
						style.FontWeight(700),
						style.LineHeight(1.42),
						style.LetterSpacing(-0.3),
						style.TextColor(d.P.TextPrimary),
						style.SingleLine(true),
					)
				})
				ui.Box().Style(style.Height(tokens.Space6))
				continue
			}
			dist := i - current
			if dist < 0 {
				dist = -dist
			}
			alpha := float32(0.82)
			if current >= 0 {
				switch {
				case i < current && dist == 1:
					alpha = 0.72
				case i < current && dist == 2:
					alpha = 0.54
				case i < current:
					alpha = 0.38
				case dist == 1:
					alpha = 0.92
				case dist == 2:
					alpha = 0.74
				case dist == 3:
					alpha = 0.56
				default:
					alpha = 0.40
				}
			}
			row := ui.Row().Style(
				style.Width(style.Fill),
				style.Padding(0, tokens.Space12, 0, tokens.Space16),
				style.Align(style.Center),
				style.Height(m.lyricRowHeight),
				style.Radius(d.Radius(tokens.RadiusSM)),
				style.Cursor(style.CursorPointer),
				style.Hover(style.Background(d.P.Hover)),
			)
			row.Children(func() {
				d.Text(tokens.Lyric, line.Text).Style(
					style.FontSize(m.lyricNormalPx),
					style.TextColor(d.P.TextSecondary.Alpha(alpha)),
					style.SingleLine(true),
				)
			})
			if lyrics.Synced {
				row.Focusable()
				row.OnClick(func() {
					if a := s.Actions(); a != nil {
						_ = a.Seek(line.Time)
					}
				})
			}
		}
	})
}

func stageWordLine(d components.Design, line model.LyricLine, pos time.Duration, fontSize float32) {
	spans := make([]ui.Span, 0, len(line.Words))
	for _, word := range line.Words {
		progress := model.WordProgress(word, pos)
		spans = append(spans, ui.Span{
			Text: word.Text,
			Style: style.Of(style.FontSize(fontSize),
				style.FontWeight(700),
				style.TextColor(tokens.Mix(d.P.TextSecondary, d.P.Accent, progress))),
		})
	}
	ui.Spans(spans).Style(style.LineHeight(1.48), style.Wrap(true), style.Grow(1))
}

func stageUpNext(d components.Design, s *model.State, m stageMetrics) {
	cardBg := style.RGBA(255, 255, 255, 0.48)
	if d.P.Dark {
		cardBg = style.RGBA(255, 255, 255, 0.05)
	}
	ui.Column().Style(
		style.Width(style.Fill),
		style.Padding(tokens.Space12, tokens.Space16),
		style.Gap(tokens.Space6),
		style.Radius(d.Radius(tokens.RadiusMD)),
		style.Background(cardBg),
		style.BorderWidth(1),
		style.BorderColor(d.RimColor()),
	).Children(func() {
		ui.Dynamic(func() {
			_ = s.PlayerVersion()
			queue := s.Queue()
			index := s.QueueIndex()
			ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
				d.Text(tokens.Overline, "接下来").Style(style.TextColor(d.P.TextTertiary))
				ui.Spacer()
				if len(queue) > 0 {
					d.Textf(tokens.NumSm, "共 %d 首", len(queue)).Style(style.TextColor(d.P.TextTertiary))
				}
			})
			ui.Box().Style(style.Height(tokens.Space2))
			shown := 0
			for i := index + 1; i < len(queue) && shown < m.upNextRows; i++ {
				i := i
				track := queue[i]
				row := ui.Row().Style(
					style.Width(style.Fill),
					style.Height(38),
					style.Padding(0, tokens.Space8, 0, tokens.Space6),
					style.Gap(tokens.Space10),
					style.Radius(d.Radius(tokens.RadiusSM)),
					style.Align(style.Center),
					style.Cursor(style.CursorPointer),
					style.Hover(style.Background(d.P.Hover)),
				).Focusable()
				row.OnClick(func() {
					PlayFrom(s, queue, i)
				})
				row.ContextMenu(func(m *ui.Menu) {
					components.TrackContextMenu(m, s, track)
				})
				row.Children(func() {
					components.Cover(d, s, track.CoverArtPath, 28, d.Radius(tokens.RadiusXS))
					d.Text(tokens.Label, track.Title).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
					if track.Artist != "" {
						d.Text(tokens.Small, "· "+track.Artist).Style(style.TextColor(d.P.TextTertiary), style.SingleLine(true))
					}
					ui.Spacer()
					d.Text(tokens.NumSm, model.FormatDuration(track.Duration)).Style(style.TextColor(d.P.TextTertiary))
				})
				shown++
			}
			if shown == 0 {
				d.Text(tokens.Small, "队列里没有下一首了。").Style(style.TextColor(d.P.TextTertiary))
			}
		})
	})
}
