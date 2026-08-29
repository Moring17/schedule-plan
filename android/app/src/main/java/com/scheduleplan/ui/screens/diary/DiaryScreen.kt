package com.scheduleplan.ui.screens.diary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import java.time.LocalDate

private val DIARY_VIEWS = listOf("时间线", "便签墙", "你的本子", "夜记", "摘录")

/** 待确认的删除目标：kind 区分三个可删视图。 */
private data class DeleteTarget(val kind: String, val id: Long, val preview: String)

@Composable
fun DiaryScreen(
    onBack: () -> Unit,
    viewModel: DiaryViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<DeleteTarget?>(null) }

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

        state.error?.let { message ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "知道了",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { viewModel.dismissError() }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        if (state.loading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (state.view) {
                    "时间线" -> {
                        if (state.stories.isEmpty()) {
                            item { EmptyHint("还没有故事。和他多聊聊，时间线会自己长出来。") }
                        } else {
                            items(state.stories, key = { it.id }) { TimelineItem(it) }
                        }
                    }
                    "便签墙" -> {
                        if (state.stories.isEmpty()) {
                            item { EmptyHint("便签墙还空着。等有心事的日子，这里会贴满颜色。") }
                        } else {
                            items(state.stories, key = { it.id }) { WallItem(it) }
                        }
                    }
                    "你的本子" -> {
                        if (state.hers.isEmpty()) {
                            item { EmptyHint("本子还是空的。想记什么，写在下面就好。") }
                        } else {
                            items(state.hers, key = { it.id }) { item ->
                                HersItem(
                                    item = item,
                                    onDelete = {
                                        pendingDelete = DeleteTarget(
                                            kind = "hers",
                                            id = item.id,
                                            preview = item.text
                                        )
                                    }
                                )
                            }
                        }
                    }
                    "夜记" -> {
                        if (state.nights.isEmpty()) {
                            item { EmptyHint("他还没在夜里醒来过。开着「夜里自动醒来」，某晚也许会收到一句晚安。") }
                        } else {
                            items(state.nights, key = { it.id }) { item ->
                                NightItem(
                                    item = item,
                                    onDelete = {
                                        pendingDelete = DeleteTarget(
                                            kind = "night",
                                            id = item.id,
                                            preview = item.content
                                        )
                                    }
                                )
                            }
                        }
                    }
                    "摘录" -> {
                        if (state.quotes.isEmpty()) {
                            item { EmptyHint("还没摘过句子。看到值得留的话，抄在下面。") }
                        } else {
                            items(state.quotes, key = { it.id }) { item ->
                                QuoteCard(
                                    item = item,
                                    onDelete = {
                                        pendingDelete = DeleteTarget(
                                            kind = "quote",
                                            id = item.id,
                                            preview = item.quote
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        if (state.view == "你的本子" || state.view == "摘录") {
            val input = if (state.view == "你的本子") state.inputHers else state.inputQuote
            BottomInputBar(
                value = input,
                onChange = if (state.view == "你的本子") viewModel::onHersInput else viewModel::onQuoteInput,
                placeholder = if (state.view == "你的本子") "记点什么…" else "摘一句值得留的话…",
                actionLabel = if (state.view == "你的本子") "记上" else "摘上",
                enabled = !state.busy && input.isNotBlank(),
                onAction = if (state.view == "你的本子") {
                    { viewModel.addHerDiary() }
                } else {
                    { viewModel.addQuote() }
                }
            )
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删掉这条？") },
            text = {
                Text(
                    text = target.preview.let { if (it.length > 40) it.take(40) + "…" else it },
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (target.kind) {
                            "hers" -> viewModel.deleteHerDiary(target.id)
                            "night" -> viewModel.deleteNightNote(target.id)
                            else -> viewModel.deleteQuote(target.id)
                        }
                        pendingDelete = null
                    }
                ) { Text("删掉") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("算了") }
            }
        )
    }
}

/** "2026-08-29" → "08月29日"，解析失败原样返回。 */
private fun friendlyDate(date: String): String = try {
    val d = LocalDate.parse(date)
    "%02d月%02d日".format(d.monthValue, d.dayOfMonth)
} catch (e: Exception) {
    date
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp, horizontal = 16.dp)
    )
}

@Composable
private fun TimelineItem(item: DiaryStoryItem) {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = friendlyDate(item.date) + (item.title?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = item.content,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
            if (item.unresolved || !item.keywords.isNullOrBlank()) {
                val meta = buildString {
                    if (!item.keywords.isNullOrBlank()) append(item.keywords)
                    if (item.unresolved) {
                        if (isNotEmpty()) append("　·　")
                        append("未完待续")
                    }
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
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
                text = friendlyDate(item.date),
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
private fun HersItem(item: HerDiaryItem, onDelete: () -> Unit) {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = item.text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "删除",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clickable { onDelete() }
                    .padding(8.dp)
            )
        }
    }
}

@Composable
private fun NightItem(item: NightNoteItem, onDelete: () -> Unit) {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${friendlyDate(item.date)} ${item.time}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clickable { onDelete() }
                        .padding(8.dp)
                )
            }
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
            modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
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
                modifier = Modifier
                    .clickable { onDelete() }
                    .padding(8.dp)
            )
        }
    }
}
