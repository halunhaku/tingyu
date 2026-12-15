package main

// pages_b.go draws Direction B (舞台「潮汐」): cover-led. A glass top bar
// replaces the sidebar, the library is a cover grid, and the stage fills the
// window with the cover's own colours. The floating transport is the only
// persistent chrome.

import (
	"github.com/egoist/mygo/plugins/glass"
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"
)

func (s *scene) pageB(page string) {
	switch page {
	case "library":
		s.bLibrary()
	case "stage":
		s.bStage()
	case "sources":
		s.bSources()
	case "settings":
		s.bSettings()
	}
}

// bPage opens a B page: the cover-derived wash behind, the page in front. The
// wash is built inside the page's column because absolute children paint in
// document order, and a background added before the column would cover it.
func (s *scene) bPage(page func(w, h float32)) {
	p := s.p
	sz := s.c.Size().Peek()
	w, h := sz.Width, sz.Height
	s.c.Root().Style(style.Background(s.col(p.Canvas)))
	from, to, ok := s.stageColors(s.at.Now.Cover)
	if !ok {
		from, to = s.col(p.SurfaceSunken), s.col(p.Canvas)
	}
	top := mix(from, s.col(p.Canvas), 0.84)
	bottom := mix(to, s.col(p.Canvas), 0.92)
	root := ui.Column().Style(style.Width(style.Fill), style.Height(style.Fill), ui.GradientFill(ui.LinearGradient{From: top, To: bottom, Angle: 168}))
	root.Draw(func(p *ui.Painter, r ui.Rect) {
		s.paintAmbient(p, r, s.at.Now.Cover, ui.Rect{X: -200, Y: -240, W: 1600, H: 1200}, 0.88)
	})
	root.Children(func() { page(w, h) })
}

// bGlassCircle is the round material button the B top bars use.
func (s *scene) bGlassCircle(size float32, svg *ui.SVG, color style.Color) {
	e := s.glass(size, size, size/2, 0.45)
	e.Style(style.BorderWidth(1), style.BorderColor(s.col(s.p.Border)), style.Align(style.Center), style.Justify(style.Center))
	e.Children(func() { s.icon(svg, size*0.44, color) })
}

// bTopBar is the glass bar and the five destinations, shared by B pages that
// keep the library chrome.
func (s *scene) bTopBar(active string, back bool) {
	p := s.p
	w := s.c.Size().Peek().Width
	bar := ui.Row().Style(style.Width(w), style.Height(64), style.Padding(0, 48, 0, 48), style.Gap(34), style.Align(style.Center))
	bar.Children(func() {
		if back {
			s.bGlassCircle(36, glyphBack, s.col(p.Text2))
			ui.Box().Style(style.Width(14))
		}
		ui.Row().Style(style.Gap(10), style.Align(style.Center)).Children(func() {
			logo := ui.Box().Style(style.Width(26), style.Height(26), style.Radius(8), style.Background(s.col(p.Accent)), style.Align(style.Center), style.Justify(style.Center))
			logo.Children(func() { s.icon(glyphNote, 14, s.col(p.OnAccent)) })
			s.t("h2", "听屿", s.col(p.Text))
		})
		ui.Box().Style(style.Width(14))
		for _, item := range []string{"曲库", "专辑", "艺术家", "收藏", "来源"} {
			item := item
			ui.Column().Style(style.Gap(7), style.Align(style.Center)).Children(func() {
				color := s.col(p.Text2)
				if item == active {
					color = s.col(p.Text)
				}
				s.t("label", item, color)
				mark := ui.Box().Style(style.Width(14), style.Height(2), style.Radius(1))
				if item == active {
					mark.Style(style.Background(s.col(p.Accent)))
				}
				_ = mark
			})
		}
		ui.Spacer()
		s.bGlassCircle(32, glyphSearch, s.col(p.Text2))
		s.bGlassCircle(32, glyphSettings, s.col(p.Text2))
	})
}

// bLibrary: cover grid and the floating transport.
func (s *scene) bLibrary() {
	p := s.p
	s.bPage(func(w, h float32) {
		s.bTopBar("曲库", false)
		content := ui.Column().Style(style.Width(style.Fill), style.Grow(1), style.Padding(12, 48, 0, 48))
		content.Children(func() {
			ui.Row().Style(style.Width(style.Fill), style.Align(style.End)).Children(func() {
				ui.Column().Style(style.Gap(4)).Children(func() {
					s.t("h1", "曲库", s.col(p.Text))
					s.t("small", metaLine(s.at), s.col(p.Text2))
				})
				ui.Spacer()
				ui.Row().Style(style.Gap(8), style.Align(style.Center)).Children(func() {
					for i, label := range []string{"全部", "最近添加", "最近播放"} {
						s.pill(label, i == 0)
					}
				})
			})
			ui.Box().Style(style.Height(26))
			seen := map[string]bool{}
			albums := []track{}
			for _, tr := range s.at.Tracks {
				if seen[tr.Album] || tr.Cover == "" {
					continue
				}
				seen[tr.Album] = true
				albums = append(albums, tr)
				if len(albums) == 15 {
					break
				}
			}
			// Three rows: the third scrolls under the floating transport, which
			// is what the material blurs.
			for row := 0; row < 3; row++ {
				ui.Row().Style(style.Width(style.Fill), style.Gap(44)).Children(func() {
					for i := 0; i < 5; i++ {
						idx := row*5 + i
						if idx >= len(albums) {
							continue
						}
						tr := albums[idx]
						playing := tr.Album == s.at.Now.Album
						ui.Column().Style(style.Width(180), style.Gap(10)).Children(func() {
							cover := s.cover(tr.Cover, 180, 180, s.d.Radius.SM)
							cover.Style(style.Shadow(style.BoxShadow{X: 0, Y: 8, Blur: 22, Spread: -8, Color: style.RGBA(10, 12, 16, 50)}))
							_ = cover
							if playing {
								badge := s.glass(74, 22, 11, 0.4)
								badge.Style(style.Align(style.Center), style.Justify(style.Center), style.Position(style.Absolute), style.Left(8), style.Top(150))
								badge.Children(func() {
									ui.Row().Style(style.Gap(5), style.Align(style.Center)).Children(func() {
										ui.Box().Style(style.Width(5), style.Height(5), style.Radius(3), style.Background(s.col(p.Accent)))
										s.t("numSm", "正在播放", s.col(p.Text))
									})
								})
							}
							s.t("label", tr.Album, s.col(p.Text)).Style(style.SingleLine(true))
							s.t("numSm", tr.Artist, s.col(p.Text3)).Style(style.SingleLine(true))
						})
					}
				})
				if row < 2 {
					ui.Box().Style(style.Height(24))
				}
			}
		})
		s.bTransport(w, h)
	})
}

// bTransport is the 760×72 glass pill at the bottom of library pages.
func (s *scene) bTransport(w, h float32) {
	p := s.p
	pill := ui.Row().Style(style.Width(760), style.Height(72), style.Padding(0, 18, 0, 18), style.Gap(14), style.Align(style.Center), style.BorderWidth(1), style.BorderColor(s.col(p.Border)), style.Position(style.Absolute), style.Left(w/2-380), style.Top(h-96), style.Shadow(style.BoxShadow{X: 0, Y: 18, Blur: 44, Spread: -16, Color: style.RGBA(8, 10, 14, 60)})).Material(glass.Glass{Style: glass.Regular, Tint: s.col(p.GlassTint).Alpha(p.GlassAlpha), Clarity: 0.3})
	pill.Children(func() {
		s.cover(s.at.Now.Cover, 48, 48, s.d.Radius.SM)
		ui.Column().Style(style.Gap(2), style.Width(160)).Children(func() {
			s.t("label", s.at.Now.Title, s.col(p.Text)).Style(style.SingleLine(true))
			s.t("numSm", s.at.Now.Artist, s.col(p.Text3)).Style(style.SingleLine(true))
		})
		s.transportButton(30, glyphPrev, s.col(p.Text))
		s.playButton(40, true)
		s.transportButton(30, glyphNext, s.col(p.Text))
		ui.Box().Style(style.Width(4))
		s.tn("numSm", fmtDuration(float64(s.at.Position.Seconds())), s.col(p.Text3))
		s.progress(210, 0.33, 3, 9)
		s.tn("numSm", fmtDuration(s.at.Now.Duration.Seconds()), s.col(p.Text3))
		ui.Spacer()
		s.icon(glyphVolume, 14, s.col(p.Text3))
		s.iconButton(28, glyphQueue, s.col(p.Text3))
	})
}

// bStage fills the window with the cover: the cover itself, a milky veil, and
// the lyrics as the second protagonist.
func (s *scene) bStage() {
	p := s.p
	sz := s.c.Size().Peek()
	w, h := sz.Width, sz.Height
	from, to, ok := s.stageColors(s.at.Now.Cover)
	if !ok {
		from, to = s.col(p.SurfaceSunken), s.col(p.Canvas)
	}
	veilAlpha := float32(0.52)
	base := float32(0)
	if p.Dark {
		veilAlpha = 0.78
		base = 0.55
	}
	from = mix(from, s.col(p.Canvas), base)
	to = mix(to, s.col(p.Canvas), base)
	root := ui.Column().Style(style.Width(style.Fill), style.Height(style.Fill), ui.GradientFill(ui.LinearGradient{From: from, To: to, Angle: 155}))
	root.Draw(func(p *ui.Painter, r ui.Rect) {
		s.paintAmbient(p, r, s.at.Now.Cover, ui.Rect{X: 0, Y: 0, W: w, H: h}, veilAlpha)
	})
	root.Children(func() {
		ui.Row().Style(style.Width(style.Fill), style.Height(72), style.Padding(0, 48, 0, 48), style.Gap(14), style.Align(style.Center)).Children(func() {
			s.bGlassCircle(36, glyphBack, s.col(p.Text2))
			ui.Box().Style(style.Width(6))
			s.t("overline", "正在播放", s.col(p.Text2))
			ui.Spacer()
			s.bGlassCircle(34, glyphHeart, s.col(p.Text3))
			s.bGlassCircle(34, glyphLyrics, s.col(p.Text3))
			s.bGlassCircle(34, glyphQueue, s.col(p.Text3))
			s.bGlassCircle(34, glyphClose, s.col(p.Text3))
		})
		content := ui.Row().Style(style.Width(style.Fill), style.Grow(1), style.Padding(24, 96, 48, 96), style.Gap(64), style.Align(style.Center))
		content.Children(func() {
			left := ui.Column().Style(style.Width(420), style.Gap(0))
			left.Children(func() {
				cover := s.cover(s.at.Now.Cover, 420, 420, s.d.Radius.SM)
				cover.Style(style.Shadow(style.BoxShadow{X: 0, Y: 36, Blur: 80, Spread: -24, Color: style.RGBA(8, 10, 14, 130)}))
				_ = cover
				ui.Box().Style(style.Height(30))
				s.t("overline", "来自《"+s.at.Now.Album+"》", s.col(p.Text2)).Style(style.SingleLine(true))
				ui.Box().Style(style.Height(10))
				title := s.t("display", s.at.Now.Title, s.col(p.Text))
				title.Style(style.SingleLine(true))
				ui.Box().Style(style.Height(8))
				s.t("h2", s.at.Now.Artist, s.col(p.Text2))
				ui.Box().Style(style.Height(26))
				s.progress(420, 0.33, 4, 13)
				ui.Box().Style(style.Height(8))
				ui.Row().Style(style.Width(420)).Children(func() {
					s.tn("numSm", fmtDuration(float64(s.at.Position.Seconds())), s.col(p.Text2))
					ui.Spacer()
					s.tn("numSm", fmtDuration(s.at.Now.Duration.Seconds()), s.col(p.Text2))
				})
				ui.Box().Style(style.Height(22))
				ui.Row().Style(style.Width(420), style.Gap(22), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
					s.transportButton(26, glyphShuffle, s.col(p.Text2))
					s.transportButton(30, glyphPrev, s.col(p.Text))
					s.playButton(60, true)
					s.transportButton(30, glyphNext, s.col(p.Text))
					s.transportButton(26, glyphRepeat, s.col(p.Text2))
				})
			})

			// Lyrics: the second protagonist, word by word on the active line.
			right := ui.Column().Style(style.Grow(1), style.Height(style.Fill), style.Justify(style.Center), style.Gap(0))
			right.Children(func() {
				ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
					s.t("overline", "歌词", s.col(p.Text2))
					ui.Spacer()
					s.t("numSm", "LRC", s.col(p.Text3))
				})
				ui.Box().Style(style.Height(26))
				active := s.at.activeLyric()
				first := max(0, active-3)
				last := min(len(s.at.Lyrics), active+4)
				for i := first; i < last; i++ {
					line := s.at.Lyrics[i]
					if i == active {
						sung, rest := splitSung(line.Text, 0.62)
						activeLine := ui.Row().Style(style.Width(style.Fill), style.Gap(16), style.Align(style.Center))
						activeLine.Children(func() {
							ui.Box().Style(style.Width(3), style.Height(28), style.Radius(2), style.Background(s.col(p.Accent)))
							s.lyricFill(sung, rest, s.col(p.Text), s.col(p.Text).Alpha(0.34)).
								Style(style.FontSize(24), style.LineHeight(1.4), style.LetterSpacing(-0.5))
						})
						ui.Box().Style(style.Height(16))
						continue
					}
					color := s.col(p.Text2)
					if i < active {
						color = s.col(p.Text3).Alpha(0.75)
					}
					ui.Box().Style(style.Height(12))
					s.t("lyric", line.Text, color).Style(style.SingleLine(true))
				}
				ui.Box().Style(style.Height(26))
				ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Text).Alpha(0.12)))
				ui.Box().Style(style.Height(14))
				ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
					s.t("overline", "下一首", s.col(p.Text3))
					ui.Spacer()
					s.t("label", s.at.Queue[1].Title, s.col(p.Text2)).Style(style.SingleLine(true))
				})
			})
		})
	})
}

// splitSung cuts a lyric line at the share of its runes the word fill has
// reached: the still frame of the word-by-word highlight.
func splitSung(text string, share float64) (string, string) {
	runes := []rune(text)
	cut := int(float64(len(runes)) * share)
	if cut < 0 || cut > len(runes) {
		return text, ""
	}
	return string(runes[:cut]), string(runes[cut:])
}

// bSources: one glass card, one dashed add tile, one caption line.
func (s *scene) bSources() {
	p := s.p
	s.bPage(func(w, h float32) {
		s.bTopBar("来源", false)
		ui.Box().Style(style.Height(16))
		ui.Row().Style(style.Width(style.Fill), style.Grow(1), style.Justify(style.Center), style.Align(style.Center)).Children(func() {
			col := ui.Column().Style(style.Width(720), style.Gap(0))
			col.Children(func() {
				s.t("h1", "来源", s.col(p.Text))
				ui.Box().Style(style.Height(6))
				label, warning, detail, when := s.syncState()
				statusColor := p.Success
				if warning {
					statusColor = p.Warning
				}
				s.t("small", "1 个来源 · "+itoa(s.at.Total)+" 首 · 凭据只存在系统钥匙串。", s.col(p.Text2))
				ui.Box().Style(style.Height(26))
				card := ui.Column().Style(style.Width(style.Fill), style.Padding(26), style.Gap(18), style.Radius(s.d.Radius.MD), style.BorderWidth(1), style.BorderColor(s.col(p.Border)), style.Shadow(style.BoxShadow{X: 0, Y: 18, Blur: 44, Spread: -20, Color: style.RGBA(8, 10, 14, 60)})).Material(glass.Glass{Tint: s.col(p.GlassTint).Alpha(p.GlassAlpha + 0.1), Clarity: 0.25})
				card.Children(func() {
					ui.Row().Style(style.Width(style.Fill), style.Gap(16), style.Align(style.Center)).Children(func() {
						tile := ui.Box().Style(style.Width(54), style.Height(54), style.Radius(s.d.Radius.SM), style.Background(s.col(p.AccentSoft)), style.Align(style.Center), style.Justify(style.Center))
						tile.Children(func() { s.icon(glyphFolder, 24, s.col(p.Accent)) })
						ui.Column().Style(style.Gap(4)).Children(func() {
							s.t("h2", s.at.SourceName, s.col(p.Text))
							s.t("small", "直链播放 · "+itoa(s.at.Total)+" 首", s.col(p.Text2)).Style(style.SingleLine(true))
						})
						ui.Spacer()
						ui.Row().Style(style.Padding(10, 5), style.Radius(s.d.Radius.Pill), style.Background(s.col(statusColor).Alpha(0.14))).Children(func() {
							s.t("label", label, s.col(statusColor))
						})
					})
					ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
						s.t("numSm", "上次同步 "+when+" · "+valueOr(detail, "无异常"), s.col(p.Text3)).Style(style.SingleLine(true))
						ui.Spacer()
						ui.Row().Style(style.Height(32), style.Padding(0, 16, 0, 16), style.Radius(s.d.Radius.Pill), style.Background(s.col(p.Accent)), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
							s.t("label", "立即同步", s.col(p.OnAccent))
						})
						ui.Box().Style(style.Width(8))
						s.button("查看曲目", false, 32)
					})
				})
				ui.Box().Style(style.Height(26))
				ui.Row().Style(style.Padding(0, 4, 0, 4)).Children(func() { s.t("overline", "添加来源", s.col(p.Text3)) })
				ui.Box().Style(style.Height(10))
				ui.Row().Style(style.Width(style.Fill), style.Gap(16)).Children(func() {
					for _, kind := range []struct{ name, note string }{
						{"本地目录", "直接扫描磁盘上的音乐文件"},
						{"WebDAV", "坚果云、NAS 等标准协议"},
						{"夸克网盘", "扫码登录，直链播放"},
					} {
						kind := kind
						tile := ui.Column().Style(style.Grow(1), style.Padding(18), style.Gap(6), style.Radius(s.d.Radius.SM), style.BorderWidth(1), style.BorderColor(s.col(p.Border)))
						tile.Children(func() {
							ui.Row().Style(style.Gap(8), style.Align(style.Center)).Children(func() {
								s.icon(glyphPlus, 13, s.col(p.Text2))
								s.t("label", kind.name, s.col(p.Text))
							})
							s.t("numSm", kind.note, s.col(p.Text3)).Style(style.Wrap(true))
						})
					}
				})
				ui.Box().Style(style.Height(16))
				s.t("numSm", "同步可随时取消，已扫描的曲目会保留；直链过期时自动刷新一次。", s.col(p.Text3)).Style(style.Wrap(true))
			})
		})
	})
}

// bSettings: a narrow centred column, sections as captions over glass rows.
func (s *scene) bSettings() {
	p := s.p
	s.bPage(func(w, h float32) {
		s.bTopBar("", true)
		ui.Box().Style(style.Height(12))
		ui.Row().Style(style.Width(style.Fill), style.Grow(1), style.Justify(style.Center), style.Align(style.Center)).Children(func() {
			col := ui.Column().Style(style.Width(680), style.Gap(0))
			col.Children(func() {
				s.t("h1", "设置", s.col(p.Text))
				ui.Box().Style(style.Height(6))
				s.t("small", "改动会立即保存，不需要重启。", s.col(p.Text2))
				ui.Box().Style(style.Height(26))
				s.bSection("外观", func() {
					s.bSettingRow("主题模式", "跟随系统时，随 macOS 的外观自动切换。", func() {
						s.segmented([]string{"跟随系统", "浅色", "深色"}, 0, 32)
					}, true)
					s.bSettingRow("界面密度", "舒适行高 56，紧凑行高 44。", func() {
						s.segmented([]string{"舒适", "紧凑"}, 0, 32)
					}, true)
					s.bSettingRow("封面动态取色", "用当前封面的颜色铺舞台背景。", func() {
						s.toggle(true)
					}, false)
				})
				ui.Box().Style(style.Height(20))
				s.bSection("播放", func() {
					s.bSettingRow("随机播放", "开启后新队列从选中曲目起随机排列。", func() {
						s.toggle(false)
					}, true)
					s.bSettingRow("循环模式", "列表循环；菜单栏与媒体键使用同一状态。", func() {
						s.t("small", "列表循环", s.col(p.Text2))
					}, false)
				})
				ui.Box().Style(style.Height(20))
				s.t("numSm", "听屿 "+appVersion+" · libmpv 进程内播放 · "+itoa(s.at.Total)+" 首", s.col(p.Text3))
			})
		})
	})
}

func (s *scene) bSection(title string, rows func()) {
	p := s.p
	ui.Row().Style(style.Padding(0, 4, 0, 4)).Children(func() { s.t("overline", title, s.col(p.Text3)) })
	ui.Box().Style(style.Height(8))
	card := ui.Column().Style(style.Width(style.Fill), style.Radius(s.d.Radius.MD), style.BorderWidth(1), style.BorderColor(s.col(p.Border))).Material(glass.Glass{Tint: s.col(p.GlassTint).Alpha(s.p.GlassAlpha + 0.12), Clarity: 0.2})

	card.Children(rows)
}

func (s *scene) bSettingRow(label, help string, control func(), divider bool) {
	p := s.p
	row := ui.Row().Style(style.Width(style.Fill), style.Padding(20, 24), style.Gap(24), style.Align(style.Center))
	row.Children(func() {
		ui.Column().Style(style.Gap(3), style.Grow(1)).Children(func() {
			s.t("body", label, s.col(p.Text))
			s.t("numSm", help, s.col(p.Text3)).Style(style.Wrap(true))
		})
		control()
	})
	if divider {
		ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
	}
}
