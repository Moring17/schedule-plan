package com.scheduleplan.data.focus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.scheduleplan.data.remote.FocusReportApi
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import javax.inject.Inject
import javax.inject.Singleton

class FocusReportFailure(val errorCode: String, val status: Int = 0, cause: Throwable? = null) : Exception(errorCode, cause) {
    val retryable get() = (status == 0 && errorCode != "INVALID_REPORT") || status == 429 || status in 500..599 || errorCode == "SESSION_NOT_COMPLETE"
    fun userMessage(): String = when (errorCode) {
        "FEATURE_DISABLED" -> "后端长期分析尚未启用；不会改用直连或推断缺失数据。"
        "AUTH_REQUIRED" -> "需要后端认证，请检查模型页中的连接与密钥。"
        "STALE_REPORT", "CANDIDATE_NOT_FOUND" -> "报告已变化，请刷新报告后重新选择建议。"
        "RANGE_TOO_BROAD", "OUTPUT_TOO_LARGE" -> "范围过大，请缩短日期或减少标签。"
        "INVALID_REPORT" -> "报告格式或版本不匹配，暂不能使用。"
        "INVALID_SCOPE" -> "请选择 1～5 个服务端标签及有效日期，UTC 范围最多 180 天。"
        "BACKEND_TARGET_CHANGED" -> "后端身份已变化，不能关联原有记录。"
        "ADVICE_STATE_CONFLICT", "ADVICE_NOT_ACCEPTED" -> "建议状态已变化，请刷新建议记录。"
        "APPLICATION_IDENTITY_MISMATCH", "APPLICATION_TAG_MISMATCH", "ADVICE_DURATION_MISMATCH", "APPLICATION_NOT_SUBSEQUENT" -> "本次会话不满足建议关联条件，未标为已应用。"
        else -> "暂不能完成请求，请检查连接后重试（$errorCode）。"
    }
}

@Singleton
class FocusReportClient @Inject constructor(private val api: FocusReportApi) {
    suspend fun report(scope: FocusReportScope): FocusTagReport = FocusReportContract.report(
        request { api.report(scope.primaryTagIds.sorted().joinToString(","), scope.dateFrom, scope.dateTo) }, scope)
    suspend fun advice(id: Long): FocusAdviceView {
        require(id > 0)
        val view = FocusReportContract.advice(request { api.advice(id) })
        if (view.id != id) throw FocusReportFailure("INVALID_REPORT")
        return view
    }
    suspend fun action(operation: String, id: Long?, body: String): FocusAdviceView {
        val view = FocusReportContract.advice(request {
        val request = body.toRequestBody(JSON)
        when (operation) {
            "CREATE" -> api.create(request)
            "DECISION" -> api.decide(requireNotNull(id), request)
            "APPLICATION" -> api.apply(requireNotNull(id), request)
            else -> error("Unknown action")
        }
        })
        if (id != null && view.id != id) throw FocusReportFailure("INVALID_REPORT")
        return view
    }
    private suspend fun request(call: suspend () -> Response<ResponseBody>): JsonObject {
        val response = call()
        val body = (response.body() ?: response.errorBody())?.use {
            val source = it.source(); source.request(64 * 1024L + 1)
            if (source.buffer.size > 64 * 1024) throw FocusReportFailure("OUTPUT_TOO_LARGE", response.code())
            source.readUtf8()
        }.orEmpty()
        if (!response.isSuccessful) {
            val code = runCatching { JsonParser.parseString(body).asJsonObject["detail"].asJsonObject["errorCode"].asString }
                .getOrNull()?.takeIf { it in ERRORS } ?: when (response.code()) {
                    401 -> "AUTH_REQUIRED"; 429 -> "RATE_LIMITED"; in 500..599 -> "SERVER_UNAVAILABLE"; else -> "HTTP_ERROR"
                }
            throw FocusReportFailure(code, response.code())
        }
        return try {
            val root = JsonParser.parseString(body).asJsonObject
            require(root["code"].asInt == 200)
            root["data"].asJsonObject
        } catch (_: Exception) { throw FocusReportFailure("INVALID_REPORT") }
    }
    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        val ERRORS = setOf("FEATURE_DISABLED", "AUTH_REQUIRED", "INVALID_FIELD", "RANGE_TOO_BROAD", "OUTPUT_TOO_LARGE",
            "STALE_REPORT", "CANDIDATE_NOT_FOUND", "REQUEST_CONFLICT", "ADVICE_NOT_FOUND", "ADVICE_STATE_CONFLICT",
            "ADVICE_NOT_ACCEPTED", "SESSION_NOT_FOUND", "SESSION_NOT_COMPLETE", "APPLICATION_IDENTITY_MISMATCH",
            "APPLICATION_TAG_MISMATCH", "APPLICATION_NOT_SUBSEQUENT", "SESSION_NOT_READY", "ADVICE_DURATION_MISMATCH")
    }
}
