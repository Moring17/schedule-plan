package com.scheduleplan.data.sync.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class FocusSyncCodecTest {
    @Test fun boundsIncludeTheWholeUtf8EnvelopeAndNeverExceed250Records() {
        val packet = SensorPacketRecord(1, 0, "2026-09-30T02:01:00.123Z", 76,
            "DEVICE", listOf(800, 820), null, "DETECTED")
        val chunks = FocusSyncCodec.chunks("018f0000-0000-7000-8000-000000000001",
            "2026-09-30T02:25:00.000Z", FocusDataType.SENSOR_PACKETS, (0..500).map { packet.copy(sequenceNo = it.toLong()) })
        assertEquals(listOf(250, 250, 1), chunks.map { it.recordCount })
        assertTrue(chunks.all { it.body.toByteArray(Charsets.UTF_8).size <= 128 * 1024 })
        val reduced = FocusSyncCodec.chunks("018f0000-0000-7000-8000-000000000001",
            "2026-09-30T02:25:00.000Z", FocusDataType.SENSOR_PACKETS, List(10) { packet }, 1024)
        assertTrue(reduced.all { it.body.toByteArray(Charsets.UTF_8).size <= 1024 })
        assertTrue(reduced.size > 1)
    }
    @Test fun oversizedSingleRecordAndNonFiniteValuesAreRejected() {
        val packet = SensorPacketRecord(1, 0, "2026-09-30T02:01:00.123Z", 76,
            "DEVICE", List(30_000) { 65535 }, null, "DETECTED")
        assertThrows(FocusSyncFailure::class.java) {
            FocusSyncCodec.chunks("018f0000-0000-7000-8000-000000000001",
                "2026-09-30T02:25:00.000Z", FocusDataType.SENSOR_PACKETS, listOf(packet))
        }
        assertThrows(IllegalArgumentException::class.java) { FocusSyncCodec.json(Double.NaN) }
    }
    @Test fun unicodeAndExponentEncodingRemainDeterministic() {
        assertEquals("\"学习\\n\u2028\"", FocusSyncCodec.json("学习\n\u2028"))
        assertEquals("1.0E-5", FocusSyncCodec.json(0.00001))
        assertEquals("null", FocusSyncCodec.json(null))
    }
    @Test fun sensorPacketUsesBackendGoldenDigestAndExplicitNull() {
        val packet = SensorPacketRecord(1, 0, "2026-09-30T02:01:00.123Z", 76,
            "DEVICE", listOf(800, 820), null, "DETECTED")
        val chunks = FocusSyncCodec.chunks(
            "018f0000-0000-7000-8000-000000000001", "2026-09-30T02:25:00.000Z",
            FocusDataType.SENSOR_PACKETS, listOf(packet))
        assertEquals("8139dd91f71480bf6e646259c635b4ba08d2a9b760631397b5f979c34da1549a",
            chunks.single().recordsSha256)
        assertEquals("[{\"connectionGeneration\":1,\"sequenceNo\":0,\"receivedAt\":\"2026-09-30T02:01:00.123Z\",\"heartRateBpm\":76,\"rrSource\":\"DEVICE\",\"rrRaw1024\":[800,820],\"energyExpended\":null,\"sensorContact\":\"DETECTED\"}]",
            chunks.single().recordsJson)
    }
}
