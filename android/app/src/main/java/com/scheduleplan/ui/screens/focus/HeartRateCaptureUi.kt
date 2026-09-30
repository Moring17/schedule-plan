package com.scheduleplan.ui.screens.focus

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scheduleplan.data.ble.physiologyLabel
import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import com.scheduleplan.ui.components.GlassCard
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import java.util.Locale

@Composable
fun HeartRateSetupCard(viewModel: HeartRateSetupViewModel, editable: Boolean) {
    val selected by viewModel.selectedName.collectAsState()
    val enabled by viewModel.enabled.collectAsState()
    val scan by viewModel.scanState.collectAsState()
    val message by viewModel.message.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) viewModel.scan() else viewModel.permissionsDenied()
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) viewModel.leave() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); viewModel.leave() }
    }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text("心率设备（可选）", style = MaterialTheme.typography.titleMedium)
        Text(selected ?: "尚未选择设备；不影响行为专注")
        Row {
            Checkbox(checked = enabled, onCheckedChange = viewModel::enable, enabled = editable && selected != null)
            Text("本次采集心率 / 原生 RR")
        }
        Row {
            OutlinedButton(onClick = { permissions.launch(viewModel.permissions()) }, enabled = editable && !scan.scanning) {
                Text(if (scan.scanning) "扫描中（10 秒）" else "扫描心率设备")
            }
            if (scan.scanning) TextButton(onClick = viewModel::stopScan) { Text("取消") }
        }
        if (editable) scan.candidates.forEach { device ->
            TextButton(onClick = { viewModel.select(device.token) }) { Text("选择 ${device.name}") }
        }
        if (selected != null && editable) TextButton(onClick = { viewModel.clear() }) { Text("忘记设备") }
        if (editable) TextButton(onClick = { viewModel.enable(false) }) { Text("本次跳过采集") }
        (message ?: scan.message)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text("仅扫描广播心率服务的设备；请唤醒心率带。拒绝权限或跳过均可继续专注。",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun HeartRateRunStatus(
    snapshot: FocusPhysiologySnapshot?,
    active: Boolean,
    onRetry: () -> Unit,
    onStop: () -> Unit
) {
    val current = snapshot ?: return
    val load = physiologyLoadPresentation(current)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text("生理状态", style = MaterialTheme.typography.titleMedium)
        Text(physiologyLabel(current), style = MaterialTheme.typography.bodySmall)
        Text(
            text = load.score?.let { "当前生理负荷：$it / 100" }
                ?: "当前生理负荷：暂不可用",
            style = MaterialTheme.typography.titleSmall
        )
        Text(load.status, style = MaterialTheme.typography.bodySmall)
        Text(
            load.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        when {
            current.state == FocusPhysiologyState.WARMING_UP_RR -> Text(
                "RR 数据预热中，首个 HRV 窗口约需 60 秒",
                style = MaterialTheme.typography.bodySmall
            )
            current.latestWindow?.quality == HrvWindowQuality.SUFFICIENT &&
                current.latestWindow.rmssdMillis != null -> Text(
                "HRV · RMSSD ${String.format(Locale.US, "%.0f", current.latestWindow.rmssdMillis)} ms · 数据质量良好",
                style = MaterialTheme.typography.bodySmall
            )
            current.latestWindow != null -> Text(
                "HRV 暂不可用 · 当前窗口数据质量不足",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (active && current.state != FocusPhysiologyState.NOT_CONFIGURED) Row {
            TextButton(onClick = onRetry) { Text("恢复采集") }
            TextButton(onClick = onStop) { Text("停止采集") }
        }
    }
}
