package com.scheduleplan.data.ai

import com.scheduleplan.data.health.GbHealthSnapshot
import com.scheduleplan.data.health.GbSleepSession
import com.scheduleplan.data.remote.dto.HerDiaryItem
import com.scheduleplan.data.remote.dto.UserProfileData
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.data.remote.dto.WhisperItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflinePromptBuilderTest {

    @Test
    fun `render includes all blocks in backend order`() {
        val prompt = OfflinePromptRenderer.render(
            persona = "你是 Partner。",
            rules = "# 规矩",
            profile = UserProfileData(nickname = "阿晨", relationship = "搭子"),
            memories = listOf(
                MemoryItemDto(id = 1, type = "fact", content = "他怕吵", importance = 4),
                MemoryItemDto(id = 2, type = "fact", content = "周三交作业", importance = 5)
            ),
            whispers = listOf(WhisperItem(id = 1, who = "user", text = "最近有点累")),
            hers = listOf(HerDiaryItem(id = 1, text = "今天想吃烤鱼")),
            plans = listOf(PlanLine(time = "08-30 08:00", title = "背单词", status = "待开始")),
            health = null,
            today = "08-29"
        )

        val order = listOf(
            "你是 Partner。", "# 规矩", "## 离线模式", "【关于你】", "称呼：阿晨",
            "【记忆】", "周三交作业", "【计划】", "背单词", "【悄悄话】", "最近有点累",
            "【碎碎念】", "今天想吃烤鱼"
        )
        var last = -1
        for (marker in order) {
            val idx = prompt.indexOf(marker)
            assertTrue("缺少或乱序: $marker", idx > last)
            last = idx
        }
    }

    @Test
    fun `offline notice limits tools to plan trio and states today`() {
        val prompt = OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null,
            memories = emptyList(), whispers = emptyList(), hers = emptyList(),
            plans = emptyList(), health = null, today = "08-29"
        )
        assertTrue(prompt.contains("只有六个工具可用"))
        assertTrue(prompt.contains("list_plans"))
        assertTrue(prompt.contains("update_plan_time"))
        assertTrue(prompt.contains("note_trivia"))
        assertTrue(prompt.contains("今天日期：08-29"))
        assertTrue(prompt.contains("其余工具都不可用"))
        assertFalse(prompt.contains("【关于你】"))
        assertFalse(prompt.contains("【记忆】"))
        assertFalse(prompt.contains("【计划】"))
        assertFalse(prompt.contains("【悄悄话】"))
        assertFalse(prompt.contains("【碎碎念】"))
    }

    @Test
    fun `memories sorted by importance and capped at 8`() {
        val memories = (1..12).map {
            MemoryItemDto(id = it.toLong(), type = "fact", content = "记忆$it", importance = it)
        }
        val prompt = OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null,
            memories = memories, whispers = emptyList(), hers = emptyList(),
            plans = emptyList(), health = null, today = "08-29"
        )
        assertTrue(prompt.contains("记忆12"))
        assertFalse(prompt.contains("记忆4"))
        assertFalse(prompt.contains("记忆1\n"))
    }

    @Test
    fun `whispers capped at last 5`() {
        val whispers = (1..8).map { WhisperItem(id = it.toLong(), who = "user", text = "话$it") }
        val prompt = OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null,
            memories = emptyList(), whispers = whispers, hers = emptyList(),
            plans = emptyList(), health = null, today = "08-29"
        )
        assertTrue(prompt.contains("话8"))
        assertFalse(prompt.contains("话3"))
    }

    @Test
    fun `hers capped at last 8`() {
        val hers = (1..10).map { HerDiaryItem(id = it.toLong(), text = "碎碎念$it") }
        val prompt = OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null,
            memories = emptyList(), whispers = emptyList(), hers = hers,
            plans = emptyList(), health = null, today = "08-29"
        )
        assertTrue(prompt.contains("碎碎念10"))
        assertTrue(prompt.contains("碎碎念3"))
        assertFalse(prompt.contains("碎碎念2"))
    }

    @Test
    fun `health block rendered when fresh and dropped when stale`() {
        val fresh = GbHealthSnapshot(
            steps = 5234,
            calories = 180,
            hrResting = 62,
            hrAvg = 74,
            spo2 = 97,
            stress = 35,
            lastNightSleep = GbSleepSession(
                startTs = 0, endTs = 0,
                totalMin = 451, deepMin = 62, lightMin = 291, remMin = 98, awakeMin = 20
            ),
            dataDay = java.time.LocalDate.now().toEpochDay(),
            updatedAt = 0L
        )
        val prompt = OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null,
            memories = emptyList(), whispers = emptyList(), hers = emptyList(),
            plans = emptyList(),
            health = fresh, today = "08-29"
        )
        assertTrue(prompt.contains("【健康】"))
        assertTrue(prompt.contains("步数：5234"))
        assertTrue(prompt.contains("静息 62"))
        assertTrue(prompt.contains("血氧：97%"))
        assertTrue(prompt.contains("深睡 62 分"))

        // 数据旧于 3 天不注入，防止模型把过期数据当现状
        val stale = fresh.copy(dataDay = java.time.LocalDate.now().toEpochDay() - 5)
        val prompt2 = OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null,
            memories = emptyList(), whispers = emptyList(), hers = emptyList(),
            plans = emptyList(),
            health = stale, today = "08-29"
        )
        assertFalse(prompt2.contains("【健康】"))
    }

    @Test
    fun `review mode uses generic local-only context`() {
        val health = GbHealthSnapshot(
            steps = 100,
            dataDay = java.time.LocalDate.now().toEpochDay(),
            updatedAt = 0L
        )
        val prompt = OfflinePromptRenderer.render(
            persona = "",
            rules = "# 通用行为配置",
            profile = UserProfileData(nickname = "测试者"),
            memories = emptyList(),
            whispers = emptyList(),
            hers = listOf(HerDiaryItem(id = 1, text = "本机记录")),
            plans = listOf(PlanLine(time = "09-07 08:00", title = "测试计划", status = "待开始", overdue = true)),
            health = health,
            today = "09-07",
            reviewMode = true
        )

        assertTrue(prompt.contains("体验版本地模式"))
        assertTrue(prompt.contains("【关于用户】"))
        assertTrue(prompt.contains("来自本机健康数据"))
        assertTrue(prompt.contains("所有内容仅保存在本机"))
        assertFalse(prompt.contains("联网后同步"))
        assertFalse(prompt.contains("来自他的手环"))
        assertFalse(prompt.contains("他自己知道"))
    }
}

class OfflinePromptTimeTest {
    @Test
    fun `time anchor appended at end when provided`() {
        val prompt = OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null,
            memories = emptyList(), whispers = emptyList(), hers = emptyList(),
            plans = emptyList(), health = null,
            today = "08-30", now = "2026年8月30日 星期日 16 点"
        )
        assertTrue(prompt.contains("【当前时间】2026年8月30日 星期日 16 点"))
        assertTrue(prompt.trimEnd().endsWith("以此为准。"))
    }

    @Test
    fun `no time line when now blank`() {
        val prompt = OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null,
            memories = emptyList(), whispers = emptyList(), hers = emptyList(),
            plans = emptyList(), health = null,
            today = "08-30"
        )
        assertTrue(!prompt.contains("【当前时间】"))
    }
}
