package com.scheduleplan.data.ai

import android.content.Context
import com.scheduleplan.data.health.GbHealthPreferences
import com.scheduleplan.data.health.GbHealthSnapshot
import com.scheduleplan.data.remote.dto.UserProfileData
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.data.remote.dto.WhisperItem
import com.scheduleplan.data.repository.AiFeaturesRepository
import com.scheduleplan.data.repository.PlanRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/** 计划块里的一行（纯数据，方便单测）。 */
data class PlanLine(val time: String, val title: String, val status: String)

/**
 * 离线直连的瘦身 system prompt：用 App 本地缓存拼出后端在线时同款结构的精简版。
 * 纯渲染函数独立出来方便单测。
 */
object OfflinePromptRenderer {

    private val HM = DateTimeFormatter.ofPattern("HH:mm")

    private fun offlineNotice(today: String): String =
        "\n\n## 离线模式\n" +
            "- 你只有五个工具可用：list_plans（查今明计划）、create_plan（记计划，用户提到时间就必须填 start_time）、complete_plan（完成计划）、update_plan_time（改时间）、get_health（查手环健康数据）。\n" +
            "- 其余工具都不可用：日历、心情、日记、悄悄话、记忆、心跳等操作现在做不了，用户要记就请他稍后再说，如实说明。\n" +
            "- 今天日期：$today。用户说「明天/后天」时据此换算成 YYYY-MM-DD 再填 start_time。\n" +
            "- 除工具限制外正常对话：人设、记忆、关于他、下面的生活数据照常生效。"

    fun render(
        persona: String,
        rules: String,
        profile: UserProfileData?,
        memories: List<MemoryItemDto>,
        whispers: List<WhisperItem>,
        plans: List<PlanLine>,
        health: GbHealthSnapshot?,
        today: String,
        now: String = ""
    ): String = buildString {
        append(persona.trim())
        append("\n\n")
        append(rules.trim())
        append(offlineNotice(today))

        profile?.let { p ->
            val lines = listOfNotNull(
                p.nickname.takeIf { it.isNotBlank() }?.let { "称呼：$it" },
                p.relationship.takeIf { it.isNotBlank() }?.let { "关系：$it" },
                p.preferences.takeIf { it.isNotBlank() }?.let { "偏好：$it" },
                p.habits.takeIf { it.isNotBlank() }?.let { "习惯：$it" },
                p.notes.takeIf { it.isNotBlank() }?.let { "其他：$it" }
            )
            if (lines.isNotEmpty()) {
                append("\n\n【关于你】（他主动写下的，用来熟悉他，不要质疑或纠正）\n")
                append(lines.joinToString("\n"))
            }
        }

        if (memories.isNotEmpty()) {
            append("\n\n【记忆】\n")
            append(
                memories.sortedByDescending { it.importance }.take(8).joinToString("\n") { m ->
                    "- [${m.importance}]${m.content}"
                }
            )
        }

        if (plans.isNotEmpty()) {
            append("\n\n【计划】今天与明天（$today）：\n")
            append(plans.joinToString("\n") { "- ${it.time} ${it.title}（${it.status}）" })
        }

        if (whispers.isNotEmpty()) {
            append("\n\n【悄悄话】（用户写在这个抽屉里的，你能看见，但不说破）\n")
            append(whispers.takeLast(5).joinToString("\n") { "- ${it.text}" })
        }

        renderHealth(health)
        // 当前时间锚点放末尾（离线前缀缓存同理：小时不变前缀稳定）
        if (now.isNotBlank()) {
            append("\n\n【当前时间】$now。「现在/今天/明天」等以此为准。")
        }
    }

    /** 手环健康段：数据旧于 3 天就不注入，免得模型把过期数据当现状。 */
    private fun StringBuilder.renderHealth(health: GbHealthSnapshot?) {
        if (health == null) return
        val ageDays = LocalDate.now().toEpochDay() - health.dataDay
        if (ageDays > 2) return
        append("\n\n【健康】（来自他的手环，数据日期 ${health.dataDateText()}）\n")
        health.lastNightSleep?.let { s ->
            val zone = ZoneId.systemDefault()
            val start = Instant.ofEpochMilli(s.startTs).atZone(zone)
            val end = Instant.ofEpochMilli(s.endTs).atZone(zone)
            val parts = mutableListOf<String>()
            if (s.deepMin > 0) parts.add("深睡 ${s.deepMin} 分")
            if (s.lightMin > 0) parts.add("浅睡 ${s.lightMin} 分")
            if (s.remMin > 0) parts.add("REM ${s.remMin} 分")
            append(
                "- 最近睡眠：${start.format(HM)} 入睡，${end.format(HM)} 醒，" +
                    "共 ${s.totalMin / 60} 小时 ${s.totalMin % 60} 分" +
                    (if (parts.isNotEmpty()) "（${parts.joinToString(" / ")}）" else "") +
                    "\n"
            )
        }
        if (health.steps > 0) {
            append("- 步数：${health.steps}" + (health.calories?.let { "，消耗约 ${it} kcal" } ?: "") + "\n")
        }
        val hrParts = mutableListOf<String>()
        health.hrResting?.let { hrParts.add("静息 $it") }
        health.hrAvg?.let { hrParts.add("平均 $it") }
        health.hrMax?.let { hrParts.add("最高 $it") }
        if (hrParts.isNotEmpty()) append("- 心率：${hrParts.joinToString("，")}\n")
        health.spo2?.let { append("- 血氧：$it%\n") }
        health.stress?.let { append("- 压力指数：$it\n") }
    }
}

@Singleton
class OfflinePromptBuilder @Inject constructor(
    private val aiFeaturesRepository: AiFeaturesRepository,
    private val planRepository: PlanRepository,
    private val gbHealthPreferences: GbHealthPreferences,
    @ApplicationContext private val context: Context
) {

    suspend fun build(): String {
        // 角色卡导入可能残留 SillyTavern 占位符（与后端 build_system_prompt 同款兜底）
        val persona = (runCatching { aiFeaturesRepository.getPersona() }
            .getOrNull()?.takeIf { it.isNotBlank() }
            ?: readAsset("ai/persona.md"))
            .replace("{{user}}", "他").replace("{{char}}", "小棠")
        val rules = readAsset("ai/rules.md")
        val profile = runCatching { aiFeaturesRepository.getUserProfile() }.getOrNull()
        val memories = runCatching { aiFeaturesRepository.getMemories() }.getOrDefault(emptyList())
        val whispers = runCatching { aiFeaturesRepository.getWhispers() }.getOrDefault(emptyList())
        val plans = runCatching { localPlanLines() }.getOrDefault(emptyList())
        val health = runCatching { gbHealthPreferences.state.first().snapshot }.getOrNull()
        val nowDt = java.time.LocalDateTime.now()
        val week = arrayOf("一", "二", "三", "四", "五", "六", "日")[nowDt.dayOfWeek.value - 1]
        val now = "${nowDt.year}年${nowDt.monthValue}月${nowDt.dayOfMonth}日 星期$week ${nowDt.hour} 点"

        return OfflinePromptRenderer.render(
            persona = persona,
            rules = rules,
            profile = profile,
            memories = memories,
            whispers = whispers,
            plans = plans,
            health = health,
            today = LocalDate.now().format(DateTimeFormatter.ofPattern("MM-dd")),
            now = now
        )
    }

    /** 本地 Room 里今明两天的计划（计划本就是本地优先，离线一定拿得到）。 */
    private suspend fun localPlanLines(): List<PlanLine> {
        val today = LocalDate.now()
        val zone = java.time.ZoneId.systemDefault()
        val lines = mutableListOf<PlanLine>()
        for (day in listOf(today, today.plusDays(1))) {
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
            for (plan in planRepository.getPlansByDay(start, end).first()) {
                lines.appendPlanLine(plan, day)
            }
        }
        return lines
    }

    private fun MutableList<PlanLine>.appendPlanLine(
        plan: com.scheduleplan.domain.model.Plan,
        day: LocalDate
    ) {
        val time = plan.startTime?.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
            ?: day.format(DateTimeFormatter.ofPattern("MM-dd"))
        add(PlanLine(time = time, title = plan.title, status = plan.status.label))
    }

    private fun readAsset(path: String): String =
        context.assets.open(path).bufferedReader().use { it.readText() }
}
