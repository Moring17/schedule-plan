package com.scheduleplan.domain.focus

import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Tag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusConfigPolicyTest {
    private val studyTag = Tag(id = 1, name = "学习")
    private val codingTag = Tag(id = 2, name = "编程")

    @Test
    fun `eligible plans exclude completed cancelled and deleted plans`() {
        val plans = listOf(
            Plan(id = 1, title = "待开始"),
            Plan(id = 2, title = "进行中", status = PlanStatus.IN_PROGRESS),
            Plan(id = 3, title = "已完成", status = PlanStatus.COMPLETED),
            Plan(id = 4, title = "已取消", status = PlanStatus.CANCELLED),
            Plan(id = 5, title = "已删除", deletedAt = java.time.LocalDateTime.now())
        )

        assertEquals(listOf(1L, 2L), FocusConfigPolicy.eligiblePlans(plans).map(Plan::id))
    }

    @Test
    fun `recommendation prefers a tag already attached to the plan`() {
        val plan = Plan(
            id = 1,
            title = "学习 Kotlin",
            tags = listOf(codingTag)
        )

        assertEquals(
            codingTag,
            FocusConfigPolicy.recommendTag(plan, listOf(studyTag, codingTag))
        )
    }

    @Test
    fun `recommendation falls back to deterministic title and description matching`() {
        val plan = Plan(id = 1, title = "整理今天的编程笔记")

        assertEquals(
            codingTag,
            FocusConfigPolicy.recommendTag(plan, listOf(studyTag, codingTag))
        )
    }

    @Test
    fun `recommendation does not invent a tag`() {
        val plan = Plan(id = 1, title = "散步")

        assertNull(FocusConfigPolicy.recommendTag(plan, listOf(studyTag, codingTag)))
    }

    @Test
    fun `duration accepts presets and custom boundaries`() {
        assertEquals(1_500L, FocusConfigPolicy.durationSeconds(FocusDurationOption.MINUTES_25, ""))
        assertEquals(60L, FocusConfigPolicy.durationSeconds(FocusDurationOption.CUSTOM, "1"))
        assertEquals(28_800L, FocusConfigPolicy.durationSeconds(FocusDurationOption.CUSTOM, "480"))
        assertNull(FocusConfigPolicy.durationSeconds(FocusDurationOption.CUSTOM, "0"))
        assertNull(FocusConfigPolicy.durationSeconds(FocusDurationOption.CUSTOM, "481"))
        assertNull(FocusConfigPolicy.durationSeconds(FocusDurationOption.CUSTOM, "abc"))
    }

    @Test
    fun `duplicate tag lookup ignores case and surrounding spaces`() {
        assertEquals(
            codingTag,
            FocusConfigPolicy.findDuplicateTag("  编程  ", listOf(studyTag, codingTag))
        )
        assertEquals(
            Tag(id = 3, name = "Work"),
            FocusConfigPolicy.findDuplicateTag("work", listOf(Tag(id = 3, name = "Work")))
        )
    }

    @Test
    fun `prepare start returns a request without starting a session`() {
        val result = FocusConfigPolicy.prepareStart(
            selectedPlanId = 8,
            selectedTagId = codingTag.id,
            durationOption = FocusDurationOption.MINUTES_45,
            customMinutes = "",
            plans = listOf(Plan(id = 8, title = "实现 C2")),
            tags = listOf(codingTag),
            hasActiveSession = false
        )

        assertEquals(
            FocusConfigResult.Ready(FocusStartRequest(8, codingTag.id, 2_700L)),
            result
        )
    }

    @Test
    fun `prepare start blocks active session and ineligible plan`() {
        val activeResult = FocusConfigPolicy.prepareStart(
            selectedPlanId = 8,
            selectedTagId = codingTag.id,
            durationOption = FocusDurationOption.MINUTES_25,
            customMinutes = "",
            plans = listOf(Plan(id = 8, title = "实现 C2")),
            tags = listOf(codingTag),
            hasActiveSession = true
        )
        val completedResult = FocusConfigPolicy.prepareStart(
            selectedPlanId = 8,
            selectedTagId = codingTag.id,
            durationOption = FocusDurationOption.MINUTES_25,
            customMinutes = "",
            plans = listOf(Plan(id = 8, title = "实现 C2", status = PlanStatus.COMPLETED)),
            tags = listOf(codingTag),
            hasActiveSession = false
        )

        assertTrue(activeResult is FocusConfigResult.ActiveSessionExists)
        assertTrue(completedResult is FocusConfigResult.PlanNotEligible)
    }
}
