package dev.adbbridge.app.ui.screens

import android.net.Uri
import android.view.KeyEvent
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.VolumeDown
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.SwipeDown
import androidx.compose.material.icons.outlined.SwipeUp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.adbbridge.app.data.model.InputRequest
import dev.adbbridge.app.data.scrcpy.ScrcpyProtocol
import dev.adbbridge.app.data.scrcpy.ScrcpyStatus
import dev.adbbridge.app.data.scrcpy.ScrcpyStreamConfig
import dev.adbbridge.app.ui.components.NativeGlassPanel
import dev.adbbridge.app.ui.components.NativeListRow
import dev.adbbridge.app.ui.components.NativeLiveDot
import dev.adbbridge.app.ui.components.NativePressable
import dev.adbbridge.app.ui.components.NativePrimaryCapsuleButton
import dev.adbbridge.app.ui.components.NativeSegmentedControl
import dev.adbbridge.app.ui.components.NativeShimmerBox
import dev.adbbridge.app.ui.components.NativeToolbarCapsule
import dev.adbbridge.app.ui.components.NativeToolbarCircle
import dev.adbbridge.app.ui.state.ScrcpyUiState
import dev.adbbridge.app.ui.theme.BridgeLayout
import dev.adbbridge.app.ui.theme.NativeRadius
import dev.adbbridge.app.ui.theme.NativeTheme

private data class RemoteKeyItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val category: String,
    val amberAccent: Boolean = false,
    val onClick: () -> Unit
)

/**
 * Calibrated Dark Cinema Stage Scrcpy Console:
 * Live H.264 stream sits inside a deep obsidian stage (`c.stageBg`) with zero glare,
 * paired with a fixed-width `112dp` vertically-scrollable 25-key strip (never expands horizontally)
 * and instant 4-way GPU `TextureView` rotation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceScrcpyScreen(
    state: ScrcpyUiState,
    onCloseToShell: () -> Unit,
    onStartScrcpy: (Surface) -> Unit,
    onStopScrcpy: () -> Unit,
    onUpdateScrcpyConfig: (ScrcpyStreamConfig) -> Unit,
    onSendScrcpyTouch: (Int, Long, Int, Int) -> Unit,
    onSendScrcpyKey: (Int, String) -> Unit,
    onSendTextOrClipboard: (String, Boolean) -> Unit,
    onToggleDisplayPower: () -> Unit,
    onRotateDevice: () -> Unit,
    onSystemPanelAction: (String) -> Unit,
    onCaptureScreen: () -> Unit,
    onSendInput: (InputRequest, String, Boolean) -> Unit,
    onInstallApk: (Uri) -> Unit,
    onRebootDevice: (String) -> Unit
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val isWide = layout.twoColumnDetail

    var useFallbackScreenshot by rememberSaveable { mutableStateOf(false) }
    var autoRefreshFallback by rememberSaveable { mutableStateOf(false) }
    var fullscreenRemote by remember { mutableStateOf(false) }
    var showStreamSettingsSheet by remember { mutableStateOf(false) }
    var showTextInputDialog by remember { mutableStateOf(false) }
    var quickTextInput by rememberSaveable { mutableStateOf("") }
    var dockVisible by rememberSaveable { mutableStateOf(true) }
    var viewRotationDegrees by rememberSaveable { mutableIntStateOf(0) }
    var scrcpyRestartTrigger by remember { mutableIntStateOf(0) }
    var showRebootDialog by remember { mutableStateOf(false) }
    var keyCategoryIdx by rememberSaveable { mutableIntStateOf(0) }
    var showPhoneMoreKeysSheet by remember { mutableStateOf(false) }
    var latestSurface by remember { mutableStateOf<Surface?>(null) }

    val apkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> if (uri != null) onInstallApk(uri) }

    val realDims = remember(state.deviceScreenSize, state.screenshotBitmap, state.scrcpyState.videoWidth, state.scrcpyState.videoHeight) {
        if (state.scrcpyState.videoWidth > 0 && state.scrcpyState.videoHeight > 0) {
            state.scrcpyState.videoWidth to state.scrcpyState.videoHeight
        } else {
            resolveTargetDimensions(state.deviceScreenSize, state.screenshotBitmap)
        }
    }

    LaunchedEffect(scrcpyRestartTrigger) {
        if (scrcpyRestartTrigger > 0 && !useFallbackScreenshot) {
            latestSurface?.takeIf { it.isValid }?.let(onStartScrcpy)
        }
    }

    DisposableEffect(Unit) {
        onDispose { onStopScrcpy() }
    }

    val (wDim, hDim) = realDims
    val onRotateView: () -> Unit = { viewRotationDegrees = (viewRotationDegrees + 90) % 360 }
    val onTapMapped: (Int, Int) -> Unit = { rx, ry ->
        onSendInput(InputRequest(action = "tap", x = rx, y = ry), "点按 ($rx,$ry)", autoRefreshFallback)
    }
    val onSwipeMapped: (Int, Int, Int, Int, Int) -> Unit = { x1, y1, x2, y2, dur ->
        onSendInput(InputRequest(action = "swipe", x = x1, y = y1, x2 = x2, y2 = y2, durationMs = dur), "划屏", autoRefreshFallback)
    }

    val allRemoteKeys = remember(state.scrcpyState.displayPowerOn, state.scrcpyState.status, wDim, hDim, viewRotationDegrees) {
        listOf(
            RemoteKeyItem("back", "返回", Icons.AutoMirrored.Outlined.Undo, "导航", amberAccent = true) { onSendScrcpyKey(KeyEvent.KEYCODE_BACK, "返回") },
            RemoteKeyItem("home", "主页", Icons.Outlined.Home, "导航") { onSendScrcpyKey(KeyEvent.KEYCODE_HOME, "主页") },
            RemoteKeyItem("recent", "多任务", Icons.Outlined.DynamicFeed, "导航") { onSendScrcpyKey(KeyEvent.KEYCODE_APP_SWITCH, "多任务") },
            RemoteKeyItem("power", if (state.scrcpyState.displayPowerOn) "息屏" else "亮屏", Icons.Outlined.PowerSettingsNew, "导航") { onToggleDisplayPower() },
            RemoteKeyItem("vol_up", "音量+", Icons.AutoMirrored.Outlined.VolumeUp, "媒体") { onSendScrcpyKey(KeyEvent.KEYCODE_VOLUME_UP, "音量+") },
            RemoteKeyItem("vol_down", "音量−", Icons.AutoMirrored.Outlined.VolumeDown, "媒体") { onSendScrcpyKey(KeyEvent.KEYCODE_VOLUME_DOWN, "音量−") },
            RemoteKeyItem("rotate_view", if (viewRotationDegrees == 0) "旋转画面" else "${viewRotationDegrees}°", Icons.Outlined.Rotate90DegreesCw, "导航", amberAccent = viewRotationDegrees != 0, onClick = onRotateView),
            RemoteKeyItem("rotate", "设备旋屏", Icons.Outlined.ScreenRotation, "导航") {
                if (state.scrcpyState.status == ScrcpyStatus.LIVE) onRotateDevice() else onSendScrcpyKey(KeyEvent.KEYCODE_POWER, "电源")
            },
            RemoteKeyItem("notif", "通知栏", Icons.Outlined.Notifications, "导航") { onSystemPanelAction("notifications") },
            RemoteKeyItem("qs", "快捷设置", Icons.Outlined.Settings, "导航") { onSystemPanelAction("settings") },
            RemoteKeyItem("collapse", "收起面板", Icons.Outlined.UnfoldLess, "导航") { onSystemPanelAction("collapse") },
            RemoteKeyItem("menu", "菜单", Icons.Outlined.Menu, "导航") { onSendScrcpyKey(KeyEvent.KEYCODE_MENU, "菜单") },
            RemoteKeyItem("up", "方向上", Icons.Outlined.KeyboardArrowUp, "方向") { onSendScrcpyKey(KeyEvent.KEYCODE_DPAD_UP, "方向上") },
            RemoteKeyItem("down", "方向下", Icons.Outlined.KeyboardArrowDown, "方向") { onSendScrcpyKey(KeyEvent.KEYCODE_DPAD_DOWN, "方向下") },
            RemoteKeyItem("left", "方向左", Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "方向") { onSendScrcpyKey(KeyEvent.KEYCODE_DPAD_LEFT, "方向左") },
            RemoteKeyItem("right", "方向右", Icons.AutoMirrored.Outlined.KeyboardArrowRight, "方向") { onSendScrcpyKey(KeyEvent.KEYCODE_DPAD_RIGHT, "方向右") },
            RemoteKeyItem("enter", "确认", Icons.AutoMirrored.Outlined.KeyboardReturn, "方向") { onSendScrcpyKey(KeyEvent.KEYCODE_ENTER, "确认") },
            RemoteKeyItem("del", "退格", Icons.AutoMirrored.Outlined.Backspace, "方向") { onSendScrcpyKey(KeyEvent.KEYCODE_DEL, "退格") },
            RemoteKeyItem("swipe_up", "上滑", Icons.Outlined.SwipeUp, "方向") { onSwipeMapped(wDim / 2, (hDim * 0.74f).toInt(), wDim / 2, (hDim * 0.24f).toInt(), 260) },
            RemoteKeyItem("swipe_down", "下滑", Icons.Outlined.SwipeDown, "方向") { onSwipeMapped(wDim / 2, (hDim * 0.24f).toInt(), wDim / 2, (hDim * 0.74f).toInt(), 260) },
            RemoteKeyItem("wake", "唤醒", Icons.Outlined.WbSunny, "方向") { onSendScrcpyKey(KeyEvent.KEYCODE_WAKEUP, "唤醒") },
            RemoteKeyItem("mute", "静音", Icons.AutoMirrored.Outlined.VolumeOff, "媒体") { onSendScrcpyKey(KeyEvent.KEYCODE_VOLUME_MUTE, "静音") },
            RemoteKeyItem("play", "播放暂停", Icons.Outlined.PlayArrow, "媒体") { onSendScrcpyKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "播放暂停") },
            RemoteKeyItem("prev", "上一曲", Icons.Outlined.SkipPrevious, "媒体") { onSendScrcpyKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "上一曲") },
            RemoteKeyItem("next", "下一曲", Icons.Outlined.SkipNext, "媒体") { onSendScrcpyKey(KeyEvent.KEYCODE_MEDIA_NEXT, "下一曲") }
        )
    }

    // ---- Dialogs & Sheets ----

    if (showRebootDialog) {
        RebootConfirmDialog(
            deviceTitle = state.deviceTitle,
            selectedSerial = state.selectedSerial,
            onConfirm = {
                showRebootDialog = false
                onRebootDevice("")
            },
            onDismiss = { showRebootDialog = false }
        )
    }

    if (showStreamSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showStreamSettingsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.canvas,
            contentColor = c.ink,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("推流参数", style = MaterialTheme.typography.titleMedium, color = c.ink)
                NativeGlassPanel(radius = NativeRadius.panel) {
                    val cfg = state.scrcpyConfig
                    NativeListRow(
                        title = "分辨率",
                        leadingIcon = Icons.Outlined.Tv,
                        trailingValue = if (cfg.maxSize == 0) "原画" else "${cfg.maxSize}p",
                        onClick = {
                            val nextSize = when (cfg.maxSize) { 720 -> 1080; 1080 -> 1280; 1280 -> 0; else -> 720 }
                            onUpdateScrcpyConfig(cfg.copy(maxSize = nextSize))
                            scrcpyRestartTrigger++
                        }
                    )
                    NativeListRow(
                        title = "码率",
                        leadingIcon = Icons.Outlined.GraphicEq,
                        trailingValue = "${cfg.bitRateMbps} Mbps · H.264",
                        onClick = {
                            val nextMbps = when (cfg.bitRateMbps) { 2 -> 4; 4 -> 8; else -> 2 }
                            onUpdateScrcpyConfig(cfg.copy(bitRateMbps = nextMbps))
                            scrcpyRestartTrigger++
                        }
                    )
                    NativeListRow(
                        title = "保持亮屏",
                        leadingIcon = Icons.Outlined.LightMode,
                        trailingContent = {
                            Switch(
                                checked = cfg.stayAwake,
                                onCheckedChange = { onUpdateScrcpyConfig(cfg.copy(stayAwake = it)) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                            )
                        }
                    )
                    NativeListRow(
                        title = "通道",
                        leadingIcon = Icons.Outlined.PhotoCamera,
                        trailingValue = if (useFallbackScreenshot) "5038 抓图" else "Scrcpy",
                        showDivider = useFallbackScreenshot,
                        onClick = {
                            val next = !useFallbackScreenshot
                            useFallbackScreenshot = next
                            if (next) {
                                onStopScrcpy()
                                if (state.screenshotBitmap == null) onCaptureScreen()
                            }
                        }
                    )
                    if (useFallbackScreenshot) {
                        NativeListRow(
                            title = "点按后自动刷图",
                            showDivider = false,
                            trailingContent = {
                                Switch(
                                    checked = autoRefreshFallback,
                                    onCheckedChange = { autoRefreshFallback = it },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    if (showTextInputDialog) {
        AlertDialog(
            onDismissRequest = { showTextInputDialog = false },
            containerColor = c.surface,
            title = { Text("发送文本", color = c.ink) },
            text = {
                OutlinedTextField(
                    value = quickTextInput,
                    onValueChange = { quickTextInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("文本 / 中文剪贴板") }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = quickTextInput.isNotBlank(),
                    onClick = {
                        onSendTextOrClipboard(quickTextInput, true)
                        quickTextInput = ""
                        showTextInputDialog = false
                    }
                ) { Text("发送", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showTextInputDialog = false }) { Text("取消", color = c.ink2) }
            }
        )
    }

    if (fullscreenRemote) {
        FullscreenRemoteControlDialog(
            selectedSerial = state.selectedSerial,
            deviceTitle = state.deviceTitle,
            useFallbackScreenshot = useFallbackScreenshot,
            scrcpyState = state.scrcpyState,
            screenshot = state.screenshotBitmap,
            realDims = realDims,
            viewRotationDegrees = viewRotationDegrees,
            onRotateView = onRotateView,
            isCapturing = state.isCapturingScreen,
            enabled = !state.isBusy && state.selectedSerial.isNotBlank(),
            onStartScrcpy = onStartScrcpy,
            onStopScrcpy = onStopScrcpy,
            onSendScrcpyTouch = onSendScrcpyTouch,
            onSendScrcpyKey = onSendScrcpyKey,
            onRotateDevice = onRotateDevice,
            onOpenTextInput = { showTextInputDialog = true },
            onCaptureScreen = onCaptureScreen,
            onTapMapped = onTapMapped,
            onSwipeMapped = onSwipeMapped,
            onDismiss = {
                onStopScrcpy()
                fullscreenRemote = false
            }
        )
    }

    if (showPhoneMoreKeysSheet && !isWide) {
        val visibleKeys = remember(allRemoteKeys, keyCategoryIdx) {
            when (keyCategoryIdx) {
                1 -> allRemoteKeys.filter { it.category == "导航" }
                2 -> allRemoteKeys.filter { it.category == "方向" }
                3 -> allRemoteKeys.filter { it.category == "媒体" }
                else -> allRemoteKeys
            }
        }
        ModalBottomSheet(
            onDismissRequest = { showPhoneMoreKeysSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.canvas,
            contentColor = c.ink,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("按键", style = MaterialTheme.typography.titleMedium, color = c.ink)
                    NativeSegmentedControl(
                        options = listOf("全部", "导航", "方向", "媒体"),
                        selectedIndex = keyCategoryIdx,
                        onSelect = { keyCategoryIdx = it },
                        scrollable = true
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    visibleKeys.chunked(4).forEach { rowItems ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowItems.forEach { key ->
                                NativePressable(onClick = key.onClick, modifier = Modifier.weight(1f)) {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().height(54.dp),
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (key.amberAccent) c.glow.copy(alpha = 0.24f) else c.surface,
                                        border = BorderStroke(0.5.dp, c.hairline)
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxSize().padding(4.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Icon(key.icon, contentDescription = key.label, tint = if (key.amberAccent) c.tint else c.ink2, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(key.label, style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                            repeat(4 - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }

    // ---- Main Scrcpy Layout ----
    val btnSize = 36.dp
    val videoW = state.scrcpyState.videoWidth.takeIf { it > 0 } ?: realDims.first
    val videoH = state.scrcpyState.videoHeight.takeIf { it > 0 } ?: realDims.second
    val isLive = !useFallbackScreenshot && state.scrcpyState.status == ScrcpyStatus.LIVE
    val liveSummary = when {
        useFallbackScreenshot -> "5038 · ${videoW}×${videoH}"
        isLive -> "LIVE · ${videoW}×${videoH} · ${state.scrcpyState.fps} fps · ${state.scrcpyState.latencyMs} ms"
        state.scrcpyState.status == ScrcpyStatus.CONNECTING -> "连接中..."
        state.scrcpyState.status == ScrcpyStatus.ERROR -> "已断开"
        else -> state.selectedSerial
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = if (isWide) 14.dp else 10.dp)
    ) {
        // Ultra-Slim Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NativeToolbarCircle(
                    icon = Icons.Outlined.Close,
                    contentDescription = "返回 Shell",
                    onClick = onCloseToShell,
                    size = btnSize
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.deviceTitle,
                        style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        NativeLiveDot(
                            color = when {
                                isLive -> c.tint
                                state.scrcpyState.status == ScrcpyStatus.ERROR -> c.error
                                else -> c.ink3
                            },
                            pulsing = isLive,
                            size = 6.dp
                        )
                        Text(
                            text = liveSummary,
                            style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                            color = c.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                NativePressable(
                    enabled = !useFallbackScreenshot || state.screenshotBitmap != null,
                    onClick = {
                        onStopScrcpy()
                        fullscreenRemote = true
                    }
                ) {
                    Surface(modifier = Modifier.height(btnSize), shape = CircleShape, color = c.glow) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Outlined.Fullscreen, contentDescription = "全屏", tint = Color(0xFF111114), modifier = Modifier.size(16.dp))
                            Text("全屏", style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp), color = Color(0xFF111114))
                        }
                    }
                }

                if (viewRotationDegrees == 0) {
                    NativeToolbarCircle(icon = Icons.Outlined.Rotate90DegreesCw, contentDescription = "旋转画面", onClick = onRotateView, size = btnSize)
                } else {
                    NativeToolbarCapsule(
                        label = "${viewRotationDegrees}°",
                        leadingIcon = Icons.Outlined.Rotate90DegreesCw,
                        iconTint = c.tint,
                        height = btnSize,
                        onClick = onRotateView
                    )
                }

                NativeToolbarCircle(icon = Icons.Outlined.Keyboard, contentDescription = "文本", onClick = { showTextInputDialog = true }, size = btnSize)
                NativeToolbarCircle(icon = Icons.Outlined.Tune, contentDescription = "参数", onClick = { showStreamSettingsSheet = true }, size = btnSize)
                if (isWide) {
                    NativeToolbarCircle(
                        icon = Icons.Outlined.PhotoCamera,
                        contentDescription = "抓图",
                        onClick = {
                            useFallbackScreenshot = true
                            onStopScrcpy()
                            onCaptureScreen()
                        },
                        enabled = !state.isCapturingScreen,
                        size = btnSize
                    )
                    NativeToolbarCircle(
                        icon = Icons.Outlined.Download,
                        contentDescription = "安装 APK",
                        onClick = { apkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*")) },
                        enabled = !state.isBusy && !state.isInstallingApk,
                        size = btnSize
                    )
                    NativeToolbarCircle(
                        icon = Icons.Outlined.RestartAlt,
                        contentDescription = "重启",
                        onClick = { showRebootDialog = true },
                        enabled = !state.isBusy,
                        size = btnSize
                    )
                    NativeToolbarCapsule(
                        label = if (dockVisible) "隐藏按键" else "按键",
                        leadingIcon = if (dockVisible) Icons.Outlined.ChevronRight else Icons.Outlined.ChevronLeft,
                        iconTint = c.ink2,
                        height = btnSize,
                        onClick = { dockVisible = !dockVisible }
                    )
                }
            }
        }

        // Calibrated Dark Cinema Stage (eliminates glaring light fog around live video!)
        val displayStage: @Composable (Modifier) -> Unit = { mod ->
            Surface(
                modifier = mod,
                shape = RoundedCornerShape(20.dp),
                color = c.stageBg,
                border = BorderStroke(0.5.dp, Color(0xFF23232A)),
                shadowElevation = 0.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (useFallbackScreenshot) {
                        val shot = state.screenshotBitmap
                        if (state.isCapturingScreen && shot == null) {
                            NativeShimmerBox(modifier = Modifier.fillMaxSize(), cornerRadius = 12.dp)
                        } else if (shot != null) {
                            val (effW, effH) = ScrcpyProtocol.rotatedVideoDimensions(shot.width, shot.height, viewRotationDegrees)
                            val ratio = (effW.toFloat() / effH.coerceAtLeast(1).toFloat()).coerceIn(0.35f, 3.5f)
                            BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                val avail = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
                                val (fitW, fitH) = if (ratio >= avail) maxWidth to (maxWidth / ratio) else (maxHeight * ratio) to maxHeight
                                Surface(
                                    modifier = Modifier.size(fitW, fitH),
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color.Black,
                                    border = BorderStroke(0.75.dp, Color(0xFF2B2B32))
                                ) {
                                    TouchSwipeScreenshotCanvas(
                                        screenshot = shot,
                                        realDims = realDims,
                                        rotationDegrees = viewRotationDegrees,
                                        enabled = !state.isBusy && state.selectedSerial.isNotBlank(),
                                        onTapMapped = onTapMapped,
                                        onSwipeMapped = onSwipeMapped,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Outlined.Screenshot, contentDescription = null, tint = Color(0xFF8A8A94), modifier = Modifier.size(28.dp))
                                NativePrimaryCapsuleButton(
                                    text = "抓取屏幕",
                                    amber = true,
                                    enabled = !state.isCapturingScreen,
                                    onClick = onCaptureScreen,
                                    height = 38.dp,
                                    modifier = Modifier.width(136.dp)
                                )
                            }
                        }
                        NativePressable(
                            onClick = { useFallbackScreenshot = false },
                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                        ) {
                            Surface(shape = CircleShape, color = Color(0xBB18181E), border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.14f))) {
                                Text("切回实时流", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = Color.White, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                            }
                        }
                    } else if (!fullscreenRemote) {
                        ScrcpyLiveSurface(
                            serial = state.selectedSerial,
                            scrcpyState = state.scrcpyState,
                            fallbackDims = realDims,
                            viewRotationDegrees = viewRotationDegrees,
                            edgeToEdge = false,
                            onSurfaceReady = { surface ->
                                latestSurface = surface
                                onStartScrcpy(surface)
                            },
                            onSurfaceDestroyed = {
                                latestSurface = null
                                onStopScrcpy()
                            },
                            onTouch = onSendScrcpyTouch,
                            onRetry = { latestSurface?.takeIf { it.isValid }?.let(onStartScrcpy) },
                            onSwitchToFallback = {
                                useFallbackScreenshot = true
                                onStopScrcpy()
                                if (state.screenshotBitmap == null) onCaptureScreen()
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    if (isWide && !dockVisible) {
                        NativePressable(
                            onClick = { dockVisible = true },
                            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xCC18181E),
                                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.16f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Icon(Icons.Outlined.ChevronLeft, contentDescription = "显示按键", tint = Color.White, modifier = Modifier.size(15.dp))
                                    Text("按键", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isWide) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                displayStage(Modifier.weight(1f).fillMaxHeight())
                if (dockVisible) {
                    NativeGlassPanel(
                        radius = 20.dp,
                        modifier = Modifier.width(112.dp).fillMaxHeight(),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("按键", style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp), color = c.ink2, modifier = Modifier.padding(start = 4.dp))
                            NativePressable(onClick = { dockVisible = false }) {
                                Box(modifier = Modifier.size(26.dp).clip(CircleShape).background(c.well), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.ChevronRight, contentDescription = "隐藏", tint = c.ink2, modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            contentPadding = PaddingValues(bottom = 4.dp)
                        ) {
                            items(items = allRemoteKeys, key = { it.id }) { key ->
                                SlimDockKeyButton(label = key.label, icon = key.icon, amberAccent = key.amberAccent, onClick = key.onClick)
                            }
                            item(key = "dock_div") {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 3.dp), thickness = 0.5.dp, color = c.hairline)
                            }
                            item(key = "dock_txt") {
                                SlimDockKeyButton(label = "文本", icon = Icons.Outlined.Keyboard, onClick = { showTextInputDialog = true })
                            }
                            item(key = "dock_cfg") {
                                SlimDockKeyButton(
                                    label = if (state.scrcpyConfig.maxSize == 0) "原画" else "${state.scrcpyConfig.maxSize}p",
                                    icon = Icons.Outlined.Tune,
                                    onClick = { showStreamSettingsSheet = true }
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                displayStage(Modifier.weight(1f).fillMaxWidth())
                NativeGlassPanel(radius = 20.dp, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(
                            Triple("返回", Icons.AutoMirrored.Outlined.Undo, true) to { onSendScrcpyKey(KeyEvent.KEYCODE_BACK, "返回") },
                            Triple("主页", Icons.Outlined.Home, false) to { onSendScrcpyKey(KeyEvent.KEYCODE_HOME, "主页") },
                            Triple("多任务", Icons.Outlined.DynamicFeed, false) to { onSendScrcpyKey(KeyEvent.KEYCODE_APP_SWITCH, "多任务") },
                            Triple(if (viewRotationDegrees == 0) "旋转" else "${viewRotationDegrees}°", Icons.Outlined.Rotate90DegreesCw, viewRotationDegrees != 0) to onRotateView,
                            Triple("更多", Icons.Outlined.MoreHoriz, false) to { showPhoneMoreKeysSheet = true }
                        ).forEach { (meta, action) ->
                            val (lbl, ic, accent) = meta
                            NativePressable(onClick = action, modifier = Modifier.weight(1f)) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (accent) c.glow.copy(alpha = if (c.isDark) 0.22f else 0.28f) else Color.Transparent)
                                        .padding(vertical = 5.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(ic, contentDescription = lbl, tint = if (accent) c.tint else c.ink2, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(lbl, style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = c.ink, maxLines = 1)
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
private fun SlimDockKeyButton(
    label: String,
    icon: ImageVector,
    amberAccent: Boolean = false,
    onClick: () -> Unit
) {
    val c = NativeTheme.colors
    NativePressable(onClick = onClick) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
            shape = RoundedCornerShape(12.dp),
            color = if (amberAccent) c.glow.copy(alpha = if (c.isDark) 0.22f else 0.28f) else c.well.copy(alpha = 0.72f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(icon, contentDescription = label, tint = if (amberAccent) c.tint else c.ink2, modifier = Modifier.size(15.dp))
                Text(label, style = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
