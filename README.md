<p align="center">
  <img src="client/resources/icon.png" width="128" alt="听屿应用图标" />
</p>

<h1 align="center">听屿</h1>

<p align="center">
  <strong>把你的音乐，留在自己的岛屿。</strong><br />
  一套连接本地文件夹、WebDAV、夸克网盘与听屿服务端的跨平台音乐生态：<br />
  桌面三端（macOS · Linux / Omarchy · Windows）+ Android 原生端 + 无头服务端 <code>tingyu-server</code>（软路由 / NAS / Tailscale，内置 Web 管理与试听端）。
</p>

<p align="center">
  <img src="https://img.shields.io/badge/macOS-13%2B-242428?style=flat-square&logo=apple&logoColor=white" alt="macOS 13 或更高版本" />
  <img src="https://img.shields.io/badge/Linux-Omarchy%20%2F%20Wayland-242428?style=flat-square&logo=linux&logoColor=white" alt="Linux / Omarchy" />
  <img src="https://img.shields.io/badge/Windows-11%20x64-242428?style=flat-square&logo=windows&logoColor=white" alt="Windows" />
  <img src="https://img.shields.io/badge/Android-8.0%2B-242428?style=flat-square&logo=android&logoColor=3DDC84" alt="Android 8.0 或更高版本" />
  <img src="https://img.shields.io/badge/Server-Linux%20amd64%20%2F%20arm64-242428?style=flat-square&logo=linux&logoColor=white" alt="tingyu-server 无头服务端" />
  <img src="https://img.shields.io/badge/Web-Admin%20%26%20Player-242428?style=flat-square" alt="内置 Web 管理与试听端" />
  <img src="https://img.shields.io/badge/Go-1.27-242428?style=flat-square&logo=go&logoColor=00ADD8" alt="Go 1.27" />
  <img src="https://img.shields.io/badge/UI-MyGo%201.0-242428?style=flat-square" alt="MyGo 1.0" />
  <img src="https://img.shields.io/badge/播放器-libmpv-242428?style=flat-square" alt="播放内核 libmpv" />
  <img src="https://img.shields.io/badge/License-MIT-242428?style=flat-square" alt="MIT 协议" />
</p>

<p align="center">
  <a href="#界面预览">界面预览</a> &nbsp;·&nbsp;
  <a href="#主要功能">主要功能</a> &nbsp;·&nbsp;
  <a href="#开始使用">开始使用</a> &nbsp;·&nbsp;
  <a href="#从源码构建">从源码构建</a> &nbsp;·&nbsp;
  <a href="#项目文档">项目文档</a>
</p>

<br />

<p align="center">
  <img src="docs/readme/library-dark.png" alt="听屿曲库界面：侧栏、专辑、曲目列表和底部播放控制" />
</p>

<p align="center"><sub>一个安静的空间，收藏你自己的音乐。</sub></p>

## 把音乐收在一起

音乐不必只待在一个地方。把本地文件夹、私人云盘或一台自己托管的听屿服务端添加到听屿，在同一份曲库中跨设备浏览、搜索和播放。

| 本地文件夹 | WebDAV | 夸克网盘 | 听屿服务端（`tingyu_server`） |
|:---|:---|:---|:---|
| 选择音乐目录，扫描并整理到曲库。 | 连接坚果云、Nextcloud 等 WebDAV 存储。 | 登录后选择需要同步的文件夹。 | 连接运行在软路由 / NAS 上的 `tingyu-server`，共享同一份曲库；桌面端、Android 端与内置 Web 端均可直接连接。 |

## 主要功能

- **你的私人曲库**：按曲目、专辑、艺术家浏览，搜索歌曲，收藏喜欢的音乐并创建歌单。
- **专注聆听**：全屏播放界面展示封面、歌词和播放队列，背景随封面变化。
- **一台软路由，全屋曲库**：无头服务端 `tingyu-server`（Linux amd64 / arm64，适配 iStoreOS / OpenWrt 软路由与 NAS）内置 **Web 管理端与网页试听播放器**；浏览器直接打开 `http://<路由IP或Tailscale IP>:8787/` 即可管理曲库、扫码登录夸克、补全元数据并试听音乐。
- **Android 原生端**：支持 SAF 本地文件夹、WebDAV、夸克网盘与听屿服务端四类来源；夸克支持一键授权 / WebView 登录，并可把 Cookie 直接推送到软路由；远程管理中心可操作服务端来源、免 AI 批量补全、AI 配置与歌词搜索。
- **歌词与元数据**：支持 QQ 音乐、网易云、酷狗、LRCLIB、iTunes 多源补全与统一匹配，支持**免 AI 多源批量补全**与**手动编辑歌名 / 歌手 / 专辑 / 封面**；支持独立歌词搜索/预览/导入（LRC/TXT），并可选配置 OpenAI 兼容模型进行单首与批量 AI 元数据识别。
- **跨端同步**：收藏、歌单、歌词与播放记录在服务端与各端之间同步；桌面端接入 `tingyu_server` 后支持带鉴权的封面缓存、远程播放与写穿，Android 用 Pending Outbox 在离线/断网时可靠排队写操作。
- **原生播放体验**：支持系统媒体键与「正在播放」（macOS Now Playing / Linux MPRIS / Windows SMTC），单实例保护，macOS 关闭窗口后继续播放；Android 基于 Media3 ExoPlayer 后台播放，支持切网续播与直链自动刷新。
- **自己的数据**：桌面端曲库保存在本机，云盘与 AI 凭据保存在系统钥匙串 / 凭据管理器；服务端数据保存在你自己的硬盘上，敏感凭据以 AES-256-GCM 加密落盘。

## 界面预览

<p align="center">
  <img src="docs/readme/now-playing-dark.png" alt="听屿正在播放界面：封面、歌词、播放进度和待播队列" />
</p>

<p align="center"><sub>正在播放 · 跟着歌词，慢慢听。</sub></p>

> 截图由当前应用界面渲染，曲目、歌词与封面均为演示内容。

## 开始使用

听屿由四端组成，共享同一套曲库模型与协议：

- **桌面三端**（`client/`）：同一套 Go + MyGo 1.0 + libmpv 代码，支持 **macOS 13+**、**Linux（Omarchy / Wayland）** 与 **Windows 11 x64**，可连接本地文件夹、WebDAV、夸克网盘与听屿服务端。
- **Android 原生端**（`android/`）：Kotlin + Jetpack Compose + Media3 ExoPlayer，支持四类来源与远程软路由管理中心。
- **无头服务端**（`client/cmd/tingyu-server`）：无界面常驻运行在软路由 / NAS / Linux 主机，提供 HTTP / 流媒体 API，并内置 Web 管理与试听端。
- **内置 Web 端**：由服务端内嵌，浏览器访问即用，无需安装。

1. 打开客户端（桌面 / Android）或浏览器打开服务端 Web 端，选择 **添加音乐来源**。
2. 选择本地文件夹，或连接你的 WebDAV / 夸克网盘 / 听屿服务端。
3. 等待扫描完成，在曲库中选择一首歌开始播放。

> **获取应用**：在 [GitHub Releases](https://github.com/halunhaku/tingyu/releases) 按版本标签选择产物：
>
> - `v*`（如 `v0.2.0`）：macOS 桌面通用版 DMG（Linux 可源码构建或 `pkgbuild/PKGBUILD` 打包，Windows 按平台文档构建）。
> - `android-v*`（最新 `android-v0.1.4-alpha`）：Android APK（Android 8.0+）。
> - `server-v*`：无头服务端 `tingyu-server` 静态二进制（Linux amd64 / arm64）与 iStoreOS 部署文件。
>
> 也可按下方各端说明从源码构建。

## 从源码构建

### macOS（13+）

需要 macOS 13+、Go 1.27.3 或兼容版本，以及 Xcode Command Line Tools。首次构建需要联网下载项目固定版本的 mpv / FFmpeg frameworks。

```bash
git clone https://github.com/halunhaku/tingyu.git
cd tingyu/client

./scripts/fetch-frameworks.sh
SIGN_IDENTITY=- ./scripts/bundle.sh
```

构建完成后，应用位于 `client/build/darwin-arm64/听屿.app`。上面的命令使用临时签名，适合本机开发；使用自己的签名证书时，设置 `SIGN_IDENTITY`。完整的运行、测试、签名和打包说明见 [客户端开发文档](client/README.md)。

### Linux（Omarchy / Wayland）

使用系统自带的 `gtk3`、`webkit2gtk-4.1`、`libsecret`、`mpv`（自动按 SONAME 加载 `libmpv`，支持 MPRIS 与 Omarchy / Hyprland 主题跟随）。详细说明与 PKGBUILD 打包见 [Linux / Omarchy 平台文档](docs/platform-linux.md)。

```bash
git clone https://github.com/halunhaku/tingyu.git
cd tingyu/client

./scripts/linux-setup.sh
./scripts/linux-build.sh
./scripts/linux-install.sh   # 可选：安装到 ~/.local/bin 与应用启动器
```

### Windows（11 x64）

详见 [Windows 平台文档](docs/platform-windows.md)。

```powershell
git clone https://github.com/halunhaku/tingyu.git
cd tingyu

powershell -ExecutionPolicy Bypass -File .\client\scripts\windows-setup.ps1
powershell -ExecutionPolicy Bypass -File .\client\scripts\windows-build.ps1
.\client\build\tingyu.exe
```

### Android（8.0+）

需要 JDK 17 与 Android SDK（platform 35、build-tools 35.0.0），详见 [Android 客户端文档](android/README.md)。

```bash
cd android
./gradlew testDebugUnitTest lintDebug assembleDebug
```

### 无头服务端（Linux amd64 / arm64）

使用 `-tags tingyu_headless` 静态交叉编译，不依赖路由器上的 Go 或 C 库：

```bash
./client/scripts/server-build.sh all   # 产出 build/server/tingyu-server-linux-{amd64,arm64}
```

部署到 iStoreOS / OpenWrt 的完整步骤见 [iStoreOS 部署指南](deploy/istoreos/README.md)，接口契约见 [服务端 API 文档](docs/server-api.md)。

<details>
<summary><strong>常用开发命令</strong></summary>

```bash
cd client

CGO_ENABLED=0 go build ./...
CGO_ENABLED=0 go vet ./...
CGO_ENABLED=0 go test ./...
gofmt -l .
```

</details>

## 数据与隐私

- 曲库、封面和设置保存在各平台用户数据目录：
  - macOS：`~/Library/Application Support/com.halunhaku.tingyu/`
  - Linux：`~/.local/share/com.halunhaku.tingyu/`（遵循 `XDG_DATA_HOME`）
  - Windows：`%APPDATA%\com.halunhaku.tingyu\`
- WebDAV 密码、夸克登录凭据、服务端 Token 与 AI API Key 保存在系统凭据存储（macOS 钥匙串 / Linux libsecret / Windows 凭据管理器）；Android 使用加密凭据存储，不把 Token 明文写入数据库。
- 无头服务端的数据保存在 `TINGYU_DATA_DIR`（如 `/mnt/sda1/tingyu-data`）：`library.sqlite`（WAL）、`covers/`、`server-settings.json`（非敏感 AI 配置）、`credentials.enc`（AES-256-GCM 加密凭据）以及未设置 `TINGYU_SECRET_KEY` 时自动生成的 `credentials.key`；目录与凭据文件均为仅本机可读（0700 / 0600）。详见 [iStoreOS 部署指南](deploy/istoreos/README.md)。
- 项目不提供音乐资源；播放内容来自你添加的本地文件或个人云存储。
- 开发和验收时可使用 `TINGYU_DATA_DIR` 指向数据副本；数据备份、只读模式与恢复说明见 [客户端开发文档](client/README.md)。

## 项目文档

| 内容 | 入口 |
|:---|:---|
| 桌面客户端与服务端源码结构、构建与数据目录 | [client/README.md](client/README.md) |
| Android 客户端（四类来源、远程管理中心、构建与发布） | [android/README.md](android/README.md) |
| 无头服务端 HTTP / 流媒体 API 契约 | [docs/server-api.md](docs/server-api.md) |
| iStoreOS / 软路由部署与内置 Web 端 | [deploy/istoreos/README.md](deploy/istoreos/README.md) |
| Linux / Omarchy 平台说明 | [docs/platform-linux.md](docs/platform-linux.md) |
| Windows 平台说明 | [docs/platform-windows.md](docs/platform-windows.md) |
| 当前设计与界面实现 | [设计方向](docs/design/2026-10-26-ui-redesign-directions.md) · [UI 实现计划](docs/UI_IMPLEMENTATION_PLAN.md) |
| 架构与迁移记录 | [macOS 客户端迁移方案](docs/plan/2026-10-25-macos-mygo-migration-plan.md) · [Omarchy 迁移记录](docs/plan/2026-11-12-omarchy-migration-scope.md) · [Windows W0 记录](docs/windows-w0.md) |
| 历史资料 | `docs/` 保留历史设计、迁移与验收记录。 |

<!-- project-status:start -->

**项目状态**：持续迭代中 · 桌面端 `0.2.0`（macOS / Linux / Windows 统一主仓）· Android `0.1.4-alpha` · 无头服务端 `server-v*`（含内置 Web 管理与试听端）。

**项目导航**：[全部项目与维护安排](https://github.com/halunhaku)

<!-- project-status:end -->

## 开源协议

基于 [MIT License](LICENSE) 开源。听屿不内置、不提供、不分发音乐音频资源；请使用你有权访问的内容。
