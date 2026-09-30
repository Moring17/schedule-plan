package com.scheduleplan.domain.focus.analysis

import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusEventSource
import com.scheduleplan.domain.focus.FocusEventType
import com.scheduleplan.domain.focus.FocusSessionController
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import javax.inject.Inject

data class FocusSuggestedBreak(
    val suggestion: FocusRestSuggestionRecord,
    val startedAtMillis: Long,
    val endsAtMillis: Long
)

data class FocusRestSuggestionState(
    val history: List<FocusRestSuggestionRecord> = emptyList(),
    val pending: FocusRestSuggestionRecord? = null,
    val activeBreak: FocusSuggestedBreak? = null
)

sealed interface FocusRestSuggestionActionResult {
    data class Updated(val state: FocusRestSuggestionState) : FocusRestSuggestionActionResult
    data class NoChange(val state: FocusRestSuggestionState) : FocusRestSuggestionActionResult
    data object SuggestionNotFound : FocusRestSuggestionActionResult
    data class Failed(val message: String?) : FocusRestSuggestionActionResult
}

/** 建议生命周期、建议休息与进程恢复的唯一调用入口。 */
interface FocusRestSuggestionController {
    fun observe(sessionId: Long): Flow<FocusRestSuggestionState>

    suspend fun accept(
        sessionId: Long,
        windowEndedAtMillis: Long
    ): FocusRestSuggestionActionResult

    suspend fun ignore(
        sessionId: Long,
        windowEndedAtMillis: Long
    ): FocusRestSuggestionActionResult

    suspend fun finishBreak(sessionId: Long): FocusRestSuggestionActionResult

    suspend fun reconcile(sessionId: Long): FocusRestSuggestionActionResult
}

interface FocusRestSuggestionStore {
    fun observeHistory(sessionId: Long): Flow<List<FocusRestSuggestionRecord>>

    suspend fun history(sessionId: Long): List<FocusRestSuggestionRecord>

    suspend fun updatePending(
        sessionId: Long,
        windowEndedAtMillis: Long,
        status: FocusRestSuggestionStatus,
        respondedAtMillis: Long
    ): Boolean
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DefaultFocusRestSuggestionController @Inject constructor(
    private val store: FocusRestSuggestionStore,
    private val sessions: FocusSessionController,
    private val clock: FocusClock
) : FocusRestSuggestionController {
    override fun observe(sessionId: Long): Flow<FocusRestSuggestionState> =
        combine(
            store.observeHistory(sessionId),
            sessions.observeSession(sessionId)
        ) { history, snapshot -> stateFrom(history, snapshot) }
            .transformLatest { state ->
                emit(state)
                val activeBreak = state.activeBreak ?: return@transformLatest
                val remainingMillis = activeBreak.endsAtMillis - clock.nowMillis()
                if (remainingMillis > 0) delay(remainingMillis)
                when (val result = finishBreak(sessionId)) {
                    is FocusRestSuggestionActionResult.Updated -> emit(result.state)
                    is FocusRestSuggestionActionResult.NoChange -> emit(result.state)
                    else -> Unit
                }
            }

    override suspend fun accept(
        sessionId: Long,
        windowEndedAtMillis: Long
    ): FocusRestSuggestionActionResult {
        val history = store.history(sessionId)
        val suggestion = history.firstOrNull {
            it.windowEndedAtMillis == windowEndedAtMillis
        } ?: return FocusRestSuggestionActionResult.SuggestionNotFound
        if (suggestion.status != FocusRestSuggestionStatus.PENDING) {
            return FocusRestSuggestionActionResult.NoChange(stateFrom(history, null))
        }
        val reason = RestSuggestionMarker.format(suggestion)
        val command = FocusCommand.BeginExclusion(
            type = FocusEventType.SUGGESTED_BREAK,
            source = FocusEventSource.LOCAL_ALGORITHM,
            reason = reason
        )
        val snapshot = when (val commandResult = sessions.execute(command)) {
            is FocusCommandResult.Success -> commandResult.snapshot
            is FocusCommandResult.NoChange -> commandResult.snapshot
            else -> return FocusRestSuggestionActionResult.Failed(
                "无法开始建议休息：${commandResult.javaClass.simpleName}"
            )
        }
        val matchingBreak = snapshot.events.lastOrNull {
            it.type == FocusEventType.SUGGESTED_BREAK && it.isOpen && it.reason == reason
        } ?: return FocusRestSuggestionActionResult.Failed("建议休息状态未保存")
        val updated = store.updatePending(
            sessionId = sessionId,
            windowEndedAtMillis = windowEndedAtMillis,
            status = FocusRestSuggestionStatus.ACCEPTED,
            respondedAtMillis = matchingBreak.startedAt
        )
        val updatedState = stateFrom(store.history(sessionId), snapshot)
        return if (updated) {
            FocusRestSuggestionActionResult.Updated(updatedState)
        } else {
            FocusRestSuggestionActionResult.NoChange(updatedState)
        }
    }

    override suspend fun ignore(
        sessionId: Long,
        windowEndedAtMillis: Long
    ): FocusRestSuggestionActionResult {
        val updated = store.updatePending(
            sessionId = sessionId,
            windowEndedAtMillis = windowEndedAtMillis,
            status = FocusRestSuggestionStatus.IGNORED,
            respondedAtMillis = clock.nowMillis()
        )
        val state = stateFrom(store.history(sessionId), null)
        return if (updated) {
            FocusRestSuggestionActionResult.Updated(state)
        } else {
            FocusRestSuggestionActionResult.NoChange(state)
        }
    }

    override suspend fun finishBreak(sessionId: Long): FocusRestSuggestionActionResult {
        val history = store.history(sessionId)
        val currentSnapshot = sessions.observeSession(sessionId).first()
        val hasManagedOpenBreak = currentSnapshot?.events?.any {
            it.type == FocusEventType.SUGGESTED_BREAK &&
                it.source == FocusEventSource.LOCAL_ALGORITHM &&
                it.isOpen &&
                it.reason?.let(RestSuggestionMarker::parse) != null
        } == true
        if (!hasManagedOpenBreak) {
            return FocusRestSuggestionActionResult.NoChange(
                stateFrom(history, currentSnapshot)
            )
        }
        val commandResult = sessions.execute(
            FocusCommand.EndExclusion(FocusEventType.SUGGESTED_BREAK)
        )
        val snapshot = when (commandResult) {
            is FocusCommandResult.Success -> commandResult.snapshot
            is FocusCommandResult.NoChange -> commandResult.snapshot
            else -> return FocusRestSuggestionActionResult.Failed(
                "无法结束建议休息：${commandResult.javaClass.simpleName}"
            )
        }
        val remainsOpen = snapshot.events.any {
            it.type == FocusEventType.SUGGESTED_BREAK && it.isOpen
        }
        if (remainsOpen) {
            return FocusRestSuggestionActionResult.Failed("建议休息结束状态未保存")
        }
        val state = stateFrom(history, snapshot)
        return if (commandResult is FocusCommandResult.Success) {
            FocusRestSuggestionActionResult.Updated(state)
        } else {
            FocusRestSuggestionActionResult.NoChange(state)
        }
    }

    override suspend fun reconcile(sessionId: Long): FocusRestSuggestionActionResult {
        val history = store.history(sessionId)
        val snapshot = sessions.observeSession(sessionId).first()
        val openBreak = snapshot?.events?.lastOrNull {
            it.type == FocusEventType.SUGGESTED_BREAK &&
                it.source == FocusEventSource.LOCAL_ALGORITHM &&
                it.isOpen
        }
        val marker = openBreak?.reason?.let(RestSuggestionMarker::parse)
        val suggestion = marker?.let { parsed ->
            history.firstOrNull {
                it.windowEndedAtMillis == parsed.windowEndedAtMillis &&
                    it.durationMinutes == parsed.durationMinutes
            }
        }
        if (openBreak == null || suggestion == null) {
            return FocusRestSuggestionActionResult.NoChange(stateFrom(history, snapshot))
        }
        if (suggestion.status != FocusRestSuggestionStatus.PENDING) {
            return FocusRestSuggestionActionResult.NoChange(stateFrom(history, snapshot))
        }
        val updated = store.updatePending(
            sessionId = sessionId,
            windowEndedAtMillis = suggestion.windowEndedAtMillis,
            status = FocusRestSuggestionStatus.ACCEPTED,
            respondedAtMillis = openBreak.startedAt
        )
        val state = stateFrom(store.history(sessionId), snapshot)
        return if (updated) {
            FocusRestSuggestionActionResult.Updated(state)
        } else {
            FocusRestSuggestionActionResult.NoChange(state)
        }
    }

    private fun stateFrom(
        history: List<FocusRestSuggestionRecord>,
        snapshot: FocusSessionSnapshot?
    ): FocusRestSuggestionState {
        val ordered = history.sortedBy(FocusRestSuggestionRecord::generatedAtMillis)
        val openBreak = snapshot?.events?.lastOrNull {
            it.type == FocusEventType.SUGGESTED_BREAK &&
                it.source == FocusEventSource.LOCAL_ALGORITHM &&
                it.isOpen
        }
        val marker = openBreak?.reason?.let(RestSuggestionMarker::parse)
        val activeSuggestion = marker?.let { parsed ->
            ordered.firstOrNull {
                it.windowEndedAtMillis == parsed.windowEndedAtMillis &&
                    it.durationMinutes == parsed.durationMinutes
            }
        }
        val activeBreak = if (openBreak != null && activeSuggestion != null) {
            FocusSuggestedBreak(
                suggestion = activeSuggestion,
                startedAtMillis = openBreak.startedAt,
                endsAtMillis = openBreak.startedAt + activeSuggestion.durationMinutes * 60_000L
            )
        } else {
            null
        }
        return FocusRestSuggestionState(
            history = ordered,
            pending = ordered.lastOrNull {
                it.status == FocusRestSuggestionStatus.PENDING &&
                    it.windowEndedAtMillis != activeSuggestion?.windowEndedAtMillis
            },
            activeBreak = activeBreak
        )
    }
}

private object RestSuggestionMarker {
    private const val PREFIX = "focus-rest-suggestion"

    data class Parsed(val windowEndedAtMillis: Long, val durationMinutes: Int)

    fun format(suggestion: FocusRestSuggestionRecord): String =
        "$PREFIX:${suggestion.windowEndedAtMillis}:${suggestion.durationMinutes}"

    fun parse(value: String): Parsed? {
        val parts = value.split(':')
        if (parts.size != 3 || parts[0] != PREFIX) return null
        val windowEndedAt = parts[1].toLongOrNull() ?: return null
        val duration = parts[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Parsed(windowEndedAt, duration)
    }
}
