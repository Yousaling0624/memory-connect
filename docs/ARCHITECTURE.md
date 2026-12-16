# 架构说明

## 1. 模块

| 模块 | 类型 | 职责 |
|---|---|---|
| `:app` | Android Application | Compose UI、ColorOS 提取、本地资料库、归档加密、访问控制、MCP 服务、ContentProvider |
| `:sdk` | Android Library | 调用方使用的公开 API、DTO、scope 与协议常量；最终产出 AAR |
| `:sample` | Android Application | 第三方 App 集成示例，验证授权、搜索、合集、媒体读取与撤销 |

应用通过 `AppGraph` 手动组装依赖，没有引入依赖注入框架：

- `MemoDatabase`：应用私有 SQLite 元数据库
- `AppPreferences`：非敏感设置与最近提取元数据
- `SecretVault`：Android Keystore AES-256-GCM 包裹
- `LibraryRepository`：资料库读写、搜索、scope 裁剪与归档快照
- `AccessRepository`：配对 Token、OAuth、App 授权与访问日志
- `ArchiveManager`：`.memory` 打包、加密、校验与导入
- `ColorOsExtractor`：root 快照、Keystore/SQLCipher 解密与解析
- `MemorySyncManager`：串行执行手动提取与增量同步、持久化同步状态
- `MemorySyncScheduler` / `MemorySyncJobService`：基于 `JobScheduler` 的持久化周期任务与完整同步执行
- `McpRuntimeController`：MCP 服务生命周期与网络地址

## 2. 数据流

```text
小布记忆私有目录 (root)
        │ 只读快照
        ▼
cacheDir/coloros-snapshot
        │ 明文 SQLite 直接打开
        │ 或 SQLCipher + 小布 UID + Keystore DEK 解密
        ▼
ColorOsParser
        │ MemoryDto / CollectionDto / 媒体 / 数据集
        ▼
LibraryRepository.ingest (事务)
        │
        ├── memory.db
        └── filesDir/library/{media,raw}
                    │
         ┌──────────┴──────────┐
         ▼                     ▼
 ArchiveManager         MCP / ContentProvider / SDK
 (加密 .memory)         (按 scope 裁剪后只读输出)
```

MCP 与 ContentProvider 共用 `LibraryRepository` 的查询和 `MemoryDto.filteredFor(scopes)` 裁剪逻辑，避免不同入口产生不同的权限行为。

## 3. ColorOS 提取

实现位于 `app/src/main/kotlin/com/memory/connect/extract/`。细节与原始脚本对应关系见 [COLOROS.md](COLOROS.md)。

### 3.1 快照

1. 检查 `com.oplus.aimemory` 已安装且应用能执行 `su -M -c id`。
2. 通过运行在全局挂载命名空间的 root shell（`su -M`）将 `databases/ai_memory` 及存在的 `-wal`、`-shm`、`shared_prefs/oplus_db_key_keystore.xml` 复制到应用 `cacheDir/coloros-snapshot`。
3. 可选复制 `files/DataCenter` 与 `files/Attachment`。
4. 删除快照中的符号链接，并把快照所有者改为 Memory Connect 的 UID。
5. 数据库在应用自身进程中打开，`PRAGMA quick_check` 必须返回 `ok`，否则提示关闭小布记忆后重试。

快照不是跨文件原子操作；若小布正在高频写入，仍可能在复制时产生不一致。`quick_check` 是最后一道完整性保护，失败时不会导入。

### 3.2 数据库分支

- **明文 SQLite**：读取文件头 16 字节与 `SQLite format 3\0` 比较。若是明文，直接复制数据库和 WAL/SHM 并 checkpoint，不做解密。
- **SQLCipher**：解析 `oplus_db_key_keystore.xml` 中 Base64 的 `dek_iv` 与 `dek_cipher`；通过 root 把 `DecryptDek.dex` 放到 `/data/local/tmp`，`chown` 给小布 UID，再用 KernelSU / Magisk 的 `su -M -c ... <xiaobuUid>` 切到全局挂载命名空间与小布 UID，以 `app_process64`（32 位系统回退 `app_process`）执行 `DecryptDek`，由 Android Keystore 别名 `oplus_db_kek` 解出 32 字节 DEK。随后用 `net.zetetic:sqlcipher-android` 以 raw key `x'<hex>'` 打开数据库，执行 `sqlcipher_export` 到明文副本，再交给共用解析器。

`DecryptDek.dex` 来自仓库保留的原始导出脚本目录，`app/src/main/assets/DecryptDek.dex` 与其 SHA-256 相同。

### 3.3 解析

`ColorOsParser` 读取：

- `memories`（必需）
- `collections`、`collection_memory_cross_ref`、`labels`、`memory_label_cross_ref`
- `attachments`、`memory_address`、`entities`、`bills`、`schedule_todos`、`pickup_codes`
- `insight_record`、`bill_category`

除 `memories` 外的表按可选表处理：不存在或查询失败时记录警告并按空数据继续，以兼容小布版本差异。媒体以确定性 ID 建立索引，文件名只取路径最后一段；只有提取到实际文件时才加入资料库。

## 4. 本地资料库

### 4.1 应用数据库

`MemoDatabase` 当前为 schema v1：

| 表 | 内容 |
|---|---|
| `memories` | 规范化索引列 + 完整 `MemoryDto` 的 `payload_json` + `search_text` |
| `memory_collections` | 记忆与合集的多对多关系 |
| `media` | 媒体 ID、所属记忆、类型、路径、文件名、MIME、大小、SHA-256、附件 ID |
| `collections` | 合集规范化列与 `CollectionDto` JSON |
| `datasets` | 各结构化数据集的 JSON 数组与条目数 |
| `clients` | 配对、OAuth 与第三方 App 客户端；scope、哈希、签名绑定与配置 |
| `oauth_pending` | 待手机端批准的 OAuth 请求；10 分钟过期 |
| `oauth_codes` | 一次性授权码及其 PKCE challenge、resource 与 scope |
| `oauth_tokens` | access / refresh token 哈希、scope、resource、过期与撤销状态 |
| `access_requests` | SDK/Provider 授权请求，绑定包名与证书 |
| `access_logs` | 最近 1,500 条操作审计记录 |

### 4.2 文件目录

- `filesDir/library/media/<id>`：媒体原文件
- `filesDir/library/raw/ai_memory_plain.db`：解析后的明文原始数据库副本（如提取/导入中存在）
- `cacheDir/coloros-snapshot`、`cacheDir/coloros-work`：提取临时目录，任务结束清理
- `cacheDir/memory-archive`、`cacheDir/memory-import`：归档临时文件，任务结束清理

提取采用 `MERGE`：相同 UID 替换，新记忆新增；不包含媒体时保留先前媒体。导入支持：

- `MERGE`：按 UID 合并；若备份不含媒体，保留本机已有媒体。
- `REPLACE`：在同一事务中清空记忆、合集、媒体关系与数据集后导入，随后清理孤立媒体；若备份不含媒体，同时移除原媒体与原始数据库副本。

### 4.3 小布记忆增量同步

定时同步与「立即同步」采用 `ImportMode.SYNC`。每次任务在私有缓存中生成小布快照并解析当前有效数据，但入库时按 UID 与现有 `payload_json` 比对，只写入新增或发生变化的记忆及对应关系：

- 本机存在、源端不存在的记忆会与 `memory_collections`、`media` 行一起在同一事务中删除，随后清理孤立媒体文件。
- 合集、结构化数据集和媒体均以本次有效快照为准；`include_media=false` 时保留仍存在记忆的已有媒体，但已删除记忆的媒体仍会删除。
- 媒体目标文件 SHA-256 未变化时不重复复制，只在内容变化或本地文件缺失时替换。
- `JobScheduler` 周期任务最短 15 分钟；配置保存在 `AppPreferences`，启用状态在应用启动、系统重启或应用更新后重新调度。最近一次尝试、成功时间、错误与增删改计数同样保存在偏好设置中，供设置页展示。
- 手动提取仍使用 `MERGE` 保留旧行为；同步任务与手动提取通过 `MemorySyncManager` 的互斥锁串行执行，避免争用提取缓存目录。

## 5. `.memory` 归档格式

归档由外层加密容器和内层 ZIP 组成。

### 5.1 外层加密容器

固定头部 108 字节，全部整数使用大端序：

| 偏移 | 长度 | 字段 |
|---:|---:|---|
| 0 | 8 | Magic：`MEMORY01` |
| 8 | 1 | 格式版本：`1` |
| 9 | 1 | KDF：`1` 表示 PBKDF2-HMAC-SHA256 |
| 10 | 2 | 保留，必须为 0 |
| 12 | 4 | 迭代次数（默认 600,000） |
| 16 | 1 | salt 长度（32） |
| 17 | 1 | nonce prefix 长度（8） |
| 18 | 2 | 保留，必须为 0 |
| 20 | 4 | 明文分块大小（默认 1 MiB） |
| 24 | 8 | 明文 ZIP 总字节数 |
| 32 | 4 | 分块总数 |
| 36 | 32 | 随机 salt |
| 68 | 8 | 随机 nonce prefix |
| 76 | 32 | 前 76 字节的 HMAC-SHA256 |

PBKDF2 派生 64 字节密钥材料：前 32 字节作为 AES-256 密钥，后 32 字节作为 HMAC-SHA256 密钥。

每个分块格式：

- 4 字节大端密文长度
- `明文长度 + 16` 字节的 AES-GCM 密文与 128-bit 认证标签

分块 nonce = 8 字节 prefix + 4 字节大端分块序号。AAD = 完整 108 字节头 + 4 字节分块序号 + 1 字节“是否末块”。头部 MAC 不匹配或任一分块认证失败统一报告“密码错误或文件已损坏”；文件尾部多余数据、分块长度异常或总大小不符会被拒绝。

### 5.2 内层 ZIP

条目严格白名单：

```text
manifest.json
data.json
raw/ai_memory_plain.db        （manifest.raw_database_included=true 时）
media/<media-id>/<safe-name>  （manifest.media 中声明的每个条目）
```

`manifest.json` 记录格式版本、导出时间、应用版本、是否含媒体、媒体清单（路径、大小、SHA-256、所属记忆）、是否含原始数据库和统计信息。`data.json` 是版本 1 的 `ArchiveDataDto`：记忆、合集与数据集。

导入保护包括：

- 解密后总大小上限 8 GiB；
- `manifest.json` ≤ 4 MiB，`data.json` ≤ 128 MiB；
- 记忆 ≤ 100,000，合集 ≤ 10,000，媒体 ≤ 20,000；
- 单媒体 ≤ 1 GiB，媒体总计 ≤ 6 GiB，原始数据库 ≤ 1 GiB；
- 拒绝目录条目、重复条目、反斜杠、`..`、未声明或缺失条目；
- 每个媒体校验声明大小与 SHA-256；
- 原始数据库必须具有 SQLite 文件头。

## 6. 访问控制

### 6.1 App / SDK

`AccessRepository` 保存 `kind=app` 的授权，唯一键为 `(package_name, cert_sha256)`。`MemoryContentProvider` 每次调用：

1. 使用 `Binder.getCallingUid()` 找 UID 对应包名；
2. 通过 PackageManager 重新读取当前 APK 签名证书 SHA-256；
3. 查找启用且匹配的授权记录；
4. 校验具体方法所需 scope。

因此授权不依赖可伪造的 Intent extra 或调用方自报包名。

### 6.2 MCP 配对 Token

- 明文前缀 `mc_pat_`，使用 `SecureRandom` 生成 32 字节随机值。
- 数据库 `secret_hash` 保存 SHA-256 哈希用于校验；`secret_cipher` 保存 Android Keystore AES-GCM 密文，供用户在应用内再次查看。
- scope 在创建时固定，可由用户停用或撤销。

### 6.3 MCP OAuth

- 动态注册客户端限制 1–10 个 `redirect_uris`，全局最多 256 个 OAuth 客户端。
- 必需 PKCE S256；授权码与 token 交换都必须匹配 `client_id`、`redirect_uri`、`code_verifier`、PKCE challenge 与可选 `resource`。
- 浏览器授权页只展示由手机端生成的 pending ID 并轮询状态；实际批准/拒绝在手机应用内完成。
- 授权码一次性使用；access token 1 小时；refresh token 30 天且轮换；scope 刷新只能缩小，不能扩大。
- Bearer 认证时对 OAuth access token 校验 resource/audience；配对 Token 不绑定 resource，便于局域网/隧道地址切换。

## 7. MCP 服务

`McpHttpServer` 基于 Ktor CIO：

- 默认 `0.0.0.0:8765`，关闭局域网监听时绑定 `127.0.0.1`；
- `McpForegroundService` 以 `specialUse` 前台服务维持运行并提供停止通知操作；
- 主路由 `/mcp` 只允许 `POST`；返回 JSON 响应，不提供独立 SSE GET 流；
- 支持现代 `2026-07-28` 请求形态（`server/discover`、`_meta` 协议版本）以及 `2024-11-05` 到 `2025-11-25` 的 `initialize` + `Mcp-Session-Id` 握手；
- `Origin` 校验、JSON Content-Type 校验、Accept 校验、请求体大小上限与 header/body 一致性校验；
- OAuth 元数据与端点在 [MCP.md](MCP.md) 中列出。

`McpProtocolHandler` 实现 8 个只读工具，返回 MCP `content` 与 `structuredContent`。每次调用写入 `access_logs`；记录参数仅含分页/目标 ID，不保存 query 内容或记忆正文。

## 8. 界面

主界面为单 Activity + Compose：

- `HomeScreen`：提取入口、资料库概览与最近记忆
- `MemoriesScreen`：搜索、合集筛选与记忆详情
- `MemoryDetailScreen`：按范围展示结构化字段与媒体预览
- `ShareScreen`：MCP 状态、网络设置、配对 Token、OAuth 待批准请求、客户端管理与访问记录
- `TransferScreen`：加密导出、导入合并/替换、进度与结果
- `SettingsScreen`：动态取色、存储统计、隐私说明与清空资料库
- `RequestAccessActivity`：独立导出 Activity，用于第三方 App 授权确认

全部交互组件来自官方 Material 3 库（`Button`、`Card`、`NavigationBar`、`FilterChip`、`AlertDialog`、`OutlinedTextField`、`Switch`、`ProgressIndicator` 等）；二维码仅用 ZXing 生成矩阵并在 Compose Canvas 绘制。

## 9. 测试策略

- **JVM 单元测试**
  - `MemoryArchiveCryptoTest`：加密 roundtrip、密码错误、篡改、分块边界、格式限制
  - `ArchiveManagerTest`：加密导出/导入、替换/合并、媒体保留、ZIP 安全校验
  - `ColorOsParserTest`：完整记忆结构、合集、数据集、媒体、无媒体模式
  - `AccessRepositoryTest`：Pairing、OAuth PKCE、scope、过期、撤销、resource 绑定
  - `McpHttpServerTest`：真实 Ktor loopback 服务、协议握手、Origin/大小限制、OAuth 端到端
  - `NetworkConfigResolverTest`：网络地址归一化
  - `ConsentActivityManifestTest`、`ProviderSdkIntegrationTest`：授权 Activity 显式解析、SDK 经 ContentProvider 读取与即时撤销
  - `sdk` 测试：scope 归一化与字段过滤
- **Robolectric**
  - 让共享测试在 JVM 上运行 Android SQLite、ContentResolver 风格环境与本机 HTTP 环回；
  - `src/sharedTest/kotlin` 同时加入 `test` 与 `androidTest`，真机重连后可执行同一批集成测试。
- **Android instrumentation（已编译，尚未在发布前真机执行）**
  - `SecretVaultInstrumentedTest`：Android Keystore AES-GCM 加解密与篡改拒绝
  - `SqlCipherSmokeInstrumentedTest`：原生 `libsqlcipher.so` 加载与 raw-key 数据库创建/查询

## 10. 设计取舍

- **不引入网络云服务**：所有解析、归档、授权和 MCP 均在设备本地完成。
- **不提供免 root 提取**：小布私有目录与媒体没有稳定公开 API；本版本明确以 root 只读快照为准。
- **不加密本地资料库**：资料库由 Android 应用沙箱与设备锁保护，以便 MCP/Provider 直接读取；导出文件与 Token 单独加密/哈希。若设备威胁模型更高，应依赖系统级存储加密与锁屏。
- **不启用 R8**：当前版本优先可调试性与序列化稳定性，发布包体积较大；后续可在完整真机回归后启用。
- **不实现云端中继**：公网可达性由用户自己的 HTTPS 隧道/反代解决，避免把记忆托管到项目服务器。
