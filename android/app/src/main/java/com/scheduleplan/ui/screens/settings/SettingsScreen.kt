package com.scheduleplan.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.data.prefs.ThemeMode
import com.scheduleplan.data.prefs.ThemeStyle
import com.scheduleplan.data.sync.SyncStatus
import com.scheduleplan.ui.screens.partner.CardSurface
import com.scheduleplan.ui.screens.partner.CompanionScaffold
import com.scheduleplan.ui.screens.partner.PageHint
import com.scheduleplan.ui.screens.partner.SectionTitle
import androidx.compose.material3.OutlinedTextField
import java.time.format.DateTimeFormatter

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val themeSettings by viewModel.themeSettings.collectAsStateWithLifecycle()
    val directSettings by viewModel.directSettings.collectAsStateWithLifecycle()

    CompanionScaffold(title = "设置", onBack = onBack) {
        if (state.loading) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 32.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator()
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { SectionTitle("同步") }
            item {
                CardSurface {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = syncStatusLabel(state.syncState.status),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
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
                        Button(
                            onClick = viewModel::syncNow,
                            enabled = !state.syncing
                        ) {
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

            item { SectionTitle("主题") }
            item {
                CardSurface {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(
                            text = "风格",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ThemeChoice(
                                label = ThemeStyle.MORANDI.label,
                                selected = themeSettings.style == ThemeStyle.MORANDI,
                                onClick = { viewModel.setThemeStyle(ThemeStyle.MORANDI) },
                                modifier = Modifier.weight(1f)
                            )
                            ThemeChoice(
                                label = ThemeStyle.LIQUID.label,
                                selected = themeSettings.style == ThemeStyle.LIQUID,
                                onClick = { viewModel.setThemeStyle(ThemeStyle.LIQUID) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "模式",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ThemeMode.entries.forEach { mode ->
                                ThemeChoice(
                                    label = mode.label,
                                    selected = themeSettings.mode == mode,
                                    onClick = { viewModel.setThemeMode(mode) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            item { SectionTitle("离线直连（PC 不在时）") }
            item {
                CardSurface {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        SwitchRow(
                            title = "PC 关机时直连 DeepSeek",
                            subtitle = "后端探不通时，聊天自动走手机外网直连",
                            checked = directSettings.enabled,
                            onCheckedChange = viewModel::setDirectEnabled
                        )
                        PageHint(
                            "直连时只有本地计划工具（查/记/完成/改时间，联网后自动同步），其余能力降级；" +
                                "AI 用手机缓存里的：人设、关于你、记忆、最近对话、今明计划。Key 只存在这台手机上。"
                        )
                        OutlinedTextField(
                            value = state.directKeyDraft,
                            onValueChange = viewModel::onDirectKeyChange,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("DeepSeek API Key（sk-…）") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = state.directModelDraft,
                            onValueChange = viewModel::onDirectModelChange,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("模型名") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = viewModel::saveDirect) {
                                Text("保存 Key")
                            }
                            if (state.directSaved) {
                                Text(
                                    text = "已保存",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (directSettings.usable) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "已就绪",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            item { SectionTitle("AI 通知") }
            item {
                CardSurface {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        SwitchRow(
                            title = "夜里自动醒来",
                            subtitle = "23:30–06:30 醒来写夜记、留便条",
                            checked = state.heartbeatOn,
                            onCheckedChange = viewModel::setHeartbeat
                        )
                        val countText = if (state.count > 0) {
                            "今晚已醒 ${state.count}/${state.max} 次" +
                                (state.lastAt?.let { "\n上次：${it.take(16).replace("T", " ")}" } ?: "")
                        } else {
                            "今晚还没醒过"
                        }
                        Text(
                            text = countText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SwitchRow(
                            title = "推送通知",
                            subtitle = "关闭后只落库，打开 App 时补收",
                            checked = state.pushOn,
                            onCheckedChange = viewModel::setPush
                        )
                        val channelText = when {
                            state.provider == "ntfy" && state.topicConfigured ->
                                "通道：ntfy（已配置，订阅对应主题即可收到）"
                            state.provider == "ntfy" ->
                                "通道：ntfy（主题未配置）"
                            else ->
                                "通道：未配置（App 打开时同步便条）"
                        }
                        Text(
                            text = channelText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item { SectionTitle("测试") }
            item {
                CardSurface {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        PageHint("让他在后台试醒一次（跳过时间窗，仍遵守开关与每夜 2 次额度）。")
                        TextButton(onClick = viewModel::testHeartbeat) {
                            Text("触发心跳")
                        }
                        state.testResult?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            state.error?.let { message ->
                item {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

private fun syncStatusLabel(status: SyncStatus): String = when (status) {
    SyncStatus.SYNCING -> "同步中…"
    SyncStatus.SUCCESS -> "已同步"
    SyncStatus.OFFLINE -> "离线，显示本地数据"
    SyncStatus.FAILED -> "同步失败"
}

@Composable
private fun ThemeChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.Check,
            contentDescription = null,
            tint = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
            }
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
