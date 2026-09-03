package com.scheduleplan.ui.screens.proactivity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.ui.screens.partner.CardSurface
import com.scheduleplan.ui.screens.partner.PageHint
import com.scheduleplan.ui.screens.partner.SectionTitle
import com.scheduleplan.ui.shell.FullscreenScaffold

@Composable
fun ProactivityScreen(
    onBack: () -> Unit,
    viewModel: ProactivityViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    FullscreenScaffold(title = "主动性与通知", onBack = onBack) {
        if (state.loading) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalArrangement = Arrangement.Center
            ) { CircularProgressIndicator() }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { SectionTitle("主动性") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        ToggleRow(
                            title = "夜里自动醒来",
                            subtitle = "23:30–06:30 醒来写夜记、留便条",
                            checked = state.heartbeatOn,
                            onCheckedChange = viewModel::setHeartbeat
                        )
                        Text(
                            text = if (state.count > 0) {
                                "今晚已醒 ${state.count}/${state.max} 次" +
                                    (state.lastAt?.let { " · 上次 ${it.take(16).replace("T", " ")}" } ?: "")
                            } else {
                                "今晚还没醒过"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item { SectionTitle("通知") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        ToggleRow(
                            title = "推送通知",
                            subtitle = "关闭后只落库，打开 App 时补收",
                            checked = state.pushOn,
                            onCheckedChange = viewModel::setPush
                        )
                        Text(
                            text = when {
                                state.pushProvider == "ntfy" && !state.topic.isNullOrBlank() ->
                                    "通道：ntfy · 主题 ${state.topic}"
                                state.pushProvider == "ntfy" -> "通道：ntfy（主题未配置）"
                                else -> "通道未配置，App 打开时同步便条"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item { SectionTitle("诊断") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        PageHint("诊断操作会真实触发服务端心跳或推送，并继续遵守开关与每夜额度。")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = viewModel::testHeartbeat) { Text("触发一次心跳") }
                            Spacer(Modifier.width(6.dp))
                            TextButton(onClick = viewModel::testPush) { Text("发送测试推送") }
                        }
                        state.heartbeatTestResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        state.pushTestResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            state.error?.let { error ->
                item { Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
