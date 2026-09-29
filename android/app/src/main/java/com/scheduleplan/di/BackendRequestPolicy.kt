package com.scheduleplan.di

import okhttp3.HttpUrl
import okhttp3.Request
import java.io.IOException

internal object BackendRequestPolicy {
    private const val API_KEY_HEADER = "X-API-Key"

    fun prepare(
        request: Request,
        backendBaseUrl: HttpUrl,
        backendEnabled: Boolean,
        apiKey: String?
    ): Request {
        if (!NetworkAccessPolicy.allows(request.url, backendBaseUrl, backendEnabled)) {
            throw IOException("当前构建未启用后端")
        }
        if (!request.url.hasSameOriginAs(backendBaseUrl)) return request

        val key = apiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IOException("后端 API Key 未配置")
        return request.newBuilder()
            .header(API_KEY_HEADER, key)
            .build()
    }

    private fun HttpUrl.hasSameOriginAs(other: HttpUrl): Boolean =
        scheme == other.scheme && host == other.host && port == other.port
}
