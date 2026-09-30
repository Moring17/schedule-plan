package com.scheduleplan.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.scheduleplan.data.local.entity.FocusSensorSampleEntity
import com.scheduleplan.data.local.entity.FocusSensorGapEntity
import com.scheduleplan.data.local.entity.FocusHrvWindowEntity
import com.scheduleplan.data.local.entity.FocusSessionEntity
import com.scheduleplan.data.local.FocusPhysiologyMapper.toSampleEntity
import com.scheduleplan.data.local.FocusPhysiologyMapper.toHeartRatePacket
import com.scheduleplan.data.local.FocusPhysiologyMapper.toHrvWindowEntity
import com.scheduleplan.data.local.FocusPhysiologyMapper.toHrvWindowResult
import com.scheduleplan.data.local.FocusPhysiologyMapper.toTrendEvaluation
import com.scheduleplan.domain.focus.physiology.HeartRateMeasurement
import com.scheduleplan.domain.focus.physiology.HeartRatePacket
import com.scheduleplan.domain.focus.physiology.RrSource
import com.scheduleplan.domain.focus.physiology.SensorContactStatus
import com.scheduleplan.domain.focus.physiology.HrvWindowResult
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import com.scheduleplan.domain.focus.physiology.HrvWindowQualityReason
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendEvaluation
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendReason
import com.scheduleplan.domain.focus.physiology.PhysiologicalLoadTrend
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FocusPhysiologyPersistenceTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun samplesSurviveRoundTripAndReconnectSequenceReset() = runBlocking {
        val sessionId = insertSession()
        val dao = database.focusPhysiologyDao()
        val first = sample(sessionId, generation = 1, sequence = 1, receivedAt = 1_100)
        val afterReconnect = sample(sessionId, generation = 2, sequence = 1, receivedAt = 1_200)

        dao.insertSamples(listOf(first, afterReconnect))

        assertEquals(
            listOf(first, afterReconnect),
            dao.getSamplesInWindow(sessionId, 1_000, 1_200).map { it.copy(id = 0) }
        )
        assertEquals(afterReconnect, dao.observeLatestSample(sessionId).first()?.copy(id = 0))
        assertEquals(2L, dao.maxConnectionGeneration(sessionId))

        var rejected = false
        try {
            dao.insertSamples(listOf(first))
        } catch (_: SQLiteConstraintException) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun duplicateInBatchRollsBackEarlierNewSamples() = runBlocking {
        val sessionId = insertSession()
        val dao = database.focusPhysiologyDao()
        val existing = sample(sessionId, generation = 1, sequence = 1, receivedAt = 1_100)
        dao.insertSamples(listOf(existing))

        var rejected = false
        try {
            dao.insertSamples(
                listOf(sample(sessionId, generation = 1, sequence = 2, receivedAt = 1_200), existing)
            )
        } catch (_: SQLiteConstraintException) {
            rejected = true
        }

        assertTrue(rejected)
        assertEquals(listOf(1L), dao.getSamplesInWindow(sessionId, 1_000, 1_200).map { it.sequenceNo })
    }

    @Test
    fun onlyOneSensorGapCanStayOpenPerSession() = runBlocking {
        val sessionId = insertSession()
        val dao = database.focusPhysiologyDao()
        val first = FocusSensorGapEntity(
            sessionId = sessionId,
            startedAt = 1_100,
            endedAt = null,
            reason = "DISCONNECTED",
            openMarker = 1
        )
        dao.insertOpenGap(first)

        var rejected = false
        try {
            dao.insertOpenGap(first.copy(startedAt = 1_200))
        } catch (_: SQLiteConstraintException) {
            rejected = true
        }
        assertTrue(rejected)
        assertEquals(1, dao.closeOpenGap(sessionId, 1_300))
        assertEquals(null, dao.getOpenGap(sessionId))
        dao.insertOpenGap(first.copy(startedAt = 1_400))
        assertEquals(1_400L, dao.getOpenGap(sessionId)?.startedAt)
        assertEquals(2, dao.getGapsOverlapping(sessionId, 1_000, 1_500).size)
        assertEquals(0, dao.closeOpenGap(sessionId, 1_399))
    }

    @Test
    fun lowQualityWindowPreservesFactsAndCanBeRecomputed() = runBlocking {
        val sessionId = insertSession()
        val dao = database.focusPhysiologyDao()
        val lowQuality = FocusHrvWindowEntity(
            sessionId = sessionId,
            windowStartedAt = 1_000,
            windowEndedAt = 61_000,
            meanHeartRateBpm = 80.0,
            validRrCount = 2,
            totalRrCount = 3,
            coverage = 0.25,
            rejectionRatio = 1.0 / 3.0,
            quality = "INSUFFICIENT",
            qualityReasonsJson = "[\"COVERAGE_TOO_LOW\"]",
            rmssdMillis = null,
            lnRmssd = null,
            sdnnMillis = null,
            hrvAlgorithmVersion = "m8d-d1-v1",
            baselineMeanHeartRateBpm = null,
            baselineLnRmssd = null,
            currentLoadScore = null,
            trend = "INDETERMINATE",
            trendReasonsJson = "[\"CURRENT_WINDOW_UNAVAILABLE\"]",
            trendAlgorithmVersion = "m8d-d1-load-v1"
        )

        dao.upsertWindow(lowQuality)
        assertEquals(lowQuality, dao.observeLatestWindow(sessionId).first())

        val recomputed = lowQuality.copy(
            coverage = 0.85,
            quality = "SUFFICIENT",
            qualityReasonsJson = "[]",
            rmssdMillis = 45.0,
            lnRmssd = 3.8,
            sdnnMillis = 52.0,
            currentLoadScore = 27.0,
            trend = "BASELINE_RANGE",
            trendReasonsJson = "[]"
        )
        dao.upsertWindow(recomputed)
        assertEquals(listOf(recomputed), dao.getWindows(sessionId, 0, 61_000))
    }

    @Test
    fun packetMapperPreservesRawRrAndOptionalFields() = runBlocking {
        val sessionId = insertSession()
        val packet = HeartRatePacket(
            sessionId = sessionId,
            connectionGeneration = 3,
            sequenceNo = 7,
            receivedAtMillis = 1_500,
            measurement = HeartRateMeasurement(
                heartRateBpm = 73,
                rrSource = RrSource.DEVICE,
                rrRaw = listOf(801, 829, 790),
                energyExpended = 44,
                sensorContact = SensorContactStatus.DETECTED
            )
        )

        database.focusPhysiologyDao().insertSamples(listOf(packet.toSampleEntity()))

        val stored = database.focusPhysiologyDao().getSamplesInWindow(sessionId, 1_000, 1_500).single()
        assertEquals("[801,829,790]", stored.rrRawJson)
        assertEquals(packet, stored.toHeartRatePacket())
    }

    @Test
    fun bpmOnlyPacketKeepsAbsentRrAndNullEnergy() = runBlocking {
        val sessionId = insertSession()
        val packet = HeartRatePacket(
            sessionId, 1, 1, 1_100,
            HeartRateMeasurement(64, RrSource.ABSENT, emptyList(), null, SensorContactStatus.NOT_SUPPORTED)
        )
        database.focusPhysiologyDao().insertSamples(listOf(packet.toSampleEntity()))

        val stored = requireNotNull(database.focusPhysiologyDao().observeLatestSample(sessionId).first())
        assertEquals("[]", stored.rrRawJson)
        assertNull(stored.energyExpended)
        assertEquals(packet, stored.toHeartRatePacket())
    }

    @Test
    fun insufficientWindowKeepsReasonsButNotHrvOrLoadScore() = runBlocking {
        val sessionId = insertSession()
        val window = HrvWindowResult(
            1_000, 61_000, 80.0, 2, 3, 0.25, 1.0 / 3.0,
            HrvWindowQuality.INSUFFICIENT,
            setOf(HrvWindowQualityReason.COVERAGE_TOO_LOW),
            null, null, null, "m8d-d1-v1"
        )
        val evaluation = PhysiologyTrendEvaluation(
            null, null, null, PhysiologicalLoadTrend.INDETERMINATE, null,
            setOf(PhysiologyTrendReason.CURRENT_WINDOW_UNAVAILABLE), "m8d-d1-load-v1"
        )
        database.focusPhysiologyDao().upsertWindow(window.toHrvWindowEntity(sessionId, evaluation))

        val stored = requireNotNull(database.focusPhysiologyDao().observeLatestWindow(sessionId).first())
        assertNull(stored.rmssdMillis)
        assertNull(stored.lnRmssd)
        assertNull(stored.sdnnMillis)
        assertNull(stored.currentLoadScore)
        assertEquals(window, stored.toHrvWindowResult())
        assertEquals(evaluation, stored.toTrendEvaluation())
    }

    @Test
    fun deletingSessionCascadesToAllPhysiologyTables() = runBlocking {
        val sessionId = insertSession()
        val dao = database.focusPhysiologyDao()
        dao.insertSamples(listOf(sample(sessionId, 1, 1, 1_100)))
        dao.insertOpenGap(FocusSensorGapEntity(sessionId = sessionId, startedAt = 1_200,
            endedAt = null, reason = "DISCONNECTED", openMarker = 1))
        dao.upsertWindow(FocusHrvWindowEntity(
            sessionId, 1_000, 61_000, null, 0, 0, 0.0, null,
            "INSUFFICIENT", "[\"NO_RR\"]", null, null, null, "m8d-d1-v1",
            null, null, null, "INDETERMINATE", "[\"CURRENT_WINDOW_UNAVAILABLE\"]",
            "m8d-d1-load-v1"
        ))

        database.openHelper.writableDatabase.execSQL(
            "DELETE FROM focus_sessions WHERE id = ?", arrayOf(sessionId)
        )

        assertTrue(dao.getSamplesInWindow(sessionId, 0, 100_000).isEmpty())
        assertTrue(dao.getGapsOverlapping(sessionId, 0, 100_000).isEmpty())
        assertTrue(dao.getWindows(sessionId, 0, 100_000).isEmpty())
    }

    @Test
    fun windowMapperPreservesLoadScoreAndSeparateVersions() = runBlocking {
        val sessionId = insertSession()
        val window = HrvWindowResult(
            windowStartedAtMillis = 1_000,
            windowEndedAtMillis = 61_000,
            meanHeartRateBpm = 83.0,
            validRrCount = 48,
            totalRrCount = 50,
            coverage = 0.88,
            rejectionRatio = 0.04,
            quality = HrvWindowQuality.SUFFICIENT,
            qualityReasons = emptySet(),
            rmssdMillis = 44.0,
            lnRmssd = 3.78,
            sdnnMillis = 50.0,
            algorithmVersion = "m8d-d1-v1"
        )
        val trend = PhysiologyTrendEvaluation(
            baselineMeanHeartRateBpm = 75.0,
            baselineLnRmssd = 4.02,
            currentLoadScore = 32.0,
            trend = PhysiologicalLoadTrend.ELEVATED_SINGLE_WINDOW,
            restSuggestion = null,
            reasons = setOf(PhysiologyTrendReason.NON_CONSECUTIVE_ELEVATION),
            algorithmVersion = "m8d-d1-load-v1"
        )

        database.focusPhysiologyDao().upsertWindow(
            window.toHrvWindowEntity(sessionId, trend)
        )

        val stored = requireNotNull(database.focusPhysiologyDao().observeLatestWindow(sessionId).first())
        assertEquals(window, stored.toHrvWindowResult())
        assertEquals(trend, stored.toTrendEvaluation())
        assertEquals("[\"NON_CONSECUTIVE_ELEVATION\"]", stored.trendReasonsJson)
    }

    @Test
    fun suggestionLifecycleQueriesAreOrderedRecoverableAndIdempotent() = runBlocking {
        val sessionId = insertSession()
        val dao = database.focusPhysiologyDao()
        dao.upsertWindow(suggestionWindow(sessionId, 61_000, durationMinutes = 3))
        dao.upsertWindow(suggestionWindow(sessionId, 91_000, durationMinutes = 5))

        assertEquals(91_000L, dao.getLatestPendingSuggestion(sessionId)?.windowEndedAt)
        assertEquals(2, dao.observeSuggestionHistory(sessionId).first().size)
        assertEquals(
            dao.observeSuggestionHistory(sessionId).first(),
            dao.getSuggestionHistory(sessionId)
        )
        assertEquals(
            1,
            dao.updatePendingSuggestionStatus(
                sessionId = sessionId,
                windowEndedAt = 91_000,
                status = FocusRestSuggestionStatus.IGNORED.name,
                respondedAt = 92_000
            )
        )
        assertEquals(
            0,
            dao.updatePendingSuggestionStatus(
                sessionId = sessionId,
                windowEndedAt = 91_000,
                status = FocusRestSuggestionStatus.ACCEPTED.name,
                respondedAt = 93_000
            )
        )

        assertEquals(61_000L, dao.getLatestPendingSuggestion(sessionId)?.windowEndedAt)
        val history = dao.observeSuggestionHistory(sessionId).first()
        assertEquals(
            listOf(FocusRestSuggestionStatus.PENDING.name, FocusRestSuggestionStatus.IGNORED.name),
            history.map { it.suggestionStatus }
        )
        assertEquals(92_000L, history.last().suggestionRespondedAt)
    }

    private suspend fun insertSession(): Long = database.focusSessionDao().insertSession(
        FocusSessionEntity(
            planId = null,
            planTitleSnapshot = "Read",
            mainTagId = null,
            mainTagNameSnapshot = "Study",
            plannedStartAt = null,
            targetDurationSec = 1_500,
            startedAt = 1_000,
            endedAt = null,
            status = "FOCUSING",
            result = null,
            activeSlot = 1,
            createdAt = 1_000,
            updatedAt = 1_000
        )
    )

    private fun sample(
        sessionId: Long,
        generation: Long,
        sequence: Long,
        receivedAt: Long
    ) = FocusSensorSampleEntity(
        sessionId = sessionId,
        connectionGeneration = generation,
        sequenceNo = sequence,
        receivedAt = receivedAt,
        heartRateBpm = 72,
        rrSource = "DEVICE",
        rrRawJson = "[800,820]",
        energyExpended = null,
        sensorContact = "DETECTED"
    )

    private fun suggestionWindow(
        sessionId: Long,
        endedAt: Long,
        durationMinutes: Int
    ) = FocusHrvWindowEntity(
        sessionId = sessionId,
        windowStartedAt = endedAt - 60_000,
        windowEndedAt = endedAt,
        meanHeartRateBpm = 80.0,
        validRrCount = 60,
        totalRrCount = 60,
        coverage = 1.0,
        rejectionRatio = 0.0,
        quality = "SUFFICIENT",
        qualityReasonsJson = "[]",
        rmssdMillis = 30.0,
        lnRmssd = 3.4,
        sdnnMillis = 40.0,
        hrvAlgorithmVersion = "hrv-v1",
        baselineMeanHeartRateBpm = 70.0,
        baselineLnRmssd = 3.7,
        currentLoadScore = 50.0,
        trend = "SUSTAINED_ELEVATION",
        trendReasonsJson = "[]",
        trendAlgorithmVersion = "load-v1",
        suggestionDurationMinutes = durationMinutes,
        suggestionGeneratedAt = endedAt,
        suggestionStatus = FocusRestSuggestionStatus.PENDING.name,
        suggestionRespondedAt = null
    )
}
