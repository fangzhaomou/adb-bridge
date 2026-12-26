package dev.adbbridge.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.TabletAndroid
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.adbbridge.app.BuildConfig
import dev.adbbridge.app.data.model.AdbDeviceInfo
import dev.adbbridge.app.data.model.SavedWirelessDevice
import dev.adbbridge.app.data.parser.AdbParsers
import dev.adbbridge.app.ui.components.NativeGlassPanel
import dev.adbbridge.app.ui.components.NativeListRow
import dev.adbbridge.app.ui.components.NativeLiveDot
import dev.adbbridge.app.ui.components.NativePressable
import dev.adbbridge.app.ui.components.NativePrimaryCapsuleButton
import dev.adbbridge.app.ui.components.NativeProgressRibbon
import dev.adbbridge.app.ui.components.NativeRowActionPill
import dev.adbbridge.app.ui.components.NativeSecondaryCapsuleButton
import dev.adbbridge.app.ui.components.NativeSectionLabel
import dev.adbbridge.app.ui.components.NativeSegmentedControl
import dev.adbbridge.app.ui.components.NativeToolbarCapsule
import dev.adbbridge.app.ui.components.NativeToolbarCircle
import dev.adbbridge.app.ui.components.NativeWellTextField
import dev.adbbridge.app.ui.state.HomeUiState
import dev.adbbridge.app.ui.theme.BridgeLayout
import dev.adbbridge.app.ui.theme.NativeRadius
import dev.adbbridge.app.ui.theme.NativeTheme
import dev.adbbridge.app.ui.theme.ThemeMode

private data class ClipboardDetection(
    val label: String,
    val address: String,
    val pairCode: String = ""
) {
    val isPair: Boolean get() = pairCode.isNotEmpty()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    state: HomeUiState,
    onCycleTheme: () -> Unit,
    onOpenGateway: () -> Unit,
    onOpenGatewayTunnel: () -> Unit = onOpenGateway,
    onRefresh: () -> Unit,
    onRestartServer: () -> Unit,
    onScanMdns: () -> Unit,
    onStartLanScan: (String, String) -> Unit,
    onStopLanScan: () -> Unit,
    onConnectLanBatch: () -> Unit,
    onConnect: (String) -> Unit,
    onReconnect: (String) -> Unit,
    onDisconnect: (String) -> Unit,
    onPruneOffline: () -> Unit,
    onReconnectAll: () -> Unit,
    onPair: (String, String, Boolean) -> Unit,
    onEnableWireless: (String, Int) -> Unit,
    onSaveAlias: (String, String, Boolean?) -> Unit,
    onTogglePin: (String) -> Unit,
    onRemoveSaved: (String) -> Unit,
    onToggleLocalWireless: (Boolean, Int) -> Unit,
    onDismissWirelessResult: () -> Unit,
    onDismissPairResult: () -> Unit,
    onClearDiagnosis: () -> Unit,
    onOpenScrcpy: (String) -> Unit,
    onOpenShell: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    onCheckUpdate: () -> Unit = {},
    onOpenUpdateDialog: () -> Unit = {}
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val clipboard = LocalClipboardManager.current

    var filterTab by rememberSaveable { mutableIntStateOf(0) }
    var accessTab by rememberSaveable { mutableIntStateOf(0) }
    var showAccessSheet by remember { mutableStateOf(false) }

    var connectAddress by rememberSaveable { mutableStateOf("") }
    var scanPrefix by rememberSaveable { mutableStateOf("") }
    var scanPort by rememberSaveable { mutableStateOf("5555") }
    var pairAddress by rememberSaveable { mutableStateOf("") }
    var pairCode by rememberSaveable { mutableStateOf("") }
    var pairAutoConnect by rememberSaveable { mutableStateOf(true) }

    var editingAliasAddress by remember { mutableStateOf<String?>(null) }
    var editingAliasValue by remember { mutableStateOf("") }
    var editingAliasPinned by remember { mutableStateOf(false) }
    var tcpipTargetSerial by remember { mutableStateOf<String?>(null) }
    var tcpipPortInput by remember { mutableStateOf("5555") }
    var showLocalAdbDialog by remember { mutableStateOf(false) }

    val detectedPrefix = remember(state.lanIp) { AdbParsers.extractSubnetPrefix(state.lanIp) }
    LaunchedEffect(detectedPrefix) {
        if (scanPrefix.isBlank() && detectedPrefix.isNotBlank()) scanPrefix = detectedPrefix
    }

    // Defer clipboard Binder IPC off Frame 1 so cold start does ZERO ClipboardService IPC on Main Thread!
    var clipboardDetected by remember { mutableStateOf<ClipboardDetection?>(null) }
    LaunchedEffect(showAccessSheet, accessTab) {
        kotlinx.coroutines.delay(180)
        val raw = runCatching { clipboard.getText()?.text.orEmpty().trim() }.getOrDefault("")
        clipboardDetected = if (raw.isBlank() || raw.length > 96) null
        else {
            val pair = AdbParsers.parsePairCommand(raw)
            if (pair != null) {
                ClipboardDetection("${pair.first} · ${pair.second}", pair.first, pair.second)
            } else {
                val normalized = AdbParsers.normalizeWirelessAddress(raw)
                if (normalized.isNotBlank() && normalized.any(Char::isDigit)) {
                    ClipboardDetection(normalized, normalized)
                } else null
            }
        }
    }

    val savedByAddress = remember(state.savedDevices) { state.savedDevices.associateBy { it.address.lowercase() } }
    val onlineDevices = remember(state.devices) { state.devices.filter { it.isOnline } }
    val offlineDevices = remember(state.devices) { state.devices.filter { !it.isOnline } }
    val activeSerialSet = remember(state.devices) { state.devices.map { it.serial.lowercase() }.toSet() }
    val standbySavedDevices = remember(state.savedDevices, activeSerialSet) {
        state.savedDevices.filterNot { it.address.lowercase() in activeSerialSet }
    }

    val visibleOnline = remember(onlineDevices, filterTab, savedByAddress) {
        when (filterTab) {
            0, 1 -> onlineDevices
            2 -> onlineDevices.filter { savedByAddress[it.serial.lowercase()]?.pinned == true }
            else -> emptyList()
        }
    }
    val visibleOffline = remember(offlineDevices, filterTab) {
        when (filterTab) { 0, 3 -> offlineDevices; else -> emptyList() }
    }
    val visibleSavedStandby = remember(standbySavedDevices, filterTab) {
        when (filterTab) {
            0 -> standbySavedDevices
            2 -> standbySavedDevices.filter { it.pinned }
            else -> emptyList()
        }
    }

    val totalCount = onlineDevices.size + offlineDevices.size + standbySavedDevices.size
    val favoriteCount = onlineDevices.count { savedByAddress[it.serial.lowercase()]?.pinned == true } +
        standbySavedDevices.count { it.pinned }
    val hasOfflineOrPinned = offlineDevices.any { it.isWireless } || state.savedDevices.any { it.pinned }

    // ---- Dialogs ----
    if (editingAliasAddress != null) {
        val addr = editingAliasAddress!!
        AlertDialog(
            onDismissRequest = { editingAliasAddress = null },
            containerColor = c.surface,
            title = { Text("设备备注", color = c.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(addr, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp), color = c.ink2)
                    OutlinedTextField(
                        value = editingAliasValue,
                        onValueChange = { editingAliasValue = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("备注名") }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("置顶常用", style = MaterialTheme.typography.bodyMedium, color = c.ink)
                        Switch(
                            checked = editingAliasPinned,
                            onCheckedChange = { editingAliasPinned = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveAlias(addr, editingAliasValue.trim(), editingAliasPinned)
                        editingAliasAddress = null
                    }
                ) { Text("保存", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { editingAliasAddress = null }) { Text("取消", color = c.ink2) }
            }
        )
    }

    if (tcpipTargetSerial != null) {
        val target = tcpipTargetSerial!!
        AlertDialog(
            onDismissRequest = { tcpipTargetSerial = null },
            containerColor = c.surface,
            title = { Text("固定 TCP/IP 端口", color = c.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(target, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp), color = c.ink2)
                    OutlinedTextField(
                        value = tcpipPortInput,
                        onValueChange = { tcpipPortInput = it.filter(Char::isDigit).take(5) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text("端口") }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val port = tcpipPortInput.toIntOrNull()?.takeIf { it in 1024..65535 } ?: 5555
                        tcpipTargetSerial = null
                        onEnableWireless(target, port)
                    }
                ) { Text("开启", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { tcpipTargetSerial = null }) { Text("取消", color = c.ink2) }
            }
        )
    }

    if (showLocalAdbDialog) {
        val local = state.localWirelessAdb
        val connectAddr = local.address.ifBlank {
            val host = state.lanIp.ifBlank { "127.0.0.1" }
            "$host:${local.port}"
        }
        AlertDialog(
            onDismissRequest = { showLocalAdbDialog = false },
            containerColor = c.surface,
            title = { Text("本机 ${local.port} ADB 服务", color = c.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        NativeLiveDot(
                            color = if (local.listening) c.success else if (local.enabled) c.tint else c.ink3,
                            pulsing = local.listening,
                            size = 7.dp
                        )
                        Text(
                            text = when {
                                local.listening -> "监听中 · 局域网与内网穿透可直接连接"
                                local.enabled -> "已开启端口 ${local.port}"
                                else -> "未开启（点击下方一键通过 Root 启动本机 adbd 5555）"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = c.ink2
                        )
                    }
                    if (local.enabled) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.well,
                            border = BorderStroke(0.5.dp, c.hairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "adb connect $connectAddr",
                                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp),
                                color = c.ink,
                                modifier = Modifier.padding(11.dp)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { onCopy("本机 ADB 命令", "adb connect $connectAddr") }) {
                                Text("复制命令", color = c.tint, fontWeight = FontWeight.SemiBold)
                            }
                            TextButton(
                                onClick = {
                                    showLocalAdbDialog = false
                                    onConnect("127.0.0.1:${local.port}")
                                }
                            ) { Text("连入设备列表", color = c.ink) }
                            TextButton(
                                onClick = {
                                    showLocalAdbDialog = false
                                    onOpenGatewayTunnel()
                                }
                            ) { Text("内网穿透", color = c.ink) }
                        }
                    }
                }
            },
            confirmButton = {
                if (local.enabled) {
                    TextButton(
                        enabled = !state.isTogglingLocalWireless,
                        onClick = {
                            showLocalAdbDialog = false
                            onToggleLocalWireless(false, local.port)
                        }
                    ) { Text("关闭 5555", color = c.error, fontWeight = FontWeight.SemiBold) }
                } else {
                    TextButton(
                        enabled = !state.isTogglingLocalWireless,
                        onClick = {
                            showLocalAdbDialog = false
                            onToggleLocalWireless(true, 5555)
                        }
                    ) { Text("Root 开启 5555", color = c.tint, fontWeight = FontWeight.SemiBold) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showLocalAdbDialog = false }) { Text("关闭", color = c.ink2) }
            }
        )
    }

    val accessPanelContent: @Composable () -> Unit = {
        AccessHubPanel(
            state = state,
            accessTab = accessTab,
            onSelectAccessTab = { accessTab = it },
            connectAddress = connectAddress,
            onConnectAddressChange = { connectAddress = it },
            scanPrefix = scanPrefix,
            onScanPrefixChange = { scanPrefix = it },
            scanPort = scanPort,
            onScanPortChange = { scanPort = it },
            pairAddress = pairAddress,
            onPairAddressChange = { pairAddress = it },
            pairCode = pairCode,
            onPairCodeChange = { pairCode = it },
            pairAutoConnect = pairAutoConnect,
            onPairAutoConnectChange = { pairAutoConnect = it },
            clipboardDetected = clipboardDetected,
            onConnect = onConnect,
            onStartLanScan = onStartLanScan,
            onStopLanScan = onStopLanScan,
            onConnectLanBatch = onConnectLanBatch,
            onPair = onPair,
            onScanMdns = onScanMdns,
            onDismissWirelessResult = onDismissWirelessResult,
            onDismissPairResult = onDismissPairResult,
            onClearDiagnosis = onClearDiagnosis,
            onOpenShell = {
                showAccessSheet = false
                onOpenShell(it)
            },
            onCopy = onCopy
        )
    }

    val hostPanelContent: @Composable () -> Unit = {
        HostDiagnosticsPanel(
            state = state,
            onToggleLocalWireless = onToggleLocalWireless,
            onRestartServer = onRestartServer,
            onCopy = onCopy,
            onCheckUpdate = onCheckUpdate,
            onOpenUpdateDialog = onOpenUpdateDialog
        )
    }

    if (showAccessSheet && !layout.twoColumnHome) {
        ModalBottomSheet(
            onDismissRequest = { showAccessSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.canvas,
            contentColor = c.ink,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(layout.panelGap)
            ) {
                accessPanelContent()
                hostPanelContent()
            }
        }
    }

    // ---- Main Home Layout ----
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = layout.pageHorizontalPadding)
        ) {
            // Precision Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (layout.twoColumnHome) 12.dp else 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "设备",
                        style = MaterialTheme.typography.displaySmall,
                        color = c.ink,
                        maxLines = 1
                    )
                    if (state.lanIp.isNotBlank() || state.perf.lastLatencyMicros > 0L) {
                        val chipText = buildString {
                            if (state.lanIp.isNotBlank()) append(state.lanIp)
                            if (layout.twoColumnHome && state.perf.lastLatencyMicros > 0L) {
                                if (isNotEmpty()) append(" · ")
                                append(state.perf.lastLatencyDisplay)
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = c.surface,
                            border = BorderStroke(0.5.dp, c.hairline)
                        ) {
                            Text(
                                text = chipText,
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = c.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.availableUpdateVersion.isNotBlank()) {
                        NativeToolbarCapsule(
                            label = "更新 v${state.availableUpdateVersion}",
                            leadingIcon = Icons.Outlined.SystemUpdate,
                            iconTint = c.tint,
                            highlighted = true,
                            onClick = onOpenUpdateDialog
                        )
                    }
                    val themeIcon = when (state.themeMode) {
                        ThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto
                        ThemeMode.LIGHT -> Icons.Outlined.LightMode
                        ThemeMode.DARK -> Icons.Outlined.DarkMode
                    }
                    NativeToolbarCircle(icon = themeIcon, contentDescription = "外观", onClick = onCycleTheme)
                    NativeToolbarCircle(icon = Icons.Outlined.Refresh, contentDescription = "刷新", onClick = onRefresh, enabled = !state.isBusy)
                    val localOn = state.localWirelessAdb.enabled
                    NativeToolbarCapsule(
                        label = when {
                            state.isTogglingLocalWireless -> "5555..."
                            layout.twoColumnHome && localOn -> "本机 5555 已开"
                            layout.twoColumnHome -> "本机 5555"
                            localOn -> "5555 已开"
                            else -> "5555"
                        },
                        leadingIcon = if (localOn) null else Icons.Outlined.SettingsEthernet,
                        leadingAmberDot = localOn,
                        pulsingDot = state.localWirelessAdb.listening,
                        iconTint = if (localOn) c.success else c.ink2,
                        highlighted = false,
                        onClick = {
                            if (state.isTogglingLocalWireless) return@NativeToolbarCapsule
                            if (localOn) showLocalAdbDialog = true else onToggleLocalWireless(true, 5555)
                        }
                    )
                    val anyGatewayActive = state.gatewayRunning || state.tunnelRunning
                    val gatewayLabel = when {
                        state.gatewayRunning && state.tunnelRunning -> "网关+穿透"
                        state.tunnelRunning -> if (state.tunnelConnected) "穿透在线" else "穿透中"
                        state.gatewayRunning -> "网关运行"
                        else -> "网关"
                    }
                    NativeToolbarCapsule(
                        label = gatewayLabel,
                        leadingIcon = if (anyGatewayActive) null else Icons.Outlined.Hub,
                        leadingAmberDot = anyGatewayActive,
                        pulsingDot = anyGatewayActive,
                        iconTint = if (anyGatewayActive) c.tint else c.ink2,
                        highlighted = anyGatewayActive,
                        onClick = onOpenGateway
                    )
                }
            }

            val deviceListColumn: @Composable () -> Unit = {
                val filterOptions = remember(totalCount, onlineDevices.size, favoriteCount, offlineDevices.size) {
                    listOf(
                        if (totalCount > 0) "全部 $totalCount" else "全部",
                        if (onlineDevices.isNotEmpty()) "在线 ${onlineDevices.size}" else "在线",
                        if (favoriteCount > 0) "常用 $favoriteCount" else "常用",
                        if (offlineDevices.isNotEmpty()) "离线 ${offlineDevices.size}" else "离线"
                    )
                }
                NativeSegmentedControl(
                    options = filterOptions,
                    selectedIndex = filterTab,
                    onSelect = { filterTab = it },
                    modifier = Modifier.fillMaxWidth()
                )

                // Online Devices
                if (visibleOnline.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        NativeSectionLabel(title = "在线 · ${visibleOnline.size}")
                        NativeGlassPanel(
                            radius = NativeRadius.panel,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            visibleOnline.forEachIndexed { idx, dev ->
                                val saved = savedByAddress[dev.serial.lowercase()]
                                OnlineDeviceRow(
                                    device = dev,
                                    saved = saved,
                                    showDivider = idx < visibleOnline.lastIndex,
                                    onOpenShell = { onOpenShell(dev.serial) },
                                    onOpenScrcpy = { onOpenScrcpy(dev.serial) },
                                    onEnableWireless = {
                                        tcpipTargetSerial = dev.serial
                                        tcpipPortInput = "5555"
                                    },
                                    onDisconnect = { onDisconnect(dev.serial) },
                                    onEditAlias = {
                                        editingAliasAddress = dev.serial
                                        editingAliasValue = saved?.alias.orEmpty()
                                        editingAliasPinned = saved?.pinned == true
                                    },
                                    onTogglePin = { onTogglePin(dev.serial) },
                                    onCopySerial = { onCopy("序列号", dev.serial) }
                                )
                            }
                        }
                    }
                }

                // Offline & Saved Devices
                if (visibleOffline.isNotEmpty() || visibleSavedStandby.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        NativeSectionLabel(
                            title = if (filterTab == 2) "常用" else "离线与历史",
                            trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (offlineDevices.any { it.isWireless }) {
                                        Text(
                                            text = "清理离线",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = c.ink2,
                                            modifier = Modifier.clickable(enabled = !state.isBusy, onClick = onPruneOffline)
                                        )
                                    }
                                    if (hasOfflineOrPinned) {
                                        Text(
                                            text = if (state.isBatchConnecting) "重连中..." else "一键重连",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = c.tint,
                                            modifier = Modifier.clickable(enabled = !state.isBusy && !state.isBatchConnecting, onClick = onReconnectAll)
                                        )
                                    }
                                }
                            }
                        )
                        NativeGlassPanel(
                            radius = NativeRadius.panel,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            val totalSecondary = visibleOffline.size + visibleSavedStandby.size
                            var rowIndex = 0
                            visibleOffline.forEach { dev ->
                                val saved = savedByAddress[dev.serial.lowercase()]
                                val connecting = dev.serial.lowercase() in state.connectingTargets
                                SecondaryDeviceRow(
                                    title = saved?.alias?.ifBlank { dev.displayName } ?: dev.displayName,
                                    subtitle = buildString {
                                        append(if (dev.state == "unauthorized") "待授权" else "离线")
                                        append(" · ")
                                        append(dev.serial)
                                    },
                                    icon = guessDeviceIcon(dev.displayName),
                                    pinned = saved?.pinned == true,
                                    actionLabel = if (connecting) "重连中" else "重连",
                                    isLoading = connecting,
                                    enabled = !state.isBusy && !connecting,
                                    showDivider = rowIndex < totalSecondary - 1,
                                    onPrimaryAction = { onReconnect(dev.serial) },
                                    onEditAlias = if (dev.isWireless) ({
                                        editingAliasAddress = dev.serial
                                        editingAliasValue = saved?.alias.orEmpty()
                                        editingAliasPinned = saved?.pinned == true
                                    }) else null,
                                    onTogglePin = if (dev.isWireless) ({ onTogglePin(dev.serial) }) else null,
                                    onDisconnect = if (dev.isWireless) ({ onDisconnect(dev.serial) }) else null,
                                    onRemove = null,
                                    onCopy = { onCopy("地址", dev.serial) }
                                )
                                rowIndex++
                            }
                            visibleSavedStandby.forEach { saved ->
                                val connecting = saved.address.lowercase() in state.connectingTargets
                                SecondaryDeviceRow(
                                    title = saved.displayTitle,
                                    subtitle = buildString {
                                        append(saved.address)
                                        if (saved.lastAndroidVersion.isNotBlank()) append(" · Android ${saved.lastAndroidVersion}")
                                    },
                                    icon = guessDeviceIcon(saved.displayTitle),
                                    pinned = saved.pinned,
                                    actionLabel = if (connecting) "连接中" else "连接",
                                    isLoading = connecting,
                                    enabled = !state.isBusy && !connecting,
                                    showDivider = rowIndex < totalSecondary - 1,
                                    onPrimaryAction = { onConnect(saved.address) },
                                    onEditAlias = {
                                        editingAliasAddress = saved.address
                                        editingAliasValue = saved.alias
                                        editingAliasPinned = saved.pinned
                                    },
                                    onTogglePin = { onTogglePin(saved.address) },
                                    onDisconnect = null,
                                    onRemove = { onRemoveSaved(saved.address) },
                                    onCopy = { onCopy("地址", saved.address) }
                                )
                                rowIndex++
                            }
                        }
                    }
                }

                // Minimal Empty State
                if (visibleOnline.isEmpty() && visibleOffline.isEmpty() && visibleSavedStandby.isEmpty()) {
                    NativeGlassPanel(radius = NativeRadius.panel) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Outlined.Wifi, contentDescription = null, tint = c.ink3, modifier = Modifier.size(28.dp))
                            Text(
                                text = when (filterTab) {
                                    1 -> "暂无在线设备"
                                    2 -> "暂无置顶设备"
                                    3 -> "暂无离线设备"
                                    else -> "暂无已接入设备"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = c.ink
                            )
                            if (!layout.twoColumnHome) {
                                NativePrimaryCapsuleButton(
                                    text = "接入设备",
                                    icon = Icons.Outlined.Add,
                                    onClick = { showAccessSheet = true },
                                    height = 40.dp,
                                    modifier = Modifier.width(148.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (layout.twoColumnHome) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(layout.columnGap)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.56f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(layout.panelGap)
                    ) {
                        deviceListColumn()
                    }
                    Column(
                        modifier = Modifier
                            .weight(0.44f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(layout.panelGap)
                    ) {
                        accessPanelContent()
                        hostPanelContent()
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 84.dp),
                    verticalArrangement = Arrangement.spacedBy(layout.panelGap)
                ) {
                    deviceListColumn()
                }
            }
        }

        // Phone Floating CTA
        if (!layout.twoColumnHome) {
            NativePrimaryCapsuleButton(
                text = "接入设备",
                icon = Icons.Outlined.Add,
                onClick = { showAccessSheet = true },
                height = 46.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 24.dp, vertical = 14.dp)
                    .width(190.dp)
            )
        }
    }
}

@Composable
private fun OnlineDeviceRow(
    device: AdbDeviceInfo,
    saved: SavedWirelessDevice?,
    showDivider: Boolean,
    onOpenShell: () -> Unit,
    onOpenScrcpy: () -> Unit,
    onEnableWireless: () -> Unit,
    onDisconnect: () -> Unit,
    onEditAlias: () -> Unit,
    onTogglePin: () -> Unit,
    onCopySerial: () -> Unit
) {
    val c = NativeTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }
    val title = saved?.alias?.ifBlank { device.displayName } ?: device.displayName
    val meta = buildString {
        append(device.serial)
        if (device.androidVersion.isNotBlank()) append(" · Android ${device.androidVersion}")
        if (device.screenSize.isNotBlank()) append(" · ${device.screenSize}")
        if (device.batteryLevel != null) append(" · ${device.batteryLevel}%")
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left area strictly owns row tap -> ADB Shell (keeps trailing `···` isolated!)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenShell)
                    .padding(horizontal = 4.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (device.isWireless) guessDeviceIcon(title) else Icons.Outlined.Usb,
                        contentDescription = null,
                        tint = c.ink,
                        modifier = Modifier.size(20.dp)
                    )
                    NativeLiveDot(
                        color = c.success,
                        pulsing = false,
                        size = 7.dp,
                        modifier = Modifier.align(Alignment.BottomEnd)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = title,
                            style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
                            color = c.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (saved?.pinned == true) {
                            Icon(Icons.Outlined.PushPin, contentDescription = null, tint = c.tint, modifier = Modifier.size(13.dp))
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = meta,
                        style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                        color = c.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                device.tcpLatencyMs?.let { ms ->
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${ms} ms",
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = c.tint,
                        maxLines = 1
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = c.ink3, modifier = Modifier.size(16.dp))
            }

            Box {
                Icon(
                    imageVector = Icons.Outlined.MoreHoriz,
                    contentDescription = "更多",
                    tint = c.ink2,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { menuExpanded = true }
                        .padding(7.dp)
                )
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = c.surface
                ) {
                    DropdownMenuItem(text = { Text("ADB Shell", color = c.ink) }, onClick = { menuExpanded = false; onOpenShell() })
                    DropdownMenuItem(text = { Text("Scrcpy 远控", color = c.ink) }, onClick = { menuExpanded = false; onOpenScrcpy() })
                    if (!device.isWireless || device.portNumber != 5555) {
                        DropdownMenuItem(text = { Text("开启 5555 网络 ADB", color = c.tint) }, onClick = { menuExpanded = false; onEnableWireless() })
                    }
                    if (device.isWireless) {
                        DropdownMenuItem(text = { Text("编辑备注与置顶", color = c.ink) }, onClick = { menuExpanded = false; onEditAlias() })
                        DropdownMenuItem(text = { Text(if (saved?.pinned == true) "取消置顶" else "置顶常用", color = c.ink) }, onClick = { menuExpanded = false; onTogglePin() })
                    }
                    DropdownMenuItem(text = { Text("复制序列号", color = c.ink) }, onClick = { menuExpanded = false; onCopySerial() })
                    if (device.isWireless) {
                        DropdownMenuItem(text = { Text("断开连接", color = c.error) }, onClick = { menuExpanded = false; onDisconnect() })
                    }
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(modifier = Modifier.padding(start = 48.dp), thickness = 0.5.dp, color = c.hairline)
        }
    }
}

@Composable
private fun SecondaryDeviceRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    pinned: Boolean,
    actionLabel: String,
    isLoading: Boolean,
    enabled: Boolean,
    showDivider: Boolean,
    onPrimaryAction: () -> Unit,
    onEditAlias: (() -> Unit)?,
    onTogglePin: (() -> Unit)?,
    onDisconnect: (() -> Unit)?,
    onRemove: (() -> Unit)?,
    onCopy: () -> Unit
) {
    val c = NativeTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = c.ink2, modifier = Modifier.size(19.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.5.sp), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (pinned) Icon(Icons.Outlined.PushPin, contentDescription = null, tint = c.tint, modifier = Modifier.size(12.dp))
                }
                Spacer(modifier = Modifier.height(1.dp))
                Text(subtitle, style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"), color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(modifier = Modifier.width(8.dp))
            NativeRowActionPill(
                label = actionLabel,
                onClick = onPrimaryAction,
                loading = isLoading,
                enabled = enabled
            )
            Spacer(modifier = Modifier.width(2.dp))
            Box {
                Icon(
                    imageVector = Icons.Outlined.MoreHoriz,
                    contentDescription = "更多",
                    tint = c.ink3,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable { menuExpanded = true }
                        .padding(6.dp)
                )
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }, containerColor = c.surface) {
                    if (onEditAlias != null) DropdownMenuItem(text = { Text("备注", color = c.ink) }, onClick = { menuExpanded = false; onEditAlias() })
                    if (onTogglePin != null) DropdownMenuItem(text = { Text(if (pinned) "取消置顶" else "置顶", color = c.ink) }, onClick = { menuExpanded = false; onTogglePin() })
                    DropdownMenuItem(text = { Text("复制地址", color = c.ink) }, onClick = { menuExpanded = false; onCopy() })
                    if (onDisconnect != null) DropdownMenuItem(text = { Text("断开", color = c.error) }, onClick = { menuExpanded = false; onDisconnect() })
                    if (onRemove != null) DropdownMenuItem(text = { Text("移除记录", color = c.error) }, onClick = { menuExpanded = false; onRemove() })
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(modifier = Modifier.padding(start = 44.dp), thickness = 0.5.dp, color = c.hairline)
        }
    }
}

@Composable
private fun AccessHubPanel(
    state: HomeUiState,
    accessTab: Int,
    onSelectAccessTab: (Int) -> Unit,
    connectAddress: String,
    onConnectAddressChange: (String) -> Unit,
    scanPrefix: String,
    onScanPrefixChange: (String) -> Unit,
    scanPort: String,
    onScanPortChange: (String) -> Unit,
    pairAddress: String,
    onPairAddressChange: (String) -> Unit,
    pairCode: String,
    onPairCodeChange: (String) -> Unit,
    pairAutoConnect: Boolean,
    onPairAutoConnectChange: (Boolean) -> Unit,
    clipboardDetected: ClipboardDetection?,
    onConnect: (String) -> Unit,
    onStartLanScan: (String, String) -> Unit,
    onStopLanScan: () -> Unit,
    onConnectLanBatch: () -> Unit,
    onPair: (String, String, Boolean) -> Unit,
    onScanMdns: () -> Unit,
    onDismissWirelessResult: () -> Unit,
    onDismissPairResult: () -> Unit,
    onClearDiagnosis: () -> Unit,
    onOpenShell: (String) -> Unit,
    onCopy: (String, String) -> Unit
) {
    val c = NativeTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NativeSectionLabel(title = "接入")
        NativeGlassPanel(radius = NativeRadius.panel) {
            NativeSegmentedControl(
                options = listOf("直连", "扫网", "配对", "mDNS"),
                selectedIndex = accessTab,
                onSelect = onSelectAccessTab
            )
            Spacer(modifier = Modifier.height(12.dp))

            // Smart clipboard quick-fill strip
            if (clipboardDetected != null && (accessTab == 0 || accessTab == 2)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.surfaceSubtle,
                    border = BorderStroke(0.5.dp, c.hairline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (clipboardDetected.isPair) {
                                onPairAddressChange(clipboardDetected.address)
                                onPairCodeChange(clipboardDetected.pairCode)
                                onSelectAccessTab(2)
                            } else {
                                onConnectAddressChange(clipboardDetected.address)
                                onSelectAccessTab(0)
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = clipboardDetected.label,
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                            color = c.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text("填入", style = MaterialTheme.typography.labelLarge, color = c.tint)
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            when (accessTab) {
                0 -> {
                    val normalizedKey = AdbParsers.normalizeWirelessAddress(connectAddress).lowercase()
                    val rawKey = connectAddress.trim().lowercase()
                    val isDirectConnecting = rawKey.isNotEmpty() &&
                        (rawKey in state.connectingTargets || (normalizedKey.isNotEmpty() && normalizedKey in state.connectingTargets))

                    NativeWellTextField(
                        value = connectAddress,
                        onValueChange = onConnectAddressChange,
                        placeholder = "192.168.8.233:5555",
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (connectAddress.isNotBlank() && !state.isBusy) onConnect(connectAddress) }),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("5555", "5556", "37000").forEach { port ->
                            Surface(
                                shape = CircleShape,
                                color = c.surfaceSubtle,
                                border = BorderStroke(0.5.dp, c.hairline),
                                modifier = Modifier.clickable {
                                    val base = connectAddress.trim().substringBeforeLast(':').ifBlank {
                                        AdbParsers.extractSubnetPrefix(state.lanIp).let { if (it.isNotBlank()) "$it." else "" }
                                    }
                                    onConnectAddressChange(if (base.endsWith('.')) base else "$base:$port")
                                }
                            ) {
                                Text(
                                    text = ":$port",
                                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                    color = c.ink2,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    NativePrimaryCapsuleButton(
                        text = if (isDirectConnecting) "连接中..." else "连接无线设备",
                        loading = isDirectConnecting,
                        enabled = connectAddress.isNotBlank() && !state.isBusy,
                        onClick = { onConnect(connectAddress) }
                    )
                }

                1 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NativeWellTextField(
                            value = scanPrefix,
                            onValueChange = onScanPrefixChange,
                            placeholder = "192.168.8",
                            leadingLabel = "网段",
                            modifier = Modifier.weight(1.45f)
                        )
                        NativeWellTextField(
                            value = scanPort,
                            onValueChange = { onScanPortChange(it.filter(Char::isDigit).take(5)) },
                            placeholder = "5555",
                            leadingLabel = ":",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.85f)
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.lanScan.scanning) {
                            NativeSecondaryCapsuleButton(
                                text = "停止 (${state.lanScan.scanned}/${state.lanScan.total})",
                                onClick = onStopLanScan,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            NativePrimaryCapsuleButton(
                                text = "扫描 /24 网段",
                                icon = Icons.Outlined.Radar,
                                onClick = { onStartLanScan(scanPrefix, scanPort) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        val unconnected = state.lanScan.candidates.count { !it.alreadyConnected }
                        if (unconnected > 0) {
                            NativeSecondaryCapsuleButton(
                                text = if (state.isBatchConnecting) "连接中..." else "批量连接 ($unconnected)",
                                loading = state.isBatchConnecting,
                                enabled = !state.isBusy && !state.isBatchConnecting,
                                onClick = onConnectLanBatch,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (state.lanScan.scanning || state.lanScan.scanned > 0) {
                        Spacer(modifier = Modifier.height(10.dp))
                        val frac = if (state.lanScan.total > 0) state.lanScan.scanned.toFloat() / state.lanScan.total else 0f
                        NativeProgressRibbon(progress = frac)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${state.lanScan.scanned}/${state.lanScan.total}",
                                style = MaterialTheme.typography.labelMedium,
                                color = c.ink2
                            )
                            Text(
                                text = "发现 ${state.lanScan.candidates.size} 台",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.lanScan.candidates.isNotEmpty()) c.tint else c.ink2
                            )
                        }
                    }
                    if (state.lanScan.candidates.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        state.lanScan.candidates.forEachIndexed { idx, cand ->
                            val connecting = cand.address.lowercase() in state.connectingTargets
                            NativeListRow(
                                title = cand.address,
                                subtitle = "${cand.latencyMs} ms",
                                showDivider = idx < state.lanScan.candidates.lastIndex,
                                trailingContent = {
                                    NativeRowActionPill(
                                        label = when {
                                            cand.alreadyConnected -> "进入"
                                            connecting -> "连接中"
                                            else -> "连接"
                                        },
                                        primary = cand.alreadyConnected,
                                        loading = connecting,
                                        enabled = cand.alreadyConnected || (!state.isBusy && !connecting),
                                        onClick = { if (cand.alreadyConnected) onOpenShell(cand.address) else onConnect(cand.address) }
                                    )
                                }
                            )
                        }
                    }
                }

                2 -> {
                    NativeWellTextField(
                        value = pairAddress,
                        onValueChange = onPairAddressChange,
                        placeholder = "192.168.8.105:37123",
                        leadingLabel = "地址",
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    NativeWellTextField(
                        value = pairCode,
                        onValueChange = { onPairCodeChange(it.filter(Char::isDigit).take(8)) },
                        placeholder = "6 位配对码",
                        leadingLabel = "配对码",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("配对后自动连接", style = MaterialTheme.typography.bodyMedium, color = c.ink)
                        Switch(
                            checked = pairAutoConnect,
                            onCheckedChange = onPairAutoConnectChange,
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    NativePrimaryCapsuleButton(
                        text = if (state.isPairing) "配对中..." else "无线配对",
                        loading = state.isPairing,
                        enabled = pairAddress.isNotBlank() && pairCode.isNotBlank() && !state.isBusy,
                        onClick = { onPair(pairAddress, pairCode, pairAutoConnect) }
                    )
                }

                3 -> {
                    NativePrimaryCapsuleButton(
                        text = if (state.isScanningMdns) "发现中..." else "发现 mDNS 服务",
                        loading = state.isScanningMdns,
                        enabled = !state.isScanningMdns && !state.isBusy,
                        icon = Icons.Outlined.Wifi,
                        onClick = onScanMdns
                    )
                    if (state.mdnsServices.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        state.mdnsServices.forEachIndexed { idx, svc ->
                            val connecting = svc.address.lowercase() in state.connectingTargets
                            NativeListRow(
                                title = svc.address,
                                subtitle = if (svc.isPairingService) "配对端口" else "连接端口",
                                showDivider = idx < state.mdnsServices.lastIndex,
                                trailingContent = {
                                    NativeRowActionPill(
                                        label = if (svc.isPairingService) "填入" else if (connecting) "连接中" else "连接",
                                        loading = !svc.isPairingService && connecting,
                                        enabled = svc.isPairingService || (!state.isBusy && !connecting),
                                        onClick = {
                                            if (svc.isPairingService) {
                                                onPairAddressChange(svc.address)
                                                onSelectAccessTab(2)
                                            } else {
                                                onConnect(svc.address)
                                            }
                                        }
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // Inline compact diagnostic / result banners
            if (state.lastConnectDiagnosis.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                ResultStrip(text = state.lastConnectDiagnosis, isError = true, onDismiss = onClearDiagnosis)
            }
            state.lastPairResult?.let { pr ->
                Spacer(modifier = Modifier.height(8.dp))
                ResultStrip(text = pr.output, isError = !pr.success, onDismiss = onDismissPairResult)
            }
            state.lastWirelessResult?.let { wr ->
                Spacer(modifier = Modifier.height(8.dp))
                ResultStrip(
                    text = if (wr.success) "${wr.wirelessAddress} · ${wr.detail}" else wr.detail,
                    isError = !wr.success,
                    onCopy = if (wr.success && wr.wirelessAddress.isNotBlank()) ({ onCopy("连接命令", "adb connect ${wr.wirelessAddress}") }) else null,
                    onDismiss = onDismissWirelessResult
                )
            }
        }
    }
}

@Composable
private fun ResultStrip(
    text: String,
    isError: Boolean,
    onCopy: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val c = NativeTheme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isError) c.error.copy(alpha = 0.08f) else c.success.copy(alpha = 0.09f),
        border = BorderStroke(0.5.dp, if (isError) c.error.copy(alpha = 0.35f) else c.success.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) c.error else c.ink,
                modifier = Modifier.weight(1f)
            )
            if (onCopy != null) {
                Text("复制", style = MaterialTheme.typography.labelLarge, color = c.tint, modifier = Modifier.clickable(onClick = onCopy))
            }
            Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = c.ink3, modifier = Modifier.size(15.dp).clickable(onClick = onDismiss))
        }
    }
}

@Composable
private fun HostDiagnosticsPanel(
    state: HomeUiState,
    onToggleLocalWireless: (Boolean, Int) -> Unit,
    onRestartServer: () -> Unit,
    onCopy: (String, String) -> Unit,
    onCheckUpdate: () -> Unit,
    onOpenUpdateDialog: () -> Unit
) {
    val c = NativeTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NativeSectionLabel(title = "本机")
        NativeGlassPanel(
            radius = NativeRadius.panel,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
        ) {
            val localAdb = state.localWirelessAdb
            NativeListRow(
                title = "本机 5555 ADB",
                subtitle = when {
                    state.isTogglingLocalWireless -> "正在通过 Root 切换 adbd..."
                    localAdb.listening && localAdb.address.isNotBlank() -> "监听中 · ${localAdb.address}（点按复制）"
                    localAdb.enabled && localAdb.address.isNotBlank() -> "已开启 · ${localAdb.address}"
                    localAdb.supported -> "已关闭 · 点击开关一键启动"
                    else -> "点击授权 Root 并开启本机 5555"
                },
                leadingIcon = Icons.Outlined.SettingsEthernet,
                isCurrent = localAdb.listening,
                onClick = if (localAdb.enabled && localAdb.address.isNotBlank()) ({
                    onCopy("本机 ADB", "adb connect ${localAdb.address}")
                }) else if (!localAdb.supported && !state.isTogglingLocalWireless) ({
                    onToggleLocalWireless(true, 5555)
                }) else null,
                trailingContent = {
                    if (localAdb.supported) {
                        Switch(
                            checked = localAdb.enabled,
                            onCheckedChange = { onToggleLocalWireless(it, localAdb.port) },
                            enabled = !state.isTogglingLocalWireless,
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                        )
                    } else {
                        NativeRowActionPill(
                            label = if (state.isTogglingLocalWireless) "开启中" else "Root 开启",
                            primary = true,
                            loading = state.isTogglingLocalWireless,
                            enabled = !state.isTogglingLocalWireless,
                            onClick = { onToggleLocalWireless(true, 5555) }
                        )
                    }
                }
            )
            NativeListRow(
                title = "5038 引擎",
                subtitle = state.adbVersion,
                leadingIcon = Icons.Outlined.RestartAlt,
                trailingValue = "重启",
                showChevron = true,
                onClick = onRestartServer
            )
            NativeListRow(
                title = "通道",
                subtitle = "${state.perf.socketFastCalls} 次直连 · 均值 ${state.perf.avgLatencyDisplay}",
                leadingIcon = Icons.Outlined.MonitorHeart,
                trailingValue = if (state.lanIp.isNotBlank()) "正常" else "无 Wi-Fi",
                isCurrent = state.lanIp.isNotBlank(),
                showDivider = true
            )
            val hasUpdate = state.availableUpdateVersion.isNotBlank()
            NativeListRow(
                title = "版本与更新",
                subtitle = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                leadingIcon = Icons.Outlined.SystemUpdate,
                trailingValue = when {
                    state.isCheckingUpdate -> "检查中..."
                    hasUpdate -> "新版本 v${state.availableUpdateVersion}"
                    else -> "检查更新"
                },
                isCurrent = hasUpdate,
                showChevron = !state.isCheckingUpdate,
                showDivider = false,
                onClick = {
                    if (!state.isCheckingUpdate) {
                        if (hasUpdate) onOpenUpdateDialog() else onCheckUpdate()
                    }
                }
            )
        }
    }
}

private fun guessDeviceIcon(name: String): ImageVector {
    val lower = name.lowercase()
    return when {
        lower.contains("pad") || lower.contains("tab") -> Icons.Outlined.TabletAndroid
        lower.contains("tv") || lower.contains("box") -> Icons.Outlined.Tv
        lower.contains("rk") || lower.contains("board") || lower.contains("mid") -> Icons.Outlined.DeveloperBoard
        else -> Icons.Outlined.PhoneAndroid
    }
}
