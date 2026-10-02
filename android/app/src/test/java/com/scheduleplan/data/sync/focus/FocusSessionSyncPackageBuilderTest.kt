package com.scheduleplan.data.sync.focus

import com.scheduleplan.domain.focus.*
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class FocusSessionSyncPackageBuilderTest {
    @Test fun manifestShapeAndVersionsMatchAllE2ContractFixtures() {
        val session = FocusSession(42, null, "合成", null, "", null, 1500, 0, 1_500_000,
            FocusSessionStatus.COMPLETED, FocusSessionResult.COMPLETED, 0, 1_500_000)
        val actual = JsonParser.parseString(FocusSessionSyncPackageBuilder().build(
            "018f0000-0000-7000-8000-000000000001",
            FocusSyncFacts(FocusSessionSnapshot(session, emptyList()))).manifestBody).asJsonObject
        val fixtures = javaClass.getResourceAsStream("/focus_manifests.json")!!.bufferedReader().use {
            JsonParser.parseReader(it).asJsonArray
        }
        assertEquals(setOf("NONE", "BPM_ONLY", "RR_VALID", "RR_INSUFFICIENT"), fixtures.map {
            it.asJsonObject["physiologySummary"].asJsonObject["capability"].asString }.toSet())
        fixtures.forEach { fixture ->
            val expected = fixture.asJsonObject
            assertEquals(expected.keySet(), actual.keySet())
            for (section in listOf("analysisVersions", "session", "behavior", "physiologySummary", "expectedRecords")) {
                assertEquals(section, expected[section].asJsonObject.keySet(), actual[section].asJsonObject.keySet())
            }
            assertEquals(expected["analysisVersions"], actual["analysisVersions"])
        }
    }
    @Test fun bpmOnlyAndInsufficientRrNeverManufactureHrvValues() {
        val session = FocusSession(42, null, "合成", null, "", null, 1500, 0, 1_500_000,
            FocusSessionStatus.ENDED, FocusSessionResult.ENDED_EARLY, 0, 1_500_000)
        for ((hasRr, expected) in listOf(false to "BPM_ONLY", true to "RR_INSUFFICIENT")) {
            val prepared = FocusSessionSyncPackageBuilder().build("018f0000-0000-7000-8000-000000000001",
                FocusSyncFacts(FocusSessionSnapshot(session, emptyList()), sensorPacketCount = 1, hasDeviceRr = hasRr))
            val physiology = JsonParser.parseString(prepared.manifestBody).asJsonObject["physiologySummary"].asJsonObject
            assertEquals(expected, physiology["capability"].asString)
            assertTrue(physiology["latestRmssdMillis"].isJsonNull)
            assertTrue(physiology["latestSdnnMillis"].isJsonNull)
        }
    }
    @Test fun rejectsActiveSession() {
        val session = FocusSession(42, null, "合成", null, "", null, 1500, 0, null,
            FocusSessionStatus.FOCUSING, null, 0, 0)
        assertThrows(IllegalArgumentException::class.java) {
            FocusSessionSyncPackageBuilder().build("018f0000-0000-7000-8000-000000000001",
                FocusSyncFacts(FocusSessionSnapshot(session, emptyList())))
        }
    }
    @Test fun rawDisabledKeepsValidRrCapabilityAndCountsWithoutCreatingRawPayload() {
        val session = FocusSession(42, null, "合成", null, "", null, 1500, 0, 1_500_000,
            FocusSessionStatus.COMPLETED, FocusSessionResult.COMPLETED, 0, 1_500_000)
        val window = HrvWindowRecord("1970-01-01T00:00:00.000Z", "1970-01-01T00:01:00.000Z",
            76.0, 60, 60, 1.0, 0.0, "SUFFICIENT", emptyList(), 28.1, 3.3358, 31.2,
            "m8d-d1-v1", 76.0, 3.33, 0.0, "BASELINE_RANGE", emptyList(), "m8d-d1-load-v1")
        val prepared = FocusSessionSyncPackageBuilder().build(
            "018f0000-0000-7000-8000-000000000001",
            FocusSyncFacts(FocusSessionSnapshot(session, emptyList()), sensorPacketCount = 60,
                hasDeviceRr = true, windows = listOf(window)))
        val physiology = JsonParser.parseString(prepared.manifestBody).asJsonObject["physiologySummary"].asJsonObject
        assertEquals("RR_VALID", physiology["capability"].asString)
        assertEquals(31.2, physiology["latestSdnnMillis"].asDouble, 0.0)
        assertEquals(0.0, physiology["latestLoadScore"].asDouble, 0.0)
        assertEquals(60, prepared.expected[FocusDataType.SENSOR_PACKETS])
        assertFalse(prepared.chunks.any { it.dataType == FocusDataType.SENSOR_PACKETS })
    }
    @Test fun endedSessionWithoutSensorPreservesNullAndUsesNoLocalForeignIds() {
        val session = FocusSession(42, 8, "合成", 9, "学习", null, 1500, 0, 1_500_000,
            FocusSessionStatus.COMPLETED, FocusSessionResult.COMPLETED, 0, 1_500_000)
        val prepared = FocusSessionSyncPackageBuilder().build(
            "018f0000-0000-7000-8000-000000000001",
            FocusSyncFacts(FocusSessionSnapshot(session, emptyList())))
        val manifest = JsonParser.parseString(prepared.manifestBody).asJsonObject
        assertEquals("NONE", manifest["physiologySummary"].asJsonObject["capability"].asString)
        assertTrue(manifest["session"].asJsonObject["planServerId"].isJsonNull)
        assertTrue(manifest["physiologySummary"].asJsonObject["latestRmssdMillis"].isJsonNull)
        assertEquals(100.0, manifest["behavior"].asJsonObject["totalScore"].asDouble, 0.0)
        assertEquals("1970-01-01T00:25:00.000Z", prepared.clientUpdatedAt)
    }
}
