package com.scheduleplan.ui.screens.focus

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.ble.HeartRateAvailability
import com.scheduleplan.data.ble.HeartRateDevicePreferences
import com.scheduleplan.data.ble.HeartRateDeviceScanner
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HeartRateSetupViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val preferences: HeartRateDevicePreferences,
    private val scanner: HeartRateDeviceScanner,
    private val availability: HeartRateAvailability,
    private val controller: FocusPhysiologyController,
    private val sessions: FocusSessionDao
) : ViewModel() {
    val selectedName = preferences.selectedName.catch { emit(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val enabled = saved.getStateFlow("heart_rate_enabled", false)
    val scanState = scanner.state
    val message = MutableStateFlow<String?>(null)
    fun permissions() = availability.permissions()
    fun enable(value: Boolean) { saved["heart_rate_enabled"] = value; if (!value) scanner.stop() }
    fun scan() { scanner.start(viewModelScope) }
    fun leave() { scanner.leave() }
    fun stopScan() { scanner.stop() }
    fun permissionsDenied() { message.value = "蓝牙权限未授予，可跳过采集继续专注" }

    fun select(token: String) = viewModelScope.launch {
        val device = scanner.resolve(token) ?: return@launch
        try {
            if (sessions.getActiveSession() != null) { message.value = "请结束当前专注后再选择设备"; return@launch }
            scanner.leave()
            preferences.select(device.first, device.second)
            enable(true)
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { message.value = "设备选择未能保存，可跳过采集" }
    }

    fun clear() = viewModelScope.launch {
        try {
            if (sessions.getActiveSession() != null) return@launch
            scanner.leave(); preferences.select(null); enable(false)
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { message.value = "设备选择未能清除" }
    }

    /** Called by the visible configuration page after behavior session creation succeeds. */
    suspend fun startIfSelected(sessionId: Long) {
        scanner.leave()
        if (!enabled.value || saved.get<Long>("capture_started_for") == sessionId) return
        try {
            if (preferences.address() == null) return
            preferences.setCaptureSession(sessionId)
            saved["capture_started_for"] = sessionId
            controller.ensureRunning(sessionId)
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { message.value = "采集启动失败，行为专注继续；可在运行页重试" }
    }

    override fun onCleared() { scanner.leave() }
}
