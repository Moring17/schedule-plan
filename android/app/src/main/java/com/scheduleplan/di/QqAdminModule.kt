package com.scheduleplan.di

import com.scheduleplan.BuildConfig
import com.scheduleplan.data.prefs.SecureBackendKeyStore
import com.scheduleplan.data.remote.QqAdminApiService
import com.scheduleplan.data.repository.QqAdminGateway
import com.scheduleplan.data.repository.QqAdminRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.HttpUrl.Companion.toHttpUrl
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object QqAdminModule {
    @Provides @Singleton
    fun api(keyStore: SecureBackendKeyStore): QqAdminApiService {
        val base = BuildConfig.API_BASE_URL.toHttpUrl()
        val client = qqAdminHttpClient(base, BuildConfig.BACKEND_ENABLED, keyStore::read)
        return Retrofit.Builder().baseUrl(base).client(client).addConverterFactory(GsonConverterFactory.create())
            .build().create(QqAdminApiService::class.java)
    }

    @Provides @Singleton
    fun gateway(api: QqAdminApiService): QqAdminGateway = QqAdminRepository(api, BuildConfig.BACKEND_ENABLED)
}
