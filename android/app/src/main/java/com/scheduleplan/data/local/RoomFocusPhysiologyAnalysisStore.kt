package com.scheduleplan.data.local

import com.scheduleplan.data.local.FocusPhysiologyMapper.toHeartRatePacket
import com.scheduleplan.data.local.FocusPhysiologyMapper.toHrvWindowEntity
import com.scheduleplan.data.local.FocusPhysiologyMapper.toHrvWindowResult
import com.scheduleplan.data.local.FocusPhysiologyMapper.toSuggestionRecord
import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.entity.FocusEventEntity
import com.scheduleplan.data.local.entity.FocusSessionEntity
import com.scheduleplan.domain.focus.FocusEvent
import com.scheduleplan.domain.focus.FocusEventSource
import com.scheduleplan.domain.focus.FocusEventType
import com.scheduleplan.domain.focus.FocusSession
import com.scheduleplan.domain.focus.FocusSessionResult
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusSessionStatus
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionRecord
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyAnalysisStore
import com.scheduleplan.domain.focus.physiology.HeartRatePacket
import com.scheduleplan.domain.focus.physiology.HrvWindowQualityReason
import com.scheduleplan.domain.focus.physiology.HrvWindowResult
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendEvaluation
import com.scheduleplan.domain.focus.physiology.PhysiologyWindowBlock
import com.scheduleplan.domain.focus.physiology.PhysiologyWindowRange
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomFocusPhysiologyAnalysisStore @Inject constructor(
    private val sessions: FocusSessionDao,
    private val physiology: FocusPhysiologyDao
) : FocusPhysiologyAnalysisStore {
    override suspend fun session(sessionId: Long): FocusSessionSnapshot? =
        sessions.getSession(sessionId)?.let { stored ->
            FocusSessionSnapshot(
                session = stored.session.toDomain(),
                events = stored.events.map(FocusEventEntity::toDomain)
            )
        }

    override suspend fun samples(
        sessionId: Long,
        range: PhysiologyWindowRange
    ): List<HeartRatePacket> = physiology.getSamplesInWindow(
        sessionId = sessionId,
        startExclusive = range.startedAtMillis,
        endInclusive = range.endedAtMillis
    ).map { it.toHeartRatePacket() }

    override suspend fun blocks(
        sessionId: Long,
        range: PhysiologyWindowRange
    ): List<PhysiologyWindowBlock> {
        val gaps = physiology.getGapsOverlapping(
            sessionId = sessionId,
            startExclusive = range.startedAtMillis,
            endInclusive = range.endedAtMillis
        ).map { gap ->
            PhysiologyWindowBlock(
                startedAtMillis = gap.startedAt,
                endedAtMillis = gap.endedAt,
                reason = HrvWindowQualityReason.SENSOR_GAP
            )
        }
        val exclusions = sessions.getEventsOverlapping(
            sessionId = sessionId,
            startExclusive = range.startedAtMillis,
            endExclusive = range.endedAtMillis
        ).map(FocusEventEntity::toDomain)
            .filter { it.type.excludesFocusTime }
            .map { event ->
                PhysiologyWindowBlock(
                    startedAtMillis = event.startedAt,
                    endedAtMillis = event.endedAt,
                    reason = HrvWindowQualityReason.FOCUS_EXCLUSION
                )
            }
        return gaps + exclusions
    }

    override suspend fun windowsThrough(
        sessionId: Long,
        throughMillis: Long
    ): List<HrvWindowResult> = physiology.getWindows(
        sessionId = sessionId,
        startExclusive = Long.MIN_VALUE,
        endInclusive = throughMillis
    ).map { it.toHrvWindowResult() }

    override suspend fun suggestionHistory(
        sessionId: Long
    ): List<FocusRestSuggestionRecord> = physiology.getSuggestionHistory(sessionId)
        .mapNotNull { it.toSuggestionRecord() }

    override suspend fun save(
        sessionId: Long,
        window: HrvWindowResult,
        evaluation: PhysiologyTrendEvaluation
    ) {
        physiology.upsertWindow(window.toHrvWindowEntity(sessionId, evaluation))
    }
}

private fun FocusSessionEntity.toDomain(): FocusSession = FocusSession(
    id = id,
    planId = planId,
    planTitleSnapshot = planTitleSnapshot,
    mainTagId = mainTagId,
    mainTagNameSnapshot = mainTagNameSnapshot,
    plannedStartAt = plannedStartAt,
    targetDurationSec = targetDurationSec,
    startedAt = startedAt,
    endedAt = endedAt,
    status = FocusSessionStatus.valueOf(status),
    result = result?.let(FocusSessionResult::valueOf),
    createdAt = createdAt,
    updatedAt = updatedAt
)

private fun FocusEventEntity.toDomain(): FocusEvent = FocusEvent(
    id = id,
    sessionId = sessionId,
    type = FocusEventType.valueOf(type),
    source = FocusEventSource.valueOf(source),
    startedAt = startedAt,
    endedAt = endedAt,
    reason = reason
)
