package com.memory.connect.archive

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class ArchiveManifest(
    val format: Int = 1,
    @SerialName("archive_type") val archiveType: String = "memory-connect",
    @SerialName("created_at") val createdAt: Long,
    @SerialName("app_version") val appVersion: String,
    @SerialName("include_media") val includeMedia: Boolean,
    val media: List<ArchiveMediaEntry> = emptyList(),
    @SerialName("raw_database_included") val rawDatabaseIncluded: Boolean = false,
    val stats: ArchiveStats = ArchiveStats(),
)

@Serializable
data class ArchiveMediaEntry(
    val id: String,
    @SerialName("memory_uid") val memoryUid: String,
    val kind: String,
    @SerialName("zip_path") val zipPath: String,
    @SerialName("file_name") val fileName: String,
    @SerialName("mime_type") val mimeType: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    val sha256: String? = null,
    @SerialName("attachment_id") val attachmentId: String? = null,
)

@Serializable
data class ArchiveStats(
    val memories: Int = 0,
    val collections: Int = 0,
    val media: Int = 0,
    @SerialName("datasets") val datasets: Map<String, Int> = emptyMap(),
)

enum class ArchivePhase {
    PREPARING,
    PACKING,
    ENCRYPTING,
    DECRYPTING,
    VALIDATING,
    IMPORTING,
    DONE,
}

data class ArchiveProgress(
    val phase: ArchivePhase,
    val message: String,
    val fraction: Float? = null,
)

class ArchiveImportException(message: String, cause: Throwable? = null) : Exception(message, cause)

