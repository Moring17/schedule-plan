package com.scheduleplan.di

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkAccessPolicyTest {
    private val backend = "https://backend.invalid/api/v1/".toHttpUrl()

    @Test
    fun `disabled backend blocks backend host but allows direct model hosts`() {
        assertFalse(
            NetworkAccessPolicy.allows(
                "https://backend.invalid/api/v1/ai/chat".toHttpUrl(),
                backend,
                backendEnabled = false
            )
        )
        listOf(
            "https://open.bigmodel.cn/api/paas/v4/chat/completions",
            "https://api.openai.com/v1/chat/completions",
            "https://api.deepseek.com/chat/completions"
        ).forEach { directModelUrl ->
            assertTrue(
                NetworkAccessPolicy.allows(
                    directModelUrl.toHttpUrl(),
                    backend,
                    backendEnabled = false
                )
            )
        }
    }

    @Test
    fun `enabled backend allows backend host`() {
        assertTrue(
            NetworkAccessPolicy.allows(
                "https://backend.invalid/api/v1/ai/chat".toHttpUrl(),
                backend,
                backendEnabled = true
            )
        )
    }
}
