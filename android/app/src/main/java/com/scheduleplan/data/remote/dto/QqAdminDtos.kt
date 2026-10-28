package com.scheduleplan.data.remote.dto

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonArray
import com.google.gson.JsonPrimitive

enum class QqSection(val title: String) {
    GLOBAL("全局能力"), TARGET("当前会话"), UPGRADE("智能互动"), CONTEXT("上下文容量"), AUTO("旧自动参与")
}

data class QqForm(val remote: Map<String, String>, val origin: Map<String, String> = remote, val draft: Map<String, String> = origin) {
    val dirty get() = draft != origin
}

data class QqTarget(val key: String, val name: String, val group: Boolean, val paused: Boolean, val enabled: Boolean)

enum class QqFieldKind { BOOLEAN, INTEGER, WORDS, TEXT, SCOPES }
data class QqField(val key: String, val title: String, val kind: QqFieldKind, val min: Long = 0, val max: Long = Long.MAX_VALUE)

object QqFields {
    private fun b(key: String, title: String) = QqField(key, title, QqFieldKind.BOOLEAN)
    private fun n(key: String, title: String, min: Long, max: Long) = QqField(key, title, QqFieldKind.INTEGER, min, max)
    val features = listOf(b("features.conversationMemory", "会话记忆框架"), b("features.personaMemory", "整体人设记忆"),
        b("features.relationships", "群成员关系"), b("features.natural", "昵称、有限续聊与连发合并"),
        b("features.probability", "概率实发"), b("features.shadow", "旁观影子预测"))
    val policy = listOf(QqField("policy.nicknames", "明确呼叫昵称", QqFieldKind.WORDS), QqField("policy.keywords", "相关关键词", QqFieldKind.WORDS),
        n("policy.debounceMs", "合并等待（毫秒）", 0, 3000), n("policy.maxWaitMs", "最长合并等待（毫秒）", 1000, 10000),
        n("policy.followupSeconds", "续聊窗口（秒）", 45, 90), n("policy.followupTurns", "额外续聊轮数", 1, 3),
        n("policy.followupMaxSeconds", "续聊总时长（秒）", 60, 300), n("policy.cooldownSeconds", "旁观冷却（秒）", 0, 3600),
        n("policy.maxPerHour", "每小时模型请求上限", 1, 30), n("policy.maxPerDay", "每日模型请求上限", 1, 200),
        n("policy.maxTokensPerDay", "每日 Token 上限", 4096, 4194304), n("policy.inputTokens", "单次输入 Token 上限", 4096, 32768),
        n("policy.outputTokens", "单次输出 Token 上限", 256, 4096))
    val global = listOf(b("replyPaused", "暂停全部 QQ 回复"), b("extractionEnabled", "提取事实候选"),
        b("workingEnabled", "维护话题、想法与印象"), b("imageReadingEnabled", "识别图片与表情"))
    val target = listOf(QqField("name", "会话显示名称", QqFieldKind.TEXT), b("enabled", "允许此会话接入"),
        b("paused", "暂停此会话回复"), n("historyLimit", "触发历史条数", 10, 200))
    val upgrade = listOf(b("enabled", "启用智能互动"), QqField("conversations", "生效范围", QqFieldKind.SCOPES)) + features + policy
    val auto = listOf(b("enabled", "保留旧自动参与开关"), QqField("keywords", "旧策略关键词", QqFieldKind.WORDS),
        n("activeSeconds", "活跃窗口（秒）", 60, 900), n("initialMessages", "初次门槛条数", 2, 100),
        n("recheckMessages", "新增消息门槛", 1, 100), n("recheckSeconds", "复查间隔（秒）", 10, 600),
        n("lookbackMinutes", "回看时长（分钟）", 5, 60), n("historyLimit", "缓冲历史条数", 15, 200),
        n("maxBytes", "缓冲最大字节", 65536, 4194304), n("modelCooldownSeconds", "旧策略冷却（秒）", 60, 3600),
        n("maxPerHour", "旧策略每小时请求上限", 1, 30), n("maxPerDay", "旧策略每日请求上限", 1, 200),
        n("inputTokens", "旧策略输入 Token 上限", 8192, 32768))
    val context = listOf(n("contextTokens", "上下文容量", 32768, 262144))
    fun forSection(section: QqSection) = when (section) {
        QqSection.GLOBAL -> global; QqSection.TARGET -> target; QqSection.UPGRADE -> upgrade; QqSection.AUTO -> auto; QqSection.CONTEXT -> context
    }
}

fun JsonObject.objectOrNull(key: String): JsonObject? = get(key)?.takeUnless { it.isJsonNull }?.asJsonObject
fun JsonObject.requiredBoolean(key: String): Boolean {
    val value = get(key) ?: error("missing boolean")
    check(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean)
    return value.asBoolean
}
fun JsonObject.requiredLong(key: String): Long {
    val value = get(key) ?: error("missing integer")
    check(value.isJsonPrimitive && value.asJsonPrimitive.isNumber)
    return value.asBigDecimal.toBigIntegerExact().longValueExact()
}
fun JsonObject.requiredString(key: String): String {
    val value = get(key) ?: error("missing string")
    check(value.isJsonPrimitive && value.asJsonPrimitive.isString)
    return value.asString
}

object QqForms {
    val globalNames = listOf("replyPaused", "extractionEnabled", "workingEnabled", "imageReadingEnabled")

    fun targets(value: JsonObject): List<QqTarget>? = value.get("targets")?.takeUnless { it.isJsonNull }?.asJsonArray?.map {
        val target = it.asJsonObject
        val key = target.requiredString("key")
        check(Regex("^(private|group):[0-9]{5,12}$").matches(key))
        QqTarget(key, target.requiredString("name"), key.startsWith("group:"), target.requiredBoolean("paused"), target.requiredBoolean("enabled"))
    }

    fun overview(value: JsonObject, selected: String?): Map<QqSection, Map<String, String>> {
        check(value.requiredLong("schemaVersion") == 1L)
        val result = mutableMapOf<QqSection, Map<String, String>>()
        value.objectOrNull("global")?.let { settings ->
            result[QqSection.GLOBAL] = globalNames.associateWith { settings.requiredBoolean(it).toString() }
        }
        value.get("targets")?.takeUnless { it.isJsonNull }?.asJsonArray?.firstOrNull {
            it.asJsonObject.requiredString("key") == selected
        }?.asJsonObject?.let { target ->
            result[QqSection.TARGET] = mapOf("version" to target.requiredLong("version").toString(),
                "enabled" to target.requiredBoolean("enabled").toString(), "paused" to target.requiredBoolean("paused").toString(),
                "name" to target.requiredString("name"), "historyLimit" to target.requiredLong("history_limit").toString())
        }
        if (value.get("targets")?.isJsonArray == true && value.objectOrNull("global") != null) {
            value.objectOrNull("upgrade")?.let { upgrade ->
                result[QqSection.UPGRADE] = fields(upgrade, QqSection.UPGRADE) + ("version" to upgrade.requiredLong("version").toString())
            }
        }
        return result
    }

    fun fields(value: JsonObject, section: QqSection): Map<String, String> = QqFields.forSection(section).associate { field ->
        val parts = field.key.split('.')
        val owner = if (parts.size == 2) value.getAsJsonObject(parts[0]) else value
        val name = parts.last()
        val text = when (field.kind) {
            QqFieldKind.BOOLEAN -> owner.requiredBoolean(name).toString()
            QqFieldKind.INTEGER -> owner.requiredLong(name).toString()
            QqFieldKind.TEXT -> owner.requiredString(name)
            QqFieldKind.WORDS, QqFieldKind.SCOPES -> owner.getAsJsonArray(name).joinToString("，") {
                check(it.isJsonPrimitive && it.asJsonPrimitive.isString); it.asString
            }
        }
        field.key to text
    }

    fun advanced(value: JsonObject, section: QqSection): Map<String, String> {
        val config = value.getAsJsonObject("config") ?: error("missing config")
        val fields = fields(config, section)
        return if (section == QqSection.AUTO) fields + ("version" to config.requiredLong("version").toString()) else fields
    }

    fun patch(section: QqSection, form: QqForm): JsonObject {
        val changes = QqFields.forSection(section).filter { form.draft[it.key] != form.origin[it.key] }
        require(changes.isNotEmpty()) { "没有需要保存的修改。" }
        val result = JsonObject()
        if (section in setOf(QqSection.UPGRADE, QqSection.TARGET, QqSection.AUTO)) {
            val version = form.origin["version"]?.toLongOrNull()
            require(version != null && version > 0) { "请先刷新当前版本。" }
            result.addProperty("version", version)
        }
        for (field in changes) {
            val text = form.draft[field.key].orEmpty()
            val value: JsonElement = when (field.kind) {
                QqFieldKind.BOOLEAN -> JsonPrimitive(requireNotNull(text.toBooleanStrictOrNull()) { "${field.title}不是有效开关。" })
                QqFieldKind.INTEGER -> {
                    val number = text.toLongOrNull()
                    require(number != null && number in field.min..field.max) { "${field.title}范围为 ${field.min}～${field.max}。" }
                    if (section == QqSection.CONTEXT) require(number in setOf(32768L, 65536L, 131072L, 262144L)) { "请选择支持的上下文容量。" }
                    JsonPrimitive(number)
                }
                QqFieldKind.TEXT -> {
                    require(text.trim().isNotEmpty() && text.trim().length <= 120) { "会话名称须为 1～120 字符。" }
                    JsonPrimitive(text.trim())
                }
                QqFieldKind.WORDS, QqFieldKind.SCOPES -> {
                    val words = text.split(',', '，', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    require(words.size <= 30) { "${field.title}最多 30 项。" }
                    if (field.kind == QqFieldKind.WORDS) require(words.all { it.codePointCount(0, it.length) <= 20 }) { "${field.title}每项最多 20 字符。" }
                    else require(words.all { Regex("^(private|group):[0-9]{5,12}$").matches(it) }) { "请选择已有会话。" }
                    JsonArray().apply { words.forEach { add(it) } }
                }
            }
            val parts = field.key.split('.')
            if (parts.size == 2) {
                val nested = result.objectOrNull(parts[0]) ?: JsonObject().also { result.add(parts[0], it) }
                nested.add(parts[1], value)
            } else result.add(field.key, value)
        }
        if (section == QqSection.UPGRADE) {
            require(!(form.draft["features.probability"] == "true" && form.draft["features.shadow"] == "true")) { "概率实发与影子模式只能选一个。" }
            require(form.draft["policy.maxWaitMs"]!!.toLong() >= form.draft["policy.debounceMs"]!!.toLong()) { "最长合并等待不能短于合并等待。" }
            require(form.draft["policy.followupMaxSeconds"]!!.toLong() >= form.draft["policy.followupSeconds"]!!.toLong()) { "续聊总时长不能短于窗口。" }
        }
        return result
    }
}
