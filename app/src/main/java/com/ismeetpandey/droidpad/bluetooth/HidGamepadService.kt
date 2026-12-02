package com.ismeetpandey.droidpad.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ismeetpandey.droidpad.R
import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.GamepadState
import com.ismeetpandey.droidpad.hid.HidDescriptors
import com.ismeetpandey.droidpad.hid.HidReportEncoder
import com.ismeetpandey.droidpad.hid.InputMath
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Foreground Android service managing the [BluetoothHidDevice] profile proxy,
 * dynamic SDP profile switching, `GET_REPORT` replies, and thread-safe 9-byte
 * gamepad report dispatch.
 */
@SuppressLint("MissingPermission")
class HidGamepadService : Service() {

    companion object {
        const val ACTION_DISCONNECT = "com.ismeetpandey.droidpad.ACTION_DISCONNECT"
        private const val CHANNEL_ID = "droidpad_hid_channel"
        private const val NOTIFICATION_ID = 1001
        private const val MAIN_ACTIVITY_CLASS = "com.ismeetpandey.droidpad.MainActivity"
        private const val HZ_SAMPLE_INTERVAL_MS = 1000L
    }

    inner class LocalBinder : Binder() {
        fun getService(): HidGamepadService = this@HidGamepadService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val btExecutor = Executors.newSingleThreadExecutor()
    private val listeners = CopyOnWriteArraySet<(HidServiceSnapshot) -> Unit>()

    private val stateLock = Any()
    private val reportLock = Any()
    private val lastReportLock = Any()

    private val stateMachine = HidStateMachine()
    private val reportCounter = AtomicInteger(0)

    private val emptyReportBytes: ByteArray = HidReportEncoder.emptyReport()
    private val txBuffer = ByteArray(HidDescriptors.REPORT_BYTE_LENGTH).also {
        System.arraycopy(emptyReportBytes, 0, it, 0, HidDescriptors.REPORT_BYTE_LENGTH)
    }
    private val lastReportBuffer = ByteArray(HidDescriptors.REPORT_BYTE_LENGTH).also {
        System.arraycopy(emptyReportBytes, 0, it, 0, HidDescriptors.REPORT_BYTE_LENGTH)
    }
    private val getReportBuffer = ByteArray(HidDescriptors.REPORT_BYTE_LENGTH).also {
        System.arraycopy(emptyReportBytes, 0, it, 0, HidDescriptors.REPORT_BYTE_LENGTH)
    }

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var hidProxy: BluetoothHidDevice? = null
    private var activeDevice: BluetoothDevice? = null
    private var isAppRegistered = false
    private var pendingReregister = false
    private var pendingReconnectAddress: String? = null
    private var isForegroundStarted = false
    private var isReceiverRegistered = false

    @Volatile
    private var isDestroyed = false

    @Volatile
    private var currentHz: Int = 0
    private var lastHzSampleNanos: Long = System.nanoTime()

    private val hzTicker = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            val now = System.nanoTime()
            val elapsedNanos = now - lastHzSampleNanos
            lastHzSampleNanos = now
            val count = reportCounter.getAndSet(0)
            val measuredHz = if (elapsedNanos > 0L) {
                ((count * 1_000_000_000.0) / elapsedNanos).roundToInt()
            } else {
                count
            }
            if (measuredHz != currentHz) {
                currentHz = measuredHz
                notifyListeners()
            }
            if (!isDestroyed) {
                mainHandler.postDelayed(this, HZ_SAMPLE_INTERVAL_MS)
            }
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (isDestroyed) return
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED,
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> refreshEnvironmentAndRegister()
            }
        }
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.HID_DEVICE && !isDestroyed) {
                synchronized(stateLock) {
                    hidProxy = proxy as BluetoothHidDevice
                }
                registerHidProfile()
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                synchronized(stateLock) {
                    hidProxy = null
                    activeDevice = null
                    isAppRegistered = false
                    pendingReregister = false
                    pendingReconnectAddress = null
                    stateMachine.onAppUnregistered()
                }
                notifyListeners()
                updateNotification()
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (isDestroyed) return
            var shouldReregister = false
            var reconnectAddr: String? = null

            synchronized(stateLock) {
                isAppRegistered = registered
                if (!registered && pendingReregister) {
                    pendingReregister = false
                    shouldReregister = true
                } else if (registered) {
                    stateMachine.onAppRegistered(true)
                    if (pluggedDevice != null) {
                        activeDevice = pluggedDevice
                        pendingReconnectAddress = null
                        stateMachine.onDeviceConnectionChanged(
                            pluggedDevice.safeName(),
                            pluggedDevice.address,
                            connected = true
                        )
                    } else if (pendingReconnectAddress != null) {
                        reconnectAddr = pendingReconnectAddress
                        pendingReconnectAddress = null
                    }
                    Unit
                } else {
                    activeDevice = null
                    pendingReconnectAddress = null
                    stateMachine.onAppRegistered(false)
                }
                Unit
            }

            if (shouldReregister) {
                mainHandler.post { if (!isDestroyed) registerHidProfile() }
                return
            }

            notifyListeners()
            updateNotification()

            val addr = reconnectAddr
            if (addr != null) {
                mainHandler.post { if (!isDestroyed) connectDevice(addr) }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            if (isDestroyed) return
            synchronized(stateLock) {
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        activeDevice = device
                        stateMachine.onDeviceConnectionChanged(
                            device?.safeName(),
                            device?.address,
                            connected = true
                        )
                    }
                    BluetoothProfile.STATE_CONNECTING -> {
                        stateMachine.onDeviceConnectionChanged(
                            device?.safeName(),
                            device?.address,
                            connected = false,
                            connecting = true
                        )
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (activeDevice?.address == device?.address) {
                            activeDevice = null
                        }
                        stateMachine.onDeviceConnectionChanged(
                            device?.safeName(),
                            device?.address,
                            connected = false
                        )
                    }
                    else -> Unit
                }
            }
            notifyListeners()
            updateNotification()
        }

        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            val proxy: BluetoothHidDevice?
            val target: BluetoothDevice?
            synchronized(stateLock) {
                proxy = hidProxy
                target = device ?: activeDevice
            }
            if (proxy == null || target == null || !hasBluetoothConnectPermission()) return

            val payload = if (id.toInt() == HidDescriptors.REPORT_ID || id.toInt() == 0) {
                synchronized(lastReportLock) {
                    System.arraycopy(lastReportBuffer, 0, getReportBuffer, 0, HidDescriptors.REPORT_BYTE_LENGTH)
                    getReportBuffer
                }
            } else {
                emptyReportBytes
            }

            try {
                proxy.replyReport(target, type, id, payload)
            } catch (_: SecurityException) {
                // Permission revoked mid-callback; ignore safely.
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isDestroyed = false
        createNotificationChannel()
        startForegroundSafely(buildNotification())

        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = bm?.adapter

        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(btReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(btReceiver, filter)
            }
            isReceiverRegistered = true
        } catch (_: RuntimeException) {
            isReceiverRegistered = false
        }

        lastHzSampleNanos = System.nanoTime()
        mainHandler.postDelayed(hzTicker, HZ_SAMPLE_INTERVAL_MS)
        refreshEnvironmentAndRegister()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isForegroundStarted) {
            startForegroundSafely(buildNotification())
        }
        if (intent?.action == ACTION_DISCONNECT) {
            disconnectCurrentDevice()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        isDestroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        if (isReceiverRegistered) {
            runCatching { unregisterReceiver(btReceiver) }
            isReceiverRegistered = false
        }
        val proxyToClose: BluetoothHidDevice?
        synchronized(stateLock) {
            proxyToClose = hidProxy
            hidProxy = null
            activeDevice = null
            isAppRegistered = false
            pendingReregister = false
            pendingReconnectAddress = null
        }
        if (proxyToClose != null) {
            if (hasBluetoothConnectPermission()) {
                try {
                    proxyToClose.unregisterApp()
                } catch (_: SecurityException) {
                    // Guard against permission revocation during teardown.
                }
                try {
                    bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxyToClose)
                } catch (_: SecurityException) {
                    // Guard against permission revocation during teardown.
                }
            }
        }
        btExecutor.shutdownNow()
        listeners.clear()
        super.onDestroy()
    }

    fun addListener(listener: (HidServiceSnapshot) -> Unit) {
        listeners.add(listener)
        listener(getSnapshot())
    }

    fun removeListener(listener: (HidServiceSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    fun getSnapshot(): HidServiceSnapshot = synchronized(stateLock) {
        HidServiceSnapshot(
            state = stateMachine.state,
            activeProfile = stateMachine.activeProfile,
            connectedDeviceName = stateMachine.connectedDeviceName,
            connectedDeviceAddress = stateMachine.connectedDeviceAddress,
            pairedDevices = loadPairedDevicesLocked(),
            reportHz = currentHz,
            errorMessage = stateMachine.errorMessage
        )
    }

    fun refreshEnvironmentAndRegister() {
        if (isDestroyed) return
        val adapter = bluetoothAdapter
        val supported = adapter != null
        val hasPerm = hasRequiredBluetoothPermissions()
        val enabled = if (adapter != null) isAdapterEnabledSafely(adapter) else false

        if (!isForegroundStarted && hasPerm) {
            if (!startForegroundSafely(buildNotification())) {
                runCatching {
                    ContextCompat.startForegroundService(
                        this,
                        Intent(this, HidGamepadService::class.java)
                    )
                }
            }
        }

        val evaluated: HidConnectionState
        val needProxy: Boolean
        val needRegister: Boolean
        synchronized(stateLock) {
            evaluated = stateMachine.evaluateEnvironment(supported, enabled, hasPerm)
            needProxy = hidProxy == null
            needRegister = !isAppRegistered
        }

        notifyListeners()
        updateNotification()

        if (evaluated == HidConnectionState.REGISTERING || evaluated == HidConnectionState.READY) {
            if (needProxy) {
                requestHidProxy(adapter)
            } else if (needRegister) {
                registerHidProfile()
            }
        }
    }

    @JvmOverloads
    fun setProfile(profile: ControllerProfile, reconnectHost: Boolean = false) {
        val proxy: BluetoothHidDevice?
        val wasRegistered: Boolean
        val deviceToDisconnect: BluetoothDevice?

        synchronized(stateLock) {
            if (stateMachine.activeProfile == profile && isAppRegistered) return
            pendingReconnectAddress = if (reconnectHost) activeDevice?.address else null
            stateMachine.onProfileSwapRequested(profile)
            proxy = hidProxy
            wasRegistered = isAppRegistered
            deviceToDisconnect = activeDevice
            if (wasRegistered && proxy != null && hasRequiredBluetoothPermissions()) {
                pendingReregister = true
                activeDevice = null
            }
        }

        notifyListeners()
        updateNotification()

        if (proxy == null || !hasRequiredBluetoothPermissions()) {
            refreshEnvironmentAndRegister()
            return
        }

        if (wasRegistered) {
            if (deviceToDisconnect != null) {
                try {
                    proxy.disconnect(deviceToDisconnect)
                } catch (_: SecurityException) {
                    // Handled by unregister flow / environment refresh.
                }
            }
            val unregisterStarted = try {
                proxy.unregisterApp()
            } catch (_: SecurityException) {
                false
            }
            if (!unregisterStarted) {
                synchronized(stateLock) {
                    pendingReregister = false
                    isAppRegistered = false
                }
                registerHidProfile()
            }
        } else {
            registerHidProfile()
        }
    }

    fun connectDevice(address: String) {
        if (!hasBluetoothConnectPermission()) {
            synchronized(stateLock) {
                stateMachine.evaluateEnvironment(
                    btSupported = bluetoothAdapter != null,
                    btEnabled = isAdapterEnabledSafely(bluetoothAdapter),
                    hasPermissions = false
                )
            }
            notifyListeners()
            updateNotification()
            return
        }

        val proxy: BluetoothHidDevice?
        synchronized(stateLock) {
            proxy = hidProxy
            if (proxy == null) {
                stateMachine.onError("HID proxy not ready")
            }
        }
        if (proxy == null) {
            notifyListeners()
            return
        }

        val target = try {
            bluetoothAdapter?.bondedDevices?.firstOrNull { it.address == address }
        } catch (_: SecurityException) {
            null
        }
        if (target == null) return

        synchronized(stateLock) {
            stateMachine.onConnectRequested(target.safeName(), target.address)
        }
        notifyListeners()
        updateNotification()

        val ok = try {
            proxy.connect(target)
        } catch (_: SecurityException) {
            false
        }
        if (!ok) {
            synchronized(stateLock) {
                stateMachine.onError("Connect failed — pair from host Bluetooth settings first")
            }
            notifyListeners()
            updateNotification()
        }
    }

    fun disconnectCurrentDevice() {
        val proxy: BluetoothHidDevice?
        val target: BluetoothDevice?
        synchronized(stateLock) {
            proxy = hidProxy
            target = activeDevice
        }
        if (proxy == null || target == null) return
        if (!hasBluetoothConnectPermission()) return

        sendEmptyReport()
        try {
            proxy.disconnect(target)
        } catch (_: SecurityException) {
            // Permission revoked; still reset local connection state.
        }
        synchronized(stateLock) {
            if (activeDevice?.address == target.address) {
                activeDevice = null
            }
            stateMachine.onDeviceConnectionChanged(null, null, connected = false)
        }
        notifyListeners()
        updateNotification()
    }

    fun sendGamepadState(state: GamepadState, deadzone: Float) {
        synchronized(reportLock) {
            encodeStateIntoBuffer(state, deadzone, txBuffer)
            dispatchTxBufferLocked()
        }
    }

    fun sendEmptyReport() {
        synchronized(reportLock) {
            System.arraycopy(emptyReportBytes, 0, txBuffer, 0, HidDescriptors.REPORT_BYTE_LENGTH)
            dispatchTxBufferLocked()
        }
    }

    private fun dispatchTxBufferLocked() {
        synchronized(lastReportLock) {
            System.arraycopy(txBuffer, 0, lastReportBuffer, 0, HidDescriptors.REPORT_BYTE_LENGTH)
        }
        val proxy: BluetoothHidDevice?
        val target: BluetoothDevice?
        val canSend: Boolean
        synchronized(stateLock) {
            proxy = hidProxy
            target = activeDevice
            canSend = stateMachine.canSendReports()
        }
        if (proxy == null || target == null || !canSend || !hasBluetoothConnectPermission()) return
        val sent = try {
            proxy.sendReport(target, HidDescriptors.REPORT_ID, txBuffer)
        } catch (_: SecurityException) {
            false
        }
        if (sent) {
            reportCounter.incrementAndGet()
        }
    }

    private fun encodeStateIntoBuffer(state: GamepadState, deadzone: Float, dest: ByteArray) {
        val hat = if (state.hatSwitch in 0..8) state.hatSwitch else HidDescriptors.HAT_NEUTRAL
        dest[0] = (state.buttonsMask and 0xFF).toByte()
        dest[1] = ((state.buttonsMask shr 8) and 0xFF).toByte()
        dest[2] = (hat and 0x0F).toByte()
        encodeAxisPairWithDeadzone(state.leftX, state.leftY, deadzone, dest, 3)
        encodeAxisPairWithDeadzone(state.rightX, state.rightY, deadzone, dest, 5)
        dest[7] = InputMath.floatTriggerToUnsignedByte(state.leftTrigger)
        dest[8] = InputMath.floatTriggerToUnsignedByte(state.rightTrigger)
    }

    private fun encodeAxisPairWithDeadzone(
        rawX: Float,
        rawY: Float,
        deadzone: Float,
        dest: ByteArray,
        offset: Int
    ) {
        if (deadzone <= 0f) {
            dest[offset] = InputMath.floatAxisToSignedByte(rawX)
            dest[offset + 1] = InputMath.floatAxisToSignedByte(rawY)
            return
        }
        val dz = deadzone.coerceIn(0f, 0.9f)
        val mag = hypot(rawX.toDouble(), rawY.toDouble()).toFloat()
        if (mag <= dz || mag <= 1e-6f) {
            dest[offset] = 0
            dest[offset + 1] = 0
            return
        }
        val clampedMag = mag.coerceAtMost(1f)
        val scaledMag = ((clampedMag - dz) / (1f - dz)).coerceIn(0f, 1f)
        val scale = scaledMag / mag
        val nx = (rawX * scale).coerceIn(-1f, 1f)
        val ny = (rawY * scale).coerceIn(-1f, 1f)
        dest[offset] = InputMath.floatAxisToSignedByte(nx)
        dest[offset + 1] = InputMath.floatAxisToSignedByte(ny)
    }

    private fun requestHidProxy(adapter: BluetoothAdapter?) {
        if (adapter == null || !hasRequiredBluetoothPermissions()) return
        val requested = try {
            adapter.getProfileProxy(this, profileListener, BluetoothProfile.HID_DEVICE)
        } catch (_: SecurityException) {
            false
        }
        if (!requested) {
            synchronized(stateLock) {
                stateMachine.onError("Bluetooth HID profile unavailable on this device")
            }
            notifyListeners()
            updateNotification()
        }
    }

    private fun registerHidProfile() {
        val proxy: BluetoothHidDevice?
        val profile: ControllerProfile
        synchronized(stateLock) {
            proxy = hidProxy
            profile = stateMachine.activeProfile
        }
        if (proxy == null || !hasRequiredBluetoothPermissions() || !isAdapterEnabledSafely(bluetoothAdapter)) {
            return
        }

        val sdp = BluetoothHidDeviceAppSdpSettings(
            profile.sdpName,
            profile.sdpDescription,
            profile.sdpProvider,
            BluetoothHidDevice.SUBCLASS2_GAMEPAD,
            HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR
        )
        val qosOut = BluetoothHidDeviceAppQosSettings(
            BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
            800,
            9,
            0,
            11250,
            BluetoothHidDeviceAppQosSettings.MAX
        )
        val started = try {
            proxy.registerApp(sdp, null, qosOut, btExecutor, hidCallback)
        } catch (_: SecurityException) {
            false
        }
        if (!started) {
            synchronized(stateLock) {
                stateMachine.onAppRegistered(false)
            }
            notifyListeners()
            updateNotification()
        }
    }

    private fun loadPairedDevicesLocked(): List<PairedDeviceUi> {
        if (!hasBluetoothConnectPermission()) return emptyList()
        val bonded = try {
            bluetoothAdapter?.bondedDevices
        } catch (_: SecurityException) {
            null
        } ?: return emptyList()

        val activeAddr = activeDevice?.address
        val isConnected = stateMachine.state == HidConnectionState.CONNECTED
        return bonded.map { device ->
            PairedDeviceUi(
                name = device.safeName(),
                address = device.address,
                isConnected = device.address == activeAddr && isConnected
            )
        }.sortedBy { it.name.lowercase() }
    }

    private fun isAdapterEnabledSafely(adapter: BluetoothAdapter?): Boolean {
        if (adapter == null) return false
        return try {
            adapter.isEnabled
        } catch (_: SecurityException) {
            false
        }
    }

    private fun hasRequiredBluetoothPermissions(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val connectOk = ContextCompat.checkSelfPermission(
                this, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
            val advOk = ContextCompat.checkSelfPermission(
                this, Manifest.permission.BLUETOOTH_ADVERTISE
            ) == PackageManager.PERMISSION_GRANTED
            return connectOk && advOk
        }
        return true
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(
                this, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun BluetoothDevice.safeName(): String =
        try {
            name?.takeIf { it.isNotBlank() } ?: address
        } catch (_: SecurityException) {
            address
        }

    private fun notifyListeners() {
        if (isDestroyed || listeners.isEmpty()) return
        val snap = getSnapshot()
        mainHandler.post {
            if (!isDestroyed) {
                listeners.forEach { it(snap) }
            }
        }
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent().setClassName(this, MAIN_ACTIVITY_CLASS)
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, HidGamepadService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val subtitle = synchronized(stateLock) {
            when (stateMachine.state) {
                HidConnectionState.CONNECTED ->
                    "Connected to ${stateMachine.connectedDeviceName} (${stateMachine.activeProfile.displayName})"
                else -> "${stateMachine.state.label} • ${stateMachine.activeProfile.displayName}"
            }
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_gamepad_notify)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(subtitle)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notification_disconnect), disconnectIntent)
            .build()
    }

    private fun updateNotification() {
        if (isDestroyed || !isForegroundStarted) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        runCatching { mgr.notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun startForegroundSafely(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundStarted = true
            true
        } catch (_: SecurityException) {
            isForegroundStarted = false
            stopSelf()
            false
        } catch (_: IllegalStateException) {
            isForegroundStarted = false
            false
        }
    }
}
