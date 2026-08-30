package com.scheduleplan.data.ai

import java.nio.charset.StandardCharsets
import java.util.Base64
import org.json.JSONObject

/**
 * SillyTavern 角色卡（PNG 内嵌 tEXt 元数据 / 直接 JSON 文件）解析，
 * 转成本 App「人设」文本框可直接编辑保存的内容。
 *
 * 卡片格式：
 * - V1：tEXt chunk keyword="chara"，value 为 base64(JSON)
 * - V2：JSON 形如 {"spec":"chara_card_v2","data":{...}}
 * - V3：tEXt chunk keyword="ccv3"，value 为 base64(JSON)，同样以 data 包字段
 */
object CharacterCardParser {

    data class CharacterCard(
        val name: String,
        val description: String,
        val personality: String,
        val scenario: String,
        val systemPrompt: String,
        val firstMes: String,
        val mesExample: String = ""
    )

    /** 解析失败抛 IllegalStateException，message 可直接给用户看。 */
    fun parse(fileName: String?, bytes: ByteArray): CharacterCard {
        val json = if (fileName?.lowercase()?.endsWith(".json") == true) {
            String(bytes, StandardCharsets.UTF_8)
        } else {
            extractFromPng(bytes)
                ?: throw IllegalStateException("不是有效的角色卡：PNG 里没有找到嵌入数据")
        }
        return parseJson(json)
    }

    /** PNG → 找 tEXt 里的 chara/ccv3 → base64 解码出 JSON 字符串。
     *  注意：签名第二字节必须是 0x50（'P'）——曾写成 0x54（'T'）导致所有真 PNG
     *  校验失败、导入必然报错（排障 4.38），已有单测守护。 */
    internal fun extractFromPng(bytes: ByteArray): String? {
        val signature = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        )
        if (bytes.size < 8 || !bytes.copyOfRange(0, 8).contentEquals(signature)) return null

        var offset = 8
        var chara: String? = null
        var ccv3: String? = null
        while (offset + 8 <= bytes.size) {
            val length = readInt32(bytes, offset)
            val type = String(bytes, offset + 4, 4, StandardCharsets.US_ASCII)
            val dataStart = offset + 8
            if (dataStart + length > bytes.size) return null
            if (type == "tEXt" && length > 0) {
                // keyword\0text
                val data = bytes.copyOfRange(dataStart, dataStart + length)
                val nullIdx = data.indexOf(0)
                if (nullIdx > 0) {
                    val keyword = String(data, 0, nullIdx, StandardCharsets.US_ASCII)
                    val text = String(
                        data.copyOfRange(nullIdx + 1, data.size),
                        StandardCharsets.ISO_8859_1
                    )
                    when (keyword.lowercase()) {
                        "chara" -> if (chara == null) chara = text
                        "ccv3" -> if (ccv3 == null) ccv3 = text
                    }
                }
            }
            if (type == "IEND") break
            offset = dataStart + length + 4 // 跳过 CRC
        }
        // V3 优先（字段更全），回退 V1/V2
        val payload = ccv3 ?: chara ?: return null
        return try {
            // getMimeDecoder 容忍换行/空白（真卡常见）；坏数据解出乱码 → parseJson 统一报「JSON 解析失败」
            String(Base64.getMimeDecoder().decode(payload.trim()), StandardCharsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            throw IllegalStateException("角色卡数据解码失败（base64 损坏）")
        }
    }

    private fun parseJson(json: String): CharacterCard {
        val root = runCatching { JSONObject(json) }
            .getOrElse { throw IllegalStateException("角色卡 JSON 解析失败") }
        // V2/V3 有 data 包裹；V1 字段直接在根上
        val data = root.optJSONObject("data") ?: root
        return CharacterCard(
            name = data.optString("name").trim(),
            description = data.optString("description").trim(),
            personality = data.optString("personality").trim(),
            scenario = data.optString("scenario").trim(),
            systemPrompt = data.optString("system_prompt").trim(),
            firstMes = data.optString("first_mes").trim(),
            mesExample = data.optString("mes_example").trim()
        )
    }

    /** 卡片 → 人设文本（放进「关于他」编辑框，用户可再润色后保存）。 */
    fun toPersonaText(card: CharacterCard): String = buildString {
        val name = card.name.ifBlank { "未命名角色" }
        append("# $name\n")
        if (card.description.isNotBlank()) {
            append("\n## 人设\n")
            append(card.description.take(MAX_FIELD).trim()).append('\n')
        }
        if (card.personality.isNotBlank()) {
            append("\n## 性格\n")
            append(card.personality.take(MAX_FIELD / 2)).append('\n')
        }
        if (card.scenario.isNotBlank()) {
            append("\n## 常处场景\n")
            append(card.scenario.take(MAX_FIELD / 2)).append('\n')
        }
        if (card.systemPrompt.isNotBlank()) {
            append("\n## 行为准则\n")
            append(card.systemPrompt.take(MAX_FIELD / 2)).append('\n')
        }
        if (card.firstMes.isNotBlank()) {
            append("\n## 开场风格参考（不必照念）\n")
            append(card.firstMes.take(MAX_FIELD / 2)).append('\n')
        }
        if (card.mesExample.isNotBlank()) {
            append("\n## 对话风格示例（不必照念）\n")
            append(card.mesExample.take(MAX_FIELD / 2)).append('\n')
        }
    }.trim()

    /** 卡片内容与既有人设的融合草稿：角色卡在前定义「我是谁」，原人设整体降级为
     *  「关于用户与既定背景」保留在后面——既有的关系/约定不丢，冲突处由用户润色定稿。 */
    fun mergeWithExisting(card: CharacterCard, existing: String): String {
        val cardPart = toPersonaText(card)
        val old = existing.trim()
        if (old.isBlank()) return cardPart
        // 原人设里的一级标题整体降一级，避免与卡片主标题平级冲突
        val demoted = old.lines().joinToString("\n") { line ->
            if (line.startsWith("# ")) "## ${line.drop(2)}" else line
        }
        return buildString {
            append(cardPart)
            append("\n\n## 关于用户与既定背景（原人设）\n")
            append(demoted.take(MAX_EXISTING))
        }.trim()
    }

    private const val MAX_FIELD = 4000

    /** 融合时原人设的保留上限：现有 persona 远小于此值，仅防异常超长撑爆上下文。 */
    private const val MAX_EXISTING = 8000

    private fun readInt32(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
}
