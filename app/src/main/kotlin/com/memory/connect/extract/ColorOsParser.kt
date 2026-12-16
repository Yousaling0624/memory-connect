package com.memory.connect.extract

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import android.util.Log
import com.memory.connect.data.MediaRow
import com.memory.connect.sdk.ApiMediaRef
import com.memory.connect.sdk.CollectionDto
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.util.AppJson
import com.memory.connect.util.formatTimestamp
import com.memory.connect.util.mimeTypeFor
import com.memory.connect.util.sha256Hex
import com.memory.connect.util.sha256File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.io.File

object ColorOsParser {
    private const val PROVIDER = "coloros"

    fun parse(
        database: SQLiteDatabase,
        snapshotMediaDir: File,
        mediaIncluded: Boolean,
    ): ParsedLibrary {
        val collectionsRows = queryRows(database, "collections")
        val activeCollections = collectionsRows.filter { it.isActive("deleted") }
            .sortedBy { it.long("created_time") ?: 0L }
        val labelsById = queryRows(database, "labels").associateBy { it.string("label_id") }
        val collectionsById = activeCollections.associateBy { it.string("collection_id") }

        val collectionsByMemory = linkedMapOf<String, MutableList<String>>()
        for (row in queryRows(database, "collection_memory_cross_ref")) {
            if (!row.isActive("deleted")) continue
            val memoryId = row.string("memory_id") ?: continue
            val collectionId = row.string("collection_id") ?: continue
            if (collectionId in collectionsById) {
                collectionsByMemory.getOrPut(memoryId) { mutableListOf() }.add(collectionId)
            }
        }
        val labelsByMemory = linkedMapOf<String, MutableList<String>>()
        for (row in queryRows(database, "memory_label_cross_ref")) {
            if (!row.isActive("delete")) continue
            val memoryId = row.string("memory_id") ?: continue
            val labelId = row.string("label_id") ?: continue
            if (labelId in labelsById) {
                labelsByMemory.getOrPut(memoryId) { mutableListOf() }.add(labelId)
            }
        }

        val attachmentRows = queryRows(database, "attachments")
        val attachmentsByMemory = attachToMemory(attachmentRows, "associate_memory_id")
        val addressRows = queryRows(database, "memory_address")
        val addressesByMemory = attachToMemory(addressRows, "memory_id")
        val entityRows = queryRows(database, "entities")
        val entitiesByMemory = attachToMemory(entityRows, "associate_memory_id")
        val billRows = queryRows(database, "bills")
        val billsByMemory = attachToMemory(billRows, "associate_memory_id")
        val todoRows = queryRows(database, "schedule_todos")
        val todosByMemory = attachToMemory(todoRows, "associate_memory_id")
        val pickupRows = queryRows(database, "pickup_codes")
        val pickupsByMemory = attachToMemory(pickupRows, "associate_memory_id")

        val mediaRows = mutableListOf<ExtractedMedia>()
        val mediaByMemory = linkedMapOf<String, MutableList<ApiMediaRef>>()
        val screenshotsByMemory = linkedMapOf<String, ApiMediaRef>()
        val attachmentMediaByMemory = linkedMapOf<String, MutableList<ApiMediaRef>>()

        val memories = queryRows(database, "memories", required = true)
            .filter { it.isActive("deleted") }
            .sortedByDescending { it.long("created_time") ?: 0L }
            .mapNotNull { row ->
                val memoryId = row.string("memory_id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val uid = "$PROVIDER:$memoryId"
                val abstract = parseObject(row.string("data_abstract"))
                val screenshotPath = row.string("screenshot").orEmpty()
                val screenshotRef = if (mediaIncluded && screenshotPath.isNotBlank()) {
                    val fileName = screenshotPath.substringAfterLast('/')
                    registerMedia(
                        mediaId = mediaId(uid, "SCREENSHOT", "DataCenter/$fileName", null),
                        memoryUid = uid,
                        kind = "SCREENSHOT",
                        snapshotMediaDir = snapshotMediaDir,
                        preferredSubdir = "DataCenter",
                        fileName = fileName,
                        attachmentId = null,
                        mediaRows = mediaRows,
                    )
                } else {
                    null
                }
                if (screenshotRef != null) screenshotsByMemory[uid] = screenshotRef

                val memoryAttachments = attachmentsByMemory[memoryId].orEmpty().map { attachment ->
                    val raw = LinkedHashMap(attachment)
                    val sourcePath = raw.remove("path")?.toString().orEmpty()
                    raw.remove("local_file")
                    raw.remove("associate_memory_id")
                    val attachmentId = raw["attachment_id"]?.toString()
                    val fileName = sourcePath.substringAfterLast('/')
                    if (mediaIncluded && fileName.isNotBlank()) {
                        val subdir = when {
                            sourcePath.contains("/Attachment/") -> "Attachment"
                            sourcePath.contains("/DataCenter/") -> "DataCenter"
                            File(snapshotMediaDir, "Attachment/$fileName").exists() -> "Attachment"
                            else -> "DataCenter"
                        }
                        val ref = registerMedia(
                            mediaId = mediaId(uid, "ATTACHMENT", "$subdir/$fileName", attachmentId),
                            memoryUid = uid,
                            kind = "ATTACHMENT",
                            snapshotMediaDir = snapshotMediaDir,
                            preferredSubdir = subdir,
                            fileName = fileName,
                            attachmentId = attachmentId,
                            mediaRows = mediaRows,
                        )
                        if (ref != null) {
                            attachmentMediaByMemory.getOrPut(uid) { mutableListOf() }.add(ref)
                        }
                    }
                    raw.toJsonObject()
                }

                val collectionIds = collectionsByMemory[memoryId].orEmpty().distinct()
                val collectionNames = collectionIds.mapNotNull {
                    collectionsById[it]?.string("collection_name")
                }
                val labelIds = labelsByMemory[memoryId].orEmpty().distinct()
                val labelNames = labelIds.mapNotNull { labelsById[it]?.string("label_name") }

                val attachmentsJson = memoryAttachments.ifEmpty { null }
                val addressesJson = addressesByMemory[memoryId].orEmpty()
                    .map { rowWithout(it, "memory_id") }
                    .ifEmpty { null }
                val entitiesJson: List<JsonElement>? = entitiesByMemory[memoryId].orEmpty()
                    .map { entity ->
                        buildJsonObject {
                            put("type", valueToJson(entity["type"]))
                            put("content", valueToJson(entity["content"]))
                            put("poi", valueToJson(entity["poi"]))
                        }
                    }
                    .ifEmpty { null }
                val billsJson = billsByMemory[memoryId].orEmpty()
                    .filter { row ->
                        val status = row.long("status")
                        status == null || status == 0L
                    }
                    .map { rowWithout(it, "associate_memory_id") }
                    .ifEmpty { null }
                val todosJson = todosByMemory[memoryId].orEmpty()
                    .map { rowWithout(it, "associate_memory_id") }
                    .ifEmpty { null }
                val pickupsJson = pickupsByMemory[memoryId].orEmpty()
                    .map { rowWithout(it, "associate_memory_id") }
                    .ifEmpty { null }
                val cardInfo = parseElement(row["card_info"])

                val screenshot = screenshotRef
                val attachmentsMedia = attachmentMediaByMemory[uid].orEmpty().toList()
                val allMedia = listOfNotNull(screenshot) + attachmentsMedia
                mediaByMemory[uid] = allMedia.toMutableList()

                val hasSensitive = attachmentsJson != null || addressesJson != null ||
                    entitiesJson != null || billsJson != null || todosJson != null ||
                    pickupsJson != null || cardInfo != null
                val hasMedia = allMedia.isNotEmpty()

                MemoryDto(
                    uid = uid,
                    memoryId = memoryId,
                    provider = PROVIDER,
                    createdTime = formatTimestamp(row.long("created_time")),
                    createdTs = row.long("created_time") ?: 0L,
                    updatedTs = row.long("update_time"),
                    appName = row.string("app_name"),
                    packageName = row.string("package_name"),
                    sceneName = row.string("scene_name"),
                    dataSource = row.string("data_source"),
                    summary = abstract["summary"].stringOrNull(),
                    keywords = abstract["keywords"].stringList(),
                    highlightInfos = abstract["highlightInfos"],
                    dataText = row.string("data_text"),
                    dataTextCleanup = row.string("data_text_cleanup"),
                    notes = row.string("notes"),
                    deeplink = row.string("deeplink"),
                    labels = labelNames,
                    collections = collectionNames,
                    collectionIds = collectionIds,
                    cardInfo = cardInfo,
                    attachments = attachmentsJson,
                    addresses = addressesJson,
                    entities = entitiesJson,
                    bills = billsJson,
                    todos = todosJson,
                    pickupCodes = pickupsJson,
                    screenshot = screenshot,
                    media = allMedia,
                    hasSensitive = hasSensitive,
                    hasMedia = hasMedia,
                )
            }

        val collections = activeCollections.map { row ->
            val collectionId = row.string("collection_id").orEmpty()
            val memoryIds = collectionsByMemory
                .filterValues { collectionId in it }
                .keys
                .toList()
            CollectionDto(
                collectionId = collectionId,
                provider = PROVIDER,
                name = row.string("collection_name"),
                description = row.string("collection_description"),
                summary = row.string("collection_summary"),
                aiSummary = row.string("collection_ai_summary"),
                createdTime = formatTimestamp(row.long("created_time")),
                createdTs = row.long("created_time"),
                updatedTime = formatTimestamp(row.long("update_time")),
                updatedTs = row.long("update_time"),
                memoryCount = memoryIds.size,
                memoryIds = memoryIds,
                labels = parseElement(row["a2_labels"]),
            )
        }

        val categoryNames = queryRows(database, "bill_category").associate {
            it.string("category_id").orEmpty() to it.string("content")
        }
        val billsDataset = billRows
            .sortedByDescending { it.long("transaction_time") ?: 0L }
            .map { row ->
                val out = LinkedHashMap(row)
                out["transaction_time_str"] = formatTimestamp(row.long("transaction_time"))
                out["create_time_str"] = formatTimestamp(row.long("create_time"))
                val category = row.string("category")
                out["category_name"] = categoryNames[category] ?: category
                out.toJsonObject()
            }
        val todosDataset = todoRows
            .sortedByDescending { it.long("start_time") ?: 0L }
            .map { it.toJsonObject() }
        val pickupDataset = pickupRows.map { it.toJsonObject() }
        val labelsDataset = labelsById.values.map { it.toJsonObject() }
        val entitiesDataset = entityRows.map { it.toJsonObject() }
        val addressDataset = addressRows.map { it.toJsonObject() }
        val attachmentsDataset = attachmentRows.map {
            val out = LinkedHashMap(it)
            out.remove("path")
            out.toJsonObject()
        }
        val insightsDataset = queryRows(database, "insight_record").map { it.toJsonObject() }

        val datasets: Map<String, List<JsonElement>> = linkedMapOf(
            "bills" to billsDataset,
            "schedule_todos" to todosDataset,
            "pickup_codes" to pickupDataset,
            "labels" to labelsDataset,
            "entities" to entitiesDataset,
            "memory_address" to addressDataset,
            "attachments" to attachmentsDataset,
            "insight_record" to insightsDataset,
        )

        return ParsedLibrary(
            memories = memories,
            collections = collections,
            datasets = datasets,
            media = mediaRows,
        )
    }

    private fun registerMedia(
        mediaId: String,
        memoryUid: String,
        kind: String,
        snapshotMediaDir: File,
        preferredSubdir: String,
        fileName: String,
        attachmentId: String?,
        mediaRows: MutableList<ExtractedMedia>,
    ): ApiMediaRef? {
        val safeName = fileName.substringAfterLast('/')
        if (safeName.isBlank()) return null
        val preferred = File(snapshotMediaDir, "$preferredSubdir/$safeName")
        val fallback = listOf(
            File(snapshotMediaDir, "DataCenter/$safeName"),
            File(snapshotMediaDir, "Attachment/$safeName"),
        ).firstOrNull { it.isFile }
        val source = preferred.takeIf { it.isFile } ?: fallback ?: return null
        val hash = runCatching { sha256File(source) }.getOrNull()
        val mime = mimeTypeFor(safeName)
        mediaRows += ExtractedMedia(
            row = MediaRow(
                id = mediaId,
                memoryUid = memoryUid,
                kind = kind,
                relativePath = "",
                fileName = safeName,
                mimeType = mime,
                sizeBytes = source.length(),
                sha256 = hash,
                attachmentId = attachmentId,
            ),
            sourceFile = source,
        )
        return ApiMediaRef(
            id = mediaId,
            kind = kind,
            fileName = safeName,
            mimeType = mime,
            sizeBytes = source.length(),
            attachmentId = attachmentId,
        )
    }

    private fun mediaId(memoryUid: String, kind: String, relativeSource: String, attachmentId: String?): String =
        sha256Hex("$memoryUid|$kind|$relativeSource|${attachmentId.orEmpty()}").take(32)

    private fun attachToMemory(rows: List<Map<String, Any?>>, key: String): Map<String, List<Map<String, Any?>>> {
        val result = linkedMapOf<String, MutableList<Map<String, Any?>>>()
        for (row in rows) {
            val id = row.string(key) ?: continue
            result.getOrPut(id) { mutableListOf() }.add(row)
        }
        return result
    }

    private fun rowWithout(row: Map<String, Any?>, vararg excluded: String): JsonObject {
        val copy = LinkedHashMap(row)
        excluded.forEach(copy::remove)
        return copy.toJsonObject()
    }

    private fun parseElement(raw: Any?): JsonElement? {
        val text = raw?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return null
        return runCatching { AppJson.parseToJsonElement(text) }.getOrNull() ?: JsonPrimitive(text)
    }

    private fun parseObject(raw: String?): JsonObject =
        raw?.let { runCatching { AppJson.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: JsonObject(emptyMap())

    private fun queryRows(
        database: SQLiteDatabase,
        table: String,
        required: Boolean = false,
    ): List<Map<String, Any?>> {
        return try {
            database.rawQuery("SELECT * FROM \"$table\"", null).use { cursor ->
                val rows = ArrayList<Map<String, Any?>>(cursor.count)
                while (cursor.moveToNext()) {
                    rows += cursor.toValueMap()
                }
                rows
            }
        } catch (error: Exception) {
            if (required) {
                throw ExtractionException(
                    "小布记忆数据库缺少必需的数据表 $table，当前 ColorOS / 小布版本可能尚未适配",
                    error,
                )
            }
            Log.w("ColorOsParser", "无法读取可选的表 $table，将按空数据继续", error)
            emptyList()
        }
    }

    private fun Cursor.toValueMap(): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>(columnCount)
        for (index in 0 until columnCount) {
            val value: Any? = when (getType(index)) {
                Cursor.FIELD_TYPE_NULL -> null
                Cursor.FIELD_TYPE_INTEGER -> getLong(index)
                Cursor.FIELD_TYPE_FLOAT -> getDouble(index)
                Cursor.FIELD_TYPE_BLOB -> getBlob(index)
                else -> getString(index)
            }
            map[getColumnName(index)] = value
        }
        return map
    }

    private fun Map<String, Any?>.string(key: String): String? = this[key]?.toString()?.takeIf { it.isNotBlank() }

    private fun Map<String, Any?>.long(key: String): Long? = when (val value = this[key]) {
        null -> null
        is Number -> value.toLong()
        else -> value.toString().toLongOrNull()
    }

    private fun Map<String, Any?>.isActive(column: String): Boolean =
        long(column).let { it == null || it == 0L }
}

