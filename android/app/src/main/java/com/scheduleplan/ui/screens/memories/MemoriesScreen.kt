package com.scheduleplan.ui.screens.memories

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.ui.screens.partner.BottomInputBar
import com.scheduleplan.ui.screens.partner.CardSurface
import com.scheduleplan.ui.screens.partner.CompanionScaffold
import com.scheduleplan.ui.screens.partner.PageHint
import com.scheduleplan.ui.screens.partner.SectionTitle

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
    val shownMemories = state.memories.filter { memory ->
        (layerFilter == "全部" || memory.displayLayer() == layerFilter) &&
            memory.content.contains(query.trim(), ignoreCase = true)
    }
    CompanionScaffold(title = "记忆库", onBack = onBack) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "记忆概览",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        PageHint("全部 ${state.memories.size} · 参与召回 ${state.memories.count { it.status == "approved" && it.injectionEnabled }} · 待审 ${state.memories.count { it.status == "pending" }}")
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("搜索记忆") }
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("全部", "L1", "L2", "L3").forEach { layer ->
                        FilterChip(selected = layerFilter == layer, onClick = { layerFilter = layer }, label = { Text(layer) })
                    }
                }
            }
            item { SectionTitle("${layerFilter}记忆（${shownMemories.size}）") }
            if (shownMemories.isEmpty()) {
                item {
                    Text(
                        text = "还没有长期记忆。可以手动写下一件希望她记住的事。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            } else {
                items(shownMemories, key = { it.id }) { memory ->
                    MemoryRow(
                        memory,
                        onDelete = { deleteCandidate = memory },
                        onInjectionChange = { viewModel.setInjectionEnabled(memory, it) },
                        onEdit = { viewModel.openEditor(memory) }
                    )
                }
            }
            item {
                BottomInputBar(
                    value = state.memoryInput,
                    onChange = viewModel::onMemoryInputChange,
                    placeholder = "让她记住…",
                    actionLabel = "记住",
                    onAction = viewModel::addMemory
                )
            }
            state.error?.let { error ->
                item {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
    state.editor?.let { editor ->
        ModalBottomSheet(onDismissRequest = viewModel::closeEditor) {
            MemoryEditorSheet(
                memory = editor,
                onContentChange = viewModel::editContent,
                onLayerChange = viewModel::editLayer,
                onStatusChange = viewModel::editStatus,
                onInjectionChange = viewModel::editInjection,
                onSave = viewModel::saveEditor
            )
        }
    }
    deleteCandidate?.let { memory ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("删除这条记忆？") },
            text = {
                Text("“${memory.content.take(80)}${if (memory.content.length > 80) "…" else ""}”\n\n删除后不可恢复。")
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("取消") }
            },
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
private fun MemoryRow(
    item: MemoryItemDto,
    onDelete: () -> Unit,
    onInjectionChange: (Boolean) -> Unit,
    onEdit: () -> Unit
) {
    val layer = item.displayLayer()
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = layer,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f).clickable(onClick = onEdit)) {
                Text(text = item.content, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = if (item.status == "pending") "待审：不会参与召回" else if (item.injectionEnabled) "参与召回" else "已关闭召回",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = item.status == "approved" && item.injectionEnabled,
                onCheckedChange = onInjectionChange,
                enabled = item.status == "approved"
            )
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "删除记忆",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable { onDelete() }
            )
        }
    }
}

@Composable
private fun MemoryEditorSheet(
    memory: MemoryItemDto,
    onContentChange: (String) -> Unit,
    onLayerChange: (String) -> Unit,
    onStatusChange: (String) -> Unit,
    onInjectionChange: (Boolean) -> Unit,
    onSave: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("编辑记忆", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(value = memory.content, onValueChange = onContentChange, modifier = Modifier.fillMaxWidth(), minLines = 4)
        Text("层级", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("L1", "L2", "L3").forEach { layer ->
                FilterChip(selected = memory.displayLayer() == layer, onClick = { onLayerChange(layer) }, label = { Text(layer) })
            }
        }
        Text("状态", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = memory.status == "approved", onClick = { onStatusChange("approved") }, label = { Text("已审核") })
            FilterChip(selected = memory.status == "pending", onClick = { onStatusChange("pending") }, label = { Text("待审") })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("参与召回", modifier = Modifier.weight(1f))
            Switch(checked = memory.status == "approved" && memory.injectionEnabled, onCheckedChange = onInjectionChange, enabled = memory.status == "approved")
        }
        PageHint(if (memory.sourceMessageIds.isEmpty()) "暂无来源消息关系，未显示或伪造来源。" else "来源消息 ${memory.sourceMessageIds.size} 条")
        TextButton(onClick = onSave, enabled = memory.content.isNotBlank()) { Text("保存修改") }
    }
}

private fun MemoryItemDto.displayLayer(): String = when {
    layer in setOf("L1", "L2", "L3") -> layer
    importance >= 5 -> "L3"
    importance >= 3 -> "L2"
    else -> "L1"
}
