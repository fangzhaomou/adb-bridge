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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DisplaySettings
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WebAsset
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.adbbridge.app.data.model.InputRequest
import dev.adbbridge.app.data.model.QuickShellCommand
import dev.adbbridge.app.ui.components.NativeGlassPanel
import dev.adbbridge.app.ui.components.NativeInlineSearchField
import dev.adbbridge.app.ui.components.NativeListRow
import dev.adbbridge.app.ui.components.NativePressable
import dev.adbbridge.app.ui.components.NativePrimaryCapsuleButton
import dev.adbbridge.app.ui.components.NativeRowActionPill
import dev.adbbridge.app.ui.components.NativeSegmentedControl
import dev.adbbridge.app.ui.components.NativeToolbarCapsule
import dev.adbbridge.app.ui.components.NativeToolbarCircle
import dev.adbbridge.app.ui.state.ShellUiState
import dev.adbbridge.app.ui.theme.BridgeLayout
import dev.adbbridge.app.ui.theme.NativeRadius
import dev.adbbridge.app.ui.theme.NativeTheme

private data class BuiltinQuickTile(
    val id: String,
    val title: String,
    val subtitle: String,
    val command: String,
    val category: String,
    val icon: ImageVector,
    val specialAction: String = ""
)

private val BUILTIN_QUICK_TILES = listOf(
    BuiltinQuickTile("tcpip5555", "开启网络 ADB", "tcpip 5555", "", "系统", Icons.Outlined.Wifi, specialAction = "tcpip5555"),
    BuiltinQuickTile("ip", "查看 IP", "wlan0 addr", "ip -4 addr show wlan0", "系统", Icons.Outlined.LocationOn),
    BuiltinQuickTile("focus", "前台界面", "window focus", "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'", "调试", Icons.Outlined.WebAsset),
    BuiltinQuickTile("battery", "电池状态", "dumpsys battery", "dumpsys battery | grep -E 'level|temperature|status'", "系统", Icons.Outlined.BatteryStd),
    BuiltinQuickTile("pkgs", "第三方应用", "pm list -3", "pm list packages -3", "系统", Icons.Outlined.Apps),
    BuiltinQuickTile("logcat", "抓取 Logcat", "logcat -t 150", "", "调试", Icons.AutoMirrored.Outlined.Article, specialAction = "logcat"),
    BuiltinQuickTile("uitree", "UI 控件树", "uiautomator", "", "调试", Icons.Outlined.AccountTree, specialAction = "uitree"),
    BuiltinQuickTile("stayon", "保持亮屏", "stayon true", "svc power stayon true", "系统", Icons.Outlined.LightMode),
    BuiltinQuickTile("sysinfo", "系统与内核", "build & uname", "getprop ro.build.display.id; uname -r", "系统", Icons.Outlined.Info),
    BuiltinQuickTile("display", "屏幕参数", "wm size/density", "wm size; wm density", "调试", Icons.Outlined.DisplaySettings),
    BuiltinQuickTile("route", "网络路由", "ip route", "ip route", "调试", Icons.Outlined.Lan),
    BuiltinQuickTile("reboot", "重启设备", "adb reboot", "", "系统", Icons.Outlined.PowerSettingsNew, specialAction = "reboot")
)

/**
 * Unified Dark Precision ADB Shell Console:
 * Terminal output + integrated 2-3 line multiline composer live inside ONE obsidian instrument surface,
 * paired with a right-docked scrollable quick-command palette and top-bar tool launchers (Apps / Files / Scrcpy).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceShellScreen(
    state: ShellUiState,
    onBack: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenScrcpy: () -> Unit,
    onEnableTcpip5555: () -> Unit,
    onDumpUiTree: () -> Unit,
    onSendInput: (InputRequest, String, Boolean) -> Unit,
    onRunShell: (String) -> Unit,
    onClearShell: () -> Unit,
    onAddQuickCommand: (String, String, String) -> Unit,
    onRemoveQuickCommand: (String) -> Unit,
    onFetchLogcat: (String) -> Unit,
    onClearLogcat: () -> Unit,
    onRebootDevice: (String) -> Unit,
    onCopy: (String, String) -> Unit
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val isWide = layout.twoColumnDetail

    var showRebootDialog by remember { mutableStateOf(false) }
    var shellCmd by rememberSaveable { mutableStateOf("") }
    var quickCategoryIdx by rememberSaveable { mutableIntStateOf(0) }
    var showAddQuickDialog by remember { mutableStateOf(false) }
    var newQuickTitle by remember { mutableStateOf("") }
    var newQuickCmd by remember { mutableStateOf("") }
    var newQuickCat by remember { mutableStateOf("自定义") }
    var deletingCustomCmd by remember { mutableStateOf<QuickShellCommand?>(null) }

    var showHistorySheet by remember { mutableStateOf(false) }
    var showLogcatSheet by remember { mutableStateOf(false) }
    var logFilter by rememberSaveable { mutableStateOf("") }
    var showUiTreeSheet by remember { mutableStateOf(false) }
    var uiNodeQuery by rememberSaveable { mutableStateOf("") }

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

    if (showAddQuickDialog) {
        AlertDialog(
            onDismissRequest = { showAddQuickDialog = false },
            containerColor = c.surface,
            title = { Text("新增快捷指令", color = c.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newQuickTitle,
                        onValueChange = { newQuickTitle = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("名称") }
                    )
                    OutlinedTextField(
                        value = newQuickCmd,
                        onValueChange = { newQuickCmd = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Shell 命令") }
                    )
                    NativeSegmentedControl(
                        options = listOf("自定义", "系统", "调试"),
                        selectedIndex = when (newQuickCat) {
                            "系统" -> 1
                            "调试" -> 2
                            else -> 0
                        },
                        onSelect = { idx ->
                            newQuickCat = when (idx) {
                                1 -> "系统"
                                2 -> "调试"
                                else -> "自定义"
                            }
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newQuickTitle.isNotBlank() && newQuickCmd.isNotBlank(),
                    onClick = {
                        onAddQuickCommand(newQuickTitle, newQuickCmd, newQuickCat)
                        newQuickTitle = ""
                        newQuickCmd = ""
                        showAddQuickDialog = false
                    }
                ) { Text("保存", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showAddQuickDialog = false }) { Text("取消", color = c.ink2) }
            }
        )
    }

    if (deletingCustomCmd != null) {
        val target = deletingCustomCmd!!
        AlertDialog(
            onDismissRequest = { deletingCustomCmd = null },
            containerColor = c.surface,
            title = { Text(target.title, color = c.ink) },
            text = {
                Text(
                    text = target.command,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    color = c.ink2
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingCustomCmd = null
                        shellCmd = target.command
                        onRunShell(target.command)
                    }
                ) { Text("执行", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        deletingCustomCmd = null
                        onRemoveQuickCommand(target.id)
                    }
                ) { Text("删除", color = c.error) }
            }
        )
    }

    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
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
                Text("历史命令", style = MaterialTheme.typography.titleMedium, color = c.ink)
                if (state.shellHistory.isEmpty()) {
                    Text("暂无记录", color = c.ink2, style = MaterialTheme.typography.bodyMedium)
                } else {
                    NativeGlassPanel(radius = NativeRadius.panel) {
                        val list = state.shellHistory.take(15)
                        list.forEachIndexed { idx, cmd ->
                            NativeListRow(
                                title = cmd,
                                leadingIcon = Icons.Outlined.Terminal,
                                trailingValue = "执行",
                                showDivider = idx < list.lastIndex,
                                onClick = {
                                    showHistorySheet = false
                                    shellCmd = cmd
                                    onRunShell(cmd)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showLogcatSheet) {
        ModalBottomSheet(
            onDismissRequest = { showLogcatSheet = false },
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
                    Text("Logcat · ${state.logcatLines.size}", style = MaterialTheme.typography.titleMedium, color = c.ink)
                    if (state.logcatLines.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("复制", style = MaterialTheme.typography.labelLarge, color = c.tint, modifier = Modifier.clickable { onCopy("Logcat", state.logcatLines.joinToString("\n")) })
                            Text("清空", style = MaterialTheme.typography.labelLarge, color = c.ink2, modifier = Modifier.clickable(onClick = onClearLogcat))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NativeInlineSearchField(
                        value = logFilter,
                        onValueChange = { logFilter = it },
                        placeholder = "关键词过滤",
                        modifier = Modifier.weight(1f)
                    )
                    NativePrimaryCapsuleButton(
                        text = "拉取",
                        enabled = !state.isBusy,
                        onClick = { onFetchLogcat(logFilter) },
                        height = 36.dp,
                        modifier = Modifier.width(80.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 200.dp, max = 380.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.terminalBg)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = if (state.logcatLines.isEmpty()) "—" else state.logcatLines.joinToString("\n"),
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 17.sp),
                        color = c.terminalFg
                    )
                }
            }
        }
    }

    if (showUiTreeSheet) {
        val filteredNodes = remember(state.uiNodes, uiNodeQuery) {
            val q = uiNodeQuery.trim()
            if (q.isEmpty()) state.uiNodes else state.uiNodes.filter { n ->
                n.text.contains(q, ignoreCase = true) ||
                    n.contentDesc.contains(q, ignoreCase = true) ||
                    n.resourceId.contains(q, ignoreCase = true) ||
                    n.className.contains(q, ignoreCase = true)
            }
        }
        ModalBottomSheet(
            onDismissRequest = { showUiTreeSheet = false },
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
                    Text("UI 控件树 · ${filteredNodes.size}/${state.uiNodes.size}", style = MaterialTheme.typography.titleMedium, color = c.ink)
                    Text(
                        text = "重新提取",
                        style = MaterialTheme.typography.labelLarge,
                        color = c.tint,
                        modifier = Modifier.clickable(enabled = !state.isBusy, onClick = onDumpUiTree)
                    )
                }
                NativeInlineSearchField(
                    value = uiNodeQuery,
                    onValueChange = { uiNodeQuery = it },
                    placeholder = "筛选文本 / Resource ID",
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(items = filteredNodes, key = { "uinode_${it.index}" }) { node ->
                        val label = node.text.ifBlank { node.contentDesc.ifBlank { node.resourceId.ifBlank { node.className } } }
                        NativeGlassPanel(radius = 14.dp, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("#${node.index} $label", style = MaterialTheme.typography.bodyMedium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        text = "${node.className} · (${node.centerX}, ${node.centerY})",
                                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                                        color = c.ink2,
                                        maxLines = 1
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                NativeRowActionPill(
                                    label = "点按",
                                    primary = true,
                                    onClick = {
                                        onSendInput(InputRequest(action = "tap", x = node.centerX, y = node.centerY), "点按 #${node.index}", false)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- Main Workspace ----
    val btnSize = if (isWide) 40.dp else 36.dp
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = layout.pageHorizontalPadding)
    ) {
        // Precision Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (isWide) 10.dp else 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NativeToolbarCircle(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    onClick = onBack,
                    size = btnSize
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.deviceTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = state.selectedSerial,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = c.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isWide) {
                    NativeToolbarCapsule(
                        label = "应用",
                        leadingIcon = Icons.Outlined.Apps,
                        iconTint = c.ink2,
                        height = btnSize,
                        onClick = onOpenApps
                    )
                    NativeToolbarCapsule(
                        label = "文件",
                        leadingIcon = Icons.Outlined.Folder,
                        iconTint = c.ink2,
                        height = btnSize,
                        onClick = onOpenFiles
                    )
                    NativeToolbarCapsule(
                        label = "Scrcpy 远控",
                        leadingIcon = Icons.Outlined.Tv,
                        highlighted = true,
                        height = btnSize,
                        onClick = onOpenScrcpy
                    )
                }
                NativeToolbarCircle(
                    icon = Icons.Outlined.ContentCopy,
                    contentDescription = "复制",
                    onClick = { onCopy("Shell 输出", state.consoleOutput) },
                    enabled = state.consoleOutput.isNotBlank(),
                    size = btnSize
                )
                NativeToolbarCircle(
                    icon = Icons.Outlined.DeleteOutline,
                    contentDescription = "清空",
                    onClick = onClearShell,
                    enabled = state.consoleOutput.isNotBlank(),
                    size = btnSize
                )
                NativeToolbarCircle(
                    icon = Icons.Outlined.History,
                    contentDescription = "历史",
                    onClick = { showHistorySheet = true },
                    size = btnSize
                )
            }
        }

        if (!isWide) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NativeToolbarCapsule(label = "应用", leadingIcon = Icons.Outlined.Apps, iconTint = c.ink2, height = 36.dp, fillWidth = true, onClick = onOpenApps, modifier = Modifier.weight(1f))
                NativeToolbarCapsule(label = "文件", leadingIcon = Icons.Outlined.Folder, iconTint = c.ink2, height = 36.dp, fillWidth = true, onClick = onOpenFiles, modifier = Modifier.weight(1f))
                NativeToolbarCapsule(label = "Scrcpy", leadingIcon = Icons.Outlined.Tv, highlighted = true, height = 36.dp, fillWidth = true, onClick = onOpenScrcpy, modifier = Modifier.weight(1f))
            }
        }

        val terminalScroll = rememberScrollState()
        LaunchedEffect(state.consoleOutput) {
            terminalScroll.animateScrollTo(terminalScroll.maxValue)
        }

        // Unified Dark Precision Terminal + Integrated 2-3 Line Composer
        val terminalCard: @Composable (Modifier, Boolean) -> Unit = { mod, fillHeight ->
            Surface(
                modifier = mod,
                shape = RoundedCornerShape(NativeRadius.heroPanel),
                color = c.terminalBg,
                border = BorderStroke(0.5.dp, Color(0xFF282830)),
                shadowElevation = 0.dp
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Output Viewport
                    val outputMod = if (fillHeight) Modifier.weight(1f).fillMaxWidth()
                    else Modifier.fillMaxWidth().height(330.dp)
                    Box(
                        modifier = outputMod
                            .verticalScroll(terminalScroll)
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        val displayText = state.consoleOutput.ifBlank {
                            "$ ready · ${state.selectedSerial}"
                        }
                        val annotated = remember(displayText, c.glow, c.terminalFg, c.terminalMuted, c.success, c.error) {
                            buildAnnotatedString {
                                displayText.lines().forEachIndexed { idx, line ->
                                    if (idx > 0) append('\n')
                                    when {
                                        line.startsWith("$ ") -> {
                                            withStyle(SpanStyle(color = c.glow, fontWeight = FontWeight.SemiBold)) { append(line) }
                                        }
                                        line.startsWith("[exit=0") -> {
                                            withStyle(SpanStyle(color = Color(0xFF56B881))) { append(line) }
                                        }
                                        line.startsWith("[exit=") -> {
                                            withStyle(SpanStyle(color = Color(0xFFE56B55))) { append(line) }
                                        }
                                        else -> {
                                            withStyle(SpanStyle(color = c.terminalFg)) { append(line) }
                                        }
                                    }
                                }
                            }
                        }
                        Text(
                            text = annotated,
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp,
                                lineHeight = 19.sp
                            )
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = Color(0xFF26262E))

                    // Integrated 2-3 Line Multiline Dark Composer
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.terminalSurface)
                            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "$ ",
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp
                                ),
                                color = c.glow
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp, max = 66.dp)
                            ) {
                                if (shellCmd.isEmpty()) {
                                    Text(
                                        text = "pm list packages -3",
                                        style = TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 13.5.sp,
                                            lineHeight = 20.sp
                                        ),
                                        color = Color(0xFF565662),
                                        maxLines = 2
                                    )
                                }
                                BasicTextField(
                                    value = shellCmd,
                                    onValueChange = { shellCmd = it },
                                    singleLine = false,
                                    minLines = 2,
                                    maxLines = 3,
                                    textStyle = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.5.sp,
                                        lineHeight = 20.sp,
                                        color = c.terminalFg
                                    ),
                                    cursorBrush = SolidColor(c.glow),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(
                                        onSend = { if (shellCmd.isNotBlank() && !state.isBusy) onRunShell(shellCmd) }
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        val canSend = shellCmd.isNotBlank() && !state.isBusy
                        NativePressable(enabled = canSend, onClick = { onRunShell(shellCmd) }) {
                            Surface(
                                modifier = Modifier.size(38.dp),
                                shape = CircleShape,
                                color = if (canSend) c.glow else Color(0xFF26262F)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                        contentDescription = "执行",
                                        tint = if (canSend) Color(0xFF111114) else Color(0xFF60606D),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val categoryName = when (quickCategoryIdx) {
            1 -> "系统"
            2 -> "调试"
            3 -> "自定义"
            else -> "全部"
        }
        val visibleBuiltins = remember(categoryName) {
            when (categoryName) {
                "全部" -> BUILTIN_QUICK_TILES
                "自定义" -> emptyList()
                else -> BUILTIN_QUICK_TILES.filter { it.category == categoryName }
            }
        }
        val visibleCustoms = remember(state.customQuickCommands, categoryName) {
            when (categoryName) {
                "全部", "自定义" -> state.customQuickCommands
                else -> state.customQuickCommands.filter { it.category == categoryName }
            }
        }

        val handleSpecial: (String) -> Unit = { action ->
            when (action) {
                "tcpip5555" -> onEnableTcpip5555()
                "logcat" -> {
                    showLogcatSheet = true
                    onFetchLogcat(logFilter)
                }
                "uitree" -> {
                    showUiTreeSheet = true
                    onDumpUiTree()
                }
                "reboot" -> showRebootDialog = true
            }
        }

        val quickPanel: @Composable (Modifier, Boolean) -> Unit = { mod, useLazy ->
            NativeGlassPanel(
                radius = NativeRadius.heroPanel,
                modifier = mod,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("快捷指令", style = MaterialTheme.typography.titleSmall, color = c.ink, modifier = Modifier.padding(start = 2.dp))
                    NativePressable(onClick = { showAddQuickDialog = true }) {
                        Surface(modifier = Modifier.size(28.dp), shape = CircleShape, color = c.well) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Add, contentDescription = "新增", tint = c.ink, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                NativeSegmentedControl(
                    options = listOf("全部", "系统", "调试", "自定"),
                    selectedIndex = quickCategoryIdx,
                    onSelect = { quickCategoryIdx = it }
                )
                Spacer(modifier = Modifier.height(6.dp))

                if (quickCategoryIdx == 3 && visibleCustoms.isEmpty()) {
                    Text(
                        text = "暂无自定义指令",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.ink3,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp)
                    )
                } else if (useLazy) {
                    LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 4.dp)) {
                        items(items = visibleBuiltins, key = { "b_${it.id}" }) { tile ->
                            val isLast = visibleCustoms.isEmpty() && tile.id == visibleBuiltins.lastOrNull()?.id
                            CompactQuickCommandRow(
                                title = tile.title,
                                subtitle = tile.subtitle,
                                icon = tile.icon,
                                amberAccent = tile.specialAction == "tcpip5555",
                                showChevron = tile.specialAction in setOf("logcat", "uitree", "reboot"),
                                enabled = !state.isBusy,
                                showDivider = !isLast,
                                onClick = {
                                    if (tile.specialAction.isNotEmpty()) handleSpecial(tile.specialAction)
                                    else {
                                        shellCmd = tile.command
                                        onRunShell(tile.command)
                                    }
                                }
                            )
                        }
                        items(items = visibleCustoms, key = { "c_${it.id}" }) { custom ->
                            val isLast = custom.id == visibleCustoms.lastOrNull()?.id
                            CompactQuickCommandRow(
                                title = custom.title,
                                subtitle = custom.command,
                                icon = Icons.Outlined.Terminal,
                                amberAccent = true,
                                enabled = !state.isBusy,
                                showDivider = !isLast,
                                onClick = {
                                    if (quickCategoryIdx == 3) deletingCustomCmd = custom
                                    else {
                                        shellCmd = custom.command
                                        onRunShell(custom.command)
                                    }
                                }
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        visibleBuiltins.forEachIndexed { idx, tile ->
                            val isLast = visibleCustoms.isEmpty() && idx == visibleBuiltins.lastIndex
                            CompactQuickCommandRow(
                                title = tile.title,
                                subtitle = tile.subtitle,
                                icon = tile.icon,
                                amberAccent = tile.specialAction == "tcpip5555",
                                showChevron = tile.specialAction in setOf("logcat", "uitree", "reboot"),
                                enabled = !state.isBusy,
                                showDivider = !isLast,
                                onClick = {
                                    if (tile.specialAction.isNotEmpty()) handleSpecial(tile.specialAction)
                                    else {
                                        shellCmd = tile.command
                                        onRunShell(tile.command)
                                    }
                                }
                            )
                        }
                        visibleCustoms.forEachIndexed { idx, custom ->
                            CompactQuickCommandRow(
                                title = custom.title,
                                subtitle = custom.command,
                                icon = Icons.Outlined.Terminal,
                                amberAccent = true,
                                enabled = !state.isBusy,
                                showDivider = idx < visibleCustoms.lastIndex,
                                onClick = {
                                    if (quickCategoryIdx == 3) deletingCustomCmd = custom
                                    else {
                                        shellCmd = custom.command
                                        onRunShell(custom.command)
                                    }
                                }
                            )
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
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(layout.columnGap)
            ) {
                terminalCard(Modifier.weight(0.73f).fillMaxHeight(), true)
                quickPanel(Modifier.weight(0.27f).fillMaxHeight(), true)
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(layout.panelGap)
            ) {
                terminalCard(Modifier.fillMaxWidth(), false)
                quickPanel(Modifier.fillMaxWidth(), false)
            }
        }
    }
}

@Composable
private fun CompactQuickCommandRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    amberAccent: Boolean = false,
    showChevron: Boolean = false,
    enabled: Boolean = true,
    showDivider: Boolean = true,
    onClick: () -> Unit
) {
    val c = NativeTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (amberAccent) c.tint else c.ink2,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.5.sp),
                    color = if (enabled) c.ink else c.ink3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = c.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (showChevron) {
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = c.ink3,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 31.dp),
                thickness = 0.5.dp,
                color = c.hairline
            )
        }
    }
}
