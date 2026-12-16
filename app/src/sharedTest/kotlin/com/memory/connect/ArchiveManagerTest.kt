package com.memory.connect

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.memory.connect.archive.ArchiveImportException
import com.memory.connect.archive.ArchiveManifest
import com.memory.connect.archive.ArchiveManager
import com.memory.connect.archive.ArchiveMediaEntry
import com.memory.connect.archive.ArchiveStats
import com.memory.connect.crypto.MemoryArchiveCrypto
import com.memory.connect.data.AppPreferences
import com.memory.connect.data.ExtractionMeta
import com.memory.connect.data.ImportMode
import com.memory.connect.data.LibraryRepository
import com.memory.connect.data.MemoDatabase
import com.memory.connect.extract.ExtractedMedia
import com.memory.connect.extract.ParsedLibrary
import com.memory.connect.sdk.ApiMediaRef
import com.memory.connect.sdk.ArchiveDataDto
import com.memory.connect.sdk.CollectionDto
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.util.AppJson
import com.memory.connect.util.sha256Hex
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class ArchiveManagerTest {
    private lateinit var context: Context
    private lateinit var workDir: File
    private lateinit var libraryDir: File
    private lateinit var database: MemoDatabase
    private lateinit var preferences: AppPreferences
    private lateinit var repository: LibraryRepository
    private lateinit var manager: ArchiveManager
    private lateinit var databaseName: String
    private lateinit var preferenceName: String

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        val runId = UUID.randomUUID().toString().take(8)
        workDir = File(context.cacheDir, "archive-test-$runId").apply { mkdirs() }
        libraryDir = File(workDir, "library")
        databaseName = "test-archive-$runId.db"
        preferenceName = "test-archive-$runId"
        database = MemoDatabase(context, databaseName)
        preferences = AppPreferences(context, preferenceName)
        repository = LibraryRepository(context, database, preferences, libraryDir)
        manager = ArchiveManager(context, repository, preferences)
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(databaseName)
        context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
        workDir.deleteRecursively()
    }

    @Test
    fun encryptedExportRoundTripAndWrongPasswordDoNotModifyLibrary() {
        val marker = "roundtrip-${UUID.randomUUID()}"
        seedLibrary(marker, includeMedia = true)
        preferences.extractionMeta = sampleMeta()

        val archive = runBlocking {
            ByteArrayOutputStream().also { output ->
                manager.exportEncrypted(
                    includeMedia = true,
                    password = "correct-password".toCharArray(),
                    output = output,
                    onProgress = {},
                )
            }.toByteArray()
        }
        assertTrue(archive.copyOfRange(0, 8).contentEquals("MEMORY01".toByteArray()))
        assertFalse(String(archive, Charsets.ISO_8859_1).contains(marker))

        val beforeWrongPassword = repository.stats()
        val wrongPassword = assertThrows(ArchiveImportException::class.java) {
            runBlocking {
                manager.importEncrypted(
                    input = ByteArrayInputStream(archive),
                    password = "wrong-password".toCharArray(),
                    mode = ImportMode.REPLACE,
                    onProgress = {},
                )
            }
        }
        assertTrue(wrongPassword.message.orEmpty().contains("密码错误"))
        assertEquals(beforeWrongPassword.memoryCount, repository.stats().memoryCount)
        assertEquals(marker, repository.getMemory("coloros:m-$marker")?.summary)
        assertNotNull(preferences.extractionMeta)

        repository.clearLibrary()
        assertEquals(0, repository.stats().memoryCount)
        val summary = runBlocking {
            manager.importEncrypted(
                input = ByteArrayInputStream(archive),
                password = "correct-password".toCharArray(),
                mode = ImportMode.REPLACE,
                onProgress = {},
            )
        }

        assertEquals(1, summary.memoriesAdded)
        val restored = repository.getMemory("coloros:m-$marker")
        assertNotNull(restored)
        assertEquals(marker, restored?.summary)
        assertEquals(listOf("测试合集"), restored?.collections)
        assertEquals(JsonPrimitive(42), restored?.bills?.single()?.get("amount")?.let {
            it as? JsonPrimitive
        })
        assertEquals(1, restored?.media?.size)
        val row = repository.getMediaRow(restored!!.media.single().id)
        assertNotNull(row)
        val file = repository.mediaFile(row!!)
        assertNotNull(file)
        assertArrayEquals("image-bytes-$marker".toByteArray(), file!!.readBytes())
        assertEquals(sha256Hex(file.readBytes()), row.sha256)
        assertTrue(repository.rawDatabaseFile().isFile)
        assertTrue(repository.rawDatabaseFile().readBytes().copyOfRange(0, 16).contentEquals(SQLITE_HEADER))
        assertEquals(1, repository.listCollections().collections.size)
        assertEquals(1, repository.listDataset("bills", 10, 0).total)
        assertNull(preferences.extractionMeta)
    }

    @Test
    fun mergeOfNoMediaArchiveKeepsExistingMediaButEmptyImportStaysTextOnly() {
        val marker = "media-preserve-${UUID.randomUUID()}"
        seedLibrary(marker, includeMedia = true)
        val originalMediaId = repository.allMediaRows().single().id
        val noMediaArchive = runBlocking {
            ByteArrayOutputStream().also { output ->
                manager.exportEncrypted(
                    includeMedia = false,
                    password = "media-password".toCharArray(),
                    output = output,
                    onProgress = {},
                )
            }.toByteArray()
        }
        repository.clearLibrary()
        runBlocking {
            manager.importEncrypted(
                input = ByteArrayInputStream(noMediaArchive),
                password = "media-password".toCharArray(),
                mode = ImportMode.REPLACE,
                onProgress = {},
            )
        }
        assertEquals(0, repository.stats().mediaCount)
        assertFalse(repository.getMemory("coloros:m-$marker")!!.hasMedia)

        repository.clearLibrary()
        seedLibrary(marker, includeMedia = true)
        runBlocking {
            manager.importEncrypted(
                input = ByteArrayInputStream(noMediaArchive),
                password = "media-password".toCharArray(),
                mode = ImportMode.MERGE,
                onProgress = {},
            )
        }
        val merged = repository.getMemory("coloros:m-$marker")!!
        assertTrue(merged.hasMedia)
        assertNotNull(merged.screenshot)
        assertEquals(originalMediaId, merged.media.single().id)
        assertEquals(1, repository.stats().mediaCount)
        assertNotNull(repository.mediaFile(repository.getMediaRow(originalMediaId)!!))
    }

    @Test
    fun rejectsUndeclaredDuplicateDirectoryAndBackslashZipEntries() {
        val manifest = emptyManifest()
        val data = emptyData()
        assertRejected(archive(manifest, data, listOf("extra.txt" to "x".toByteArray())))

        val duplicateZip = rawArchive(manifest, data, listOf("evil.json" to "x".toByteArray()))
            .replaceBytes("evil.json".toByteArray(), "data.json".toByteArray())
        assertRejected(encrypt(duplicateZip, "pw"))

        assertRejected(archive(manifest, data, directoryEntries = listOf("unexpected/")))
        assertRejected(archive(manifest, data, listOf("media\\evil.txt" to "x".toByteArray())))
    }

    @Test
    fun rejectsMediaPathTraversalMissingFileSizeAndHashMismatch() {
        val content = "hello".toByteArray()
        val mediaId = "media_test1234"
        val validHash = sha256Hex(content)
        fun mediaManifest(
            zipPath: String = "media/$mediaId/note.txt",
            size: Long = content.size.toLong(),
            hash: String = validHash,
        ): ArchiveManifest = emptyManifest().copy(
            includeMedia = true,
            media = listOf(
                ArchiveMediaEntry(
                    id = mediaId,
                    memoryUid = "coloros:m1",
                    kind = "ATTACHMENT",
                    zipPath = zipPath,
                    fileName = "note.txt",
                    mimeType = "text/plain",
                    sizeBytes = size,
                    sha256 = hash,
                ),
            ),
            stats = ArchiveStats(media = 1),
        )

        assertRejected(archive(mediaManifest(zipPath = "media/../escape/note.txt"), emptyData()))
        assertRejected(archive(mediaManifest(), emptyData()))
        assertRejected(archive(mediaManifest(size = 4), emptyData(), listOf("media/$mediaId/note.txt" to content)))
        assertRejected(
            archive(
                mediaManifest(hash = "0".repeat(64)),
                emptyData(),
                listOf("media/$mediaId/note.txt" to content),
            ),
        )
        assertRejected(
            archive(
                mediaManifest(),
                emptyData(),
                listOf("media/$mediaId/note.txt" to content, "extra.bin" to byteArrayOf(1)),
            ),
        )
    }

    @Test
    fun rejectsDeclaredMalformedRawDatabase() {
        val manifest = emptyManifest().copy(rawDatabaseIncluded = true)
        val bytes = archive(
            manifest = manifest,
            data = emptyData(),
            extraEntries = listOf("raw/ai_memory_plain.db" to "not a sqlite database".toByteArray()),
        )
        assertRejected(bytes)
    }

    private fun seedLibrary(marker: String, includeMedia: Boolean) {
        val mediaId = sha256Hex("media-$marker").take(32)
        val mediaSource = File(workDir, "source-$marker.png").apply {
            writeBytes("image-bytes-$marker".toByteArray())
        }
        val mediaRef = ApiMediaRef(
            id = mediaId,
            kind = "ATTACHMENT",
            fileName = "note.png",
            mimeType = "image/png",
            sizeBytes = mediaSource.length(),
        )
        val mediaItems = if (includeMedia) {
            listOf(
                ExtractedMedia(
                    row = com.memory.connect.data.MediaRow(
                        id = mediaId,
                        memoryUid = "coloros:m-$marker",
                        kind = "ATTACHMENT",
                        relativePath = "",
                        fileName = "note.png",
                        mimeType = "image/png",
                        sizeBytes = mediaSource.length(),
                        sha256 = sha256Hex(mediaSource.readBytes()),
                        attachmentId = null,
                    ),
                    sourceFile = mediaSource,
                ),
            )
        } else {
            emptyList()
        }
        val memory = MemoryDto(
            uid = "coloros:m-$marker",
            memoryId = "m-$marker",
            summary = marker,
            dataText = "正文 $marker",
            collections = listOf("测试合集"),
            collectionIds = listOf("c1"),
            bills = listOf(buildJsonObject { put("amount", JsonPrimitive(42)) }),
            hasSensitive = true,
            screenshot = mediaRef.takeIf { includeMedia },
            media = mediaRef.takeIf { includeMedia }?.let(::listOf).orEmpty(),
            hasMedia = includeMedia,
        )
        val collection = CollectionDto(
            collectionId = "c1",
            name = "测试合集",
            memoryCount = 1,
            memoryIds = listOf("m-$marker"),
        )
        val raw = File(workDir, "raw-$marker.db").apply {
            writeBytes(SQLITE_HEADER + ByteArray(256) { it.toByte() })
        }
        repository.ingest(
            parsed = ParsedLibrary(
                memories = listOf(memory),
                collections = listOf(collection),
                datasets = mapOf("bills" to listOf(buildJsonObject { put("amount", JsonPrimitive(42)) })),
                media = mediaItems,
            ),
            rawDatabase = raw,
            mode = ImportMode.REPLACE,
        )
    }

    private fun sampleMeta(): ExtractionMeta = ExtractionMeta(
        extractedAt = 1L,
        deviceManufacturer = "OPPO",
        deviceModel = "Test",
        colorOsVersion = "16",
        xiaobuVersion = "1",
        encryptedSource = false,
        mediaIncluded = true,
        memoryCount = 1,
        collectionCount = 1,
        mediaCount = 1,
        rawDatabaseBytes = 272,
    )

    private fun emptyManifest(): ArchiveManifest = ArchiveManifest(
        createdAt = 1L,
        appVersion = "test",
        includeMedia = false,
    )

    private fun emptyData(): ArchiveDataDto = ArchiveDataDto(
        exportedAt = 1L,
        appVersion = "test",
        memories = emptyList(),
        collections = emptyList(),
    )

    private fun archive(
        manifest: ArchiveManifest,
        data: ArchiveDataDto,
        extraEntries: List<Pair<String, ByteArray>> = emptyList(),
        directoryEntries: List<String> = emptyList(),
    ): ByteArray = encrypt(rawArchive(manifest, data, extraEntries, directoryEntries), "test-password")

    private fun rawArchive(
        manifest: ArchiveManifest,
        data: ArchiveDataDto,
        extraEntries: List<Pair<String, ByteArray>> = emptyList(),
        directoryEntries: List<String> = emptyList(),
    ): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            put("manifest.json", AppJson.encodeToString(ArchiveManifest.serializer(), manifest).toByteArray())
            put("data.json", AppJson.encodeToString(ArchiveDataDto.serializer(), data).toByteArray())
            directoryEntries.forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.closeEntry()
            }
            extraEntries.forEach { (name, bytes) -> put(name, bytes) }
        }
        return output.toByteArray()
    }

    private fun encrypt(zipBytes: ByteArray, password: String): ByteArray {
        val output = ByteArrayOutputStream()
        MemoryArchiveCrypto.encrypt(
            input = ByteArrayInputStream(zipBytes),
            inputSize = zipBytes.size.toLong(),
            output = output,
            password = password.toCharArray(),
            iterations = 10_000,
            chunkSize = 4_096,
        )
        return output.toByteArray()
    }

    private fun assertRejected(bytes: ByteArray) {
        assertThrows(ArchiveImportException::class.java) {
            runBlocking {
                manager.importEncrypted(
                    input = ByteArrayInputStream(bytes),
                    password = "test-password".toCharArray(),
                    mode = ImportMode.REPLACE,
                    onProgress = {},
                )
            }
        }
    }

    private fun ByteArray.replaceBytes(old: ByteArray, replacement: ByteArray): ByteArray {
        require(old.size == replacement.size)
        val result = copyOf()
        var index = 0
        while (index <= result.size - old.size) {
            var matches = true
            for (offset in old.indices) {
                if (result[index + offset] != old[offset]) {
                    matches = false
                    break
                }
            }
            if (matches) {
                replacement.copyInto(result, index)
                index += old.size
            } else {
                index++
            }
        }
        return result
    }

    companion object {
        private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    }
}
