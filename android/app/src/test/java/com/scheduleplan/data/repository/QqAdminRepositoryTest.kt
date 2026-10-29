package com.scheduleplan.data.repository

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.scheduleplan.data.remote.QqAdminApiService
import com.scheduleplan.data.remote.dto.QqSection
import com.scheduleplan.di.qqAdminHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response as HttpResponse
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class QqAdminRepositoryTest {
    @Test fun `runtime request carries explicit selected scope and rejects invalid scope locally`() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            assertEquals("GET", chain.request().method)
            assertEquals("/api/v1/qq-admin/runtime", chain.request().url.encodedPath)
            assertEquals("group:20001", chain.request().url.queryParameter("conversation"))
            HttpResponse.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body("""{"code":200,"data":{"conversation":"group:20001"}}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val api = Retrofit.Builder().baseUrl("https://synthetic.invalid/api/v1/").client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(QqAdminApiService::class.java)
        val repository = QqAdminRepository(api, true)
        assertEquals("group:20001", repository.runtime("group:20001").get("conversation").asString)
        try { repository.runtime("group:bad"); fail("invalid scope must stay local") }
        catch (error: QqAdminFailure) { assertEquals("CONVERSATION_REQUIRED", error.code) }
        assertEquals(1, calls)
    }
    @Test fun `503 Retry After zero cannot replay a control write`() = runBlocking {
        ServerSocket(0, 2, java.net.InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 2000
            val calls = AtomicInteger()
            val responder = thread(isDaemon = true) {
                try {
                    repeat(2) {
                        server.accept().use { socket ->
                            socket.soTimeout = 2000
                            val input = socket.getInputStream().bufferedReader()
                            var length = 0
                            while (true) {
                                val line = input.readLine() ?: break
                                if (line.isEmpty()) break
                                if (line.startsWith("Content-Length:", true)) length = line.substringAfter(':').trim().toInt()
                            }
                            repeat(length) { input.read() }
                            calls.incrementAndGet()
                            val body = """{"detail":{"errorCode":"QQ_ADMIN_UNREACHABLE","operationMayHaveApplied":false}}"""
                            socket.getOutputStream().write(("HTTP/1.1 503 Unavailable\r\nContent-Length: ${body.length}\r\nRetry-After: 0\r\nConnection: close\r\nContent-Type: application/json\r\n\r\n" + body).toByteArray())
                            socket.getOutputStream().flush()
                        }
                    }
                } catch (_: SocketTimeoutException) { /* no second request is the expected path */ }
            }
            val base = "http://localhost:${server.localPort}/api/v1/".toHttpUrl()
            val api = Retrofit.Builder().baseUrl(base).client(qqAdminHttpClient(base, true) { "synthetic-key" })
                .addConverterFactory(GsonConverterFactory.create()).build().create(QqAdminApiService::class.java)
            try {
                QqAdminRepository(api, true).save(QqSection.GLOBAL, null, JsonParser.parseString("""{"replyPaused":true}""").asJsonObject)
                fail("upstream is unavailable")
            } catch (error: QqAdminFailure) { assertEquals(503, error.httpStatus) }
            responder.join(3000)
            assertEquals("control writes must never be replayed", 1, calls.get())
        }
    }

    @Test fun `offline build does not contact backend`() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { calls++; error("must not contact backend") }.build()
        val api = Retrofit.Builder().baseUrl("https://synthetic.invalid/api/v1/").client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(QqAdminApiService::class.java)
        try {
            QqAdminRepository(api, false).overview()
            fail("offline build must fail closed")
        } catch (error: QqAdminFailure) { assertEquals("BACKEND_DISABLED", error.code) }
        assertEquals(0, calls)
    }

    @Test fun `write conflict is preserved without automatic replay`() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            HttpResponse.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(409).message("synthetic")
                .body("""{"detail":{"errorCode":"STALE_UPGRADE_REFRESH_REQUIRED","operationMayHaveApplied":false}}"""
                    .toResponseBody("application/json".toMediaType())).build()
        }.build()
        val api = Retrofit.Builder().baseUrl("https://synthetic.invalid/api/v1/").client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(QqAdminApiService::class.java)
        try {
            QqAdminRepository(api, true).save(QqSection.UPGRADE, null,
                JsonParser.parseString("""{"version":8,"features":{"natural":false}}""").asJsonObject)
            fail("conflict must require review")
        } catch (error: QqAdminFailure) {
            assertEquals("STALE_UPGRADE_REFRESH_REQUIRED", error.code)
            assertFalse(error.uncertain)
            assertEquals(409, error.httpStatus)
        }
        assertEquals(1, calls)
    }
}
