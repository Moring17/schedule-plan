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
import com.scheduleplan.domain.focus.isProtected
import com.scheduleplan.ui.components.GlassCard
import com.scheduleplan.ui.focus.FocusProtectionController
import java.util.Locale
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusRunScreen(
    protectionController: FocusProtectionController,
    onExit: () -> Unit,
    viewModel: FocusRunViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val observedProtectionState by protectionController.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val session = uiState.snapshot?.session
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
                onRequestComplete = viewModel::requestComplete,
                onRequestEnd = viewModel::requestEnd,
                onExit = releaseAndExit,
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
    onRequestComplete: () -> Unit,
    onRequestEnd: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val session = requireNotNull(uiState.snapshot?.session)
    Column(
        modifier = modifier.fillMaxSize().padding(20.dp),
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
            active = session.isActive,
            onRetry = onRetryPhysiology,
            onStop = onStopPhysiology
        )

        Spacer(Modifier.weight(1f))
        when (session.status) {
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
            FocusSessionStatus.ENDED -> Button(
                onClick = onExit,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("返回")
            }
        }
    }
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
