package com.memory.connect.ui.memory

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image as ImageIcon
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.memory.connect.AppGraph
import com.memory.connect.sdk.ApiMediaRef
import com.memory.connect.sdk.CollectionDto
import com.memory.connect.sdk.MemoryDto
import com.memory.connect.ui.components.DetailSection
import com.memory.connect.ui.components.LabelValue
import com.memory.connect.ui.components.NoteCard
import com.memory.connect.ui.components.SectionHeader
import com.memory.connect.ui.components.prettyJson
import com.memory.connect.ui.DatasetUiState
import com.memory.connect.ui.records.RecordDataset
import com.memory.connect.ui.records.recordsSection
import com.memory.connect.util.formatTimestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoriesScreen(
    memories: List<MemoryDto>,
    total: Int,
    loading: Boolean,
    collections: List<CollectionDto>,
    selectedDataset: String?,
    datasetState: DatasetUiState,
    datasetCounts: Map<String, Int>,
    onSearch: (query: String, collectionId: String?, limit: Int) -> Unit,
    onSelectDataset: (String?) -> Unit,
    onLoadDataset: (dataset: String, limit: Int) -> Unit,
    onMemoryClick: (MemoryDto) -> Unit,
    onOpenMemoryById: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedCollectionId by rememberSaveable { mutableStateOf<String?>(null) }
    var limit by rememberSaveable { mutableIntStateOf(60) }
    var datasetLimit by rememberSaveable { mutableIntStateOf(200) }
    val activeDataset = RecordDataset.fromKey(selectedDataset)

    LaunchedEffect(query, selectedCollectionId, limit, selectedDataset) {
        if (activeDataset == null) {
            if (query.isNotBlank()) delay(250)
            onSearch(query, selectedCollectionId, limit)
        }
    }
    LaunchedEffect(selectedDataset, datasetLimit) {
        if (activeDataset != null) {
            onLoadDataset(activeDataset.key, datasetLimit)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "记忆",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "只读浏览从手机系统提取并保存在本机的记忆与结构化记录",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilterChip(
                    selected = activeDataset == null,
                    onClick = {
                        onSelectDataset(null)
                        datasetLimit = 200
                    },
                    label = { Text("全部记忆") },
                )
                RecordDataset.entries.forEach { kind ->
                    val count = datasetCounts[kind.key] ?: 0
                    FilterChip(
                        selected = activeDataset == kind,
                        onClick = {
                            onSelectDataset(if (activeDataset == kind) null else kind.key)
                            datasetLimit = 200
                        },
                        label = { Text(if (count > 0) "${kind.label} $count" else kind.label) },
                    )
                }
            }
        }
        if (activeDataset != null) {
            recordsSection(
                kind = activeDataset,
                state = datasetState,
                onLoadMore = { datasetLimit = (datasetLimit + 200).coerceAtMost(500) },
                onOpenMemory = onOpenMemoryById,
            )
            return@LazyColumn
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    limit = 60
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                placeholder = { Text("搜索摘要、原文、来源或标签") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空搜索")
                        }
                    }
                },
            )
        }
        if (collections.isNotEmpty()) {
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilterChip(
                        selected = selectedCollectionId == null,
                        onClick = {
                            selectedCollectionId = null
                            limit = 60
                        },
                        label = { Text("全部") },
                    )
                    collections.forEach { collection ->
                        FilterChip(
                            selected = selectedCollectionId == collection.collectionId,
                            onClick = {
                                selectedCollectionId =
                                    if (selectedCollectionId == collection.collectionId) null else collection.collectionId
                                limit = 60
                            },
                            label = {
                                Text(
                                    text = collection.name ?: "未命名合集",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (selectedCollectionId == null) "共 $total 条记忆" else "当前合集共 $total 条",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        }
        if (!loading && memories.isEmpty()) {
            item {
                EmptyMemories(query.isNotBlank() || selectedCollectionId != null)
            }
        }
        items(
            count = memories.size,
            key = { index -> memories[index].uid.ifBlank { memories[index].memoryId } },
        ) { index ->
            val memory = memories[index]
            MemoryListCard(memory = memory, onClick = { onMemoryClick(memory) })
        }
        if (memories.size < total) {
            item {
                FilledTonalButton(
                    onClick = { limit = (limit + 60).coerceAtMost(500) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("加载更多（已显示 ${memories.size}/$total）")
                }
            }
        }
    }
}

@Composable
private fun EmptyMemories(filtered: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (filtered) Icons.Rounded.SearchOff else Icons.Rounded.CollectionsBookmark,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (filtered) "没有找到匹配的记忆" else "资料库还是空的",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (filtered) "换一个关键词，或清除合集筛选后再试。" else "回到首页，从 ColorOS 小布记忆中提取，或从加密备份导入。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MemoryListCard(memory: MemoryDto, onClick: () -> Unit) {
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
                .padding(17.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = sourceInitial(memory.appName),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = memory.appName ?: "小布记忆",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatTimestamp(memory.createdTs) ?: "时间未知",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (memory.hasMedia) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ImageIcon,
                            contentDescription = "包含图片",
                            modifier = Modifier
                                .padding(7.dp)
                                .size(17.dp),
                        )
                    }
                }
                if (memory.hasSensitive) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "包含敏感记录",
                            modifier = Modifier
                                .padding(7.dp)
                                .size(17.dp),
                        )
                    }
                }
            }
            Text(
                text = memory.summary?.takeIf { it.isNotBlank() }
                    ?: memory.dataText?.takeIf { it.isNotBlank() }
                    ?: memory.dataTextCleanup?.takeIf { it.isNotBlank() }
                    ?: "（无文字内容）",
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            val tags = (memory.collections + memory.labels + memory.keywords).distinct().take(4)
            if (tags.isNotEmpty()) {
                Text(
                    text = tags.joinToString("  ·  "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun sourceInitial(appName: String?): String =
    appName?.trim()?.takeIf { it.isNotEmpty() }?.first()?.toString() ?: "记"

@Composable
fun MemoryDetailScreen(
    memory: MemoryDto,
    onBack: () -> Unit,
) {
    var previewMedia by remember { mutableStateOf<ApiMediaRef?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                }
                Column {
                    Text(
                        text = "记忆详情",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = formatTimestamp(memory.createdTs) ?: memory.memoryId,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                text = memory.appName ?: "小布记忆",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        formatTimestamp(memory.createdTs)?.let {
                            Text(it, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    SelectionContainer {
                        Text(
                            text = memory.summary?.takeIf { it.isNotBlank() }
                                ?: memory.dataText?.takeIf { it.isNotBlank() }
                                ?: "（这条记忆没有摘要）",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (memory.collections.isNotEmpty() || memory.labels.isNotEmpty()) {
                        Text(
                            text = buildList {
                                if (memory.collections.isNotEmpty()) add("合集：${memory.collections.joinToString("、")}")
                                if (memory.labels.isNotEmpty()) add("标签：${memory.labels.joinToString("、")}")
                            }.joinToString("\n"),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        if (memory.keywords.isNotEmpty()) {
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    memory.keywords.forEach { keyword ->
                        AssistChip(onClick = {}, label = { Text(keyword) })
                    }
                }
            }
        }

        val originalText = memory.dataText?.takeIf { it.isNotBlank() }
        if (originalText != null) {
            item {
                DetailSection(title = "原文") {
                    SelectionContainer {
                        Text(
                            text = originalText,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
        memory.dataTextCleanup?.takeIf { it.isNotBlank() && it != originalText }?.let { cleaned ->
            item {
                DetailSection(title = "整理后文本") {
                    SelectionContainer {
                        Text(cleaned, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        memory.notes?.takeIf { it.isNotBlank() }?.let { notes ->
            item {
                DetailSection(title = "备注") {
                    SelectionContainer { Text(notes, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }

        if (memory.media.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "截图与附件",
                    subtitle = "${memory.media.size} 个媒体文件 · 点击查看大图",
                )
            }
            item {
                MediaGallery(
                    media = memory.media,
                    onPreview = { previewMedia = it },
                )
            }
        }

        memory.highlightInfos?.let { highlights ->
            item {
                JsonDetailSection("高亮信息", highlights)
            }
        }
        memory.cardInfo?.let { card ->
            item {
                JsonDetailSection("卡片信息", card)
            }
        }
        jsonArrayOrNull(memory.bills, "账单记录")?.let { value ->
            item { JsonDetailSection("账单记录", value) }
        }
        jsonArrayOrNull(memory.todos, "日程与待办")?.let { value ->
            item { JsonDetailSection("日程与待办", value) }
        }
        jsonArrayOrNull(memory.pickupCodes, "取件码")?.let { value ->
            item { JsonDetailSection("取件码", value) }
        }
        jsonArrayOrNull(memory.addresses, "地址记录")?.let { value ->
            item { JsonDetailSection("地址记录", value) }
        }
        memory.entities?.takeIf { it.isNotEmpty() }?.let { entities ->
            item { JsonDetailSection("实体信息", JsonArray(entities)) }
        }
        memory.attachments?.takeIf { it.isNotEmpty() }?.let { attachments ->
            item { JsonDetailSection("附件元数据", JsonArray(attachments)) }
        }

        if (memory.media.isEmpty() && !memory.hasSensitive) {
            item {
                NoteCard(
                    text = "这条记忆不包含额外媒体或结构化敏感记录。",
                    icon = Icons.Rounded.CheckCircle,
                )
            }
        }
        item {
            DetailSection(title = "来源与标识") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LabelValue("来源应用", memory.appName ?: "未知")
                    memory.packageName?.let { LabelValue("包名", it) }
                    memory.sceneName?.let { LabelValue("场景", it) }
                    memory.dataSource?.let { LabelValue("数据来源", it) }
                    LabelValue("记忆 ID", memory.memoryId)
                    LabelValue("资料库 UID", memory.uid)
                    memory.deeplink?.let { LabelValue("原始链接", it) }
                }
            }
        }
    }

    previewMedia?.let { media ->
        MediaPreviewDialog(media = media, onDismiss = { previewMedia = null })
    }
}

private fun jsonArrayOrNull(items: List<JsonObject>?, title: String): JsonElement? {
    if (items.isNullOrEmpty()) return null
    return JsonArray(items)
}

@Composable
private fun JsonDetailSection(title: String, element: JsonElement) {
    DetailSection(title = title) {
        SelectionContainer {
            Text(
                text = prettyJson(element),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun MediaGallery(
    media: List<ApiMediaRef>,
    onPreview: (ApiMediaRef) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        media.forEach { item ->
            val bitmap = rememberMediaBitmap(item.id, maxEdge = 1280)
            Card(
                onClick = { onPreview(item) },
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = item.fileName,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 10f)
                                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ImageIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(32.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = if (item.mimeType.startsWith("image/")) "图片未能预览" else item.mimeType,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.fileName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${mimeLabel(item.kind)} · ${item.mimeType}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (item.mimeType.startsWith("image/")) {
                            Text(
                                text = "查看大图",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun mimeLabel(kind: String): String = when (kind.uppercase()) {
    "SCREENSHOT" -> "截图"
    "ATTACHMENT" -> "附件"
    else -> kind
}

@Composable
private fun MediaPreviewDialog(media: ApiMediaRef, onDismiss: () -> Unit) {
    val bitmap = rememberMediaBitmap(media.id, maxEdge = 2400)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black,
            contentColor = Color.White,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = media.fileName,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 56.dp, bottom = 24.dp),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, null, modifier = Modifier.size(40.dp))
                        Text("无法预览 ${media.fileName}")
                        Text(media.mimeType, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = media.fileName,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭预览")
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberMediaBitmap(mediaId: String, maxEdge: Int): ImageBitmap? {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, mediaId, maxEdge) {
        value = withContext(Dispatchers.IO) {
            val graph = AppGraph.from(context)
            val row = graph.library.getMediaRow(mediaId) ?: return@withContext null
            val file = graph.library.mediaFile(row) ?: return@withContext null
            runCatching { decodeSampledBitmap(file, maxEdge)?.asImageBitmap() }.getOrNull()
        }
    }
    return bitmap
}

private fun decodeSampledBitmap(file: File, maxEdge: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxEdge * 2 || bounds.outHeight / sampleSize > maxEdge * 2) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeFile(file.absolutePath, options)
}
