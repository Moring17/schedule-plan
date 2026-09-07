package com.scheduleplan.data.prefs

import android.content.Context
import com.scheduleplan.BuildConfig
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

enum class AiRouteMode(val storedValue: String) {
    AUTO("auto"), BACKEND("backend"), DIRECT("direct");

    companion object {
        fun fromStored(value: String?): AiRouteMode =
            entries.firstOrNull { it.storedValue == value } ?: BACKEND
    }
}

enum class AiProvider(
    val storedValue: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String
) {
    DEEPSEEK("deepseek", "DeepSeek", "https://api.deepseek.com", "deepseek-v4-flash"),
    GLM("glm", "GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-5.2"),
    GPT("gpt", "GPT", "https://api.openai.com/v1", "gpt-5");

    companion object {
        fun fromStored(value: String?): AiProvider =
            entries.firstOrNull { it.storedValue == value } ?: DEEPSEEK
    }
}

/** 模型路由与手机直连设置；每个供应商独立保存 Key、模型和接口地址。 */
data class AiDirectSettings(
    val routeMode: AiRouteMode = if (BuildConfig.BACKEND_ENABLED) AiRouteMode.BACKEND else AiRouteMode.DIRECT,
    val provider: AiProvider = AiProvider.DEEPSEEK,
    val apiKey: String = "",
    val model: String = AiProvider.DEEPSEEK.defaultModel,
    val baseUrl: String = AiProvider.DEEPSEEK.defaultBaseUrl
) {
    val usable: Boolean
        get() = apiKey.isNotBlank() && model.isNotBlank() && baseUrl.startsWith("https://")

    val chatCompletionsUrl: String
        get() = "${baseUrl.trim().trimEnd('/')}/chat/completions"
}

private val Context.aiDirectDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ai_direct_preferences"
)

@Singleton
class AiDirectPreferences @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secureApiKeyStore: SecureApiKeyStore
) {
    val settings: Flow<AiDirectSettings> = context.aiDirectDataStore.data
        .onStart { migrateLegacyApiKey() }
        .map { prefs ->
            val provider = AiProvider.fromStored(prefs[KEY_PROVIDER])
            val legacyEnabled = prefs[KEY_ENABLED] ?: false
            AiDirectSettings(
                routeMode = if (!BuildConfig.BACKEND_ENABLED) {
                    AiRouteMode.DIRECT
                } else {
                    AiRouteMode.fromStored(
                        prefs[KEY_ROUTE_MODE] ?: if (legacyEnabled) AiRouteMode.AUTO.storedValue
                        else AiRouteMode.BACKEND.storedValue
                    )
                },
                provider = provider,
                apiKey = secureApiKeyStore.read(provider.storedValue).orEmpty(),
                model = prefs[modelKey(provider)]?.takeIf { it.isNotBlank() } ?: provider.defaultModel,
                baseUrl = prefs[baseUrlKey(provider)]?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl
            )
        }

    suspend fun setRouteMode(mode: AiRouteMode) {
        context.aiDirectDataStore.edit {
            it[KEY_ROUTE_MODE] = if (BuildConfig.BACKEND_ENABLED) mode.storedValue
            else AiRouteMode.DIRECT.storedValue
            it.remove(KEY_ENABLED)
        }
    }

    suspend fun setProvider(provider: AiProvider) {
        context.aiDirectDataStore.edit { it[KEY_PROVIDER] = provider.storedValue }
    }

    suspend fun saveProvider(provider: AiProvider, apiKey: String?, model: String, baseUrl: String) {
        if (!apiKey.isNullOrBlank()) secureApiKeyStore.write(apiKey, provider.storedValue)
        context.aiDirectDataStore.edit {
            it[modelKey(provider)] = model.trim()
            it[baseUrlKey(provider)] = baseUrl.trim().trimEnd('/')
            it[KEY_CREDENTIAL_VERSION] = (it[KEY_CREDENTIAL_VERSION] ?: 0) + 1
        }
    }

    suspend fun clearApiKey(provider: AiProvider) {
        secureApiKeyStore.clear(provider.storedValue)
        context.aiDirectDataStore.edit {
            it[KEY_CREDENTIAL_VERSION] = (it[KEY_CREDENTIAL_VERSION] ?: 0) + 1
        }
    }

    private suspend fun migrateLegacyApiKey() {
        val prefs = context.aiDirectDataStore.data.first()
        val legacyKey = prefs[KEY_API_KEY].orEmpty()
        if (legacyKey.isNotBlank() && secureApiKeyStore.read(AiProvider.DEEPSEEK.storedValue).isNullOrBlank()) {
            secureApiKeyStore.write(legacyKey, AiProvider.DEEPSEEK.storedValue)
        }
        if (legacyKey.isNotBlank() || prefs[KEY_MODEL] != null) {
            context.aiDirectDataStore.edit {
                prefs[KEY_MODEL]?.let { model -> it[modelKey(AiProvider.DEEPSEEK)] = model }
                it.remove(KEY_API_KEY)
                it.remove(KEY_MODEL)
                it[KEY_CREDENTIAL_VERSION] = (it[KEY_CREDENTIAL_VERSION] ?: 0) + 1
            }
        }
    }

    private companion object {
        val KEY_ENABLED = booleanPreferencesKey("direct_enabled")
        val KEY_ROUTE_MODE = stringPreferencesKey("route_mode")
        val KEY_PROVIDER = stringPreferencesKey("direct_provider")
        val KEY_API_KEY = stringPreferencesKey("direct_api_key")
        val KEY_MODEL = stringPreferencesKey("direct_model")
        val KEY_CREDENTIAL_VERSION = intPreferencesKey("credential_version")
        fun modelKey(provider: AiProvider) = stringPreferencesKey("direct_model_${provider.storedValue}")
        fun baseUrlKey(provider: AiProvider) = stringPreferencesKey("direct_base_url_${provider.storedValue}")
    }
}
