package com.scheduleplan.data.prefs

import android.content.Context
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

/** 离线直连设置：PC 后端不可达时，App 直接调 DeepSeek。 */
data class AiDirectSettings(
    val enabled: Boolean = false,
    val apiKey: String = "",
    val model: String = DEFAULT_MODEL
) {
    val usable: Boolean get() = enabled && apiKey.isNotBlank()

    companion object {
        const val DEFAULT_MODEL = "deepseek-v4-flash"
    }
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
            AiDirectSettings(
                enabled = prefs[KEY_ENABLED] ?: false,
                apiKey = secureApiKeyStore.read().orEmpty(),
                model = prefs[KEY_MODEL]?.takeIf { it.isNotBlank() } ?: AiDirectSettings.DEFAULT_MODEL
            )
        }

    suspend fun setEnabled(enabled: Boolean) {
        context.aiDirectDataStore.edit { it[KEY_ENABLED] = enabled }
    }

    suspend fun setApiKey(key: String) {
        secureApiKeyStore.write(key)
        context.aiDirectDataStore.edit {
            it.remove(KEY_API_KEY)
            it[KEY_CREDENTIAL_VERSION] = (it[KEY_CREDENTIAL_VERSION] ?: 0) + 1
        }
    }

    suspend fun setModel(model: String) {
        context.aiDirectDataStore.edit { it[KEY_MODEL] = model.trim() }
    }

    private suspend fun migrateLegacyApiKey() {
        val legacyKey = context.aiDirectDataStore.data.first()[KEY_API_KEY].orEmpty()
        if (legacyKey.isNotBlank() && secureApiKeyStore.read().isNullOrBlank()) {
            secureApiKeyStore.write(legacyKey)
        }
        if (legacyKey.isNotBlank()) {
            context.aiDirectDataStore.edit {
                it.remove(KEY_API_KEY)
                it[KEY_CREDENTIAL_VERSION] = (it[KEY_CREDENTIAL_VERSION] ?: 0) + 1
            }
        }
    }

    private companion object {
        val KEY_ENABLED = booleanPreferencesKey("direct_enabled")
        val KEY_API_KEY = stringPreferencesKey("direct_api_key")
        val KEY_MODEL = stringPreferencesKey("direct_model")
        val KEY_CREDENTIAL_VERSION = intPreferencesKey("credential_version")
    }
}
