package com.memory.connect.ui.share

import android.Manifest
import android.content.ClipData
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.memory.connect.data.AccessLogEntry
import com.memory.connect.data.ClientRecord
import com.memory.connect.data.McpConfig
import com.memory.connect.data.OAuthPendingRecord
import com.memory.connect.data.PairingTokenConfig
import com.memory.connect.mcp.McpServerState
import com.memory.connect.mcp.NetworkConfigResolver
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.ui.SettingsUiState
import com.memory.connect.ui.components.NoteCard
import com.memory.connect.ui.components.SectionHeader
import com.memory.connect.ui.components.scopeDisplayName
import com.memory.connect.ui.components.scopesReadable
import com.memory.connect.util.formatTimestamp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.URI

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareScreen(
    mcpState: McpServerState,
    settings: SettingsUiState,
    clients: List<ClientRecord>,
    pendingOAuth: List<OAuthPendingRecord>,
    logs: List<AccessLogEntry>,
    onRefresh: () -> Unit,
    onStartMcp: () -> Unit,
    onStopMcp: () -> Unit,
    onSaveConfig: (McpConfig) -> Unit,
    onCreatePairing: suspend (String, Set<MemoryScope>) -> PairingTokenConfig,
    onRevealToken: (String) -> String?,
    onToggleClient: (String, Boolean) -> Unit,
    onRevokeClient: (String) -> Unit,
    onApproveOAuth: (OAuthPendingRecord, Set<MemoryScope>) -> Unit,
    onDenyOAuth: (OAuthPendingRecord) -> Unit,
) {
    var section by rememberSaveable { mutableIntStateOf(0) }
    var showConfigDialog by rememberSaveable { mutableStateOf(false) }
    var showCreatePairing by rememberSaveable { mutableStateOf(false) }
    var tokenDialog by remember { mutableStateOf<PairingTokenConfig?>(null) }
    var reviewPending by remember { mutableStateOf<OAuthPendingRecord?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val copyText: (String) -> Unit = { text ->
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Memory Connect", text)))
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, section) {
        if (section == 1 || section == 2) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    onRefresh()
                    delay(2_000)
                }
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { onStartMcp() }

    fun startWithPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onStartMcp()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "共享",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "通过 MCP 或应用授权，把记忆只读地交给可信客户端",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = section == 0,
                    onClick = { section = 0 },
                    label = { Text("MCP 服务") },
                )
                FilterChip(
                    selected = section == 1,
                    onClick = { section = 1 },
                    label = {
                        Text(
                            if (pendingOAuth.isEmpty()) "应用授权" else "应用授权 (${pendingOAuth.size})",
                        )
                    },
                )
                FilterChip(
                    selected = section == 2,
                    onClick = { section = 2 },
                    label = { Text("访问记录") },
                )
            }
        }

        when (section) {
            0 -> {
                item {
                    McpStatusCard(
                        state = mcpState,
                        config = settings.mcpConfig,
                        onStart = ::startWithPermission,
                        onStop = onStopMcp,
                        onEdit = { showConfigDialog = true },
                        onCopy = copyText,
                    )
                }
                item {
                    Card(
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "让 Claude、ChatGPT 等助手连接",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "在支持远程 MCP 的助手中填写上方的 /mcp 地址。客户端会自动发现 OAuth 2.1 + PKCE，并在本页“应用授权”中等待你确认；敏感记录与媒体可单独关闭，也可拒绝整项授权。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            HorizontalDivider()
                            Text(
                                text = "兼容只支持静态请求头的客户端：创建配对令牌后，把 Authorization: Bearer … 放进客户端配置。令牌只保存在本机 Android Keystore 加密存储中，可随时撤销。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            NoteCard(
                                text = "公网访问需要你自行提供 HTTPS 反向隧道（如 Tailscale Funnel、Cloudflare Tunnel）；Memory Connect 不代管中转服务器，也不会把记忆上传到云端。",
                                icon = Icons.Rounded.Lock,
                            )
                        }
                    }
                }
                val pairingClients = clients.filter { it.kind == "pairing" }
                item {
                    SectionHeader(
                        title = "配对令牌",
                        subtitle = "适合 mcp-remote 等支持自定义请求头的客户端",
                        actionLabel = "创建",
                        onAction = { showCreatePairing = true },
                    )
                }
                if (pairingClients.isEmpty()) {
                    item {
                        NoteCard(
                            text = "还没有配对令牌。点击“创建”，为某个 AI 助手生成独立、可撤销的只读 Token。",
                            icon = Icons.Rounded.Key,
                        )
                    }
                } else {
                    items(pairingClients.size, key = { pairingClients[it].id }) { index ->
                        val client = pairingClients[index]
                        PairingClientCard(
                            client = client,
                            onReveal = {
                                val token = onRevealToken(client.id)
                                if (token != null) {
                                    val base = mcpState.canonicalBaseUrl
                                        ?: mcpState.baseUrls.firstOrNull()
                                        ?: "http://127.0.0.1:${settings.mcpConfig.port}"
                                    tokenDialog = PairingTokenConfig(
                                        url = "$base/mcp",
                                        clientId = client.id,
                                        clientName = client.name,
                                        token = token,
                                        scopes = client.scopes,
                                    )
                                }
                            },
                            onToggle = { enabled -> onToggleClient(client.id, enabled) },
                            onRevoke = { onRevokeClient(client.id) },
                        )
                    }
                }
            }

            1 -> {
                if (pendingOAuth.isNotEmpty()) {
                    item {
                        SectionHeader(
                            title = "待批准的 OAuth 请求",
                            subtitle = "浏览器中的客户端正在等待这台手机确认",
                        )
                    }
                    items(pendingOAuth.size, key = { pendingOAuth[it].id }) { index ->
                        val pending = pendingOAuth[index]
                        PendingOAuthCard(
                            pending = pending,
                            onReview = { reviewPending = pending },
                            onDeny = { onDenyOAuth(pending) },
                        )
                    }
                }
                val grantClients = clients.filter { it.kind == "oauth" || it.kind == "app" }
                item {
                    SectionHeader(
                        title = "已接入的客户端与应用",
                        subtitle = "SDK / ContentProvider 只允许读取你逐项授予的范围",
                        actionLabel = "刷新",
                        onAction = onRefresh,
                    )
                }
                if (grantClients.isEmpty()) {
                    item {
                        NoteCard(
                            text = "还没有应用或 OAuth 客户端。第三方 App 接入 SDK 后会弹出本机授权页；OAuth 客户端会在上方显示待批准请求。",
                            icon = Icons.Rounded.Apps,
                        )
                    }
                } else {
                    items(grantClients.size, key = { grantClients[it].id }) { index ->
                        val client = grantClients[index]
                        GrantClientCard(
                            client = client,
                            onToggle = { enabled -> onToggleClient(client.id, enabled) },
                            onRevoke = { onRevokeClient(client.id) },
                        )
                    }
                }
                item {
                    NoteCard(
                        text = "其他 App 通过官方 SDK AAR 调用只读 ContentProvider。Memory Connect 会校验调用方 UID 与 APK 签名证书，因此其他应用无法冒充已授权应用。",
                        icon = Icons.Rounded.Lock,
                    )
                }
            }

            else -> {
                item {
                    SectionHeader(
                        title = "访问记录",
                        subtitle = "最近 1,500 次读取操作，只记录操作类型与结果",
                        actionLabel = "刷新",
                        onAction = onRefresh,
                    )
                }
                if (logs.isEmpty()) {
                    item {
                        NoteCard(
                            text = "还没有访问记录。MCP 客户端或第三方 App 读取记忆后，会在这里留下可审计记录。",
                            icon = Icons.Rounded.CheckCircle,
                        )
                    }
                } else {
                    items(logs.size, key = { logs[it].id }) { index ->
                        AccessLogCard(logs[index])
                    }
                }
            }
        }
    }

    if (showConfigDialog) {
        McpConfigDialog(
            config = settings.mcpConfig,
            onDismiss = { showConfigDialog = false },
            onSave = { config ->
                showConfigDialog = false
                onSaveConfig(config)
            },
        )
    }
    if (showCreatePairing) {
        CreatePairingDialog(
            onDismiss = { showCreatePairing = false },
            onCreate = { name, scopes ->
                showCreatePairing = false
                scope.launch {
                    runCatching { onCreatePairing(name, scopes) }
                        .onSuccess { tokenDialog = it }
                }
            },
        )
    }
    tokenDialog?.let { config ->
        TokenConfigDialog(
            config = config,
            onDismiss = { tokenDialog = null },
            onCopy = copyText,
        )
    }
    reviewPending?.let { pending ->
        OAuthReviewDialog(
            pending = pending,
            onDismiss = { reviewPending = null },
            onResolve = { approve, scopes ->
                reviewPending = null
                if (approve) onApproveOAuth(pending, scopes) else onDenyOAuth(pending)
            },
        )
    }
}

@Composable
private fun McpStatusCard(
    state: McpServerState,
    config: McpConfig,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onEdit: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val endpoint = (state.canonicalBaseUrl ?: "http://127.0.0.1:${config.port}") + "/mcp"
    val active = state.running || state.starting
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (state.running) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (state.running) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (state.running) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (state.running) Icons.Rounded.Share else Icons.Rounded.Lock,
                        contentDescription = null,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            state.running -> "MCP 服务运行中"
                            state.starting -> "正在启动 MCP 服务"
                            else -> "MCP 服务未开启"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = when {
                            state.running && config.allowLan -> "局域网可访问 · 需要 Token 或 OAuth"
                            state.running -> "仅本机 127.0.0.1 可访问"
                            else -> "开启后仅提供只读工具，不会修改记忆"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Streamable HTTP 端点",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SelectionContainer {
                            Text(
                                text = endpoint,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(onClick = { onCopy(endpoint) }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "复制端点")
                    }
                }
            }

            if (state.running && state.baseUrls.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "本机可用地址",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.baseUrls.forEach { base ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "$base/mcp",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(
                                onClick = { onCopy("$base/mcp") },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = "复制地址",
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (!state.error.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, null, modifier = Modifier.size(20.dp))
                        Text(state.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = if (active) onStop else onStart,
                    enabled = !state.starting,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (active) Icons.Rounded.Stop else Icons.Rounded.Share,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        when {
                            state.starting -> "正在启动…"
                            state.running -> "停止服务"
                            else -> "开启服务"
                        },
                    )
                }
                OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("连接设置")
                }
            }
        }
    }
}

@Composable
private fun PairingClientCard(
    client: ClientRecord,
    onReveal: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRevoke: () -> Unit,
) {
    ClientCardShell(
        client = client,
        icon = Icons.Rounded.Key,
        onToggle = onToggle,
        onRevoke = onRevoke,
    ) {
        FilledTonalButton(onClick = onReveal, enabled = client.enabled) {
            Icon(Icons.Rounded.Visibility, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text("查看 Token 与配置")
        }
    }
}

@Composable
private fun GrantClientCard(
    client: ClientRecord,
    onToggle: (Boolean) -> Unit,
    onRevoke: () -> Unit,
) {
    val icon = when (client.kind) {
        "app" -> Icons.Rounded.Apps
        "oauth" -> Icons.Rounded.Link
        else -> Icons.Rounded.Key
    }
    ClientCardShell(
        client = client,
        icon = icon,
        onToggle = onToggle,
        onRevoke = onRevoke,
        subtitle = when (client.kind) {
            "app" -> client.packageName ?: "第三方应用"
            "oauth" -> "OAuth 2.1 · ${client.id.take(18)}…"
            else -> client.kind
        },
    )
}

@Composable
private fun ClientCardShell(
    client: ClientRecord,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onToggle: (Boolean) -> Unit,
    onRevoke: () -> Unit,
    subtitle: String? = null,
    footer: @Composable (() -> Unit)? = null,
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (client.enabled) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (client.enabled) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(42.dp),
                ) {
                    Icon(icon, null, modifier = Modifier.padding(10.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = client.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle ?: "${client.kind} 客户端",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(checked = client.enabled, onCheckedChange = onToggle)
            }
            Text(
                text = "权限：${scopesReadable(client.scopes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = buildString {
                        append("创建于 ${formatTimestamp(client.createdAt)?.take(16) ?: "-"}")
                        client.lastUsedAt?.let { append(" · 最近使用 ${formatTimestamp(it)?.take(16)}") }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRevoke) {
                    Icon(Icons.Rounded.Delete, null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.size(5.dp))
                    Text("撤销")
                }
            }
            footer?.invoke()
        }
    }
}

@Composable
private fun PendingOAuthCard(
    pending: OAuthPendingRecord,
    onReview: () -> Unit,
    onDeny: () -> Unit,
) {
    val redirectHost = runCatching { URI(pending.redirectUri).host ?: pending.redirectUri }
        .getOrDefault(pending.redirectUri)
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    Icons.Rounded.Link,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pending.clientName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Text(
                        text = "回调：$redirectHost",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = "请求权限：${scopesReadable(pending.scopes)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(onClick = onDeny, modifier = Modifier.weight(1f)) { Text("拒绝") }
                Button(onClick = onReview, modifier = Modifier.weight(1f)) { Text("查看并授权") }
            }
        }
    }
}

@Composable
private fun AccessLogCard(log: AccessLogEntry) {
    val ok = log.result == "ok"
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = log.actorName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${log.operation} · ${log.result}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                log.target?.takeIf { it.isNotBlank() }?.let { target ->
                    Text(
                        text = target,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = formatTimestamp(log.createdAt)?.take(16) ?: "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun McpConfigDialog(
    config: McpConfig,
    onDismiss: () -> Unit,
    onSave: (McpConfig) -> Unit,
) {
    var portText by remember(config) { mutableStateOf(config.port.toString()) }
    var allowLan by remember(config) { mutableStateOf(config.allowLan) }
    var publicBaseUrl by remember(config) { mutableStateOf(config.publicBaseUrl) }
    var error by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("MCP 连接设置", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "服务只监听 MCP Streamable HTTP。保存时如果服务正在运行，会自动重启以应用设置。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                    label = { Text("监听端口") },
                    supportingText = { Text("建议 1024–65535，默认 8765") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("允许局域网访问", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "关闭后只监听 127.0.0.1；开启后同一 Wi-Fi / VPN 的设备可连接，仍需 Token",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = allowLan, onCheckedChange = { allowLan = it })
                }
                OutlinedTextField(
                    value = publicBaseUrl,
                    onValueChange = { publicBaseUrl = it },
                    label = { Text("公网 / 隧道基础地址（可选）") },
                    placeholder = { Text("https://memory.example.com") },
                    supportingText = {
                        Text("公网地址必须使用 HTTPS；仅本机调试可用 HTTP loopback，暂不支持子路径")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(
                        text = error ?: "",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(onClick = {
                        val port = portText.toIntOrNull()
                        if (port == null || port !in 1024..65535) {
                            error = "端口必须在 1024 到 65535 之间"
                            return@Button
                        }
                        val normalizedPublic = publicBaseUrl.trim().trimEnd('/')
                        if (normalizedPublic.isNotEmpty()) {
                            try {
                                NetworkConfigResolver.normalizePublicBase(normalizedPublic)
                            } catch (e: Exception) {
                                error = e.message ?: "公网地址格式不正确"
                                return@Button
                            }
                        }
                        onSave(
                            McpConfig(
                                enabled = config.enabled,
                                port = port,
                                allowLan = allowLan,
                                publicBaseUrl = normalizedPublic,
                            ),
                        )
                    }) { Text("保存") }
                }
            }
        }
    }
}

@Composable
private fun CreatePairingDialog(
    onDismiss: () -> Unit,
    onCreate: (String, Set<MemoryScope>) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var sensitive by remember { mutableStateOf(false) }
    var media by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("创建配对令牌", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "为每个 AI 助手创建独立 Token，便于单独限权、停用和审计。基础记忆会始终包含。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text("客户端名称") },
                    placeholder = { Text("例如：我的 Claude Desktop") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ScopeOptionRow(
                    title = "个人敏感记录",
                    description = "账单、取件码、地址、日程、实体与卡片信息",
                    checked = sensitive,
                    onCheckedChange = { sensitive = it },
                )
                ScopeOptionRow(
                    title = "截图与媒体",
                    description = "允许 MCP 读取并内联返回截图与图片附件",
                    checked = media,
                    onCheckedChange = { media = it },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(
                        onClick = {
                            val scopes = buildSet {
                                add(MemoryScope.BASIC)
                                if (sensitive) add(MemoryScope.SENSITIVE)
                                if (media) add(MemoryScope.MEDIA)
                            }
                            onCreate(name, scopes)
                        },
                    ) {
                        Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("生成 Token")
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopeOptionRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun TokenConfigDialog(
    config: PairingTokenConfig,
    onDismiss: () -> Unit,
    onCopy: (String) -> Unit,
) {
    var showQr by remember { mutableStateOf(false) }
    val snippet = pairingConfigSnippet(config)
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Key, null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text("配对令牌已创建", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(config.clientName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                NoteCard(
                    text = "Token 相当于密码。请只粘贴到你信任的客户端；关闭后仍可在列表中再次查看，或随时撤销。",
                    icon = Icons.Rounded.Lock,
                )
                CodeBlock(title = "MCP 地址", text = config.url)
                CodeBlock(title = "Authorization 请求头", text = "Bearer ${config.token}")
                CodeBlock(title = "通用 MCP 客户端配置（JSON）", text = snippet)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = { onCopy(snippet) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("复制配置")
                    }
                    FilledTonalButton(
                        onClick = { onCopy(config.token) },
                        modifier = Modifier.weight(1f),
                    ) { Text("复制 Token") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { showQr = true }) {
                        Icon(Icons.Rounded.QrCode2, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("显示二维码")
                    }
                    Button(onClick = onDismiss) { Text("完成") }
                }
            }
        }
    }
    if (showQr) {
        QrDialog(title = config.clientName, content = snippet, onDismiss = { showQr = false })
    }
}

private fun pairingConfigSnippet(config: PairingTokenConfig): String =
    """
    {
      "mcpServers": {
        "memory-connect": {
          "type": "streamable-http",
          "url": "${escapeJson(config.url)}",
          "headers": {
            "Authorization": "Bearer ${escapeJson(config.token)}"
          }
        }
      }
    }
    """.trimIndent()

private fun escapeJson(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

@Composable
private fun CodeBlock(title: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            SelectionContainer {
                Text(
                    text = text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun QrDialog(title: String, content: String, onDismiss: () -> Unit) {
    val matrix = remember(content) {
        runCatching {
            QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 512, 512)
        }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (matrix != null) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Canvas(
                            modifier = Modifier
                                .padding(16.dp)
                                .size(240.dp),
                        ) {
                            val cellW = size.width / matrix.width
                            val cellH = size.height / matrix.height
                            drawRect(Color.White)
                            for (y in 0 until matrix.height) {
                                for (x in 0 until matrix.width) {
                                    if (matrix.get(x, y)) {
                                        drawRect(
                                            color = Color.Black,
                                            topLeft = Offset(x * cellW, y * cellH),
                                            size = Size(cellW + 0.5f, cellH + 0.5f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Text("二维码生成失败")
                }
                Text(
                    text = "二维码包含连接地址与 Token，请勿展示给他人。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun OAuthReviewDialog(
    pending: OAuthPendingRecord,
    onDismiss: () -> Unit,
    onResolve: (approve: Boolean, scopes: Set<MemoryScope>) -> Unit,
) {
    val requested = rememberedScopes(pending)
    var sensitive by remember(pending.id) { mutableStateOf(MemoryScope.SENSITIVE in requested) }
    var media by remember(pending.id) { mutableStateOf(MemoryScope.MEDIA in requested) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("授权给 ${pending.clientName}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "这个 OAuth 客户端请求只读访问你的 Memory Connect 资料库。你可以缩小实际授予的范围。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                ScopeOptionRow(
                    title = "基础记忆（始终包含）",
                    description = "摘要、原文、时间、来源、关键词、合集与标签",
                    checked = true,
                    onCheckedChange = {},
                )
                if (MemoryScope.SENSITIVE in requested) {
                    ScopeOptionRow(
                        title = "个人敏感记录",
                        description = "账单、取件码、地址、实体、日程与卡片信息",
                        checked = sensitive,
                        onCheckedChange = { sensitive = it },
                    )
                }
                if (MemoryScope.MEDIA in requested) {
                    ScopeOptionRow(
                        title = "截图与媒体",
                        description = "允许读取截图和图片附件",
                        checked = media,
                        onCheckedChange = { media = it },
                    )
                }
                Text(
                    text = "回调地址：${pending.redirectUri}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = {
            OutlinedButton(onClick = { onResolve(false, emptySet()) }) { Text("拒绝") }
        },
        confirmButton = {
            Button(onClick = {
                val allowed = buildSet {
                    add(MemoryScope.BASIC)
                    if (sensitive && MemoryScope.SENSITIVE in requested) add(MemoryScope.SENSITIVE)
                    if (media && MemoryScope.MEDIA in requested) add(MemoryScope.MEDIA)
                }
                onResolve(true, allowed)
            }) { Text("批准授权") }
        },
    )
}

private fun rememberedScopes(pending: OAuthPendingRecord): Set<MemoryScope> =
    pending.scopes.mapNotNull(MemoryScope::parse).toSet()
