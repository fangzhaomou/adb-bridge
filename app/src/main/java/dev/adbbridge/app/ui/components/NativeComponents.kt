package dev.adbbridge.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.adbbridge.app.ui.theme.BridgeLayout
import dev.adbbridge.app.ui.theme.NativeRadius
import dev.adbbridge.app.ui.theme.NativeSpacing
import dev.adbbridge.app.ui.theme.NativeTheme

enum class AtmosphereStyle {
    QUIET,
    SCENIC
}

/**
 * Zero-overdraw Studio Canvas: crisp architectural background with a single lightweight top-sheen pass
 * cached in `drawWithCache` (zero radial alpha shaders, 0% idle CPU, minimal RenderThread cost).
 */
@Composable
fun NativeAtmosphereBox(
    style: AtmosphereStyle = AtmosphereStyle.QUIET,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val c = NativeTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.canvas)
            .drawWithCache {
                val bandH = (if (style == AtmosphereStyle.SCENIC) 220.dp else 130.dp).toPx()
                val brush = Brush.verticalGradient(
                    colors = listOf(c.topSheen.copy(alpha = if (c.isDark) 0.55f else 0.70f), Color.Transparent),
                    startY = 0f,
                    endY = bandH
                )
                onDrawBehind {
                    drawRect(brush = brush, size = Size(size.width, bandH))
                }
            },
        content = content
    )
}

/**
 * Precision Surface Panel: pure opaque surface + razor-sharp 0.5dp structural hairline border.
 * Eliminates expensive `Modifier.shadow()` GPU blur passes for crisp edges and fast frame times.
 */
@Composable
fun NativeGlassPanel(
    modifier: Modifier = Modifier,
    radius: Dp = NativeRadius.panel,
    clearGlass: Boolean = false,
    contentPadding: PaddingValues? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val padding = contentPadding ?: PaddingValues(
        horizontal = layout.panelPaddingH,
        vertical = layout.panelPaddingV
    )
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(radius),
        color = if (clearGlass) c.surfaceSubtle else c.surface,
        border = BorderStroke(0.5.dp, c.hairline),
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding),
            content = content
        )
    }
}

/**
 * Instant tactile spring button container with subtle haptic click feedback.
 */
@Composable
fun NativePressable(
    onClick: () -> Unit,
    enabled: Boolean = true,
    dimWhenDisabled: Boolean = true,
    haptic: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 680f),
        label = "studioPress"
    )
    val alpha by animateFloatAsState(
        targetValue = if (!enabled && dimWhenDisabled) 0.42f else if (pressed && enabled) 0.80f else 1f,
        animationSpec = tween(80),
        label = "studioAlpha"
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = {
                    if (haptic) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
    ) {
        content()
    }
}

/**
 * Code-drawn precision status dot with optional subtle breathing pulse ring (0% idle CPU when static).
 */
@Composable
fun NativeLiveDot(
    color: Color,
    pulsing: Boolean = false,
    size: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    if (!pulsing) {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(color)
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "liveDot")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "liveDotPulse"
    )
    Canvas(modifier = modifier.size(size * 2f)) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val coreR = (size.toPx() / 2f)
        val ringR = coreR + progress * coreR * 1.15f
        drawCircle(
            color = color.copy(alpha = (1f - progress) * 0.42f),
            radius = ringR,
            center = center
        )
        drawCircle(color = color, radius = coreR, center = center)
    }
}

/**
 * Crisp circular toolbar action button with 0.5dp hairline border.
 */
@Composable
fun NativeToolbarCircle(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = NativeTheme.colors.ink,
    size: Dp = NativeSpacing.toolbarControl,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    NativePressable(onClick = onClick, enabled = enabled, modifier = modifier) {
        Surface(
            modifier = Modifier.size(size),
            shape = CircleShape,
            color = c.surface,
            border = BorderStroke(0.5.dp, c.borderStrong),
            shadowElevation = 0.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = tint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Crisp toolbar capsule pill (navigation, status indicator, or standalone tool launcher).
 */
@Composable
fun NativeToolbarCapsule(
    label: String,
    onClick: (() -> Unit)? = null,
    leadingIcon: ImageVector? = null,
    leadingAmberDot: Boolean = false,
    pulsingDot: Boolean = false,
    iconTint: Color = NativeTheme.colors.tint,
    highlighted: Boolean = false,
    height: Dp = NativeSpacing.toolbarControl,
    fillWidth: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    val bgColor = if (highlighted) c.ctaBg else c.surface
    val fgColor = if (highlighted) c.ctaFg else c.ink
    val borderColor = if (highlighted) c.ctaBg else c.borderStrong
    val resolvedIconTint = if (highlighted) c.glow else iconTint

    val body: @Composable () -> Unit = {
        Surface(
            modifier = Modifier
                .height(height)
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier),
            shape = CircleShape,
            color = bgColor,
            border = BorderStroke(0.5.dp, borderColor),
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = if (fillWidth) 10.dp else 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
            ) {
                if (leadingAmberDot) {
                    NativeLiveDot(color = resolvedIconTint, pulsing = pulsingDot, size = 7.dp)
                } else if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = resolvedIconTint,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Text(
                    text = label,
                    style = TextStyle(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        letterSpacing = (-0.1).sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = fgColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
    if (onClick != null) {
        NativePressable(onClick = onClick, modifier = modifier) { body() }
    } else {
        Box(modifier = modifier) { body() }
    }
}

/**
 * Primary Constructive CTA Capsule:
 * High-contrast Obsidian Ink (Light) / Pure White (Dark) by default, or luminous Amber when `amber = true`.
 * Remains crisp and unmistakable while loading (`dimWhenDisabled = !loading`).
 */
@Composable
fun NativePrimaryCapsuleButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    loading: Boolean = false,
    amber: Boolean = false,
    icon: ImageVector? = null,
    height: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    val visuallyActive = enabled || loading
    val activeBg = if (amber) c.glow else c.ctaBg
    val activeFg = if (amber) Color(0xFF111114) else c.ctaFg

    NativePressable(
        onClick = onClick,
        enabled = enabled && !loading,
        dimWhenDisabled = !loading,
        modifier = modifier
    ) {
        Surface(
            modifier = Modifier
                .height(height)
                .fillMaxWidth(),
            shape = CircleShape,
            color = if (visuallyActive) activeBg else c.well,
            border = if (visuallyActive) null else BorderStroke(0.5.dp, c.hairline),
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = activeFg
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (visuallyActive) activeFg else c.ink3,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = text,
                    style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
                    color = if (visuallyActive) activeFg else c.ink3,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Secondary Capsule Button: crisp surface pill with defined 1dp border so it always reads unmistakably
 * as an interactive control without heavy GPU shadow passes.
 */
@Composable
fun NativeSecondaryCapsuleButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
    height: Dp = 44.dp,
    useWellFill: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    val visuallyActive = enabled || loading
    NativePressable(
        onClick = onClick,
        enabled = enabled && !loading,
        dimWhenDisabled = !loading,
        modifier = modifier
    ) {
        Surface(
            modifier = Modifier
                .height(height)
                .fillMaxWidth(),
            shape = CircleShape,
            color = if (useWellFill) c.well else c.surface,
            border = BorderStroke(1.dp, if (useWellFill) c.hairline else c.borderStrong),
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = c.tint
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                } else if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (visuallyActive) c.ink else c.ink3,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = text,
                    style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp),
                    color = if (visuallyActive) c.ink else c.ink3,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Compact Pill Action Chip (used inside device/candidate rows & quick tags).
 */
@Composable
fun NativeRowActionPill(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    loading: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    val bg = when {
        loading -> c.ctaBg
        primary -> c.ctaBg
        else -> c.surfaceSubtle
    }
    val fg = when {
        loading || primary -> c.ctaFg
        else -> c.ink
    }
    NativePressable(
        onClick = onClick,
        enabled = enabled && !loading,
        dimWhenDisabled = !loading,
        modifier = modifier
    ) {
        Surface(
            modifier = Modifier.height(32.dp),
            shape = CircleShape,
            color = bg,
            border = if (primary || loading) null else BorderStroke(0.75.dp, c.borderStrong)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.8.dp,
                        color = fg
                    )
                }
                Text(
                    text = label,
                    style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp),
                    color = fg,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Recessed precision input field — immediately recognizable as editable without Material outline clutter.
 */
@Composable
fun NativeWellTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingLabel: String? = null,
    monospace: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val c = NativeTheme.colors
    Surface(
        modifier = modifier.height(42.dp),
        shape = RoundedCornerShape(NativeRadius.field),
        color = c.well,
        border = BorderStroke(0.5.dp, c.hairline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!leadingLabel.isNullOrBlank()) {
                Text(
                    text = leadingLabel,
                    style = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.5.sp),
                    color = c.ink2,
                    maxLines = 1
                )
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = TextStyle(
                            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
                            fontSize = 13.5.sp
                        ),
                        color = c.ink3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.ink
                    ),
                    cursorBrush = SolidColor(c.tint),
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (value.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "清除",
                    tint = c.ink3,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { onValueChange("") }
                )
            }
        }
    }
}

/**
 * Shared compact inline search bar (reused across Apps, Files, Inspectors).
 */
@Composable
fun NativeInlineSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    Surface(
        modifier = modifier.height(36.dp),
        shape = CircleShape,
        color = c.well,
        border = BorderStroke(0.5.dp, c.hairline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = c.ink3,
                modifier = Modifier.size(16.dp)
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = TextStyle(fontSize = 13.sp),
                        color = c.ink3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 13.sp, color = c.ink),
                    cursorBrush = SolidColor(c.tint),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (value.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "清空",
                    tint = c.ink3,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable { onValueChange("") }
                )
            }
        }
    }
}

/**
 * Precision Capsule Segmented Control (well track + crisp hairline-bordered active pill).
 */
@Composable
fun NativeSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    scrollable: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    val haptics = LocalHapticFeedback.current
    Surface(
        modifier = modifier.height(34.dp),
        shape = CircleShape,
        color = c.well
    ) {
        val rowMod = if (scrollable) {
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(3.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .padding(3.dp)
        }
        Row(
            modifier = rowMod,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                val segMod = (if (scrollable) Modifier else Modifier.weight(1f))
                    .height(28.dp)
                    .clip(CircleShape)
                    .clickable {
                        if (!selected) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(idx)
                        }
                    }
                Surface(
                    modifier = segMod,
                    shape = CircleShape,
                    color = if (selected) c.segmentSelected else Color.Transparent,
                    border = if (selected) BorderStroke(0.5.dp, c.hairline) else null,
                    shadowElevation = 0.dp
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = if (scrollable) 12.dp else 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = TextStyle(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                fontSize = 12.5.sp,
                                fontFeatureSettings = "tnum"
                            ),
                            color = if (selected) c.ink else c.ink2,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Inset-Grouped List Row with 0.5dp structural inset hairline.
 */
@Composable
fun NativeListRow(
    title: String,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    trailingValue: String? = null,
    showChevron: Boolean = false,
    isCurrent: Boolean = false,
    isMuted: Boolean = false,
    showDivider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val c = NativeTheme.colors
    val rowMod = Modifier
        .fillMaxWidth()
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 2.dp, vertical = if (subtitle.isNullOrBlank()) 11.dp else 9.dp)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = rowMod,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingIcon != null) {
                Box(modifier = Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = when {
                            isCurrent -> c.tint
                            isMuted -> c.ink3
                            else -> c.ink2
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = TextStyle(
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = 14.5.sp
                    ),
                    color = if (isMuted) c.ink2 else c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = subtitle,
                        style = TextStyle(
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = if (isCurrent) c.tint else c.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (trailingContent != null) {
                Spacer(modifier = Modifier.width(8.dp))
                trailingContent()
            } else if (!trailingValue.isNullOrBlank() || showChevron) {
                Spacer(modifier = Modifier.width(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!trailingValue.isNullOrBlank()) {
                        Text(
                            text = trailingValue,
                            style = TextStyle(
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                fontSize = 13.5.sp,
                                fontFeatureSettings = "tnum"
                            ),
                            color = if (isCurrent) c.ink else c.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (showChevron) {
                        Spacer(modifier = Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.Outlined.ChevronRight,
                            contentDescription = null,
                            tint = c.ink3,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = if (leadingIcon != null) 38.dp else 2.dp),
                thickness = 0.5.dp,
                color = c.hairline
            )
        }
    }
}

/**
 * Code-drawn Precision Progress Ribbon (crisp 6dp amber sweep track + live indicator dot).
 */
@Composable
fun NativeProgressRibbon(
    progress: Float,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    val clamped = progress.coerceIn(0f, 1f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(16.dp)
    ) {
        val trackH = 5.dp.toPx()
        val cy = size.height / 2f
        val r = trackH / 2f
        drawRoundRect(
            color = c.well,
            topLeft = Offset(0f, cy - r),
            size = Size(size.width, trackH),
            cornerRadius = CornerRadius(r, r)
        )
        val fillW = (size.width * clamped).coerceAtLeast(if (clamped > 0f) trackH else 0f)
        if (fillW > 0f) {
            drawRoundRect(
                brush = Brush.horizontalGradient(listOf(c.tint, c.glow)),
                topLeft = Offset(0f, cy - r),
                size = Size(fillW, trackH),
                cornerRadius = CornerRadius(r, r)
            )
            val dotX = fillW.coerceIn(6.dp.toPx(), size.width - 6.dp.toPx())
            drawCircle(color = c.surface, radius = 5.5.dp.toPx(), center = Offset(dotX, cy))
            drawCircle(color = c.tint, radius = 3.5.dp.toPx(), center = Offset(dotX, cy))
        }
    }
}

@Composable
fun NativeStampsRow(
    items: List<Pair<String, String>>,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEachIndexed { idx, (label, value) ->
            val align = when {
                items.size <= 1 -> Alignment.Start
                idx == 0 -> Alignment.Start
                idx == items.lastIndex -> Alignment.End
                else -> Alignment.CenterHorizontally
            }
            val textAlign = when (align) {
                Alignment.Start -> TextAlign.Start
                Alignment.End -> TextAlign.End
                else -> TextAlign.Center
            }
            Column(modifier = Modifier.weight(1f), horizontalAlignment = align) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = c.ink2,
                    textAlign = textAlign,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = value,
                    style = TextStyle(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = c.ink,
                    textAlign = textAlign,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Honest Code-Drawn Telemetry Curve:
 * Flat calibrated baseline when idle (zero fake peaks), rising smoothly with live request buckets.
 */
@Composable
fun NativeActivityCurveChart(
    points: List<Float>,
    hasData: Boolean = true,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    val normalized = remember(points, hasData) {
        if (hasData && points.size >= 4) points else listOf(0.08f, 0.08f, 0.08f, 0.08f, 0.08f, 0.08f)
    }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp)
    ) {
        val w = size.width
        val h = size.height
        val padTop = 12.dp.toPx()
        val padBot = 12.dp.toPx()
        val usableH = (h - padTop - padBot).coerceAtLeast(10f)
        val splitX = w * 0.78f

        // Subtle horizontal calibration guides
        drawLine(
            color = c.hairline.copy(alpha = 0.55f),
            start = Offset(0f, padTop + usableH * 0.5f),
            end = Offset(w, padTop + usableH * 0.5f),
            strokeWidth = 0.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f), 0f)
        )
        drawLine(
            color = c.hairline,
            start = Offset(0f, h - padBot),
            end = Offset(w, h - padBot),
            strokeWidth = 0.75.dp.toPx()
        )

        val activePts = normalized.mapIndexed { i, v ->
            val frac = i.toFloat() / (normalized.size - 1).coerceAtLeast(1)
            Offset(
                x = frac * splitX,
                y = padTop + (1f - v.coerceIn(0.06f, 0.96f)) * usableH
            )
        }
        val linePath = Path().apply {
            moveTo(activePts.first().x, activePts.first().y)
            for (i in 1 until activePts.size) {
                val p0 = activePts[i - 1]
                val p1 = activePts[i]
                val cx = (p0.x + p1.x) / 2f
                cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
            }
        }
        if (hasData) {
            val areaPath = Path().apply {
                addPath(linePath)
                lineTo(activePts.last().x, h - padBot)
                lineTo(activePts.first().x, h - padBot)
                close()
            }
            drawPath(
                path = areaPath,
                brush = Brush.verticalGradient(
                    colors = listOf(c.glow.copy(alpha = if (c.isDark) 0.24f else 0.34f), Color.Transparent),
                    startY = padTop,
                    endY = h - padBot
                )
            )
        }
        drawPath(
            path = linePath,
            color = if (hasData) c.tint else c.ink3,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )

        val nowPt = activePts.last()
        drawLine(
            color = c.hairline,
            start = nowPt,
            end = Offset(w - 4.dp.toPx(), nowPt.y),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 10f), 0f)
        )
        drawCircle(color = c.surface, radius = 6.dp.toPx(), center = nowPt)
        drawCircle(color = if (hasData) c.tint else c.ink3, radius = 3.5.dp.toPx(), center = nowPt)
    }
}

@Composable
fun NativeSectionLabel(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = c.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trailing != null) trailing()
    }
}

@Composable
fun NativeShimmerBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = NativeRadius.tile
) {
    val c = NativeTheme.colors
    val transition = rememberInfiniteTransition(label = "studioShimmer")
    val shift = transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerShift"
    )
    val colors = remember(c.shimmerBase, c.shimmerHighlight) {
        listOf(c.shimmerBase, c.shimmerHighlight, c.shimmerBase)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .drawBehind {
                val x = shift.value
                drawRect(
                    brush = Brush.linearGradient(
                        colors = colors,
                        start = Offset(x, 0f),
                        end = Offset(x + 320f, 180f)
                    )
                )
            }
    )
}
