package com.scheduleplan.di

import com.scheduleplan.BuildConfig
import com.scheduleplan.data.prefs.SecureBackendKeyStore
import com.scheduleplan.data.remote.AiApiService
import com.scheduleplan.data.remote.ApiService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

internal object NetworkAccessPolicy {
    fun allows(requestUrl: HttpUrl, backendBaseUrl: HttpUrl, backendEnabled: Boolean): Boolean =
        backendEnabled ||
            requestUrl.scheme != backendBaseUrl.scheme ||
            requestUrl.host != backendBaseUrl.host ||
            requestUrl.port != backendBaseUrl.port
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides @Singleton
    fun provideFocusReportApi(retrofit: Retrofit, client: OkHttpClient): com.scheduleplan.data.remote.FocusReportApi {
        val reportClient = client.newBuilder().apply {
            interceptors().removeAll { it is HttpLoggingInterceptor }
        }.followRedirects(false).followSslRedirects(false).build()
        return retrofit.newBuilder().client(reportClient).build()
            .create(com.scheduleplan.data.remote.FocusReportApi::class.java)
    }

    // 由构建配置注入：local.properties 中 apiBaseUrl 可覆盖
    private const val BASE_URL = BuildConfig.API_BASE_URL
    private val BACKEND_BASE_URL = BASE_URL.toHttpUrl()

    @Provides
    @Singleton
    fun provideOkHttpClient(keyStore: SecureBackendKeyStore): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = BackendRequestPolicy.prepare(
                    request = chain.request(),
                    backendBaseUrl = BACKEND_BASE_URL,
                    backendEnabled = BuildConfig.BACKEND_ENABLED,
                    apiKey = keyStore.read()
                )
                chain.proceed(request)
            }
            .addInterceptor(
                HttpLoggingInterceptor().apply {
                    // BODY 级会把整个 SSE 响应体逐块记录，直连/流式被明显拖慢——降为 BASIC
                    level = HttpLoggingInterceptor.Level.BASIC
                }
            )
            // 3s：离线路径（缓存过期 fetch / 补录 import）快速失败，不再干等 10 秒；
            // 在线局域网 3s 足够；DeepSeek 直连 client 单独覆盖 15s 不受影响
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

    @Provides
    @Singleton
    fun provideRetrofit(client: OkHttpClient): Retrofit =
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()

    @Provides
    @Singleton
    fun provideApiService(retrofit: Retrofit): ApiService =
        retrofit.create(ApiService::class.java)

    @Provides
    @Singleton
    fun provideAiApiService(retrofit: Retrofit): AiApiService =
        retrofit.create(AiApiService::class.java)

    @Provides
    @Singleton
    fun provideFocusApiService(retrofit: Retrofit, client: OkHttpClient): com.scheduleplan.data.remote.FocusApiService {
        val focusClient = client.newBuilder().apply {
            interceptors().removeAll { it is HttpLoggingInterceptor }
        }.followRedirects(false).followSslRedirects(false).build()
        return retrofit.newBuilder().client(focusClient).build()
            .create(com.scheduleplan.data.remote.FocusApiService::class.java)
    }
    @Provides @Singleton
    fun provideFocusPlanOutcomeApi(retrofit: Retrofit, client: OkHttpClient): com.scheduleplan.data.remote.FocusPlanOutcomeApi {
        val focusClient = client.newBuilder().apply {
            interceptors().removeAll { it is HttpLoggingInterceptor }
        }.followRedirects(false).followSslRedirects(false).build()
        return retrofit.newBuilder().client(focusClient).build()
            .create(com.scheduleplan.data.remote.FocusPlanOutcomeApi::class.java)
    }
}
