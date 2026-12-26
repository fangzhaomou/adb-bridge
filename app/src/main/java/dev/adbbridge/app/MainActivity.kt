package dev.adbbridge.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import dev.adbbridge.app.ui.AdbBridgeRoot
import dev.adbbridge.app.ui.BridgeViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: BridgeViewModel by viewModels()

    private val requestNotificationPerm = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Foreground service continues gracefully regardless of notification permission */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AdbBridgeRoot(
                viewModel = viewModel,
                onRequestNotificationPermission = ::requestNotificationPermissionIfNeeded
            )
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshKeepAliveStatus()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
