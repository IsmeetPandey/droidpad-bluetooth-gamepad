package com.ismeetpandey.droidpad

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.ismeetpandey.droidpad.bluetooth.HidConnectionState
import com.ismeetpandey.droidpad.bluetooth.HidGamepadService
import com.ismeetpandey.droidpad.bluetooth.HidServiceSnapshot
import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.ui.PrefsStore

class MainActivity : Activity() {

    companion object {
        private const val REQ_PERMISSIONS = 100
    }

    private lateinit var prefs: PrefsStore
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var cardPermissions: LinearLayout
    private lateinit var profileContainer: LinearLayout
    private lateinit var pairedDevicesContainer: LinearLayout
    private lateinit var tvDeadzoneLabel: TextView
    private lateinit var seekDeadzone: SeekBar
    private lateinit var switchHaptics: Switch

    private var hidService: HidGamepadService? = null
    private var isBound = false
    private val profileCardViews = mutableMapOf<ControllerProfile, LinearLayout>()

    private val snapshotListener: (HidServiceSnapshot) -> Unit = { snap ->
        renderSnapshot(snap)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? HidGamepadService.LocalBinder ?: return
            hidService = binder.getService().also { svc ->
                svc.setProfile(prefs.profile)
                svc.addListener(snapshotListener)
                svc.refreshEnvironmentAndRegister()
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
        setContentView(R.layout.activity_main)
        prefs = PrefsStore(this)

        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        cardPermissions = findViewById(R.id.cardPermissions)
        profileContainer = findViewById(R.id.profileContainer)
        pairedDevicesContainer = findViewById(R.id.pairedDevicesContainer)
        tvDeadzoneLabel = findViewById(R.id.tvDeadzoneLabel)
        seekDeadzone = findViewById(R.id.seekDeadzone)
        switchHaptics = findViewById(R.id.switchHaptics)

        buildProfileCards()
        setupControls()
        startAndBindHidService()
        updatePermissionCardVisibility()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionCardVisibility()
        startHidForegroundServiceIfPermitted()
        hidService?.refreshEnvironmentAndRegister()
    }

    override fun onDestroy() {
        hidService?.removeListener(snapshotListener)
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSIONS) {
            updatePermissionCardVisibility()
            startHidForegroundServiceIfPermitted()
            hidService?.refreshEnvironmentAndRegister()
        }
    }

    private fun startAndBindHidService() {
        val intent = Intent(this, HidGamepadService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        startHidForegroundServiceIfPermitted()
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

    private fun setupControls() {
        findViewById<Button>(R.id.btnGrantPermissions).setOnClickListener {
            requestMissingPermissions()
        }
        findViewById<Button>(R.id.btnDiscoverable).setOnClickListener {
            val missingBt = missingBluetoothPermissions()
            if (missingBt.isNotEmpty()) {
                ActivityCompat.requestPermissions(this, missingBt, REQ_PERMISSIONS)
                return@setOnClickListener
            }
            val discoverableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
            }
            try {
                startActivity(discoverableIntent)
            } catch (_: SecurityException) {
                requestMissingPermissions()
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "Bluetooth discoverability unavailable on this device", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.btnRefreshDevices).setOnClickListener {
            hidService?.refreshEnvironmentAndRegister()
        }
        findViewById<Button>(R.id.btnLaunchGamepad).setOnClickListener {
            startActivity(Intent(this, GamepadActivity::class.java))
        }

        val initialDz = prefs.deadzonePercent
        tvDeadzoneLabel.text = "Stick Deadzone: $initialDz%"
        seekDeadzone.progress = initialDz - 5
        seekDeadzone.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (progress + 5).coerceIn(5, 30)
                prefs.deadzonePercent = pct
                tvDeadzoneLabel.text = "Stick Deadzone: $pct%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        switchHaptics.isChecked = prefs.hapticsEnabled
        switchHaptics.setOnCheckedChangeListener { _, isChecked ->
            prefs.hapticsEnabled = isChecked
        }
    }

    private fun buildProfileCards() {
        profileContainer.removeAllViews()
        profileCardViews.clear()
        val dp = resources.displayMetrics.density

        for (profile in ControllerProfile.values()) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
                layoutParams = lp
                setOnClickListener {
                    prefs.profile = profile
                    highlightSelectedProfile(profile)
                    hidService?.setProfile(profile)
                }
            }
            val title = TextView(this).apply {
                text = "${profile.displayName}  •  ${profile.sdpName}"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val sub = TextView(this).apply {
                text = profile.subtitle
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 12f
            }
            card.addView(title)
            card.addView(sub)
            profileContainer.addView(card)
            profileCardViews[profile] = card
        }
        highlightSelectedProfile(prefs.profile)
    }

    private fun highlightSelectedProfile(selected: ControllerProfile) {
        for ((prof, view) in profileCardViews) {
            view.setBackgroundResource(
                if (prof == selected) R.drawable.bg_card_selected else R.drawable.bg_card
            )
        }
    }

    private fun renderSnapshot(snap: HidServiceSnapshot) {
        val statusColor = when (snap.state) {
            HidConnectionState.CONNECTED -> R.color.status_green
            HidConnectionState.CONNECTING, HidConnectionState.REGISTERING -> R.color.status_amber
            HidConnectionState.ERROR, HidConnectionState.BT_DISABLED, HidConnectionState.UNSUPPORTED -> R.color.status_red
            else -> R.color.accent_cyan
        }
        tvStatusTitle.setTextColor(ContextCompat.getColor(this, statusColor))
        tvStatusTitle.text = when (snap.state) {
            HidConnectionState.CONNECTED -> "Connected to ${snap.connectedDeviceName}"
            else -> snap.state.label
        }
        val err = snap.errorMessage?.let { " • $it" } ?: ""
        tvStatusDetail.text = "Profile: ${snap.activeProfile.displayName} • ${snap.reportHz} Hz$err"
        highlightSelectedProfile(snap.activeProfile)

        pairedDevicesContainer.removeAllViews()
        val dp = resources.displayMetrics.density
        if (snap.pairedDevices.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No paired hosts yet. Tap Make Discoverable and pair from your laptop/PC Bluetooth menu."
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 12f
            }
            pairedDevicesContainer.addView(empty)
            return
        }

        for (device in snap.pairedDevices) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = device.name
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 14f
            })
            info.addView(TextView(this).apply {
                text = device.address
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 11f
            })
            val btn = Button(this).apply {
                text = if (device.isConnected) "Disconnect" else "Connect"
                isAllCaps = false
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.accent_cyan))
                setBackgroundResource(R.drawable.bg_secondary_button)
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                setOnClickListener {
                    if (device.isConnected) {
                        hidService?.disconnectCurrentDevice()
                    } else {
                        hidService?.connectDevice(device.address)
                    }
                }
            }
            row.addView(info)
            row.addView(btn)
            pairedDevicesContainer.addView(row)
        }
    }

    private fun requiredBluetoothPermissions(): Array<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list += Manifest.permission.BLUETOOTH_CONNECT
            list += Manifest.permission.BLUETOOTH_ADVERTISE
            list += Manifest.permission.BLUETOOTH_SCAN
        }
        return list.toTypedArray()
    }

    private fun requiredRuntimePermissions(): Array<String> {
        val list = requiredBluetoothPermissions().toMutableList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list += Manifest.permission.POST_NOTIFICATIONS
        }
        return list.toTypedArray()
    }

    private fun missingBluetoothPermissions(): Array<String> =
        requiredBluetoothPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()

    private fun missingPermissions(): Array<String> =
        requiredRuntimePermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()

    private fun updatePermissionCardVisibility() {
        val missingBt = missingBluetoothPermissions()
        cardPermissions.visibility = if (missingBt.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun requestMissingPermissions() {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing, REQ_PERMISSIONS)
        }
    }
}
