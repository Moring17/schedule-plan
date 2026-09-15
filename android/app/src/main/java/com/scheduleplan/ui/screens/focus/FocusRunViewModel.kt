package com.scheduleplan.ui.screens.focus

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusSessionController
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class FocusRunConfirmation {
    COMPLETE,
    END
}

data class FocusRunUiState(
    val isLoading: Boolean = true,
    val snapshot: FocusSessionSnapshot? = null,
    val elapsedMillis: Long = 0L,
    val targetMillis: Long = 0L,
    val targetProgress: Float = 0f,
    val hasReachedTarget: Boolean = false,
    val overtimeMillis: Long = 0L,
    val isCommandRunning: Boolean = false,
    val confirmation: FocusRunConfirmation? = null,
    val message: String? = null,
    val error: String? = null
)

@HiltViewModel
class FocusRunViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val focusSessionController: FocusSessionController,
    private val clock: FocusClock
) : ViewModel() {
    private val sessionId = savedStateHandle.get<Long>(ROUTE_SESSION_ID) ?: 0L
    private val _uiState = MutableStateFlow(FocusRunUiState())
    val uiState: StateFlow<FocusRunUiState> = _uiState.asStateFlow()

    init {
        if (sessionId <= 0L) {
            _uiState.update {
                it.copy(isLoading = false, error = "专注会话参数无效")
            }
        } else {
            observeSession()
        }
    }

    fun pause() = execute(FocusCommand.Pause)

    fun resume() = execute(FocusCommand.Resume)

    fun requestComplete() {
        _uiState.update { it.copy(confirmation = FocusRunConfirmation.COMPLETE) }
    }

    fun requestEnd() {
        _uiState.update { it.copy(confirmation = FocusRunConfirmation.END) }
    }

    fun cancelConfirmation() {
        _uiState.update { it.copy(confirmation = null) }
    }

    fun confirmComplete() {
        _uiState.update { it.copy(confirmation = null) }
        execute(FocusCommand.Complete)
    }

    fun confirmEnd() {
        _uiState.update { it.copy(confirmation = null) }
        execute(FocusCommand.End)
    }

    fun notifyBackBlocked() {
        _uiState.update {
            it.copy(message = "请先中断当前专注；暂停后可选择继续或提前结束")
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun observeSession() {
        viewModelScope.launch {
            combine(
                focusSessionController.observeSession(sessionId),
                ticker()
            ) { snapshot, nowMillis -> snapshot to nowMillis }
                .collect { (snapshot, nowMillis) ->
                    if (snapshot == null) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                snapshot = null,
                                error = "找不到该专注会话"
                            )
                        }
                    } else {
                        val progress = snapshot.timeProgress(nowMillis)
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                snapshot = snapshot,
                                elapsedMillis = progress.elapsedMillis,
                                targetMillis = progress.targetMillis,
                                targetProgress = progress.targetProgress,
                                hasReachedTarget = progress.hasReachedTarget,
                                overtimeMillis = progress.overtimeMillis,
                                error = null
                            )
                        }
                    }
                }
        }
    }

    private fun execute(command: FocusCommand) {
        if (_uiState.value.isCommandRunning) return
        _uiState.update { it.copy(isCommandRunning = true, message = null) }
        viewModelScope.launch {
            try {
                when (val result = focusSessionController.execute(command)) {
                    is FocusCommandResult.Success -> updateFromResult(result.snapshot)
                    is FocusCommandResult.NoChange -> updateFromResult(result.snapshot)
                    FocusCommandResult.NoActiveSession -> showCommandError("当前没有进行中的专注")
                    FocusCommandResult.InvalidTransition -> showCommandError("当前状态不允许此操作")
                    FocusCommandResult.InvalidTimestamp -> showCommandError("设备时间异常，请稍后重试")
                    is FocusCommandResult.PersistenceFailure ->
                        showCommandError(result.message ?: "保存专注状态失败")
                    FocusCommandResult.ActiveSessionExists,
                    FocusCommandResult.PlanNotFound,
                    FocusCommandResult.PlanNotEligible,
                    FocusCommandResult.TagNotFound,
                    FocusCommandResult.InvalidDuration,
                    FocusCommandResult.InvalidEventType ->
                        showCommandError("专注状态操作失败")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showCommandError(e.message ?: "专注状态操作失败")
            }
        }
    }

    private fun updateFromResult(snapshot: FocusSessionSnapshot) {
        val progress = snapshot.timeProgress(clock.nowMillis())
        _uiState.update {
            it.copy(
                snapshot = snapshot,
                elapsedMillis = progress.elapsedMillis,
                targetMillis = progress.targetMillis,
                targetProgress = progress.targetProgress,
                hasReachedTarget = progress.hasReachedTarget,
                overtimeMillis = progress.overtimeMillis,
                isCommandRunning = false,
                message = null,
                error = null
            )
        }
    }

    private fun showCommandError(message: String) {
        _uiState.update {
            it.copy(isCommandRunning = false, message = message)
        }
    }

    private fun ticker() = flow {
        while (true) {
            emit(clock.nowMillis())
            delay(TICK_INTERVAL_MILLIS)
        }
    }

    private companion object {
        const val ROUTE_SESSION_ID = "sessionId"
        const val TICK_INTERVAL_MILLIS = 1_000L
    }
}
