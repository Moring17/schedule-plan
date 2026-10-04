package com.scheduleplan.ui.screens.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.scheduleplan.domain.focus.FocusDurationOption
import com.scheduleplan.domain.focus.FocusProtectionState
import com.scheduleplan.domain.focus.isProtected
import com.scheduleplan.ui.components.GlassCard
import com.scheduleplan.ui.focus.FocusProtectionController
import com.scheduleplan.ui.focus.requestEnterAndAwaitResult

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FocusConfigScreen(
    protectionController: FocusProtectionController,
    onBack: () -> Unit,
    onCreatePlan: () -> Unit,
    onSessionStarted: (Long) -> Unit,
    onResumeSession: (Long) -> Unit,
    viewModel: FocusConfigViewModel = hiltViewModel(),
    heartRateSetup: HeartRateSetupViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.preparedRequest) {
        uiState.preparedRequest ?: return@LaunchedEffect
        val currentProtectionState = protectionController.requestEnterAndAwaitResult()
        when {
            currentProtectionState.isProtected -> viewModel.onProtectionReady()
            currentProtectionState is FocusProtectionState.DeviceLocked ->
                viewModel.onProtectionFailed("请先解锁设备，再开始专注")
            currentProtectionState is FocusProtectionState.Error ->
                viewModel.onProtectionFailed(currentProtectionState.message)
        }
    }

    LaunchedEffect(uiState.message) {
        uiState.message?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.consumeMessage()
        }
    }

    LaunchedEffect(uiState.startedSessionId) {
        uiState.startedSessionId?.let { sessionId ->
            heartRateSetup.startIfSelected(sessionId)
            onSessionStarted(sessionId)
            viewModel.consumeStartedSession()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("专注配置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (uiState.isLoading) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "选择计划、目标时长和本次专注的主标签。开始后计时将从 00:00 正向累计。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            uiState.advice?.let { advice ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("关联长期建议 #${advice.id}：${advice.candidate.title()}")
                    Text("这里只预填选择，不自动开始。实际开始才保存关联；结束且同步 COMPLETE 后才请求应用回执。采纳和应用都不证明效果。",
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = viewModel::removeAdvice, enabled = !uiState.isStarting) { Text("移除建议关联") }
                }
            }

            if (uiState.activeSession != null) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("已有进行中的专注", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = uiState.activeSession!!.session.planTitleSnapshot,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "结束当前专注后才能配置下一次。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            onResumeSession(uiState.activeSession!!.session.id)
                        }
                    ) {
                        Text("恢复当前专注")
                    }
                }
            }

            ConfigSection(title = "计划") {
                if (uiState.plans.isEmpty()) {
                    Text(
                        text = "没有可用于专注的计划。已完成和已取消计划不会出现在这里。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onCreatePlan) { Text("创建计划") }
                } else {
                    var planMenuExpanded by remember { mutableStateOf(false) }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { planMenuExpanded = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(uiState.selectedPlan?.title ?: "选择一个计划")
                        }
                        DropdownMenu(
                            expanded = planMenuExpanded,
                            onDismissRequest = { planMenuExpanded = false }
                        ) {
                            uiState.plans.forEach { plan ->
                                DropdownMenuItem(
                                    text = { Text(plan.title) },
                                    onClick = {
                                        viewModel.selectPlan(plan.id)
                                        planMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            }

            ConfigSection(title = "专注时长") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        FocusDurationOption.MINUTES_25,
                        FocusDurationOption.MINUTES_45,
                        FocusDurationOption.MINUTES_60
                    ).forEach { option ->
                        FilterChip(
                            selected = uiState.durationOption == option,
                            onClick = { viewModel.selectPresetDuration(option) },
                            label = { Text("${option.presetMinutes} 分钟") }
                        )
                    }
                    FilterChip(
                        selected = uiState.durationOption == FocusDurationOption.CUSTOM,
                        onClick = viewModel::selectCustomDuration,
                        label = { Text("自定义") }
                    )
                }
                if (uiState.durationOption == FocusDurationOption.CUSTOM) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = uiState.customMinutes,
                        onValueChange = viewModel::updateCustomDuration,
                        label = { Text("1–480 分钟") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            ConfigSection(title = "主标签") {
                if (uiState.tags.isEmpty()) {
                    Text(
                        text = "还没有标签，请先创建一个。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        uiState.tags.forEach { tag ->
                            FilterChip(
                                selected = uiState.selectedMainTagId == tag.id,
                                onClick = { viewModel.selectMainTag(tag.id) },
                                label = {
                                    Text(
                                        if (uiState.suggestedTagId == tag.id) {
                                            "${tag.name} · 推荐"
                                        } else {
                                            tag.name
                                        }
                                    )
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = viewModel::openTagEditor) { Text("新建标签") }
                Text(
                    text = "“推荐”仅依据计划已有标签或标题/描述文字匹配，不会调用 AI。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HeartRateSetupCard(heartRateSetup, editable = uiState.activeSession == null && !uiState.isStarting)

            Button(
                onClick = { heartRateSetup.leave(); viewModel.startFocus() },
                enabled = uiState.activeSession == null && !uiState.isStarting,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (uiState.isStarting) "正在启动…" else "开始专注")
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "开始前会请求系统屏幕固定。设备仍可正常息屏和锁定；主动解除固定会记为异常退出时间。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (uiState.showTagEditor) {
        AlertDialog(
            onDismissRequest = viewModel::dismissTagEditor,
            title = { Text("新建主标签") },
            text = {
                OutlinedTextField(
                    value = uiState.newTagDraft,
                    onValueChange = viewModel::updateNewTagDraft,
                    label = { Text("标签名称") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::requestCreateTag) { Text("下一步") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissTagEditor) { Text("取消") }
            }
        )
    }

    uiState.pendingNewTagName?.let { name ->
        AlertDialog(
            onDismissRequest = viewModel::cancelCreateTag,
            title = { Text("确认创建标签？") },
            text = { Text("将创建并选中标签「$name」。只有确认后才会写入标签。") },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmCreateTag,
                    enabled = !uiState.isCreatingTag
                ) {
                    Text(if (uiState.isCreatingTag) "创建中…" else "确认创建")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::cancelCreateTag,
                    enabled = !uiState.isCreatingTag
                ) { Text("返回修改") }
            }
        )
    }
}

@Composable
private fun ConfigSection(
    title: String,
    content: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        content()
    }
}
