package com.scheduleplan.ui.screens.memories

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.scheduleplan.ui.screens.partner.SectionTitle

@Composable
fun MemoriesScreen(
    onBack: () -> Unit,
    viewModel: MemoriesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    CompanionScaffold(title = "记忆", onBack = onBack) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                SectionTitle("他记得的事（${state.memories.size}）")
            }
            items(state.memories, key = { it.id }) { memory ->
                MemoryRow(memory, onDelete = { viewModel.deleteMemory(memory.id) })
            }
            item {
                BottomInputBar(
                    value = state.memoryInput,
                    onChange = viewModel::onMemoryInputChange,
                    placeholder = "让他记住…",
                    actionLabel = "记住",
                    onAction = viewModel::addMemory
                )
            }

            item {
                SectionTitle("他是谁（人设可编辑）")
            }
            item {
                OutlinedTextField(
                    value = state.persona,
                    onValueChange = viewModel::onPersonaChange,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 5,
                    maxLines = 12,
                    shape = RoundedCornerShape(12.dp)
                )
            }
            item {
                Text(
                    text = if (state.personaDirty) "保存人设" else "已保存",
                    color = if (state.personaDirty) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(enabled = state.personaDirty) { viewModel.savePersona() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun MemoryRow(item: MemoryItemDto, onDelete: () -> Unit) {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${item.importance}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = item.content,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "删除",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable { onDelete() }
            )
        }
    }
}
