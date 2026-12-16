package com.memory.connect.ui.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.memory.connect.BuildConfig
import com.memory.connect.data.LibraryStats
import com.memory.connect.ui.SettingsUiState
import com.memory.connect.ui.components.NoteCard
import com.memory.connect.ui.components.SectionHeader
import com.memory.connect.ui.components.LabelValue
import com.memory.connect.sync.SyncRuntimeState
import com.memory.connect.util.formatTimestamp
import com.memory.connect.util.humanBytes

@Composable
fun SettingsScreen(
    stats: LibraryStats,
    settings: SettingsUiState,
    syncRuntime: SyncRuntimeState,
    onDynamicColorChange: (Boolean) -> Unit,
    onSyncEnabledChange: (Boolean) -> Unit,
    onSyncIntervalChange: (Int) -> Unit,
    onSyncIncludeMediaChange: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onRefresh: () -> Unit,
    onClearLibrary: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "外观、存储、隐私与本机资料库管理",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item { SectionHeader(title = "资料库与存储") }
        item {
            SettingsCard {
                SettingIconRow(
                    icon = Icons.Rounded.Storage,
                    title = "本机资料库",
                    description = "仅保存在应用私有目录，不参与 Android 云备份或设备迁移",
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LabelValue("记忆", stats.memoryCount.toString(), Modifier.weight(1f))
                    LabelValue("合集", stats.collectionCount.toString(), Modifier.weight(1f))
                    LabelValue("媒体", stats.mediaCount.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.size(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LabelValue("占用空间", humanBytes(stats.libraryBytes), Modifier.weight(1f))
                    LabelValue("媒体大小", humanBytes(stats.mediaBytes), Modifier.weight(1f))
                    LabelValue("原始数据库", humanBytes(stats.rawDatabaseBytes), Modifier.weight(1f))
                }
                stats.extractionMeta?.let { meta ->
                    HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
                    Text(
                        text = "最近一次提取",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(8.dp))
                    LabelValue("时间", formatTimestamp(meta.extractedAt) ?: "-")
                    Spacer(Modifier.size(8.dp))
                    LabelValue("设备", "${meta.deviceManufacturer} ${meta.deviceModel}".trim())
                    Spacer(Modifier.size(8.dp))
                    LabelValue("系统与小布", "${meta.colorOsVersion} · 小布 ${meta.xiaobuVersion}")
                    Spacer(Modifier.size(8.dp))
                    LabelValue(
                        "数据库类型",
                        if (meta.encryptedSource) "ColorOS 17 加密 SQLCipher（已用 root 密钥解密为明文副本）" else "ColorOS 16 明文 SQLite（无需解密）",
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                ) {
                    OutlinedButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("刷新统计")
                    }
                }
            }
        }
        item {
            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(42.dp),
                    ) {
                        Icon(Icons.Rounded.Palette, null, modifier = Modifier.padding(10.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("动态取色", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                "跟随系统 Material You 壁纸颜色；关闭后使用应用默认主题"
                            } else {
                                "Android 12 以下使用应用默认主题"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                        onCheckedChange = onDynamicColorChange,
                        enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                    )
                }
            }
        }

        item { SectionHeader(title = "小布记忆同步") }
        item {
            val syncConfig = settings.syncConfig
            val syncStatus = settings.syncStatus
            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(42.dp),
                    ) {
                        Icon(Icons.Rounded.Sync, null, modifier = Modifier.padding(10.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("定时增量同步", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            "只写入新增或变化的记忆；小布中已删除的记忆与媒体也会在本机删除",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = syncConfig.enabled,
                        onCheckedChange = onSyncEnabledChange,
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("同步截图与附件", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            "关闭后保留已有媒体，只同步文字与结构化记忆",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = syncConfig.includeMedia,
                        onCheckedChange = onSyncIncludeMediaChange,
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
                Text(
                    text = "同步间隔",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.size(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SYNC_INTERVAL_OPTIONS.forEach { minutes ->
                        FilterChip(
                            selected = syncConfig.intervalMinutes == minutes,
                            onClick = { onSyncIntervalChange(minutes) },
                            label = { Text(syncIntervalLabel(minutes)) },
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
                if (syncRuntime.running && syncRuntime.syncRunning) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = syncRuntime.progress?.message ?: "正在同步小布记忆",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.size(10.dp))
                }
                if (syncStatus?.lastError != null) {
                    Text(
                        text = "上次同步失败：${syncStatus.lastError}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.size(6.dp))
                }
                val lastSuccess = syncStatus?.lastSuccessAt
                Text(
                    text = if (lastSuccess != null) {
                        "上次成功：${formatTimestamp(lastSuccess) ?: "-"}"
                    } else {
                        "尚未完成过同步"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                if (syncStatus != null && lastSuccess != null) {
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = "新增 ${syncStatus.memoriesAdded} · 更新 ${syncStatus.memoriesUpdated} · " +
                            "删除 ${syncStatus.memoriesDeleted} · 未变化 ${syncStatus.memoriesUnchanged}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (syncConfig.includeMedia) {
                        Text(
                            text = "媒体新增 ${syncStatus.mediaAdded} · 删除 ${syncStatus.mediaRemoved}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.size(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                ) {
                    OutlinedButton(
                        onClick = onSyncNow,
                        enabled = !syncRuntime.running,
                    ) {
                        Icon(Icons.Rounded.Sync, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("立即同步")
                    }
                }
            }
        }
        item {
            NoteCard(
                text = "同步只在本机读取小布数据，不会上传云端。周期任务由 Android 调度，实际执行时间可能因省电策略、锁屏和 root 授权状态而延后；建议保持小布记忆已解锁启动过。",
                icon = Icons.Rounded.Info,
            )
        }

        item { SectionHeader(title = "隐私与安全") }
        item {
            SettingsCard {
                PrivacyRow(Icons.Rounded.Lock, "端侧处理", "提取、解析、加密与 MCP 服务全部在本机完成，没有遥测、账号或云端中转。")
                PrivacyDivider()
                PrivacyRow(Icons.Rounded.Security, "最小权限", "MCP 与第三方 App 只能读取明确授予的范围；基础记忆始终包含，敏感记录与媒体可单独控制。")
                PrivacyDivider()
                PrivacyRow(Icons.Rounded.CheckCircle, "只读接口", "MCP 工具与 ContentProvider 均无写入、修改或删除记忆的接口。")
                PrivacyDivider()
                PrivacyRow(Icons.Rounded.Android, "root 仅用于读取", "只有在你手动提取、立即同步或开启定时同步时才会调用 su 读取小布数据。")
            }
        }
        item {
            NoteCard(
                text = "不要把包含 Token 的二维码、未加密的原始数据库或密码发给不可信的人。Memory Connect 不会把任何记忆上传到云端。",
                icon = Icons.Rounded.Info,
            )
        }

        item { SectionHeader(title = "ColorOS 兼容说明") }
        item {
            SettingsCard {
                Text(
                    text = "ColorOS 16",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "小布记忆的 ai_memory 数据库是明文 SQLite。应用通过 root 快照数据库与 WAL，直接用只读解析流程提取，不做多余解密。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                Text(
                    text = "ColorOS 17（兼容实现）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "检测到 SQLCipher 文件头时，使用小布应用 UID 调用系统 Keystore 解开数据库 DEK，再用 SQLCipher 导出明文副本；仍只读取数据。后续系统升级若改变密钥格式，需要更新适配。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item { SectionHeader(title = "危险操作") }
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "清空本机资料库",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = "删除本机全部记忆、合集、媒体、原始数据库与提取元数据。已导出的加密备份不受影响；三方授权与 MCP Token 也会保留，但读取时会得到空资料库。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Button(
                        onClick = { confirmClear = true },
                        enabled = stats.memoryCount > 0 || stats.libraryBytes > 0,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Icon(Icons.Rounded.Delete, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("清空资料库…")
                    }
                }
            }
        }

        item { SectionHeader(title = "关于") }
        item {
            val uriHandler = LocalUriHandler.current
            SettingsCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Text(
                            text = "M",
                            modifier = Modifier.padding(top = 11.dp),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Memory Connect", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.size(14.dp))
                Text(
                    text = "让个人记忆脱离单一设备与厂商，成为用户自己掌控、可迁移、可审计的数据。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = {
                        runCatching { uriHandler.openUri("https://github.com/Yousaling0624/memory-connect") }
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.size(5.dp))
                        Text("GitHub")
                    }
                }
                Text(
                    text = "Apache-2.0 许可 · Jetpack Compose Material 3 · Ktor · SQLCipher · ZXing",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            icon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("确定清空资料库？") },
            text = {
                Text("此操作立即生效且无法撤销。请确认已经导出加密备份。")
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClear = false
                        onClearLibrary()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("清空") }
            },
        )
    }
}

private val SYNC_INTERVAL_OPTIONS = listOf(15, 30, 60, 180, 360, 720, 1440)

private fun syncIntervalLabel(minutes: Int): String = when {
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "$minutes 分钟"
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            content = content,
        )
    }
}

@Composable
private fun SettingIconRow(icon: ImageVector, title: String, description: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(42.dp),
        ) {
            Icon(icon, null, modifier = Modifier.padding(10.dp))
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
private fun PrivacyRow(icon: ImageVector, title: String, description: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(21.dp),
        )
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
private fun PrivacyDivider() {
    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
}
