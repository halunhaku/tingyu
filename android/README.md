# 听屿 Android 客户端

听屿（Tingyu）的 Android 客户端：一个本地优先的音乐播放器，支持 SAF 本地文件夹、WebDAV 与夸克网盘三类曲库来源。

## 功能

- **来源与曲库**：通过 SAF 授权本地音乐文件夹，或连接 WebDAV / 夸克网盘；支持扫码登录夸克、目录选择、增量同步与曲库合并；本地封面以内容寻址方式缓存在 `filesDir/covers`。
- **曲库与歌单**：全部歌曲、专辑、艺术家、搜索、歌单与收藏；支持播放历史与播放次数统计。
- **后台播放**：基于 Media3 ExoPlayer + `MediaSessionService`（`TingyuPlaybackService`）的后台播放、通知栏 / 锁屏 / 蓝牙控制；支持单曲 / 列表循环、随机播放、队列编辑与预取；按请求 URI 精确注入 Cookie / Authorization 请求头，避免跨来源泄露，并在夸克直链失效时自动刷新重试。
- **歌词与元数据**：LRCLIB、网易云、QQ 音乐、酷狗多源并行歌词搜索与排序；iTunes Search 补齐封面 / 专辑信息；支持 OpenAI 兼容接口的 AI 元数据补全。
- **主题与交互**：方向 A 深浅双主题（跟随系统或手动切换），动态系统栏图标对比度；Edge-to-Edge 全面屏布局与手势 / 状态栏安全区避让，紧凑底部导航与宽屏侧边导航自适应。

## 目录结构

```
android/
├── app/src/main/AndroidManifest.xml       # 权限、Activity 与 TingyuPlaybackService 注册
├── app/src/main/java/com/halunhaku/tingyu/
│   ├── MainActivity.kt / TingyuApplication.kt
│   ├── di/                                 # 手动依赖图 AppContainer
│   ├── data/                               # Room 实体/DAO、DataStore 设置、加密凭据、曲库仓库
│   ├── domain/                             # 领域模型、接口与 LRC 解析
│   ├── sources/                            # SAF / WebDAV / 夸克客户端、Cookie 管理、封面缓存、同步协调器
│   ├── enrich/                             # 多源歌词、元数据与 AI 补全
│   ├── playback/                           # ExoPlayer 控制器、队列引擎、Media3 服务、错误映射与链接恢复
│   └── ui/                                 # theme / components / navigation / screens / player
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
