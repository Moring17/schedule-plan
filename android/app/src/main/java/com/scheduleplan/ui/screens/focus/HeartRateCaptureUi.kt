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
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scheduleplan.data.ble.HeartRateDevicePreferences
import com.scheduleplan.data.ble.physiologyLabel
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyController
import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import com.scheduleplan.ui.components.GlassCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import javax.inject.Inject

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

@HiltViewModel
class HeartRateRunViewModel @Inject constructor(
    saved: SavedStateHandle,
    preferences: HeartRateDevicePreferences,
    private val controller: FocusPhysiologyController
) : ViewModel() {
    private val sessionId = saved.get<Long>("sessionId") ?: 0L
    val state = controller.observe(sessionId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000),
        FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.NOT_CONFIGURED))
    val optedIn = preferences.captureSession.map { it == sessionId }
        .catch { emit(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val message = MutableStateFlow<String?>(null)
    fun retry() = viewModelScope.launch { controller.ensureRunning(sessionId) }
    fun stop() = viewModelScope.launch {
        try { controller.stop(sessionId) }
        catch (error: CancellationException) { throw error }
        catch (_: Exception) { message.value = "无法保存停止状态，请重试；行为计时不受影响" }
    }
}

@Composable
fun HeartRateRunStatus(active: Boolean, viewModel: HeartRateRunViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val optedIn by viewModel.optedIn.collectAsState()
    val message by viewModel.message.collectAsState()
    Column {
        Text(physiologyLabel(state), style = MaterialTheme.typography.bodySmall)
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (active && optedIn) Row {
            TextButton(onClick = { viewModel.retry() }) { Text("恢复采集") }
            TextButton(onClick = { viewModel.stop() }) { Text("停止采集") }
        }
    }
}
