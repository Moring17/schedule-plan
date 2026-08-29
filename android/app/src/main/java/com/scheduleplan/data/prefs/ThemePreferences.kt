package com.scheduleplan.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 主题风格：莫兰迪 / 液态玻璃。决定玻璃质感与布局风格。 */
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

/** 配色方案：在两种风格之上叠加的调色板（参考橘瓣的个性化定制）。 */
enum class ThemePalette(val key: String, val label: String) {
    DEFAULT("default", "原色"),
    SAKURA("sakura", "樱粉"),
    HONEY("honey", "蜜橘"),
    MINT("mint", "薄荷"),
    LAVENDER("lavender", "暮紫"),
    OCEAN("ocean", "深海");

    companion object {
        fun from(value: String?): ThemePalette =
            entries.firstOrNull { it.key == value } ?: DEFAULT
    }
}

/** 思维链（思考内容）显示样式。 */
enum class ThinkingStyle(val key: String, val label: String) {
    LABEL("label", "仅标签"),
    EXPANDABLE("expandable", "可展开"),
    HIDDEN("hidden", "隐藏");

    companion object {
        fun from(value: String?): ThinkingStyle =
            entries.firstOrNull { it.key == value } ?: LABEL
    }
}

/** AI 头像装饰框样式。 */
enum class AvatarFrame(val key: String, val label: String) {
    NONE("none", "无框"),
    GRADIENT("gradient", "渐变环"),
    RING("ring", "双色环"),
    GLOW("glow", "柔光");

    companion object {
        fun from(value: String?): AvatarFrame =
            entries.firstOrNull { it.key == value } ?: NONE
    }
}

data class ThemeSettings(
    val style: ThemeStyle = ThemeStyle.MORANDI,
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val palette: ThemePalette = ThemePalette.DEFAULT,
    /** 聊天气泡不透明度：0.3（很透）~ 1.0（实色）。 */
    val bubbleOpacity: Float = 1.0f,
    val thinkingStyle: ThinkingStyle = ThinkingStyle.LABEL,
    val avatarFrame: AvatarFrame = AvatarFrame.NONE,
    /** 用户导入的字体文件绝对路径（filesDir 内），空为默认字体。 */
    val customFontPath: String = ""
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
            mode = ThemeMode.from(prefs[KEY_MODE]),
            palette = ThemePalette.from(prefs[KEY_PALETTE]),
            bubbleOpacity = (prefs[KEY_BUBBLE_OPACITY] ?: 1.0f).coerceIn(0.3f, 1.0f),
            thinkingStyle = ThinkingStyle.from(prefs[KEY_THINKING_STYLE]),
            avatarFrame = AvatarFrame.from(prefs[KEY_AVATAR_FRAME]),
            customFontPath = prefs[KEY_CUSTOM_FONT] ?: ""
        )
    }

    suspend fun setStyle(style: ThemeStyle) {
        context.themeDataStore.edit { it[KEY_STYLE] = style.key }
    }

    suspend fun setMode(mode: ThemeMode) {
        context.themeDataStore.edit { it[KEY_MODE] = mode.key }
    }

    suspend fun setPalette(palette: ThemePalette) {
        context.themeDataStore.edit { it[KEY_PALETTE] = palette.key }
    }

    suspend fun setBubbleOpacity(value: Float) {
        context.themeDataStore.edit { it[KEY_BUBBLE_OPACITY] = value.coerceIn(0.3f, 1.0f) }
    }

    suspend fun setThinkingStyle(style: ThinkingStyle) {
        context.themeDataStore.edit { it[KEY_THINKING_STYLE] = style.key }
    }

    suspend fun setAvatarFrame(frame: AvatarFrame) {
        context.themeDataStore.edit { it[KEY_AVATAR_FRAME] = frame.key }
    }

    suspend fun setCustomFontPath(path: String) {
        context.themeDataStore.edit { it[KEY_CUSTOM_FONT] = path }
    }

    private companion object {
        val KEY_STYLE = stringPreferencesKey("theme_style")
        val KEY_MODE = stringPreferencesKey("theme_mode")
        val KEY_PALETTE = stringPreferencesKey("theme_palette")
        val KEY_BUBBLE_OPACITY = floatPreferencesKey("bubble_opacity")
        val KEY_THINKING_STYLE = stringPreferencesKey("thinking_style")
        val KEY_AVATAR_FRAME = stringPreferencesKey("avatar_frame")
        val KEY_CUSTOM_FONT = stringPreferencesKey("custom_font_path")
    }
}
