package com.scheduleplan.data.local

import com.scheduleplan.data.local.FocusPhysiologyMapper.toHeartRatePacket
import com.scheduleplan.data.local.FocusPhysiologyMapper.toHrvWindowEntity
import com.scheduleplan.data.local.FocusPhysiologyMapper.toHrvWindowResult
import com.scheduleplan.data.local.FocusPhysiologyMapper.toSampleEntity
import com.scheduleplan.data.local.FocusPhysiologyMapper.toSuggestionRecord
import com.scheduleplan.data.local.FocusPhysiologyMapper.toTrendEvaluation
import com.scheduleplan.domain.focus.physiology.HeartRateMeasurement
import com.scheduleplan.domain.focus.physiology.HeartRatePacket
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import com.scheduleplan.domain.focus.physiology.HrvWindowResult
import com.scheduleplan.domain.focus.physiology.PhysiologicalLoadTrend
import com.scheduleplan.domain.focus.physiology.FocusRestSuggestion
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendEvaluation
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendReason
import com.scheduleplan.domain.focus.physiology.RrSource
import com.scheduleplan.domain.focus.physiology.SensorContactStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FocusPhysiologyMapperTest {
    @Test
    fun devicePacketKeepsRrOrderThroughJson() {
        val packet = HeartRatePacket(
            4, 2, 9, 1_500,
            HeartRateMeasurement(73, RrSource.DEVICE, listOf(801, 829, 790), 44,
                SensorContactStatus.DETECTED)
        )

        val row = packet.toSampleEntity()

        assertEquals("[801,829,790]", row.rrRawJson)
        assertEquals(packet, row.toHeartRatePacket())
        assertThrows(IllegalArgumentException::class.java) {
            row.copy(rrRawJson = "[\"bad\"]").toHeartRatePacket()
        }
        assertThrows(IllegalArgumentException::class.java) {
            row.copy(sensorContact = "UNKNOWN_CONTACT").toHeartRatePacket()
        }
    }

    @Test
    fun windowKeepsLoadScoreAndIndependentAlgorithmVersions() {
        val window = HrvWindowResult(
            1_000, 61_000, 83.0, 48, 50, 0.88, 0.04,
            HrvWindowQuality.SUFFICIENT, emptySet(), 44.0, 3.78, 50.0,
            "m8d-d1-v1"
        )
        val evaluation = PhysiologyTrendEvaluation(
            75.0, 4.02, 32.0, PhysiologicalLoadTrend.ELEVATED_SINGLE_WINDOW,
            FocusRestSuggestion(durationMinutes = 3, generatedAtMillis = 61_000),
            setOf(PhysiologyTrendReason.NON_CONSECUTIVE_ELEVATION),
            "m8d-d1-load-v1"
        )

        val row = window.toHrvWindowEntity(4, evaluation)

        assertEquals(window, row.toHrvWindowResult())
        assertEquals(evaluation, row.toTrendEvaluation())
        assertEquals(3, row.toSuggestionRecord()?.durationMinutes)
        assertEquals(61_000L, row.toSuggestionRecord()?.generatedAtMillis)
        assertEquals("[\"NON_CONSECUTIVE_ELEVATION\"]", row.trendReasonsJson)
    }
}
