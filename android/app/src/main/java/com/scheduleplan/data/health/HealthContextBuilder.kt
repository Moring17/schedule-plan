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
        val freshSnapshot = snapshot?.takeIf { today.toEpochDay() - it.dataDay <= 2 }
        // 当天仍在持续累积，均值只取最近七个完整日。
        val completedDays = recent.filter { it.epochDay < today.toEpochDay() }.take(7)
        if (freshSnapshot == null && completedDays.isEmpty()) return null

        return buildString {
            append("【身体】（来自手环，仅作日常参考）\n")
            freshSnapshot?.let { s ->
                append("- 今日（${s.dataDateText()}）：")
                val values = buildList {
                    s.steps.takeIf { it > 0 }?.let { add("步数 $it") }
                    s.hrResting?.let { add("静息心率 $it") }
                    s.hrAvg?.let { add("平均心率 $it") }
                    s.spo2?.let { add("血氧 $it%") }
                    s.stress?.let { add("压力 $it") }
                }
                append(if (values.isEmpty()) "暂无有效日间指标" else values.joinToString("；"))
                append('\n')
                s.lastNightSleep?.let { sleep ->
                    append("- 昨晚睡眠：${sleep.totalMin / 60}小时${sleep.totalMin % 60}分")
                    val phases = buildList {
                        sleep.deepMin.takeIf { it > 0 }?.let { add("深睡 ${it}分") }
                        sleep.lightMin.takeIf { it > 0 }?.let { add("浅睡 ${it}分") }
                        sleep.remMin.takeIf { it > 0 }?.let { add("REM ${it}分") }
                    }
                    if (phases.isNotEmpty()) append("（${phases.joinToString("；")}）")
                    append('\n')
                }
            }
            if (completedDays.isNotEmpty()) {
                val steps = completedDays.map { it.steps }.filter { it > 0 }
                val sleep = completedDays.mapNotNull { it.sleepTotalMin }.filter { it > 0 }
                val restingHr = completedDays.mapNotNull { it.hrResting }.filter { it > 0 }
                val parts = buildList {
                    if (steps.isNotEmpty()) add("日均步数 ${steps.average().toInt()}")
                    if (sleep.isNotEmpty()) {
                        val avg = sleep.average().toInt()
                        add("平均睡眠 ${avg / 60}小时${avg % 60}分")
                    }
                    if (restingHr.isNotEmpty()) add("平均静息心率 ${restingHr.average().toInt()}")
                }
                if (parts.isNotEmpty()) {
                    append("- 近${completedDays.size}天：${parts.joinToString("；")}\n")
                }
            }
        }.trimEnd()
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
