package com.memory.connect.sync

import com.memory.connect.data.AppPreferences
import com.memory.connect.data.ExtractionMeta
import com.memory.connect.data.ImportMode
import com.memory.connect.data.ImportSummary
import com.memory.connect.data.LibraryRepository
import com.memory.connect.data.SyncStatus
import com.memory.connect.extract.ColorOsExtractor
import com.memory.connect.extract.ExtractProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

enum class SyncTrigger(val storageValue: String) {
    PERIODIC("periodic"),
    MANUAL("manual"),
}

data class SyncRuntimeState(
    val running: Boolean = false,
    val syncRunning: Boolean = false,
    val progress: ExtractProgress? = null,
)

data class ExtractionRunResult(
    val meta: ExtractionMeta,
    val summary: ImportSummary,
)

class MemorySyncManager(
    private val extractor: ColorOsExtractor,
    private val library: LibraryRepository,
    private val preferences: AppPreferences,
) {
    private val runMutex = Mutex()

    private val _runtime = MutableStateFlow(SyncRuntimeState())
    val runtime: StateFlow<SyncRuntimeState> = _runtime.asStateFlow()

    private val _updates = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val updates: SharedFlow<Unit> = _updates.asSharedFlow()

    suspend fun extractManually(
        includeMedia: Boolean,
        onProgress: (ExtractProgress) -> Unit,
    ): ExtractionRunResult? = runExclusive {
        execute(
            includeMedia = includeMedia,
            mode = ImportMode.MERGE,
            trigger = null,
            onProgress = onProgress,
        )
    }

    suspend fun sync(
        trigger: SyncTrigger,
        includeMedia: Boolean = preferences.syncConfig.includeMedia,
        onProgress: (ExtractProgress) -> Unit = {},
    ): ExtractionRunResult? = runExclusive {
        execute(
            includeMedia = includeMedia,
            mode = ImportMode.SYNC,
            trigger = trigger,
            onProgress = onProgress,
        )
    }

    private suspend fun runExclusive(block: suspend () -> ExtractionRunResult): ExtractionRunResult? {
        if (!runMutex.tryLock()) return null
        return try {
            block()
        } finally {
            runMutex.unlock()
        }
    }

    private suspend fun execute(
        includeMedia: Boolean,
        mode: ImportMode,
        trigger: SyncTrigger?,
        onProgress: (ExtractProgress) -> Unit,
    ): ExtractionRunResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val previousStatus = preferences.syncStatus
        if (mode == ImportMode.SYNC && trigger != null) {
            preferences.syncStatus = previousStatus?.copy(
                lastAttemptAt = startedAt,
                lastTrigger = trigger.storageValue,
                lastError = null,
            ) ?: SyncStatus(
                lastAttemptAt = startedAt,
                lastTrigger = trigger.storageValue,
            )
        }
        _runtime.value = SyncRuntimeState(
            running = true,
            syncRunning = mode == ImportMode.SYNC,
        )
        try {
            val (extracted, meta) = extractor.extract(includeMedia) { progress ->
                _runtime.value = SyncRuntimeState(
                    running = true,
                    syncRunning = mode == ImportMode.SYNC,
                    progress = progress,
                )
                onProgress(progress)
            }
            val summary = library.ingest(
                parsed = extracted.parsed,
                rawDatabase = extracted.rawDatabaseFile,
                mode = mode,
                preserveMissingMedia = mode == ImportMode.SYNC && !includeMedia,
            )
            preferences.extractionMeta = meta
            if (mode == ImportMode.SYNC && trigger != null) {
                preferences.syncStatus = SyncStatus(
                    lastAttemptAt = startedAt,
                    lastSuccessAt = System.currentTimeMillis(),
                    lastError = null,
                    lastTrigger = trigger.storageValue,
                    memoriesAdded = summary.memoriesAdded,
                    memoriesUpdated = summary.memoriesUpdated,
                    memoriesDeleted = summary.memoriesDeleted,
                    memoriesUnchanged = summary.memoriesUnchanged,
                    collectionsUpdated = summary.collectionsUpdated,
                    datasetsUpdated = summary.datasetsUpdated,
                    mediaAdded = summary.mediaAdded,
                    mediaRemoved = summary.mediaRemoved,
                )
            }
            _updates.tryEmit(Unit)
            ExtractionRunResult(meta, summary)
        } catch (error: CancellationException) {
            recordFailure(mode, trigger, startedAt, "同步任务已取消")
            throw error
        } catch (error: Throwable) {
            recordFailure(
                mode = mode,
                trigger = trigger,
                startedAt = startedAt,
                message = error.message ?: "同步失败，请检查 root 授权与小布记忆版本",
            )
            throw error
        } finally {
            runCatching { extractor.cleanup() }
            _runtime.value = SyncRuntimeState()
        }
    }

    private fun recordFailure(
        mode: ImportMode,
        trigger: SyncTrigger?,
        startedAt: Long,
        message: String,
    ) {
        if (mode == ImportMode.SYNC && trigger != null) {
            preferences.syncStatus = preferences.syncStatus?.copy(
                lastAttemptAt = startedAt,
                lastTrigger = trigger.storageValue,
                lastError = message,
            )
        }
        _updates.tryEmit(Unit)
    }
}
