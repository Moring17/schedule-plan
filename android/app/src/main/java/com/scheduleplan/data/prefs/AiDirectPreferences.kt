package com.scheduleplan.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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
    @ApplicationContext private val context: Context
) {

    val settings: Flow<AiDirectSettings> = context.aiDirectDataStore.data.map { prefs ->
        AiDirectSettings(
            enabled = prefs[KEY_ENABLED] ?: false,
            apiKey = prefs[KEY_API_KEY] ?: "",
            model = prefs[KEY_MODEL]?.takeIf { it.isNotBlank() } ?: AiDirectSettings.DEFAULT_MODEL
        )
    }

    suspend fun setEnabled(enabled: Boolean) {
        context.aiDirectDataStore.edit { it[KEY_ENABLED] = enabled }
    }

    suspend fun setApiKey(key: String) {
        context.aiDirectDataStore.edit { it[KEY_API_KEY] = key.trim() }
    }

    suspend fun setModel(model: String) {
        context.aiDirectDataStore.edit { it[KEY_MODEL] = model.trim() }
    }

    private companion object {
        val KEY_ENABLED = booleanPreferencesKey("direct_enabled")
        val KEY_API_KEY = stringPreferencesKey("direct_api_key")
        val KEY_MODEL = stringPreferencesKey("direct_model")
    }
}
