package com.scheduleplan.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.dao.PendingSyncDao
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
import com.scheduleplan.data.sync.PlanSyncScheduler
import java.util.logging.Logger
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
    private val pendingSyncDao: PendingSyncDao,
    private val planSyncScheduler: PlanSyncScheduler,
    private val clock: FocusClock,
    private val focusSyncQueue: com.scheduleplan.data.sync.focus.FocusSessionSyncQueue =
        com.scheduleplan.data.sync.focus.FocusSessionSyncQueue.NONE
) : FocusSessionController {
    private val logger = Logger.getLogger(RoomFocusSessionController::class.java.name)

    override fun observeActiveSession(): Flow<FocusSessionSnapshot?> =
        focusSessionDao.observeActiveSession().map { it?.toDomain() }

    override fun observeSession(sessionId: Long): Flow<FocusSessionSnapshot?> =
        focusSessionDao.observeSession(sessionId).map { it?.toDomain() }

    override suspend fun execute(command: FocusCommand): FocusCommandResult = try {
        val result = when (command) {
            is FocusCommand.Start -> start(command)
            FocusCommand.Complete -> complete()
            else -> transition(command)
        }
        if (result is FocusCommandResult.Success && !result.snapshot.session.isActive) {
            try { focusSyncQueue.enqueueTerminalSession(result.snapshot.session.id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { logger.warning("Focus sync queue failed: " + error.javaClass.simpleName) }
        }
        result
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
            command.adviceId?.let { adviceId ->
                com.scheduleplan.data.focus.RoomFocusAdviceStore(database).captureStart(adviceId,
                    requireNotNull(focusSessionDao.getSession(sessionId)).session, tag.serverId)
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
                    if (!result.snapshot.session.isActive) {
                        com.scheduleplan.data.sync.focus.RoomFocusPlanOutcomeStore(database)
                            .captureTerminal(result.snapshot.session.id)
                    }
                    FocusCommandResult.Success(
                        requireNotNull(focusSessionDao.getSession(result.snapshot.session.id)).toDomain()
                    )
                }
            }
        }

    private suspend fun complete(): FocusCommandResult {
        val commit = database.withTransaction {
            val stored = focusSessionDao.getActiveSession()
                ?: return@withTransaction FocusCompletionCommit(
                    FocusCommandResult.NoActiveSession,
                    syncQueued = false
                )
            val snapshot = stored.toDomain()
            val planId = snapshot.session.planId
                ?: return@withTransaction FocusCompletionCommit(
                    FocusCommandResult.PlanNotFound,
                    syncQueued = false
                )
            val plan = planDao.getPlanEntityById(planId)
                ?.takeIf { it.deletedAt == null }
                ?: return@withTransaction FocusCompletionCommit(
                    FocusCommandResult.PlanNotFound,
                    syncQueued = false
                )
            if (plan.status == PlanStatus.CANCELLED.label) {
                return@withTransaction FocusCompletionCommit(
                    FocusCommandResult.PlanNotEligible,
                    syncQueued = false
                )
            }

            val nowMillis = clock.nowMillis()
            when (val result = FocusSessionEngine.transition(
                snapshot,
                FocusCommand.Complete,
                nowMillis
            )) {
                FocusEngineResult.InvalidTransition -> FocusCompletionCommit(
                    FocusCommandResult.InvalidTransition,
                    syncQueued = false
                )
                FocusEngineResult.InvalidEventType -> FocusCompletionCommit(
                    FocusCommandResult.InvalidEventType,
                    syncQueued = false
                )
                FocusEngineResult.InvalidTimestamp -> FocusCompletionCommit(
                    FocusCommandResult.InvalidTimestamp,
                    syncQueued = false
                )
                is FocusEngineResult.NoChange -> FocusCompletionCommit(
                    FocusCommandResult.NoChange(result.snapshot),
                    syncQueued = false
                )
                is FocusEngineResult.Applied -> {
                    persistTransition(result.snapshot)
                    val syncQueued = plan.status != PlanStatus.COMPLETED.label &&
                        BuildConfig.BACKEND_ENABLED
                    if (plan.status != PlanStatus.COMPLETED.label) {
                        planDao.updatePlan(
                            plan.copy(
                                status = PlanStatus.COMPLETED.label,
                                isSynced = false,
                                updatedAt = nowMillis
                            )
                        )
                        if (syncQueued) {
                            pendingSyncDao.replaceEntityAction(
                                entityType = "plan",
                                action = if (plan.serverId == null) "create" else "update",
                                entityId = plan.id,
                                serverId = plan.serverId,
                                createdAt = nowMillis
                            )
                        }
                    }
                    com.scheduleplan.data.sync.focus.RoomFocusPlanOutcomeStore(database)
                        .captureTerminal(result.snapshot.session.id)
                    FocusCompletionCommit(
                        result = FocusCommandResult.Success(
                            requireNotNull(
                                focusSessionDao.getSession(result.snapshot.session.id)
                            ).toDomain()
                        ),
                        syncQueued = syncQueued
                    )
                }
            }
        }

        if (commit.syncQueued) {
            runCatching { planSyncScheduler.requestSyncOnce() }
                .onFailure { error ->
                    logger.warning(
                        "Plan sync scheduling failed after focus completion: " +
                            error.javaClass.simpleName
                    )
                }
        }
        return commit.result
    }

    private suspend fun persistTransition(snapshot: FocusSessionSnapshot) {
        focusSessionDao.updateSession(snapshot.session.toEntity())
        val storedEvents = snapshot.events.filter { it.id > 0 }.map(FocusEvent::toEntity)
        if (storedEvents.isNotEmpty()) focusSessionDao.updateEvents(storedEvents)
        snapshot.events.filter { it.id == 0L }.forEach { event ->
            focusSessionDao.insertEvent(event.toEntity(snapshot.session.id))
        }
        if (!snapshot.session.isActive) focusSyncQueue.enqueueTerminalSession(snapshot.session.id)
    }
}

private data class FocusCompletionCommit(
    val result: FocusCommandResult,
    val syncQueued: Boolean
)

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
