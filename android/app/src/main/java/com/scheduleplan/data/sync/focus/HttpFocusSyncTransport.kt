package com.scheduleplan.data.sync.focus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.scheduleplan.data.remote.FocusApiService
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Typed, bounded HTTP adapter. Server messages and safeContext are never persisted or logged. */
class HttpFocusSyncTransport(private val api: FocusApiService,
    private val keyAvailable: () -> Boolean = { true }, private val now: () -> Long = System::currentTimeMillis
) : FocusSyncTransport {
    override suspend fun putManifest(clientId: String, body: String) = request(clientId) {
        api.putManifest(clientId, body.toRequestBody(JSON)) }
    override suspend fun putChunk(clientId: String, chunk: FocusChunkPayload) = request(clientId) {
        api.putChunk(clientId, chunk.dataType.name, chunk.chunkIndex, chunk.body.toRequestBody(JSON)) }
    override suspend fun getStatus(clientId: String) = request(clientId) { api.status(clientId) }

    private suspend fun request(id: String, call: suspend () -> Response<ResponseBody>): FocusRemoteStatus {
        FocusSyncCodec.identity(id)
        if (!keyAvailable()) throw FocusSyncFailure("AUTH_REQUIRED", 401)
        val response = call()
        val body = (response.body() ?: response.errorBody())?.use {
            val source = it.source()
            source.request(256 * 1024L + 1)
            if (source.buffer.size > 256 * 1024) throw FocusSyncFailure("INVALID_SERVER_STATUS")
            source.readUtf8()
        }.orEmpty()
        if (response.code() != 200) {
            val errorCode = runCatching {
                JsonParser.parseString(body).asJsonObject["detail"].asJsonObject["errorCode"].asString
            }.getOrNull()?.takeIf { it in KNOWN_ERRORS } ?: when (response.code()) {
                401 -> "AUTH_REQUIRED"; 429 -> "RATE_LIMITED"; in 500..599 -> "SERVER_UNAVAILABLE"; else -> "HTTP_ERROR"
            }
            val retryAfter = response.headers()["Retry-After"]?.let { value ->
                value.toLongOrNull()?.takeIf { it >= 0 }?.coerceAtMost(21_600)?.times(1000)
                    ?: runCatching { (ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant().toEpochMilli() - now()).coerceAtLeast(0) }.getOrNull()
            }
            throw FocusSyncFailure(errorCode, response.code(), retryAfter)
        }
        return try {
            val root = JsonParser.parseString(body).asJsonObject
            require(integer(root, "code") == 200L)
            val data = root["data"].asJsonObject
            val domains = data["domains"].asJsonObject
            require(domains.keySet() == FocusDataType.entries.map { it.name }.toSet())
            val parsedDomains = domains.entrySet().associate { (name, value) ->
                val domain = value.asJsonObject
                name to FocusDomainStatus(integer(domain, "expectedRecords").toIntExact(),
                    integer(domain, "requiredRecords").toIntExact(), integer(domain, "receivedRecords").toIntExact(),
                    domain["receivedChunks"].asJsonArray.map { number ->
                        require(number.isJsonPrimitive && number.asJsonPrimitive.isNumber)
                        require(number.asString.matches(Regex("0|[1-9][0-9]*")))
                        number.asString.toInt()
                    }, string(domain, "state"))
            }
            FocusRemoteStatus(integer(data, "serverSessionId"), string(data, "clientSessionId"),
                string(data, "clientUpdatedAt"), string(data, "state"), parsedDomains)
        } catch (_: Exception) { throw FocusSyncFailure("INVALID_SERVER_STATUS") }
    }
    private fun integer(value: JsonObject, key: String): Long {
        val number = value[key]
        require(number.isJsonPrimitive && number.asJsonPrimitive.isNumber && number.asString.matches(Regex("0|[1-9][0-9]*")))
        return number.asString.toLong()
    }
    private fun Long.toIntExact(): Int { require(this in 0..Int.MAX_VALUE); return toInt() }
    private fun string(value: JsonObject, key: String): String {
        val text = value[key]; require(text.isJsonPrimitive && text.asJsonPrimitive.isString); return text.asString
    }
    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        val KNOWN_ERRORS = setOf("AUTH_REQUIRED", "MANIFEST_NOT_FOUND", "INVALID_FIELD", "INVALID_TERMINAL_SESSION",
            "UNSUPPORTED_ENUM_VALUE", "COUNT_MISMATCH", "STALE_CLIENT_REVISION", "FINALIZED_SESSION_IMMUTABLE",
            "MANIFEST_DIGEST_CONFLICT", "CHUNK_DIGEST_CONFLICT", "PAYLOAD_TOO_LARGE", "UNSUPPORTED_CONTRACT_VERSION",
            "RAW_PHYSIOLOGY_DISABLED", "RATE_LIMITED", "SERVER_UNAVAILABLE")
    }
}
