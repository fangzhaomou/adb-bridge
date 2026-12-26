package dev.adbbridge.app.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.GppGood
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.adbbridge.app.BuildConfig
import dev.adbbridge.app.data.model.QrProxyConfig
import dev.adbbridge.app.data.model.QrProxyMapping
import dev.adbbridge.app.data.tunnel.QrProxyCrypto
import dev.adbbridge.app.ui.components.NativeActivityCurveChart
import dev.adbbridge.app.ui.components.NativeGlassPanel
import dev.adbbridge.app.ui.components.NativeListRow
import dev.adbbridge.app.ui.components.NativeLiveDot
import dev.adbbridge.app.ui.components.NativePrimaryCapsuleButton
import dev.adbbridge.app.ui.components.NativeRowActionPill
import dev.adbbridge.app.ui.components.NativeSecondaryCapsuleButton
import dev.adbbridge.app.ui.components.NativeSectionLabel
import dev.adbbridge.app.ui.components.NativeSegmentedControl
import dev.adbbridge.app.ui.components.NativeStampsRow
import dev.adbbridge.app.ui.components.NativeToolbarCapsule
import dev.adbbridge.app.ui.components.NativeToolbarCircle
import dev.adbbridge.app.ui.state.GatewayUiState
import dev.adbbridge.app.ui.theme.BridgeLayout
import dev.adbbridge.app.ui.theme.NativeRadius
import dev.adbbridge.app.ui.theme.NativeTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class TunnelMappingDraft(
    val title: String,
    val clientHost: String,
    val clientPort: String,
    val mappingType: String = "PORT", // "PORT" | "DOMAIN"
    val protocol: String = "TCP", // "TCP" | "HTTP"
    val accessMode: String = "P2P_ONLY", // "P2P_ONLY" | "PUBLIC_AND_P2P" | "PUBLIC"
    val subdomain: String = "",
    val isAdbTarget: Boolean = true,
    val isLocalSelf5555: Boolean = false
)

@Composable
fun GatewayScreen(
    state: GatewayUiState,
    onBack: () -> Unit,
    onToggleGateway: (Boolean) -> Unit,
    onSelfCheck: () -> Unit,
    onUpdatePort: (String) -> Unit,
    onToggleReadOnly: (Boolean) -> Unit,
    onTogglePreferRoot: (Boolean) -> Unit,
    onRotateToken: () -> Unit,
    onCopyEnv: () -> Unit,
    onCopy: (String, String) -> Unit,
    onClearAudit: () -> Unit,
    onSaveQrConfig: (
        apiBaseUrl: String,
        tunnelServerAddr: String,
        wsUrl: String,
        licenseKey: String,
        licenseSecret: String,
        transport: String,
        certFingerprint: String
    ) -> Unit,
    onRefreshTunnel: () -> Unit,
    onToggleTunnel: (Boolean) -> Unit,
    onCreateMapping: (
        mappingType: String,
        protocol: String,
        clientHost: String,
        clientPort: Int,
        accessMode: String,
        subdomain: String,
        description: String
    ) -> Unit,
    onToggleMappingEnabled: (String, Boolean) -> Unit,
    onDeleteMapping: (String) -> Unit,
    onShareMappingP2p: (QrProxyMapping, Boolean) -> Unit,
    onDismissIssuedP2p: () -> Unit,
    onToggleLocalWireless: (Boolean, Int) -> Unit,
    onToggleKeepAliveWakeLock: (Boolean) -> Unit,
    onToggleKeepAliveAutoRecover: (Boolean) -> Unit,
    onToggleKeepAliveAutoBoot: (Boolean) -> Unit,
    onToggleKeepAliveBoot5555: (Boolean) -> Unit,
    onToggleFloatingWindow: (Boolean) -> Unit,
    onToggleFloatingOnlyWhenActive: (Boolean) -> Unit,
    onRequestBatteryOpt: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    onApplyRootKeepAlive: () -> Unit
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val config = state.config
    val status = state.status
    val qrConfig = state.qrConfig
    val qrRuntime = state.qrRuntime
    val qrServer = state.qrServerStatus

    var gatewayTab by rememberSaveable(state.initialTab) { mutableIntStateOf(state.initialTab) } // 0 = HTTP 网关, 1 = 内网穿透
    var auditFilter by rememberSaveable { mutableIntStateOf(0) }
    var showTokenDialog by remember { mutableStateOf(false) }
    var revealToken by remember { mutableStateOf(false) }
    var showPortDialog by remember { mutableStateOf(false) }
    var portInput by remember(config.port) { mutableStateOf(config.port.toString()) }

    // qr-proxy dialogs
    var showQrConfigDialog by remember { mutableStateOf(false) }
    var mappingDraft by remember { mutableStateOf<TunnelMappingDraft?>(null) }
    var pendingDeleteMapping by remember { mutableStateOf<QrProxyMapping?>(null) }
    var expandTunnelLogs by rememberSaveable { mutableStateOf(false) }

    val hostIp = status.lanIp.ifBlank { state.lanIp.ifBlank { "127.0.0.1" } }
    val activePort = if (status.running) status.port else config.port
    val baseUrl = "http://$hostIp:$activePort"
    val resolvedEndpoint = remember(qrConfig, qrServer) {
        QrProxyCrypto.resolveEffectiveTunnelEndpoint(qrConfig, qrServer)
    }

    val maskedToken = remember(config.token) {
        if (config.token.length <= 10) config.token
        else "${config.token.take(4)}••••${config.token.takeLast(4)}"
    }

    // ---- HTTP Gateway Dialogs ----
    if (showTokenDialog) {
        AlertDialog(
            onDismissRequest = { showTokenDialog = false },
            containerColor = c.surface,
            title = { Text("Bearer Token", color = c.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.well,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (revealToken) config.token else maskedToken,
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp),
                            color = c.ink,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { revealToken = !revealToken }) { Text(if (revealToken) "隐藏" else "明文", color = c.ink2) }
                        TextButton(onClick = { onCopy("Token", config.token) }) { Text("复制", color = c.tint, fontWeight = FontWeight.SemiBold) }
                        TextButton(
                            onClick = {
                                onCopy("curl", "curl -H \"Authorization: Bearer ${config.token}\" $baseUrl/api/v1/devices")
                            }
                        ) { Text("curl", color = c.ink) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onRotateToken(); showTokenDialog = false }) {
                    Text("轮换", color = c.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { showTokenDialog = false }) { Text("关闭", color = c.ink2) } }
        )
    }

    if (showPortDialog) {
        AlertDialog(
            onDismissRequest = { showPortDialog = false },
            containerColor = c.surface,
            title = { Text("监听端口", color = c.ink) },
            text = {
                OutlinedTextField(
                    value = portInput,
                    onValueChange = { portInput = it.filter(Char::isDigit).take(5) },
                    singleLine = true,
                    enabled = !status.running,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(if (status.running) "停止网关后可修改" else "1024–65535") }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !status.running && portInput.isNotBlank(),
                    onClick = { onUpdatePort(portInput); showPortDialog = false }
                ) { Text("保存", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { showPortDialog = false }) { Text("取消", color = c.ink2) } }
        )
    }

    // ---- qr-proxy Dialogs ----
    if (showQrConfigDialog) {
        QrProxyConfigDialog(
            initial = qrConfig,
            onDismiss = { showQrConfigDialog = false },
            onSave = { api, serverAddr, ws, key, secret, transport, fp ->
                showQrConfigDialog = false
                onSaveQrConfig(api, serverAddr, ws, key, secret, transport, fp)
            }
        )
    }

    mappingDraft?.let { draft ->
        CreateTunnelMappingDialog(
            initial = draft,
            localWirelessAdb = state.localWirelessAdb,
            onEnableLocal5555 = { onToggleLocalWireless(true, 5555) },
            onDismiss = { mappingDraft = null },
            onSubmit = { type, proto, host, port, mode, sub, desc ->
                mappingDraft = null
                onCreateMapping(type, proto, host, port, mode, sub, desc)
            }
        )
    }

    pendingDeleteMapping?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteMapping = null },
            containerColor = c.surface,
            title = { Text("删除穿透通道", color = c.ink) },
            text = {
                Text(
                    "确认删除「${target.displayTitle}」(${target.localEndpoint})？删除后服务端将立即释放对应入口端口或域名。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.ink2
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = target.mappingId
                        pendingDeleteMapping = null
                        onDeleteMapping(id)
                    }
                ) { Text("删除", color = c.error, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteMapping = null }) { Text("取消", color = c.ink2) } }
        )
    }

    state.lastIssuedP2p?.let { issued ->
        val matchedMapping = qrServer?.mappings?.firstOrNull { it.mappingId == issued.mappingId }
        val expiryText = remember(issued.expiresAtMs) {
            SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(issued.expiresAtMs))
        }
        AlertDialog(
            onDismissRequest = onDismissIssuedP2p,
            containerColor = c.surface,
            title = { Text("P2P 加密分享串已生成", color = c.ink) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "已自动复制到剪贴板，有效期至 $expiryText。不含账户主秘钥，随时可吊销重签。",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.ink2
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.well,
                        border = BorderStroke(0.5.dp, c.hairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = issued.shareUri,
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                            color = c.ink,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(11.dp)
                        )
                    }
                    Text(
                        text = "访客端接入：在 qr-proxy 桌面端粘贴导入，本地映射启动后执行 adb connect 127.0.0.1:${matchedMapping?.clientPort ?: 5555} 即可直连。",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.ink3
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { onCopy("P2P 分享串", issued.shareUri) }) {
                    Text("再次复制", color = c.tint, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                Row {
                    if (matchedMapping != null) {
                        TextButton(onClick = { onShareMappingP2p(matchedMapping, true) }) {
                            Text("吊销重签", color = c.error)
                        }
                    }
                    TextButton(onClick = onDismissIssuedP2p) { Text("完成", color = c.ink2) }
                }
            }
        )
    }

    // ---- Main Layout ----
    val btnSize = if (layout.twoColumnGateway) 40.dp else 36.dp
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = layout.pageHorizontalPadding)
    ) {
        // Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = if (layout.twoColumnGateway) 12.dp else 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                NativeToolbarCircle(icon = Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", onClick = onBack, size = btnSize)
                NativeToolbarCapsule(
                    label = when {
                        gatewayTab == 0 && layout.twoColumnGateway -> "网关 · $hostIp:$activePort"
                        gatewayTab == 0 -> "网关 · :$activePort"
                        layout.twoColumnGateway -> "网关 · qr-proxy"
                        else -> "内网穿透"
                    },
                    height = btnSize
                )
            }

            if (layout.twoColumnGateway) {
                NativeSegmentedControl(
                    options = listOf("HTTP 网关", "内网穿透"),
                    selectedIndex = gatewayTab,
                    onSelect = { gatewayTab = it },
                    modifier = Modifier.width(220.dp)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                if (gatewayTab == 0) {
                    NativeToolbarCircle(
                        icon = Icons.Outlined.MonitorHeart,
                        contentDescription = "自检",
                        onClick = onSelfCheck,
                        enabled = status.running,
                        tint = if (status.running) c.ink else c.ink3,
                        size = btnSize
                    )
                    NativeToolbarCapsule(
                        label = if (status.running) "运行中" else "已停止",
                        leadingAmberDot = true,
                        pulsingDot = status.running,
                        iconTint = if (status.running) c.tint else c.ink3,
                        highlighted = status.running,
                        onClick = { onToggleGateway(!status.running) },
                        height = btnSize
                    )
                } else {
                    NativeToolbarCircle(
                        icon = Icons.Outlined.Refresh,
                        contentDescription = "刷新通道",
                        onClick = onRefreshTunnel,
                        enabled = qrConfig.isConfigured && !state.isRefreshingTunnel,
                        tint = if (qrConfig.isConfigured) c.ink else c.ink3,
                        size = btnSize
                    )
                    NativeToolbarCapsule(
                        label = when {
                            qrRuntime.connected -> "穿透在线"
                            qrRuntime.running -> "建连中"
                            else -> "未启动"
                        },
                        leadingAmberDot = true,
                        pulsingDot = qrRuntime.running,
                        iconTint = when {
                            qrRuntime.connected -> c.success
                            qrRuntime.running -> c.tint
                            else -> c.ink3
                        },
                        highlighted = qrRuntime.running,
                        onClick = {
                            if (!qrConfig.isConfigured && !qrRuntime.running) {
                                showQrConfigDialog = true
                            } else {
                                onToggleTunnel(!qrRuntime.running)
                            }
                        },
                        height = btnSize
                    )
                }
            }
        }

        // Phone Segmented Switcher
        if (!layout.twoColumnGateway) {
            NativeSegmentedControl(
                options = listOf("HTTP 网关", "内网穿透"),
                selectedIndex = gatewayTab,
                onSelect = { gatewayTab = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
            )
        }

        val keepAlivePanel: @Composable () -> Unit = {
            KeepAliveControlPanel(
                state = state,
                onToggleWakeLock = onToggleKeepAliveWakeLock,
                onToggleAutoRecover = onToggleKeepAliveAutoRecover,
                onToggleAutoBoot = onToggleKeepAliveAutoBoot,
                onToggleBoot5555 = onToggleKeepAliveBoot5555,
                onToggleFloatingWindow = onToggleFloatingWindow,
                onToggleFloatingOnlyWhenActive = onToggleFloatingOnlyWhenActive,
                onRequestBatteryOpt = onRequestBatteryOpt,
                onOpenAutoStartSettings = onOpenAutoStartSettings,
                onApplyRootKeepAlive = onApplyRootKeepAlive
            )
        }

        if (gatewayTab == 0) {
            HttpGatewayTabContent(
                state = state,
                activePort = activePort,
                maskedToken = maskedToken,
                auditFilter = auditFilter,
                onAuditFilterChange = { auditFilter = it },
                onToggleGateway = onToggleGateway,
                onCopyEnv = onCopyEnv,
                onOpenTokenDialog = { showTokenDialog = true },
                onOpenPortDialog = {
                    portInput = config.port.toString()
                    showPortDialog = true
                },
                onToggleReadOnly = onToggleReadOnly,
                onTogglePreferRoot = onTogglePreferRoot,
                onClearAudit = onClearAudit,
                keepAlivePanel = keepAlivePanel,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        } else {
            QrProxyTunnelTabContent(
                state = state,
                resolvedServerAddr = resolvedEndpoint.serverAddr,
                fallbackPublicHost = resolvedEndpoint.publicDisplayHost,
                expandLogs = expandTunnelLogs,
                onToggleExpandLogs = { expandTunnelLogs = !expandTunnelLogs },
                onOpenConfigDialog = { showQrConfigDialog = true },
                onToggleTunnel = onToggleTunnel,
                onRefreshTunnel = onRefreshTunnel,
                onOpenCreateDraft = { draft ->
                    if (!qrConfig.isConfigured) {
                        showQrConfigDialog = true
                    } else {
                        mappingDraft = draft
                    }
                },
                onToggleMappingEnabled = onToggleMappingEnabled,
                onRequestDeleteMapping = { pendingDeleteMapping = it },
                onShareMappingP2p = { onShareMappingP2p(it, false) },
                onToggleLocalWireless = onToggleLocalWireless,
                onCopy = onCopy,
                keepAlivePanel = keepAlivePanel,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }
    }
}

@Composable
private fun HttpGatewayTabContent(
    state: GatewayUiState,
    activePort: Int,
    maskedToken: String,
    auditFilter: Int,
    onAuditFilterChange: (Int) -> Unit,
    onToggleGateway: (Boolean) -> Unit,
    onCopyEnv: () -> Unit,
    onOpenTokenDialog: () -> Unit,
    onOpenPortDialog: () -> Unit,
    onToggleReadOnly: (Boolean) -> Unit,
    onTogglePreferRoot: (Boolean) -> Unit,
    onClearAudit: () -> Unit,
    keepAlivePanel: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val config = state.config
    val status = state.status
    val auditLogs = state.auditLogs

    val blockedCount = remember(auditLogs) { auditLogs.count { it.statusCode >= 400 } }
    val filteredAudits = remember(auditLogs, auditFilter) {
        when (auditFilter) {
            1 -> auditLogs.filter { it.statusCode in 200..299 }
            2 -> auditLogs.filter { it.statusCode >= 400 }
            else -> auditLogs
        }
    }
    val curvePoints = remember(auditLogs) {
        if (auditLogs.isEmpty()) emptyList()
        else {
            val now = System.currentTimeMillis()
            val windowMs = 60L * 60_000L
            val buckets = IntArray(6)
            auditLogs.forEach { e ->
                val age = (now - e.timestampMillis).coerceAtLeast(0L)
                val idx = (5 - (age * 6 / windowMs).toInt()).coerceIn(0, 5)
                buckets[idx]++
            }
            val maxVal = buckets.maxOrNull()?.coerceAtLeast(1) ?: 1
            buckets.map { count -> (0.14f + 0.78f * (count.toFloat() / maxVal.toFloat())).coerceIn(0.12f, 0.94f) }
        }
    }

    val leftCol: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${auditLogs.size}", style = MaterialTheme.typography.displayLarge, color = c.ink, maxLines = 1)
                Text("次调用", style = TextStyle(fontWeight = FontWeight.Medium, fontSize = 18.sp), color = c.ink2, modifier = Modifier.padding(bottom = 10.dp))
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (status.lastError.isNotBlank()) status.lastError
                else "${if (status.running) "运行中" else "待机"} · :$activePort · ${state.perf.lastLatencyDisplay}",
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontFeatureSettings = "tnum"),
                color = if (status.lastError.isNotBlank()) c.error else c.ink2
            )
            Spacer(modifier = Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (status.running) {
                    NativePrimaryCapsuleButton(text = "复制环境变量", onClick = onCopyEnv, modifier = Modifier.weight(1.25f))
                    NativeSecondaryCapsuleButton(text = "停止网关", onClick = { onToggleGateway(false) }, modifier = Modifier.weight(0.85f))
                } else {
                    NativePrimaryCapsuleButton(text = "启动网关", amber = true, onClick = { onToggleGateway(true) }, modifier = Modifier.weight(1.1f))
                    NativeSecondaryCapsuleButton(text = "复制环境变量", onClick = onCopyEnv, modifier = Modifier.weight(1f))
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NativeSectionLabel(title = "安全护栏")
            NativeGlassPanel(radius = NativeRadius.panel, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                NativeListRow(
                    title = "Bearer Token",
                    leadingIcon = Icons.Outlined.Shield,
                    trailingValue = maskedToken,
                    showChevron = true,
                    onClick = onOpenTokenDialog
                )
                NativeListRow(
                    title = "监听端口",
                    leadingIcon = Icons.Outlined.SettingsEthernet,
                    trailingValue = "$activePort",
                    showChevron = !status.running,
                    onClick = onOpenPortDialog
                )
                NativeListRow(
                    title = "只读模式",
                    leadingIcon = Icons.Outlined.Lock,
                    trailingContent = {
                        Switch(
                            checked = config.readOnly,
                            onCheckedChange = onToggleReadOnly,
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                        )
                    }
                )
                NativeListRow(
                    title = "私网校验与拦截",
                    leadingIcon = Icons.Outlined.GppGood,
                    trailingValue = "RFC1918"
                )
                NativeListRow(
                    title = "Root USB",
                    subtitle = state.adbVersion,
                    leadingIcon = Icons.Outlined.Usb,
                    showDivider = false,
                    trailingContent = {
                        Switch(
                            checked = config.preferRootForAdb,
                            onCheckedChange = onTogglePreferRoot,
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                        )
                    }
                )
            }
        }

        keepAlivePanel()
    }

    val rightCol: @Composable () -> Unit = {
        NativeGlassPanel(radius = NativeRadius.heroPanel) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("请求活跃", style = MaterialTheme.typography.titleMedium, color = c.ink)
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = c.ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)) { append("${auditLogs.size}") }
                        withStyle(SpanStyle(color = c.ink2, fontSize = 12.5.sp)) { append(" 次") }
                    }
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            NativeActivityCurveChart(points = curvePoints, hasData = auditLogs.isNotEmpty())
            Spacer(modifier = Modifier.height(8.dp))
            NativeStampsRow(
                items = listOf(
                    "端口" to "$activePort",
                    "模式" to if (config.readOnly) "只读" else "全控",
                    "拦截" to "$blockedCount"
                )
            )
        }

        NativeGlassPanel(radius = NativeRadius.heroPanel) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("审计流", style = MaterialTheme.typography.titleMedium, color = c.ink)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (auditLogs.isNotEmpty()) {
                        Text("清空", style = MaterialTheme.typography.labelLarge, color = c.ink2, modifier = Modifier.clickable(onClick = onClearAudit))
                    }
                    NativeSegmentedControl(
                        options = listOf("全部", "成功", "拦截"),
                        selectedIndex = auditFilter,
                        onSelect = onAuditFilterChange,
                        scrollable = true
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            if (filteredAudits.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.well,
                    border = BorderStroke(0.5.dp, c.hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "python3 skills/adb-bridge-remote/scripts/adb_bridge.py devices",
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        color = c.ink2,
                        modifier = Modifier.padding(11.dp)
                    )
                }
            } else {
                val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
                val displayRows = filteredAudits.take(30)
                displayRows.forEachIndexed { idx, entry ->
                    val isBlocked = entry.statusCode >= 400
                    NativeListRow(
                        title = "${entry.method} ${entry.path}",
                        subtitle = "${entry.clientIp} · ${entry.statusCode} · ${timeFmt.format(Date(entry.timestampMillis))}",
                        leadingIcon = if (isBlocked) Icons.Outlined.WarningAmber else Icons.Outlined.Description,
                        trailingValue = "${entry.durationMs} ms",
                        isCurrent = isBlocked,
                        showDivider = idx < displayRows.lastIndex
                    )
                }
            }
        }
    }

    if (layout.twoColumnGateway) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(layout.columnGap)
        ) {
            Column(
                modifier = Modifier.weight(0.46f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(layout.panelGap)
            ) { leftCol() }
            Column(
                modifier = Modifier.weight(0.54f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(layout.panelGap)
            ) { rightCol() }
        }
    } else {
        Column(
            modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(layout.panelGap)
        ) {
            leftCol()
            rightCol()
        }
    }
}

@Composable
private fun QrProxyTunnelTabContent(
    state: GatewayUiState,
    resolvedServerAddr: String,
    fallbackPublicHost: String,
    expandLogs: Boolean,
    onToggleExpandLogs: () -> Unit,
    onOpenConfigDialog: () -> Unit,
    onToggleTunnel: (Boolean) -> Unit,
    onRefreshTunnel: () -> Unit,
    onOpenCreateDraft: (TunnelMappingDraft) -> Unit,
    onToggleMappingEnabled: (String, Boolean) -> Unit,
    onRequestDeleteMapping: (QrProxyMapping) -> Unit,
    onShareMappingP2p: (QrProxyMapping) -> Unit,
    onToggleLocalWireless: (Boolean, Int) -> Unit,
    onCopy: (String, String) -> Unit,
    keepAlivePanel: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val qrConfig = state.qrConfig
    val qrRuntime = state.qrRuntime
    val qrServer = state.qrServerStatus
    val mappings = qrServer?.mappings.orEmpty()
    val errorBanner = state.tunnelError.ifBlank { qrRuntime.lastError }

    val maskedSecret = remember(qrConfig.licenseSecret) {
        val s = qrConfig.licenseSecret
        when {
            s.isBlank() -> "未配置"
            s.length <= 8 -> "••••••••"
            else -> "${s.take(3)}••••${s.takeLast(3)}"
        }
    }
    val apiHostDisplay = remember(qrConfig.apiBaseUrl) {
        qrConfig.apiBaseUrl.removePrefix("https://").removePrefix("http://").trimEnd('/')
    }
    val onlineWirelessDevices = remember(state.devices) {
        state.devices.filter { it.isOnline && it.isWireless && it.serial.contains(':') }
    }

    val leftCol: @Composable () -> Unit = {
        // Hero Tunnel Status
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = when {
                        qrRuntime.connected -> "已在线"
                        qrRuntime.reconnecting -> "重连中"
                        qrRuntime.running -> "建连中"
                        else -> "待机"
                    },
                    style = MaterialTheme.typography.displaySmall,
                    color = c.ink,
                    maxLines = 1
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(bottom = 6.dp)
                ) {
                    NativeLiveDot(
                        color = when {
                            qrRuntime.connected -> c.success
                            qrRuntime.running -> c.tint
                            else -> c.ink3
                        },
                        pulsing = qrRuntime.running,
                        size = 7.dp
                    )
                    Text(
                        text = if (qrRuntime.connected) qrRuntime.transport.uppercase(Locale.US).ifBlank { "V2" }
                        else qrConfig.transport.uppercase(Locale.US),
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                        color = if (qrRuntime.connected) c.success else c.ink2
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = if (errorBanner.isNotBlank()) errorBanner
                else "$resolvedServerAddr · 活跃通道 ${qrServer?.activeMappingCount ?: 0}/${qrServer?.mappingCount ?: 0}",
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, fontFeatureSettings = "tnum"),
                color = if (errorBanner.isNotBlank()) c.error else c.ink2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    !qrConfig.isConfigured -> {
                        NativePrimaryCapsuleButton(
                            text = "配置 qr-proxy 凭据",
                            amber = true,
                            icon = Icons.Outlined.Key,
                            onClick = onOpenConfigDialog,
                            modifier = Modifier.weight(1.3f)
                        )
                        NativeSecondaryCapsuleButton(
                            text = "复制 ID",
                            onClick = { onCopy("Client ID", qrConfig.clientId) },
                            modifier = Modifier.weight(0.75f)
                        )
                    }
                    qrRuntime.running -> {
                        NativePrimaryCapsuleButton(
                            text = "添加穿透",
                            icon = Icons.Outlined.Add,
                            onClick = {
                                onOpenCreateDraft(
                                    TunnelMappingDraft(
                                        title = "本机 ADB 5555",
                                        clientHost = "127.0.0.1",
                                        clientPort = "5555",
                                        isAdbTarget = true,
                                        isLocalSelf5555 = true
                                    )
                                )
                            },
                            modifier = Modifier.weight(1.15f)
                        )
                        NativeSecondaryCapsuleButton(
                            text = "停止穿透",
                            onClick = { onToggleTunnel(false) },
                            modifier = Modifier.weight(0.9f)
                        )
                    }
                    else -> {
                        NativePrimaryCapsuleButton(
                            text = "启动穿透",
                            amber = true,
                            onClick = { onToggleTunnel(true) },
                            modifier = Modifier.weight(1.15f)
                        )
                        NativeSecondaryCapsuleButton(
                            text = "刷新通道",
                            loading = state.isRefreshingTunnel,
                            onClick = onRefreshTunnel,
                            modifier = Modifier.weight(0.9f)
                        )
                    }
                }
            }
        }

        // Server & License Config Panel
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NativeSectionLabel(
                title = "qr-proxy 接入",
                trailing = {
                    Text(
                        text = "编辑配置",
                        style = MaterialTheme.typography.labelLarge,
                        color = c.tint,
                        modifier = Modifier.clickable(onClick = onOpenConfigDialog)
                    )
                }
            )
            NativeGlassPanel(radius = NativeRadius.panel, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                NativeListRow(
                    title = "服务端地址",
                    leadingIcon = Icons.Outlined.CloudQueue,
                    trailingValue = apiHostDisplay,
                    showChevron = true,
                    onClick = onOpenConfigDialog
                )
                NativeListRow(
                    title = "License Key",
                    subtitle = qrServer?.licenseName?.takeIf { it.isNotBlank() },
                    leadingIcon = Icons.Outlined.VpnKey,
                    trailingValue = qrConfig.licenseKey.ifBlank { "未配置" },
                    isMuted = qrConfig.licenseKey.isBlank(),
                    showChevron = true,
                    onClick = onOpenConfigDialog
                )
                NativeListRow(
                    title = "License Secret",
                    leadingIcon = Icons.Outlined.Lock,
                    trailingValue = maskedSecret,
                    isMuted = qrConfig.licenseSecret.isBlank(),
                    showChevron = true,
                    onClick = onOpenConfigDialog
                )
                NativeListRow(
                    title = "传输模式",
                    leadingIcon = Icons.Outlined.Router,
                    trailingValue = when (qrConfig.transport) {
                        "quic" -> "QUIC"
                        "tls" -> "TLS"
                        "ws" -> "WSS"
                        else -> "AUTO (三级降级)"
                    },
                    showChevron = true,
                    onClick = onOpenConfigDialog
                )
                NativeListRow(
                    title = "隧道入口",
                    subtitle = "Client ID · ${qrConfig.clientId}",
                    leadingIcon = Icons.Outlined.Public,
                    trailingValue = resolvedServerAddr,
                    showDivider = false,
                    onClick = { onCopy("隧道入口", resolvedServerAddr) }
                )
            }
        }

        keepAlivePanel()

        // Tunnel Runtime Logs
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NativeSectionLabel(
                title = "隧道日志",
                trailing = {
                    if (qrRuntime.recentLogs.size > 5) {
                        Text(
                            text = if (expandLogs) "收起" else "展开 (${qrRuntime.recentLogs.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = c.ink2,
                            modifier = Modifier.clickable(onClick = onToggleExpandLogs)
                        )
                    }
                }
            )
            NativeGlassPanel(radius = NativeRadius.panel, contentPadding = PaddingValues(12.dp)) {
                val visibleLogs = if (expandLogs) qrRuntime.recentLogs.takeLast(30) else qrRuntime.recentLogs.takeLast(5)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.well,
                    border = BorderStroke(0.5.dp, c.hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (visibleLogs.isEmpty()) {
                            "内置 qr-proxy v2 客户端就绪 · 支持 QUIC / TLS / WSS 与 P2P 加密直连"
                        } else {
                            visibleLogs.joinToString("\n")
                        },
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp
                        ),
                        color = if (visibleLogs.isEmpty()) c.ink3 else c.ink,
                        modifier = Modifier.padding(11.dp)
                    )
                }
            }
        }
    }

    val rightCol: @Composable () -> Unit = {
        // Quick Expose Targets
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NativeSectionLabel(
                title = "一键穿透目标",
                trailing = {
                    Text(
                        text = "+ 自定义",
                        style = MaterialTheme.typography.labelLarge,
                        color = c.tint,
                        modifier = Modifier.clickable {
                            onOpenCreateDraft(
                                TunnelMappingDraft(
                                    title = "自定义内网服务",
                                    clientHost = "127.0.0.1",
                                    clientPort = "5555",
                                    isAdbTarget = true
                                )
                            )
                        }
                    )
                }
            )
            NativeGlassPanel(radius = NativeRadius.panel, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                val totalQuickRows = 3 + onlineWirelessDevices.size
                var rowIdx = 0

                // 1. 本机 ADB 5555（直接带 Root 一键启停开关 + 一键穿透）
                val localAdb = state.localWirelessAdb
                val local5555Sub = when {
                    state.isTogglingLocalWireless -> "127.0.0.1:5555 · 正在通过 Root 切换 adbd..."
                    localAdb.listening -> "127.0.0.1:${localAdb.port} · 监听中 (${localAdb.address})"
                    localAdb.enabled -> "127.0.0.1:${localAdb.port} · 本机无线 ADB 已开启"
                    else -> "127.0.0.1:5555 · 未开启（可先点右侧 Root 一键开启）"
                }
                NativeListRow(
                    title = "本机 ADB",
                    subtitle = local5555Sub,
                    leadingIcon = Icons.Outlined.PhoneAndroid,
                    isCurrent = localAdb.listening,
                    showDivider = rowIdx < totalQuickRows - 1,
                    onClick = if (!state.isMutatingMapping) ({
                        onOpenCreateDraft(
                            TunnelMappingDraft(
                                title = "本机 ADB",
                                clientHost = "127.0.0.1",
                                clientPort = localAdb.port.takeIf { it > 0 }?.toString() ?: "5555",
                                isAdbTarget = true,
                                isLocalSelf5555 = true
                            )
                        )
                    }) else null,
                    trailingContent = {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            NativeRowActionPill(
                                label = when {
                                    state.isTogglingLocalWireless -> "切换中"
                                    localAdb.enabled -> "关 5555"
                                    else -> "开 5555"
                                },
                                primary = !localAdb.enabled,
                                loading = state.isTogglingLocalWireless,
                                enabled = !state.isTogglingLocalWireless,
                                onClick = { onToggleLocalWireless(!localAdb.enabled, localAdb.port.takeIf { it > 0 } ?: 5555) }
                            )
                            NativeRowActionPill(
                                label = "穿透",
                                primary = localAdb.enabled,
                                enabled = !state.isMutatingMapping,
                                onClick = {
                                    onOpenCreateDraft(
                                        TunnelMappingDraft(
                                            title = "本机 ADB",
                                            clientHost = "127.0.0.1",
                                            clientPort = localAdb.port.takeIf { it > 0 }?.toString() ?: "5555",
                                            isAdbTarget = true,
                                            isLocalSelf5555 = true
                                        )
                                    )
                                }
                            )
                        }
                    }
                )
                rowIdx++

                // 2. 本机 ADB Server 5038（穿透全部 USB OTG + 无线设备）
                QuickTunnelTargetRow(
                    title = "全部已连设备 (ADB Server)",
                    subtitle = "127.0.0.1:5038 · 远端直管全部 USB OTG 与无线设备",
                    icon = Icons.Outlined.Devices,
                    enabled = !state.isMutatingMapping,
                    showDivider = rowIdx < totalQuickRows - 1,
                    onClick = {
                        onOpenCreateDraft(
                            TunnelMappingDraft(
                                title = "AdbBridge ADB Server",
                                clientHost = "127.0.0.1",
                                clientPort = "5038",
                                isAdbTarget = true
                            )
                        )
                    }
                )
                rowIdx++

                // 3. 本机 HTTP 网关
                val gwPort = if (state.status.running) state.status.port else state.config.port
                QuickTunnelTargetRow(
                    title = "本机 HTTP 网关",
                    subtitle = "127.0.0.1:$gwPort · 可选 HTTPS 泛域名或 TCP 端口",
                    icon = Icons.Outlined.Hub,
                    enabled = !state.isMutatingMapping,
                    showDivider = rowIdx < totalQuickRows - 1,
                    onClick = {
                        onOpenCreateDraft(
                            TunnelMappingDraft(
                                title = "AdbBridge HTTP 网关",
                                clientHost = "127.0.0.1",
                                clientPort = gwPort.toString(),
                                mappingType = "DOMAIN",
                                protocol = "HTTP",
                                accessMode = "PUBLIC",
                                isAdbTarget = false
                            )
                        )
                    }
                )
                rowIdx++

                // 4. 当前已接入的局域网无线 ADB 设备
                onlineWirelessDevices.forEach { dev ->
                    val host = dev.serial.substringBeforeLast(':')
                    val port = dev.serial.substringAfterLast(':').takeIf { it.all(Char::isDigit) } ?: "5555"
                    QuickTunnelTargetRow(
                        title = "穿透 ${dev.displayName}",
                        subtitle = "$host:$port · 局域网无线 ADB 转发",
                        icon = Icons.Outlined.Terminal,
                        enabled = !state.isMutatingMapping,
                        showDivider = rowIdx < totalQuickRows - 1,
                        onClick = {
                            onOpenCreateDraft(
                                TunnelMappingDraft(
                                    title = "${dev.displayName} ADB",
                                    clientHost = host,
                                    clientPort = port,
                                    isAdbTarget = true
                                )
                            )
                        }
                    )
                    rowIdx++
                }
            }
        }

        // Active Tunnel Mappings List
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NativeSectionLabel(
                title = "穿透通道 · ${mappings.size}",
                trailing = {
                    if (qrConfig.isConfigured) {
                        Text(
                            text = if (state.isRefreshingTunnel) "同步中..." else "刷新",
                            style = MaterialTheme.typography.labelLarge,
                            color = c.tint,
                            modifier = Modifier.clickable(enabled = !state.isRefreshingTunnel, onClick = onRefreshTunnel)
                        )
                    }
                }
            )
            NativeGlassPanel(radius = NativeRadius.panel, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                when {
                    !qrConfig.isConfigured -> {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.CloudQueue, contentDescription = null, tint = c.ink3, modifier = Modifier.size(26.dp))
                            Text("尚未配置 qr-proxy License", style = MaterialTheme.typography.titleSmall, color = c.ink)
                            Text("填写服务端地址与 License 凭据后即可同步并创建通道", style = MaterialTheme.typography.bodySmall, color = c.ink2)
                            Spacer(modifier = Modifier.height(2.dp))
                            NativeRowActionPill(label = "立即配置", primary = true, onClick = onOpenConfigDialog)
                        }
                    }
                    mappings.isEmpty() -> {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (qrServer == null) "点击右上角刷新同步通道" else "当前 License 暂无穿透通道",
                                style = MaterialTheme.typography.titleSmall,
                                color = c.ink
                            )
                            Text("点击上方「一键穿透目标」可快速把本机或局域网 ADB 穿透出去", style = MaterialTheme.typography.bodySmall, color = c.ink2)
                        }
                    }
                    else -> {
                        mappings.forEachIndexed { idx, mapping ->
                            TunnelMappingRow(
                                mapping = mapping,
                                fallbackHost = fallbackPublicHost,
                                busy = state.isMutatingMapping,
                                showDivider = idx < mappings.lastIndex,
                                onToggleEnabled = { onToggleMappingEnabled(mapping.mappingId, it) },
                                onCopyCommand = {
                                    val pair = mapping.buildConnectCommand(fallbackPublicHost)
                                    if (pair != null) {
                                        onCopy(pair.first, pair.second)
                                    } else {
                                        onCopy("公网入口", mapping.resolvePublicEntryDisplay(fallbackPublicHost))
                                    }
                                },
                                onShareP2p = { onShareMappingP2p(mapping) },
                                onDelete = { onRequestDeleteMapping(mapping) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (layout.twoColumnGateway) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(layout.columnGap)
        ) {
            Column(
                modifier = Modifier.weight(0.45f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(layout.panelGap)
            ) { leftCol() }
            Column(
                modifier = Modifier.weight(0.55f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(layout.panelGap)
            ) { rightCol() }
        }
    } else {
        Column(
            modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(layout.panelGap)
        ) {
            leftCol()
            rightCol()
        }
    }
}

@Composable
private fun KeepAliveControlPanel(
    state: GatewayUiState,
    onToggleWakeLock: (Boolean) -> Unit,
    onToggleAutoRecover: (Boolean) -> Unit,
    onToggleAutoBoot: (Boolean) -> Unit,
    onToggleBoot5555: (Boolean) -> Unit,
    onToggleFloatingWindow: (Boolean) -> Unit,
    onToggleFloatingOnlyWhenActive: (Boolean) -> Unit,
    onRequestBatteryOpt: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    onApplyRootKeepAlive: () -> Unit
) {
    val c = NativeTheme.colors
    val cfg = state.keepAliveConfig
    val st = state.keepAliveStatus
    val bucketText = st.standbyBucketLabel.ifBlank { "标准" }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NativeSectionLabel(
            title = "后台保活",
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    NativeLiveDot(
                        color = if (st.ignoringBatteryOptimizations) c.success else c.tint,
                        pulsing = st.locksActive,
                        size = 6.dp
                    )
                    Text(
                        text = if (st.ignoringBatteryOptimizations) "已豁免 · $bucketText" else "建议豁免 · $bucketText",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (st.ignoringBatteryOptimizations) c.success else c.tint
                    )
                }
            }
        )
        NativeGlassPanel(radius = NativeRadius.panel, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            NativeListRow(
                title = "电池优化白名单",
                subtitle = if (st.ignoringBatteryOptimizations) {
                    "已设为无限制 · 息屏不冻结"
                } else {
                    "未豁免 · 息屏后系统易冻结长连接"
                },
                leadingIcon = Icons.Outlined.BatteryChargingFull,
                trailingValue = if (st.ignoringBatteryOptimizations) "已豁免" else "去设置",
                isCurrent = !st.ignoringBatteryOptimizations,
                showChevron = true,
                onClick = onRequestBatteryOpt
            )
            NativeListRow(
                title = "Root 深度保活豁免",
                subtitle = "一键写入 Doze 白名单 + 后台常驻 + 活跃待机桶",
                leadingIcon = Icons.Outlined.Security,
                trailingContent = {
                    NativeRowActionPill(
                        label = when {
                            state.isApplyingRootKeepAlive -> "加固中"
                            st.rootExemptApplied && st.ignoringBatteryOptimizations -> "重新加固"
                            else -> "一键加固"
                        },
                        primary = !st.ignoringBatteryOptimizations,
                        loading = state.isApplyingRootKeepAlive,
                        enabled = !state.isApplyingRootKeepAlive,
                        onClick = onApplyRootKeepAlive
                    )
                }
            )
            NativeListRow(
                title = "状态悬浮窗",
                subtitle = when {
                    st.floatingWindowVisible -> "显示中 · 可拖动贴边，轻点展开快捷控制"
                    cfg.floatingWindowEnabled && !st.overlayPermissionGranted -> "需授予悬浮窗权限，点击开关立即授权"
                    cfg.floatingWindowEnabled && cfg.floatingOnlyWhenActive -> "已开启 · 网关 / 穿透 / 5555 运行时自动显示"
                    else -> "桌面常驻状态胶囊，随时感知在线状态并提升存活"
                },
                leadingIcon = Icons.Outlined.PictureInPictureAlt,
                isCurrent = st.floatingWindowVisible,
                trailingContent = {
                    Switch(
                        checked = cfg.floatingWindowEnabled,
                        onCheckedChange = onToggleFloatingWindow,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                    )
                }
            )
            if (cfg.floatingWindowEnabled) {
                NativeListRow(
                    title = "仅运行中显示浮窗",
                    subtitle = "网关、穿透与本机 5555 均关闭时自动隐藏浮窗",
                    leadingIcon = Icons.Outlined.Visibility,
                    trailingContent = {
                        Switch(
                            checked = cfg.floatingOnlyWhenActive,
                            onCheckedChange = onToggleFloatingOnlyWhenActive,
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                        )
                    }
                )
            }
            NativeListRow(
                title = "锁屏 CPU & Wi-Fi 锁",
                subtitle = if (st.locksActive) {
                    "当前已持有 WakeLock + 低延迟 Wi-Fi 锁"
                } else {
                    "仅在网关或穿透运行时持有，停止即释放"
                },
                leadingIcon = Icons.Outlined.Bolt,
                isCurrent = st.locksActive,
                trailingContent = {
                    Switch(
                        checked = cfg.holdWakeAndWifiLock,
                        onCheckedChange = onToggleWakeLock,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                    )
                }
            )
            NativeListRow(
                title = "被系统回收自动恢复",
                subtitle = "START_STICKY 进程重建后自动恢复网关与穿透",
                leadingIcon = Icons.Outlined.Autorenew,
                trailingContent = {
                    Switch(
                        checked = cfg.autoRecoverOnKill,
                        onCheckedChange = onToggleAutoRecover,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                    )
                }
            )
            NativeListRow(
                title = "开机自动恢复",
                subtitle = "设备重启后自动恢复上次开启的网关与穿透",
                leadingIcon = Icons.Outlined.PowerSettingsNew,
                trailingContent = {
                    Switch(
                        checked = cfg.autoStartOnBoot,
                        onCheckedChange = onToggleAutoBoot,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                    )
                }
            )
            if (cfg.autoStartOnBoot) {
                NativeListRow(
                    title = "开机同步开启本机 5555",
                    subtitle = "重启后自动通过 Root 启动本机 5555 ADB",
                    leadingIcon = Icons.Outlined.SettingsEthernet,
                    trailingContent = {
                        Switch(
                            checked = cfg.autoEnableLocal5555OnBoot,
                            onCheckedChange = onToggleBoot5555,
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                        )
                    }
                )
            }
            NativeListRow(
                title = "系统自启动与后台策略",
                subtitle = "在 HyperOS / 厂商安全中心允许自启动与无限制",
                leadingIcon = Icons.Outlined.Tune,
                trailingValue = "打开",
                showChevron = true,
                showDivider = false,
                onClick = onOpenAutoStartSettings
            )
        }
    }
}

@Composable
private fun QuickTunnelTargetRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    enabled: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit
) {
    val c = NativeTheme.colors
    NativeListRow(
        title = title,
        subtitle = subtitle,
        leadingIcon = icon,
        showDivider = showDivider,
        onClick = if (enabled) onClick else null,
        trailingContent = {
            NativeRowActionPill(label = "穿透", enabled = enabled, onClick = onClick)
        }
    )
}

@Composable
private fun TunnelMappingRow(
    mapping: QrProxyMapping,
    fallbackHost: String,
    busy: Boolean,
    showDivider: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onCopyCommand: () -> Unit,
    onShareP2p: () -> Unit,
    onDelete: () -> Unit
) {
    val c = NativeTheme.colors
    val entryDisplay = remember(mapping, fallbackHost) {
        mapping.resolvePublicEntryDisplay(fallbackHost)
    }
    val dotColor = when {
        mapping.enabled && mapping.active -> c.success
        mapping.enabled -> c.tint
        else -> c.ink3
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f)
            ) {
                NativeLiveDot(color = dotColor, pulsing = false, size = 7.dp)
                Text(
                    text = mapping.displayTitle,
                    style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp),
                    color = c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                TunnelBadge(text = mapping.protocol, accent = false)
                TunnelBadge(
                    text = mapping.accessModeLabel,
                    accent = mapping.isP2pOnly
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = mapping.enabled,
                enabled = !busy,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = c.well,
            border = BorderStroke(0.5.dp, c.hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "${mapping.localEndpoint}  →  $entryDisplay",
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontFeatureSettings = "tnum"),
                color = if (mapping.enabled) c.ink else c.ink3,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!mapping.isP2pOnly) {
                    val cmdLabel = if (mapping.isDomainMapping) "复制地址" else "复制命令"
                    TunnelActionChip(
                        label = cmdLabel,
                        icon = Icons.Outlined.ContentCopy,
                        primary = false,
                        enabled = !busy,
                        onClick = onCopyCommand
                    )
                }
                if (mapping.allowsP2p) {
                    TunnelActionChip(
                        label = "P2P 分享串",
                        icon = Icons.Outlined.Share,
                        primary = mapping.isP2pOnly,
                        enabled = !busy && mapping.enabled,
                        onClick = onShareP2p
                    )
                }
            }
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "删除通道",
                tint = c.ink3,
                modifier = Modifier
                    .size(30.dp)
                    .clickable(enabled = !busy, onClick = onDelete)
                    .padding(5.dp)
            )
        }
    }

    if (showDivider) {
        HorizontalDivider(thickness = 0.5.dp, color = c.hairline)
    }
}

@Composable
private fun TunnelBadge(text: String, accent: Boolean) {
    val c = NativeTheme.colors
    Surface(
        shape = CircleShape,
        color = if (accent) c.tint.copy(alpha = 0.14f) else c.well,
        border = BorderStroke(0.5.dp, if (accent) c.tint.copy(alpha = 0.35f) else c.hairline)
    ) {
        Text(
            text = text,
            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
            color = if (accent) c.tint else c.ink2,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun TunnelActionChip(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val c = NativeTheme.colors
    Surface(
        shape = CircleShape,
        color = if (primary) c.ctaBg else c.surfaceSubtle,
        border = if (primary) null else BorderStroke(0.75.dp, c.borderStrong),
        modifier = Modifier
            .height(30.dp)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (primary) c.ctaFg else if (enabled) c.ink else c.ink3,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = label,
                style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
                color = if (primary) c.ctaFg else if (enabled) c.ink else c.ink3,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun QrProxyConfigDialog(
    initial: QrProxyConfig,
    onDismiss: () -> Unit,
    onSave: (
        apiBaseUrl: String,
        tunnelServerAddr: String,
        wsUrl: String,
        licenseKey: String,
        licenseSecret: String,
        transport: String,
        certFingerprint: String
    ) -> Unit
) {
    val c = NativeTheme.colors
    var apiBaseUrl by remember { mutableStateOf(initial.apiBaseUrl.ifBlank { QrProxyConfig.DEFAULT_API_BASE_URL }) }
    var licenseKey by remember { mutableStateOf(initial.licenseKey) }
    var licenseSecret by remember { mutableStateOf(initial.licenseSecret) }
    var revealSecret by remember { mutableStateOf(false) }
    val transportOptions = remember { listOf("auto", "quic", "tls", "ws") }
    var transportIdx by remember {
        mutableIntStateOf(transportOptions.indexOf(initial.transport.lowercase(Locale.US)).coerceAtLeast(0))
    }
    var showAdvanced by remember {
        mutableStateOf(
            initial.tunnelServerAddr.isNotBlank() || initial.wsUrl.isNotBlank() || initial.certFingerprint.isNotBlank()
        )
    }
    var tunnelServerAddr by remember { mutableStateOf(initial.tunnelServerAddr) }
    var wsUrl by remember { mutableStateOf(initial.wsUrl) }
    var certFingerprint by remember { mutableStateOf(initial.certFingerprint) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text("配置 qr-proxy 接入", color = c.ink) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = apiBaseUrl,
                    onValueChange = { apiBaseUrl = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("平台 API 地址") },
                    placeholder = { Text(QrProxyConfig.DEFAULT_API_BASE_URL) }
                )
                OutlinedTextField(
                    value = licenseKey,
                    onValueChange = { licenseKey = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("License Key") }
                )
                OutlinedTextField(
                    value = licenseSecret,
                    onValueChange = { licenseSecret = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    visualTransformation = if (revealSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    label = { Text("License Secret") },
                    trailingIcon = {
                        Text(
                            text = if (revealSecret) "隐藏" else "显示",
                            style = MaterialTheme.typography.labelMedium,
                            color = c.tint,
                            modifier = Modifier
                                .clickable { revealSecret = !revealSecret }
                                .padding(horizontal = 8.dp)
                        )
                    }
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("传输协议（推荐 AUTO 三级降级）", style = MaterialTheme.typography.labelMedium, color = c.ink2)
                    NativeSegmentedControl(
                        options = listOf("AUTO", "QUIC", "TLS", "WSS"),
                        selectedIndex = transportIdx,
                        onSelect = { transportIdx = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text(
                    text = if (showAdvanced) "收起高级覆写 ▲" else "展开高级覆写（留空自动发现） ▼",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.ink2,
                    modifier = Modifier.clickable { showAdvanced = !showAdvanced }.padding(top = 2.dp)
                )

                if (showAdvanced) {
                    OutlinedTextField(
                        value = tunnelServerAddr,
                        onValueChange = { tunnelServerAddr = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("自定义隧道地址（可选）") },
                        placeholder = { Text("例如 proxy.net.qianyingkj.com:7071") }
                    )
                    OutlinedTextField(
                        value = wsUrl,
                        onValueChange = { wsUrl = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("自定义 WSS 地址（可选）") },
                        placeholder = { Text("例如 wss://proxy.net.qianyingkj.com/_tunnel") }
                    )
                    OutlinedTextField(
                        value = certFingerprint,
                        onValueChange = { certFingerprint = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("证书 SHA-256 指纹（自签可选）") }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = apiBaseUrl.trim().isNotEmpty(),
                onClick = {
                    onSave(
                        apiBaseUrl,
                        tunnelServerAddr,
                        wsUrl,
                        licenseKey,
                        licenseSecret,
                        transportOptions[transportIdx],
                        certFingerprint
                    )
                }
            ) { Text("保存并校验", color = c.tint, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            Row {
                if (BuildConfig.DEFAULT_QR_PROXY_LICENSE_KEY.isNotBlank() && BuildConfig.DEFAULT_QR_PROXY_LICENSE_SECRET.isNotBlank()) {
                    TextButton(
                        onClick = {
                            apiBaseUrl = BuildConfig.DEFAULT_QR_PROXY_API_URL.ifBlank { QrProxyConfig.DEFAULT_API_BASE_URL }
                            licenseKey = BuildConfig.DEFAULT_QR_PROXY_LICENSE_KEY
                            licenseSecret = BuildConfig.DEFAULT_QR_PROXY_LICENSE_SECRET
                            transportIdx = 0
                            tunnelServerAddr = ""
                            wsUrl = ""
                            certFingerprint = ""
                        }
                    ) { Text("恢复默认", color = c.ink2) }
                }
                TextButton(onClick = onDismiss) { Text("取消", color = c.ink2) }
            }
        }
    )
}

@Composable
private fun CreateTunnelMappingDialog(
    initial: TunnelMappingDraft,
    localWirelessAdb: dev.adbbridge.app.data.model.LocalWirelessAdbStatus,
    onEnableLocal5555: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (
        mappingType: String,
        protocol: String,
        clientHost: String,
        clientPort: Int,
        accessMode: String,
        subdomain: String,
        description: String
    ) -> Unit
) {
    val c = NativeTheme.colors
    var title by remember { mutableStateOf(initial.title) }
    var host by remember { mutableStateOf(initial.clientHost) }
    var portText by remember { mutableStateOf(initial.clientPort) }
    var typeIdx by remember { mutableIntStateOf(if (initial.mappingType == "DOMAIN") 1 else 0) }
    var subdomain by remember { mutableStateOf(initial.subdomain) }

    val modeValues = remember { listOf("P2P_ONLY", "PUBLIC_AND_P2P", "PUBLIC") }
    var modeIdx by remember {
        mutableIntStateOf(modeValues.indexOf(initial.accessMode).coerceAtLeast(0))
    }

    val isDomain = typeIdx == 1
    val effectiveMode = if (isDomain) "PUBLIC" else modeValues[modeIdx]
    val portNum = portText.trim().toIntOrNull()
    val canSubmit = host.trim().isNotEmpty() && portNum != null && portNum in 1..65535

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text("创建内网穿透通道", color = c.ink) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (initial.isLocalSelf5555 && !localWirelessAdb.enabled) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.tint.copy(alpha = 0.12f),
                        border = BorderStroke(0.5.dp, c.tint.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "本机 5555 ADB 尚未开启，建议先通过 Root 一键启动",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.ink,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onEnableLocal5555) {
                                Text("Root 开启", color = c.tint, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("通道备注") }
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        singleLine = true,
                        modifier = Modifier.weight(1.45f),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("内网主机") }
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                        singleLine = true,
                        modifier = Modifier.weight(0.95f),
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text("端口") }
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("映射类型", style = MaterialTheme.typography.labelMedium, color = c.ink2)
                    NativeSegmentedControl(
                        options = listOf("TCP 端口 (ADB)", "HTTP 域名 (网关)"),
                        selectedIndex = typeIdx,
                        onSelect = { typeIdx = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (isDomain) {
                    OutlinedTextField(
                        value = subdomain,
                        onValueChange = { subdomain = it.lowercase(Locale.US).filter { ch -> ch.isLetterOrDigit() || ch == '-' } },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("子域名前缀（如 adb-pad）") },
                        placeholder = { Text("留空则使用默认后缀或手动指定前缀") }
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("访问安全策略", style = MaterialTheme.typography.labelMedium, color = c.ink2)
                        NativeSegmentedControl(
                            options = listOf("仅 P2P 私有", "公网 + P2P", "公网直连"),
                            selectedIndex = modeIdx,
                            onSelect = { modeIdx = it },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (initial.isAdbTarget && effectiveMode != "P2P_ONLY") {
                        Text(
                            text = "提示：公网暴露 ADB 端口存在被扫描风险，建议仅临时开启，或优先选择「仅 P2P 私有」并通过加密分享串授权访客接入。",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.tint
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSubmit,
                onClick = {
                    val mType = if (isDomain) "DOMAIN" else "PORT"
                    val proto = if (isDomain) "HTTP" else "TCP"
                    onSubmit(
                        mType,
                        proto,
                        host.trim(),
                        portNum!!,
                        effectiveMode,
                        if (isDomain) subdomain.trim() else "",
                        title.trim()
                    )
                }
            ) { Text("创建通道", color = c.tint, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = c.ink2) } }
    )
}
