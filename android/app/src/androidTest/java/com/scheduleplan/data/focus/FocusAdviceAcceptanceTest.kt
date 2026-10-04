package com.scheduleplan.data.focus

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.entity.*
import com.scheduleplan.data.repository.RoomFocusSessionController
import com.scheduleplan.data.sync.PlanSyncScheduler
import com.scheduleplan.data.sync.focus.FocusSyncCodec
import com.scheduleplan.domain.focus.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Real isolated Room and controller. Never opens the installed review database. */
class FocusAdviceAcceptanceTest {
    @Test fun actualStartIsRecordedAtomicallyButApplicationWaitsForComplete(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java).build()
        try {
            val view = acceptedAdvice()
            db.focusAdviceDao().saveAdvice(FocusAdviceEntity(BuildConfig.API_BASE_URL, view.id, viewJson()))
            val planId = db.planDao().insertPlan(PlanEntity(title = "F6 synthetic"))
            val tagId = db.tagDao().insertTag(TagEntity(name = "F6 synthetic", serverId = 3))
            var now = 1_000L
            val controller = RoomFocusSessionController(db, db.focusSessionDao(), db.planDao(), db.tagDao(),
                db.pendingSyncDao(), PlanSyncScheduler { }, FocusClock { now })
            assertNull(db.focusSessionDao().getActiveSession()) // Acceptance did not start a session.
            val start = controller.execute(FocusCommand.Start(planId, tagId, 1500, adviceId = 42)) as FocusCommandResult.Success
            val id = start.snapshot.session.id
            val store = RoomFocusAdviceStore(db)
            val link = db.focusAdviceDao().application(BuildConfig.API_BASE_URL, id)!!
            assertEquals("WAITING_SESSION", link.state)
            assertNull(store.prepareApplication(link))
            now = 1_501_000
            val terminal = controller.execute(FocusCommand.Complete)
            assertTrue("Terminal command must succeed: $terminal", terminal is FocusCommandResult.Success)
            assertEquals("COMPLETED", db.focusSessionDao().getSession(id)!!.session.status)
            assertNull(store.prepareApplication(link)) // Local terminal != remote COMPLETE.
            val identity = "00000000-0000-4000-8000-000000000006"
            val revision = FocusSyncCodec.timestamp(now)
            db.focusSyncDao().insertState(FocusSessionSyncStateEntity(id, identity, revision,
                BuildConfig.API_BASE_URL, "COMPLETE", serverSessionId = 901, createdAt = now, updatedAt = now))
            val body = store.prepareApplication(link)!!
            val parsed = JsonParser.parseString(body).asJsonObject
            assertEquals(901L, parsed["serverSessionId"].asLong)
            assertEquals(identity, parsed["clientSessionId"].asString)
            assertEquals(revision, parsed["clientUpdatedAt"].asString)
            assertEquals(body, store.prepareApplication(link)) // Durable UUID/body survives new store instance.
            assertEquals(body, RoomFocusAdviceStore(db).prepareApplication(link))
            assertEquals("ACCEPTED", store.localAdvice(42)!!.state)
        } finally { db.close() }
    }
    private fun acceptedAdvice() = FocusReportContract.advice(JsonParser.parseString(viewJson()).asJsonObject)
    private fun viewJson() = """{"id":42,"state":"ACCEPTED",
        "scope":{"primaryTagIds":[3],"dateFrom":"1970-01-01T00:00:00.000Z","dateTo":"1970-01-02T00:00:00.000Z"},
        "reportVersion":"focus-tag-report.v1","policyVersion":"m8f-f5-advice-v1","cohortDigest":"${"a".repeat(64)}",
        "candidate":{"candidateId":"${"b".repeat(64)}","kind":"TRY_TARGET_DURATION","reason":"HISTORICAL_CONTINUOUS_AND_TARGET_ALLOW_PRESET",
        "evidenceRef":{"primaryTagId":3,"cohortDigest":"${"a".repeat(64)}","metrics":{"targetDurationMillis":{"n":5,"missing":0,"median":1500000,"min":1500000,"max":1500000}}},
        "parameter":25,"unit":"MINUTES","source":"DETERMINISTIC_REPORT_POLICY","limitations":["TRIAL_NOT_PROVEN_EFFECT","USER_CHOICE_NO_AUTOMATIC_EXECUTION"]},
        "generatedAt":"1970-01-01T00:00:00.000Z","source":"DETERMINISTIC_REPORT_POLICY",
        "limitations":["ACCEPTANCE_IS_NOT_APPLICATION","APPLICATION_IS_NOT_PROVEN_EFFECT"],"createdAt":"1970-01-01T00:00:00.000Z",
        "decidedAt":"1970-01-01T00:00:00.000Z","applicationCount":0,"applications":[],"applicationsOmitted":0}"""
}
