package com.scheduleplan.data.focus

import com.scheduleplan.BuildConfig
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.dao.FocusSyncDao
import com.scheduleplan.data.local.entity.FocusSessionEntity
import com.scheduleplan.data.local.entity.FocusSessionSyncStateEntity
import com.scheduleplan.data.local.entity.FocusSessionWithEvents
import com.scheduleplan.data.sync.focus.FocusSyncCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class FocusReviewContextProviderTest {
    private val session = FocusSessionEntity(7, null, "测试", null, "学习", null,
        300, 0, 300_000, "COMPLETED", "COMPLETED", null, 0, 300_000)
    private val sync = FocusSessionSyncStateEntity(7,
        "00000000-0000-4000-8000-000000000001", FocusSyncCodec.timestamp(300_000),
        BuildConfig.API_BASE_URL, "COMPLETE", serverSessionId = 901,
        createdAt = 0, updatedAt = 300_000)

    private fun provider(row: FocusSessionEntity? = session,
        metadata: FocusSessionSyncStateEntity? = sync): FocusReviewContextProvider {
        // Only the external database boundary is substituted; resolution is the real module.
        val db = mock(AppDatabase::class.java)
        val sessions = mock(FocusSessionDao::class.java)
        val states = mock(FocusSyncDao::class.java)
        `when`(db.focusSessionDao()).thenReturn(sessions)
        `when`(db.focusSyncDao()).thenReturn(states)
        `when`(sessions.observeSession(7)).thenReturn(MutableStateFlow(row?.let {
            FocusSessionWithEvents(it, emptyList())
        }))
        `when`(states.observeState(7)).thenReturn(MutableStateFlow(metadata))
        return FocusReviewContextProvider(db)
    }

    @Test fun `completed sync resolves remote identity never local id`() = runBlocking {
        val result = provider().observe(7).first()
        assertEquals(901L, result.context!!.serverSessionId)
        assertEquals(sync.clientSessionId, result.context!!.clientSessionId)
        assertEquals(sync.clientUpdatedAt, result.context!!.clientUpdatedAt)
    }

    @Test fun `unfinished absent or pending sync cannot send`() = runBlocking {
        assertNull(provider(session.copy(status = "FOCUSING", endedAt = null)).observe(7).first().context)
        assertNull(provider(metadata = null).observe(7).first().context)
        assertNull(provider(metadata = sync.copy(state = "PENDING")).observe(7).first().context)
    }

    @Test fun `wrong backend missing remote id and stale revision cannot send`() = runBlocking {
        for (invalid in listOf(sync.copy(backendIdentity = "https://other.invalid/api/v1/"),
            sync.copy(serverSessionId = null), sync.copy(serverSessionId = 0),
            sync.copy(clientUpdatedAt = FocusSyncCodec.timestamp(299_999)),
            sync.copy(clientSessionId = "7"), sync.copy(localSessionId = 8))) {
            assertNull(provider(metadata = invalid).observe(7).first().context)
        }
    }

    @Test fun `disabled sync explains the gate instead of implying background progress`() = runBlocking {
        org.junit.Assume.assumeFalse(BuildConfig.FOCUS_SYNC_ENABLED)
        assertTrue(provider(metadata = null).observe(7).first().message.contains("同步未启用"))
        assertTrue(provider(metadata = sync.copy(state = "PENDING")).observe(7).first().message.contains("同步未启用"))
        assertNotNull(provider().observe(7).first().context) // Already COMPLETE remains readable.
    }
}
