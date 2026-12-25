package dev.adbbridge.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SettingsApplications
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.adbbridge.app.data.model.InstalledAppInfo
import dev.adbbridge.app.ui.components.NativeGlassPanel
import dev.adbbridge.app.ui.components.NativeInlineSearchField
import dev.adbbridge.app.ui.components.NativeListRow
import dev.adbbridge.app.ui.components.NativePressable
import dev.adbbridge.app.ui.components.NativePrimaryCapsuleButton
import dev.adbbridge.app.ui.components.NativeSecondaryCapsuleButton
import dev.adbbridge.app.ui.components.NativeSegmentedControl
import dev.adbbridge.app.ui.components.NativeToolbarCircle
import dev.adbbridge.app.ui.state.AppsUiState
import dev.adbbridge.app.ui.theme.BridgeLayout
import dev.adbbridge.app.ui.theme.NativeRadius
import dev.adbbridge.app.ui.theme.NativeTheme

@Composable
fun DeviceAppsScreen(
    state: AppsUiState,
    onBackToShell: () -> Unit,
    onRefreshApps: () -> Unit,
    onEnsureIconsLoaded: (List<InstalledAppInfo>) -> Unit,
    onInstallApk: (Uri) -> Unit,
    onLaunchApp: (String) -> Unit,
    onUninstallApp: (String, Boolean) -> Unit,
    onForceStopApp: (String) -> Unit,
    onExtractApkToUri: (String, Uri) -> Unit,
    onCopy: (String, String) -> Unit
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val isWide = layout.twoColumnDetail
    val btnSize = if (isWide) 40.dp else 36.dp

    var filterTab by rememberSaveable { mutableIntStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var pendingExtractApk by remember { mutableStateOf<InstalledAppInfo?>(null) }

    val apkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> if (uri != null) onInstallApk(uri) }

    val extractLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri: Uri? ->
        val target = pendingExtractApk
        pendingExtractApk = null
        if (uri != null && target != null && target.apkPath.isNotBlank()) {
            onExtractApkToUri(target.apkPath, uri)
        }
    }

    val userCount = remember(state.installedApps) { state.installedApps.count { !it.isSystem } }
    val systemCount = remember(state.installedApps) { state.installedApps.count { it.isSystem } }

    val tabApps = remember(state.installedApps, filterTab) {
        when (filterTab) {
            0 -> state.installedApps.filter { !it.isSystem }
            1 -> state.installedApps.filter { it.isSystem }
            else -> state.installedApps
        }
    }

    val filteredApps = remember(tabApps, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) tabApps else tabApps.filter { app ->
            app.displayTitle.contains(q, ignoreCase = true) ||
                app.appLabel.contains(q, ignoreCase = true) ||
                app.packageName.contains(q, ignoreCase = true)
        }
    }

    LaunchedEffect(state.selectedSerial, filterTab, tabApps) {
        if (tabApps.isNotEmpty()) onEnsureIconsLoaded(tabApps)
    }

    selectedApp?.let { target ->
        AppActionDialog(
            app = target,
            icon = state.appIcons[target.packageName],
            isBusy = state.isBusy || state.isTransferringFile,
            onDismiss = { selectedApp = null },
            onLaunch = {
                selectedApp = null
                onLaunchApp(target.packageName)
            },
            onConfirmUninstall = { keepData ->
                selectedApp = null
                onUninstallApp(target.packageName, keepData)
            },
            onForceStop = {
                selectedApp = null
                onForceStopApp(target.packageName)
            },
            onExtractApk = {
                selectedApp = null
                pendingExtractApk = target
                val safeName = target.displayTitle.replace(Regex("""[/\\:*?"<>|]"""), "_").take(24)
                extractLauncher.launch("${safeName.ifBlank { target.packageName }}.apk")
            },
            onCopyPackage = { onCopy("包名", target.packageName) },
            onCopyApkPath = { onCopy("APK 路径", target.apkPath) }
        )
    }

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
                    onClick = onBackToShell,
                    size = btnSize
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("应用", style = MaterialTheme.typography.titleMedium, color = c.ink, maxLines = 1)
                    Text(
                        text = "${state.deviceTitle} · 用户 $userCount · 系统 $systemCount",
                        style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                        color = c.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                NativePrimaryCapsuleButton(
                    text = if (state.isInstallingApk) "安装中..." else if (isWide) "安装 APK" else "安装",
                    icon = Icons.Outlined.Add,
                    loading = state.isInstallingApk,
                    enabled = !state.isInstallingApk && !state.isBusy,
                    onClick = { apkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*")) },
                    height = btnSize,
                    modifier = Modifier.width(if (isWide) 124.dp else 94.dp)
                )
                NativeToolbarCircle(
                    icon = Icons.Outlined.Refresh,
                    contentDescription = "刷新",
                    onClick = onRefreshApps,
                    enabled = !state.isLoadingApps && !state.isBusy,
                    size = btnSize
                )
            }
        }

        // Compact Control Strip
        NativeGlassPanel(
            radius = NativeRadius.tile,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val tabOptions = remember(userCount, systemCount, state.installedApps.size) {
                listOf("用户 $userCount", "系统 $systemCount", "全部 ${state.installedApps.size}")
            }
            if (isWide) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    NativeSegmentedControl(
                        options = tabOptions,
                        selectedIndex = filterTab,
                        onSelect = { filterTab = it },
                        modifier = Modifier.width(280.dp)
                    )
                    NativeInlineSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = "搜索名称或包名",
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NativeSegmentedControl(options = tabOptions, selectedIndex = filterTab, onSelect = { filterTab = it })
                    NativeInlineSearchField(value = searchQuery, onValueChange = { searchQuery = it }, placeholder = "搜索名称或包名")
                }
            }
        }

        Spacer(modifier = Modifier.height(layout.panelGap))

        when {
            state.isLoadingApps && state.installedApps.isEmpty() -> {
                NativeGlassPanel(radius = NativeRadius.panel, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("正在读取应用...", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
                    }
                }
            }

            state.appsError.isNotBlank() && state.installedApps.isEmpty() -> {
                NativeGlassPanel(radius = NativeRadius.panel, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(state.appsError, style = MaterialTheme.typography.bodySmall, color = c.error)
                        NativePrimaryCapsuleButton(text = "重试", onClick = onRefreshApps, height = 38.dp, modifier = Modifier.width(120.dp))
                    }
                }
            }

            filteredApps.isEmpty() -> {
                NativeGlassPanel(radius = NativeRadius.panel, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank()) "无匹配应用" else "暂无应用",
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.ink2
                        )
                        if (searchQuery.isNotBlank()) {
                            TextButton(onClick = { searchQuery = "" }) {
                                Text("清除筛选", color = c.tint, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = if (isWide) 132.dp else 102.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (isWide) 10.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isWide) 10.dp else 8.dp)
                ) {
                    items(items = filteredApps, key = { it.packageName }) { app ->
                        AppGridTile(
                            app = app,
                            icon = state.appIcons[app.packageName],
                            isWide = isWide,
                            showSystemBadge = filterTab == 2,
                            onClick = { selectedApp = app }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppGridTile(
    app: InstalledAppInfo,
    icon: ImageBitmap?,
    isWide: Boolean,
    showSystemBadge: Boolean,
    onClick: () -> Unit
) {
    val c = NativeTheme.colors
    NativePressable(onClick = onClick) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(NativeRadius.tile),
            color = c.surface,
            border = BorderStroke(0.5.dp, c.hairline),
            shadowElevation = 0.dp
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = if (isWide) 14.dp else 11.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AppIconAvatar(app = app, icon = icon, size = if (isWide) 52.dp else 46.dp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = app.displayTitle,
                        style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = if (isWide) 13.sp else 12.sp),
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = app.versionName.ifBlank { app.shortName },
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                        color = c.ink3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (showSystemBadge && app.isSystem) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(c.ink3)
                    )
                }
            }
        }
    }
}

@Composable
private fun AppIconAvatar(
    app: InstalledAppInfo,
    icon: ImageBitmap?,
    size: Dp
) {
    val c = NativeTheme.colors
    val shape = RoundedCornerShape(size * 0.24f)
    if (icon != null) {
        Image(
            bitmap = icon,
            contentDescription = app.displayTitle,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(c.well)
        )
    } else {
        val seed = remember(app.packageName) { (app.packageName.hashCode() and 0x7FFFFFFF) % 6 }
        val colors = remember(seed, app.isSystem, c.isDark) {
            if (app.isSystem) {
                if (c.isDark) listOf(Color(0xFF282830), Color(0xFF1C1C22))
                else listOf(Color(0xFFE6E6E2), Color(0xFFD5D5CE))
            } else {
                when (seed) {
                    0 -> listOf(Color(0xFFF3C677), Color(0xFFC4821D))
                    1 -> listOf(Color(0xFF7CB8D9), Color(0xFF3E7B9E))
                    2 -> listOf(Color(0xFF7CC199), Color(0xFF3B7E58))
                    3 -> listOf(Color(0xFFE59A84), Color(0xFFB5543A))
                    4 -> listOf(Color(0xFFA9A2DE), Color(0xFF635B9E))
                    else -> listOf(Color(0xFFD1B78E), Color(0xFF8A714B))
                }
            }
        }
        val initial = remember(app.displayTitle) { app.displayTitle.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "A" }
        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(Brush.linearGradient(colors)),
            contentAlignment = Alignment.Center
        ) {
            if (app.isSystem) {
                Icon(Icons.Outlined.SettingsApplications, contentDescription = null, tint = if (c.isDark) c.ink2 else Color(0xFF56565C), modifier = Modifier.size(size * 0.48f))
            } else {
                Text(initial, style = TextStyle(fontWeight = FontWeight.Bold, fontSize = (size.value * 0.40f).sp), color = Color.White)
            }
        }
    }
}

@Composable
private fun AppActionDialog(
    app: InstalledAppInfo,
    icon: ImageBitmap?,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onLaunch: () -> Unit,
    onConfirmUninstall: (Boolean) -> Unit,
    onForceStop: () -> Unit,
    onExtractApk: () -> Unit,
    onCopyPackage: () -> Unit,
    onCopyApkPath: () -> Unit
) {
    val c = NativeTheme.colors
    var confirmUninstall by remember { mutableStateOf(false) }
    var keepData by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = c.surface,
                border = BorderStroke(0.5.dp, c.hairline),
                shadowElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppIconAvatar(app = app, icon = icon, size = 48.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.displayTitle, style = MaterialTheme.typography.titleMedium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = app.packageName,
                                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                                color = c.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val ver = buildString {
                                if (app.versionName.isNotBlank()) append("v${app.versionName}")
                                if (app.versionCode > 0L) {
                                    if (isNotEmpty()) append(" ")
                                    append("(${app.versionCode})")
                                }
                                if (isNotEmpty()) append(" · ")
                                append(if (app.isSystem) "系统" else "用户")
                            }
                            Text(ver, style = MaterialTheme.typography.labelMedium, color = c.ink3, maxLines = 1)
                        }
                        NativeToolbarCircle(icon = Icons.Outlined.Close, contentDescription = "关闭", onClick = onDismiss, size = 32.dp)
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = c.hairline)

                    if (!confirmUninstall) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NativePrimaryCapsuleButton(
                                text = "启动",
                                icon = Icons.Outlined.PlayArrow,
                                enabled = !isBusy,
                                onClick = onLaunch,
                                height = 42.dp,
                                modifier = Modifier.weight(1f)
                            )
                            NativeSecondaryCapsuleButton(
                                text = "卸载",
                                icon = Icons.Outlined.DeleteOutline,
                                enabled = !isBusy,
                                onClick = { confirmUninstall = true },
                                height = 42.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = c.surfaceSubtle,
                            border = BorderStroke(0.5.dp, c.hairline)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                                NativeListRow(title = "强行停止", leadingIcon = Icons.Outlined.StopCircle, showChevron = true, onClick = onForceStop)
                                if (app.apkPath.isNotBlank()) {
                                    NativeListRow(title = "导出 APK", leadingIcon = Icons.Outlined.Download, showChevron = true, onClick = onExtractApk)
                                }
                                NativeListRow(title = "复制包名", leadingIcon = Icons.Outlined.ContentCopy, showDivider = app.apkPath.isNotBlank(), onClick = onCopyPackage)
                                if (app.apkPath.isNotBlank()) {
                                    NativeListRow(title = "复制 APK 路径", leadingIcon = Icons.Outlined.Folder, showDivider = false, onClick = onCopyApkPath)
                                }
                            }
                        }
                    } else {
                        Text("卸载 ${app.displayTitle}？", style = MaterialTheme.typography.titleSmall, color = c.ink)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("保留应用数据 (-k)", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
                            Switch(
                                checked = keepData,
                                onCheckedChange = { keepData = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.tint)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NativeSecondaryCapsuleButton(
                                text = "返回",
                                onClick = { confirmUninstall = false },
                                height = 42.dp,
                                modifier = Modifier.weight(1f)
                            )
                            NativePressable(onClick = { onConfirmUninstall(keepData) }, enabled = !isBusy, modifier = Modifier.weight(1f)) {
                                Surface(modifier = Modifier.height(42.dp).fillMaxWidth(), shape = CircleShape, color = c.error) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("确认卸载", style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp), color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
