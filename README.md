# Memory Connect

> 你的记忆，由你连接。

Memory Connect 是一个本地优先、只读优先的个人记忆迁移与共享工具。它从 ColorOS「小布记忆」提取用户自己的数据，用密码加密后迁移到另一台手机，再通过受控的 MCP 服务、官方 Android SDK 和 ContentProvider 开放给 Claude、ChatGPT 等 AI 助手或其他应用。

目标很直接：**让记忆属于用户，而不是被绑定在某台手机或某个厂商的 AI 助手里。**

[下载 v0.1.1](https://github.com/Yousaling0624/memory-connect/releases/tag/v0.1.1) · [MCP 接入](docs/MCP.md) · [SDK 接入](docs/SDK.md) · [ColorOS 适配](docs/COLOROS.md) · [架构说明](docs/ARCHITECTURE.md)

## 功能

- **ColorOS 小布记忆提取**：通过 root 只读快照 `com.oplus.aimemory` 的 `ai_memory` 数据库与媒体目录。
- **按版本处理数据库**：ColorOS 16 明文 SQLite 直接解析；SQLCipher 数据库走 Keystore DEK + SQLCipher 解密兼容路径。
- **记忆浏览**：查看记忆摘要、原文、合集、标签、账单、待办、取件码、地址、实体、洞察与图片。
- **结构化记录速览**：在首页快捷入口和「记忆」页直接查看账单、待办与取件码，支持复制取件码、查看完整字段与关联记忆。
- **定时增量同步**：可在设置中按 15 分钟到 24 小时启用周期同步；按 UID 只写入新增或变化的记忆，并同步删除小布端已经删除的记忆、合集、结构化记录与媒体。
- **端到端密码备份**：导出 `.memory` 加密文件，可在另一台安装 Memory Connect 的手机上合并或替换导入；错误密码、截断或篡改文件会被拒绝。
- **只读 MCP 服务**：Streamable HTTP `POST /mcp`，支持 OAuth 2.1 + PKCE 动态客户端注册，也支持适合静态请求头客户端的配对 Token。
- **第三方 App 只读接入**：提供独立 Android SDK AAR、公开 ContentProvider API、运行时授权页与按包名 + APK 签名绑定的权限控制。
- **最小权限范围**：`memories.basic` 为基础范围；`memories.sensitive` 与 `memories.media` 需用户单独批准并可随时撤销。
- **本地可审计**：仅保存最近 1,500 条访问记录，记录调用方、操作、目标 ID 与结果，不记录搜索词或正文。
- **Material 3**：界面使用 Jetpack Compose 与官方 Material 3 组件，支持动态取色和深色主题。

## 当前支持范围

| 系统 / 能力 | 状态 |
|---|---|
| ColorOS 16 明文 `ai_memory` 数据库（root） | 已实现；已修复应用隔离挂载命名空间导致的目录不可见问题（`su -M`），真机快照与真实数据库解析回归通过 |
| ColorOS 17 SQLCipher + Android Keystore（root） | 已实现兼容路径；**缺少 ColorOS 17 真机，发布前尚未真机验证** |
| 免 root 提取 | 不提供 |
| `.memory` 加密导出 / 导入 | 已实现并测试 |
| MCP（OAuth + 配对 Token） | 已实现；Ktor 本机 HTTP 端到端测试通过 |
| SDK AAR / ContentProvider | 已实现；示例应用与 instrumentation 测试可编译 |

### v0.1.0 验证说明

- 41 个 JVM 测试通过：其中 `app` 35 个、`sdk` 6 个，覆盖归档加密、ColorOS 解析、授权模型、SDK/ContentProvider 集成、MCP/OAuth 环回请求、备份安全校验等。
- debug / release APK、示例 APK、SDK AAR 与 Android instrumentation 测试源码编译通过；发布产物使用发布密钥签名。
- 在 OnePlus PHU110（ColorOS 16 / Android 16，KernelSU root）上完成 release APK 的 `su` 静默安装、冷启动、首页渲染及 5 个主标签切换验证，无崩溃。
- 本版本真机验证未覆盖小布数据库实际提取、MCP 实际连接和示例 App 联调；ColorOS 17 兼容路径仍缺真机验证。详见 [Release Notes](docs/release-notes-v0.1.0.md)。

## 使用流程

1. 安装发布页中的 `memory-connect-0.1.1-arm64-v8a.apk`（仓库未配置签名密钥时，产物文件名带 `-unsigned` 后缀）。
2. 打开首页的「提取 ColorOS 小布记忆」，在 KernelSU / Magisk 弹窗中授予 root；保持手机解锁。
3. 提取后可在「记忆」中搜索、筛选合集和查看详情；也可在首页「快捷查看」或「记忆」页顶部筛选直接查看账单、待办与取件码。
4. 如需持续保持最新，在「设置」开启「定时增量同步」，选择同步间隔以及是否同步截图与附件；也可以随时点击「立即同步」。
5. 在「迁移」设置密码并导出 `.memory`；在另一台手机的「迁移」中选择该文件导入。
6. 在「共享」启动 MCP 服务，按 [MCP 接入指南](docs/MCP.md) 连接 AI 助手；第三方 Android App 按 [SDK 接入指南](docs/SDK.md) 集成。

## 构建

要求：

- JDK 25
- Android SDK Platform `37.1` 与 Build Tools `37.0.0`
- 仓库自带的 Gradle Wrapper（Gradle 9.6.0）
- 主要技术栈：Jetpack Compose、Material 3、Kotlin 2.4.20、AGP 9.5.3、Ktor 3.6.2、SQLCipher 4.22.0

```powershell
$env:JAVA_HOME = "C:\path\to\jdk-25"
$env:ANDROID_HOME = "C:\path\to\android-sdk"
.\gradlew.bat :sdk:testDebugUnitTest :app:testDebugUnitTest `
  :app:assembleDebug :sample:assembleDebug :sdk:assembleRelease --console=plain
```

运行全部 JVM 测试与 SDK/示例构建：

```powershell
.\gradlew.bat :sdk:testDebugUnitTest :app:testDebugUnitTest `
  :app:assembleDebug :sample:assembleDebug :sdk:assembleRelease --console=plain
```

### 真机调试（debug 包）

调试用 debug 包在 root 真机上**通过 `su` 安装**，不走普通 `adb install`：

1. 构建 debug 包：

   ```powershell
   .\gradlew.bat :app:assembleDebug --console=plain
   ```

2. 推送到手机临时目录，并通过 `su` 静默安装覆盖（debug 包同样按 ABI 拆分，这里以 `arm64-v8a` 为例）：

   ```powershell
   adb push app\build\outputs\apk\debug\app-arm64-v8a-debug.apk /data/local/tmp/memory-connect-debug.apk
   adb shell "su -c 'pm install -r /data/local/tmp/memory-connect-debug.apk'"
   ```

   也可以直接在手机上的 root 终端（KernelSU / Magisk）执行：

   ```sh
   su -c 'pm install -r /data/local/tmp/memory-connect-debug.apk'
   ```

安装后可用 `adb shell am start -n com.memory.connect/.MainActivity` 启动应用。

有真机时运行 instrumentation 测试：

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest --console=plain
```

### Release 签名

发布构建从环境变量或仓库根目录的 `keystore.properties` 读取签名信息；不存在时构建未签名 release，不会硬编码任何密钥。

```powershell
$env:MEMORY_RELEASE_STORE_FILE = "C:/secure/memory-release.jks"
$env:MEMORY_RELEASE_STORE_PASSWORD = "..."
$env:MEMORY_RELEASE_KEY_ALIAS = "memory-release"
$env:MEMORY_RELEASE_KEY_PASSWORD = "..."
.\gradlew.bat :app:assembleRelease :sample:assembleRelease :sdk:assembleRelease --console=plain
```

`keystore.properties` 可使用 `storeFile`、`storePassword`、`keyAlias`、`keyPassword` 四个字段。该文件与所有 `*.jks` 已被 `.gitignore` 排除，请勿提交到版本库。

主应用会把 release APK 拆分为 `arm64-v8a`、`armeabi-v7a` 和 `x86_64` 三个独立架构包，不再生成包含全部架构的 universal APK。示例 App 与 SDK 不包含原生库，仍各生成一个通用产物。

### GitHub Actions

推送到 `main`、提交 Pull Request 或推送 `v*` 标签时，[Android CI](.github/workflows/android.yml) 会运行 JVM 测试并构建三个 ABI 的主应用 APK、示例 APK、SDK AAR 与 SHA-256 清单；三个 ABI 分别作为独立的 Actions artifact 上传。

推送 `v*` 标签（如 `v0.1.1`）时，构建成功后会**自动创建或更新对应的 GitHub Release**，上传各 ABI APK、示例 APK、SDK AAR 与 `SHA256SUMS.txt`；带 `-` 的标签（如 `v0.2.0-beta.1`）会自动标记为预发布。发布新版本时只需同步更新 `app/build.gradle.kts` 中的 `versionCode` / `versionName` 并推送对应 tag。

如需让 CI 生成已签名 APK，请配置 `MEMORY_RELEASE_STORE_BASE64`（JKS 文件的 Base64）、`MEMORY_RELEASE_STORE_PASSWORD`、`MEMORY_RELEASE_KEY_ALIAS` 和 `MEMORY_RELEASE_KEY_PASSWORD` 四个仓库 Secrets。未配置时 CI 仍会成功构建，但产物文件名带 `-unsigned`。

## 仓库结构

| 路径 | 说明 |
|---|---|
| `app/` | Memory Connect Android 应用 |
| `sdk/` | 可独立分发的只读 SDK AAR 与公开数据模型 |
| `sample/` | 演示授权、搜索、合集与媒体读取的示例 App |
| `小布记忆导出助手-sh/` | 原始 root 导出脚本，作为 ColorOS 适配参考保留 |
| `docs/` | MCP、SDK、架构、ColorOS 与发布说明 |

## 安全与隐私

- 应用没有账号系统、遥测、分析 SDK 或云端上传逻辑；数据默认仅保存在应用私有目录。
- 加密备份使用 PBKDF2-HMAC-SHA256（600,000 次迭代）与 AES-256-GCM 分块认证加密，格式见 [架构说明](docs/ARCHITECTURE.md)。
- MCP 默认监听局域网 HTTP 端口 `8765`；跨公网使用必须放在 HTTPS 反向代理或私有隧道之后。配对 Token 由 Android Keystore 加密保存，OAuth 与配对 Token 在数据库中只保存哈希。
- 查看 [隐私说明](PRIVACY.md)、[安全策略](SECURITY.md) 与 [ColorOS 适配说明](docs/COLOROS.md)。

## 已知限制

- 当前只适配 ColorOS / 小布记忆；其他厂商适配器尚不在当前版本范围内。
- 必须由用户主动授予 root；不提供免 root 路径。root 只在手动提取、立即同步或用户开启的定时同步执行时使用。
- 定时同步由 Android `JobScheduler` 调度，实际执行时间可能受省电策略、锁屏状态及 root 授权影响而延迟；同步为只读访问小布数据，并会把本机资料库中小布已不存在的记忆镜像删除。
- ColorOS 17 路径基于 SQLCipher + Keystore 机制实现，仍需要真机数据库样本做最终验证。
- MCP 使用 HTTP JSON 响应；`GET /mcp` 的独立 SSE 流返回 `405`。依赖该传输方式的客户端需要选择支持 Streamable HTTP `POST` 的接入方式。
- ChatGPT / Claude 是否可直接添加远程 MCP 连接器取决于其当前套餐、地区和客户端版本；局域网地址不可达时需自行配置 HTTPS 隧道。
- 本应用与 OPPO、ColorOS、小布、Anthropic、OpenAI 均无关联，也不代表其官方支持。

## 许可证

[Apache License 2.0](LICENSE)
