package com.scheduleplan.data.health

import com.scheduleplan.data.local.dao.GbHealthDailyDao
import com.scheduleplan.data.local.entity.GbHealthDailyEntity
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 为在线与离线对话生成同一份健康上下文。健康数据只来自本机 Gadgetbridge 快照与 Room，
 * 不把原始采样点上传；内容是日常参考，不作医学判断。
 */
object HealthContextRenderer {

    fun render(
        snapshot: GbHealthSnapshot?,
        recent: List<GbHealthDailyEntity>,
        today: LocalDate = LocalDate.now()
    ): String? {
        val epochDay = today.toEpochDay()
        val freshSnapshot = snapshot?.takeIf { epochDay - it.dataDay in 0..2 }
        val completedDays = recent.filter { it.epochDay in (epochDay - 7) until epochDay }
            .distinctBy { it.epochDay }.sortedByDescending { it.epochDay }
        val lines = mutableListOf<String>()
        freshSnapshot?.let { s ->
            val dateLabel = if (s.dataDay == epochDay) "今日" else "最近数据，未更新至今日"
            val values = buildList {
                add("步数 ${s.steps.takeIf { it > 0 } ?: "缺测"}")
                s.calories?.takeIf { it >= 0 }?.let { add("卡路里 $it kcal") }
                add("静息心率 ${s.hrResting?.takeIf { it > 0 } ?: "缺测"}")
                add("平均心率 ${s.hrAvg?.takeIf { it > 0 } ?: "缺测"}")
                s.hrMax?.takeIf { it > 0 }?.let { add("最高心率 $it") }
                add(s.spo2?.takeIf { it in 50..100 }?.let { "血氧 $it%" } ?: "血氧缺测")
                add("压力 ${s.stress?.takeIf { it in 0..100 } ?: "缺测"}")
            }
            lines.add("- $dateLabel（${s.dataDateText()}）：${values.joinToString("；")}")
        }
        // 睡眠有独立的起止日期，不能跟着日间快照一律标为“昨晚”。
        snapshot?.lastNightSleep?.takeIf { it.totalMin > 0 && it.endTs > it.startTs }?.let { sleep ->
            val zone = java.time.ZoneId.systemDefault()
            val start = java.time.Instant.ofEpochMilli(sleep.startTs).atZone(zone)
            val end = java.time.Instant.ofEpochMilli(sleep.endTs).atZone(zone)
            if (epochDay - end.toLocalDate().toEpochDay() in 0..2) {
                val night = end.toLocalDate().minusDays(1)
                val label = if (end.toLocalDate() == today) "昨晚睡眠" else "${night.monthValue}月${night.dayOfMonth}日晚睡眠"
                val clock = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
                val endLabel = if (end.toLocalDate() != start.toLocalDate()) "次日 " else ""
                val phases = buildList {
                    sleep.deepMin.takeIf { it > 0 }?.let { add("深睡 ${it}分") }
                    sleep.lightMin.takeIf { it > 0 }?.let { add("浅睡 ${it}分") }
                    sleep.remMin.takeIf { it > 0 }?.let { add("REM ${it}分") }
                }
                lines.add("- $label：${sleep.totalMin / 60}小时${sleep.totalMin % 60}分" +
                    "（${start.format(clock)}–$endLabel${end.format(clock)}" +
                    (if (phases.isEmpty()) "" else "；${phases.joinToString("；")}") + "）")
            }
        }
        val steps = completedDays.map { it.steps }.filter { it > 0 }
        val sleep = completedDays.mapNotNull { it.sleepTotalMin }.filter { it > 0 }
        val restingHr = completedDays.mapNotNull { it.hrResting }.filter { it > 0 }
        val parts = buildList {
            if (steps.isNotEmpty()) add("日均步数 ${steps.average().toInt()}（${steps.size}天有效）")
            if (sleep.isNotEmpty()) {
                val avg = sleep.average().toInt()
                add("平均睡眠 ${avg / 60}小时${avg % 60}分（${sleep.size}晚有效）")
            }
            if (restingHr.isNotEmpty()) add("平均静息心率 ${restingHr.average().toInt()}（${restingHr.size}天有效）")
        }
        if (parts.isNotEmpty()) lines.add("- 近7天（${completedDays.size}天有记录）：${parts.joinToString("；")}")
        if (lines.isEmpty()) return null
        return "【身体】（来自手环，仅作日常参考；缺测不按零计算）\n" + lines.joinToString("\n")
    }
}

@Singleton
class HealthContextBuilder @Inject constructor(
    private val preferences: GbHealthPreferences,
    private val dailyDao: GbHealthDailyDao
) {
    suspend fun build(): String? = HealthContextRenderer.render(
        snapshot = preferences.snapshotOnce(),
        // 多取一天以排除当天仍在写入的聚合行，最终由 renderer 截为七个完整日。
        recent = dailyDao.observeRecent(8).first()
    )
}
