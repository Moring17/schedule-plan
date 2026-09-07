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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.prefs.AiProvider
import com.scheduleplan.data.prefs.AiRouteMode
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
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("调用方式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (BuildConfig.BACKEND_ENABLED) {
                                RouteChip("自动", direct.routeMode == AiRouteMode.AUTO) {
                                    viewModel.setRouteMode(AiRouteMode.AUTO)
                                }
                                RouteChip("后端在线", direct.routeMode == AiRouteMode.BACKEND) {
                                    viewModel.setRouteMode(AiRouteMode.BACKEND)
                                }
                            }
                            RouteChip("手机直连", direct.routeMode == AiRouteMode.DIRECT) {
                                viewModel.setRouteMode(AiRouteMode.DIRECT)
                            }
                        }
                        Text(
                            text = when (direct.routeMode) {
                                AiRouteMode.AUTO -> "优先后端；不可达时使用已配置的手机直连模型"
                                AiRouteMode.BACKEND -> "所有对话只通过后端模型"
                                AiRouteMode.DIRECT -> "绕过后端，手机直接调用 ${direct.provider.label}"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        PageHint(
                            if (BuildConfig.BACKEND_ENABLED) {
                                "手机直连仍需要互联网；这里的“直连”表示后端离线时不依赖服务器。"
                            } else {
                                "体验版不连接计划后端。AI 对话需要测试者自行填写 API Key，并通过 HTTPS 直连模型。"
                            }
                        )
                        state.error?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            if (BuildConfig.BACKEND_ENABLED) {
                item { SectionTitle("后端在线模型") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = when {
                                    state.backendChecking -> "正在检查"
                                    state.backendAvailable -> "后端可用"
                                    else -> "后端不可用"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = if (state.backendAvailable) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.width(8.dp))
                            if (state.backendChecking || state.switchingBackendProvider != null) {
                                CircularProgressIndicator(modifier = Modifier.width(18.dp), strokeWidth = 2.dp)
                            }
                        }
                        Text(
                            text = state.backendUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (state.backendProviders.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                state.backendProviders.forEach { option ->
                                    FilterChip(
                                        selected = state.backendProvider == option.provider,
                                        onClick = { viewModel.selectBackendProvider(option.provider) },
                                        enabled = state.backendAvailable && option.configured &&
                                            state.switchingBackendProvider == null,
                                        label = {
                                            Text(
                                                "${providerLabel(option.provider)} · ${option.model}" +
                                                    if (option.configured) "" else "（未配置）"
                                            )
                                        }
                                    )
                                }
                            }
                        } else if (state.backendProvider.isNotBlank() || state.backendModel.isNotBlank()) {
                            Text(
                                "${providerLabel(state.backendProvider)} · ${state.backendModel.ifBlank { "未返回模型名" }}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        TextButton(onClick = viewModel::checkBackend, enabled = !state.backendChecking) {
                            Text("重新检查")
                        }
                        PageHint("后端 Key 在服务器 backend/.env 中填写；模型页只能切换已配置的供应商，不会读取或返回服务器 Key。")
                    }
                }
            }

            }

            item { SectionTitle("手机直连模型") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AiProvider.entries.forEach { provider ->
                                FilterChip(
                                    selected = direct.provider == provider,
                                    onClick = { viewModel.selectDirectProvider(provider) },
                                    label = { Text(provider.label) }
                                )
                            }
                        }
                        Text(
                            if (direct.apiKey.isBlank()) "${direct.provider.label} API Key 未配置"
                            else "${direct.provider.label} API Key 已安全保存",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = state.keyDraft,
                            onValueChange = viewModel::onKeyChange,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("${direct.provider.label} API Key") },
                            placeholder = {
                                Text(if (direct.apiKey.isBlank()) "输入 API Key" else "留空保持现有 Key")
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
                        OutlinedTextField(
                            value = state.baseUrlDraft,
                            onValueChange = viewModel::onBaseUrlChange,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("API Base URL") },
                            singleLine = true
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = viewModel::saveDirect) { Text("保存") }
                            if (direct.apiKey.isNotBlank()) {
                                TextButton(onClick = viewModel::clearKey) { Text("清除当前 Key") }
                            }
                            if (state.saved) {
                                Text("已保存", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        PageHint("三家配置分别保存。Key 使用 Android Keystore + AES-GCM 加密；直连只允许 HTTPS。")
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

private fun providerLabel(provider: String): String = when (provider.lowercase()) {
    "deepseek" -> "DeepSeek"
    "glm" -> "GLM"
    "gpt" -> "GPT"
    else -> provider.ifBlank { "未知供应商" }
}
