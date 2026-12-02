package com.ismeetpandey.droidpad.ui

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.ismeetpandey.droidpad.R
import com.ismeetpandey.droidpad.bluetooth.HidConnectionState
import com.ismeetpandey.droidpad.bluetooth.HidGamepadService
import com.ismeetpandey.droidpad.bluetooth.HidServiceSnapshot
import com.ismeetpandey.droidpad.hid.ControlLayout
import com.ismeetpandey.droidpad.hid.GyroMode
import com.ismeetpandey.droidpad.hid.TransportMode
import com.ismeetpandey.droidpad.hid.WifiXInputProtocol
import com.ismeetpandey.droidpad.wifi.WifiConnectionState

class WirelessConnectionOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onLayoutChanged: ((ControlLayout) -> Unit)? = null
    var onGyroModeChanged: ((GyroMode) -> Unit)? = null
    var onRecenterGyro: (() -> Unit)? = null
    var onDiscoverableRequested: (() -> Unit)? = null
    var onFullSettingsRequested: (() -> Unit)? = null
    var onCloseRequested: (() -> Unit)? = null

    private var hidService: HidGamepadService? = null
    private var prefs: PrefsStore? = null

    private val btnModeBluetooth: Button
    private val btnModeWifi: Button
    private val sectionWifiOverlay: LinearLayout
    private val sectionBluetoothOverlay: LinearLayout
    private val tvOverlayWifiStatus: TextView
    private val btnScanWifi: Button
    private val overlayWifiHostsContainer: LinearLayout
    private val etManualIp: EditText
    private val etManualPort: EditText
    private val btnConnectManualIp: Button
    private val tvOverlayBtStatus: TextView
    private val btnOverlayDiscoverable: Button
    private val overlayBtDevicesContainer: LinearLayout

    private val btnLayoutPro: Button
    private val btnLayoutRacing: Button
    private val btnLayoutArcade: Button

    private val btnGyroOff: Button
    private val btnGyroTilt: Button
    private val btnGyroAim: Button
    private val btnOverlayRecenterGyro: Button

    init {
        LayoutInflater.from(context).inflate(R.layout.overlay_wireless_connection, this, true)

        btnModeBluetooth = findViewById(R.id.btnModeBluetooth)
        btnModeWifi = findViewById(R.id.btnModeWifi)
        sectionWifiOverlay = findViewById(R.id.sectionWifiOverlay)
        sectionBluetoothOverlay = findViewById(R.id.sectionBluetoothOverlay)
        tvOverlayWifiStatus = findViewById(R.id.tvOverlayWifiStatus)
        btnScanWifi = findViewById(R.id.btnScanWifi)
        overlayWifiHostsContainer = findViewById(R.id.overlayWifiHostsContainer)
        etManualIp = findViewById(R.id.etManualIp)
        etManualPort = findViewById(R.id.etManualPort)
        btnConnectManualIp = findViewById(R.id.btnConnectManualIp)
        tvOverlayBtStatus = findViewById(R.id.tvOverlayBtStatus)
        btnOverlayDiscoverable = findViewById(R.id.btnOverlayDiscoverable)
        overlayBtDevicesContainer = findViewById(R.id.overlayBtDevicesContainer)

        btnLayoutPro = findViewById(R.id.btnLayoutPro)
        btnLayoutRacing = findViewById(R.id.btnLayoutRacing)
        btnLayoutArcade = findViewById(R.id.btnLayoutArcade)

        btnGyroOff = findViewById(R.id.btnGyroOff)
        btnGyroTilt = findViewById(R.id.btnGyroTilt)
        btnGyroAim = findViewById(R.id.btnGyroAim)
        btnOverlayRecenterGyro = findViewById(R.id.btnOverlayRecenterGyro)

        findViewById<View>(R.id.overlayRoot).setOnClickListener { close() }
        findViewById<Button>(R.id.btnOverlayClose).setOnClickListener { close() }
        findViewById<Button>(R.id.btnOverlayFullSettings).setOnClickListener {
            close()
            onFullSettingsRequested?.invoke()
        }

        btnModeBluetooth.setOnClickListener {
            prefs?.transportMode = TransportMode.BLUETOOTH_HID
            hidService?.setTransportMode(TransportMode.BLUETOOTH_HID)
            updateTransportVisibility(TransportMode.BLUETOOTH_HID)
        }
        btnModeWifi.setOnClickListener {
            prefs?.transportMode = TransportMode.WIFI_XINPUT
            hidService?.setTransportMode(TransportMode.WIFI_XINPUT)
            hidService?.startWifiDiscovery()
            updateTransportVisibility(TransportMode.WIFI_XINPUT)
        }

        btnScanWifi.setOnClickListener {
            hidService?.startWifiDiscovery()
        }

        btnConnectManualIp.setOnClickListener {
            val ip = etManualIp.text.toString().trim()
            val port = etManualPort.text.toString().trim().toIntOrNull()
                ?: WifiXInputProtocol.DEFAULT_DATA_PORT
            if (ip.isEmpty() || port !in 1..65535) {
                Toast.makeText(context, "Enter a valid PC IP and port (1-65535)", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs?.let {
                it.lastWifiIp = ip
                it.lastWifiPort = port
                it.lastWifiName = ip
                it.transportMode = TransportMode.WIFI_XINPUT
            }
            hidService?.setTransportMode(TransportMode.WIFI_XINPUT)
            hidService?.connectWifiManual(ip, port)
        }

        btnOverlayDiscoverable.setOnClickListener {
            onDiscoverableRequested?.invoke()
        }

        btnLayoutPro.setOnClickListener { selectLayout(ControlLayout.PRO_STANDARD) }
        btnLayoutRacing.setOnClickListener { selectLayout(ControlLayout.RACING_WHEEL) }
        btnLayoutArcade.setOnClickListener { selectLayout(ControlLayout.ARCADE_FIGHTER) }

        btnGyroOff.setOnClickListener { selectGyro(GyroMode.OFF) }
        btnGyroTilt.setOnClickListener { selectGyro(GyroMode.TILT_STEER) }
        btnGyroAim.setOnClickListener { selectGyro(GyroMode.GYRO_AIM) }
        btnOverlayRecenterGyro.setOnClickListener { onRecenterGyro?.invoke() }
    }

    fun bind(service: HidGamepadService?, prefsStore: PrefsStore, onClose: (() -> Unit)? = null) {
        hidService = service
        prefs = prefsStore
        if (onClose != null) {
            onCloseRequested = onClose
        }
        syncFromPrefs()
        service?.let { render(it.getSnapshot()) }
    }

    fun open() {
        syncFromPrefs()
        visibility = View.VISIBLE
        val activeMode = prefs?.transportMode ?: TransportMode.BLUETOOTH_HID
        updateTransportVisibility(activeMode)
        if (activeMode == TransportMode.WIFI_XINPUT) {
            hidService?.startWifiDiscovery()
        }
        hidService?.let { render(it.getSnapshot()) }
    }

    fun close() {
        if (visibility != View.VISIBLE) return
        visibility = View.GONE
        hidService?.stopWifiDiscovery()
        onCloseRequested?.invoke()
    }

    fun syncFromPrefs() {
        val store = prefs ?: return
        updateTransportVisibility(store.transportMode)
        highlightLayout(store.controlLayout)
        highlightGyro(store.gyroMode)
        if (etManualIp.text.isNullOrBlank() && !store.lastWifiIp.isNullOrBlank()) {
            etManualIp.setText(store.lastWifiIp)
        }
        if (etManualPort.text.isNullOrBlank()) {
            etManualPort.setText(store.lastWifiPort.toString())
        }
    }

    fun render(snap: HidServiceSnapshot) {
        updateTransportVisibility(snap.transportMode)
        prefs?.let {
            highlightLayout(it.controlLayout)
            highlightGyro(it.gyroMode)
        }

        // Wi-Fi status & discovered hosts
        val wifiStatusColor = when (snap.wifiState) {
            WifiConnectionState.CONNECTED -> R.color.status_green
            WifiConnectionState.CONNECTING, WifiConnectionState.DISCOVERING -> R.color.status_amber
            WifiConnectionState.ERROR -> R.color.status_red
            WifiConnectionState.IDLE -> R.color.accent_cyan
        }
        tvOverlayWifiStatus.setTextColor(ContextCompat.getColor(context, wifiStatusColor))
        val connectedWifi = snap.connectedWifiHost
        tvOverlayWifiStatus.text = when (snap.wifiState) {
            WifiConnectionState.CONNECTED ->
                "Connected to ${connectedWifi?.pcName ?: "PC"} (${connectedWifi?.hostIp}) • ${snap.reportHz} Hz"
            WifiConnectionState.ERROR ->
                snap.errorMessage ?: snap.wifiState.label
            else -> snap.wifiState.label
        }

        renderWifiHosts(snap)
        renderBtSection(snap)
    }

    private fun renderWifiHosts(snap: HidServiceSnapshot) {
        overlayWifiHostsContainer.removeAllViews()
        val dp = resources.displayMetrics.density

        if (snap.discoveredWifiHosts.isEmpty()) {
            overlayWifiHostsContainer.addView(TextView(context).apply {
                text = "No PC XInput Bridge found yet. Run Run-DroidPad-XInput-Bridge.bat on your PC (same Wi-Fi) or enter IP manually below."
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 12f
            })
            return
        }

        for (host in snap.discoveredWifiHosts) {
            val isConnected = snap.wifiState == WifiConnectionState.CONNECTED &&
                snap.connectedWifiHost?.hostIp == host.hostIp &&
                snap.connectedWifiHost.udpPort == host.udpPort

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (5 * dp).toInt(), 0, (5 * dp).toInt())
            }
            val info = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(context).apply {
                text = host.pcName
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                textSize = 14f
            })
            info.addView(TextView(context).apply {
                text = "${host.hostIp}:${host.udpPort}"
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 11f
            })
            val btn = Button(context).apply {
                text = if (isConnected) "Disconnect" else "Connect"
                isAllCaps = false
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.accent_cyan))
                setBackgroundResource(R.drawable.bg_secondary_button)
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                setOnClickListener {
                    if (isConnected) {
                        hidService?.disconnectWifiHost()
                    } else {
                        prefs?.let {
                            it.lastWifiIp = host.hostIp
                            it.lastWifiPort = host.udpPort
                            it.lastWifiName = host.pcName
                            it.transportMode = TransportMode.WIFI_XINPUT
                        }
                        hidService?.setTransportMode(TransportMode.WIFI_XINPUT)
                        hidService?.connectWifiHost(host)
                    }
                }
            }
            row.addView(info)
            row.addView(btn)
            overlayWifiHostsContainer.addView(row)
        }
    }

    private fun renderBtSection(snap: HidServiceSnapshot) {
        val btColor = when (snap.state) {
            HidConnectionState.CONNECTED -> R.color.status_green
            HidConnectionState.CONNECTING, HidConnectionState.REGISTERING -> R.color.status_amber
            HidConnectionState.ERROR, HidConnectionState.BT_DISABLED, HidConnectionState.UNSUPPORTED -> R.color.status_red
            else -> R.color.accent_cyan
        }
        tvOverlayBtStatus.setTextColor(ContextCompat.getColor(context, btColor))
        tvOverlayBtStatus.text = when (snap.state) {
            HidConnectionState.CONNECTED -> "Connected to ${snap.connectedDeviceName} • ${snap.reportHz} Hz"
            HidConnectionState.ERROR -> snap.errorMessage ?: snap.state.label
            else -> "${snap.state.label} • ${snap.activeProfile.displayName}"
        }

        overlayBtDevicesContainer.removeAllViews()
        val dp = resources.displayMetrics.density
        if (snap.pairedDevices.isEmpty()) {
            overlayBtDevicesContainer.addView(TextView(context).apply {
                text = "No paired Bluetooth hosts. Tap Make Discoverable and pair from your PC Bluetooth settings."
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 12f
            })
            return
        }

        for (device in snap.pairedDevices) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (5 * dp).toInt(), 0, (5 * dp).toInt())
            }
            val info = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(context).apply {
                text = device.name
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                textSize = 14f
            })
            info.addView(TextView(context).apply {
                text = device.address
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 11f
            })
            val btn = Button(context).apply {
                text = if (device.isConnected) "Disconnect" else "Connect"
                isAllCaps = false
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.accent_cyan))
                setBackgroundResource(R.drawable.bg_secondary_button)
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                setOnClickListener {
                    if (device.isConnected) {
                        hidService?.disconnectCurrentDevice()
                    } else {
                        prefs?.let {
                            it.lastBtAddress = device.address
                            it.transportMode = TransportMode.BLUETOOTH_HID
                        }
                        hidService?.setTransportMode(TransportMode.BLUETOOTH_HID)
                        hidService?.connectDevice(device.address)
                    }
                }
            }
            row.addView(info)
            row.addView(btn)
            overlayBtDevicesContainer.addView(row)
        }
    }

    private fun updateTransportVisibility(mode: TransportMode) {
        val isWifi = mode == TransportMode.WIFI_XINPUT
        btnModeBluetooth.setBackgroundResource(if (!isWifi) R.drawable.bg_card_selected else R.drawable.bg_card)
        btnModeWifi.setBackgroundResource(if (isWifi) R.drawable.bg_card_selected else R.drawable.bg_card)
        sectionWifiOverlay.visibility = if (isWifi) View.VISIBLE else View.GONE
        sectionBluetoothOverlay.visibility = if (isWifi) View.GONE else View.VISIBLE
    }

    private fun selectLayout(layout: ControlLayout) {
        prefs?.controlLayout = layout
        highlightLayout(layout)
        onLayoutChanged?.invoke(layout)
    }

    private fun highlightLayout(layout: ControlLayout) {
        btnLayoutPro.setBackgroundResource(if (layout == ControlLayout.PRO_STANDARD) R.drawable.bg_card_selected else R.drawable.bg_card)
        btnLayoutRacing.setBackgroundResource(if (layout == ControlLayout.RACING_WHEEL) R.drawable.bg_card_selected else R.drawable.bg_card)
        btnLayoutArcade.setBackgroundResource(if (layout == ControlLayout.ARCADE_FIGHTER) R.drawable.bg_card_selected else R.drawable.bg_card)
    }

    private fun selectGyro(mode: GyroMode) {
        prefs?.gyroMode = mode
        highlightGyro(mode)
        onGyroModeChanged?.invoke(mode)
    }

    private fun highlightGyro(mode: GyroMode) {
        btnGyroOff.setBackgroundResource(if (mode == GyroMode.OFF) R.drawable.bg_card_selected else R.drawable.bg_card)
        btnGyroTilt.setBackgroundResource(if (mode == GyroMode.TILT_STEER) R.drawable.bg_card_selected else R.drawable.bg_card)
        btnGyroAim.setBackgroundResource(if (mode == GyroMode.GYRO_AIM) R.drawable.bg_card_selected else R.drawable.bg_card)
        btnOverlayRecenterGyro.isEnabled = mode != GyroMode.OFF
        btnOverlayRecenterGyro.alpha = if (mode != GyroMode.OFF) 1.0f else 0.45f
    }
}
