package com.memory.connect.mcp

import android.util.Base64
import com.memory.connect.BuildConfig
import com.memory.connect.access.AccessRepository
import com.memory.connect.access.AuthPrincipal
import com.memory.connect.data.LibraryRepository
import com.memory.connect.sdk.ApiMediaRef
import com.memory.connect.sdk.CollectionListDto
import com.memory.connect.sdk.DatasetPageDto
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.sdk.MemoryPageDto
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.sdk.MemoryContract
import com.memory.connect.sdk.filteredFor
import com.memory.connect.util.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

data class McpRpcOutcome(
    val response: JsonObject?,
    val isNotification: Boolean = false,
    val httpStatus: Int = 200,
)

private class ToolParamException(message: String) : Exception(message)

class McpProtocolHandler(
    private val library: LibraryRepository,
    private val access: AccessRepository,
) {
    fun handle(
        principal: AuthPrincipal,
        request: JsonObject,
        modern: Boolean,
        legacyVersion: String? = null,
    ): McpRpcOutcome {
        val hasId = request.containsKey("id")
        val id = request["id"] ?: JsonNull
        val method = request["method"]?.let { (it as? JsonPrimitive)?.contentOrNull }
        val jsonrpc = request["jsonrpc"]?.let { (it as? JsonPrimitive)?.contentOrNull }
        if (jsonrpc != "2.0" || method == null) {
            return rpcError(id, -32600, "Invalid JSON-RPC request")
        }
        if (!hasId) {
            return McpRpcOutcome(response = null, isNotification = true)
        }
        val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())
        return try {
            val result = when (method) {
                "server/discover" -> {
                    if (!modern) throw RpcMethodNotFoundException()
                    buildJsonObject {
                        put("supportedVersions", buildJsonArray { add(JsonPrimitive(MODERN_VERSION)) })
                        put("capabilities", buildJsonObject {
                            put("tools", JsonObject(emptyMap()))
                        })
                        put("instructions", INSTRUCTIONS)
                        put("ttlMs", 3_600_000)
                        put("cacheScope", "public")
                    }
                }
                "initialize" -> {
                    if (modern) throw RpcMethodNotFoundException()
                    val requested = params["protocolVersion"]?.let { (it as? JsonPrimitive)?.contentOrNull }
                    val negotiated = if (requested in LEGACY_VERSIONS) requested!! else LEGACY_LATEST
                    buildJsonObject {
                        put("protocolVersion", negotiated)
                        put("capabilities", buildJsonObject {
                            put("tools", buildJsonObject { put("listChanged", false) })
                        })
                        put("serverInfo", serverInfo())
                        put("instructions", INSTRUCTIONS)
                    }
                }
                "ping" -> JsonObject(emptyMap())
                "tools/list" -> buildJsonObject {
                    put("tools", toolDefinitions())
                    if (modern) {
                        put("ttlMs", 60_000)
                        put("cacheScope", "public")
                    }
                }
                "tools/call" -> callTool(principal, params, modern)
                else -> throw RpcMethodNotFoundException()
            }
            val body = if (modern) {
                JsonObject(
                    result + mapOf(
                        "resultType" to JsonPrimitive("complete"),
                        "_meta" to buildJsonObject {
                            put("io.modelcontextprotocol/serverInfo", serverInfo())
                        },
                    ),
                )
            } else {
                result
            }
            McpRpcOutcome(
                response = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("result", body)
                },
            )
        } catch (_: RpcMethodNotFoundException) {
            rpcError(
                id = id,
                code = -32601,
                message = "Method not found: $method",
                httpStatus = if (modern) 404 else 200,
            )
        } catch (error: ToolParamException) {
            rpcError(id, -32602, error.message ?: "Invalid params")
        } catch (_: Throwable) {
            rpcError(id, -32603, "Internal error")
        }
    }

    private fun callTool(principal: AuthPrincipal, params: JsonObject, modern: Boolean): JsonObject {
        val name = params["name"]?.let { (it as? JsonPrimitive)?.contentOrNull }
            ?: throw ToolParamException("tools/call requires params.name")
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        return when (name) {
            "search_memories" -> searchMemories(principal, arguments, modern)
            "list_recent_memories" -> listRecent(principal, arguments, modern)
            "get_memory" -> getMemory(principal, arguments, modern)
            "list_collections" -> listCollections(principal, modern)
            "get_collection_memories" -> collectionMemories(principal, arguments, modern)
            "get_memory_stats" -> memoryStats(principal, modern)
            "list_personal_records" -> listPersonalRecords(principal, arguments, modern)
            "get_memory_media" -> getMemoryMedia(principal, arguments, modern)
            else -> throw ToolParamException("Unknown tool: $name")
        }
    }

    private fun searchMemories(principal: AuthPrincipal, args: JsonObject, modern: Boolean): JsonObject {
        val query = args.stringOrNull("query")
        val collectionId = args.stringOrNull("collection_id")
        val from = parseTimeBound(args.stringOrNull("from"), isEnd = false)
        val to = parseTimeBound(args.stringOrNull("to"), isEnd = true)
        val limit = args.intOrDefault("limit", 10).coerceIn(1, 50)
        val offset = args.intOrDefault("offset", 0).coerceAtLeast(0)
        val page = library.searchMemories(
            query = query,
            collectionId = collectionId,
            limit = limit,
            offset = offset,
            scopes = principal.scopes,
            fromTs = from,
            toTs = to,
        )
        log(principal, "search_memories", collectionId, "limit=$limit;offset=$offset", "ok")
        return toolResult(
            payload = AppJson.encodeToJsonElement(MemoryPageDto.serializer(), page) as JsonObject,
            text = "找到 ${page.total} 条匹配记忆，已返回 ${page.items.size} 条。\n${AppJson.encodeToString(MemoryPageDto.serializer(), page)}",
            modern = modern,
        )
    }

    private fun listRecent(principal: AuthPrincipal, args: JsonObject, modern: Boolean): JsonObject {
        val limit = args.intOrDefault("limit", 10).coerceIn(1, 50)
        val offset = args.intOrDefault("offset", 0).coerceAtLeast(0)
        val page = library.searchMemories(
            query = null,
            collectionId = null,
            limit = limit,
            offset = offset,
            scopes = principal.scopes,
        )
        log(principal, "list_recent_memories", null, "limit=$limit;offset=$offset", "ok")
        return toolResult(
            payload = AppJson.encodeToJsonElement(MemoryPageDto.serializer(), page) as JsonObject,
            text = "最近 ${page.items.size} 条记忆（共 ${page.total} 条）。\n${AppJson.encodeToString(MemoryPageDto.serializer(), page)}",
            modern = modern,
        )
    }

    private fun getMemory(principal: AuthPrincipal, args: JsonObject, modern: Boolean): JsonObject {
        val rawId = args.requiredString("memory_id")
        val uid = if (':' in rawId) rawId else "coloros:$rawId"
        val memory = library.getMemory(uid, principal.scopes)
        if (memory == null) {
            log(principal, "get_memory", uid, null, "not_found")
            return toolError("没有找到记忆：$rawId", modern)
        }
        log(principal, "get_memory", uid, null, "ok")
        val payload = buildJsonObject {
            put("memory", AppJson.encodeToJsonElement(MemoryDto.serializer(), memory))
        }
        return toolResult(
            payload = payload,
            text = AppJson.encodeToString(MemoryDto.serializer(), memory),
            modern = modern,
        )
    }

    private fun listCollections(principal: AuthPrincipal, modern: Boolean): JsonObject {
        val collections = library.listCollections()
        log(principal, "list_collections", null, null, "ok")
        val payload = AppJson.encodeToJsonElement(CollectionListDto.serializer(), collections) as JsonObject
        return toolResult(
            payload = payload,
            text = "共有 ${collections.total} 个合集。\n${AppJson.encodeToString(CollectionListDto.serializer(), collections)}",
            modern = modern,
        )
    }

    private fun collectionMemories(principal: AuthPrincipal, args: JsonObject, modern: Boolean): JsonObject {
        val collectionId = args.requiredString("collection_id")
        val limit = args.intOrDefault("limit", 20).coerceIn(1, 50)
        val offset = args.intOrDefault("offset", 0).coerceAtLeast(0)
        val page = library.searchMemories(
            query = null,
            collectionId = collectionId,
            limit = limit,
            offset = offset,
            scopes = principal.scopes,
        )
        log(principal, "get_collection_memories", collectionId, "limit=$limit;offset=$offset", "ok")
        return toolResult(
            payload = AppJson.encodeToJsonElement(MemoryPageDto.serializer(), page) as JsonObject,
            text = "合集内共有 ${page.total} 条记忆，已返回 ${page.items.size} 条。\n${AppJson.encodeToString(MemoryPageDto.serializer(), page)}",
            modern = modern,
        )
    }

    private fun memoryStats(principal: AuthPrincipal, modern: Boolean): JsonObject {
        val stats = library.stats()
        val canReadSensitive = MemoryScope.SENSITIVE in principal.scopes
        val canReadMedia = MemoryScope.MEDIA in principal.scopes
        val payload = buildJsonObject {
            put("memories", stats.memoryCount)
            put("collections", stats.collectionCount)
            if (canReadSensitive) {
                put("memories_with_sensitive_data", stats.sensitiveMemoryCount)
                putJsonObject("datasets") {
                    for ((name, count) in stats.datasetCounts) put(name, count)
                }
            }
            if (canReadMedia) put("media_files", stats.mediaCount)
            put("granted_scopes", buildJsonArray {
                MemoryScope.toWire(principal.scopes).forEach { add(JsonPrimitive(it)) }
            })
        }
        log(principal, "get_memory_stats", null, null, "ok")
        return toolResult(payload, payload.toString(), modern)
    }

    private fun listPersonalRecords(principal: AuthPrincipal, args: JsonObject, modern: Boolean): JsonObject {
        val dataset = args.requiredString("dataset")
        if (dataset !in MemoryContract.DATASETS) {
            throw ToolParamException("dataset 必须是：${MemoryContract.DATASETS.joinToString()}")
        }
        if (MemoryScope.SENSITIVE !in principal.scopes) {
            log(principal, "list_personal_records", dataset, null, "denied")
            return toolError("此客户端未获授权读取敏感信息（memories.sensitive）", modern)
        }
        val limit = args.intOrDefault("limit", 20).coerceIn(1, 100)
        val offset = args.intOrDefault("offset", 0).coerceAtLeast(0)
        val page = library.listDataset(dataset, limit, offset)
        log(principal, "list_personal_records", dataset, "limit=$limit;offset=$offset", "ok")
        val payload = AppJson.encodeToJsonElement(DatasetPageDto.serializer(), page) as JsonObject
        return toolResult(payload, payload.toString(), modern)
    }

    private fun getMemoryMedia(principal: AuthPrincipal, args: JsonObject, modern: Boolean): JsonObject {
        val rawId = args.requiredString("memory_id")
        val uid = if (':' in rawId) rawId else "coloros:$rawId"
        if (MemoryScope.MEDIA !in principal.scopes) {
            log(principal, "get_memory_media", uid, null, "denied")
            return toolError("此客户端未获授权读取媒体文件（memories.media）", modern)
        }
        val memory = library.getMemory(uid, setOf(MemoryScope.BASIC, MemoryScope.MEDIA))
        if (memory == null) {
            log(principal, "get_memory_media", uid, null, "not_found")
            return toolError("没有找到记忆：$rawId", modern)
        }
        val requestedMediaId = args.stringOrNull("media_id")
        val ref: ApiMediaRef? = if (requestedMediaId != null) {
            memory.media.firstOrNull { it.id == requestedMediaId }
        } else {
            memory.screenshot ?: memory.media.firstOrNull()
        }
        if (ref == null) {
            log(principal, "get_memory_media", uid, requestedMediaId, "not_found")
            return toolError("这条记忆没有匹配的媒体文件", modern)
        }
        val row = library.getMediaRow(ref.id)
        val file = row?.let(library::mediaFile)
        if (row == null || file == null) {
            log(principal, "get_memory_media", uid, ref.id, "not_found")
            return toolError("媒体文件不存在", modern)
        }
        if (!row.mimeType.startsWith("image/")) {
            log(principal, "get_memory_media", uid, ref.id, "unsupported")
            return toolError("当前只支持通过 MCP 返回图片类型媒体（${row.mimeType}）", modern)
        }
        if (file.length() > MAX_INLINE_IMAGE_BYTES) {
            log(principal, "get_memory_media", uid, ref.id, "too_large")
            return toolError("图片超过 ${MAX_INLINE_IMAGE_BYTES / (1024 * 1024)} MB，无法直接内联返回", modern)
        }
        val bytes = file.readBytes()
        val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val payload = buildJsonObject {
            put("memory_id", memory.memoryId)
            put("media_id", row.id)
            put("file_name", row.fileName)
            put("mime_type", row.mimeType)
            put("size_bytes", bytes.size)
        }
        log(principal, "get_memory_media", uid, ref.id, "ok")
        return toolResult(
            payload = payload,
            text = "已返回媒体：${row.fileName}（${row.mimeType}，${bytes.size} 字节）",
            modern = modern,
            extraContent = listOf(
                buildJsonObject {
                    put("type", "image")
                    put("data", base64)
                    put("mimeType", row.mimeType)
                },
            ),
        )
    }

    private fun toolResult(
        payload: JsonObject,
        text: String,
        modern: Boolean,
        extraContent: List<JsonObject> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("content", buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", text)
            })
            extraContent.forEach(::add)
        })
        put("structuredContent", payload)
        put("isError", false)
        if (modern) put("resultType", "complete")
    }

    private fun toolError(message: String, modern: Boolean): JsonObject = buildJsonObject {
        put("content", buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", message)
            })
        })
        put("structuredContent", buildJsonObject { put("error", message) })
        put("isError", true)
        if (modern) put("resultType", "complete")
    }

    private fun rpcError(
        id: JsonElement,
        code: Int,
        message: String,
        httpStatus: Int = 200,
    ): McpRpcOutcome =
        McpRpcOutcome(
            response = buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                putJsonObject("error") {
                    put("code", code)
                    put("message", message)
                }
            },
            httpStatus = httpStatus,
        )

    private fun log(
        principal: AuthPrincipal,
        operation: String,
        target: String?,
        detail: String?,
        result: String,
    ) {
        access.logAccess(
            actor = principal.actorKey,
            actorName = principal.client.name,
            operation = operation,
            target = target,
            detail = detail,
            result = result,
        )
    }

    private fun serverInfo(): JsonObject = buildJsonObject {
        put("name", "memory-connect")
        put("title", "Memory Connect")
        put("version", BuildConfig.VERSION_NAME)
    }

    private fun toolDefinitions(): JsonArray = buildJsonArray {
        add(toolDefinition(
            name = "search_memories",
            title = "搜索记忆",
            description = "按关键词、合集与时间范围搜索用户的记忆。只返回当前客户端已获授权的数据范围。",
            properties = buildJsonObject {
                putJsonObject("query") { put("type", "string"); put("description", "关键词；留空可浏览全部") }
                putJsonObject("collection_id") { put("type", "string"); put("description", "可选合集 ID") }
                putJsonObject("from") { put("type", "string"); put("description", "开始时间：ISO-8601 或 yyyy-MM-dd（Asia/Shanghai）") }
                putJsonObject("to") { put("type", "string"); put("description", "结束时间：ISO-8601 或 yyyy-MM-dd（Asia/Shanghai）") }
                putJsonObject("limit") { put("type", "integer"); put("minimum", 1); put("maximum", 50); put("default", 10) }
                putJsonObject("offset") { put("type", "integer"); put("minimum", 0); put("default", 0) }
            },
            required = emptyList(),
        ))
        add(toolDefinition(
            name = "list_recent_memories",
            title = "最近记忆",
            description = "按时间倒序返回最近保存的记忆。",
            properties = buildJsonObject {
                putJsonObject("limit") { put("type", "integer"); put("minimum", 1); put("maximum", 50); put("default", 10) }
                putJsonObject("offset") { put("type", "integer"); put("minimum", 0); put("default", 0) }
            },
        ))
        add(toolDefinition(
            name = "get_memory",
            title = "查看记忆详情",
            description = "通过 memory_id 或完整 uid（如 coloros:xxx）获取一条记忆。",
            properties = buildJsonObject {
                putJsonObject("memory_id") { put("type", "string"); put("description", "memory_id 或 coloros:memory_id") }
            },
            required = listOf("memory_id"),
        ))
        add(toolDefinition(
            name = "list_collections",
            title = "列出合集",
            description = "列出用户的记忆合集、简介、AI 摘要与记忆数量。",
            properties = buildJsonObject {},
        ))
        add(toolDefinition(
            name = "get_collection_memories",
            title = "合集中的记忆",
            description = "分页列出一个合集内的记忆。",
            properties = buildJsonObject {
                putJsonObject("collection_id") { put("type", "string") }
                putJsonObject("limit") { put("type", "integer"); put("minimum", 1); put("maximum", 50); put("default", 20) }
                putJsonObject("offset") { put("type", "integer"); put("minimum", 0); put("default", 0) }
            },
            required = listOf("collection_id"),
        ))
        add(toolDefinition(
            name = "get_memory_stats",
            title = "记忆统计",
            description = "返回记忆、合集、媒体与数据集数量，用于了解资料库规模。",
            properties = buildJsonObject {},
        ))
        add(toolDefinition(
            name = "list_personal_records",
            title = "个人记录",
            description = "读取账单、日程、待办、取件码、地址、实体或洞察记录。需要 memories.sensitive 权限。",
            properties = buildJsonObject {
                putJsonObject("dataset") {
                    put("type", "string")
                    put("enum", buildJsonArray { MemoryContract.DATASETS.forEach { add(JsonPrimitive(it)) } })
                }
                putJsonObject("limit") { put("type", "integer"); put("minimum", 1); put("maximum", 100); put("default", 20) }
                putJsonObject("offset") { put("type", "integer"); put("minimum", 0); put("default", 0) }
            },
            required = listOf("dataset"),
        ))
        add(toolDefinition(
            name = "get_memory_media",
            title = "读取记忆图片",
            description = "返回一条记忆的截图或图片附件（内联图片内容）。需要 memories.media 权限，单张上限 8 MB。",
            properties = buildJsonObject {
                putJsonObject("memory_id") { put("type", "string") }
                putJsonObject("media_id") { put("type", "string"); put("description", "可选；不传默认截图或第一张图片") }
            },
            required = listOf("memory_id"),
        ))
    }

    private fun toolDefinition(
        name: String,
        title: String,
        description: String,
        properties: JsonObject,
        required: List<String> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("title", title)
        put("description", description)
        put("inputSchema", buildJsonObject {
            put("type", "object")
            put("properties", properties)
            if (required.isNotEmpty()) {
                put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
            }
            put("additionalProperties", false)
        })
        put("annotations", buildJsonObject {
            put("title", title)
            put("readOnlyHint", true)
            put("destructiveHint", false)
            put("idempotentHint", true)
            put("openWorldHint", false)
        })
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.contentOrNull?.takeIf { it.isNotBlank() }
    }

    private fun JsonObject.requiredString(key: String): String =
        stringOrNull(key) ?: throw ToolParamException("缺少必填参数：$key")

    private fun JsonObject.intOrDefault(key: String, default: Int): Int {
        val element = this[key] ?: return default
        val primitive = element as? JsonPrimitive ?: throw ToolParamException("$key 必须是整数")
        primitive.intOrNull?.let { return it }
        primitive.contentOrNull?.toIntOrNull()?.let { return it }
        throw ToolParamException("$key 必须是整数")
    }

    private fun parseTimeBound(raw: String?, isEnd: Boolean): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { epoch ->
            return if (epoch < 10_000_000_000L) epoch * 1000 else epoch
        }
        return try {
            Instant.parse(raw).toEpochMilli()
        } catch (_: DateTimeParseException) {
            try {
                OffsetDateTime.parse(raw).toInstant().toEpochMilli()
            } catch (_: DateTimeParseException) {
                try {
                    val dateTime = LocalDateTime.parse(raw, LOCAL_DATE_TIME)
                    dateTime.atZone(SHANGHAI).toInstant().toEpochMilli()
                } catch (_: DateTimeParseException) {
                    try {
                        val date = LocalDate.parse(raw)
                        val time = if (isEnd) date.atTime(23, 59, 59, 999_000_000) else date.atStartOfDay()
                        time.atZone(SHANGHAI).toInstant().toEpochMilli()
                    } catch (_: DateTimeParseException) {
                        throw ToolParamException("无法解析时间：$raw")
                    }
                }
            }
        }
    }

    private class RpcMethodNotFoundException : Exception()

    companion object {
        const val MODERN_VERSION = "2026-07-28"
        const val LEGACY_LATEST = "2025-11-25"
        val LEGACY_VERSIONS = setOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
        const val INSTRUCTIONS =
            "Memory Connect 是用户授权的只读个人记忆服务。只在回答与用户个人经历、偏好、计划相关的问题时检索；" +
                "不要猜测未返回的数据，不要泄露客户端未获授权的数据类别。"
        private const val MAX_INLINE_IMAGE_BYTES = 8L * 1024 * 1024
        private val SHANGHAI: ZoneId = ZoneId.of("Asia/Shanghai")
        private val LOCAL_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}

