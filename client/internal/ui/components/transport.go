package components

import (
	"time"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/player"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

type transportView struct {
	seek    float64
	pressed bool
	scrub   model.Scrubber
}

func transportState(s *model.State) *transportView {
	if v, ok := s.Transient("transport").(*transportView); ok {
		return v
	}
	v := &transportView{}
	s.SetTransient("transport", v)
	return v
}

// Transport is the full-width bottom bar (§10-3): 88 high on Clear glass with a
// 1 px top edge, aligned track/transport/navigation controls above a full-width
// progress row, and the queue/lyrics/volume on the right without the
// "音量" label.
func Transport(d Design, s *model.State) {
	c := ui.Current()
	v := transportState(s)
	sizeReader := c.Size()

	availMemo := ui.NewMemo(func() float32 {
		return sizeReader.Get().Width - d.SidebarWidth()
	})
	narrowMemo := ui.NewMemo(func() bool {
		return availMemo.Get() < 800
	})
	showVolumeMemo := ui.NewMemo(func() bool {
		return availMemo.Get() >= 900
	})

	volSig := ui.NewSignal(s.Volume())
	seekFrac := ui.NewSignal(0.0)

	currentEnd := func() float64 {
		update := s.Player()
		duration := update.Snapshot.Duration
		if duration <= 0 && update.Track != nil {
			duration = update.Track.Duration
		}
		end := duration.Seconds()
		if end <= 0 {
			return 1
		}
		return end
	}

	ui.Watch(s.PlayerVersion, func(_, _ uint64) {
		if vol := s.Volume(); vol != volSig.Peek() {
			volSig.Set(vol)
		}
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

	bar := ui.Column().Style(
		style.Width(style.Fill),
		style.Height(tokens.TransportHeight),
		style.NoShrink(true),
		style.Dynamic(func() style.Attr {
			padding := tokens.Space24
			if narrowMemo.Get() {
				padding = tokens.Space16
			}
			return style.Padding(tokens.Space6, padding, tokens.Space12, padding)
		}),
		style.BorderColor(d.HairlineColor()),
		style.BorderWidth(1, 0, 0, 0),
	).Label("播放控制栏").Material(d.ClearGlass(0.28))

	bar.Children(func() {
		ui.Row().Style(
			style.Width(style.Fill),
			style.Grow(1),
			style.Dynamic(func() style.Attr {
				if narrowMemo.Get() {
					return style.Gap(tokens.Space12)
				}
				return style.Gap(tokens.Space16)
			}),
			style.Align(style.Center),
		).Children(func() {
			// Now playing: 48 cover, bold title, 13 artist; both open the stage.
			trackKey := ui.NewMemo(func() string {
				_ = s.PlayerVersion()
				if tr := s.Player().Track; tr != nil {
					return tr.ID + "|" + tr.Title + "|" + tr.Artist + "|" + tr.Album + "|" + tr.CoverArtPath
				}
				return ""
			})
			ui.Box().Style(
				style.Dynamic(func() style.Attr {
					if narrowMemo.Get() {
						return style.Width(184)
					}
					return style.Width(244)
				}),
				style.NoShrink(true),
			).Children(func() {
				ui.Dynamic(func() {
					_ = trackKey.Get()
					track := s.Player().Track
					hasTrack := track != nil
					info := ui.Row().Style(style.Width(style.Fill), style.Gap(tokens.Space12), style.Align(style.Center))
					if !hasTrack {
						info.Style(style.Cursor(style.CursorPointer)).Label("去曲库").Focusable().OnClick(func() { s.OpenPage(model.PageLibrary) })
					}
					info.Children(func() {
						if hasTrack {
							cover := Cover(d, s, track.CoverArtPath, 48, d.Radius(tokens.RadiusSM)).Style(
								style.NoShrink(true),
								style.Cursor(style.CursorPointer),
								d.CoverShadow(),
								style.Pressed(style.Scale(0.95)),
								ui.Animate(&ui.Transition{
									Match:     CoverMatch{ID: track.ID},
									Position:  true,
									Size:      true,
									Animation: ui.Animation{Duration: tokens.DurationStage, Ease: ui.EaseOut},
								}),
							)
							cover.OnClick(s.OpenStage)
							ui.Column().Style(style.Gap(2), style.Grow(1), style.MinWidth(0)).Children(func() {
								d.Text(tokens.Body, track.Title).Style(
									style.SingleLine(true),
									style.FontWeight(600),
									style.TextColor(d.P.TextPrimary),
									style.Cursor(style.CursorPointer),
								).OnClick(s.OpenStage)
								d.Text(tokens.Small, model.TrackSubtitle(*track)).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
							})
						} else {
							Cover(d, s, "", 48, d.Radius(tokens.RadiusSM)).Style(style.NoShrink(true))
							ui.Column().Style(style.Gap(2), style.Grow(1), style.MinWidth(0)).Children(func() {
								d.Text(tokens.Caption, "未在播放").Style(style.TextColor(d.P.TextSecondary))
								d.Text(tokens.Small, "从曲库中选一首歌开始播放").Style(style.TextColor(d.P.TextTertiary), style.SingleLine(true))
							})
						}
					})
				})
			})

			ui.Box().Style(style.Grow(1), style.MinWidth(214), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
				ui.Row().Style(style.Gap(tokens.Space10), style.Align(style.Center)).Children(func() {
					shuffleLabel := func() string {
						_ = s.PlayerVersion()
						return "随机播放：" + model.ShuffleLabel(s.Shuffle())
					}
					hoverFace := d.P.Hover
					if d.P.Dark {
						hoverFace = style.RGBA(255, 255, 255, 0.09)
					}
					shuffle := ui.Button("").Style(
						style.Width(32),
						style.Height(32),
						style.Padding(0),
						style.Radius(16),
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
							return style.Of(style.Background(style.Transparent), style.Hover(style.Background(hoverFace)))
						}),
					).Label(shuffleLabel).Tooltip(shuffleLabel)
					shuffle.Children(func() {
						ui.Icon(IconShuffle).Style(
							style.FontSize(tokens.IconNormal),
							style.TextColor(func() style.Color {
								_ = s.PlayerVersion()
								if s.Shuffle() {
									return d.P.Accent
								}
								return d.P.TextTertiary
							}),
						)
					})
					shuffle.OnClick(func() {
						s.ToggleShuffle()
					})

					transportButton(d, IconPrev, 32, d.P.TextPrimary, "上一首", func() {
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
						style.Width(42),
						style.Height(42),
						style.Padding(0),
						style.Radius(21),
						style.BorderWidth(0),
						style.BorderColor(style.Transparent),
						ui.GradientFill(ui.LinearGradient{
							From:  d.P.AccentHover,
							To:    d.P.AccentPressed,
							Angle: 145,
						}),
						style.Shadow(style.BoxShadow{X: 0, Y: 4, Blur: 14, Spread: -3, Color: d.P.Accent.Alpha(0.32)}),
						style.Align(style.Center),
						style.Justify(style.Center),
						style.Cursor(style.CursorPointer),
						style.Pressed(style.Scale(0.93)),
					).Label(playLabel).Tooltip(playLabel)
					play.Children(func() {
						ui.Icon(func() *ui.SVG {
							if playingMemo.Get() {
								return IconPause
							}
							return IconPlay
						}).Style(style.FontSize(22), style.TextColor(d.P.OnAccent))
					})
					play.OnClick(func() {
						if a := s.Actions(); a != nil {
							_ = a.TogglePlayPause()
						}
					})

					transportButton(d, IconNext, 32, d.P.TextPrimary, "下一首", func() {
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
						return "当前：" + model.RepeatLabel(s.Repeat()) + "，点击切换到" + model.RepeatNext(s.Repeat())
					}
					repeat := ui.Button("").Style(
						style.Width(32),
						style.Height(32),
						style.Padding(0),
						style.Radius(16),
						style.BorderWidth(0),
						style.BorderColor(style.Transparent),
						style.Align(style.Center),
						style.Justify(style.Center),
						style.Cursor(style.CursorPointer),
						style.Pressed(style.Scale(0.92)),
						style.Dynamic(func() style.Attr {
							_ = s.PlayerVersion()
							if s.Repeat() != player.RepeatOff {
								return style.Background(d.P.AccentSoft)
							}
							return style.Of(style.Background(style.Transparent), style.Hover(style.Background(hoverFace)))
						}),
					).Label(repeatLabel).Tooltip(repeatTip)
					repeat.Children(func() {
						ui.Icon(IconRepeat).Style(
							style.FontSize(tokens.IconNormal),
							style.TextColor(func() style.Color {
								_ = s.PlayerVersion()
								if s.Repeat() != player.RepeatOff {
									return d.P.Accent
								}
								return d.P.TextTertiary
							}),
						)
					})
					repeat.OnClick(func() {
						if a := s.Actions(); a != nil {
							s.SetRepeat(a.CycleRepeat())
						}
					})
				})
			})

			// Keep navigation reachable even at the minimum content width.
			ui.Row().Style(style.NoShrink(true), style.Gap(tokens.Space4), style.Align(style.Center)).Children(func() {
				transportButton(d, IconQueue, 32, d.P.TextSecondary, "播放队列", func() { s.OpenPage(model.PageQueue) })
				transportButton(d, IconLyrics, 32, d.P.TextSecondary, "歌词", func() {
					if s.Page() == model.PageLyrics {
						s.Back()
						return
					}
					s.OpenPage(model.PageLyrics)
				})
				transportButton(d, IconUp, 32, d.P.TextSecondary, "打开播放舞台", s.OpenStage)
				ui.Show(showVolumeMemo.Get, func() {
					ui.Row().Style(style.Gap(tokens.Space8), style.Align(style.Center)).Children(func() {
						ui.Icon(IconVolume).Style(style.FontSize(18), style.TextColor(d.P.TextTertiary))
						ui.Slider(volSig, 0, 1).Style(style.Width(80)).Label("音量").OnChange(func() {
							vol := volSig.Peek()
							s.SetVolume(vol)
							if a := s.Actions(); a != nil {
								_ = a.SetVolume(vol)
							}
						})
					})
				})
			})
		})

		ui.Row().Style(style.Width(style.Fill), style.Height(20), style.NoShrink(true), style.Align(style.Center), style.Gap(tokens.Space10)).Children(func() {
			tokens.Tabular(ui.Text(func() string {
				_ = s.PlayerVersion()
				if v.pressed {
					return model.FormatDuration(time.Duration(seekFrac.Get() * currentEnd() * float64(time.Second)))
				}
				return model.FormatDuration(s.Player().Snapshot.Position)
			})).Style(style.FontSize(12), style.FontWeight(500), style.LineHeight(1.30), style.LetterSpacing(0.2), style.TextColor(d.P.TextTertiary))

			slider := ui.Slider(seekFrac, 0, 1).Style(style.Grow(1)).Label("播放进度")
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

			tokens.Tabular(ui.Text(func() string {
				_ = s.PlayerVersion()
				update := s.Player()
				duration := update.Snapshot.Duration
				if duration <= 0 && update.Track != nil {
					duration = update.Track.Duration
				}
				return model.FormatDuration(duration)
			})).Style(style.FontSize(12), style.FontWeight(500), style.LineHeight(1.30), style.LetterSpacing(0.2), style.TextColor(d.P.TextTertiary))
		})
	})
}

// transportButton is one borderless icon key of the transport bar.
func transportButton(d Design, icon *ui.SVG, size float32, color style.Color, label string, action func()) {
	button := d.GhostIconButton(icon, size, tokens.IconNormal, color, label)
	if action != nil {
		button.OnClick(action)
	}
}
