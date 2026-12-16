package com.memory.connect

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collect
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.data.AppPreferences
import com.memory.connect.sync.MemorySyncScheduler
import com.memory.connect.ui.MainViewModel
import com.memory.connect.ui.home.HomeScreen
import com.memory.connect.ui.memory.MemoriesScreen
import com.memory.connect.ui.memory.MemoryDetailScreen
import com.memory.connect.ui.settings.SettingsScreen
import com.memory.connect.ui.share.ShareScreen
import com.memory.connect.ui.theme.MemoryTheme
import com.memory.connect.ui.transfer.TransferScreen

private enum class MainTab(
    val label: String,
    val icon: ImageVector,
) {
    HOME("首页", Icons.Rounded.Home),
    MEMORIES("记忆", Icons.Rounded.Search),
    SHARE("共享", Icons.Rounded.Share),
    TRANSFER("迁移", Icons.Rounded.SwapHoriz),
    SETTINGS("设置", Icons.Rounded.Settings),
}

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MemorySyncScheduler.apply(this, AppPreferences(this).syncConfig)
        enableEdgeToEdge()
        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            MemoryTheme(dynamicColor = settings.dynamicColor) {
                MemoryApp(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun MemoryApp(viewModel: MainViewModel) {
    val stats by viewModel.stats.collectAsStateWithLifecycle()
    val collections by viewModel.collections.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val memoryTotal by viewModel.memoryTotal.collectAsStateWithLifecycle()
    val memoryLoading by viewModel.memoryLoading.collectAsStateWithLifecycle()
    val extractionState by viewModel.extractionState.collectAsStateWithLifecycle()
    val archiveState by viewModel.archiveState.collectAsStateWithLifecycle()
    val clients by viewModel.clients.collectAsStateWithLifecycle()
    val pendingOAuth by viewModel.pendingOAuth.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val mcpState by viewModel.mcpState.collectAsStateWithLifecycle()
    val syncRuntime by viewModel.syncRuntime.collectAsStateWithLifecycle()
    val datasetState by viewModel.datasetState.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableStateOf(MainTab.HOME) }
    var selectedDataset by rememberSaveable { mutableStateOf<String?>(null) }
    var detailUid by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }
    LaunchedEffect(settings.mcpConfig.enabled) {
        if (settings.mcpConfig.enabled && !mcpState.running && !mcpState.starting) {
            viewModel.startMcp()
        }
    }

    BackHandler(enabled = detailUid != null) {
        detailUid = null
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (detailUid == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    NavigationBar(
                        modifier = Modifier
                            .widthIn(max = 840.dp)
                            .fillMaxWidth(),
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        MainTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = selectedTab == tab,
                                onClick = {
                                    if (tab == MainTab.MEMORIES && selectedTab != MainTab.MEMORIES) {
                                        selectedDataset = null
                                    }
                                    selectedTab = tab
                                },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(tab.label) },
                                alwaysShowLabel = true,
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 840.dp)
                    .fillMaxWidth(),
            ) {
                val uid = detailUid
                if (uid != null) {
                    val memoryState by produceState<MemoryDto?>(
                        initialValue = memories.firstOrNull { it.uid == uid },
                        key1 = uid,
                    ) {
                        if (value == null) value = viewModel.loadMemory(uid)
                    }
                    val memory = memoryState
                    if (memory == null) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        MemoryDetailScreen(memory = memory, onBack = { detailUid = null })
                    }
                } else {
                    when (selectedTab) {
                        MainTab.HOME -> HomeScreen(
                            stats = stats,
                            recentMemories = memories.take(3),
                            extractionState = extractionState,
                            mcpState = mcpState,
                            onExtract = viewModel::extractFromDevice,
                            onDismissExtraction = viewModel::dismissExtractionMessage,
                            onOpenMemories = { selectedTab = MainTab.MEMORIES },
                            onOpenMemory = { memory ->
                                detailUid = memory.uid.ifBlank { memory.memoryId }
                            },
                            onOpenShare = { selectedTab = MainTab.SHARE },
                            onOpenTransfer = { selectedTab = MainTab.TRANSFER },
                            onOpenRecords = { dataset ->
                                selectedDataset = dataset
                                selectedTab = MainTab.MEMORIES
                            },
                        )

                        MainTab.MEMORIES -> MemoriesScreen(
                            memories = memories,
                            total = memoryTotal,
                            loading = memoryLoading,
                            collections = collections,
                            selectedDataset = selectedDataset,
                            datasetState = datasetState,
                            datasetCounts = stats.datasetCounts,
                            onSearch = viewModel::loadMemories,
                            onSelectDataset = { selectedDataset = it },
                            onLoadDataset = viewModel::loadDataset,
                            onMemoryClick = { memory ->
                                detailUid = memory.uid.ifBlank { memory.memoryId }
                            },
                            onOpenMemoryById = { memoryId ->
                                detailUid = memories.firstOrNull { it.uid == memoryId || it.memoryId == memoryId }
                                    ?.uid
                                    ?.ifBlank { memoryId }
                                    ?: "coloros:$memoryId"
                            },
                        )

                        MainTab.SHARE -> ShareScreen(
                            mcpState = mcpState,
                            settings = settings,
                            clients = clients,
                            pendingOAuth = pendingOAuth,
                            logs = logs,
                            onRefresh = viewModel::refreshAll,
                            onStartMcp = viewModel::startMcp,
                            onStopMcp = viewModel::stopMcp,
                            onSaveConfig = viewModel::saveMcpConfig,
                            onCreatePairing = viewModel::createPairingClient,
                            onRevealToken = viewModel::revealPairingToken,
                            onToggleClient = viewModel::setClientEnabled,
                            onRevokeClient = viewModel::revokeClient,
                            onApproveOAuth = { pending, scopes ->
                                viewModel.resolveOAuth(pending, true, scopes)
                            },
                            onDenyOAuth = { pending ->
                                viewModel.resolveOAuth(pending, false, emptySet())
                            },
                        )

                        MainTab.TRANSFER -> TransferScreen(
                            stats = stats,
                            state = archiveState,
                            onExport = viewModel::exportBackup,
                            onImport = viewModel::importBackup,
                            onDismissResult = viewModel::dismissArchiveResult,
                        )

                        MainTab.SETTINGS -> SettingsScreen(
                            stats = stats,
                            settings = settings,
                            syncRuntime = syncRuntime,
                            onDynamicColorChange = viewModel::setDynamicColor,
                            onSyncEnabledChange = viewModel::setSyncEnabled,
                            onSyncIntervalChange = viewModel::setSyncInterval,
                            onSyncIncludeMediaChange = viewModel::setSyncIncludeMedia,
                            onSyncNow = viewModel::syncNow,
                            onRefresh = viewModel::refreshAll,
                            onClearLibrary = viewModel::clearLibrary,
                        )
                    }
                }
            }
        }
    }
}
