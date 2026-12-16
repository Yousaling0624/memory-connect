# SDK 与 ContentProvider 接入指南

Memory Connect 为其他 Android 应用提供只读访问能力，包括：

- 独立的 Kotlin/Android SDK AAR（包名 `com.memory.connect.sdk`）；
- 导出的只读 ContentProvider（authority：`com.memory.connect.provider`）；
- 系统授权页与包名 + APK 签名证书绑定。

SDK 不包含任何网络库，也不直接读取 Memory Connect 的私有数据库；它只通过公开 ContentProvider 接口向授权服务发起请求。

## 1. 构建环境

SDK AAR 使用与主应用相同的工具链编译：

- JDK 25
- Kotlin `2.4.20`
- Android `compileSdk 37` / minor `37.1`、`minSdk 26`

由于字节码目标为 JVM 25，接入工程也应使用 JDK 25 及兼容的 Android Gradle Plugin。AAR 本身不打包以下传递依赖，使用本地 AAR 文件时需在调用方显式加入：

```kotlin
dependencies {
    implementation(files("libs/memory-connect-sdk-0.1.0.aar"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
}
```

如果在同一个 Gradle 多模块工程中从源码引用：

```kotlin
dependencies {
    implementation(project(":sdk"))
}
```

SDK 自带 consumer ProGuard 规则，会保留 `com.memory.connect.sdk.**` 的序列化模型。

## 2. 声明可见性

Android 11 及以上在调用 `MemoryConnect.isInstalled(context)` 前，需要在调用方 `AndroidManifest.xml` 中声明：

```xml
<queries>
    <package android:name="com.memory.connect" />
</queries>
```

不调用 `isInstalled` 时，直接通过 ContentProvider 发起授权或读取通常仍可工作，但建议保留该声明。

## 3. 快速开始

### 3.1 发起授权

```kotlin
class MyActivity : ComponentActivity() {
    private val accessLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val access = MemoryConnect.parseAccessResult(result.resultCode, result.data)
        if (access?.granted == true) {
            // 可以读取，实际权限范围为 access.scopes
        } else {
            // 用户拒绝或授权请求失效
        }
    }

    private fun requestAccess() {
        lifecycleScope.launch {
            val intent = withContext(Dispatchers.IO) {
                MemoryConnect.buildAccessRequestIntent(
                    context = this@MyActivity,
                    requestedScopes = setOf(
                        MemoryScope.BASIC,
                        MemoryScope.SENSITIVE,
                        MemoryScope.MEDIA,
                    ),
                    clientName = "我的应用",
                )
            }
            accessLauncher.launch(intent)
        }
    }
}
```

`buildAccessRequestIntent` 会先通过 `ContentProvider.call` 在本机登记请求。Memory Connect 使用 `Binder.getCallingUid()` 识别真实调用方包名，并读取该包名的 APK 签名证书 SHA-256；这些值不会采用调用方传入的任何自报参数。

授权页中基础记忆始终包含；用户可分别关闭敏感记录和媒体。返回的 `AccessResult.scopes` 是实际批准的范围。授权请求 10 分钟过期，最多保留 64 条待处理请求。

### 3.2 检查授权与读取数据

```kotlin
lifecycleScope.launch {
    val grant = MemoryConnect.getGrant(this@MyActivity)
    if (grant == null) {
        // 尚未授权或已被撤销
        return@launch
    }

    val page = MemoryConnect.searchMemories(
        context = this@MyActivity,
        query = "旅行",
        limit = 20,
        offset = 0,
    )
    page.items.forEach { memory ->
        Log.d("MyApp", "${memory.summary} · ${memory.createdTime}")
    }

    val detail = MemoryConnect.getMemory(
        context = this@MyActivity,
        uid = page.items.first().uid,
    )
    detail?.screenshot?.let { screenshot ->
        val bytes = MemoryConnect.openMedia(this@MyActivity, screenshot.id)
            .use { it.readBytes() }
        // 自行显示或保存 bytes
    }
}
```

所有挂起函数内部自动切到 `Dispatchers.IO`。未授权、授权撤销或 scope 不足时会抛出 `SecurityException`；其他协议错误抛出 `MemoryException`，可通过 `code` 获取错误码。

## 4. 公开 API

`object com.memory.connect.sdk.MemoryConnect`：

| API | 说明 |
|---|---|
| `isInstalled(context): Boolean` | 检查 `com.memory.connect` 是否已安装 |
| `callerCertificateSha256(context): String` | 读取当前应用签名证书的 SHA-256 十六进制指纹 |
| `buildAccessRequestIntent(context, requestedScopes, clientName?)` | 创建本机授权请求并返回待启动的 Intent；会执行一次同步 Provider 调用，建议在 IO 线程调用 |
| `parseAccessResult(resultCode, data): AccessResult?` | 解析授权页结果 |
| `suspend getGrant(context): GrantDto?` | 查询当前调用方有效授权；未授权返回 `null` |
| `suspend searchMemories(context, query?, collectionId?, limit, offset): MemoryPageDto` | 按基础文本字段搜索或浏览；`limit` 限制为 1–100 |
| `suspend getMemory(context, uid): MemoryDto?` | 按 `uid`（例如 `coloros:xxx`）读取记忆详情并按 scope 裁剪字段 |
| `suspend listCollections(context): CollectionListDto` | 列出所有合集 |
| `suspend listRecords(context, dataset, limit, offset): DatasetPageDto` | 读取敏感结构化数据集；`limit` 限制为 1–200 |
| `suspend openMedia(context, mediaId): InputStream` | 打开已授权媒体文件的只读流 |

`MemoryScope`：

| 值 | wire name | 含义 |
|---|---|---|
| `BASIC` | `memories.basic` | 摘要、原文、时间、来源、关键词、标签、合集、统计；始终包含 |
| `SENSITIVE` | `memories.sensitive` | `cardInfo`、`attachments`、`addresses`、`entities`、`bills`、`todos`、`pickupCodes` 与敏感数据集 |
| `MEDIA` | `memories.media` | `screenshot`、`media` 引用与媒体文件流 |

允许的数据集名称定义于 `MemoryContract.DATASETS`：

- `bills`
- `schedule_todos`
- `pickup_codes`
- `memory_address`
- `entities`
- `insight_record`

`labels` 与附件索引可从归档数据或记忆详情中的 `labels` / `attachments` 获取，不作为公开的独立记录数据集暴露。

主要 DTO：

- `MemoryDto`：`uid`、`memoryId`、`provider`、`createdTime`、`createdTs`、`appName`、`summary`、`keywords`、`dataText`、`notes`、`labels`、`collections`、`collectionIds`、可选敏感字段与媒体引用等；
- `CollectionDto`：合集 ID、名称、描述、摘要、AI 摘要、时间、`memoryCount` 与 `memoryIds`；
- `ApiMediaRef`：媒体 ID、类型、文件名、MIME、大小与附件 ID；
- `GrantDto`：调用方包名、名称、scope、授权时间、最近使用时间与证书指纹；
- `MemoryPageDto` / `DatasetPageDto` / `CollectionListDto`：分页与列表响应。

敏感字段在无 `memories.sensitive` 时会被置空；截图与媒体引用在无 `memories.media` 时会被置空。`hasSensitive` 与 `hasMedia` 布尔标记可能保留，用于让调用方知道是否存在未获授权的内容，但不会暴露其内容。搜索只覆盖基础文本字段，不检索被隐藏的账单、地址、媒体等敏感字段。

## 5. ContentProvider 接口

ContentProvider 的 authority 为：

```text
com.memory.connect.provider
```

### `call` 方法

基础 URI 为 `content://com.memory.connect.provider`，通过 `ContentResolver.call(uri, method, arg, extras)` 调用：

| method | extras | 返回 |
|---|---|---|
| `create_access_request` | `client_name`（String）、`requested_scopes`（StringArrayList） | `request_id` |
| `get_grant` | 无 | `found`、`json`（`GrantDto`） |
| `search_memories` | `query`、`collection_id`、`limit`、`offset` | `json`（`MemoryPageDto`） |
| `get_memory` | `memory_uid` | `found`、`json`（`MemoryDto`） |
| `list_collections` | 无 | `json`（`CollectionListDto`） |
| `list_records` | `dataset`、`limit`、`offset` | `json`（`DatasetPageDto`） |

失败时返回包含 `error_code` 与 `error` 的 Bundle。常见错误码：

| 错误码 | 含义 |
|---|---|
| `no_grant` | 调用方尚无有效授权 |
| `permission_denied` | 已授权但缺少所需 scope |
| `invalid_caller` | 无法识别 UID / 包名 / 签名 |
| `invalid_argument` | scope 或数据集参数无效 |
| `unknown_method` | 不支持的 Provider 方法 |
| `media_not_found` | 媒体 ID 不存在或文件缺失 |

`query`、`insert`、`update`、`delete` 均不提供数据读取或写入能力并会抛出 `UnsupportedOperationException`。

### 媒体读取

只允许只读模式 `"r"`：

```text
content://com.memory.connect.provider/media/<mediaId>
```

调用方必须已授权 `memories.media`。`getType` 当前返回 `null`，媒体类型以 `ApiMediaRef.mimeType` 或 `MemoryDto` 中的引用为准。

## 6. 授权与安全模型

- 每次调用都通过 `Binder.getCallingUid()` 获取 UID，再映射到包名并读取 APK 当前签名证书。
- 授权记录以 `(packageName, certSha256)` 唯一绑定，且只对 `kind=app` 生效。
- 用同一签名密钥升级应用后授权继续有效；换签名证书会被视为新应用并重新要求用户批准。
- 调用方可在任意时刻被用户在 **Memory Connect → 共享 → 应用授权** 停用或撤销；后续读取立即失败。
- 只有 ContentProvider 的 `call` 和只读 `openFile` 暴露能力；没有写入 API。

## 7. 示例应用

仓库的 `sample/` 是完整示例，演示：

1. 检查 Memory Connect 是否安装；
2. 申请 `BASIC + SENSITIVE + MEDIA` 范围并解析用户实际授予结果；
3. 搜索记忆、查看详情、列出合集；
4. 打开第一条含媒体的记忆并读取字节数；
5. 撤销授权后验证查询立即被拒绝。

Release 页面提供已签名的示例 APK，可直接与主应用一起安装测试。
