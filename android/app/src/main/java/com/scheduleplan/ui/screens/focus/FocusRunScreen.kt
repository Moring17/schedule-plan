package com.scheduleplan.ui.screens.focus

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scheduleplan.domain.focus.FocusProtectionState
import com.scheduleplan.domain.focus.FocusSessionStatus
import com.scheduleplan.domain.focus.analysis.FocusBehaviorScoreResult
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionStatus
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisResult
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import com.scheduleplan.domain.focus.physiology.PhysiologicalLoadTrend
import com.scheduleplan.domain.focus.isProtected
import com.scheduleplan.ui.components.GlassCard
import com.scheduleplan.ui.focus.FocusProtectionController
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusRunScreen(
    protectionController: FocusProtectionController,
    onExit: () -> Unit,
    onReviewSession: (Long) -> Unit,
    viewModel: FocusRunViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val observedProtectionState by protectionController.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val session = uiState.snapshot?.session
    val pendingSuggestion = uiState.restSuggestion.pending
    val lifecycleOwner = LocalLifecycleOwner.current
    val releaseAndExit = {
        protectionController.release()
        onExit()
    }

    DisposableEffect(session?.isActive) {
        protectionController.setImmersive(session?.isActive == true)
        onDispose { protectionController.setImmersive(false) }
    }

    DisposableEffect(lifecycleOwner, session?.isActive) {
        val observer = LifecycleEventObserver { _, event ->
            if (session?.isActive == true) {
                when (event) {
                    Lifecycle.Event.ON_STOP -> {
                        protectionController.refresh()
                        viewModel.onHostStopped(protectionController.state.value)
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        protectionController.refresh()
                        viewModel.onHostResumed()
                    }
                    else -> Unit
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(observedProtectionState, session?.isActive) {
        if (session?.isActive == true) {
            viewModel.onProtectionObserved(observedProtectionState)
        }
    }

    LaunchedEffect(session?.id, session?.isActive) {
        if (session?.isActive == true) {
            protectionController.refresh()
            viewModel.onHostResumed()
            while (true) {
                delay(PROTECTION_REFRESH_INTERVAL_MILLIS)
                protectionController.refresh()
            }
        }
    }

    LaunchedEffect(session?.status) {
        if (session != null && !session.isActive) {
            protectionController.release()
        }
    }

    LaunchedEffect(observedProtectionState, session?.isActive) {
        val currentProtectionState = observedProtectionState
        if (session?.isActive != true && currentProtectionState is FocusProtectionState.Error) {
            viewModel.notifyProtectionFailure(currentProtectionState.message)
        }
    }

    LaunchedEffect(uiState.message) {
        uiState.message?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.consumeMessage()
        }
    }

    BackHandler {
        if (session?.isActive == true) {
            viewModel.notifyBackBlocked()
        } else {
            releaseAndExit()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("专注") },
                navigationIcon = {
                    if (session?.isActive != true) {
                        IconButton(onClick = onExit) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        when {
            uiState.isLoading -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            uiState.error != null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = uiState.error ?: "专注会话不可用",
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = releaseAndExit) { Text("返回") }
            }
            session != null -> FocusRunContent(
                uiState = uiState,
                onPause = viewModel::pause,
                onResume = viewModel::resume,
                onRetryPhysiology = viewModel::retryPhysiology,
                onStopPhysiology = viewModel::stopPhysiology,
                onFinishSuggestedBreak = viewModel::finishSuggestedBreak,
                onRequestComplete = viewModel::requestComplete,
                onRequestEnd = viewModel::requestEnd,
                onExit = releaseAndExit,
                onReview = {
                    protectionController.release()
                    onReviewSession(session.id)
                },
                modifier = Modifier.padding(padding)
            )
        }
    }

    when (uiState.confirmation) {
        FocusRunConfirmation.COMPLETE -> AlertDialog(
            onDismissRequest = viewModel::cancelConfirmation,
            title = { Text("完成本次专注？") },
            text = { Text("本次专注和关联计划将一并标记完成。") },
            confirmButton = {
                TextButton(onClick = viewModel::confirmComplete) { Text("确认完成") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelConfirmation) { Text("继续专注") }
            }
        )
        FocusRunConfirmation.END -> AlertDialog(
            onDismissRequest = viewModel::cancelConfirmation,
            title = { Text("提前结束本次专注？") },
            text = { Text("会话将记为提前结束，计划保持未完成。") },
            confirmButton = {
                TextButton(onClick = viewModel::confirmEnd) { Text("确认结束") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelConfirmation) { Text("返回") }
            }
        )
        null -> Unit
    }

    if (
        session?.isActive == true &&
        observedProtectionState.isProtected &&
        uiState.confirmation == null &&
        uiState.restSuggestion.activeBreak == null &&
        pendingSuggestion != null
    ) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("建议休息 ${pendingSuggestion.durationMinutes} 分钟") },
            text = {
                Text("本次会话的生理负荷呈持续升高趋势。可以短暂休息，也可以忽略；这不是医学判断。")
            },
            confirmButton = {
                TextButton(
                    enabled = !uiState.isSuggestionActionRunning,
                    onClick = {
                        viewModel.acceptRestSuggestion(pendingSuggestion.windowEndedAtMillis)
                    }
                ) { Text("休息 ${pendingSuggestion.durationMinutes} 分钟") }
            },
            dismissButton = {
                TextButton(
                    enabled = !uiState.isSuggestionActionRunning,
                    onClick = {
                        viewModel.ignoreRestSuggestion(pendingSuggestion.windowEndedAtMillis)
                    }
                ) { Text("忽略") }
            }
        )
    }

    if (session?.isActive == true && !observedProtectionState.isProtected) {
        val canRequest = observedProtectionState is FocusProtectionState.Off ||
            observedProtectionState is FocusProtectionState.Error
        AlertDialog(
            onDismissRequest = {},
            title = { Text("需要屏幕固定") },
            text = {
                Text(
                    when (val state = observedProtectionState) {
                        FocusProtectionState.Requesting -> "请在系统界面确认屏幕固定。"
                        FocusProtectionState.DeviceLocked ->
                            "设备当前已锁定。解锁后请重新进入屏幕固定。"
                        is FocusProtectionState.Error -> state.message
                        else -> "屏幕固定已解除，这段时间不会计入有效专注。重新固定后继续计时。"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = protectionController::requestEnter,
                    enabled = canRequest
                ) {
                    Text(if (canRequest) "重新固定" else "等待系统确认")
                }
            }
        )
    }
}

@Composable
private fun FocusRunContent(
    uiState: FocusRunUiState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetryPhysiology: () -> Unit,
    onStopPhysiology: () -> Unit,
    onFinishSuggestedBreak: () -> Unit,
    onRequestComplete: () -> Unit,
    onRequestEnd: () -> Unit,
    onExit: () -> Unit,
    onReview: () -> Unit,
    modifier: Modifier = Modifier
) {
    val session = requireNotNull(uiState.snapshot?.session)
    val contentModifier = if (session.isActive) {
        modifier.fillMaxSize()
    } else {
        modifier.fillMaxSize().verticalScroll(rememberScrollState())
    }
    Column(
        modifier = contentModifier.padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = session.planTitleSnapshot,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = session.mainTagNameSnapshot,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(28.dp))
        Text(
            text = formatFocusTime(uiState.elapsedMillis),
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Light
        )
        Text(
            text = "有效专注时间",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(20.dp))
        LinearProgressIndicator(
            progress = { uiState.targetProgress },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = statusLabel(session.status),
                style = MaterialTheme.typography.labelLarge,
                color = statusColor(session.status)
            )
            Text(
                text = "目标 ${formatTargetMinutes(uiState.targetMillis)} 分钟",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (uiState.hasReachedTarget) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "目标已达成 · 超出 ${formatFocusTime(uiState.overtimeMillis)}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(Modifier.height(24.dp))
        if (session.isActive) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("行为专注计时", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "行为计时根据已保存的会话与事件恢复，不受心率设备连接状态影响。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HeartRateRunStatus(
                snapshot = uiState.physiology,
                active = true,
                onRetry = onRetryPhysiology,
                onStop = onStopPhysiology
            )

            uiState.restSuggestion.activeBreak?.let { activeBreak ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("建议休息中", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "剩余 ${formatFocusTime(uiState.restBreakRemainingMillis ?: 0L)}",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "本次休息 ${activeBreak.suggestion.durationMinutes} 分钟，不计入有效专注时间。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = onFinishSuggestedBreak,
                        enabled = !uiState.isSuggestionActionRunning
                    ) { Text("提前继续") }
                }
            }
        } else {
            FocusResultSummary(
                analysis = uiState.analysis,
                isLoading = uiState.isAnalysisLoading
            )
        }

        if (session.isActive) {
            Spacer(Modifier.weight(1f))
        } else {
            Spacer(Modifier.height(24.dp))
        }
        if (uiState.restSuggestion.activeBreak == null) when (session.status) {
            FocusSessionStatus.FOCUSING -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onPause,
                    enabled = !uiState.isCommandRunning,
                    modifier = Modifier.weight(1f)
                ) { Text("中断") }
                Button(
                    onClick = onRequestComplete,
                    enabled = !uiState.isCommandRunning,
                    modifier = Modifier.weight(1f)
                ) { Text("完成") }
            }
            FocusSessionStatus.PAUSED -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onRequestEnd,
                    enabled = !uiState.isCommandRunning,
                    modifier = Modifier.weight(1f)
                ) { Text("结束") }
                Button(
                    onClick = onResume,
                    enabled = !uiState.isCommandRunning,
                    modifier = Modifier.weight(1f)
                ) { Text("继续") }
            }
            FocusSessionStatus.COMPLETED,
            FocusSessionStatus.ENDED -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onReview, modifier = Modifier.fillMaxWidth()) { Text("复盘本次专注") }
                OutlinedButton(onClick = onExit, modifier = Modifier.fillMaxWidth()) { Text("返回") }
            }
        }
    }
}

@Composable
private fun FocusResultSummary(
    analysis: FocusSessionAnalysisResult?,
    isLoading: Boolean
) {
    when {
        isLoading -> CircularProgressIndicator()
        analysis == null -> Text(
            "结果暂不可用",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        else -> {
            val score = analysis.behaviorScore
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("本次专注结果", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (analysis.session.targetAchieved) "目标已达成" else "目标未达成",
                    color = if (analysis.session.targetAchieved) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Text("有效专注 ${formatFocusTime(score.effectiveDurationMillis)}")
                Text("最长连续 ${formatFocusTime(score.longestContinuousDurationMillis)}")
                Text(startDeviationText(analysis.session.startDeviationMillis))
                when (score) {
                    is FocusBehaviorScoreResult.Scored -> {
                        Text(
                            "行为总分 ${score.totalScore.roundToInt()} / 100",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text("有效率（40%） ${score.effectiveRateScore.roundToInt()} / 100")
                        Text("连续性（30%） ${score.continuityScore.roundToInt()} / 100")
                        Text("抗分心（30%） ${score.distractionControlScore.roundToInt()} / 100")
                    }
                    is FocusBehaviorScoreResult.InsufficientDuration -> Text(
                        "可评估时长不足 5 分钟，本次只展示事实，不生成总分。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("生理摘要", style = MaterialTheme.typography.titleMedium)
                val physiology = analysis.physiology
                when {
                    physiology.latestQuality == null -> Text("本次没有可用的生理窗口")
                    physiology.latestQuality == HrvWindowQuality.INSUFFICIENT ->
                        Text("最近窗口数据质量不足，不生成负荷分数")
                    else -> {
                        physiology.latestMeanHeartRateBpm?.let {
                            Text("最近平均心率 ${it.roundToInt()} BPM")
                        }
                        physiology.latestRmssdMillis?.let {
                            Text("最近 RMSSD ${it.roundToInt()} ms")
                        }
                        physiology.latestLoadScore?.let {
                            Text("最近生理负荷 ${it.roundToInt()} / 100")
                        }
                        Text(
                            physiology.latestTrend?.let(::resultTrendText)
                                ?: "暂无可用趋势"
                        )
                    }
                }
                val accepted = analysis.suggestions.count {
                    it.status == FocusRestSuggestionStatus.ACCEPTED
                }
                val ignored = analysis.suggestions.count {
                    it.status == FocusRestSuggestionStatus.IGNORED
                }
                Text("休息建议 ${analysis.suggestions.size} 次 · 接受 $accepted · 忽略 $ignored")
                Text(
                    "生理结果用于观察本次会话状态，不是医学结论。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun startDeviationText(deviationMillis: Long?): String = when {
    deviationMillis == null -> "本次没有计划开始时间"
    deviationMillis > 0L -> "较计划晚开始 ${formatFocusTime(deviationMillis)}"
    deviationMillis < 0L -> "较计划早开始 ${formatFocusTime(-deviationMillis)}"
    else -> "按计划时间开始"
}

private fun resultTrendText(trend: PhysiologicalLoadTrend): String = when (trend) {
    PhysiologicalLoadTrend.WARMING_UP -> "基线尚未建立完成"
    PhysiologicalLoadTrend.BASELINE_RANGE -> "最近趋势接近本次基线"
    PhysiologicalLoadTrend.ELEVATED_SINGLE_WINDOW -> "最近趋势短时升高"
    PhysiologicalLoadTrend.SUSTAINED_ELEVATION -> "最近趋势持续升高"
    PhysiologicalLoadTrend.INDETERMINATE -> "最近窗口不参与趋势判断"
}

@Composable
private fun statusColor(status: FocusSessionStatus) = when (status) {
    FocusSessionStatus.FOCUSING -> MaterialTheme.colorScheme.primary
    FocusSessionStatus.PAUSED -> MaterialTheme.colorScheme.tertiary
    FocusSessionStatus.COMPLETED -> MaterialTheme.colorScheme.primary
    FocusSessionStatus.ENDED -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun statusLabel(status: FocusSessionStatus): String = when (status) {
    FocusSessionStatus.FOCUSING -> "专注中"
    FocusSessionStatus.PAUSED -> "已中断"
    FocusSessionStatus.COMPLETED -> "已完成"
    FocusSessionStatus.ENDED -> "已提前结束"
}

private fun formatTargetMinutes(targetMillis: Long): Long = targetMillis / 60_000L

private fun formatFocusTime(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0L) / 1_000L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private const val PROTECTION_REFRESH_INTERVAL_MILLIS = 1_000L
