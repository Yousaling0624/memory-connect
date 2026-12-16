package com.memory.connect.data

import kotlinx.serialization.Serializable

@Serializable
data class ExtractionMeta(
    val extractedAt: Long,
    val deviceManufacturer: String,
    val deviceModel: String,
    val colorOsVersion: String,
    val xiaobuVersion: String,
    val encryptedSource: Boolean,
    val mediaIncluded: Boolean,
    val memoryCount: Int,
    val collectionCount: Int,
    val mediaCount: Int,
    val rawDatabaseBytes: Long,
)

data class LibraryStats(
    val memoryCount: Int = 0,
    val collectionCount: Int = 0,
    val sensitiveMemoryCount: Int = 0,
    val mediaCount: Int = 0,
    val mediaBytes: Long = 0,
    val datasetCounts: Map<String, Int> = emptyMap(),
    val rawDatabaseBytes: Long = 0,
    val libraryBytes: Long = 0,
    val extractionMeta: ExtractionMeta? = null,
)

data class MediaRow(
    val id: String,
    val memoryUid: String,
    val kind: String,
    val relativePath: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String?,
    val attachmentId: String?,
)

data class ClientRecord(
    val id: String,
    val kind: String,
    val name: String,
    val scopes: List<String>,
    val secretHash: String? = null,
    val secretCipher: String? = null,
    val packageName: String? = null,
    val certSha256: String? = null,
    val enabled: Boolean = true,
    val createdAt: Long,
    val lastUsedAt: Long? = null,
    val configJson: String? = null,
)

data class OAuthPendingRecord(
    val id: String,
    val clientId: String,
    val clientName: String,
    val redirectUri: String,
    val state: String?,
    val codeChallenge: String,
    val scopes: List<String>,
    val resource: String?,
    val status: String,
    val createdAt: Long,
    val expiresAt: Long,
)

data class AccessRequestRecord(
    val id: String,
    val packageName: String,
    val certSha256: String,
    val clientName: String,
    val scopes: List<String>,
    val createdAt: Long,
    val expiresAt: Long,
)

data class AccessLogEntry(
    val id: Long,
    val actor: String,
    val actorName: String,
    val operation: String,
    val target: String?,
    val detail: String?,
    val result: String,
    val createdAt: Long,
)

@Serializable
data class McpConfig(
    val enabled: Boolean = false,
    val port: Int = 8765,
    val allowLan: Boolean = true,
    val publicBaseUrl: String = "",
)

@Serializable
data class PairingTokenConfig(
    val url: String,
    val transport: String = "streamable-http",
    val clientId: String,
    val clientName: String,
    val token: String,
    val scopes: List<String>,
    val authorization: String = "Bearer",
)

enum class ImportMode {
    MERGE,
    REPLACE,
    SYNC,
}

@Serializable
data class SyncConfig(
    val enabled: Boolean = false,
    val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    val includeMedia: Boolean = true,
) {
    fun normalized(): SyncConfig = copy(
        intervalMinutes = intervalMinutes.coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES),
    )

    companion object {
        const val MIN_INTERVAL_MINUTES = 15
        const val DEFAULT_INTERVAL_MINUTES = 60
        const val MAX_INTERVAL_MINUTES = 24 * 60
    }
}

@Serializable
data class SyncStatus(
    val lastAttemptAt: Long? = null,
    val lastSuccessAt: Long? = null,
    val lastError: String? = null,
    val lastTrigger: String? = null,
    val memoriesAdded: Int = 0,
    val memoriesUpdated: Int = 0,
    val memoriesDeleted: Int = 0,
    val memoriesUnchanged: Int = 0,
    val collectionsUpdated: Int = 0,
    val datasetsUpdated: Int = 0,
    val mediaAdded: Int = 0,
    val mediaRemoved: Int = 0,
)

data class ImportSummary(
    val memoriesAdded: Int,
    val memoriesUpdated: Int,
    val collections: Int,
    val mediaFiles: Int,
    val datasets: Int,
    val exportedAt: Long?,
    val sourceAppVersion: String?,
    val memoriesDeleted: Int = 0,
    val memoriesUnchanged: Int = 0,
    val collectionsUpdated: Int = 0,
    val datasetsUpdated: Int = 0,
    val mediaAdded: Int = 0,
    val mediaRemoved: Int = 0,
)

