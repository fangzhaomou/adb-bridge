package dev.adbbridge.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.adbbridge.app.data.model.RemoteFileEntry
import dev.adbbridge.app.data.parser.AdbParsers
import dev.adbbridge.app.ui.components.NativeGlassPanel
import dev.adbbridge.app.ui.components.NativeInlineSearchField
import dev.adbbridge.app.ui.components.NativePressable
import dev.adbbridge.app.ui.components.NativePrimaryCapsuleButton
import dev.adbbridge.app.ui.components.NativeToolbarCircle
import dev.adbbridge.app.ui.state.FilesUiState
import dev.adbbridge.app.ui.theme.BridgeLayout
import dev.adbbridge.app.ui.theme.NativeRadius
import dev.adbbridge.app.ui.theme.NativeTheme

private val QUICK_DIRECTORIES = listOf(
    "内部存储" to "/sdcard",
    "下载" to "/sdcard/Download",
    "相册" to "/sdcard/DCIM",
    "图片" to "/sdcard/Pictures",
    "/tmp" to "/data/local/tmp",
    "/" to "/"
)

@Composable
fun DeviceFilesScreen(
    state: FilesUiState,
    onBackToShell: () -> Unit,
    onOpenDirectory: (String) -> Unit,
    onNavigateParent: () -> Unit,
    onUploadLocalUri: (Uri) -> Unit,
    onDownloadToUri: (String, Uri) -> Unit,
    onCreateFolder: (String) -> Unit,
    onRenameFile: (String, String) -> Unit,
    onDeleteFile: (String) -> Unit,
    onPreviewFile: (RemoteFileEntry) -> Unit,
    onDismissPreview: () -> Unit,
    onInstallRemoteApk: (String) -> Unit,
    onCopy: (String, String) -> Unit
) {
    val c = NativeTheme.colors
    val layout = BridgeLayout.current
    val isWide = layout.twoColumnDetail
    val btnSize = if (isWide) 40.dp else 36.dp

    var filterQuery by rememberSaveable { mutableStateOf("") }
    var showHidden by rememberSaveable { mutableStateOf(false) }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var showJumpPathDialog by remember { mutableStateOf(false) }
    var jumpPathInput by remember { mutableStateOf(state.currentRemotePath) }
    var renameTarget by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var apkActionTarget by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var pendingDownloadPath by remember { mutableStateOf<String?>(null) }

    val uploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> if (uri != null) onUploadLocalUri(uri) }

    val downloadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val remote = pendingDownloadPath
        pendingDownloadPath = null
        if (uri != null && remote != null) onDownloadToUri(remote, uri)
    }

    val visibleFiles = remember(state.remoteFiles, filterQuery, showHidden) {
        val q = filterQuery.trim()
        state.remoteFiles.filter { entry ->
            if (!showHidden && entry.isHidden) return@filter false
            if (q.isEmpty()) true else entry.name.contains(q, ignoreCase = true)
        }
    }

    val breadcrumbs = remember(state.currentRemotePath) {
        val norm = AdbParsers.normalizeRemotePath(state.currentRemotePath)
        val out = mutableListOf("/" to "/")
        if (norm != "/") {
            var acc = ""
            norm.trimStart('/').split('/').forEach { seg ->
                if (seg.isNotEmpty()) {
                    acc = "$acc/$seg"
                    out += seg to acc
                }
            }
        }
        out
    }

    // ---- Dialogs ----
    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            containerColor = c.surface,
            title = { Text("新建文件夹", color = c.ink) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("名称") }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = AdbParsers.isValidFileName(newFolderName),
                    onClick = {
                        val name = newFolderName.trim()
                        newFolderName = ""
                        showNewFolderDialog = false
                        onCreateFolder(name)
                    }
                ) { Text("创建", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text("取消", color = c.ink2) } }
        )
    }

    if (showJumpPathDialog) {
        AlertDialog(
            onDismissRequest = { showJumpPathDialog = false },
            containerColor = c.surface,
            title = { Text("前往路径", color = c.ink) },
            text = {
                OutlinedTextField(
                    value = jumpPathInput,
                    onValueChange = { jumpPathInput = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("/sdcard/Download") }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = jumpPathInput.isNotBlank(),
                    onClick = {
                        val target = jumpPathInput.trim()
                        showJumpPathDialog = false
                        filterQuery = ""
                        onOpenDirectory(target)
                    }
                ) { Text("打开", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { showJumpPathDialog = false }) { Text("取消", color = c.ink2) } }
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = c.surface,
            title = { Text("重命名", color = c.ink) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("新名称") }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = AdbParsers.isValidFileName(renameInput) && renameInput.trim() != target.name,
                    onClick = {
                        val newName = renameInput.trim()
                        val oldPath = target.fullPath
                        renameTarget = null
                        onRenameFile(oldPath, newName)
                    }
                ) { Text("保存", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消", color = c.ink2) } }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = c.surface,
            title = { Text(if (target.isDirectory) "删除文件夹？" else "删除文件？", color = c.ink) },
            text = { Text(target.fullPath, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp), color = c.ink2) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val path = target.fullPath
                        deleteTarget = null
                        onDeleteFile(path)
                    }
                ) { Text("删除", color = c.error, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消", color = c.ink2) } }
        )
    }

    apkActionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { apkActionTarget = null },
            containerColor = c.surface,
            title = { Text(target.name, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = { Text("${target.formattedSize} · ${target.fullPath}", style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp), color = c.ink2) },
            confirmButton = {
                TextButton(
                    enabled = !state.isInstallingApk && !state.isBusy,
                    onClick = {
                        val path = target.fullPath
                        apkActionTarget = null
                        onInstallRemoteApk(path)
                    }
                ) { Text("安装", color = c.tint, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            val path = target.fullPath
                            val name = target.name
                            apkActionTarget = null
                            pendingDownloadPath = path
                            downloadLauncher.launch(name)
                        }
                    ) { Text("下载", color = c.ink) }
                    TextButton(onClick = { apkActionTarget = null }) { Text("取消", color = c.ink2) }
                }
            }
        )
    }

    if (state.previewFileContent != null) {
        AlertDialog(
            onDismissRequest = onDismissPreview,
            containerColor = c.surface,
            title = {
                Column {
                    Text(state.previewFileTitle, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.previewFilePath, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp), color = c.ink2, maxLines = 1)
                }
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 380.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.terminalBg)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = state.previewFileContent.ifEmpty { "(空文件)" },
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 17.sp),
                        color = c.terminalFg
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { onCopy(state.previewFileTitle, state.previewFileContent) }) {
                    Text("复制", color = c.tint, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = onDismissPreview) { Text("关闭", color = c.ink2) } }
        )
    }

    // ---- Main Layout ----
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
                NativeToolbarCircle(icon = Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", onClick = onBackToShell, size = btnSize)
                Column(modifier = Modifier.weight(1f)) {
                    Text("文件", style = MaterialTheme.typography.titleMedium, color = c.ink, maxLines = 1)
                    Text(
                        text = "${state.deviceTitle} · ${visibleFiles.size} 项",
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
                    text = if (state.isTransferringFile) "传输中..." else "上传",
                    icon = Icons.Outlined.UploadFile,
                    loading = state.isTransferringFile,
                    enabled = !state.isTransferringFile && !state.isBusy,
                    onClick = { uploadLauncher.launch(arrayOf("*/*")) },
                    height = btnSize,
                    modifier = Modifier.width(if (isWide) 106.dp else 88.dp)
                )
                NativeToolbarCircle(
                    icon = Icons.Outlined.CreateNewFolder,
                    contentDescription = "新建文件夹",
                    onClick = {
                        newFolderName = ""
                        showNewFolderDialog = true
                    },
                    enabled = !state.isBusy,
                    size = btnSize
                )
                NativeToolbarCircle(
                    icon = Icons.Outlined.Refresh,
                    contentDescription = "刷新",
                    onClick = { onOpenDirectory(state.currentRemotePath) },
                    enabled = !state.isLoadingFiles && !state.isBusy,
                    size = btnSize
                )
            }
        }

        // Streamlined 2-Row Navigation & Search Header (reclaims vertical list space!)
        NativeGlassPanel(
            radius = NativeRadius.tile,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                // Row 1: Quick Directories + Inline Search (on Wide)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(if (isWide) 1.35f else 1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QUICK_DIRECTORIES.forEach { (label, path) ->
                            val active = AdbParsers.normalizeRemotePath(state.currentRemotePath) == path
                            NativePressable(onClick = { filterQuery = ""; onOpenDirectory(path) }) {
                                Surface(
                                    shape = CircleShape,
                                    color = if (active) c.ctaBg else c.well
                                ) {
                                    Text(
                                        text = label,
                                        style = TextStyle(fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
                                        color = if (active) c.ctaFg else c.ink2,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (isWide) {
                        NativeInlineSearchField(
                            value = filterQuery,
                            onValueChange = { filterQuery = it },
                            placeholder = "筛选当前目录",
                            modifier = Modifier.weight(0.65f)
                        )
                    }
                }

                // Row 2: Up + Breadcrumb + Edit Path + Hidden Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val canUp = AdbParsers.normalizeRemotePath(state.currentRemotePath) != "/"
                    NativePressable(enabled = canUp && !state.isLoadingFiles, onClick = { filterQuery = ""; onNavigateParent() }) {
                        Surface(shape = CircleShape, color = c.well) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(Icons.Outlined.ArrowUpward, contentDescription = "上级", tint = if (canUp) c.ink else c.ink3, modifier = Modifier.size(14.dp))
                                Text("上级", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (canUp) c.ink else c.ink3)
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                        color = c.well
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            breadcrumbs.forEachIndexed { idx, (label, path) ->
                                if (idx > 0) {
                                    Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = c.ink3, modifier = Modifier.size(14.dp))
                                }
                                val isLast = idx == breadcrumbs.lastIndex
                                Text(
                                    text = label,
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal
                                    ),
                                    color = if (isLast) c.ink else c.ink2,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { if (!isLast) { filterQuery = ""; onOpenDirectory(path) } }
                                        .padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }

                    NativeToolbarCircle(
                        icon = Icons.Outlined.Edit,
                        contentDescription = "路径",
                        onClick = {
                            jumpPathInput = state.currentRemotePath
                            showJumpPathDialog = true
                        },
                        size = 30.dp
                    )
                    NativeToolbarCircle(
                        icon = if (showHidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                        contentDescription = "隐藏项",
                        tint = if (showHidden) c.tint else c.ink2,
                        onClick = { showHidden = !showHidden },
                        size = 30.dp
                    )
                }

                if (!isWide) {
                    NativeInlineSearchField(value = filterQuery, onValueChange = { filterQuery = it }, placeholder = "筛选当前目录")
                }
            }
        }

        Spacer(modifier = Modifier.height(layout.panelGap))

        when {
            state.isLoadingFiles && state.remoteFiles.isEmpty() -> {
                NativeGlassPanel(radius = NativeRadius.panel, modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                        Text("正在读取目录...", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
                    }
                }
            }

            state.filesError.isNotBlank() && state.remoteFiles.isEmpty() -> {
                NativeGlassPanel(radius = NativeRadius.panel, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(state.filesError, style = MaterialTheme.typography.bodySmall, color = c.error)
                        NativePrimaryCapsuleButton(text = "重试", onClick = { onOpenDirectory(state.currentRemotePath) }, height = 38.dp, modifier = Modifier.width(120.dp))
                    }
                }
            }

            visibleFiles.isEmpty() -> {
                NativeGlassPanel(radius = NativeRadius.panel, modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                        Text(if (filterQuery.isNotBlank()) "无匹配项" else "空目录", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
                    }
                }
            }

            else -> {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    shape = RoundedCornerShape(NativeRadius.panel),
                    color = c.surface,
                    border = BorderStroke(0.5.dp, c.hairline),
                    shadowElevation = 0.dp
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                    ) {
                        itemsIndexed(items = visibleFiles, key = { _, e -> e.fullPath }) { idx, entry ->
                            RemoteFileRow(
                                entry = entry,
                                showDivider = idx < visibleFiles.lastIndex,
                                onOpen = {
                                    when {
                                        entry.isDirectory || entry.isSymlink -> {
                                            filterQuery = ""
                                            onOpenDirectory(entry.fullPath)
                                        }
                                        entry.isApk -> apkActionTarget = entry
                                        entry.isTextPreviewable -> onPreviewFile(entry)
                                        else -> {
                                            pendingDownloadPath = entry.fullPath
                                            downloadLauncher.launch(entry.name)
                                        }
                                    }
                                },
                                onDownload = {
                                    pendingDownloadPath = entry.fullPath
                                    downloadLauncher.launch(entry.name)
                                },
                                onPreview = { onPreviewFile(entry) },
                                onInstallApk = { onInstallRemoteApk(entry.fullPath) },
                                onRename = {
                                    renameTarget = entry
                                    renameInput = entry.name
                                },
                                onDelete = { deleteTarget = entry },
                                onCopyPath = { onCopy("路径", entry.fullPath) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteFileRow(
    entry: RemoteFileEntry,
    showDivider: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onPreview: () -> Unit,
    onInstallApk: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onCopyPath: () -> Unit
) {
    val c = NativeTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    val (icon, tint) = remember(entry.isDirectory, entry.isSymlink, entry.extension, c.tint, c.success, c.ink2) {
        when {
            entry.isDirectory -> Icons.Outlined.Folder to c.tint
            entry.isSymlink -> Icons.Outlined.Link to c.ink2
            entry.isApk -> Icons.Outlined.Android to c.success
            entry.extension in setOf("png", "jpg", "jpeg", "webp", "gif", "heic") -> Icons.Outlined.Image to c.ink2
            entry.extension in setOf("mp4", "mkv", "mov", "webm") -> Icons.Outlined.VideoFile to c.ink2
            entry.extension in setOf("mp3", "wav", "flac", "ogg", "m4a") -> Icons.Outlined.AudioFile to c.ink2
            entry.extension in setOf("zip", "tar", "gz", "7z", "rar") -> Icons.Outlined.FolderZip to c.ink2
            entry.isTextPreviewable -> Icons.Outlined.Description to c.ink2
            else -> Icons.AutoMirrored.Outlined.InsertDriveFile to c.ink2
        }
    }

    val meta = remember(entry) {
        buildString {
            append(if (entry.isDirectory) "文件夹" else entry.formattedSize)
            if (entry.modifiedText.isNotBlank()) append(" · ${entry.modifiedText}")
            if (entry.permissions.isNotBlank()) append(" · ${entry.permissions}")
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 4.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(11.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        style = TextStyle(fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Normal, fontSize = 14.5.sp),
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = meta,
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontFeatureSettings = "tnum"),
                        color = c.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (entry.isDirectory || entry.isSymlink) {
                    Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = c.ink3, modifier = Modifier.size(16.dp))
                }
            }

            Box {
                Icon(
                    imageVector = Icons.Outlined.MoreHoriz,
                    contentDescription = "操作",
                    tint = c.ink3,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable { menuExpanded = true }
                        .padding(6.dp)
                )
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }, containerColor = c.surface) {
                    if (entry.isApk) DropdownMenuItem(text = { Text("安装 APK", color = c.tint) }, onClick = { menuExpanded = false; onInstallApk() })
                    if (!entry.isDirectory && entry.isTextPreviewable) DropdownMenuItem(text = { Text("预览", color = c.ink) }, onClick = { menuExpanded = false; onPreview() })
                    if (!entry.isDirectory) DropdownMenuItem(text = { Text("下载", color = c.ink) }, onClick = { menuExpanded = false; onDownload() })
                    DropdownMenuItem(text = { Text("重命名", color = c.ink) }, onClick = { menuExpanded = false; onRename() })
                    DropdownMenuItem(text = { Text("复制路径", color = c.ink) }, onClick = { menuExpanded = false; onCopyPath() })
                    DropdownMenuItem(text = { Text("删除", color = c.error) }, onClick = { menuExpanded = false; onDelete() })
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(modifier = Modifier.padding(start = 35.dp), thickness = 0.5.dp, color = c.hairline)
        }
    }
}
