# ColorOS 适配说明

Memory Connect v0.1.0 仅面向 ColorOS / 一加 / realme 上的「小布记忆」（包名 `com.oplus.aimemory`）。

## 1. 支持状态

| 版本 | 数据库形态 | 处理方式 | 验证状态 |
|---|---|---|---|
| ColorOS 16 | 明文 SQLite | root 快照（`su -M` 进入全局挂载命名空间）后直接打开、checkpoint、解析，不做解密 | 代码、解析测试及 ColorOS 16 / KernelSU 真机快照与真实数据库解析回归均已通过 |
| ColorOS 17 | SQLite 文件不是明文头，按 SQLCipher 处理 | root 快照 → 小布 UID 调用 Android Keystore 解出 DEK → SQLCipher 导出明文副本 → 解析 | 兼容实现已完成；**尚无 ColorOS 17 真机，待真机验证** |
| 免 root | — | 不支持 | 原需求明确不做 |

### 是“账单加密”还是整个数据库加密？

从原始导出脚本的数据库结构和已观察到的 ColorOS 17 行为看，ColorOS 17 的加密发生在**整个 `ai_memory` 数据库文件**上（SQLCipher），不是只把 `bills` 账单表单独加密。账单、待办、地址、取件码、洞察等都在同一个数据库内，因此打开数据库前必须先将整个库解密。

截图与附件位于 `files/DataCenter`、`files/Attachment` 等目录，不在 SQLite 文件内部；它们由小布应用的私有目录权限保护，导出时由 root 复制。最终写入 `.memory` 时，记忆数据、原始数据库和媒体都会被外层密码加密容器统一保护。

ColorOS 17 路径仍需要真机数据库、Keystore 文件与媒体目录样本确认最终行为；若系统版本改变密钥封装方式或 SQLCipher 参数，适配可能需要更新。

## 2. 读取对象

小布应用通常使用以下目录（应用代码会兼容 `/data/user/0/...` 与 `/data/data/...`）：

```text
/data/user/0/com.oplus.aimemory/
├── databases/
│   ├── ai_memory
│   ├── ai_memory-wal          （可能存在）
│   └── ai_memory-shm          （可能存在）
├── shared_prefs/
│   └── oplus_db_key_keystore.xml
└── files/
    ├── DataCenter/            （截图类文件）
    └── Attachment/            （图片附件）
```

Memory Connect 只从这些位置复制快照，不会修改或删除小布应用的数据。

## 3. ColorOS 16：明文 SQLite

1. 在用户点击首页「开始提取」、设置页「立即同步」，或已开启的周期同步任务运行时执行一次 `su` 检查。
2. 使用全局挂载命名空间中的 root shell（`su -M`，否则 ColorOS 的隔离命名空间会隐藏小布目录）复制 `ai_memory` 及现有 WAL / SHM 到 `cacheDir/coloros-snapshot`；可选复制媒体目录。
3. 删除快照中的符号链接，并把快照 `chown` 给 Memory Connect 的 UID。
4. 读取数据库前 16 字节；若等于 `SQLite format 3\0`，复制数据库与 WAL/SHM 到工作目录。
5. 用 Android `SQLiteDatabase` 打开工作副本，执行 `PRAGMA wal_checkpoint(TRUNCATE)` 和 `PRAGMA quick_check`。
6. `ColorOsParser` 解析有效记忆、合集、标签、敏感记录与媒体。
7. 将结果通过事务写入本机资料库；单独保留一份 `ai_memory_plain.db` 供用户选择随 `.memory` 加密备份迁移。
8. 清理 `coloros-snapshot` 与 `coloros-work` 临时目录。

明文库不会走 Keystore 或 SQLCipher 步骤。

## 4. ColorOS 17：SQLCipher + Android Keystore

当数据库文件头不是明文 SQLite 时进入兼容路径：

1. 从快照读取 `shared_prefs/oplus_db_key_keystore.xml`，解析 Base64 编码的 `dek_iv` 与 `dek_cipher`。
2. 通过 root 查询小布应用的数字 UID（失败时仅作为兼容回退使用 `10160`）。
3. 将应用内置的 `DecryptDek.dex` 复制到 `/data/local/tmp/memory-connect-<随机值>`，并 `chown` 给小布 UID。
4. root shell 通过 KernelSU / Magisk 的 `su -M -c <命令> <xiaobuUid>` 切到全局挂载命名空间和小布应用 UID（避免继承 Memory Connect 的隔离挂载命名空间，同时不依赖 Android Toybox 不支持的 `chroot --userspec`），再以：

   ```text
   CLASSPATH=/system/framework/framework.jar:<tmp>/dec.dex \
   /system/bin/app_process64 /system/bin DecryptDek
   ```

   调用 Android Keystore 别名 `oplus_db_kek` 解开被包裹的 32 字节 DEK。
5. 将 DEK 转为 SQLCipher raw key `x'<64位十六进制>'`，用 `net.zetetic:sqlcipher-android` 打开数据库副本并执行 `PRAGMA wal_checkpoint(TRUNCATE)`。
6. 通过 `ATTACH DATABASE ... AS plain KEY ''` + `SELECT sqlcipher_export('plain')` 导出明文数据库。
7. 后续解析与入库流程与 ColorOS 16 完全相同。

临时目录、输入密钥文件与 `DecryptDek.dex` 在命令结束后由 `trap cleanup EXIT` 删除；SQLCipher 密码字节数组在 `finally` 中清零。受 Kotlin/JVM `String` 内存模型限制，来自辅助进程标准输出的 DEK 十六进制文本无法保证立即从堆中擦除，但不会写入日志或持久化。解出的明文数据库在解析后作为原始数据库副本保存在应用私有目录，只有在用户导出加密备份时才会被包含进 `.memory`。

### Keystore 成功条件

- 小布记忆至少已启动过一次并完成初始化；
- 手机当前已解锁（Keystore 密钥可能受锁屏状态约束）；
- root 管理器支持 `-M` 与以指定 UID 执行命令（KernelSU / Magisk 的 `su -M -c ... <uid>`），且系统存在 `app_process64` 或 `app_process`；
- 系统版本仍使用 `oplus_db_kek` 与 `oplus_db_key_keystore.xml` 这一套封装格式。

任何条件不满足都会返回明确错误，不会退回到猜测密钥或修改原数据库。

## 5. 解析范围

`ColorOsParser` 读取的表与产出：

| 小布数据 | 产物 |
|---|---|
| `memories`（过滤 `deleted != 0`） | 记忆摘要、原文、时间、来源、场景、关键词、highlight、标签、合集、卡片信息、媒体引用 |
| `collections`、`collection_memory_cross_ref` | 合集名称、描述、摘要、AI 摘要、记忆数、记忆 ID 列表 |
| `labels`、`memory_label_cross_ref` | 标签名称与记忆/合集关联；完整标签表进入 `datasets.labels` |
| `bills`、`bill_category` | 记忆中账单字段与 `datasets.bills`；记忆内只保留 `status` 为空或 0 的账单 |
| `schedule_todos` | 待办/日程字段与 `datasets.schedule_todos` |
| `pickup_codes` | 取件码字段与 `datasets.pickup_codes` |
| `memory_address` | 地址字段与 `datasets.memory_address` |
| `entities` | 实体字段（只有 `type`、`content`、`poi` 的脱敏结构进入记忆实体）与 `datasets.entities` |
| `insight_record` | `datasets.insight_record` |
| `attachments` | 附件索引（仅保留文件名，不暴露本机绝对路径）与媒体 |
| `screenshot` 字段 + `DataCenter` | 记忆截图引用与媒体文件 |
| `Attachment` 目录 | 附件图片引用与媒体文件 |

`memories` 是必需表；其他表缺失或字段变化时按可选数据处理，以便尽量提取仍可用的数据。

## 6. 与原始脚本的对应关系

原始脚本完整保留在 `小布记忆导出助手-sh/`，便于对照：

| 原始文件 | Memory Connect 中的实现 |
|---|---|
| `小布记忆导出助手.sh` | `extract/ColorOsExtractor.kt`、`extract/RootShell.kt` |
| `DecryptDek.dex` | `app/src/main/assets/DecryptDek.dex`（内容一致） |
| `export_all.py` | `extract/ColorOsParser.kt`、`data/LibraryRepository.kt` |
| JSON / CSV / Markdown 输出 | Compose 浏览界面、SDK/MCP 接口与 `.memory` JSON v1 归档 |
| 复制截图/附件目录 | 媒体表 + `filesDir/library/media/<id>` |
| 保存 `ai_memory_plain.db` | `filesDir/library/raw/ai_memory_plain.db`，可随加密备份迁移 |

原脚本中的历史快照、云同步目录等命令行功能没有逐项复刻；Android 版通过本机资料库、系统文件选择器和加密 `.memory` 备份完成迁移。

## 7. 操作要求

1. 手机已安装并打开过小布记忆；
2. 已通过 KernelSU / Magisk 为 Memory Connect 授予 root；
3. 手动提取、立即同步及定时同步执行时尽量保持屏幕解锁；
4. 建议先关闭小布记忆，减少数据库写入导致的快照不一致；
5. 在「首页」勾选或取消「包含媒体」，然后点击提取；
6. 如提示 `quick_check` 失败，关闭小布记忆后重试。
7. 定时同步由 Android `JobScheduler` 调度，可能因省电策略延后；设置页会显示最近一次尝试、错误与增删改结果。

## 8. 故障排查

| 提示 | 可能原因 | 处理 |
|---|---|---|
| 未找到小布记忆 | 未安装或包名不同 | 确认 `com.oplus.aimemory` 存在 |
| root 不可用 | KernelSU / Magisk 未授权 | 在 root 管理器允许 Memory Connect，重新打开应用 |
| 没有找到小布记忆的数据目录 | 尚未启动过小布，或系统隔离目录 | 先打开小布记忆生成数据，确认 `/data/user/0/com.oplus.aimemory/databases/ai_memory` 存在 |
| 检测到加密数据库但缺少 `oplus_db_key_keystore.xml` | ColorOS 17 改了密钥保存位置或小布未初始化 | 打开小布后重试；若仍缺失，需要更新适配 |
| Keystore 解密失败 | 手机锁屏、应用 UID 不对、密钥别名/格式变化 | 解锁手机后重试；确认 root 管理器支持 `su -M` 且系统存在 `app_process64` 或 `app_process` |
| SQLCipher 解密失败 | DEK 不匹配、数据库版本变化、WAL 不一致 | 关闭小布后重试；更新应用适配新版本 |
| 数据库快照校验失败 | 小布在复制期间写入，快照不一致 | 关闭小布记忆后再次提取 |
| `NO_XIAOBU_DATA` / 退出码 42 | 数据目录不存在 | 确认小布数据已生成 |
| 当前安装包不包含 SQLCipher 原生库 | 使用了被裁剪的安装包 | 使用 Release 页的官方 APK 重新构建安装 |

## 9. 已知限制

- 无免 root 提取；
- 快照不是跨数据库与 WAL 的原子事务，只能通过 `quick_check` 验证后入库；
- ColorOS 17 尚未在真机验证；
- 系统升级可能修改表结构、密钥别名、密钥文件或加密参数，需要持续适配；
- 提取结果可能包含高度敏感的个人信息，请只在可信设备上使用，并为导出的 `.memory` 设置强密码。
