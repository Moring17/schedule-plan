package com.scheduleplan.ui.screens.focus

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusProtectionEventPolicy
import com.scheduleplan.domain.focus.FocusProtectionSignal
import com.scheduleplan.domain.focus.FocusProtectionState
import com.scheduleplan.domain.focus.FocusSessionController
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionActionResult
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionController
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionState
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisProvider
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisResult
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyController
import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    val physiology: FocusPhysiologySnapshot? = null,
    val restSuggestion: FocusRestSuggestionState = FocusRestSuggestionState(),
    val restBreakRemainingMillis: Long? = null,
    val analysis: FocusSessionAnalysisResult? = null,
    val isAnalysisLoading: Boolean = false,
    val protectionState: FocusProtectionState = FocusProtectionState.Off,
    val isCommandRunning: Boolean = false,
    val isSuggestionActionRunning: Boolean = false,
    val confirmation: FocusRunConfirmation? = null,
    val message: String? = null,
    val error: String? = null
)

@HiltViewModel
class FocusRunViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val focusSessionController: FocusSessionController,
    private val physiologyController: FocusPhysiologyController,
    private val restSuggestionController: FocusRestSuggestionController,
    private val analysisProvider: FocusSessionAnalysisProvider,
    private val clock: FocusClock
) : ViewModel() {
    private val sessionId = savedStateHandle.get<Long>(ROUTE_SESSION_ID) ?: 0L
    private val _uiState = MutableStateFlow(FocusRunUiState())
    private val protectionSignalMutex = Mutex()
    private var physiologyStartRequested = false
    private var analysisRequestedForSessionId: Long? = null
    val uiState: StateFlow<FocusRunUiState> = _uiState.asStateFlow()

    init {
        if (sessionId <= 0L) {
            _uiState.update {
                it.copy(isLoading = false, error = "专注会话参数无效")
            }
        } else {
            observeSession()
            reconcileRestSuggestion()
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

    fun retryPhysiology() = viewModelScope.launch {
        try {
            physiologyController.ensureRunning(sessionId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            _uiState.update { it.copy(message = "心率采集恢复失败，行为计时继续") }
        }
    }

    fun stopPhysiology() = viewModelScope.launch {
        try {
            physiologyController.stop(sessionId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            _uiState.update { it.copy(message = "无法保存停止状态，请重试；行为计时不受影响") }
        }
    }

    fun acceptRestSuggestion(windowEndedAtMillis: Long) = executeRestSuggestionAction {
        restSuggestionController.accept(sessionId, windowEndedAtMillis)
    }

    fun ignoreRestSuggestion(windowEndedAtMillis: Long) = executeRestSuggestionAction {
        restSuggestionController.ignore(sessionId, windowEndedAtMillis)
    }

    fun finishSuggestedBreak() = executeRestSuggestionAction {
        restSuggestionController.finishBreak(sessionId)
    }

    fun notifyProtectionFailure(message: String) {
        showProtectionError(message)
    }

    fun onProtectionObserved(state: FocusProtectionState) {
        _uiState.update { it.copy(protectionState = state) }
        dispatchProtectionSignal(FocusProtectionSignal.ProtectionObserved(state))
    }

    fun onHostStopped(state: FocusProtectionState) {
        dispatchProtectionSignal(FocusProtectionSignal.HostStopped(state))
    }

    fun onHostResumed() {
        dispatchProtectionSignal(FocusProtectionSignal.HostResumed)
    }

    private fun observeSession() {
        viewModelScope.launch {
            combine(
                focusSessionController.observeSession(sessionId),
                ticker(),
                physiologyController.observe(sessionId),
                restSuggestionController.observe(sessionId)
            ) { snapshot, nowMillis, physiology, restSuggestion ->
                FocusRunObservation(snapshot, nowMillis, physiology, restSuggestion)
            }.collect { observation ->
                    val snapshot = observation.snapshot
                    val nowMillis = observation.nowMillis
                    val physiology = observation.physiology
                    val restSuggestion = observation.restSuggestion
                    val remainingMillis = restSuggestion.activeBreak?.let {
                        (it.endsAtMillis - nowMillis).coerceAtLeast(0L)
                    }
                    if (snapshot?.session?.isActive == true && !physiologyStartRequested) {
                        physiologyStartRequested = true
                        try {
                            physiologyController.ensureRunning(sessionId)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            _uiState.update {
                                it.copy(message = "心率采集启动失败，行为计时继续")
                            }
                        }
                    }
                    if (snapshot == null) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                snapshot = null,
                                physiology = physiology,
                                restSuggestion = restSuggestion,
                                restBreakRemainingMillis = remainingMillis,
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
                                physiology = physiology,
                                restSuggestion = restSuggestion,
                                restBreakRemainingMillis = remainingMillis,
                                error = null
                            )
                        }
                        if (!snapshot.session.isActive) loadAnalysis(snapshot)
                    }
                }
        }
    }

    private fun loadAnalysis(snapshot: FocusSessionSnapshot) {
        if (analysisRequestedForSessionId == snapshot.session.id) return
        analysisRequestedForSessionId = snapshot.session.id
        _uiState.update { it.copy(isAnalysisLoading = true) }
        viewModelScope.launch {
            try {
                val analysis = analysisProvider.analyze(snapshot)
                _uiState.update {
                    it.copy(analysis = analysis, isAnalysisLoading = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                analysisRequestedForSessionId = null
                _uiState.update {
                    it.copy(
                        isAnalysisLoading = false,
                        message = "专注结果读取失败，请重新进入此页面"
                    )
                }
            }
        }
    }

    private fun reconcileRestSuggestion() = viewModelScope.launch {
        try {
            applyRestSuggestionResult(restSuggestionController.reconcile(sessionId))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            _uiState.update { it.copy(message = "休息建议状态恢复失败，专注计时不受影响") }
        }
    }

    private fun executeRestSuggestionAction(
        action: suspend () -> FocusRestSuggestionActionResult
    ) {
        if (_uiState.value.isSuggestionActionRunning) return
        _uiState.update { it.copy(isSuggestionActionRunning = true, message = null) }
        viewModelScope.launch {
            try {
                applyRestSuggestionResult(action())
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        isSuggestionActionRunning = false,
                        message = "休息建议操作失败，专注计时不受影响"
                    )
                }
            }
        }
    }

    private fun applyRestSuggestionResult(result: FocusRestSuggestionActionResult) {
        when (result) {
            is FocusRestSuggestionActionResult.Updated -> updateRestSuggestion(result.state)
            is FocusRestSuggestionActionResult.NoChange -> updateRestSuggestion(result.state)
            FocusRestSuggestionActionResult.SuggestionNotFound -> _uiState.update {
                it.copy(
                    isSuggestionActionRunning = false,
                    message = "该休息建议已失效"
                )
            }
            is FocusRestSuggestionActionResult.Failed -> _uiState.update {
                it.copy(
                    isSuggestionActionRunning = false,
                    message = result.message ?: "休息建议操作失败"
                )
            }
        }
    }

    private fun updateRestSuggestion(state: FocusRestSuggestionState) {
        val remainingMillis = state.activeBreak?.let {
            (it.endsAtMillis - clock.nowMillis()).coerceAtLeast(0L)
        }
        _uiState.update {
            it.copy(
                restSuggestion = state,
                restBreakRemainingMillis = remainingMillis,
                isSuggestionActionRunning = false
            )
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
                    FocusCommandResult.PlanNotFound -> showCommandError(
                        "关联计划已不存在，无法标记完成；可先中断，再结束本次专注"
                    )
                    FocusCommandResult.PlanNotEligible -> showCommandError(
                        "关联计划已取消，无法标记完成；可先中断，再结束本次专注"
                    )
                    is FocusCommandResult.PersistenceFailure ->
                        showCommandError(result.message ?: "保存专注状态失败")
                    FocusCommandResult.ActiveSessionExists,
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

    private fun dispatchProtectionSignal(signal: FocusProtectionSignal) {
        viewModelScope.launch {
            protectionSignalMutex.withLock {
                val snapshot = _uiState.value.snapshot ?: return@withLock
                FocusProtectionEventPolicy.commandsFor(snapshot, signal).forEach { command ->
                    when (val result = focusSessionController.execute(command)) {
                        is FocusCommandResult.Success -> updateFromProtection(result.snapshot)
                        is FocusCommandResult.NoChange -> updateFromProtection(result.snapshot)
                        FocusCommandResult.NoActiveSession -> Unit
                        is FocusCommandResult.PersistenceFailure ->
                            showProtectionError(result.message ?: "保存屏幕固定状态失败")
                        FocusCommandResult.InvalidTimestamp ->
                            showProtectionError("设备时间异常，屏幕固定事件尚未保存")
                        else -> showProtectionError("屏幕固定状态记录失败")
                    }
                }
            }
        }
    }

    private fun updateFromProtection(snapshot: FocusSessionSnapshot) {
        val progress = snapshot.timeProgress(clock.nowMillis())
        _uiState.update {
            it.copy(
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

    private fun showProtectionError(message: String) {
        _uiState.update { it.copy(message = message) }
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

private data class FocusRunObservation(
    val snapshot: FocusSessionSnapshot?,
    val nowMillis: Long,
    val physiology: FocusPhysiologySnapshot,
    val restSuggestion: FocusRestSuggestionState
)
