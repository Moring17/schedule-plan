package com.scheduleplan.ui.screens.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.data.sync.SyncStatus
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.ui.screens.partner.CardSurface
import com.scheduleplan.ui.screens.partner.SectionTitle
import com.scheduleplan.ui.shell.FullscreenScaffold
import java.time.format.DateTimeFormatter

@Composable
fun PlanSyncScreen(
    onBack: () -> Unit,
    viewModel: PlanSyncViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    FullscreenScaffold(title = "计划同步", onBack = onBack) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = syncStatusLabel(state.syncState.status),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = state.syncState.lastSyncAt?.let {
                                    "最近同步：${it.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}"
                                } ?: "还没有同步记录",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Button(onClick = viewModel::syncNow, enabled = !state.syncing) {
                            if (state.syncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.width(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (state.syncing) "同步中" else "立即同步")
                        }
                    }
                }
            }
            state.message?.let { message ->
                item {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item { SectionTitle("离线创建的待补推计划（${state.pendingCreates.size}）") }
            if (state.pendingCreates.isEmpty()) {
                item {
                    Text(
                        text = "当前没有待补推计划",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 14.dp)
                    )
                }
            } else {
                items(state.pendingCreates, key = { it.id }) { plan ->
                    PendingPlanRow(plan)
                }
            }
        }
    }
}

@Composable
private fun PendingPlanRow(plan: Plan) {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = plan.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "本地创建 ${plan.createdAt.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))} · 等待同步",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

private fun syncStatusLabel(status: SyncStatus): String = when (status) {
    SyncStatus.SYNCING -> "同步中…"
    SyncStatus.SUCCESS -> "已同步"
    SyncStatus.OFFLINE -> "离线，显示本地数据"
    SyncStatus.FAILED -> "同步失败"
}
