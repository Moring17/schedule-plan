package com.scheduleplan.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.prefs.ThemeStyle
import java.io.File

private val LightColorScheme = lightColorScheme(
    primary = PrimaryLight,
    onPrimary = OnPrimaryLight,
    primaryContainer = PrimaryContainerLight,
    onPrimaryContainer = OnPrimaryContainerLight,
    secondary = SecondaryLight,
    onSecondary = OnSecondaryLight,
    secondaryContainer = SecondaryContainerLight,
    onSecondaryContainer = OnSecondaryContainerLight,
    tertiary = TertiaryLight,
    onTertiary = OnTertiaryLight,
    background = BackgroundLight,
    onBackground = OnBackgroundLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    error = ErrorLight,
    onError = OnErrorLight,
    outline = OutlineLight
)

private val DarkColorScheme = darkColorScheme(
    primary = PrimaryDark,
    onPrimary = OnPrimaryDark,
    primaryContainer = PrimaryContainerDark,
    onPrimaryContainer = OnPrimaryContainerDark,
    secondary = SecondaryDark,
    onSecondary = OnSecondaryDark,
    secondaryContainer = SecondaryContainerDark,
    onSecondaryContainer = OnSecondaryContainerDark,
    tertiary = TertiaryDark,
    onTertiary = OnTertiaryDark,
    background = BackgroundDark,
    onBackground = OnBackgroundDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    error = ErrorDark,
    onError = OnErrorDark,
    outline = OutlineDark
)

private val LiquidLightColorScheme = lightColorScheme(
    primary = LiquidPrimaryLight,
    onPrimary = LiquidOnPrimaryLight,
    primaryContainer = LiquidPrimaryContainerLight,
    onPrimaryContainer = LiquidOnPrimaryContainerLight,
    secondary = LiquidSecondaryLight,
    onSecondary = LiquidOnSecondaryLight,
    secondaryContainer = LiquidSecondaryContainerLight,
    onSecondaryContainer = LiquidOnSecondaryContainerLight,
    tertiary = LiquidTertiaryLight,
    onTertiary = LiquidOnTertiaryLight,
    background = LiquidBackgroundLight,
    onBackground = LiquidOnBackgroundLight,
    surface = LiquidSurfaceLight,
    onSurface = LiquidOnSurfaceLight,
    surfaceVariant = LiquidSurfaceVariantLight,
    onSurfaceVariant = LiquidOnSurfaceVariantLight,
    error = LiquidErrorLight,
    onError = LiquidOnErrorLight,
    outline = LiquidOutlineLight
)

private val LiquidDarkColorScheme = darkColorScheme(
    primary = LiquidPrimaryDark,
    onPrimary = LiquidOnPrimaryDark,
    primaryContainer = LiquidPrimaryContainerDark,
    onPrimaryContainer = LiquidOnPrimaryContainerDark,
    secondary = LiquidSecondaryDark,
    onSecondary = LiquidOnSecondaryDark,
    secondaryContainer = LiquidSecondaryContainerDark,
    onSecondaryContainer = LiquidOnSecondaryContainerDark,
    tertiary = LiquidTertiaryDark,
    onTertiary = LiquidOnTertiaryDark,
    background = LiquidBackgroundDark,
    onBackground = LiquidOnBackgroundDark,
    surface = LiquidSurfaceDark,
    onSurface = LiquidOnSurfaceDark,
    surfaceVariant = LiquidSurfaceVariantDark,
    onSurfaceVariant = LiquidOnSurfaceVariantDark,
    error = LiquidErrorDark,
    onError = LiquidOnErrorDark,
    outline = LiquidOutlineDark
)

/** 当前主题风格：供浮层组件按风格微调（玻璃描边/渐变等）。 */
val LocalThemeStyle = staticCompositionLocalOf { ThemeStyle.MORANDI }

@Composable
fun SchedulePlanTheme(
    settings: ThemeSettings = ThemeSettings(),
    content: @Composable () -> Unit
) {
    val darkTheme = when (settings.mode) {
        com.scheduleplan.data.prefs.ThemeMode.SYSTEM -> isSystemInDarkTheme()
        com.scheduleplan.data.prefs.ThemeMode.LIGHT -> false
        com.scheduleplan.data.prefs.ThemeMode.DARK -> true
    }
    val liquid = settings.style == ThemeStyle.LIQUID
    val colorScheme: ColorScheme = colorSchemeFor(settings.palette, darkTheme) ?: when {
        liquid && darkTheme -> LiquidDarkColorScheme
        liquid -> LiquidLightColorScheme
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    // 用户导入的字体：路径变化时重新加载一次；解析失败静默回退默认字体
    val fontFamily = remember(settings.customFontPath) {
        loadCustomFontFamily(settings.customFontPath)
    }
    val typography = remember(fontFamily) {
        if (fontFamily == null) Typography else Typography.withFontFamily(fontFamily)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalThemeStyle provides settings.style) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}

/** 从本地字体文件加载 FontFamily（支持 .ttf/.otf）；不可用时返回 null。 */
fun loadCustomFontFamily(path: String?): FontFamily? {
    if (path.isNullOrBlank()) return null
    val file = File(path)
    if (!file.exists() || file.length() == 0L) return null
    return try {
        FontFamily(
            androidx.compose.ui.text.font.Font(
                file = file,
                weight = FontWeight.Normal,
                style = FontStyle.Normal
            )
        )
    } catch (_: Exception) {
        null
    }
}

/** 把导入字体套到全部文本样式上（含未在 Type.kt 里显式定义的样式）。 */
private fun Typography.withFontFamily(family: FontFamily): Typography = copy(
    displayLarge = displayLarge.copy(fontFamily = family),
    displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family),
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family)
)
