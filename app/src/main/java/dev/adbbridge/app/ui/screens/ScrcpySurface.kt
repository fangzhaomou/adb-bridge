package dev.adbbridge.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.SurfaceTexture
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.adbbridge.app.data.scrcpy.ScrcpyProtocol
import dev.adbbridge.app.data.scrcpy.ScrcpySessionState
import dev.adbbridge.app.data.scrcpy.ScrcpyStatus
import dev.adbbridge.app.ui.components.NativeLiveDot
import dev.adbbridge.app.ui.components.NativePressable
import dev.adbbridge.app.ui.components.NativePrimaryCapsuleButton
import dev.adbbridge.app.ui.theme.NativeTheme
import kotlin.math.hypot

@Composable
internal fun RebootConfirmDialog(
    deviceTitle: String,
    selectedSerial: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = NativeTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text("重启 $deviceTitle？", color = c.ink) },
        text = { Text(selectedSerial, color = c.ink2) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("重启", color = c.error, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = c.ink2)
            }
        }
    )
}

internal fun resolveTargetDimensions(deviceScreenSize: String, screenshot: Bitmap?): Pair<Int, Int> {
    val parts = deviceScreenSize.split('x')
    val dw = parts.getOrNull(0)?.toIntOrNull()
    val dh = parts.getOrNull(1)?.toIntOrNull()
    return if (dw != null && dh != null && screenshot != null) {
        val bmpLandscape = screenshot.width > screenshot.height
        val sizeLandscape = dw > dh
        if (bmpLandscape != sizeLandscape) dh to dw else dw to dh
    } else if (screenshot != null) {
        screenshot.width to screenshot.height
    } else if (dw != null && dh != null) {
        dw to dh
    } else {
        1080 to 2400
    }
}

private class ActiveScrcpyPointer(
    val downX: Float,
    val downY: Float,
    var lastSentX: Int,
    var lastSentY: Int,
    var movedPastDeadzone: Boolean
)

private class TextureViewHolder(
    var rotationDegrees: Int = 0,
    var surface: Surface? = null
)

private fun applyTextureViewRotation(tv: TextureView, rotationDegrees: Int) {
    val w = tv.width.toFloat()
    val h = tv.height.toFloat()
    if (w <= 0f || h <= 0f) return
    val rot = ScrcpyProtocol.normalizeRotationDegrees(rotationDegrees)
    val cx = w / 2f
    val cy = h / 2f
    val matrix = Matrix()
    when (rot) {
        180 -> matrix.postRotate(180f, cx, cy)
        90, 270 -> {
            matrix.postRotate(rot.toFloat(), cx, cy)
            matrix.postScale(w / h, h / w, cx, cy)
        }
    }
    tv.setTransform(matrix)
    tv.invalidate()
}

@Composable
internal fun ScrcpyLiveSurface(
    serial: String,
    scrcpyState: ScrcpySessionState,
    fallbackDims: Pair<Int, Int>,
    viewRotationDegrees: Int = 0,
    edgeToEdge: Boolean = false,
    onSurfaceReady: (Surface) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onTouch: (Int, Long, Int, Int) -> Unit,
    onRetry: () -> Unit,
    onSwitchToFallback: () -> Unit,
    modifier: Modifier = Modifier
) {
    val videoW = scrcpyState.videoWidth.takeIf { it > 0 } ?: fallbackDims.first
    val videoH = scrcpyState.videoHeight.takeIf { it > 0 } ?: fallbackDims.second
    val (effW, effH) = ScrcpyProtocol.rotatedVideoDimensions(videoW, videoH, viewRotationDegrees)
    val targetRatio = (effW.toFloat() / effH.coerceAtLeast(1).toFloat()).coerceIn(0.35f, 3.5f)
    var surfaceBoxSize by remember { mutableStateOf(IntSize.Zero) }

    val currentStatus by rememberUpdatedState(scrcpyState.status)
    val currentVideoW by rememberUpdatedState(videoW)
    val currentVideoH by rememberUpdatedState(videoH)
    val currentRotation by rememberUpdatedState(viewRotationDegrees)
    val currentBoxSize by rememberUpdatedState(surfaceBoxSize)
    val currentOnTouch by rememberUpdatedState(onTouch)

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val availRatio = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
        val (fitW, fitH) = if (targetRatio >= availRatio) {
            maxWidth to (maxWidth / targetRatio)
        } else {
            (maxHeight * targetRatio) to maxHeight
        }

        val cornerDp = if (edgeToEdge) 0.dp else 10.dp
        Surface(
            modifier = Modifier.size(fitW, fitH),
            shape = RoundedCornerShape(cornerDp),
            color = Color(0xFF050507),
            border = if (edgeToEdge) null else BorderStroke(0.75.dp, Color(0xFF2B2B32)),
            shadowElevation = 0.dp
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { surfaceBoxSize = it }
                    .pointerInput(serial) {
                        val activePointers = LinkedHashMap<Long, ActiveScrcpyPointer>()
                        val deadzonePx = density * 6f
                        try {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val box = currentBoxSize
                                    if (currentStatus != ScrcpyStatus.LIVE || box.width <= 0 || box.height <= 0) {
                                        if (activePointers.isNotEmpty()) {
                                            activePointers.forEach { (pid, tr) ->
                                                currentOnTouch(ScrcpyProtocol.ACTION_UP, pid, tr.lastSentX, tr.lastSentY)
                                            }
                                            activePointers.clear()
                                        }
                                        continue
                                    }
                                    val vw = currentVideoW
                                    val vh = currentVideoH
                                    val rot = currentRotation
                                    event.changes.forEach { change ->
                                        val pid = ScrcpyProtocol.toTouchPointerId(change.id.value)
                                        val (mx, my) = ScrcpyProtocol.mapTouchPoint(
                                            posX = change.position.x,
                                            posY = change.position.y,
                                            viewW = box.width,
                                            viewH = box.height,
                                            videoW = vw,
                                            videoH = vh,
                                            rotationDegrees = rot
                                        )
                                        when {
                                            change.changedToDownIgnoreConsumed() -> {
                                                change.consume()
                                                activePointers[pid] = ActiveScrcpyPointer(
                                                    downX = change.position.x,
                                                    downY = change.position.y,
                                                    lastSentX = mx,
                                                    lastSentY = my,
                                                    movedPastDeadzone = false
                                                )
                                                currentOnTouch(ScrcpyProtocol.ACTION_DOWN, pid, mx, my)
                                            }
                                            change.changedToUpIgnoreConsumed() || !change.pressed -> {
                                                val tr = activePointers.remove(pid)
                                                if (tr != null) {
                                                    change.consume()
                                                    val upX = if (tr.movedPastDeadzone) mx else tr.lastSentX
                                                    val upY = if (tr.movedPastDeadzone) my else tr.lastSentY
                                                    currentOnTouch(ScrcpyProtocol.ACTION_UP, pid, upX, upY)
                                                }
                                            }
                                            else -> {
                                                val tr = activePointers[pid]
                                                if (tr != null) {
                                                    change.consume()
                                                    val shouldSend = ScrcpyProtocol.shouldEmitTouchMove(
                                                        downX = tr.downX,
                                                        downY = tr.downY,
                                                        curX = change.position.x,
                                                        curY = change.position.y,
                                                        deadzonePx = deadzonePx,
                                                        movedPastDeadzone = tr.movedPastDeadzone,
                                                        mappedX = mx,
                                                        mappedY = my,
                                                        lastSentX = tr.lastSentX,
                                                        lastSentY = tr.lastSentY
                                                    )
                                                    if (shouldSend) {
                                                        tr.movedPastDeadzone = true
                                                        tr.lastSentX = mx
                                                        tr.lastSentY = my
                                                        currentOnTouch(ScrcpyProtocol.ACTION_MOVE, pid, mx, my)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            if (activePointers.isNotEmpty()) {
                                activePointers.forEach { (pid, tr) ->
                                    currentOnTouch(ScrcpyProtocol.ACTION_UP, pid, tr.lastSentX, tr.lastSentY)
                                }
                                activePointers.clear()
                            }
                        }
                    }
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val radiusPx = if (edgeToEdge) 0f else (9.5f * ctx.resources.displayMetrics.density)
                        val holder = TextureViewHolder(rotationDegrees = viewRotationDegrees)
                        TextureView(ctx).apply {
                            tag = holder
                            isOpaque = false
                            if (radiusPx > 0f) {
                                outlineProvider = object : ViewOutlineProvider() {
                                    override fun getOutline(view: View, outline: Outline) {
                                        outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                                    }
                                }
                                clipToOutline = true
                            }
                            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                val tv = v as TextureView
                                val h = tv.tag as? TextureViewHolder
                                if (h != null) applyTextureViewRotation(tv, h.rotationDegrees)
                            }
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                    applyTextureViewRotation(this@apply, holder.rotationDegrees)
                                    val s = Surface(st)
                                    holder.surface = s
                                    onSurfaceReady(s)
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                                    applyTextureViewRotation(this@apply, holder.rotationDegrees)
                                }
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    onSurfaceDestroyed()
                                    holder.surface?.release()
                                    holder.surface = null
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                            }
                        }
                    },
                    update = { tv ->
                        val holder = tv.tag as? TextureViewHolder
                        if (holder != null) holder.rotationDegrees = viewRotationDegrees
                        applyTextureViewRotation(tv, viewRotationDegrees)
                    }
                )
            }
        }

        if (scrcpyState.status == ScrcpyStatus.CONNECTING) {
            Surface(
                shape = CircleShape,
                color = Color(0xCC141418),
                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.16f))
            ) {
                Text(
                    text = "连接 H.264 实时流...",
                    style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
        } else if (scrcpyState.status == ScrcpyStatus.ERROR) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xE6141418),
                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.14f)),
                modifier = Modifier.padding(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("实时流中断", style = MaterialTheme.typography.titleSmall, color = Color.White)
                    if (scrcpyState.errorMessage.isNotBlank()) {
                        Text(
                            text = scrcpyState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9C9CA4),
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NativePrimaryCapsuleButton(
                            text = "重试",
                            amber = true,
                            onClick = onRetry,
                            height = 38.dp,
                            modifier = Modifier.width(104.dp)
                        )
                        NativePressable(onClick = onSwitchToFallback) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0x28FFFFFF),
                                modifier = Modifier.height(38.dp)
                            ) {
                                Box(modifier = Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                    Text("5038 抓图", style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp), color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TouchSwipeScreenshotCanvas(
    screenshot: Bitmap,
    realDims: Pair<Int, Int>,
    rotationDegrees: Int = 0,
    enabled: Boolean,
    onTapMapped: (Int, Int) -> Unit,
    onSwipeMapped: (Int, Int, Int, Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var rippleCenter by remember { mutableStateOf<Offset?>(null) }
    var rippleSeq by remember { mutableIntStateOf(0) }
    val rippleProgress = remember { Animatable(0f) }

    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragCurrent by remember { mutableStateOf<Offset?>(null) }

    val imageBitmap = remember(screenshot) { screenshot.asImageBitmap() }
    val normRot = ScrcpyProtocol.normalizeRotationDegrees(rotationDegrees)

    LaunchedEffect(rippleSeq) {
        if (rippleSeq > 0) {
            rippleProgress.snapTo(0f)
            rippleProgress.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        }
    }

    fun mapOffsetToDevice(offset: Offset): Pair<Int, Int>? {
        if (boxSize.width <= 0 || boxSize.height <= 0) return null
        val (effW, effH) = ScrcpyProtocol.rotatedVideoDimensions(screenshot.width, screenshot.height, normRot)
        val bw = effW.toFloat()
        val bh = effH.toFloat()
        val cw = boxSize.width.toFloat()
        val ch = boxSize.height.toFloat()
        val scale = minOf(cw / bw, ch / bh)
        val renderedW = bw * scale
        val renderedH = bh * scale
        val left = (cw - renderedW) / 2f
        val top = (ch - renderedH) / 2f
        if (offset.x !in left..(left + renderedW) || offset.y !in top..(top + renderedH)) return null
        return ScrcpyProtocol.mapTouchPoint(
            posX = offset.x - left,
            posY = offset.y - top,
            viewW = renderedW.toInt().coerceAtLeast(1),
            viewH = renderedH.toInt().coerceAtLeast(1),
            videoW = realDims.first,
            videoH = realDims.second,
            rotationDegrees = normRot
        )
    }

    Box(
        modifier = modifier
            .onSizeChanged { boxSize = it }
            .pointerInput(screenshot, boxSize, realDims, normRot, enabled) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!enabled) return@awaitEachGesture
                    val startPos = down.position
                    val startTime = System.currentTimeMillis()
                    var lastPos = startPos
                    dragStart = startPos
                    dragCurrent = startPos

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        lastPos = change.position
                        dragCurrent = lastPos
                        if (!change.pressed) break
                    }

                    val dist = hypot((lastPos.x - startPos.x).toDouble(), (lastPos.y - startPos.y).toDouble())
                    val elapsed = (System.currentTimeMillis() - startTime).toInt().coerceIn(120, 1200)
                    dragStart = null
                    dragCurrent = null

                    if (dist < 22.0) {
                        val mapped = mapOffsetToDevice(startPos)
                        if (mapped != null) {
                            rippleCenter = startPos
                            rippleSeq++
                            onTapMapped(mapped.first, mapped.second)
                        }
                    } else {
                        val from = mapOffsetToDevice(startPos)
                        val to = mapOffsetToDevice(lastPos)
                        if (from != null && to != null) {
                            onSwipeMapped(from.first, from.second, to.first, to.second, elapsed)
                        }
                    }
                }
            }
    ) {
        val center = rippleCenter
        val p = rippleProgress.value
        val dStart = dragStart
        val dEnd = dragCurrent
        Canvas(modifier = Modifier.fillMaxSize()) {
            val (effW, effH) = ScrcpyProtocol.rotatedVideoDimensions(screenshot.width, screenshot.height, normRot)
            val scale = minOf(size.width / effW.toFloat().coerceAtLeast(1f), size.height / effH.toFloat().coerceAtLeast(1f))
            val renderedW = effW * scale
            val renderedH = effH * scale
            val drawW = if (normRot == 90 || normRot == 270) renderedH else renderedW
            val drawH = if (normRot == 90 || normRot == 270) renderedW else renderedH
            withTransform({
                translate(left = size.width / 2f, top = size.height / 2f)
                rotate(degrees = normRot.toFloat(), pivot = Offset.Zero)
            }) {
                drawImage(
                    image = imageBitmap,
                    dstOffset = IntOffset((-drawW / 2f).toInt(), (-drawH / 2f).toInt()),
                    dstSize = IntSize(drawW.toInt().coerceAtLeast(1), drawH.toInt().coerceAtLeast(1))
                )
            }
            if (center != null && p in 0.01f..0.99f) {
                val r = 10f + p * 46f
                val alpha = (1f - p) * 0.85f
                drawCircle(color = c.glow.copy(alpha = alpha * 0.30f), radius = r, center = center)
                drawCircle(color = c.glow.copy(alpha = alpha), radius = r, center = center, style = Stroke(width = 2.5f))
            }
            if (dStart != null && dEnd != null && hypot((dEnd.x - dStart.x).toDouble(), (dEnd.y - dStart.y).toDouble()) >= 16.0) {
                drawLine(color = c.glow, start = dStart, end = dEnd, strokeWidth = 5f, cap = StrokeCap.Round)
                drawCircle(color = Color.White, radius = 8f, center = dStart)
                drawCircle(color = c.tint, radius = 10f, center = dEnd)
            }
        }
    }
}

@Composable
internal fun FullscreenRemoteControlDialog(
    selectedSerial: String,
    deviceTitle: String,
    useFallbackScreenshot: Boolean,
    scrcpyState: ScrcpySessionState,
    screenshot: Bitmap?,
    realDims: Pair<Int, Int>,
    viewRotationDegrees: Int,
    onRotateView: () -> Unit,
    isCapturing: Boolean,
    enabled: Boolean,
    onStartScrcpy: (Surface) -> Unit,
    onStopScrcpy: () -> Unit,
    onSendScrcpyTouch: (Int, Long, Int, Int) -> Unit,
    onSendScrcpyKey: (Int, String) -> Unit,
    onRotateDevice: () -> Unit,
    onOpenTextInput: () -> Unit,
    onCaptureScreen: () -> Unit,
    onTapMapped: (Int, Int) -> Unit,
    onSwipeMapped: (Int, Int, Int, Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val c = NativeTheme.colors
    var fsSurface by remember { mutableStateOf<Surface?>(null) }
    var hudExpanded by remember { mutableStateOf(true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val view = LocalView.current
        DisposableEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF050507))
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (useFallbackScreenshot && screenshot != null) {
                    TouchSwipeScreenshotCanvas(
                        screenshot = screenshot,
                        realDims = realDims,
                        rotationDegrees = viewRotationDegrees,
                        enabled = enabled,
                        onTapMapped = onTapMapped,
                        onSwipeMapped = onSwipeMapped,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    ScrcpyLiveSurface(
                        serial = selectedSerial,
                        scrcpyState = scrcpyState,
                        fallbackDims = realDims,
                        viewRotationDegrees = viewRotationDegrees,
                        edgeToEdge = true,
                        onSurfaceReady = { s ->
                            fsSurface = s
                            onStartScrcpy(s)
                        },
                        onSurfaceDestroyed = {
                            fsSurface = null
                            onStopScrcpy()
                        },
                        onTouch = onSendScrcpyTouch,
                        onRetry = { fsSurface?.takeIf { it.isValid }?.let(onStartScrcpy) },
                        onSwitchToFallback = onDismiss,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            if (hudExpanded) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    shape = CircleShape,
                    color = Color(0xAA101014),
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.14f))
                ) {
                    val rotSuffix = if (viewRotationDegrees != 0) " · ${viewRotationDegrees}°" else ""
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        NativeLiveDot(
                            color = if (!useFallbackScreenshot && scrcpyState.status == ScrcpyStatus.LIVE) c.glow else Color(0xFF7D7D87),
                            pulsing = !useFallbackScreenshot && scrcpyState.status == ScrcpyStatus.LIVE,
                            size = 6.dp
                        )
                        Text(
                            text = if (useFallbackScreenshot) "$deviceTitle · 抓图$rotSuffix"
                            else "$deviceTitle · ${scrcpyState.fps} fps · ${realDims.first}×${realDims.second}$rotSuffix",
                            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                            color = Color(0xFFEAEAE8)
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    shape = CircleShape,
                    color = Color(0xCC141418),
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.16f))
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FullscreenHudBtn("返回", Icons.AutoMirrored.Outlined.Undo) { onSendScrcpyKey(KeyEvent.KEYCODE_BACK, "返回") }
                        FullscreenHudBtn("主页", Icons.Outlined.Home) { onSendScrcpyKey(KeyEvent.KEYCODE_HOME, "主页") }
                        FullscreenHudBtn("多任务", Icons.Outlined.DynamicFeed) { onSendScrcpyKey(KeyEvent.KEYCODE_APP_SWITCH, "多任务") }
                        FullscreenHudBtn(
                            if (viewRotationDegrees == 0) "旋转" else "${viewRotationDegrees}°",
                            Icons.Outlined.Rotate90DegreesCw,
                            onRotateView
                        )
                        FullscreenHudBtn("旋屏", Icons.Outlined.ScreenRotation, onRotateDevice)
                        FullscreenHudBtn("文本", Icons.Outlined.Keyboard, onOpenTextInput)
                        if (useFallbackScreenshot) {
                            FullscreenHudBtn("刷新", Icons.Outlined.Refresh) { if (!isCapturing) onCaptureScreen() }
                        }
                        FullscreenHudBtn("收起", Icons.Outlined.KeyboardArrowDown) { hudExpanded = false }
                        NativePressable(onClick = onDismiss) {
                            Surface(shape = CircleShape, color = c.glow) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Outlined.FullscreenExit, contentDescription = "退出全屏", tint = Color(0xFF111114), modifier = Modifier.size(15.dp))
                                    Text("退出", style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp), color = Color(0xFF111114))
                                }
                            }
                        }
                    }
                }
            } else {
                NativePressable(
                    onClick = { hudExpanded = true },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(14.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xAA141418),
                        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.20f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "展开控制条", tint = c.glow, modifier = Modifier.size(15.dp))
                            Text("控制", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FullscreenHudBtn(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    NativePressable(onClick = onClick) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(Color(0x1CFFFFFF))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = label, tint = Color(0xFFEAEAE8), modifier = Modifier.size(15.dp))
            Text(label, style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = Color.White, maxLines = 1)
        }
    }
}
