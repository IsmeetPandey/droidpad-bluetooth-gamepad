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
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ismeetpandey.droidpad.R
import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.DiscoveredHost
import com.ismeetpandey.droidpad.hid.GamepadState
import com.ismeetpandey.droidpad.hid.HidDescriptors
import com.ismeetpandey.droidpad.hid.HidInputMode
import com.ismeetpandey.droidpad.hid.HidReportEncoder
import com.ismeetpandey.droidpad.hid.LaunchFlowDecider
import com.ismeetpandey.droidpad.hid.RumbleFeedback
import com.ismeetpandey.droidpad.hid.ServiceStopAction
import com.ismeetpandey.droidpad.hid.BtReportPacer
import com.ismeetpandey.droidpad.hid.CompositeHidMapper
import com.ismeetpandey.droidpad.hid.TransportMode
import com.ismeetpandey.droidpad.hid.WifiXInputProtocol
import com.ismeetpandey.droidpad.ui.PrefsStore
import com.ismeetpandey.droidpad.wifi.RumbleController
import com.ismeetpandey.droidpad.wifi.WifiConnectionState
import com.ismeetpandey.droidpad.wifi.WifiDiscoveryManager
import com.ismeetpandey.droidpad.wifi.WifiXInputStateMachine
import com.ismeetpandey.droidpad.wifi.WifiXInputTransport
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Foreground Android service managing the [BluetoothHidDevice] profile proxy,
 * dynamic SDP profile switching, `GET_REPORT` replies, and thread-safe 9-byte
 * gamepad report dispatch.
 */
@SuppressLint("MissingPermission")
class HidGamepadService : Service() {

    companion object {
        private const val TAG = "HidGamepadService"
        const val ACTION_DISCONNECT = "com.ismeetpandey.droidpad.ACTION_DISCONNECT"
        private const val CHANNEL_ID = "droidpad_hid_channel"
        private const val NOTIFICATION_ID = 1001
        private const val MAIN_ACTIVITY_CLASS = "com.ismeetpandey.droidpad.MainActivity"
        private const val GAMEPAD_ACTIVITY_CLASS = "com.ismeetpandey.droidpad.GamepadActivity"
        private const val HZ_SAMPLE_INTERVAL_MS = 1000L
        private const val BT_KEEPALIVE_INTERVAL_MS = 250L
        private const val PROBE_WINDOW_MS = 4000L
        private const val WIFI_TIMEOUT_MS = 8000L
        private const val PROXY_TIMEOUT_MS = 3000L
        private const val REGISTER_TIMEOUT_MS = 4500L
        private const val CONNECT_TIMEOUT_MS = 6500L
        private const val REREGISTER_TIMEOUT_MS = 2500L
        private const val ASYNC_RENAME_VERIFY_DELAY_MS = 1200L
        private const val FRESH_BT_BOOT_WINDOW_MS = 3200L
        private const val PROXY_RETRY_DELAY_MS = 500L
        private const val COLD_CONNECT_RETRY_DELAY_MS = 450L
        private const val WEDGED_RECOVERY_COOLDOWN_MS = 10_000L
        private const val WEDGED_RECONNECT_DELAY_MS = 280L
        private const val MAX_PROXY_RETRIES = 3
        private const val MAX_REGISTER_RETRIES = 4
    }

    inner class LocalBinder : Binder() {
        fun getService(): HidGamepadService = this@HidGamepadService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val btExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "DroidPad-BtHid").apply { isDaemon = true }
    }
    private val listeners = CopyOnWriteArraySet<(HidServiceSnapshot) -> Unit>()

    private val stateLock = Any()
    private val reportLock = Any()
    private val lastReportLock = Any()

    private var stateMachine = HidStateMachine()
    private val btIdentityMonitor = BtIdentityMonitor()
    private val wifiStateMachine = WifiXInputStateMachine()
    private val reportCounter = AtomicInteger(0)
    private val btConsecutiveSendFailures = AtomicInteger(0)
    private var wedgedRecoveryAttempts = 0
    @Volatile
    private var lastWedgedRecoveryElapsedMs = 0L
    @Volatile
    private var lastDispatchReconcileElapsedMs = 0L
    private var lastNotifiedHudSignature: String = ""
    private val wakeLockGuard = Any()
    private var sessionWakeLock: PowerManager.WakeLock? = null

    private lateinit var prefs: PrefsStore
    private lateinit var wifiDiscovery: WifiDiscoveryManager
    private lateinit var wifiTransport: WifiXInputTransport
    private lateinit var rumbleController: RumbleController

    private var transportMode: TransportMode = TransportMode.BLUETOOTH_HID

    @Volatile
    private var hidInputMode: HidInputMode = HidInputMode.GAMEPAD
    private val compositeMapper = CompositeHidMapper()
    private val keyboardTxBuffer = ByteArray(HidDescriptors.KEYBOARD_REPORT_BYTE_LENGTH)
    private val lastKeyboardBuffer = ByteArray(HidDescriptors.KEYBOARD_REPORT_BYTE_LENGTH)
    private val mouseTxBuffer = ByteArray(HidDescriptors.MOUSE_REPORT_BYTE_LENGTH)
    private val lastMouseBuffer = ByteArray(HidDescriptors.MOUSE_REPORT_BYTE_LENGTH)
    private val consumerTxBuffer = ByteArray(HidDescriptors.CONSUMER_REPORT_BYTE_LENGTH)
    private val lastConsumerBuffer = ByteArray(HidDescriptors.CONSUMER_REPORT_BYTE_LENGTH)
    private var lastCompositeState: GamepadState = GamepadState()
    private var lastCompositeDeadzone: Float = 0.12f
    private var lastCompositeScrollTickElapsedMs: Long = 0L
    private var lastCompositeMouseTickElapsedMs: Long = 0L

    @Volatile
    private var spoofControllerNameEnabled: Boolean = true

    @Volatile
    private var rumbleEnabled: Boolean = true

    @Volatile
    private var lastRumble: RumbleFeedback = RumbleFeedback(0, 0, 0)

    private val emptyReportBytes: ByteArray = HidReportEncoder.emptyReport()
    private val txBuffer = ByteArray(HidDescriptors.REPORT_BYTE_LENGTH).also {
        System.arraycopy(emptyReportBytes, 0, it, 0, HidDescriptors.REPORT_BYTE_LENGTH)
    }
    private val lastReportBuffer = ByteArray(HidDescriptors.REPORT_BYTE_LENGTH).also {
        System.arraycopy(emptyReportBytes, 0, it, 0, HidDescriptors.REPORT_BYTE_LENGTH)
    }

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var hidProxy: BluetoothHidDevice? = null
    private var isProxyRequestInFlight = false
    private var activeDevice: BluetoothDevice? = null
    private var isAppRegistered = false
    private var isRegistering = false
    @Volatile
    private var pendingAutoReEnableAfterOff = false
    @Volatile
    private var pendingAutoReEnableAfterOffUntilMs = 0L
    @Volatile
    private var attemptedAutoCycleOnLaunch = false
    private var pendingReregister = false
    private var desiredProfile: ControllerProfile = ControllerProfile.UNIVERSAL_XBOX
    private var registeredProfile: ControllerProfile? = null
    private var pendingReconnectAddress: String? = null
    private var pendingAutoBtAddress: String? = null
    @Volatile
    private var desiredAutoBtAddress: String? = null
    private var pendingProxyTimeoutFuture: ScheduledFuture<*>? = null
    private var pendingRegisterTimeoutFuture: ScheduledFuture<*>? = null
    private var pendingConnectTimeoutFuture: ScheduledFuture<*>? = null
    private var pendingReregisterTimeoutFuture: ScheduledFuture<*>? = null
    private var pendingRenameVerifyFuture: ScheduledFuture<*>? = null
    private val stateMachineLock = stateLock
    private val serviceStartElapsedMs: Long = SystemClock.elapsedRealtime()
    private val traceLog = ConnectionTraceLog()
    private var proxyRetryCount = 0
    private var registerRetryCount = 0
    private var coldConnectRetryUsed = false
    private var useNullOutQos = true
    private var isReceiverRegistered = false
    private var currentAdapterName: String? = null
    private var isBtNameSpoofed = false
    private var lastKnownBtEnabled = false
    @Volatile
    private var startedWithBtAlreadyOn = false
    private var pendingFreshBtCycleOrBoot = false
    private var freshBtBootUntilElapsedMs: Long = 0L
    private var isTaskRemovedTearDown = false

    @Volatile
    private var suppressAutoReconnect = false

    @Volatile
    private var mainUiVisible = false

    @Volatile
    private var controllerUiVisible = false

    @Volatile
    private var hasBoundClients = false

    @Volatile
    private var isForegroundStarted = false

    @Volatile
    private var isDestroyed = false

    @Volatile
    private var currentHz: Int = 0
    private var lastHzSampleNanos: Long = System.nanoTime()
    @Volatile
    private var lastBtDispatchNanos: Long = 0L

    @Volatile
    private var hasDispatchedBtOnce: Boolean = false
    private val btTrailingFlushRunnable = Runnable {
        if (isDestroyed) return@Runnable
        synchronized(reportLock) {
            dispatchTxBufferLocked(forceFlush = true)
        }
    }

    private val compositeMotionRunnable = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            val modeSnapshot = hidInputMode
            if (modeSnapshot == HidInputMode.GAMEPAD || transportMode != TransportMode.BLUETOOTH_HID) return
            val canSend = synchronized(stateLock) { stateMachine.canSendReports() }
            if (!canSend) return
            val keepRunning: Boolean
            synchronized(reportLock) {
                dispatchCompositeReportsLocked(lastCompositeState, lastCompositeDeadzone, fromTimerTick = true)
                keepRunning = compositeMapper.hasContinuousMotion(modeSnapshot, lastCompositeState, lastCompositeDeadzone)
            }
            if (keepRunning && !isDestroyed) {
                mainHandler.postDelayed(this, 16L)
            }
        }
    }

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
            val nowMs = SystemClock.elapsedRealtime()
            var wifiChanged: Boolean
            var wifiTimedOut: Boolean
            synchronized(stateLock) {
                val prevWifiState = wifiStateMachine.state
                val nextWifiState = wifiStateMachine.onTimeoutCheck(nowMs, timeoutMs = WIFI_TIMEOUT_MS)
                val pruned = wifiStateMachine.pruneStaleHosts(nowMs, staleMs = 10_000L)
                wifiTimedOut = nextWifiState == WifiConnectionState.ERROR &&
                    prevWifiState != WifiConnectionState.ERROR
                wifiChanged = nextWifiState != prevWifiState || pruned
                if (wifiTimedOut) {
                    lastRumble = RumbleFeedback(0, 0, 0)
                }
            }
            if (wifiTimedOut) {
                wifiTransport.disconnect(sendBye = false)
                rumbleController.stop()
            }
            val hudSignature = synchronized(stateLock) {
                "${stateMachine.state}|${stateMachine.connectedDeviceName}|${stateMachine.connectedDeviceAddress}|$transportMode|${wifiStateMachine.state}|${wifiStateMachine.connectedHost?.hostIp}|$hidInputMode|${btIdentityMonitor.health}"
            }
            if (measuredHz != currentHz || wifiChanged || hudSignature != lastNotifiedHudSignature) {
                currentHz = measuredHz
                lastNotifiedHudSignature = hudSignature
                notifyListeners()
                if (wifiChanged) {
                    updateNotification()
                }
            }
            val shouldReconcileBt = synchronized(stateLock) {
                HidStateMachine.shouldReconcileBtTick(
                    transportMode = transportMode,
                    currentState = stateMachine.state,
                    hasProxy = hidProxy != null,
                    pendingReregister = pendingReregister
                )
            }
            if (shouldReconcileBt) {
                runOnBtExecutor { reconcileActiveBtDeviceOnBtExecutor() }
            }
            if (!isDestroyed) {
                mainHandler.postDelayed(this, HZ_SAMPLE_INTERVAL_MS)
            }
        }
    }

    private val boundedProbeStopRunnable = Runnable {
        if (!isDestroyed) {
            stopWifiDiscovery()
        }
    }

    private val btKeepaliveRunnable = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            val shouldSend = synchronized(stateLock) {
                transportMode == TransportMode.BLUETOOTH_HID &&
                    stateMachine.canSendReports() &&
                    activeDevice != null &&
                    hidProxy != null
            }
            if (shouldSend) {
                runOnBtExecutor { sendBtKeepaliveOnBtExecutor() }
            }
            if (!isDestroyed) {
                mainHandler.postDelayed(this, BT_KEEPALIVE_INTERVAL_MS)
            }
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (isDestroyed) return
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    recordTrace("BT_STATE", "action_state=$state")
                    if (state == BluetoothAdapter.STATE_OFF) {
                        startedWithBtAlreadyOn = false
                    }
                    if (state == BluetoothAdapter.STATE_OFF && pendingAutoReEnableAfterOff) {
                        val validWindow = SystemClock.elapsedRealtime() <= pendingAutoReEnableAfterOffUntilMs
                        pendingAutoReEnableAfterOff = false
                        pendingAutoReEnableAfterOffUntilMs = 0L
                        if (validWindow) {
                            synchronized(stateLock) {
                                freshBtBootUntilElapsedMs = SystemClock.elapsedRealtime() + FRESH_BT_BOOT_WINDOW_MS
                            }
                            mainHandler.postDelayed({
                                if (!isDestroyed) {
                                    tryAutoEnableBluetooth()
                                }
                            }, 280L)
                        }
                    } else if (state == BluetoothAdapter.STATE_ON) {
                        pendingAutoReEnableAfterOff = false
                        pendingAutoReEnableAfterOffUntilMs = 0L
                        synchronized(stateLock) {
                            pendingFreshBtCycleOrBoot = true
                            freshBtBootUntilElapsedMs = SystemClock.elapsedRealtime() + FRESH_BT_BOOT_WINDOW_MS
                        }
                    }
                    refreshEnvironmentAndRegister()
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> refreshEnvironmentAndRegister()
                BluetoothAdapter.ACTION_LOCAL_NAME_CHANGED -> {
                    val newName = intent.getStringExtra(BluetoothAdapter.EXTRA_LOCAL_NAME)
                    runOnBtExecutor { onLocalNameChangedOnBtExecutor(newName) }
                }
                BluetoothHidDevice.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    if (synchronized(stateLock) { transportMode == TransportMode.BLUETOOTH_HID }) {
                        syncConnectionStateNow()
                    }
                }
            }
        }
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            if (isDestroyed) {
                try {
                    bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy)
                } catch (_: SecurityException) {
                    // Permission revoked before teardown; ignore safely.
                }
                return
            }
            synchronized(stateLock) {
                cancelPendingProxyTimeoutLocked()
                isProxyRequestInFlight = false
                proxyRetryCount = 0
                registerRetryCount = 0
                hidProxy = proxy as BluetoothHidDevice
            }
            recordTrace("PROXY", "HID service connected")
            runOnBtExecutor { registerHidProfileOnBtExecutor() }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                synchronized(stateLock) {
                    cancelPendingProxyTimeoutLocked()
                    cancelPendingRegisterTimeoutLocked()
                    cancelPendingConnectTimeoutLocked()
                    isProxyRequestInFlight = false
                    proxyRetryCount = 0
                    registerRetryCount = 0
                    hidProxy = null
                    activeDevice = null
                    isAppRegistered = false
                    isRegistering = false
                    pendingReregister = false
                    cancelPendingReregisterTimeoutLocked()
                    cancelPendingRenameVerifyLocked()
                    registeredProfile = null
                    pendingReconnectAddress = null
                    pendingAutoBtAddress = null
                    resetLastReportBuffer()
                    stateMachine.onAppUnregistered()
                }
                resetTxBufferOutsideStateLock()
                notifyListeners()
                updateNotification()
                mainHandler.postDelayed({
                    if (!isDestroyed) refreshEnvironmentAndRegister()
                }, 300L)
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (isDestroyed) return
            recordTrace("HID_STATUS", "onAppStatusChanged(registered=$registered, plugged=${pluggedDevice?.address ?: "none"})")
            var shouldReregister = false
            var shouldUnregisterForMismatch = false
            var reconnectAddr: String? = null
            var proxyForMismatch: BluetoothHidDevice? = null

            val resolvedPlugged = if (registered && pluggedDevice == null) {
                findConnectedHidDeviceOnProxy()
            } else {
                pluggedDevice
            }

            synchronized(stateLock) {
                val wasRegistering = isRegistering
                cancelPendingRegisterTimeoutLocked()
                isRegistering = false
                isAppRegistered = registered

                if (!registered && pendingReregister) {
                    pendingReregister = false
                    cancelPendingReregisterTimeoutLocked()
                    cancelPendingRenameVerifyLocked()
                    registeredProfile = null
                    activeDevice = null
                    resetLastReportBuffer()
                    shouldReregister = true
                } else if (registered) {
                    registerRetryCount = 0
                    val adapter = bluetoothAdapter
                    val envValid = adapter != null &&
                        isAdapterEnabledSafely(adapter) &&
                        hasRequiredBluetoothPermissions()
                    if (!envValid) {
                        cancelPendingReregisterTimeoutLocked()
                        stateMachine.evaluateEnvironment(
                            btSupported = adapter != null,
                            btEnabled = isAdapterEnabledSafely(adapter),
                            hasPermissions = hasRequiredBluetoothPermissions()
                        )
                    } else if (pendingReregister) {
                        proxyForMismatch = hidProxy
                        shouldUnregisterForMismatch = true
                        schedulePendingReregisterTimeoutLocked()
                    } else if (registeredProfile != null && registeredProfile != desiredProfile) {
                        pendingReregister = true
                        activeDevice = null
                        resetLastReportBuffer()
                        proxyForMismatch = hidProxy
                        shouldUnregisterForMismatch = true
                        schedulePendingReregisterTimeoutLocked()
                    } else {
                        cancelPendingReregisterTimeoutLocked()
                        stateMachine.onAppRegistered(true)
                        val observedName = safeGetAdapterName(adapter) ?: currentAdapterName
                        currentAdapterName = observedName
                        isBtNameSpoofed = ControllerProfile.isSpoofedBtName(observedName)
                        val identityHealth = btIdentityMonitor.onEnvironmentUpdated(
                            btEnabled = true,
                            hasPermission = true,
                            isBluetoothMode = transportMode == TransportMode.BLUETOOTH_HID,
                            spoofEnabled = spoofControllerNameEnabled,
                            expectedName = desiredProfile.btDeviceName,
                            observedName = observedName,
                            isAppRegistered = true
                        )
                        if (identityHealth == BtIdentityHealth.VERIFIED_CONTROLLER &&
                            transportMode == TransportMode.BLUETOOTH_HID &&
                            spoofControllerNameEnabled
                        ) {
                            prefs.lastVerifiedBtSpoofName = desiredProfile.btDeviceName
                        }
                        if (resolvedPlugged != null) {
                            startedWithBtAlreadyOn = false
                            activeDevice = resolvedPlugged
                            pendingReconnectAddress = null
                            pendingAutoBtAddress = null
                            desiredAutoBtAddress = null
                            btConsecutiveSendFailures.set(0)
                            if (::prefs.isInitialized && !resolvedPlugged.address.isNullOrBlank()) {
                                prefs.lastBtAddress = resolvedPlugged.address
                            }
                            btIdentityMonitor.consumePendingReconnectIfReady(true)
                            stateMachine.onDeviceConnectionChanged(
                                resolvedPlugged.safeName(),
                                resolvedPlugged.address,
                                connected = true
                            )
                        } else if (isAutoBtReconnectAllowedLocked()) {
                            reconnectAddr = resolveAutoReconnectAfterVerifiedLocked()
                        } else if (pendingAutoBtAddress != null && suppressAutoReconnect) {
                            pendingAutoBtAddress = null
                        }
                    }
                } else {
                    cancelPendingReregisterTimeoutLocked()
                    cancelPendingConnectTimeoutLocked()
                    activeDevice = null
                    registeredProfile = null
                    pendingReconnectAddress = null
                    pendingAutoBtAddress = null
                    resetLastReportBuffer()
                    val adapter = bluetoothAdapter
                    val envValid = adapter != null &&
                        isAdapterEnabledSafely(adapter) &&
                        hasRequiredBluetoothPermissions()
                    if (wasRegistering && envValid) {
                        stateMachine.onAppRegistered(false)
                    } else {
                        stateMachine.onAppUnregistered()
                        if (envValid && !isDestroyed) {
                            shouldReregister = true
                        }
                    }
                }
                Unit
            }

            if (shouldUnregisterForMismatch) {
                val proxy = proxyForMismatch
                val unregisterStarted = if (proxy != null && hasRequiredBluetoothPermissions()) {
                    try {
                        proxy.unregisterApp()
                    } catch (_: SecurityException) {
                        false
                    }
                } else {
                    false
                }
                if (!unregisterStarted) {
                    synchronized(stateLock) {
                        cancelPendingReregisterTimeoutLocked()
                        pendingReregister = false
                        isAppRegistered = false
                        isRegistering = false
                        registeredProfile = null
                    }
                    registerHidProfileOnBtExecutor()
                }
                return
            }

            if (shouldReregister) {
                registerHidProfileOnBtExecutor()
                return
            }

            val connectedHandshakeDevice = synchronized(stateLock) {
                if (stateMachine.canSendReports()) activeDevice else null
            }
            val connectedProxy = synchronized(stateLock) { hidProxy }
            if (connectedProxy != null && connectedHandshakeDevice != null && resolvedPlugged != null) {
                sendNeutralReportToDevice(connectedProxy, connectedHandshakeDevice)
            }

            notifyListeners()
            updateNotification()

            val addr = reconnectAddr
            if (addr != null) {
                connectDeviceOnBtExecutor(addr)
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            if (isDestroyed) return
            recordTrace("OS_CONN", "device=${device?.safeName() ?: "unknown"} state=$state")
            var changed = false
            var handshakeTarget: BluetoothDevice? = null
            var handshakeProxy: BluetoothHidDevice? = null
            var rejectTarget: BluetoothDevice? = null
            var rejectProxy: BluetoothHidDevice? = null
            synchronized(stateLock) {
                val isGated = stateMachine.state == HidConnectionState.UNSUPPORTED ||
                    stateMachine.state == HidConnectionState.PERMISSION_REQUIRED ||
                    stateMachine.state == HidConnectionState.BT_DISABLED

                if (transportMode != TransportMode.BLUETOOTH_HID) {
                    if (state == BluetoothProfile.STATE_CONNECTED && device != null) {
                        rejectTarget = device
                        rejectProxy = hidProxy
                    }
                    val devAddr = device?.address
                    if (devAddr == null || devAddr == activeDevice?.address) {
                        activeDevice = null
                        btConsecutiveSendFailures.set(0)
                        resetLastReportBuffer()
                    }
                } else if (!HidStateMachine.shouldAcceptConnectionCallback(
                        transportMode = transportMode,
                        pendingReregister = pendingReregister,
                        isGated = isGated
                    )
                ) {
                    if (state == BluetoothProfile.STATE_DISCONNECTED) {
                        val devAddr = device?.address
                        if (devAddr == null || devAddr == activeDevice?.address) {
                            activeDevice = null
                            btConsecutiveSendFailures.set(0)
                            resetLastReportBuffer()
                            changed = true
                        }
                    }
                } else {
                    when (state) {
                        BluetoothProfile.STATE_CONNECTED -> {
                            val devAddr = device?.address
                            val pendingAddr = stateMachine.connectedDeviceAddress
                            val staleConnectingMismatch =
                                stateMachine.state == HidConnectionState.CONNECTING &&
                                    pendingAddr != null &&
                                    devAddr != null &&
                                    devAddr != pendingAddr
                            if (!staleConnectingMismatch) {
                                if (device != null) {
                                    promoteConnectedDeviceLocked(device)
                                } else {
                                    startedWithBtAlreadyOn = false
                                    cancelPendingConnectTimeoutLocked()
                                    cancelPendingRegisterTimeoutLocked()
                                    isRegistering = false
                                    isAppRegistered = true
                                    if (registeredProfile == null) {
                                        registeredProfile = desiredProfile
                                    }
                                    stateMachine.onAppRegistered(true)
                                    hasDispatchedBtOnce = false
                                    wedgedRecoveryAttempts = 0
                                    pendingReconnectAddress = null
                                    pendingAutoBtAddress = null
                                    desiredAutoBtAddress = null
                                    btConsecutiveSendFailures.set(0)
                                    stateMachine.onDeviceConnectionChanged(null, devAddr, connected = true)
                                }
                                handshakeTarget = device
                                handshakeProxy = hidProxy
                                changed = true
                            }
                        }
                        BluetoothProfile.STATE_CONNECTING -> {
                            val devAddr = device?.address
                            val currentAddr = activeDevice?.address ?: stateMachine.connectedDeviceAddress
                            if (currentAddr == null || devAddr == null || devAddr == currentAddr) {
                                stateMachine.onDeviceConnectionChanged(
                                    device?.safeName(),
                                    devAddr,
                                    connected = false,
                                    connecting = true
                                )
                                if (devAddr != null && !isDestroyed) {
                                    schedulePendingConnectTimeoutLocked(devAddr)
                                }
                                changed = true
                            }
                        }
                        BluetoothProfile.STATE_DISCONNECTED -> {
                            val devAddr = device?.address
                            val activeAddr = activeDevice?.address
                            val smAddr = stateMachine.connectedDeviceAddress
                            val wasConnecting = stateMachine.state == HidConnectionState.CONNECTING
                            val matchesTarget =
                                devAddr == null || devAddr == activeAddr || devAddr == smAddr
                            var coldRetryAddr: String? = null
                            if (matchesTarget) {
                                cancelPendingConnectTimeoutLocked()
                                hasDispatchedBtOnce = false
                                activeDevice = null
                                resetLastReportBuffer()
                                if (wasConnecting &&
                                    !coldConnectRetryUsed &&
                                    !suppressAutoReconnect &&
                                    devAddr != null &&
                                    isAppRegistered &&
                                    !pendingReregister &&
                                    transportMode == TransportMode.BLUETOOTH_HID
                                ) {
                                    coldConnectRetryUsed = true
                                    coldRetryAddr = devAddr
                                }
                                stateMachine.onDeviceConnectionChanged(
                                    device?.safeName(),
                                    devAddr,
                                    connected = false
                                )
                                changed = true
                            }
                            if (coldRetryAddr != null && !isDestroyed) {
                                val retryTarget = coldRetryAddr!!
                                try {
                                    btExecutor.schedule({
                                        if (!isDestroyed && hasBluetoothConnectPermission()) {
                                            connectDeviceOnBtExecutor(retryTarget)
                                        }
                                    }, COLD_CONNECT_RETRY_DELAY_MS, TimeUnit.MILLISECONDS)
                                } catch (_: RejectedExecutionException) {
                                    // Service shutting down.
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                Unit
            }
            val targetReject = rejectTarget
            val proxyReject = rejectProxy
            if (targetReject != null && proxyReject != null && hasBluetoothConnectPermission()) {
                runCatching { proxyReject.disconnect(targetReject) }
            }
            val targetHandshake = handshakeTarget
            val proxyHandshake = handshakeProxy
            if (targetHandshake != null && proxyHandshake != null) {
                sendNeutralReportToDevice(proxyHandshake, targetHandshake)
            }
            if (changed) {
                notifyListeners()
                updateNotification()
            }
        }

        override fun onVirtualCableUnplug(device: BluetoothDevice?) {
            if (isDestroyed) return
            var changed = false
            synchronized(stateLock) {
                val devAddr = device?.address
                val matchesTarget = devAddr == null ||
                    devAddr == activeDevice?.address ||
                    devAddr == stateMachine.connectedDeviceAddress
                if (matchesTarget) {
                    activeDevice = null
                    btConsecutiveSendFailures.set(0)
                    resetLastReportBuffer()
                    stateMachine.onDeviceConnectionChanged(
                        device?.safeName(),
                        devAddr,
                        connected = false
                    )
                    changed = true
                }
            }
            if (changed) {
                notifyListeners()
                updateNotification()
            }
        }

        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            if (isDestroyed) return
            val proxy: BluetoothHidDevice?
            val target: BluetoothDevice?
            synchronized(stateLock) {
                proxy = hidProxy
                target = device ?: activeDevice
            }
            if (proxy == null || target == null || !hasBluetoothConnectPermission()) return

            if (type != BluetoothHidDevice.REPORT_TYPE_INPUT) {
                reportErrorSafely(proxy, target, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ)
                return
            }

            val reportId = id.toInt() and 0xFF
            val expectedLen = HidDescriptors.inputReportLengthForId(reportId)
            if (expectedLen == null) {
                reportErrorSafely(proxy, target, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
                return
            }

            val copyLen = if (bufferSize in 1 until expectedLen) {
                bufferSize
            } else {
                expectedLen
            }
            val payload = synchronized(lastReportLock) {
                when (reportId) {
                    HidDescriptors.REPORT_ID_KEYBOARD -> lastKeyboardBuffer.copyOf(copyLen)
                    HidDescriptors.REPORT_ID_MOUSE -> lastMouseBuffer.copyOf(copyLen)
                    HidDescriptors.REPORT_ID_CONSUMER -> lastConsumerBuffer.copyOf(copyLen)
                    else -> lastReportBuffer.copyOf(copyLen)
                }
            }

            val replyId = HidStateMachine.resolveGetReportReplyId(id)
            try {
                proxy.replyReport(target, type, replyId, payload)
            } catch (_: SecurityException) {
                // Permission revoked mid-callback; ignore safely.
            }
        }

        override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
            if (isDestroyed) return
            val proxy: BluetoothHidDevice?
            val target: BluetoothDevice?
            synchronized(stateLock) {
                proxy = hidProxy
                target = device ?: activeDevice
            }
            if (proxy == null || target == null || !hasBluetoothConnectPermission()) return
            val reportId = id.toInt() and 0xFF
            if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT && reportId == HidDescriptors.REPORT_ID_KEYBOARD) {
                reportErrorSafely(proxy, target, BluetoothHidDevice.ERROR_RSP_SUCCESS)
                return
            }
            reportErrorSafely(proxy, target, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ)
        }

        override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) {
            if (isDestroyed || !hasBluetoothConnectPermission()) return
            val proxy: BluetoothHidDevice?
            val target: BluetoothDevice?
            synchronized(stateLock) {
                proxy = hidProxy
                target = device ?: activeDevice
            }
            if (proxy != null && target != null) {
                sendNeutralReportToDevice(proxy, target)
            }
        }

        private fun reportErrorSafely(
            proxy: BluetoothHidDevice,
            target: BluetoothDevice,
            errorCode: Byte
        ) {
            try {
                proxy.reportError(target, errorCode)
            } catch (_: SecurityException) {
                // Permission revoked mid-callback; ignore safely.
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isDestroyed = false
        isTaskRemovedTearDown = false
        prefs = PrefsStore(this)
        spoofControllerNameEnabled = prefs.spoofControllerNameEnabled
        synchronized(stateLock) {
            transportMode = prefs.transportMode
            hidInputMode = prefs.hidInputMode
            desiredProfile = prefs.effectiveProfile()
            rumbleEnabled = prefs.rumbleEnabled
            stateMachine = HidStateMachine(desiredProfile)
        }
        rumbleController = RumbleController(this)
        wifiDiscovery = WifiDiscoveryManager(
            context = this,
            onHostDiscovered = { host ->
                if (!isDestroyed) {
                    synchronized(stateLock) {
                        wifiStateMachine.onHostDiscovered(host, SystemClock.elapsedRealtime())
                    }
                    notifyListeners()
                }
            },
            onError = { msg ->
                if (!isDestroyed) {
                    val changed = synchronized(stateLock) {
                        if (wifiStateMachine.connectedHost == null) {
                            wifiStateMachine.onError(msg)
                            true
                        } else {
                            false
                        }
                    }
                    if (changed) {
                        notifyListeners()
                        updateNotification()
                    }
                }
            }
        )
        wifiTransport = WifiXInputTransport(
            context = this,
            onRumbleReceived = { rumble ->
                if (!isDestroyed) {
                    val transitioned: Boolean
                    var rumbleChanged = false
                    val shouldVibrate: Boolean
                    synchronized(stateLock) {
                        val prev = wifiStateMachine.state
                        val next = wifiStateMachine.onAckReceived(SystemClock.elapsedRealtime())
                        transitioned = next != prev
                        shouldVibrate = transportMode == TransportMode.WIFI_XINPUT &&
                            wifiStateMachine.canSendReports()
                        if (lastRumble != rumble) {
                            lastRumble = rumble
                            rumbleChanged = true
                        }
                    }
                    if (shouldVibrate) {
                        rumbleController.applyRumble(rumble, rumbleEnabled)
                    } else {
                        rumbleController.stop()
                    }
                    if (transitioned) {
                        notifyListeners()
                        updateNotification()
                    } else if (rumbleChanged) {
                        notifyListeners()
                    }
                }
            },
            onPacketSent = {
                val isWifiConnected = synchronized(stateLock) {
                    transportMode == TransportMode.WIFI_XINPUT && wifiStateMachine.isConnectedForTelemetry()
                }
                if (isWifiConnected) {
                    reportCounter.incrementAndGet()
                }
            },
            onError = { msg ->
                if (!isDestroyed) {
                    synchronized(stateLock) {
                        lastRumble = RumbleFeedback(0, 0, 0)
                        wifiStateMachine.onError(msg)
                    }
                    wifiTransport.disconnect(sendBye = false)
                    rumbleController.stop()
                    notifyListeners()
                    updateNotification()
                }
            }
        )

        createNotificationChannel()
        if (hasServiceForegroundPermission()) {
            startForegroundSafely(buildNotification())
        }

        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = bm?.adapter
        synchronized(stateLock) {
            lastKnownBtEnabled = isAdapterEnabledSafely(bluetoothAdapter)
            startedWithBtAlreadyOn = lastKnownBtEnabled
            pendingFreshBtCycleOrBoot = !lastKnownBtEnabled
        }

        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_LOCAL_NAME_CHANGED)
            addAction(BluetoothHidDevice.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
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
        mainHandler.postDelayed(btKeepaliveRunnable, BT_KEEPALIVE_INTERVAL_MS)
        runOnBtExecutor {
            val mode = synchronized(stateLock) { transportMode }
            if (mode != TransportMode.BLUETOOTH_HID || !spoofControllerNameEnabled) {
                if (!prefs.savedOriginalBtName.isNullOrBlank()) {
                    restoreOriginalBtNameOnBtExecutor()
                } else {
                    refreshTrackedAdapterNameOnBtExecutor()
                }
            } else {
                refreshTrackedAdapterNameOnBtExecutor()
            }
        }
        refreshEnvironmentAndRegister()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasServiceForegroundPermission()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!isForegroundStarted && !startForegroundSafely(buildNotification())) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_DISCONNECT) {
            suppressAutoReconnect = true
            synchronized(stateLock) {
                pendingAutoBtAddress = null
            }
            stopWifiDiscovery()
            disconnectWifiHost()
            if (!hasBoundClients || !isAnyActivityVisible()) {
                runOnBtExecutor {
                    disconnectCurrentDeviceOnBtExecutor()
                    mainHandler.post {
                        if (!isDestroyed &&
                            (!hasBoundClients || !isAnyActivityVisible()) &&
                            !hasActiveTransportConnection() &&
                            !isDiscoveryActive()
                        ) {
                            stopForegroundAndSelf()
                        }
                    }
                }
            } else {
                disconnectCurrentDevice()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        hasBoundClients = true
        return binder
    }

    override fun onRebind(intent: Intent?) {
        hasBoundClients = true
        super.onRebind(intent)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        hasBoundClients = false
        stopForegroundNotificationIfIdle()
        return true
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        isTaskRemovedTearDown = true
        pendingAutoReEnableAfterOff = false
        pendingAutoReEnableAfterOffUntilMs = 0L
        synchronized(stateLock) {
            pendingAutoBtAddress = null
            desiredAutoBtAddress = null
            proxyRetryCount = 0
            cancelPendingProxyTimeoutLocked()
            cancelPendingRegisterTimeoutLocked()
            cancelPendingReregisterTimeoutLocked()
            cancelPendingConnectTimeoutLocked()
            cancelPendingRenameVerifyLocked()
        }
        mainHandler.removeCallbacks(boundedProbeStopRunnable)
        mainHandler.removeCallbacks(btKeepaliveRunnable)
        mainHandler.removeCallbacks(btTrailingFlushRunnable)
        mainHandler.removeCallbacks(compositeMotionRunnable)
        if (::wifiDiscovery.isInitialized) {
            wifiDiscovery.stop()
        }
        releaseSessionWakeLock()
        if (::wifiTransport.isInitialized) {
            wifiTransport.disconnect(sendBye = true)
        }
        if (::rumbleController.isInitialized) {
            rumbleController.stop()
        }
        if (hasBluetoothConnectPermission() && !btExecutor.isShutdown) {
            runCatching {
                btExecutor.submit {
                    disconnectCurrentDeviceOnBtExecutor()
                    val proxy = synchronized(stateLock) { hidProxy }
                    if (proxy != null && hasBluetoothConnectPermission()) {
                        runCatching { proxy.unregisterApp() }
                    }
                    restoreOriginalBtNameOnBtExecutor(allowWhenDestroyed = true)
                    disableBluetoothIfSupportedOnTeardown()
                }.get(350L, TimeUnit.MILLISECONDS)
            }
        }
        btExecutor.shutdownNow()
        stopForegroundAndSelf()
        super.onTaskRemoved(rootIntent)
    }

    /**
     * Disconnects active host, unregisters the HID SDP profile, restores the original
     * Bluetooth adapter name, and disables Bluetooth radio on Android versions where the
     * OS permits non-system apps to toggle the adapter (Android 9–12).
     * Returns true if Bluetooth radio was turned off, or false if left on (e.g. Android 13+ restriction).
     */
    @Suppress("DEPRECATION")
    fun tryAutoEnableBluetooth(): Boolean {
        if (isDestroyed || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return false
        val adapter = bluetoothAdapter ?: return false
        if (!hasBluetoothConnectPermission()) return false
        if (isAdapterEnabledSafely(adapter)) return true
        return runCatching { adapter.enable() }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    fun tryAutoCycleBluetooth(): Boolean {
        if (isDestroyed || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return false
        val adapter = bluetoothAdapter ?: return false
        if (!hasBluetoothConnectPermission()) return false
        if (!isAdapterEnabledSafely(adapter)) {
            return runCatching { adapter.enable() }.getOrDefault(false)
        }
        pendingAutoReEnableAfterOff = true
        pendingAutoReEnableAfterOffUntilMs = SystemClock.elapsedRealtime() + 4500L
        val started = runCatching { adapter.disable() }.getOrDefault(false)
        if (!started) {
            pendingAutoReEnableAfterOff = false
            pendingAutoReEnableAfterOffUntilMs = 0L
        }
        return started
    }

    @Suppress("DEPRECATION")
    private fun disableBluetoothIfSupportedOnTeardown(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return false
        val adapter = bluetoothAdapter ?: return false
        if (!hasBluetoothConnectPermission() || !isAdapterEnabledSafely(adapter)) return false
        return runCatching { adapter.disable() }.getOrDefault(false)
    }

    fun exitAndRestoreBluetooth(disableBluetooth: Boolean = true, onComplete: ((btTurnedOff: Boolean) -> Unit)? = null) {
        suppressAutoReconnect = true
        pendingAutoReEnableAfterOff = false
        pendingAutoReEnableAfterOffUntilMs = 0L
        synchronized(stateLock) {
            pendingAutoBtAddress = null
            pendingReconnectAddress = null
        }
        stopWifiDiscovery()
        disconnectWifiHost()
        if (hasBluetoothConnectPermission() && !btExecutor.isShutdown) {
            btExecutor.execute {
                disconnectCurrentDeviceOnBtExecutor()
                val proxy = synchronized(stateLock) { hidProxy }
                if (proxy != null && hasBluetoothConnectPermission()) {
                    runCatching { proxy.unregisterApp() }
                }
                restoreOriginalBtNameOnBtExecutor(allowWhenDestroyed = true)
                val turnedOff = if (disableBluetooth) disableBluetoothIfSupportedOnTeardown() else false
                mainHandler.post {
                    stopForegroundAndSelf()
                    onComplete?.invoke(turnedOff)
                }
            }
        } else {
            stopForegroundAndSelf()
            onComplete?.invoke(false)
        }
    }

    override fun onDestroy() {
        isDestroyed = true
        pendingAutoReEnableAfterOff = false
        pendingAutoReEnableAfterOffUntilMs = 0L
        mainHandler.removeCallbacksAndMessages(null)
        if (::wifiDiscovery.isInitialized) {
            wifiDiscovery.stop()
        }
        releaseSessionWakeLock()
        if (::wifiTransport.isInitialized) {
            wifiTransport.disconnect(sendBye = true)
        }
        if (::rumbleController.isInitialized) {
            rumbleController.stop()
        }
        if (isReceiverRegistered) {
            runCatching { unregisterReceiver(btReceiver) }
            isReceiverRegistered = false
        }
        val proxyToClose: BluetoothHidDevice?
        synchronized(stateLock) {
            proxyToClose = hidProxy
            hidProxy = null
            isProxyRequestInFlight = false
            activeDevice = null
            isAppRegistered = false
            isRegistering = false
            pendingReregister = false
            cancelPendingProxyTimeoutLocked()
            cancelPendingRegisterTimeoutLocked()
            cancelPendingReregisterTimeoutLocked()
            cancelPendingConnectTimeoutLocked()
            cancelPendingRenameVerifyLocked()
            registeredProfile = null
            pendingReconnectAddress = null
            pendingAutoBtAddress = null
            resetLastReportBuffer()
        }
        if (proxyToClose != null) {
            if (hasBluetoothConnectPermission()) {
                try {
                    proxyToClose.unregisterApp()
                } catch (_: SecurityException) {
                    // Guard against permission revocation during teardown.
                }
            }
            closeProxyQuietly(bluetoothAdapter, proxyToClose)
        }
        val shouldRestoreNameOnDestroy = synchronized(stateLock) {
            btIdentityMonitor.health != BtIdentityHealth.AWAITING_BT_ON &&
                (isTaskRemovedTearDown || !isAnyActivityVisible())
        }
        if (::prefs.isInitialized &&
            shouldRestoreNameOnDestroy &&
            !prefs.savedOriginalBtName.isNullOrBlank() &&
            hasBluetoothConnectPermission() &&
            !btExecutor.isShutdown
        ) {
            runCatching {
                btExecutor.submit { restoreOriginalBtNameOnBtExecutor(allowWhenDestroyed = true) }
                    .get(150L, TimeUnit.MILLISECONDS)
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
        val paired = loadPairedDevicesLocked()
        val activeError = if (transportMode == TransportMode.WIFI_XINPUT) {
            wifiStateMachine.errorMessage
        } else {
            stateMachine.errorMessage
        }
        HidServiceSnapshot(
            state = stateMachine.state,
            activeProfile = stateMachine.activeProfile,
            connectedDeviceName = stateMachine.connectedDeviceName,
            connectedDeviceAddress = stateMachine.connectedDeviceAddress,
            pairedDevices = paired,
            reportHz = currentHz,
            errorMessage = activeError,
            transportMode = transportMode,
            hidInputMode = hidInputMode,
            wifiState = wifiStateMachine.state,
            discoveredWifiHosts = wifiStateMachine.discoveredHosts,
            connectedWifiHost = wifiStateMachine.connectedHost,
            lastRumble = lastRumble,
            activeBtAdapterName = currentAdapterName,
            btNameSpoofed = isBtNameSpoofed,
            btIdentityHealth = btIdentityMonitor.health,
            wasBtAlreadyOnAtLaunch = startedWithBtAlreadyOn,
            diagnosticsReport = traceLog.formatReport(
                versionName = runCatching {
                    packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
                }.getOrDefault("unknown"),
                sdkInt = Build.VERSION.SDK_INT,
                transportMode = transportMode,
                hidState = stateMachine.state,
                identityHealth = btIdentityMonitor.health,
                adapterName = currentAdapterName,
                bondedCount = paired.size,
                nullQos = useNullOutQos,
                lastError = activeError
            )
        )
    }

    private fun recordTrace(tag: String, message: String) {
        traceLog.record(tag, message, (SystemClock.elapsedRealtime() - serviceStartElapsedMs).coerceAtLeast(0L))
    }

    private fun isAnyActivityVisible(): Boolean = mainUiVisible || controllerUiVisible

    fun setMainUiVisible(visible: Boolean) {
        if (mainUiVisible == visible) return
        mainUiVisible = visible
        updateNotification()
    }

    fun setControllerUiVisible(visible: Boolean) {
        if (controllerUiVisible == visible) return
        controllerUiVisible = visible
        updateNotification()
    }

    fun clearSuppressAutoReconnect() {
        suppressAutoReconnect = false
    }

    fun hasActiveTransportConnection(): Boolean = synchronized(stateLock) {
        val btActive = stateMachine.state == HidConnectionState.CONNECTED ||
            stateMachine.state == HidConnectionState.CONNECTING
        val wifiActive = wifiStateMachine.state == WifiConnectionState.CONNECTED ||
            wifiStateMachine.state == WifiConnectionState.CONNECTING
        btActive || wifiActive
    }

    private fun isDiscoveryActive(): Boolean = synchronized(stateLock) {
        wifiStateMachine.state == WifiConnectionState.DISCOVERING
    }

    fun isAlive(): Boolean = !isDestroyed

    fun stopForegroundNotificationIfIdle() {
        if (isDestroyed) return
        val action = synchronized(stateLock) {
            val keepAliveForCycle = btIdentityMonitor.health == BtIdentityHealth.AWAITING_BT_ON
            if (keepAliveForCycle) {
                pendingAutoBtAddress = null
            }
            LaunchFlowDecider.decideIdleStopAction(
                keepAliveForCycle = keepAliveForCycle,
                hasBoundClients = hasBoundClients,
                isAnyActivityVisible = isAnyActivityVisible(),
                hasActiveConnection = hasActiveTransportConnection(),
                isDiscoveryActive = isDiscoveryActive()
            )
        }
        when (action) {
            ServiceStopAction.NONE -> Unit
            ServiceStopAction.DEMOTE_NOTIFICATION_ONLY -> demoteForegroundNotificationOnly()
            ServiceStopAction.STOP_FOREGROUND_AND_SELF -> stopForegroundAndSelf()
        }
    }

    /**
     * Consolidates gameplay session sync into one idempotent entry point, clearing
     * transient minimize/disconnect auto-reconnect latches before resuming play.
     */
    fun resumeSessionForGameplay(
        mode: TransportMode,
        profile: ControllerProfile,
        rumble: Boolean,
        spoofEnabled: Boolean,
        uiVisible: Boolean,
        shouldAutoConnect: Boolean,
        lastBtAddress: String?,
        lastWifiIp: String?,
        lastWifiPort: Int,
        lastWifiName: String?
    ) {
        if (isDestroyed) return
        suppressAutoReconnect = false
        setControllerUiVisible(uiVisible)
        setTransportMode(mode)
        setProfile(profile)
        setRumbleEnabled(rumble)
        if (this.spoofControllerNameEnabled != spoofEnabled) {
            setSpoofControllerNameEnabled(spoofEnabled)
        }
        refreshEnvironmentAndRegister()
        if (shouldAutoConnect) {
            autoConnectIfNeeded(
                lastBtAddress = lastBtAddress,
                lastWifiIp = lastWifiIp,
                lastWifiPort = lastWifiPort,
                lastWifiName = lastWifiName
            )
        }
    }

    fun testHapticAndRumble() {
        if (isDestroyed || !::rumbleController.isInitialized) return
        rumbleController.applyRumble(
            RumbleFeedback(largeMotor = 220, smallMotor = 180, seq = 0),
            enabled = true
        )
    }

    fun setTransportMode(mode: TransportMode) {
        if (isDestroyed) return
        val previousMode = synchronized(stateLock) {
            val prev = transportMode
            if (prev == mode) return
            pendingAutoBtAddress = null
            prev
        }
        // Cleanly tear down the outgoing transport before activating the incoming one.
        if (previousMode == TransportMode.WIFI_XINPUT) {
            disconnectWifiOnIo()
            if (::rumbleController.isInitialized) {
                rumbleController.stop()
            }
        } else {
            val proxy = synchronized(stateLock) { hidProxy }
            val active = synchronized(stateLock) { activeDevice }
            if (proxy != null && active != null) {
                sendNeutralReportToDevice(proxy, active)
            }
            synchronized(reportLock) {
                System.arraycopy(emptyReportBytes, 0, txBuffer, 0, HidDescriptors.REPORT_BYTE_LENGTH)
                dispatchTxBufferLocked()
            }
            disconnectCurrentDevice(suppressReconnect = false)
        }
        synchronized(stateLock) {
            transportMode = mode
            if (mode == TransportMode.WIFI_XINPUT) {
                pendingAutoReEnableAfterOff = false
                pendingAutoReEnableAfterOffUntilMs = 0L
                cancelPendingRenameVerifyLocked()
                btIdentityMonitor.onEnvironmentUpdated(
                    btEnabled = isAdapterEnabledSafely(bluetoothAdapter),
                    hasPermission = hasRequiredBluetoothPermissions(),
                    isBluetoothMode = false,
                    spoofEnabled = spoofControllerNameEnabled,
                    expectedName = desiredProfile.btDeviceName,
                    observedName = currentAdapterName,
                    isAppRegistered = isAppRegistered
                )
            }
        }
        if (!isForegroundStarted && hasServiceForegroundPermission()) {
            startForegroundSafely(buildNotification())
        }
        runOnBtExecutor {
            if (mode == TransportMode.WIFI_XINPUT) {
                restoreOriginalBtNameOnBtExecutor()
            } else {
                applyControllerBtIdentityOnBtExecutor()
            }
        }
        reportCounter.set(0)
        currentHz = 0
        notifyListeners()
        updateNotification()
    }

    fun setSpoofControllerNameEnabled(enabled: Boolean) {
        spoofControllerNameEnabled = enabled
        if (isDestroyed) return
        if (!enabled) {
            synchronized(stateLock) {
                cancelPendingRenameVerifyLocked()
                btIdentityMonitor.onEnvironmentUpdated(
                    btEnabled = isAdapterEnabledSafely(bluetoothAdapter),
                    hasPermission = hasRequiredBluetoothPermissions(),
                    isBluetoothMode = transportMode == TransportMode.BLUETOOTH_HID,
                    spoofEnabled = false,
                    expectedName = desiredProfile.btDeviceName,
                    observedName = currentAdapterName,
                    isAppRegistered = isAppRegistered
                )
            }
            notifyListeners()
        }
        runOnBtExecutor {
            if (enabled) {
                applyControllerBtIdentityOnBtExecutor()
            } else {
                restoreOriginalBtNameOnBtExecutor()
            }
        }
    }

    fun ensureControllerBtIdentityApplied() {
        if (isDestroyed || btExecutor.isShutdown) return
        runCatching {
            btExecutor.submit { applyControllerBtIdentityOnBtExecutor() }
                .get(200L, TimeUnit.MILLISECONDS)
        }
    }

    /**
     * Cleanly tears down active sessions and clears stale verification before an explicit
     * app restart so a new controller identity registers from a clean state.
     */
    fun prepareForIdentityRestart() {
        suppressAutoReconnect = true
        pendingAutoReEnableAfterOff = false
        pendingAutoReEnableAfterOffUntilMs = 0L
        mainHandler.removeCallbacks(boundedProbeStopRunnable)
        mainHandler.removeCallbacks(btKeepaliveRunnable)
        mainHandler.removeCallbacks(btTrailingFlushRunnable)
        mainHandler.removeCallbacks(compositeMotionRunnable)
        if (::prefs.isInitialized) {
            prefs.lastVerifiedBtSpoofName = null
        }
        synchronized(stateLock) {
            pendingReconnectAddress = null
            pendingAutoBtAddress = null
            desiredAutoBtAddress = null
            proxyRetryCount = 0
            cancelPendingReregisterTimeoutLocked()
            cancelPendingConnectTimeoutLocked()
            cancelPendingRenameVerifyLocked()
        }
        if (::wifiDiscovery.isInitialized) {
            wifiDiscovery.stop()
        }
        releaseSessionWakeLock()
        if (::wifiTransport.isInitialized) {
            wifiTransport.disconnect(sendBye = true)
        }
        if (::rumbleController.isInitialized) {
            rumbleController.stop()
        }
        if (hasBluetoothConnectPermission() && !btExecutor.isShutdown) {
            runCatching {
                btExecutor.submit {
                    disconnectCurrentDeviceOnBtExecutor()
                    val proxy = synchronized(stateLock) { hidProxy }
                    if (proxy != null) {
                        runCatching { proxy.unregisterApp() }
                    }
                    restoreOriginalBtNameOnBtExecutor(allowWhenDestroyed = true)
                }.get(250L, TimeUnit.MILLISECONDS)
            }
        }
        stopForegroundAndSelf()
    }

    private fun disconnectWifiOnIo() {
        mainHandler.removeCallbacks(boundedProbeStopRunnable)
        if (::wifiDiscovery.isInitialized) {
            wifiDiscovery.stop()
        }
        releaseSessionWakeLock()
        if (::wifiTransport.isInitialized) {
            wifiTransport.disconnect(sendBye = true)
        }
        if (::rumbleController.isInitialized) {
            rumbleController.stop()
        }
        synchronized(stateLock) {
            lastRumble = RumbleFeedback(0, 0, 0)
            wifiStateMachine.onDisconnectRequested()
        }
    }

    fun startWifiDiscovery() {
        if (isDestroyed) return
        if (!hasWifiPermission()) {
            synchronized(stateLock) {
                wifiStateMachine.onError("Wi-Fi network permission unavailable")
            }
            notifyListeners()
            updateNotification()
            return
        }
        mainHandler.removeCallbacks(boundedProbeStopRunnable)
        synchronized(stateLock) {
            wifiStateMachine.onDiscoveryStarted()
        }
        wifiDiscovery.start()
        wifiDiscovery.probeNow()
        notifyListeners()
        updateNotification()
    }

    fun stopWifiDiscovery() {
        if (isDestroyed) return
        mainHandler.removeCallbacks(boundedProbeStopRunnable)
        if (::wifiDiscovery.isInitialized) {
            wifiDiscovery.stop()
        }
        synchronized(stateLock) {
            wifiStateMachine.onDiscoveryStopped()
        }
        notifyListeners()
        updateNotification()
    }

    fun probeWifiHosts() {
        if (isDestroyed) return
        if (!hasWifiPermission()) return
        startWifiDiscovery()
        mainHandler.postDelayed(boundedProbeStopRunnable, PROBE_WINDOW_MS)
    }

    fun scanWifiReceivers() {
        probeWifiHosts()
    }

    fun connectWifiHost(host: DiscoveredHost) {
        if (isDestroyed) return
        suppressAutoReconnect = false
        if (!hasWifiPermission()) {
            synchronized(stateLock) {
                wifiStateMachine.onError("Wi-Fi network permission unavailable")
            }
            notifyListeners()
            updateNotification()
            return
        }
        mainHandler.removeCallbacks(boundedProbeStopRunnable)
        if (::wifiDiscovery.isInitialized) {
            wifiDiscovery.stop()
        }
        synchronized(stateLock) {
            wifiStateMachine.onDiscoveryStopped()
            lastRumble = RumbleFeedback(0, 0, 0)
            wifiStateMachine.onConnectRequested(host, SystemClock.elapsedRealtime())
        }
        rumbleController.stop()
        wifiTransport.connect(host)
        notifyListeners()
        updateNotification()
    }

    @JvmOverloads
    fun connectWifiManual(ip: String, port: Int = WifiXInputProtocol.DEFAULT_DATA_PORT) {
        if (isDestroyed) return
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty() || port !in 1..65535) {
            synchronized(stateLock) {
                wifiStateMachine.onError("Enter a valid PC IP address and port (1–65535)")
            }
            notifyListeners()
            updateNotification()
            return
        }
        connectWifiHost(DiscoveredHost(pcName = cleanIp, hostIp = cleanIp, udpPort = port))
    }

    @JvmOverloads
    fun connectWifi(ip: String, port: Int = WifiXInputProtocol.DEFAULT_DATA_PORT) {
        connectWifiManual(ip, port)
    }

    fun disconnectWifiHost() {
        if (isDestroyed) return
        suppressAutoReconnect = true
        if (::wifiTransport.isInitialized) {
            wifiTransport.disconnect(sendBye = true)
        }
        if (::rumbleController.isInitialized) {
            rumbleController.stop()
        }
        synchronized(stateLock) {
            lastRumble = RumbleFeedback(0, 0, 0)
            wifiStateMachine.onDisconnectRequested()
        }
        notifyListeners()
        updateNotification()
    }

    fun setRumbleEnabled(enabled: Boolean) {
        rumbleEnabled = enabled
        if (!enabled && ::rumbleController.isInitialized) {
            rumbleController.stop()
        }
    }

    fun autoConnectIfNeeded(
        lastBtAddress: String?,
        lastWifiIp: String?,
        lastWifiPort: Int,
        lastWifiName: String?
    ) {
        if (isDestroyed || suppressAutoReconnect) return
        val mode = synchronized(stateLock) { transportMode }
        if (mode == TransportMode.WIFI_XINPUT) {
            val wifiCanSend = synchronized(stateLock) { wifiStateMachine.canSendReports() }
            if (!wifiCanSend) {
                if (!lastWifiIp.isNullOrBlank()) {
                    val host = DiscoveredHost(
                        pcName = lastWifiName?.takeIf { it.isNotBlank() } ?: lastWifiIp,
                        hostIp = lastWifiIp.trim(),
                        udpPort = lastWifiPort.coerceIn(1, 65535)
                    )
                    connectWifiHost(host)
                } else if (controllerUiVisible) {
                    startWifiDiscovery()
                } else {
                    probeWifiHosts()
                }
            }
        } else {
            if (lastBtAddress.isNullOrBlank()) return
            var connectNow = false
            synchronized(stateLock) {
                if (!suppressAutoReconnect &&
                    transportMode == TransportMode.BLUETOOTH_HID &&
                    stateMachine.state != HidConnectionState.CONNECTED &&
                    stateMachine.state != HidConnectionState.CONNECTING
                ) {
                    desiredAutoBtAddress = lastBtAddress
                    pendingAutoBtAddress = lastBtAddress
                    if (stateMachine.state == HidConnectionState.READY &&
                        isAutoBtReconnectAllowedLocked() &&
                        findBondedDevice(lastBtAddress) != null
                    ) {
                        pendingAutoBtAddress = null
                        desiredAutoBtAddress = null
                        btIdentityMonitor.consumePendingReconnectIfReady(true)
                        connectNow = true
                    }
                }
            }
            if (connectNow) {
                connectDevice(lastBtAddress)
            }
        }
    }

    @JvmOverloads
    fun refreshEnvironmentAndRegister(clearError: Boolean = false) {
        if (isDestroyed) return
        val adapter = bluetoothAdapter
        val supported = adapter != null
        val hasPerm = hasRequiredBluetoothPermissions()
        val enabled = if (adapter != null) isAdapterEnabledSafely(adapter) else false

        if (!isForegroundStarted && hasServiceForegroundPermission()) {
            startForegroundSafely(buildNotification())
        }

        val evaluated: HidConnectionState
        var proxyToClose: BluetoothHidDevice? = null
        synchronized(stateLock) {
            if (!enabled) {
                lastKnownBtEnabled = false
                pendingFreshBtCycleOrBoot = true
                freshBtBootUntilElapsedMs = 0L
            } else if (!lastKnownBtEnabled) {
                lastKnownBtEnabled = true
                pendingFreshBtCycleOrBoot = true
                freshBtBootUntilElapsedMs = SystemClock.elapsedRealtime() + FRESH_BT_BOOT_WINDOW_MS
            }
            evaluated = stateMachine.evaluateEnvironment(supported, enabled, hasPerm, clearError = clearError)
            if (evaluated == HidConnectionState.UNSUPPORTED ||
                evaluated == HidConnectionState.PERMISSION_REQUIRED ||
                evaluated == HidConnectionState.BT_DISABLED
            ) {
                proxyToClose = hidProxy
                hidProxy = null
                isProxyRequestInFlight = false
                proxyRetryCount = 0
                activeDevice = null
                isAppRegistered = false
                isRegistering = false
                pendingReregister = false
                cancelPendingProxyTimeoutLocked()
                cancelPendingRegisterTimeoutLocked()
                cancelPendingConnectTimeoutLocked()
                cancelPendingReregisterTimeoutLocked()
                cancelPendingRenameVerifyLocked()
                registeredProfile = null
                pendingReconnectAddress = null
                pendingAutoBtAddress = desiredAutoBtAddress
                currentAdapterName = null
                isBtNameSpoofed = false
                resetLastReportBuffer()
            }
            val healthNow = btIdentityMonitor.onEnvironmentUpdated(
                btEnabled = enabled,
                hasPermission = hasPerm,
                isBluetoothMode = transportMode == TransportMode.BLUETOOTH_HID,
                spoofEnabled = spoofControllerNameEnabled,
                expectedName = desiredProfile.btDeviceName,
                observedName = currentAdapterName,
                isAppRegistered = isAppRegistered
            )
            healthNow
        }.let { healthNow ->
            closeProxyQuietly(adapter, proxyToClose)
            if (healthNow == BtIdentityHealth.NEEDS_BT_CYCLE &&
                !attemptedAutoCycleOnLaunch &&
                synchronized(stateLock) { transportMode == TransportMode.BLUETOOTH_HID }
            ) {
                attemptedAutoCycleOnLaunch = true
                tryAutoCycleBluetooth()
            }
        }

        notifyListeners()
        updateNotification()

        if (evaluated == HidConnectionState.REGISTERING ||
            evaluated == HidConnectionState.READY ||
            evaluated == HidConnectionState.CONNECTED
        ) {
            runOnBtExecutor {
                val needProxy: Boolean
                val needRegister: Boolean
                val hasProxy: Boolean
                val shouldReconcile: Boolean
                synchronized(stateLock) {
                    if (isDestroyed) return@runOnBtExecutor
                    val envValid = bluetoothAdapter != null &&
                        isAdapterEnabledSafely(bluetoothAdapter) &&
                        hasRequiredBluetoothPermissions()
                    if (!envValid) return@runOnBtExecutor
                    needProxy = hidProxy == null && !isProxyRequestInFlight
                    needRegister = hidProxy != null && !isAppRegistered && !isRegistering && !pendingReregister
                    hasProxy = hidProxy != null
                    shouldReconcile = hidProxy != null &&
                        (isAppRegistered || stateMachine.state == HidConnectionState.REGISTERING) &&
                        !pendingReregister
                    if (needProxy) {
                        isProxyRequestInFlight = true
                    }
                }
                if (needProxy) {
                    requestHidProxy(adapter)
                } else if (needRegister) {
                    registerHidProfileOnBtExecutor()
                } else if (hasProxy) {
                    if (shouldReconcile) {
                        reconcileActiveBtDeviceOnBtExecutor()
                    }
                    applyControllerBtIdentityOnBtExecutor()
                }
            }
        }
    }

    @JvmOverloads
    fun setProfile(profile: ControllerProfile, reconnectHost: Boolean = false) {
        if (isDestroyed) return
        if (reconnectHost) {
            suppressAutoReconnect = false
        }
        synchronized(stateLock) {
            desiredProfile = profile
            val profileChanged = HidStateMachine.shouldSwapProfile(stateMachine.activeProfile, profile)
            if (!profileChanged && (isAppRegistered || isRegistering || pendingReregister)) {
                return
            }
            val reconnectTarget = activeDevice?.address ?: if (stateMachine.state == HidConnectionState.CONNECTING) {
                stateMachine.connectedDeviceAddress
            } else {
                null
            }
            if (reconnectHost && reconnectTarget != null) {
                pendingReconnectAddress = reconnectTarget
            } else if (profileChanged && !reconnectHost && !pendingReregister) {
                pendingReconnectAddress = null
            }
            if (profileChanged) {
                stateMachine.onProfileSwapRequested(profile)
            }
            Unit
        }

        notifyListeners()
        updateNotification()

        runOnBtExecutor {
            val proxy: BluetoothHidDevice?
            val shouldUnregister: Boolean
            val shouldRegisterNow: Boolean
            val deviceToDisconnect: BluetoothDevice?

            synchronized(stateLock) {
                if (isDestroyed) return@runOnBtExecutor
                val envValid = bluetoothAdapter != null &&
                    isAdapterEnabledSafely(bluetoothAdapter) &&
                    hasRequiredBluetoothPermissions()
                proxy = hidProxy
                when {
                    proxy == null || !envValid -> {
                        shouldUnregister = false
                        shouldRegisterNow = false
                        deviceToDisconnect = null
                    }
                    pendingReregister -> {
                        shouldUnregister = false
                        shouldRegisterNow = false
                        deviceToDisconnect = null
                    }
                    isAppRegistered -> {
                        pendingReregister = true
                        schedulePendingReregisterTimeoutLocked()
                        deviceToDisconnect = activeDevice
                        activeDevice = null
                        resetLastReportBuffer()
                        shouldUnregister = true
                        shouldRegisterNow = false
                    }
                    isRegistering -> {
                        shouldUnregister = false
                        shouldRegisterNow = false
                        deviceToDisconnect = null
                    }
                    else -> {
                        shouldUnregister = false
                        shouldRegisterNow = true
                        deviceToDisconnect = null
                    }
                }
            }

            if (proxy == null || !hasRequiredBluetoothPermissions() || !isAdapterEnabledSafely(bluetoothAdapter)) {
                refreshEnvironmentAndRegister()
                return@runOnBtExecutor
            }

            if (shouldUnregister) {
                if (deviceToDisconnect != null) {
                    sendNeutralReportToDevice(proxy, deviceToDisconnect)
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
                        cancelPendingReregisterTimeoutLocked()
                        pendingReregister = false
                        isAppRegistered = false
                        isRegistering = false
                        registeredProfile = null
                    }
                    registerHidProfileOnBtExecutor()
                }
            } else if (shouldRegisterNow) {
                registerHidProfileOnBtExecutor()
            }
        }
    }

    fun connectDevice(address: String) {
        if (isDestroyed) return
        suppressAutoReconnect = false
        synchronized(stateLock) {
            coldConnectRetryUsed = false
        }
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
        runOnBtExecutor { connectDeviceOnBtExecutor(address) }
    }

    private fun connectDeviceOnBtExecutor(address: String, allowRetryInConnecting: Boolean = false) {
        if (isDestroyed) return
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

        val target = findBondedDevice(address)
        val proxy: BluetoothHidDevice?
        val previousDevice: BluetoothDevice?
        val wasPreviouslyConnected: Boolean
        var alreadyConnectedOnOs = false

        synchronized(stateLock) {
            pendingAutoBtAddress = null
            val currentState = stateMachine.state
            val currentAddr = activeDevice?.address ?: stateMachine.connectedDeviceAddress
            if (currentAddr == address &&
                (currentState == HidConnectionState.CONNECTED ||
                    (currentState == HidConnectionState.CONNECTING && !allowRetryInConnecting))
            ) {
                return
            }

            if (!isAppRegistered || pendingReregister) {
                pendingAutoBtAddress = address
                desiredAutoBtAddress = address
                Log.d(
                    TAG,
                    "Queuing connectDevice($address): app registering (registered=$isAppRegistered, pendingReregister=$pendingReregister)"
                )
                return
            }

            proxy = hidProxy
            if (proxy == null) {
                pendingAutoBtAddress = address
                desiredAutoBtAddress = address
                Log.d(TAG, "Queuing connectDevice($address): HID proxy not ready")
                return
            }

            if (target == null) {
                desiredAutoBtAddress = null
                if (::prefs.isInitialized && prefs.lastBtAddress == address) {
                    prefs.lastBtAddress = null
                }
                stateMachine.onConnectFailedPreservingReady(
                    "Device not paired — tap Discoverable and pair from laptop"
                )
                previousDevice = null
                wasPreviouslyConnected = false
            } else {
                previousDevice = activeDevice?.takeIf { it.address != address }
                    ?: if (currentState == HidConnectionState.CONNECTING &&
                        stateMachine.connectedDeviceAddress != null &&
                        stateMachine.connectedDeviceAddress != address
                    ) {
                        findBondedDevice(stateMachine.connectedDeviceAddress!!)
                    } else {
                        null
                    }
                wasPreviouslyConnected = activeDevice != null && stateMachine.canSendReports()
                if (previousDevice != null) {
                    activeDevice = null
                    resetLastReportBuffer()
                }
                val preOsState = runCatching {
                    proxy.getConnectionState(target)
                }.getOrDefault(BluetoothProfile.STATE_DISCONNECTED)
                if (HidStateMachine.shouldPromoteAlreadyConnectedOnConnect(preOsState)) {
                    promoteConnectedDeviceLocked(target)
                    alreadyConnectedOnOs = true
                } else {
                    stateMachine.onConnectRequested(target.safeName(), target.address)
                }
            }
        }

        if (alreadyConnectedOnOs && target != null && proxy != null) {
            if (previousDevice != null) {
                if (wasPreviouslyConnected) {
                    sendNeutralReportToDevice(proxy, previousDevice)
                }
                runCatching { proxy.disconnect(previousDevice) }
            }
            sendNeutralReportToDevice(proxy, target)
            notifyListeners()
            updateNotification()
            return
        }

        if (target == null) {
            notifyListeners()
            updateNotification()
            return
        }

        if (previousDevice != null) {
            if (wasPreviouslyConnected) {
                sendNeutralReportToDevice(proxy!!, previousDevice)
            }
            try {
                proxy!!.disconnect(previousDevice)
            } catch (_: SecurityException) {
                // Proceed with target connection attempt.
            }
        }

        notifyListeners()
        updateNotification()

        val ok = try {
            proxy!!.connect(target)
        } catch (_: SecurityException) {
            false
        }
        recordTrace("CONN", "proxy.connect(${target.safeName()}) -> $ok")
        if (ok) {
            synchronized(stateLock) {
                if (stateMachine.state == HidConnectionState.CONNECTING &&
                    stateMachine.connectedDeviceAddress == target.address
                ) {
                    schedulePendingConnectTimeoutLocked(target.address)
                }
            }
        } else {
            val postOsState = runCatching {
                proxy!!.getConnectionState(target)
            }.getOrDefault(BluetoothProfile.STATE_DISCONNECTED)
            if (HidStateMachine.shouldPromoteAlreadyConnectedOnConnect(postOsState)) {
                synchronized(stateLock) {
                    promoteConnectedDeviceLocked(target)
                }
                sendNeutralReportToDevice(proxy!!, target)
                notifyListeners()
                updateNotification()
                return
            }
            val shouldColdRetry = synchronized(stateLock) {
                val retry = stateMachine.state == HidConnectionState.CONNECTING &&
                    stateMachine.connectedDeviceAddress == target.address &&
                    BtAutoPipeline.shouldRetryColdConnect(
                        proxyConnectOk = false,
                        inFreshBootWindow = isWithinFreshBtBootWindowLocked(),
                        retryAlreadyUsed = coldConnectRetryUsed
                    )
                if (retry) {
                    coldConnectRetryUsed = true
                }
                retry
            }
            if (shouldColdRetry) {
                recordTrace("CONN", "scheduling ${COLD_CONNECT_RETRY_DELAY_MS}ms cold-boot connect retry")
                try {
                    btExecutor.schedule({
                        if (!isDestroyed) connectDeviceOnBtExecutor(target.address, allowRetryInConnecting = true)
                    }, COLD_CONNECT_RETRY_DELAY_MS, TimeUnit.MILLISECONDS)
                } catch (_: RejectedExecutionException) {
                    // Fallback below if executor is shutting down
                }
                return
            }
            synchronized(stateLock) {
                cancelPendingConnectTimeoutLocked()
                if (stateMachine.state == HidConnectionState.CONNECTING &&
                    stateMachine.connectedDeviceAddress == target.address
                ) {
                    stateMachine.onConnectFailedPreservingReady(
                        "Connect failed — tap Discoverable and re-pair from host Bluetooth"
                    )
                }
            }
            notifyListeners()
            updateNotification()
        }
    }

    @JvmOverloads
    fun disconnectCurrentDevice(suppressReconnect: Boolean = true) {
        if (isDestroyed) return
        if (suppressReconnect) {
            suppressAutoReconnect = true
        }
        synchronized(stateLock) {
            pendingAutoBtAddress = null
            desiredAutoBtAddress = null
        }
        runOnBtExecutor { disconnectCurrentDeviceOnBtExecutor() }
    }

    private fun disconnectCurrentDeviceOnBtExecutor() {
        if (isDestroyed || !hasBluetoothConnectPermission()) return

        val proxy: BluetoothHidDevice?
        val target: BluetoothDevice?
        val wasConnected: Boolean
        val shouldResetState: Boolean

        synchronized(stateLock) {
            pendingAutoBtAddress = null
            desiredAutoBtAddress = null
            cancelPendingConnectTimeoutLocked()
            proxy = hidProxy
            val connectingAddr = if (stateMachine.state == HidConnectionState.CONNECTING) {
                stateMachine.connectedDeviceAddress
            } else {
                null
            }
            target = activeDevice ?: connectingAddr?.let { findBondedDevice(it) }
            wasConnected = activeDevice != null && stateMachine.canSendReports()
            shouldResetState = activeDevice != null ||
                stateMachine.state == HidConnectionState.CONNECTED ||
                stateMachine.state == HidConnectionState.CONNECTING
        }

        if (!shouldResetState) {
            restoreOriginalBtNameOnBtExecutor()
            return
        }

        if (proxy != null && target != null) {
            if (wasConnected) {
                sendNeutralReportToDevice(proxy, target)
            }
            try {
                proxy.disconnect(target)
            } catch (_: SecurityException) {
                // Permission revoked; still reset local connection state.
            }
        }

        synchronized(stateLock) {
            if (target == null || activeDevice?.address == target.address) {
                activeDevice = null
            }
            resetLastReportBuffer()
            if (stateMachine.state == HidConnectionState.CONNECTED ||
                stateMachine.state == HidConnectionState.CONNECTING
            ) {
                stateMachine.onDeviceConnectionChanged(null, null, connected = false)
            }
        }
        restoreOriginalBtNameOnBtExecutor()
        resetTxBufferOutsideStateLock()
        notifyListeners()
        updateNotification()
    }

    fun setHidInputMode(mode: HidInputMode) {
        if (isDestroyed || hidInputMode == mode) return
        hidInputMode = mode
        mainHandler.removeCallbacks(compositeMotionRunnable)
        synchronized(reportLock) {
            compositeMapper.reset()
            lastCompositeState = GamepadState()
        }
        sendEmptyReport()
        notifyListeners()
    }

    fun syncConnectionStateNow() {
        if (isDestroyed) return
        notifyListeners()
        runOnBtExecutor { reconcileActiveBtDeviceOnBtExecutor() }
    }

    fun sendGamepadState(state: GamepadState, deadzone: Float) {
        val mode = synchronized(stateLock) { transportMode }
        if (mode == TransportMode.WIFI_XINPUT) {
            val canSend = synchronized(stateLock) { wifiStateMachine.canSendReports() }
            if (canSend && ::wifiTransport.isInitialized) {
                wifiTransport.sendState(state, deadzone)
            }
            return
        }
        if (hidInputMode == HidInputMode.GAMEPAD) {
            synchronized(reportLock) {
                HidReportEncoder.encodeInto(state, deadzone, txBuffer)
                dispatchTxBufferLocked()
            }
        } else {
            synchronized(reportLock) {
                lastCompositeState = state
                lastCompositeDeadzone = deadzone
                dispatchCompositeReportsLocked(state, deadzone, fromTimerTick = false)
            }
            mainHandler.removeCallbacks(compositeMotionRunnable)
            if (compositeMapper.hasContinuousMotion(hidInputMode, state, deadzone)) {
                mainHandler.postDelayed(compositeMotionRunnable, 16L)
            }
        }
    }

    fun sendEmptyReport() {
        val mode = synchronized(stateLock) { transportMode }
        if (mode == TransportMode.WIFI_XINPUT) {
            val canSend = synchronized(stateLock) { wifiStateMachine.canSendReports() }
            if (canSend && ::wifiTransport.isInitialized) {
                wifiTransport.sendNeutral()
            }
            return
        }
        mainHandler.removeCallbacks(compositeMotionRunnable)
        synchronized(reportLock) {
            compositeMapper.reset()
            lastCompositeState = GamepadState()
            System.arraycopy(emptyReportBytes, 0, txBuffer, 0, HidDescriptors.REPORT_BYTE_LENGTH)
            dispatchTxBufferLocked(forceFlush = true)
            keyboardTxBuffer.fill(0)
            mouseTxBuffer.fill(0)
            consumerTxBuffer.fill(0)
            sendSubReportIfChangedLocked(HidDescriptors.REPORT_ID_KEYBOARD, keyboardTxBuffer, lastKeyboardBuffer, forceSend = true)
            sendSubReportIfChangedLocked(HidDescriptors.REPORT_ID_MOUSE, mouseTxBuffer, lastMouseBuffer, forceSend = true)
            sendSubReportIfChangedLocked(HidDescriptors.REPORT_ID_CONSUMER, consumerTxBuffer, lastConsumerBuffer, forceSend = true)
        }
    }

    private fun dispatchCompositeReportsLocked(
        state: GamepadState,
        deadzone: Float,
        fromTimerTick: Boolean
    ) {
        val nowMs = SystemClock.elapsedRealtime()
        val allowScroll = !fromTimerTick || (nowMs - lastCompositeScrollTickElapsedMs) >= 90L
        compositeMapper.encode(
            mode = hidInputMode,
            state = state,
            deadzone = deadzone,
            allowScrollTick = allowScroll,
            outKeyboard = keyboardTxBuffer,
            outMouse = mouseTxBuffer,
            outConsumer = consumerTxBuffer
        )
        if (mouseTxBuffer[3].toInt() != 0) {
            lastCompositeScrollTickElapsedMs = nowMs
        }
        sendSubReportIfChangedLocked(HidDescriptors.REPORT_ID_KEYBOARD, keyboardTxBuffer, lastKeyboardBuffer, forceSend = false)
        sendSubReportIfChangedLocked(HidDescriptors.REPORT_ID_CONSUMER, consumerTxBuffer, lastConsumerBuffer, forceSend = false)

        val hasRelMouseMove = mouseTxBuffer[1].toInt() != 0 || mouseTxBuffer[2].toInt() != 0 || mouseTxBuffer[3].toInt() != 0
        val mouseButtonsChanged = mouseTxBuffer[0] != lastMouseBuffer[0]
        val elapsedMouseMs = nowMs - lastCompositeMouseTickElapsedMs
        val sendMouse = mouseButtonsChanged || (hasRelMouseMove && (!fromTimerTick || elapsedMouseMs >= 14L)) ||
            (!hasRelMouseMove && (lastMouseBuffer[1].toInt() != 0 || lastMouseBuffer[2].toInt() != 0 || lastMouseBuffer[3].toInt() != 0))
        if (sendMouse) {
            if (sendSubReportIfChangedLocked(HidDescriptors.REPORT_ID_MOUSE, mouseTxBuffer, lastMouseBuffer, forceSend = hasRelMouseMove)) {
                lastCompositeMouseTickElapsedMs = nowMs
            }
        }
    }

    private fun sendSubReportIfChangedLocked(
        reportId: Int,
        nextBuf: ByteArray,
        lastBuf: ByteArray,
        forceSend: Boolean
    ): Boolean {
        if (!forceSend && nextBuf.contentEquals(lastBuf)) return false
        val proxy: BluetoothHidDevice?
        val target: BluetoothDevice?
        val canSend: Boolean
        synchronized(stateLock) {
            proxy = hidProxy
            target = activeDevice
            canSend = transportMode == TransportMode.BLUETOOTH_HID && stateMachine.canSendReports()
        }
        if (proxy == null || target == null || !canSend || !hasBluetoothConnectPermission()) {
            triggerThrottledSendReconcile()
            return false
        }
        val payloadCopy = nextBuf.copyOf()
        val sent = try {
            proxy.sendReport(target, reportId, payloadCopy)
        } catch (_: SecurityException) {
            false
        }
        if (sent) {
            synchronized(lastReportLock) {
                System.arraycopy(payloadCopy, 0, lastBuf, 0, payloadCopy.size)
            }
            btConsecutiveSendFailures.set(0)
            wedgedRecoveryAttempts = 0
            reportCounter.incrementAndGet()
        } else {
            onBtSendFailed(proxy, target)
        }
        return sent
    }

    private fun dispatchTxBufferLocked(forceFlush: Boolean = false) {
        val proxy: BluetoothHidDevice?
        val target: BluetoothDevice?
        val canSend: Boolean
        val isBtMode: Boolean
        synchronized(stateLock) {
            isBtMode = transportMode == TransportMode.BLUETOOTH_HID
            proxy = hidProxy
            target = activeDevice
            canSend = stateMachine.canSendReports()
        }
        if (!isBtMode || proxy == null || target == null || !canSend || !hasBluetoothConnectPermission()) {
            triggerThrottledSendReconcile()
            return
        }

        val nowNanos = System.nanoTime()
        if (hasDispatchedBtOnce) {
            val shouldSend = synchronized(lastReportLock) {
                BtReportPacer.shouldDispatch(
                    prevBytes = lastReportBuffer,
                    nextBytes = txBuffer,
                    elapsedNanos = nowNanos - lastBtDispatchNanos
                )
            }
            if (!shouldSend) {
                if (!forceFlush) {
                    // Schedule a trailing flush so the final resting stick position always lands
                    // even when high-Hz (120/240Hz) touch motion is coalesced to 125 Hz.
                    mainHandler.removeCallbacks(btTrailingFlushRunnable)
                    mainHandler.postDelayed(btTrailingFlushRunnable, 9L)
                }
                return
            }
        }
        mainHandler.removeCallbacks(btTrailingFlushRunnable)

        // Send a fresh immutable copy over Binder IPC so concurrent input frames cannot alias
        val payloadCopy = txBuffer.copyOf(HidDescriptors.REPORT_BYTE_LENGTH)
        val sent = try {
            proxy.sendReport(target, HidDescriptors.REPORT_ID, payloadCopy)
        } catch (_: SecurityException) {
            false
        }
        if (sent) {
            lastBtDispatchNanos = nowNanos
            synchronized(lastReportLock) {
                System.arraycopy(payloadCopy, 0, lastReportBuffer, 0, HidDescriptors.REPORT_BYTE_LENGTH)
            }
            hasDispatchedBtOnce = true
            btConsecutiveSendFailures.set(0)
            wedgedRecoveryAttempts = 0
            reportCounter.incrementAndGet()
        } else {
            if (!forceFlush) {
                // Retry automatically on brief BT ACL queue saturation instead of dropping the final state
                mainHandler.removeCallbacks(btTrailingFlushRunnable)
                mainHandler.postDelayed(btTrailingFlushRunnable, 14L)
            }
            onBtSendFailed(proxy, target)
        }
    }

    private fun triggerThrottledSendReconcile() {
        if (isDestroyed) return
        val nowMs = SystemClock.elapsedRealtime()
        val shouldCheck = synchronized(stateLock) {
            val cooldownActive = (nowMs - lastDispatchReconcileElapsedMs) < 500L
            HidStateMachine.shouldSelfHealBtConnectionOnSend(
                transportMode = transportMode,
                currentState = stateMachine.state,
                hasActiveDevice = activeDevice != null,
                pendingReregister = pendingReregister,
                cooldownActive = cooldownActive
            )
        }
        if (shouldCheck) {
            lastDispatchReconcileElapsedMs = nowMs
            runOnBtExecutor { reconcileActiveBtDeviceOnBtExecutor() }
        }
    }

    private fun sendBtKeepaliveOnBtExecutor() {
        if (isDestroyed || !hasBluetoothConnectPermission()) return
        val proxy: BluetoothHidDevice?
        val target: BluetoothDevice?
        val shouldSend: Boolean
        synchronized(stateLock) {
            proxy = hidProxy
            target = activeDevice
            shouldSend = transportMode == TransportMode.BLUETOOTH_HID && stateMachine.canSendReports()
        }
        if (!shouldSend || proxy == null || target == null) return
        if (hasDispatchedBtOnce && (System.nanoTime() - lastBtDispatchNanos) < 200_000_000L) return
        val payload = synchronized(lastReportLock) {
            lastReportBuffer.copyOf(HidDescriptors.REPORT_BYTE_LENGTH)
        }
        val sent = try {
            proxy.sendReport(target, HidDescriptors.REPORT_ID, payload)
        } catch (_: SecurityException) {
            false
        }
        if (sent) {
            btConsecutiveSendFailures.set(0)
            wedgedRecoveryAttempts = 0
        } else {
            onBtSendFailed(proxy, target)
        }
    }

    private fun onBtSendFailed(proxy: BluetoothHidDevice, target: BluetoothDevice) {
        val failures = btConsecutiveSendFailures.incrementAndGet()
        if (failures < HidStateMachine.STALE_SEND_FAILURE_THRESHOLD) return
        runOnBtExecutor {
            val nowMs = SystemClock.elapsedRealtime()
            val shouldCheck = synchronized(stateLock) {
                transportMode == TransportMode.BLUETOOTH_HID &&
                    isAppRegistered &&
                    !pendingReregister &&
                    (activeDevice?.address == target.address ||
                        stateMachine.connectedDeviceAddress == target.address)
            }
            if (!shouldCheck || !hasBluetoothConnectPermission()) return@runOnBtExecutor
            val isStillConnected = try {
                proxy.getConnectionState(target) == BluetoothProfile.STATE_CONNECTED
            } catch (_: SecurityException) {
                false
            }
            if (HidStateMachine.shouldReconcileStaleBtLink(failures, isStillConnected)) {
                btConsecutiveSendFailures.set(0)
                var changed = false
                synchronized(stateLock) {
                    if (activeDevice?.address == target.address ||
                        stateMachine.connectedDeviceAddress == target.address
                    ) {
                        activeDevice = null
                        resetLastReportBuffer()
                        stateMachine.onDeviceConnectionChanged(
                            target.safeName(),
                            target.address,
                            connected = false
                        )
                        changed = true
                    }
                }
                if (changed) {
                    resetTxBufferOutsideStateLock()
                    notifyListeners()
                    updateNotification()
                    val shouldReconnect = synchronized(stateLock) {
                        !suppressAutoReconnect &&
                            transportMode == TransportMode.BLUETOOTH_HID &&
                            isAppRegistered &&
                            !pendingReregister
                    }
                    if (shouldReconnect && hasBluetoothConnectPermission()) {
                        connectDeviceOnBtExecutor(target.address)
                    }
                }
                return@runOnBtExecutor
            }

            // Detect L2CAP HID interrupt channel wedge where OS still reports STATE_CONNECTED
            val cooldownActive = (nowMs - lastWedgedRecoveryElapsedMs) < WEDGED_RECOVERY_COOLDOWN_MS
            val shouldCycleWedgedLink = synchronized(stateLock) {
                HidStateMachine.shouldRecoverWedgedBtChannel(
                    consecutiveFailures = failures,
                    isProfileConnected = isStillConnected,
                    recoveryAttempts = wedgedRecoveryAttempts,
                    cooldownActive = cooldownActive
                ) && !suppressAutoReconnect &&
                    (activeDevice?.address == target.address || stateMachine.connectedDeviceAddress == target.address)
            }
            if (shouldCycleWedgedLink) {
                synchronized(stateLock) {
                    wedgedRecoveryAttempts += 1
                    lastWedgedRecoveryElapsedMs = nowMs
                    activeDevice = null
                    resetLastReportBuffer()
                    stateMachine.onDeviceConnectionChanged(
                        target.safeName(),
                        target.address,
                        connected = false,
                        connecting = true
                    )
                    schedulePendingConnectTimeoutLocked(target.address)
                }
                btConsecutiveSendFailures.set(0)
                recordTrace("BT_RECOVER", "wedged HID channel ($failures failures while connected); cycling link")
                notifyListeners()
                updateNotification()
                runCatching { proxy.disconnect(target) }
                try {
                    btExecutor.schedule({
                        if (!isDestroyed && hasBluetoothConnectPermission()) {
                            connectDeviceOnBtExecutor(target.address, allowRetryInConnecting = true)
                        }
                    }, WEDGED_RECONNECT_DELAY_MS, TimeUnit.MILLISECONDS)
                } catch (_: RejectedExecutionException) {
                    synchronized(stateLock) {
                        cancelPendingConnectTimeoutLocked()
                        stateMachine.onDeviceConnectionChanged(
                            target.safeName(),
                            target.address,
                            connected = false
                        )
                    }
                }
            }
        }
    }

    private fun resetTxBufferOutsideStateLock() {
        synchronized(reportLock) {
            System.arraycopy(emptyReportBytes, 0, txBuffer, 0, HidDescriptors.REPORT_BYTE_LENGTH)
        }
    }

    private fun sendNeutralReportToDevice(proxy: BluetoothHidDevice, target: BluetoothDevice) {
        if (!hasBluetoothConnectPermission()) return
        try {
            proxy.sendReport(target, HidDescriptors.REPORT_ID, emptyReportBytes)
            proxy.sendReport(target, HidDescriptors.REPORT_ID_KEYBOARD, ByteArray(HidDescriptors.KEYBOARD_REPORT_BYTE_LENGTH))
            proxy.sendReport(target, HidDescriptors.REPORT_ID_MOUSE, ByteArray(HidDescriptors.MOUSE_REPORT_BYTE_LENGTH))
            proxy.sendReport(target, HidDescriptors.REPORT_ID_CONSUMER, ByteArray(HidDescriptors.CONSUMER_REPORT_BYTE_LENGTH))
        } catch (_: SecurityException) {
            // Permission revoked mid-disconnect; ignore safely.
        }
    }

    private fun resetLastReportBuffer() {
        mainHandler.removeCallbacks(btTrailingFlushRunnable)
        hasDispatchedBtOnce = false
        lastBtDispatchNanos = 0L
        synchronized(lastReportLock) {
            System.arraycopy(emptyReportBytes, 0, lastReportBuffer, 0, HidDescriptors.REPORT_BYTE_LENGTH)
            lastKeyboardBuffer.fill(0)
            lastMouseBuffer.fill(0)
            lastConsumerBuffer.fill(0)
        }
    }

    fun retryHidRegistration() {
        if (isDestroyed) return
        runOnBtExecutor {
            val proxyToUnreg: BluetoothHidDevice?
            synchronized(stateLock) {
                cancelPendingProxyTimeoutLocked()
                cancelPendingRegisterTimeoutLocked()
                cancelPendingReregisterTimeoutLocked()
                cancelPendingConnectTimeoutLocked()
                proxyRetryCount = 0
                registerRetryCount = 0
                isProxyRequestInFlight = false
                isRegistering = false
                pendingReregister = false
                useNullOutQos = !useNullOutQos
                proxyToUnreg = if (isAppRegistered) hidProxy else null
                isAppRegistered = false
                registeredProfile = null
                activeDevice = null
                resetLastReportBuffer()
            }
            resetTxBufferOutsideStateLock()
            if (proxyToUnreg != null && hasBluetoothConnectPermission()) {
                runCatching { proxyToUnreg.unregisterApp() }
            }
            refreshEnvironmentAndRegister(clearError = true)
        }
    }

    private fun promoteConnectedDeviceLocked(device: BluetoothDevice) {
        cancelPendingConnectTimeoutLocked()
        cancelPendingRegisterTimeoutLocked()
        startedWithBtAlreadyOn = false
        isRegistering = false
        isAppRegistered = true
        if (registeredProfile == null) {
            registeredProfile = desiredProfile
        }
        stateMachine.onAppRegistered(true)
        hasDispatchedBtOnce = false
        wedgedRecoveryAttempts = 0
        activeDevice = device
        pendingReconnectAddress = null
        pendingAutoBtAddress = null
        desiredAutoBtAddress = null
        btConsecutiveSendFailures.set(0)
        if (::prefs.isInitialized && !device.address.isNullOrBlank()) {
            prefs.lastBtAddress = device.address
        }
        stateMachine.onDeviceConnectionChanged(device.safeName(), device.address, connected = true)
    }

    private fun findConnectedHidDeviceOnProxy(): BluetoothDevice? {
        if (!hasBluetoothConnectPermission()) return null
        val proxy = synchronized(stateLock) { hidProxy } ?: return null
        val matching = try {
            proxy.getDevicesMatchingConnectionStates(intArrayOf(BluetoothProfile.STATE_CONNECTED)).firstOrNull()
        } catch (_: SecurityException) {
            null
        }
        if (matching != null) return matching
        val direct = try {
            proxy.connectedDevices.firstOrNull()
        } catch (_: SecurityException) {
            null
        }
        if (direct != null) return direct
        return try {
            bluetoothAdapter?.bondedDevices?.firstOrNull { device ->
                proxy.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED
            }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun reconcileActiveBtDeviceOnBtExecutor() {
        if (isDestroyed || !hasBluetoothConnectPermission()) return
        val proxy: BluetoothHidDevice?
        val currentActive: BluetoothDevice?
        val smState: HidConnectionState
        val isReg: Boolean
        val shouldSkip: Boolean
        synchronized(stateLock) {
            proxy = hidProxy
            currentActive = activeDevice
            smState = stateMachine.state
            isReg = isAppRegistered
            shouldSkip = transportMode != TransportMode.BLUETOOTH_HID || pendingReregister
        }
        if (proxy == null || shouldSkip) return

        val osConnected = findConnectedHidDeviceOnProxy()
        if (osConnected != null &&
            (currentActive?.address != osConnected.address || smState != HidConnectionState.CONNECTED)
        ) {
            val changed = synchronized(stateLock) {
                if (transportMode != TransportMode.BLUETOOTH_HID ||
                    pendingReregister ||
                    stateMachine.state == HidConnectionState.UNSUPPORTED ||
                    stateMachine.state == HidConnectionState.PERMISSION_REQUIRED ||
                    stateMachine.state == HidConnectionState.BT_DISABLED
                ) {
                    false
                } else {
                    promoteConnectedDeviceLocked(osConnected)
                    true
                }
            }
            if (changed) {
                sendNeutralReportToDevice(proxy, osConnected)
                notifyListeners()
                updateNotification()
            }
            return
        }

        if (isReg && smState == HidConnectionState.REGISTERING) {
            var reconnectAddr: String? = null
            val promoted = synchronized(stateLock) {
                val next = HidStateMachine.reconcileSnapshotState(
                    currentState = stateMachine.state,
                    isAppRegistered = isAppRegistered,
                    hasLiveOsDevice = false
                )
                if (next == HidConnectionState.READY && stateMachine.state == HidConnectionState.REGISTERING) {
                    stateMachine.onAppRegistered(true)
                    if (isAutoBtReconnectAllowedLocked()) {
                        reconnectAddr = resolveAutoReconnectAfterVerifiedLocked()
                    }
                    true
                } else {
                    false
                }
            }
            if (promoted) {
                notifyListeners()
                updateNotification()
                reconnectAddr?.let { connectDeviceOnBtExecutor(it) }
            }
            return
        }

        if (!isReg) return

        if (currentActive != null || smState == HidConnectionState.CONNECTED) {
            val liveState = if (currentActive != null) {
                try {
                    proxy.getConnectionState(currentActive)
                } catch (_: SecurityException) {
                    BluetoothProfile.STATE_DISCONNECTED
                }
            } else {
                BluetoothProfile.STATE_DISCONNECTED
            }
            if (liveState != BluetoothProfile.STATE_CONNECTED &&
                liveState != BluetoothProfile.STATE_CONNECTING
            ) {
                val changed = synchronized(stateLock) {
                    if (activeDevice?.address == currentActive?.address) {
                        activeDevice = null
                        btConsecutiveSendFailures.set(0)
                        resetLastReportBuffer()
                        stateMachine.onDeviceConnectionChanged(
                            currentActive?.safeName(),
                            currentActive?.address,
                            connected = false
                        )
                        true
                    } else {
                        false
                    }
                }
                if (changed) {
                    notifyListeners()
                    updateNotification()
                }
            }
        }
    }

    private fun requestHidProxy(adapter: BluetoothAdapter?) {
        if (adapter == null || !hasRequiredBluetoothPermissions()) {
            synchronized(stateLock) {
                cancelPendingProxyTimeoutLocked()
                isProxyRequestInFlight = false
            }
            return
        }
        synchronized(stateLock) {
            schedulePendingProxyTimeoutLocked()
        }
        val requested = try {
            adapter.getProfileProxy(this, profileListener, BluetoothProfile.HID_DEVICE)
        } catch (_: SecurityException) {
            false
        }
        if (!requested) {
            var shouldRetryDelayed = false
            synchronized(stateLock) {
                cancelPendingProxyTimeoutLocked()
                isProxyRequestInFlight = false
                if (isAdapterEnabledSafely(adapter) &&
                    hasRequiredBluetoothPermissions() &&
                    proxyRetryCount < MAX_PROXY_RETRIES
                ) {
                    proxyRetryCount += 1
                    shouldRetryDelayed = true
                } else {
                    stateMachine.onError("Bluetooth HID profile unavailable on this device")
                }
            }
            if (shouldRetryDelayed) {
                try {
                    btExecutor.schedule({
                        if (!isDestroyed) refreshEnvironmentAndRegister()
                    }, PROXY_RETRY_DELAY_MS, TimeUnit.MILLISECONDS)
                } catch (_: RejectedExecutionException) {
                    refreshEnvironmentAndRegister()
                }
            } else {
                notifyListeners()
                updateNotification()
            }
        }
    }

    private fun registerHidProfileOnBtExecutor() {
        if (isDestroyed) return
        val proxy: BluetoothHidDevice?
        val profile: ControllerProfile
        val nullQosAttempt: Boolean
        synchronized(stateLock) {
            if (isDestroyed || isAppRegistered || isRegistering || pendingReregister) return
            proxy = hidProxy
            val adapter = bluetoothAdapter
            if (proxy == null || !hasRequiredBluetoothPermissions() || !isAdapterEnabledSafely(adapter)) {
                return
            }
            profile = desiredProfile
            isRegistering = true
            registeredProfile = profile
            nullQosAttempt = useNullOutQos
            schedulePendingRegisterTimeoutLocked()
        }

        val sdp = BluetoothHidDeviceAppSdpSettings(
            profile.sdpName,
            profile.sdpDescription,
            profile.sdpProvider,
            BluetoothHidDevice.SUBCLASS2_GAMEPAD,
            HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR
        )
        val qosOut = if (nullQosAttempt) {
            null
        } else {
            BluetoothHidDeviceAppQosSettings(
                BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
                4800,
                64,
                0,
                11250,
                BluetoothHidDeviceAppQosSettings.MAX
            )
        }
        val started = try {
            proxy!!.registerApp(sdp, null, qosOut, btExecutor, hidCallback)
        } catch (_: SecurityException) {
            false
        }
        recordTrace("HID_REG", "registerApp(nullQos=$nullQosAttempt, profile=${profile.id}) -> $started")
        if (started) {
            applyControllerBtIdentityOnBtExecutor()
        }
        if (!started) {
            var retryWithAlternateQos = false
            synchronized(stateLock) {
                cancelPendingRegisterTimeoutLocked()
                isRegistering = false
                registeredProfile = null
                val adapter = bluetoothAdapter
                val envValid = adapter != null &&
                    isAdapterEnabledSafely(adapter) &&
                    hasRequiredBluetoothPermissions()
                if (envValid && registerRetryCount < MAX_REGISTER_RETRIES) {
                    registerRetryCount += 1
                    useNullOutQos = !useNullOutQos
                    retryWithAlternateQos = true
                } else if (envValid) {
                    stateMachine.onAppRegistered(false)
                } else {
                    stateMachine.evaluateEnvironment(
                        btSupported = adapter != null,
                        btEnabled = isAdapterEnabledSafely(adapter),
                        hasPermissions = hasRequiredBluetoothPermissions()
                    )
                }
            }
            if (retryWithAlternateQos) {
                runOnBtExecutor { registerHidProfileOnBtExecutor() }
            } else {
                notifyListeners()
                updateNotification()
            }
        }
    }

    private fun schedulePendingProxyTimeoutLocked() {
        pendingProxyTimeoutFuture?.cancel(false)
        pendingProxyTimeoutFuture = try {
            btExecutor.schedule({
                if (isDestroyed) return@schedule
                val shouldRetry: Boolean
                synchronized(stateLock) {
                    pendingProxyTimeoutFuture = null
                    shouldRetry = isProxyRequestInFlight && hidProxy == null
                    isProxyRequestInFlight = false
                }
                if (shouldRetry) {
                    refreshEnvironmentAndRegister()
                }
            }, PROXY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    private fun cancelPendingProxyTimeoutLocked() {
        pendingProxyTimeoutFuture?.cancel(false)
        pendingProxyTimeoutFuture = null
    }

    private fun schedulePendingRegisterTimeoutLocked() {
        pendingRegisterTimeoutFuture?.cancel(false)
        pendingRegisterTimeoutFuture = try {
            btExecutor.schedule({
                if (isDestroyed) return@schedule
                val proxyToReset: BluetoothHidDevice?
                val shouldRetry: Boolean
                val timedOutError: Boolean
                synchronized(stateLock) {
                    pendingRegisterTimeoutFuture = null
                    if (isRegistering && !isAppRegistered) {
                        proxyToReset = hidProxy
                        isRegistering = false
                        registeredProfile = null
                        if (registerRetryCount < MAX_REGISTER_RETRIES) {
                            registerRetryCount += 1
                            useNullOutQos = !useNullOutQos
                            pendingReregister = true
                            schedulePendingReregisterTimeoutLocked()
                            shouldRetry = true
                            timedOutError = false
                        } else {
                            shouldRetry = false
                            timedOutError = true
                            stateMachine.onError("HID registration stalled — tap Retry HID above")
                        }
                    } else {
                        proxyToReset = null
                        shouldRetry = false
                        timedOutError = false
                    }
                }
                val unregisterStarted = if (proxyToReset != null && hasBluetoothConnectPermission()) {
                    try {
                        proxyToReset.unregisterApp()
                    } catch (_: SecurityException) {
                        false
                    }
                } else {
                    false
                }
                if (shouldRetry && !unregisterStarted) {
                    synchronized(stateLock) {
                        cancelPendingReregisterTimeoutLocked()
                        pendingReregister = false
                        isAppRegistered = false
                        registeredProfile = null
                    }
                    registerHidProfileOnBtExecutor()
                } else if (timedOutError) {
                    notifyListeners()
                    updateNotification()
                }
            }, REGISTER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    private fun cancelPendingRegisterTimeoutLocked() {
        pendingRegisterTimeoutFuture?.cancel(false)
        pendingRegisterTimeoutFuture = null
    }

    private fun schedulePendingConnectTimeoutLocked(address: String) {
        pendingConnectTimeoutFuture?.cancel(false)
        pendingConnectTimeoutFuture = try {
            btExecutor.schedule({
                if (isDestroyed) return@schedule
                var timedOut = false
                var proxyToDisconnect: BluetoothHidDevice? = null
                var targetToDisconnect: BluetoothDevice? = null
                synchronized(stateLock) {
                    pendingConnectTimeoutFuture = null
                    val proxy = hidProxy
                    val target = findBondedDevice(address)
                    val osState = if (proxy != null && target != null && hasBluetoothConnectPermission()) {
                        try {
                            proxy.getConnectionState(target)
                        } catch (_: SecurityException) {
                            BluetoothProfile.STATE_DISCONNECTED
                        }
                    } else {
                        BluetoothProfile.STATE_DISCONNECTED
                    }
                    if (stateMachine.state == HidConnectionState.CONNECTING &&
                        stateMachine.connectedDeviceAddress == address &&
                        osState != BluetoothProfile.STATE_CONNECTED
                    ) {
                        recordTrace("TIMEOUT", "connect timeout (${CONNECT_TIMEOUT_MS}ms) osState=$osState")
                        stateMachine.onConnectFailedPreservingReady(
                            "Host did not accept HID link — enable Input Device on target Android or re-pair"
                        )
                        proxyToDisconnect = proxy
                        targetToDisconnect = target
                        timedOut = true
                    }
                }
                if (proxyToDisconnect != null && targetToDisconnect != null && hasBluetoothConnectPermission()) {
                    runCatching { proxyToDisconnect!!.disconnect(targetToDisconnect) }
                }
                if (timedOut) {
                    notifyListeners()
                    updateNotification()
                }
            }, CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    private fun cancelPendingConnectTimeoutLocked() {
        pendingConnectTimeoutFuture?.cancel(false)
        pendingConnectTimeoutFuture = null
    }

    private fun findBondedDevice(address: String): BluetoothDevice? {
        if (!hasBluetoothConnectPermission()) return null
        return try {
            bluetoothAdapter?.bondedDevices?.firstOrNull { it.address == address }
        } catch (_: SecurityException) {
            null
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

    private fun safeGetAdapterName(adapter: BluetoothAdapter?): String? {
        if (adapter == null || !hasBluetoothConnectPermission()) return null
        return try {
            adapter.name?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun onLocalNameChangedOnBtExecutor(newName: String?) {
        if (isDestroyed) return
        val mode: TransportMode
        val profile: ControllerProfile
        val adapter = bluetoothAdapter
        val btEnabled = isAdapterEnabledSafely(adapter)
        val hasPerm = hasRequiredBluetoothPermissions()
        val activeOrLast: String?

        synchronized(stateLock) {
            mode = transportMode
            profile = desiredProfile
            activeOrLast = activeDevice?.address
                ?: stateMachine.connectedDeviceAddress
                ?: prefs.lastBtAddress
        }

        if (mode != TransportMode.BLUETOOTH_HID || !spoofControllerNameEnabled || !hasPerm) {
            refreshTrackedAdapterNameOnBtExecutor()
            return
        }

        val effectiveName = newName?.takeIf { it.isNotBlank() } ?: safeGetAdapterName(adapter)
        val targetName = profile.btDeviceName
        if (btEnabled && effectiveName != targetName) {
            prefs.lastVerifiedBtSpoofName = null
            val spoofed = ControllerProfile.isSpoofedBtName(effectiveName)
            val shouldApplyIdentity: Boolean
            val changed = synchronized(stateLock) {
                val prevHealth = btIdentityMonitor.health
                val nextHealth = btIdentityMonitor.onLocalNameChanged(
                    newName = effectiveName,
                    expectedName = targetName,
                    btEnabled = true,
                    activeOrLastAddress = activeOrLast
                )
                val renamePending = pendingRenameVerifyFuture != null && !pendingRenameVerifyFuture!!.isDone
                shouldApplyIdentity = !(renamePending && nextHealth == BtIdentityHealth.APPLYING)
                val diff = currentAdapterName != effectiveName ||
                    isBtNameSpoofed != spoofed ||
                    prevHealth != nextHealth
                currentAdapterName = effectiveName
                isBtNameSpoofed = spoofed
                diff
            }
            if (shouldApplyIdentity) {
                applyControllerBtIdentityOnBtExecutor()
            } else if (changed) {
                notifyListeners()
            }
            return
        }

        val spoofed = ControllerProfile.isSpoofedBtName(effectiveName)
        var reconnectAfterReady: String? = null
        val changed = synchronized(stateLock) {
            if (btEnabled && effectiveName == targetName) {
                cancelPendingRenameVerifyLocked()
            }
            val prevHealth = btIdentityMonitor.health
            btIdentityMonitor.onLocalNameChanged(
                newName = effectiveName,
                expectedName = targetName,
                btEnabled = btEnabled,
                activeOrLastAddress = activeOrLast
            )
            val nextHealth = btIdentityMonitor.onEnvironmentUpdated(
                btEnabled = btEnabled,
                hasPermission = hasPerm,
                isBluetoothMode = true,
                spoofEnabled = true,
                expectedName = targetName,
                observedName = effectiveName,
                isAppRegistered = isAppRegistered
            )
            if (nextHealth == BtIdentityHealth.VERIFIED_CONTROLLER) {
                prefs.lastVerifiedBtSpoofName = targetName
                pendingFreshBtCycleOrBoot = false
            } else if (nextHealth == BtIdentityHealth.NEEDS_BT_CYCLE ||
                nextHealth == BtIdentityHealth.OEM_RENAME_BLOCKED
            ) {
                pendingFreshBtCycleOrBoot = false
            }
            if (isAutoBtReconnectAllowedLocked()) {
                reconnectAfterReady = resolveAutoReconnectAfterVerifiedLocked()
            }
            val diff = currentAdapterName != effectiveName ||
                isBtNameSpoofed != spoofed ||
                prevHealth != nextHealth
            currentAdapterName = effectiveName
            isBtNameSpoofed = spoofed
            diff
        }
        if (changed) {
            notifyListeners()
        }
        val addr = reconnectAfterReady
        if (addr != null && mode == TransportMode.BLUETOOTH_HID) {
            connectDeviceOnBtExecutor(addr)
        }
    }

    private fun applyControllerBtIdentityOnBtExecutor() {
        if (isDestroyed) return
        val mode: TransportMode
        val profile: ControllerProfile
        val adapter = bluetoothAdapter
        val hasPerm = hasRequiredBluetoothPermissions()
        val btEnabled = isAdapterEnabledSafely(adapter)
        val wasRadioAlreadyOn: Boolean
        val activeOrLast: String?
        synchronized(stateLock) {
            mode = transportMode
            profile = desiredProfile
            wasRadioAlreadyOn = !isWithinFreshBtBootWindowLocked()
            activeOrLast = activeDevice?.address
                ?: stateMachine.connectedDeviceAddress
                ?: prefs.lastBtAddress
        }
        if (mode != TransportMode.BLUETOOTH_HID || !spoofControllerNameEnabled) {
            var reconnectAfterReady: String? = null
            synchronized(stateLock) {
                btIdentityMonitor.onEnvironmentUpdated(
                    btEnabled = btEnabled,
                    hasPermission = hasPerm,
                    isBluetoothMode = mode == TransportMode.BLUETOOTH_HID,
                    spoofEnabled = spoofControllerNameEnabled,
                    expectedName = profile.btDeviceName,
                    observedName = currentAdapterName,
                    isAppRegistered = isAppRegistered
                )
                if (mode == TransportMode.BLUETOOTH_HID && isAutoBtReconnectAllowedLocked()) {
                    reconnectAfterReady = resolveAutoReconnectAfterVerifiedLocked()
                }
            }
            refreshTrackedAdapterNameOnBtExecutor()
            reconnectAfterReady?.let { connectDeviceOnBtExecutor(it) }
            return
        }
        if (adapter == null || !hasPerm || !btEnabled) {
            val changed = synchronized(stateLock) {
                val prevHealth = btIdentityMonitor.health
                val nextHealth = btIdentityMonitor.onEnvironmentUpdated(
                    btEnabled = btEnabled,
                    hasPermission = hasPerm,
                    isBluetoothMode = true,
                    spoofEnabled = true,
                    expectedName = profile.btDeviceName,
                    observedName = null,
                    isAppRegistered = false
                )
                val diff = currentAdapterName != null || isBtNameSpoofed || prevHealth != nextHealth
                currentAdapterName = null
                isBtNameSpoofed = false
                diff
            }
            if (changed) notifyListeners()
            return
        }

        val cur = safeGetAdapterName(adapter)
        if (prefs.savedOriginalBtName == null &&
            !cur.isNullOrBlank() &&
            !ControllerProfile.isSpoofedBtName(cur)
        ) {
            prefs.savedOriginalBtName = cur
        }

        val targetName = profile.btDeviceName
        var setNameOk = true
        if (cur != targetName) {
            prefs.lastVerifiedBtSpoofName = null
            setNameOk = try {
                adapter.setName(targetName)
            } catch (_: SecurityException) {
                // Permission revoked or OEM blocked rename; report actual adapter name below.
                false
            } catch (_: RuntimeException) {
                // Binder / adapter transient error; ignore safely.
                false
            }
        }

        val actualName = safeGetAdapterName(adapter) ?: cur
        val spoofed = ControllerProfile.isSpoofedBtName(actualName)
        val verifiedNamesMatch = !actualName.isNullOrBlank() &&
            actualName == targetName &&
            prefs.lastVerifiedBtSpoofName == targetName

        var reconnectAfterReady: String? = null
        val changed = synchronized(stateLock) {
            cancelPendingRenameVerifyLocked()
            val prevHealth = btIdentityMonitor.health
            val attemptRan = cur != targetName || !setNameOk || !verifiedNamesMatch
            if (attemptRan) {
                btIdentityMonitor.onRenameAttempt(
                    expectedName = targetName,
                    readBackName = actualName,
                    success = setNameOk,
                    wasRadioAlreadyOn = wasRadioAlreadyOn,
                    activeOrLastAddress = activeOrLast,
                    verifiedNamesMatch = verifiedNamesMatch
                )
            }
            if (cur != targetName && setNameOk && actualName != targetName) {
                schedulePendingRenameVerifyLocked(targetName, wasRadioAlreadyOn, activeOrLast)
            } else {
                cancelPendingRenameVerifyLocked()
            }
            val nextHealth = btIdentityMonitor.onEnvironmentUpdated(
                btEnabled = true,
                hasPermission = true,
                isBluetoothMode = true,
                spoofEnabled = true,
                expectedName = targetName,
                observedName = actualName,
                isAppRegistered = isAppRegistered
            )
            if (nextHealth == BtIdentityHealth.VERIFIED_CONTROLLER) {
                prefs.lastVerifiedBtSpoofName = targetName
                pendingFreshBtCycleOrBoot = false
            } else if (nextHealth == BtIdentityHealth.NEEDS_BT_CYCLE ||
                nextHealth == BtIdentityHealth.OEM_RENAME_BLOCKED
            ) {
                pendingFreshBtCycleOrBoot = false
            }
            if (isAutoBtReconnectAllowedLocked()) {
                reconnectAfterReady = resolveAutoReconnectAfterVerifiedLocked()
            }
            val diff = currentAdapterName != actualName ||
                isBtNameSpoofed != spoofed ||
                prevHealth != nextHealth
            currentAdapterName = actualName
            isBtNameSpoofed = spoofed
            diff
        }
        if (changed) {
            notifyListeners()
        }
        val addr = reconnectAfterReady
        if (addr != null && mode == TransportMode.BLUETOOTH_HID) {
            connectDeviceOnBtExecutor(addr)
        }
    }

    private fun restoreOriginalBtNameOnBtExecutor(allowWhenDestroyed: Boolean = false) {
        if (isDestroyed && !allowWhenDestroyed) return
        if (::prefs.isInitialized) {
            prefs.lastVerifiedBtSpoofName = null
        }
        val orig = if (::prefs.isInitialized) prefs.savedOriginalBtName else null
        val adapter = bluetoothAdapter
        if (orig.isNullOrBlank()) {
            if (!isDestroyed) refreshTrackedAdapterNameOnBtExecutor()
            return
        }
        if (adapter == null || !hasBluetoothConnectPermission() || !isAdapterEnabledSafely(adapter)) {
            return
        }

        val cur = safeGetAdapterName(adapter)
        var restored = (cur == orig)
        if (!restored) {
            restored = try {
                adapter.setName(orig)
            } catch (_: SecurityException) {
                false
            } catch (_: RuntimeException) {
                false
            }
        }

        val afterName = safeGetAdapterName(adapter) ?: if (restored) orig else cur
        if (restored || afterName == orig) {
            prefs.savedOriginalBtName = null
        }

        val spoofed = ControllerProfile.isSpoofedBtName(afterName)
        val changed = synchronized(stateLock) {
            cancelPendingRenameVerifyLocked()
            val prevHealth = btIdentityMonitor.health
            val nextHealth = btIdentityMonitor.onEnvironmentUpdated(
                btEnabled = isAdapterEnabledSafely(adapter),
                hasPermission = hasRequiredBluetoothPermissions(),
                isBluetoothMode = transportMode == TransportMode.BLUETOOTH_HID,
                spoofEnabled = spoofControllerNameEnabled,
                expectedName = desiredProfile.btDeviceName,
                observedName = afterName,
                isAppRegistered = isAppRegistered
            )
            val diff = currentAdapterName != afterName ||
                isBtNameSpoofed != spoofed ||
                prevHealth != nextHealth
            currentAdapterName = afterName
            isBtNameSpoofed = spoofed
            diff
        }
        if (changed && !isDestroyed) {
            notifyListeners()
        }
    }

    private fun refreshTrackedAdapterNameOnBtExecutor() {
        if (isDestroyed) return
        val adapter = bluetoothAdapter
        val btEnabled = isAdapterEnabledSafely(adapter)
        val hasPerm = hasRequiredBluetoothPermissions()
        val actualName = if (adapter != null && hasBluetoothConnectPermission() && btEnabled) {
            safeGetAdapterName(adapter)
        } else {
            null
        }
        val spoofed = ControllerProfile.isSpoofedBtName(actualName)
        val changed = synchronized(stateLock) {
            cancelPendingRenameVerifyLocked()
            val prevHealth = btIdentityMonitor.health
            val nextHealth = btIdentityMonitor.onEnvironmentUpdated(
                btEnabled = btEnabled,
                hasPermission = hasPerm,
                isBluetoothMode = transportMode == TransportMode.BLUETOOTH_HID,
                spoofEnabled = spoofControllerNameEnabled,
                expectedName = desiredProfile.btDeviceName,
                observedName = actualName,
                isAppRegistered = isAppRegistered
            )
            if (nextHealth == BtIdentityHealth.VERIFIED_CONTROLLER &&
                transportMode == TransportMode.BLUETOOTH_HID &&
                spoofControllerNameEnabled
            ) {
                prefs.lastVerifiedBtSpoofName = desiredProfile.btDeviceName
            }
            val diff = currentAdapterName != actualName ||
                isBtNameSpoofed != spoofed ||
                prevHealth != nextHealth
            currentAdapterName = actualName
            isBtNameSpoofed = spoofed
            diff
        }
        if (changed) {
            notifyListeners()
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

    private fun hasWifiPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this, Manifest.permission.INTERNET
        ) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.CHANGE_WIFI_MULTICAST_STATE
            ) == PackageManager.PERMISSION_GRANTED

    private fun hasServiceForegroundPermission(): Boolean {
        val mode = synchronized(stateLock) { transportMode }
        return if (mode == TransportMode.WIFI_XINPUT) {
            hasWifiPermission()
        } else {
            hasBluetoothConnectPermission()
        }
    }

    private fun BluetoothDevice.safeName(): String =
        try {
            name?.takeIf { it.isNotBlank() } ?: address
        } catch (_: SecurityException) {
            address
        }

    private fun notifyListeners() {
        if (isDestroyed || listeners.isEmpty()) return
        mainHandler.post {
            if (!isDestroyed && listeners.isNotEmpty()) {
                val snap = getSnapshot()
                listeners.forEach { it(snap) }
            }
        }
    }

    private fun runOnBtExecutor(action: () -> Unit) {
        if (isDestroyed) return
        try {
            btExecutor.execute {
                if (!isDestroyed) {
                    action()
                }
            }
        } catch (_: RejectedExecutionException) {
            // Service shutting down; ignore safely.
        }
    }

    private fun schedulePendingReregisterTimeoutLocked() {
        pendingReregisterTimeoutFuture?.cancel(false)
        pendingReregisterTimeoutFuture = try {
            btExecutor.schedule({
                if (isDestroyed) return@schedule
                val shouldRegister: Boolean
                synchronized(stateLock) {
                    pendingReregisterTimeoutFuture = null
                    if (pendingReregister) {
                        pendingReregister = false
                        isAppRegistered = false
                        isRegistering = false
                        registeredProfile = null
                        shouldRegister = true
                    } else {
                        shouldRegister = false
                    }
                }
                if (shouldRegister) {
                    registerHidProfileOnBtExecutor()
                }
            }, REREGISTER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    private fun cancelPendingReregisterTimeoutLocked() {
        pendingReregisterTimeoutFuture?.cancel(false)
        pendingReregisterTimeoutFuture = null
    }

    private fun isWithinFreshBtBootWindowLocked(): Boolean =
        pendingFreshBtCycleOrBoot || SystemClock.elapsedRealtime() < freshBtBootUntilElapsedMs

    private fun bondedAddressesLocked(): Set<String> {
        if (!hasBluetoothConnectPermission()) return emptySet()
        return try {
            bluetoothAdapter?.bondedDevices?.mapNotNull { it.address }?.toSet() ?: emptySet()
        } catch (_: SecurityException) {
            emptySet()
        }
    }

    private fun isAutoBtReconnectAllowedLocked(): Boolean {
        if (suppressAutoReconnect) return false
        if (transportMode != TransportMode.BLUETOOTH_HID) return false
        if (!spoofControllerNameEnabled) return true
        return btIdentityMonitor.health == BtIdentityHealth.VERIFIED_CONTROLLER ||
            btIdentityMonitor.health == BtIdentityHealth.OEM_RENAME_BLOCKED
    }

    private fun resolveAutoReconnectAfterVerifiedLocked(): String? {
        if (suppressAutoReconnect ||
            transportMode != TransportMode.BLUETOOTH_HID ||
            stateMachine.state != HidConnectionState.READY
        ) {
            return null
        }
        val identityAddr = btIdentityMonitor.pendingReconnectAddress
        val chosen = BtAutoPipeline.resolveTargetAddress(
            suppressAutoReconnect = suppressAutoReconnect,
            pendingReconnectAddress = pendingReconnectAddress,
            pendingIdentityAddress = identityAddr,
            desiredAutoBtAddress = desiredAutoBtAddress,
            bondedAddresses = bondedAddressesLocked()
        )
        if (chosen != null) {
            btIdentityMonitor.consumePendingReconnectIfReady(true)
            pendingReconnectAddress = null
            pendingAutoBtAddress = null
            desiredAutoBtAddress = null
        }
        return chosen
    }

    private fun schedulePendingRenameVerifyLocked(
        expectedName: String,
        wasRadioAlreadyOn: Boolean,
        activeOrLastAddress: String?
    ) {
        pendingRenameVerifyFuture?.cancel(false)
        pendingRenameVerifyFuture = try {
            btExecutor.schedule({
                if (isDestroyed) return@schedule
                val adapter = bluetoothAdapter
                val btEnabled = isAdapterEnabledSafely(adapter)
                val hasPerm = hasRequiredBluetoothPermissions()
                val observed = if (adapter != null && hasPerm && btEnabled) {
                    safeGetAdapterName(adapter)
                } else {
                    null
                }
                val spoofed = ControllerProfile.isSpoofedBtName(observed)
                val verifiedNamesMatch = !observed.isNullOrBlank() &&
                    observed == expectedName &&
                    prefs.lastVerifiedBtSpoofName == expectedName

                var reconnectAfterReady: String? = null
                val shouldNotify: Boolean
                synchronized(stateLock) {
                    pendingRenameVerifyFuture = null
                    if (transportMode != TransportMode.BLUETOOTH_HID ||
                        !spoofControllerNameEnabled ||
                        desiredProfile.btDeviceName != expectedName ||
                        !hasPerm ||
                        !btEnabled
                    ) {
                        return@schedule
                    }
                    val prevHealth = btIdentityMonitor.health
                    btIdentityMonitor.verifyPendingRenameTimeout(
                        observedName = observed,
                        expectedName = expectedName,
                        verifiedNamesMatch = verifiedNamesMatch,
                        wasRadioAlreadyOn = wasRadioAlreadyOn,
                        activeOrLastAddress = activeOrLastAddress
                    )
                    val nextHealth = btIdentityMonitor.onEnvironmentUpdated(
                        btEnabled = true,
                        hasPermission = true,
                        isBluetoothMode = true,
                        spoofEnabled = true,
                        expectedName = expectedName,
                        observedName = observed,
                        isAppRegistered = isAppRegistered
                    )
                    if (nextHealth == BtIdentityHealth.VERIFIED_CONTROLLER) {
                        prefs.lastVerifiedBtSpoofName = expectedName
                    }
                    if (isAutoBtReconnectAllowedLocked()) {
                        reconnectAfterReady = resolveAutoReconnectAfterVerifiedLocked()
                    }
                    shouldNotify = currentAdapterName != observed ||
                        isBtNameSpoofed != spoofed ||
                        prevHealth != nextHealth
                    currentAdapterName = observed
                    isBtNameSpoofed = spoofed
                }
                if (shouldNotify) {
                    notifyListeners()
                }
                val addr = reconnectAfterReady
                if (addr != null) {
                    connectDeviceOnBtExecutor(addr)
                }
            }, ASYNC_RENAME_VERIFY_DELAY_MS, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    private fun cancelPendingRenameVerifyLocked() {
        pendingRenameVerifyFuture?.cancel(false)
        pendingRenameVerifyFuture = null
    }

    private fun closeProxyQuietly(adapter: BluetoothAdapter?, proxy: BluetoothHidDevice?) {
        if (adapter == null || proxy == null) return
        try {
            adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy)
        } catch (_: SecurityException) {
            // Permission revoked before proxy close; ignore safely.
        } catch (_: RuntimeException) {
            // Binder / adapter state error; ignore safely.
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
        val routeToGamepad = synchronized(stateLock) {
            controllerUiVisible ||
                stateMachine.state == HidConnectionState.CONNECTED ||
                stateMachine.state == HidConnectionState.CONNECTING ||
                wifiStateMachine.state == WifiConnectionState.CONNECTED ||
                wifiStateMachine.state == WifiConnectionState.CONNECTING
        }
        val launchIntent = if (routeToGamepad) {
            Intent().setClassName(this, GAMEPAD_ACTIVITY_CLASS).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            }
        } else {
            (packageManager.getLaunchIntentForPackage(packageName)
                ?: Intent().setClassName(this, MAIN_ACTIVITY_CLASS)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }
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
            if (transportMode == TransportMode.WIFI_XINPUT) {
                when (wifiStateMachine.state) {
                    WifiConnectionState.CONNECTED ->
                        "Wi-Fi XInput: ${wifiStateMachine.connectedHost?.pcName ?: "PC"}"
                    else -> "${wifiStateMachine.state.label} • Wi-Fi XInput"
                }
            } else {
                when (stateMachine.state) {
                    HidConnectionState.CONNECTED ->
                        "Connected to ${stateMachine.connectedDeviceName} (${stateMachine.activeProfile.displayName})"
                    else -> "${stateMachine.state.label} • ${stateMachine.activeProfile.displayName}"
                }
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
        syncSessionWakeLock()
        if (isDestroyed || !isForegroundStarted) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        runCatching { mgr.notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun syncSessionWakeLock() {
        if (!isDestroyed && hasActiveTransportConnection()) {
            acquireSessionWakeLock()
        } else {
            releaseSessionWakeLock()
        }
    }

    private fun acquireSessionWakeLock() {
        synchronized(wakeLockGuard) {
            val existing = sessionWakeLock
            if (existing?.isHeld == true) return
            runCatching {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
                val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidPad:HidSession").apply {
                    setReferenceCounted(false)
                    // 4-hour safety cap in case process terminates unexpectedly
                    acquire(4L * 60L * 60L * 1000L)
                }
                sessionWakeLock = lock
            }
        }
    }

    private fun releaseSessionWakeLock() {
        synchronized(wakeLockGuard) {
            val lock = sessionWakeLock
            sessionWakeLock = null
            if (lock != null) {
                runCatching {
                    if (lock.isHeld) {
                        lock.release()
                    }
                }
            }
        }
    }

    private fun demoteForegroundNotificationOnly() {
        releaseSessionWakeLock()
        if (isForegroundStarted) {
            runCatching {
                stopForeground(STOP_FOREGROUND_REMOVE)
            }
            isForegroundStarted = false
        }
    }

    private fun stopForegroundAndSelf() {
        demoteForegroundNotificationOnly()
        stopSelf()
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
            false
        } catch (_: IllegalStateException) {
            isForegroundStarted = false
            false
        }
    }
}
