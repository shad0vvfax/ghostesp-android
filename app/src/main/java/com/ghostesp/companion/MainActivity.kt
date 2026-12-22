package com.ghostesp.companion

import android.content.Intent
import android.hardware.usb.UsbManager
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
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            vm.connect()
        }
    }
}
