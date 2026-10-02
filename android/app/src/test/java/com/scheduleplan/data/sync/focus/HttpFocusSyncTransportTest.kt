package com.scheduleplan.data.sync.focus

import com.google.gson.Gson
import com.scheduleplan.data.remote.FocusApiService
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.Response
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody

class HttpFocusSyncTransportTest {
    @Test fun missingKeyDoesNotMakeAnyHttpCall() = runBlocking {
        var calls = 0
        val api = responseApi { calls++; Response.error(401, "private response".toResponseBody()) }
        val failure = try { HttpFocusSyncTransport(api, { false }).getStatus(ID); null }
            catch (error: FocusSyncFailure) { error }
        assertEquals("AUTH_REQUIRED", failure?.errorCode)
        assertEquals(0, calls)
    }
    @Test fun unsafeServerMessageIsDiscardedAndRetryAfterIsPreserved() = runBlocking {
        val api = responseApi { Response.error(
            "{\"detail\":{\"errorCode\":\"secret-unknown-code\",\"message\":\"private physiological payload\"}}".toResponseBody(),
            okhttp3.Response.Builder().request(okhttp3.Request.Builder().url("http://127.0.0.1/").build())
                .protocol(okhttp3.Protocol.HTTP_1_1).code(429).message("synthetic")
                .header("Retry-After", "120").build()) }
        val failure = try { HttpFocusSyncTransport(api).getStatus(ID); null }
            catch (error: FocusSyncFailure) { error }
        assertEquals("RATE_LIMITED", failure?.errorCode)
        assertEquals(120_000L, failure?.retryAfterMillis)
        assertFalse(failure!!.message.orEmpty().contains("private"))
    }
    private fun responseApi(response: () -> Response<ResponseBody>) = object : FocusApiService {
        override suspend fun putManifest(id: String, body: RequestBody) = response()
        override suspend fun putChunk(id: String, type: String, index: Int, body: RequestBody) = response()
        override suspend fun status(id: String) = response()
    }
    private companion object { const val ID = "018f0000-0000-7000-8000-000000000001" }
    @Test fun sendsFrozenChunkBytesWithoutConverterReencoding() = runBlocking {
        val captured = AtomicReference<String>()
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val id = "018f0000-0000-7000-8000-000000000001"
        val revision = "2026-09-30T02:25:00.000Z"
        val status = FocusRemoteStatus(123, id, revision, "COMPLETE", FocusDataType.entries.associate {
            it.name to FocusDomainStatus(0, 0, 0, emptyList(), "NOT_REQUIRED") })
        val serving = thread(isDaemon = true) { server.accept().use { socket ->
            val input = socket.getInputStream().buffered()
            fun line(): String = buildString {
                while (true) { val byte = input.read(); if (byte == -1 || byte == 10) break
                    if (byte != 13) append(byte.toChar()) }
            }
            line()
            var length = 0
            while (true) { val header = line(); if (header.isEmpty()) break
                if (header.startsWith("Content-Length:", true)) length = header.substringAfter(':').trim().toInt() }
            val request = ByteArray(length)
            var received = 0
            while (received < length) { val size = input.read(request, received, length - received)
                check(size > 0); received += size }
            captured.set(request.toString(Charsets.UTF_8))
            val body = ("{\"code\":200,\"message\":\"success\",\"data\":" + Gson().toJson(status) + "}").toByteArray()
            socket.getOutputStream().use {
                it.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                it.write(body)
            }
        } }
        try {
            val api = Retrofit.Builder().baseUrl("http://127.0.0.1:${server.localPort}/api/v1/")
                .client(OkHttpClient()).build().create(FocusApiService::class.java)
            val transport = HttpFocusSyncTransport(api)
            val packet = SensorPacketRecord(1, 0, "2026-09-30T02:01:00.123Z", 76,
                "DEVICE", listOf(800, 820), null, "DETECTED")
            val chunk = FocusSyncCodec.chunks(id, revision, FocusDataType.SENSOR_PACKETS, listOf(packet)).single()
            assertEquals(123L, transport.putChunk(id, chunk).serverSessionId)
            assertEquals(chunk.body, captured.get())
        } finally { server.close(); serving.join(1000) }
    }
}
