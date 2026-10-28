package com.scheduleplan.di

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.TimeUnit

internal fun qqAdminHttpClient(base: HttpUrl, enabled: Boolean, key: () -> String?): OkHttpClient =
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS).writeTimeout(5, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val url = chain.request().url
            if (url.scheme != base.scheme || url.host != base.host || url.port != base.port) throw IOException("QQ_ADMIN_ORIGIN_REJECTED")
            var request = BackendRequestPolicy.prepare(chain.request(), base, enabled, key())
            request.body?.let { body ->
                // retryOnConnectionFailure(false) alone still allows 503 Retry-After: 0 follow-ups.
                // A one-shot control body prevents all transparent retransmission by OkHttp.
                val singleUse = object : RequestBody() {
                    override fun contentType() = body.contentType()
                    override fun contentLength() = body.contentLength()
                    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
                    override fun isOneShot() = true
                }
                request = request.newBuilder().method(request.method, singleUse).build()
            }
            chain.proceed(request)
        }.build()
