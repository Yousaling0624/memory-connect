package com.memory.connect.archive

import android.content.Context
import com.memory.connect.BuildConfig
import com.memory.connect.crypto.ArchiveFormatException
import com.memory.connect.crypto.ArchivePasswordException
import com.memory.connect.crypto.MemoryArchiveCrypto
import com.memory.connect.data.AppPreferences
import com.memory.connect.data.ImportMode
import com.memory.connect.data.ImportSummary
import com.memory.connect.data.LibraryRepository
import com.memory.connect.data.MediaRow
import com.memory.connect.extract.ExtractedMedia
import com.memory.connect.extract.ParsedLibrary
import com.memory.connect.sdk.ArchiveDataDto
import com.memory.connect.sdk.CollectionDto
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.util.AppJson
import com.memory.connect.util.PrettyJson
import com.memory.connect.util.deleteRecursivelySafely
import com.memory.connect.util.safeFileName
import com.memory.connect.util.sha256File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ArchiveManager(
    private val context: Context,
    private val repository: LibraryRepository,
    private val preferences: AppPreferences,
) {
    private val archiveWorkDir = File(context.cacheDir, "memory-archive")
    private val importWorkDir = File(context.cacheDir, "memory-import")

    init {
        archiveWorkDir.deleteRecursivelySafely()
        importWorkDir.deleteRecursivelySafely()
    }

    suspend fun exportEncrypted(
        includeMedia: Boolean,
        password: CharArray,
        output: OutputStream,
        onProgress: (ArchiveProgress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val cacheDir = archiveWorkDir.apply { mkdirs() }
        val zipFile = File(cacheDir, "export-${UUID.randomUUID()}.zip")
        try {
            onProgress(ArchiveProgress(ArchivePhase.PREPARING, "正在整理记忆与合集", 0.05f))
            val data = repository.buildArchiveData(includeMedia)
            val mediaRows = if (includeMedia) repository.allMediaRows() else emptyList()
            val mediaEntries = ArrayList<ArchiveMediaEntry>()
            val filesToPack = ArrayList<Pair<File, ArchiveMediaEntry>>()
            for (row in mediaRows) {
                val file = repository.mediaFile(row) ?: continue
                val safeName = safeFileName(row.fileName, fallback = row.id)
                val zipPath = "media/${row.id}/$safeName"
                val entry = ArchiveMediaEntry(
                    id = row.id,
                    memoryUid = row.memoryUid,
                    kind = row.kind,
                    zipPath = zipPath,
                    fileName = safeName,
                    mimeType = row.mimeType,
                    sizeBytes = file.length(),
                    sha256 = row.sha256 ?: sha256File(file),
                    attachmentId = row.attachmentId,
                )
                mediaEntries += entry
                filesToPack += file to entry
            }
            val rawFile = repository.rawDatabaseFile().takeIf { it.isFile }
            val manifest = ArchiveManifest(
                createdAt = data.exportedAt,
                appVersion = BuildConfig.VERSION_NAME,
                includeMedia = includeMedia,
                media = mediaEntries,
                rawDatabaseIncluded = rawFile != null,
                stats = ArchiveStats(
                    memories = data.memories.size,
                    collections = data.collections.size,
                    media = mediaEntries.size,
                    datasets = data.datasets.mapValues { it.value.size },
                ),
            )

            onProgress(ArchiveProgress(ArchivePhase.PACKING, "正在打包数据", 0.12f))
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zip ->
                zip.setLevel(1)
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(PrettyJson.encodeToString(ArchiveManifest.serializer(), manifest).toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                zip.putNextEntry(ZipEntry("data.json"))
                zip.write(AppJson.encodeToString(ArchiveDataDto.serializer(), data).toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                if (rawFile != null) {
                    zip.putNextEntry(ZipEntry("raw/ai_memory_plain.db"))
                    FileInputStream(rawFile).use { it.copyTo(zip, 128 * 1024) }
                    zip.closeEntry()
                }

                var packedBytes = 0L
                val totalBytes = filesToPack.sumOf { it.first.length() }.coerceAtLeast(1L)
                for ((file, entry) in filesToPack) {
                    zip.putNextEntry(ZipEntry(entry.zipPath))
                    FileInputStream(file).use { input ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            zip.write(buffer, 0, read)
                            packedBytes += read
                        }
                    }
                    zip.closeEntry()
                    val fraction = 0.15f + 0.45f * (packedBytes.toFloat() / totalBytes.toFloat())
                    onProgress(
                        ArchiveProgress(
                            ArchivePhase.PACKING,
                            "正在打包媒体 ${mediaEntries.indexOf(entry).coerceAtLeast(0) + 1}/${mediaEntries.size}",
                            fraction,
                        ),
                    )
                }
            }

            onProgress(ArchiveProgress(ArchivePhase.ENCRYPTING, "正在用密码加密备份", 0.65f))
            FileInputStream(zipFile).use { input ->
                MemoryArchiveCrypto.encrypt(
                    input = BufferedInputStream(input),
                    inputSize = zipFile.length(),
                    output = output,
                    password = password,
                )
            }
            output.flush()
            onProgress(ArchiveProgress(ArchivePhase.DONE, "加密备份已导出", 1f))
        } finally {
            password.fill('\u0000')
            zipFile.delete()
        }
    }

    suspend fun importEncrypted(
        input: InputStream,
        password: CharArray,
        mode: ImportMode,
        onProgress: (ArchiveProgress) -> Unit,
    ): ImportSummary = withContext(Dispatchers.IO) {
        val workRoot = importWorkDir.apply { mkdirs() }
        val importId = UUID.randomUUID().toString()
        val zipFile = File(workRoot, "$importId.zip")
        val stagingDir = File(workRoot, importId)
        var rawFile: File? = null
        try {
            onProgress(ArchiveProgress(ArchivePhase.DECRYPTING, "正在解密备份", 0.08f))
            val decryptedSize = try {
                FileOutputStream(zipFile).use { output ->
                    MemoryArchiveCrypto.decrypt(
                        input = BufferedInputStream(input),
                        output = BufferedOutputStream(output),
                        password = password,
                        maxOutputBytes = MAX_ARCHIVE_BYTES,
                    )
                }
            } catch (error: ArchivePasswordException) {
                throw ArchiveImportException("密码错误或备份文件已损坏", error)
            } catch (error: ArchiveFormatException) {
                throw ArchiveImportException(error.message ?: "不是有效的 Memory Connect 加密备份", error)
            }
            if (decryptedSize <= 0L) throw ArchiveImportException("备份内容为空")
            password.fill('\u0000')

            onProgress(ArchiveProgress(ArchivePhase.VALIDATING, "正在校验备份内容", 0.28f))
            stagingDir.mkdirs()
            val zip = try {
                ZipFile(zipFile, Charsets.UTF_8)
            } catch (error: Exception) {
                throw ArchiveImportException("备份容器已损坏", error)
            }
            zip.use { archive ->
                val entryNames = validateUniqueEntries(archive)
                val manifestText = readTextEntry(archive, "manifest.json", MAX_MANIFEST_BYTES)
                    ?: throw ArchiveImportException("备份中缺少 manifest.json")
                val manifest = try {
                    AppJson.decodeFromString(ArchiveManifest.serializer(), manifestText)
                } catch (error: Exception) {
                    throw ArchiveImportException("备份清单无法解析", error)
                }
                if (manifest.format != 1 || manifest.archiveType != "memory-connect") {
                    throw ArchiveImportException("不支持的 Memory Connect 备份版本")
                }
                val dataText = readTextEntry(archive, "data.json", MAX_DATA_BYTES)
                    ?: throw ArchiveImportException("备份中缺少 data.json")
                val archiveData = try {
                    AppJson.decodeFromString(ArchiveDataDto.serializer(), dataText)
                } catch (error: Exception) {
                    throw ArchiveImportException("备份数据无法解析", error)
                }
                if (archiveData.version != 1) {
                    throw ArchiveImportException("不支持的数据版本：${archiveData.version}")
                }
                if (archiveData.memories.size > MAX_MEMORIES || archiveData.collections.size > MAX_COLLECTIONS) {
                    throw ArchiveImportException("备份中的数据量超出安全限制")
                }
                if (manifest.media.size > MAX_MEDIA_FILES) {
                    throw ArchiveImportException("备份中的媒体文件数量超出安全限制")
                }

                val extractedMedia = ArrayList<ExtractedMedia>()
                val seenIds = HashSet<String>()
                val expectedEntries = HashSet<String>().apply {
                    add("manifest.json")
                    add("data.json")
                    if (manifest.rawDatabaseIncluded) add(RAW_DATABASE_PATH)
                }
                var totalMediaBytes = 0L
                for (entry in manifest.media) {
                    validateMediaEntry(entry)
                    if (!seenIds.add(entry.id)) throw ArchiveImportException("备份包含重复的媒体 ID")
                    if (!expectedEntries.add(entry.zipPath)) throw ArchiveImportException("备份包含重复的媒体路径")
                    if (totalMediaBytes + entry.sizeBytes > MAX_TOTAL_MEDIA_BYTES) {
                        throw ArchiveImportException("备份媒体总大小超出安全限制")
                    }
                    val zipEntry = archive.getEntry(entry.zipPath)
                        ?: throw ArchiveImportException("备份缺少媒体文件：${entry.fileName}")
                    val target = File(stagingDir, entry.id)
                    copyEntryLimited(archive, zipEntry, target, MAX_SINGLE_MEDIA_BYTES)
                    if (target.length() != entry.sizeBytes) {
                        throw ArchiveImportException("媒体文件大小不一致：${entry.fileName}")
                    }
                    totalMediaBytes += target.length()
                    val hash = sha256File(target)
                    if (!entry.sha256.isNullOrBlank() && !entry.sha256.equals(hash, ignoreCase = true)) {
                        throw ArchiveImportException("媒体文件完整性校验失败：${entry.fileName}")
                    }
                    extractedMedia += ExtractedMedia(
                        row = MediaRow(
                            id = entry.id,
                            memoryUid = entry.memoryUid,
                            kind = entry.kind,
                            relativePath = "",
                            fileName = safeFileName(entry.fileName, fallback = entry.id),
                            mimeType = entry.mimeType.ifBlank { "application/octet-stream" },
                            sizeBytes = target.length(),
                            sha256 = hash,
                            attachmentId = entry.attachmentId,
                        ),
                        sourceFile = target,
                    )
                }
                if (!entryNames.containsAll(expectedEntries)) {
                    throw ArchiveImportException("备份缺少清单中声明的条目")
                }
                if (!expectedEntries.containsAll(entryNames)) {
                    throw ArchiveImportException("备份中包含未在清单中声明的条目")
                }

                if (manifest.rawDatabaseIncluded) {
                    val rawEntry = archive.getEntry(RAW_DATABASE_PATH)
                        ?: throw ArchiveImportException("备份缺少声明的原始数据库")
                    val target = File(stagingDir, "raw-ai-memory.db")
                    copyEntryLimited(archive, rawEntry, target, MAX_RAW_DB_BYTES)
                    if (!hasSqliteHeader(target)) throw ArchiveImportException("备份中的原始数据库无效")
                    rawFile = target
                }

                val memories = archiveData.memories.map { memory ->
                    if (memory.uid.isBlank()) memory.copy(uid = "${memory.provider}:${memory.memoryId}") else memory
                }.filter { it.memoryId.isNotBlank() }
                val mediaMemoryUids = extractedMedia.map { it.row.memoryUid }.toSet()
                val cleanedMemories = memories.map { memory ->
                    if (memory.uid !in mediaMemoryUids && memory.hasMedia && manifest.media.isEmpty()) {
                        memory.copy(screenshot = null, media = emptyList(), hasMedia = false)
                    } else {
                        memory
                    }
                }
                val datasets = archiveData.datasets
                    .filterKeys { it.matches(Regex("[a-z][a-z0-9_]{0,40}")) }
                    .mapValues { it.value.toList() }
                val parsed = ParsedLibrary(
                    memories = cleanedMemories,
                    collections = archiveData.collections.map { collection: CollectionDto ->
                        if (collection.collectionId.isBlank()) collection.copy(collectionId = "imported-${UUID.randomUUID()}")
                        else collection
                    },
                    datasets = datasets,
                    media = extractedMedia,
                )

                onProgress(ArchiveProgress(ArchivePhase.IMPORTING, "正在导入记忆与媒体", 0.72f))
                val summary = repository.ingest(
                    parsed = parsed,
                    rawDatabase = rawFile,
                    mode = mode,
                    exportedAt = archiveData.exportedAt,
                    sourceAppVersion = archiveData.appVersion,
                    preserveMissingMedia = mode == ImportMode.MERGE && !manifest.includeMedia,
                )
                if (mode == ImportMode.REPLACE) {
                    preferences.extractionMeta = null
                }
                onProgress(ArchiveProgress(ArchivePhase.DONE, "加密备份导入完成", 1f))
                summary
            }
        } finally {
            password.fill('\u0000')
            zipFile.delete()
            stagingDir.deleteRecursivelySafely()
        }
    }

    private fun readTextEntry(archive: ZipFile, name: String, maxBytes: Long): String? {
        val entry = archive.getEntry(name) ?: return null
        val temp = File(importWorkDir, "entry-${UUID.randomUUID()}.tmp")
        try {
            copyEntryLimited(archive, entry, temp, maxBytes)
            return temp.readText(Charsets.UTF_8)
        } finally {
            temp.delete()
        }
    }

    private fun copyEntryLimited(
        archive: ZipFile,
        entry: ZipEntry,
        target: File,
        maxBytes: Long,
    ) {
        if (entry.isDirectory) throw ArchiveImportException("备份条目类型无效：${entry.name}")
        target.parentFile?.mkdirs()
        var total = 0L
        archive.getInputStream(entry).use { input ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        throw ArchiveImportException("备份条目超出大小限制：${entry.name}")
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
    }

    private fun validateMediaEntry(entry: ArchiveMediaEntry) {
        if (!entry.id.matches(Regex("[A-Za-z0-9_-]{8,64}"))) {
            throw ArchiveImportException("媒体 ID 无效")
        }
        if (entry.zipPath.length > 300 || entry.zipPath.contains("..") || entry.zipPath.contains('\\') ||
            !entry.zipPath.startsWith("media/") || entry.zipPath.split('/').any { it.isBlank() || it == "." }
        ) {
            throw ArchiveImportException("媒体路径无效")
        }
        if (entry.memoryUid.isBlank() || entry.memoryUid.length > 200) {
            throw ArchiveImportException("媒体所属记忆无效")
        }
        if (entry.fileName.isBlank() || entry.fileName.length > 255) {
            throw ArchiveImportException("媒体文件名无效")
        }
        if (entry.sizeBytes !in 0..MAX_SINGLE_MEDIA_BYTES) {
            throw ArchiveImportException("媒体文件大小无效：${entry.fileName}")
        }
        if (!entry.sha256.isNullOrBlank() && !entry.sha256.matches(Regex("[0-9a-fA-F]{64}"))) {
            throw ArchiveImportException("媒体文件哈希无效：${entry.fileName}")
        }
    }

    private fun validateUniqueEntries(archive: ZipFile): Set<String> {
        val names = HashSet<String>()
        val entries = archive.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory || entry.name.contains('\\') || entry.name.length > 400) {
                throw ArchiveImportException("备份包含无效条目：${entry.name.take(80)}")
            }
            if (!names.add(entry.name)) {
                throw ArchiveImportException("备份包含重复条目：${entry.name.take(80)}")
            }
        }
        return names
    }

    private fun hasSqliteHeader(file: File): Boolean {
        if (file.length() < 16) return false
        val header = ByteArray(16)
        FileInputStream(file).use { it.read(header) }
        return header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII))
    }

    companion object {
        private const val RAW_DATABASE_PATH = "raw/ai_memory_plain.db"
        private const val MAX_MANIFEST_BYTES = 4L * 1024 * 1024
        private const val MAX_DATA_BYTES = 128L * 1024 * 1024
        private const val MAX_MEMORIES = 100_000
        private const val MAX_COLLECTIONS = 10_000
        private const val MAX_MEDIA_FILES = 20_000
        private const val MAX_SINGLE_MEDIA_BYTES = 1024L * 1024 * 1024
        private const val MAX_TOTAL_MEDIA_BYTES = 6L * 1024 * 1024 * 1024
        private const val MAX_ARCHIVE_BYTES = 8L * 1024 * 1024 * 1024
        private const val MAX_RAW_DB_BYTES = 1024L * 1024 * 1024
    }
}

