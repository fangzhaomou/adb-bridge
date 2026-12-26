package dev.adbbridge.app.gateway

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import dev.adbbridge.app.MainActivity
import dev.adbbridge.app.data.model.GatewayRuntimeStatus
import dev.adbbridge.app.data.model.KeepAliveConfig
import dev.adbbridge.app.data.model.LocalWirelessAdbStatus
import dev.adbbridge.app.data.model.QrProxyTunnelRuntime
import dev.adbbridge.app.data.prefs.BridgeConfigStore
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class FloatingIndicatorLevel {
    ONLINE,
    PENDING,
    IDLE
}

data class FloatingOverlayModel(
    val shouldShow: Boolean,
    val anyActive: Boolean,
    val level: FloatingIndicatorLevel,
    val pillText: String,
    val httpSummary: String,
    val tunnelSummary: String,
    val local5555Summary: String
)

/**
 * Ultra-lightweight native Android View system overlay (zero ComposeView/Recomposer overhead, <0.2MB RAM):
 * - Collapsed: sleek obsidian floating capsule with live indicator dot & compact status text, freely draggable with edge-snap
 * - Expanded (on tap): compact status card showing HTTP Gateway / qr-proxy Tunnel / Local 5555 plus quick actions
 */
class FloatingStatusOverlay(
    context: Context,
    private val configStore: BridgeConfigStore,
    private val onStopAllServices: () -> Unit,
    private val onHideOverlay: () -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager by lazy {
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var pillRow: LinearLayout? = null
    private var dotView: View? = null
    private var pillLabel: TextView? = null
    private var expandedBox: LinearLayout? = null
    private var httpLine: TextView? = null
    private var tunnelLine: TextView? = null
    private var local5555Line: TextView? = null
    private var stopAllBtn: TextView? = null

    private var expanded = false
    private var snapAnimator: ValueAnimator? = null
    @Volatile private var visible = false
    @Volatile private var lastModel: FloatingOverlayModel = computeDisplayModel(
        config = KeepAliveConfig(),
        hasOverlayPermission = false,
        httpStatus = GatewayRuntimeStatus(),
        tunnelRuntime = QrProxyTunnelRuntime(),
        localAdb = LocalWirelessAdbStatus()
    )

    val isVisible: Boolean get() = visible

    fun sync(
        config: KeepAliveConfig,
        httpStatus: GatewayRuntimeStatus,
        tunnelRuntime: QrProxyTunnelRuntime,
        localAdb: LocalWirelessAdbStatus
    ) {
        val hasPerm = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
        val model = computeDisplayModel(config, hasPerm, httpStatus, tunnelRuntime, localAdb)
        lastModel = model
        runOnMain {
            if (model.shouldShow) {
                ensureAttached()
                renderModel(model)
            } else {
                detachImmediate()
            }
        }
    }

    fun hide() {
        runOnMain { detachImmediate() }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureAttached() {
        if (rootView != null) return
        val density = appContext.resources.displayMetrics.density
        val screenW = appContext.resources.displayMetrics.widthPixels
        val screenH = appContext.resources.displayMetrics.heightPixels
        val edgeMarginPx = dp(8, density)

        val container = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(16f, density)
                setColor(COLOR_BG)
                setStroke(dp(1, density).coerceAtLeast(1), COLOR_BORDER)
            }
            elevation = dpF(6f, density)
        }

        // Top compact status pill
        val header = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11, density), dp(7, density), dp(12, density), dp(7, density))
        }
        val dot = View(appContext).apply {
            val sz = dp(7, density)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                marginEnd = dp(7, density)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_IDLE)
            }
        }
        val titleTv = TextView(appContext).apply {
            setTextColor(COLOR_INK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
        }
        header.addView(dot)
        header.addView(titleTv)
        container.addView(header)

        // Expanded details panel (hidden by default)
        val details = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12, density), dp(2, density), dp(12, density), dp(10, density))
        }
        val divider = View(appContext).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                1
            ).apply {
                bottomMargin = dp(7, density)
            }
            setBackgroundColor(COLOR_DIVIDER)
        }
        details.addView(divider)

        val httpTv = createDetailLine(density)
        val tunnelTv = createDetailLine(density)
        val localTv = createDetailLine(density)
        details.addView(httpTv)
        details.addView(tunnelTv)
        details.addView(localTv)

        val actionsRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8, density), 0, 0)
        }
        val openBtn = createActionChip("打开应用", COLOR_ACCENT, COLOR_INK_DARK, density) {
            setExpanded(false)
            openMainApp()
        }
        val stopBtn = createActionChip("全部停止", COLOR_ERR_BG, COLOR_ERR_FG, density) {
            setExpanded(false)
            onStopAllServices()
        }
        val hideBtn = createActionChip("隐藏", COLOR_CHIP_BG, COLOR_INK_SUB, density) {
            setExpanded(false)
            onHideOverlay()
        }
        actionsRow.addView(openBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6, density) })
        actionsRow.addView(stopBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6, density) })
        actionsRow.addView(hideBtn)
        details.addView(actionsRow)
        container.addView(details)

        val dockRight = configStore.loadFloatingDockRight()
        val yRatio = configStore.loadFloatingYRatio()
        val initialY = (screenH * yRatio).roundToInt().coerceIn(dp(28, density), (screenH - dp(96, density)).coerceAtLeast(dp(40, density)))
        val initialX = if (dockRight) (screenW - dp(148, density)).coerceAtLeast(edgeMarginPx) else edgeMarginPx

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        // Smooth drag + tap expand/collapse + edge-snap
        val touchSlop = ViewConfiguration.get(appContext).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        header.setOnTouchListener { _, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val metrics = appContext.resources.displayMetrics
                        val viewW = container.width.coerceAtLeast(dp(96, density))
                        val viewH = container.height.coerceAtLeast(dp(34, density))
                        lp.x = (startX + dx).coerceIn(edgeMarginPx, (metrics.widthPixels - viewW - edgeMarginPx).coerceAtLeast(edgeMarginPx))
                        lp.y = (startY + dy).coerceIn(dp(24, density), (metrics.heightPixels - viewH - dp(24, density)).coerceAtLeast(dp(24, density)))
                        runCatching { windowManager.updateViewLayout(container, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) {
                        setExpanded(!expanded)
                    } else {
                        snapToNearestEdge(container, lp, edgeMarginPx, density)
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager.addView(container, params)
            rootView = container
            layoutParams = params
            pillRow = header
            dotView = dot
            pillLabel = titleTv
            expandedBox = details
            httpLine = httpTv
            tunnelLine = tunnelTv
            local5555Line = localTv
            stopAllBtn = stopBtn
            expanded = false
            visible = true
            onVisibilityChanged(true)

            // Snap accurately once measured so right-docked pill hugs the right edge cleanly
            container.post {
                val lp = layoutParams ?: return@post
                val metrics = appContext.resources.displayMetrics
                val w = container.width
                if (w > 0 && dockRight) {
                    lp.x = (metrics.widthPixels - w - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                    runCatching { windowManager.updateViewLayout(container, lp) }
                }
            }
        }.onFailure {
            detachImmediate()
        }
    }

    private fun snapToNearestEdge(
        container: View,
        lp: WindowManager.LayoutParams,
        edgeMarginPx: Int,
        density: Float
    ) {
        val metrics = appContext.resources.displayMetrics
        val viewW = container.width.coerceAtLeast(dp(96, density))
        val maxX = (metrics.widthPixels - viewW - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val centerX = lp.x + viewW / 2
        val dockRight = centerX >= metrics.widthPixels / 2
        val targetX = if (dockRight) maxX else edgeMarginPx
        val yRatio = if (metrics.heightPixels > 0) lp.y.toFloat() / metrics.heightPixels.toFloat() else 0.24f
        configStore.saveFloatingPosition(dockRight, yRatio)

        snapAnimator?.cancel()
        val fromX = lp.x
        snapAnimator = ValueAnimator.ofInt(fromX, targetX).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val v = rootView ?: return@addUpdateListener
                val curLp = layoutParams ?: return@addUpdateListener
                curLp.x = anim.animatedValue as Int
                runCatching { windowManager.updateViewLayout(v, curLp) }
            }
            start()
        }
    }

    private fun setExpanded(nextExpanded: Boolean) {
        expanded = nextExpanded
        expandedBox?.visibility = if (nextExpanded) View.VISIBLE else View.GONE
        val container = rootView ?: return
        val lp = layoutParams ?: return
        val density = appContext.resources.displayMetrics.density
        val edgeMarginPx = dp(8, density)
        container.post {
            val v = rootView ?: return@post
            val curLp = layoutParams ?: return@post
            val metrics = appContext.resources.displayMetrics
            val maxX = (metrics.widthPixels - v.width - edgeMarginPx).coerceAtLeast(edgeMarginPx)
            val maxY = (metrics.heightPixels - v.height - dp(24, density)).coerceAtLeast(dp(24, density))
            curLp.x = curLp.x.coerceIn(edgeMarginPx, maxX)
            curLp.y = curLp.y.coerceIn(dp(24, density), maxY)
            runCatching { windowManager.updateViewLayout(v, curLp) }
        }
    }

    private fun renderModel(model: FloatingOverlayModel) {
        val dotColor = when (model.level) {
            FloatingIndicatorLevel.ONLINE -> COLOR_ONLINE
            FloatingIndicatorLevel.PENDING -> COLOR_PENDING
            FloatingIndicatorLevel.IDLE -> COLOR_IDLE
        }
        (dotView?.background as? GradientDrawable)?.setColor(dotColor)
        pillLabel?.text = model.pillText
        httpLine?.text = "HTTP 网关  ·  ${model.httpSummary}"
        tunnelLine?.text = "内网穿透   ·  ${model.tunnelSummary}"
        local5555Line?.text = "本机 5555  ·  ${model.local5555Summary}"
        stopAllBtn?.visibility = if (model.anyActive) View.VISIBLE else View.GONE
    }

    private fun detachImmediate() {
        snapAnimator?.cancel()
        snapAnimator = null
        val view = rootView
        rootView = null
        layoutParams = null
        pillRow = null
        dotView = null
        pillLabel = null
        expandedBox = null
        httpLine = null
        tunnelLine = null
        local5555Line = null
        stopAllBtn = null
        expanded = false
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        if (visible) {
            visible = false
            onVisibilityChanged(false)
        }
    }

    private fun openMainApp() {
        runCatching {
            val intent = Intent(appContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            appContext.startActivity(intent)
        }
    }

    private fun createDetailLine(density: Float): TextView = TextView(appContext).apply {
        setTextColor(COLOR_INK_SUB)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.MONOSPACE
        maxLines = 1
        setPadding(0, dp(2, density), 0, dp(2, density))
    }

    private fun createActionChip(
        label: String,
        bgColor: Int,
        fgColor: Int,
        density: Float,
        onClick: () -> Unit
    ): TextView = TextView(appContext).apply {
        text = label
        setTextColor(fgColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(10, density), dp(5, density), dp(10, density), dp(5, density))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(99f, density)
            setColor(bgColor)
        }
        setOnClickListener { onClick() }
    }

    private fun dp(value: Int, density: Float): Int = (value * density).roundToInt()
    private fun dpF(value: Float, density: Float): Float = value * density

    companion object {
        private const val COLOR_BG = 0xEA121317.toInt()
        private const val COLOR_BORDER = 0x38FFFFFF.toInt()
        private const val COLOR_DIVIDER = 0x24FFFFFF.toInt()
        private const val COLOR_INK = 0xFFF5F5F7.toInt()
        private const val COLOR_INK_SUB = 0xFFB8BCC6.toInt()
        private const val COLOR_INK_DARK = 0xFF111114.toInt()
        private const val COLOR_ONLINE = 0xFF22C55E.toInt()
        private const val COLOR_PENDING = 0xFFF59E0B.toInt()
        private const val COLOR_IDLE = 0xFF71717A.toInt()
        private const val COLOR_ACCENT = 0xFFF59E0B.toInt()
        private const val COLOR_CHIP_BG = 0x26FFFFFF.toInt()
        private const val COLOR_ERR_BG = 0x2AEF4444.toInt()
        private const val COLOR_ERR_FG = 0xFFFCA5A5.toInt()

        /**
         * Pure-JVM display model computation for unit testing and deterministic overlay rendering.
         */
        fun computeDisplayModel(
            config: KeepAliveConfig,
            hasOverlayPermission: Boolean,
            httpStatus: GatewayRuntimeStatus,
            tunnelRuntime: QrProxyTunnelRuntime,
            localAdb: LocalWirelessAdbStatus
        ): FloatingOverlayModel {
            val httpOn = httpStatus.running
            val tunnelOn = tunnelRuntime.running
            val local5555On = localAdb.enabled
            val anyServiceActive = httpOn || tunnelOn
            val anyActive = anyServiceActive || local5555On
            val shouldShow = config.floatingWindowEnabled &&
                hasOverlayPermission &&
                (!config.floatingOnlyWhenActive || anyActive)

            val level = when {
                tunnelRuntime.connected || httpOn -> FloatingIndicatorLevel.ONLINE
                tunnelOn || local5555On -> FloatingIndicatorLevel.PENDING
                else -> FloatingIndicatorLevel.IDLE
            }

            val tunnelProto = tunnelRuntime.transport.uppercase(Locale.US).ifBlank { "V2" }
            val pillText = when {
                httpOn && tunnelRuntime.connected -> "网关+穿透·$tunnelProto"
                httpOn && tunnelOn -> "网关+穿透..."
                tunnelRuntime.connected && local5555On -> "穿透·$tunnelProto·5555"
                tunnelRuntime.connected -> "穿透·$tunnelProto"
                tunnelOn -> "穿透建连中"
                httpOn && local5555On -> "网关·5555"
                httpOn -> "网关 :${httpStatus.port}"
                local5555On -> "本机 ${localAdb.port}"
                else -> "ADB 待机"
            }

            val httpSummary = if (httpOn) {
                val ip = httpStatus.lanIp.ifBlank { "127.0.0.1" }
                "$ip:${httpStatus.port}"
            } else {
                "未启动"
            }
            val tunnelSummary = if (tunnelOn) tunnelRuntime.statusLabel else "未启动"
            val local5555Summary = when {
                localAdb.listening -> localAdb.address.ifBlank { "127.0.0.1:${localAdb.port}" }
                local5555On -> "已开启 :${localAdb.port}"
                else -> "未开启"
            }

            return FloatingOverlayModel(
                shouldShow = shouldShow,
                anyActive = anyServiceActive,
                level = level,
                pillText = pillText,
                httpSummary = httpSummary,
                tunnelSummary = tunnelSummary,
                local5555Summary = local5555Summary
            )
        }
    }
}
