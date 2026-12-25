package dev.adbbridge.app.ui.theme

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

private val NativeMaterialLight = lightColorScheme(
    primary = NativeLightPalette.tint,
    onPrimary = Color.White,
    primaryContainer = NativeLightPalette.glow,
    onPrimaryContainer = NativeLightPalette.ink,
    secondary = NativeLightPalette.ink,
    onSecondary = Color.White,
    secondaryContainer = NativeLightPalette.well,
    onSecondaryContainer = NativeLightPalette.ink,
    background = NativeLightPalette.canvas,
    onBackground = NativeLightPalette.ink,
    surface = NativeLightPalette.surface,
    onSurface = NativeLightPalette.ink,
    surfaceVariant = NativeLightPalette.well,
    onSurfaceVariant = NativeLightPalette.ink2,
    outline = NativeLightPalette.hairline,
    outlineVariant = NativeLightPalette.hairline,
    error = NativeLightPalette.error,
    onError = Color.White
)

private val NativeMaterialDark = darkColorScheme(
    primary = NativeDarkPalette.tint,
    onPrimary = Color(0xFF09090B),
    primaryContainer = NativeDarkPalette.glow,
    onPrimaryContainer = Color(0xFF09090B),
    secondary = NativeDarkPalette.ink,
    onSecondary = NativeDarkPalette.canvas,
    secondaryContainer = NativeDarkPalette.well,
    onSecondaryContainer = NativeDarkPalette.ink,
    background = NativeDarkPalette.canvas,
    onBackground = NativeDarkPalette.ink,
    surface = NativeDarkPalette.surface,
    onSurface = NativeDarkPalette.ink,
    surfaceVariant = NativeDarkPalette.well,
    onSurfaceVariant = NativeDarkPalette.ink2,
    outline = NativeDarkPalette.hairline,
    outlineVariant = NativeDarkPalette.hairline,
    error = NativeDarkPalette.error,
    onError = Color.White
)

private val NativeTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 48.sp,
        lineHeight = 52.sp,
        letterSpacing = (-1.5).sp,
        fontFeatureSettings = "tnum"
    ),
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.6).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.4).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.5.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.2).sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 15.sp,
        fontFeatureSettings = "tnum"
    )
)

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

@Composable
fun AdbBridgeTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            var ctx = view.context
            while (ctx is ContextWrapper && ctx !is Activity) {
                ctx = ctx.baseContext
            }
            val window = (ctx as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    val palette = if (darkTheme) NativeDarkPalette else NativeLightPalette
    CompositionLocalProvider(LocalNativePalette provides palette) {
        MaterialTheme(
            colorScheme = if (darkTheme) NativeMaterialDark else NativeMaterialLight,
            typography = NativeTypography,
            content = content
        )
    }
}
