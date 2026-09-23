package com.scheduleplan.domain.focus.physiology

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RrTimelineTest {
    @Test
    fun `multiple rr values are backfilled from packet receive time in device order`() {
        val packet = HeartRatePacket(
            sessionId = 7,
            connectionGeneration = 2,
            sequenceNo = 11,
            receivedAtMillis = 10_000,
            measurement = HeartRateMeasurement(
                heartRateBpm = 72,
                rrSource = RrSource.DEVICE,
                rrRaw = listOf(1024, 512),
                energyExpended = null,
                sensorContact = SensorContactStatus.DETECTED
            )
        )

        val result = RrTimeline.build(listOf(packet))

        assertTrue(result is RrTimelineResult.Built)
        val intervals = (result as RrTimelineResult.Built).intervals
        assertEquals(listOf(1024, 512), intervals.map { it.raw })
        assertEquals(listOf(9_500.0, 10_000.0), intervals.map { it.endedAtMillis })
        assertEquals(listOf(0, 1), intervals.map { it.indexInPacket })
    }

    @Test
    fun `duplicate packet sequence in one connection is rejected`() {
        val packet = packet(sequenceNo = 3, receivedAtMillis = 1_000)

        val result = RrTimeline.build(
            listOf(packet, packet.copy(receivedAtMillis = 2_000))
        )

        assertEquals(
            RrTimelineResult.Invalid(RrTimelineInvalidReason.DUPLICATE_PACKET),
            result
        )
    }

    @Test
    fun `packet input order does not change the reconstructed timeline`() {
        val result = RrTimeline.build(
            listOf(
                packet(sequenceNo = 2, receivedAtMillis = 2_000),
                packet(sequenceNo = 1, receivedAtMillis = 1_000)
            )
        )

        assertTrue(result is RrTimelineResult.Built)
        val intervals = (result as RrTimelineResult.Built).intervals
        assertEquals(listOf(1L, 2L), intervals.map { it.sequenceNo })
        assertEquals(listOf(1_000.0, 2_000.0), intervals.map { it.endedAtMillis })
    }

    @Test
    fun `candidate windows use session start with sixty second size and thirty second step`() {
        val windows = RrTimeline.candidateWindows(
            sessionStartedAtMillis = 1_000,
            throughMillis = 121_000
        )

        assertEquals(
            listOf(
                PhysiologyWindowRange(1_000, 61_000),
                PhysiologyWindowRange(31_000, 91_000),
                PhysiologyWindowRange(61_000, 121_000)
            ),
            windows
        )
    }

    private fun packet(sequenceNo: Long, receivedAtMillis: Long): HeartRatePacket =
        HeartRatePacket(
            sessionId = 7,
            connectionGeneration = 2,
            sequenceNo = sequenceNo,
            receivedAtMillis = receivedAtMillis,
            measurement = HeartRateMeasurement(
                heartRateBpm = 72,
                rrSource = RrSource.DEVICE,
                rrRaw = listOf(1024),
                energyExpended = null,
                sensorContact = SensorContactStatus.DETECTED
            )
        )
}
