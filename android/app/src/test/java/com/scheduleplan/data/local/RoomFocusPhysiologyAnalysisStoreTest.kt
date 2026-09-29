package com.scheduleplan.data.local

import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.entity.FocusEventEntity
import com.scheduleplan.data.local.entity.FocusSensorGapEntity
import com.scheduleplan.domain.focus.physiology.HrvWindowQualityReason
import com.scheduleplan.domain.focus.physiology.PhysiologyWindowRange
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class RoomFocusPhysiologyAnalysisStoreTest {
    @Test
    fun `sensor gaps and focus exclusions become window blocks`() = runTest {
        val sessions = mock(FocusSessionDao::class.java)
        val physiology = mock(FocusPhysiologyDao::class.java)
        val range = PhysiologyWindowRange(1_000, 61_000)
        `when`(physiology.getGapsOverlapping(7, 1_000, 61_000)).thenReturn(
            listOf(
                FocusSensorGapEntity(
                    id = 1,
                    sessionId = 7,
                    startedAt = 5_000,
                    endedAt = 8_000,
                    reason = "DISCONNECTED",
                    openMarker = null
                )
            )
        )
        `when`(sessions.getEventsOverlapping(7, 1_000, 61_000)).thenReturn(
            listOf(
                FocusEventEntity(
                    id = 2,
                    sessionId = 7,
                    type = "MANUAL_PAUSE",
                    source = "USER",
                    startedAt = 10_000,
                    endedAt = 20_000,
                    reason = null,
                    openMarker = null
                ),
                FocusEventEntity(
                    id = 3,
                    sessionId = 7,
                    type = "SESSION_STARTED",
                    source = "USER",
                    startedAt = 1_000,
                    endedAt = 1_000,
                    reason = null,
                    openMarker = null
                )
            )
        )

        val blocks = RoomFocusPhysiologyAnalysisStore(sessions, physiology).blocks(7, range)

        assertEquals(
            setOf(
                HrvWindowQualityReason.SENSOR_GAP,
                HrvWindowQualityReason.FOCUS_EXCLUSION
            ),
            blocks.mapTo(mutableSetOf(), { it.reason })
        )
    }
}
