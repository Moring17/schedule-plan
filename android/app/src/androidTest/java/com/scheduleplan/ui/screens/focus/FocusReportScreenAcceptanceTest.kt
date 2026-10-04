package com.scheduleplan.ui.screens.focus

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.scheduleplan.data.focus.*
import com.scheduleplan.data.local.entity.TagEntity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FocusReportScreenAcceptanceTest {
    @get:Rule val compose = createComposeRule()
    @Test fun branchesRemainIndependentAndAiOnlyPreparesDraft() {
        var drafts = 0
        val scope = FocusReportScope.last28Days(listOf(3L))
        val tag = FocusReportTag(3, "合成学习", "LATEST_SESSION_NAME_SNAPSHOT",
            mapOf("total" to JsonPrimitive(5), "behaviorValid" to JsonPrimitive(5), "excluded" to JsonPrimitive(0),
                "independentPlans" to JsonPrimitive(2), "knownPlanOutcomes" to JsonPrimitive(2), "unknownPlanOutcomes" to JsonPrimitive(3),
                "rrCapability" to JsonPrimitive(0), "rrValid" to JsonPrimitive(0), "reasonCounts" to JsonObject(), "versionCounts" to JsonObject()),
            FocusAvailability("READY", "ACCUMULATING", "UNAVAILABLE"),
            FocusReportBehavior("m8d-d1-behavior-v1", mapOf("startDeviationMillis" to FocusMetric(0, 5, null, null, null)), null, emptyList(), 0),
            JsonObject().apply { addProperty("unavailableReason", "NEED_FIVE_PAIRED_PLANS"); addProperty("basis", "TERMINAL_PLAN_OBSERVATION_NOT_CAUSAL") },
            FocusReportPhysiology("m8d-d1-v1", "NO_RR_VALID_SESSIONS", emptyMap(), emptyMap(), emptyMap(), null, null, null, "NEED_FIVE_RR_SESSIONS"))
        val report = FocusTagReport("focus-tag-report.v1", "m8f-f5-advice-v1", scope.wire(), scope.dateTo,
            "a".repeat(64), 5, listOf(tag), emptyList(), emptyList(), 0, listOf("DESCRIPTIVE_NOT_CAUSAL"))
        compose.setContent {
            MaterialTheme { FocusReportContent(FocusReportUiState(tags = listOf(TagEntity(id = 1, name = "未同步")),
                report = report), onTag = {}, onDates = { _, _ -> }, onLoad = {}, onDecide = { _, _ -> },
                onRefreshAdvice = {}, onUseAdvice = {}, onDraft = { drafts++ }) }
        }
        compose.onNodeWithText("行为：可用").assertIsDisplayed()
        compose.onNodeWithText("计划关联：数据积累中").assertIsDisplayed()
        compose.onNodeWithText("生理：不可用").assertIsDisplayed()
        compose.onNodeWithText("未同步（未同步服务端 ID）").assertIsNotEnabled()
        compose.onNodeWithText("准备 AI 解释草稿").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, drafts) }
    }
}
