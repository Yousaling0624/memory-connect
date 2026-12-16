package com.memory.connect

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.memory.connect.data.AppPreferences
import com.memory.connect.data.ImportMode
import com.memory.connect.data.LibraryRepository
import com.memory.connect.data.MediaRow
import com.memory.connect.data.MemoDatabase
import com.memory.connect.data.SyncConfig
import com.memory.connect.extract.ExtractedMedia
import com.memory.connect.extract.ParsedLibrary
import com.memory.connect.sdk.ApiMediaRef
import com.memory.connect.sdk.CollectionDto
import com.memory.connect.sdk.MemoryDto
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LibrarySyncTest {
    private lateinit var context: Context
    private lateinit var workDir: File
    private lateinit var database: MemoDatabase
    private lateinit var preferences: AppPreferences
    private lateinit var repository: LibraryRepository
    private lateinit var databaseName: String
    private lateinit var preferenceName: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val runId = UUID.randomUUID().toString().take(8)
        workDir = File(context.cacheDir, "sync-test-$runId").apply { mkdirs() }
        databaseName = "test-sync-$runId.db"
        preferenceName = "test-sync-$runId"
        database = MemoDatabase(context, databaseName)
        preferences = AppPreferences(context, preferenceName)
        repository = LibraryRepository(context, database, preferences, File(workDir, "library"))
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(databaseName)
        context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
        workDir.deleteRecursively()
    }

    @Test
    fun syncUpdatesOnlyChangedMemoriesAndDeletesRemovedData() {
        val mediaA = media("m1-a", "m1", "media-a".toByteArray())
        val mediaC = media("m3-c", "m3", "media-c".toByteArray())
        val initial = parsed(
            memories = listOf(
                memory("m1", "one", collections = listOf("c1"), media = listOf(mediaA.apiRef())),
                memory("m2", "two", collections = listOf("c1")),
                memory("m3", "three", collections = listOf("c1"), media = listOf(mediaC.apiRef())),
            ),
            collections = listOf(collection("c1", listOf("m1", "m2", "m3"))),
            datasets = mapOf("bills" to listOf(buildJsonObject { put("amount", JsonPrimitive(10)) })),
            media = listOf(mediaA, mediaC),
        )
        val first = repository.ingest(initial, null, ImportMode.SYNC)
        assertEquals(3, first.memoriesAdded)

        val mediaB = media("m1-b", "m1", "media-b".toByteArray())
        val next = parsed(
            memories = listOf(
                memory("m1", "one changed", collections = listOf("c2"), media = listOf(mediaB.apiRef())),
                memory("m2", "two", collections = listOf("c1")),
                memory("m4", "four", collections = listOf("c2")),
            ),
            collections = listOf(
                collection("c1", listOf("m2")),
                collection("c2", listOf("m1", "m4")),
            ),
            datasets = mapOf("bills" to emptyList()),
            media = listOf(mediaB),
        )

        val summary = repository.ingest(next, null, ImportMode.SYNC)

        assertEquals(1, summary.memoriesAdded)
        assertEquals(1, summary.memoriesUpdated)
        assertEquals(1, summary.memoriesDeleted)
        assertEquals(1, summary.memoriesUnchanged)
        assertEquals(1, summary.mediaAdded)
        assertEquals(2, summary.mediaRemoved)
        assertNull(repository.getMemory("coloros:m3"))
        assertEquals("one changed", repository.getMemory("coloros:m1")?.summary)
        assertEquals(listOf("c2"), repository.getMemory("coloros:m1")?.collections)
        assertEquals(listOf("c1", "c2"), repository.listCollections().collections.map { it.collectionId }.sorted())

        val remainingMedia = repository.allMediaRows()
        assertEquals(listOf("m1-b"), remainingMedia.map { it.id })
        assertNotNull(repository.mediaFile(remainingMedia.single()))
        assertFalse(File(repository.libraryDirectory(), "media/m1-a").exists())
        assertFalse(File(repository.libraryDirectory(), "media/m3-c").exists())
        assertTrue(File(repository.libraryDirectory(), "media/m1-b").readBytes().contentEquals("media-b".toByteArray()))
        assertEquals(0, repository.listDataset("bills", 20, 0).total)

        val unchanged = repository.ingest(
            next.copy(media = listOf(media("m1-b", "m1", "media-b".toByteArray()))),
            null,
            ImportMode.SYNC,
        )
        assertEquals(0, unchanged.memoriesAdded)
        assertEquals(0, unchanged.memoriesUpdated)
        assertEquals(0, unchanged.memoriesDeleted)
        assertEquals(3, unchanged.memoriesUnchanged)
        assertEquals(0, unchanged.mediaAdded)
        assertEquals(0, unchanged.mediaRemoved)
        assertEquals(0, unchanged.collectionsUpdated)
        assertEquals(0, unchanged.datasetsUpdated)
    }

    @Test
    fun textOnlySyncPreservesRetainedMediaButDeletesMediaOfRemovedMemories() {
        val mediaA = media("m1-a", "m1", "media-a".toByteArray())
        val mediaB = media("m2-b", "m2", "media-b".toByteArray())
        repository.ingest(
            parsed(
                memories = listOf(
                    memory("m1", "one", media = listOf(mediaA.apiRef())),
                    memory("m2", "two", media = listOf(mediaB.apiRef())),
                ),
                media = listOf(mediaA, mediaB),
            ),
            null,
            ImportMode.SYNC,
        )

        val summary = repository.ingest(
            parsed(
                memories = listOf(memory("m1", "one changed")),
            ),
            null,
            ImportMode.SYNC,
            preserveMissingMedia = true,
        )

        assertEquals(1, summary.memoriesUpdated)
        assertEquals(1, summary.memoriesDeleted)
        assertEquals(0, summary.mediaAdded)
        assertEquals(1, summary.mediaRemoved)
        val retained = repository.getMemory("coloros:m1")!!
        assertTrue(retained.hasMedia)
        assertEquals("m1-a", retained.media.single().id)
        assertEquals(listOf("m1-a"), repository.allMediaRows().map { it.id })
        assertNotNull(repository.mediaFile(repository.getMediaRow("m1-a")!!))
        assertFalse(File(repository.libraryDirectory(), "media/m2-b").exists())
        assertNull(repository.getMemory("coloros:m2"))
    }

    @Test
    fun syncPreferencesNormalizeIntervalsAndPersistStatus() {
        preferences.syncConfig = SyncConfig(enabled = true, intervalMinutes = 1, includeMedia = false)

        assertEquals(SyncConfig.MIN_INTERVAL_MINUTES, preferences.syncConfig.intervalMinutes)
        assertTrue(preferences.syncConfig.enabled)
        assertFalse(preferences.syncConfig.includeMedia)
    }

    private fun parsed(
        memories: List<MemoryDto>,
        collections: List<CollectionDto> = emptyList(),
        datasets: Map<String, List<kotlinx.serialization.json.JsonElement>> = emptyMap(),
        media: List<ExtractedMedia> = emptyList(),
    ): ParsedLibrary = ParsedLibrary(memories, collections, datasets, media)

    private fun memory(
        id: String,
        summary: String,
        collections: List<String> = emptyList(),
        media: List<ApiMediaRef> = emptyList(),
    ): MemoryDto = MemoryDto(
        uid = "coloros:$id",
        memoryId = id,
        summary = summary,
        dataText = summary,
        collectionIds = collections,
        collections = collections,
        screenshot = media.firstOrNull(),
        media = media,
        hasMedia = media.isNotEmpty(),
    )

    private fun collection(id: String, memoryIds: List<String>): CollectionDto = CollectionDto(
        collectionId = id,
        name = id,
        memoryCount = memoryIds.size,
        memoryIds = memoryIds,
    )

    private fun media(id: String, memoryId: String, bytes: ByteArray): ExtractedMedia {
        val source = File(workDir, "source-$id").apply { writeBytes(bytes) }
        return ExtractedMedia(
            row = MediaRow(
                id = id,
                memoryUid = "coloros:$memoryId",
                kind = "ATTACHMENT",
                relativePath = "",
                fileName = "$id.txt",
                mimeType = "text/plain",
                sizeBytes = bytes.size.toLong(),
                sha256 = com.memory.connect.util.sha256Hex(bytes),
                attachmentId = id,
            ),
            sourceFile = source,
        )
    }

    private fun ExtractedMedia.apiRef(): ApiMediaRef = ApiMediaRef(
        id = row.id,
        kind = row.kind,
        fileName = row.fileName,
        mimeType = row.mimeType,
        sizeBytes = row.sizeBytes,
        attachmentId = row.attachmentId,
    )
}
