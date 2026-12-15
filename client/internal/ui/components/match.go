package components

import (
	"fmt"
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"
	"strings"
	"time"

	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// MatchDialog is the manual-match sheet (plan §6 M5 item 2): the sources'
// candidates, the fields the write-back will use, and the apply button.
func MatchDialog(d Design, s *model.State) {
	d.Overlay(s.MatchOpenSignal(), s.CloseMatch, func() {
		match := s.Match()
		panel := ui.Column().Style(
			style.Width(840),
			style.MaxHeight(580),
			style.Radius(d.Radius(tokens.RadiusXL)),
			style.BorderWidth(1),
			style.BorderColor(d.P.Border),
			style.Padding(tokens.Space20),
			style.Gap(tokens.Space8),
		).Material(d.RegularGlass())

		panel.Children(func() {
			ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
				ui.Column().Style(style.Grow(1), style.Gap(2)).Children(func() {
					d.Text(tokens.H3, "匹配歌曲与歌词").Style(style.TextColor(d.P.TextPrimary))
					ui.Text(func() string {
						_ = s.OverlayVersion()
						return "原值：" + match.Track.Title
					}).Style(style.FontSize(13), style.TextColor(d.P.TextTertiary), style.SingleLine(true))
				})
				d.Button("关闭").OnClick(s.CloseMatch)
			})

			ui.Row().Style(style.Gap(tokens.Space8)).Children(func() {
				matchField(d, "标题", "title", &match.Title, s.OverlayVersion)
				matchField(d, "艺术家", "artist", &match.Artist, s.OverlayVersion)
				matchField(d, "专辑", "album", &match.Album, s.OverlayVersion)
			})
			ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
				d.Text(tokens.Small, "采用会同步预览歌词，也可单独换词。").Style(style.TextColor(d.P.TextTertiary))
				ui.Spacer()
				d.Button("独立搜词 / 导入").Disabled(func() bool {
					_ = s.OverlayVersion()
					return match.Busy
				}).OnClick(func() {
					track := match.Track
					track.Title, track.Artist, track.Album = match.Title, match.Artist, match.Album
					s.OpenLyricSearch(track)
				})
				d.Button("AI 识别").Disabled(func() bool {
					_ = s.OverlayVersion()
					return match.Loading || match.Busy || match.AIWorking
				}).OnClick(s.RecognizeMatchAI)
				d.Button("重新搜索").Disabled(func() bool {
					_ = s.OverlayVersion()
					return match.Loading || match.Busy || match.AIWorking
				}).OnClick(s.SearchMatch)
			})

			ui.Dynamic(func() {
				_ = s.OverlayVersion()
				if suggestion := match.AISuggestion; suggestion != nil {
					ui.Column().Style(style.Gap(4)).Children(func() {
						d.Text(tokens.Small, "AI 建议（尚未写入）："+suggestion.Title+" / "+suggestion.Artist+" / "+suggestion.Album).Style(style.TextColor(d.P.TextSecondary))
						d.Button("采用建议并搜索").Disabled(match.Loading || match.Busy || match.AIWorking).OnClick(s.UseAIRecognition)
					})
				}

				ui.Row().Style(style.Width(style.Fill), style.Gap(16), style.Height(250)).Children(func() {
					ui.Column().Style(style.Width(470), style.Gap(6)).Children(func() {
						status := fmt.Sprintf("候选歌曲 · %d", len(match.Candidates))
						if match.Loading {
							status = "正在搜索…"
						} else if match.Error != "" {
							status = match.Error
						}
						d.Text(tokens.Caption, status).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
						ui.ScrollView().Style(style.Height(222)).Children(func() {
							ui.Column().Style(style.Gap(2)).Children(func() {
								for i, hit := range match.Candidates {
									bg := style.Hover(style.Background(d.P.Hover))
									if i == match.Selected {
										bg = style.Background(d.P.Selected)
									}
									ui.Row().Style(style.Width(style.Fill), style.Align(style.Center), style.Gap(6), style.Padding(6), style.Radius(d.Radius(tokens.RadiusSM)), bg).Children(func() {
										ui.Column().Style(style.Grow(1), style.MinWidth(0), style.Cursor(style.CursorPointer)).OnClick(func() { s.UseMatchCandidate(i) }).Children(func() {
											d.Text(tokens.Caption, hit.Title+" · "+hit.Artist).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
											detail := providerLabel(hit.Provider)
											if hit.Duration > 0 {
												detail += " · " + model.FormatDuration(hit.Duration)
												if match.Track.Duration > 0 {
													detail += fmt.Sprintf(" (%+.1fs)", float64(hit.Duration-match.Track.Duration)/float64(time.Second))
												}
											}
											if hit.Duration > 0 && match.Track.Duration > 0 && (hit.Duration-match.Track.Duration).Abs() > 5*time.Second {
												detail += " · 时长不同"
											} else if hit.Score >= 220 {
												detail += " · 高匹配"
											} else if hit.Score >= 180 {
												detail += " · 较匹配"
											} else {
												detail += " · 待核对"
											}
											if hit.CoverURL != "" {
												detail += " · 有封面"
											}
											d.Text(tokens.Label, detail).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
											if hit.Album != "" {
												d.Text(tokens.Label, hit.Album).Style(style.TextColor(d.P.TextTertiary), style.SingleLine(true))
											}
										})
										d.Button("采用").Disabled(match.Busy).OnClick(func() { s.UseMatchCandidate(i) })
										d.Button("只选歌词").Disabled(match.Busy).OnClick(func() { s.PreviewLyricsOnly(i) })
									})
								}
							})
						})
					})
					ui.Column().Style(style.Grow(1), style.MinWidth(0), style.Gap(8)).Children(func() {
						ui.Row().Style(style.Align(style.Center), style.Gap(8)).Children(func() {
							if match.CoverName != "" {
								Cover(d, s, match.CoverName, 48, d.Radius(tokens.RadiusSM))
							}
							ui.Column().Style(style.Grow(1), style.MinWidth(0)).Children(func() {
								heading := "歌词预览"
								if match.LyricIndex >= 0 && match.LyricIndex < len(match.Candidates) {
									h := match.Candidates[match.LyricIndex]
									heading = providerLabel(h.Provider)
									if match.Preview != "" {
										if model.ParseLRC(match.Preview).Synced {
											heading += " · 逐行 LRC"
										} else {
											heading += " · 纯文本"
										}
									}
									d.Text(tokens.Caption, h.Title+" · "+h.Artist).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
								}
								d.Text(tokens.Caption, heading).Style(style.TextColor(d.P.TextSecondary))
							})
						})
						preview := match.PreviewMessage
						if match.Preview != "" {
							preview = match.Preview
						}
						if preview == "" {
							preview = "选择左侧歌曲，预览对应版本的歌词。"
						}
						ui.ScrollView().Style(style.Height(188)).Children(func() {
							ui.Text(preview).Style(style.FontSize(14), style.LineHeight(1.6), style.Wrap(true), style.TextColor(d.P.TextPrimary))
						})
					})
				})
				if match.Message != "" {
					d.Text(tokens.Small, match.Message).Style(style.TextColor(d.P.TextSecondary))
				}
			})

			ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
				ifExisting := func() string {
					_ = s.OverlayVersion()
					if match.Track.Lyrics != "" {
						return "更新歌词会替换已有歌词"
					}
					return "仅保存选定内容"
				}
				ui.Text(ifExisting).Style(style.FontSize(12), style.TextColor(d.P.TextSecondary))
				ui.Spacer()
				blocked := func() bool { _ = s.OverlayVersion(); return match.Busy || match.Loading || match.AIWorking }
				noLyrics := func() bool { return blocked() || match.Previewing || strings.TrimSpace(match.Preview) == "" }
				d.Button("仅更新歌曲信息").Disabled(blocked).OnClick(s.ApplyMatch)
				d.Button("仅更新歌词").Disabled(noLyrics).OnClick(s.ApplyMatchLyrics)
				d.PrimaryButton("全部应用").Disabled(noLyrics).OnClick(s.ApplyBoth)
			})
		})
	})
}

func matchField(d Design, label, placeholder string, value *string, sync func() uint64) {
	sig := BindString(value, sync)
	ui.Column().Style(style.Grow(1), style.Gap(4)).Children(func() {
		d.Text(tokens.Overline, label).Style(style.TextColor(d.P.TextTertiary))
		ui.TextInput(sig).Placeholder(placeholder).OnChange(func() {
			*value = sig.Peek()
		}).Label(label).Style(style.Width(style.Fill))
	})
}

// providerLabel is the source's Chinese name for the tag.
func providerLabel(provider string) string {
	switch provider {
	case "kugou":
		return "酷狗"
	case "qqmusic":
		return "QQ 音乐"
	case "netease":
		return "网易云"
	case "itunes":
		return "iTunes"
	case "lrclib":
		return "LRCLIB"
	case "ai":
		return "AI"
	default:
		return provider
	}
}

// ProviderLabel is the exported form for the settings page.
func ProviderLabel(provider string) string { return providerLabel(provider) }
