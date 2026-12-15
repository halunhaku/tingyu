package components

import (
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

func LyricSearchDialog(d Design, s *model.State) {
	d.Overlay(s.LyricSearchOpenSignal(), s.CloseLyricSearch, func() {
		v := s.LyricSearch()
		textSig := BindString(&v.Text, s.OverlayVersion)
		ui.Column().Style(
			style.Width(720),
			style.MaxHeight(680),
			style.Radius(d.Radius(tokens.RadiusXL)),
			style.BorderWidth(1),
			style.BorderColor(d.P.Border),
			style.Padding(tokens.Space16),
			style.Gap(tokens.Space8),
		).Material(d.RegularGlass()).Children(func() {
			ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
				d.Text(tokens.H3, "搜索歌词").Style(style.TextColor(d.P.TextPrimary))
				ui.Spacer()
				d.Button("关闭歌词窗口").OnClick(s.CloseLyricSearch)
			})
			ui.Text(func() string {
				_ = s.OverlayVersion()
				return "目标歌曲：" + v.Track.Title + " · " + v.Track.Artist
			}).Style(style.FontSize(13), style.TextColor(d.P.TextSecondary))
			ui.ScrollView().Style(style.Height(460)).Children(func() {
				ui.Column().Style(style.Width(style.Fill), style.Gap(tokens.Space8)).Children(func() {
					ui.Row().Style(style.Gap(tokens.Space8)).Children(func() {
						matchField(d, "搜索歌名", "歌名", &v.Title, s.OverlayVersion)
						matchField(d, "搜索歌手", "歌手", &v.Artist, s.OverlayVersion)
						matchField(d, "搜索专辑", "可留空", &v.Album, s.OverlayVersion)
					})
					ui.Row().Style(style.Gap(tokens.Space8), style.Wrap(true)).Children(func() {
						d.Button("重新搜索歌词").Disabled(func() bool {
							_ = s.OverlayVersion()
							return v.Searching || v.Loading || v.Saving
						}).OnClick(s.SearchLyrics)
						d.Button("导入 LRC / TXT").Disabled(func() bool {
							_ = s.OverlayVersion()
							return v.Loading || v.Saving
						}).OnClick(s.ImportLyrics)
						ui.Show(func() bool {
							_ = s.OverlayVersion()
							return v.Searching || v.Loading
						}, func() {
							ui.Spinner()
						})
					})
					ui.Dynamic(func() {
						_ = s.OverlayVersion()
						if v.Message != "" {
							d.Text(tokens.Small, v.Message).Style(style.TextColor(d.P.TextSecondary))
						}
						if len(v.Candidates) > 0 {
							ui.ScrollView().Style(style.Height(140)).Children(func() {
								ui.Column().Style(style.Width(style.Fill), style.Gap(3)).Children(func() {
									for i, hit := range v.Candidates {
										i, hit := i, hit
										ui.Row().Style(style.Width(style.Fill), style.Gap(tokens.Space8), style.Padding(4)).Children(func() {
											d.Tag(providerLabel(hit.Candidate.Provider))
											ui.Column().Style(style.Grow(1), style.Gap(2)).Children(func() {
												d.Text(tokens.Small, hit.Candidate.Title+" · "+hit.Candidate.Artist).Style(style.TextColor(d.P.TextPrimary))
												detail := hit.Candidate.Album
												if hit.Candidate.Duration > 0 {
													detail += " · " + model.FormatDuration(hit.Candidate.Duration)
												}
												d.Text(tokens.Small, detail+" · "+hit.Note).Style(style.TextColor(d.P.TextTertiary))
											})
											label := "预览歌词"
											if v.Selected == i {
												label = "已选候选"
											}
											d.Button(label).Disabled(v.Loading || v.Saving).OnClick(func() {
												s.PreviewLyricCandidate(i)
											})
										})
									}
								})
							})
						}
					})
					d.Text(tokens.Small, "歌词预览 / 粘贴编辑（带时间戳会同步高亮，纯文本可直接显示）").Style(style.TextColor(d.P.TextTertiary))
					ui.TextArea(textSig).Placeholder("可在这里粘贴 LRC 或纯文本歌词").OnChange(func() {
						v.Text = textSig.Peek()
					}).Label("歌词内容").Style(style.Width(style.Fill), style.Height(160)).Disabled(func() bool {
						_ = s.OverlayVersion()
						return v.Loading || v.Saving
					})
				})
			})
			ui.Row().Style(style.Gap(tokens.Space8), style.Align(style.Center)).Children(func() {
				d.Text(tokens.Small, "仅保存歌词；已有歌词将被替换，音乐文件不变。").Style(style.TextColor(d.P.TextTertiary))
				ui.Spacer()
				d.PrimaryButton("保存歌词").Disabled(func() bool {
					_ = s.OverlayVersion()
					return v.Loading || v.Saving
				}).OnClick(s.SaveLyrics)
			})
		})
	})
}
