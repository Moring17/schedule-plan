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
            lastNightSleep = nightSleep(today),
            dataDay = today.toEpochDay()
        )
        val history = listOf(
            daily(today.minusDays(1), steps = 6000, sleep = 420, resting = 57),
            daily(today.minusDays(2), steps = 8000, sleep = 450, resting = 60)
        )

        val text = HealthContextRenderer.render(snapshot, history, today)

        assertTrue(text!!.contains("今日（9月3日）：步数 6500"))
        assertTrue(text.contains("昨晚睡眠：7小时10分"))
        assertTrue(text.contains("近7天（2天有记录）：日均步数 7000（2天有效）；平均睡眠 7小时15分（2晚有效）；平均静息心率 58（2天有效）"))
    }

    @Test
    fun `render skips stale snapshot and empty history`() {
        val today = LocalDate.of(2026, 9, 3)
        val stale = GbHealthSnapshot(dataDay = today.minusDays(3).toEpochDay())

        assertTrue(HealthContextRenderer.render(stale, emptyList(), today).isNullOrBlank())
    }

    @Test
    fun `yesterday snapshot is never described as today`() {
        val today = LocalDate.of(2026, 9, 3)
        val text = HealthContextRenderer.render(
            GbHealthSnapshot(steps = 6000, dataDay = today.minusDays(1).toEpochDay()),
            emptyList(), today
        )!!
        assertTrue(text.contains("9月2日"))
        org.junit.Assert.assertFalse(text.lineSequence().any { it.startsWith("- 今日（") })
    }

    @Test
    fun `history outside previous seven calendar days is excluded`() {
        val today = LocalDate.of(2026, 9, 3)
        assertTrue(HealthContextRenderer.render(
            null, listOf(daily(today.minusDays(8), 8000, 420, 58)), today
        ).isNullOrBlank())
    }

    @Test
    fun `future snapshot is excluded`() {
        val today = LocalDate.of(2026, 9, 3)
        assertTrue(HealthContextRenderer.render(
            GbHealthSnapshot(steps = 6000, dataDay = today.plusDays(1).toEpochDay()),
            emptyList(), today
        ).isNullOrBlank())
    }

    @Test
    fun `partial history reports metric sample counts without averaging missing steps as zero`() {
        val today = LocalDate.of(2026, 9, 3)
        val text = HealthContextRenderer.render(null, listOf(
            daily(today.minusDays(1), 0, 420, 58),
            daily(today.minusDays(2), 8000, 0, 0)
        ), today)!!
        assertTrue(text.contains("日均步数 8000（1天有效）"))
        assertTrue(text.contains("平均睡眠 7小时0分（1晚有效）"))
        assertTrue(text.contains("平均静息心率 58（1天有效）"))
    }

    @Test
    fun `sleep date follows wake date rather than daytime snapshot date`() {
        val today = LocalDate.of(2026, 9, 3)
        val text = HealthContextRenderer.render(
            GbHealthSnapshot(dataDay = today.toEpochDay(), lastNightSleep = nightSleep(today.minusDays(1))),
            emptyList(), today
        )!!
        assertTrue(text.contains("9月1日晚睡眠：7小时10分"))
        org.junit.Assert.assertFalse(text.contains("昨晚睡眠"))
    }

    @Test
    fun `seven day window includes boundary and excludes unfinished and future days`() {
        val today = LocalDate.of(2026, 9, 3)
        val text = HealthContextRenderer.render(null, listOf(
            daily(today, 100, 0, 0),
            daily(today.plusDays(1), 100, 0, 0),
            daily(today.minusDays(7), 7000, 420, 58),
            daily(today.minusDays(8), 100, 0, 0)
        ), today)!!
        assertTrue(text.contains("日均步数 7000（1天有效）"))
    }

    @Test
    fun `empty snapshot marks missing metrics rather than zero`() {
        val today = LocalDate.of(2026, 9, 3)
        val text = HealthContextRenderer.render(GbHealthSnapshot(dataDay = today.toEpochDay()), emptyList(), today)!!
        assertTrue(text.contains("步数 缺测"))
        assertTrue(text.contains("压力 缺测"))
        org.junit.Assert.assertFalse(text.contains("步数 0"))
    }

    @Test
    fun `direct prompt includes shared summary without adding conflicting snapshot block`() {
        val today = LocalDate.of(2026, 9, 3)
        val snapshot = GbHealthSnapshot(steps = 6500, dataDay = today.toEpochDay())
        val summary = HealthContextRenderer.render(snapshot, emptyList(), today)!!
        val prompt = com.scheduleplan.data.ai.OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null, memories = emptyList(),
            whispers = emptyList(), hers = emptyList(), plans = emptyList(),
            health = snapshot.copy(steps = 9999), today = "09-03", healthSummary = summary
        )
        assertTrue(prompt.contains(summary))
        org.junit.Assert.assertFalse(prompt.contains("9999"))
        org.junit.Assert.assertFalse(prompt.contains("【健康】"))
    }
    private fun nightSleep(wakeDate: LocalDate): GbSleepSession {
        val zone = java.time.ZoneId.systemDefault()
        return GbSleepSession(
            startTs = wakeDate.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli(),
            endTs = wakeDate.atTime(6, 10).atZone(zone).toInstant().toEpochMilli(),
            totalMin = 430, deepMin = 120, lightMin = 240, remMin = 70, awakeMin = 0
        )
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
