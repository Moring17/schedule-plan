package com.scheduleplan.data.health

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GbSnapshotAssemblyTest {
    private val today = LocalDate.of(2026, 9, 6)
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun sample(day: LocalDate, hr: Int? = null, spo2: Int? = null, stress: Int? = null) =
        activityReading(day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli(), hr, spo2, stress)

    @Test
    fun `resting heart rate zero is missing`() {
        assertNull(validRestingHeartRate(0))
        assertNull(validRestingHeartRate(null))
        assertEquals(58, validRestingHeartRate(58))
    }
    @Test
    fun `activity sentinel zero is missing while valid simultaneous heart rate survives`() {
        val reading = sample(today, hr = 65, spo2 = 0, stress = 0)
        assertEquals(65, reading.heartRate)
        assertNull(reading.spo2)
        assertNull(reading.stress)
    }

    @Test
    fun `today summary never borrows yesterday oxygen or stress`() {
        val snapshot = assembleDailySnapshot(
            listOf(GbHealthSnapshot(hrAvg = 65, dataDay = today.toEpochDay())),
            listOf(sample(today.minusDays(1), spo2 = 98, stress = 30)), today, zone
        )
        assertEquals(today.toEpochDay(), snapshot.dataDay)
        assertEquals(65, snapshot.hrAvg)
        assertNull(snapshot.spo2)
        assertNull(snapshot.stress)
    }

    @Test
    fun `today activity replaces all yesterday summary fields`() {
        val snapshot = assembleDailySnapshot(
            listOf(GbHealthSnapshot(steps = 8000, hrAvg = 58, stress = 30, dataDay = today.minusDays(1).toEpochDay())),
            listOf(sample(today, hr = 70)), today, zone
        )
        assertEquals(today.toEpochDay(), snapshot.dataDay)
        assertEquals(70, snapshot.hrAvg)
        assertEquals(0, snapshot.steps)
        assertNull(snapshot.stress)
    }

    @Test
    fun `same day summary wins and valid summary zero pressure is preserved`() {
        val snapshot = assembleDailySnapshot(
            listOf(GbHealthSnapshot(hrAvg = 65, stress = 0, dataDay = today.toEpochDay())),
            listOf(sample(today, hr = 80, spo2 = 98, stress = 20)), today, zone
        )
        assertEquals(65, snapshot.hrAvg)
        assertEquals(98, snapshot.spo2)
        assertEquals(0, snapshot.stress)
    }

    @Test
    fun `empty today keeps previous day explicitly dated and ignores future activity`() {
        val yesterday = today.minusDays(1)
        val snapshot = assembleDailySnapshot(
            listOf(GbHealthSnapshot(steps = 8000, dataDay = yesterday.toEpochDay())),
            listOf(sample(today), sample(today.plusDays(1), hr = 70)), today, zone
        )
        assertEquals(yesterday.toEpochDay(), snapshot.dataDay)
        assertEquals(8000, snapshot.steps)
    }
}
