package com.memory.connect.ui.records

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.EventNote
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.memory.connect.ui.DatasetUiState
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

fun recordDatasetIcon(kind: RecordDataset): ImageVector = when (kind) {
    RecordDataset.BILLS -> Icons.AutoMirrored.Rounded.ReceiptLong
    RecordDataset.TODOS -> Icons.AutoMirrored.Rounded.EventNote
    RecordDataset.PICKUPS -> Icons.Rounded.Inventory2
}

fun LazyListScope.recordsSection(
    kind: RecordDataset,
    state: DatasetUiState,
    onLoadMore: () -> Unit,
    onOpenMemory: (String) -> Unit = {},
) {
    val items = if (state.dataset == kind.key) state.items else emptyList()
    val total = if (state.dataset == kind.key) state.total else 0
    val loading = state.loading || state.dataset != kind.key

    item(key = "records_header_${kind.key}") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "共 $total 条${kind.label}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
    if (!loading && items.isEmpty()) {
        item(key = "records_empty_${kind.key}") {
            EmptyRecordCard(kind)
        }
    }
    items(
        items = items,
        key = { record -> recordKey(kind, record) },
    ) { record ->
        if (record is JsonObject) {
            RecordCard(kind = kind, record = record, onOpenMemory = onOpenMemory)
        }
    }
    if (items.isNotEmpty() && items.size < total) {
        item(key = "records_more_${kind.key}") {
            FilledTonalButton(
                onClick = onLoadMore,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("加载更多（已显示 ${items.size}/$total）")
            }
        }
    }
}

private fun recordKey(kind: RecordDataset, element: JsonElement): String {
    val record = element as? JsonObject ?: return "${kind.key}:${element.hashCode()}"
    val id = when (kind) {
        RecordDataset.BILLS -> record.recordText("bill_id")
        RecordDataset.TODOS -> record.recordText("todo_id")
        RecordDataset.PICKUPS -> record.recordText("pickup_id")
    }
    return id ?: "${kind.key}:${record.hashCode()}"
}

@Composable
private fun EmptyRecordCard(kind: RecordDataset) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = recordDatasetIcon(kind),
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "还没有提取到${kind.label}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "在首页提取 ColorOS 小布记忆后，${kind.label}会显示在这里。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RecordCard(
    kind: RecordDataset,
    record: JsonObject,
    onOpenMemory: (String) -> Unit,
) {
    var showDetail by remember { mutableStateOf(false) }
    val linkedMemory = record.recordText("associate_memory_id")
    when (kind) {
        RecordDataset.BILLS -> BillCard(record) { showDetail = true }
        RecordDataset.TODOS -> TodoCard(record) { showDetail = true }
        RecordDataset.PICKUPS -> PickupCard(record) { showDetail = true }
    }
    if (showDetail) {
        RecordDetailDialog(
            kind = kind,
            record = record,
            onDismiss = { showDetail = false },
            onOpenMemory = linkedMemory?.takeIf { it.isNotBlank() }?.let { memoryId ->
                { onOpenMemory(memoryId) }
            },
        )
    }
}

@Composable
private fun BillCard(record: JsonObject, onClick: () -> Unit) {
    val title = record.recordText("merchant_name", "product_name", "remarks") ?: "消费记录"
    val amount = formatBillAmount(record.recordText("amount"))
    val category = record.recordText("category_name", "category")
    val time = recordTimestamp(
        record,
        timeKeys = listOf("transaction_time"),
        textKeys = listOf("transaction_time_str"),
    )
    val subtitle = listOfNotNull(category, time).joinToString(" · ")
    val remarks = record.recordText("remarks")
    RecordCardShell(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (amount != null) {
                Text(
                    text = amount,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (!remarks.isNullOrBlank() && remarks != title) {
            Text(
                text = remarks,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TodoCard(record: JsonObject, onClick: () -> Unit) {
    val title = record.recordText("title", "content", "description") ?: "待办事项"
    val time = recordTimestamp(
        record,
        timeKeys = listOf("start_time", "end_time"),
        textKeys = listOf("start_time_str", "time_str"),
    )
    val detail = record.recordText("description", "content", "remarks")
    RecordCardShell(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = recordDatasetIcon(RecordDataset.TODOS),
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (time != null) {
                    Text(
                        text = time,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!detail.isNullOrBlank() && detail != title) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PickupCard(record: JsonObject, onClick: () -> Unit) {
    val code = record.recordText("code", "pickup_code") ?: "（无取件码）"
    val station = record.recordText("station", "address")
    val time = recordTimestamp(
        record,
        timeKeys = listOf("create_time", "pickup_time", "start_time"),
        textKeys = listOf("create_time_str", "pickup_time_str"),
    )
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    RecordCardShell(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = code,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                )
                if (!station.isNullOrBlank()) {
                    Text(
                        text = station,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (time != null) {
                    Text(
                        text = time,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(
                onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("取件码", code)))
                    }
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.size(5.dp))
                Text("复制")
            }
        }
    }
}

@Composable
private fun RecordCardShell(
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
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
            content()
        }
    }
}

@Composable
private fun RecordDetailDialog(
    kind: RecordDataset,
    record: JsonObject,
    onDismiss: () -> Unit,
    onOpenMemory: (() -> Unit)?,
) {
    val entries = recordDetailEntries(record)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${kind.label}详情") },
        text = {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (entries.isEmpty()) {
                        Text("没有字段", style = MaterialTheme.typography.bodyMedium)
                    }
                    entries.forEach { (label, value) ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = value,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
        dismissButton = onOpenMemory?.let { open ->
            {
                TextButton(
                    onClick = {
                        onDismiss()
                        open()
                    },
                ) { Text("查看关联记忆") }
            }
        },
    )
}
