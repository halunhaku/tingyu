# Tingyu Server HTTP / 流媒体 API 契约（v1）

本文档是 `tingyu-server`（`client/cmd/tingyu-server`，构建标签 `tingyu_headless`）的 HTTP 接口规范，供 Android 端、桌面三端、内置 Web 端与其他兼容客户端共同遵守。

服务端直接复用 `client/internal/library`、`client/internal/sources`、`client/internal/enrich`、`client/internal/metadata`、`client/internal/scan`、`client/internal/images` 与 `client/internal/rangesrv` 中已验证的模型与行为；字段命名以本文档为准，语义以对应 Go 包为准。

## 客户端实现状态矩阵

| 客户端 | 实现状态 | 说明 |
|:---|:---|:---|
| 内置 Web 管理端与试听端（`client/internal/server/web`，`//go:embed`） | **已完整实现** | 登录鉴权、曲库 / 专辑 / 艺术家 / 歌单 / 收藏 / 歌词、来源管理（本地 / WebDAV / 夸克扫码与 Cookie 推送）、免 AI 多源补全与手动编辑、AI 配置与批量补全、异步任务、网页试听播放器（Range 流）。浏览器直接打开 `http://<host>:8787/` |
| Android 端（`android/`） | **已完整实现** | 四类来源（含 `tingyu_server`）、远程管理中心、`enrich` / `enrich/batch` / `PATCH tracks` / `lyrics/search` 等端点接入、Pending Outbox 离线同步、版本化 Bearer 封面缓存与原地 Token 更新 |
| 桌面三端（`client/`，macOS / Linux / Windows） | **已实现远程来源接入、封面缓存、播放与核心写穿** | 接入 `tingyu_server` 远程来源（分页扫描、带 `Authorization: Bearer` 的封面缓存与 `/stream` 播放）、收藏 / 歌词 / 播放记录写穿与服务端歌词拉取；免 AI 补全、手动编辑等服务端管理操作目前通过内置 Web 端或 Android 远程管理中心完成 |

> 下表接口均为已实现契约；某一端尚未做成 UI 的端点仍可由其他客户端直接调用。

---

## 1. 基础约定

### 1.1 地址与前缀

- 所有接口均挂在 Base Path `/api/v1` 下。
- 默认监听地址由 `TINGYU_LISTEN` 指定（例如 `0.0.0.0:8787`），文中 `BASE` 表示 `http://<host>:<port>`，完整 URL 为 `BASE/api/v1/...`。
- 仅提供明文 HTTP；远程访问通过 Tailscale 的 WireGuard 加密隧道或反向代理提供 TLS。服务端不内置 TLS。

### 1.2 JSON 与命名

- 请求与响应正文均为 UTF-8 JSON，`Content-Type: application/json; charset=utf-8`。
- JSON 字段统一使用 `snake_case`。
- 无请求体的 `POST` / `DELETE` 可发送空正文或 `{}`。
- 所有响应数组永不为 `null`：没有数据时返回 `[]`。
- 时间戳统一为 UTC 的 RFC3339 字符串（例如 `2026-12-19T06:30:00Z`，可带小数秒）；Go 的零值时间 `time.Time{}` 在 JSON 中表示为 `null`。
- 时长字段统一使用 `*_ms`（毫秒，整数），由 Go 的 `time.Duration` 换算并四舍五入。
- 客户端应忽略响应中未知的新增字段；服务端应忽略请求中未知字段。

### 1.3 路径参数与 URL 编码（重要）

曲目 ID 由 `library.TrackID` 生成：

```
<source_id>::<file_path_or_url>
```

它可能包含 `/`、空格、`#`、`?` 等字符（例如 `src-1::/mnt/usb/music/a b.flac` 或 `src-1::quark://fid`）。因此：

- 路径中出现 `{id}`、`{trackId}` 时，客户端必须把 ID 作为**单个路径段**进行 URL 编码（`url.PathEscape`：`/` → `%2F`，空格 → `%20`，`:` 保持或编码均可）。
- 服务端必须按 `r.URL.EscapedPath()`（原始编码路径）做路由匹配，再对路径段解码一次，不能依赖会提前把 `%2F` 解码成 `/` 的普通路由。Go 1.22+ 的 `http.ServeMux` 对 `{id}` 单段匹配支持 `%2F`，`r.PathValue("id")` 返回解码后的完整 ID。
- 反向代理（如 Nginx）必须保留编码斜杠（不要关闭 `allow_encoded_slashes` / 不要提前解码）；建议客户端经 Tailscale 直连，不经过会改写路径的代理。
- 歌单 ID（`pl-...`）、来源 ID（`src-...`）、任务 ID（`job-...`）、扫码会话 ID（`qr-...`）由服务端生成，只含安全字符。
- 专辑名、艺术家名一律通过查询参数传递，不放进路径，避免名称含 `/` 造成的路由问题。

### 1.4 鉴权

- 除 `GET /api/v1/health` 与 `HEAD /api/v1/health` 外，所有端点都要求鉴权。
- 标准方式：

  ```
  Authorization: Bearer <token>
  ```

  其中 `<token>` 为服务端环境变量 `TINGYU_AUTH_TOKEN` 的值。

- 媒体流 `GET /api/v1/tracks/{id}/stream` 与封面 `GET /api/v1/tracks/{id}/cover` 额外允许查询参数：

  ```
  ?token=<token>
  ```

  供音频播放器与图片加载器直接把 URL 交给系统组件时使用。查询参数值必须 URL 编码。两种方式任一正确即可通过鉴权。
- 服务端必须使用常量时间比较；日志中不得打印完整 token 或带 `token=` 的查询串。
- 鉴权失败返回 `401`，统一错误体 `{"error":{"code":"unauthorized","message":"..."}}`，并附带 `WWW-Authenticate: Bearer`。
- 若 `TINGYU_AUTH_TOKEN` 为空，服务端必须拒绝启动（避免裸奔）。

### 1.5 统一错误结构

所有非 2xx 响应（包括 416）返回：

```json
{
  "error": {
    "code": "track_not_found",
    "message": "曲目不存在"
  }
}
```

- `code`：稳定的机器可读错误码，见下表。
- `message`：面向用户/日志的中文说明，不保证跨版本不变；客户端按 `code` 分支。
- 异步任务内部错误也使用同样的 `{"code","message"}` 结构放入 `job.error`。

| HTTP | `error.code` | 使用场景 |
|---|---|---|
| 400 | `invalid_request` | JSON 无法解析、参数格式错误（如非法布尔值、非整数） |
| 400 | `validation_error` | 字段校验失败（空歌单名、缺少必填项、路径不存在、非法 Range 头以外的语义错误） |
| 400 | `invalid_order` | `PUT /playlists/{id}/order` 提供的 `track_ids` 不是当前歌单曲目的一个排列 |
| 401 | `unauthorized` | 缺少或错误的 Bearer token / `token` 查询参数 |
| 403 | `forbidden` | 操作被拒绝（如只读运行模式） |
| 403 | `read_only` | 服务端以只读方式打开曲库，写操作被拒绝 |
| 404 | `not_found` | 通用资源不存在 |
| 404 | `track_not_found` | 曲目 ID 不存在 |
| 404 | `playlist_not_found` | 歌单 ID 不存在 |
| 404 | `source_not_found` | 来源 ID 不存在 |
| 404 | `cover_not_found` | 曲目没有封面或封面缓存文件缺失 |
| 404 | `job_not_found` | 异步任务 ID 不存在 |
| 404 | `session_not_found` | 夸克扫码会话或待提交会话 ID 不存在/已过期 |
| 404 | `track_file_missing` | 曲目记录存在，但本地文件缺失或远端曲目无法解析 |
| 404 | `playlist_track_not_found` | 歌单中不存在指定曲目（或指定 `position` 不匹配） |
| 405 | `method_not_allowed` | 路径存在但方法不支持 |
| 409 | `lyrics_conflict` | 保存歌词时提供的 `previous_lyrics` 与当前库中内容不一致 |
| 409 | `job_conflict` | 已有同类异步任务在运行（如 AI 批量补全） |
| 409 | `scan_in_progress` | 已有扫描/同步任务在运行（服务端同时只允许一个扫描任务） |
| 409 | `job_not_running` | 对已结束的任务请求取消 |
| 413 | `payload_too_large` | 请求体过大（歌词文本上限 2 MiB） |
| 416 | `range_not_satisfiable` | 媒体流 `Range` 无法满足，响应携带 `Content-Range: bytes */<size>` |
| 422 | `source_auth_failed` | 上游来源认证失败/未登录（WebDAV 401/403、夸克 Cookie 失效等） |
| 422 | `ai_not_configured` | AI 配置未启用、缺少 `base_url`/`model`，或 API Key 缺失导致不可用 |
| 422 | `ai_not_recognized` | AI 未能识别出该曲目 |
| 429 | `source_rate_limited` | 上游来源限流（坚果云 429/503、夸克 429 等） |
| 500 | `internal_error` | 服务端内部错误 |
| 502 | `upstream_error` | 上游服务返回异常或数据无法解析 |
| 502 | `source_unreachable` | 上游来源网络不可达 |
| 502 | `scan_failed` | 扫描任务因来源错误失败（异步任务 `error.code` 或同步接口错误） |
| 503 | `library_unavailable` | 曲库未打开/不可用 |
| 504 | `upstream_timeout` | 上游请求超时 |

### 1.6 分页

列表端点使用统一分页参数与信封：

- 查询参数：`limit`（默认 `50`，范围 `1..500`，越界返回 `400 validation_error`）、`offset`（默认 `0`，必须 `>= 0`）。
- 响应：

  ```json
  {
    "items": [],
    "total": 0,
    "limit": 50,
    "offset": 0
  }
  ```

- `total` 是满足过滤条件的真实总数（`library.CountTracks` / `CountAlbums` / `CountArtists` 的语义），不是本页条数。

### 1.7 曲库与来源标识

- `library.Track.ID`：`sourceID + "::" + filePathOrURL`（`library.TrackID`），同一来源重复扫描保持稳定。
- `music_sources.id`：新来源使用 `src-<UnixMicro>`（`internal/app/sources.go:newSourceID`）。
- `playlists.id`：`pl-<UnixMicro>`（`library.NewPlaylistID`）。
- `music_sources.kind`：`local` / `webdav` / `quark`（`sources.KindLocal` / `KindWebDAV` / `KindQuark`）。
- 曲目 `file_path`：本地来源为绝对文件路径；WebDAV 为 http(s) URL；夸克为 `quark://<fid>`。**远程客户端只能通过 `/stream` 播放，不得直接使用 `file_path` 访问文件或远端凭据。**

---

## 2. 数据模型

以下 JSON 对象与 Go 模型一一对应，除非特别注明为服务端派生字段。

### 2.1 Track（对齐 `library.Track`）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | string | 曲目 ID，`source_id::file_path_or_url` |
| `source_id` | string | 所属来源 ID |
| `title` | string | 标题 |
| `artist` | string | 艺术家；未知时库中为 `未知艺术家` |
| `album` | string | 专辑；未知时库中为 `未知专辑` |
| `duration_ms` | int64 | 时长（毫秒），`0` 表示未知 |
| `track_number` | int | 音轨号，`0` 表示未知 |
| `disc_number` | int | 碟号，`0` 表示未知 |
| `year` | int | 年份，`0` 表示未知 |
| `genre` | string | 流派 |
| `bitrate` | int | 码率（kbps，与 `internal/scan` 一致） |
| `sample_rate` | int | 采样率（Hz） |
| `file_format` | string | 文件格式（`mp3`/`flac`/`m4a`…） |
| `file_path` | string | 来自 `Track.FilePath`（数据库列 `file_path_or_url`）；仅供调试，播放请走 `/stream` |
| `file_size` | int64 | 文件字节数 |
| `last_modified` | string \| null | 文件修改时间，RFC3339 |
| `cover_art_path` | string | `covers/` 目录中的内容寻址封面文件名；空表示无 |
| `cover_art_url` | string | 元数据补全记录的外部封面 URL；空表示无 |
| `lyrics` | string | 歌词文本。**列表接口中恒为空字符串**（避免大字段传输）；`GET /tracks/{id}` 返回完整歌词 |
| `is_favorite` | bool | 是否收藏 |
| `date_added` | string | 加入曲库时间，RFC3339 |
| `play_count` | int64 | 播放次数 |
| `last_played_at` | string \| null | 最近播放时间，RFC3339；从未播放为 `null` |

示例：

```json
{
  "id": "src-1734567890123456::/mnt/sda1/music/周杰伦/七里香/01 我的地盘.flac",
  "source_id": "src-1734567890123456",
  "title": "我的地盘",
  "artist": "周杰伦",
  "album": "七里香",
  "duration_ms": 241000,
  "track_number": 1,
  "disc_number": 1,
  "year": 2004,
  "genre": "Pop",
  "bitrate": 1000,
  "sample_rate": 44100,
  "file_format": "flac",
  "file_path": "/mnt/sda1/music/周杰伦/七里香/01 我的地盘.flac",
  "file_size": 32123456,
  "last_modified": "2024-05-01T12:00:00Z",
  "cover_art_path": "0a1b2c3d4e5f6071.jpg",
  "cover_art_url": "",
  "lyrics": "",
  "is_favorite": true,
  "date_added": "2026-01-02T03:04:05Z",
  "play_count": 3,
  "last_played_at": "2026-12-18T22:10:00Z"
}
```

### 2.2 Album（对齐 `library.AlbumSummary`）

| 字段 | 类型 | 说明 |
|---|---|---|
| `name` | string | 专辑名（`AlbumSummary.Name`） |
| `artist` | string | 专辑艺术家（`AlbumSummary.Artist`） |
| `year` | int | 组内 `MAX(year)`；`0` 表示未知 |
| `track_count` | int | 曲目数 |
| `duration_ms` | int64 | 组内时长总和（毫秒） |
| `cover_art_path` | string | 组内 `MIN(非空 cover_art_path)`（`AlbumSummary.Cover`）；空表示无 |
| `cover_track_id` | string \| null | **服务端派生字段**：同 `(artist, album)` 下 `cover_art_path` 等于本组封面且 `id` 字典序最小的曲目 ID，供调用 `GET /tracks/{id}/cover`；无封面时为 `null` |

示例：

```json
{
  "name": "七里香",
  "artist": "周杰伦",
  "year": 2004,
  "track_count": 10,
  "duration_ms": 2410000,
  "cover_art_path": "0a1b2c3d4e5f6071.jpg",
  "cover_track_id": "src-1734567890123456::/mnt/sda1/music/周杰伦/七里香/01 我的地盘.flac"
}
```

- 专辑按 `(artist, album)` 分组（不是仅按专辑名），与 `library.AlbumQuery` 一致。
- `未知专辑` / `未知艺术家` 占位符匹配规则与 `textMatch` 一致：查询 `未知专辑` 也会匹配旧数据中空字符串的专辑。

### 2.3 Artist（对齐 `library.ArtistSummary`）

| 字段 | 类型 | 说明 |
|---|---|---|
| `name` | string | 艺术家名（`ArtistSummary.Name`） |
| `track_count` | int | 曲目数 |
| `album_count` | int | `COUNT(DISTINCT TRIM(album))` |
| `duration_ms` | int64 | 时长总和（毫秒） |
| `cover_art_path` | string | 组内 `MIN(非空 cover_art_path)`（`ArtistSummary.Cover`） |
| `cover_track_id` | string \| null | **服务端派生字段**：同艺术家下 `cover_art_path` 等于本组封面且 `id` 字典序最小的曲目 ID；无封面为 `null` |

示例：

```json
{
  "name": "周杰伦",
  "track_count": 120,
  "album_count": 14,
  "duration_ms": 28900000,
  "cover_art_path": "0a1b2c3d4e5f6071.jpg",
  "cover_track_id": "src-1734567890123456::/mnt/sda1/music/周杰伦/七里香/01 我的地盘.flac"
}
```

### 2.4 Playlist（对齐 `library.Playlist`）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | string | 歌单 ID，`pl-<UnixMicro>` |
| `name` | string | 歌单名 |
| `created_at` | string | 创建时间，RFC3339 |
| `track_count` | int | 当前条目数（含重复曲目） |

### 2.5 Source（对齐 `library.Source`）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | string | 来源 ID |
| `name` | string | 显示名 |
| `kind` | string | `local` / `webdav` / `quark` |
| `local_folder_path` | string | 本地来源根目录；其他类型为空 |
| `webdav_url` | string | WebDAV 根 URL；其他类型为空 |
| `webdav_username` | string | WebDAV 用户名（非机密）；其他类型为空 |
| `webdav_root_path` | string | WebDAV 根路径（可空） |
| `quark_folder_fid` | string | 夸克根文件夹 FID；其他类型为空 |
| `quark_folder_path` | string | 夸克文件夹展示路径；其他类型为空 |
| `quark_account_name` | string | 夸克账号显示名 |
| `sync_status` | string | 同步状态文本（如 `未同步`、`已同步（新增 1 / 更新 0 / 移除 0）`、失败原因） |
| `last_synced_at` | string \| null | 最近同步时间；从未同步为 `null` |
| `track_count` | int64 | 最近一次记录的曲目数 |

**任何接口都不返回 WebDAV 密码、夸克 Cookie 或 AI API Key。** 凭据在服务端使用 `TINGYU_SECRET_KEY` 加密后保存在数据目录中。

### 2.6 Job（异步任务）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | string | 任务 ID，`job-<...>` |
| `type` | string | `scan`（单来源或全来源扫描）、`ai_enrich_batch`（批量 AI 补全）或 `enrich_batch`（免 AI 多源批量匹配歌曲信息） |
| `status` | string | `queued` / `running` / `succeeded` / `failed` / `cancelled` |
| `created_at` | string | 创建时间，RFC3339 |
| `started_at` | string \| null | 开始执行时间 |
| `finished_at` | string \| null | 结束时间 |
| `progress` | object | `{"done":0,"total":0,"current":""}`；`total` 未知时为 `0`；`current` 为当前曲目/来源描述 |
| `result` | object \| null | 任务类型相关的最终结果，未结束或失败前可为 `null` |
| `error` | object \| null | `{"code":"...","message":"..."}`；成功/取消时为 `null` |

`type=scan` 的 `result`：

```json
{
  "sources": [
    {
      "source_id": "src-1734567890123456",
      "source_name": "本地音乐",
      "status": "已同步（新增 12 / 更新 0 / 移除 0）",
      "scanned": 12,
      "skipped": 0,
      "cancelled": false,
      "truncated": false,
      "truncation_reason": "",
      "authoritative": true,
      "added": 12,
      "updated": 0,
      "removed": 0,
      "track_count": 12,
      "need_login": false,
      "message": ""
    }
  ]
}
```

- 字段来自 `sources.ScanResult`、`sources.SyncOutcome` 与 `library.MergeResult`：
  - `scanned` = `len(ScanResult.Tracks)`（本地扫描为发现并解析的曲目数）
  - `skipped` = `ScanResult.Skipped`
  - `cancelled` / `truncated` / `truncation_reason` / `authoritative`
  - `added` / `updated` / `removed` = `MergeResult`
  - `track_count` = 合并后 `CountSourceTracks`
  - `need_login` = `SyncOutcome.NeedLogin`
  - `message` = 失败说明，成功时为空字符串
- 本地来源没有 `SyncResult.Skipped` 概念时，`skipped` 为 `0`，`authoritative` 由 `scan.Result.Authoritative()` 决定；状态文本与 `sources.SyncStatus` 使用相同格式。

`type=ai_enrich_batch` 的 `result`：

```json
{
  "total": 10,
  "recognized": 8,
  "unrecognized": 2,
  "applied": 8,
  "changed": 7,
  "failed": 0,
  "lyrics": 5,
  "covers": 6,
  "message": "批量 AI 补全完成：识别 8 / 10 首，写入 7 首"
}
```

- `total`：任务选中的待补全曲目数（`EnrichmentTargets` 过滤后）。
- `recognized`：AI 返回有效 `title` 的曲目数；`unrecognized`：未识别的曲目数。
- `applied`：识别成功并执行了搜索补全的曲目数；`changed`：其中曲库实际发生变更的曲目数。
- `failed`：写入或识别过程中失败（非“未识别”）的曲目数。
- `lyrics` / `covers`：本次写入新歌词 / 新封面的曲目数。
- 任务被取消时 `status="cancelled"`，`result` 仍包含已处理部分的计数，`message` 说明“已停止；已写入的结果保留”。

`type=enrich_batch` 的 `result`：

```json
{
  "total": 191,
  "attempted": 191,
  "changed": 168,
  "covers": 152,
  "lyrics": 140,
  "skipped": 20,
  "failed": 0,
  "offline": 3,
  "message": "共处理 191 首，补全 168 首（封面 152 / 歌词 140）"
}
```

- `total`：任务选中的待补全曲目数（`EnrichmentTargets` 过滤后，再按 `source_id`/`limit` 筛选）。
- `attempted`：实际执行多源匹配的曲目数（取消时可能小于 `total`）。
- `changed`：曲库实际发生变更的曲目数；`covers` / `lyrics`：本次写入新封面 / 新歌词的曲目数。
- `skipped`：已尝试但未写入任何字段的曲目数；`failed`：写入或处理报错的曲目数；`offline`：上游网络不可达的曲目数（与 `skipped` 可同时发生）。
- 任务被取消时 `status="cancelled"`，`result` 仍包含已处理部分的计数，`message` 说明“已停止……已写入的结果保留”。

### 2.7 EnrichResult（单首补全结果，对齐 `enrich.Result`）

```json
{
  "track_id": "src-1734567890123456::/mnt/sda1/music/a.flac",
  "title": "园游会",
  "changed": true,
  "offline": false,
  "skipped": false,
  "sources": ["qqmusic", "lrclib"],
  "fields": {
    "title": "",
    "artist": "",
    "album": "",
    "lyrics": "[00:00.00]...",
    "cover_art_path": "0a1b2c3d4e5f6071.jpg",
    "cover_art_url": "https://...",
    "duration_ms": 0
  },
  "message": ""
}
```

- `fields` 对齐 `library.EnrichmentFields`：空字符串 / `0` 表示该字段未写入（保留库中原值）。
- `offline=true` 表示所有失败请求都是网络不可达（`metadata.IsNetwork`），此时仍可能有本地文件名清理写入。
- `skipped=true` 表示没有可写入的字段或无需处理。
- `message` 为可选的人类可读说明（失败时为 `metadata.AIErrorMessage` 风格的文案）。

### 2.8 LyricCandidate（歌词搜索候选）

```json
{
  "provider": "qqmusic",
  "title": "园游会",
  "artist": "周杰伦",
  "album": "七里香",
  "cover_url": "",
  "source_id": "0039MnYb0qxYhV",
  "duration_ms": 250000,
  "score": 220,
  "note": "请预览确认歌词版本",
  "text": ""
}
```

- 对齐 `metadata.Candidate` + `metadata.LyricCandidate`（`Candidate` 展开，附 `score`、`note`、`text`）。
- `provider` 取值：`qqmusic`、`netease`、`kugou`、`lrclib`。
- `text`：LRCLIB 搜索时已携带歌词文本；QQ/网易云/酷狗默认不抓取（为空字符串），当查询 `include_text=true` 时由服务端调用 `LyricBrowser.Preview` 补全。可能仍为空（候选无可用歌词）。
- `score` / `note` 来自 `metadata.LyricBrowser.Search` 的匹配评分与提示。

### 2.9 AISettings（脱敏）

```json
{
  "enabled": false,
  "preset": "deepseek",
  "base_url": "https://api.deepseek.com/v1",
  "model": "deepseek-chat",
  "has_api_key": false
}
```

- 对齐 `metadata.AISettings`（内部 JSON 键为 `isEnabled`/`preset`/`baseUrl`/`model`/`apiKey`，对外统一改为上述 `snake_case`）。
- **永不返回明文 `api_key`**，只用 `has_api_key` 表示是否已保存密钥。
- `preset` 取值：`deepseek`、`qwen`、`kimi`、`openai`、`ollama`、`custom`（见 `metadata.AIPresets`）。

---

## 3. 端点详细

> 除 `GET /api/v1/health` 与 `HEAD /api/v1/health` 外，以下端点均需鉴权。下文省略重复的 401 说明。

### 3.1 系统状态

#### `GET /api/v1/health`

- 鉴权：**不需要**。
- 支持 `GET` 与 `HEAD`（`HEAD` 返回相同状态与头，不发送正文）。
- 响应 `200`：

```json
{"status":"ok"}
```

#### `GET /api/v1/info`

- 鉴权：需要。
- 响应 `200`：

```json
{
  "version": "0.3.0",
  "counts": {
    "tracks": 1234,
    "albums": 56,
    "artists": 42,
    "playlists": 3,
    "sources": 2
  },
  "active_jobs": 1
}
```

- `counts` 对齐 `library.Counts`：`tracks`、`albums`、`artists`、`playlists`、`sources`。
- `active_jobs`：当前 `queued` 或 `running` 的异步任务数。
- `version`：构建时注入的 `main.version`。

### 3.2 曲库浏览与搜索

#### `GET /api/v1/tracks`

查询参数：

| 参数 | 类型 | 说明 |
|---|---|---|
| `q` | string | 对 `title`/`artist`/`album` 做大小写不敏感子串匹配（`TrackQuery.Search`，`%`/`_` 已转义） |
| `source_id` | string | 限定来源（精确） |
| `album` | string | 专辑名精确匹配（`TrackQuery.Album`；`未知专辑` 同时匹配历史空值） |
| `artist` | string | 艺术家精确匹配（`TrackQuery.Artist`） |
| `favorite` | bool | `true` 时仅返回收藏曲目；`false` 或缺省不过滤 |
| `sort` | string | `title`（默认）/`artist`/`album`/`duration`/`added`，对应 `library.SortField` |
| `order` | string | `asc`（默认）/`desc` |
| `limit` | int | 默认 50，范围 1..500 |
| `offset` | int | 默认 0，`>= 0` |

排序细节与 `library.TrackQuery` 完全一致：每个排序字段都有固定的完整 `ORDER BY` 次序（含并列项），`desc` 对全部次序项取反。

响应 `200`：

```json
{
  "items": [ /* Track，lyrics 恒为 "" */ ],
  "total": 1234,
  "limit": 50,
  "offset": 0
}
```

#### `GET /api/v1/tracks/{id}`

- 路径 `{id}`：URL 编码后的曲目 ID（见 1.3）。
- 响应 `200`：完整 Track 对象（`lyrics` 为库中完整文本）。
- 错误：`404 track_not_found`。

#### `PATCH /api/v1/tracks/{id}`

手动编辑歌曲元数据（允许覆盖已有的非空歌名/歌手/专辑/封面，区别于补全的最小写入语义）。

请求体 JSON（字段均可选，仅更新传入的字段）：

```json
{
  "title": "晴天",
  "artist": "周杰伦",
  "album": "叶惠美",
  "cover_art_url": "https://example.com/cover.jpg"
}
```

- `title` 传入时去除首尾空白后不能为空，否则返回 `400 validation_error`。
- `artist` / `album` 传入空字符串可清空；未传字段保持原值。
- `cover_art_url` 传入非空值时必须是合法的 `http/https` 地址（否则 `400 validation_error`），同步更新该字段并清空陈旧的 `cover_art_path`（让 `/tracks/{id}/cover` 返回 `302` 跟随新 URL）；传入 `""` 时清空 `cover_art_url`（保留已有本地封面文件）。
- 写回 SQLite 并递增曲库/行修订号；返回 `200`：更新后的完整 Track 对象。
- 错误：`400 validation_error`、`404 track_not_found`、`403 read_only`。

#### `GET /api/v1/albums`

查询参数：`source_id`、`artist`（精确）、`favorite`（bool）、`q`（匹配专辑名或艺术家子串）、`limit`、`offset`。

- 排序固定为 `album COLLATE NOCASE ASC, artist COLLATE NOCASE ASC`（`library.AlbumQuery`）。
- 响应 `200`：分页信封，`items` 为 Album 对象数组。

#### `GET /api/v1/albums/tracks`

用查询参数传专辑名，避免专辑名含 `/` 造成路由问题。

查询参数：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `album` | string | 是 | 专辑名精确匹配；缺失返回 `400 validation_error` |
| `artist` | string | 否 | 艺术家精确匹配；建议同时提供以定位 `(artist, album)` 分组 |
| `sort` | string | 否 | 默认 `album`（即 `album, artist, disc_number, track_number, title` 次序） |
| `order` | string | 否 | `asc`（默认）/`desc` |
| `limit` | int | 否 | 默认 50，范围 1..500 |
| `offset` | int | 否 | 默认 0 |

响应 `200`：Track 分页信封（`lyrics` 为空字符串）。

#### `GET /api/v1/artists`

查询参数：`source_id`、`q`（匹配艺术家名子串）、`limit`、`offset`。

- 排序固定为 `artist COLLATE NOCASE ASC`（`library.ArtistQuery`）。
- 响应 `200`：分页信封，`items` 为 Artist 对象数组。

#### `GET /api/v1/artists/tracks`

查询参数：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `artist` | string | 是 | 艺术家名精确匹配；缺失返回 `400 validation_error` |
| `sort` | string | 否 | 默认 `album`（`album, artist, disc_number, track_number, title`） |
| `order` | string | 否 | `asc`（默认）/`desc` |
| `limit` | int | 否 | 默认 50，范围 1..500 |
| `offset` | int | 否 | 默认 0 |

响应 `200`：Track 分页信封。

#### `GET /api/v1/search`

查询参数：`q`（必需，可为空；为空返回空结果）、`limit`（默认 20，范围 1..100）。

- `tracks`：`TrackQuery.Search = q`，按 `title` 升序，最多 `limit` 条。
- `albums`：`AlbumQuery.Search = q`，按专辑/艺术家升序，最多 `limit` 条。
- `artists`：`ArtistQuery.Search = q`，按艺术家升序，最多 `limit` 条。

响应 `200`：

```json
{
  "query": "七里香",
  "tracks": [ /* Track */ ],
  "albums": [ /* Album */ ],
  "artists": [ /* Artist */ ]
}
```

### 3.3 音频流、封面与播放记录

#### `GET /api/v1/tracks/{id}/stream`

- 鉴权：`Authorization` 头或 `?token=<token>`。
- 响应：音频字节流，完整支持 HTTP Range（单区间）：
  - 无 `Range` 头：`200 OK`，`Content-Length: <size>`，`Accept-Ranges: bytes`。
  - 合法 `Range: bytes=a-b` / `bytes=a-` / `bytes=-n`：`206 Partial Content`，`Content-Range: bytes a-b/<size>`，`Content-Length: <区间长度>`，`Accept-Ranges: bytes`。
  - 非法或多区间 `Range`：`416`，头 `Content-Range: bytes */<size>`，正文为统一错误 JSON（`code: "range_not_satisfiable"`）。
  - 支持 `HEAD`（返回相同状态与头，不发送正文）。
- `Content-Type` 按扩展名/`file_format` 映射（与 `rangesrv.contentType` 一致）：
  - `.flac` → `audio/flac`
  - `.mp3` → `audio/mpeg`
  - `.m4a` / `.alac` → `audio/mp4`
  - `.aac` → `audio/aac`
  - `.wav` → `audio/wav`
  - `.ogg` / `.opus` → `audio/ogg`
  - `.aiff` → `audio/aiff`
  - 其他 → `application/octet-stream`
- 数据来源与透明代理：
  - **本地曲目**（`file_path` 不以 `scheme://` 开头）：直接读取本地文件，使用等效 `http.ServeContent` 的 Range 实现；文件不存在返回 `404 track_file_missing`。
  - **WebDAV 曲目**：通过 `sources.Manager.Resolve` 得到远端 URL 与 `Authorization: Basic ...` 请求头，由服务端向远端发起带 `Range` 的 GET，**透明转发**状态码（200/206）、`Content-Type`、`Content-Length`、`Content-Range`、`Accept-Ranges` 与字节流。远端凭据绝不返回给客户端。远端 401/403 映射为 `422 source_auth_failed`（不当作本服务鉴权失败），网络错误 `502 source_unreachable`，超时 `504 upstream_timeout`。
  - **夸克曲目**（`quark://<fid>`）：通过 `Manager.Resolve` 获取直链及 CDN 请求头（Cookie/UA/Referer/Origin），同样透明代理并转发 Range。直链过期（上游返回 401/403 或解析失败）时调用 `RefreshTrack` 使直链缓存失效并**重试一次**；仍失败返回 `422 source_auth_failed` 或 `502 upstream_error`。
  - 服务端不得把远端文件整文件读入内存；必须边读边写并透传 Range（`rangesrv.parseRange` 的单区间语义）。
- 错误：`404 track_not_found`、`404 track_file_missing`、`416 range_not_satisfiable`、`422 source_auth_failed`、`429 source_rate_limited`、`502 upstream_error`、`502 source_unreachable`、`504 upstream_timeout`。

#### `GET /api/v1/tracks/{id}/cover`

- 鉴权：`Authorization` 头或 `?token=<token>`。
- 行为：
  - 若 `track.cover_art_path` 是合法的内容寻址封面名（`scan.IsCoverName`），读取 `{TINGYU_DATA_DIR}/covers/<cover_art_path>` 并返回二进制；
  - 若 `cover_art_path` 为空（或非法），而 `cover_art_url` 为合法的 `http/https` 地址（例如手动编辑元数据后），返回 `302 Found` 重定向到该 URL，让客户端跟随新地址（`/cover` 始终是封面的唯一入口）；
  - 两者都没有或重定向目标无效时返回 `404 cover_not_found`。
- 响应 `302`（外链重定向）：`Location` 为目标 URL（仅限 `http/https`），无正文，也不附带下方 `ETag` / `Cache-Control`；
- 响应 `200`（本地封面）：
  - `Content-Type`：按文件内容检测（`image/jpeg` / `image/png`）或扩展名。
  - `ETag`：基于内容寻址文件名的强 ETag，例如 `"0a1b2c3d4e5f6071.jpg"`。
  - `Cache-Control: public, max-age=31536000, immutable`（封面按内容寻址，内容变化必换文件名）。
  - 支持 `If-None-Match`：匹配时返回 `304 Not Modified`，无正文。
  - 支持 `HEAD`。
- 错误：曲目不存在 `404 track_not_found`；无有效本地封面且无合法外链、或本地封面文件缺失 `404 cover_not_found`。
- 说明：服务端**不会代理抓取外部 URL**，但会在 `cover_art_path` 为空且 `cover_art_url` 合法时返回 `302` 让客户端直接跟随（外链内容变化不受服务端 `immutable` 缓存控制，客户端应按 URL 或内容版本参数缓存）。不得允许路径穿越（只接受 `scan.IsCoverName` 形式或严格限制在 `covers/` 内）。

#### `POST /api/v1/tracks/{id}/played`

记录一次播放并更新最近播放时间，可选回填时长。

请求体（可省略；省略时等价于 `{}`）：

```json
{
  "duration_ms": 241000
}
```

- `duration_ms` 可选，`> 0`；仅当库中该曲目 `duration_ms == 0` 时回填（对齐 `library.BackfillDuration`），已有非零时长不会被覆盖。
- 行为：`library.RecordPlay`（SQL 原子 `play_count = play_count + 1`，`last_played_at = now UTC`），随后可选 `BackfillDuration`。
- 响应 `200`：

```json
{
  "track_id": "src-1734567890123456::/mnt/sda1/music/a.flac",
  "play_count": 4,
  "last_played_at": "2026-12-19T06:30:00Z",
  "duration_backfilled": false
}
```

- 错误：`404 track_not_found`、`400 validation_error`（`duration_ms <= 0`）、`403 read_only`。

### 3.4 收藏

#### `POST /api/v1/favorites/{trackId}`

- 路径 `{trackId}` 为 URL 编码后的曲目 ID（见 1.3）。
- 行为：`library.SetFavorite(ctx, id, true)`。
- 响应 `200`：

```json
{"track_id":"...","is_favorite":true}
```

- 错误：`404 track_not_found`、`403 read_only`。

#### `DELETE /api/v1/favorites/{trackId}`

- 行为：`library.SetFavorite(ctx, id, false)`；幂等，取消未收藏曲目仍返回 `200`。
- 响应 `200`：

```json
{"track_id":"...","is_favorite":false}
```

- 错误：`404 track_not_found`、`403 read_only`。

### 3.5 歌单

#### `GET /api/v1/playlists`

- 响应 `200`：

```json
{
  "items": [
    {
      "id": "pl-1734567890123456",
      "name": "通勤",
      "created_at": "2026-01-02T03:04:05Z",
      "track_count": 12
    }
  ],
  "total": 1
}
```

- 按名称大小写不敏感、`id` 升序（`library.Playlists`）。

#### `POST /api/v1/playlists`

请求体：

```json
{"name": "通勤"}
```

- 名称去除首尾空白后不能为空；长度不做硬编码限制（建议客户端限制）。
- 行为：`library.CreatePlaylist`；ID 由服务端生成 `pl-<UnixMicro>`。
- 响应 `201`：Playlist 对象。
- 错误：`400 validation_error`（空名称）、`403 read_only`。

#### `GET /api/v1/playlists/{id}`

- 响应 `200`：

```json
{
  "id": "pl-1734567890123456",
  "name": "通勤",
  "created_at": "2026-01-02T03:04:05Z",
  "track_count": 12,
  "tracks": [ /* Track，按 playlist_items.position 升序，保留重复曲目，lyrics 为 "" */ ]
}
```

- 错误：`404 playlist_not_found`。
- `track_count` 与 `tracks` 长度一致（实时统计）。

#### `PATCH /api/v1/playlists/{id}`

请求体：

```json
{"name": "新名字"}
```

- 行为：`library.RenamePlaylist`。
- 响应 `200`：更新后的 Playlist 对象。
- 错误：`400 validation_error`、`404 playlist_not_found`、`403 read_only`。

#### `DELETE /api/v1/playlists/{id}`

- 行为：`library.DeletePlaylist`；只删除歌单及其条目，不删除曲目。
- 响应 `200`：

```json
{
  "id": "pl-1734567890123456",
  "name": "通勤",
  "items": 12
}
```

- 错误：`404 playlist_not_found`、`403 read_only`。

#### `POST /api/v1/playlists/{id}/tracks`

请求体：

```json
{"track_ids": ["track-id-1", "track-id-2", "track-id-1"]}
```

- 行为：`library.AddTracksToPlaylist`，按数组顺序追加到末尾，**允许重复曲目**。
- 服务端必须先校验歌单存在且每个 `track_id` 都存在；任一不存在返回 `404 track_not_found`，不得写入任何条目。
- 空数组返回 `200` 且 `added: 0`。
- 响应 `200`：

```json
{
  "playlist_id": "pl-1734567890123456",
  "added": 3,
  "track_count": 15
}
```

- 错误：`404 playlist_not_found`、`404 track_not_found`、`400 validation_error`（`track_ids` 缺失或类型错误）、`403 read_only`。

#### `DELETE /api/v1/playlists/{id}/tracks/{trackId}`

- 路径 `{trackId}` 为 URL 编码后的曲目 ID。
- 查询参数：`position`（可选，非负整数）。歌单允许重复曲目，因此：
  - 未提供 `position` 时，删除该曲目在歌单中**位置最小**（最靠前）的一条；
  - 提供 `position` 时，若该位置的 `track_id` 与被删曲目一致则删除该条，否则返回 `404 playlist_track_not_found`。
- 删除后服务端重排 `position` 为 `0..n-1`（对齐 `RemovePlaylistItem`）。
- 响应 `200`：

```json
{
  "playlist_id": "pl-1734567890123456",
  "track_id": "track-id-1",
  "removed_index": 0,
  "track_count": 14
}
```

- 错误：`404 playlist_not_found`、`404 playlist_track_not_found`、`400 validation_error`、`403 read_only`。

#### `PUT /api/v1/playlists/{id}/order`

请求体：完整的目标顺序（必须包含当前歌单的全部条目，含重复项）：

```json
{"track_ids": ["track-id-2", "track-id-1", "track-id-1"]}
```

- 校验：`track_ids` 排序后的多重集合必须与当前歌单条目的多重集合完全一致，否则返回 `400 invalid_order`。
- 行为：按给定顺序重写 `playlist_items.position = 0..n-1`（对齐 `MovePlaylistItem`/`rewriteItems` 的最终状态）。
- 响应 `200`：更新后的 Playlist 对象。
- 错误：`404 playlist_not_found`、`400 invalid_order`、`400 validation_error`、`403 read_only`。

### 3.6 歌词

#### `GET /api/v1/tracks/{id}/lyrics`

- 响应 `200`：

```json
{
  "track_id": "src-1734567890123456::/mnt/sda1/music/a.flac",
  "lyrics": "[00:00.00]歌词文本..."
}
```

- 没有歌词时 `lyrics` 为 `""`。
- 错误：`404 track_not_found`。

#### `PUT /api/v1/tracks/{id}/lyrics`

手动保存/导入 LRC 或纯文本歌词。

请求体：

```json
{
  "lyrics": "[00:00.00]新的歌词...",
  "previous_lyrics": "[00:00.00]旧的歌词..."
}
```

- `lyrics` 必填，去除首尾空白后不能为空，长度上限 2 MiB（与 `library.ReplaceLyrics` 的 `2<<20` 一致），不能包含 NUL 字符；超限返回 `413 payload_too_large`，空/NUL 返回 `400 validation_error`。
- `previous_lyrics` 可选：
  - 提供时，服务端仅当库中当前 `COALESCE(lyrics,'')` 等于该值才写入（乐观并发，对齐 `ReplaceLyrics`）；不一致返回 `409 lyrics_conflict`。
  - 省略时，服务端以当前读取到的歌词作为 `previous`（最后写入生效）。
- 行为：只修改 `lyrics` 列，不改歌名/歌手/专辑/封面；与当前内容完全相同时返回 `changed: false`。
- 响应 `200`：

```json
{
  "track_id": "src-1734567890123456::/mnt/sda1/music/a.flac",
  "changed": true
}
```

- 错误：`404 track_not_found`、`400 validation_error`、`409 lyrics_conflict`、`413 payload_too_large`、`403 read_only`。

> 说明：客户端的 `.lrc`/`.txt` 文件解码（UTF-8/UTF-16/GB18030、去 BOM、`\r\n` → `\n`）在客户端完成，或由客户端上传解码后的纯文本；服务端按 `metadata.DecodeLyricsFile` 的规则可作为额外容错。

#### `POST /api/v1/tracks/{id}/lyrics/match`

触发单首曲目的多源自动歌词匹配并写回曲库（同步请求，服务端建议 30 秒超时）。

- 查询条件取自该曲目：`Title`、`Artist`、`Album`、`Duration`（对应 `metadata.LyricsQuery`）。
- 行为：
  1. 使用 `metadata.LyricBrowser.Search` 并行查询 `qqmusic`、`netease`、`kugou`、`lrclib`（各最多 12 条候选；单个来源失败不影响其他来源）；
  2. 按 `score` 与 `note` 规则选优，只接受歌名/歌手匹配且时长接近（若已知时长，差值 ≤ 5 秒，`hit.Duration` 可未知的规则按 `findExtraLyrics`）的候选；
  3. 通过 `Preview` 获取歌词文本；
  4. 文本非空且与当前不同时写库（只更新 `lyrics`，调用与 `ReplaceLyrics` 相同的单列写入语义，无需 `previous_lyrics`）。
- 响应 `200`：

```json
{
  "track_id": "src-1734567890123456::/mnt/sda1/music/a.flac",
  "changed": true,
  "provider": "qqmusic",
  "lyrics": "[00:00.00]...",
  "message": ""
}
```

- `changed=false` 时：`provider` 为 `null`，`lyrics` 返回库中现有歌词（可能为空），`message` 给出原因（如“未找到匹配歌词”或“暂时无法查询：酷狗”）。
- 错误：`404 track_not_found`、`403 read_only`、`500 internal_error`。上游全部失败不属于 HTTP 错误，返回 `200 changed=false` 并在 `message` 中说明。

#### `GET /api/v1/lyrics/search`

多源独立歌词搜索，返回候选列表供客户端预览选择。

查询参数：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `title` | string | 是 | 歌名；缺失或空白返回 `400 validation_error` |
| `artist` | string | 否 | 歌手 |
| `album` | string | 否 | 专辑 |
| `duration_ms` | int64 | 否 | 时长（毫秒），`> 0` 时参与评分 |
| `include_text` | bool | 否 | 默认 `false`；为 `true` 时服务端对候选调用 `Preview` 填充 `text`（可能较慢） |

- 行为：构造 `metadata.LyricsQuery{Title, Artist, Album, Duration}`，调用 `metadata.LyricBrowser.Search`；四个来源独立并发，返回合并后按 `score` 降序的候选。
- 响应 `200`：

```json
{
  "query": {
    "title": "园游会",
    "artist": "周杰伦",
    "album": "七里香",
    "duration_ms": 250000
  },
  "items": [
    {
      "provider": "qqmusic",
      "title": "园游会",
      "artist": "周杰伦",
      "album": "七里香",
      "cover_url": "",
      "source_id": "0039MnYb0qxYhV",
      "duration_ms": 250000,
      "score": 220,
      "note": "请预览确认歌词版本",
      "text": ""
    }
  ],
  "failed_sources": ["kugou"],
  "total": 1
}
```

- `failed_sources` 为查询失败或超时的来源标识数组（`qqmusic`/`netease`/`kugou`/`lrclib`），按字母序。
- 错误：`400 validation_error`、`503 library_unavailable`（服务端未初始化歌词浏览器）。

### 3.7 AI 设置与元数据补全

#### `GET /api/v1/settings/ai`

- 响应 `200`：AISettings（脱敏，见 2.9）。未配置时返回 `metadata.DefaultAISettings()`（`enabled=false`，`preset=deepseek`，`base_url=https://api.deepseek.com/v1`，`model=deepseek-chat`，`has_api_key=false`）。

#### `PUT /api/v1/settings/ai`

请求体：

```json
{
  "enabled": true,
  "preset": "deepseek",
  "base_url": "https://api.deepseek.com/v1",
  "model": "deepseek-chat",
  "api_key": "sk-..."
}
```

- `enabled`、`preset`、`base_url`、`model` 对齐 `metadata.AISettings`。
- `api_key` 可选：
  - 字段缺省（不出现）时保留已保存的密钥；
  - 字段存在且为非空字符串时替换为新密钥；
  - 字段存在且为 `""` 时清除已保存的密钥。
- 校验（对齐 `metadata.ValidateAISettings`）：`base_url` 必须是 http/https、含 host、不含 userinfo/query/fragment；`model` 非空；`preset` 为空时保留当前值/默认值。校验失败返回 `400 validation_error`。
- 行为：保存到服务端加密配置（用 `TINGYU_SECRET_KEY` 加密，不写日志）；保存本身不自动启用 AI 补全（`enabled` 由请求字段决定）。
- 响应 `200`：更新后的脱敏 AISettings。
- 错误：`400 validation_error`、`403 read_only`。

#### `POST /api/v1/tracks/{id}/enrich/ai`

单首曲目 AI 元数据识别与补全（同步请求，建议客户端超时 ≥ 90 秒）。

请求体（可省略）：

```json
{"apply": true}
```

- `apply` 默认 `true`：
  - `true`：AI 识别成功后，以识别出的 `title`/`artist`/`album` 为确认名执行搜索补全（对齐 `enrich.Service.EnrichRecognized`：搜索歌词/封面等，保留 AI 确认的命名，写回曲库，保护并发修改）；
  - `false`：只返回 AI 识别建议，不写库。
- AI 输入与桌面端 `RecognizeAI` 一致：`"<title> | <artist> | <album>"` 交给 `metadata.AIClient.CleanFilenames`（`id` 固定为 `"1"`）。
- 前置条件：AI 设置必须满足 `Ready()`（`enabled=true` 且 `base_url`/`model` 非空）；未满足返回 `422 ai_not_configured`。
- AI 未返回有效结果返回 `422 ai_not_recognized`。
- 响应 `200`：

```json
{
  "track_id": "src-1734567890123456::/mnt/sda1/music/a.flac",
  "suggestion": {
    "title": "园游会",
    "artist": "周杰伦",
    "album": "七里香"
  },
  "applied": true,
  "result": {
    "track_id": "src-1734567890123456::/mnt/sda1/music/a.flac",
    "title": "园游会",
    "changed": true,
    "offline": false,
    "skipped": false,
    "sources": ["qqmusic", "lrclib"],
    "fields": {
      "title": "园游会",
      "artist": "周杰伦",
      "album": "七里香",
      "lyrics": "[00:00.00]...",
      "cover_art_path": "0a1b2c3d4e5f6071.jpg",
      "cover_art_url": "https://...",
      "duration_ms": 0
    },
    "message": ""
  }
}
```

- `apply=false` 时 `applied=false`，`result=null`。
- 错误：`404 track_not_found`、`422 ai_not_configured`、`422 ai_not_recognized`、`403 read_only`（`apply=true` 且只读）、`504 upstream_timeout`、`502 upstream_error`。

#### `POST /api/v1/enrich/ai/batch`

启动批量 AI 元数据补全异步任务。

请求体（可省略）：

```json
{
  "tags_only": false,
  "limit": 0
}
```

- `tags_only`：`true` 时只处理 `EnrichmentTarget.NeedsTags` 的曲目（标题/艺术家/专辑缺失或为占位/音质标签）；`false` 时处理所有缺标签、缺封面或缺歌词的目标（`EnrichmentTargets`）。
- `limit`：`0` 表示不限制；`> 0` 时最多选取该数量的待补全曲目；负数返回 `400 validation_error`。
- 前置条件：AI 设置 `Ready()`，否则 `422 ai_not_configured`。
- 并发：若已有 `ai_enrich_batch` 任务处于 `queued`/`running`，返回 `409 job_conflict`。
- 执行语义：
  - 选取 `EnrichmentTargets`（按 `date_added, id` 稳定排序）并按 `tags_only` 过滤；
  - 每 8 首一批调用 `AIClient.CleanFilenames`（单批超时 60 秒）；
  - 对返回有效 `title` 的每首曲目调用 `enrich.Service.EnrichRecognized` 搜索歌词/封面并写库（保护并发修改：若曲目在识别后被改动则跳过该首并计入失败/跳过说明）；
  - 未识别的曲目不写库；
  - 取消请求在当前批次/曲目完成后生效，已写入结果保留。
- 响应 `202`：

```json
{
  "job": {
    "id": "job-1734567890123456789",
    "type": "ai_enrich_batch",
    "status": "queued",
    "created_at": "2026-12-19T06:30:00Z",
    "started_at": null,
    "finished_at": null,
    "progress": {"done": 0, "total": 0, "current": ""},
    "result": null,
    "error": null
  }
}
```

- 错误：`400 validation_error`、`422 ai_not_configured`、`409 job_conflict`、`403 read_only`。

#### `POST /api/v1/tracks/{id}/enrich`

免 AI 多源自动识别单首歌曲信息（QQ 音乐 / 网易云 / 酷狗 / iTunes / LRCLIB），同步执行并写回曲库（歌手/专辑/封面/歌词/缺失时长）。**不要求启用 AI 或配置 AI Key**；若 AI 已配置，仅作为找不到结果时的可选兜底。

请求体（可省略或传空对象）：

```json
{
  "title": "晴天",
  "artist": "周杰伦",
  "album": "叶惠美"
}
```

- `title` / `artist` / `album` 均为可选搜索覆盖值（不传时使用曲目当前库中信息）；不会因传入而自动改写库中对应字段（改库请用 `PATCH /api/v1/tracks/{id}`）。
- 行为：调用 `enrich.Service.EnrichTrack`，按 `metadata.Enricher` 流程搜索候选、下载封面到本地 `covers/` 目录并写回非空字段；上游失败不返回 5xx（呈现在 `result.offline` / `result.skipped`）。
- 响应 `200`：

```json
{
  "track": { /* 更新后的完整 Track（含 lyrics） */ },
  "result": {
    "track_id": "src-1734567890123456::/mnt/sda1/music/a.flac",
    "title": "晴天",
    "changed": true,
    "offline": false,
    "skipped": false,
    "sources": ["qqmusic", "itunes"],
    "fields": {
      "title": "",
      "artist": "周杰伦",
      "album": "叶惠美",
      "lyrics": "[00:00.00]...",
      "cover_art_path": "0a1b2c3d4e5f6071.jpg",
      "cover_art_url": "https://...",
      "duration_ms": 0
    },
    "message": ""
  }
}
```

- 错误：`404 track_not_found`、`403 read_only`、`504 upstream_timeout`（整体超时 60 秒）、`503 library_unavailable`。

#### `POST /api/v1/enrich/batch`

启动免 AI 多源批量匹配曲库信息后台异步任务（不要求 AI 配置）。

请求体（可省略）：

```json
{
  "limit": 0,
  "source_id": ""
}
```

- `limit`：`<= 0` 表示处理全部待补全曲目；`> 0` 时最多处理该数量；负数返回 `400 validation_error`。
- `source_id`：非空时仅处理该来源的曲目。
- 选取范围：`library.EnrichmentTargets`（未知艺术家、未知专辑、夸克曲库、WebDAV 曲库、缺失/占位标签、缺封面、缺歌词、缺时长的曲目，按 `date_added, id` 稳定排序），再按 `source_id`/`limit` 过滤。
- 逐首调用 `enrich.Service.EnrichTrack`（免 AI 多源匹配并写回），实时更新 `progress: {done, total, current}`；支持 `POST /api/v1/jobs/{id}/cancel` 取消（当前曲目完成后停止，已写入结果保留）。
- 并发：若已有 `enrich_batch` 任务处于 `queued`/`running`，返回 `409 job_conflict`。
- 响应 `202`：

```json
{
  "job": {
    "id": "job-1734567890123456789",
    "type": "enrich_batch",
    "status": "queued",
    "created_at": "2026-12-19T06:30:00Z",
    "started_at": null,
    "finished_at": null,
    "progress": {"done": 0, "total": 0, "current": ""},
    "result": null,
    "error": null
  }
}
```

- 结束后 `job.result` 见 2.6 的 `enrich_batch` 结构（`total/attempted/changed/covers/lyrics/skipped/failed/offline/message`）。
- 错误：`400 validation_error`、`409 job_conflict`、`403 read_only`、`503 library_unavailable`。

### 3.8 音乐来源

#### `GET /api/v1/sources`

- 响应 `200`：

```json
{
  "items": [ /* Source */ ],
  "total": 2
}
```

- 按名称大小写不敏感、`id` 升序（`library.Sources`）。

#### `POST /api/v1/sources/local`

请求体：

```json
{
  "name": "本地音乐",
  "path": "/mnt/sda1/music"
}
```

- `path` 必填，必须是绝对路径且指向已存在的目录；否则 `400 validation_error`。
- 允许目录白名单：若配置了 `TINGYU_MUSIC_DIRS`（冒号分隔的绝对目录列表），`path` 解析符号链接后必须位于其中任一目录或其子目录内；未配置时拒绝明显的系统目录（`/`、`/etc`、`/proc`、`/usr` 等），不合规返回 `400 validation_error`。
- `name` 可选；为空时取 `filepath.Base(path)`。
- 行为：
  - 若该目录已被现有 local 来源占用（`library.SourceByFolder` 的路径规范化比较），则更新该来源的 `name`/`local_folder_path`，保留其 `id`、曲目与关联，返回 `200`；
  - 否则创建新来源：`id = src-<UnixMicro>`，`kind = "local"`，`sync_status = "未同步"`，`track_count = 0`，返回 `201`。
- 不自动触发扫描；调用 `POST /sources/{id}/scan` 或 `POST /scan`。
- 响应：Source 对象。
- 错误：`400 validation_error`、`403 read_only`、`500 internal_error`。

> 启动时的 `TINGYU_MUSIC_DIRS` 会按同样规则为每个存在的目录确保一个 local 来源（复用同目录已有来源），不会自动扫描；它同时也是上述允许目录白名单。

#### `POST /api/v1/sources/webdav`

请求体：

```json
{
  "id": "",
  "name": "坚果云",
  "url": "https://dav.jianguoyun.com/dav/",
  "username": "user@example.com",
  "password": "app-password",
  "root_path": ""
}
```

- `url` 必填，必须为 http/https 且含 host；`password` 必填且非空；`username`、`root_path`、`name` 可选。`name` 为空时默认使用 URL 的 host。
- `id` 为空表示新建（服务端生成 `src-<UnixMicro>`，响应 `201`）；提供 `id` 表示更新已有 WebDAV 来源（必须存在且 `kind="webdav"`，否则 `404 source_not_found` / `400 validation_error`，响应 `200`）。
- 校验与连接测试：
  - 使用 `sources.NewWebDAV` + `TestConnection`（Depth: 0 PROPFIND）验证地址与账号；认证失败返回 `422 source_auth_failed`，限流返回 `429 source_rate_limited`，其余上游失败 `502 source_unreachable` / `502 upstream_error`。
  - 密码使用 `TINGYU_SECRET_KEY` 加密后保存在服务端凭据存储中，与来源 ID 关联；任何响应都不返回密码。
- 保存 `music_sources` 行：`kind="webdav"`、`webdav_url`、`webdav_username`、`webdav_root_path`、`sync_status="未同步"`。
- 不自动触发扫描。
- 响应：Source 对象（不含密码）。
- 错误：`400 validation_error`、`404 source_not_found`、`422 source_auth_failed`、`429 source_rate_limited`、`502 source_unreachable`、`502 upstream_error`、`403 read_only`。

#### `DELETE /api/v1/sources/{id}`

- 行为（对齐 `library.DeleteSource`）：
  - 删除该来源及其全部曲目（`source_id = id`），`playlist_items` 随外键级联删除；
  - 删除该来源的服务端凭据（WebDAV 密码或夸克 Cookie）；
  - 清理不再被任何曲目引用的封面文件（`library.ReferencedCovers` + 封面目录孤儿清理）；共享封面保留。
- 响应 `200`：

```json
{
  "source_id": "src-1734567890123456",
  "name": "坚果云",
  "tracks": 120,
  "playlist_items": 3,
  "covers_removed": 2
}
```

- 错误：`404 source_not_found`、`403 read_only`。

### 3.9 夸克扫码、Cookie 推送与目录选择

夸克流程的 Cookie 全程保存在服务端（扫码或推送后尚未提交到来源表时保存在内存会话中；提交或重登后加密持久化）。**任何响应都不返回 Cookie。**

#### `POST /api/v1/sources/quark/qr/start`

请求体（可省略）：

```json
{"source_id": ""}
```

- `source_id` 可选：为空表示新增夸克来源；非空表示对已有夸克来源重新登录/更换文件夹，此时必须是已存在的 `kind="quark"` 来源，否则 `404 source_not_found` / `400 validation_error`。
- 行为：调用 `sources.QuarkQRLogin.Start`，创建服务端会话（建议 180 秒有效，对齐桌面端 3 分钟截止）；保存 CAS Cookie jar 与 token。
- 响应 `200`：

```json
{
  "session_id": "qr-1734567890123456789",
  "qr_content": "https://su.quark.cn/4_eMHBJ?token=<qr-token>",
  "expires_in_seconds": 180
}
```

- 客户端使用 `qr_content` 自行渲染二维码（与桌面端一致）；服务端不生成二维码图片。
- 错误：`400 validation_error`、`404 source_not_found`、`502 upstream_error`、`504 upstream_timeout`、`403 read_only`。

#### `GET /api/v1/sources/quark/qr/{sessionId}`

客户端轮询接口（建议每 2 秒调用一次）。

- 行为：对指定会话调用一次 `QuarkQRLogin.Poll`。混淆在 `quark_qr.go` 中的状态；超时（从 start 起 180 秒）或会话不存在分别处理。
- 响应 `200`：

```json
{
  "session_id": "qr-1734567890123456789",
  "phase": "waiting",
  "message": "等待手机扫码",
  "source_id": ""
}
```

- `phase` 取值：
  - `waiting`：等待扫码（`message` 如 `等待手机扫码`；二维码过期时返回 `expired`）；
  - `scanned`：手机已确认并已换取 Cookie。此时 `source_id` 返回**后续文件夹接口应使用的 `{id}`**：
    - 若 `start` 指定了已有 `source_id`，返回原来源 ID；
    - 若为新增来源，返回预分配的 `src-...`（尚未落库，等待 `PUT .../quark/folders` 时创建）。
    Cookie 仅保存在服务端与该 `source_id` 绑定的会话中，不返回给客户端。
  - `expired`：二维码已过期，需要重新 `qr/start`；
  - `failed`：扫码失败/取消/换取 Cookie 失败，`message` 给出原因（来自 `QuarkQRLogin.Poll` 的文案，如“已在夸克 App 中取消登录”）。
- 错误：`404 session_not_found`（会话不存在或已清理；客户端应重新 start）、`503 library_unavailable`。

#### `POST /api/v1/sources/quark/cookie`

手机端通过「夸克 App 一键跳转登录 / 应用内 WebView 登录」拿到 Cookie 后，直接推送给无头服务端，无需展示二维码。

请求体：

```json
{
  "cookie": "__pus=...; __puus=...",
  "source_id": ""
}
```

- `cookie` 必填，去除首尾空白后不能为空（否则 `400 validation_error`）；原始 Cookie 字符串，允许带 `Cookie:` 前缀，解析规则对齐 `sources.ParseQuarkCookie`。
- `source_id` 可选：为空表示新建夸克来源；非空表示对已有夸克来源重登并更新凭据，此时必须是已存在的 `kind="quark"` 来源，否则返回 `404 source_not_found`。
- 鉴权：与其他接口一致，需要 Bearer Token；未鉴权返回 `401 unauthorized`。
- 只读模式返回 `403 read_only`。
- 校验：使用 `sources.QuarkClient.ValidateSession` 校验 Cookie（与扫码流程共用同一夸克客户端与错误映射）；凭据无效/过期返回 `422 source_auth_failed`，上游限流返回 `429 source_rate_limited`，网络/上游异常返回 `502 source_unreachable`，超时返回 `504 upstream_timeout`。若校验响应携带 `Set-Cookie` 轮换，落库的是合并后的最新 Cookie。

**新建场景（`source_id` 为空）**

- 服务端预分配 `source_id`（`src-...`，与扫码确认后的预分配 ID 一致），并在内存 `qrSessions` 中写入一条 `phase=scanned` 的已确认会话（包含 `cookie`、`source_id`、`account_name`、有效期 30 分钟），不会立即写入来源表。
- 客户端随后可直接使用返回的 `source_id` 调用 `GET /api/v1/sources/{source_id}/quark/folders` 浏览目录，并用 `PUT /api/v1/sources/{source_id}/quark/folders` 选择目录后落库（响应 `201`，行为与扫码流程完全一致）。

响应 `200`：

```json
{
  "session_id": "qr-1734567890123456789",
  "source_id": "src-1734567890123456",
  "account_name": "夸克用户",
  "status": "confirmed"
}
```

- `session_id` 同时记录在内存会话表中，便于排查；`source_id` 用于后续文件夹接口。
- 会话 30 分钟后由清理逻辑回收，过期后文件夹接口返回 `404 source_not_found` / `404 session_not_found`。

**重登场景（`source_id` 非空）**

- 校验 Cookie 成功后立即将新 Cookie 加密保存到 `FileSecretStore`（`credentials.enc`），并更新来源的 `quark_account_name`；保留已有 `id`、名称、`quark_folder_fid`、`quark_folder_path`、曲目与歌单关联，并使适配器缓存失效以便后续扫描/播放使用新凭据。
- 不自动触发扫描。

响应 `200`：

```json
{
  "source_id": "src-1734567890123456",
  "account_name": "夸克用户",
  "status": "updated"
}
```

- 错误：`400 validation_error`（`cookie` 为空或请求体非法）、`401 unauthorized`、`403 read_only`、`404 source_not_found`（`source_id` 不存在或不是夸克来源）、`422 source_auth_failed`、`429 source_rate_limited`、`502 source_unreachable`、`504 upstream_timeout`、`500 internal_error`。

#### `GET /api/v1/sources/{id}/quark/folders`

列出夸克文件夹的直接子文件夹。

- 路径 `{id}` 可以是：
  - 已存在的夸克来源 ID（使用其已保存的 Cookie）；或
  - `GET .../qr/{sessionId}` 在 `phase=scanned` 时返回的 `source_id`（使用该扫码会话新换取的 Cookie，尚未提交到来源表）；或
  - `POST /api/v1/sources/quark/cookie` 新建场景返回的 `source_id`（使用该 Cookie 推送会话保存的 Cookie，尚未提交到来源表）。
- 查询参数：`parent_fid`（可选，默认 `"0"` 表示根目录）。
- 行为：调用 `QuarkClient.ListFolder` 完整分页枚举；只返回 `IsFolder=true` 的子文件夹（排除 `id == parent_fid` 自身），按 `name` 升序排序（对齐 `internal/app/quarkfolders.go`）。若列表不完整（分页缺失/响应无法解析），不把它当作空目录，返回 `502 upstream_error` 并带 `IncompleteReason` 文案。
- 响应 `200`：

```json
{
  "parent_fid": "0",
  "folders": [
    {"fid": "fid-1", "name": "华语"},
    {"fid": "fid-2", "name": "欧美"}
  ]
}
```

- 错误：`404 source_not_found`、`404 session_not_found`、`422 source_auth_failed`、`429 source_rate_limited`、`502 upstream_error`、`502 source_unreachable`、`504 upstream_timeout`。

#### `PUT /api/v1/sources/{id}/quark/folders`

确认夸克来源的文件夹选择（新建来源或更新已有来源的根目录/凭据）。

请求体：

```json
{
  "folder_fid": "fid-1",
  "folder_path": "/华语",
  "name": "夸克曲库"
}
```

- `folder_fid` 必填非空；`folder_path` 可选（展示路径，省略时存 `folder_fid`）；`name` 可选（新建时默认 `夸克网盘`，更新已有来源时省略则保留原名）。
- 路径 `{id}`：
  - 已存在的夸克来源 ID：重新校验访问后更新 `quark_folder_fid`、`quark_folder_path`、`name`，保留 `id`、来源名称（若未提供新名称）、曲库曲目与歌单关联，并替换加密保存的 Cookie；响应 `200`。
  - 扫码会话或 Cookie 推送返回的预分配 `source_id`（尚未落库）：校验访问后创建 `kind="quark"` 来源，使用该 ID 落库并保存 Cookie；响应 `201`。
- 校验：使用该 `{id}` 对应的 Cookie 重新检查访问（等价于 `saveQuarkFolder` 中先 `readQuarkFolders` 验证）；认证失败返回 `422 source_auth_failed`，会话不存在/过期返回 `404 session_not_found`。
- 保存字段：`quark_folder_fid`、`quark_folder_path`、`quark_account_name`（可由 `ValidateSession` 填入，默认 `夸克用户`）、`sync_status="未同步"`。
- 不自动触发扫描。
- 响应：Source 对象（不含 Cookie）。
- 错误：`400 validation_error`、`404 source_not_found`、`404 session_not_found`、`422 source_auth_failed`、`429 source_rate_limited`、`502 upstream_error`、`502 source_unreachable`、`504 upstream_timeout`、`403 read_only`。

### 3.10 扫描与异步任务

#### `POST /api/v1/sources/{id}/scan`

触发单个来源的异步扫描/同步。

- 路径 `{id}`：来源 ID。
- 行为：
  - 检查无正在进行的扫描任务（全局单并发，对齐桌面端 `scanning` 标志）；已有返回 `409 scan_in_progress`。
  - 创建 `type="scan"`、`result.sources` 只含该来源的任务，返回 `202` 后后台执行：
    - 本地来源：`scan.Scan`（`CoversDir` 为 `{TINGYU_DATA_DIR}/covers`，`Known` 为 `library.FileFacts`，跳过 size+mtime 未变文件）+ `library.MergeScan`（`removeMissing` 仅在 `scan.Result.Authoritative()` 时）→ `library.UpdateSourceSync`；
    - WebDAV / 夸克来源：`sources.Syncer.Sync`（`Scan` → `MergeScan` → `UpdateSourceSync`，保持“非权威快照不删除”的语义）。
  - 进度通过 `job.progress` 更新（`done` 为已发现/处理数，`current` 为当前文件名/曲目/来源）。
- 响应 `202`：

```json
{
  "job": {
    "id": "job-1734567890123456789",
    "type": "scan",
    "status": "queued",
    "created_at": "2026-12-19T06:30:00Z",
    "started_at": null,
    "finished_at": null,
    "progress": {"done": 0, "total": 0, "current": ""},
    "result": null,
    "error": null
  }
}
```

- 错误：`404 source_not_found`、`409 scan_in_progress`、`503 library_unavailable`、`403 read_only`（写库需要可写连接）。

#### `POST /api/v1/scan`

触发全部来源的顺序异步扫描（单个 `type="scan"` 任务，`result.sources` 包含每个来源的扫描结果）。

- 行为：按 `library.Sources` 顺序依次扫描每个来源（本地或远端，逻辑同上）；某个来源失败时记录到该来源的结果（`message`、`need_login` 等）并继续处理后续来源；全部结束后若存在失败来源，任务 `status="failed"` 且 `job.error` 为 `{"code":"scan_failed","message":"..."}`，否则 `succeeded`；被取消时 `status="cancelled"`，已处理来源的结果保留。
- 无来源时任务立即 `succeeded`，`result={"sources":[]}`。
- 若已有扫描任务在进行，返回 `409 scan_in_progress`。
- 响应 `202`：`{"job": Job}`（结构同上）。
- 错误：`409 scan_in_progress`、`503 library_unavailable`、`403 read_only`。

#### `GET /api/v1/jobs`

查询参数：`status`（可选，过滤 `queued`/`running`/`succeeded`/`failed`/`cancelled`）、`type`（可选，过滤 `scan`/`ai_enrich_batch`/`enrich_batch`）、`limit`（默认 50，范围 1..200）、`offset`。

- 排序：`created_at` 降序（新任务在前），同时间按 `id` 降序。
- 响应 `200`：

```json
{
  "items": [ /* Job */ ],
  "total": 3
}
```

- 错误：`400 validation_error`（非法 status/type/limit/offset）。

#### `GET /api/v1/jobs/{id}`

- 响应 `200`：Job 对象。
- 错误：`404 job_not_found`。

#### `POST /api/v1/jobs/{id}/cancel`

- 行为：请求取消任务。
  - `queued`：立即变为 `cancelled`；
  - `running`：置取消标志，工作人员在当前步骤/批次后停止，最终变为 `cancelled`（扫描会保留并合并已发现的曲目，因为此时视为非权威快照；AI 批量保留已写入结果）；
  - `succeeded` / `failed` / `cancelled`：返回 `409 job_not_running`。
- 响应 `202`：

```json
{"job": { /* 当前 Job 状态，可能仍为 running */ }}
```

- 错误：`404 job_not_found`、`409 job_not_running`。

---

## 4. 实现映射与约束摘要

1. **曲库读写全部走 `internal/library` 现有方法**：`TracksPage`/`CountTracks`、`AlbumsPage`/`CountAlbums`、`ArtistsPage`/`CountArtists`、`Track`、`Search` 查询、`RecordPlay`/`BackfillDuration`、`SetFavorite`、`Playlists`/`Playlist`/`CreatePlaylist`/`RenamePlaylist`/`DeletePlaylist`/`AddTracksToPlaylist`/`RemovePlaylistItem`/`MovePlaylistItem`、`ReplaceLyrics`、`Replace` 歌词写入、`SourceByFolder`/`UpsertSource`/`DeleteSource`/`ReferencedCovers`、`Counts`、`Sources`、`MergeScan`、`UpdateSourceSync`、`CountSourceTracks`、`EnrichmentTargets`/`ApplyEnrichment`/`ApplyEnrichmentUnchanged`/`UpdateTrackMetadata`。
2. **多来源凭据存储**：桌面端使用系统钥匙串；无头服务端用 `TINGYU_SECRET_KEY` 派生密钥将凭据以 AES-256-GCM 加密保存在 `TINGYU_DATA_DIR/credentials.enc`（未设置 `TINGYU_SECRET_KEY` 时自动生成同目录 `credentials.key`，0600）；非敏感 AI 配置写入 `server-settings.json`（0600），AI API Key 仍加密保存在 `credentials.enc`。任何响应与日志都不得包含密码、Cookie、Token 或 API Key。需要保存的凭据：WebDAV 密码（按来源 ID）、夸克 Cookie（按来源 ID）、AI API Key。
3. **数据库兼容**：服务端打开/创建 `TINGYU_DATA_DIR/library.sqlite`，使用与桌面端相同的 schema（`PRAGMA user_version = 2`）；首次运行若文件不存在，使用 `library.Create` 创建；不得创建第二套 schema。
4. **媒体流**：本地/远端统一走 `/stream`，Range 单区间语义参照 `internal/rangesrv/rangesrv.go`（`parseRange`/`contentType`）；远端使用 `sources.Manager.Resolve` 获取 URI 与请求头，绝不向客户端透传远端凭据。
5. **封面**：优先服务 `covers/` 内的内容寻址文件（`scan.IsCoverName` 命名规则），ETag/Cache-Control 语义固定；`cover_art_path` 为空而 `cover_art_url` 为合法 `http/https` 地址时返回 `302 Found` 重定向到该地址（不代理下载）；否则 `404 cover_not_found`。
6. **AI 配置**：内部键名与 `metadata.AISettings` 保持一致（`isEnabled`/`baseUrl`/`model`/`apiKey` 加密保存），仅在 HTTP 边界转换为 `snake_case` 并脱敏。
7. **只读模式**：服务端支持环境变量 `TINGYU_READ_ONLY=1` 时可读不可写；所有写端点返回 `403 read_only`（或 `403 forbidden`），与桌面端只读语义一致。
8. **日志**：不得记录 token、WebDAV 密码、夸克 Cookie、AI API Key、直链签名查询串。
9. **内置 Web 端**：`client/internal/server/web` 通过 `//go:embed` 随服务端二进制发布，挂在 `/` 下（`/api/` 路径永不被静态文件吞掉）；响应带 CSP、`X-Frame-Options: DENY`、`Referrer-Policy: no-referrer`。

---

## 5. 快速错误示例

```json
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer

{"error":{"code":"unauthorized","message":"未授权：缺少或无效的访问令牌"}}
```

```json
HTTP/1.1 404 Not Found

{"error":{"code":"track_not_found","message":"曲目不存在"}}
```

```json
HTTP/1.1 416 Range Not Satisfiable
Content-Range: bytes */32123456

{"error":{"code":"range_not_satisfiable","message":"请求的字节范围无法满足"}}
```
