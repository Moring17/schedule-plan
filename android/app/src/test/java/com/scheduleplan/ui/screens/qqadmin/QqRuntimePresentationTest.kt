package com.scheduleplan.ui.screens.qqadmin

import com.google.gson.JsonParser
import com.scheduleplan.data.remote.dto.QqRuntimeSnapshot
import org.junit.Assert.*
import org.junit.Test

class QqRuntimePresentationTest {
    @Test fun `online and idle can coexist with a structured model error`() {
        val value = JsonParser.parseString("""{"conversation":"group:20001","observedAt":"synthetic-time","runtime":{"gateway":{"connected":true,"online":true},"busy":false,"lastError":"MODEL_TOOL_RESPONSE_INVALID","memoryError":"MEMORY_EXTRACTION_FAILED","historyError":null}}""").asJsonObject
        val result = QqRuntimeSnapshot.parse(value, "group:20001")
        assertTrue(result.qqOnline); assertFalse(result.busy)
        assertEquals("MODEL_TOOL_RESPONSE_INVALID", result.lastError)
        assertTrue(qqRuntimeErrorText(result.lastError!!).contains("结构校验"))
        assertEquals("MEMORY_EXTRACTION_FAILED", result.memoryError)
        assertTrue(qqRuntimeErrorText(result.memoryError!!).contains("记忆维护失败"))
    }

    @Test fun `arbitrary upstream error text never reaches presentation`() {
        val value = JsonParser.parseString("""{"conversation":"group:20001","observedAt":"synthetic-time","runtime":{"gateway":{"connected":true,"online":true},"busy":false,"lastError":"private-body-sentinel <token>","memoryError":null,"historyError":null}}""").asJsonObject
        val error = QqRuntimeSnapshot.parse(value, "group:20001").lastError!!
        assertEquals("OTHER", error)
        assertFalse(qqRuntimeErrorText(error).contains("private-body-sentinel"))
    }

    @Test fun `failure explanations distinguish quota and history from model formatting`() {
        assertTrue(qqRuntimeErrorText("UPGRADE_CALL_QUOTA").contains("上限"))
        assertTrue(qqRuntimeErrorText("GROUP_HISTORY_UNAVAILABLE").contains("历史"))
        assertTrue(qqRuntimeReadFailure("QQ_ADMIN_NOT_AVAILABLE").contains("已有配置控制仍可使用"))
    }
}
