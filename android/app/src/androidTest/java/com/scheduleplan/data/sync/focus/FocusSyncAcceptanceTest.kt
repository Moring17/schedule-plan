package com.scheduleplan.data.sync.focus

import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.TagEntity
import com.scheduleplan.data.repository.RoomFocusSessionController
import com.scheduleplan.data.sync.FocusSyncScheduler
import com.scheduleplan.data.sync.SyncScheduler
import com.scheduleplan.di.DatabaseModule
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Explicitly selected acceptance tests; never write fixtures into the user's review package. */
@RunWith(AndroidJUnit4::class)
class FocusSyncAcceptanceTest {
    @Test fun completedSessionIsQueuedAndRealWorkerPersistsAuthenticationWait() =
        verifyTerminal(FocusCommand.Complete)

    @Test fun earlyEndedSessionIsQueuedAndRealWorkerPersistsAuthenticationWait() =
        verifyTerminal(FocusCommand.End)

    private fun verifyTerminal(terminalCommand: FocusCommand) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue("Only run with the explicitly isolated acceptance identity",
            context.packageName == "com.scheduleplan.e3accept")
        assertEquals("https://backend.invalid/api/v1/", BuildConfig.API_BASE_URL)
        assertTrue(BuildConfig.BACKEND_ENABLED && BuildConfig.FOCUS_SYNC_ENABLED)
        assertFalse(BuildConfig.FOCUS_RAW_SYNC_ENABLED)
        assertEquals(PackageManager.PERMISSION_DENIED,
            context.checkSelfPermission("android.permission.INTERNET"))

        // A second Room connection to the acceptance App's database: the Hilt Worker uses the same file.
        val database = DatabaseModule.provideAppDatabase(context)
        val store = RoomFocusSyncStore(database, FocusCaptureReadiness(database))
        val scheduler = FocusSyncScheduler(context)
        val workManager = WorkManager.getInstance(context)
        try {
            val marker = UUID.randomUUID().toString()
            val planId = database.planDao().insertPlan(PlanEntity(title = "E3 synthetic $marker"))
            val tagId = database.tagDao().insertTag(TagEntity(name = "E3 synthetic $marker"))
            val controller = RoomFocusSessionController(database, database.focusSessionDao(),
                database.planDao(), database.tagDao(), database.pendingSyncDao(), SyncScheduler(context),
                FocusClock(System::currentTimeMillis), FocusSessionSyncCoordinator(store, scheduler))
            // A failed acceptance run may leave only its own synthetic session active. End it normally.
            controller.observeActiveSession().first()?.let { prior ->
                assertTrue(prior.session.planTitleSnapshot.startsWith("E3 synthetic "))
                if (prior.session.status.name == "FOCUSING") {
                    assertTrue(controller.execute(FocusCommand.Pause) is FocusCommandResult.Success)
                }
                assertTrue(controller.execute(FocusCommand.End) is FocusCommandResult.Success)
            }
            val started = controller.execute(FocusCommand.Start(planId, tagId, 1500))
            assertTrue(started is FocusCommandResult.Success)
            val id = (started as FocusCommandResult.Success).snapshot.session.id
            assertNull(store.observeState(id).first())
            if (terminalCommand == FocusCommand.End) {
                assertTrue(controller.execute(FocusCommand.Pause) is FocusCommandResult.Success)
                assertNull(store.observeState(id).first())
            }
            val completed = controller.execute(terminalCommand)
            assertTrue(completed is FocusCommandResult.Success)
            assertFalse((completed as FocusCommandResult.Success).snapshot.session.isActive)
            assertEquals(if (terminalCommand == FocusCommand.Complete) "COMPLETED" else "ENDED",
                completed.snapshot.session.status.name)

            suspend fun authenticationWait(minAttempts: Int) = withTimeout(30_000) {
                while (true) {
                    // A fresh public query also sees commits made by the Worker's Room connection.
                    val state = store.observeState(id).first()
                    if (state?.state == "AUTH_REQUIRED" && state.attemptCount >= minAttempts) return@withTimeout state
                    delay(100)
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }
            val waiting = authenticationWait(1)
            assertEquals("AUTH_REQUIRED", waiting.lastErrorCode)
            assertNotNull(waiting.manifestBody)
            assertNull(waiting.serverSessionId)
            assertFalse(controller.observeSession(id).first()!!.session.isActive)

            scheduler.requestOnce(authenticationRecovered = true)
            val retried = authenticationWait(2)
            assertEquals(waiting.clientSessionId, retried.clientSessionId)
            assertEquals(waiting.clientUpdatedAt, retried.clientUpdatedAt)
            assertEquals(waiting.manifestBody, retried.manifestBody)
            withTimeout(10_000) {
                while (workManager.getWorkInfosForUniqueWork(FocusSyncScheduler.AUTH)
                        .get(5, TimeUnit.SECONDS).none { it.state == WorkInfo.State.SUCCEEDED }) delay(100)
            }
        } finally {
            // Only this isolated App's WorkManager; no user package or database cleanup.
            workManager.cancelAllWork().result.get(5, TimeUnit.SECONDS)
            database.close()
        }
    }
}
