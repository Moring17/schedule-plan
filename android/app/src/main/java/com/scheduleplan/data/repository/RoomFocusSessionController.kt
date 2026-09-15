package com.scheduleplan.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.dao.PlanDao
import com.scheduleplan.data.local.dao.TagDao
import com.scheduleplan.data.local.entity.FocusEventEntity
import com.scheduleplan.data.local.entity.FocusSessionEntity
import com.scheduleplan.data.local.entity.FocusSessionWithEvents
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusEngineResult
import com.scheduleplan.domain.focus.FocusEvent
import com.scheduleplan.domain.focus.FocusEventSource
import com.scheduleplan.domain.focus.FocusEventType
import com.scheduleplan.domain.focus.FocusSession
import com.scheduleplan.domain.focus.FocusSessionController
import com.scheduleplan.domain.focus.FocusSessionEngine
import com.scheduleplan.domain.focus.FocusSessionResult
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusSessionStatus
import com.scheduleplan.domain.model.PlanStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class RoomFocusSessionController @Inject constructor(
    private val database: AppDatabase,
    private val focusSessionDao: FocusSessionDao,
    private val planDao: PlanDao,
    private val tagDao: TagDao,
    private val clock: FocusClock
) : FocusSessionController {
    override fun observeActiveSession(): Flow<FocusSessionSnapshot?> =
        focusSessionDao.observeActiveSession().map { it?.toDomain() }

    override fun observeSession(sessionId: Long): Flow<FocusSessionSnapshot?> =
        focusSessionDao.observeSession(sessionId).map { it?.toDomain() }

    override suspend fun execute(command: FocusCommand): FocusCommandResult = try {
        when (command) {
            is FocusCommand.Start -> start(command)
            else -> transition(command)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: SQLiteConstraintException) {
        if (command is FocusCommand.Start) {
            FocusCommandResult.ActiveSessionExists
        } else {
            FocusCommandResult.PersistenceFailure(e.message)
        }
    } catch (e: Exception) {
        FocusCommandResult.PersistenceFailure(e.message)
    }

    private suspend fun start(command: FocusCommand.Start): FocusCommandResult {
        if (command.targetDurationSec <= 0) return FocusCommandResult.InvalidDuration
        return database.withTransaction {
            if (focusSessionDao.getActiveSession() != null) {
                return@withTransaction FocusCommandResult.ActiveSessionExists
            }
            val plan = planDao.getPlanEntityById(command.planId)
                ?.takeIf { it.deletedAt == null }
                ?: return@withTransaction FocusCommandResult.PlanNotFound
            if (plan.status == PlanStatus.COMPLETED.label ||
                plan.status == PlanStatus.CANCELLED.label
            ) {
                return@withTransaction FocusCommandResult.PlanNotEligible
            }
            val tag = tagDao.getTagById(command.mainTagId)
                ?: return@withTransaction FocusCommandResult.TagNotFound
            val snapshot = FocusSessionEngine.start(
                planId = plan.id,
                planTitle = plan.title,
                mainTagId = tag.id,
                mainTagName = tag.name,
                plannedStartAt = plan.startTime,
                targetDurationSec = command.targetDurationSec,
                nowMillis = clock.nowMillis()
            )
            val sessionId = focusSessionDao.insertSession(snapshot.session.toEntity())
            snapshot.events.forEach { event ->
                focusSessionDao.insertEvent(event.toEntity(sessionId))
            }
            FocusCommandResult.Success(
                requireNotNull(focusSessionDao.getSession(sessionId)).toDomain()
            )
        }
    }

    private suspend fun transition(command: FocusCommand): FocusCommandResult =
        database.withTransaction {
            val stored = focusSessionDao.getActiveSession()
                ?: return@withTransaction FocusCommandResult.NoActiveSession
            val snapshot = stored.toDomain()
            when (val result = FocusSessionEngine.transition(snapshot, command, clock.nowMillis())) {
                FocusEngineResult.InvalidTransition -> FocusCommandResult.InvalidTransition
                FocusEngineResult.InvalidEventType -> FocusCommandResult.InvalidEventType
                FocusEngineResult.InvalidTimestamp -> FocusCommandResult.InvalidTimestamp
                is FocusEngineResult.NoChange -> FocusCommandResult.NoChange(result.snapshot)
                is FocusEngineResult.Applied -> {
                    persistTransition(result.snapshot)
                    FocusCommandResult.Success(
                        requireNotNull(focusSessionDao.getSession(result.snapshot.session.id)).toDomain()
                    )
                }
            }
        }

    private suspend fun persistTransition(snapshot: FocusSessionSnapshot) {
        focusSessionDao.updateSession(snapshot.session.toEntity())
        val storedEvents = snapshot.events.filter { it.id > 0 }.map(FocusEvent::toEntity)
        if (storedEvents.isNotEmpty()) focusSessionDao.updateEvents(storedEvents)
        snapshot.events.filter { it.id == 0L }.forEach { event ->
            focusSessionDao.insertEvent(event.toEntity(snapshot.session.id))
        }
    }
}

private fun FocusSessionWithEvents.toDomain(): FocusSessionSnapshot = FocusSessionSnapshot(
    session = session.toDomain(),
    events = events
        .map(FocusEventEntity::toDomain)
        .sortedWith(compareBy(FocusEvent::startedAt, FocusEvent::id))
)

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

private fun FocusSession.toEntity(): FocusSessionEntity = FocusSessionEntity(
    id = id,
    planId = planId,
    planTitleSnapshot = planTitleSnapshot,
    mainTagId = mainTagId,
    mainTagNameSnapshot = mainTagNameSnapshot,
    plannedStartAt = plannedStartAt,
    targetDurationSec = targetDurationSec,
    startedAt = startedAt,
    endedAt = endedAt,
    status = status.name,
    result = result?.name,
    activeSlot = if (isActive) 1 else null,
    createdAt = createdAt,
    updatedAt = updatedAt
)

private fun FocusEvent.toEntity(sessionIdOverride: Long = sessionId): FocusEventEntity =
    FocusEventEntity(
        id = id,
        sessionId = sessionIdOverride,
        type = type.name,
        source = source.name,
        startedAt = startedAt,
        endedAt = endedAt,
        reason = reason,
        openMarker = if (isOpen) 1 else null
    )
