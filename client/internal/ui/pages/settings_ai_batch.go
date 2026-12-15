package pages

import (
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

func batchAISettings(d components.Design, s *model.State) {
	scopeInit, _ := s.Transient("aiBatchScope").(string)
	if scopeInit == "" {
		scopeInit = "全部信息不完整的歌曲"
	}
	scopeSig := ui.NewSignal(scopeInit)

	ui.Column().Style(style.Width(style.Fill), style.Gap(tokens.Space8)).Children(func() {
		d.Text(tokens.Body, "批量 AI 识别").Style(style.TextColor(d.P.TextPrimary))
		d.Text(tokens.Small, "默认识别缺歌手、专辑、封面或歌词的歌曲。先查看建议，可取消勾选；确认后才搜索并写回。会调用已保存的 AI 服务，可能产生费用；AI 不生成歌词。").Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))

		ui.Row().Style(style.Gap(tokens.Space8), style.Wrap(true)).Children(func() {
			ui.Select(scopeSig, []string{"全部信息不完整的歌曲", "仅歌手或专辑缺失的歌曲"}).
				Label("批量识别范围").
				Disabled(func() bool {
					_ = s.DataVersion()
					return s.AIBatch().Running
				}).
				OnChange(func() {
					s.SetTransient("aiBatchScope", scopeSig.Peek())
				})
			d.Button("开始批量 AI 识别").Disabled(func() bool {
				_ = s.DataVersion()
				return s.AIBatch().Running
			}).OnClick(func() {
				s.BeginAIBatch(scopeSig.Peek() == "仅歌手或专辑缺失的歌曲")
			})
			ui.Show(func() bool {
				_ = s.DataVersion()
				return s.AIBatch().Running
			}, func() {
				d.Button("取消批量 AI").OnClick(s.CancelBatchAI)
			})
		})

		ui.Dynamic(func() {
			_ = s.DataVersion()
			v := s.AIBatch()
			if v.Message != "" {
				d.Text(tokens.Small, v.Message).Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
			}
			if v.Total > 0 {
				d.Textf(tokens.Small, "进度 %d / %d", v.Done, v.Total).Style(style.TextColor(d.P.TextTertiary))
			}
			if len(v.Rows) > 0 {
				ui.ScrollView().Style(style.Height(280)).Children(func() {
					ui.Column().Style(style.Width(style.Fill), style.Gap(tokens.Space8)).Children(func() {
						for i := range v.Rows {
							row := &v.Rows[i]
							checkedSig := ui.NewSignal(row.Selected)
							ui.Column().Style(style.Width(style.Fill), style.Gap(3)).Children(func() {
								ui.Row().Style(style.Gap(tokens.Space8)).Children(func() {
									ui.Checkbox(checkedSig, "采用建议").
										Disabled(v.Running || row.Suggestion.Title == "" || row.Status != "待确认").
										OnChange(func() {
											row.Selected = checkedSig.Peek()
											s.BumpData()
										})
									d.Text(tokens.Small, row.Track.Title).Style(style.TextColor(d.P.TextPrimary), style.Wrap(true))
								})
								d.Text(tokens.Small, "原信息："+row.Track.Artist+" / "+row.Track.Album).Style(style.TextColor(d.P.TextTertiary), style.Wrap(true))
								if row.Suggestion.Title != "" {
									d.Text(tokens.Small, "AI 建议："+row.Suggestion.Title+" / "+row.Suggestion.Artist+" / "+row.Suggestion.Album).Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
								}
								d.Text(tokens.Small, row.Status).Style(style.TextColor(d.P.TextTertiary), style.Wrap(true))
							})
						}
					})
				})
				count := 0
				for _, r := range v.Rows {
					if r.Selected && r.Status == "待确认" {
						count++
					}
				}
				ui.Row().Style(style.Gap(tokens.Space8), style.Wrap(true)).Children(func() {
					d.Button("全选建议").Disabled(v.Running).OnClick(func() {
						for i := range v.Rows {
							v.Rows[i].Selected = v.Rows[i].Suggestion.Title != "" && v.Rows[i].Status == "待确认"
						}
						s.BumpData()
					})
					d.Button("取消全选").Disabled(v.Running).OnClick(func() {
						for i := range v.Rows {
							v.Rows[i].Selected = false
						}
						s.BumpData()
					})
					d.PrimaryButton("确认所选并搜索补全").Disabled(v.Running || count == 0).OnClick(s.ConfirmAIBatch)
				})
			}
		})
	})
}
