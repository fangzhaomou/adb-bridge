package dev.adbbridge.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.adbbridge.app.BuildConfig
import dev.adbbridge.app.data.model.RemoteFileEntry
import dev.adbbridge.app.ui.state.UpdateUiState
import dev.adbbridge.app.ui.theme.NativeTheme

/**
 * Studio Precision OTA Update Modal:
 * Centered 420dp architectural surface matching AppActionDialog, with crisp version delta,
 * live Cloudflare R2 download progress ribbon, SHA-256 verification status, and forced-update lock.
 */
@Composable
fun AppUpdateDialog(
    state: UpdateUiState,
    onDismiss: () -> Unit,
    onIgnoreVersion: () -> Unit,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallReady: () -> Unit,
    onOpenInstallSettings: () -> Unit
) {
    val manifest = state.manifest ?: return
    if (!state.showDialog) return
    val c = NativeTheme.colors
    val dismissible = !state.isForced && !state.isDownloading

    Dialog(
        onDismissRequest = { if (dismissible) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = dismissible,
            dismissOnClickOutside = dismissible
        )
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
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(c.glow.copy(alpha = if (c.isDark) 0.20f else 0.26f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdate,
                                contentDescription = null,
                                tint = c.tint,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (state.isForced) "需要更新" else "发现新版本",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = c.ink
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = if (state.isForced) c.error.copy(alpha = 0.14f) else c.well
                                ) {
                                    Text(
                                        text = "v${manifest.versionName}",
                                        style = TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 11.5.sp
                                        ),
                                        color = if (state.isForced) c.error else c.tint,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            val patch = state.matchedPatch
                            val sizeTag = when {
                                patch != null && patch.sizeBytes > 0L ->
                                    " · 增量 ${RemoteFileEntry.formatFileSize(patch.sizeBytes)}"
                                manifest.sizeBytes > 0L ->
                                    " · ${RemoteFileEntry.formatFileSize(manifest.sizeBytes)}"
                                else -> ""
                            }
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} → v${manifest.versionName}$sizeTag",
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = c.ink2
                            )
                        }
                        if (dismissible) {
                            NativeToolbarCircle(
                                icon = Icons.Outlined.Close,
                                contentDescription = "关闭",
                                onClick = onDismiss,
                                size = 32.dp
                            )
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = c.hairline)

                    // Release notes
                    if (manifest.releaseNotes.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.surfaceSubtle,
                            border = BorderStroke(0.5.dp, c.hairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 180.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = manifest.releaseNotes,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.ink
                                )
                            }
                        }
                    }

                    // Download progress ribbon
                    if (state.isDownloading) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            NativeProgressRibbon(progress = state.progress)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val pct = (state.progress * 100f).toInt().coerceIn(0, 100)
                                val sizeInfo = "${RemoteFileEntry.formatFileSize(state.downloadedBytes)} / ${
                                    if (state.totalBytes > 0L) RemoteFileEntry.formatFileSize(state.totalBytes) else "--"
                                }"
                                Text(
                                    text = if (state.statusText.isNotBlank()) "${state.statusText} · $sizeInfo" else sizeInfo,
                                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                    color = c.ink2
                                )
                                Text(
                                    text = "$pct%",
                                    style = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp),
                                    color = c.tint
                                )
                            }
                        }
                    }

                    // Error strip
                    if (state.errorMessage.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.error.copy(alpha = 0.08f),
                            border = BorderStroke(0.5.dp, c.error.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = state.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = c.error,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
                            )
                        }
                    }

                    // Action Buttons
                    when {
                        state.isDownloading -> {
                            NativeSecondaryCapsuleButton(
                                text = "取消下载",
                                onClick = onCancelDownload,
                                height = 42.dp
                            )
                        }

                        state.needsInstallPermission && state.readyApkPath.isNotBlank() -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                NativePrimaryCapsuleButton(
                                    text = "允许安装应用",
                                    icon = Icons.Outlined.Settings,
                                    amber = true,
                                    onClick = onOpenInstallSettings,
                                    height = 42.dp
                                )
                                NativeSecondaryCapsuleButton(
                                    text = "已授权，立即安装",
                                    onClick = onInstallReady,
                                    height = 42.dp
                                )
                            }
                        }

                        state.readyApkPath.isNotBlank() -> {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!state.isForced) {
                                    NativeSecondaryCapsuleButton(
                                        text = "稍后",
                                        onClick = onDismiss,
                                        height = 42.dp,
                                        modifier = Modifier.weight(0.85f)
                                    )
                                }
                                NativePrimaryCapsuleButton(
                                    text = "立即安装",
                                    amber = true,
                                    onClick = onInstallReady,
                                    height = 42.dp,
                                    modifier = Modifier.weight(1.25f)
                                )
                            }
                        }

                        else -> {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!state.isForced) {
                                    NativeSecondaryCapsuleButton(
                                        text = "暂不更新",
                                        onClick = onDismiss,
                                        height = 42.dp,
                                        modifier = Modifier.weight(0.9f)
                                    )
                                }
                                NativePrimaryCapsuleButton(
                                    text = "立即更新",
                                    icon = Icons.Outlined.Download,
                                    amber = state.isForced,
                                    onClick = onStartDownload,
                                    height = 42.dp,
                                    modifier = Modifier.weight(1.2f)
                                )
                            }
                            if (!state.isForced) {
                                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    TextButton(onClick = onIgnoreVersion) {
                                        Text("忽略 v${manifest.versionName}", color = c.ink3, fontSize = 12.5.sp)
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
