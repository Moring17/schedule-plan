package com.scheduleplan.domain.focus.physiology

import com.scheduleplan.domain.focus.FocusEvent
import com.scheduleplan.domain.focus.FocusSession
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusSessionStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class FocusPhysiologyWindowProcessorTest {
    @Test
    fun `completed sixty second window is calculated and stored`() = runTest {
        val sessionId = 7L
        val startedAt = 1_000L
        val store = FakeAnalysisStore(
            session = FocusSessionSnapshot(
                session = FocusSession(
                    id = sessionId,
                    planId = null,
                    planTitleSnapshot = "test",
                    mainTagId = null,
                    mainTagNameSnapshot = "test",
                    plannedStartAt = null,
                    targetDurationSec = 1_500,
                    startedAt = startedAt,
                    endedAt = null,
                    status = FocusSessionStatus.FOCUSING,
                    result = null,
                    createdAt = startedAt,
                    updatedAt = startedAt
                ),
                events = emptyList()
            ),
            packets = (1L..75L).map { sequence ->
                HeartRatePacket(
                    sessionId = sessionId,
                    connectionGeneration = 1,
                    sequenceNo = sequence,
                    receivedAtMillis = startedAt + sequence * 800,
                    measurement = HeartRateMeasurement(
                        heartRateBpm = 72,
                        rrSource = RrSource.DEVICE,
                        rrRaw = listOf(819),
                        energyExpended = null,
                        sensorContact = SensorContactStatus.DETECTED
                    )
                )
            }
        )

        val result = FocusPhysiologyWindowProcessor(store).processDueWindows(
            sessionId = sessionId,
            throughMillis = startedAt + 60_000
        )

        assertEquals(1, result.processedWindowCount)
        assertEquals(1, store.saved.size)
        assertEquals(HrvWindowQuality.SUFFICIENT, result.latestWindow?.quality)
        assertNotNull(result.latestWindow?.rmssdMillis)
    }

    private class FakeAnalysisStore(
        private val session: FocusSessionSnapshot,
        private val packets: List<HeartRatePacket>
    ) : FocusPhysiologyAnalysisStore {
        val saved = mutableListOf<Pair<HrvWindowResult, PhysiologyTrendEvaluation>>()

        override suspend fun session(sessionId: Long): FocusSessionSnapshot? = session

        override suspend fun samples(
            sessionId: Long,
            range: PhysiologyWindowRange
        ): List<HeartRatePacket> = packets.filter {
            it.receivedAtMillis > range.startedAtMillis &&
                it.receivedAtMillis <= range.endedAtMillis
        }

        override suspend fun blocks(
            sessionId: Long,
            range: PhysiologyWindowRange
        ): List<PhysiologyWindowBlock> = emptyList()

        override suspend fun windowsThrough(
            sessionId: Long,
            throughMillis: Long
        ): List<HrvWindowResult> = saved.map(Pair<HrvWindowResult, PhysiologyTrendEvaluation>::first)

        override suspend fun save(
            sessionId: Long,
            window: HrvWindowResult,
            evaluation: PhysiologyTrendEvaluation
        ) {
            saved += window to evaluation
        }
    }
}
