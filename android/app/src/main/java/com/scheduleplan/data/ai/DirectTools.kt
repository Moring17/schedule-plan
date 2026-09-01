package com.scheduleplan.data.ai

import com.google.gson.JsonParser
import com.scheduleplan.data.health.GadgetbridgeImporter
import com.scheduleplan.data.health.GbHealthPreferences
import com.scheduleplan.data.repository.AiFeaturesRepository
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.Priority
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * 离线直连可用的本地工具：查/记/完成计划 + 查手环健康 + 记碎碎念。
 * 计划直接操作本地 Room（createPlan/setCompleted 自带待同步队列，联网后自动上传）；
 * 碎碎念走离线写队列（postHerDiary 失败自动入队，联网后补传）。
 */
@Singleton
class DirectTools @Inject constructor(
    private val planRepository: PlanRepository,
    private val gadgetbridgeImporter: GadgetbridgeImporter,
    private val gbHealthPreferences: GbHealthPreferences,
    private val aiFeaturesRepository: AiFeaturesRepository
) {

    val schemas: List<Map<String, Any>> by lazy {
        listOf(
            mapOf(
                "type" to "function",
                "function" to mapOf(
                    "name" to "list_plans",
                    "description" to "查看今明两天的计划（含本地 id，可交给 complete_plan）",
                    "parameters" to mapOf("type" to "object", "properties" to emptyMap<String, Any>())
                )
            ),
            mapOf(
                "type" to "function",
                "function" to mapOf(
                    "name" to "create_plan",
                    "description" to "记一条新计划。用户没说时间就不填 start_time",
                    "parameters" to mapOf(
                        "type" to "object",
                        "properties" to mapOf(
                            "title" to mapOf("type" to "string", "description" to "计划标题，简短，不要把时间写进标题"),
                            "start_time" to mapOf(
                                "type" to "string",
                                "description" to "开始时间，格式 YYYY-MM-DD HH:MM；用户提到了时间就必须填"
                            ),
                            "priority" to mapOf(
                                "type" to "string",
                                "enum" to listOf("high", "medium", "low"),
                                "description" to "优先级，默认 medium"
                            )
                        ),
                        "required" to listOf("title")
                    )
                )
            ),
            mapOf(
                "type" to "function",
                "function" to mapOf(
                    "name" to "update_plan_time",
                    "description" to "修改一条计划的时间（先用 list_plans 拿 plan_id）",
                    "parameters" to mapOf(
                        "type" to "object",
                        "properties" to mapOf(
                            "plan_id" to mapOf("type" to "integer", "description" to "list_plans 返回的本地 id"),
                            "start_time" to mapOf(
                                "type" to "string",
                                "description" to "新时间，格式 YYYY-MM-DD HH:MM"
                            )
                        ),
                        "required" to listOf("plan_id", "start_time")
                    )
                )
            ),
            mapOf(
                "type" to "function",
                "function" to mapOf(
                    "name" to "complete_plan",
                    "description" to "把一条计划标记为完成，优先用 list_plans 给出的 plan_id",
                    "parameters" to mapOf(
                        "type" to "object",
                        "properties" to mapOf(
                            "plan_id" to mapOf("type" to "integer", "description" to "list_plans 返回的本地 id"),
                            "match_title" to mapOf("type" to "string", "description" to "备选：按标题包含匹配")
                        )
                    )
                )
            ),
            mapOf(
                "type" to "function",
                "function" to mapOf(
                    "name" to "get_health",
                    "description" to "查看手环健康数据（最近睡眠、步数、心率、血氧、压力）",
                    "parameters" to mapOf(
                        "type" to "object",
                        "properties" to mapOf(
                            "refresh" to mapOf(
                                "type" to "boolean",
                                "description" to "是否先尝试重新读取 Gadgetbridge 导出数据（默认 true）"
                            )
                        )
                    )
                )
            ),
            mapOf(
                "type" to "function",
                "function" to mapOf(
                    "name" to "note_trivia",
                    "description" to "记一条碎碎念到小本本：他随口说的小事、喜好、日常碎语。跟 remember 的区别：这些是琐碎、不重要的内容，不值得进记忆库，但可以记在本子上。",
                    "parameters" to mapOf(
                        "type" to "object",
                        "properties" to mapOf(
                            "text" to mapOf("type" to "string", "description" to "碎碎念内容，尽量保留原话")
                        ),
                        "required" to listOf("text")
                    )
                )
            )
        )
    }

    /** 执行工具，返回 (是否成功, 给模型看的文本)。 */
    suspend fun execute(name: String, argsJson: String): Pair<Boolean, String> = try {
        val args = parseArgs(argsJson)
        when (name) {
            "list_plans" -> listPlans()
            "create_plan" -> createPlan(args)
            "complete_plan" -> completePlan(args)
            "update_plan_time" -> updatePlanTime(args)
            "get_health" -> getHealth(args)
            "note_trivia" -> noteTrivia(args)
            else -> false to "未知工具：$name"
        }
    } catch (e: Exception) {
        false to "工具执行失败：${e.message}"
    }

    private suspend fun listPlans(): Pair<Boolean, String> {
        val plans = TodayTomorrowPlans.fetch(planRepository)
        if (plans.isEmpty()) return true to "今明两天没有计划。"
        return true to plans.joinToString("\n") { p ->
            "#${p.id} ${p.startTime?.format(FMT) ?: "无时间"} ${p.title}（${p.status.label}）"
        }
    }

    private suspend fun createPlan(args: Map<String, Any?>): Pair<Boolean, String> {
        val title = (args["title"] as? String)?.trim().orEmpty()
        if (title.isEmpty()) return false to "title 不能为空"
        val rawTime = args["start_time"] as? String
        val startTime = rawTime?.let { parseDateTime(it) }
        if (rawTime != null && startTime == null) {
            // 解析失败要让模型看见，促使它按正确格式重试，而不是静默丢时间
            return false to "start_time「$rawTime」无法解析，请用 YYYY-MM-DD HH:MM（今天日期见系统提示）重试"
        }
        val priority = when (args["priority"] as? String) {
            "high" -> Priority.HIGH
            "low" -> Priority.LOW
            else -> Priority.MEDIUM
        }
        val id = planRepository.createPlan(
            Plan(title = title, startTime = startTime, priority = priority, source = "ai")
        )
        return true to "已记下计划：$title" + (startTime?.let { "（${it.format(FMT)}）" } ?: "（无固定时间）")
    }

    private suspend fun updatePlanTime(args: Map<String, Any?>): Pair<Boolean, String> {
        val planId = (args["plan_id"] as? Number)?.toLong()
            ?: return false to "需要 plan_id（用 list_plans 查看）"
        val rawTime = args["start_time"] as? String
        val startTime = rawTime?.let { parseDateTime(it) }
            ?: return false to "start_time 缺失或无法解析，请用 YYYY-MM-DD HH:MM"
        val plan = planRepository.getPlanById(planId)
            ?: return false to "没找到计划 #$planId"
        planRepository.updatePlan(plan.copy(startTime = startTime))
        return true to "已把「${plan.title}」改到 ${startTime.format(FMT)}。"
    }

    private suspend fun completePlan(args: Map<String, Any?>): Pair<Boolean, String> {
        val planId = (args["plan_id"] as? Number)?.toLong()
        if (planId != null && planId > 0) {
            planRepository.setCompleted(planId, true)
            return true to "已把计划 #$planId 标记完成。"
        }
        val match = (args["match_title"] as? String)?.trim().orEmpty()
        if (match.isNotEmpty()) {
            val hit = TodayTomorrowPlans.fetch(planRepository)
                .firstOrNull { it.title.contains(match) && it.status != com.scheduleplan.domain.model.PlanStatus.COMPLETED }
            if (hit != null) {
                planRepository.setCompleted(hit.id, true)
                return true to "已把「${hit.title}」标记完成。"
            }
            return false to "没找到标题含「$match」的未完成计划。"
        }
        return false to "需要 plan_id 或 match_title"
    }

    private suspend fun getHealth(args: Map<String, Any?>): Pair<Boolean, String> {
        // 默认先重读一次导出目录，拿最新数据；失败就退回缓存快照
        val refresh = (args["refresh"] as? Boolean) ?: (args["refresh"] as? String) != "false"
        val snapshot = if (refresh) {
            runCatching { gadgetbridgeImporter.refresh() }.getOrNull()
                ?: gbHealthPreferences.snapshotOnce()
        } else {
            gbHealthPreferences.snapshotOnce()
        } ?: return false to (
            "暂无手环数据。提示用户：需要手机上装 Gadgetbridge 并绑定手环，" +
                "在它的设置里开启自动导出，再到本 App「设置 → 手环健康」选一次导出目录。"
            )
        return true to formatHealth(snapshot)
    }

    /** 记碎碎念：走 postHerDiary（失败自动入离线队列，联网后补传服务端）。 */
    private suspend fun noteTrivia(args: Map<String, Any?>): Pair<Boolean, String> {
        val text = (args["text"] as? String)?.trim().orEmpty()
        if (text.isEmpty()) return false to "text 不能为空"
        val list = aiFeaturesRepository.postHerDiary(text)
        return if (list != null) {
            true to "已记在小本本上。"
        } else {
            // 断网：已入离线队列，联网后自动补传
            true to "已记在本地小本本（离线，联网后同步）。"
        }
    }

    private fun formatHealth(s: com.scheduleplan.data.health.GbHealthSnapshot): String = buildString {
        val date = LocalDate.ofEpochDay(s.dataDay)
        append("手环数据（${date.monthValue} 月 ${date.dayOfMonth} 日）：")
        s.lastNightSleep?.let { sleep ->
            val zone = ZoneId.systemDefault()
            val start = java.time.Instant.ofEpochMilli(sleep.startTs).atZone(zone)
                .format(DateTimeFormatter.ofPattern("HH:mm"))
            val end = java.time.Instant.ofEpochMilli(sleep.endTs).atZone(zone)
                .format(DateTimeFormatter.ofPattern("HH:mm"))
            append("\n- 最近睡眠：$start 入睡 $end 醒，共 ${sleep.totalMin / 60}小时${sleep.totalMin % 60}分")
            append("（深睡 ${sleep.deepMin} 分 / 浅睡 ${sleep.lightMin} 分 / REM ${sleep.remMin} 分）")
        }
        if (s.steps > 0) append("\n- 步数：${s.steps}")
        s.hrResting?.let { append("\n- 静息心率：$it") }
        s.hrAvg?.let { append("\n- 平均心率：$it") }
        s.hrMax?.let { append("\n- 最高心率：$it") }
        s.spo2?.let { append("\n- 血氧：$it%") }
        s.stress?.let { append("\n- 压力指数：$it") }
    }

    private fun parseArgs(argsJson: String): Map<String, Any?> {
        if (argsJson.isBlank()) return emptyMap()
        val obj = JsonParser.parseString(argsJson).asJsonObject
        return obj.entrySet().associate { (k, v) ->
            k to when {
                v.isJsonNull -> null
                v.isJsonPrimitive -> v.asString
                else -> v.toString()
            }
        }
    }

    /** "2026-08-30 08:00" / "2026-08-30T08:00" → LocalDateTime；解析不了返回 null。 */
    private fun parseDateTime(raw: String): LocalDateTime? = try {
        LocalDateTime.parse(raw.trim().replace('T', ' '), FMT)
    } catch (e: Exception) {
        try {
            LocalDate.parse(raw.trim(), DateTimeFormatter.ofPattern("yyyy-MM-dd")).atStartOfDay()
        } catch (e2: Exception) {
            null
        }
    }

    companion object {
        private val FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }
}

/** 查今明两天计划（DirectTools 内部共用）。 */
internal object TodayTomorrowPlans {
    suspend fun fetch(planRepository: PlanRepository): List<com.scheduleplan.domain.model.Plan> {
        val zone = java.time.ZoneId.systemDefault()
        val today = LocalDate.now()
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        return planRepository.getPlansByDay(start, end).first()
    }
}
