package com.memory.connect.sdk

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class ApiMediaRef(
    val id: String,
    val kind: String,
    @SerialName("file_name") val fileName: String,
    @SerialName("mime_type") val mimeType: String,
    @SerialName("size_bytes") val sizeBytes: Long = 0,
    @SerialName("attachment_id") val attachmentId: String? = null,
)

@Serializable
data class MemoryDto(
    val uid: String = "",
    @SerialName("memory_id") val memoryId: String,
    val provider: String = "coloros",
    @SerialName("created_time") val createdTime: String? = null,
    @SerialName("created_ts") val createdTs: Long = 0,
    @SerialName("updated_ts") val updatedTs: Long? = null,
    @SerialName("app_name") val appName: String? = null,
    @SerialName("package_name") val packageName: String? = null,
    @SerialName("scene_name") val sceneName: String? = null,
    @SerialName("data_source") val dataSource: String? = null,
    val summary: String? = null,
    val keywords: List<String> = emptyList(),
    @SerialName("highlight_infos") val highlightInfos: JsonElement? = null,
    @SerialName("data_text") val dataText: String? = null,
    @SerialName("data_text_cleanup") val dataTextCleanup: String? = null,
    val notes: String? = null,
    val deeplink: String? = null,
    val labels: List<String> = emptyList(),
    val collections: List<String> = emptyList(),
    @SerialName("collection_ids") val collectionIds: List<String> = emptyList(),
    @SerialName("card_info") val cardInfo: JsonElement? = null,
    val attachments: List<JsonObject>? = null,
    val addresses: List<JsonObject>? = null,
    val entities: List<JsonElement>? = null,
    val bills: List<JsonObject>? = null,
    val todos: List<JsonObject>? = null,
    @SerialName("pickup_codes") val pickupCodes: List<JsonObject>? = null,
    val screenshot: ApiMediaRef? = null,
    val media: List<ApiMediaRef> = emptyList(),
    @SerialName("has_sensitive") val hasSensitive: Boolean = false,
    @SerialName("has_media") val hasMedia: Boolean = false,
)

@Serializable
data class CollectionDto(
    @SerialName("collection_id") val collectionId: String,
    val provider: String = "coloros",
    val name: String? = null,
    val description: String? = null,
    val summary: String? = null,
    @SerialName("ai_summary") val aiSummary: String? = null,
    @SerialName("created_time") val createdTime: String? = null,
    @SerialName("created_ts") val createdTs: Long? = null,
    @SerialName("updated_time") val updatedTime: String? = null,
    @SerialName("updated_ts") val updatedTs: Long? = null,
    @SerialName("memory_count") val memoryCount: Int = 0,
    @SerialName("memory_ids") val memoryIds: List<String> = emptyList(),
    val labels: JsonElement? = null,
)

@Serializable
data class MemoryPageDto(
    val items: List<MemoryDto>,
    val total: Int,
    val limit: Int,
    val offset: Int,
)

@Serializable
data class CollectionListDto(
    val collections: List<CollectionDto>,
    val total: Int,
)

@Serializable
data class DatasetPageDto(
    val dataset: String,
    val items: List<JsonElement>,
    val total: Int,
    val limit: Int,
    val offset: Int,
)

@Serializable
data class GrantDto(
    @SerialName("package_name") val packageName: String,
    @SerialName("client_name") val clientName: String,
    val scopes: List<String>,
    @SerialName("granted_at") val grantedAt: Long,
    @SerialName("last_used_at") val lastUsedAt: Long? = null,
    @SerialName("cert_sha256") val certSha256: String,
)

@Serializable
data class AccessResult(
    val granted: Boolean,
    val scopes: List<String>,
)

@Serializable
data class ArchiveDataDto(
    val version: Int = 1,
    @SerialName("exported_at") val exportedAt: Long,
    @SerialName("app_version") val appVersion: String,
    val memories: List<MemoryDto>,
    val collections: List<CollectionDto>,
    val datasets: Map<String, JsonArray> = emptyMap(),
)

