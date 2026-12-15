package main

// pages_c.go draws Direction C (控制台「灰阶」): dense, keyboard-first, numbers
// in tabular figures. The sidebar is narrow, the table is the page, the
// inspector shows what is playing and what it is made of, and the transport is
// a 56 DIP bar across the whole window.

import (
	"fmt"
	"os"

	"github.com/egoist/mygo/plugins/glass"
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"
)

func (s *scene) pageC(page string) {
	s.c.Root().Style(style.Background(s.col(s.p.Canvas)))
	switch page {
	case "library":
		s.cLibrary()
	case "stage":
		s.cStage()
	case "sources":
		s.cSources()
	case "settings":
		s.cSettings()
	}
}

// cShell is the sidebar + page + 56 DIP transport every non-stage C page uses.
func (s *scene) cShell(page func(mainW, mainH float32)) {
	sz := s.c.Size().Peek()
	w, h := sz.Width, sz.Height
	ui.Column().Style(style.Width(style.Fill), style.Height(style.Fill)).Children(func() {
		ui.Row().Style(style.Width(style.Fill), style.Grow(1), style.Align(style.Stretch)).Children(func() {
			s.cSidebar(s.d.Metric.Sidebar, h-s.d.Metric.Transport)
			ui.Column().Style(style.Grow(1), style.Height(style.Fill)).Children(func() {
				page(w-s.d.Metric.Sidebar, h-s.d.Metric.Transport)
			})
		})
		s.cTransport(w)
	})
}

func (s *scene) cSidebar(w, h float32) {
	p := s.p
	bar := ui.Column().Style(style.Width(w), style.Height(h), style.Padding(12, 12), style.Gap(0), style.BorderColor(s.col(p.Border)), style.BorderWidth(0, 1, 0, 0)).Material(glass.Glass{Style: glass.Clear, Tint: s.col(p.GlassTint).Alpha(s.p.GlassAlpha), Clarity: 0.2})

	bar.Children(func() {
		ui.Row().Style(style.Height(30), style.Padding(0, 8, 0, 8), style.Gap(8), style.Align(style.Center)).Children(func() {
			logo := ui.Box().Style(style.Width(22), style.Height(22), style.Radius(5), style.Background(s.col(p.Accent)), style.Align(style.Center), style.Justify(style.Center))
			logo.Children(func() { s.icon(glyphNote, 12, s.col(p.OnAccent)) })
			s.t("h2", "听屿", s.col(p.Text))
			ui.Spacer()
			s.tn("numSm", appVersion, s.col(p.Text3))
		})
		ui.Box().Style(style.Height(14))
		s.cSideSection("资料库")
		for i, item := range []struct {
			icon  *ui.SVG
			label string
			count string
		}{
			{glyphLibrary, "曲库", itoa(s.at.Total)},
			{glyphHeart, "收藏", itoa(s.at.Favorites)},
			{glyphAlbum, "专辑", itoa(s.at.AlbumCount)},
			{glyphArtist, "艺术家", itoa(s.at.ArtistCount)},
			{glyphPlaylist, "歌单", itoa(len(s.at.Playlists))},
		} {
			item := item
			s.cSideItem(item.icon, item.label, item.count, i == 0)
		}
		ui.Box().Style(style.Height(14))
		s.cSideSection("来源")
		s.cSideItem(glyphFolder, s.at.SourceName, itoa(s.at.Total), false)
		ui.Box().Style(style.Height(14))
		s.cSideSection("工具")
		s.cSideItem(glyphSearch, "搜索", "⌘K", false)
		s.cSideItem(glyphSettings, "设置", "", false)
		ui.Spacer()
		ui.Box().Style(style.Height(1), style.Width(style.Fill), style.Background(s.col(p.Border)))
		ui.Box().Style(style.Height(8))
		syncLabel, syncWarning, _, syncWhen := s.syncState()
		syncColor := p.Success
		if syncWarning {
			syncColor = p.Warning
		}
		ui.Row().Style(style.Padding(0, 8, 0, 8), style.Gap(6), style.Align(style.Center)).Children(func() {
			ui.Box().Style(style.Width(6), style.Height(6), style.Radius(3), style.Background(s.col(syncColor)))
			s.t("numSm", syncLabel+" · "+syncWhen[:10], s.col(p.Text3)).Style(style.SingleLine(true))
		})
	})
}

func (s *scene) cSideSection(label string) {
	e := ui.Row().Style(style.Height(22), style.Padding(0, 8, 0, 8), style.Align(style.Center))
	e.Children(func() { s.t("overline", label, s.col(s.p.Text3)) })
}

func (s *scene) cSideItem(svg *ui.SVG, label, tail string, active bool) {
	p := s.p
	row := ui.Row().Style(style.Width(style.Fill), style.Height(30), style.Padding(0, 8, 0, 8), style.Gap(9), style.Radius(s.d.Radius.SM), style.Align(style.Center))
	if active {
		row.Style(style.Background(s.col(p.AccentSoft)))
		bar := ui.Box().Style(style.Width(2), style.Height(14), style.Radius(1), style.Background(s.col(p.Accent)))
		_ = bar
	}
	row.Children(func() {
		color := s.col(p.Text2)
		if active {
			color = s.col(p.Accent)
		}
		s.icon(svg, 14, color)
		s.t("body", label, color).Style(style.Grow(1), style.SingleLine(true))
		if tail != "" {
			s.tn("numSm", tail, s.col(p.Text3))
		}
	})
}

// cToolbar is the 48 DIP page bar: title, search, and view controls.
func (s *scene) cToolbar(w float32) {
	p := s.p
	bar := ui.Row().Style(style.Width(style.Fill), style.Height(48), style.Padding(0, 20, 0, 20), style.Gap(10), style.Align(style.Center), style.Background(s.col(p.Surface)))
	bar.Children(func() {
		s.t("h1", "曲库", s.col(p.Text)).Style(style.SingleLine(true))
		s.tn("numSm", itoa(s.at.Total)+" 首 · "+itoa(s.at.AlbumCount)+" 张专辑", s.col(p.Text3)).Style(style.SingleLine(true))
		ui.Spacer()
		s.field("搜索曲库", 230, 28, "⌘K")
		s.button("排序：曲名", false, 28)
		s.button("筛选", false, 28)
		ui.Row().Style(style.Height(28), style.Padding(8, 2), style.Radius(s.d.Radius.SM), style.Background(s.col(p.SurfaceSunken)), style.Gap(2), style.Align(style.Center)).Children(func() {
			s.icon(glyphList, 14, s.col(p.Text2))
			s.icon(glyphGrid, 14, s.col(p.Text3))
		})
		s.button("添加目录", true, 28)
	})
	ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
}

// cLibrary: the dense table, with the inspector on the right.
func (s *scene) cLibrary() {
	s.cShell(func(w, h float32) {
		ui.Column().Style(style.Width(style.Fill), style.Height(h)).Children(func() {
			s.cToolbar(w)
			ui.Row().Style(style.Width(style.Fill), style.Grow(1)).Children(func() {
				table := ui.Column().Style(style.Grow(1), style.Height(style.Fill))
				table.Children(func() {
					s.cTableHeader()
					rows := []track{}
					for _, tr := range s.at.Tracks {
						if tr.Duration <= 0 {
							continue
						}
						if tr.Title == s.at.Now.Title && tr.Album == s.at.Now.Album {
							continue
						}
						rows = append(rows, tr)
						if len(rows) == 15 {
							break
						}
					}
					out := []track{rows[0], rows[1], s.at.Now}
					out = append(out, rows[2:]...)
					for i, tr := range out {
						playing := tr.Title == s.at.Now.Title && tr.Album == s.at.Now.Album
						s.cTableRow(tr, i+1, playing, i == 4)
					}
					ui.Spacer()
					ui.Row().Style(style.Width(style.Fill), style.Height(32), style.Padding(0, 20, 0, 20), style.Align(style.Center)).Children(func() {
						s.tn("numSm", "已加载 "+itoa(s.at.Total)+" / "+itoa(s.at.Total)+" 首", p3(s))
						ui.Spacer()
						s.tn("numSm", "⌘K 命令面板 · ↑↓ 选择 · ↵ 播放", p3(s))
					})
				})
				s.cInspector(w, h-48)
			})
		})
	})
}

func p3(s *scene) style.Color { return s.col(s.p.Text3) }

func (s *scene) cTableHeader() {
	p := s.p
	ui.Row().Style(style.Width(style.Fill), style.Height(26), style.Padding(0, 20, 0, 20), style.Align(style.Center)).Children(func() {
		ui.Box().Style(style.Width(26))
		s.t("overline", "曲名", s.col(p.Text3)).Style(style.Grow(1))
		s.t("overline", "艺术家", s.col(p.Text3)).Style(style.Width(120))
		s.t("overline", "专辑", s.col(p.Text3)).Style(style.Width(150))
		s.t("overline", "来源", s.col(p.Text3)).Style(style.Width(90))
		ui.Row().Style(style.Width(52), style.Justify(style.End)).Children(func() { s.t("overline", "时长", s.col(p.Text3)) })
		ui.Box().Style(style.Width(26))
	})
	ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
}

func (s *scene) cTableRow(tr track, index int, playing, selected bool) {
	p := s.p
	row := ui.Row().Style(style.Width(style.Fill), style.Height(s.d.Metric.Row), style.Padding(0, 20, 0, 20), style.Align(style.Center))
	switch {
	case playing:
		row.Style(style.Background(s.col(p.AccentSoft)), style.BorderWidth(0, 0, 0, 2), style.BorderColor(s.col(p.Accent)))
	case selected:
		row.Style(style.Background(s.col(p.SurfaceRaised)), style.BorderWidth(1), style.BorderColor(s.col(p.BorderStrong)))
	}
	row.Children(func() {
		ui.Row().Style(style.Width(26)).Children(func() { s.tn("numSm", itoa2(index), s.col(p.Text3)) })
		title := s.t("body", tr.Title, s.col(p.Text))
		if playing {
			title.Style(style.TextColor(s.col(p.Accent)))
		}
		title.Style(style.Grow(1), style.SingleLine(true))
		ui.Row().Style(style.Width(120)).Children(func() {
			s.t("small", tr.Artist, s.col(p.Text2)).Style(style.MaxWidth(118), style.SingleLine(true))
		})
		ui.Row().Style(style.Width(150)).Children(func() {
			s.t("small", tr.Album, s.col(p.Text3)).Style(style.MaxWidth(148), style.SingleLine(true))
		})
		ui.Row().Style(style.Width(90)).Children(func() {
			s.t("small", s.at.SourceName, s.col(p.Text3)).Style(style.MaxWidth(88), style.SingleLine(true))
		})
		ui.Row().Style(style.Width(52), style.Justify(style.End)).Children(func() {
			s.tn("numSm", fmtDuration(tr.Duration.Seconds()), s.col(p.Text3))
		})
		fav := ui.Box().Style(style.Width(26), style.Align(style.Center), style.Justify(style.Center))
		fav.Children(func() {
			if tr.Favorite || playing {
				s.icon(glyphHeartOn, 11, s.col(p.Accent))
				return
			}
			s.icon(glyphHeart, 11, s.col(p.Text3))
		})
	})
	ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border).Alpha(0.6)))
}

func (s *scene) cInspector(w, h float32) {
	p := s.p
	insp := ui.Column().Style(style.Width(280), style.Height(h), style.Padding(16, 16), style.Gap(0), style.Background(s.col(p.SurfaceSunken)), style.BorderColor(s.col(p.Border)), style.BorderWidth(0, 0, 0, 1))
	insp.Children(func() {
		ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
			s.t("overline", "正在播放", s.col(p.Text3))
			ui.Spacer()
			s.iconButton(22, glyphMore, s.col(p.Text3))
		})
		ui.Box().Style(style.Height(10))
		ui.Row().Style(style.Gap(10), style.Align(style.Center)).Children(func() {
			s.cover(s.at.Now.Cover, 52, 52, s.d.Radius.SM)
			ui.Column().Style(style.Gap(2), style.Grow(1)).Children(func() {
				s.t("body", s.at.Now.Title, s.col(p.Text)).Style(style.SingleLine(true))
				s.t("numSm", s.at.Now.Artist, s.col(p.Text3)).Style(style.SingleLine(true))
			})
			s.icon(glyphHeartOn, 12, s.col(p.Accent))
		})
		ui.Box().Style(style.Height(12))
		s.progress(248, 0.33, 3, 9)
		ui.Box().Style(style.Height(6))
		ui.Row().Style(style.Width(248)).Children(func() {
			s.tn("numSm", fmtDuration(float64(s.at.Position.Seconds())), s.col(p.Text3))
			ui.Spacer()
			s.tn("numSm", fmtDuration(s.at.Now.Duration.Seconds()), s.col(p.Text3))
		})
		ui.Box().Style(style.Height(10))
		ui.Row().Style(style.Width(248), style.Gap(8), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
			s.iconButton(24, glyphShuffle, s.col(p.Text3))
			s.transportButton(24, glyphPrev, s.col(p.Text))
			s.playButton(32, true)
			s.transportButton(24, glyphNext, s.col(p.Text))
			s.iconButton(24, glyphRepeat, s.col(p.Text3))
		})
		ui.Box().Style(style.Height(14))
		ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
		ui.Box().Style(style.Height(12))
		ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
			s.t("overline", "接下来", s.col(p.Text3))
			ui.Spacer()
			s.tn("numSm", "共 24 首", s.col(p.Text3))
		})
		ui.Box().Style(style.Height(4))
		for i := 1; i < 6; i++ {
			q := s.at.Queue[i]
			row := ui.Row().Style(style.Width(style.Fill), style.Height(28), style.Gap(8), style.Align(style.Center))
			row.Children(func() {
				s.tn("numSm", itoa2(i+1), s.col(p.Text3)).Style(style.Width(16))
				s.t("small", q.Title, s.col(p.Text2)).Style(style.Grow(1), style.SingleLine(true))
				s.tn("numSm", fmtDuration(q.Duration.Seconds()), s.col(p.Text3))
			})
		}
		ui.Box().Style(style.Height(14))
		ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
		ui.Box().Style(style.Height(12))
		s.t("overline", "音频", s.col(p.Text3))
		ui.Box().Style(style.Height(6))
		for _, row := range [][2]string{
			{"格式", valueOr(s.at.Now.Format, "—")},
			{"比特率", bitrate(s.at.Now.Bitrate)},
			{"采样率", sampleRate(s.at.Now.SampleRate)},
			{"文件大小", kmb(s.at.Now.Size)},
		} {
			ui.Row().Style(style.Width(style.Fill), style.Height(24), style.Align(style.Center)).Children(func() {
				s.t("numSm", row[0], s.col(p.Text3))
				ui.Spacer()
				s.tn("numSm", row[1], s.col(p.Text2))
			})
		}
	})
}

// cTransport is the 56 DIP bar across the whole window.
func (s *scene) cTransport(w float32) {
	p := s.p
	bar := ui.Row().Style(style.Width(w), style.Height(s.d.Metric.Transport), style.Padding(0, 16, 0, 16), style.Gap(16), style.Align(style.Center), style.Background(s.col(p.SurfaceRaised)), style.BorderColor(s.col(p.Border)), style.BorderWidth(1, 0, 0, 0))
	bar.Children(func() {
		ui.Row().Style(style.Width(300), style.Gap(10), style.Align(style.Center)).Children(func() {
			s.cover(s.at.Now.Cover, 36, 36, s.d.Radius.XS)
			ui.Column().Style(style.Gap(1)).Children(func() {
				s.t("label", s.at.Now.Title, s.col(p.Text)).Style(style.SingleLine(true))
				s.t("numSm", s.at.Now.Artist, s.col(p.Text3)).Style(style.SingleLine(true))
			})
			s.icon(glyphHeartOn, 12, s.col(p.Accent))
		})
		ui.Spacer()
		ui.Row().Style(style.Gap(6), style.Align(style.Center)).Children(func() {
			s.iconButton(24, glyphShuffle, s.col(p.Text3))
			s.transportButton(26, glyphPrev, s.col(p.Text))
			s.playButton(34, true)
			s.transportButton(26, glyphNext, s.col(p.Text))
			s.iconButton(24, glyphRepeat, s.col(p.Text3))
		})
		ui.Box().Style(style.Width(10))
		s.tn("numSm", fmtDuration(float64(s.at.Position.Seconds())), s.col(p.Text3))
		s.progress(230, 0.33, 3, 8)
		s.tn("numSm", fmtDuration(s.at.Now.Duration.Seconds()), s.col(p.Text3))
		ui.Spacer()
		s.iconButton(24, glyphLyrics, s.col(p.Text3))
		s.iconButton(24, glyphQueue, s.col(p.Text3))
		s.icon(glyphVolume, 13, s.col(p.Text3))
		s.progress(72, 0.8, 3, 8)
	})
}

// cStage: cover and technical facts on the left, lyrics in the middle, queue on
// the right; no global transport, the page owns its controls.
func (s *scene) cStage() {
	p := s.p
	ui.Column().Style(style.Width(style.Fill), style.Height(style.Fill)).Children(func() {
		ui.Row().Style(style.Width(style.Fill), style.Height(44), style.Padding(0, 20, 0, 20), style.Gap(12), style.Align(style.Center), style.Background(s.col(p.Surface))).Children(func() {
			s.iconButton(24, glyphBack, s.col(p.Text2))
			s.t("overline", "正在播放", s.col(p.Text3))
			ui.Spacer()
			s.iconButton(24, glyphHeartOn, s.col(p.Accent))
			s.iconButton(24, glyphMore, s.col(p.Text3))
			s.iconButton(24, glyphClose, s.col(p.Text3))
		})
		ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
		ui.Row().Style(style.Width(style.Fill), style.Grow(1)).Children(func() {
			// Left: cover + facts.
			left := ui.Column().Style(style.Width(392), style.Height(style.Fill), style.Padding(36, 32), style.Gap(0), style.BorderColor(s.col(p.Border)), style.BorderWidth(0, 1, 0, 0))
			left.Children(func() {
				cover := s.cover(s.at.Now.Cover, 328, 328, s.d.Radius.SM)
				cover.Style(style.Shadow(style.BoxShadow{X: 0, Y: 18, Blur: 40, Spread: -18, Color: style.RGBA(0, 0, 0, 90)}))
				_ = cover
				ui.Box().Style(style.Height(22))
				s.t("display", s.at.Now.Title, s.col(p.Text)).Style(style.SingleLine(true))
				ui.Box().Style(style.Height(6))
				s.t("body", s.at.Now.Artist, s.col(p.Text2))
				ui.Box().Style(style.Height(4))
				meta := s.at.Now.Album
				if s.at.Now.Year > 0 {
					meta += " · " + itoa(s.at.Now.Year)
				}
				s.t("numSm", meta, s.col(p.Text3)).Style(style.SingleLine(true))
				ui.Box().Style(style.Height(20))
				s.progress(328, 0.33, 3, 11)
				ui.Box().Style(style.Height(6))
				ui.Row().Style(style.Width(328)).Children(func() {
					s.tn("numSm", fmtDuration(float64(s.at.Position.Seconds())), s.col(p.Text3))
					ui.Spacer()
					s.tn("numSm", fmtDuration(s.at.Now.Duration.Seconds()), s.col(p.Text3))
				})
				ui.Box().Style(style.Height(14))
				ui.Row().Style(style.Width(328), style.Gap(10), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
					s.transportButton(26, glyphShuffle, s.col(p.Text3))
					s.transportButton(28, glyphPrev, s.col(p.Text))
					s.playButton(40, true)
					s.transportButton(28, glyphNext, s.col(p.Text))
					s.transportButton(26, glyphRepeat, s.col(p.Text3))
				})
				ui.Spacer()
				ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
				ui.Box().Style(style.Height(10))
				for _, row := range [][2]string{
					{"格式", valueOr(s.at.Now.Format, "—")},
					{"比特率", bitrate(s.at.Now.Bitrate)},
					{"采样率", sampleRate(s.at.Now.SampleRate)},
					{"大小", kmb(s.at.Now.Size)},
				} {
					ui.Row().Style(style.Width(style.Fill), style.Height(22), style.Align(style.Center)).Children(func() {
						s.t("numSm", row[0], s.col(p.Text3))
						ui.Spacer()
						s.tn("numSm", row[1], s.col(p.Text2))
					})
				}
			})
			// Middle: lyrics.
			lyrics := ui.Column().Style(style.Grow(1), style.Height(style.Fill), style.Padding(36, 32), style.Gap(0), style.BorderColor(s.col(p.Border)), style.BorderWidth(0, 1, 0, 0))
			lyrics.Children(func() {
				ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
					s.t("h2", "歌词", s.col(p.Text))
					ui.Spacer()
					s.t("numSm", "行级 LRC", s.col(p.Text3))
				})
				ui.Box().Style(style.Height(18))
				active := s.at.activeLyric()
				first := max(0, active-4)
				last := min(len(s.at.Lyrics), active+6)
				for i := first; i < last; i++ {
					line := s.at.Lyrics[i]
					if i == active {
						row := ui.Row().Style(style.Width(style.Fill), style.Gap(12), style.Align(style.Center), style.Padding(4, 0, 4, 0))
						row.Children(func() {
							ui.Box().Style(style.Width(2), style.Height(22), style.Radius(1), style.Background(s.col(p.Accent)))
							s.t("lyricActive", line.Text, s.col(p.Accent)).Style(style.SingleLine(true))
						})
						ui.Box().Style(style.Height(6))
						continue
					}
					ui.Box().Style(style.Height(10))
					color := s.col(p.Text3)
					if i < active {
						color = s.col(p.Text3).Alpha(0.7)
					}
					s.t("lyric", line.Text, color).Style(style.SingleLine(true))
				}
			})
			// Right: queue.
			right := ui.Column().Style(style.Width(300), style.Height(style.Fill), style.Padding(16, 16), style.Gap(0))
			right.Children(func() {
				ui.Row().Style(style.Width(style.Fill), style.Align(style.Center)).Children(func() {
					s.t("overline", "接下来", s.col(p.Text3))
					ui.Spacer()
					s.tn("numSm", "共 24 首", s.col(p.Text3))
				})
				ui.Box().Style(style.Height(8))
				for i := 1; i < min(11, len(s.at.Queue)); i++ {
					q := s.at.Queue[i]
					row := ui.Row().Style(style.Width(style.Fill), style.Height(28), style.Gap(8), style.Align(style.Center))
					if i == 1 {
						row.Style(style.Background(s.col(p.AccentSoft)))
					}
					row.Children(func() {
						s.tn("numSm", itoa2(i+1), s.col(p.Text3)).Style(style.Width(16))
						s.t("small", q.Title, s.col(p.Text2)).Style(style.Grow(1), style.SingleLine(true))
						s.tn("numSm", fmtDuration(q.Duration.Seconds()), s.col(p.Text3))
					})
				}
				ui.Spacer()
				ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
				ui.Box().Style(style.Height(10))
				s.t("overline", "操作", s.col(p.Text3))
				ui.Box().Style(style.Height(6))
				for _, hint := range []string{"Space 播放 / 暂停", "← → 快退快进 5 秒", "Esc 关闭舞台"} {
					ui.Row().Style(style.Width(style.Fill), style.Height(22)).Children(func() {
						s.t("numSm", hint, s.col(p.Text3))
					})
				}
			})
		})
	})
}

func surfaceOf(s *scene) style.Color { return s.col(s.p.Surface) }

// cSources: a table of sources and the three ways to add one, no cards.
func (s *scene) cSources() {
	s.cShell(func(w, h float32) {
		p := s.p
		label, warning, detail, when := s.syncState()
		statusColor := p.Success
		if warning {
			statusColor = p.Warning
		}
		ui.Column().Style(style.Width(style.Fill), style.Height(h)).Children(func() {
			ui.Row().Style(style.Width(style.Fill), style.Height(48), style.Padding(0, 20, 0, 20), style.Gap(10), style.Align(style.Center), style.Background(surfaceOf(s))).Children(func() {
				s.t("h1", "来源", s.col(p.Text)).Style(style.SingleLine(true))
				s.tn("numSm", "1 个来源 · "+itoa(s.at.Total)+" 首 · 最近同步 "+when, s.col(p.Text3)).Style(style.SingleLine(true))
				ui.Spacer()
				s.button("添加来源", true, 28)
			})
			ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
			ui.Row().Style(style.Width(style.Fill), style.Height(26), style.Padding(0, 20, 0, 20), style.Align(style.Center)).Children(func() {
				s.t("overline", "名称", s.col(p.Text3)).Style(style.Grow(1))
				s.t("overline", "类型", s.col(p.Text3)).Style(style.Width(110))
				s.t("overline", "曲目", s.col(p.Text3)).Style(style.Width(70))
				s.t("overline", "上次同步", s.col(p.Text3)).Style(style.Width(150))
				s.t("overline", "状态", s.col(p.Text3)).Style(style.Width(90))
				ui.Box().Style(style.Width(150))
			})
			ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
			row := ui.Row().Style(style.Width(style.Fill), style.Height(44), style.Padding(0, 20, 0, 20), style.Align(style.Center))
			row.Children(func() {
				ui.Row().Style(style.Grow(1), style.Gap(10), style.Align(style.Center)).Children(func() {
					s.icon(glyphFolder, 14, s.col(p.Text2))
					s.t("body", s.at.SourceName, s.col(p.Text))
				})
				ui.Row().Style(style.Width(110)).Children(func() { s.t("small", "夸克网盘", s.col(p.Text2)) })
				ui.Row().Style(style.Width(70)).Children(func() { s.tn("numSm", itoa(s.at.Total), s.col(p.Text2)) })
				ui.Row().Style(style.Width(150)).Children(func() { s.tn("numSm", when, s.col(p.Text3)) })
				ui.Row().Style(style.Width(120), style.Gap(6), style.Align(style.Center)).Children(func() {
					ui.Box().Style(style.Width(6), style.Height(6), style.Radius(3), style.Background(s.col(statusColor)))
					s.t("small", label, s.col(p.Text2)).Style(style.SingleLine(true))
				})
				ui.Row().Style(style.Width(150), style.Gap(6)).Children(func() {
					s.button("立即同步", false, 24)
					s.iconButton(24, glyphMore, s.col(p.Text3))
				})
			})
			ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
			ui.Box().Style(style.Height(26))
			ui.Row().Style(style.Padding(0, 20, 0, 20)).Children(func() { s.t("overline", "添加来源", s.col(p.Text3)) })
			ui.Box().Style(style.Height(4))
			for _, kind := range []struct{ name, note string }{
				{"本地目录", "扫描磁盘上的音乐文件；不复制、不改名。"},
				{"WebDAV", "坚果云、NAS 等标准协议；用户名与密码存在钥匙串。"},
				{"夸克网盘", "扫码登录，直链播放；过期时自动刷新一次。"},
			} {
				kind := kind
				row := ui.Row().Style(style.Width(style.Fill), style.Height(44), style.Padding(0, 20, 0, 20), style.Gap(12), style.Align(style.Center))
				row.Children(func() {
					s.t("small", kind.name, s.col(p.Text)).Style(style.Width(110))
					s.t("numSm", kind.note, s.col(p.Text3)).Style(style.Grow(1), style.SingleLine(true))
					s.button("添加", false, 24)
				})
				ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(p.Border)))
			}
			ui.Spacer()
			ui.Column().Style(style.Padding(14, 20, 14, 20), style.Gap(4)).Children(func() {
				ui.Row().Style(style.Gap(16)).Children(func() {
					s.t("numSm", "凭据只保存在系统钥匙串，不写入曲库。", s.col(p.Text3))
					s.t("numSm", "同步可随时取消，已扫描的曲目会保留。", s.col(p.Text3))
				})
				if detail != "" {
					s.t("numSm", "本次同步："+detail, s.col(p.Warning)).Style(style.SingleLine(true))
				}
			})
		})
	})
}

// cSettings: a two-pane form: section list on the left, dense rows on the right.
func (s *scene) cSettings() {
	s.cShell(func(w, h float32) {
		ui.Column().Style(style.Width(style.Fill), style.Height(h)).Children(func() {
			ui.Row().Style(style.Width(style.Fill), style.Height(48), style.Padding(0, 20, 0, 20), style.Align(style.Center), style.Background(s.col(s.p.Surface))).Children(func() {
				s.t("h1", "设置", s.col(s.p.Text))
				ui.Spacer()
				s.tn("numSm", "改动会立即保存", s.col(s.p.Text3))
			})
			ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(s.p.Border)))
			ui.Row().Style(style.Width(style.Fill), style.Grow(1)).Children(func() {
				nav := ui.Column().Style(style.Width(168), style.Height(style.Fill), style.Padding(10, 10), style.Gap(1), style.BorderColor(s.col(s.p.Border)), style.BorderWidth(0, 1, 0, 0))
				nav.Children(func() {
					for i, item := range []string{"外观", "播放", "音乐库", "元数据", "来源", "数据", "关于"} {
						i, item := i, item
						row := ui.Row().Style(style.Width(style.Fill), style.Height(30), style.Padding(0, 8, 0, 8), style.Gap(8), style.Radius(s.d.Radius.SM), style.Align(style.Center))
						if i == 5 {
							row.Style(style.Background(s.col(s.p.AccentSoft)), style.BorderWidth(0, 0, 0, 2), style.BorderColor(s.col(s.p.Accent)))
						}
						row.Children(func() {
							color := s.col(s.p.Text2)
							if i == 5 {
								color = s.col(s.p.Accent)
							}
							s.t("body", item, color).Style(style.Grow(1))
							s.tn("numSm", "", s.col(s.p.Text3))
						})
					}
				})
				content := ui.Column().Style(style.Grow(1), style.Height(style.Fill), style.Padding(20, 24), style.Gap(0))
				content.Children(func() {
					// 外观
					s.t("h2", "外观", s.col(s.p.Text))
					ui.Box().Style(style.Height(8))
					s.cSettingRow("主题模式", "", func() {
						s.segmented([]string{"跟随系统", "浅色", "深色"}, 0, 26)
					})
					s.cSettingRow("界面密度", "", func() {
						s.segmented([]string{"舒适", "紧凑"}, 0, 26)
					})
					s.cSettingRow("封面动态取色", "开", func() { s.toggle(true) })
					ui.Box().Style(style.Height(20))
					// 数据
					s.t("h2", "数据", s.col(s.p.Text))
					ui.Box().Style(style.Height(8))
					for _, row := range [][2]string{
						{"库文件", s.shortPath(s.at.DataDir + "/library.sqlite")},
						{"库大小", kmb(s.at.LibrarySize)},
						{"音轨", itoa(s.at.Total) + " 首 · " + itoa(s.at.AlbumCount) + " 张专辑 · " + itoa(s.at.ArtistCount) + " 位艺术家"},
						{"封面缓存", itoa(s.at.CoverCount) + " 个文件"},
						{"内核数据", appVersion + " · schema 2"},
					} {
						ui.Row().Style(style.Width(style.Fill), style.Height(34), style.Gap(20), style.Align(style.Center)).Children(func() {
							s.t("small", row[0], s.col(s.p.Text3)).Style(style.Width(120))
							s.tn("numSm", row[1], s.col(s.p.Text2)).Style(style.Grow(1), style.SingleLine(true))
						})
						ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(s.p.Border)))
					}
					ui.Box().Style(style.Height(14))
					ui.Row().Style(style.Gap(8)).Children(func() {
						s.button("立即备份", false, 28)
						s.button("显示所在文件夹", false, 28)
					})
					ui.Box().Style(style.Height(14))
					s.t("numSm", "只读模式打开时，设置不会写盘；本次以读写打开。", s.col(s.p.Text3))
				})
			})
		})
	})
}

func (s *scene) cSettingRow(label, value string, control func()) {
	row := ui.Row().Style(style.Width(style.Fill), style.Height(38), style.Gap(20), style.Align(style.Center))
	row.Children(func() {
		s.t("small", label, s.col(s.p.Text2)).Style(style.Width(140))
		s.tn("numSm", value, s.col(s.p.Text3))
		ui.Spacer()
		control()
	})
	ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(s.col(s.p.Border)))
}

// shortPath trims a home directory path to ~/… for the technical rows.
func (s *scene) shortPath(path string) string {
	home, err := os.UserHomeDir()
	if err == nil && len(path) > len(home) && path[:len(home)] == home {
		return "~" + path[len(home):]
	}
	return path
}

func valueOr(v, fallback string) string {
	if v == "" {
		return fallback
	}
	return v
}

func bitrate(kbps int) string {
	if kbps <= 0 {
		return "—"
	}
	return itoa(kbps) + " kbps"
}

func sampleRate(hz int) string {
	if hz <= 0 {
		return "—"
	}
	return fmt.Sprintf("%.1f kHz", float64(hz)/1000)
}

func itoa2(n int) string {
	if n < 10 {
		return "0" + itoa(n)
	}
	return itoa(n)
}
