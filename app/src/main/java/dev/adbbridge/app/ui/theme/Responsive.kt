package dev.adbbridge.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class BridgeWidthClass {
    /** Phones in portrait (< 600dp) */
    COMPACT,
    /** Small tablets, foldables, or phones in landscape (600dp..839dp) */
    MEDIUM,
    /** Full tablets / Pads (>= 840dp) */
    EXPANDED
}

@Immutable
data class BridgeLayoutMetrics(
    val widthClass: BridgeWidthClass,
    val maxWidth: Dp,
    val maxHeight: Dp,
    val isCompactHeight: Boolean,
    val twoColumnHome: Boolean,
    val twoColumnDetail: Boolean,
    val twoColumnGateway: Boolean,
    val pageHorizontalPadding: Dp,
    val pageVerticalPadding: Dp,
    val panelPaddingH: Dp,
    val panelPaddingV: Dp,
    val panelGap: Dp,
    val columnGap: Dp = panelGap,
    val sectionGap: Dp = 18.dp
) {
    val isCompactWidth: Boolean get() = widthClass == BridgeWidthClass.COMPACT
    val isMediumOrWider: Boolean get() = widthClass != BridgeWidthClass.COMPACT
    val isExpandedWidth: Boolean get() = widthClass == BridgeWidthClass.EXPANDED
}

fun computeBridgeLayout(maxWidth: Dp, maxHeight: Dp): BridgeLayoutMetrics {
    val widthClass = when {
        maxWidth < 600.dp -> BridgeWidthClass.COMPACT
        maxWidth < 840.dp -> BridgeWidthClass.MEDIUM
        else -> BridgeWidthClass.EXPANDED
    }
    val isCompactHeight = maxHeight < 480.dp
    return when (widthClass) {
        BridgeWidthClass.COMPACT -> BridgeLayoutMetrics(
            widthClass = widthClass,
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            isCompactHeight = isCompactHeight,
            twoColumnHome = false,
            twoColumnDetail = false,
            twoColumnGateway = false,
            pageHorizontalPadding = 16.dp,
            pageVerticalPadding = 12.dp,
            panelPaddingH = 16.dp,
            panelPaddingV = 14.dp,
            panelGap = 12.dp,
            columnGap = 14.dp,
            sectionGap = 18.dp
        )
        BridgeWidthClass.MEDIUM -> BridgeLayoutMetrics(
            widthClass = widthClass,
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            isCompactHeight = isCompactHeight,
            twoColumnHome = maxWidth >= 700.dp,
            twoColumnDetail = maxWidth >= 720.dp,
            twoColumnGateway = maxWidth >= 720.dp,
            pageHorizontalPadding = 20.dp,
            pageVerticalPadding = if (isCompactHeight) 10.dp else 14.dp,
            panelPaddingH = 18.dp,
            panelPaddingV = 16.dp,
            panelGap = 14.dp,
            columnGap = 16.dp,
            sectionGap = 18.dp
        )
        BridgeWidthClass.EXPANDED -> BridgeLayoutMetrics(
            widthClass = widthClass,
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            isCompactHeight = isCompactHeight,
            twoColumnHome = true,
            twoColumnDetail = true,
            twoColumnGateway = true,
            pageHorizontalPadding = 24.dp,
            pageVerticalPadding = if (isCompactHeight) 12.dp else 16.dp,
            panelPaddingH = 20.dp,
            panelPaddingV = 16.dp,
            panelGap = 14.dp,
            columnGap = 20.dp,
            sectionGap = 20.dp
        )
    }
}

val LocalBridgeLayout = staticCompositionLocalOf {
    computeBridgeLayout(maxWidth = 1000.dp, maxHeight = 700.dp)
}

object BridgeLayout {
    val current: BridgeLayoutMetrics
        @Composable
        get() = LocalBridgeLayout.current
}
