package dev.adbbridge.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.adbbridge.app.ui.components.AppUpdateDialog
import dev.adbbridge.app.ui.components.AtmosphereStyle
import dev.adbbridge.app.ui.components.NativeAtmosphereBox
import dev.adbbridge.app.ui.screens.DeviceAppsScreen
import dev.adbbridge.app.ui.screens.DeviceFilesScreen
import dev.adbbridge.app.ui.screens.DeviceScrcpyScreen
import dev.adbbridge.app.ui.screens.DeviceShellScreen
import dev.adbbridge.app.ui.screens.DevicesScreen
import dev.adbbridge.app.ui.screens.GatewayScreen
import dev.adbbridge.app.ui.state.BridgeRoute
import dev.adbbridge.app.ui.state.BridgeUiEvent
import dev.adbbridge.app.ui.theme.AdbBridgeTheme
import dev.adbbridge.app.ui.theme.LocalBridgeLayout
import dev.adbbridge.app.ui.theme.NativeTheme
import dev.adbbridge.app.ui.theme.computeBridgeLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Root shell subscribes ONLY to `viewModel.rootState` (route + themeMode + globalBusy).
 * Each route branch collects ONLY its own scoped `StateFlow` so high-frequency updates
 * (Scrcpy FPS, LAN scan progress, Shell output) cause ZERO root/sibling recomposition.
 */
@Composable
fun AdbBridgeRoot(
    viewModel: BridgeViewModel,
    onRequestNotificationPermission: () -> Unit = {}
) {
    val root by viewModel.rootState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current

    BackHandler(enabled = root.route != BridgeRoute.HOME_DEVICES) {
        viewModel.navigateBack()
    }

    LaunchedEffect(viewModel) {
        withContext(Dispatchers.Main.immediate) {
            viewModel.events.collect { ev ->
                when (ev) {
                    is BridgeUiEvent.Toast -> snackbarHostState.showSnackbar(ev.message)
                    is BridgeUiEvent.Copy -> {
                        clipboard.setText(AnnotatedString(ev.text))
                        snackbarHostState.showSnackbar("已复制：${ev.label}")
                    }
                    is BridgeUiEvent.RequestNotificationPermission -> onRequestNotificationPermission()
                }
            }
        }
    }

    AdbBridgeTheme(themeMode = root.themeMode) {
        val c = NativeTheme.colors
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val layout = remember(maxWidth, maxHeight) {
                computeBridgeLayout(maxWidth = maxWidth, maxHeight = maxHeight)
            }

            CompositionLocalProvider(LocalBridgeLayout provides layout) {
                NativeAtmosphereBox(
                    style = if (root.route == BridgeRoute.GATEWAY) AtmosphereStyle.SCENIC else AtmosphereStyle.QUIET
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .imePadding(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 1360.dp)
                        ) {
                            when (root.route) {
                                BridgeRoute.HOME_DEVICES -> {
                                        val home by viewModel.homeState.collectAsStateWithLifecycle()
                                        DevicesScreen(
                                            state = home,
                                            onCycleTheme = viewModel::cycleTheme,
                                            onOpenGateway = { viewModel.openGateway(0) },
                                            onOpenGatewayTunnel = { viewModel.openGateway(1) },
                                            onRefresh = { viewModel.refreshDevices() },
                                            onRestartServer = viewModel::restartAdbServer,
                                            onScanMdns = viewModel::scanMdns,
                                            onStartLanScan = viewModel::startLanScan,
                                            onStopLanScan = viewModel::stopLanScan,
                                            onConnectLanBatch = viewModel::connectLanCandidatesBatch,
                                            onConnect = viewModel::connectWireless,
                                            onReconnect = viewModel::reconnectWireless,
                                            onDisconnect = viewModel::disconnectWireless,
                                            onPruneOffline = viewModel::pruneOfflineWireless,
                                            onReconnectAll = viewModel::reconnectAllSavedOrOffline,
                                            onPair = viewModel::pairWireless,
                                            onEnableWireless = viewModel::enableWirelessForDevice,
                                            onSaveAlias = viewModel::saveOrRenameWirelessDevice,
                                            onTogglePin = viewModel::togglePinWirelessDevice,
                                            onRemoveSaved = viewModel::removeSavedWirelessDevice,
                                            onToggleLocalWireless = viewModel::toggleLocalWirelessAdb,
                                            onDismissWirelessResult = viewModel::dismissWirelessResult,
                                            onDismissPairResult = viewModel::dismissPairResult,
                                            onClearDiagnosis = viewModel::clearDiagnosis,
                                            onOpenScrcpy = viewModel::openDeviceScrcpy,
                                            onOpenShell = viewModel::openDeviceShell,
                                            onCopy = viewModel::copyText,
                                            onCheckUpdate = { viewModel.checkForUpdate(manual = true) },
                                            onOpenUpdateDialog = viewModel::openUpdateDialog
                                        )
                                    }

                                    BridgeRoute.DEVICE_SHELL -> {
                                        val shell by viewModel.shellState.collectAsStateWithLifecycle()
                                        DeviceShellScreen(
                                            state = shell,
                                            onBack = viewModel::navigateHome,
                                            onOpenApps = { viewModel.openDeviceApps() },
                                            onOpenFiles = { viewModel.openDeviceFiles() },
                                            onOpenScrcpy = { viewModel.openDeviceScrcpy() },
                                            onEnableTcpip5555 = viewModel::enableTcpip5555InShell,
                                            onDumpUiTree = viewModel::dumpTargetUiTree,
                                            onSendInput = viewModel::sendTargetInput,
                                            onRunShell = viewModel::runTargetShell,
                                            onClearShell = viewModel::clearConsoleOutput,
                                            onAddQuickCommand = viewModel::addCustomQuickCommand,
                                            onRemoveQuickCommand = viewModel::removeCustomQuickCommand,
                                            onFetchLogcat = viewModel::fetchTargetLogcat,
                                            onClearLogcat = viewModel::clearLogcatLines,
                                            onRebootDevice = viewModel::rebootTargetDevice,
                                            onCopy = viewModel::copyText
                                        )
                                    }

                                    BridgeRoute.DEVICE_SCRCPY -> {
                                        val scrcpy by viewModel.scrcpyState.collectAsStateWithLifecycle()
                                        DeviceScrcpyScreen(
                                            state = scrcpy,
                                            onCloseToShell = viewModel::closeScrcpyToShell,
                                            onStartScrcpy = viewModel::startScrcpy,
                                            onStopScrcpy = viewModel::stopScrcpy,
                                            onUpdateScrcpyConfig = viewModel::updateScrcpyConfig,
                                            onSendScrcpyTouch = viewModel::sendScrcpyTouch,
                                            onSendScrcpyKey = viewModel::sendScrcpyKey,
                                            onSendTextOrClipboard = viewModel::sendTextOrClipboard,
                                            onToggleDisplayPower = viewModel::toggleScrcpyDisplayPower,
                                            onRotateDevice = viewModel::rotateScrcpyDevice,
                                            onSystemPanelAction = viewModel::triggerSystemPanel,
                                            onCaptureScreen = viewModel::captureTargetScreen,
                                            onSendInput = viewModel::sendTargetInput,
                                            onInstallApk = viewModel::installApkFromUri,
                                            onRebootDevice = viewModel::rebootTargetDevice
                                        )
                                    }

                                    BridgeRoute.DEVICE_APPS -> {
                                        val apps by viewModel.appsState.collectAsStateWithLifecycle()
                                        DeviceAppsScreen(
                                            state = apps,
                                            onBackToShell = viewModel::closeSubscreenToShell,
                                            onRefreshApps = { viewModel.refreshInstalledApps(silent = false) },
                                            onEnsureIconsLoaded = viewModel::ensureAppIconsLoaded,
                                            onInstallApk = viewModel::installApkFromUri,
                                            onLaunchApp = viewModel::launchInstalledApp,
                                            onUninstallApp = viewModel::uninstallInstalledApp,
                                            onForceStopApp = viewModel::forceStopInstalledApp,
                                            onExtractApkToUri = viewModel::downloadRemoteFileToUri,
                                            onCopy = viewModel::copyText
                                        )
                                    }

                                    BridgeRoute.DEVICE_FILES -> {
                                        val files by viewModel.filesState.collectAsStateWithLifecycle()
                                        DeviceFilesScreen(
                                            state = files,
                                            onBackToShell = viewModel::closeSubscreenToShell,
                                            onOpenDirectory = { viewModel.loadRemoteDirectory(it, silent = true) },
                                            onNavigateParent = viewModel::navigateParentDirectory,
                                            onUploadLocalUri = viewModel::uploadLocalUriToCurrentDir,
                                            onDownloadToUri = viewModel::downloadRemoteFileToUri,
                                            onCreateFolder = viewModel::createRemoteFolder,
                                            onRenameFile = viewModel::renameRemoteFile,
                                            onDeleteFile = viewModel::deleteRemoteFile,
                                            onPreviewFile = viewModel::previewRemoteTextFile,
                                            onDismissPreview = viewModel::dismissFilePreview,
                                            onInstallRemoteApk = viewModel::installRemoteApk,
                                            onCopy = viewModel::copyText
                                        )
                                    }

                                    BridgeRoute.GATEWAY -> {
                                        val gw by viewModel.gatewayState.collectAsStateWithLifecycle()
                                        GatewayScreen(
                                            state = gw,
                                            onBack = viewModel::navigateHome,
                                            onToggleGateway = viewModel::toggleGateway,
                                            onSelfCheck = viewModel::runGatewaySelfCheck,
                                            onUpdatePort = viewModel::updateGatewayPort,
                                            onToggleReadOnly = viewModel::toggleReadOnly,
                                            onTogglePreferRoot = viewModel::togglePreferRoot,
                                            onRotateToken = viewModel::rotateBearerToken,
                                            onCopyEnv = viewModel::copySkillEnvSnippet,
                                            onCopy = viewModel::copyText,
                                            onClearAudit = viewModel::clearAuditLogs,
                                            onSaveQrConfig = viewModel::saveQrProxyConfig,
                                            onRefreshTunnel = { viewModel.refreshQrProxyStatus(silent = false) },
                                            onToggleTunnel = viewModel::toggleQrProxyTunnel,
                                            onCreateMapping = viewModel::createQrProxyMapping,
                                            onToggleMappingEnabled = viewModel::toggleQrProxyMappingEnabled,
                                            onDeleteMapping = viewModel::deleteQrProxyMapping,
                                            onShareMappingP2p = viewModel::shareQrProxyMappingP2p,
                                            onDismissIssuedP2p = viewModel::dismissIssuedP2p,
                                            onToggleLocalWireless = viewModel::toggleLocalWirelessAdb,
                                            onToggleKeepAliveWakeLock = viewModel::toggleKeepAliveWakeLock,
                                            onToggleKeepAliveAutoRecover = viewModel::toggleKeepAliveAutoRecover,
                                            onToggleKeepAliveAutoBoot = viewModel::toggleKeepAliveAutoBoot,
                                            onToggleKeepAliveBoot5555 = viewModel::toggleKeepAliveBoot5555,
                                            onToggleFloatingWindow = viewModel::toggleFloatingWindow,
                                            onToggleFloatingOnlyWhenActive = viewModel::toggleFloatingOnlyWhenActive,
                                            onRequestBatteryOpt = viewModel::requestBatteryOptimizationExemption,
                                            onOpenAutoStartSettings = viewModel::openOemAutoStartSettings,
                                            onApplyRootKeepAlive = viewModel::applyRootKeepAliveExemption
                                        )
                                    }
                            }
                        }

                        if (root.isGlobalBusy) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(2.dp),
                                color = c.tint,
                                trackColor = c.well
                            )
                        }

                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    start = 20.dp,
                                    end = 20.dp,
                                    top = 12.dp,
                                    bottom = if (root.route == BridgeRoute.HOME_DEVICES && !layout.twoColumnHome) 74.dp else 14.dp
                                )
                        ) { data ->
                            Snackbar(
                                snackbarData = data,
                                shape = RoundedCornerShape(14.dp),
                                containerColor = c.ctaBg,
                                contentColor = c.ctaFg
                            )
                        }
                    }

                    AppUpdateDialogHost(viewModel = viewModel)
                }
            }
        }
    }
}

/**
 * Isolated observer for OTA update state so 100ms download progress ticks
 * recompose ONLY the modal dialog and never the root navigation shell.
 */
@Composable
private fun AppUpdateDialogHost(viewModel: BridgeViewModel) {
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    if (updateState.showDialog && updateState.manifest != null) {
        AppUpdateDialog(
            state = updateState,
            onDismiss = viewModel::dismissUpdateDialog,
            onIgnoreVersion = viewModel::ignoreCurrentUpdate,
            onStartDownload = viewModel::startUpdateDownload,
            onCancelDownload = viewModel::cancelUpdateDownload,
            onInstallReady = viewModel::installDownloadedUpdate,
            onOpenInstallSettings = viewModel::openUnknownSourcesSettings
        )
    }
}
