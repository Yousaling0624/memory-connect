# 安全策略

## 报告漏洞

请不要在公开 Issue 中披露可利用细节、真实 Token、密码、数据库或含个人信息的截图。请通过 GitHub 仓库的 **Security → Report a vulnerability** 私下提交报告，并尽量包含：

- 受影响版本与 Android / ColorOS 版本；
- 复现步骤与影响范围；
- 相关日志或最小化、脱敏后的测试数据。

## 安全目标

Memory Connect 尝试保证：

- 第三方 App 只能读取用户在 Memory Connect 中逐项批准的数据；
- App 授权同时绑定调用方包名与 APK 签名证书 SHA-256，重打包应用无法继承原授权；
- MCP 客户端只能读取其 Token 所带 scope 允许的数据；
- MCP 写入、删除与修改操作不存在；所有数据接口均为只读；
- `.memory` 备份在密码正确且文件完整时才导入，篡改、截断、路径穿越、重复 ZIP 条目或伪装 SQLite 会被拒绝；
- 配对 Token 不明文落盘，OAuth 授权码、访问令牌与刷新令牌只保存哈希；
- OAuth 使用 PKCE S256、state 透传、回调地址白名单、resource / audience 绑定与可撤销的短期访问令牌。

## 信任边界与不在防护范围内的情况

Memory Connect **不能**防御：

- 已 root、被恶意系统组件控制或已解锁并被物理控制的手机；
- 拥有设备解锁能力并可直接读取应用私有目录的攻击者；
- 用户主动授予高敏感 scope 或主动分享 Token / 备份密码后，可信客户端的滥用；
- 用户把 HTTP 端口直接暴露到公网且未使用 HTTPS 的中间人攻击；
- ColorOS、小布或 Android Keystore 实现自身的漏洞；
- 第三方 AI 助手在其服务器上保存、处理或训练数据的行为。

## 关键控制

### 本地数据

- Android 云备份与设备迁移被关闭。
- 资料库位于应用私有目录；Android 系统沙箱是第一层访问控制。
- 配对 Token 额外使用 Android Keystore 中不可导出的 AES-256-GCM 密钥包裹。
- 解析后的工作快照在提取/导入结束后删除。

### 归档

- 先以 PBKDF2-HMAC-SHA256（600,000 次迭代、32 字节随机盐）派生独立的 AES 与 HMAC 密钥。
- 文件头由 HMAC-SHA256 认证；正文以 1 MiB 分块 AES-256-GCM 加密，分块序号、末块标记和文件头作为 AAD。
- 解密在导入前完成，并对 ZIP 条目白名单、重复条目、目录、反斜杠、路径穿越、数量、单文件与总大小、SHA-256 进行校验。
- 密码错误或完整性失败不会修改现有资料库。

### MCP

- 默认仅监听端口 `8765`；可关闭局域网监听。
- `Origin` 白名单校验用于拒绝浏览器跨站请求；请求体与 OAuth 请求体有大小上限。
- 只返回当前 scope 允许的字段；敏感数据集与媒体分别要求 `memories.sensitive` 与 `memories.media`。
- OAuth 动态注册、待授权请求与旧协议会话都有数量/过期上限。
- 配对 Token 可在应用内停用或撤销；OAuth 客户端可在应用内整体停用或撤销。

### 第三方 App

- 授权请求的调用方包名与签名由 `Binder.getCallingUid()` 和 PackageManager 在服务端重新识别，不信任客户端自报信息。
- 每次读取都实时检查授权状态、包名与签名，不缓存永久权限。
- ContentProvider 的 `query/insert/update/delete` 不提供数据访问；读取只走显式 `call` 方法与只读 `openFile` 媒体 URI。

## 已知限制

- **ColorOS 17 兼容路径尚未在真机验证**。在获得真机数据库与 Keystore 样本前，不应把它视为与 ColorOS 16 同等成熟。
- MCP 服务器本身提供 HTTP；除 loopback 外的部署应置于 HTTPS 反向代理、WireGuard / Tailscale 等受信隧道之后。
- 当前 release 未开启 R8 混淆/收缩，代码可读性较高；安全边界依赖上述协议与权限控制，而不是代码隐藏。
- 依赖库漏洞会影响应用安全性；发布前请使用最新稳定依赖并按需重建。

## 支持版本

安全修复只针对最新 GitHub Release。发现严重问题时会发布新的版本与安全说明。
