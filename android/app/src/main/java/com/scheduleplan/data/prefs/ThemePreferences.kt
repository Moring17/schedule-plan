package com.scheduleplan.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 主题风格：莫兰迪 / 液态玻璃。 */
enum class ThemeStyle(val key: String, val label: String) {
    MORANDI("morandi", "莫兰迪"),
    LIQUID("liquid", "液态玻璃");

    companion object {
        fun from(value: String?): ThemeStyle =
            entries.firstOrNull { it.key == value } ?: MORANDI
    }
}

/** 主题模式：跟随系统 / 亮色 / 暗色。 */
enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "亮色"),
    DARK("dark", "暗色");

    companion object {
        fun from(value: String?): ThemeMode =
            entries.firstOrNull { it.key == value } ?: SYSTEM
    }
}

data class ThemeSettings(
    val style: ThemeStyle = ThemeStyle.MORANDI,
    val mode: ThemeMode = ThemeMode.SYSTEM
)

private val Context.themeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "theme_preferences"
)

@Singleton
class ThemePreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {

    val settings: Flow<ThemeSettings> = context.themeDataStore.data.map { prefs ->
        ThemeSettings(
            style = ThemeStyle.from(prefs[KEY_STYLE]),
            mode = ThemeMode.from(prefs[KEY_MODE])
        )
    }

    suspend fun setStyle(style: ThemeStyle) {
        context.themeDataStore.edit { it[KEY_STYLE] = style.key }
    }

    suspend fun setMode(mode: ThemeMode) {
        context.themeDataStore.edit { it[KEY_MODE] = mode.key }
    }

    private companion object {
        val KEY_STYLE = stringPreferencesKey("theme_style")
        val KEY_MODE = stringPreferencesKey("theme_mode")
    }
}
