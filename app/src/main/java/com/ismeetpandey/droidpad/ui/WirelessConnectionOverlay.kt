package com.ismeetpandey.droidpad.ui

import android.content.Context
import android.graphics.Typeface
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
import com.ismeetpandey.droidpad.bluetooth.BtActionButtonMode
import com.ismeetpandey.droidpad.bluetooth.BtAutoPipeline
import com.ismeetpandey.droidpad.bluetooth.BtBadgeMode
import com.ismeetpandey.droidpad.bluetooth.BtIdentityHealth
import com.ismeetpandey.droidpad.bluetooth.HidConnectionState
import com.ismeetpandey.droidpad.bluetooth.HidGamepadService
import com.ismeetpandey.droidpad.bluetooth.HidServiceSnapshot
import com.ismeetpandey.droidpad.hid.ControlLayout
import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.GyroMode
import com.ismeetpandey.droidpad.hid.TransportMode
import com.ismeetpandey.droidpad.hid.WifiXInputProtocol
import com.ismeetpandey.droidpad.wifi.WifiConnectionState

class WirelessConnectionOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onLayoutChanged: ((ControlLayout) -> Unit)? = null
    var onProfileChanged: ((ControllerProfile) -> Unit)? = null
    var onGyroModeChanged: ((GyroMode) -> Unit)? = null
    var onRecenterGyro: (() -> Unit)? = null
    var onDiscoverableRequested: (() -> Unit)? = null
    var onEnableBluetoothRequested: (() -> Unit)? = null
    var onOpenBluetoothSettingsRequested: (() -> Unit)? = null
    var onFullSettingsRequested: (() -> Unit)? = null
    var onCloseRequested: (() -> Unit)? = null

    private var hidService: HidGamepadService? = null
    private var prefs: PrefsStore? = null

    private var lastRenderedWifiSignature: String? = null
    private var lastRenderedBtSignature: String? = null
    private var lastGuideHealth: BtIdentityHealth = BtIdentityHealth.DISABLED
    private var lastOverlaySnapshot: HidServiceSnapshot? = null

    private val btnOverlayDisconnect: Button
    private val btnModeBluetooth: Button
    private val btnModeWifi: Button
    private val sectionWifiOverlay: LinearLayout
    private val sectionBluetoothOverlay: LinearLayout
    private val sectionOverlayProfile: LinearLayout
    private val tvOverlayWifiStatus: TextView
    private val btnScanWifi: Button
    private val overlayWifiHostsContainer: LinearLayout
    private val etManualIp: EditText
    private val etManualPort: EditText
    private val btnConnectManualIp: Button
    private val tvOverlayBtStatus: TextView
    private val tvOverlayBtBroadcastName: TextView
    private val cardOverlayBtGuide: LinearLayout
    private val tvOverlayBtGuideTitle: TextView
    private val tvOverlayBtGuideDesc: TextView
    private val btnOverlayBtGuidePrimary: Button
    private val btnOverlayBtGuideSecondary: Button
    private val btnOverlayDiscoverable: Button
    private val overlayBtDevicesContainer: LinearLayout

    private val tvOverlayIdentityLocked: TextView

    private val btnLayoutPro: Button
    private val btnLayoutRacing: Button
    private val btnLayoutArcade: Button

    private val btnGyroOff: Button
    private val btnGyroTilt: Button
    private val btnGyroAim: Button
    private val btnOverlayRecenterGyro: Button

    init {
        LayoutInflater.from(context).inflate(R.layout.overlay_wireless_connection, this, true)

        btnOverlayDisconnect = findViewById(R.id.btnOverlayDisconnect)
        btnModeBluetooth = findViewById(R.id.btnModeBluetooth)
        btnModeWifi = findViewById(R.id.btnModeWifi)
        sectionWifiOverlay = findViewById(R.id.sectionWifiOverlay)
        sectionBluetoothOverlay = findViewById(R.id.sectionBluetoothOverlay)
        sectionOverlayProfile = findViewById(R.id.sectionOverlayProfile)
        tvOverlayWifiStatus = findViewById(R.id.tvOverlayWifiStatus)
        btnScanWifi = findViewById(R.id.btnScanWifi)
        overlayWifiHostsContainer = findViewById(R.id.overlayWifiHostsContainer)
        etManualIp = findViewById(R.id.etManualIp)
        etManualPort = findViewById(R.id.etManualPort)
        btnConnectManualIp = findViewById(R.id.btnConnectManualIp)
        tvOverlayBtStatus = findViewById(R.id.tvOverlayBtStatus)
        tvOverlayBtBroadcastName = findViewById(R.id.tvOverlayBtBroadcastName)
        cardOverlayBtGuide = findViewById(R.id.cardOverlayBtGuide)
        tvOverlayBtGuideTitle = findViewById(R.id.tvOverlayBtGuideTitle)
        tvOverlayBtGuideDesc = findViewById(R.id.tvOverlayBtGuideDesc)
        btnOverlayBtGuidePrimary = findViewById(R.id.btnOverlayBtGuidePrimary)
        btnOverlayBtGuideSecondary = findViewById(R.id.btnOverlayBtGuideSecondary)
        btnOverlayDiscoverable = findViewById(R.id.btnOverlayDiscoverable)
        overlayBtDevicesContainer = findViewById(R.id.overlayBtDevicesContainer)

        tvOverlayIdentityLocked = findViewById(R.id.tvOverlayIdentityLocked)

        btnLayoutPro = findViewById(R.id.btnLayoutPro)
        btnLayoutRacing = findViewById(R.id.btnLayoutRacing)
        btnLayoutArcade = findViewById(R.id.btnLayoutArcade)

        btnGyroOff = findViewById(R.id.btnGyroOff)
        btnGyroTilt = findViewById(R.id.btnGyroTilt)
        btnGyroAim = findViewById(R.id.btnGyroAim)
        btnOverlayRecenterGyro = findViewById(R.id.btnOverlayRecenterGyro)

        findViewById<View>(R.id.overlayRoot).setOnClickListener { close() }
        findViewById<Button>(R.id.btnOverlayClose).setOnClickListener { close() }
        findViewById<Button>(R.id.btnOverlayTestHaptics).setOnClickListener {
            hidService?.testHapticAndRumble()
        }
        findViewById<Button>(R.id.btnOverlayFullSettings).setOnClickListener {
            close()
            onFullSettingsRequested?.invoke()
        }

        btnOverlayDisconnect.setOnClickListener {
            val activeMode = hidService?.getSnapshot()?.transportMode ?: prefs?.transportMode
            if (activeMode == TransportMode.WIFI_XINPUT) {
                hidService?.disconnectWifiHost()
            } else {
                hidService?.disconnectCurrentDevice()
            }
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
            val snap = lastOverlaySnapshot ?: hidService?.getSnapshot()
            val mode = BtAutoPipeline.resolveDiscoverableButtonMode(
                transportMode = snap?.transportMode ?: (prefs?.transportMode ?: TransportMode.BLUETOOTH_HID),
                hidState = snap?.state,
                guideHealth = lastGuideHealth
            )
            when (mode) {
                BtActionButtonMode.PREPARING_HID -> {
                    Toast.makeText(context, "Preparing Bluetooth HID controller…", Toast.LENGTH_SHORT).show()
                }
                BtActionButtonMode.RETRY_HID -> {
                    hidService?.clearSuppressAutoReconnect()
                    hidService?.retryHidRegistration()
                    Toast.makeText(context, "Retrying Bluetooth HID registration…", Toast.LENGTH_SHORT).show()
                }
                BtActionButtonMode.TURN_ON_BT -> {
                    hidService?.clearSuppressAutoReconnect()
                    if (hidService?.tryAutoEnableBluetooth() != true) {
                        onEnableBluetoothRequested?.invoke()
                    }
                }
                BtActionButtonMode.CYCLE_BT_FIRST -> {
                    if (hidService?.tryAutoCycleBluetooth() != true) {
                        Toast.makeText(
                            context,
                            "Cycle Bluetooth OFF → ON first so hosts scan as a Controller.",
                            Toast.LENGTH_SHORT
                        ).show()
                        onOpenBluetoothSettingsRequested?.invoke()
                    }
                }
                BtActionButtonMode.CONNECTED_DISCOVERABLE,
                BtActionButtonMode.READY_DISCOVERABLE -> {
                    hidService?.ensureControllerBtIdentityApplied()
                    onDiscoverableRequested?.invoke()
                }
            }
        }

        btnOverlayBtGuidePrimary.setOnClickListener {
            when (lastGuideHealth) {
                BtIdentityHealth.BT_OFF,
                BtIdentityHealth.AWAITING_BT_ON -> {
                    if (hidService?.tryAutoEnableBluetooth() != true) {
                        onEnableBluetoothRequested?.invoke()
                    }
                }
                BtIdentityHealth.NEEDS_BT_CYCLE -> {
                    if (hidService?.tryAutoCycleBluetooth() != true) {
                        onOpenBluetoothSettingsRequested?.invoke()
                    }
                }
                BtIdentityHealth.OEM_RENAME_BLOCKED -> {
                    prefs?.transportMode = TransportMode.WIFI_XINPUT
                    hidService?.setTransportMode(TransportMode.WIFI_XINPUT)
                    hidService?.startWifiDiscovery()
                    updateTransportVisibility(TransportMode.WIFI_XINPUT)
                }
                else -> Unit
            }
        }

        btnOverlayBtGuideSecondary.setOnClickListener {
            onOpenBluetoothSettingsRequested?.invoke()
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
        if (visibility == View.VISIBLE) {
            service?.let { render(it.getSnapshot()) }
        }
    }

    fun open() {
        syncFromPrefs()
        lastRenderedWifiSignature = null
        lastRenderedBtSignature = null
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
        etManualIp.clearFocus()
        etManualPort.clearFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
        visibility = View.GONE
        hidService?.stopWifiDiscovery()
        onCloseRequested?.invoke()
    }

    fun syncFromPrefs() {
        val store = prefs ?: return
        val effective = store.effectiveProfile()
        updateTransportVisibility(store.transportMode)
        updateLockedIdentityLabel(effective)
        updateBroadcastChipFromPrefs(effective)
        highlightLayout(store.controlLayout)
        highlightGyro(store.gyroMode)
        if (!etManualIp.hasFocus()) {
            etManualIp.setText(store.lastWifiIp ?: "")
        }
        if (!etManualPort.hasFocus()) {
            etManualPort.setText(store.lastWifiPort.toString())
        }
        updateOverlayDiscoverableButtonState(lastOverlaySnapshot ?: hidService?.getSnapshot())
    }

    fun render(snap: HidServiceSnapshot) {
        lastOverlaySnapshot = snap
        if (visibility != View.VISIBLE) return

        updateTransportVisibility(snap.transportMode)
        updateLockedIdentityLabel(snap.activeProfile)
        prefs?.let {
            highlightLayout(it.controlLayout)
            highlightGyro(it.gyroMode)
        }

        val isWifi = snap.transportMode == TransportMode.WIFI_XINPUT
        val isConnectedOrConnecting = if (isWifi) {
            snap.wifiState == WifiConnectionState.CONNECTED ||
                snap.wifiState == WifiConnectionState.CONNECTING
        } else {
            snap.state == HidConnectionState.CONNECTED ||
                snap.state == HidConnectionState.CONNECTING
        }
        if (isConnectedOrConnecting) {
            val hostLabel = if (isWifi) {
                snap.connectedWifiHost?.pcName ?: snap.connectedWifiHost?.hostIp ?: "Wi-Fi Host"
            } else {
                snap.connectedDeviceName ?: "Bluetooth Host"
            }
            btnOverlayDisconnect.text = "Disconnect Active Host ($hostLabel)"
            btnOverlayDisconnect.visibility = View.VISIBLE
        } else {
            btnOverlayDisconnect.visibility = View.GONE
        }

        // Wi-Fi status & discovered hosts
        val wifiStatusColor = when (snap.wifiState) {
            WifiConnectionState.CONNECTED -> R.color.accent_emerald
            WifiConnectionState.CONNECTING, WifiConnectionState.DISCOVERING -> R.color.status_amber
            WifiConnectionState.ERROR -> R.color.status_red
            WifiConnectionState.IDLE -> R.color.accent_cyan
        }
        tvOverlayWifiStatus.setTextColor(ContextCompat.getColor(context, wifiStatusColor))
        val connectedWifi = snap.connectedWifiHost
        val rateText = if (snap.reportHz > 0) "${snap.reportHz} Hz" else "Standby"
        tvOverlayWifiStatus.text = when (snap.wifiState) {
            WifiConnectionState.CONNECTED ->
                "Connected: ${connectedWifi?.pcName ?: "PC"} (${connectedWifi?.hostIp}) • $rateText"
            WifiConnectionState.ERROR ->
                snap.errorMessage ?: snap.wifiState.label
            else -> snap.wifiState.label
        }

        renderWifiHosts(snap)
        renderBtSection(snap)
    }

    private fun renderWifiHosts(snap: HidServiceSnapshot) {
        val signature = if (snap.discoveredWifiHosts.isEmpty()) {
            "EMPTY"
        } else {
            snap.discoveredWifiHosts.joinToString(";") { host ->
                val isConnected = snap.wifiState == WifiConnectionState.CONNECTED &&
                    snap.connectedWifiHost?.hostIp == host.hostIp &&
                    snap.connectedWifiHost.udpPort == host.udpPort
                "${host.pcName}|${host.hostIp}|${host.udpPort}|$isConnected"
            }
        }
        if (signature == lastRenderedWifiSignature) return
        lastRenderedWifiSignature = signature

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
                typeface = Typeface.DEFAULT_BOLD
            })
            info.addView(TextView(context).apply {
                text = "${host.hostIp}:${host.udpPort}"
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 11f
                typeface = Typeface.MONOSPACE
            })
            val btn = Button(context).apply {
                text = if (isConnected) "Disconnect" else "Connect"
                isAllCaps = false
                textSize = 12f
                stateListAnimator = null
                minimumHeight = (48 * dp).toInt()
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (isConnected) R.color.status_red else R.color.accent_cyan
                    )
                )
                setBackgroundResource(
                    if (isConnected) R.drawable.bg_danger_button else R.drawable.bg_secondary_button
                )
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
            HidConnectionState.CONNECTED -> R.color.accent_emerald
            HidConnectionState.CONNECTING, HidConnectionState.REGISTERING -> R.color.status_amber
            HidConnectionState.ERROR, HidConnectionState.BT_DISABLED, HidConnectionState.UNSUPPORTED -> R.color.status_red
            else -> R.color.accent_cyan
        }
        tvOverlayBtStatus.setTextColor(ContextCompat.getColor(context, btColor))
        val rateText = if (snap.reportHz > 0) "${snap.reportHz} Hz" else "Standby"
        tvOverlayBtStatus.text = when (snap.state) {
            HidConnectionState.CONNECTED -> "Connected: ${snap.connectedDeviceName} • $rateText"
            HidConnectionState.ERROR -> snap.errorMessage ?: snap.state.label
            else -> "${snap.state.label} • ${snap.activeProfile.displayName}"
        }

        val spoofEnabled = prefs?.spoofControllerNameEnabled ?: true
        val adapterName = snap.activeBtAdapterName
        val identityName = adapterName ?: snap.activeProfile.btDeviceName
        val hostName = snap.connectedDeviceName ?: "Host"
        val effectiveGuideHealth = when {
            snap.transportMode != TransportMode.BLUETOOTH_HID -> BtIdentityHealth.DISABLED
            snap.state == HidConnectionState.PERMISSION_REQUIRED ||
                snap.state == HidConnectionState.UNSUPPORTED -> BtIdentityHealth.DISABLED
            snap.state == HidConnectionState.BT_DISABLED &&
                snap.btIdentityHealth == BtIdentityHealth.DISABLED -> BtIdentityHealth.BT_OFF
            else -> snap.btIdentityHealth
        }
        when (
            BtAutoPipeline.resolveBroadcastBadgeMode(
                hidState = snap.state,
                guideHealth = effectiveGuideHealth,
                isNameSpoofed = snap.btNameSpoofed,
                adapterName = adapterName
            )
        ) {
            BtBadgeMode.CONNECTED_HOST -> {
                tvOverlayBtBroadcastName.text = context.getString(R.string.bt_connected_identity_fmt, hostName, identityName)
                tvOverlayBtBroadcastName.setTextColor(ContextCompat.getColor(context, R.color.accent_emerald))
            }
            BtBadgeMode.CONNECTING_HOST -> {
                tvOverlayBtBroadcastName.text = context.getString(R.string.bt_connecting_identity_fmt, hostName, identityName)
                tvOverlayBtBroadcastName.setTextColor(ContextCompat.getColor(context, R.color.status_amber))
            }
            BtBadgeMode.READY_TO_PAIR -> {
                tvOverlayBtBroadcastName.text = context.getString(R.string.bt_verified_identity_fmt, identityName)
                tvOverlayBtBroadcastName.setTextColor(ContextCompat.getColor(context, R.color.accent_emerald))
            }
            BtBadgeMode.BT_OFF -> {
                tvOverlayBtBroadcastName.text = context.getString(R.string.bt_broadcast_name_off)
                tvOverlayBtBroadcastName.setTextColor(ContextCompat.getColor(context, R.color.status_amber))
            }
            BtBadgeMode.HID_ERROR -> {
                tvOverlayBtBroadcastName.text = context.getString(R.string.bt_broadcast_name_hid_error)
                tvOverlayBtBroadcastName.setTextColor(ContextCompat.getColor(context, R.color.status_red))
            }
            BtBadgeMode.BROADCAST_NAME_MATCHED -> {
                tvOverlayBtBroadcastName.text = "Broadcast Name: $adapterName"
                tvOverlayBtBroadcastName.setTextColor(ContextCompat.getColor(context, R.color.accent_emerald))
            }
            BtBadgeMode.BROADCAST_NAME_PENDING -> {
                tvOverlayBtBroadcastName.text = "Broadcast Name: $adapterName"
                tvOverlayBtBroadcastName.setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (spoofEnabled) R.color.status_amber else R.color.text_secondary
                    )
                )
            }
            BtBadgeMode.IDLE_DEFAULT -> updateBroadcastChipFromPrefs(snap.activeProfile)
        }

        renderOverlayBtGuide(snap)
        updateOverlayDiscoverableButtonState(snap)

        val signature = if (snap.pairedDevices.isEmpty()) {
            "EMPTY"
        } else {
            snap.pairedDevices.joinToString(";") { "${it.name}|${it.address}|${it.isConnected}" }
        }
        if (signature == lastRenderedBtSignature) return
        lastRenderedBtSignature = signature

        overlayBtDevicesContainer.removeAllViews()
        val dp = resources.displayMetrics.density
        if (snap.pairedDevices.isEmpty()) {
            overlayBtDevicesContainer.addView(TextView(context).apply {
                text = "No paired Bluetooth hosts. Tap Discoverable and pair from your PC Bluetooth settings."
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
                typeface = Typeface.DEFAULT_BOLD
            })
            info.addView(TextView(context).apply {
                text = device.address
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 11f
                typeface = Typeface.MONOSPACE
            })
            val btn = Button(context).apply {
                text = if (device.isConnected) "Disconnect" else "Connect"
                isAllCaps = false
                textSize = 12f
                stateListAnimator = null
                minimumHeight = (48 * dp).toInt()
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (device.isConnected) R.color.status_red else R.color.accent_cyan
                    )
                )
                setBackgroundResource(
                    if (device.isConnected) R.drawable.bg_danger_button else R.drawable.bg_secondary_button
                )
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

    private fun renderOverlayBtGuide(snap: HidServiceSnapshot) {
        val guideHealth = when {
            snap.transportMode != TransportMode.BLUETOOTH_HID -> BtIdentityHealth.DISABLED
            snap.state == HidConnectionState.PERMISSION_REQUIRED ||
                snap.state == HidConnectionState.UNSUPPORTED -> BtIdentityHealth.DISABLED
            snap.state == HidConnectionState.BT_DISABLED &&
                snap.btIdentityHealth == BtIdentityHealth.DISABLED -> BtIdentityHealth.BT_OFF
            else -> snap.btIdentityHealth
        }
        lastGuideHealth = guideHealth

        val profileName = snap.activeProfile.btDeviceName
        when (guideHealth) {
            BtIdentityHealth.BT_OFF -> {
                cardOverlayBtGuide.visibility = View.VISIBLE
                tvOverlayBtGuideTitle.text = context.getString(R.string.bt_guide_title_bt_off)
                tvOverlayBtGuideTitle.setTextColor(ContextCompat.getColor(context, R.color.status_amber))
                tvOverlayBtGuideDesc.text = context.getString(R.string.bt_guide_desc_bt_off, profileName)
                btnOverlayBtGuidePrimary.text = context.getString(R.string.bt_guide_btn_turn_on)
                btnOverlayBtGuidePrimary.setBackgroundResource(R.drawable.bg_cta_button)
                btnOverlayBtGuidePrimary.setTextColor(ContextCompat.getColor(context, R.color.bg_obsidian))
                btnOverlayBtGuideSecondary.visibility = View.GONE
            }
            BtIdentityHealth.NEEDS_BT_CYCLE -> {
                cardOverlayBtGuide.visibility = View.VISIBLE
                tvOverlayBtGuideTitle.text = context.getString(R.string.bt_guide_title_needs_cycle)
                tvOverlayBtGuideTitle.setTextColor(ContextCompat.getColor(context, R.color.status_amber))
                tvOverlayBtGuideDesc.text = context.getString(R.string.bt_guide_desc_needs_cycle, profileName)
                btnOverlayBtGuidePrimary.text = context.getString(R.string.bt_guide_btn_cycle)
                btnOverlayBtGuidePrimary.setBackgroundResource(R.drawable.bg_secondary_button)
                btnOverlayBtGuidePrimary.setTextColor(ContextCompat.getColor(context, R.color.accent_cyan))
                btnOverlayBtGuideSecondary.visibility = View.GONE
            }
            BtIdentityHealth.AWAITING_BT_ON -> {
                cardOverlayBtGuide.visibility = View.VISIBLE
                tvOverlayBtGuideTitle.text = context.getString(R.string.bt_guide_title_awaiting_on)
                tvOverlayBtGuideTitle.setTextColor(ContextCompat.getColor(context, R.color.accent_emerald))
                tvOverlayBtGuideDesc.text = context.getString(R.string.bt_guide_desc_awaiting_on, profileName)
                btnOverlayBtGuidePrimary.text = context.getString(R.string.bt_guide_btn_turn_on_now)
                btnOverlayBtGuidePrimary.setBackgroundResource(R.drawable.bg_cta_button)
                btnOverlayBtGuidePrimary.setTextColor(ContextCompat.getColor(context, R.color.bg_obsidian))
                btnOverlayBtGuideSecondary.visibility = View.GONE
            }
            BtIdentityHealth.OEM_RENAME_BLOCKED -> {
                cardOverlayBtGuide.visibility = View.VISIBLE
                tvOverlayBtGuideTitle.text = context.getString(R.string.bt_guide_title_oem_blocked)
                tvOverlayBtGuideTitle.setTextColor(ContextCompat.getColor(context, R.color.status_red))
                tvOverlayBtGuideDesc.text = context.getString(R.string.bt_guide_desc_oem_blocked)
                btnOverlayBtGuidePrimary.text = context.getString(R.string.bt_guide_btn_use_wifi)
                btnOverlayBtGuidePrimary.setBackgroundResource(R.drawable.bg_secondary_button)
                btnOverlayBtGuidePrimary.setTextColor(ContextCompat.getColor(context, R.color.accent_cyan))
                btnOverlayBtGuideSecondary.visibility = View.VISIBLE
            }
            else -> {
                cardOverlayBtGuide.visibility = View.GONE
            }
        }
    }

    private fun updateBroadcastChipFromPrefs(profile: ControllerProfile) {
        val spoofEnabled = prefs?.spoofControllerNameEnabled ?: true
        tvOverlayBtBroadcastName.text = if (spoofEnabled) {
            "Broadcast Name: ${profile.btDeviceName}"
        } else {
            "Broadcast Name: Phone Default"
        }
        tvOverlayBtBroadcastName.setTextColor(
            ContextCompat.getColor(
                context,
                if (spoofEnabled) R.color.accent_cyan else R.color.text_secondary
            )
        )
    }

    private fun updateTransportVisibility(mode: TransportMode) {
        val isWifi = mode == TransportMode.WIFI_XINPUT
        applySegmentState(btnModeWifi, isWifi)
        applySegmentState(btnModeBluetooth, !isWifi)
        sectionWifiOverlay.visibility = if (isWifi) View.VISIBLE else View.GONE
        sectionBluetoothOverlay.visibility = if (isWifi) View.GONE else View.VISIBLE
        sectionOverlayProfile.visibility = if (isWifi) View.GONE else View.VISIBLE
    }

    private fun updateLockedIdentityLabel(profile: ControllerProfile) {
        val spoofEnabled = prefs?.spoofControllerNameEnabled ?: true
        val identityLabel = if (spoofEnabled) profile.btDeviceName else "Phone Default"
        tvOverlayIdentityLocked.text = context.getString(R.string.bt_overlay_identity_locked_fmt, identityLabel)
    }

    private fun isDiscoverableReady(snap: HidServiceSnapshot?): Boolean {
        if (snap == null) return false
        if (snap.transportMode != TransportMode.BLUETOOTH_HID) return false
        val hidReady = snap.state == HidConnectionState.READY ||
            snap.state == HidConnectionState.CONNECTED
        if (!hidReady) return false
        val spoofEnabled = prefs?.spoofControllerNameEnabled ?: true
        if (!spoofEnabled) return true
        return snap.btIdentityHealth == BtIdentityHealth.VERIFIED_CONTROLLER ||
            snap.btIdentityHealth == BtIdentityHealth.OEM_RENAME_BLOCKED
    }

    private fun updateOverlayDiscoverableButtonState(snap: HidServiceSnapshot?) {
        val guideHealth = when {
            snap == null -> BtIdentityHealth.DISABLED
            snap.transportMode != TransportMode.BLUETOOTH_HID -> BtIdentityHealth.DISABLED
            snap.state == HidConnectionState.PERMISSION_REQUIRED ||
                snap.state == HidConnectionState.UNSUPPORTED -> BtIdentityHealth.DISABLED
            snap.state == HidConnectionState.BT_DISABLED &&
                snap.btIdentityHealth == BtIdentityHealth.DISABLED -> BtIdentityHealth.BT_OFF
            else -> snap.btIdentityHealth
        }
        val mode = snap?.transportMode ?: (prefs?.transportMode ?: TransportMode.BLUETOOTH_HID)
        when (BtAutoPipeline.resolveDiscoverableButtonMode(mode, snap?.state, guideHealth)) {
            BtActionButtonMode.PREPARING_HID -> {
                btnOverlayDiscoverable.text = context.getString(R.string.btn_discoverable_preparing)
                btnOverlayDiscoverable.isEnabled = false
                btnOverlayDiscoverable.alpha = 0.55f
            }
            BtActionButtonMode.RETRY_HID -> {
                btnOverlayDiscoverable.text = context.getString(R.string.btn_retry_hid)
                btnOverlayDiscoverable.isEnabled = true
                btnOverlayDiscoverable.alpha = 1.0f
            }
            BtActionButtonMode.TURN_ON_BT -> {
                btnOverlayDiscoverable.text = context.getString(R.string.hero_action_turn_on_bt)
                btnOverlayDiscoverable.isEnabled = true
                btnOverlayDiscoverable.alpha = 1.0f
            }
            BtActionButtonMode.CYCLE_BT_FIRST -> {
                btnOverlayDiscoverable.text = context.getString(R.string.btn_discoverable_cycle_first)
                btnOverlayDiscoverable.isEnabled = true
                btnOverlayDiscoverable.alpha = 1.0f
            }
            BtActionButtonMode.CONNECTED_DISCOVERABLE -> {
                btnOverlayDiscoverable.text = context.getString(R.string.btn_make_discoverable_connected)
                btnOverlayDiscoverable.isEnabled = true
                btnOverlayDiscoverable.alpha = 1.0f
            }
            BtActionButtonMode.READY_DISCOVERABLE -> {
                btnOverlayDiscoverable.text = context.getString(R.string.btn_make_discoverable)
                btnOverlayDiscoverable.isEnabled = true
                btnOverlayDiscoverable.alpha = 1.0f
            }
        }
    }

    private fun selectLayout(layout: ControlLayout) {
        prefs?.controlLayout = layout
        highlightLayout(layout)
        onLayoutChanged?.invoke(layout)
    }

    private fun highlightLayout(layout: ControlLayout) {
        applyChipState(btnLayoutPro, layout == ControlLayout.PRO_STANDARD)
        applyChipState(btnLayoutRacing, layout == ControlLayout.RACING_WHEEL)
        applyChipState(btnLayoutArcade, layout == ControlLayout.ARCADE_FIGHTER)
    }

    private fun selectGyro(mode: GyroMode) {
        prefs?.gyroMode = mode
        highlightGyro(mode)
        onGyroModeChanged?.invoke(mode)
    }

    private fun highlightGyro(mode: GyroMode) {
        applyChipState(btnGyroOff, mode == GyroMode.OFF)
        applyChipState(btnGyroTilt, mode == GyroMode.TILT_STEER)
        applyChipState(btnGyroAim, mode == GyroMode.GYRO_AIM)
        btnOverlayRecenterGyro.isEnabled = mode != GyroMode.OFF
        btnOverlayRecenterGyro.alpha = if (mode != GyroMode.OFF) 1.0f else 0.45f
    }

    private fun applySegmentState(button: Button, active: Boolean) {
        button.setBackgroundResource(if (active) R.drawable.bg_segment_active else R.drawable.bg_chip_idle)
        button.setTextColor(
            ContextCompat.getColor(
                context,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    private fun applyChipState(button: Button, active: Boolean) {
        button.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_idle)
        button.setTextColor(
            ContextCompat.getColor(
                context,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }
}
