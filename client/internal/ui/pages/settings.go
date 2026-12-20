package pages

import (
	"fmt"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

var settingsSections = []string{"外观", "播放", "音乐库", "元数据", "来源", "数据", "关于"}

// Settings is the settings page of §4.3 / §10-12.
func Settings(d components.Design, s *model.State) {
	c := ui.Current()
	sizeReader := c.Size()
	sectionMemo := ui.NewMemo(func() int {
		_ = s.DataVersion()
		return s.SettingsSection()
	})
	Page(d, s, "设置", "改动会立即保存，不需要重启。", nil, nil, func() {
		ui.Dynamic(func() {
			_ = s.DataVersion()
			components.Notice(d, s.SettingsErr(), nil)
		})
		settingsTabs(d, s, sectionMemo)
		ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(d.HairlineColor()))
		ui.Box().Style(style.Height(tokens.Space20))
		ui.ScrollView().Style(style.Grow(1)).Children(func() {
			ui.Column().Style(
				style.Gap(tokens.Space20),
				style.Width(func() float32 {
					avail := sizeReader.Get().Width - d.SidebarWidth() - 2*d.PagePadding()
					return min(tokens.SettingsContent, avail)
				}),
			).Label("设置内容").Children(func() {
				ui.Dynamic(func() {
					switch sectionMemo.Get() {
					case 0:
						appearanceSettings(d, s)
					case 1:
						playbackSettings(d, s)
					case 2:
						librarySettings(d, s)
					case 3:
						metadataSettings(d, s)
					case 4:
						sourceSettings(d, s)
					case 5:
						dataSettings(d, s)
					default:
						aboutSettings(d, s)
					}
				})
			})
		})
	})
}

func settingsTabs(d components.Design, s *model.State, sectionMemo *ui.Memo[int]) {
	ui.Row().Style(style.Width(style.Fill), style.Height(36), style.Gap(tokens.Space24), style.Align(style.Center)).Children(func() {
		for i, label := range settingsSections {
			i, label := i, label
			cell := ui.Column().Style(style.Gap(tokens.Space8), style.Align(style.Center), style.Cursor(style.CursorPointer)).Focusable()
			cell.OnClick(func() { s.SetSettingsSection(i) })
			cell.Children(func() {
				d.Text(tokens.Body, label).Style(
					style.FontWeight(func() style.Weight {
						if sectionMemo.Get() == i {
							return 600
						}
						return 400
					}),
					style.TextColor(func() style.Color {
						if sectionMemo.Get() == i {
							return d.P.TextPrimary
						}
						return d.P.TextSecondary
					}),
					style.Hover(style.TextColor(d.P.TextPrimary)),
				)
				ui.Box().Style(
					style.Width(20),
					style.Height(2.5),
					style.Radius(1.25),
					style.Background(func() style.Color {
						if sectionMemo.Get() == i {
							return d.P.Accent
						}
						return style.Transparent
					}),
				)
			})
		}
	})
}

func settingsCard(d components.Design, build func()) {
	ui.Column().Style(
		style.Width(style.Fill),
		style.Radius(d.Radius(tokens.RadiusLG)),
		style.Background(d.P.SurfaceRaised),
		style.BorderWidth(1),
		style.BorderColor(d.P.Border),
		d.CardShadow(),
	).Children(build)
}

func settingsRow(d components.Design, label, help string, control func(), divider bool) {
	ui.Row().Style(style.Width(style.Fill), style.Padding(tokens.Space20, tokens.Space20), style.Gap(tokens.Space24), style.Align(style.Center)).Children(func() {
		ui.Column().Style(style.Gap(tokens.Space2), style.Grow(1)).Children(func() {
			d.Text(tokens.Body, label).Style(style.FontWeight(500), style.TextColor(d.P.TextPrimary))
			if help != "" {
				d.Text(tokens.Small, help).Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
			}
		})
		if control != nil {
			ui.Row().Style(style.Gap(tokens.Space8), style.Align(style.Center)).Children(control)
		}
	})
	if divider {
		ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(d.HairlineColor()))
	}
}

func settingsValue(d components.Design, value string) {
	d.Text(tokens.Small, value).Style(style.TextColor(d.P.TextSecondary))
}

func themeModeIndex(mode string) int {
	switch mode {
	case "light":
		return 1
	case "dark":
		return 2
	default:
		return 0
	}
}

func appearanceSettings(d components.Design, s *model.State) {
	initSettings := s.Settings()
	modeSig := ui.NewSignal(themeModeIndex(initSettings.ThemeMode))
	followSig := ui.NewSignal(initSettings.FollowDesktop)
	densityInit := 0
	if initSettings.Compact() {
		densityInit = 1
	}
	densitySig := ui.NewSignal(densityInit)
	tintSig := ui.NewSignal(initSettings.CoverTint)

	ui.Watch(s.SettingsSignal().Get, func(st, _ model.Settings) {
		if m := themeModeIndex(st.ThemeMode); m != modeSig.Peek() {
			modeSig.Set(m)
		}
		if st.FollowDesktop != followSig.Peek() {
			followSig.Set(st.FollowDesktop)
		}
		dens := 0
		if st.Compact() {
			dens = 1
		}
		if dens != densitySig.Peek() {
			densitySig.Set(dens)
		}
		if st.CoverTint != tintSig.Peek() {
			tintSig.Set(st.CoverTint)
		}
	})

	desktop := s.Desktop()
	hasDesktop := desktop.Theme != "" || desktop.HasRounding
	themeDesc := "跟随系统时，随 macOS 的外观自动切换。"
	if hasDesktop {
		themeDesc = "跟随系统时明暗取自桌面主题；强调色与圆角也跟随桌面，其它桌面用自带配色。"
	}

	settingsCard(d, func() {
		settingsRow(d, "主题模式", themeDesc, func() {
			ui.Segmented(modeSig, "跟随系统", "浅色", "深色").OnChange(func() {
				next := s.Settings()
				next.ThemeMode = [3]string{"system", "light", "dark"}[modeSig.Peek()]
				s.SetSettings(next)
			}).Style(style.Radius(d.Radius(tokens.RadiusSM)), style.FontSize(12))
		}, true)
		if hasDesktop {
			settingsRow(d, "跟随桌面主题", "关闭后回到设计自带的配色与圆角，不再读取桌面主题设置。", func() {
				ui.Switch(followSig, "").Label("跟随桌面主题").OnChange(func() {
					next := s.Settings()
					next.FollowDesktop = followSig.Peek()
					s.SetSettings(next)
				})
			}, true)
		}
		settingsRow(d, "界面密度", "舒适行高 44，紧凑行高 40。", func() {
			ui.Segmented(densitySig, "舒适", "紧凑").OnChange(func() {
				next := s.Settings()
				if densitySig.Peek() == 1 {
					next.Density = "compact"
				} else {
					next.Density = "comfortable"
				}
				s.SetSettings(next)
			}).Style(style.Radius(d.Radius(tokens.RadiusSM)), style.FontSize(12))
		}, true)
		settingsRow(d, "封面动态取色", "用当前封面的颜色铺舞台背景；关掉后使用中性色。", func() {
			ui.Switch(tintSig, "").Label("封面动态取色").OnChange(func() {
				next := s.Settings()
				next.CoverTint = tintSig.Peek()
				s.SetSettings(next)
			})
		}, false)
		ui.Row().Style(style.Padding(tokens.Space20, tokens.Space20)).Children(func() {
			d.Button("恢复默认外观").OnClick(s.ResetSettings)
		})
		if !s.Writable() {
			ui.Row().Style(style.Padding(0, tokens.Space20, tokens.Space20, tokens.Space20)).Children(func() {
				d.Text(tokens.Small, "当前为只读模式，设置更改不会保存。").
					Style(style.TextColor(d.P.TextTertiary), style.Wrap(true))
			})
		}
	})
}

func playbackSettings(d components.Design, s *model.State) {
	shuffleSig := ui.NewSignal(s.Shuffle())
	ui.Watch(s.PlayerVersion, func(_, _ uint64) {
		if sh := s.Shuffle(); sh != shuffleSig.Peek() {
			shuffleSig.Set(sh)
		}
	})
	settingsCard(d, func() {
		settingsRow(d, "随机播放", "开启后新队列从选中曲目起随机排列。", func() {
			ui.Switch(shuffleSig, "").Label("随机播放").OnChange(func() {
				s.ToggleShuffle()
			})
		}, true)
		settingsRow(d, "循环模式", "列表循环；菜单栏与媒体键使用同一状态。", func() {
			ui.Text(func() string {
				_ = s.PlayerVersion()
				return model.RepeatLabel(s.Repeat())
			}).Style(style.FontSize(13), style.TextColor(d.P.TextSecondary))
		}, false)
	})
}

func librarySettings(d components.Design, s *model.State) {
	ui.Dynamic(func() {
		_ = s.DataVersion()
		counts := s.Counts()
		settingsCard(d, func() {
			ui.Row().Style(style.Width(style.Fill), style.Padding(tokens.Space20, tokens.Space20), style.Gap(tokens.Space32)).Children(func() {
				components.Stat(d, "曲目", counts.Tracks)
				components.Stat(d, "专辑", counts.Albums)
				components.Stat(d, "艺术家", counts.Artists)
				components.Stat(d, "歌单", counts.Playlists)
				components.Stat(d, "来源", counts.Sources)
			})
			ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(d.P.Border))
			ui.Column().Style(style.Padding(tokens.Space20, tokens.Space20), style.Gap(tokens.Space10)).Children(func() {
				d.Text(tokens.Small, "同步会扫描本地目录；WebDAV、夸克网盘与听屿服务端在来源页各自同步。").
					Style(style.TextColor(d.P.TextTertiary), style.Wrap(true))
				ui.Row().Style(style.Gap(tokens.Space8), style.Wrap(true)).Children(func() {
					AddDirectoryButton(d, s)
					d.Button("同步全部来源").OnClick(func() {
						if a := s.Actions(); a != nil {
							a.SyncAllSources()
						}
					})
					d.Button("来源管理").OnClick(func() {
						s.OpenPage(model.PageSources)
					})
				})
			})
		})
	})
}

func sourceSettings(d components.Design, s *model.State) {
	ui.Dynamic(func() {
		_ = s.DataVersion()
		settingsCard(d, func() {
			ui.Column().Style(style.Padding(tokens.Space20, tokens.Space20), style.Gap(tokens.Space10)).Children(func() {
				d.Text(tokens.Small, "本地目录、WebDAV、夸克网盘与听屿服务端；登录凭据只存系统钥匙串。").
					Style(style.TextColor(d.P.TextTertiary), style.Wrap(true))
				if len(s.Sources()) == 0 {
					d.Text(tokens.Small, "还没有来源。到来源页添加一个本地音乐目录。").
						Style(style.TextColor(d.P.TextSecondary))
				}
				for _, source := range s.Sources() {
					components.SourceRow(d, source.Name, sourceKindLabel(source.Kind), source.TrackCount)
				}
				ui.Row().Style(style.Gap(tokens.Space8)).Children(func() {
					d.Button("来源管理").OnClick(func() {
						s.OpenPage(model.PageSources)
					})
					var relogin *library.Source
					if src, ok := s.FirstErrorSource(); ok {
						relogin = &src
					} else {
						for _, src := range s.Sources() {
							if s.SourceNeedsRelogin(src) {
								c := src
								relogin = &c
								break
							}
						}
					}
					if relogin != nil {
						target := *relogin
						d.PrimaryButton("重新登录").OnClick(func() {
							startSourceRelogin(s, target)
						})
					}
				})
			})
		})
	})
}

func dataSettings(d components.Design, s *model.State) {
	settingsCard(d, func() {
		ui.Column().Style(style.Padding(tokens.Space20, tokens.Space20), style.Gap(tokens.Space10)).Children(func() {
			d.Text(tokens.Small, "曲库、封面与偏好都在下面这个目录里；把整个目录复制走就是一次备份。").
				Style(style.TextColor(d.P.TextTertiary), style.Wrap(true))
			components.PathRow(d, s, "数据目录", s.DataDir())
			components.PathRow(d, s, "曲库文件", s.DBPath())
			components.PathRow(d, s, "封面缓存", s.CoversDir())
			ui.Box().Style(style.Height(tokens.Space4))
			mode := "只读"
			if s.Writable() {
				mode = "读写"
			}
			components.StatRow(d, "打开方式", mode)
		})
	})
}

func aboutCard(d components.Design, s *model.State) {
	ui.Dynamic(func() {
		_ = s.DataVersion()
		counts := s.Counts()
		ui.Column().Style(
			style.Width(style.Fill),
			style.Padding(tokens.Space20),
			style.Gap(tokens.Space12),
			style.Radius(d.Radius(tokens.RadiusLG)),
			style.Background(d.P.SurfaceRaised),
			style.BorderWidth(1),
			style.BorderColor(d.P.Border),
		).Children(func() {
			ui.Row().Style(style.Gap(tokens.Space12), style.Align(style.Center)).Children(func() {
				components.AppMark(d, 48, 24).Role(ui.RoleImage).Label("听屿应用图标")
				ui.Column().Style(style.Gap(tokens.Space2)).Children(func() {
					d.Text(tokens.Overline, "关于").Style(style.TextColor(d.P.TextTertiary))
					d.Text(tokens.H3, "听屿 "+model.Version).Style(style.TextColor(d.P.TextPrimary))
				})
			})
			d.Text(tokens.Small, "私人音乐库播放器，直连你的来源。").Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
			ui.Box().Style(style.Height(tokens.Space6))
			ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(d.P.Border))
			ui.Box().Style(style.Height(tokens.Space4))
			aboutRow(d, "数据", fmt.Sprintf("%s · %s",
				model.FormatCount(counts.Tracks, "首"), model.FormatCount(len(s.Sources()), "个来源")))
		})
	})
}

func aboutRow(d components.Design, label, value string) {
	ui.Row().Style(style.Width(style.Fill), style.Height(26), style.Align(style.Center)).Children(func() {
		d.Text(tokens.Small, label).Style(style.TextColor(d.P.TextTertiary))
		ui.Spacer()
		d.Text(tokens.Small, value).Style(style.TextColor(d.P.TextSecondary))
	})
}

func aboutSettings(d components.Design, s *model.State) {
	aboutCard(d, s)
}
