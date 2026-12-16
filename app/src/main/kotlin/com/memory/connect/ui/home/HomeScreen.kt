package com.memory.connect.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.memory.connect.data.LibraryStats
import com.memory.connect.mcp.McpServerState
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.ui.ExtractionUiState
import com.memory.connect.ui.components.SectionHeader
import com.memory.connect.ui.records.RecordDataset
import com.memory.connect.ui.records.recordDatasetIcon
import com.memory.connect.util.formatTimestamp
import com.memory.connect.util.humanBytes

@Composable
fun HomeScreen(
    stats: LibraryStats,
    recentMemories: List<MemoryDto>,
    extractionState: ExtractionUiState,
    mcpState: McpServerState,
    onExtract: (includeMedia: Boolean) -> Unit,
    onDismissExtraction: () -> Unit,
    onOpenMemories: () -> Unit,
    onOpenMemory: (MemoryDto) -> Unit,
    onOpenShare: () -> Unit,
    onOpenTransfer: () -> Unit,
    onOpenRecords: (String) -> Unit,
) {
    var includeMedia by rememberSaveable { mutableStateOf(true) }
    val hasData = stats.memoryCount > 0
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "首页",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "本地优先的个人记忆与连接",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (hasData) {
            item {
                StatsSummaryCard(stats = stats)
            }
            item {
                SectionHeader(title = "快捷查看", subtitle = "账单、待办与取件码")
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RecordDataset.entries.forEach { kind ->
                        QuickRecordCard(
                            icon = recordDatasetIcon(kind),
                            label = kind.label,
                            count = stats.datasetCounts[kind.key] ?: 0,
                            onClick = { onOpenRecords(kind.key) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (recentMemories.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "最近记忆",
                        actionLabel = "查看全部",
                        onAction = onOpenMemories,
                    )
                }
                items(
                    count = minOf(3, recentMemories.size),
                    key = { index -> recentMemories[index].uid.ifBlank { recentMemories[index].memoryId } },
                ) { index ->
                    val memory = recentMemories[index]
                    RecentMemoryCard(memory = memory, onClick = { onOpenMemory(memory) })
                }
            }
            item {
                SectionHeader(title = "更多")
            }
            item {
                MoreActionsCard(
                    mcpRunning = mcpState.running,
                    mcpUrl = mcpState.canonicalBaseUrl,
                    onOpenShare = onOpenShare,
                    onOpenTransfer = onOpenTransfer,
                )
            }
            item {
                SectionHeader(
                    title = "提取",
                    subtitle = "重新从 ColorOS 小布记忆同步",
                )
            }
            item {
                ExtractionCard(
                    state = extractionState,
                    includeMedia = includeMedia,
                    onIncludeMediaChange = { includeMedia = it },
                    onExtract = { onExtract(includeMedia) },
                    onDismiss = onDismissExtraction,
                )
            }
        } else {
            item {
                IntroCard()
            }
            item {
                ExtractionCard(
                    state = extractionState,
                    includeMedia = includeMedia,
                    onIncludeMediaChange = { includeMedia = it },
                    onExtract = { onExtract(includeMedia) },
                    onDismiss = onDismissExtraction,
                )
            }
            item {
                SectionHeader(title = "三步开始", subtitle = "第一次使用只需连接手机并提取一次")
            }
            item { StepsCard() }
        }
    }
}

@Composable
private fun IntroCard() {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "把记忆带走，不再被设备捆绑",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "从 ColorOS 小布记忆只读提取，用密码加密迁移，再以受控方式开放给 AI 助手与其他应用。数据只保存在这台设备上。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatsSummaryCard(stats: LibraryStats) {
    val structured = stats.datasetCounts.values.sum()
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Text(
                text = "资料库概览",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "所有数据只保存在这台设备上",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                SummaryItem(
                    label = "有效记忆",
                    value = stats.memoryCount.toString(),
                    supporting = "其中 ${stats.sensitiveMemoryCount} 条含敏感记录",
                    modifier = Modifier.weight(1f),
                )
                SummaryItem(
                    label = "记忆合集",
                    value = stats.collectionCount.toString(),
                    supporting = "按主题自动聚合",
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                SummaryItem(
                    label = "截图与附件",
                    value = stats.mediaCount.toString(),
                    supporting = humanBytes(stats.mediaBytes),
                    modifier = Modifier.weight(1f),
                )
                SummaryItem(
                    label = "结构化记录",
                    value = structured.toString(),
                    supporting = "账单、待办、取件码等",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SummaryItem(
    label: String,
    value: String,
    supporting: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = supporting,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun QuickRecordCard(
    icon: ImageVector,
    label: String,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MoreActionsCard(
    mcpRunning: Boolean,
    mcpUrl: String?,
    onOpenShare: () -> Unit,
    onOpenTransfer: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ActionRow(
                icon = Icons.Rounded.Share,
                title = "共享与 MCP",
                description = if (mcpRunning) {
                    mcpUrl?.let { "$it/mcp" } ?: "只读 MCP 服务正在运行"
                } else {
                    "通过配对 Token 或 OAuth 2.1 只读访问"
                },
                onClick = onOpenShare,
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            ActionRow(
                icon = Icons.Rounded.SwapHoriz,
                title = "加密迁移",
                description = "导出或导入 .memory 加密备份",
                onClick = onOpenTransfer,
            )
        }
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ExtractionCard(
    state: ExtractionUiState,
    includeMedia: Boolean,
    onIncludeMediaChange: (Boolean) -> Unit,
    onExtract: () -> Unit,
    onDismiss: () -> Unit,
) {
    val running = state is ExtractionUiState.Running
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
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
                    Icon(
                        imageVector = Icons.Rounded.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.padding(9.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "提取 ColorOS 小布记忆",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "ColorOS 16 明文库；ColorOS 17 加密库（兼容实现）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            when (state) {
                is ExtractionUiState.Running -> {
                    Text(
                        text = state.progress.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.progress.fraction != null) {
                        LinearProgressIndicator(
                            progress = { state.progress.fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        text = "首次使用会弹出 KernelSU / Magisk 超级用户请求，请选择允许并保持手机解锁。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is ExtractionUiState.Completed -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.CheckCircle, null, modifier = Modifier.size(22.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("提取完成", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "共 ${state.meta.memoryCount} 条记忆、${state.meta.collectionCount} 个合集、${state.meta.mediaCount} 个媒体文件；" +
                                        "来源 ${state.meta.deviceModel} · ${state.meta.colorOsVersion}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(onClick = onDismiss) { Text("知道了") }
                        }
                    }
                }

                is ExtractionUiState.Failed -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, null, modifier = Modifier.size(22.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("提取失败", fontWeight = FontWeight.SemiBold)
                                Text(state.message, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = onDismiss) { Text("关闭") }
                        }
                    }
                }

                ExtractionUiState.Idle -> Unit
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("包含截图与附件", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "关闭后只提取文字、账单等数据库记录，速度更快",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = includeMedia,
                    onCheckedChange = onIncludeMediaChange,
                    enabled = !running,
                )
            }
            Button(
                onClick = onExtract,
                enabled = !running,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = if (state is ExtractionUiState.Failed) Icons.Rounded.Refresh else Icons.Rounded.CloudDownload,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    when (state) {
                        is ExtractionUiState.Running -> "正在提取…"
                        is ExtractionUiState.Failed -> "重新提取"
                        else -> "开始提取"
                    },
                )
            }
        }
    }
}

@Composable
private fun RecentMemoryCard(memory: MemoryDto, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = memory.appName ?: "小布记忆",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                formatTimestamp(memory.createdTs)?.let {
                    Text(
                        text = it.take(16),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = memory.summary?.takeIf { it.isNotBlank() }
                    ?: memory.dataText?.takeIf { it.isNotBlank() }
                    ?: memory.dataTextCleanup?.takeIf { it.isNotBlank() }
                    ?: "（无文字摘要）",
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (memory.collections.isNotEmpty()) {
                Text(
                    text = memory.collections.take(2).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StepsCard() {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            StepRow("1", "提取", "在已 root 的 ColorOS 手机上只读提取小布记忆")
            HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
            StepRow("2", "迁移", "设置密码导出，再在另一台手机的 Memory Connect 导入")
            HorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))
            StepRow("3", "共享", "开启 MCP 或向第三方 App 授权，范围与时间完全可见")
        }
    }
}

@Composable
private fun StepRow(number: String, title: String, description: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(30.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(number, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
            }
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
