package com.scheduleplan.ui.screens.memories

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.ui.screens.partner.CompanionScaffold

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoriesScreen(
    onBack: () -> Unit,
    viewModel: MemoriesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var layerFilter by rememberSaveable { mutableStateOf("全部") }
    var query by rememberSaveable { mutableStateOf("") }
    var deleteCandidate by remember { mutableStateOf<MemoryItemDto?>(null) }
    var explanationExpanded by rememberSaveable { mutableStateOf(false) }
    val enabledCount = state.memories.count { it.status == "approved" && it.injectionEnabled }
    val pendingCount = state.memories.count { it.status != "approved" || !it.injectionEnabled }
    val normalizedQuery = query.trim()
    val shownMemories = state.memories.filter { memory ->
        (layerFilter == "全部" ||
            (layerFilter == "待审" && (memory.status != "approved" || !memory.injectionEnabled)) ||
            memory.displayLayer() == layerFilter) &&
            (normalizedQuery.isEmpty() || memory.titleOrExcerpt().contains(normalizedQuery, true) || memory.content.contains(normalizedQuery, true))
    }

    CompanionScaffold(
        title = "记忆库",
        subtitle = "审批、来源、禁用与检索",
        onBack = onBack
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                MemoryOverview(
                    total = state.memories.size,
                    enabled = enabledCount,
                    pending = pendingCount,
                    onCreate = viewModel::openCreate
                )
            }
            if (pendingCount > 0) {
                item { PendingReviewBanner(pendingCount) { layerFilter = "待审" } }
            }
            item {
                LayerGuide(
                    l1 = state.memories.count { it.displayLayer() == "L1" },
                    l2 = state.memories.count { it.displayLayer() == "L2" },
                    l3 = state.memories.count { it.displayLayer() == "L3" }
                )
            }
            item {
                MemoryControls(
                    query = query,
                    onQueryChange = { query = it },
                    selected = layerFilter,
                    pendingCount = pendingCount,
                    onSelect = { layerFilter = it }
                )
            }
            if (shownMemories.isEmpty()) {
                item {
                    MemoryEmpty(
                        hasMemories = state.memories.isNotEmpty(),
                        onAction = {
                            if (state.memories.isEmpty()) viewModel.openCreate()
                            else { query = ""; layerFilter = "全部" }
                        }
                    )
                }
            } else {
                items(shownMemories, key = { it.id }) { memory ->
                    MemoryRow(
                        item = memory,
                        onDelete = { deleteCandidate = memory },
                        onInjectionChange = { viewModel.setInjectionEnabled(memory, it) },
                        onEdit = { viewModel.openEditor(memory) }
                    )
                }
            }
            item {
                HorizontalDivider()
                Column(
                    modifier = Modifier.fillMaxWidth().clickable { explanationExpanded = !explanationExpanded }.padding(vertical = 16.dp)
                ) {
                    Text("这套记忆怎样工作", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    if (explanationExpanded) {
                        Text(
                            "L1 / L2 / L3 是可审阅层级。只有你明确启用的记忆才参与召回；当前不会自动升格、降权或遗忘。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }
            state.error?.let { error -> item { Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
            item { Spacer(Modifier.height(20.dp)) }
        }
    }

    state.editor?.let { editor ->
        ModalBottomSheet(
            onDismissRequest = viewModel::closeEditor,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = null
        ) {
            MemoryEditorSheet(
                memory = editor,
                creating = state.creating,
                onClose = viewModel::closeEditor,
                onTitleChange = viewModel::editTitle,
                onContentChange = viewModel::editContent,
                onLayerChange = viewModel::editLayer,
                onSave = viewModel::saveEditor
            )
        }
    }

    deleteCandidate?.let { memory ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("删除记忆“${memory.titleOrExcerpt()}”？") },
            text = { Text("删除后不可恢复，也会从后续对话召回中移除。") },
            dismissButton = { TextButton(onClick = { deleteCandidate = null }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteMemory(memory.id)
                    deleteCandidate = null
                }) { Text("确认删除", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}

@Composable
private fun MemoryOverview(total: Int, enabled: Int, pending: Int, onCreate: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalDivider()
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            OverviewMetric(total, "全部记忆", Modifier.weight(1f))
            VerticalDivider()
            OverviewMetric(enabled, "参与召回", Modifier.weight(1f))
            VerticalDivider()
            OverviewMetric(pending, "等待审阅", Modifier.weight(1f))
        }
        Button(onClick = onCreate, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("新记忆", fontWeight = FontWeight.Bold)
        }
        HorizontalDivider()
    }
}

@Composable
private fun OverviewMetric(value: Int, label: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = 8.dp, vertical = 15.dp)) {
        Text("$value", style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Serif)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PendingReviewBanner(count: Int, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 13.dp, bottomEnd = 22.dp, bottomStart = 13.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .25f))
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("$count 条记忆等你审阅", fontWeight = FontWeight.SemiBold)
                Text("未启用的内容不会交给模型", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("去看看", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun LayerGuide(l1: Int, l2: Int, l3: Int) {
    HorizontalDivider()
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        LayerMetric("L1", l1, "短期 · 最近片段", Modifier.weight(1f))
        VerticalDivider()
        LayerMetric("L2", l2, "长期 · 稳定事实与偏好", Modifier.weight(1f))
        VerticalDivider()
        LayerMetric("L3", l3, "核心 · 身份关系与边界", Modifier.weight(1f))
    }
    HorizontalDivider()
}

@Composable
private fun LayerMetric(layer: String, count: Int, note: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = 8.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(layer, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text("$count", style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Serif)
        Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MemoryControls(query: String, onQueryChange: (String) -> Unit, selected: String, pendingCount: Int, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(15.dp),
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Filled.Close, "清空记忆搜索") }
            },
            placeholder = { Text("找一段记忆") }
        )
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(13.dp)) {
            Row(Modifier.fillMaxWidth().padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf("全部", "L1", "L2", "L3", "待审").forEach { filter ->
                    val active = selected == filter
                    Surface(
                        modifier = Modifier.weight(1f).clickable { onSelect(filter) },
                        color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                        shape = RoundedCornerShape(10.dp),
                        shadowElevation = if (active) 2.dp else 0.dp
                    ) {
                        Box(Modifier.height(42.dp), contentAlignment = Alignment.Center) {
                            Text(
                                if (filter == "待审" && pendingCount > 0) "$filter $pendingCount" else filter,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryRow(item: MemoryItemDto, onDelete: () -> Unit, onInjectionChange: (Boolean) -> Unit, onEdit: () -> Unit) {
    val enabled = item.status == "approved" && item.injectionEnabled
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 15.dp, bottomEnd = 22.dp, bottomStart = 15.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = .35f) else MaterialTheme.colorScheme.outline)
    ) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            if (enabled) Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        MemoryBadge(item.layerLabel())
                        MemoryBadge(if (enabled) "已启用" else "待审")
                        Text(item.shortDate(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(40.dp)) { Icon(Icons.Filled.Edit, "编辑记忆 ${item.titleOrExcerpt()}") }
                    IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) { Icon(Icons.Filled.Delete, "删除记忆 ${item.titleOrExcerpt()}", tint = MaterialTheme.colorScheme.error) }
                }
                Text(item.titleOrExcerpt(), style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold)
                Text(item.content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        modifier = Modifier.clickable { onInjectionChange(!enabled) },
                        color = if (enabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(13.dp),
                        border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = .35f) else MaterialTheme.colorScheme.outline)
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(20.dp).background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface, RoundedCornerShape(7.dp)),
                                contentAlignment = Alignment.Center
                            ) { if (enabled) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp)) }
                            Spacer(Modifier.width(9.dp))
                            Text(if (enabled) "参与召回" else "启用记忆", style = MaterialTheme.typography.labelLarge, color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (item.sourceMessageIds.isEmpty()) "手动留下 · 无原文证据" else "${item.sourceMessageIds.size} 条原文证据",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MemoryBadge(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(999.dp)).padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun MemoryEmpty(hasMemories: Boolean, onAction: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 42.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Outlined.Psychology, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
        Text(if (hasMemories) "没有符合条件的记忆" else "记忆库还是空的", style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Serif)
        Text(if (hasMemories) "换一个关键词或层级。" else "新记忆先作为待审内容留下，不会偷跑进模型。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onAction) { Text(if (hasMemories) "查看全部" else "写第一条") }
    }
}

@Composable
private fun MemoryEditorSheet(
    memory: MemoryItemDto,
    creating: Boolean,
    onClose: () -> Unit,
    onTitleChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onLayerChange: (String) -> Unit,
    onSave: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.9f)
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(if (creating) "写一条记忆" else "整理这条记忆", style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold)
                Text(
                    if (creating) "新记忆先作为待审内容，不会偷跑进模型。" else "修改后保留原来的召回状态和证据索引。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "关闭记忆编辑") }
        }
        Surface(
            modifier = Modifier.fillMaxWidth().weight(1f),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    Text("标题", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    OutlinedTextField(value = memory.title.orEmpty(), onValueChange = { onTitleChange(it.take(120)) }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                    Text("内容", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = memory.content,
                        onValueChange = { onContentChange(it.take(4000)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 5,
                        maxLines = 8,
                        shape = RoundedCornerShape(14.dp)
                    )
                    Text("记忆层级", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf("L1" to "片段", "L2" to "长期", "L3" to "核心").forEach { (layer, label) ->
                            val active = memory.displayLayer() == layer
                            Surface(
                                modifier = Modifier.weight(1f).clickable { onLayerChange(layer) },
                                color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                            ) {
                                Text("$layer $label", Modifier.padding(vertical = 13.dp), textAlign = TextAlign.Center, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Button(
                    onClick = onSave,
                    enabled = !memory.title.isNullOrBlank() && memory.content.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Filled.Save, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (creating) "保存为待审记忆" else "保存修改", fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

internal fun MemoryItemDto.displayLayer(): String = when {
    layer in setOf("L1", "L2", "L3") -> layer
    importance >= 5 -> "L3"
    importance >= 3 -> "L2"
    else -> "L1"
}

internal fun MemoryItemDto.titleOrExcerpt(): String = title?.takeIf { it.isNotBlank() } ?:
    content.lineSequence().firstOrNull()?.trim().orEmpty().take(36).ifBlank { "未命名记忆" }

private fun MemoryItemDto.layerLabel(): String = when (displayLayer()) {
    "L1" -> "L1 片段"
    "L2" -> "L2 长期"
    else -> "L3 核心"
}

private fun MemoryItemDto.shortDate(): String = (updatedAt ?: createdAt)?.take(10)?.let { date ->
    date.substringAfter('-').replaceFirst("-", "/")
} ?: "时间待确认"
