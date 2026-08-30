package com.scheduleplan.data.ai

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 角色卡解析单测：合成 PNG（tEXt chunk）+ 直连 JSON，覆盖 V1/V2/V3 与坏输入。 */
class CharacterCardParserTest {

    private fun u32(v: Int) = byteArrayOf(
        (v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()
    )

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(u32(data.size))
        out.write(type.toByteArray(Charsets.US_ASCII))
        out.write(data)
        out.write(u32(0)) // CRC 占位：解析器不校验 CRC
        return out.toByteArray()
    }

    private fun png(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        chunks.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun textChunk(keyword: String, payload: String): ByteArray {
        val data = keyword.toByteArray(Charsets.US_ASCII) +
            0 + payload.toByteArray(Charsets.ISO_8859_1)
        return chunk("tEXt", data)
    }

    private fun b64(json: String): String =
        java.util.Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))

    @Test
    fun `v2 png card parses data wrapper`() {
        val json = """
            {"spec":"chara_card_v2","spec_version":"2.0","data":{"name":"星澜",
            "description":"一位安静的图书管理员","personality":"温柔、慢热",
            "scenario":"深夜的图书馆","system_prompt":"你是星澜","first_mes":"这么晚还没走？"}}
        """.trimIndent()
        val png = png(
            chunk("IHDR", ByteArray(13)),
            textChunk("chara", b64(json)),
            chunk("IDAT", ByteArray(10)),
            chunk("IEND", ByteArray(0))
        )
        val card = CharacterCardParser.parse("card.png", png)
        assertEquals("星澜", card.name)
        assertEquals("一位安静的图书管理员", card.description)
        assertEquals("温柔、慢热", card.personality)
        assertEquals("深夜的图书馆", card.scenario)
        assertEquals("你是星澜", card.systemPrompt)
        assertEquals("这么晚还没走？", card.firstMes)
    }

    @Test
    fun `v1 root fields parse`() {
        val json = """{"name":"老王","description":"邻居","first_mes":"吃了么"}"""
        val png = png(textChunk("chara", b64(json)), chunk("IEND", ByteArray(0)))
        val card = CharacterCardParser.parse("card.png", png)
        assertEquals("老王", card.name)
        assertEquals("邻居", card.description)
        assertEquals("吃了么", card.firstMes)
    }

    @Test
    fun `ccv3 preferred over chara`() {
        val v2 = """{"spec":"chara_card_v2","data":{"name":"v2角色"}}"""
        val v3 = """{"spec":"chara_card_v3","data":{"name":"v3角色"}}"""
        val png = png(
            textChunk("chara", b64(v2)),
            textChunk("ccv3", b64(v3)),
            chunk("IEND", ByteArray(0))
        )
        assertEquals("v3角色", CharacterCardParser.parse("card.png", png).name)
    }

    @Test
    fun `text chunk after idat is found`() {
        val json = """{"name":"后置卡片"}"""
        val png = png(
            chunk("IHDR", ByteArray(13)),
            chunk("IDAT", ByteArray(20)),
            textChunk("chara", b64(json)),
            chunk("IEND", ByteArray(0))
        )
        assertEquals("后置卡片", CharacterCardParser.parse("card.png", png).name)
    }

    @Test
    fun `base64 with line breaks decodes`() {
        val folded = b64("""{"name":"换行卡"}""").chunked(40).joinToString("\n")
        val png = png(textChunk("chara", folded), chunk("IEND", ByteArray(0)))
        assertEquals("换行卡", CharacterCardParser.parse("card.png", png).name)
    }

    @Test
    fun `json file parses directly`() {
        val card = CharacterCardParser.parse(
            "card.json",
            """{"name":"直接JSON","description":"不走 PNG"}""".toByteArray()
        )
        assertEquals("直接JSON", card.name)
        assertEquals("不走 PNG", card.description)
    }

    @Test
    fun `mes example section included when present`() {
        val json = """{"name":"示例卡","mes_example":"<START>\n{{user}}: 你好\n{{char}}: 嗯。"}"""
        val png = png(textChunk("chara", b64(json)), chunk("IEND", ByteArray(0)))
        val persona = CharacterCardParser.toPersonaText(CharacterCardParser.parse("card.png", png))
        assertTrue(persona.contains("## 对话风格示例"))
        assertTrue(persona.contains("{{char}}: 嗯。"))
    }

    @Test
    fun `merge keeps original persona below card`() {
        val card = CharacterCardParser.parse(
            "card.json",
            """{"name":"小棠","description":"猫娘","first_mes":"喵。"}""".toByteArray()
        )
        val existing = "# 阿澈\n他是住户家里的 AI 伴侣。\n## 说话方式\n- 简短直接"
        val merged = CharacterCardParser.mergeWithExisting(card, existing)
        assertTrue(merged.startsWith("# 小棠"))
        assertTrue(merged.contains("## 关于用户与既定背景（原人设）"))
        // 原一级标题降级为二级
        assertTrue(merged.contains("## 阿澈"))
        assertTrue(merged.contains("他是住户家里的 AI 伴侣。"))
        assertTrue(merged.contains("## 说话方式"))
        // 角色卡在前、原人设在后
        assertTrue(merged.indexOf("猫娘") < merged.indexOf("阿澈"))
    }

    @Test
    fun `merge with blank existing equals card only`() {
        val card = CharacterCardParser.parse("card.json", """{"name":"空白","description":"d"}""".toByteArray())
        val merged = CharacterCardParser.mergeWithExisting(card, "  \n ")
        assertEquals(CharacterCardParser.toPersonaText(card), merged)
    }

    @Test
    fun `non png bytes rejected with friendly message`() {
        try {
            CharacterCardParser.parse("card.png", "hello".toByteArray())
            fail("应当抛出")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("没有找到嵌入数据"))
        }
    }

    @Test
    fun `garbage payload fails with friendly error`() {
        // MIME 解码器会跳过非法字符，坏 payload 最终必须落在某条友好 ISE 上
        // （base64 损坏 / JSON 解析失败均可，不能是无提示的崩溃或静默成功）
        val png = png(textChunk("chara", "%%%not-base64%%%"), chunk("IEND", ByteArray(0)))
        try {
            CharacterCardParser.parse("card.png", png)
            fail("应当抛出")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("角色卡"))
        }
    }
}
