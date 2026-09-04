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

/**
 * 主题壳排布：不改变页面信息架构，只决定全局表面和背景的呈现方式。
 * 旧 key 保持不变，已有用户的莫兰迪/液态玻璃偏好可直接兼容。
 */
enum class ThemeStyle(val key: String, val label: String) {
    PAPER("paper", "赴约纸页"),
    CLIENT("client", "客户端简洁"),
    OFFICIAL("official", "黑白版");

    companion object {
        fun from(value: String?): ThemeStyle = when (value) {
            // 兼容升级前已经保存的样式 key。
            "morandi", "stacked" -> PAPER
            "liquid" -> CLIENT
            else -> entries.firstOrNull { it.key == value } ?: PAPER
        }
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
enum class ThemePalette(val key: String, val label: String, val note: String) {
    DEFAULT("default", "初始原色", "保留最初设计"),
    REDLEAF("redleaf", "红叶纸", "温暖、安静"),
    BLUE("blue", "晴空蓝", "澄蓝、轻亮"),
    SAKURA("sakura", "樱雾粉", "旧粉、柔和"),
    WISTERIA("wisteria", "紫藤暮", "灰紫、安静"),
    TIDE("tide", "潮汐青", "海盐、透气"),
    AMBER("amber", "蜜糖琥珀", "茶金、松软");

    companion object {
        fun from(value: String?): ThemePalette = when (value) {
            // 旧版自定义色板迁移到最接近的 Fuyue 色板。
            "honey" -> AMBER
            "mint" -> TIDE
            "lavender" -> WISTERIA
            "ocean" -> BLUE
            else -> entries.firstOrNull { it.key == value } ?: DEFAULT
        }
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
    val style: ThemeStyle = ThemeStyle.PAPER,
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
