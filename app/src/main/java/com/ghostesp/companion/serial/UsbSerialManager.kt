package com.ghostesp.companion.serial

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.Ch34xSerialDriver
import com.hoho.android.usbserial.driver.Cp21xxSerialDriver
import com.hoho.android.usbserial.driver.ProbeTable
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
    private var attachReceiver: BroadcastReceiver? = null
    // When true, USB_DEVICE_ATTACHED is treated as a reconnect trigger for
    // the last known device (e.g. after we flashed firmware and the chip
    // reset its own USB-CDC endpoint). The MainActivity's manifest filter
    // also launches the app on physical replug, so this is the all-paths
    // auto-reconnect.
    private var wantAutoReconnect = true

    init {
        registerAttachReceiver()
    }

    private fun registerAttachReceiver() {
        if (attachReceiver != null) return
        // ATTACHED is handled by MainActivity's manifest intent filter --
        // that path is launched with the implicit permission grant Android
        // gives to the Activity it dispatches the attach to, so it opens
        // without a permission dialog. A duplicate runtime receiver here
        // would fire on the SAME broadcast and show a second system prompt
        // (the activity launcher has the grant, the runtime receiver does
        // not), so we only listen for DETACHED to proactively drop a stale
        // port.
        val filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
                if (_state.value == ConnectionState.Connected) disconnect()
            }
        }
        attachReceiver = receiver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(receiver, filter)
        }
    }

    @Suppress("unused")
    fun setAutoReconnectEnabled(enabled: Boolean) {
        wantAutoReconnect = enabled
    }

    private val _state = MutableStateFlow(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _device = MutableStateFlow<DeviceInfo?>(null)
    val device: StateFlow<DeviceInfo?> = _device.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    // replay = 16 so a late subscriber (e.g. the post-flash liveness probe
    // kicked off right after the chip re-enumerates) can still see the
    // boot banner bytes the firmware printed before the collector attached.
    // Also makes the terminal view restore recent context when the user
    // switches tabs back to Shell.
    private val _incoming = MutableSharedFlow<String>(replay = 16, extraBufferCapacity = 64)
    val incoming: SharedFlow<String> = _incoming.asSharedFlow()

    var baudRate: Int = 115200
        set(value) {
            field = value
            // If a port is already open, re-apply framing immediately so the
            // picker in Terminal takes effect without a reconnect.
            runCatching {
                port?.setParameters(value, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            }
        }

    // WCH ships two different serial-bridge families under the same
    // vendor id (0x1A86), and they need different drivers:
    //   - CH340 / CH341 (incl. the CH340K on the Lonely Binary S3 Gold,
    //     PIDs 0x5512 / 0x5523 / 0x7522 / 0x7523 / 0x7584) use a custom
    //     protocol handled by Ch34xSerialDriver.
    //   - CH343 (incl. the CH343P on the Waveshare C5 kit) and CH9102
    //     variants are standard USB CDC-ACM; they need CdcAcmSerialDriver.
    //
    // PIDs 0x55D2..0x55DB are CH343 / CH9102 range. The library's default
    // table ships some of them routed to Ch34xSerialDriver, which fails
    // at `init #1` ("Expected 0x0 byte, but get 0x8") because the CH343's
    // register map is nothing like the CH340's. Override those PIDs with
    // CdcAcmSerialDriver -- adding a product with the same key overwrites
    // the existing entry.
    private val cdcAcmWchPids =
        intArrayOf(0x55D2, 0x55D3, 0x55D4, 0x55D5, 0x55D7, 0x55D8, 0x55D9, 0x55DA, 0x55DB)

    private val serialProber: UsbSerialProber by lazy {
        val table = UsbSerialProber.getDefaultProbeTable()
        cdcAcmWchPids.forEach { pid ->
            table.addProduct(0x1A86, pid, CdcAcmSerialDriver::class.java)
        }
        UsbSerialProber(table)
    }

    fun listDevices(): List<UsbSerialDriver> {
        val known = serialProber.findAllDrivers(usbManager).toMutableList()
        val knownDevices = known.map { it.device }.toSet()
        // Second pass: force a driver onto any attached USB device the
        // probe tables missed. Modern WCH/CP210x revisions and vendor-
        // specific-class bridges won't match a table entry *or* satisfy
        // CdcAcmSerialDriver.probe(), but they'll still open if we attach
        // the right driver class by VID. We try three attachers in order
        // and keep the first that opens cleanly:
        //   1. VID 0x1A86 or 0x4348 -> Ch34xSerialDriver (any WCH chip)
        //   2. VID 0x10C4 -> Cp21xxSerialDriver (any SiLabs chip)
        //   3. anything -> CdcAcmSerialDriver if probe() accepts
        for (device in usbManager.deviceList.values) {
            if (device in knownDevices) continue
            val forced = buildForcedDriver(device)
            if (forced != null) known += forced
        }
        return known
    }

    private fun buildForcedDriver(device: UsbDevice): UsbSerialDriver? {
        val vid = device.vendorId
        val pid = device.productId
        when (vid) {
            0x1A86, 0x4348 -> {
                // WCH: split by PID. CH343/CH9102 (CDC-ACM) must NOT go to
                // Ch34xSerialDriver -- its init #1 register check fails on
                // them. Ch34xSerialDriver is only right for CH340/CH341.
                val forced = if (pid in cdcAcmWchPids) {
                    runCatching {
                        if (CdcAcmSerialDriver.probe(device)) CdcAcmSerialDriver(device) else null
                    }.getOrNull()
                } else {
                    runCatching { Ch34xSerialDriver(device) }.getOrNull()
                }
                if (forced != null) return forced
            }
            0x10C4 -> runCatching { Cp21xxSerialDriver(device) }.getOrNull()
                ?.let { return it }
        }
        return runCatching {
            if (CdcAcmSerialDriver.probe(device)) CdcAcmSerialDriver(device) else null
        }.getOrNull()
    }

    private fun describeAttachedDevices(): String {
        val devices = usbManager.deviceList.values
        if (devices.isEmpty()) return "none"
        return devices.joinToString(", ") { d ->
            "VID=0x%04X PID=0x%04X %s".format(
                d.vendorId, d.productId,
                runCatching { d.productName }.getOrNull().orEmpty(),
            ).trim()
        }
    }

    // Serialise connect() so the manifest USB_DEVICE_ATTACHED path and the
    // runtime BroadcastReceiver can't both walk the state machine from
    // Disconnected concurrently -- without the lock the state check races
    // and both paths end up requesting permission.
    private val connectLock = Any()

    fun connect() {
        synchronized(connectLock) {
            if (_state.value != ConnectionState.Disconnected &&
                _state.value != ConnectionState.Error) return
            val drivers = listDevices()
            val driver = drivers.firstOrNull() ?: run {
                val attached = describeAttachedDevices()
                emitError("No USB-serial driver matched. Attached: $attached")
                return
            }
            // Flip state inside the lock so a concurrent caller sees us
            // leaving Disconnected before the second check reads _state.
            _state.value = ConnectionState.Opening
            beginConnect(driver)
        }
    }

    fun connect(driver: UsbSerialDriver) {
        synchronized(connectLock) {
            if (_state.value != ConnectionState.Disconnected &&
                _state.value != ConnectionState.Error) return
            _state.value = ConnectionState.Opening
            beginConnect(driver)
        }
    }

    /**
     * Open the exact [UsbDevice] instance from a USB_DEVICE_ATTACHED
     * intent. Android grants our app implicit permission for that specific
     * device instance, so this path avoids the "Allow GhostESP to access..."
     * permission dialog that firing listDevices() + connect() would hit for
     * a freshly-enumerated instance.
     */
    fun connect(device: UsbDevice) {
        synchronized(connectLock) {
            if (_state.value != ConnectionState.Disconnected &&
                _state.value != ConnectionState.Error) return
            // Two-tier resolution: our overlay-augmented prober (default
            // table + CH343/CH9102 WCH PIDs forced to CdcAcmSerialDriver)
            // first, then a raw CdcAcmSerialDriver.probe() as a last
            // resort for any CDC-ACM bridge we don't have a VID/PID entry
            // for. The CH340K on the S3 Gold (VID 0x1A86 PID 0x7522) and
            // the CH343P on the Waveshare C5 kit (PID in 0x55D3..0x55DB)
            // both resolve in tier one.
            val driver = serialProber.probeDevice(device)
                ?: runCatching {
                    if (CdcAcmSerialDriver.probe(device)) CdcAcmSerialDriver(device) else null
                }.getOrNull()
                ?: run {
                    _state.value = ConnectionState.Disconnected
                    connect()
                    return
                }
            _state.value = ConnectionState.Opening
            beginConnect(driver)
        }
    }

    private fun beginConnect(driver: UsbSerialDriver) {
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
            // Skip DTR/RTS on the ESP32-S3 native USB-serial-JTAG peripheral
            // (VID 0x303A). On native USB the ROM-level handler watches DTR/RTS
            // for its download-mode entry sequence; blindly toggling them at
            // open time can nudge the firmware's USB-serial-JTAG state machine
            // in weird ways (observed: OUT endpoint stuck, IN still working).
            // On real UART bridges (CH343/CP210x/FTDI/Prolific) these lines
            // feed the auto-reset circuit and need setting.
            if (driver.device.vendorId != 0x303A) {
                runCatching { serialPort.setDTR(true) }
                runCatching { serialPort.setRTS(true) }
            }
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

    /** Called from the owning ViewModel when it goes away for good. */
    fun shutdown() {
        disconnect()
        attachReceiver?.let { runCatching { appContext.unregisterReceiver(it) } }
        attachReceiver = null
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
