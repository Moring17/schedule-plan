package com.scheduleplan.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.scheduleplan.data.prefs.ThemePalette

/**
 * 非默认配色方案的色板定义（参考橘瓣个性化定制的思路，色值自行手调）。
 * DEFAULT（原色）沿用 Color.kt 里的硬编码方案，保持既有观感不变。
 */

/** 一套配色的关键色位；onPrimary 固定白/深，onBackground == onSurface，与原色方案同一套路。 */
private data class PaletteColors(
    val primary: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val secondary: Long,
    val secondaryContainer: Long,
    val onSecondaryContainer: Long,
    val tertiary: Long,
    val background: Long,
    val onBackground: Long,
    val surfaceVariant: Long,
    val onSurfaceVariant: Long,
    val outline: Long
)

private fun lightScheme(c: PaletteColors): ColorScheme = lightColorScheme(
    primary = Color(c.primary),
    onPrimary = Color.White,
    primaryContainer = Color(c.primaryContainer),
    onPrimaryContainer = Color(c.onPrimaryContainer),
    secondary = Color(c.secondary),
    onSecondary = Color.White,
    secondaryContainer = Color(c.secondaryContainer),
    onSecondaryContainer = Color(c.onSecondaryContainer),
    tertiary = Color(c.tertiary),
    onTertiary = Color.White,
    background = Color(c.background),
    onBackground = Color(c.onBackground),
    surface = Color(c.background),
    onSurface = Color(c.onBackground),
    surfaceVariant = Color(c.surfaceVariant),
    onSurfaceVariant = Color(c.onSurfaceVariant),
    error = ErrorLight,
    onError = OnErrorLight,
    outline = Color(c.outline)
)

private fun darkScheme(c: PaletteColors): ColorScheme = darkColorScheme(
    primary = Color(c.primary),
    onPrimary = Color(c.onPrimaryContainer),
    primaryContainer = Color(c.primaryContainer),
    onPrimaryContainer = Color(c.primaryContainer),
    secondary = Color(c.secondary),
    onSecondary = Color(c.onSecondaryContainer),
    secondaryContainer = Color(c.secondaryContainer),
    onSecondaryContainer = Color(c.onSecondaryContainer),
    tertiary = Color(c.tertiary),
    onTertiary = Color(c.onSecondaryContainer),
    background = Color(c.background),
    onBackground = Color(c.onBackground),
    surface = Color(c.background),
    onSurface = Color(c.onBackground),
    surfaceVariant = Color(c.surfaceVariant),
    onSurfaceVariant = Color(c.onSurfaceVariant),
    error = ErrorDark,
    onError = OnErrorDark,
    outline = Color(c.outline)
)

// 樱粉
private val SakuraLight = PaletteColors(
    primary = 0xFF9C4D68, primaryContainer = 0xFFFFD9E1, onPrimaryContainer = 0xFF3E001D,
    secondary = 0xFF74565F, secondaryContainer = 0xFFFDE7EC, onSecondaryContainer = 0xFF2B1519,
    tertiary = 0xFF7A5296,
    background = 0xFFFFF7F8, onBackground = 0xFF201A1C,
    surfaceVariant = 0xFFF2DDE1, onSurfaceVariant = 0xFF514347, outline = 0xFF837377
)
private val SakuraDark = PaletteColors(
    primary = 0xFFFFB1C1, primaryContainer = 0xFF5E1133, onPrimaryContainer = 0xFFFFD9E1,
    secondary = 0xFFE2BDC4, secondaryContainer = 0xFF5A3F47, onSecondaryContainer = 0xFFFFD9E1,
    tertiary = 0xFFE9B9FF,
    background = 0xFF191114, onBackground = 0xFFEFDFE1,
    surfaceVariant = 0xFF514347, onSurfaceVariant = 0xFFD5C2C6, outline = 0xFF9E8C90
)

// 蜜橘
private val HoneyLight = PaletteColors(
    primary = 0xFF9A4B18, primaryContainer = 0xFFFFDBCA, onPrimaryContainer = 0xFF351000,
    secondary = 0xFF75594D, secondaryContainer = 0xFFFFDBCF, onSecondaryContainer = 0xFF2B160C,
    tertiary = 0xFF68603A,
    background = 0xFFFFF8F5, onBackground = 0xFF221A15,
    surfaceVariant = 0xFFF4DED4, onSurfaceVariant = 0xFF52443C, outline = 0xFF85736A
)
private val HoneyDark = PaletteColors(
    primary = 0xFFFFB68C, primaryContainer = 0xFF6F3417, onPrimaryContainer = 0xFFFFDBCA,
    secondary = 0xFFE5BFAD, secondaryContainer = 0xFF5C4134, onSecondaryContainer = 0xFFFFDBCF,
    tertiary = 0xFFD3C58F,
    background = 0xFF1A120D, onBackground = 0xFFF1DFD4,
    surfaceVariant = 0xFF52443C, onSurfaceVariant = 0xFFD7C3B8, outline = 0xFFA08D83
)

// 薄荷
private val MintLight = PaletteColors(
    primary = 0xFF3E6A5D, primaryContainer = 0xFFBFECD9, onPrimaryContainer = 0xFF002019,
    secondary = 0xFF4C635A, secondaryContainer = 0xFFCFE9DC, onSecondaryContainer = 0xFF092018,
    tertiary = 0xFF426479,
    background = 0xFFF5FBF6, onBackground = 0xFF171D1A,
    surfaceVariant = 0xFFDBE5DE, onSurfaceVariant = 0xFF404944, outline = 0xFF707973
)
private val MintDark = PaletteColors(
    primary = 0xFFA3D0BE, primaryContainer = 0xFF225043, onPrimaryContainer = 0xFFBFECD9,
    secondary = 0xFFB3CCBF, secondaryContainer = 0xFF354B42, onSecondaryContainer = 0xFFCFE9DC,
    tertiary = 0xFFAAC9E1,
    background = 0xFF0E1512, onBackground = 0xFFDDE4DE,
    surfaceVariant = 0xFF404944, onSurfaceVariant = 0xFFBFC9C2, outline = 0xFF8A938C
)

// 暮紫
private val LavenderLight = PaletteColors(
    primary = 0xFF6750A4, primaryContainer = 0xFFEADDFF, onPrimaryContainer = 0xFF21005D,
    secondary = 0xFF625B71, secondaryContainer = 0xFFE8DEF8, onSecondaryContainer = 0xFF1D192B,
    tertiary = 0xFF7D5260,
    background = 0xFFFDF7FF, onBackground = 0xFF1C1B1E,
    surfaceVariant = 0xFFE7E0EB, onSurfaceVariant = 0xFF49454E, outline = 0xFF79747E
)
private val LavenderDark = PaletteColors(
    primary = 0xFFD0BCFF, primaryContainer = 0xFF4F378B, onPrimaryContainer = 0xFFEADDFF,
    secondary = 0xFFCCC2DC, secondaryContainer = 0xFF4A4458, onSecondaryContainer = 0xFFE8DEF8,
    tertiary = 0xFFEFB8C8,
    background = 0xFF141218, onBackground = 0xFFE6E0E9,
    surfaceVariant = 0xFF49454E, onSurfaceVariant = 0xFFCAC4D0, outline = 0xFF948F99
)

// 深海
private val OceanLight = PaletteColors(
    primary = 0xFF35618D, primaryContainer = 0xFFCFE5FF, onPrimaryContainer = 0xFF001D34,
    secondary = 0xFF535F6E, secondaryContainer = 0xFFD7E3F0, onSecondaryContainer = 0xFF101C28,
    tertiary = 0xFF6B5677,
    background = 0xFFF6F9FC, onBackground = 0xFF191C1F,
    surfaceVariant = 0xFFDFE2EA, onSurfaceVariant = 0xFF43474E, outline = 0xFF73777F
)
private val OceanDark = PaletteColors(
    primary = 0xFFA0C9FF, primaryContainer = 0xFF1B4871, onPrimaryContainer = 0xFFCFE5FF,
    secondary = 0xFFBBC7D4, secondaryContainer = 0xFF3B4857, onSecondaryContainer = 0xFFD7E3F0,
    tertiary = 0xFFD7BEE4,
    background = 0xFF101418, onBackground = 0xFFE1E2E6,
    surfaceVariant = 0xFF43474E, onSurfaceVariant = 0xFFC3C6CD, outline = 0xFF8D9198
)

private val lightPalettes: Map<ThemePalette, PaletteColors> = mapOf(
    ThemePalette.SAKURA to SakuraLight,
    ThemePalette.HONEY to HoneyLight,
    ThemePalette.MINT to MintLight,
    ThemePalette.LAVENDER to LavenderLight,
    ThemePalette.OCEAN to OceanLight
)

private val darkPalettes: Map<ThemePalette, PaletteColors> = mapOf(
    ThemePalette.SAKURA to SakuraDark,
    ThemePalette.HONEY to HoneyDark,
    ThemePalette.MINT to MintDark,
    ThemePalette.LAVENDER to LavenderDark,
    ThemePalette.OCEAN to OceanDark
)

/** 取某配色方案的 ColorScheme；DEFAULT 返回 null（由调用方使用内置原色方案）。 */
fun colorSchemeFor(palette: ThemePalette, darkTheme: Boolean): ColorScheme? {
    if (palette == ThemePalette.DEFAULT) return null
    val colors = if (darkTheme) darkPalettes.getValue(palette) else lightPalettes.getValue(palette)
    return if (darkTheme) darkScheme(colors) else lightScheme(colors)
}

/** 设置页配色小圆点用的代表色。 */
fun palettePreviewColor(palette: ThemePalette, darkTheme: Boolean): Color =
    if (palette == ThemePalette.DEFAULT) {
        Color(0xFF7A8B9A)
    } else {
        Color((if (darkTheme) darkPalettes else lightPalettes).getValue(palette).primary)
    }
