package com.ghostesp.companion

import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.ghostesp.companion.ui.MainScreen
import com.ghostesp.companion.ui.theme.GhostTheme
import com.ghostesp.companion.vm.GhostViewModel

class MainActivity : ComponentActivity() {

    private val vm: GhostViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            GhostTheme { MainScreen(vm) }
        }
        maybeAutoConnectFromIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        maybeAutoConnectFromIntent(intent)
    }

    private fun maybeAutoConnectFromIntent(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        // When Android launches the activity via the manifest
        // USB_DEVICE_ATTACHED filter, the intent carries the exact
        // UsbDevice instance that was plugged in AND an implicit USB
        // permission grant for that instance. Opening that specific device
        // skips the "Allow GhostESP to access..." permission dialog that
        // would otherwise appear on top of the "Open GhostESP to handle..."
        // launcher chooser.
        val device: UsbDevice? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
        if (device != null) vm.connect(device) else vm.connect()
    }
}
