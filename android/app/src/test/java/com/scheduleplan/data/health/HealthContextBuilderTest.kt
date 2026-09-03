package com.scheduleplan.data.health

import com.scheduleplan.data.local.entity.GbHealthDailyEntity
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthContextBuilderTest {

    @Test
    fun `render includes today sleep and seven day summary`() {
        val today = LocalDate.of(2026, 9, 3)
        val snapshot = GbHealthSnapshot(
            steps = 6500,
            hrResting = 58,
            spo2 = 98,
            stress = 25,
            lastNightSleep = GbSleepSession(0, 1, 430, 120, 240, 70, 0),
            dataDay = today.toEpochDay()
        )
        val history = listOf(
            daily(today.minusDays(1), steps = 6000, sleep = 420, resting = 57),
            daily(today.minusDays(2), steps = 8000, sleep = 450, resting = 60)
        )

        val text = HealthContextRenderer.render(snapshot, history, today)

        assertTrue(text!!.contains("今日（9月3日）：步数 6500"))
        assertTrue(text.contains("昨晚睡眠：7小时10分"))
        assertTrue(text.contains("近2天：日均步数 7000；平均睡眠 7小时15分；平均静息心率 58"))
    }

    @Test
    fun `render skips stale snapshot and empty history`() {
        val today = LocalDate.of(2026, 9, 3)
        val stale = GbHealthSnapshot(dataDay = today.minusDays(3).toEpochDay())

        assertTrue(HealthContextRenderer.render(stale, emptyList(), today).isNullOrBlank())
    }

    private fun daily(day: LocalDate, steps: Int, sleep: Int, resting: Int) = GbHealthDailyEntity(
        epochDay = day.toEpochDay(),
        steps = steps,
        calories = null,
        hrResting = resting,
        hrAvg = null,
        hrMax = null,
        spo2Avg = null,
        stressAvg = null,
        sleepTotalMin = sleep,
        sleepDeepMin = null,
        sleepLightMin = null,
        sleepRemMin = null,
        sleepStartTs = null,
        sleepEndTs = null,
        updatedAt = 0L
    )
}
