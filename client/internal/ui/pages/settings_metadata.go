package pages

import (
	"fmt"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/metadata"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

type aiForm struct {
	Loaded  bool
	Enabled bool
	Preset  string
	BaseURL string
	Model   string
	APIKey  string
	SavedAt string
	rev     *ui.Signal[uint64]
}

func (f *aiForm) bump() {
	if f.rev == nil {
		f.rev = ui.NewSignal(uint64(1))
	}
	f.rev.Set(f.rev.Peek() + 1)
}

func (f *aiForm) ver() uint64 {
	if f.rev == nil {
		f.rev = ui.NewSignal(uint64(1))
	}
	return f.rev.Get()
}

func aiFormOf(s *model.State) *aiForm {
	form, _ := s.Transient("aiForm").(*aiForm)
	if form == nil {
		form = &aiForm{rev: ui.NewSignal(uint64(1))}
		s.SetTransient("aiForm", form)
	}
	syncAIForm(s, form)
	return form
}

func syncAIForm(s *model.State, form *aiForm) {
	saved := s.AI()
	signature := fmt.Sprintf("%v|%s|%s|%s|%s", saved.Enabled, saved.Preset, saved.BaseURL, saved.Model, saved.MaskKey())
	if !form.Loaded || form.SavedAt != signature {
		form.Loaded = true
		form.Enabled = saved.Enabled
		form.Preset = saved.Preset
		form.BaseURL = saved.BaseURL
		form.Model = saved.Model
		form.APIKey = saved.APIKey
		form.SavedAt = signature
		form.bump()
	}
}

func metadataSettings(d components.Design, s *model.State) {
	components.SectionTitle(d, "补全缺的信息",
		"从 QQ 音乐、网易云、iTunes 与 LRCLIB 补全歌曲信息。AI 识别单独操作：先预览建议，确认后再搜索匹配。")

	if !s.MetadataReady() {
		components.Notice(d, "本次构建未接入元数据补全：仅可用于查看已入库的元数据。", nil)
	}

	ui.Dynamic(func() {
		_ = s.DataVersion()
		view := s.Enrichment()
		card := ui.Column().Style(
			style.Width(style.Fill),
			style.Gap(tokens.Space10),
			style.Padding(tokens.Space16),
			style.Radius(d.Radius(tokens.RadiusLG)),
			style.Background(d.P.SurfaceRaised),
			style.BorderWidth(1),
			style.BorderColor(d.P.Border),
		)
		card.Children(func() {
			ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
				d.Text(tokens.Body, "补全").Style(style.TextColor(d.P.TextPrimary))
				ui.Spacer()
				if view.Running {
					ui.Spinner()
					d.Textf(tokens.Overline, "%d / %d", view.Done, view.Total).Style(style.TextColor(d.P.TextSecondary))
				} else {
					d.Textf(tokens.Overline, "待补全 %d 首", view.Targets).Style(style.TextColor(d.P.TextTertiary))
				}
			})
			progress := "尚无补全记录。点「补全全部」会依次处理缺标签、缺封面或缺歌词的曲目。"
			if view.Running {
				progress = "正在处理：" + view.Current
			} else if view.Message != "" {
				progress = view.Message
			} else if view.Done > 0 {
				progress = fmt.Sprintf("上一轮处理 %d 首，变更 %d 首。", view.Done, view.Changed)
			}
			d.Text(tokens.Small, progress).Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
			ui.Row().Style(style.Gap(tokens.Space8), style.Wrap(true)).Children(func() {
				if view.Running {
					d.Button("取消补全").OnClick(s.CancelEnrichment)
				} else {
					d.PrimaryButton("补全全部").OnClick(s.BeginEnrichment)
				}
				d.Button("清理无引用封面").OnClick(s.PruneCovers)
				d.Button("补全当前播放").OnClick(func() {
					if track := s.Player().Track; track != nil {
						s.EnrichOne(*track)
					}
				})
			})
			ui.Row().Style(style.Gap(tokens.Space16), style.Wrap(true)).Children(func() {
				stat := func(label, value string) {
					ui.Column().Style(style.Gap(2)).Children(func() {
						d.Text(tokens.Overline, label).Style(style.TextColor(d.P.TextTertiary))
						d.Text(tokens.Body, value).Style(style.TextColor(d.P.TextPrimary))
					})
				}
				stat("变更 / 无变化", fmt.Sprintf("%d / %d", view.Changed, view.Skipped))
				stat("离线跳过", fmt.Sprint(view.Offline))
				stat("失败", fmt.Sprint(view.Failed))
				stat("封面落库", fmt.Sprint(view.Covers))
				stat("歌词落库", fmt.Sprint(view.Lyrics))
				stat("自动补全配额", fmt.Sprintf("%d / %d", view.Used, view.Quota))
			})
			if view.Stopped == "quota" {
				d.Text(tokens.Small, "自动补全已达每会话上限；点击「补全全部」可继续，手动操作不受此配额限制。").
					Style(style.TextColor(d.P.Warning), style.Wrap(true))
			}
		})

		cache := ui.Column().Style(
			style.Width(style.Fill),
			style.Gap(tokens.Space8),
			style.Padding(tokens.Space16),
			style.Radius(d.Radius(tokens.RadiusLG)),
			style.Background(d.P.SurfaceRaised),
			style.BorderWidth(1),
			style.BorderColor(d.P.Border),
		)
		cache.Children(func() {
			d.Text(tokens.Body, "封面缓存").Style(style.TextColor(d.P.TextPrimary))
			d.Text(tokens.Small,
				"封面按内容命名落盘，二进制不入库；删除来源或曲目后可以清理没有引用的封面，共享的封面会保留。").
				Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
			ui.Row().Style(style.Gap(tokens.Space16), style.Wrap(true)).Children(func() {
				stat := func(label, value string) {
					ui.Column().Style(style.Gap(2)).Children(func() {
						d.Text(tokens.Overline, label).Style(style.TextColor(d.P.TextTertiary))
						d.Text(tokens.Body, value).Style(style.TextColor(d.P.TextPrimary))
					})
				}
				stat("命中率", fmt.Sprintf("%.0f%%", view.HitRate*100))
				stat("写入", fmt.Sprint(view.CoverSaved))
				stat("命中（已在盘上）", fmt.Sprint(view.CoverReused))
				stat("已清理孤儿", fmt.Sprint(view.CoverPruned))
				stat("抓取失败", fmt.Sprint(view.FetcherFails))
			})
		})
	})

	form := aiFormOf(s)
	ui.Watch(s.DataVersion, func(_, _ uint64) {
		syncAIForm(s, form)
	})
	enabledSig := ui.NewSignal(form.Enabled)
	ui.Watch(form.ver, func(_, _ uint64) {
		if form.Enabled != enabledSig.Peek() {
			enabledSig.Set(form.Enabled)
		}
	})
	baseURLSig := components.BindString(&form.BaseURL, form.ver)
	modelSig := components.BindString(&form.Model, form.ver)
	apiKeySig := components.BindString(&form.APIKey, form.ver)

	ai := ui.Column().Style(
		style.Width(style.Fill),
		style.Gap(tokens.Space10),
		style.Padding(tokens.Space16),
		style.Radius(d.Radius(tokens.RadiusLG)),
		style.Background(d.P.SurfaceRaised),
		style.BorderWidth(1),
		style.BorderColor(d.P.Border),
	)
	ai.Children(func() {
		ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
			d.Text(tokens.Body, "AI 识别（可选）").Style(style.TextColor(d.P.TextPrimary))
			ui.Spacer()
			ui.Switch(enabledSig, "").Label("启用 AI 识别").OnChange(func() {
				form.Enabled = enabledSig.Peek()
			})
		})
		d.Text(tokens.Small,
			"在歌曲的匹配窗口点击「AI 识别」，或使用下方批量识别。先查看建议，再确认搜索和写回。不会随启动或「补全全部」自动调用 AI。连接测试会向所填模型发送一次简短请求，可能产生少量费用。").
			Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
		ui.Dynamic(func() {
			_ = s.DataVersion()
			if s.AIError() != "" {
				components.Notice(d, s.AIError(), nil)
			}
		})
		providerRow(d, form)
		ui.Row().Style(style.Gap(tokens.Space8)).Children(func() {
			ui.Column().Style(style.Grow(1), style.Gap(4)).Children(func() {
				d.Text(tokens.Overline, "接口地址（OpenAI 兼容）").Style(style.TextColor(d.P.TextTertiary))
				ui.TextInput(baseURLSig).Placeholder("https://api.deepseek.com/v1").OnChange(func() {
					form.BaseURL = baseURLSig.Peek()
				}).Label("接口地址").Style(style.Width(style.Fill))
			})
			ui.Column().Style(style.Width(220), style.Gap(4)).Children(func() {
				d.Text(tokens.Overline, "模型").Style(style.TextColor(d.P.TextTertiary))
				ui.TextInput(modelSig).Placeholder("deepseek-chat").OnChange(func() {
					form.Model = modelSig.Peek()
				}).Label("模型").Style(style.Width(style.Fill))
			})
		})
		ui.Column().Style(style.Gap(4)).Children(func() {
			d.Text(tokens.Overline, "API 密钥（安全保存在系统钥匙串）").
				Style(style.TextColor(d.P.TextTertiary))
			ui.TextInput(apiKeySig).Password(true).Placeholder("sk-…").OnChange(func() {
				form.APIKey = apiKeySig.Peek()
			}).Label("API 密钥").Style(style.Width(style.Fill))
		})
		ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
			d.Text(tokens.Overline, "需要用户提供的凭据：AI 服务的 API Key；本地 Ollama 可不填。其他元数据源无需账号。").
				Style(style.TextColor(d.P.TextTertiary), style.Wrap(true))
			ui.Spacer()
			d.Button("测试连接").Disabled(func() bool {
				_ = s.DataVersion()
				return s.AITest().Running
			}).OnClick(func() {
				s.TestAI(metadata.AISettings{Preset: form.Preset, BaseURL: form.BaseURL, Model: form.Model, APIKey: form.APIKey})
			})
			d.Button("保存 AI 配置").OnClick(func() {
				next := metadata.AISettings{
					Enabled: form.Enabled,
					Preset:  form.Preset,
					BaseURL: form.BaseURL,
					Model:   form.Model,
					APIKey:  form.APIKey,
				}
				s.SaveAISettings(next)
			})
		})
		ui.Dynamic(func() {
			_ = s.DataVersion()
			if test := s.AITest(); test.Message != "" {
				d.Text(tokens.Small, test.Message).Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
			}
		})
		batchAISettings(d, s)
	})
}

func providerRow(d components.Design, form *aiForm) {
	names := make([]string, len(metadata.AIPresets))
	for i, p := range metadata.AIPresets {
		names[i] = p.DisplayName
	}
	selectedSig := ui.NewSignal(model.AIPreset(form.Preset).DisplayName)
	ui.Watch(form.ver, func(_, _ uint64) {
		name := model.AIPreset(form.Preset).DisplayName
		if name != selectedSig.Peek() {
			selectedSig.Set(name)
		}
	})
	ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
		d.Text(tokens.Overline, "服务商").Style(style.TextColor(d.P.TextTertiary))
		ui.Select(selectedSig, names).Label("服务商").OnChange(func() {
			chosen := selectedSig.Peek()
			for _, p := range metadata.AIPresets {
				if p.DisplayName == chosen {
					form.Preset, form.BaseURL, form.Model = p.Name, p.BaseURL, p.Model
					form.bump()
					break
				}
			}
		})
		d.Textf(tokens.Overline, "%d 个预设", len(metadata.AIPresets)).Style(style.TextColor(d.P.TextTertiary))
	})
}
