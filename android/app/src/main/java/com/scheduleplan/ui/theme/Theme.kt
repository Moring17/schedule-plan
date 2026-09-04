package com.scheduleplan.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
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

/** 当前壳排布：供通用表面按纸页、客户端简洁、黑白版微调。 */
val LocalThemeStyle = staticCompositionLocalOf { ThemeStyle.PAPER }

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
    val colorScheme: ColorScheme = when {
        settings.style == ThemeStyle.OFFICIAL -> officialColorScheme(darkTheme)
        else -> colorSchemeFor(settings.palette, darkTheme) ?: if (darkTheme) {
            DarkColorScheme
        } else {
            LightColorScheme
        }
    }

    // 用户导入的字体：路径变化时重新加载一次；解析失败静默回退默认字体
    val fontFamily = remember(settings.customFontPath) {
        loadCustomFontFamily(settings.customFontPath)
    }
    val typography = remember(fontFamily) {
        if (fontFamily == null) Typography else Typography.withFontFamily(fontFamily)
    }
    val shapes = remember(settings.style) { shapesFor(settings.style) }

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
            shapes = shapes,
            content = content
        )
    }
}

/** 三种壳排布映射到全局 Material 形状，标准 Card/TextField/Button 都会同步变化。 */
private fun shapesFor(style: ThemeStyle): Shapes = when (style) {
    ThemeStyle.PAPER -> Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(14.dp),
        medium = RoundedCornerShape(topStart = 20.dp, topEnd = 14.dp, bottomEnd = 20.dp, bottomStart = 14.dp),
        large = RoundedCornerShape(topStart = 28.dp, topEnd = 20.dp, bottomEnd = 28.dp, bottomStart = 16.dp),
        extraLarge = RoundedCornerShape(topStart = 34.dp, topEnd = 26.dp, bottomEnd = 34.dp, bottomStart = 18.dp)
    )
    ThemeStyle.CLIENT -> Shapes(
        extraSmall = RoundedCornerShape(5.dp),
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(16.dp),
        extraLarge = RoundedCornerShape(18.dp)
    )
    ThemeStyle.OFFICIAL -> Shapes(
        extraSmall = RoundedCornerShape(2.dp),
        small = RoundedCornerShape(3.dp),
        medium = RoundedCornerShape(5.dp),
        large = RoundedCornerShape(5.dp),
        extraLarge = RoundedCornerShape(5.dp)
    )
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
