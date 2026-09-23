package com.scheduleplan.domain.focus.physiology

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartRateMeasurementParserTest {
    @Test
    fun `bpm only packet keeps rr absent`() {
        val result = HeartRateMeasurementParser.parse(
            byteArrayOf(0x00, 72)
        )

        assertTrue(result is HeartRateMeasurementParseResult.Parsed)
        val measurement = (result as HeartRateMeasurementParseResult.Parsed).measurement
        assertEquals(72, measurement.heartRateBpm)
        assertEquals(RrSource.ABSENT, measurement.rrSource)
        assertTrue(measurement.rrRaw.isEmpty())
    }

    @Test
    fun `sixteen bit heart rate is little endian`() {
        val result = HeartRateMeasurementParser.parse(
            byteArrayOf(0x01, 0x2C, 0x01)
        )

        assertTrue(result is HeartRateMeasurementParseResult.Parsed)
        val measurement = (result as HeartRateMeasurementParseResult.Parsed).measurement
        assertEquals(300, measurement.heartRateBpm)
    }

    @Test
    fun `flags advance through contact energy and every device rr`() {
        val result = HeartRateMeasurementParser.parse(
            byteArrayOf(
                0x1E,
                60,
                0x34,
                0x12,
                0x00,
                0x04,
                0x00,
                0x02
            )
        )

        assertTrue(result is HeartRateMeasurementParseResult.Parsed)
        val measurement = (result as HeartRateMeasurementParseResult.Parsed).measurement
        assertEquals(60, measurement.heartRateBpm)
        assertEquals(SensorContactStatus.DETECTED, measurement.sensorContact)
        assertEquals(0x1234, measurement.energyExpended)
        assertEquals(RrSource.DEVICE, measurement.rrSource)
        assertEquals(listOf(1024, 512), measurement.rrRaw)
    }

    @Test
    fun `packet without optional flags rejects trailing data`() {
        val result = HeartRateMeasurementParser.parse(
            byteArrayOf(0x00, 72, 0x55)
        )

        assertEquals(
            HeartRateMeasurementParseResult.Malformed(
                HeartRateMeasurementMalformedReason.UNEXPECTED_TRAILING_DATA
            ),
            result
        )
    }

    @Test
    fun `truncated packets never return partial measurements`() {
        val cases = listOf(
            byteArrayOf() to HeartRateMeasurementMalformedReason.EMPTY_PACKET,
            byteArrayOf(0x00) to HeartRateMeasurementMalformedReason.HEART_RATE_TRUNCATED,
            byteArrayOf(0x01, 0x2C) to
                HeartRateMeasurementMalformedReason.HEART_RATE_TRUNCATED,
            byteArrayOf(0x08, 72, 0x34) to
                HeartRateMeasurementMalformedReason.ENERGY_EXPENDED_TRUNCATED,
            byteArrayOf(0x10, 72, 0x00) to
                HeartRateMeasurementMalformedReason.RR_INTERVAL_TRUNCATED
        )

        val actual = cases.map { (packet, _) ->
            (HeartRateMeasurementParser.parse(packet) as HeartRateMeasurementParseResult.Malformed)
                .reason
        }

        assertEquals(cases.map { it.second }, actual)
    }

    @Test
    fun `rfu flags are ignored and supported contact can be not detected`() {
        val result = HeartRateMeasurementParser.parse(
            byteArrayOf(0xE4.toByte(), 72)
        )

        assertTrue(result is HeartRateMeasurementParseResult.Parsed)
        val measurement = (result as HeartRateMeasurementParseResult.Parsed).measurement
        assertEquals(72, measurement.heartRateBpm)
        assertEquals(SensorContactStatus.NOT_DETECTED, measurement.sensorContact)
    }
}
