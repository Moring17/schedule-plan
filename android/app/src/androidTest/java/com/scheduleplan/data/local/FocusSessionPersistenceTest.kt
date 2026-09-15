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
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusSessionStatus
import com.scheduleplan.domain.model.PlanStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FocusSessionPersistenceTest {
    private lateinit var database: AppDatabase
    private lateinit var clock: MutableFocusClock

    @Before
    fun setUp() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = MutableFocusClock(1_000)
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

    private fun controller(): RoomFocusSessionController = RoomFocusSessionController(
        database = database,
        focusSessionDao = database.focusSessionDao(),
        planDao = database.planDao(),
        tagDao = database.tagDao(),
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
