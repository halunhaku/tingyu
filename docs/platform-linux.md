# 听屿 Linux / Omarchy 平台说明

听屿已将原 `tingyu-omarchy` 仓库合并入统一主仓 [halunhaku/tingyu](https://github.com/halunhaku/tingyu)，与 macOS 和 Windows 共享同一套 Go + MyGo 1.0 + libmpv 客户端代码。

当前处于预览迭代阶段：构建、窗口、曲库、播放、MPRIS、Omarchy 主题跟随、夸克网盘登录、听屿服务端远程来源与本地安装都已跑通（出声与夸克登录由作者本人实测确认）；**正式发版分发、WebDAV 在 Linux 上的验收与真键盘媒体键仍在完善中**。

![听屿 Omarchy 版曲库界面：强调色与圆角跟随 Omarchy 桌面](screenshots/omarchy/readme-library.png)

## 已跑通

| 项 | 证据 |
|---|---|
| 构建与测试 | Go 1.27.3、`CGO_ENABLED=0`；`go test -short ./...` 全绿；`GOOS=windows`/`darwin` 交叉编译通过；CI（`linux.yml`）每次推送都跑 |
| 窗口 | Hyprland/Wayland 下开窗，从 `main` 到就绪约 190–300 ms，1.6 分数缩放下渲染正常 |
| 曲库与数据目录 | XDG 路径 `~/.local/share/com.halunhaku.tingyu`（相对的 `XDG_DATA_HOME` 按规范忽略），`TINGYU_DATA_DIR` 可覆盖 |
| 播放内核 | 系统 libmpv 0.41 按 `libmpv.so.2` → `.1` → `.0` 自动加载，client API 2.5，不需要 `MPV_LIB` |
| 播放验收 | 内置 harness 在 Linux 上 **27/27**：9 种格式 + seek、远端鉴权/Range/无长度流、gapless、loop、倍速、音量、200 首连播；`AO: [pipewire]` 9/9，采样率跟随源，underrun 0 |
| 出声 | 作者本人试听确认：有声音，切歌、进度、结尾都正常 |
| 云盘 | 夸克网盘扫码登录验证通过；WebDAV 尚未在 Linux 上验收 |
| 听屿服务端 | 桌面端统一来源层新增 `tingyu_server` 适配器：连接软路由 / NAS 上的 `tingyu-server`，支持带 Bearer 鉴权的封面缓存、远程播放与收藏 / 歌词 / 播放记录写穿；与 Android 端、服务端内置 Web 端共用同一份曲库 |
| MPRIS | `playerctl` 可见可控：title/artist/album/`mpris:length`/封面都对，`play-pause`、`next`、`previous`、`position` 生效；播完为 `Stopped`，换曲位置归零 |
| 桌面观感 | 跟随 Omarchy 的 `accent` 与 Hyprland 的 `decoration:rounding`，主题切换 2 秒内生效；检测到桌面主题时设置页自动显示「跟随桌面主题」开关 |
| 文件对话框 | 默认设置 `GTK_USE_PORTAL=1` 走 `xdg-desktop-portal`（进程内 GTK 选择器在 Hyprland 下会把确认按钮摆到屏幕外；手动设置 `GTK_USE_PORTAL` 可覆盖默认值）；对应 `pkgbuild/PKGBUILD` 的 `optdepends=('xdg-desktop-portal: native file chooser dialog')` |
| 桌面集成 | 「显示所在文件夹」走 `FileManager1`，失败回退 `xdg-open`；一库一实例，第二次启动只是把窗口提到前台 |
| 安装与打包 | `./scripts/linux-install.sh` 装到 `~/.local/bin` + 应用启动器，无 root；`pkgbuild/PKGBUILD` 声明 `makedepends=('go>=1.27')` 并带 `check()`（`CGO_ENABLED=0 go test -short ./...`），可 `makepkg` 出包（`makepkg` 默认会跑 `check()`，跳过可用 `--nocheck`） |

## 从源码构建

需要 x86_64 的 Omarchy（或具备对应运行库的 Linux 桌面），以及网络访问 Go 模块与下载站点。脚本不向系统安装 Go，也不改 PATH；工具链默认放在 `~/.local/share/tingyu-tools`，可用 `--tools` 或 `TINGYU_TOOLS` 指定。

```bash
git clone https://github.com/halunhaku/tingyu.git
cd tingyu/client

# 下载并校验 Go 1.27.3，顺带检查运行库
./scripts/linux-setup.sh

# 构建 build/tingyu
./scripts/linux-build.sh

# 安装到用户目录，出现在应用启动器里（无 root）
./scripts/linux-install.sh

# 或者直接启动（会自动使用系统 libmpv）
./build/tingyu
```

运行库由 Omarchy 自带：`gtk3`、`webkit2gtk-4.1`、`libsecret`、`mpv`；文件选择对话框推荐同时安装 `xdg-desktop-portal`（Omarchy 默认已带 `xdg-desktop-portal-gtk`）。

### PKGBUILD 打包

```bash
cd pkgbuild
makepkg -si
```

`pkgbuild/PKGBUILD` 的 `check()` 会在 `client/` 下执行 `CGO_ENABLED=0 go test -short ./...`（与 CI 相同的快速门禁）；`pkgver` 需与 `client/mygo.json`、`client/internal/ui/model/state.go` 保持一致（`client/scripts/check-versions.sh` 校验）。

## 已知限制

- **窗口标识**：Wayland 的 app id 取二进制名（`tingyu`），`.desktop` 里用 `StartupWMClass=tingyu` 对齐。
- **真键盘媒体键**：主要经 `playerctl` 模拟验证，Omarchy 的真实链路（Hyprland → omarchy-shell → MPRIS）仍待进一步验收。
- **WebDAV**：尚未在 Linux 上完成验收；拖入目录也待验收。
- **硬件解码**：不参与播放路径（`vo=null`、`audio-display=no`）。
- **性能门槛**：`internal/shell` 的 10000 行滚动 p95 闸门（16.7 ms）在共享 runner 上存在波动，CI 使用 `go test -short` 跳过该项。

## 相关文档

- [项目首页](../README.md)
- [桌面端源码与构建说明](../client/README.md)
- [Android 客户端](../android/README.md) · [Windows 平台说明](platform-windows.md)
- [服务端 API 契约](server-api.md) · [iStoreOS / 软路由部署与内置 Web 管理端](../deploy/istoreos/README.md)
