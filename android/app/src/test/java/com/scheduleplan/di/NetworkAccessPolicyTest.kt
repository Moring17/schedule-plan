package com.scheduleplan.di

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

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

    @Test
    fun `backend request receives stored shared key`() {
        val request = Request.Builder()
            .url("https://backend.invalid/api/v1/plans")
            .build()

        val authenticated = BackendRequestPolicy.prepare(
            request = request,
            backendBaseUrl = backend,
            backendEnabled = true,
            apiKey = "stored-secret"
        )

        assertEquals("stored-secret", authenticated.header("X-API-Key"))
    }

    @Test
    fun `shared key is never attached to a different origin`() {
        val request = Request.Builder()
            .url("https://api.deepseek.com/chat/completions")
            .build()

        val prepared = BackendRequestPolicy.prepare(
            request = request,
            backendBaseUrl = backend,
            backendEnabled = true,
            apiKey = "stored-secret"
        )

        assertNull(prepared.header("X-API-Key"))
    }

    @Test(expected = IOException::class)
    fun `backend request fails locally when shared key is missing`() {
        BackendRequestPolicy.prepare(
            request = Request.Builder()
                .url("https://backend.invalid/api/v1/plans")
                .build(),
            backendBaseUrl = backend,
            backendEnabled = true,
            apiKey = null
        )
    }
}
