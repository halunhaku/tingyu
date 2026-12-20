# 听屿 Android 客户端

听屿（Tingyu）的 Android 原生客户端：一个本地优先的音乐播放器，支持 **SAF 本地文件夹、WebDAV、夸克网盘与听屿服务端（`tingyu_server`）** 四类曲库来源，并内置面向 Soft Router / 无头服务端（`tingyu-server`）的远程管理中心。

当前版本 `0.1.4-alpha`（Android 8.0+ / minSdk 26）。

## 功能

- **四类来源**：
  - SAF 授权本地音乐文件夹；
  - WebDAV（坚果云、Nextcloud 等）；
  - 夸克网盘（扫码登录、夸克 App 一键授权、WebView 登录或导入 Cookie，目录选择与增量同步）；
  - **听屿服务端**（局域网或 Tailscale 上的 `tingyu-server`，Bearer Token 鉴权，同步远程曲库、封面、收藏、歌单与播放记录）。
  - 本地封面以内容寻址方式缓存在 `filesDir/covers`。
- **远程软路由管理中心**：
  - 独立全屏管理中心（根 overlay + `safeDrawingPadding`，避开全面屏手势与输入法），支持直接在手机上管理软路由上的来源：添加本地目录、添加/更新 WebDAV、夸克扫码或「夸克 App 一键授权 / WebView 登录 / 导入 Cookie」后**把 Cookie 推送到软路由**并选择音乐目录、重新登录夸克；
  - 常驻「同步到本机」按钮；查看服务端版本、曲库统计、扫描任务与同步状态；删除远端来源后联动刷新本地；
  - **免 AI 多源批量补全**（不调用 AI，逐首用 QQ 音乐 / 网易云 / 酷狗 / LRCLIB 等来源匹配歌名、歌手、专辑、封面与歌词）与**远端 AI 补全管理**（启用开关、Base URL / 模型 / API Key、批量 AI 补全、任务进度与取消）。
- **服务端能力对齐**：对接 `POST /api/v1/tracks/{id}/enrich`、`POST /api/v1/enrich/batch`、`PATCH /api/v1/tracks/{id}` 与 `GET /api/v1/lyrics/search`；服务端来源曲目的补全 / 手动编辑走服务端而非本机，服务端歌词搜索与候选采用同样走远端。
- **可靠的跨端同步**：
  - 收藏、歌词、歌单与播放记录在本地与服务端之间双向同步；服务端来源以服务端元数据与封面为权威；
  - **Pending Outbox** 离线可靠队列：写操作先本地生效并入队（同曲收藏/歌词合并），同步前先 flush，断网或失败不丢改动；
  - 跨来源曲目不会误入服务端映射歌单，远端歌单删除会同步清理本地镜像。
- **版本化 Bearer 封面缓存**：封面 URL 统一走 `/api/v1/tracks/{id}/cover` 并附加内容版本参数，经 OkHttp 拦截器附加 `Authorization: Bearer <token>`；Token 不写入 Room 数据库，修复服务端更新封面或元数据后手机仍显示旧缓存的问题。
- **原地更新 Token**：可在来源编辑对话框中更新服务端地址与 Token，无需删除来源或重建曲库；401 时提示到来源中更新 Token。
- **曲库与歌单**：全部歌曲、专辑、艺术家、搜索、歌单与收藏；支持播放历史与播放次数统计。
- **后台播放**：基于 Media3 ExoPlayer + `MediaSessionService`（`TingyuPlaybackService`）的后台播放、通知栏 / 锁屏 / 蓝牙控制；支持单曲 / 列表循环、随机播放、队列编辑与预取；按请求 URI 精确注入 Cookie / Authorization 请求头，避免跨来源泄露，并在夸克直链失效时自动刷新重试；Wi-Fi ↔ 5G / Tailscale 切网后自动续播；区分 401（Token 无效/过期）、422（上游凭据失效）、403（只读）等错误提示；记播在播放达到阈值（5 秒或 20% 进度）后触发。
- **歌词与元数据**：LRCLIB、网易云、QQ 音乐、酷狗多源并行歌词搜索与排序；iTunes Search 补齐封面 / 专辑信息；支持 OpenAI 兼容接口的 AI 元数据补全。
- **主题与交互**：方向 A 深浅双主题（跟随系统或手动切换），动态系统栏图标对比度；Edge-to-Edge 全面屏布局与手势 / 状态栏安全区避让，紧凑底部导航与宽屏侧边导航自适应。

## 目录结构

```
android/
├── app/src/main/AndroidManifest.xml       # 权限、Activity 与 TingyuPlaybackService 注册
├── app/src/main/java/com/halunhaku/tingyu/
│   ├── MainActivity.kt / TingyuApplication.kt
│   ├── di/                                 # 手动依赖图 AppContainer（含长短超时两个 HTTP client）
│   ├── data/                               # Room 实体/DAO、DataStore 设置、加密凭据、曲库仓库
│   ├── domain/                             # 领域模型、接口与 LRC 解析
│   ├── sources/                            # SAF / WebDAV / 夸克 / 听屿服务端客户端、Cookie 管理、封面缓存、同步协调器
│   │   ├── TingyuServerClient.kt           # 听屿服务端 API 客户端（Bearer、路径编码、错误分类）
│   │   ├── TingyuServerSync.kt             # 远程管理中心 + 双向同步（收藏/歌词/歌单/记播）
│   │   ├── TingyuServerCoverAuth.kt        # 版本化 /cover 的 Bearer 拦截器与内存 Token 注册表
│   │   ├── TingyuServerSourceEditor.kt     # 原地更新服务端地址 / Token 的纯逻辑
│   │   ├── PendingSyncOutbox.kt            # 离线写操作持久化队列
│   │   └── （夸克登录 UI 位于 ui/screens/sources）
│   ├── enrich/                             # 多源歌词、元数据与 AI 补全
│   ├── playback/                           # ExoPlayer 控制器、队列引擎、Media3 服务、错误映射、切网续播与链接恢复
│   └── ui/                                 # theme / components / navigation / screens / player
│       └── screens/
│           ├── sources/                    # 来源页、听屿服务端管理中心（主页面 / 添加子页 / overlay）、夸克登录
│           ├── common/EditRemoteTrackDialog.kt # 服务端曲目元数据手动编辑
│           └── library/                    # 曲库、专辑、艺术家、收藏、歌单、曲目操作
├── app/src/test/java/...                   # JVM 单元测试
└── gradle/libs.versions.toml               # 依赖版本目录
```

## 本地构建与测试

需要 JDK 17 与 Android SDK（platform 35、build-tools 35.0.0）：

```bash
cd android
JAVA_HOME=/path/to/jdk-17 ANDROID_HOME=/path/to/Android/Sdk \
  ./gradlew clean testDebugUnitTest lintDebug assembleDebug
```

Debug APK 输出在 `android/app/build/outputs/apk/debug/app-debug.apk`。

版本号默认从 `app/build.gradle.kts` 读取（当前 `versionName = 0.1.4-alpha`，`versionCode = 3`），可用 Gradle 属性或环境变量 `TINGYU_VERSION_NAME` / `TINGYU_VERSION_CODE` 覆盖。

## 发布流程

- 推送 `android-v*` 标签（或手动触发 workflow）由 `.github/workflows/android-release.yml` 发布安装包；
- `versionName` 由标签派生（如 `android-v0.1.4-alpha` → `0.1.4-alpha`），`versionCode` 由 semver 计算（`major*10000 + minor*100 + patch`，非数字标签回退为运行编号），保证单调递增可覆盖升级；
- 配置仓库签名 secrets（`ANDROID_KEYSTORE_BASE64` / `ANDROID_KEYSTORE_PASSWORD` / `ANDROID_KEY_ALIAS` / `ANDROID_KEY_PASSWORD`）时构建正式签名 Release APK，可直接覆盖升级；未配置时自动降级为随机签名的 Debug APK 并在 Release 说明中注明；
- 最新标签为 `android-v0.1.4-alpha`，产物发布在 [GitHub Releases](https://github.com/halunhaku/tingyu/releases)。

## 相关文档

- [项目首页](../README.md)
- [服务端 HTTP / 流媒体 API 契约](../docs/server-api.md)
- [iStoreOS / 软路由部署指南](../deploy/istoreos/README.md)
- [桌面端源码说明](../client/README.md)
- [Linux / Omarchy 平台说明](../docs/platform-linux.md) · [Windows 平台说明](../docs/platform-windows.md)
