package com.memory.connect.sample

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.memory.connect.sdk.ApiMediaRef
import com.memory.connect.sdk.CollectionListDto
import com.memory.connect.sdk.GrantDto
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.sdk.MemoryPageDto
import com.memory.connect.sdk.MemoryScope
import com.memory.connect.sdk.MemoryConnect
import kotlinx.coroutines.launch
import java.io.InputStream

class SampleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SampleTheme {
                SampleScreen()
            }
        }
    }
}

private val SampleLight = lightColorScheme(
    primary = Color(0xFF6750A4),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1D192B),
    tertiary = Color(0xFF7D5260),
    surface = Color(0xFFFEF7FF),
)

private val SampleDark = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    tertiary = Color(0xFFEFB8C8),
    surface = Color(0xFF141218),
)

@Composable
private fun SampleTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) SampleDark else SampleLight,
        content = content,
    )
}

@Composable
private fun SampleScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var installed by remember { mutableStateOf(MemoryConnect.isInstalled(context)) }
    var grant by remember { mutableStateOf<GrantDto?>(null) }
    var checking by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var requestedSensitive by remember { mutableStateOf(true) }
    var requestedMedia by remember { mutableStateOf(true) }
    var page by remember { mutableStateOf<MemoryPageDto?>(null) }
    var collections by remember { mutableStateOf<CollectionListDto?>(null) }
    var selectedMemory by remember { mutableStateOf<MemoryDto?>(null) }
    var statusText by remember { mutableStateOf("尚未查询授权状态") }
    var statusError by remember { mutableStateOf(false) }
    var mediaResult by remember { mutableStateOf<String?>(null) }

    fun refreshGrant() {
        scope.launch {
            checking = true
            try {
                installed = MemoryConnect.isInstalled(context)
                if (!installed) {
                    grant = null
                    statusText = "未安装 Memory Connect"
                    statusError = true
                } else {
                    grant = MemoryConnect.getGrant(context)
                    statusText = if (grant == null) "尚未授权" else "已获得只读访问授权"
                    statusError = false
                }
            } catch (error: Throwable) {
                grant = null
                statusText = error.message ?: "读取授权状态失败"
                statusError = true
            } finally {
                checking = false
            }
        }
    }

    val accessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val access = MemoryConnect.parseAccessResult(result.resultCode, result.data)
        statusText = when {
            access?.granted == true -> "用户已允许授权"
            access != null -> "用户拒绝了授权"
            else -> "未收到授权结果"
        }
        statusError = access?.granted != true
        scope.launch {
            runCatching { MemoryConnect.getGrant(context) }.onSuccess { grant = it }
            snackbar.showSnackbar(statusText)
        }
    }

    fun requestAccess() {
        scope.launch {
            try {
                installed = MemoryConnect.isInstalled(context)
                if (!installed) {
                    statusText = "请先安装 Memory Connect"
                    statusError = true
                    return@launch
                }
                val scopes = buildSet {
                    add(MemoryScope.BASIC)
                    if (requestedSensitive) add(MemoryScope.SENSITIVE)
                    if (requestedMedia) add(MemoryScope.MEDIA)
                }
                val intent = MemoryConnect.buildAccessRequestIntent(
                    context = context,
                    requestedScopes = scopes,
                    clientName = "Memory SDK 示例",
                )
                accessLauncher.launch(intent)
            } catch (error: Throwable) {
                statusText = error.message ?: "无法发起授权"
                statusError = true
                snackbar.showSnackbar(statusText)
            }
        }
    }

    fun runQuery() {
        scope.launch {
            checking = true
            try {
                page = MemoryConnect.searchMemories(context, query = query.ifBlank { null }, limit = 20)
                statusText = "读取成功：找到 ${page?.total ?: 0} 条记忆"
                statusError = false
            } catch (error: SecurityException) {
                grant = null
                page = null
                statusText = "读取失败：授权已被拒绝或撤销（${error.message}）"
                statusError = true
            } catch (error: Throwable) {
                statusText = error.message ?: "读取失败"
                statusError = true
            } finally {
                checking = false
            }
        }
    }

    fun loadCollections() {
        scope.launch {
            try {
                collections = MemoryConnect.listCollections(context)
                snackbar.showSnackbar("读取到 ${collections?.total ?: 0} 个合集")
            } catch (error: Throwable) {
                snackbar.showSnackbar(error.message ?: "读取合集失败")
            }
        }
    }

    fun readFirstMedia() {
        scope.launch {
            mediaResult = null
            try {
                val items = page?.items ?: MemoryConnect.searchMemories(context, limit = 20).items.also {
                    page = MemoryPageDto(it, it.size, 20, 0)
                }
                val candidate = items.firstOrNull { it.hasMedia || it.media.isNotEmpty() }
                if (candidate == null) {
                    mediaResult = "当前返回的记忆里没有媒体文件"
                    return@launch
                }
                val detail = MemoryConnect.getMemory(context, candidate.uid)
                val media: ApiMediaRef? = detail?.screenshot ?: detail?.media?.firstOrNull()
                if (media == null) {
                    mediaResult = "记忆存在，但未获授权读取媒体或媒体不存在"
                    return@launch
                }
                val bytes = MemoryConnect.openMedia(context, media.id).use(::countBytes)
                mediaResult = "媒体读取成功：${media.fileName}（${media.mimeType}，$bytes 字节）"
            } catch (error: Throwable) {
                mediaResult = "媒体读取失败：${error.message ?: "未知错误"}"
            }
        }
    }

    fun openDetail(memory: MemoryDto) {
        scope.launch {
            selectedMemory = runCatching { MemoryConnect.getMemory(context, memory.uid) }.getOrNull() ?: memory
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Memory SDK 示例",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "演示第三方应用如何通过官方 AAR 申请授权并只读访问 Memory Connect。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (grant != null) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (statusError) Icons.Rounded.ErrorOutline else Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = if (statusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (grant != null) "已连接到 Memory Connect" else "需要本机授权",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (statusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (grant != null) {
                            val currentGrant = grant!!
                            Text(
                                text = "授权应用：${currentGrant.clientName}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "当前权限：${currentGrant.scopes.joinToString(" · ") { sampleScopeName(it) }}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "证书指纹：${currentGrant.certSha256.take(16)}…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                text = "申请后会在 Memory Connect 中弹出授权页。你可以单独决定是否允许敏感记录与图片媒体；基础记忆会始终包含。",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    ScopeRequestRow(
                                        title = "基础记忆",
                                        description = "摘要、原文、合集、标签（必需）",
                                        checked = true,
                                        enabled = false,
                                        onCheckedChange = {},
                                    )
                                    ScopeRequestRow(
                                        title = "个人敏感记录",
                                        description = "账单、待办、取件码、地址与实体",
                                        checked = requestedSensitive,
                                        enabled = true,
                                        onCheckedChange = { requestedSensitive = it },
                                    )
                                    ScopeRequestRow(
                                        title = "图片媒体",
                                        description = "截图与附件图片",
                                        checked = requestedMedia,
                                        enabled = true,
                                        onCheckedChange = { requestedMedia = it },
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (grant == null) {
                                Button(
                                    onClick = ::requestAccess,
                                    enabled = !checking && installed,
                                    modifier = Modifier.weight(1f),
                                ) { Text(if (installed) "申请读取授权" else "未安装 Memory Connect") }
                            } else {
                                Button(
                                    onClick = ::runQuery,
                                    enabled = !checking,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Search, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(8.dp))
                                    Text("读取记忆")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    installed = MemoryConnect.isInstalled(context)
                                    refreshGrant()
                                },
                                enabled = !checking,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("刷新授权")
                            }
                        }
                    }
                }
            }

            if (grant != null) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(20.dp),
                        label = { Text("搜索关键词（留空读取最近记忆）") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(onClick = ::loadCollections, modifier = Modifier.weight(1f)) {
                            Text("列出合集")
                        }
                        FilledTonalButton(
                            onClick = ::readFirstMedia,
                            enabled = MemoryScope.MEDIA.wireName in grant!!.scopes,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Image, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("测试媒体读取")
                        }
                    }
                }
            }

            collections?.let { list ->
                item {
                    Card(
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "合集（${list.total}）",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            list.collections.take(6).forEach { collection ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = collection.name ?: "未命名合集",
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${collection.memoryCount} 条",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            mediaResult?.let { result ->
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (result.startsWith("媒体读取成功")) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (result.startsWith("媒体读取成功")) {
                                    Icons.Rounded.CheckCircle
                                } else {
                                    Icons.Rounded.ErrorOutline
                                },
                                contentDescription = null,
                            )
                            Text(result, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            page?.let { current ->
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "查询结果",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "返回 ${current.items.size} / 共 ${current.total} 条",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (current.items.isEmpty()) {
                    item {
                        Text(
                            text = "没有匹配的记忆。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(
                    count = current.items.size,
                    key = { index ->
                        val uid = current.items[index].uid
                        "${uid.ifBlank { "memory" }}:$index"
                    },
                ) { index ->
                    val memory = current.items[index]
                    SampleMemoryCard(memory = memory, onClick = { openDetail(memory) })
                }
            }

            item {
                Text(
                    text = "撤销测试：到 Memory Connect → 共享 → 应用授权 撤销本应用的授权，再回到这里点“刷新授权”或“读取记忆”。查询会立即被拒绝，证明权限由调用方签名与实时授权共同校验。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    selectedMemory?.let { memory ->
        AlertDialog(
            onDismissRequest = { selectedMemory = null },
            title = {
                Text(
                    text = memory.appName ?: "记忆详情",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = memory.summary ?: memory.dataText ?: "（无摘要）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    memory.dataText?.takeIf { it.isNotBlank() }?.let { original ->
                        HorizontalDivider()
                        SelectionContainer { Text(original, style = MaterialTheme.typography.bodyMedium) }
                    }
                    HorizontalDivider()
                    Text(
                        text = "敏感记录：${if (memory.hasSensitive) "已返回" else "未授权或不存在"} · 媒体：${memory.media.size} 个",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (memory.bills?.isNotEmpty() == true) {
                        Text("账单：${memory.bills!!.size} 条", style = MaterialTheme.typography.bodySmall)
                    }
                    if (memory.todos?.isNotEmpty() == true) {
                        Text("待办：${memory.todos!!.size} 条", style = MaterialTheme.typography.bodySmall)
                    }
                    if (memory.pickupCodes?.isNotEmpty() == true) {
                        Text("取件码：${memory.pickupCodes!!.size} 条", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedMemory = null }) { Text("关闭") } },
        )
    }
}

@Composable
private fun ScopeRequestRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun SampleMemoryCard(memory: MemoryDto, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = memory.appName ?: "小布记忆",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (memory.hasSensitive) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = "含敏感记录",
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = memory.summary?.takeIf { it.isNotBlank() }
                    ?: memory.dataText?.takeIf { it.isNotBlank() }
                    ?: "（无文字摘要）",
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "点击读取详情（getMemory）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun sampleScopeName(scope: String): String = when (MemoryScope.parse(scope)) {
    MemoryScope.BASIC -> "基础记忆"
    MemoryScope.SENSITIVE -> "敏感记录"
    MemoryScope.MEDIA -> "图片媒体"
    null -> scope
}

private fun countBytes(input: InputStream): Int {
    val buffer = ByteArray(64 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) return total
        total += read
    }
}
