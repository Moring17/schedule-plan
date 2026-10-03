package com.scheduleplan.data.sync.focus

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.TagEntity
import com.scheduleplan.data.repository.RoomFocusSessionController
import com.scheduleplan.data.sync.PlanSyncScheduler
import com.scheduleplan.domain.focus.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FocusPlanOutcomeAcceptanceTest {
    @Test fun missingServerIdentityIsNotBackfilledFromLaterPlanSync(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            var now = 0L
            val plan = PlanEntity(title = "F1 synthetic missing identity")
            val planId = db.planDao().insertPlan(plan)
            val tagId = db.tagDao().insertTag(TagEntity(name = "F1 synthetic"))
            val controller = RoomFocusSessionController(db, db.focusSessionDao(), db.planDao(), db.tagDao(),
                db.pendingSyncDao(), PlanSyncScheduler { }, FocusClock { now })
            val started = controller.execute(FocusCommand.Start(planId, tagId, 300)) as FocusCommandResult.Success
            now = 300_000
            assertTrue(controller.execute(FocusCommand.Complete) is FocusCommandResult.Success)
            val store = RoomFocusPlanOutcomeStore(db)
            val captured = store.observe(started.snapshot.session.id, uploadEnabled = false).first()!!
            assertEquals("UNKNOWN", captured.result)
            assertEquals("PLAN_ID_UNAVAILABLE", captured.unavailableReason)
            assertEquals("DISABLED", captured.syncState)
            assertNull(captured.planServerId)
            db.planDao().updatePlan(plan.copy(id = planId, serverId = 71, status = "已完成"))
            assertEquals(captured, store.observe(started.snapshot.session.id, uploadEnabled = false).first())
        } finally { db.close() }
    }
    @Test fun attachmentRetriesWithoutChangingCompletedCoreSession(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            var now = 0L
            val planId = db.planDao().insertPlan(PlanEntity(title = "F1 synthetic", serverId = 71))
            val tagId = db.tagDao().insertTag(TagEntity(name = "F1 synthetic", serverId = 3))
            val controller = RoomFocusSessionController(db, db.focusSessionDao(), db.planDao(), db.tagDao(),
                db.pendingSyncDao(), PlanSyncScheduler { }, FocusClock { now })
            val start = controller.execute(FocusCommand.Start(planId, tagId, 300)) as FocusCommandResult.Success
            now = 300_000
            controller.execute(FocusCommand.Complete)
            val core = RoomFocusSyncStore(db, FocusCaptureReadiness(db))
            core.enqueueTerminalSession(start.snapshot.session.id, com.scheduleplan.BuildConfig.API_BASE_URL)
            var status: FocusRemoteStatus? = null
            val network = object : FocusSyncTransport {
                override suspend fun putManifest(clientId: String, body: String): FocusRemoteStatus {
                    val json = com.google.gson.JsonParser.parseString(body).asJsonObject
                    status = FocusRemoteStatus(901, clientId, json["clientUpdatedAt"].asString, "COMPLETE",
                        FocusDataType.entries.associate { type -> type.name to FocusDomainStatus(
                            0, 0, 0, emptyList(), "NOT_REQUIRED") })
                    return status!!
                }
                override suspend fun putChunk(clientId: String, chunk: FocusChunkPayload) = status!!
                override suspend fun getStatus(clientId: String) = status!!
            }
            // The real package contains events; acknowledge them through the external HTTP stand-in.
            val transport = object : FocusSyncTransport {
                override suspend fun putManifest(clientId: String, body: String): FocusRemoteStatus {
                    val initial = network.putManifest(clientId, body)
                    val expected = com.google.gson.JsonParser.parseString(body).asJsonObject["expectedRecords"].asJsonObject
                    status = initial.copy(domains = FocusDataType.entries.associate { type ->
                        val n = expected[type.countField].asInt
                        type.name to FocusDomainStatus(n, n, 0, emptyList(), if (n == 0) "NOT_REQUIRED" else "PENDING")
                    }, state = "PARTIAL")
                    return status!!
                }
                override suspend fun putChunk(clientId: String, chunk: FocusChunkPayload): FocusRemoteStatus {
                    val domains = status!!.domains.toMutableMap()
                    val previous = domains.getValue(chunk.dataType.name)
                    domains[chunk.dataType.name] = previous.copy(receivedRecords = chunk.recordCount,
                        receivedChunks = listOf(chunk.chunkIndex), state = "COMPLETE")
                    status = status!!.copy(domains = domains, state = "COMPLETE")
                    return status!!
                }
                override suspend fun getStatus(clientId: String) = status!!
            }
            FocusSynchronizer(core, transport, true, false, com.scheduleplan.BuildConfig.API_BASE_URL,
                now = { now }, jitter = { 0 }).syncDue()
            val completed = core.observeState(start.snapshot.session.id).first()!!
            assertEquals("COMPLETE", completed.state)
            val outcomes = RoomFocusPlanOutcomeStore(db)
            var retry = true
            var firstBody: String? = null
            val upload = FocusPlanOutcomeSynchronizer(outcomes, FocusPlanOutcomeTransport { id, body, serverId ->
                assertEquals(completed.clientSessionId, id)
                assertEquals(901L, serverId)
                if (firstBody == null) firstBody = body else assertEquals(firstBody, body)
                assertEquals("DONE", com.google.gson.JsonParser.parseString(body).asJsonObject["result"].asString)
                if (retry) throw FocusSyncFailure("SERVER_UNAVAILABLE", 503)
            }, true, com.scheduleplan.BuildConfig.API_BASE_URL, now = { now })
            upload.syncDue()
            assertEquals("RETRYABLE_FAILURE", outcomes.observe(start.snapshot.session.id, uploadEnabled = true).first()!!.syncState)
            retry = false
            now += 30_000
            upload.syncDue()
            assertEquals("COMPLETE", outcomes.observe(start.snapshot.session.id, uploadEnabled = true).first()!!.syncState)
            assertEquals(completed, core.observeState(start.snapshot.session.id).first())
        } finally { db.close() }
    }
    @Test fun terminalPlanFactSurvivesLaterPlanChanges(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            var now = 0L
            val plan = PlanEntity(title = "F1 synthetic", serverId = 71, createdAt = 0, updatedAt = 0)
            val planId = db.planDao().insertPlan(plan)
            val tagId = db.tagDao().insertTag(TagEntity(name = "F1 synthetic"))
            val controller = RoomFocusSessionController(db, db.focusSessionDao(), db.planDao(), db.tagDao(),
                db.pendingSyncDao(), PlanSyncScheduler { }, FocusClock { now })
            val started = controller.execute(FocusCommand.Start(planId, tagId, 300)) as FocusCommandResult.Success
            // The user completes the plan independently while the focus session is still active.
            db.planDao().updatePlan(plan.copy(id = planId, status = "已完成"))
            now = 300_000
            controller.execute(FocusCommand.Pause)
            now = 301_000
            val ended = controller.execute(FocusCommand.End) as FocusCommandResult.Success
            assertEquals(FocusSessionResult.ENDED_EARLY, ended.snapshot.session.result)
            val outcomes = RoomFocusPlanOutcomeStore(db)
            val captured = outcomes.observe(started.snapshot.session.id).first()!!
            assertEquals("DONE", captured.result)
            assertEquals(71L, captured.planServerId)
            assertEquals(301_000L, captured.observedAt)
            db.planDao().updatePlan(plan.copy(id = planId, status = "待开始"))
            assertEquals(captured, outcomes.observe(started.snapshot.session.id).first())
        } finally { db.close() }
    }
}
