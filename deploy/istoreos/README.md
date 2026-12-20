# Tingyu Server 部署指南（iStoreOS / Intel N150 + Tailscale + PassWall 2）

适用环境：iStoreOS 软路由（x86_64，Intel N150），运行 `tingyu-server` 无头服务端，监听局域网 / Tailscale，供 Android 手机端、桌面三端（macOS / Linux / Windows）与内置 Web 管理端远程访问曲库、播放音频流、管理来源与使用免 AI / AI 歌词与元数据补全。

接口契约见 [docs/server-api.md](../../docs/server-api.md)。部署套件包含：

- `deploy/istoreos/tingyu-server.init`：procd init 脚本
- `deploy/istoreos/tingyu-server.env.example`：环境变量样例
- `client/scripts/server-build.sh`：交叉编译脚本

> 约定：下文 `ROUTER=root@192.168.10.1` 为你的 iStoreOS 地址（按实际修改），`BASE=http://<服务端地址>:8787`，`TOKEN` 为 `TINGYU_AUTH_TOKEN`。所有 API 路径前缀为 `/api/v1`。

---

## 1. 交叉编译并上传到 iStoreOS（N150）

在开发机（仓库根目录 `/home/halunhaku/Work/tingyu`）执行：

```bash
# 默认构建 linux-amd64（N150 是 x86_64）
./client/scripts/server-build.sh linux-amd64

# 或同时构建 amd64 + arm64
./client/scripts/server-build.sh all
```

产物：

```
client/build/server/tingyu-server-linux-amd64
client/build/server/SHA256SUMS
```

脚本使用 `CGO_ENABLED=0 GOOS=linux GOARCH=<arch> go build -tags tingyu_headless -trimpath -ldflags="-s -w -X main.version=..." -o build/server/tingyu-server-linux-<arch> ./cmd/tingyu-server`，版本号默认取 `git describe --tags --always --dirty`，也可用 `TINGYU_VERSION=v0.3.0` 覆盖。构建出的二进制不依赖路由器上的 Go 工具链或 C 库。

> `cmd/tingyu-server` 已在仓库中（`-tags tingyu_headless`）；推送 `server-v*` 标签时 `.github/workflows/server-release.yml` 会自动测试、交叉编译并发布 linux-amd64 / linux-arm64 静态二进制与 iStoreOS 部署文件。

上传并安装：

```bash
# 在开发机执行；二进制约几十 MB，建议先传到 /tmp 再移到 /usr/bin
scp client/build/server/tingyu-server-linux-amd64 $ROUTER:/tmp/tingyu-server

ssh $ROUTER '
  chmod 755 /tmp/tingyu-server
  mv /tmp/tingyu-server /usr/bin/tingyu-server
  # 可选：校验（在开发机比对 SHA256SUMS）
  /usr/bin/tingyu-server -version 2>/dev/null || true
'
```

在开发机校验哈希：

```bash
cd client/build/server
sha256sum -c SHA256SUMS
# 路由器上也可：
ssh $ROUTER 'sha256sum /usr/bin/tingyu-server'
# 与 SHA256SUMS 中 tingyu-server-linux-amd64 的哈希比对即可
```

上传部署文件：

```bash
ssh $ROUTER 'mkdir -p /etc/tingyu-server'
scp deploy/istoreos/tingyu-server.init $ROUTER:/etc/init.d/tingyu-server
scp deploy/istoreos/tingyu-server.env.example $ROUTER:/etc/tingyu-server/tingyu-server.env.example
ssh $ROUTER 'chmod 755 /etc/init.d/tingyu-server'
```

确认架构：

```bash
ssh $ROUTER 'uname -m'   # 期望 x86_64
```

---

## 2. 数据目录放到持久化硬盘 / 外接盘（避开 overlay 与 `/tmp`）

**必须**把 `TINGYU_DATA_DIR` 放在持久化存储上：

- 不要放在 `/tmp`：它是 tmpfs，重启丢失且内存有限。
- 不要放在 OpenWrt 根文件系统的 overlay（`/overlay`，通常只有几十 MB）：曲库 `library.sqlite`、封面缓存 `covers/` 和服务端凭据都会持续增长，且刷机/重置会丢数据。
- 外接 USB 硬盘/SSD 通常挂载在 `/mnt/sda1`、`/mnt/sda2` 等（iStoreOS 的“磁盘挂载”页面可查看）。

查看挂载点：

```bash
ssh $ROUTER 'df -h; ls -la /mnt'
```

假设持久盘挂载在 `/mnt/sda1`，创建目录：

```bash
ssh $ROUTER '
  mkdir -p /mnt/sda1/tingyu-data /mnt/sda1/music
  ls -ld /mnt/sda1/tingyu-data /mnt/sda1/music
'
```

`TINGYU_DATA_DIR` 下会生成/使用：

```
/mnt/sda1/tingyu-data/
├── library.sqlite       # 与桌面端兼容的曲库（PRAGMA user_version = 2，WAL 模式；可能伴随 -wal / -shm 文件）
├── covers/              # 内容寻址封面缓存
├── server-settings.json # 非敏感 AI 配置（启用开关、预设、Base URL、模型），0600 明文保存
├── credentials.enc      # AES-256-GCM 加密凭据：WebDAV 密码 / 夸克 Cookie / AI API Key
└── credentials.key      # 未设置 TINGYU_SECRET_KEY 时自动生成的本地密钥文件（0600）
```

说明：

- 服务端启动时会把数据目录收紧为 `0700`，凭据文件与密钥文件为 `0600`；若设置了 `TINGYU_SECRET_KEY`，则不生成 `credentials.key`，由环境变量派生加密密钥。生成密钥后不要随意更换，否则已有凭据无法解密。
- `library.sqlite` 使用 WAL 模式（`synchronous=NORMAL`、`journal_size_limit=64 MiB`）以降低路由器闪存磨损；因此正在运行时可能同时看到 `library.sqlite-wal` / `library.sqlite-shm`。

注意：

1. 外接盘挂载要早于服务启动。`tingyu-server.init` 的 `START=99` 在大多数 fstab 挂载之后运行；若外接盘挂载较慢，确保服务启动时 `/mnt/sda1` 已挂载，**否则服务可能在 overlay 上新建空的 `/mnt/sda1/tingyu-data`**。启动前可用 `mountpoint -q /mnt/sda1 && echo mounted` 检查。procd 的 respawn 只能拉起崩溃进程，不能修正已写错位置的数据目录。
2. 首次启动时数据目录为空，服务端会用 `library.Create` 创建空曲库（schema 版本 2），不会破坏已有桌面端曲库。
3. **仅推荐桌面 → 服务端单向迁移 `library.sqlite`**：停服务后把桌面端的 `library.sqlite`（如有 `-wal`/`-shm` 一并复制，或先退出桌面端让 SQLite 完成 checkpoint）与 `covers/` 复制到该目录，再启动服务端；不要在两端同时写同一份数据库，也不要把桌面端直接指向服务端数据目录当共享盘。日常多端共享请统一由桌面端 / Android 端以 `tingyu_server` 来源连接服务端 API。
4. 备份时先 `/etc/init.d/tingyu-server stop`，再整体打包数据目录（SQLite、封面、配置、凭据与密钥一起）：

   ```bash
   ssh $ROUTER '
     /etc/init.d/tingyu-server stop
     tar czf /mnt/sda1/tingyu-data-backup-$(date +%Y%m%d).tgz -C /mnt/sda1 tingyu-data
     /etc/init.d/tingyu-server start
   '
   ```

---

## 3. 配置 `tingyu-server.env` 并启动服务

生成随机令牌和密钥（在路由器或开发机执行均可）：

```bash
openssl rand -hex 32      # TINGYU_AUTH_TOKEN
openssl rand -base64 32   # TINGYU_SECRET_KEY
```

> 若路由器没有 `openssl`，可用：`head -c 32 /dev/urandom | sha256sum | cut -d' ' -f1`（作为 token/secret 均可，secret 建议 32 字节以上高熵值）。

编辑配置：

```bash
ssh $ROUTER 'vi /etc/tingyu-server/tingyu-server.env'
```

样例（字段说明见 `deploy/istoreos/tingyu-server.env.example`）：

```sh
TINGYU_LISTEN="0.0.0.0:8787"
TINGYU_DATA_DIR="/mnt/sda1/tingyu-data"
TINGYU_AUTH_TOKEN="<用 openssl rand -hex 32 生成>"
TINGYU_SECRET_KEY="<用 openssl rand -base64 32 生成>"
TINGYU_MUSIC_DIRS="/mnt/sda1/music"
TINGYU_LOG_LEVEL="info"
```

权限收紧：

```bash
ssh $ROUTER 'chmod 600 /etc/tingyu-server/tingyu-server.env'
```

启动并设置开机自启：

```bash
ssh $ROUTER '
  /etc/init.d/tingyu-server enable
  /etc/init.d/tingyu-server start
  /etc/init.d/tingyu-server status
'
```

常用管理命令：

```bash
/etc/init.d/tingyu-server start
/etc/init.d/tingyu-server stop
/etc/init.d/tingyu-server restart
/etc/init.d/tingyu-server enable
/etc/init.d/tingyu-server disable
logread -f -e tingyu-server     # 或 logread -f | grep -i tingyu
```

init 脚本说明：

- 使用 OpenWrt `procd`（`USE_PROCD=1`，`START=99`，`STOP=10`），直接 `procd_set_param command /usr/bin/tingyu-server`，**不再用 root shell source env 文件**：脚本按白名单逐行解析 `TINGYU_*` 的 `KEY=VALUE`（支持 `#` 注释与单/双引号），通过 `procd_set_param env` 传给进程。
- 配置了 `procd_set_param respawn 3600 5 5`，进程异常退出会自动拉起；若 `TINGYU_DATA_DIR` 的父目录不存在（外接盘未挂载）或落在 `/tmp`、`/overlay`、`/root` 等易失/小容量分区，会在 `logread` 输出警告。
- 配置了 `procd_set_param term_timeout 15`：停机时先取消上下文、给 HTTP 3 秒排空再强制关闭，并给后台任务 / SQLite 4 秒收尾，避免 procd 默认 5 秒即 `SIGKILL`。
- 修改 `tingyu-server.env` 后需手动 `/etc/init.d/tingyu-server restart`。

### 防火墙与监听

- 如果只在 Tailscale 内使用：`TINGYU_LISTEN="0.0.0.0:8787"` 也可，但必须在防火墙中**禁止 WAN 侧访问 TCP 8787**，只允许 `tailscale` 接口（或 LAN）访问。
- 在 iStoreOS 防火墙页面添加规则：
  - 入站：源区域 `tailscale` / `lan`，协议 TCP，目标端口 `8787`，动作 `接受`；
  - 入站：源区域 `wan`，目标端口 `8787`，动作 `拒绝`（放在接受规则之后或作为默认拒绝即可）。
- 更收紧的做法：把 `TINGYU_LISTEN` 改为 `127.0.0.1:8787`，再用 `tailscale serve --bg http://127.0.0.1:8787` 暴露 HTTPS 的 MagicDNS 地址（见下一节）。

---

## 4. Tailscale 远程访问（MagicDNS / Tailscale IP）

### 4.1 在 iStoreOS 上运行 Tailscale

iStoreOS/OpenWrt 可安装 Tailscale（优先用软件中心/应用商店的 Tailscale 插件；命令行方式需先确保 `kmod-tun` 可用）：

```bash
opkg update
opkg install kmod-tun tailscale   # 包名以当前 iStoreOS 源为准
/etc/init.d/tailscale enable
/etc/init.d/tailscale start
tailscale up
```

按输出的登录链接在浏览器完成授权。确认状态和地址：

```bash
tailscale status
tailscale ip -4        # 例如 100.101.102.103
```

在 Tailscale 管理后台（Admin console）：
- 启用 **MagicDNS**，设备名例如 `tingyu-n150`，则完整域名形如 `tingyu-n150.<tailnet>.ts.net`；
- 确认手机/电脑也登录同一 tailnet，且 ACL 允许访问该设备的 TCP 8787。

### 4.2 客户端访问方式

- 使用 Tailscale IP（最稳妥，不依赖 DNS）：

  ```
  http://100.x.y.z:8787/api/v1
  ```

- 使用 MagicDNS：

  ```
  http://tingyu-n150:8787/api/v1
  ```

- 可选 HTTPS（`tailscale serve`）：

  ```bash
  # 先把 TINGYU_LISTEN 改为 127.0.0.1:8787 并重启服务
  tailscale serve --bg http://127.0.0.1:8787
  tailscale serve status
  # 客户端访问 https://tingyu-n150.<tailnet>.ts.net/api/v1
  ```

在远端（已加入 tailnet 的手机/电脑）先做健康检查：

```bash
curl -sS http://100.x.y.z:8787/api/v1/health
# {"status":"ok"}
```

> 若 MagicDNS 域名解析失败，通常是路由器上的 DNS 被 PassWall 劫持或 dnsmasq 未转发 `*.ts.net`。直接用 `100.x.y.z` 访问即可绕过；或确认 `tailscale0` 的 DNS（100.100.100.100）没有被 PassWall DNS 覆盖。

---

## 5. PassWall 2 / Xray 分流注意事项

`tingyu-server` 运行在软路由本机，而 iStoreOS 通常同时运行 PassWall 2 + Xray。错误的分流会导致 Tailscale 断连、国内歌词源变慢或 AI API 无法访问。建议按以下原则配置：

### 5.1 Tailscale UDP / DERP 不被代理劫持

- **关闭“代理路由器本机流量”全局开关**，或至少让 `tailscale0` 接口与 Tailscale 进程流量直连（PassWall 2 通常在“访问控制/分流规则”里按接口或进程/端口处理）。Tailscale 的 WireGuard 使用 UDP 41641（可被 NAT 映射到其他端口），直连失败时走 DERP（TCP 443 / UDP 3478）。如果这些流量被透明代理接管，会导致高延迟、断连或无法打洞。
- 在 PassWall 2 的直连/绕过列表中确保包含：
  - 接口 `tailscale0` 与网段 `100.64.0.0/10`（Tailscale CGNAT 地址段）；
  - 域名 `*.tailscale.com`、`controlplane.tailscale.com`、`log.tailscale.io`、`derp*.tailscale.com`（以及实际使用的 DERP 节点域名/IP）。
- 若 PassWall 启用了 Fake-IP / DNS 劫持，把 `*.ts.net`、`*.tailscale.com` 加入直连/自定义 DNS，避免 MagicDNS 被污染；或客户端直接使用 `100.x.y.z`。
- 防火墙需允许 `tailscale0` 区域入站到本机 8787（见第 3 节）。

### 5.2 国内歌词 / 元数据源直连

桌面端与无头服务端共享 `internal/metadata` 的源顺序（QQ 音乐、网易云、酷狗、LRCLIB、iTunes）。在国内网络下：

- **QQ 音乐、网易云音乐、酷狗应直连**（加入 PassWall 2 直连规则，优先于代理规则）：
  - `*.qq.com`、`*.y.qq.com`、`c.y.qq.com`
  - `*.music.163.com`、`*.163.com`
  - `*.kugou.com`
- **LRCLIB**（`lrclib.net`）和 **iTunes**（`itunes.apple.com`）按当前网络可达性选择直连或代理；如果走代理，确保服务端到上游的请求实际经过所选规则（服务端在路由器本机发起请求，必须让路由器本机流量命中分流规则，或通过环境变量代理）。
- 歌词搜索接口 `GET /api/v1/lyrics/search` 会对四个来源独立并发，单个来源失败不会阻塞其他来源；`failed_sources` 会标明不可用的源。

### 5.3 AI API 按需分流

- 国内 AI 接口建议直连：`api.deepseek.com`、`dashscope.aliyuncs.com`、`api.moonshot.cn`。
- 需要代理的接口（如 `api.openai.com`）：在 PassWall 2 中为域名配置代理节点；或让本机请求使用代理环境变量（Go 的 HTTP 客户端识别 `HTTPS_PROXY`/`HTTP_PROXY`，可在 `tingyu-server.env` 中追加 `HTTPS_PROXY="http://127.0.0.1:<本地代理端口>"`，注意这会让所有上游请求都走该代理，按需启用）。
- 本地 Ollama：`http://127.0.0.1:11434/v1` 属于本机回环，不应被代理规则劫持。
- AI 配置在客户端通过 `PUT /api/v1/settings/ai` 写入服务端并加密保存，API Key 不会出现在日志或响应中；若 AI 源被分流到错误线路，`POST /api/v1/tracks/{id}/enrich/ai` 可能返回 `422 ai_not_configured` 之外的 `502/504` 上游错误。

> 调整 PassWall 2 规则后建议重启服务并重新验证：`/etc/init.d/tingyu-server restart`，再用 `tailscale status` 和下方 `curl` 冒烟测试确认。

---

## 6. `curl` 冒烟验证

以下命令可在开发机或路由器本机执行。先设置变量：

```bash
BASE="http://100.x.y.z:8787"   # 或 http://192.168.10.1:8787
TOKEN="<你的 TINGYU_AUTH_TOKEN>"
```

### 6.1 健康检查（无需 Token）

```bash
curl -sS "$BASE/api/v1/health"
# 期望：{"status":"ok"}

# HEAD 同样支持（返回相同状态与头，不发送正文）
curl -sS -I "$BASE/api/v1/health"
```

### 6.2 带 Token 查系统信息与曲库

```bash
curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/info"

curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/sources"

curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/tracks?limit=5"

curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/albums?limit=5"

curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/artists?limit=5"
```

未带 Token 访问受保护端点应返回 `401`：

```bash
curl -sS -o /dev/null -w '%{http_code}\n' "$BASE/api/v1/info"
# 期望：401
```

### 6.3 触发扫描并轮询任务

扫描全部来源（返回 `job`）：

```bash
JOB=$(curl -sS -X POST -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/scan" | jsonfilter -e '@.job.id')
echo "job=$JOB"
curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/jobs/$JOB"
```

扫描单个来源（先取 `SOURCE_ID`，也可从 `GET /sources` 里查）：

```bash
SOURCE_ID=$(curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/sources" | jsonfilter -e '@.items[0].id')
curl -sS -X POST -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/sources/$SOURCE_ID/scan"
```

> 若路由器没有 `jsonfilter`，可用 `python3`/`jq` 从响应 JSON 中取 `job.id`，或直接查看 curl 输出。

### 6.4 Range 流测试

先取一个曲目 ID。注意曲目 ID 形如 `src-...::/mnt/sda1/music/a.flac`，作为路径段必须 URL 编码（`/` → `%2F`，空格 → `%20`）。在开发机可用 Python 生成：

```bash
TRACK_ID=$(curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/tracks?limit=1" | jsonfilter -e '@.items[0].id')
ENC=$(python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$TRACK_ID")
```

只拿响应头，验证 `206 Partial Content`、`Accept-Ranges: bytes`、`Content-Range`：

```bash
curl -sS -D - -o /dev/null \
  -H "Authorization: Bearer $TOKEN" \
  -H "Range: bytes=0-1023" \
  "$BASE/api/v1/tracks/$ENC/stream"
```

期望看到类似：

```
HTTP/1.1 206 Partial Content
Accept-Ranges: bytes
Content-Range: bytes 0-1023/32123456
Content-Length: 1024
Content-Type: audio/flac
```

验证查询参数 Token（模拟播放器直接拿 URL）：

```bash
curl -sS -D - -o /dev/null \
  -H "Range: bytes=0-1023" \
  "$BASE/api/v1/tracks/$ENC/stream?token=$TOKEN"
```

验证封面接口（有封面时应返回 `Content-Type: image/jpeg|png`、`ETag`、`Cache-Control`）：

```bash
curl -sS -D - -o /dev/null \
  -H "Authorization: Bearer $TOKEN" \
  "$BASE/api/v1/tracks/$ENC/cover"
```

验证播放记录（可选）：

```bash
curl -sS -X POST \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{}' \
  "$BASE/api/v1/tracks/$ENC/played"
```

### 6.5 歌词与 AI（可选）

```bash
# 多源歌词搜索
curl -sS -H "Authorization: Bearer $TOKEN" \
  "$BASE/api/v1/lyrics/search?title=%E5%9B%AD%E6%B8%B8%E4%BC%9A&artist=%E5%91%A8%E6%9D%B0%E4%BC%A6"

# AI 设置（脱敏）
curl -sS -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/settings/ai"
```

全部通过后，即可在 Android 手机端 / 桌面三端把服务地址填为 `http://100.x.y.z:8787`（或 MagicDNS 地址）、Token 填 `TINGYU_AUTH_TOKEN`，或直接用浏览器打开下一节的 Web 端。

---

## 7. 内置 Web 管理端与试听播放器

服务端内置一套暗色「静室」风格的 Web 管理端，静态资源通过 `//go:embed` 打包在同一个二进制里，无需额外部署：

- 打开方式：浏览器访问 `http://<路由IP或Tailscale IP>:8787/`（局域网或 Tailscale 均可；经 Tailscale 时流量由 WireGuard 加密）。
- 登录：首次打开输入 `TINGYU_AUTH_TOKEN`（页面标题「进入静室」），校验通过后令牌保存在浏览器 localStorage，可在页面内退出登录清空。
- 页面：概览、曲库、专辑、艺术家、歌单、音乐来源、AI 元数据补全；底部常驻试听播放器（封面、进度、播放队列、歌词抽屉、自动匹配歌词与 LRC 编辑保存），补全或手动编辑后队列信息同步刷新。
- 移动端：布局适配窄屏与安全区，手机浏览器也能直接管理和试听。
- 安全响应头：内置页面返回 `Content-Security-Policy`、`X-Frame-Options: DENY` 与 `Referrer-Policy: no-referrer`。

---

## 8. 夸克授权、免 AI 补全与手动编辑

### 8.1 夸克扫码与手机 Cookie 推送

- **Web 端扫码**：在「音乐来源」中新建或重新登录夸克，手机夸克 App 扫码确认后，Cookie 直接保存在软路由并加密落盘（`credentials.enc`）；任何 API 响应都不返回 Cookie。
- **Android 手机推送**：在手机端「听屿服务端远程管理中心」中可用夸克 App 一键授权 / WebView 登录 / 导入 Cookie，再通过 `POST /api/v1/sources/quark/cookie` 把 Cookie 推送到软路由，并在手机上选择要同步的音乐目录。

### 8.2 免 AI 多源批量匹配

- Web 端曲库页的「匹配歌曲信息」或接口 `POST /api/v1/enrich/batch`（可选 `limit` / `source_id`）会启动后台异步任务 `enrich_batch`，逐首调用免 AI 多源匹配（QQ 音乐 / 网易云 / 酷狗 / LRCLIB 等）并写回歌名、歌手、专辑、封面与歌词；可在任务列表取消，已写入结果保留。
- 同一任务在 Android 远程管理中心也可发起与查看进度。

### 8.3 手动编辑歌曲信息与歌词搜索

- Web 端曲目编辑弹窗与 `PATCH /api/v1/tracks/{id}` 可手动覆盖歌名、歌手、专辑、`cover_art_url`；`cover_art_url` 须为 `http/https` 地址或空串，非空时会清空旧本地封面并让 `/api/v1/tracks/{id}/cover` 返回 `302` 重定向到新地址。
- 歌词搜索 `GET /api/v1/lyrics/search` 并发查询四个来源，单个来源失败不阻塞其他来源；Web 端与 Android 远程曲目均支持搜索候选、预览与保存。
- 完整字段与错误码见 [docs/server-api.md](../../docs/server-api.md)。
