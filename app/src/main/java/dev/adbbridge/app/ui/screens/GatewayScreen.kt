package dev.adbbridge.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GppGood
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.adbbridge.app.ui.components.NativeActivityCurveChart
import dev.adbbridge.app.ui.components.NativeGlassPanel
import dev.adbbridge.app.ui.components.NativeListRow
import dev.adbbridge.app.ui.components.NativePrimaryCapsuleButton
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
    onClearAudit: () -> Unit
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val config = state.config
    val status = state.status
    val auditLogs = state.auditLogs

    var auditFilter by rememberSaveable { mutableIntStateOf(0) }
    var showTokenDialog by remember { mutableStateOf(false) }
    var revealToken by remember { mutableStateOf(false) }
    var showPortDialog by remember { mutableStateOf(false) }
    var portInput by remember(config.port) { mutableStateOf(config.port.toString()) }

    val hostIp = status.lanIp.ifBlank { state.lanIp.ifBlank { "127.0.0.1" } }
    val activePort = if (status.running) status.port else config.port
    val baseUrl = "http://$hostIp:$activePort"
    val blockedCount = remember(auditLogs) { auditLogs.count { it.statusCode >= 400 } }
    val filteredAudits = remember(auditLogs, auditFilter) {
        when (auditFilter) {
            1 -> auditLogs.filter { it.statusCode in 200..299 }
            2 -> auditLogs.filter { it.statusCode >= 400 }
            else -> auditLogs
        }
    }

    val maskedToken = remember(config.token) {
        if (config.token.length <= 10) config.token
        else "${config.token.take(4)}••••${config.token.takeLast(4)}"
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

    // ---- Dialogs ----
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

    // ---- Main Layout ----
    val btnSize = if (layout.twoColumnGateway) 40.dp else 36.dp
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = layout.pageHorizontalPadding)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 10.dp),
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
                    label = if (layout.twoColumnGateway) "AI 网关 · $hostIp:$activePort" else "AI 网关 · :$activePort",
                    height = btnSize
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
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
                        onClick = { showTokenDialog = true }
                    )
                    NativeListRow(
                        title = "监听端口",
                        leadingIcon = Icons.Outlined.SettingsEthernet,
                        trailingValue = "$activePort",
                        showChevron = !status.running,
                        onClick = { portInput = config.port.toString(); showPortDialog = true }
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
                            onSelect = { auditFilter = it },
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
                modifier = Modifier.weight(1f).fillMaxWidth(),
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
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(layout.panelGap)
            ) {
                leftCol()
                rightCol()
            }
        }
    }
}
