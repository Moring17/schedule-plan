package com.scheduleplan.ui.focus

import android.app.ActivityManager
import android.app.KeyguardManager
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.scheduleplan.domain.focus.FocusProtectionState
import com.scheduleplan.domain.focus.isProtected
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AndroidFocusProtectionController(
    private val activity: ComponentActivity
) : FocusProtectionController {
    private val activityManager = activity.getSystemService(ActivityManager::class.java)
    private val keyguardManager = activity.getSystemService(KeyguardManager::class.java)
    private val _state = MutableStateFlow(readState())

    override val state: StateFlow<FocusProtectionState> = _state.asStateFlow()

    override fun requestEnter() {
        val current = readState()
        if (current.isProtected) {
            _state.value = current
            return
        }
        if (keyguardManager.isDeviceLocked) {
            _state.value = FocusProtectionState.DeviceLocked
            return
        }

        _state.value = FocusProtectionState.Requesting
        try {
            activity.startLockTask()
            refresh()
        } catch (error: SecurityException) {
            _state.value = FocusProtectionState.Error(
                error.message ?: "系统拒绝开启屏幕固定"
            )
        } catch (error: IllegalStateException) {
            _state.value = FocusProtectionState.Error(
                error.message ?: "当前无法开启屏幕固定"
            )
        }
    }

    override fun release() {
        setImmersive(false)
        if (!readState().isProtected) {
            _state.value = FocusProtectionState.Off
            return
        }
        try {
            activity.stopLockTask()
            _state.value = FocusProtectionState.Off
        } catch (error: SecurityException) {
            _state.value = FocusProtectionState.Error(
                error.message ?: "请使用系统手势解除屏幕固定"
            )
        } catch (error: IllegalStateException) {
            _state.value = FocusProtectionState.Error(
                error.message ?: "请使用系统手势解除屏幕固定"
            )
        }
    }

    override fun refresh() {
        val observed = readState()
        if (_state.value is FocusProtectionState.Requesting &&
            observed is FocusProtectionState.Off
        ) return
        _state.value = observed
    }

    override fun onHostResumed() {
        val observed = readState()
        _state.value = if (_state.value is FocusProtectionState.Requesting &&
            observed is FocusProtectionState.Off
        ) {
            FocusProtectionState.Error("未进入屏幕固定，请确认系统设置后重试")
        } else {
            observed
        }
    }

    override fun setImmersive(enabled: Boolean) {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            if (enabled) {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            } else {
                show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    private fun readState(): FocusProtectionState = when (activityManager.lockTaskModeState) {
        ActivityManager.LOCK_TASK_MODE_PINNED -> FocusProtectionState.Pinned
        ActivityManager.LOCK_TASK_MODE_LOCKED -> FocusProtectionState.Locked
        else -> if (keyguardManager.isDeviceLocked) {
            FocusProtectionState.DeviceLocked
        } else {
            FocusProtectionState.Off
        }
    }
}
