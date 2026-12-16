# 小布记忆导出助手

把 OPPO / 一加 / realme 手机上的「小布记忆」（`com.oplus.aimemory`）数据解密并导出到内部存储，
方便在文件管理器里查看，或交给本地云同步（坚果云、Syncthing、Nextcloud 等）备份。

## 文件

| 文件 | 作用 |
|---|---|
| `小布记忆导出助手.sh` | 主程序：快照数据库 → Keystore 取密钥 → SQLCipher 解密 → 生成导出文件 |
| `export_all.py` | 把明文 SQLite 库转成 JSON / CSV / Markdown 并复制截图附件 |
| `DecryptDek.dex` | 以应用 uid 调用 Android Keystore 解密数据库密钥的小程序 |

## 使用方法（在 Claudroid 的 Debian 容器里、有 root 时）

```bash
cd <本目录>
bash 小布记忆导出助手.sh                # 完整导出到 /sdcard/Documents/小布记忆导出
bash 小布记忆导出助手.sh --no-media     # 只导出文字，不复制截图/附件（快）
bash 小布记忆导出助手.sh --history      # 顺便在 历史/<时间戳>/ 存一份文字快照
bash 小布记忆导出助手.sh --help         # 查看全部参数
```

依赖：root、`sqlcipher`、`python3`、`chroot`（Debian 容器一般都有；缺的话 `apt-get install sqlcipher python3`）。

## 导出目录内容

- `memories.md` —— 可读版全部记忆（按合集 + 按时间倒序），**先看这个**
- `memories.json` / `memories.csv` —— 全部记忆的结构化数据 / Excel 表格
- `collections.json` —— 合集及所含记忆
- `bills.json` / `bills.csv` —— 自动记账账单
- `schedule_todos.json` / `pickup_codes.json` —— 待办日程 / 取件码
- `attachments.json` / `labels.json` / `entities.json` / `memory_address.json` / `insight_record.json`
- `media/DataCenter/`、`media/Attachment/` —— 截图与附件原图（`--no-media` 时不生成）
- `ai_memory_plain.db` —— 解密后的完整明文 SQLite 库（含已删除记录）
- 脚本自身也复制了一份，整个文件夹扔进云同步即可迁移

## 配合本地云同步

1. 把导出目录设为同步文件夹（例如 Syncthing / 坚果云同步 `/sdcard/Documents/小布记忆导出`）。
2. 每次想更新时重新跑一遍脚本，同名文件会被覆盖为最新数据，`media/` 里已存在的图片不会重复复制。
3. 想保留历史版本可加 `--history`，快照放在 `历史/<时间戳>/`，可按需只同步 `memories.md` 等文字文件，`历史/` 目录可排除以免占空间。

## 工作原理

1. 复制 `databases/ai_memory`（SQLCipher 加密库）和 `shared_prefs/oplus_db_key_keystore.xml`。
2. 数据库的 32 字节密钥（DEK）由 Android Keystore 别名 `oplus_db_kek` 以 AES-256-GCM 保护。
   脚本把 `dek_iv` / `dek_cipher` 交给 `DecryptDek.dex`，在 chroot 里以**应用自己的 uid** 调 keystore2 解密。
3. 用 `PRAGMA key = "x'<DEK hex>'"` 打开库，`sqlcipher_export` 转成明文。
4. `export_all.py` 把明文库导出成各种格式，并复制截图/附件。

## 常见问题

- **Keystore 解密失败**：多半是应用清过数据/重装，密钥变了；确保小布记忆已被打开过、手机处于解锁状态后重试。
- **升级 ColorOS / 小布记忆后失效**：如果应用改了密钥的存法（不再用 `oplus_db_key_keystore.xml`），需要重新分析新版插件。
- **找不到 `sqlcipher` / `python3`**：`apt-get update && apt-get install -y sqlcipher python3`
- 环境变量 `XB_DEK` 可临时指定已知的 32 字节 DEK 十六进制（跳过 Keystore 步骤，仅用于调试）。
- 导出内容包含账单、地址、截图等敏感信息，云端同步请选择自己信任的私人空间，别放公共网盘。

版本：v1.0（2026-12-15）
