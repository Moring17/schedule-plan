package com.scheduleplan.data.sync.focus

import com.google.gson.JsonParser
import com.scheduleplan.data.remote.FocusPlanOutcomeApi
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit

class FocusPlanOutcomeTransportTest {
    @Test fun missingKeyDoesNotSendAndServerDiagnosticIsNotExposed(): Unit = runBlocking {
        val id = "018f0000-0000-7000-8000-000000000001"
        var sent = false
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            sent = true
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(503).message("synthetic")
                .header("Retry-After", "9999999")
                .body("""{"detail":{"errorCode":"private SQL/password diagnostic"}}""".toResponseBody()).build()
        }.build()
        val api = Retrofit.Builder().baseUrl("https://backend.invalid/api/v1/").client(http).build()
            .create(FocusPlanOutcomeApi::class.java)
        suspend fun failure(available: Boolean): FocusSyncFailure = try {
            HttpFocusPlanOutcomeTransport(api) { available }.put(id, "{}", 901)
            error("failure required")
        } catch (error: FocusSyncFailure) { error }
        assertEquals("AUTH_REQUIRED", failure(false).errorCode)
        assertFalse(sent)
        val unavailable = failure(true)
        assertEquals("SERVER_UNAVAILABLE", unavailable.errorCode)
        assertEquals(21_600_000L, unavailable.retryAfterMillis)
        assertFalse(unavailable.message!!.contains("private"))
    }
    @Test fun frozenAttachmentIsSentAndReceiptMustMatch(): Unit = runBlocking {
        val id = "018f0000-0000-7000-8000-000000000001"
        val body = """{"outcomeVersion":"focus-plan-outcome.v1","clientSessionId":"$id","clientUpdatedAt":"2026-09-30T02:25:00.000Z","planServerId":71,"observedAt":"2026-09-30T02:25:00.000Z","result":"DONE","unavailableReason":null,"source":"ANDROID_TERMINAL_PLAN_SNAPSHOT","mappingVersion":"plan-status.v1"}"""
        var wrong = false
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/api/v1/focus/sessions/$id/plan-outcome", request.url.encodedPath)
            assertEquals("PUT", request.method)
            assertEquals(body, Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            val receipt = JsonParser.parseString(body).asJsonObject
            receipt.addProperty("serverSessionId", if (wrong) 902 else 901)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body("""{"code":200,"message":"success","data":$receipt}""".toResponseBody()).build()
        }.build()
        val api = Retrofit.Builder().baseUrl("https://backend.invalid/api/v1/").client(http).build()
            .create(FocusPlanOutcomeApi::class.java)
        val transport = HttpFocusPlanOutcomeTransport(api) { true }
        transport.put(id, body, 901)
        wrong = true
        val failure = try { transport.put(id, body, 901); null } catch (error: FocusSyncFailure) { error }
        assertEquals("INVALID_OUTCOME_RECEIPT", failure?.errorCode)
    }
}
