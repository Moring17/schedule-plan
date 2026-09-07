package com.scheduleplan.data.ai

import android.content.Context
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.health.GbHealthPreferences
import com.scheduleplan.data.health.GbHealthSnapshot
import com.scheduleplan.data.health.HealthContextBuilder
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
data class PlanLine(
    val time: String,
    val title: String,
    val status: String,
    /** 已过开始时间仍未完成——AI 看到要标注"别催"，避免重复提醒。 */
    val overdue: Boolean = false
)

/**
 * 离线直连的瘦身 system prompt：用 App 本地缓存拼出后端在线时同款结构的精简版。
 * 纯渲染函数独立出来方便单测。
 */
object OfflinePromptRenderer {

    private val HM = DateTimeFormatter.ofPattern("HH:mm")

    private fun offlineNotice(today: String, reviewMode: Boolean): String =
        if (reviewMode) {
            "\n\n## 体验版本地模式\n" +
                "- 只根据当前对话和 App 提供的本机数据回答，不假设用户的姓名、性别、关系或经历。\n" +
                "- 可用工具：list_plans、create_plan、complete_plan、update_plan_time、get_health、note_trivia。\n" +
                "- 后端、日历、心情、日记、悄悄话、长期记忆和心跳工具未启用；不可用时直接说明。\n" +
                "- 所有内容仅保存在本机，不承诺稍后同步。\n" +
                "- 今天日期：$today。用户说「明天/后天」时据此换算日期。"
        } else
        "\n\n## 离线模式\n" +
            "- 你只有六个工具可用：list_plans（查今明计划）、create_plan（记计划，用户提到时间就必须填 start_time）、complete_plan（完成计划）、update_plan_time（改时间）、get_health（查手环健康数据）、note_trivia（把用户随口说的小事记进小本本/碎碎念）。\n" +
            "- 其余工具都不可用：日历、心情、日记、悄悄话、记忆、心跳等操作现在做不了，用户要记就请他稍后再说，如实说明。\n" +
            "- 今天日期：$today。用户说「明天/后天」时据此换算成 YYYY-MM-DD 再填 start_time。\n" +
            "- 除工具限制外正常对话：人设、记忆、关于他、下面的生活数据照常生效。"

    fun render(
        persona: String,
        rules: String,
        profile: UserProfileData?,
        memories: List<MemoryItemDto>,
        whispers: List<WhisperItem>,
        hers: List<com.scheduleplan.data.remote.dto.HerDiaryItem>,
        plans: List<PlanLine>,
        health: GbHealthSnapshot?,
        today: String,
        now: String = "",
        healthSummary: String? = null,
        reviewMode: Boolean = false
    ): String = buildString {
        append(persona.trim())
        append("\n\n")
        append(rules.trim())
        append(offlineNotice(today, reviewMode))

        profile?.let { p ->
            val lines = listOfNotNull(
                p.nickname.takeIf { it.isNotBlank() }?.let { "称呼：$it" },
                p.relationship.takeIf { it.isNotBlank() }?.let { "关系：$it" },
                p.preferences.takeIf { it.isNotBlank() }?.let { "偏好：$it" },
                p.habits.takeIf { it.isNotBlank() }?.let { "习惯：$it" },
                p.notes.takeIf { it.isNotBlank() }?.let { "其他：$it" }
            )
            if (lines.isNotEmpty()) {
                append(
                    if (reviewMode) "\n\n【关于用户】（由用户主动填写，只作为对话背景）\n"
                    else "\n\n【关于你】（他主动写下的，用来熟悉他，不要质疑或纠正）\n"
                )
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
            append(plans.joinToString("\n") { line ->
                val overdue = if (line.overdue) {
                    if (reviewMode) "（已过点，用户已经知道，不要催促）"
                    else "（已过点，他自己知道，别催）"
                } else ""
                "- ${line.time} ${line.title}（${line.status}）$overdue"
            })
            // 重复提醒压制：计划块每次直连都注入，不抑制则 AI 每轮都提"该做了"
            append("\n（这些安排已告知过；除非他主动问起或状态有变化，不要重复提醒或催促。）")
        }

        if (whispers.isNotEmpty()) {
            append("\n\n【悄悄话】（用户写在这个抽屉里的，你能看见，但不说破）\n")
            append(whispers.takeLast(5).joinToString("\n") { "- ${it.text}" })
        }

        if (hers.isNotEmpty()) {
            append(
                if (reviewMode) "\n\n【碎碎念】（用户在本机记录的内容，可以自然引用但不要逐段复述）\n"
                else "\n\n【碎碎念】（他在本子里随手记的小事，你可以自然地提起，但别刻意复述整段）\n"
            )
            append(hers.takeLast(8).joinToString("\n") { "- ${it.text}" })
        }

        if (!healthSummary.isNullOrBlank()) {
            append("\n\n").append(healthSummary)
        } else {
            renderHealth(health, reviewMode)
        }
        // 当前时间锚点放末尾（离线前缀缓存同理：小时不变前缀稳定）
        if (now.isNotBlank()) {
            append("\n\n【当前时间】$now。「现在/今天/明天」等以此为准。")
        }
    }

    /** 手环健康段：数据旧于 3 天就不注入，免得模型把过期数据当现状。 */
    private fun StringBuilder.renderHealth(health: GbHealthSnapshot?, reviewMode: Boolean) {
        if (health == null) return
        val ageDays = LocalDate.now().toEpochDay() - health.dataDay
        if (ageDays > 2) return
        append(
            if (reviewMode) "\n\n【健康】（来自本机健康数据，数据日期 ${health.dataDateText()}）\n"
            else "\n\n【健康】（来自他的手环，数据日期 ${health.dataDateText()}）\n"
        )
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
    private val healthContextBuilder: HealthContextBuilder,
    @ApplicationContext private val context: Context
) {

    suspend fun build(): String {
        // 角色卡导入可能残留 SillyTavern 占位符（与后端 build_system_prompt 同款兜底）
        // 离线构建全部只读缓存（allowFetch=false）：缓存过期也绝不碰网络——否则每个
        // 请求干等 connectTimeout（实测离线上下文组装 40 秒，直连"太慢"的元凶）。
        val persona = (runCatching { aiFeaturesRepository.getPersona(allowFetch = false) }
            .getOrNull()?.takeIf { it.isNotBlank() }
            ?: readAsset("ai/persona.md"))
            .replace("{{user}}", BuildConfig.DEFAULT_USER_REFERENCE)
            .replace("{{char}}", BuildConfig.DEFAULT_AI_NAME)
        val rules = readAsset("ai/rules.md")
        val profile = runCatching { aiFeaturesRepository.getUserProfile(allowFetch = false) }.getOrNull()
        val memories = runCatching { aiFeaturesRepository.getMemories(allowFetch = false) }.getOrDefault(emptyList())
        val whispers = runCatching { aiFeaturesRepository.getWhispers(allowFetch = false) }.getOrDefault(emptyList())
        val hers = runCatching { aiFeaturesRepository.getHerDiary(allowFetch = false) }.getOrDefault(emptyList())
        val plans = runCatching { localPlanLines() }.getOrDefault(emptyList())
        val health = runCatching { gbHealthPreferences.state.first().snapshot }.getOrNull()
        val healthSummary = runCatching { healthContextBuilder.build() }.getOrNull()
        val nowDt = java.time.LocalDateTime.now()
        val week = arrayOf("一", "二", "三", "四", "五", "六", "日")[nowDt.dayOfWeek.value - 1]
        val now = "${nowDt.year}年${nowDt.monthValue}月${nowDt.dayOfMonth}日 星期$week " +
            "${nowDt.hour.toString().padStart(2, '0')}:${nowDt.minute.toString().padStart(2, '0')}"

        return OfflinePromptRenderer.render(
            persona = persona,
            rules = rules,
            profile = profile,
            memories = memories,
            whispers = whispers,
            hers = hers,
            plans = plans,
            health = health,
            today = LocalDate.now().format(DateTimeFormatter.ofPattern("MM-dd")),
            now = now,
            healthSummary = healthSummary,
            reviewMode = BuildConfig.REVIEW_BUILD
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
        // 已完成/已取消的过滤掉——注入只会诱导 AI 反复提旧事
        if (plan.status == com.scheduleplan.domain.model.PlanStatus.COMPLETED ||
            plan.status == com.scheduleplan.domain.model.PlanStatus.CANCELLED
        ) {
            return
        }
        val time = plan.startTime?.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
            ?: day.format(DateTimeFormatter.ofPattern("MM-dd"))
        val overdue = plan.startTime != null &&
            plan.startTime.isBefore(java.time.LocalDateTime.now())
        add(
            PlanLine(
                time = time,
                title = plan.title,
                status = plan.status.label,
                overdue = overdue
            )
        )
    }

    private fun readAsset(path: String): String =
        context.assets.open(path).bufferedReader().use { it.readText() }
}
