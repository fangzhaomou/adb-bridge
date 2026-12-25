package dev.adbbridge.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Unified "Studio Precision" Design Tokens:
 * Architectural Alabaster (Light) & OLED Obsidian (Dark), crisp 0.5dp structural hairlines,
 * high-contrast Obsidian/White primary CTAs, calibrated dark media stage, and surgical Warm Amber telemetry.
 * Zero blurry drop-shadow overdraw for silky 120Hz RenderThread pacing.
 */
@Immutable
data class NativeColorPalette(
    val canvas: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val well: Color,
    val hairline: Color,
    val borderStrong: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val ctaBg: Color,
    val ctaFg: Color,
    val tint: Color,
    val glow: Color,
    val topSheen: Color,
    val segmentSelected: Color,
    val success: Color,
    val error: Color,
    val stageBg: Color,
    val terminalBg: Color,
    val terminalSurface: Color,
    val terminalFg: Color,
    val terminalMuted: Color,
    val shimmerBase: Color,
    val shimmerHighlight: Color,
    val isDark: Boolean
) {
    // Compatibility aliases so components stay concise
    val glass: Color get() = surface
    val glassSolidFallback: Color get() = surface
}

val NativeLightPalette = NativeColorPalette(
    canvas = Color(0xFFF3F3F0),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF8F8F5),
    well = Color(0xFFEAEAE5),
    hairline = Color(0xFFE2E2DC),
    borderStrong = Color(0xFFCFCFC7),
    ink = Color(0xFF111114),
    ink2 = Color(0xFF63636A),
    ink3 = Color(0xFF9C9CA4),
    ctaBg = Color(0xFF141417),
    ctaFg = Color(0xFFFFFFFF),
    tint = Color(0xFFC27B16),
    glow = Color(0xFFF1BE62),
    topSheen = Color(0xFFE7ECEF),
    segmentSelected = Color(0xFFFFFFFF),
    success = Color(0xFF2E7D52),
    error = Color(0xFFC93E2B),
    stageBg = Color(0xFF0A0A0D),
    terminalBg = Color(0xFF0E0E11),
    terminalSurface = Color(0xFF18181D),
    terminalFg = Color(0xFFF2F2F0),
    terminalMuted = Color(0xFF8A8A93),
    shimmerBase = Color(0xFFE6E6E1),
    shimmerHighlight = Color(0xFFF7F7F4),
    isDark = false
)

val NativeDarkPalette = NativeColorPalette(
    canvas = Color(0xFF09090B),
    surface = Color(0xFF131316),
    surfaceSubtle = Color(0xFF18181C),
    well = Color(0xFF1F1F25),
    hairline = Color(0xFF26262D),
    borderStrong = Color(0xFF3A3A44),
    ink = Color(0xFFF4F4F6),
    ink2 = Color(0xFF95959F),
    ink3 = Color(0xFF5A5A64),
    ctaBg = Color(0xFFF4F4F6),
    ctaFg = Color(0xFF09090B),
    tint = Color(0xFFF0BC5E),
    glow = Color(0xFFF4CA7A),
    topSheen = Color(0xFF12161C),
    segmentSelected = Color(0xFF2C2C34),
    success = Color(0xFF4CC38A),
    error = Color(0xFFEC6B56),
    stageBg = Color(0xFF050507),
    terminalBg = Color(0xFF0A0A0D),
    terminalSurface = Color(0xFF141418),
    terminalFg = Color(0xFFF4F4F6),
    terminalMuted = Color(0xFF7D7D87),
    shimmerBase = Color(0xFF1A1A1F),
    shimmerHighlight = Color(0xFF292930),
    isDark = true
)

object NativeRadius {
    val track: Dp = 4.dp
    val field: Dp = 14.dp
    val innerViewport: Dp = 16.dp
    val tile: Dp = 18.dp
    val panel: Dp = 20.dp
    val heroPanel: Dp = 22.dp
    val full: Dp = 999.dp
}

object NativeSpacing {
    val pageHero: Dp = 20.dp
    val pageList: Dp = 16.dp
    val panelGap: Dp = 12.dp
    val relatedGap: Dp = 10.dp
    val panelPadH: Dp = 16.dp
    val panelPadV: Dp = 14.dp
    val toolbarControl: Dp = 40.dp
    val primaryButton: Dp = 46.dp
}

val LocalNativePalette = staticCompositionLocalOf { NativeLightPalette }

object NativeTheme {
    val colors: NativeColorPalette
        @Composable
        get() = LocalNativePalette.current
}
