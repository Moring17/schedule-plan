package com.scheduleplan.ui.screens.diary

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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.data.remote.dto.DiaryStoryItem
import com.scheduleplan.data.remote.dto.HerDiaryItem
import com.scheduleplan.data.remote.dto.NightNoteItem
import com.scheduleplan.data.remote.dto.QuoteItem
import com.scheduleplan.ui.screens.partner.BottomInputBar
import com.scheduleplan.ui.screens.partner.CardSurface
import com.scheduleplan.ui.screens.partner.CompanionScaffold

private val DIARY_VIEWS = listOf("时间线", "便签墙", "你的本子", "夜记", "摘录")

@Composable
fun DiaryScreen(
    onBack: () -> Unit,
    viewModel: DiaryViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    CompanionScaffold(title = "日记", onBack = onBack) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DIARY_VIEWS.forEach { view ->
                val selected = state.view == view
                Text(
                    text = view,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        )
                        .clickable { viewModel.switchView(view) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (state.view) {
                "时间线" -> items(state.stories, key = { it.id }) { TimelineItem(it) }
                "便签墙" -> items(state.stories, key = { it.id }) { WallItem(it) }
                "你的本子" -> {
                    items(state.hers, key = { it.id }) { item ->
                        CardSurface(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
                "夜记" -> items(state.nights, key = { it.id }) { NightItem(it) }
                "摘录" -> {
                    items(state.quotes, key = { it.id }) { QuoteCard(it, onDelete = { viewModel.deleteQuote(it.id) }) }
                }
            }
        }
        if (state.view == "你的本子" || state.view == "摘录") {
            BottomInputBar(
                value = state.input,
                onChange = viewModel::onInputChange,
                placeholder = if (state.view == "你的本子") "记点什么…" else "摘一句值得留的话…",
                actionLabel = if (state.view == "你的本子") "记上" else "摘上",
                onAction = if (state.view == "你的本子") {
                    { viewModel.addHerDiary() }
                } else {
                    { viewModel.addQuote() }
                }
            )
        }
    }
}

@Composable
private fun TimelineItem(item: DiaryStoryItem) {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = item.date + (item.title?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(0.dp))
            Text(
                text = item.content,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun WallItem(item: DiaryStoryItem) {
    val color = when {
        item.valence > 0 -> Color(0xFFF3E4C9)
        item.valence < 0 -> Color(0xFFC9D4E3)
        else -> Color(0xFFE8E6DE)
    }
    val alpha = 0.45f + (item.intensity - 1) * 0.1f
    CardSurface(modifier = Modifier.fillMaxWidth(), color = color.copy(alpha = alpha)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = item.date,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = item.content,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun NightItem(item: NightNoteItem) {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "${item.date} ${item.time}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = item.content,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun QuoteCard(item: QuoteItem, onDelete: () -> Unit) {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "\u201C${item.quote}\u201D",
                    style = MaterialTheme.typography.bodyMedium
                )
                item.note?.takeIf { it.isNotBlank() }?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "删除",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable { onDelete() }
            )
        }
    }
}
