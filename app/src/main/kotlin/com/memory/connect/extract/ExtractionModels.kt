package com.memory.connect.extract

import com.memory.connect.data.MediaRow
import com.memory.connect.sdk.CollectionDto
import com.memory.connect.sdk.MemoryDto
import kotlinx.serialization.json.JsonElement
import java.io.File

data class ExtractedMedia(
    val row: MediaRow,
    val sourceFile: File,
)

data class ParsedLibrary(
    val memories: List<MemoryDto>,
    val collections: List<CollectionDto>,
    val datasets: Map<String, List<JsonElement>>,
    val media: List<ExtractedMedia>,
)

data class ExtractedLibrary(
    val parsed: ParsedLibrary,
    val rawDatabaseFile: File?,
    val encryptedSource: Boolean,
)

enum class ExtractPhase {
    CHECKING,
    SNAPSHOTTING,
    DECRYPTING,
    PARSING,
    SAVING,
    DONE,
}

data class ExtractProgress(
    val phase: ExtractPhase,
    val message: String,
    val fraction: Float? = null,
)

class ExtractionException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

