package com.memory.connect.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.memory.connect.BuildConfig
import com.memory.connect.extract.ParsedLibrary
import com.memory.connect.sdk.ArchiveDataDto
import com.memory.connect.sdk.CollectionDto
import com.memory.connect.sdk.CollectionListDto
import com.memory.connect.sdk.DatasetPageDto
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.sdk.MemoryPageDto
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.sdk.filteredFor
import com.memory.connect.util.AppJson
import com.memory.connect.util.deleteRecursivelySafely
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.util.UUID

class LibraryRepository(
    private val context: Context,
    private val databaseHelper: MemoDatabase,
    private val preferences: AppPreferences,
    libraryDirectory: File = File(context.applicationContext.filesDir, "library"),
) {
    private val libraryDir = libraryDirectory
    private val mediaDir = File(libraryDir, "media")
    private val rawDir = File(libraryDir, "raw")

    fun libraryDirectory(): File = libraryDir

    fun rawDatabaseFile(): File = File(rawDir, "ai_memory_plain.db")

    fun stats(): LibraryStats {
        val db = databaseHelper.readableDatabase
        val memoryCount = count(db, "SELECT COUNT(*) FROM memories")
        val collectionCount = count(db, "SELECT COUNT(*) FROM collections")
        val sensitiveCount = count(db, "SELECT COUNT(*) FROM memories WHERE has_sensitive = 1")
        val mediaCount = count(db, "SELECT COUNT(*) FROM media")
        val mediaBytes = db.rawQuery("SELECT COALESCE(SUM(size_bytes), 0) FROM media", null).use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        }
        val datasetCounts = linkedMapOf<String, Int>()
        db.rawQuery("SELECT name, item_count FROM datasets ORDER BY name", null).use { cursor ->
            while (cursor.moveToNext()) {
                datasetCounts[cursor.getString(0)] = cursor.getInt(1)
            }
        }
        val rawBytes = rawDatabaseFile().takeIf { it.isFile }?.length() ?: 0L
        val libraryBytes = libraryDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return LibraryStats(
            memoryCount = memoryCount,
            collectionCount = collectionCount,
            sensitiveMemoryCount = sensitiveCount,
            mediaCount = mediaCount,
            mediaBytes = mediaBytes,
            datasetCounts = datasetCounts,
            rawDatabaseBytes = rawBytes,
            libraryBytes = libraryBytes,
            extractionMeta = preferences.extractionMeta,
        )
    }

    fun searchMemories(
        query: String?,
        collectionId: String?,
        limit: Int,
        offset: Int,
        scopes: Set<MemoryScope> = MemoryScope.entries.toSet(),
        fromTs: Long? = null,
        toTs: Long? = null,
    ): MemoryPageDto {
        val safeLimit = limit.coerceIn(0, 200)
        val safeOffset = offset.coerceAtLeast(0)
        if (safeLimit == 0) return MemoryPageDto(emptyList(), 0, 0, safeOffset)
        val db = databaseHelper.readableDatabase
        val where = StringBuilder("1=1")
        val args = mutableListOf<String>()
        if (!query.isNullOrBlank()) {
            val like = "%${escapeLike(query.trim())}%"
            where.append(
                " AND (summary LIKE ? ESCAPE '\\' OR data_text LIKE ? ESCAPE '\\'" +
                    " OR app_name LIKE ? ESCAPE '\\' OR search_text LIKE ? ESCAPE '\\')",
            )
            repeat(4) { args += like }
        }
        if (!collectionId.isNullOrBlank()) {
            where.append(
                " AND EXISTS (SELECT 1 FROM memory_collections mc" +
                    " WHERE mc.memory_uid = memories.uid AND mc.collection_id = ?)",
            )
            args += collectionId
        }
        if (fromTs != null) {
            where.append(" AND created_ts >= ?")
            args += fromTs.toString()
        }
        if (toTs != null) {
            where.append(" AND created_ts <= ?")
            args += toTs.toString()
        }
        val whereSql = where.toString()
        val total = db.rawQuery(
            "SELECT COUNT(*) FROM memories WHERE $whereSql",
            args.toTypedArray(),
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val payloads = ArrayList<String>()
        db.rawQuery(
            "SELECT payload_json FROM memories WHERE $whereSql" +
                " ORDER BY created_ts DESC, uid ASC LIMIT ? OFFSET ?",
            (args + safeLimit.toString() + safeOffset.toString()).toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) payloads += cursor.getString(0)
        }
        val items = payloads.mapNotNull(::decodeMemory).map { it.filteredFor(scopes) }
        return MemoryPageDto(items, total, safeLimit, safeOffset)
    }

    fun getMemory(
        uid: String,
        scopes: Set<MemoryScope> = MemoryScope.entries.toSet(),
    ): MemoryDto? {
        val db = databaseHelper.readableDatabase
        val payload = db.rawQuery(
            "SELECT payload_json FROM memories WHERE uid = ? LIMIT 1",
            arrayOf(uid),
        ).use { if (it.moveToFirst()) it.getString(0) else null }
        return payload?.let(::decodeMemory)?.filteredFor(scopes)
    }

    fun getMemoryInternal(uid: String): MemoryDto? {
        val db = databaseHelper.readableDatabase
        val payload = db.rawQuery(
            "SELECT payload_json FROM memories WHERE uid = ? LIMIT 1",
            arrayOf(uid),
        ).use { if (it.moveToFirst()) it.getString(0) else null }
        return payload?.let(::decodeMemory)
    }

    fun listCollections(): CollectionListDto {
        val db = databaseHelper.readableDatabase
        val items = ArrayList<CollectionDto>()
        db.rawQuery(
            "SELECT payload_json FROM collections ORDER BY COALESCE(updated_ts, 0) DESC, uid ASC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching {
                    AppJson.decodeFromString(CollectionDto.serializer(), cursor.getString(0))
                }.getOrNull()?.let(items::add)
            }
        }
        return CollectionListDto(items, items.size)
    }

    fun listDataset(dataset: String, limit: Int, offset: Int): DatasetPageDto {
        val safeLimit = limit.coerceIn(0, 500)
        val safeOffset = offset.coerceAtLeast(0)
        val db = databaseHelper.readableDatabase
        val array = loadDataset(db, dataset)
        val items = if (safeLimit == 0 || safeOffset >= array.size) {
            emptyList()
        } else {
            array.subList(safeOffset, minOf(array.size, safeOffset + safeLimit))
        }
        return DatasetPageDto(dataset, items, array.size, safeLimit, safeOffset)
    }

    fun getMediaRow(mediaId: String): MediaRow? {
        val db = databaseHelper.readableDatabase
        return db.rawQuery(
            "SELECT id, memory_uid, kind, relative_path, file_name, mime_type," +
                " size_bytes, sha256, attachment_id FROM media WHERE id = ? LIMIT 1",
            arrayOf(mediaId),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            MediaRow(
                id = cursor.getString(0),
                memoryUid = cursor.getString(1),
                kind = cursor.getString(2),
                relativePath = cursor.getString(3),
                fileName = cursor.getString(4),
                mimeType = cursor.getString(5),
                sizeBytes = cursor.getLong(6),
                sha256 = cursor.getString(7),
                attachmentId = cursor.getString(8),
            )
        }
    }

    fun mediaFile(row: MediaRow): File? {
        val file = File(libraryDir, row.relativePath)
        val canonicalRoot = libraryDir.canonicalFile
        val canonicalFile = file.canonicalFile
        if (!canonicalFile.path.startsWith(canonicalRoot.path + File.separator)) return null
        return canonicalFile.takeIf { it.isFile }
    }

    fun allMemoriesForArchive(): List<MemoryDto> {
        val db = databaseHelper.readableDatabase
        val result = ArrayList<MemoryDto>()
        db.rawQuery("SELECT payload_json FROM memories ORDER BY created_ts DESC, uid ASC", null).use { cursor ->
            while (cursor.moveToNext()) decodeMemory(cursor.getString(0))?.let(result::add)
        }
        return result
    }

    fun allMediaRows(): List<MediaRow> {
        val db = databaseHelper.readableDatabase
        val result = ArrayList<MediaRow>()
        db.rawQuery(
            "SELECT id, memory_uid, kind, relative_path, file_name, mime_type," +
                " size_bytes, sha256, attachment_id FROM media ORDER BY id",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += MediaRow(
                    cursor.getString(0),
                    cursor.getString(1),
                    cursor.getString(2),
                    cursor.getString(3),
                    cursor.getString(4),
                    cursor.getString(5),
                    cursor.getLong(6),
                    cursor.getString(7),
                    cursor.getString(8),
                )
            }
        }
        return result
    }

    fun buildArchiveData(includeMedia: Boolean): ArchiveDataDto {
        val memories = allMemoriesForArchive().map { memory ->
            if (includeMedia) memory
            else memory.copy(
                screenshot = null,
                media = emptyList(),
                hasMedia = false,
            )
        }
        val collections = listCollections().collections
        val datasets = linkedMapOf<String, JsonArray>()
        val db = databaseHelper.readableDatabase
        db.rawQuery("SELECT name, payload_json FROM datasets ORDER BY name", null).use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)
                val parsed = runCatching { AppJson.parseToJsonElement(cursor.getString(1)) as? JsonArray }
                    .getOrNull()
                if (parsed != null) datasets[name] = parsed
            }
        }
        return ArchiveDataDto(
            version = 1,
            exportedAt = System.currentTimeMillis(),
            appVersion = BuildConfig.VERSION_NAME,
            memories = memories,
            collections = collections,
            datasets = datasets,
        )
    }

    fun ingest(
        parsed: ParsedLibrary,
        rawDatabase: File?,
        mode: ImportMode,
        exportedAt: Long? = null,
        sourceAppVersion: String? = null,
        preserveMissingMedia: Boolean = false,
    ): ImportSummary {
        val now = System.currentTimeMillis()
        val stageDir = File(context.cacheDir, "memory-ingest-${UUID.randomUUID()}").apply { mkdirs() }
        val stagedMedia = linkedMapOf<String, File>()
        mediaDir.mkdirs()
        try {
            for (item in parsed.media) {
                if (!item.sourceFile.isFile) continue
                val target = File(stageDir, item.row.id)
                if (!item.sourceFile.renameTo(target)) {
                    item.sourceFile.copyTo(target, overwrite = true)
                }
                if (target.isFile) stagedMedia[item.row.id] = target
            }

            val db = databaseHelper.writableDatabase
            var added = 0
            var updated = 0
            val existing = if (mode == ImportMode.MERGE) {
                parsed.memories.mapNotNull { memory ->
                    memory.uid.takeIf { memoryExists(db, it) }
                }.toSet()
            } else {
                emptySet()
            }
            val preservedMedia = if (preserveMissingMedia && mode == ImportMode.MERGE) {
                parsed.memories.mapNotNull { memory ->
                    val previous = getMemoryInternal(memory.uid)
                    if (previous != null && previous.hasMedia && !memory.hasMedia) {
                        memory.uid to previous
                    } else {
                        null
                    }
                }.toMap()
            } else {
                emptyMap()
            }
            val mediaByMemory = parsed.media
                .filter { it.row.id in stagedMedia }
                .groupBy { it.row.memoryUid }

            db.beginTransaction()
            try {
                if (mode == ImportMode.REPLACE) {
                    db.delete("memory_collections", null, null)
                    db.delete("media", null, null)
                    db.delete("memories", null, null)
                    db.delete("collections", null, null)
                    db.delete("datasets", null, null)
                }

                for (memory in parsed.memories) {
                    if (memory.uid in existing) updated++ else added++
                    val retained = preservedMedia[memory.uid]
                    val effectiveMemory = if (retained != null) {
                        memory.copy(
                            screenshot = retained.screenshot,
                            media = retained.media,
                            hasMedia = true,
                        )
                    } else {
                        memory
                    }
                    db.insertWithOnConflict(
                        "memories",
                        null,
                        memoryContentValues(effectiveMemory, now),
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                    db.delete("memory_collections", "memory_uid = ?", arrayOf(memory.uid))
                    for (collectionId in memory.collectionIds.distinct()) {
                        val relation = ContentValues().apply {
                            put("memory_uid", memory.uid)
                            put("collection_id", collectionId)
                        }
                        db.insertWithOnConflict(
                            "memory_collections",
                            null,
                            relation,
                            SQLiteDatabase.CONFLICT_IGNORE,
                        )
                    }
                    if (retained == null) {
                        db.delete("media", "memory_uid = ?", arrayOf(memory.uid))
                    }
                    for (item in mediaByMemory[memory.uid].orEmpty()) {
                        val row = item.row
                        val values = ContentValues().apply {
                            put("id", row.id)
                            put("memory_uid", memory.uid)
                            put("kind", row.kind)
                            put("relative_path", "media/${row.id}")
                            put("file_name", row.fileName)
                            put("mime_type", row.mimeType)
                            put("size_bytes", stagedMedia[row.id]?.length() ?: row.sizeBytes)
                            put("sha256", row.sha256)
                            put("attachment_id", row.attachmentId)
                            put("created_at", now)
                        }
                        db.insertWithOnConflict("media", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                    }
                }

                for (collection in parsed.collections) {
                    val uid = "${collection.provider}:${collection.collectionId}"
                    val values = ContentValues().apply {
                        put("uid", uid)
                        put("collection_id", collection.collectionId)
                        put("provider", collection.provider)
                        put("name", collection.name)
                        put("summary", collection.summary)
                        put("memory_count", collection.memoryCount)
                        put("updated_ts", collection.updatedTs)
                        put("payload_json", AppJson.encodeToString(CollectionDto.serializer(), collection))
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("collections", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }

                for ((name, items) in parsed.datasets) {
                    val values = ContentValues().apply {
                        put("name", name)
                        put("payload_json", JsonArray(items).toString())
                        put("item_count", items.size)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("datasets", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            for ((id, staged) in stagedMedia) {
                val target = File(mediaDir, id)
                if (target.exists()) target.delete()
                if (!staged.renameTo(target)) {
                    staged.copyTo(target, overwrite = true)
                    staged.delete()
                }
            }

            val rawTarget = rawDatabaseFile()
            if (rawDatabase != null && rawDatabase.isFile) {
                rawDir.mkdirs()
                val temp = File(rawDir, "ai_memory_plain.db.tmp")
                rawDatabase.copyTo(temp, overwrite = true)
                if (rawTarget.exists()) rawTarget.delete()
                if (!temp.renameTo(rawTarget)) {
                    temp.copyTo(rawTarget, overwrite = true)
                    temp.delete()
                }
            } else if (mode == ImportMode.REPLACE) {
                rawTarget.delete()
            }
            cleanupOrphanMedia(db)
            return ImportSummary(
                memoriesAdded = added,
                memoriesUpdated = updated,
                collections = parsed.collections.size,
                mediaFiles = stagedMedia.size,
                datasets = parsed.datasets.size,
                exportedAt = exportedAt,
                sourceAppVersion = sourceAppVersion,
            )
        } finally {
            stageDir.deleteRecursivelySafely()
        }
    }

    fun clearLibrary() {
        val db = databaseHelper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("memory_collections", null, null)
            db.delete("media", null, null)
            db.delete("memories", null, null)
            db.delete("collections", null, null)
            db.delete("datasets", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        mediaDir.deleteRecursivelySafely()
        rawDir.deleteRecursivelySafely()
        preferences.extractionMeta = null
    }

    private fun memoryContentValues(memory: MemoryDto, now: Long): ContentValues {
        val search = buildString {
            listOf(
                memory.summary,
                memory.dataText,
                memory.notes,
                memory.appName,
                memory.keywords.joinToString(" "),
                memory.labels.joinToString(" "),
                memory.collections.joinToString(" "),
            ).forEach { value ->
                if (!value.isNullOrBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(value)
                }
            }
        }
        return ContentValues().apply {
            put("uid", memory.uid)
            put("provider", memory.provider)
            put("memory_id", memory.memoryId)
            put("created_ts", memory.createdTs)
            put("updated_ts", memory.updatedTs)
            put("app_name", memory.appName)
            put("package_name", memory.packageName)
            put("summary", memory.summary)
            put("data_text", memory.dataText)
            put("search_text", search)
            put("has_sensitive", if (memory.hasSensitive) 1 else 0)
            put("has_media", if (memory.hasMedia) 1 else 0)
            put("payload_json", AppJson.encodeToString(MemoryDto.serializer(), memory))
            put("added_at", now)
            put("updated_at", now)
        }
    }

    private fun cleanupOrphanMedia(db: SQLiteDatabase) {
        val keep = HashSet<String>()
        db.rawQuery("SELECT id FROM media", null).use { cursor ->
            while (cursor.moveToNext()) keep += cursor.getString(0)
        }
        mediaDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in keep) {
                runCatching { file.delete() }
            }
        }
    }

    private fun memoryExists(db: SQLiteDatabase, uid: String): Boolean =
        db.rawQuery("SELECT 1 FROM memories WHERE uid = ? LIMIT 1", arrayOf(uid)).use { it.moveToFirst() }

    private fun loadDataset(db: SQLiteDatabase, dataset: String): JsonArray {
        val payload = db.rawQuery(
            "SELECT payload_json FROM datasets WHERE name = ? LIMIT 1",
            arrayOf(dataset),
        ).use { if (it.moveToFirst()) it.getString(0) else null } ?: return JsonArray(emptyList())
        return runCatching { AppJson.parseToJsonElement(payload) as? JsonArray }
            .getOrNull() ?: JsonArray(emptyList())
    }

    private fun decodeMemory(payload: String): MemoryDto? =
        runCatching { AppJson.decodeFromString(MemoryDto.serializer(), payload) }.getOrNull()

    private fun count(db: SQLiteDatabase, sql: String): Int =
        db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    private fun escapeLike(value: String): String =
        value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}

