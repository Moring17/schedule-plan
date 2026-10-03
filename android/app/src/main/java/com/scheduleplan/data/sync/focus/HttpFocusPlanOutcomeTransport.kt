package com.scheduleplan.data.sync.focus

import com.google.gson.JsonParser
import com.scheduleplan.data.remote.FocusPlanOutcomeApi
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

fun interface FocusPlanOutcomeTransport {
    suspend fun put(clientId: String, body: String, serverSessionId: Long)
}

/** Only receipts matching the frozen attachment and the completed server identity are accepted. */
class HttpFocusPlanOutcomeTransport(private val api: FocusPlanOutcomeApi,
    private val keyAvailable: () -> Boolean) : FocusPlanOutcomeTransport {
    override suspend fun put(clientId: String, body: String, serverSessionId: Long) {
        FocusSyncCodec.identity(clientId)
        require(serverSessionId > 0 && body.toByteArray(Charsets.UTF_8).size <= 16 * 1024)
        if (!keyAvailable()) throw FocusSyncFailure("AUTH_REQUIRED", 401)
        val response = api.put(clientId, body.toRequestBody("application/json; charset=utf-8".toMediaType()))
        val content = (response.body() ?: response.errorBody())?.use {
            val source = it.source()
            source.request(16 * 1024L + 1)
            if (source.buffer.size > 16 * 1024) throw FocusSyncFailure("INVALID_OUTCOME_RECEIPT")
            source.readUtf8()
        }.orEmpty()
        if (response.code() != 200) {
            val code = runCatching { JsonParser.parseString(content).asJsonObject["detail"]
                .asJsonObject["errorCode"].asString }.getOrNull()?.takeIf { it in ERRORS }
                ?: when (response.code()) { 401 -> "AUTH_REQUIRED"; 429 -> "RATE_LIMITED"
                    in 500..599 -> "SERVER_UNAVAILABLE"; else -> "HTTP_ERROR" }
            val retryAfter = response.headers()["Retry-After"]?.toLongOrNull()
                ?.takeIf { it >= 0 }?.coerceAtMost(21_600)?.times(1000)
            throw FocusSyncFailure(code, response.code(), retryAfter)
        }
        try {
            val root = JsonParser.parseString(content).asJsonObject
            require(root["code"].isJsonPrimitive && root["code"].asJsonPrimitive.isNumber && root["code"].asString == "200")
            val data = root["data"].asJsonObject.deepCopy()
            val sid = data.remove("serverSessionId")
            require(sid.isJsonPrimitive && sid.asJsonPrimitive.isNumber && sid.asString == serverSessionId.toString())
            val expected = JsonParser.parseString(body).asJsonObject
            require(expected["clientSessionId"].asString == clientId && data == expected)
        } catch (_: Exception) { throw FocusSyncFailure("INVALID_OUTCOME_RECEIPT") }
    }
    private companion object {
        val ERRORS = setOf("AUTH_REQUIRED", "SESSION_NOT_FOUND", "SESSION_NOT_COMPLETE", "INVALID_FIELD",
            "OUTCOME_REVISION_MISMATCH", "OUTCOME_OBSERVATION_MISMATCH", "OUTCOME_PLAN_MISMATCH",
            "OUTCOME_CONFLICT", "SERVER_UNAVAILABLE", "RATE_LIMITED", "UNSUPPORTED_ENUM_VALUE")
    }
}
