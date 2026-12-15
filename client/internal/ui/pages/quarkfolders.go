package pages

import (
	"strings"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

func requestQuarkFolders(s *model.State) {
	v := s.SourceForm().RequestFolders()
	s.BumpOverlay()
	if a := s.QuarkFolderActionsOf(); a != nil {
		a.BrowseQuarkFolders(v)
	}
}

func quarkFolderPicker(d components.Design, s *model.State) {
	c := ui.Current()
	sizeReader := c.Size()
	d.Overlay(s.SourceFormOpenSignal(), func() {
		if a := s.SourceActionsOf(); a != nil {
			a.CancelSourceLogin()
		}
		s.CloseSourceForm()
	}, func() {
		f := s.SourceForm()
		ui.Column().Style(
			style.Width(func() float32 { return min(620, sizeReader.Get().Width-48) }),
			style.Height(func() float32 { return min(600, sizeReader.Get().Height-48) }),
			style.Padding(tokens.Space20),
			style.Gap(tokens.Space12),
			style.Radius(d.Radius(tokens.RadiusLG)),
			style.Background(d.P.SurfaceRaised),
			style.BorderWidth(1),
			style.BorderColor(d.P.Border),
		).Children(func() {
			d.Text(tokens.H2, "选择音乐文件夹").Style(style.TextColor(d.P.TextPrimary), style.NoShrink(true))
			ui.Column().Style(style.NoShrink(true)).Children(func() {
				sourceField(d, "来源名称", "例如「夸克音乐」", &f.Name, s.OverlayVersion)
			})
			ui.Text(func() string {
				_ = s.OverlayVersion()
				return "当前位置：" + f.FolderPath()
			}).Style(style.FontSize(13), style.TextColor(d.P.TextSecondary), style.SingleLine(true), style.NoShrink(true))
			ui.Row().Style(style.NoShrink(true), style.Gap(tokens.Space8)).Children(func() {
				d.Button("全部文件").Disabled(func() bool {
					_ = s.OverlayVersion()
					return f.Busy || f.CurrentFolder().FID == "0"
				}).OnClick(func() {
					f.FolderTrail = []model.QuarkFolder{{FID: "0", Name: "全部文件"}}
					requestQuarkFolders(s)
				})
				ui.Dynamic(func() {
					_ = s.OverlayVersion()
					backLabel := "上一级"
					if len(f.FolderTrail) == 2 && strings.Contains(f.FolderTrail[1].Name, "/") {
						backLabel = "返回全部文件"
					}
					d.Button(backLabel).Disabled(f.Busy || len(f.FolderTrail) <= 1).OnClick(func() {
						if len(f.FolderTrail) > 1 {
							f.FolderTrail = f.FolderTrail[:len(f.FolderTrail)-1]
							requestQuarkFolders(s)
						}
					})
				})
				d.Button("刷新目录").Disabled(func() bool {
					_ = s.OverlayVersion()
					return f.Busy
				}).OnClick(func() {
					requestQuarkFolders(s)
				})
			})
			ui.ScrollView().Style(
				style.Grow(1),
				style.MinHeight(80),
				style.Width(style.Fill),
				style.BorderWidth(1),
				style.BorderColor(d.P.Border),
				style.Radius(d.Radius(tokens.RadiusSM)),
			).Children(func() {
				ui.Column().Style(style.Width(style.Fill), style.Padding(tokens.Space8), style.Gap(tokens.Space4)).Children(func() {
					ui.Dynamic(func() {
						_ = s.OverlayVersion()
						if f.Busy {
							d.Text(tokens.Small, "正在加载…").Style(style.TextColor(d.P.TextSecondary))
							return
						}
						if f.Message != "" {
							d.Text(tokens.Small, f.Message).Style(style.TextColor(d.P.Danger), style.Wrap(true))
							return
						}
						if len(f.Folders) == 0 {
							d.Text(tokens.Small, "没有子文件夹，可直接选择当前目录。").Style(style.TextColor(d.P.TextSecondary))
							return
						}
						for _, folder := range f.Folders {
							folder := folder
							b := ui.Button("").Style(style.Width(style.Fill), style.Height(36), style.Radius(d.Radius(tokens.RadiusSM))).Label("打开文件夹：" + folder.Name)
							b.Children(func() {
								ui.Row().Style(style.Width(style.Fill), style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
									ui.Icon(components.IconFolder).Style(style.FontSize(16), style.TextColor(d.P.Accent))
									d.Text(tokens.Body, folder.Name).Style(style.Grow(1), style.SingleLine(true), style.TextColor(d.P.TextPrimary))
									ui.Icon(components.IconForward).Style(style.FontSize(12), style.TextColor(d.P.TextTertiary))
								})
							})
							b.OnClick(func() {
								f.FolderTrail = append(f.FolderTrail, folder)
								requestQuarkFolders(s)
							})
						}
					})
				})
			})
			ui.Text(func() string {
				_ = s.OverlayVersion()
				if f.Editing != "" {
					return "更换目录后，同步会更新该来源的曲库曲目；网盘文件不会被修改。"
				}
				return "同步此目录及其子目录中的音乐，网盘文件不会被修改。"
			}).Style(style.FontSize(13), style.TextColor(d.P.TextSecondary), style.Wrap(true), style.NoShrink(true))
			ui.Row().Style(style.Width(style.Fill), style.Height(32), style.NoShrink(true), style.Gap(tokens.Space8)).Children(func() {
				d.Button("取消选择").Label("取消夸克文件夹").OnClick(func() {
					if a := s.SourceActionsOf(); a != nil {
						a.CancelSourceLogin()
					}
					s.CloseSourceForm()
				})
				ui.Show(func() bool {
					_ = s.OverlayVersion()
					return f.Message != ""
				}, func() {
					d.Button("重新登录").OnClick(func() {
						id := f.Editing
						s.OpenSourceForm(model.SourceKindQuark, id)
						if a := s.SourceActionsOf(); a != nil {
							a.LoginQuark(s.SourceForm().Values())
						}
					})
				})
				ui.Spacer()
				d.PrimaryButton("使用此文件夹并同步").Label("确认夸克文件夹").Disabled(func() bool {
					_ = s.OverlayVersion()
					return f.Busy || !f.FolderReady
				}).OnClick(func() {
					if a := s.QuarkFolderActionsOf(); a != nil {
						a.ConfirmQuarkFolder(f.Values())
					}
				})
			})
		})
	})
}
