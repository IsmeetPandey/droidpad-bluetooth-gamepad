package com.ismeetpandey.droidpad

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.ismeetpandey.droidpad.bluetooth.HidGamepadService
import com.ismeetpandey.droidpad.bluetooth.HidServiceSnapshot
import com.ismeetpandey.droidpad.hid.GamepadButtons
import com.ismeetpandey.droidpad.hid.GyroMath
import com.ismeetpandey.droidpad.hid.GyroMode
import com.ismeetpandey.droidpad.hid.HidInputMode
import com.ismeetpandey.droidpad.hid.TransportMode
import com.ismeetpandey.droidpad.ui.GamepadCanvasView
import com.ismeetpandey.droidpad.ui.PrefsStore
import com.ismeetpandey.droidpad.ui.WirelessConnectionOverlay
import kotlin.math.PI

class GamepadActivity : Activity(), SensorEventListener {

    private lateinit var prefs: PrefsStore
    private lateinit var canvasView: GamepadCanvasView
    private lateinit var connectionOverlay: WirelessConnectionOverlay
    private var sensorManager: SensorManager? = null
    private var hidService: HidGamepadService? = null
    private var isBound = false
    private var isSensorRegistered = false
    private var isControllerUiStarted = false
    private var isSnapshotListenerRegistered = false
    private var isOpeningSettings = false

    private var hasTiltBaseline = false
    private var tiltBaselineRollRad = 0f
    private var lastTiltRotation = Surface.ROTATION_0
    private var activeExitDialog: AlertDialog? = null
    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var gyroLeftX = 0f
    private var gyroRightX = 0f
    private var gyroRightY = 0f
    private var volumeUpPressed = false
    private var volumeDownPressed = false

    private val snapshotListener: (HidServiceSnapshot) -> Unit = { snap ->
        canvasView.updateConnectionHud(snap)
        connectionOverlay.render(snap)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? HidGamepadService.LocalBinder ?: return
            hidService = binder.getService().also { svc ->
                isBound = true
                if (isControllerUiStarted) {
                    registerSnapshotListenerIfNeeded()
                }
                connectionOverlay.bind(svc, prefs) {
                    onConnectionOverlayClosed()
                }
                svc.resumeSessionForGameplay(
                    mode = prefs.transportMode,
                    profile = prefs.effectiveProfile(),
                    rumble = prefs.rumbleEnabled,
                    spoofEnabled = prefs.spoofControllerNameEnabled,
                    uiVisible = isControllerUiStarted,
                    shouldAutoConnect = connectionOverlay.visibility != View.VISIBLE,
                    lastBtAddress = prefs.lastBtAddress,
                    lastWifiIp = prefs.lastWifiIp,
                    lastWifiPort = prefs.lastWifiPort,
                    lastWifiName = prefs.lastWifiName
                )
                svc.setHidInputMode(prefs.hidInputMode)
                canvasView.setHidInputMode(prefs.hidInputMode)
                canvasView.forceEmitCurrentState()
                svc.syncConnectionStateNow()
                snapshotListener(svc.getSnapshot())
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isSnapshotListenerRegistered = false
            hidService = null
            isBound = false
            connectionOverlay.bind(null, prefs)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsStore(this)
        if (prefs.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        canvasView = GamepadCanvasView(this).apply {
            setProfile(prefs.effectiveProfile())
            setLayout(prefs.controlLayout)
            setDeadzone(prefs.deadzoneFraction())
            setFloatingSticksEnabled(prefs.floatingSticksEnabled)
            setGyroMode(prefs.gyroMode)
            setHidInputMode(prefs.hidInputMode)

            onStateChanged = { state ->
                hidService?.sendGamepadState(state, 0f)
            }
            onHapticTick = {
                if (prefs.hapticsEnabled) triggerHapticTick()
            }
            onConnectionHudClicked = {
                unregisterGyroSensor()
                clearExternalInputs()
                canvasView.resetAllInputsAndNotify()
                connectionOverlay.open()
            }
            onInputModeCycleRequested = {
                val snap = hidService?.getSnapshot()
                if (snap?.transportMode == TransportMode.WIFI_XINPUT) {
                    Toast.makeText(this@GamepadActivity, "Wi-Fi XInput uses Xbox 360 Pad mode", Toast.LENGTH_SHORT).show()
                } else {
                    val next = HidInputMode.next(prefs.hidInputMode)
                    prefs.hidInputMode = next
                    canvasView.setHidInputMode(next)
                    hidService?.setHidInputMode(next)
                    Toast.makeText(this@GamepadActivity, next.displayLabel, Toast.LENGTH_SHORT).show()
                }
            }
            onGyroCycleRequested = {
                val next = GyroMode.next(prefs.gyroMode)
                applyGyroMode(next)
            }
            onGyroRecenterRequested = {
                recenterGyro()
            }
            onSettingsRequested = {
                openFullSettings()
            }
            onExitRequested = {
                confirmAndHandleExit()
            }
        }

        connectionOverlay = WirelessConnectionOverlay(this).apply {
            visibility = View.GONE
            bind(null, prefs) {
                onConnectionOverlayClosed()
            }
            onLayoutChanged = { layout ->
                canvasView.setLayout(layout)
            }
            onProfileChanged = { profile ->
                canvasView.setProfile(profile)
            }
            onGyroModeChanged = { mode ->
                applyGyroMode(mode)
            }
            onRecenterGyro = {
                recenterGyro()
            }
            onDiscoverableRequested = {
                requestBluetoothDiscoverable()
            }
            onEnableBluetoothRequested = {
                requestEnableBluetooth()
            }
            onOpenBluetoothSettingsRequested = {
                openBluetoothSettings()
            }
            onFullSettingsRequested = {
                openFullSettings()
            }
        }

        root.addView(
            canvasView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            connectionOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
        enableImmersiveMode()

        val serviceIntent = Intent(this, HidGamepadService::class.java)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        startHidForegroundServiceIfPermitted()
    }

    private fun ensureLiveHidServiceBound() {
        val existing = hidService
        if (existing != null && !existing.isAlive()) {
            unregisterSnapshotListener()
            if (isBound) {
                runCatching { unbindService(serviceConnection) }
                isBound = false
            }
            hidService = null
            bindService(Intent(this, HidGamepadService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
            startHidForegroundServiceIfPermitted()
        } else if (existing == null && !isBound) {
            bindService(Intent(this, HidGamepadService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
            startHidForegroundServiceIfPermitted()
        }
    }

    override fun onStart() {
        super.onStart()
        isControllerUiStarted = true
        applyWindowAndOrientationPrefs()
        ensureLiveHidServiceBound()
        hidService?.setControllerUiVisible(true)
        registerSnapshotListenerIfNeeded()
        hidService?.takeIf { it.isAlive() }?.getSnapshot()?.let { snapshotListener(it) }
    }

    override fun onResume() {
        super.onResume()
        isOpeningSettings = false
        ensureLiveHidServiceBound()
        syncFromPrefs()
        enableImmersiveMode()

        hidService?.takeIf { it.isAlive() }?.let { svc ->
            svc.resumeSessionForGameplay(
                mode = prefs.transportMode,
                profile = prefs.effectiveProfile(),
                rumble = prefs.rumbleEnabled,
                spoofEnabled = prefs.spoofControllerNameEnabled,
                uiVisible = true,
                shouldAutoConnect = connectionOverlay.visibility != View.VISIBLE,
                lastBtAddress = prefs.lastBtAddress,
                lastWifiIp = prefs.lastWifiIp,
                lastWifiPort = prefs.lastWifiPort,
                lastWifiName = prefs.lastWifiName
            )
            if (connectionOverlay.visibility == View.VISIBLE &&
                prefs.transportMode == com.ismeetpandey.droidpad.hid.TransportMode.WIFI_XINPUT
            ) {
                svc.startWifiDiscovery()
            }
            svc.syncConnectionStateNow()
            snapshotListener(svc.getSnapshot())
        }

        startHidForegroundServiceIfPermitted()
        registerGyroSensorIfNeeded()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveMode()
            registerGyroSensorIfNeeded()
            hidService?.takeIf { it.isAlive() }?.syncConnectionStateNow()
        } else {
            unregisterGyroSensor()
            clearExternalInputs()
            canvasView.resetAllInputsAndNotify()
        }
    }

    override fun onPause() {
        unregisterGyroSensor()
        clearExternalInputs()
        canvasView.resetAllInputsAndNotify()
        hidService?.sendEmptyReport()
        hidService?.stopWifiDiscovery()
        super.onPause()
    }

    override fun onStop() {
        isControllerUiStarted = false
        hidService?.setControllerUiVisible(false)
        unregisterSnapshotListener()
        if (!isOpeningSettings && !isChangingConfigurations) {
            hidService?.stopForegroundNotificationIfIdle()
        }
        super.onStop()
    }

    override fun onDestroy() {
        activeExitDialog?.dismiss()
        activeExitDialog = null
        unregisterGyroSensor()
        hidService?.sendEmptyReport()
        hidService?.setControllerUiVisible(false)
        if (isFinishing && !isChangingConfigurations) {
            hidService?.stopForegroundNotificationIfIdle()
        }
        unregisterSnapshotListener()
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        super.onDestroy()
    }

    private fun syncFromPrefs() {
        applyWindowAndOrientationPrefs()
        canvasView.setProfile(prefs.effectiveProfile())
        canvasView.setLayout(prefs.controlLayout)
        canvasView.setDeadzone(prefs.deadzoneFraction())
        canvasView.setFloatingSticksEnabled(prefs.floatingSticksEnabled)
        canvasView.setGyroMode(prefs.gyroMode)
        canvasView.setHidInputMode(prefs.hidInputMode)
        hidService?.setHidInputMode(prefs.hidInputMode)
        connectionOverlay.syncFromPrefs()
    }

    private fun applyWindowAndOrientationPrefs() {
        if (prefs.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        requestedOrientation = if (prefs.orientationLocked) {
            ActivityInfo.SCREEN_ORIENTATION_LOCKED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun registerSnapshotListenerIfNeeded() {
        val svc = hidService ?: return
        if (!isControllerUiStarted || isSnapshotListenerRegistered) return
        svc.addListener(snapshotListener)
        isSnapshotListenerRegistered = true
    }

    private fun unregisterSnapshotListener() {
        if (!isSnapshotListenerRegistered) return
        hidService?.removeListener(snapshotListener)
        isSnapshotListenerRegistered = false
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (connectionOverlay.visibility == View.VISIBLE) {
            connectionOverlay.close()
            return
        }
        super.onBackPressed()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isVolKey = code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
        if (isVolKey && (event.action == KeyEvent.ACTION_UP || (event.flags and KeyEvent.FLAG_CANCELED) != 0)) {
            val wasHeld = if (code == KeyEvent.KEYCODE_VOLUME_UP) {
                volumeUpPressed.also { volumeUpPressed = false }
            } else {
                volumeDownPressed.also { volumeDownPressed = false }
            }
            if (wasHeld) {
                pushExternalInputs()
                return true
            }
        }
        if (prefs.volumeTriggersEnabled && connectionOverlay.visibility != View.VISIBLE && isVolKey) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0 && (event.flags and KeyEvent.FLAG_CANCELED) == 0) {
                        if (code == KeyEvent.KEYCODE_VOLUME_UP) {
                            volumeUpPressed = true
                        } else {
                            volumeDownPressed = true
                        }
                        if (prefs.hapticsEnabled) triggerHapticTick()
                        pushExternalInputs()
                    }
                    return true
                }
                KeyEvent.ACTION_UP -> {
                    if (code == KeyEvent.KEYCODE_VOLUME_UP) {
                        volumeUpPressed = false
                    } else {
                        volumeDownPressed = false
                    }
                    pushExternalInputs()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (connectionOverlay.visibility == View.VISIBLE) return
        val mode = prefs.gyroMode
        if (mode == GyroMode.OFF) return

        val rotation = currentDisplayRotation()
        if (rotation != lastTiltRotation) {
            lastTiltRotation = rotation
            hasTiltBaseline = false
        }
        when (mode) {
            GyroMode.TILT_STEER -> {
                if (event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR &&
                    event.sensor.type != Sensor.TYPE_ROTATION_VECTOR
                ) {
                    return
                }
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                val (mappedX, mappedY) = GyroMath.tiltRemapAxes(rotation)
                SensorManager.remapCoordinateSystem(
                    rotationMatrix,
                    mappedX.toSensorAxis(),
                    mappedY.toSensorAxis(),
                    remappedMatrix
                )
                SensorManager.getOrientation(remappedMatrix, orientationAngles)
                val rawRoll = orientationAngles[2]
                if (!rawRoll.isFinite()) return
                if (!hasTiltBaseline) {
                    tiltBaselineRollRad = rawRoll
                    hasTiltBaseline = true
                    gyroLeftX = 0f
                } else {
                    var delta = rawRoll - tiltBaselineRollRad
                    while (delta > PI.toFloat()) delta -= (2.0 * PI).toFloat()
                    while (delta < -PI.toFloat()) delta += (2.0 * PI).toFloat()
                    val sens = prefs.gyroSensitivityFraction()
                    val maxTiltDeg = (38f / sens).coerceIn(15f, 75f)
                    gyroLeftX = GyroMath.computeTiltSteer(delta, maxTiltDeg = maxTiltDeg)
                }
                gyroRightX = 0f
                gyroRightY = 0f
                pushExternalInputs()
            }

            GyroMode.GYRO_AIM -> {
                if (event.sensor.type != Sensor.TYPE_GYROSCOPE) return
                val (ax, ay) = GyroMath.computeGyroAim(
                    gyroXRadPerSec = event.values[1],
                    gyroYRadPerSec = -event.values[0],
                    displayRotation = rotation,
                    sensitivity = prefs.gyroSensitivityFraction(),
                    invertY = prefs.gyroInvertY
                )
                gyroLeftX = 0f
                gyroRightX = ax
                gyroRightY = ay
                pushExternalInputs()
            }

            GyroMode.OFF -> Unit
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun applyGyroMode(mode: GyroMode) {
        prefs.gyroMode = mode
        canvasView.setGyroMode(mode)
        connectionOverlay.syncFromPrefs()
        gyroLeftX = 0f
        gyroRightX = 0f
        gyroRightY = 0f
        hasTiltBaseline = false
        pushExternalInputs()
        registerGyroSensorIfNeeded()
    }

    private fun recenterGyro() {
        hasTiltBaseline = false
        gyroLeftX = 0f
        gyroRightX = 0f
        gyroRightY = 0f
        pushExternalInputs()
        if (prefs.hapticsEnabled) triggerHapticTick()
    }

    private fun registerGyroSensorIfNeeded() {
        unregisterGyroSensor()
        if (connectionOverlay.visibility == View.VISIBLE) return
        val mgr = sensorManager ?: return
        val sensor = when (prefs.gyroMode) {
            GyroMode.OFF -> null
            GyroMode.TILT_STEER -> {
                hasTiltBaseline = false
                mgr.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
                    ?: mgr.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            }
            GyroMode.GYRO_AIM -> mgr.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        } ?: return

        isSensorRegistered = mgr.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun onConnectionOverlayClosed() {
        pushExternalInputs()
        registerGyroSensorIfNeeded()
    }

    private fun openFullSettings() {
        isOpeningSettings = true
        clearExternalInputs()
        canvasView.resetAllInputsAndNotify()
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
    }

    private fun GyroMath.DisplayAxis.toSensorAxis(): Int = when (this) {
        GyroMath.DisplayAxis.POS_X -> SensorManager.AXIS_X
        GyroMath.DisplayAxis.POS_Y -> SensorManager.AXIS_Y
        GyroMath.DisplayAxis.NEG_X -> SensorManager.AXIS_MINUS_X
        GyroMath.DisplayAxis.NEG_Y -> SensorManager.AXIS_MINUS_Y
    }

    private fun unregisterGyroSensor() {
        if (isSensorRegistered) {
            sensorManager?.unregisterListener(this)
            isSensorRegistered = false
        }
    }

    private fun clearExternalInputs() {
        gyroLeftX = 0f
        gyroRightX = 0f
        gyroRightY = 0f
        volumeUpPressed = false
        volumeDownPressed = false
        pushExternalInputs()
    }

    private fun pushExternalInputs() {
        var keyMask = 0
        if (volumeDownPressed) keyMask = keyMask or (1 shl GamepadButtons.BIT_L1)
        if (volumeUpPressed) keyMask = keyMask or (1 shl GamepadButtons.BIT_R1)
        canvasView.setExternalInputs(
            gyroLeftX = gyroLeftX,
            gyroRightX = gyroRightX,
            gyroRightY = gyroRightY,
            keyButtonsMask = keyMask,
            keyLeftTrigger = 0f,
            keyRightTrigger = 0f
        )
    }

    private fun requestBluetoothDiscoverable() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, "Grant Bluetooth permissions in Settings first", Toast.LENGTH_SHORT).show()
            return
        }
        val discoverableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
        }
        isOpeningSettings = true
        try {
            startActivity(discoverableIntent)
        } catch (_: SecurityException) {
            isOpeningSettings = false
            Toast.makeText(this, "Grant Bluetooth permissions in Settings first", Toast.LENGTH_SHORT).show()
        } catch (_: ActivityNotFoundException) {
            isOpeningSettings = false
            Toast.makeText(this, "Bluetooth discoverability unavailable on this device", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestEnableBluetooth() {
        if (!hasBluetoothConnectPermission()) {
            Toast.makeText(this, "Grant Bluetooth permissions in Settings first", Toast.LENGTH_SHORT).show()
            return
        }
        isOpeningSettings = true
        try {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (_: SecurityException) {
            isOpeningSettings = false
            Toast.makeText(this, "Grant Bluetooth permissions in Settings first", Toast.LENGTH_SHORT).show()
        } catch (_: ActivityNotFoundException) {
            isOpeningSettings = false
            openBluetoothSettings()
        }
    }

    private fun openBluetoothSettings() {
        isOpeningSettings = true
        try {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            isOpeningSettings = false
            Toast.makeText(this, "Bluetooth settings unavailable on this device", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun currentDisplayRotation(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            windowManager.defaultDisplay.rotation
        }

    private fun startHidForegroundServiceIfPermitted() {
        val permitted = if (prefs.transportMode == com.ismeetpandey.droidpad.hid.TransportMode.WIFI_XINPUT) {
            hasWifiMulticastPermission()
        } else {
            hasBluetoothConnectPermission()
        }
        if (!permitted) return
        runCatching {
            ContextCompat.startForegroundService(this, Intent(this, HidGamepadService::class.java))
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED

    private fun hasWifiMulticastPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.INTERNET
        ) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CHANGE_WIFI_MULTICAST_STATE
            ) == PackageManager.PERMISSION_GRANTED

    private fun confirmAndHandleExit() {
        activeExitDialog?.dismiss()
        activeExitDialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Leave Gamepad?")
            .setMessage("Choose whether to return to Setup or exit completely and restore your phone's Bluetooth name & state.")
            .setNegativeButton("Keep Playing", null)
            .setNeutralButton("Back to Setup") { _, _ ->
                clearExternalInputs()
                canvasView.resetAllInputsAndNotify()
                hidService?.sendEmptyReport()
                hidService?.disconnectCurrentDevice()
                hidService?.disconnectWifiHost()
                hidService?.stopWifiDiscovery()
                hidService?.stopForegroundNotificationIfIdle()
                if (isTaskRoot) {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                }
                finish()
            }
            .setPositiveButton("Exit & Restore BT") { _, _ ->
                clearExternalInputs()
                canvasView.resetAllInputsAndNotify()
                hidService?.sendEmptyReport()
                val svc = hidService
                if (svc != null && svc.isAlive()) {
                    svc.exitAndRestoreBluetooth(disableBluetooth = true) { turnedOff ->
                        if (!turnedOff && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            Toast.makeText(
                                this,
                                "Bluetooth name restored & disconnected (Android 13+ requires manual BT toggle off)",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        finishAffinity()
                    }
                } else {
                    finishAffinity()
                }
            }
            .setOnDismissListener { activeExitDialog = null }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun triggerHapticTick() {
        if (::canvasView.isInitialized) {
            canvasView.performHapticFeedback(
                HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            )
        }
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        } ?: return
        if (!vibrator.hasVibrator()) return
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
        } else {
            VibrationEffect.createOneShot(20L, 190)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_TOUCH)
                    .build()
                vibrator.vibrate(effect, attrs)
            } else {
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                vibrator.vibrate(effect, audioAttrs)
            }
        } catch (_: RuntimeException) {
            // Fallback already executed via View.performHapticFeedback above.
        }
    }

    @Suppress("DEPRECATION")
    private fun enableImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
        }
    }
}
