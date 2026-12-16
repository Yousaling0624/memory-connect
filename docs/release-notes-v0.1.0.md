# Memory Connect v0.1.0

发布日期：2026-12-17

首个公开版本，目标是把 ColorOS「小布记忆」变成用户自己掌控、可迁移、可只读共享的数据资产。

## 新增

- **ColorOS 小布记忆提取**
  - ColorOS 16：root 只读快照明文 SQLite，直接解析，不做多余解密。
  - ColorOS 17：检测 SQLCipher 后，以 `com.oplus.aimemory` UID 调用 Android Keystore 解出 DEK，再用 SQLCipher 导出明文库后解析。
  - 支持记忆、合集、标签、账单、待办/日程、取件码、地址、实体、洞察、截图与附件；可选择不提取媒体。
- **本地资料库与 Material 3 界面**
  - Jetpack Compose + 官方 Material 3 组件，支持动态取色与深浅主题。
  - 首页概览、提取进度、记忆搜索、合集筛选、详情查看与媒体预览。
- **加密迁移**
  - 导出 `.memory`：PBKDF2-HMAC-SHA256（600,000 次）+ AES-256-GCM 分块认证加密。
  - 支持合并/替换导入、无媒体备份、错误密码与篡改拒绝、媒体 SHA-256 校验、ZIP 路径安全校验。
- **只读 MCP 服务**
  - Streamable HTTP `POST /mcp`，兼容 Claude / ChatGPT 等远程 MCP 客户端。
  - OAuth 2.1 + PKCE `S256`、动态客户端注册、授权码/刷新令牌/撤销、resource 绑定与手机端确认。
  - 静态配对 Token（适合自定义 Header 客户端），由 Android Keystore 加密保存，可停用/撤销。
  - 8 个只读工具；`memories.basic`、`memories.sensitive`、`memories.media` 分 scope 输出；最近 1,500 条访问审计。
- **Android SDK / ContentProvider**
  - 独立 `:sdk` AAR、`MemoryConnect` 公开 API、只读 ContentProvider。
  - 运行时授权页；包名 + APK 签名证书 SHA-256 强绑定；每次调用重新校验，支持撤销。
  - 附带可安装的示例 App，演示申请授权、搜索、合集与媒体读取。

## 稳定性

- `AppGraph` 使用惰性初始化，兼容 ContentProvider 早于 `Application.onCreate()` 执行的 Android 启动顺序，避免首次打开应用时崩溃。

## 发布文件

| 文件 | 说明 |
|---|---|
| `memory-connect-0.1.0-release.apk` | Memory Connect 主应用 |
| `memory-connect-sample-0.1.0-release.apk` | SDK 集成示例应用 |
| `memory-connect-sdk-0.1.0.aar` | 第三方 App 使用的只读 SDK |
| `SHA256SUMS.txt` | 上述文件 SHA-256 校验值 |

## 已验证

- 41 个 JVM 测试通过：`app` 35 个、`sdk` 6 个。
  - 覆盖加密/解密与异常输入、归档 ZIP 安全、媒体校验、ColorOS 解析、Pairing/OAuth/scope/resource 隔离、MCP 2025/2026 协议约束、真实 Ktor loopback HTTP 请求、SDK/ContentProvider 授权与撤销，以及 OAuth 端到端流程。
- debug / release APK、示例 APK、SDK AAR 与 Android instrumentation 测试源码编译通过。
- Release APK、示例 APK 与 AAR 使用发布密钥签名，并通过 `apksigner` / AAR 内容检查。
- 在 OnePlus PHU110（ColorOS 16 / Android 16，KernelSU root）上完成主应用与示例应用 release APK 的 `su` 静默安装和冷启动；主应用首页渲染及首页 / 记忆 / 共享 / 迁移 / 设置五个主标签切换正常，应用进程保持运行且无崩溃日志。

## 验证范围与已知限制

- 本版本真机验证范围为安装、启动与主导航，未执行 ColorOS 小布数据库的实际提取、MCP 实际连接或示例 App 授权联调。
- **ColorOS 17 路径属于兼容实现，尚无 ColorOS 17 真机验证**；如果系统改变 Keystore 封装、表结构或 SQLCipher 参数，可能需要更新适配。
- 不提供免 root 提取，也不支持 ColorOS 以外的厂商。
- MCP 服务器提供 JSON 响应与 Streamable HTTP `POST`，不提供独立 SSE `GET /mcp` 流。
- 跨公网访问需自行配置 HTTPS 反向代理或私有隧道；应用不提供云端中继。
- Claude、ChatGPT 的远程 MCP 菜单、套餐与区域可用性由对应产品决定。

## 安全提示

- 提取结果包含账单、地址、截图等高度敏感信息，请只在可信设备上使用。
- `.memory` 密码不会上传或保存；忘记密码无法恢复。
- 不要公开 Token、二维码、原始数据库、密码或未脱敏日志。
- 漏洞请通过仓库 Security Advisory 私下报告，详见 [SECURITY.md](../SECURITY.md)。

完整接入说明见 [README](../README.md)、[MCP 指南](MCP.md)、[SDK 指南](SDK.md) 和 [ColorOS 适配说明](COLOROS.md)。
