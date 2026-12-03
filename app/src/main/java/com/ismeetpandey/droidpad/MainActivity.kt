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
import android.widget.EditText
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
import com.ismeetpandey.droidpad.hid.ControlLayout
import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.GyroMode
import com.ismeetpandey.droidpad.hid.TransportMode
import com.ismeetpandey.droidpad.hid.WifiXInputProtocol
import com.ismeetpandey.droidpad.ui.PrefsStore
import com.ismeetpandey.droidpad.wifi.WifiConnectionState

class MainActivity : Activity() {

    companion object {
        private const val REQ_PERMISSIONS = 100
        const val EXTRA_OPEN_SETTINGS = "extra_open_settings"
    }

    private lateinit var prefs: PrefsStore
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var cardPermissions: LinearLayout
    private lateinit var transportContainer: LinearLayout
    private lateinit var cardWifiHosts: LinearLayout
    private lateinit var tvMainWifiStatus: TextView
    private lateinit var mainWifiHostsContainer: LinearLayout
    private lateinit var etMainWifiIp: EditText
    private lateinit var etMainWifiPort: EditText
    private lateinit var cardBluetoothHosts: LinearLayout
    private lateinit var layoutContainer: LinearLayout
    private lateinit var profileContainer: LinearLayout
    private lateinit var pairedDevicesContainer: LinearLayout

    private lateinit var btnMainGyroOff: Button
    private lateinit var btnMainGyroTilt: Button
    private lateinit var btnMainGyroAim: Button
    private lateinit var tvGyroSensLabel: TextView
    private lateinit var seekGyroSensitivity: SeekBar

    private lateinit var tvDeadzoneLabel: TextView
    private lateinit var seekDeadzone: SeekBar
    private lateinit var switchInstantLaunch: Switch
    private lateinit var switchFloatingSticks: Switch
    private lateinit var switchVolumeTriggers: Switch
    private lateinit var switchRumble: Switch
    private lateinit var switchHaptics: Switch

    private var hidService: HidGamepadService? = null
    private var isBound = false
    private var isActivityResumed = false
    private val transportCardViews = mutableMapOf<TransportMode, LinearLayout>()
    private val layoutCardViews = mutableMapOf<ControlLayout, LinearLayout>()
    private val profileCardViews = mutableMapOf<ControllerProfile, LinearLayout>()

    private val snapshotListener: (HidServiceSnapshot) -> Unit = { snap ->
        renderSnapshot(snap)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? HidGamepadService.LocalBinder ?: return
            hidService = binder.getService().also { svc ->
                svc.setTransportMode(prefs.transportMode)
                svc.setProfile(prefs.profile)
                svc.setRumbleEnabled(prefs.rumbleEnabled)
                svc.addListener(snapshotListener)
                svc.refreshEnvironmentAndRegister()
                if (isActivityResumed && prefs.transportMode == TransportMode.WIFI_XINPUT) {
                    svc.startWifiDiscovery()
                }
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
        prefs = PrefsStore(this)

        val openSettings = intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)
        if (!openSettings && prefs.instantLaunchEnabled && canStartActiveTransport()) {
            startActivity(
                Intent(this, GamepadActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
            return
        }

        setContentView(R.layout.activity_main)

        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        cardPermissions = findViewById(R.id.cardPermissions)
        transportContainer = findViewById(R.id.transportContainer)
        cardWifiHosts = findViewById(R.id.cardWifiHosts)
        tvMainWifiStatus = findViewById(R.id.tvMainWifiStatus)
        mainWifiHostsContainer = findViewById(R.id.mainWifiHostsContainer)
        etMainWifiIp = findViewById(R.id.etMainWifiIp)
        etMainWifiPort = findViewById(R.id.etMainWifiPort)
        cardBluetoothHosts = findViewById(R.id.cardBluetoothHosts)
        layoutContainer = findViewById(R.id.layoutContainer)
        profileContainer = findViewById(R.id.profileContainer)
        pairedDevicesContainer = findViewById(R.id.pairedDevicesContainer)

        btnMainGyroOff = findViewById(R.id.btnMainGyroOff)
        btnMainGyroTilt = findViewById(R.id.btnMainGyroTilt)
        btnMainGyroAim = findViewById(R.id.btnMainGyroAim)
        tvGyroSensLabel = findViewById(R.id.tvGyroSensLabel)
        seekGyroSensitivity = findViewById(R.id.seekGyroSensitivity)

        tvDeadzoneLabel = findViewById(R.id.tvDeadzoneLabel)
        seekDeadzone = findViewById(R.id.seekDeadzone)
        switchInstantLaunch = findViewById(R.id.switchInstantLaunch)
        switchFloatingSticks = findViewById(R.id.switchFloatingSticks)
        switchVolumeTriggers = findViewById(R.id.switchVolumeTriggers)
        switchRumble = findViewById(R.id.switchRumble)
        switchHaptics = findViewById(R.id.switchHaptics)

        buildTransportCards()
        buildLayoutCards()
        buildProfileCards()
        setupControls()
        startAndBindHidService()
        updatePermissionCardVisibility()
        updateTransportHostCardVisibility(prefs.transportMode)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        if (!::tvStatusTitle.isInitialized) return
        updatePermissionCardVisibility()
        startHidForegroundServiceIfPermitted()
        hidService?.refreshEnvironmentAndRegister()
        if (prefs.transportMode == TransportMode.WIFI_XINPUT) {
            hidService?.startWifiDiscovery()
        }
        highlightSelectedTransport(prefs.transportMode)
        highlightSelectedLayout(prefs.controlLayout)
        highlightSelectedProfile(prefs.profile)
        highlightGyroMode(prefs.gyroMode)
        updateTransportHostCardVisibility(prefs.transportMode)
    }

    override fun onPause() {
        isActivityResumed = false
        hidService?.stopWifiDiscovery()
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing && isTaskRoot) {
            hidService?.stopForegroundNotificationIfIdle()
        }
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
            val openSettings = intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)
            if (!openSettings && prefs.instantLaunchEnabled && canStartActiveTransport()) {
                startActivity(
                    Intent(this, GamepadActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
                finish()
            }
        }
    }

    private fun launchGamepad() {
        startActivity(
            Intent(this, GamepadActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        if (intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
            finish()
        }
    }

    private fun startAndBindHidService() {
        val intent = Intent(this, HidGamepadService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        startHidForegroundServiceIfPermitted()
    }

    private fun startHidForegroundServiceIfPermitted() {
        if (!hasBluetoothConnectPermission() && !hasWifiMulticastPermission()) return
        runCatching {
            ContextCompat.startForegroundService(this, Intent(this, HidGamepadService::class.java))
        }
    }

    private fun canStartActiveTransport(): Boolean =
        if (prefs.transportMode == TransportMode.WIFI_XINPUT) {
            hasWifiMulticastPermission()
        } else {
            missingBluetoothPermissions().isEmpty()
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

    private fun setupControls() {
        findViewById<Button>(R.id.btnGrantPermissions).setOnClickListener {
            requestMissingPermissions()
        }

        findViewById<Button>(R.id.btnMainScanWifi).setOnClickListener {
            hidService?.startWifiDiscovery()
        }

        if (!prefs.lastWifiIp.isNullOrBlank()) {
            etMainWifiIp.setText(prefs.lastWifiIp)
        }
        etMainWifiPort.setText(prefs.lastWifiPort.toString())

        findViewById<Button>(R.id.btnMainWifiConnect).setOnClickListener {
            val ip = etMainWifiIp.text.toString().trim()
            val port = etMainWifiPort.text.toString().trim().toIntOrNull()
                ?: WifiXInputProtocol.DEFAULT_DATA_PORT
            if (ip.isEmpty() || port !in 1..65535) {
                Toast.makeText(this, "Enter a valid PC IP address and port (1-65535)", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.lastWifiIp = ip
            prefs.lastWifiPort = port
            prefs.lastWifiName = ip
            prefs.transportMode = TransportMode.WIFI_XINPUT
            highlightSelectedTransport(TransportMode.WIFI_XINPUT)
            updateTransportHostCardVisibility(TransportMode.WIFI_XINPUT)
            hidService?.setTransportMode(TransportMode.WIFI_XINPUT)
            hidService?.connectWifiManual(ip, port)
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
            launchGamepad()
        }

        btnMainGyroOff.setOnClickListener { selectGyroMode(GyroMode.OFF) }
        btnMainGyroTilt.setOnClickListener { selectGyroMode(GyroMode.TILT_STEER) }
        btnMainGyroAim.setOnClickListener { selectGyroMode(GyroMode.GYRO_AIM) }
        highlightGyroMode(prefs.gyroMode)

        val initialGyroSens = prefs.gyroSensitivityPercent
        tvGyroSensLabel.text = "Gyro Sensitivity: $initialGyroSens%"
        seekGyroSensitivity.progress = initialGyroSens - 50
        seekGyroSensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (progress + 50).coerceIn(50, 200)
                prefs.gyroSensitivityPercent = pct
                tvGyroSensLabel.text = "Gyro Sensitivity: $pct%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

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

        switchInstantLaunch.isChecked = prefs.instantLaunchEnabled
        switchInstantLaunch.setOnCheckedChangeListener { _, isChecked ->
            prefs.instantLaunchEnabled = isChecked
        }

        switchFloatingSticks.isChecked = prefs.floatingSticksEnabled
        switchFloatingSticks.setOnCheckedChangeListener { _, isChecked ->
            prefs.floatingSticksEnabled = isChecked
        }

        switchVolumeTriggers.isChecked = prefs.volumeTriggersEnabled
        switchVolumeTriggers.setOnCheckedChangeListener { _, isChecked ->
            prefs.volumeTriggersEnabled = isChecked
        }

        switchRumble.isChecked = prefs.rumbleEnabled
        switchRumble.setOnCheckedChangeListener { _, isChecked ->
            prefs.rumbleEnabled = isChecked
            hidService?.setRumbleEnabled(isChecked)
        }

        switchHaptics.isChecked = prefs.hapticsEnabled
        switchHaptics.setOnCheckedChangeListener { _, isChecked ->
            prefs.hapticsEnabled = isChecked
        }
    }

    private fun buildTransportCards() {
        transportContainer.removeAllViews()
        transportCardViews.clear()
        val dp = resources.displayMetrics.density

        for (mode in TransportMode.values()) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
                layoutParams = lp
                setOnClickListener {
                    prefs.transportMode = mode
                    highlightSelectedTransport(mode)
                    updateTransportHostCardVisibility(mode)
                    hidService?.setTransportMode(mode)
                    if (mode == TransportMode.WIFI_XINPUT) {
                        hidService?.startWifiDiscovery()
                    }
                    updatePermissionCardVisibility()
                }
            }
            val title = TextView(this).apply {
                text = mode.displayName
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val sub = TextView(this).apply {
                text = mode.subtitle
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 12f
            }
            card.addView(title)
            card.addView(sub)
            transportContainer.addView(card)
            transportCardViews[mode] = card
        }
        highlightSelectedTransport(prefs.transportMode)
    }

    private fun highlightSelectedTransport(selected: TransportMode) {
        for ((mode, view) in transportCardViews) {
            view.setBackgroundResource(
                if (mode == selected) R.drawable.bg_card_selected else R.drawable.bg_card
            )
        }
    }

    private fun updateTransportHostCardVisibility(mode: TransportMode) {
        val isWifi = mode == TransportMode.WIFI_XINPUT
        cardWifiHosts.visibility = if (isWifi) View.VISIBLE else View.GONE
        cardBluetoothHosts.visibility = if (isWifi) View.GONE else View.VISIBLE
    }

    private fun buildLayoutCards() {
        layoutContainer.removeAllViews()
        layoutCardViews.clear()
        val dp = resources.displayMetrics.density

        for (layout in ControlLayout.values()) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
                layoutParams = lp
                setOnClickListener {
                    prefs.controlLayout = layout
                    highlightSelectedLayout(layout)
                }
            }
            val title = TextView(this).apply {
                text = layout.displayName
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val sub = TextView(this).apply {
                text = layout.subtitle
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 12f
            }
            card.addView(title)
            card.addView(sub)
            layoutContainer.addView(card)
            layoutCardViews[layout] = card
        }
        highlightSelectedLayout(prefs.controlLayout)
    }

    private fun highlightSelectedLayout(selected: ControlLayout) {
        for ((layout, view) in layoutCardViews) {
            view.setBackgroundResource(
                if (layout == selected) R.drawable.bg_card_selected else R.drawable.bg_card
            )
        }
    }

    private fun selectGyroMode(mode: GyroMode) {
        prefs.gyroMode = mode
        highlightGyroMode(mode)
    }

    private fun highlightGyroMode(mode: GyroMode) {
        btnMainGyroOff.setBackgroundResource(if (mode == GyroMode.OFF) R.drawable.bg_card_selected else R.drawable.bg_card)
        btnMainGyroTilt.setBackgroundResource(if (mode == GyroMode.TILT_STEER) R.drawable.bg_card_selected else R.drawable.bg_card)
        btnMainGyroAim.setBackgroundResource(if (mode == GyroMode.GYRO_AIM) R.drawable.bg_card_selected else R.drawable.bg_card)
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
        val isWifi = snap.transportMode == TransportMode.WIFI_XINPUT
        highlightSelectedTransport(snap.transportMode)
        updateTransportHostCardVisibility(snap.transportMode)
        highlightSelectedProfile(snap.activeProfile)

        if (isWifi) {
            val wifiColor = when (snap.wifiState) {
                WifiConnectionState.CONNECTED -> R.color.status_green
                WifiConnectionState.CONNECTING, WifiConnectionState.DISCOVERING -> R.color.status_amber
                WifiConnectionState.ERROR -> R.color.status_red
                WifiConnectionState.IDLE -> R.color.accent_cyan
            }
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, wifiColor))
            tvStatusTitle.text = when (snap.wifiState) {
                WifiConnectionState.CONNECTED ->
                    "Connected to ${snap.connectedWifiHost?.pcName ?: "PC"} (Wi-Fi)"
                else -> snap.wifiState.label
            }
            val err = snap.errorMessage?.let { " • $it" } ?: ""
            tvStatusDetail.text = "Transport: Same-Wi-Fi XInput • ${snap.reportHz} Hz$err"
        } else {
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
        }

        renderWifiHosts(snap)
        renderPairedBtDevices(snap)
    }

    private fun renderWifiHosts(snap: HidServiceSnapshot) {
        val wifiColor = when (snap.wifiState) {
            WifiConnectionState.CONNECTED -> R.color.status_green
            WifiConnectionState.CONNECTING, WifiConnectionState.DISCOVERING -> R.color.status_amber
            WifiConnectionState.ERROR -> R.color.status_red
            WifiConnectionState.IDLE -> R.color.text_secondary
        }
        tvMainWifiStatus.setTextColor(ContextCompat.getColor(this, wifiColor))
        tvMainWifiStatus.text = when (snap.wifiState) {
            WifiConnectionState.CONNECTED ->
                "Connected to ${snap.connectedWifiHost?.pcName} (${snap.connectedWifiHost?.hostIp}) • ${snap.reportHz} Hz"
            WifiConnectionState.ERROR ->
                snap.errorMessage ?: snap.wifiState.label
            else -> snap.wifiState.label
        }

        mainWifiHostsContainer.removeAllViews()
        val dp = resources.displayMetrics.density
        if (snap.discoveredWifiHosts.isEmpty()) {
            mainWifiHostsContainer.addView(TextView(this).apply {
                text = "No PC XInput Bridge discovered yet. Launch Run-DroidPad-XInput-Bridge.bat on your Windows PC and tap Scan LAN."
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 12f
            })
            return
        }

        for (host in snap.discoveredWifiHosts) {
            val isConnected = snap.wifiState == WifiConnectionState.CONNECTED &&
                snap.connectedWifiHost?.hostIp == host.hostIp &&
                snap.connectedWifiHost.udpPort == host.udpPort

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
                text = host.pcName
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 14f
            })
            info.addView(TextView(this).apply {
                text = "${host.hostIp}:${host.udpPort}"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 11f
            })
            val btn = Button(this).apply {
                text = if (isConnected) "Disconnect" else "Connect"
                isAllCaps = false
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.accent_cyan))
                setBackgroundResource(R.drawable.bg_secondary_button)
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                setOnClickListener {
                    if (isConnected) {
                        hidService?.disconnectWifiHost()
                    } else {
                        prefs.lastWifiIp = host.hostIp
                        prefs.lastWifiPort = host.udpPort
                        prefs.lastWifiName = host.pcName
                        prefs.transportMode = TransportMode.WIFI_XINPUT
                        hidService?.setTransportMode(TransportMode.WIFI_XINPUT)
                        hidService?.connectWifiHost(host)
                    }
                }
            }
            row.addView(info)
            row.addView(btn)
            mainWifiHostsContainer.addView(row)
        }
    }

    private fun renderPairedBtDevices(snap: HidServiceSnapshot) {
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
                        prefs.lastBtAddress = device.address
                        prefs.transportMode = TransportMode.BLUETOOTH_HID
                        hidService?.setTransportMode(TransportMode.BLUETOOTH_HID)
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
        val needsBt = prefs.transportMode == TransportMode.BLUETOOTH_HID
        cardPermissions.visibility = if (needsBt && missingBt.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun requestMissingPermissions() {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing, REQ_PERMISSIONS)
        }
    }
}
