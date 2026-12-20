package pages

import (
	"strconv"
	"strings"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// Sources is the source management page.
func Sources(d components.Design, s *model.State) {
	c := ui.Current()
	sizeReader := c.Size()
	actions := func() {
		add := ui.Row().Style(
			style.Height(tokens.ToolbarControl),
			style.Padding(0, tokens.Space12, 0, tokens.Space12),
			style.Gap(tokens.Space6),
			style.Radius(d.Radius(tokens.RadiusSM)),
			style.Align(style.Center),
			style.Cursor(style.CursorPointer),
			ui.GradientFill(ui.LinearGradient{
				From:  d.P.AccentHover,
				To:    d.P.AccentPressed,
				Angle: 145,
			}),
			style.Shadow(style.BoxShadow{X: 0, Y: 4, Blur: 12, Spread: -4, Color: d.P.Accent.Alpha(0.45)}),
			style.Pressed(style.Scale(0.97)),
		).Focusable()
		add.Children(func() {
			ui.Icon(components.IconPlus).Style(style.FontSize(12), style.TextColor(d.P.OnAccent))
			d.Text(tokens.Label, "添加来源").Style(style.TextColor(d.P.OnAccent))
		})
		add.Menu(func(m *ui.Menu) {
			m.Item("本地目录…").OnClick(func() {
				if a := s.Actions(); a != nil {
					a.ChooseDirectory()
				}
			})
			m.Item("WebDAV…").OnClick(func() {
				s.OpenSourceForm(model.SourceKindWebDAV, "")
			})
			m.Item("夸克网盘…").OnClick(func() {
				s.OpenSourceForm(model.SourceKindQuark, "")
				if a := s.SourceActionsOf(); a != nil {
					a.LoginQuark(s.SourceForm().Values())
				}
			})
			m.Item("听屿服务端…").OnClick(func() {
				s.OpenSourceForm(model.SourceKindTingyuServer, "")
			})
		})
	}
	view := sourcesView(s)
	PageDynamic(d, s,
		func() string { return "来源" },
		func() string {
			_ = s.DataVersion()
			return sourceSummary(s)
		},
		nil,
		actions,
		func() {
			sourceDeleteDialog(s, view)
			ui.Dynamic(func() {
				_ = s.DataVersion()
				ScanPanel(d, s.Scan())
			})
			sourceForm(d, s)
			ui.Dynamic(func() {
				_ = s.DataVersion()
				if len(s.Sources()) == 0 {
					components.Empty(d, components.IconFolder, "还没有音乐来源",
						"添加一个本地目录、WebDAV、夸克网盘，或接入你的听屿服务端。", func() {
							AddDirectoryButton(d, s)
						})
					return
				}
				width := sizeReader.Get().Width
				available := width - d.SidebarWidth() - 2*d.PagePadding()
				ui.ScrollView().Style(style.Grow(1)).Children(func() {
					ui.Column().Style(style.Gap(0)).Children(func() {
						cards := func() {
							ui.Column().Style(style.Gap(tokens.Space16)).Children(func() {
								for _, source := range s.Sources() {
									sourceCard(d, s, view, source)
								}
							})
						}
						if available < 760 {
							ui.Column().Style(style.Width(min(tokens.SourceCardMax, available)), style.Gap(tokens.Space24)).Children(func() {
								cards()
								sourceInfoPanel(d)
							})
						} else {
							ui.Row().Style(style.Width(style.Fill), style.Gap(tokens.Space32), style.Align(style.Start)).Children(func() {
								ui.Column().Style(style.Grow(1), style.MaxWidth(tokens.SourceCardMax), style.Gap(tokens.Space16)).Children(cards)
								sourceInfoPanel(d)
							})
						}
						ui.Box().Style(style.Height(tokens.Space32))
						sourceStats(d, s)
						ui.Box().Style(style.Height(tokens.Space24))
					})
				})
			})
		},
	)
}

func sourceCard(d components.Design, s *model.State, view *sourcesPage, source library.Source) {
	card := ui.Column().Style(
		style.Width(style.Fill),
		style.Padding(tokens.Space20),
		style.Gap(tokens.Space20),
		style.Radius(d.Radius(tokens.RadiusLG)),
		style.Background(d.P.SurfaceRaised),
		style.BorderWidth(1),
		style.BorderColor(d.P.Border),
		d.CardShadow(),
	)
	label, detail := splitSyncStatus(source.SyncStatus)
	message := s.SourceError(source.ID)
	card.Children(func() {
		ui.Row().Style(style.Width(style.Fill), style.Gap(tokens.Space12), style.Align(style.Center)).Children(func() {
			tile := ui.Box().Style(style.Width(46), style.Height(46), style.Radius(d.Radius(tokens.RadiusMD)), style.Background(tokens.Blend(d.P.SurfaceRaised, d.P.AccentSoft)), style.Align(style.Center), style.Justify(style.Center))
			tile.Children(func() {
				ui.Icon(components.SourceIcon(source.Kind)).Style(style.FontSize(22), style.TextColor(d.P.Accent))
			})
			ui.Column().Style(style.Gap(tokens.Space2), style.Grow(1)).Children(func() {
				d.Text(tokens.H3, source.Name).Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
				d.Text(tokens.Small, sourceCardMeta(source)).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true))
			})
			sourceStatusDot(d, label, message)
		})
		ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(d.HairlineColor()))
		ui.Row().Style(style.Width(style.Fill), style.Gap(tokens.Space24)).Children(func() {
			ui.Column().Style(style.Gap(tokens.Space4)).Children(func() {
				d.Text(tokens.NumSm, "上次同步").Style(style.TextColor(d.P.TextTertiary))
				d.Text(tokens.Small, sourceSyncTime(source)).Style(style.TextColor(d.P.TextSecondary))
			})
			ui.Column().Style(style.Gap(tokens.Space4), style.Grow(1)).Children(func() {
				d.Text(tokens.NumSm, "同步结果").Style(style.TextColor(d.P.TextTertiary))
				result := detail
				if result == "" {
					result = "—"
				}
				d.Text(tokens.Small, result).Style(style.TextColor(d.P.TextSecondary), style.SingleLine(true)).
					Tooltip(detail)
			})
		})
		ui.Row().Style(style.Gap(tokens.Space8), style.Align(style.Center), style.Wrap(true)).Children(func() {
			scan := s.Scan()
			syncing := scan.Running && scan.SourceID == source.ID
			if syncing {
				d.Button("取消同步").OnClick(func() {
					if a := s.SourceActionsOf(); a != nil {
						a.CancelSourceSync()
					}
				})
			} else {
				d.PrimaryButton("立即同步").OnClick(func() {
					if a := s.Actions(); a != nil {
						a.SyncSource(source)
					}
				})
			}
			if message != "" || s.SourceNeedsRelogin(source) {
				d.Button("重新登录").OnClick(func() {
					startSourceRelogin(s, source)
				})
			}
			d.Button("查看曲目").OnClick(func() {
				s.Library().SetSource(source.ID)
				s.OpenPage(model.PageLibrary)
			})
			more := ui.Button("").Style(style.Width(tokens.ToolbarControl), style.Height(tokens.ToolbarControl), style.Padding(6), style.Radius(d.Radius(tokens.RadiusSM)), style.Background(style.Transparent), style.BorderWidth(0), style.BorderColor(style.Transparent)).Label("来源操作").Tooltip("更多操作")
			more.Children(func() {
				ui.Icon(components.IconMore).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.TextSecondary))
			})
			more.Menu(func(m *ui.Menu) {
				if source.Kind == model.SourceKindQuark || source.Kind == model.SourceKindWebDAV || source.Kind == model.SourceKindTingyuServer {
					m.Item("重新登录…").OnClick(func() {
						startSourceRelogin(s, source)
					})
				}
				if source.Kind == model.SourceKindQuark {
					m.Item("更换文件夹…").OnClick(func() {
						values := s.OpenQuarkFolders(source.ID)
						if a := s.QuarkFolderActionsOf(); a != nil {
							a.BrowseQuarkFolders(values)
						}
					})
				}
				m.Item("删除来源…").OnClick(func() {
					view.deleting.Set(source)
					view.confirmOpen.Set(true)
				})
			})
		})
		if message != "" {
			ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space6)).Children(func() {
				ui.Icon(components.IconInfo).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.Danger))
				d.Text(tokens.Small, message).Style(style.TextColor(d.P.Danger), style.Wrap(true))
			})
		}
		if target := sourceTarget(source); target != "" {
			d.Text(tokens.Small, target).Style(style.TextColor(d.P.TextTertiary), style.SingleLine(true))
		}
	})
}

func sourceStatusDot(d components.Design, label, message string) {
	color := d.P.Success
	switch {
	case message != "" || strings.Contains(label, "失败"):
		color = d.P.Danger
	case !strings.Contains(label, "完成") && !strings.Contains(label, "已同步"):
		color = d.P.Warning
	}
	ui.Row().Style(style.Gap(tokens.Space6), style.Align(style.Center)).Children(func() {
		ui.Box().Style(style.Width(6), style.Height(6), style.Radius(3), style.Background(color))
		d.Text(tokens.Label, label).Style(style.TextColor(d.P.TextSecondary))
	})
}

func sourceInfoPanel(d components.Design) {
	ui.Column().Style(style.Width(tokens.SourceInfoWidth), style.Gap(tokens.Space10), style.Padding(tokens.Space4, 0, 0, 0)).Children(func() {
		d.Text(tokens.H3, "远程来源").Style(style.TextColor(d.P.TextPrimary))
		for _, line := range []string{
			"凭据只保存在系统钥匙串，不写入曲库。",
			"同步可以随时取消，已经扫描的曲目会保留。",
			"直链过期时会在加载阶段自动刷新一次。",
		} {
			row := ui.Row().Style(style.Gap(tokens.Space8), style.Align(style.Start))
			row.Children(func() {
				ui.Box().Style(style.Width(4), style.Height(4), style.Radius(2), style.Background(d.P.TextTertiary), style.Margin(7, 0, 0, 0))
				d.Text(tokens.Small, line).Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
			})
		}
		ui.Box().Style(style.Height(tokens.Space8))
		ui.Box().Style(style.Width(style.Fill), style.Height(1), style.Background(d.P.Border))
		ui.Box().Style(style.Height(tokens.Space8))
		d.Text(tokens.NumSm, "可添加的类型").Style(style.TextColor(d.P.TextTertiary))
		d.Text(tokens.Small, "本地目录 · WebDAV · 夸克网盘 · 听屿服务端").Style(style.TextColor(d.P.TextSecondary))
	})
}

func sourceStats(d components.Design, s *model.State) {
	counts := s.Counts()
	ui.Row().Style(style.Width(style.Fill), style.Gap(tokens.Space56)).Children(func() {
		components.Stat(d, "曲目", counts.Tracks)
		components.Stat(d, "专辑", counts.Albums)
		components.Stat(d, "艺术家", counts.Artists)
		components.Stat(d, "来源", len(s.Sources()))
		components.Stat(d, "上次同步", lastSyncDate(s.Sources()))
	})
}

func splitSyncStatus(status string) (label, detail string) {
	label = strings.TrimSpace(status)
	if i := strings.IndexRune(label, '（'); i >= 0 {
		detail = strings.TrimSuffix(strings.TrimPrefix(label[i:], "（"), "）")
		label = strings.TrimSpace(label[:i])
	}
	if label == "" {
		label = "尚未同步"
	}
	return label, detail
}

func sourceCardMeta(source library.Source) string {
	kind := sourceKindLabel(source.Kind)
	if source.Kind == model.SourceKindQuark {
		kind = "直链播放"
	}
	return kind + " · " + strconv.FormatInt(source.TrackCount, 10) + " 首"
}

func sourceKindLabel(kind string) string {
	switch kind {
	case model.SourceKindQuark:
		return "夸克网盘"
	case model.SourceKindWebDAV:
		return "WebDAV"
	case model.SourceKindTingyuServer:
		return "听屿服务端"
	default:
		return "本地目录"
	}
}

func sourceTarget(source library.Source) string {
	switch {
	case source.Kind == model.SourceKindWebDAV && source.WebDAVURL != "":
		return source.WebDAVURL
	case source.Kind == model.SourceKindTingyuServer && source.ServerURL != "":
		return source.ServerURL
	case source.Kind == model.SourceKindQuark:
		folder := source.QuarkFolderPath
		if folder == "" {
			if source.QuarkFolderFID == "" || source.QuarkFolderFID == "0" {
				folder = "/（全部文件）"
			} else {
				folder = "已选文件夹"
			}
		}
		return "同步目录：" + folder
	default:
		return source.LocalFolderPath
	}
}

func sourceSyncTime(source library.Source) string {
	if source.LastSyncedAt.IsZero() {
		return "—"
	}
	return source.LastSyncedAt.Local().Format("2006-01-02 15:04")
}

func lastSyncDate(sources []library.Source) string {
	var newest library.Source
	for _, source := range sources {
		if source.LastSyncedAt.After(newest.LastSyncedAt) {
			newest = source
		}
	}
	if newest.LastSyncedAt.IsZero() {
		return "—"
	}
	return newest.LastSyncedAt.Local().Format("2006-01-02")
}

type sourcesPage struct {
	confirmOpen *ui.Signal[bool]
	deleting    *ui.Signal[library.Source]
}

func sourcesView(s *model.State) *sourcesPage {
	if v, ok := s.Transient("sources").(*sourcesPage); ok {
		return v
	}
	v := &sourcesPage{
		confirmOpen: ui.NewSignal(false),
		deleting:    ui.NewSignal(library.Source{}),
	}
	s.SetTransient("sources", v)
	return v
}

func sourceDeleteDialog(s *model.State, v *sourcesPage) {
	ui.AlertDialog(
		v.confirmOpen,
		func() string { return "删除来源「" + v.deleting.Get().Name + "」？" },
		func() string {
			return "曲库里属于它的 " + model.FormatCount(int(v.deleting.Get().TrackCount), "首") +
				"会一并移除（含歌单条目与不再被引用的封面）；磁盘上的文件不会被删除。"
		},
		ui.AlertButton{Label: "取消"},
		ui.AlertButton{
			Label:       "确认删除",
			Destructive: true,
			OnClick: func() {
				src := v.deleting.Peek()
				if a := s.Actions(); a != nil {
					a.DeleteSource(src)
				}
				s.DismissSource(src.ID)
			},
		},
	)
}

func sourceForm(d components.Design, s *model.State) {
	modeMemo := ui.NewMemo(func() string {
		_ = s.OverlayVersion()
		form := s.SourceForm()
		if !form.Open {
			return "closed"
		}
		if form.Choosing {
			return "picker"
		}
		return "form:" + form.Kind + ":" + form.Editing + ":" + strconv.FormatUint(form.Token, 10)
	})

	ui.Dynamic(func() {
		mode := modeMemo.Get()
		if mode == "closed" {
			return
		}
		if mode == "picker" {
			quarkFolderPicker(d, s)
			return
		}
		form := s.SourceForm()
		card := ui.Column().Style(
			style.Gap(tokens.Space10),
			style.Padding(tokens.Space16, tokens.Space20),
			style.Radius(d.Radius(tokens.RadiusLG)),
			style.Background(d.P.SurfaceRaised),
			style.BorderWidth(1),
			style.BorderColor(d.P.Border),
			d.CardShadow(),
		)
		card.Children(func() {
			title := "添加 WebDAV 来源"
			if form.Kind == model.SourceKindQuark {
				title = "登录夸克网盘"
			}
			if form.Kind == model.SourceKindTingyuServer {
				title = "添加听屿服务端"
			}
			if form.Editing != "" {
				title = "重新登录：" + firstNonEmpty(form.Name, "来源")
				if form.Kind == model.SourceKindTingyuServer {
					title = "更新听屿服务端令牌：" + firstNonEmpty(form.Name, "来源")
				}
			}
			d.Text(tokens.Body, title).Style(style.TextColor(d.P.TextPrimary))

			nameHint := "可选，例如「家里的群晖」"
			if form.Kind == model.SourceKindTingyuServer {
				nameHint = "可选，例如「家里的软路由」"
			}
			sourceField(d, "名称", nameHint, &form.Name, s.OverlayVersion)
			if form.Kind == model.SourceKindWebDAV {
				sourceField(d, "地址", "https://dav.jianguoyun.com/dav/", &form.URL, s.OverlayVersion)
				sourceField(d, "账号", "登录名", &form.Username, s.OverlayVersion)
				sourceField(d, "密码 / 应用专用密码", "只写入系统钥匙串，不落明文", &form.Password, s.OverlayVersion)
				ui.Row().Style(style.Gap(tokens.Space8)).Children(func() {
					d.Button("添加并同步").OnClick(func() {
						if a := s.SourceActionsOf(); a != nil {
							a.AddWebDAVSource(form.Values())
						}
					})
					d.Button("取消").OnClick(func() {
						if a := s.SourceActionsOf(); a != nil {
							a.CancelSourceLogin()
						}
						s.CloseSourceForm()
					})
				})
			} else if form.Kind == model.SourceKindTingyuServer {
				sourceField(d, "服务器地址", "http://100.84.76.16:8787", &form.URL, s.OverlayVersion)
				sourceSecretField(d, "访问令牌", "只写入系统钥匙串；修改地址时可留空保留原令牌", &form.ServerToken, s.OverlayVersion)
				ui.Row().Style(style.Gap(tokens.Space8)).Children(func() {
					d.Button("保存并同步").Disabled(func() bool {
						_ = s.OverlayVersion()
						return form.Busy
					}).OnClick(func() {
						if a := s.TingyuServerActionsOf(); a != nil {
							a.AddTingyuServerSource(form.Values())
						}
					})
					d.Button("取消").OnClick(func() {
						s.CloseSourceForm()
					})
				})
			} else {
				ui.Dynamic(func() {
					_ = s.OverlayVersion()
					if form.QR != nil {
						ui.Row().Style(style.Gap(tokens.Space16), style.Align(style.Center)).Children(func() {
							ui.Box().Style(
								style.Padding(tokens.Space8),
								style.Radius(d.Radius(tokens.RadiusMD)),
								style.Background(style.Hex("#FFFFFF")),
								style.BorderWidth(1),
								style.BorderColor(d.RimColor()),
								d.CardShadow(),
							).Children(func() {
								ui.Image(form.QR).Fit(ui.Contain).Style(style.Width(tokens.SourceQR), style.Height(tokens.SourceQR))
							})
							ui.Column().Style(style.Gap(tokens.Space6), style.Grow(1)).Children(func() {
								d.Text(tokens.Body, form.QRPhase).Style(style.FontWeight(500), style.TextColor(d.P.TextPrimary), style.Wrap(true))
								d.Text(tokens.Small, "用手机夸克 App 扫码确认后会自动完成登录。").
									Style(style.TextColor(d.P.TextSecondary), style.Wrap(true))
							})
						})
					}
				})
				ui.Row().Style(style.Gap(tokens.Space8)).Children(func() {
					ui.Dynamic(func() {
						_ = s.OverlayVersion()
						label := "扫码登录"
						if form.QR != nil {
							label = "刷新二维码"
						}
						d.PrimaryButton(label).Disabled(form.Busy).OnClick(func() {
							if a := s.SourceActionsOf(); a != nil {
								a.LoginQuark(form.Values())
							}
						})
					})
					d.Button("停止扫码").OnClick(func() {
						if a := s.SourceActionsOf(); a != nil {
							a.CancelSourceLogin()
						}
					})
					d.Button("取消").OnClick(func() {
						if a := s.SourceActionsOf(); a != nil {
							a.CancelSourceLogin()
						}
						s.CloseSourceForm()
					})
				})
				d.Text(tokens.Overline, "也可以把浏览器里的 Cookie 请求头粘贴到下面（明文仅显示在输入框里，保存进钥匙串）：").
					Style(style.TextColor(d.P.TextTertiary), style.Wrap(true))
				sourceField(d, "Cookie", "__pus=…; __puus=…", &form.Cookie, s.OverlayVersion)
				d.Button("用 Cookie 登录").Disabled(func() bool {
					_ = s.OverlayVersion()
					return form.Busy
				}).OnClick(func() {
					if a := s.SourceActionsOf(); a != nil {
						a.AddQuarkSource(form.Values())
					}
				})
			}
			ui.Dynamic(func() {
				_ = s.OverlayVersion()
				if form.Busy {
					ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
						ui.Spinner()
						d.Text(tokens.Small, "正在处理…").Style(style.TextColor(d.P.TextSecondary))
					})
				}
				if form.Message != "" {
					d.Text(tokens.Small, form.Message).Style(style.TextColor(d.P.Danger), style.Wrap(true))
				}
			})
		})
	})
}

func sourceField(d components.Design, label, hint string, value *string, sync func() uint64) {
	sig := components.BindString(value, sync)
	ui.Column().Style(style.Gap(4), style.Width(style.Fill)).Children(func() {
		d.Text(tokens.Overline, label).Style(style.TextColor(d.P.TextTertiary))
		ui.TextInput(sig).Placeholder(hint).OnChange(func() {
			*value = sig.Peek()
		}).Label(label).Style(style.Width(style.Fill))
	})
}

func sourceSecretField(d components.Design, label, hint string, value *string, sync func() uint64) {
	sig := components.BindString(value, sync)
	ui.Column().Style(style.Gap(4), style.Width(style.Fill)).Children(func() {
		d.Text(tokens.Overline, label).Style(style.TextColor(d.P.TextTertiary))
		ui.TextInput(sig).Password(true).Placeholder(hint).OnChange(func() {
			*value = sig.Peek()
		}).Label(label).Style(style.Width(style.Fill))
	})
}

func startSourceRelogin(s *model.State, source library.Source) {
	s.SetError("")
	if s.Page() != model.PageSources {
		s.OpenPage(model.PageSources)
	}
	s.OpenSourceForm(source.Kind, source.ID)
	if source.Kind == model.SourceKindQuark {
		if a := s.SourceActionsOf(); a != nil {
			a.LoginQuark(s.SourceForm().Values())
		}
	}
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}

func sourceSummary(s *model.State) string {
	if len(s.Sources()) == 0 {
		return ""
	}
	return model.FormatCount(len(s.Sources()), "个来源") + " · " + model.FormatCount(s.Counts().Tracks, "首")
}
