package com.scheduleplan.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiDirectSettingsTest {
    @Test
    fun providerDefaultsUseOfficialChatCompletionBases() {
        assertEquals("https://api.deepseek.com", AiProvider.DEEPSEEK.defaultBaseUrl)
        assertEquals("https://open.bigmodel.cn/api/paas/v4", AiProvider.GLM.defaultBaseUrl)
        assertEquals("https://api.openai.com/v1", AiProvider.GPT.defaultBaseUrl)
    }

    @Test
    fun chatUrlNormalizesTrailingSlash() {
        val settings = AiDirectSettings(
            provider = AiProvider.GLM,
            apiKey = "test-key",
            model = "glm-test",
            baseUrl = "https://example.com/v4/"
        )
        assertEquals("https://example.com/v4/chat/completions", settings.chatCompletionsUrl)
        assertTrue(settings.usable)
    }

    @Test
    fun directConfigRejectsHttpOrMissingCredentials() {
        assertFalse(AiDirectSettings(baseUrl = "http://example.com", apiKey = "key").usable)
        assertFalse(AiDirectSettings(apiKey = "").usable)
    }
}
