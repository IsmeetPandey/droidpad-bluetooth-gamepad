package com.ismeetpandey.droidpad

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.ismeetpandey.droidpad.bluetooth.HidGamepadService
import com.ismeetpandey.droidpad.bluetooth.HidServiceSnapshot
import com.ismeetpandey.droidpad.ui.GamepadCanvasView
import com.ismeetpandey.droidpad.ui.PrefsStore

class GamepadActivity : Activity() {

    private lateinit var prefs: PrefsStore
    private lateinit var canvasView: GamepadCanvasView
    private var hidService: HidGamepadService? = null
    private var isBound = false

    private val snapshotListener: (HidServiceSnapshot) -> Unit = { snap ->
        canvasView.updateConnectionHud(snap)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? HidGamepadService.LocalBinder ?: return
            hidService = binder.getService().also {
                it.addListener(snapshotListener)
            }
            isBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            hidService = null
            isBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = PrefsStore(this)

        canvasView = GamepadCanvasView(this).apply {
            setProfile(prefs.profile)
            setDeadzone(prefs.deadzoneFraction())
            onStateChanged = { state ->
                hidService?.sendGamepadState(state, prefs.deadzoneFraction())
            }
            onHapticTick = {
                if (prefs.hapticsEnabled) triggerHapticTick()
            }
            onExitRequested = {
                hidService?.sendEmptyReport()
                finish()
            }
        }
        setContentView(canvasView)
        enableImmersiveMode()

        val serviceIntent = Intent(this, HidGamepadService::class.java)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        startHidForegroundServiceIfPermitted()
    }

    override fun onResume() {
        super.onResume()
        startHidForegroundServiceIfPermitted()
        hidService?.refreshEnvironmentAndRegister()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    override fun onPause() {
        super.onPause()
        hidService?.sendEmptyReport()
    }

    override fun onDestroy() {
        hidService?.sendEmptyReport()
        hidService?.removeListener(snapshotListener)
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        super.onDestroy()
    }

    private fun startHidForegroundServiceIfPermitted() {
        if (!hasBluetoothConnectPermission()) return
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

    private fun triggerHapticTick() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java)
        } ?: return
        vibrator.vibrate(VibrationEffect.createOneShot(12L, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    @Suppress("DEPRECATION")
    private fun enableImmersiveMode() {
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
