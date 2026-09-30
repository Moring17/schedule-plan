package com.scheduleplan.domain.focus.physiology

import com.scheduleplan.domain.focus.FocusEvent
import com.scheduleplan.domain.focus.FocusSession
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusSessionStatus
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionRecord
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionStatus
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

    @Test
    fun `ignored suggestion still activates cooldown for the next window`() = runTest {
        val sessionId = 7L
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
                    startedAt = 0,
                    status = FocusSessionStatus.FOCUSING,
                    createdAt = 0,
                    updatedAt = 210_000
                ),
                events = emptyList()
            ),
            packets = (151L..210L).map { sequence ->
                HeartRatePacket(
                    sessionId = sessionId,
                    connectionGeneration = 1,
                    sequenceNo = sequence,
                    receivedAtMillis = sequence * 1_000,
                    measurement = HeartRateMeasurement(
                        heartRateBpm = 66,
                        rrSource = RrSource.DEVICE,
                        rrRaw = listOf(if (sequence % 2L == 0L) 780 else 800),
                        energyExpended = null,
                        sensorContact = SensorContactStatus.DETECTED
                    )
                )
            },
            initialWindows = listOf(
                window(0, 60_000, 60.0, 4.0),
                window(30_000, 90_000, 60.0, 4.0),
                window(60_000, 120_000, 60.0, 4.0),
                window(90_000, 150_000, 66.0, 3.8),
                window(120_000, 180_000, 66.0, 3.8)
            ),
            suggestions = listOf(
                FocusRestSuggestionRecord(
                    windowEndedAtMillis = 180_000,
                    durationMinutes = 3,
                    generatedAtMillis = 180_000,
                    status = FocusRestSuggestionStatus.IGNORED,
                    respondedAtMillis = 181_000
                )
            )
        )

        val result = FocusPhysiologyWindowProcessor(store).processDueWindows(
            sessionId = sessionId,
            throughMillis = 210_000
        )

        assertEquals(1, result.processedWindowCount)
        assertEquals(null, result.latestTrendEvaluation?.restSuggestion)
        assertEquals(
            result.latestTrendEvaluation.toString(),
            true,
            result.latestTrendEvaluation?.reasons?.contains(PhysiologyTrendReason.COOLDOWN_ACTIVE)
        )
    }

    private class FakeAnalysisStore(
        private val session: FocusSessionSnapshot,
        private val packets: List<HeartRatePacket>,
        initialWindows: List<HrvWindowResult> = emptyList(),
        private val suggestions: List<FocusRestSuggestionRecord> = emptyList()
    ) : FocusPhysiologyAnalysisStore {
        val saved = initialWindows.map {
            it to PhysiologyTrendEvaluation(
                baselineMeanHeartRateBpm = null,
                baselineLnRmssd = null,
                currentLoadScore = null,
                trend = PhysiologicalLoadTrend.WARMING_UP,
                restSuggestion = null,
                reasons = emptySet(),
                algorithmVersion = PhysiologyTrendPolicy.ALGORITHM_VERSION
            )
        }.toMutableList()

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

        override suspend fun suggestionHistory(
            sessionId: Long
        ): List<FocusRestSuggestionRecord> = suggestions

        override suspend fun save(
            sessionId: Long,
            window: HrvWindowResult,
            evaluation: PhysiologyTrendEvaluation
        ) {
            saved += window to evaluation
        }
    }

    private fun window(
        startedAtMillis: Long,
        endedAtMillis: Long,
        meanHeartRate: Double,
        lnRmssd: Double
    ): HrvWindowResult = HrvWindowResult(
        windowStartedAtMillis = startedAtMillis,
        windowEndedAtMillis = endedAtMillis,
        meanHeartRateBpm = meanHeartRate,
        validRrCount = 60,
        totalRrCount = 60,
        coverage = 1.0,
        rejectionRatio = 0.0,
        quality = HrvWindowQuality.SUFFICIENT,
        qualityReasons = emptySet(),
        rmssdMillis = 50.0,
        lnRmssd = lnRmssd,
        sdnnMillis = 40.0,
        algorithmVersion = HrvWindowCalculator.ALGORITHM_VERSION
    )
}
