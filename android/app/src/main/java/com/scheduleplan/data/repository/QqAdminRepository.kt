package com.scheduleplan.data.repository

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.scheduleplan.data.remote.QqAdminApiService
import com.scheduleplan.data.remote.dto.QqSection
import java.io.IOException
import kotlinx.coroutines.CancellationException
import retrofit2.Response

class QqAdminFailure(val code: String, val uncertain: Boolean = false, val httpStatus: Int? = null) : IOException(code)

interface QqAdminGateway {
    suspend fun capabilities(): JsonObject
    suspend fun overview(): JsonObject
    suspend fun runtime(scope: String): JsonObject
    suspend fun context(scope: String): JsonObject
    suspend fun groupAuto(scope: String): JsonObject
    suspend fun participation(scope: String): JsonObject
    suspend fun save(section: QqSection, scope: String?, body: JsonObject): JsonObject
}

class QqAdminRepository(private val api: QqAdminApiService, private val backendEnabled: Boolean) : QqAdminGateway {
    override suspend fun capabilities() = checked { api.capabilities() }
    override suspend fun overview() = checked { api.overview() }
    override suspend fun runtime(scope: String) = checked { api.runtime(scope.requireScope()) }
    override suspend fun context(scope: String) = checked { api.context(scope.requireScope()) }
    override suspend fun groupAuto(scope: String) = checked { api.groupAuto(scope.requireScope(group = true)) }
    override suspend fun participation(scope: String) = checked { api.participation(scope.requireScope(group = true)) }

    override suspend fun save(section: QqSection, scope: String?, body: JsonObject): JsonObject = checked(writing = true) {
        when (section) {
            QqSection.GLOBAL -> api.settings(body)
            QqSection.UPGRADE -> api.upgrade(body)
            QqSection.CONTEXT -> api.context(scope.requireScope(), body)
            QqSection.AUTO -> api.groupAuto(scope.requireScope(group = true), body)
            QqSection.TARGET -> {
                val (kind, id) = scope.requireScope().split(':')
                api.target(kind, id, body)
            }
        }
    }

    private suspend fun checked(writing: Boolean = false, call: suspend () -> Response<JsonObject>): JsonObject {
        if (!backendEnabled) throw QqAdminFailure("BACKEND_DISABLED")
        try {
            val response = call()
            if (!response.isSuccessful) {
                val parsed = runCatching { response.errorBody()?.use { body ->
                    val source = body.source()
                    source.request(65536)
                    JsonParser.parseString(source.readUtf8(minOf(source.buffer.size, 65536L))).asJsonObject
                } }.getOrNull()
                val detail = parsed?.get("detail")?.takeIf { it.isJsonObject }?.asJsonObject
                val reported = detail?.get("errorCode")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                val code = when {
                    response.code() == 401 -> "AUTH_REQUIRED"
                    reported in safeCodes -> reported!!
                    response.code() == 404 -> "QQ_ADMIN_NOT_AVAILABLE"
                    else -> "QQ_ADMIN_REQUEST_FAILED"
                }
                val uncertain = detail?.get("operationMayHaveApplied")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
                    ?: (writing && response.code() >= 500)
                throw QqAdminFailure(code, writing && uncertain, response.code())
            }
            val value = response.body() ?: throw QqAdminFailure("QQ_ADMIN_INVALID_RESPONSE", writing)
            check(value.get("code")?.asJsonPrimitive?.isNumber == true && value.get("code").asInt == 200)
            return value.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: throw QqAdminFailure("QQ_ADMIN_INVALID_RESPONSE", writing)
        } catch (error: CancellationException) { throw error
        } catch (error: QqAdminFailure) { throw error
        } catch (_: IOException) { throw QqAdminFailure("QQ_ADMIN_NETWORK_FAILED", writing)
        } catch (_: RuntimeException) { throw QqAdminFailure("QQ_ADMIN_INVALID_RESPONSE", writing) }
    }

    private fun String?.requireScope(group: Boolean = false): String {
        if (this == null || !Regex("^(private|group):[0-9]{5,12}$").matches(this)) throw QqAdminFailure("CONVERSATION_REQUIRED")
        if (group && !startsWith("group:")) throw QqAdminFailure("GROUP_REQUIRED")
        return this
    }

    companion object {
        private val safeCodes = setOf("AUTH_REQUIRED", "QQ_ADMIN_DISABLED", "QQ_ADMIN_TOKEN_UNAVAILABLE", "QQ_ADMIN_AUTH_FAILED",
            "QQ_ADMIN_UNREACHABLE", "QQ_ADMIN_UPSTREAM_TIMEOUT", "QQ_ADMIN_UPSTREAM_ERROR", "QQ_ADMIN_UPSTREAM_REJECTED",
            "QQ_ADMIN_INVALID_RESPONSE", "QQ_ADMIN_RESPONSE_TOO_LARGE", "QQ_ADMIN_REDIRECT_REJECTED", "INVALID_FIELD",
            "INVALID_TEXT", "INVALID_TARGET", "INVALID_TARGET_SETTING", "INVALID_UPGRADE_CONFIG", "INVALID_AUTO_CONFIG",
            "INVALID_AUTO_KEYWORDS", "INVALID_CONTEXT_CONFIG", "GROUP_REQUIRED", "CONVERSATION_REQUIRED", "NOT_FOUND",
            "STALE_UPGRADE_REFRESH_REQUIRED", "STALE_TARGET_REFRESH_REQUIRED", "STALE_AUTO_REFRESH_REQUIRED", "UPGRADE_NOT_READY")
    }
}
