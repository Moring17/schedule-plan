package com.scheduleplan.domain.focus.physiology

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HrvWindowCalculatorTest {
    @Test
    fun `qualified device rr window returns time domain metrics`() {
        val packets = (1L..30L).map { sequence ->
            packet(
                sequenceNo = sequence,
                receivedAtMillis = sequence * 2_000L,
                heartRateBpm = if (sequence % 2L == 0L) 70 else 60,
                rrRaw = if (sequence % 2L == 0L) 2048 else 1024
            )
        }

        val result = HrvWindowCalculator.calculate(
            range = PhysiologyWindowRange(0, 60_000),
            packets = packets
        )

        assertEquals(HrvWindowQuality.SUFFICIENT, result.quality)
        assertTrue(result.qualityReasons.isEmpty())
        assertEquals(65.0, result.meanHeartRateBpm!!, 0.000_001)
        assertEquals(30, result.validRrCount)
        assertEquals(30, result.totalRrCount)
        assertEquals(0.75, result.coverage, 0.000_001)
        assertEquals(0.0, result.rejectionRatio!!, 0.000_001)
        assertEquals(1_000.0, result.rmssdMillis!!, 0.000_001)
        assertEquals(6.907755278982137, result.lnRmssd!!, 0.000_001)
        assertEquals(508.5476277156078, result.sdnnMillis!!, 0.000_001)
    }

    @Test
    fun `invalid rr timeline is insufficient instead of silently appearing empty`() {
        val packet = packet(
            sequenceNo = 1,
            receivedAtMillis = 1_000,
            heartRateBpm = 60,
            rrRaw = 1024
        )

        val result = HrvWindowCalculator.calculate(
            range = PhysiologyWindowRange(0, 60_000),
            packets = listOf(packet, packet.copy(receivedAtMillis = 2_000))
        )

        assertEquals(HrvWindowQuality.INSUFFICIENT, result.quality)
        assertTrue(HrvWindowQualityReason.INVALID_TIMELINE in result.qualityReasons)
        assertEquals(null, result.rmssdMillis)
        assertEquals(null, result.sdnnMillis)
    }

    @Test
    fun `sensor gap crossing a window blocks hrv output without deleting samples`() {
        val packets = (1L..30L).map { sequence ->
            packet(
                sequenceNo = sequence,
                receivedAtMillis = sequence * 2_000L,
                heartRateBpm = 65,
                rrRaw = if (sequence % 2L == 0L) 2048 else 1024
            )
        }

        val result = HrvWindowCalculator.calculate(
            range = PhysiologyWindowRange(0, 60_000),
            packets = packets,
            blocks = listOf(
                PhysiologyWindowBlock(
                    startedAtMillis = 20_000,
                    endedAtMillis = 25_000,
                    reason = HrvWindowQualityReason.SENSOR_GAP
                )
            )
        )

        assertEquals(30, result.totalRrCount)
        assertEquals(HrvWindowQuality.INSUFFICIENT, result.quality)
        assertTrue(HrvWindowQualityReason.SENSOR_GAP in result.qualityReasons)
        assertEquals(null, result.rmssdMillis)
    }

    @Test
    fun `bpm only window keeps mean heart rate but reports no rr`() {
        val packets = (1L..10L).map { sequence ->
            packet(
                sequenceNo = sequence,
                receivedAtMillis = sequence * 5_000L,
                heartRateBpm = if (sequence % 2L == 0L) 70 else 60,
                rrRaw = null
            )
        }

        val result = HrvWindowCalculator.calculate(
            range = PhysiologyWindowRange(0, 60_000),
            packets = packets
        )

        assertEquals(HrvWindowQuality.INSUFFICIENT, result.quality)
        assertTrue(HrvWindowQualityReason.NO_RR in result.qualityReasons)
        assertEquals(65.0, result.meanHeartRateBpm!!, 0.000_001)
        assertEquals(0, result.totalRrCount)
        assertEquals(null, result.rejectionRatio)
        assertEquals(null, result.rmssdMillis)
        assertEquals(null, result.lnRmssd)
        assertEquals(null, result.sdnnMillis)
    }

    @Test
    fun `quality thresholds accept exact boundaries and reject above them`() {
        fun packets(invalidCount: Int): List<HeartRatePacket> =
            (1L..(32L + invalidCount)).map { sequence ->
                packet(
                    sequenceNo = sequence,
                    receivedAtMillis = sequence * 1_400L,
                    heartRateBpm = 65,
                    rrRaw = if (sequence <= 32L) 1344 else 256
                )
            }

        val atBoundary = HrvWindowCalculator.calculate(
            range = PhysiologyWindowRange(0, 60_000),
            packets = packets(invalidCount = 8)
        )
        val aboveRejectionBoundary = HrvWindowCalculator.calculate(
            range = PhysiologyWindowRange(0, 60_000),
            packets = packets(invalidCount = 9)
        )

        assertEquals(HrvWindowQuality.SUFFICIENT, atBoundary.quality)
        assertEquals(0.70, atBoundary.coverage, 0.000_001)
        assertEquals(0.20, atBoundary.rejectionRatio!!, 0.000_001)
        assertEquals(HrvWindowQuality.INSUFFICIENT, aboveRejectionBoundary.quality)
        assertTrue(
            HrvWindowQualityReason.REJECTION_RATIO_TOO_HIGH in
                aboveRejectionBoundary.qualityReasons
        )
        assertEquals(null, aboveRejectionBoundary.rmssdMillis)
    }

    @Test
    fun `rr validity includes 2000 milliseconds and rejects values outside quantized bounds`() {
        val result = HrvWindowCalculator.calculate(
            range = PhysiologyWindowRange(0, 60_000),
            packets = listOf(
                packet(1, 10_000, 65, 307),
                packet(2, 20_000, 65, 308),
                packet(3, 30_000, 65, 2048),
                packet(4, 40_000, 65, 2049)
            )
        )

        assertEquals(4, result.totalRrCount)
        assertEquals(2, result.validRrCount)
        assertEquals(0.5, result.rejectionRatio!!, 0.000_001)
        assertTrue(HrvWindowQualityReason.REJECTION_RATIO_TOO_HIGH in result.qualityReasons)
    }

    @Test
    fun `constant qualified rr has zero rmssd and no logarithm`() {
        val packets = (1L..30L).map { sequence ->
            packet(
                sequenceNo = sequence,
                receivedAtMillis = sequence * 2_000L,
                heartRateBpm = 60,
                rrRaw = 2048
            )
        }

        val result = HrvWindowCalculator.calculate(
            range = PhysiologyWindowRange(0, 60_000),
            packets = packets
        )

        assertEquals(HrvWindowQuality.SUFFICIENT, result.quality)
        assertEquals(0.0, result.rmssdMillis!!, 0.000_001)
        assertEquals(null, result.lnRmssd)
        assertEquals(0.0, result.sdnnMillis!!, 0.000_001)
    }

    @Test
    fun `focus exclusion crossing a window blocks hrv output`() {
        val packets = (1L..30L).map { sequence ->
            packet(
                sequenceNo = sequence,
                receivedAtMillis = sequence * 2_000L,
                heartRateBpm = 65,
                rrRaw = if (sequence % 2L == 0L) 2048 else 1024
            )
        }

        val result = HrvWindowCalculator.calculate(
            range = PhysiologyWindowRange(0, 60_000),
            packets = packets,
            blocks = listOf(
                PhysiologyWindowBlock(
                    startedAtMillis = 30_000,
                    endedAtMillis = null,
                    reason = HrvWindowQualityReason.FOCUS_EXCLUSION
                )
            )
        )

        assertEquals(HrvWindowQuality.INSUFFICIENT, result.quality)
        assertTrue(HrvWindowQualityReason.FOCUS_EXCLUSION in result.qualityReasons)
        assertEquals(null, result.rmssdMillis)
    }

    private fun packet(
        sequenceNo: Long,
        receivedAtMillis: Long,
        heartRateBpm: Int,
        rrRaw: Int?
    ): HeartRatePacket = HeartRatePacket(
        sessionId = 7,
        connectionGeneration = 1,
        sequenceNo = sequenceNo,
        receivedAtMillis = receivedAtMillis,
        measurement = HeartRateMeasurement(
            heartRateBpm = heartRateBpm,
            rrSource = RrSource.DEVICE,
            rrRaw = rrRaw?.let(::listOf).orEmpty(),
            energyExpended = null,
            sensorContact = SensorContactStatus.DETECTED
        )
    )
}
