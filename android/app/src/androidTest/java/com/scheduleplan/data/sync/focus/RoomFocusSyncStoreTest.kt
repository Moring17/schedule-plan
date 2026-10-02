package com.scheduleplan.data.sync.focus

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.entity.FocusSessionEntity
import com.scheduleplan.data.local.entity.FocusCaptureFinalizationEntity
import com.scheduleplan.data.local.entity.FocusEventEntity
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomFocusSyncStoreTest {
    @Test fun terminalIdentityAndFrozenBytesSurviveDatabaseReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "e3-synthetic-reopen.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .allowMainThreadQueries().build()
        context.deleteDatabase(name)
        try {
            var db = open()
            val id = db.focusSessionDao().insertSession(FocusSessionEntity(planId = null,
                planTitleSnapshot = "Synthetic", mainTagId = null, mainTagNameSnapshot = "",
                plannedStartAt = null, targetDurationSec = 1500, startedAt = 0, endedAt = 1_500_000,
                status = "COMPLETED", result = "COMPLETED", activeSlot = null, createdAt = 0, updatedAt = 1_500_000))
            db.focusSessionDao().insertEvent(FocusEventEntity(sessionId = id, type = "SESSION_STARTED",
                source = "APP", startedAt = 0, endedAt = 0, reason = null, openMarker = null))
            var store = RoomFocusSyncStore(db, FocusCaptureReadiness(db))
            store.enqueueTerminalSession(id, "synthetic")
            val original = store.due(0).single()
            val claimed = store.claim(id, "claim-1", 0)!!
            assertNull(store.claim(id, "competing-claim", 0))
            val prepared = store.prepare(claimed, false)
            store.release(id, "claim-1", 0)
            db.close()
            db = open()
            store = RoomFocusSyncStore(db, FocusCaptureReadiness(db))
            store.enqueueTerminalSession(id, "synthetic")
            val restored = store.due(0).single()
            assertEquals(original.clientSessionId, restored.clientSessionId)
            assertEquals(prepared.manifestBody, restored.manifestBody)
            assertEquals(prepared.chunks.single().body, store.chunks(id).single().body)
            assertNotNull(db.focusSessionDao().getSession(id))
            var eventReceived = false
            fun remoteStatus() = FocusRemoteStatus(123, original.clientSessionId, prepared.clientUpdatedAt,
                if (eventReceived) "COMPLETE" else "PARTIAL", FocusDataType.entries.associate { type ->
                    type.name to if (type == FocusDataType.EVENTS)
                        FocusDomainStatus(1, 1, if (eventReceived) 1 else 0,
                            if (eventReceived) listOf(0) else emptyList(), if (eventReceived) "COMPLETE" else "PENDING")
                    else FocusDomainStatus(0, 0, 0, emptyList(), "NOT_REQUIRED")
                })
            val syntheticReceiver = object : FocusSyncTransport {
                override suspend fun putManifest(clientId: String, body: String): FocusRemoteStatus {
                    assertEquals(prepared.manifestBody, body)
                    return remoteStatus()
                }
                override suspend fun putChunk(clientId: String, chunk: FocusChunkPayload): FocusRemoteStatus {
                    assertEquals(prepared.chunks.single().body, chunk.body)
                    eventReceived = true
                    return remoteStatus()
                }
                override suspend fun getStatus(clientId: String) = remoteStatus()
            }
            FocusSynchronizer(store, syntheticReceiver, true, false, "synthetic", { 0L }, { 0L }).syncDue()
            assertEquals("COMPLETE", store.observeState(id).first()!!.state)
            db.focusSyncDao().markCapture(FocusCaptureFinalizationEntity(id, "CAPTURING"))
            db.close()
            db = open()
            val readiness = FocusCaptureReadiness(db)
            val blocked = try { readiness.requireReady(id); null } catch (error: FocusSyncFailure) { error }
            assertEquals("CAPTURE_FINALIZATION_UNCONFIRMED", blocked?.errorCode)
            readiness.finished(id, true)
            db.close()
            db = open()
            FocusCaptureReadiness(db).requireReady(id)
            val confirmed = RoomFocusSyncStore(db, FocusCaptureReadiness(db)).observeState(id).first()!!
            assertEquals("COMPLETE", confirmed.state)
            assertEquals(123L, confirmed.serverSessionId)
            assertEquals(original.clientSessionId, confirmed.clientSessionId)
            assertNotNull(db.focusSessionDao().getSession(id))
            db.close()
        } finally { context.deleteDatabase(name) }
    }
}
