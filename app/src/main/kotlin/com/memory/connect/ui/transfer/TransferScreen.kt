package com.memory.connect.ui.transfer

import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.memory.connect.archive.ArchivePhase
import com.memory.connect.archive.ArchiveProgress
import com.memory.connect.data.ImportMode
import com.memory.connect.data.LibraryStats
import com.memory.connect.ui.ArchiveUiState
import com.memory.connect.ui.components.NoteCard
import com.memory.connect.ui.components.SectionHeader
import com.memory.connect.util.formatFileDate
import com.memory.connect.util.formatTimestamp
import com.memory.connect.util.humanBytes
import android.net.Uri

private data class PendingExport(
    val includeMedia: Boolean,
    val password: CharArray,
)

@Composable
fun TransferScreen(
    stats: LibraryStats,
    state: ArchiveUiState,
    onExport: (Uri, Boolean, CharArray) -> Unit,
    onImport: (Uri, CharArray, ImportMode) -> Unit,
    onDismissResult: () -> Unit,
) {
    var showExportDialog by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<PendingExport?>(null) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val request = pendingExport
        pendingExport = null
        if (uri != null && request != null) {
            onExport(uri, request.includeMedia, request.password)
        } else {
            request?.password?.fill('\u0000')
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        pendingImportUri = uri
    }

    val busy = state is ArchiveUiState.Exporting || state is ArchiveUiState.Importing
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "迁移",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "用你自己的密码，把记忆安全带到另一台手机",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (busy) {
            item {
                val progress = when (state) {
                    is ArchiveUiState.Exporting -> state.progress
                    is ArchiveUiState.Importing -> state.progress
                }
                ArchiveProgressCard(progress)
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(Icons.Rounded.Lock, null, modifier = Modifier.padding(9.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "端到端密码加密",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "当前资料库：${stats.memoryCount} 条记忆 · ${stats.collectionCount} 个合集 · ${stats.mediaCount} 个媒体（${humanBytes(stats.mediaBytes)}）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        text = "备份文件使用 PBKDF2-HMAC-SHA256（600,000 次迭代）派生密钥，再以 AES-256-GCM 分块认证加密。没有密码，任何服务器或 Memory Connect 都无法打开。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            SectionHeader(title = "加密备份与恢复")
        }
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Rounded.CloudUpload, null, modifier = Modifier.padding(12.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "导出加密备份",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "生成一个 .memory 文件，可放入 U 盘、私有云或通过换机工具传输",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        text = "备份包含全部有效记忆、合集、账单待办等结构化数据、附件和可选明文原始数据库。可在另一台手机的 Memory Connect 中导入。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { showExportDialog = true },
                        enabled = !busy && stats.memoryCount > 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.CloudUpload, null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(if (stats.memoryCount == 0) "资料库为空，无法导出" else "设置密码并导出")
                    }
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Rounded.CloudDownload, null, modifier = Modifier.padding(12.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "从备份恢复",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "选择 .memory 文件，输入同一密码后解密并校验每个媒体文件",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        text = "支持“合并”与“替换”。密码错误、文件被截断或内容被篡改时会拒绝导入，不会改动现有资料库。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = { importLauncher.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.CloudDownload, null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("选择加密备份")
                    }
                }
            }
        }

        item {
            SectionHeader(title = "备份里有什么")
        }
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BackupContentRow(Icons.Rounded.Storage, "记忆、合集、标签与结构化数据", "JSON v1，带应用版本与导出时间")
                    BackupContentRow(Icons.Rounded.Image, "截图与图片附件", "按清单逐文件校验大小与 SHA-256")
                    BackupContentRow(Icons.Rounded.LockOpen, "明文 SQLite（可选）", "随提取结果保存，可随备份一起迁移")
                }
            }
        }
        item {
            NoteCard(
                text = "请妥善保管密码：本应用不保存备份密码，也没有后门或密码找回方式。公开网盘中的备份建议使用强密码，并在迁移完成后删除中间副本。",
                icon = Icons.Rounded.Lock,
            )
        }
    }

    if (showExportDialog) {
        ExportPasswordDialog(
            memoryCount = stats.memoryCount,
            mediaCount = stats.mediaCount,
            mediaBytes = stats.mediaBytes,
            onDismiss = { showExportDialog = false },
            onConfirm = { includeMedia, password ->
                showExportDialog = false
                pendingExport = PendingExport(includeMedia, password)
                val filename = "memory-backup-${formatFileDate(System.currentTimeMillis())}.memory"
                exportLauncher.launch(filename)
            },
        )
    }
    pendingImportUri?.let { uri ->
        ImportPasswordDialog(
            fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "加密备份",
            hasExistingData = stats.memoryCount > 0,
            onDismiss = { pendingImportUri = null },
            onConfirm = { password, mode ->
                pendingImportUri = null
                onImport(uri, password, mode)
            },
        )
    }
    when (state) {
        is ArchiveUiState.Exported -> AlertDialog(
            onDismissRequest = onDismissResult,
            icon = { Icon(Icons.Rounded.CheckCircle, null) },
            title = { Text("加密备份已导出") },
            text = {
                Text(
                    if (state.includeMedia) {
                        "文件包含记忆、结构化数据与媒体文件。把这个 .memory 文件和密码分别安全保存，在另一台手机导入时需要两者。"
                    } else {
                        "文件包含记忆与结构化数据，不包含截图和附件。在另一台手机导入时使用相同密码。"
                    },
                )
            },
            confirmButton = { TextButton(onClick = onDismissResult) { Text("完成") } },
        )

        is ArchiveUiState.Imported -> AlertDialog(
            onDismissRequest = onDismissResult,
            icon = { Icon(Icons.Rounded.CheckCircle, null) },
            title = { Text("导入完成") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (state.mode == ImportMode.REPLACE) "已用备份替换本机资料库。" else "已把备份合并到本机资料库。",
                    )
                    Text("新增记忆：${state.summary.memoriesAdded} 条")
                    Text("更新记忆：${state.summary.memoriesUpdated} 条")
                    Text("合集：${state.summary.collections} 个")
                    Text("媒体文件：${state.summary.mediaFiles} 个")
                    state.summary.exportedAt?.let { Text("原备份时间：${formatTimestamp(it)}") }
                    state.summary.sourceAppVersion?.let { Text("来源版本：Memory Connect $it") }
                }
            },
            confirmButton = { TextButton(onClick = onDismissResult) { Text("完成") } },
        )

        is ArchiveUiState.Failed -> AlertDialog(
            onDismissRequest = onDismissResult,
            icon = { Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(state.title) },
            text = { Text(state.message) },
            confirmButton = { TextButton(onClick = onDismissResult) { Text("关闭") } },
        )

        else -> Unit
    }
}

@Composable
private fun ArchiveProgressCard(progress: ArchiveProgress) {
    val exporting = progress.phase == ArchivePhase.PACKING ||
        progress.phase == ArchivePhase.PREPARING ||
        progress.phase == ArchivePhase.ENCRYPTING
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (exporting) Icons.Rounded.CloudUpload else Icons.Rounded.CloudDownload,
                    contentDescription = null,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (exporting) "正在导出加密备份" else "正在导入加密备份",
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(progress.message, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (progress.fraction != null) {
                LinearProgressIndicator(
                    progress = { progress.fraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Text(
                text = "请保持应用在前台并不要锁屏；返回或切换页面不会中断任务。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun BackupContentRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(38.dp),
        ) {
            Icon(icon, null, modifier = Modifier.padding(9.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExportPasswordDialog(
    memoryCount: Int,
    mediaCount: Int,
    mediaBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: (includeMedia: Boolean, password: CharArray) -> Unit,
) {
    var includeMedia by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出加密备份") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "将导出 $memoryCount 条记忆。" +
                        if (includeMedia) " 包含 $mediaCount 个媒体（${humanBytes(mediaBytes)}）。" else " 不包含媒体，文件更小。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                PasswordField(
                    value = password,
                    onValueChange = { password = it.take(128); error = null },
                    label = "密码（至少 8 个字符）",
                    visible = visible,
                    onToggleVisible = { visible = !visible },
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it.take(128); error = null },
                    label = { Text("再次输入密码") },
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (password.isNotEmpty()) {
                    Text(
                        text = passwordStrength(password),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (password.length >= 12) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = includeMedia, onCheckedChange = { includeMedia = it })
                        Column(modifier = Modifier.weight(1f)) {
                            Text("包含截图与附件", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "关闭后只备份文字与结构化数据",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (error != null) {
                    Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        confirmButton = {
            Button(onClick = {
                error = when {
                    password.length < 8 -> "密码至少需要 8 个字符"
                    password != confirm -> "两次输入的密码不一致"
                    else -> null
                }
                if (error == null) onConfirm(includeMedia, password.toCharArray())
            }) { Text("选择保存位置") }
        },
    )
}

@Composable
private fun ImportPasswordDialog(
    fileName: String,
    hasExistingData: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (password: CharArray, mode: ImportMode) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(ImportMode.MERGE) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("解密并导入") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "已选择：$fileName",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                PasswordField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = "备份密码",
                    visible = visible,
                    onToggleVisible = { visible = !visible },
                )
                Text("导入方式", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        ImportModeRow(
                            title = "合并到现有资料库",
                            description = "保留本机已有记忆；相同 ID 会更新，其余新增",
                            selected = mode == ImportMode.MERGE,
                            onSelect = { mode = ImportMode.MERGE },
                        )
                        ImportModeRow(
                            title = "替换现有资料库",
                            description = if (hasExistingData) "先删除本机现有记忆、合集、媒体与原始库，再导入" else "清空后导入备份内容",
                            selected = mode == ImportMode.REPLACE,
                            onSelect = { mode = ImportMode.REPLACE },
                        )
                    }
                }
                if (mode == ImportMode.REPLACE && hasExistingData) {
                    NoteCard(
                        text = "替换模式会移除本机现有资料库。只有整个备份通过密码、路径、大小与哈希校验后才会写入。",
                        icon = Icons.Rounded.ErrorOutline,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                if (error != null) {
                    Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        confirmButton = {
            Button(onClick = {
                if (password.isEmpty()) error = "请输入备份密码" else onConfirm(password.toCharArray(), mode)
            }) { Text("开始导入") }
        },
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (visible) "隐藏密码" else "显示密码",
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ImportModeRow(
    title: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RadioButton(selected = selected, onClick = onSelect)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun passwordStrength(password: String): String {
    val categories = listOf(
        password.length >= 12,
        password.any(Char::isLowerCase),
        password.any(Char::isUpperCase),
        password.any(Char::isDigit),
        password.any { !it.isLetterOrDigit() },
    ).count { it }
    return when {
        password.length < 8 -> "密码太短，至少 8 个字符"
        password.length >= 12 && categories >= 3 -> "强度良好：建议使用 12 个字符以上并混合多种字符"
        categories >= 3 -> "强度尚可：再长一些会更好"
        else -> "强度一般：建议混合大小写、数字与符号"
    }
}
