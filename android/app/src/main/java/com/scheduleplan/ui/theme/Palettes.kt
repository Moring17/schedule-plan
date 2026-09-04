package com.scheduleplan.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.scheduleplan.data.prefs.ThemePalette

/**
 * Fuyue `@fuyue/ui/appearance` 的六套 MIT 主题 token 的 Compose 映射。
 * 原始三色（纸面、重点色、柔色）及 Showcase 文字/边线 token 保持一致，
 * 再映射到 Material 3 色位；DEFAULT 继续使用 Schedule Plan 最初配色。
 */
private data class AppearancePalette(
    val paper: Long,
    val raised: Long,
    val muted: Long,
    val ink: Long,
    val inkSoft: Long,
    val line: Long,
    val accent: Long,
    val accentDeep: Long,
    val accentSoft: Long
)

private val palettes = mapOf(
    ThemePalette.REDLEAF to AppearancePalette(
        paper = 0xFFF2EDE3, raised = 0xFFFFFDFA, muted = 0xFFEAE3D8,
        ink = 0xFF2D2825, inkSoft = 0xFF726A64, line = 0xFFDDD2C7,
        accent = 0xFF7A3437, accentDeep = 0xFF552326, accentSoft = 0xFFD8C6B3
    ),
    ThemePalette.BLUE to AppearancePalette(
        paper = 0xFFF5F8FC, raised = 0xFFFCFDFE, muted = 0xFFEAF0F6,
        ink = 0xFF243447, inkSoft = 0xFF61748A, line = 0xFFD3DCE6,
        accent = 0xFF4D73A3, accentDeep = 0xFF345273, accentSoft = 0xFFDCE8F4
    ),
    ThemePalette.SAKURA to AppearancePalette(
        paper = 0xFFFAF5F4, raised = 0xFFFFFDFC, muted = 0xFFF1E8E8,
        ink = 0xFF3C3032, inkSoft = 0xFF756569, line = 0xFFE1D5D7,
        accent = 0xFF8D5B66, accentDeep = 0xFF65404A, accentSoft = 0xFFEADADD
    ),
    ThemePalette.WISTERIA to AppearancePalette(
        paper = 0xFFF7F5F7, raised = 0xFFFFFDFD, muted = 0xFFEEEBF0,
        ink = 0xFF352F39, inkSoft = 0xFF6F6875, line = 0xFFDDD8E0,
        accent = 0xFF6E6179, accentDeep = 0xFF4D4356, accentSoft = 0xFFE4DFE7
    ),
    ThemePalette.TIDE to AppearancePalette(
        paper = 0xFFF3F7F5, raised = 0xFFFCFEFD, muted = 0xFFE7EFEC,
        ink = 0xFF293936, inkSoft = 0xFF5E716C, line = 0xFFD4E0DC,
        accent = 0xFF466F68, accentDeep = 0xFF31504B, accentSoft = 0xFFD9E7E2
    ),
    ThemePalette.AMBER to AppearancePalette(
        paper = 0xFFFAF6EE, raised = 0xFFFFFDF9, muted = 0xFFF1ECE2,
        ink = 0xFF3D3428, inkSoft = 0xFF736653, line = 0xFFE2D9CA,
        accent = 0xFF866239, accentDeep = 0xFF5E4528, accentSoft = 0xFFEADFC9
    )
)

private fun lightScheme(c: AppearancePalette): ColorScheme = lightColorScheme(
    primary = Color(c.accent),
    onPrimary = Color.White,
    primaryContainer = Color(c.accentSoft),
    onPrimaryContainer = Color(c.ink),
    secondary = Color(c.accent),
    onSecondary = Color.White,
    secondaryContainer = Color(c.muted),
    onSecondaryContainer = Color(c.ink),
    tertiary = Color(c.accentDeep),
    onTertiary = Color.White,
    background = Color(c.paper),
    onBackground = Color(c.ink),
    surface = Color(c.raised),
    onSurface = Color(c.ink),
    surfaceVariant = Color(c.muted),
    onSurfaceVariant = Color(c.inkSoft),
    error = ErrorLight,
    onError = OnErrorLight,
    outline = Color(c.line)
)

private fun darkScheme(c: AppearancePalette): ColorScheme = darkColorScheme(
    primary = Color(c.accent),
    onPrimary = Color.White,
    primaryContainer = Color(c.accentDeep),
    onPrimaryContainer = Color(0xFFF5F1E8),
    secondary = Color(c.accent),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF302F2B),
    onSecondaryContainer = Color(0xFFF5F1E8),
    tertiary = Color(c.accentSoft),
    onTertiary = Color(0xFF26231F),
    background = Color(0xFF171715),
    onBackground = Color(0xFFF5F1E8),
    surface = Color(0xFF23221F),
    onSurface = Color(0xFFF5F1E8),
    surfaceVariant = Color(0xFF2B2A27),
    onSurfaceVariant = Color(0xFFB9B3AA),
    error = ErrorDark,
    onError = OnErrorDark,
    outline = Color(0xFF4A4640)
)

fun colorSchemeFor(palette: ThemePalette, darkTheme: Boolean): ColorScheme? {
    if (palette == ThemePalette.DEFAULT) return null
    val colors = palettes.getValue(palette)
    return if (darkTheme) darkScheme(colors) else lightScheme(colors)
}

/** Fuyue 黑白壳：重点色退为黑白，但不修改用户保存的主题色选择。 */
fun officialColorScheme(darkTheme: Boolean): ColorScheme = if (darkTheme) {
    darkColorScheme(
        primary = Color(0xFFE7E9E7), onPrimary = Color(0xFF1C1D1C),
        primaryContainer = Color(0xFF292B29), onPrimaryContainer = Color(0xFFF4F4F2),
        secondary = Color(0xFFC7CAC7), onSecondary = Color(0xFF1C1D1C),
        secondaryContainer = Color(0xFF292B29), onSecondaryContainer = Color(0xFFF4F4F2),
        background = Color(0xFF151615), onBackground = Color(0xFFF4F4F2),
        surface = Color(0xFF161716), onSurface = Color(0xFFF4F4F2),
        surfaceVariant = Color(0xFF292B29), onSurfaceVariant = Color(0xFFBFC2BF),
        outline = Color(0xFF464946), error = ErrorDark, onError = OnErrorDark
    )
} else {
    lightColorScheme(
        primary = Color(0xFF333633), onPrimary = Color.White,
        primaryContainer = Color(0xFFECEEEC), onPrimaryContainer = Color(0xFF202220),
        secondary = Color(0xFF555955), onSecondary = Color.White,
        secondaryContainer = Color(0xFFF1F2F1), onSecondaryContainer = Color(0xFF202220),
        background = Color.White, onBackground = Color(0xFF202220),
        surface = Color.White, onSurface = Color(0xFF202220),
        surfaceVariant = Color(0xFFF3F4F3), onSurfaceVariant = Color(0xFF686C68),
        outline = Color(0xFFD6D9D6), error = ErrorLight, onError = OnErrorLight
    )
}

fun palettePreviewColors(palette: ThemePalette, darkTheme: Boolean): List<Color> {
    if (palette == ThemePalette.DEFAULT) {
        return if (darkTheme) {
            listOf(BackgroundDark, PrimaryDark, PrimaryContainerDark)
        } else {
            listOf(BackgroundLight, PrimaryLight, PrimaryContainerLight)
        }
    }
    val colors = palettes.getValue(palette)
    return if (darkTheme) {
        listOf(Color(0xFF171715), Color(colors.accent), Color(colors.accentDeep))
    } else {
        listOf(Color(colors.paper), Color(colors.accent), Color(colors.accentSoft))
    }
}

fun palettePreviewColor(palette: ThemePalette, darkTheme: Boolean): Color =
    palettePreviewColors(palette, darkTheme)[1]
