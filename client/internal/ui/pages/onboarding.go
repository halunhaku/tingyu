package pages

import (
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// Onboarding introduces the three supported music sources.
func Onboarding(d components.Design, s *model.State) {
	root := ui.Column().Style(
		style.Width(style.Fill),
		style.Height(style.Fill),
		ui.GradientFill(ui.LinearGradient{From: d.P.Canvas, To: d.P.SurfaceSunken, Angle: 160}),
		style.Justify(style.Center),
		style.Align(style.Center),
		style.Padding(tokens.Space32),
	)
	root.Draw(func(p *ui.Painter, r ui.Rect) {
		glow := float32(0.09)
		if d.P.Dark {
			glow = 0.14
		}
		p.FillRadialGradient(r, ui.RadialGradient{
			Center: ui.Point{X: 0.5, Y: 0.24},
			Radius: 0.55,
			Stops: []ui.GradientStop{
				{At: 0, Color: d.P.Accent.Alpha(glow)},
				{At: 1, Color: style.Transparent},
			},
		}, 0)
	})
	root.Children(func() {
		ui.Column().Style(style.Width(760), style.Gap(tokens.Space20), style.Align(style.Center)).Children(func() {
			components.AppMark(d, 52, 26)
			ui.Column().Style(style.Gap(tokens.Space4), style.Align(style.Center)).Children(func() {
				d.Text(tokens.H1, "听屿").Style(style.TextColor(d.P.TextPrimary))
				d.Text(tokens.Overline, "TINGYU").Style(style.TextColor(d.P.Accent), style.LetterSpacing(2.4))
			})
			ui.Text("连接本地文件夹或私人云盘，把喜欢的音乐收进听屿。").
				Style(style.FontSize(15), style.LineHeight(1.7), style.TextColor(d.P.TextSecondary), style.TextAlign(style.Center), style.MaxWidth(560))
			ui.Row().Style(style.Gap(tokens.Space16), style.Align(style.Stretch)).Children(func() {
				onboardingCard(d, components.IconFolder, "本地文件夹", "选择电脑上的音乐文件夹，自动扫描并整理曲库。", "可用", true, func() {
					s.FinishOnboarding()
					if a := s.Actions(); a != nil {
						a.ChooseDirectory()
					}
				})
				onboardingCard(d, components.IconWebDAV, "WebDAV", "连接坚果云等私人存储，直接播放云端音乐。", "可用", true, func() {
					s.FinishOnboarding()
					s.OpenPage(model.PageSources)
					s.OpenSourceForm(model.SourceKindWebDAV, "")
				})
				onboardingCard(d, components.IconCloud, "夸克网盘", "登录你的账号，选择需要同步的音乐文件夹。", "可用", true, func() {
					s.FinishOnboarding()
					s.OpenPage(model.PageSources)
					s.OpenSourceForm(model.SourceKindQuark, "")
					if a := s.SourceActionsOf(); a != nil {
						a.LoginQuark(s.SourceForm().Values())
					}
				})
			})
			ui.Row().Style(style.Gap(tokens.Space10), style.Padding(tokens.Space8, 0, tokens.Space8, 0)).Children(func() {
				d.PrimaryButton("添加音乐来源").OnClick(func() {
					s.FinishOnboarding()
					s.OpenPage(model.PageSources)
				})
				d.Button("先去设置看看").OnClick(func() {
					s.FinishOnboarding()
					s.OpenPage(model.PageSettings)
				})
				d.Button("跳过").OnClick(func() {
					s.FinishOnboarding()
					s.OpenPage(model.PageLibrary)
				})
			})
			d.Text(tokens.Overline, "稍后也可以在「来源」中添加或管理音乐文件夹。").
				Style(style.TextColor(d.P.TextTertiary))
		})
	})
}

func onboardingCard(d components.Design, icon *ui.SVG, title, text, tag string, enabled bool, action func()) {
	card := ui.Column().Style(
		style.Width(236),
		style.Gap(tokens.Space10),
		style.Padding(tokens.Space20),
		style.Radius(d.Radius(tokens.RadiusLG)),
		style.Background(d.P.SurfaceRaised),
		style.BorderWidth(1),
		style.BorderColor(d.P.Border),
		d.CardShadow(),
	)
	card.Children(func() {
		ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
			ui.Box().Style(style.Width(34), style.Height(34), style.Radius(d.Radius(tokens.RadiusSM)), style.Background(d.P.AccentSoft), style.Align(style.Center), style.Justify(style.Center)).Children(func() {
				ui.Icon(icon).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.Accent))
			})
			d.Text(tokens.Body, title).Style(style.FontWeight(600), style.TextColor(d.P.TextPrimary))
			ui.Spacer()
			if tag != "" {
				d.Tag(tag)
			}
		})
		d.Text(tokens.Small, text).Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
		if enabled && action != nil {
			label := "添加来源…"
			if title == "本地文件夹" {
				label = "选择目录…"
			}
			d.Button(label).OnClick(action)
		}
	})
}
