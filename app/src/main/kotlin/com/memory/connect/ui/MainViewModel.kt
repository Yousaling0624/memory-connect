package com.memory.connect.ui

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.memory.connect.AppGraph
import com.memory.connect.archive.ArchiveProgress
import com.memory.connect.data.AccessLogEntry
import com.memory.connect.data.ClientRecord
import com.memory.connect.data.ExtractionMeta
import com.memory.connect.data.ImportMode
import com.memory.connect.data.ImportSummary
import com.memory.connect.data.LibraryStats
import com.memory.connect.data.McpConfig
import com.memory.connect.data.OAuthPendingRecord
import com.memory.connect.data.PairingTokenConfig
import com.memory.connect.data.SyncConfig
import com.memory.connect.data.SyncStatus
import com.memory.connect.extract.ExtractProgress
import com.memory.connect.mcp.McpForegroundService
import com.memory.connect.mcp.McpServerState
import com.memory.connect.mcp.NetworkConfigResolver
import com.memory.connect.sdk.CollectionDto
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.sync.MemorySyncScheduler
import com.memory.connect.sync.SyncRuntimeState
import com.memory.connect.sync.SyncTrigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

sealed interface ExtractionUiState {
    data object Idle : ExtractionUiState
    data class Running(val progress: ExtractProgress) : ExtractionUiState
    data class Completed(val meta: ExtractionMeta) : ExtractionUiState
    data class Failed(val message: String) : ExtractionUiState
}

sealed interface ArchiveUiState {
    data object Idle : ArchiveUiState
    data class Exporting(val progress: ArchiveProgress) : ArchiveUiState
    data class Importing(val progress: ArchiveProgress) : ArchiveUiState
    data class Exported(val includeMedia: Boolean) : ArchiveUiState
    data class Imported(val summary: ImportSummary, val mode: ImportMode) : ArchiveUiState
    data class Failed(val title: String, val message: String) : ArchiveUiState
}

data class SettingsUiState(
    val dynamicColor: Boolean,
    val mcpConfig: McpConfig,
    val syncConfig: SyncConfig,
    val syncStatus: SyncStatus?,
)

data class DatasetUiState(
    val dataset: String? = null,
    val items: List<JsonElement> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = false,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val graph = AppGraph.from(application)

    private val _stats = MutableStateFlow(LibraryStats())
    val stats: StateFlow<LibraryStats> = _stats.asStateFlow()

    private val _collections = MutableStateFlow<List<CollectionDto>>(emptyList())
    val collections: StateFlow<List<CollectionDto>> = _collections.asStateFlow()

    private val _memories = MutableStateFlow<List<MemoryDto>>(emptyList())
    val memories: StateFlow<List<MemoryDto>> = _memories.asStateFlow()

    private val _memoryTotal = MutableStateFlow(0)
    val memoryTotal: StateFlow<Int> = _memoryTotal.asStateFlow()

    private val _memoryLoading = MutableStateFlow(false)
    val memoryLoading: StateFlow<Boolean> = _memoryLoading.asStateFlow()

    private val _extractionState = MutableStateFlow<ExtractionUiState>(ExtractionUiState.Idle)
    val extractionState: StateFlow<ExtractionUiState> = _extractionState.asStateFlow()

    private val _archiveState = MutableStateFlow<ArchiveUiState>(ArchiveUiState.Idle)
    val archiveState: StateFlow<ArchiveUiState> = _archiveState.asStateFlow()

    private val _clients = MutableStateFlow<List<ClientRecord>>(emptyList())
    val clients: StateFlow<List<ClientRecord>> = _clients.asStateFlow()

    private val _pendingOAuth = MutableStateFlow<List<OAuthPendingRecord>>(emptyList())
    val pendingOAuth: StateFlow<List<OAuthPendingRecord>> = _pendingOAuth.asStateFlow()

    private val _logs = MutableStateFlow<List<AccessLogEntry>>(emptyList())
    val logs: StateFlow<List<AccessLogEntry>> = _logs.asStateFlow()

    private val _datasetState = MutableStateFlow(DatasetUiState())
    val datasetState: StateFlow<DatasetUiState> = _datasetState.asStateFlow()

    private val _settings = MutableStateFlow(
        SettingsUiState(
            dynamicColor = graph.preferences.dynamicColor,
            mcpConfig = graph.preferences.mcpConfig,
            syncConfig = graph.preferences.syncConfig,
            syncStatus = graph.preferences.syncStatus,
        ),
    )
    val settings: StateFlow<SettingsUiState> = _settings.asStateFlow()

    private val _syncRuntime = MutableStateFlow(SyncRuntimeState())
    val syncRuntime: StateFlow<SyncRuntimeState> = _syncRuntime.asStateFlow()

    val mcpState: StateFlow<McpServerState> = graph.mcp.state

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var searchJob: Job? = null
    private var datasetJob: Job? = null
    private var searchedLimit = 60

    init {
        refreshAll()
        viewModelScope.launch {
            graph.mcp.state.collect { state ->
                if (!state.running && !state.starting) {
                    val persisted = graph.preferences.mcpConfig
                    _settings.value = _settings.value.copy(mcpConfig = persisted)
                }
            }
        }
        viewModelScope.launch {
            graph.sync.runtime.collect { runtime ->
                _syncRuntime.value = runtime
            }
        }
        viewModelScope.launch {
            graph.sync.updates.collect {
                _settings.value = _settings.value.copy(
                    syncConfig = graph.preferences.syncConfig,
                    syncStatus = graph.preferences.syncStatus,
                )
                refreshData()
            }
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            refreshData()
        }
    }

    private suspend fun refreshData() {
        withContext(Dispatchers.IO) {
            val newStats = graph.library.stats()
            val newCollections = graph.library.listCollections().collections
            val page = graph.library.searchMemories(
                query = null,
                collectionId = null,
                limit = searchedLimit,
                offset = 0,
                scopes = MemoryScope.entries.toSet(),
            )
            val newClients = graph.access.listClients()
            val newPending = graph.access.listPendingOAuth()
            val newLogs = graph.access.listAccessLogs()
            graph.access.cleanupExpired()
            _stats.value = newStats
            _collections.value = newCollections
            _memories.value = page.items
            _memoryTotal.value = page.total
            _clients.value = newClients
            _pendingOAuth.value = newPending
            _logs.value = newLogs
        }
    }

    fun loadMemories(query: String, collectionId: String?, limit: Int = 60) {
        searchedLimit = limit.coerceIn(20, 500)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _memoryLoading.value = true
            try {
                val page = withContext(Dispatchers.IO) {
                    graph.library.searchMemories(
                        query = query.trim().takeIf { it.isNotEmpty() },
                        collectionId = collectionId,
                        limit = searchedLimit,
                        offset = 0,
                        scopes = MemoryScope.entries.toSet(),
                    )
                }
                _memories.value = page.items
                _memoryTotal.value = page.total
            } catch (error: Exception) {
                _messages.tryEmit(error.message ?: "读取记忆失败")
            } finally {
                _memoryLoading.value = false
            }
        }
    }

    suspend fun loadMemory(uid: String): MemoryDto? = withContext(Dispatchers.IO) {
        graph.library.getMemory(uid, MemoryScope.entries.toSet())
    }

    fun loadDataset(dataset: String, limit: Int = 200) {
        val safeLimit = limit.coerceIn(20, 500)
        datasetJob?.cancel()
        val current = _datasetState.value
        _datasetState.value = if (current.dataset == dataset) {
            current.copy(loading = true)
        } else {
            DatasetUiState(dataset = dataset, loading = true)
        }
        datasetJob = viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    graph.library.listDataset(dataset, safeLimit, 0)
                }
                _datasetState.value = DatasetUiState(
                    dataset = dataset,
                    items = page.items,
                    total = page.total,
                    loading = false,
                )
            } catch (error: Exception) {
                _datasetState.value = DatasetUiState(dataset = dataset, loading = false)
                _messages.tryEmit(error.message ?: "读取记录失败")
            }
        }
    }

    fun extractFromDevice(includeMedia: Boolean) {
        if (_extractionState.value is ExtractionUiState.Running) return
        viewModelScope.launch {
            _extractionState.value = ExtractionUiState.Running(
                ExtractProgress(
                    phase = com.memory.connect.extract.ExtractPhase.CHECKING,
                    message = "正在准备提取",
                ),
            )
            try {
                val result = graph.sync.extractManually(includeMedia) { progress ->
                    _extractionState.value = ExtractionUiState.Running(progress)
                }
                if (result == null) {
                    _extractionState.value = ExtractionUiState.Failed("已有提取或同步任务正在运行")
                    return@launch
                }
                val meta = result.meta
                _extractionState.value = ExtractionUiState.Completed(meta)
                refreshData()
                _messages.tryEmit("已提取 ${meta.memoryCount} 条记忆")
            } catch (error: Throwable) {
                _extractionState.value = ExtractionUiState.Failed(
                    error.message ?: "提取失败，请检查 root 授权与小布记忆版本",
                )
            }
        }
    }

    fun dismissExtractionMessage() {
        if (_extractionState.value !is ExtractionUiState.Running) {
            _extractionState.value = ExtractionUiState.Idle
        }
    }

    fun exportBackup(uri: Uri, includeMedia: Boolean, password: CharArray) {
        if (_archiveState.value is ArchiveUiState.Exporting || _archiveState.value is ArchiveUiState.Importing) {
            password.fill('\u0000')
            _messages.tryEmit("已有迁移任务正在运行")
            return
        }
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            _archiveState.value = ArchiveUiState.Exporting(
                ArchiveProgress(
                    phase = com.memory.connect.archive.ArchivePhase.PREPARING,
                    message = "正在准备加密备份",
                ),
            )
            try {
                withContext(Dispatchers.IO) {
                    val output = resolver.openOutputStream(uri, "wt")
                        ?: resolver.openOutputStream(uri)
                        ?: error("无法打开导出文件")
                    output.use { stream ->
                        graph.archive.exportEncrypted(
                            includeMedia = includeMedia,
                            password = password.copyOf(),
                            output = stream,
                            onProgress = { progress ->
                                _archiveState.value = ArchiveUiState.Exporting(progress)
                            },
                        )
                    }
                }
                password.fill('\u0000')
                _archiveState.value = ArchiveUiState.Exported(includeMedia)
                _messages.tryEmit("加密备份已保存")
            } catch (error: Throwable) {
                password.fill('\u0000')
                withContext(Dispatchers.IO) {
                    runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                }
                _archiveState.value = ArchiveUiState.Failed(
                    title = "导出失败",
                    message = error.message ?: "无法生成加密备份",
                )
            }
        }
    }

    fun importBackup(uri: Uri, password: CharArray, mode: ImportMode) {
        if (_archiveState.value is ArchiveUiState.Exporting || _archiveState.value is ArchiveUiState.Importing) {
            password.fill('\u0000')
            _messages.tryEmit("已有迁移任务正在运行")
            return
        }
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            _archiveState.value = ArchiveUiState.Importing(
                ArchiveProgress(
                    phase = com.memory.connect.archive.ArchivePhase.DECRYPTING,
                    message = "正在读取加密备份",
                ),
            )
            try {
                val summary = withContext(Dispatchers.IO) {
                    val input = resolver.openInputStream(uri) ?: error("无法打开备份文件")
                    input.use { stream ->
                        graph.archive.importEncrypted(
                            input = stream,
                            password = password.copyOf(),
                            mode = mode,
                            onProgress = { progress ->
                                _archiveState.value = ArchiveUiState.Importing(progress)
                            },
                        )
                    }
                }
                password.fill('\u0000')
                _archiveState.value = ArchiveUiState.Imported(summary, mode)
                refreshData()
                _messages.tryEmit("已导入 ${summary.memoriesAdded + summary.memoriesUpdated} 条记忆")
            } catch (error: Throwable) {
                password.fill('\u0000')
                _archiveState.value = ArchiveUiState.Failed(
                    title = "导入失败",
                    message = error.message ?: "无法导入这个备份",
                )
            }
        }
    }

    fun dismissArchiveResult() {
        if (_archiveState.value !is ArchiveUiState.Exporting && _archiveState.value !is ArchiveUiState.Importing) {
            _archiveState.value = ArchiveUiState.Idle
        }
    }

    fun clearLibrary() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                graph.library.clearLibrary()
                graph.extractor.cleanup()
            }
            _extractionState.value = ExtractionUiState.Idle
            refreshData()
            _messages.tryEmit("本机资料库已清空")
        }
    }

    fun setDynamicColor(enabled: Boolean) {
        graph.preferences.dynamicColor = enabled
        _settings.value = _settings.value.copy(dynamicColor = enabled)
    }

    fun setSyncEnabled(enabled: Boolean) {
        updateSyncConfig { it.copy(enabled = enabled) }
    }

    fun setSyncInterval(minutes: Int) {
        updateSyncConfig { it.copy(intervalMinutes = minutes) }
    }

    fun setSyncIncludeMedia(includeMedia: Boolean) {
        updateSyncConfig { it.copy(includeMedia = includeMedia) }
    }

    private fun updateSyncConfig(transform: (SyncConfig) -> SyncConfig) {
        val updated = transform(graph.preferences.syncConfig).normalized()
        graph.preferences.syncConfig = updated
        val scheduled = MemorySyncScheduler.apply(getApplication(), updated)
        _settings.value = _settings.value.copy(syncConfig = updated)
        if (!scheduled) {
            _messages.tryEmit("系统未能安排定时同步，请稍后重试")
        }
    }

    fun syncNow() {
        if (_syncRuntime.value.running) {
            _messages.tryEmit("已有提取或同步任务正在运行")
            return
        }
        viewModelScope.launch {
            try {
                val result = graph.sync.sync(SyncTrigger.MANUAL)
                if (result == null) {
                    _messages.tryEmit("已有提取或同步任务正在运行")
                } else {
                    val summary = result.summary
                    _messages.tryEmit(
                        "同步完成：新增 ${summary.memoriesAdded}，更新 ${summary.memoriesUpdated}，" +
                            "删除 ${summary.memoriesDeleted}",
                    )
                }
            } catch (error: Throwable) {
                _messages.tryEmit(error.message ?: "同步失败，请检查 root 授权与小布记忆版本")
            }
        }
    }

    fun saveMcpConfig(config: McpConfig) {
        val normalized = config.copy(
            port = config.port.coerceIn(1024, 65535),
            publicBaseUrl = config.publicBaseUrl.trim(),
        )
        val previous = graph.preferences.mcpConfig
        graph.preferences.mcpConfig = normalized.copy(enabled = previous.enabled)
        _settings.value = _settings.value.copy(mcpConfig = graph.preferences.mcpConfig.copy(enabled = previous.enabled))
        viewModelScope.launch {
            val wasActive = mcpState.value.running || mcpState.value.starting || previous.enabled
            if (wasActive) {
                graph.mcp.stopServer(disable = false)
                McpForegroundService.start(getApplication())
            } else {
                graph.mcp.refreshBaseUrls()
            }
            _messages.tryEmit(if (wasActive) "共享设置已保存，MCP 服务正在重启" else "共享设置已保存")
        }
    }

    fun startMcp() {
        graph.mcp.clearError()
        McpForegroundService.start(getApplication())
    }

    fun stopMcp() {
        viewModelScope.launch {
            graph.mcp.stopServer(disable = true)
            _settings.value = _settings.value.copy(mcpConfig = graph.preferences.mcpConfig)
            McpForegroundService.stop(getApplication())
            _messages.tryEmit("MCP 服务已停止")
        }
    }

    suspend fun createPairingClient(name: String, scopes: Set<MemoryScope>): PairingTokenConfig =
        withContext(Dispatchers.IO) {
            val (client, token) = graph.access.createPairingClient(name, scopes)
            _clients.value = graph.access.listClients()
            val base = mcpState.value.canonicalBaseUrl
                ?: NetworkConfigResolver.resolveBaseUrls(graph.preferences.mcpConfig).first()
            PairingTokenConfig(
                url = "$base/mcp",
                clientId = client.id,
                clientName = client.name,
                token = token,
                scopes = client.scopes,
            )
        }

    fun revealPairingToken(clientId: String): String? = graph.access.revealPairingToken(clientId)

    fun setClientEnabled(clientId: String, enabled: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { graph.access.setClientEnabled(clientId, enabled) }
            refreshData()
        }
    }

    fun revokeClient(clientId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { graph.access.revokeClient(clientId) }
            refreshData()
            _messages.tryEmit("授权已撤销")
        }
    }

    fun resolveOAuth(pending: OAuthPendingRecord, approve: Boolean, scopes: Set<MemoryScope>) {
        viewModelScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                graph.access.resolvePendingOAuth(pending.id, approve, scopes)
            }
            refreshData()
            _messages.tryEmit(
                if (!resolved) {
                    "授权请求已过期或已处理"
                } else {
                    if (approve) "已批准 ${pending.clientName} 的授权请求" else "已拒绝 ${pending.clientName}"
                },
            )
        }
    }
}
