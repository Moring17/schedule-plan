package com.scheduleplan.ui.screens.whispers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.data.remote.dto.WhisperItem
import com.scheduleplan.ui.screens.partner.BottomInputBar
import com.scheduleplan.ui.screens.partner.CompanionScaffold
import com.scheduleplan.ui.screens.partner.PageHint

@Composable
fun WhispersScreen(
    onBack: () -> Unit,
    viewModel: WhispersViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    CompanionScaffold(title = "悄悄话", onBack = onBack) {
        PageHint(
            text = "这里的话不会出现在聊天里。你写下的他会知道，但他不会说——除非有一条他实在没法装作没看见。"
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.whispers, key = { it.id }) { item ->
                WhisperBubble(item)
            }
        }
        BottomInputBar(
            value = state.input,
            onChange = viewModel::onInputChange,
            placeholder = "悄悄跟他说点什么…",
            actionLabel = "放下",
            onAction = viewModel::send
        )
    }
}

@Composable
private fun WhisperBubble(item: WhisperItem) {
    val isHer = item.who == "her"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isHer) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.85f)
                .clip(
                    RoundedCornerShape(
                        topStart = 14.dp,
                        topEnd = 14.dp,
                        bottomStart = if (isHer) 14.dp else 4.dp,
                        bottomEnd = if (isHer) 4.dp else 14.dp
                    )
                ),
            color = if (isHer) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
            }
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(text = item.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
