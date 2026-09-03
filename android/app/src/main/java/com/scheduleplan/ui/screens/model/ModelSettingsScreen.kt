package com.scheduleplan.ui.screens.model

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.ui.screens.partner.CardSurface
import com.scheduleplan.ui.screens.partner.PageHint
import com.scheduleplan.ui.screens.partner.SectionTitle
import com.scheduleplan.ui.shell.FullscreenScaffold

@Composable
fun ModelSettingsScreen(
    onBack: () -> Unit,
    viewModel: ModelSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val direct by viewModel.directSettings.collectAsStateWithLifecycle()
    FullscreenScaffold(title = "模型", onBack = onBack) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("当前路由", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = when {
                                state.backendAvailable -> "电脑后端优先"
                                direct.usable -> "电脑后端不可用时，手机可直连 DeepSeek"
                                else -> "当前没有可用模型连接"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        PageHint("聊天始终先尝试电脑后端；仅当后端不可达且手机直连已启用时才自动降级。")
                    }
                }
            }
            item { SectionTitle("电脑后端") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = when {
                                    state.backendChecking -> "正在检查"
                                    state.backendAvailable -> "后端可用"
                                    else -> "后端不可用"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = if (state.backendAvailable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.width(8.dp))
                            if (state.backendChecking) CircularProgressIndicator(modifier = Modifier.width(18.dp), strokeWidth = 2.dp)
                        }
                        Text(
                            text = state.backendUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (state.backendProvider.isNotBlank() || state.backendModel.isNotBlank()) {
                            Text(
                                text = "${state.backendProvider.ifBlank { "未知供应商" }} · ${state.backendModel.ifBlank { "未返回模型名" }}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        TextButton(onClick = viewModel::checkBackend, enabled = !state.backendChecking) {
                            Text("重新检查")
                        }
                    }
                }
            }
            item { SectionTitle("手机直连") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("DeepSeek", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (direct.apiKey.isBlank()) "API Key 未配置" else "API Key 已安全保存",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = direct.enabled, onCheckedChange = viewModel::setDirectEnabled)
                        }
                        OutlinedTextField(
                            value = state.keyDraft,
                            onValueChange = viewModel::onKeyChange,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = {
                                Text(if (direct.apiKey.isBlank()) "输入 DeepSeek API Key" else "留空保持现有 Key")
                            },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = state.modelDraft,
                            onValueChange = viewModel::onModelChange,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("模型名称") },
                            singleLine = true
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = viewModel::saveDirect) { Text("保存") }
                            if (direct.apiKey.isNotBlank()) {
                                TextButton(onClick = viewModel::clearKey) { Text("清除 Key") }
                            }
                            if (state.saved) {
                                Text("已保存", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        PageHint("Key 使用 Android Keystore + AES-GCM 加密；直连地址固定为 DeepSeek HTTPS。直连仅支持本地计划工具与本地缓存上下文。")
                    }
                }
            }
        }
    }
}
