package com.scheduleplan.domain.focus

internal sealed interface FocusEngineResult {
    data class Applied(val snapshot: FocusSessionSnapshot) : FocusEngineResult
    data class NoChange(val snapshot: FocusSessionSnapshot) : FocusEngineResult
    data object InvalidTransition : FocusEngineResult
    data object InvalidEventType : FocusEngineResult
    data object InvalidTimestamp : FocusEngineResult
}

internal object FocusSessionEngine {
    fun start(
        planId: Long,
        planTitle: String,
        mainTagId: Long,
        mainTagName: String,
        plannedStartAt: Long?,
        targetDurationSec: Long,
        nowMillis: Long
    ): FocusSessionSnapshot {
        val session = FocusSession(
            planId = planId,
            planTitleSnapshot = planTitle,
            mainTagId = mainTagId,
            mainTagNameSnapshot = mainTagName,
            plannedStartAt = plannedStartAt,
            targetDurationSec = targetDurationSec,
            startedAt = nowMillis,
            status = FocusSessionStatus.FOCUSING,
            createdAt = nowMillis,
            updatedAt = nowMillis
        )
        return FocusSessionSnapshot(
            session = session,
            events = listOf(
                FocusEvent(
                    type = FocusEventType.SESSION_STARTED,
                    source = FocusEventSource.USER,
                    startedAt = nowMillis,
                    endedAt = nowMillis
                )
            )
        )
    }

    fun transition(
        snapshot: FocusSessionSnapshot,
        command: FocusCommand,
        nowMillis: Long
    ): FocusEngineResult {
        if (command is FocusCommand.Start) return FocusEngineResult.InvalidTransition
        if (!snapshot.session.isActive) return FocusEngineResult.InvalidTransition
        if (!hasValidTimestamp(snapshot, nowMillis)) return FocusEngineResult.InvalidTimestamp

        return when (command) {
            FocusCommand.Pause -> pause(snapshot, nowMillis)
            FocusCommand.Resume -> resume(snapshot, nowMillis)
            FocusCommand.Complete -> complete(snapshot, nowMillis)
            FocusCommand.End -> end(snapshot, nowMillis)
            is FocusCommand.BeginExclusion -> beginExclusion(snapshot, command, nowMillis)
            is FocusCommand.EndExclusion -> endExclusion(snapshot, command, nowMillis)
            is FocusCommand.Start -> FocusEngineResult.InvalidTransition
        }
    }

    private fun pause(snapshot: FocusSessionSnapshot, nowMillis: Long): FocusEngineResult {
        if (snapshot.session.status != FocusSessionStatus.FOCUSING) {
            return FocusEngineResult.InvalidTransition
        }
        return FocusEngineResult.Applied(
            snapshot.copy(
                session = snapshot.session.copy(
                    status = FocusSessionStatus.PAUSED,
                    updatedAt = nowMillis
                ),
                events = snapshot.events + FocusEvent(
                    sessionId = snapshot.session.id,
                    type = FocusEventType.MANUAL_PAUSE,
                    source = FocusEventSource.USER,
                    startedAt = nowMillis
                )
            )
        )
    }

    private fun resume(snapshot: FocusSessionSnapshot, nowMillis: Long): FocusEngineResult {
        if (snapshot.session.status != FocusSessionStatus.PAUSED) {
            return FocusEngineResult.InvalidTransition
        }
        val pause = snapshot.openEvent(FocusEventType.MANUAL_PAUSE)
            ?: return FocusEngineResult.InvalidTransition
        return FocusEngineResult.Applied(
            snapshot.copy(
                session = snapshot.session.copy(
                    status = FocusSessionStatus.FOCUSING,
                    updatedAt = nowMillis
                ),
                events = snapshot.events.closeEvent(pause.id, nowMillis)
            )
        )
    }

    private fun complete(snapshot: FocusSessionSnapshot, nowMillis: Long): FocusEngineResult {
        if (snapshot.session.status != FocusSessionStatus.FOCUSING) {
            return FocusEngineResult.InvalidTransition
        }
        return terminate(
            snapshot = snapshot,
            nowMillis = nowMillis,
            status = FocusSessionStatus.COMPLETED,
            result = FocusSessionResult.COMPLETED,
            eventType = FocusEventType.SESSION_COMPLETED
        )
    }

    private fun end(snapshot: FocusSessionSnapshot, nowMillis: Long): FocusEngineResult {
        if (snapshot.session.status != FocusSessionStatus.PAUSED) {
            return FocusEngineResult.InvalidTransition
        }
        return terminate(
            snapshot = snapshot,
            nowMillis = nowMillis,
            status = FocusSessionStatus.ENDED,
            result = FocusSessionResult.ENDED_EARLY,
            eventType = FocusEventType.SESSION_ENDED
        )
    }

    private fun terminate(
        snapshot: FocusSessionSnapshot,
        nowMillis: Long,
        status: FocusSessionStatus,
        result: FocusSessionResult,
        eventType: FocusEventType
    ): FocusEngineResult = FocusEngineResult.Applied(
        snapshot.copy(
            session = snapshot.session.copy(
                endedAt = nowMillis,
                status = status,
                result = result,
                updatedAt = nowMillis
            ),
            events = snapshot.events.closeAllOpenEvents(nowMillis) + FocusEvent(
                sessionId = snapshot.session.id,
                type = eventType,
                source = FocusEventSource.USER,
                startedAt = nowMillis,
                endedAt = nowMillis
            )
        )
    )

    private fun beginExclusion(
        snapshot: FocusSessionSnapshot,
        command: FocusCommand.BeginExclusion,
        nowMillis: Long
    ): FocusEngineResult {
        if (command.type !in FocusEventType.EXTERNAL_EXCLUSION_TYPES) {
            return FocusEngineResult.InvalidEventType
        }
        if (snapshot.openEvent(command.type) != null) {
            return FocusEngineResult.NoChange(snapshot)
        }
        return FocusEngineResult.Applied(
            snapshot.copy(
                session = snapshot.session.copy(updatedAt = nowMillis),
                events = snapshot.events + FocusEvent(
                    sessionId = snapshot.session.id,
                    type = command.type,
                    source = command.source,
                    startedAt = nowMillis,
                    reason = command.reason?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        )
    }

    private fun endExclusion(
        snapshot: FocusSessionSnapshot,
        command: FocusCommand.EndExclusion,
        nowMillis: Long
    ): FocusEngineResult {
        if (command.type !in FocusEventType.EXTERNAL_EXCLUSION_TYPES) {
            return FocusEngineResult.InvalidEventType
        }
        val event = snapshot.openEvent(command.type)
            ?: return FocusEngineResult.NoChange(snapshot)
        return FocusEngineResult.Applied(
            snapshot.copy(
                session = snapshot.session.copy(updatedAt = nowMillis),
                events = snapshot.events.closeEvent(event.id, nowMillis)
            )
        )
    }

    private fun hasValidTimestamp(snapshot: FocusSessionSnapshot, nowMillis: Long): Boolean {
        val latestTimestamp = buildList {
            add(snapshot.session.startedAt)
            snapshot.session.endedAt?.let(::add)
            snapshot.events.forEach { event ->
                add(event.startedAt)
                event.endedAt?.let(::add)
            }
        }.maxOrNull() ?: snapshot.session.startedAt
        return nowMillis >= latestTimestamp
    }

    private fun FocusSessionSnapshot.openEvent(type: FocusEventType): FocusEvent? =
        events.lastOrNull { it.type == type && it.isOpen }

    private fun List<FocusEvent>.closeEvent(eventId: Long, endedAt: Long): List<FocusEvent> =
        map { event ->
            if (event.id == eventId && event.isOpen) event.copy(endedAt = endedAt) else event
        }

    private fun List<FocusEvent>.closeAllOpenEvents(endedAt: Long): List<FocusEvent> =
        map { event -> if (event.isOpen) event.copy(endedAt = endedAt) else event }
}

internal object FocusDurationCalculator {
    fun effectiveFocusDurationMillis(
        snapshot: FocusSessionSnapshot,
        atMillis: Long
    ): Long {
        val sessionEnd = snapshot.session.endedAt ?: atMillis
        val boundedEnd = sessionEnd.coerceAtLeast(snapshot.session.startedAt)
        val totalDuration = boundedEnd - snapshot.session.startedAt
        if (totalDuration == 0L) return 0L

        val exclusions = snapshot.events
            .asSequence()
            .filter { it.type.excludesFocusTime }
            .mapNotNull { event ->
                val start = event.startedAt.coerceAtLeast(snapshot.session.startedAt)
                val end = (event.endedAt ?: boundedEnd).coerceAtMost(boundedEnd)
                if (end > start) start..end else null
            }
            .sortedBy { it.first }
            .toList()

        var excludedDuration = 0L
        var currentStart: Long? = null
        var currentEnd: Long? = null
        exclusions.forEach { range ->
            val mergedStart = currentStart
            val mergedEnd = currentEnd
            if (mergedStart == null || mergedEnd == null) {
                currentStart = range.first
                currentEnd = range.last
            } else if (range.first <= mergedEnd) {
                currentEnd = maxOf(mergedEnd, range.last)
            } else {
                excludedDuration += mergedEnd - mergedStart
                currentStart = range.first
                currentEnd = range.last
            }
        }
        if (currentStart != null && currentEnd != null) {
            excludedDuration += currentEnd!! - currentStart!!
        }
        return (totalDuration - excludedDuration).coerceAtLeast(0L)
    }
}
