package com.scheduleplan.data.ai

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
            plans = listOf(PlanLine(time = "08-30 08:00", title = "背单词", status = "待开始")),
            today = "08-29"
        )

        val order = listOf(
            "你是 Partner。", "# 规矩", "## 离线模式", "【关于你】", "称呼：阿晨",
            "【记忆】", "周三交作业", "【计划】", "背单词", "【悄悄话】", "最近有点累"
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
            memories = emptyList(), whispers = emptyList(), plans = emptyList(), today = "08-29"
        )
        assertTrue(prompt.contains("只有四个计划工具可用"))
        assertTrue(prompt.contains("list_plans"))
        assertTrue(prompt.contains("update_plan_time"))
        assertTrue(prompt.contains("今天日期：08-29"))
        assertTrue(prompt.contains("其余工具都不可用"))
        assertFalse(prompt.contains("【关于你】"))
        assertFalse(prompt.contains("【记忆】"))
        assertFalse(prompt.contains("【计划】"))
        assertFalse(prompt.contains("【悄悄话】"))
    }

    @Test
    fun `memories sorted by importance and capped at 8`() {
        val memories = (1..12).map {
            MemoryItemDto(id = it.toLong(), type = "fact", content = "记忆$it", importance = it)
        }
        val prompt = OfflinePromptRenderer.render(
            persona = "p", rules = "r", profile = null,
            memories = memories, whispers = emptyList(), plans = emptyList(), today = "08-29"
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
            memories = emptyList(), whispers = whispers, plans = emptyList(), today = "08-29"
        )
        assertTrue(prompt.contains("话8"))
        assertFalse(prompt.contains("话3"))
    }
}
