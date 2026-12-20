# 听屿 Windows 平台说明

听屿已将原 `tingyu-windows` 仓库合并入统一主仓 [halunhaku/tingyu](https://github.com/halunhaku/tingyu)，与 macOS 和 Linux 共享同一套 Go + MyGo 1.0 + libmpv 客户端代码。

当前为开发预览版，已在 Windows 11 x64 本机完成构建、窗口交互、SQLite 持久化及播放内核验证。尚未完成干净机器分发、安装包、签名及全部云盘流程验收。

## 界面截图

以下截图使用独立演示曲库和程序生成的两秒测试音轨，不包含个人音乐、账号或密钥。

**曲库：目录导入、搜索、排序与底部播放控制。**

![听屿 Windows 版曲库界面](screenshots/windows/library.png)

**设置 → 元数据：补全入口、执行统计与封面缓存。**

![听屿 Windows 版元数据设置](screenshots/windows/metadata.png)

## 已实现

- Windows 原生窗口、Ctrl 快捷键提示、关闭最后一个窗口退出，以及 Windows 用户数据目录（`%APPDATA%\com.halunhaku.tingyu`）。
- 复用本地曲库、播放队列、收藏、歌单和来源管理界面。
- 支持**听屿服务端（`tingyu_server`）远程来源**：填写服务端地址与访问令牌后连接软路由 / NAS 上的 `tingyu-server`，支持带 Bearer 鉴权的封面缓存、远程播放（mpv 直连 `/stream`）与收藏 / 歌词 / 播放记录写穿；凭据存入 Windows 凭据管理器。
- Windows 凭据管理器保存 WebDAV 密码、夸克 Cookie、服务端 Token 与 AI API Key。
- 手动元数据重搜；手动批量补全与启动自动补全配额分离。
- 独立 AI 连接测试、服务商下拉选择、单首与批量识别；先预览建议，确认后搜索和写回。
- QQ 音乐、网易云、酷狗与 LRCLIB 歌词候选搜索、预览和单独保存。
- 导入 LRC/TXT 或粘贴歌词，支持 UTF-8（含 BOM）、UTF-16 和 GB18030；保存只更新歌词，保护期间产生的新修改。

## 从源码构建

在准备存放项目的目录打开 PowerShell：

```powershell
git clone https://github.com/halunhaku/tingyu.git
cd tingyu

# 下载并校验固定版本 Go、libmpv 和 SQLite，工具默认放在 G:\tingyu-windows-tools
powershell -ExecutionPolicy Bypass -File .\client\scripts\windows-setup.ps1

# 构建程序
powershell -ExecutionPolicy Bypass -File .\client\scripts\windows-build.ps1

# 启动
.\client\build\tingyu.exe
```

没有 G 盘时，请给两个脚本指定相同的 `-Tools` 目录，例如：

```powershell
$toolsDir = Join-Path $env:LOCALAPPDATA "Tingyu-Windows-Tools"
powershell -ExecutionPolicy Bypass -File .\client\scripts\windows-setup.ps1 -Tools $toolsDir
powershell -ExecutionPolicy Bypass -File .\client\scripts\windows-build.ps1 -Tools $toolsDir
.\client\build\tingyu.exe
```

Go 版本以 [client/go.mod](../client/go.mod) 为准（目前为 1.27.3）。

## 数据目录与环境变量

- 默认曲库目录为 `%APPDATA%\com.halunhaku.tingyu`，可通过 `TINGYU_DATA_DIR` 覆盖。
- `TINGYU_READ_ONLY=1` 启用只读模式。
- `TINGYU_ENRICH_AUTO=0` 关闭启动自动联网补全。
- `TINGYU_STARTUP_LOG` 指定启动日志输出路径。

## 相关文档

- [Windows W0 验收记录](windows-w0.md)
- [截图说明](screenshots/windows/README.md)
- [项目首页](../README.md)
- [桌面端源码与构建说明](../client/README.md)
- [Android 客户端](../android/README.md) · [Linux / Omarchy 平台说明](platform-linux.md)
- [服务端 API 契约](server-api.md) · [iStoreOS / 软路由部署与内置 Web 管理端](../deploy/istoreos/README.md)
