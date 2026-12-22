package com.ghostesp.companion.serial

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.util.SerialInputOutputManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

private const val ACTION_USB_PERMISSION = "com.ghostesp.companion.USB_PERMISSION"

enum class ConnectionState { Disconnected, RequestingPermission, Opening, Connected, Error }

data class DeviceInfo(
    val vendorId: Int,
    val productId: Int,
    val productName: String?,
    val manufacturer: String?,
)

class UsbSerialManager(private val appContext: Context) : SerialInputOutputManager.Listener {

    private val usbManager: UsbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val scope = CoroutineScope(Dispatchers.Default)
    private var port: UsbSerialPort? = null
    private var ioManager: SerialInputOutputManager? = null
    private val executor = Executors.newSingleThreadExecutor()
    private var permissionReceiver: BroadcastReceiver? = null
    private var pendingDriver: UsbSerialDriver? = null

    private val _state = MutableStateFlow(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _device = MutableStateFlow<DeviceInfo?>(null)
    val device: StateFlow<DeviceInfo?> = _device.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val _incoming = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val incoming: SharedFlow<String> = _incoming.asSharedFlow()

    var baudRate: Int = 115200

    fun listDevices(): List<UsbSerialDriver> =
        UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)

    fun connect() {
        val drivers = listDevices()
        val driver = drivers.firstOrNull() ?: run {
            emitError("No USB-serial device found. Plug in your GhostESP board.")
            return
        }
        connect(driver)
    }

    fun connect(driver: UsbSerialDriver) {
        pendingDriver = driver
        val device = driver.device
        _device.value = DeviceInfo(
            vendorId = device.vendorId,
            productId = device.productId,
            productName = runCatching { device.productName }.getOrNull(),
            manufacturer = runCatching { device.manufacturerName }.getOrNull(),
        )
        if (usbManager.hasPermission(device)) {
            openDriver(driver)
        } else {
            requestPermission(device)
        }
    }

    private fun requestPermission(device: UsbDevice) {
        _state.value = ConnectionState.RequestingPermission
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (ACTION_USB_PERMISSION != intent.action) return
                synchronized(this@UsbSerialManager) {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    runCatching { context.unregisterReceiver(this) }
                    permissionReceiver = null
                    if (granted) {
                        pendingDriver?.let { openDriver(it) }
                    } else {
                        emitError("USB permission denied.")
                        _state.value = ConnectionState.Disconnected
                    }
                }
            }
        }
        permissionReceiver = receiver
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_MUTABLE else 0
        val intent = PendingIntent.getBroadcast(appContext, 0, Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName), flags)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(receiver, filter)
        }
        usbManager.requestPermission(device, intent)
    }

    private fun openDriver(driver: UsbSerialDriver) {
        _state.value = ConnectionState.Opening
        val connection = usbManager.openDevice(driver.device) ?: run {
            emitError("Could not open USB device.")
            _state.value = ConnectionState.Error
            return
        }
        val serialPort = driver.ports.firstOrNull() ?: run {
            emitError("Device has no serial ports.")
            _state.value = ConnectionState.Error
            return
        }
        try {
            serialPort.open(connection)
            serialPort.setParameters(baudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            runCatching { serialPort.setDTR(true) }
            runCatching { serialPort.setRTS(true) }
        } catch (t: Throwable) {
            emitError("Open failed: ${t.message}")
            runCatching { serialPort.close() }
            _state.value = ConnectionState.Error
            return
        }
        port = serialPort
        val manager = SerialInputOutputManager(serialPort, this)
        ioManager = manager
        executor.submit(manager)
        _state.value = ConnectionState.Connected
    }

    fun disconnect() {
        ioManager?.listener = null
        ioManager?.stop()
        ioManager = null
        runCatching { port?.close() }
        port = null
        _state.value = ConnectionState.Disconnected
        _device.value = null
    }

    /**
     * Pause the async read pump and hand the raw [UsbSerialPort] to [block]
     * for the duration of a synchronous operation (e.g. the ESP ROM flasher
     * protocol which needs tight write/read pairings). The read pump is
     * resumed on return, whether [block] succeeds or throws.
     *
     * The connection state is NOT changed; the UI stays "Connected" so the
     * screen doesn't blink in and out around a flash.
     */
    fun <R> withExclusivePort(block: (UsbSerialPort) -> R): R {
        val p = port ?: error("Not connected.")
        val mgr = ioManager
        mgr?.listener = null
        mgr?.stop()
        ioManager = null
        try {
            return block(p)
        } finally {
            if (port === p) {
                val resumed = SerialInputOutputManager(p, this)
                ioManager = resumed
                executor.submit(resumed)
            }
        }
    }

    fun setDtrRts(dtr: Boolean, rts: Boolean) {
        val p = port ?: return
        runCatching { p.setDTR(dtr) }
        runCatching { p.setRTS(rts) }
    }

    fun send(line: String) {
        val p = port ?: run {
            emitError("Not connected.")
            return
        }
        val payload = (line + "\r\n").toByteArray(Charsets.UTF_8)
        scope.launch {
            try {
                p.write(payload, 2000)
            } catch (t: Throwable) {
                emitError("Write failed: ${t.message}")
            }
        }
    }

    override fun onNewData(data: ByteArray) {
        val text = String(data, Charsets.UTF_8)
        scope.launch { _incoming.emit(text) }
    }

    override fun onRunError(e: Exception) {
        emitError("Serial run error: ${e.message}")
        disconnect()
    }

    private fun emitError(msg: String) {
        scope.launch { _errors.emit(msg) }
    }
}
