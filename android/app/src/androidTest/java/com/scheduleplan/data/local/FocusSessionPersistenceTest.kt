package com.scheduleplan.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.scheduleplan.data.local.entity.FocusSessionEntity
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.TagEntity
import com.scheduleplan.data.repository.RoomFocusSessionController
import com.scheduleplan.data.sync.PlanSyncScheduler
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusSessionStatus
import com.scheduleplan.domain.model.PlanStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FocusSessionPersistenceTest {
    private lateinit var database: AppDatabase
    private lateinit var clock: MutableFocusClock
    private lateinit var syncScheduler: RecordingPlanSyncScheduler

    @Before
    fun setUp() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = MutableFocusClock(1_000)
        syncScheduler = RecordingPlanSyncScheduler()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun activeSessionIsRestoredAndDuplicateStartIsRejected() = runBlocking {
        val planId = database.planDao().insertPlan(PlanEntity(title = "Read", startTime = 500))
        val tagId = database.tagDao().insertTag(TagEntity(name = "Study"))
        val controller = controller()

        val started = controller.execute(FocusCommand.Start(planId, tagId, 1_500))
        assertTrue(started is FocusCommandResult.Success)
        val sessionId = (started as FocusCommandResult.Success).snapshot.session.id

        val restored = controller().observeActiveSession().first()
        assertEquals(FocusSessionStatus.FOCUSING, restored?.session?.status)
        assertEquals("Read", restored?.session?.planTitleSnapshot)
        assertEquals("Study", restored?.session?.mainTagNameSnapshot)

        assertEquals(
            FocusCommandResult.ActiveSessionExists,
            controller.execute(FocusCommand.Start(planId, tagId, 1_500))
        )

        clock.now = 2_000
        assertTrue(controller.execute(FocusCommand.Complete) is FocusCommandResult.Success)
        assertNull(controller.observeActiveSession().first())
        assertEquals(
            FocusSessionStatus.COMPLETED,
            controller.observeSession(sessionId).first()?.session?.status
        )
        val completedPlan = requireNotNull(database.planDao().getPlanEntityById(planId))
        assertEquals(PlanStatus.COMPLETED.label, completedPlan.status)
        assertFalse(completedPlan.isSynced)
        val pending = database.pendingSyncDao().getAll()
        assertEquals(1, pending.size)
        assertEquals("plan", pending.single().entityType)
        assertEquals("create", pending.single().action)
        assertEquals(planId, pending.single().entityId)
        assertEquals(1, syncScheduler.requests)
    }

    @Test
    fun alreadyCompletedPlanCompletesSessionWithoutDuplicateSync() = runBlocking {
        val planId = insertPlanAndStartFocus()
        val plan = requireNotNull(database.planDao().getPlanEntityById(planId))
        database.planDao().updatePlan(
            plan.copy(status = PlanStatus.COMPLETED.label, isSynced = true)
        )

        clock.now = 2_000
        val result = controller().execute(FocusCommand.Complete)

        assertTrue(result is FocusCommandResult.Success)
        assertNull(controller().observeActiveSession().first())
        assertEquals(PlanStatus.COMPLETED.label, database.planDao().getPlanEntityById(planId)?.status)
        assertTrue(database.pendingSyncDao().getAll().isEmpty())
        assertEquals(0, syncScheduler.requests)
    }

    @Test
    fun cancelledPlanRejectsCompletionAndKeepsSessionActive() = runBlocking {
        val planId = insertPlanAndStartFocus()
        val plan = requireNotNull(database.planDao().getPlanEntityById(planId))
        database.planDao().updatePlan(plan.copy(status = PlanStatus.CANCELLED.label))

        clock.now = 2_000
        val result = controller().execute(FocusCommand.Complete)

        assertEquals(FocusCommandResult.PlanNotEligible, result)
        assertEquals(
            FocusSessionStatus.FOCUSING,
            controller().observeActiveSession().first()?.session?.status
        )
        assertEquals(PlanStatus.CANCELLED.label, database.planDao().getPlanEntityById(planId)?.status)
        assertTrue(database.pendingSyncDao().getAll().isEmpty())
        assertEquals(0, syncScheduler.requests)
    }

    @Test
    fun deletedPlanRejectsCompletionAndKeepsSessionActive() = runBlocking {
        val planId = insertPlanAndStartFocus()
        val plan = requireNotNull(database.planDao().getPlanEntityById(planId))
        database.planDao().hardDeletePlan(plan)

        clock.now = 2_000
        val result = controller().execute(FocusCommand.Complete)

        assertEquals(FocusCommandResult.PlanNotFound, result)
        val active = controller().observeActiveSession().first()
        assertEquals(FocusSessionStatus.FOCUSING, active?.session?.status)
        assertNull(active?.session?.planId)
        assertTrue(database.pendingSyncDao().getAll().isEmpty())
        assertEquals(0, syncScheduler.requests)
    }

    @Test
    fun endSessionNeverChangesPlanOrQueuesSync() = runBlocking {
        val planId = insertPlanAndStartFocus()
        val originalPlan = requireNotNull(database.planDao().getPlanEntityById(planId))

        clock.now = 1_500
        assertTrue(controller().execute(FocusCommand.Pause) is FocusCommandResult.Success)
        clock.now = 2_000
        assertTrue(controller().execute(FocusCommand.End) is FocusCommandResult.Success)

        assertEquals(originalPlan, database.planDao().getPlanEntityById(planId))
        assertTrue(database.pendingSyncDao().getAll().isEmpty())
        assertEquals(0, syncScheduler.requests)
    }

    @Test
    fun completionOfRemotePlanQueuesUpdate() = runBlocking {
        insertPlanAndStartFocus(
            PlanEntity(title = "Remote", startTime = 500, serverId = 42, isSynced = true)
        )

        clock.now = 2_000
        assertTrue(controller().execute(FocusCommand.Complete) is FocusCommandResult.Success)

        val pending = database.pendingSyncDao().getAll().single()
        assertEquals("update", pending.action)
        assertEquals(42L, pending.serverId)
        assertEquals(1, syncScheduler.requests)
    }

    @Test
    fun outboxFailureRollsBackSessionAndPlanCompletion() = runBlocking {
        val planId = insertPlanAndStartFocus()
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_focus_completion_outbox
            BEFORE INSERT ON pending_syncs
            WHEN NEW.entity_type = 'plan'
            BEGIN
                SELECT RAISE(ABORT, 'forced outbox failure');
            END
            """.trimIndent()
        )

        clock.now = 2_000
        val result = controller().execute(FocusCommand.Complete)

        assertTrue(result is FocusCommandResult.PersistenceFailure)
        assertEquals(
            FocusSessionStatus.FOCUSING,
            controller().observeActiveSession().first()?.session?.status
        )
        assertEquals(
            PlanStatus.PENDING.label,
            database.planDao().getPlanEntityById(planId)?.status
        )
        assertTrue(database.pendingSyncDao().getAll().isEmpty())
        assertEquals(0, syncScheduler.requests)
    }

    @Test
    fun schedulerFailureDoesNotUndoCommittedCompletion() = runBlocking {
        val planId = insertPlanAndStartFocus()
        val failingScheduler = PlanSyncScheduler {
            throw IllegalStateException("scheduler unavailable")
        }

        clock.now = 2_000
        val result = controller(failingScheduler).execute(FocusCommand.Complete)

        assertTrue(result is FocusCommandResult.Success)
        assertNull(controller().observeActiveSession().first())
        assertEquals(
            PlanStatus.COMPLETED.label,
            database.planDao().getPlanEntityById(planId)?.status
        )
        assertEquals(1, database.pendingSyncDao().getAll().size)
    }

    @Test
    fun databaseUniqueSlotAllowsOnlyOneActiveSession() = runBlocking {
        val dao = database.focusSessionDao()
        dao.insertSession(activeEntity(planTitle = "First"))

        var rejected = false
        try {
            dao.insertSession(activeEntity(planTitle = "Second"))
        } catch (_: SQLiteConstraintException) {
            rejected = true
        }

        assertTrue(rejected)
    }

    @Test
    fun completedOrCancelledPlanCannotStartFocus() = runBlocking {
        val completedPlanId = database.planDao().insertPlan(
            PlanEntity(title = "Done", status = PlanStatus.COMPLETED.label)
        )
        val cancelledPlanId = database.planDao().insertPlan(
            PlanEntity(title = "Cancelled", status = PlanStatus.CANCELLED.label)
        )
        val tagId = database.tagDao().insertTag(TagEntity(name = "Study"))

        assertEquals(
            FocusCommandResult.PlanNotEligible,
            controller().execute(FocusCommand.Start(completedPlanId, tagId, 1_500))
        )
        assertEquals(
            FocusCommandResult.PlanNotEligible,
            controller().execute(FocusCommand.Start(cancelledPlanId, tagId, 1_500))
        )
        assertNull(controller().observeActiveSession().first())
    }

    private suspend fun insertPlanAndStartFocus(
        plan: PlanEntity = PlanEntity(title = "Read", startTime = 500)
    ): Long {
        val planId = database.planDao().insertPlan(plan)
        val tagId = database.tagDao().insertTag(TagEntity(name = "Study"))
        assertTrue(
            controller().execute(FocusCommand.Start(planId, tagId, 1_500))
                is FocusCommandResult.Success
        )
        return planId
    }

    private fun controller(
        planSyncScheduler: PlanSyncScheduler = syncScheduler
    ): RoomFocusSessionController = RoomFocusSessionController(
        database = database,
        focusSessionDao = database.focusSessionDao(),
        planDao = database.planDao(),
        tagDao = database.tagDao(),
        pendingSyncDao = database.pendingSyncDao(),
        planSyncScheduler = planSyncScheduler,
        clock = clock
    )

    private fun activeEntity(planTitle: String): FocusSessionEntity = FocusSessionEntity(
        planId = null,
        planTitleSnapshot = planTitle,
        mainTagId = null,
        mainTagNameSnapshot = "Study",
        plannedStartAt = null,
        targetDurationSec = 1_500,
        startedAt = 1_000,
        endedAt = null,
        status = FocusSessionStatus.FOCUSING.name,
        result = null,
        activeSlot = 1,
        createdAt = 1_000,
        updatedAt = 1_000
    )
}

private class MutableFocusClock(var now: Long) : FocusClock {
    override fun nowMillis(): Long = now
}

private class RecordingPlanSyncScheduler : PlanSyncScheduler {
    var requests: Int = 0

    override fun requestSyncOnce() {
        requests += 1
    }
}
