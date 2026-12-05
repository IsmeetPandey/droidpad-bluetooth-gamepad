package com.ismeetpandey.droidpad

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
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
import com.ismeetpandey.droidpad.bluetooth.AutoNextStep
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
import com.ismeetpandey.droidpad.hid.LaunchFlowDecider
import com.ismeetpandey.droidpad.hid.TransportMode
import com.ismeetpandey.droidpad.hid.WifiXInputProtocol
import com.ismeetpandey.droidpad.ui.ConsoleOrbView
import com.ismeetpandey.droidpad.ui.PrefsStore
import com.ismeetpandey.droidpad.wifi.WifiConnectionState

class MainActivity : Activity() {

    companion object {
        private const val REQ_PERMISSIONS = 100
        const val EXTRA_OPEN_SETTINGS = "extra_open_settings"
    }

    private lateinit var prefs: PrefsStore

    // Hero Telemetry Card & Console Tabs
    private lateinit var viewHeroPulseDot: View
    private lateinit var consoleHeroOrb: ConsoleOrbView
    private lateinit var tvHeroTransportBadge: TextView
    private lateinit var btnOpenTrace: Button
    private lateinit var tvHeroRatePill: TextView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var btnHeroAction: Button
    private lateinit var btnInspectAndCopyTrace: Button

    private lateinit var tabConnectContainer: LinearLayout
    private lateinit var tabTuneContainer: LinearLayout
    private lateinit var tabIdentityContainer: LinearLayout
    private lateinit var btnTabConnect: Button
    private lateinit var btnTabTune: Button
    private lateinit var btnTabIdentity: Button

    private enum class StepBadgeState { IDLE, ACTIVE, DONE, ERROR }

    // Setup Checklist Card & Launch Gate
    private lateinit var tvSetupStep1: TextView
    private lateinit var tvSetupStep2: TextView
    private lateinit var btnRetryHidSetup: Button
    private lateinit var tvSetupStep3: TextView
    private lateinit var btnStep3Action: Button
    private lateinit var tvSetupHint: TextView
    private lateinit var btnLaunchGamepad: Button

    // Permissions Card
    private lateinit var cardPermissions: LinearLayout
    private lateinit var tvPermissionTitle: TextView
    private lateinit var tvPermissionDesc: TextView
    private lateinit var btnGrantPermissions: Button
    private lateinit var btnDismissPermissions: Button

    // 2-Segment Mode Switcher + Conditional Panels
    private lateinit var btnSegmentWifi: Button
    private lateinit var btnSegmentBt: Button
    private lateinit var sectionWifiMain: LinearLayout
    private lateinit var tvMainWifiStatus: TextView
    private lateinit var mainWifiHostsContainer: LinearLayout
    private lateinit var btnToggleManualIp: Button
    private lateinit var manualWifiInputGroup: LinearLayout
    private lateinit var etMainWifiIp: EditText
    private lateinit var etMainWifiPort: EditText
    private lateinit var sectionBluetoothMain: LinearLayout
    private lateinit var cardBtIdentityGuide: LinearLayout
    private lateinit var tvBtGuideTitle: TextView
    private lateinit var tvBtGuideDesc: TextView
    private lateinit var btnBtGuidePrimary: Button
    private lateinit var btnBtGuideSecondary: Button
    private lateinit var pairedDevicesContainer: LinearLayout
    private lateinit var tvProfileSubtitle: TextView
    private lateinit var btnAutoBestMetadata: Button
    private lateinit var btnProfileXbox: Button
    private lateinit var btnProfilePs: Button
    private lateinit var btnProfileSwitch: Button
    private lateinit var btnProfileArcade: Button
    private lateinit var switchSpoofBtName: Switch
    private lateinit var tvBtBroadcastName: TextView

    // Control Layout 3-Chip Strip
    private lateinit var btnMainLayoutPro: Button
    private lateinit var btnMainLayoutRacing: Button
    private lateinit var btnMainLayoutArcade: Button
    private lateinit var tvLayoutSubtitle: TextView

    // Ergonomics & Hardware Card
    private lateinit var btnMainGyroOff: Button
    private lateinit var btnMainGyroTilt: Button
    private lateinit var btnMainGyroAim: Button
    private lateinit var gyroTuningContainer: LinearLayout
    private lateinit var tvGyroSensValue: TextView
    private lateinit var seekGyroSensitivity: SeekBar
    private lateinit var switchGyroInvertY: Switch

    private lateinit var tvDeadzoneValue: TextView
    private lateinit var seekDeadzone: SeekBar
    private lateinit var switchFloatingSticks: Switch
    private lateinit var switchVolumeTriggers: Switch
    private lateinit var switchHapticsRumble: Switch
    private lateinit var btnDiscoverable: Button
    private lateinit var switchKeepScreenOn: Switch
    private lateinit var switchOrientationLocked: Switch
    private lateinit var switchInstantLaunch: Switch

    // Collapsible Advanced & Guide
    private lateinit var rowAdvancedHeader: LinearLayout
    private lateinit var tvAdvancedChevron: TextView
    private lateinit var advancedContentContainer: LinearLayout
    private lateinit var sectionAdvancedIdentity: LinearLayout
    private lateinit var rowGuideHeader: LinearLayout
    private lateinit var tvGuideChevron: TextView
    private lateinit var guideContentContainer: LinearLayout

    private var hidService: HidGamepadService? = null
    private var isBound = false
    private var isActivityStarted = false
    private var isActivityResumed = false
    private var isLaunchingGamepad = false
    private var isLaunchingSystemBtFlow = false
    private var isSnapshotListenerRegistered = false
    private var isSyncingUi = false
    private var isManualWifiExpanded = false
    private var isAdvancedExpanded = false
    private var isGuideExpanded = false
    private var notificationPromptDismissed = false

    private var allowInitialBtAutoReconnect = true
    private var hasAttemptedAutoEnableBt = false
    private var hasPromptedBtConflictThisSession = false
    private var btConflictDialog: AlertDialog? = null
    private var activeDialog: AlertDialog? = null
    private var pendingLaunchOnConnect = false
    private var autoDiscoverableArmed = false
    private var hasAutoRequestedDiscoverableThisTurnOn = false
    private var wasBtDisabledInUi = false
    private var lastRenderedWifiSignature: String? = null
    private var lastRenderedBtSignature: String? = null
    private var lastSnapshot: HidServiceSnapshot? = null

    private val snapshotListener: (HidServiceSnapshot) -> Unit = { snap ->
        lastSnapshot = snap
        renderSnapshot(snap)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? HidGamepadService.LocalBinder ?: return
            hidService = binder.getService().also { svc ->
                svc.setTransportMode(prefs.transportMode)
                svc.setProfile(prefs.effectiveProfile())
                svc.setRumbleEnabled(prefs.rumbleEnabled)
                svc.setSpoofControllerNameEnabled(prefs.spoofControllerNameEnabled)
                svc.setMainUiVisible(isActivityStarted)
                if (allowInitialBtAutoReconnect) {
                    svc.clearSuppressAutoReconnect()
                    allowInitialBtAutoReconnect = false
                    if (!intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) &&
                        prefs.transportMode == TransportMode.BLUETOOTH_HID &&
                        !prefs.lastBtAddress.isNullOrBlank()
                    ) {
                        pendingLaunchOnConnect = true
                    }
                }
                if (isActivityStarted) {
                    registerSnapshotListenerIfNeeded()
                }
                svc.refreshEnvironmentAndRegister()
                svc.autoConnectIfNeeded(
                    lastBtAddress = prefs.lastBtAddress,
                    lastWifiIp = prefs.lastWifiIp,
                    lastWifiPort = prefs.lastWifiPort,
                    lastWifiName = prefs.lastWifiName
                )
                if (!hasAttemptedAutoEnableBt &&
                    prefs.transportMode == TransportMode.BLUETOOTH_HID &&
                    svc.getSnapshot().state == HidConnectionState.BT_DISABLED &&
                    missingBluetoothPermissions().isEmpty()
                ) {
                    hasAttemptedAutoEnableBt = true
                    if (!intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
                        triggerEnableBluetooth()
                    } else if (!svc.tryAutoEnableBluetooth() && isActivityResumed) {
                        requestEnableBluetooth()
                    }
                }
                if (isActivityResumed && prefs.transportMode == TransportMode.WIFI_XINPUT) {
                    svc.startWifiDiscovery()
                }
            }
            isBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isSnapshotListenerRegistered = false
            hidService = null
            isBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsStore(this)

        val openSettings = intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)
        if (openSettings) {
            allowInitialBtAutoReconnect = false
        }
        if (shouldAutoLaunchToController(openSettings)) {
            startActivity(
                Intent(this, GamepadActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
            return
        }

        setContentView(R.layout.activity_main)
        bindViews()
        setupControls()
        syncUiFromPrefs()
        startAndBindHidService()
    }

    private fun shouldAutoLaunchToController(openSettings: Boolean): Boolean {
        val snap = hidService?.getSnapshot() ?: return false
        if (!prefs.instantLaunchEnabled || openSettings || !canStartActiveTransport()) return false
        return LaunchFlowDecider.canOpenController(
            transportMode = snap.transportMode,
            hidState = snap.state,
            wifiState = snap.wifiState
        )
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
            startAndBindHidService()
        } else if (existing == null && !isBound) {
            startAndBindHidService()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            if (intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
                pendingLaunchOnConnect = false
                autoDiscoverableArmed = false
                allowInitialBtAutoReconnect = false
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        ensureLiveHidServiceBound()
        hidService?.setMainUiVisible(true)
        registerSnapshotListenerIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        isLaunchingGamepad = false
        isLaunchingSystemBtFlow = false
        if (!::tvStatusTitle.isInitialized) return
        ensureLiveHidServiceBound()
        syncUiFromPrefs()
        updatePermissionCardVisibility()
        startHidForegroundServiceIfPermitted()
        hidService?.takeIf { it.isAlive() }?.let { svc ->
            svc.setTransportMode(prefs.transportMode)
            svc.setProfile(prefs.effectiveProfile())
            svc.setRumbleEnabled(prefs.rumbleEnabled)
            svc.setSpoofControllerNameEnabled(prefs.spoofControllerNameEnabled)
            svc.refreshEnvironmentAndRegister()
            svc.autoConnectIfNeeded(
                lastBtAddress = prefs.lastBtAddress,
                lastWifiIp = prefs.lastWifiIp,
                lastWifiPort = prefs.lastWifiPort,
                lastWifiName = prefs.lastWifiName
            )
            if (prefs.transportMode == TransportMode.WIFI_XINPUT) {
                svc.startWifiDiscovery()
            }
        }
    }

    override fun onPause() {
        isActivityResumed = false
        hidService?.stopWifiDiscovery()
        super.onPause()
    }

    override fun onStop() {
        isActivityStarted = false
        hidService?.setMainUiVisible(false)
        unregisterSnapshotListener()
        hidService?.stopWifiDiscovery()
        if (!isChangingConfigurations && !isLaunchingGamepad && !isLaunchingSystemBtFlow) {
            pendingLaunchOnConnect = false
            autoDiscoverableArmed = false
            hidService?.stopForegroundNotificationIfIdle()
        }
        super.onStop()
    }

    override fun onDestroy() {
        btConflictDialog?.dismiss()
        btConflictDialog = null
        activeDialog?.dismiss()
        activeDialog = null
        if (isFinishing && isTaskRoot && !isLaunchingGamepad && !isLaunchingSystemBtFlow) {
            hidService?.stopForegroundNotificationIfIdle()
        }
        unregisterSnapshotListener()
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
            if (missingBluetoothPermissions().isEmpty() && prefs.transportMode == TransportMode.BLUETOOTH_HID) {
                armAutoBtPipeline()
                val snapNow = hidService?.getSnapshot()
                if (snapNow?.state == HidConnectionState.BT_DISABLED ||
                    snapNow?.state == HidConnectionState.PERMISSION_REQUIRED
                ) {
                    hasAttemptedAutoEnableBt = true
                    triggerEnableBluetooth()
                }
            }
            updateLaunchGateAndChecklist(lastSnapshot ?: hidService?.getSnapshot())
        }
    }

    private fun bindViews() {
        viewHeroPulseDot = findViewById(R.id.viewHeroPulseDot)
        consoleHeroOrb = findViewById(R.id.consoleHeroOrb)
        tvHeroTransportBadge = findViewById(R.id.tvHeroTransportBadge)
        tabConnectContainer = findViewById(R.id.tabConnectContainer)
        tabTuneContainer = findViewById(R.id.tabTuneContainer)
        tabIdentityContainer = findViewById(R.id.tabIdentityContainer)
        btnTabConnect = findViewById(R.id.btnTabConnect)
        btnTabTune = findViewById(R.id.btnTabTune)
        btnTabIdentity = findViewById(R.id.btnTabIdentity)
        btnOpenTrace = findViewById(R.id.btnOpenTrace)
        tvHeroRatePill = findViewById(R.id.tvHeroRatePill)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        btnHeroAction = findViewById(R.id.btnHeroAction)
        btnInspectAndCopyTrace = findViewById(R.id.btnInspectAndCopyTrace)

        tvSetupStep1 = findViewById(R.id.tvSetupStep1)
        tvSetupStep2 = findViewById(R.id.tvSetupStep2)
        btnRetryHidSetup = findViewById(R.id.btnRetryHidSetup)
        tvSetupStep3 = findViewById(R.id.tvSetupStep3)
        btnStep3Action = findViewById(R.id.btnStep3Action)
        tvSetupHint = findViewById(R.id.tvSetupHint)
        btnLaunchGamepad = findViewById(R.id.btnLaunchGamepad)

        cardPermissions = findViewById(R.id.cardPermissions)
        tvPermissionTitle = findViewById(R.id.tvPermissionTitle)
        tvPermissionDesc = findViewById(R.id.tvPermissionDesc)
        btnGrantPermissions = findViewById(R.id.btnGrantPermissions)
        btnDismissPermissions = findViewById(R.id.btnDismissPermissions)

        btnSegmentWifi = findViewById(R.id.btnSegmentWifi)
        btnSegmentBt = findViewById(R.id.btnSegmentBt)
        sectionWifiMain = findViewById(R.id.sectionWifiMain)
        tvMainWifiStatus = findViewById(R.id.tvMainWifiStatus)
        mainWifiHostsContainer = findViewById(R.id.mainWifiHostsContainer)
        btnToggleManualIp = findViewById(R.id.btnToggleManualIp)
        manualWifiInputGroup = findViewById(R.id.manualWifiInputGroup)
        etMainWifiIp = findViewById(R.id.etMainWifiIp)
        etMainWifiPort = findViewById(R.id.etMainWifiPort)
        sectionBluetoothMain = findViewById(R.id.sectionBluetoothMain)
        cardBtIdentityGuide = findViewById(R.id.cardBtIdentityGuide)
        tvBtGuideTitle = findViewById(R.id.tvBtGuideTitle)
        tvBtGuideDesc = findViewById(R.id.tvBtGuideDesc)
        btnBtGuidePrimary = findViewById(R.id.btnBtGuidePrimary)
        btnBtGuideSecondary = findViewById(R.id.btnBtGuideSecondary)
        btnDiscoverable = findViewById(R.id.btnDiscoverable)
        pairedDevicesContainer = findViewById(R.id.pairedDevicesContainer)
        tvProfileSubtitle = findViewById(R.id.tvProfileSubtitle)
        btnAutoBestMetadata = findViewById(R.id.btnAutoBestMetadata)
        btnProfileXbox = findViewById(R.id.btnProfileXbox)
        btnProfilePs = findViewById(R.id.btnProfilePs)
        btnProfileSwitch = findViewById(R.id.btnProfileSwitch)
        btnProfileArcade = findViewById(R.id.btnProfileArcade)
        switchSpoofBtName = findViewById(R.id.switchSpoofBtName)
        tvBtBroadcastName = findViewById(R.id.tvBtBroadcastName)

        btnMainLayoutPro = findViewById(R.id.btnMainLayoutPro)
        btnMainLayoutRacing = findViewById(R.id.btnMainLayoutRacing)
        btnMainLayoutArcade = findViewById(R.id.btnMainLayoutArcade)
        tvLayoutSubtitle = findViewById(R.id.tvLayoutSubtitle)

        btnMainGyroOff = findViewById(R.id.btnMainGyroOff)
        btnMainGyroTilt = findViewById(R.id.btnMainGyroTilt)
        btnMainGyroAim = findViewById(R.id.btnMainGyroAim)
        gyroTuningContainer = findViewById(R.id.gyroTuningContainer)
        tvGyroSensValue = findViewById(R.id.tvGyroSensValue)
        seekGyroSensitivity = findViewById(R.id.seekGyroSensitivity)
        switchGyroInvertY = findViewById(R.id.switchGyroInvertY)

        tvDeadzoneValue = findViewById(R.id.tvDeadzoneValue)
        seekDeadzone = findViewById(R.id.seekDeadzone)
        switchFloatingSticks = findViewById(R.id.switchFloatingSticks)
        switchVolumeTriggers = findViewById(R.id.switchVolumeTriggers)
        switchHapticsRumble = findViewById(R.id.switchHapticsRumble)
        switchKeepScreenOn = findViewById(R.id.switchKeepScreenOn)
        switchOrientationLocked = findViewById(R.id.switchOrientationLocked)
        switchInstantLaunch = findViewById(R.id.switchInstantLaunch)

        rowAdvancedHeader = findViewById(R.id.rowAdvancedHeader)
        tvAdvancedChevron = findViewById(R.id.tvAdvancedChevron)
        advancedContentContainer = findViewById(R.id.advancedContentContainer)
        sectionAdvancedIdentity = findViewById(R.id.sectionAdvancedIdentity)
        rowGuideHeader = findViewById(R.id.rowGuideHeader)
        tvGuideChevron = findViewById(R.id.tvGuideChevron)
        guideContentContainer = findViewById(R.id.guideContentContainer)
    }

    private fun setupControls() {
        btnHeroAction.setOnClickListener {
            onHeroActionClicked()
        }

        btnTabConnect.setOnClickListener { selectCockpitTab(0) }
        btnTabTune.setOnClickListener { selectCockpitTab(1) }
        btnTabIdentity.setOnClickListener { selectCockpitTab(2) }
        selectCockpitTab(0)

        btnGrantPermissions.setOnClickListener {
            requestMissingPermissions()
        }
        btnDismissPermissions.setOnClickListener {
            notificationPromptDismissed = true
            updatePermissionCardVisibility()
        }

        btnSegmentWifi.setOnClickListener { selectTransportMode(TransportMode.WIFI_XINPUT) }
        btnSegmentBt.setOnClickListener { selectTransportMode(TransportMode.BLUETOOTH_HID) }

        findViewById<Button>(R.id.btnMainScanWifi).setOnClickListener {
            hidService?.startWifiDiscovery()
        }

        btnToggleManualIp.setOnClickListener {
            isManualWifiExpanded = !isManualWifiExpanded
            manualWifiInputGroup.visibility = if (isManualWifiExpanded) View.VISIBLE else View.GONE
            btnToggleManualIp.text = if (isManualWifiExpanded) "Hide Manual IP" else getString(R.string.btn_manual_ip)
            applyChipStyle(btnToggleManualIp, isManualWifiExpanded)
        }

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

        btnDiscoverable.setOnClickListener { onDiscoverableClicked() }

        btnStep3Action.setOnClickListener {
            val snap = lastSnapshot ?: hidService?.getSnapshot()
            val mode = snap?.transportMode ?: prefs.transportMode
            if (mode == TransportMode.WIFI_XINPUT) {
                hidService?.startWifiDiscovery()
                Toast.makeText(this, "Scanning LAN for Windows XInput Bridge…", Toast.LENGTH_SHORT).show()
            } else {
                onDiscoverableClicked()
            }
        }

        btnAutoBestMetadata.setOnClickListener {
            confirmIdentityChangeRestart(
                targetProfile = ControllerProfile.UNIVERSAL_XBOX,
                targetAutoBest = true,
                targetSpoof = prefs.spoofControllerNameEnabled
            )
        }
        btnProfileXbox.setOnClickListener {
            confirmIdentityChangeRestart(
                targetProfile = ControllerProfile.UNIVERSAL_XBOX,
                targetAutoBest = prefs.autoBestMetadataEnabled,
                targetSpoof = prefs.spoofControllerNameEnabled
            )
        }
        btnProfilePs.setOnClickListener {
            confirmIdentityChangeRestart(
                targetProfile = ControllerProfile.PLAYSTATION_STYLE,
                targetAutoBest = false,
                targetSpoof = prefs.spoofControllerNameEnabled
            )
        }
        btnProfileSwitch.setOnClickListener {
            confirmIdentityChangeRestart(
                targetProfile = ControllerProfile.SWITCH_STYLE,
                targetAutoBest = false,
                targetSpoof = prefs.spoofControllerNameEnabled
            )
        }
        btnProfileArcade.setOnClickListener {
            confirmIdentityChangeRestart(
                targetProfile = ControllerProfile.MOBILE_ARCADE,
                targetAutoBest = false,
                targetSpoof = prefs.spoofControllerNameEnabled
            )
        }

        btnBtGuidePrimary.setOnClickListener { onBtGuidePrimaryClicked() }
        btnBtGuideSecondary.setOnClickListener { openBluetoothSettings() }

        switchSpoofBtName.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            confirmIdentityChangeRestart(
                targetProfile = prefs.effectiveProfile(),
                targetAutoBest = prefs.autoBestMetadataEnabled,
                targetSpoof = isChecked
            )
        }

        btnMainLayoutPro.setOnClickListener { selectLayout(ControlLayout.PRO_STANDARD) }
        btnMainLayoutRacing.setOnClickListener { selectLayout(ControlLayout.RACING_WHEEL) }
        btnMainLayoutArcade.setOnClickListener { selectLayout(ControlLayout.ARCADE_FIGHTER) }

        btnMainGyroOff.setOnClickListener { selectGyroMode(GyroMode.OFF) }
        btnMainGyroTilt.setOnClickListener { selectGyroMode(GyroMode.TILT_STEER) }
        btnMainGyroAim.setOnClickListener { selectGyroMode(GyroMode.GYRO_AIM) }

        seekGyroSensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (isSyncingUi) return
                val pct = (progress + 50).coerceIn(50, 200)
                prefs.gyroSensitivityPercent = pct
                tvGyroSensValue.text = "$pct%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        switchGyroInvertY.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            prefs.gyroInvertY = isChecked
        }

        seekDeadzone.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (isSyncingUi) return
                val pct = (progress + 5).coerceIn(5, 30)
                prefs.deadzonePercent = pct
                tvDeadzoneValue.text = "$pct%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        switchFloatingSticks.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            prefs.floatingSticksEnabled = isChecked
        }

        switchVolumeTriggers.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            prefs.volumeTriggersEnabled = isChecked
        }

        switchHapticsRumble.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            prefs.rumbleEnabled = isChecked
            prefs.hapticsEnabled = isChecked
            hidService?.setRumbleEnabled(isChecked)
        }

        switchKeepScreenOn.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            prefs.keepScreenOn = isChecked
        }

        switchOrientationLocked.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            prefs.orientationLocked = isChecked
        }

        switchInstantLaunch.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            prefs.instantLaunchEnabled = isChecked
        }

        findViewById<Button>(R.id.btnTestRumbleHaptics).setOnClickListener {
            hidService?.testHapticAndRumble()
        }

        rowAdvancedHeader.setOnClickListener {
            isAdvancedExpanded = !isAdvancedExpanded
            advancedContentContainer.visibility = if (isAdvancedExpanded) View.VISIBLE else View.GONE
            tvAdvancedChevron.text = if (isAdvancedExpanded) "▾" else "▸"
        }

        rowGuideHeader.setOnClickListener {
            isGuideExpanded = !isGuideExpanded
            guideContentContainer.visibility = if (isGuideExpanded) View.VISIBLE else View.GONE
            tvGuideChevron.text = if (isGuideExpanded) "▾" else "▸"
        }

        btnRetryHidSetup.setOnClickListener {
            hidService?.retryHidRegistration()
            Toast.makeText(this, "Retrying Bluetooth HID registration…", Toast.LENGTH_SHORT).show()
        }

        btnOpenTrace.setOnClickListener { showDiagnosticsDialog() }
        btnInspectAndCopyTrace.setOnClickListener { showDiagnosticsDialog() }

        btnLaunchGamepad.setOnClickListener {
            launchGamepad()
        }
    }

    private fun showDiagnosticsDialog() {
        val snap = hidService?.getSnapshot() ?: lastSnapshot
        val report = snap?.diagnosticsReport?.takeIf { it.isNotBlank() }
            ?: "DroidPad Diagnostics\nService not connected yet. Open setup and try again."
        val scroll = android.widget.ScrollView(this).apply {
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val textView = TextView(this).apply {
            text = report
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setTextIsSelectable(true)
        }
        scroll.addView(textView)

        activeDialog?.dismiss()
        activeDialog = AlertDialog.Builder(this)
            .setTitle("Live Connection Trace")
            .setView(scroll)
            .setPositiveButton(R.string.btn_copy_trace) { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("DroidPad Trace", report))
                Toast.makeText(this, "Connection trace copied to clipboard", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(R.string.btn_retry_hid) { _, _ ->
                hidService?.retryHidRegistration()
                Toast.makeText(this, "Retrying HID profile registration…", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .setOnDismissListener { activeDialog = null }
            .show()
    }

    private fun syncUiFromPrefs() {
        isSyncingUi = true
        try {
            val mode = prefs.transportMode
            highlightSelectedTransport(mode)
            updateTransportHostCardVisibility(mode)
            highlightSelectedProfile(prefs.effectiveProfile())
            switchSpoofBtName.isChecked = prefs.spoofControllerNameEnabled
            highlightSelectedLayout(prefs.controlLayout)
            highlightGyroMode(prefs.gyroMode)

            val gyroSens = prefs.gyroSensitivityPercent
            tvGyroSensValue.text = "$gyroSens%"
            seekGyroSensitivity.progress = gyroSens - 50
            switchGyroInvertY.isChecked = prefs.gyroInvertY

            val dz = prefs.deadzonePercent
            tvDeadzoneValue.text = "$dz%"
            seekDeadzone.progress = dz - 5

            switchFloatingSticks.isChecked = prefs.floatingSticksEnabled
            switchVolumeTriggers.isChecked = prefs.volumeTriggersEnabled
            switchHapticsRumble.isChecked = prefs.hapticsEnabled && prefs.rumbleEnabled
            switchKeepScreenOn.isChecked = prefs.keepScreenOn
            switchOrientationLocked.isChecked = prefs.orientationLocked
            switchInstantLaunch.isChecked = prefs.instantLaunchEnabled

            if (!etMainWifiIp.hasFocus()) {
                etMainWifiIp.setText(prefs.lastWifiIp ?: "")
            }
            if (!etMainWifiPort.hasFocus()) {
                etMainWifiPort.setText(prefs.lastWifiPort.toString())
            }

            val snap = hidService?.getSnapshot() ?: lastSnapshot
            if (snap != null) {
                renderSnapshot(snap)
            } else {
                renderIdleHero(mode)
            }
        } finally {
            isSyncingUi = false
        }
    }

    private fun registerSnapshotListenerIfNeeded() {
        val svc = hidService ?: return
        if (!isActivityStarted || isSnapshotListenerRegistered) return
        svc.addListener(snapshotListener)
        isSnapshotListenerRegistered = true
    }

    private fun unregisterSnapshotListener() {
        if (!isSnapshotListenerRegistered) return
        hidService?.removeListener(snapshotListener)
        isSnapshotListenerRegistered = false
    }

    private fun launchGamepad() {
        val snap = lastSnapshot ?: hidService?.getSnapshot()
        val canOpen = snap != null && LaunchFlowDecider.canOpenController(
            transportMode = snap.transportMode,
            hidState = snap.state,
            wifiState = snap.wifiState
        )
        if (!canOpen) {
            Toast.makeText(
                this,
                "Complete Step 1–3 connection setup first before opening the gamepad.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        isLaunchingGamepad = true
        val openSettings = intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)
        intent.removeExtra(EXTRA_OPEN_SETTINGS)
        startActivity(
            Intent(this, GamepadActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        if (!openSettings && prefs.instantLaunchEnabled) {
            finish()
        }
    }

    private fun selectTransportMode(mode: TransportMode) {
        pendingLaunchOnConnect = false
        prefs.transportMode = mode
        highlightSelectedTransport(mode)
        updateTransportHostCardVisibility(mode)
        hidService?.setTransportMode(mode)
        if (mode == TransportMode.WIFI_XINPUT) {
            autoDiscoverableArmed = false
            hidService?.startWifiDiscovery()
        } else {
            hidService?.stopWifiDiscovery()
        }
        updatePermissionCardVisibility()
        startHidForegroundServiceIfPermitted()
        updateLaunchGateAndChecklist((lastSnapshot ?: hidService?.getSnapshot())?.copy(transportMode = mode))
    }

    private fun revertIdentityControls() {
        isSyncingUi = true
        try {
            switchSpoofBtName.isChecked = prefs.spoofControllerNameEnabled
            highlightSelectedProfile(prefs.effectiveProfile())
        } finally {
            isSyncingUi = false
        }
    }

    private fun confirmIdentityChangeRestart(
        targetProfile: ControllerProfile,
        targetAutoBest: Boolean,
        targetSpoof: Boolean
    ) {
        val currentEffective = prefs.effectiveProfile()
        val currentSpoof = prefs.spoofControllerNameEnabled
        if (!ControllerProfile.requiresRestartForIdentityChange(
                currentEffectiveProfile = currentEffective,
                targetProfile = targetProfile,
                currentSpoofEnabled = currentSpoof,
                targetSpoofEnabled = targetSpoof
            )
        ) {
            prefs.autoBestMetadataEnabled = targetAutoBest
            prefs.profile = targetProfile
            highlightSelectedProfile(targetProfile)
            return
        }

        if (isFinishing || isDestroyed) return
        val identityLabel = if (targetSpoof) targetProfile.btDeviceName else "Phone Default"
        activeDialog?.dismiss()
        activeDialog = AlertDialog.Builder(this)
            .setTitle("Restart to Apply Controller Identity?")
            .setMessage(
                "Switching to \"$identityLabel\" updates Bluetooth HID SDP descriptors and broadcast metadata.\n\n" +
                    "DroidPad will cleanly restart Bluetooth HID and relaunch so laptops see the new controller without stale Mobile/TV profiles."
            )
            .setPositiveButton("Restart & Apply") { _, _ ->
                prefs.autoBestMetadataEnabled = targetAutoBest
                prefs.profile = targetProfile
                prefs.spoofControllerNameEnabled = targetSpoof
                hidService?.prepareForIdentityRestart()
                unregisterSnapshotListener()
                if (isBound) {
                    try {
                        unbindService(serviceConnection)
                    } catch (_: Exception) {
                    }
                    isBound = false
                }
                try {
                    stopService(Intent(this, HidGamepadService::class.java))
                } catch (_: Exception) {
                }
                val restartIntent = Intent.makeRestartActivityTask(
                    ComponentName(this, MainActivity::class.java)
                ).apply {
                    putExtra(EXTRA_OPEN_SETTINGS, true)
                }
                startActivity(restartIntent)
                finishAffinity()
            }
            .setNegativeButton("Cancel") { _, _ ->
                revertIdentityControls()
            }
            .setOnCancelListener {
                revertIdentityControls()
            }
            .setOnDismissListener { activeDialog = null }
            .show()
    }

    private fun selectLayout(layout: ControlLayout) {
        prefs.controlLayout = layout
        highlightSelectedLayout(layout)
    }

    private fun selectGyroMode(mode: GyroMode) {
        prefs.gyroMode = mode
        highlightGyroMode(mode)
    }

    private fun highlightSelectedTransport(selected: TransportMode) {
        val isWifi = selected == TransportMode.WIFI_XINPUT
        applySegmentStyle(btnSegmentWifi, isWifi)
        applySegmentStyle(btnSegmentBt, !isWifi)
    }

    private fun updateTransportHostCardVisibility(mode: TransportMode) {
        val isWifi = mode == TransportMode.WIFI_XINPUT
        sectionWifiMain.visibility = if (isWifi) View.VISIBLE else View.GONE
        sectionBluetoothMain.visibility = if (isWifi) View.GONE else View.VISIBLE
        sectionAdvancedIdentity.visibility = if (isWifi) View.GONE else View.VISIBLE
        if (isWifi) {
            cardBtIdentityGuide.visibility = View.GONE
        }
    }

    private fun highlightSelectedProfile(selected: ControllerProfile) {
        val autoBestActive = prefs.autoBestMetadataEnabled && selected == ControllerProfile.UNIVERSAL_XBOX
        applyChipStyle(btnAutoBestMetadata, autoBestActive)
        btnAutoBestMetadata.text = if (autoBestActive) {
            "✓ ${getString(R.string.btn_auto_best_metadata)}"
        } else {
            getString(R.string.btn_auto_best_metadata)
        }
        applyChipStyle(btnProfileXbox, selected == ControllerProfile.UNIVERSAL_XBOX)
        applyChipStyle(btnProfilePs, selected == ControllerProfile.PLAYSTATION_STYLE)
        applyChipStyle(btnProfileSwitch, selected == ControllerProfile.SWITCH_STYLE)
        applyChipStyle(btnProfileArcade, selected == ControllerProfile.MOBILE_ARCADE)
        tvProfileSubtitle.text = if (autoBestActive) {
            "Auto Best • ${selected.btDeviceName} (SUBCLASS2_GAMEPAD)"
        } else {
            "${selected.displayName} • ${selected.sdpName}"
        }
    }

    private fun highlightSelectedLayout(selected: ControlLayout) {
        applyChipStyle(btnMainLayoutPro, selected == ControlLayout.PRO_STANDARD)
        applyChipStyle(btnMainLayoutRacing, selected == ControlLayout.RACING_WHEEL)
        applyChipStyle(btnMainLayoutArcade, selected == ControlLayout.ARCADE_FIGHTER)
        tvLayoutSubtitle.text = selected.subtitle
    }

    private fun highlightGyroMode(mode: GyroMode) {
        applyChipStyle(btnMainGyroOff, mode == GyroMode.OFF)
        applyChipStyle(btnMainGyroTilt, mode == GyroMode.TILT_STEER)
        applyChipStyle(btnMainGyroAim, mode == GyroMode.GYRO_AIM)
        gyroTuningContainer.visibility = if (mode == GyroMode.OFF) View.GONE else View.VISIBLE
    }

    private fun applySegmentStyle(button: Button, active: Boolean) {
        button.setBackgroundResource(if (active) R.drawable.bg_segment_active else R.drawable.bg_chip_idle)
        button.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    private fun applyChipStyle(button: Button, active: Boolean) {
        button.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_idle)
        button.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    private fun renderIdleHero(mode: TransportMode) {
        val isWifi = mode == TransportMode.WIFI_XINPUT
        val profile = prefs.effectiveProfile()
        tvHeroTransportBadge.text = if (isWifi) "Wi-Fi Xbox" else "Bluetooth HID"
        tvHeroRatePill.text = getString(R.string.hero_rate_standby)
        tvHeroRatePill.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        setPulseColor(R.color.accent_cyan, animate = true)
        tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        tvStatusTitle.text = if (isWifi) "Initializing Wi-Fi XInput…" else "Initializing Bluetooth HID…"
        tvStatusDetail.text = if (isWifi) {
            "Scan LAN or enter PC IP to connect"
        } else {
            "Profile: ${profile.displayName} • Preparing HID gamepad"
        }
        updateHeroActionButton(
            isConnectedOrConnecting = false,
            hasSavedTarget = hasSavedReconnectTarget(mode, emptyList()),
            mode = mode,
            guideHealth = BtIdentityHealth.DISABLED
        )
        renderIdleBroadcastBadge(profile)
        updateDiscoverableButtonState(null)
        updateLaunchGateAndChecklist(null)
        cardBtIdentityGuide.visibility = View.GONE
    }

    private fun applyStepPill(view: TextView, state: StepBadgeState, label: String) {
        view.text = label
        val (bgRes, colorRes) = when (state) {
            StepBadgeState.DONE -> R.drawable.bg_step_done to R.color.accent_emerald
            StepBadgeState.ACTIVE -> R.drawable.bg_step_active to R.color.status_amber
            StepBadgeState.ERROR -> R.drawable.bg_step_error to R.color.status_red
            StepBadgeState.IDLE -> R.drawable.bg_step_idle to R.color.text_secondary
        }
        view.setBackgroundResource(bgRes)
        view.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    private fun updateLaunchGateAndChecklist(snap: HidServiceSnapshot?) {
        val mode = snap?.transportMode ?: prefs.transportMode
        val isWifi = mode == TransportMode.WIFI_XINPUT
        val permsOk = if (isWifi) hasWifiMulticastPermission() else missingBluetoothPermissions().isEmpty()

        val canOpen: Boolean
        val hostLabel: String

        if (isWifi) {
            val wifiState = snap?.wifiState ?: WifiConnectionState.IDLE
            val connectedHost = snap?.connectedWifiHost
            val step3Ok = wifiState == WifiConnectionState.CONNECTED && connectedHost != null
            hostLabel = connectedHost?.pcName ?: "Windows PC"

            applyStepPill(
                tvSetupStep1,
                if (permsOk) StepBadgeState.DONE else StepBadgeState.ACTIVE,
                if (permsOk) "✓ Wi-Fi" else "1 · Perms"
            )
            applyStepPill(
                tvSetupStep2,
                if (permsOk) StepBadgeState.DONE else StepBadgeState.IDLE,
                if (permsOk) "✓ Bridge" else "2 · Bridge"
            )
            btnRetryHidSetup.visibility = View.GONE

            when (wifiState) {
                WifiConnectionState.CONNECTED ->
                    applyStepPill(tvSetupStep3, StepBadgeState.DONE, "✓ $hostLabel")
                WifiConnectionState.CONNECTING, WifiConnectionState.DISCOVERING ->
                    applyStepPill(tvSetupStep3, StepBadgeState.ACTIVE, "⏳ Scanning")
                WifiConnectionState.ERROR ->
                    applyStepPill(tvSetupStep3, StepBadgeState.ERROR, "✕ Failed")
                WifiConnectionState.IDLE ->
                    applyStepPill(tvSetupStep3, StepBadgeState.ACTIVE, "3 · Connect")
            }

            tvSetupHint.text = if (step3Ok) {
                "Xbox 360 link active with $hostLabel."
            } else {
                "Start the Windows bridge and tap Scan LAN to auto-link."
            }

            if (permsOk && !step3Ok && wifiState != WifiConnectionState.CONNECTING) {
                btnStep3Action.text = getString(R.string.btn_scan_lan)
                btnStep3Action.visibility = View.VISIBLE
            } else {
                btnStep3Action.visibility = View.GONE
            }

            canOpen = snap != null && LaunchFlowDecider.canOpenController(
                transportMode = TransportMode.WIFI_XINPUT,
                hidState = snap.state,
                wifiState = wifiState
            )
            if (!canOpen) {
                btnLaunchGamepad.text = getString(R.string.btn_launch_locked_connect_wifi)
            }
        } else {
            val hidState = snap?.state ?: HidConnectionState.REGISTERING
            val guideHealth = if (snap != null) effectiveGuideHealth(snap) else BtIdentityHealth.DISABLED
            val btOn = snap != null &&
                hidState != HidConnectionState.BT_DISABLED &&
                hidState != HidConnectionState.PERMISSION_REQUIRED &&
                hidState != HidConnectionState.UNSUPPORTED
            val step1Ok = permsOk && btOn

            applyStepPill(
                tvSetupStep1,
                if (step1Ok) StepBadgeState.DONE else StepBadgeState.ACTIVE,
                when {
                    !permsOk -> "1 · Allow"
                    !btOn -> "1 · BT Off"
                    else -> "✓ BT On"
                }
            )

            val hidRegistered = snap != null && (
                hidState == HidConnectionState.READY ||
                    hidState == HidConnectionState.CONNECTING ||
                    hidState == HidConnectionState.CONNECTED
                )
            val identityOk = !prefs.spoofControllerNameEnabled ||
                snap?.btIdentityHealth == BtIdentityHealth.VERIFIED_CONTROLLER ||
                snap?.btIdentityHealth == BtIdentityHealth.OEM_RENAME_BLOCKED
            val step2Ok = step1Ok && hidRegistered && identityOk

            btnRetryHidSetup.visibility = if (step1Ok && !hidRegistered) View.VISIBLE else View.GONE

            when {
                !step1Ok -> applyStepPill(tvSetupStep2, StepBadgeState.IDLE, "2 · HID")
                hidState == HidConnectionState.ERROR -> applyStepPill(tvSetupStep2, StepBadgeState.ERROR, "✕ HID Err")
                hidState == HidConnectionState.CONNECTED -> applyStepPill(tvSetupStep2, StepBadgeState.DONE, "✓ HID Ready")
                hidState == HidConnectionState.REGISTERING || !hidRegistered ->
                    applyStepPill(tvSetupStep2, StepBadgeState.ACTIVE, "⏳ Registering")
                guideHealth == BtIdentityHealth.NEEDS_BT_CYCLE || guideHealth == BtIdentityHealth.AWAITING_BT_ON ->
                    applyStepPill(tvSetupStep2, StepBadgeState.ACTIVE, "2 · Cycle BT")
                else -> applyStepPill(tvSetupStep2, StepBadgeState.DONE, "✓ HID Ready")
            }

            hostLabel = snap?.connectedDeviceName ?: "Host"
            val step3Ok = hidState == HidConnectionState.CONNECTED
            when {
                step3Ok -> applyStepPill(tvSetupStep3, StepBadgeState.DONE, "✓ $hostLabel")
                hidState == HidConnectionState.CONNECTING ->
                    applyStepPill(tvSetupStep3, StepBadgeState.ACTIVE, "⏳ Linking")
                step2Ok -> applyStepPill(tvSetupStep3, StepBadgeState.ACTIVE, "3 · Pair/Link")
                else -> applyStepPill(tvSetupStep3, StepBadgeState.IDLE, "3 · Host")
            }

            tvSetupHint.text = when {
                !permsOk -> "Tap Grant Permissions below to start Bluetooth auto-setup."
                !btOn -> "Tap Turn On BT — Steps 2 & 3 will auto-complete afterward."
                hidState == HidConnectionState.ERROR -> snap?.errorMessage ?: "HID registration failed — tap Retry HID."
                !hidRegistered -> "Registering HID controller profile automatically…"
                guideHealth == BtIdentityHealth.NEEDS_BT_CYCLE -> "Quick BT OFF → ON locks your controller identity."
                step3Ok -> "Connected to $hostLabel. Tap below if gamepad didn't open."
                hidState == HidConnectionState.CONNECTING -> "Connecting to $hostLabel automatically…"
                !snap?.errorMessage.isNullOrBlank() -> "${snap?.errorMessage}"
                else -> "Tap Discoverable or Connect a paired host below."
            }

            if (step2Ok && !step3Ok && hidState != HidConnectionState.CONNECTING) {
                btnStep3Action.text = getString(R.string.btn_make_discoverable)
                btnStep3Action.visibility = View.VISIBLE
            } else {
                btnStep3Action.visibility = View.GONE
            }

            canOpen = snap != null && LaunchFlowDecider.canOpenController(
                transportMode = TransportMode.BLUETOOTH_HID,
                hidState = hidState,
                wifiState = snap.wifiState
            )
            if (!canOpen) {
                btnLaunchGamepad.setText(
                    when {
                        !permsOk -> R.string.btn_launch_locked_perm
                        !btOn -> R.string.btn_launch_locked_bt_off
                        guideHealth == BtIdentityHealth.NEEDS_BT_CYCLE ||
                            guideHealth == BtIdentityHealth.AWAITING_BT_ON -> R.string.btn_launch_locked_cycle
                        !hidRegistered -> R.string.btn_launch_locked_registering
                        else -> R.string.btn_launch_locked_connect_bt
                    }
                )
            }
        }

        if (canOpen) {
            btnLaunchGamepad.isEnabled = true
            btnLaunchGamepad.alpha = 1.0f
            btnLaunchGamepad.setBackgroundResource(R.drawable.bg_cta_button)
            btnLaunchGamepad.setTextColor(ContextCompat.getColor(this, R.color.bg_obsidian))
            btnLaunchGamepad.text = getString(R.string.btn_launch_unlocked_fmt, hostLabel)
        } else {
            btnLaunchGamepad.isEnabled = false
            btnLaunchGamepad.alpha = 0.55f
            btnLaunchGamepad.setBackgroundResource(R.drawable.bg_secondary_button)
            btnLaunchGamepad.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }
    }

    private fun isDiscoverableReady(snap: HidServiceSnapshot?): Boolean {
        if (snap == null) return false
        if (snap.transportMode != TransportMode.BLUETOOTH_HID) return false
        val hidReady = snap.state == HidConnectionState.READY ||
            snap.state == HidConnectionState.CONNECTED
        if (!hidReady) return false
        if (!prefs.spoofControllerNameEnabled) return true
        return snap.btIdentityHealth == BtIdentityHealth.VERIFIED_CONTROLLER ||
            snap.btIdentityHealth == BtIdentityHealth.OEM_RENAME_BLOCKED
    }

    private fun updateDiscoverableButtonState(snap: HidServiceSnapshot?) {
        val guideHealth = if (snap != null) effectiveGuideHealth(snap) else BtIdentityHealth.DISABLED
        val mode = snap?.transportMode ?: prefs.transportMode
        when (BtAutoPipeline.resolveDiscoverableButtonMode(mode, snap?.state, guideHealth)) {
            BtActionButtonMode.PREPARING_HID -> {
                btnDiscoverable.text = getString(R.string.btn_discoverable_preparing)
                btnDiscoverable.isEnabled = false
                btnDiscoverable.alpha = 0.55f
            }
            BtActionButtonMode.RETRY_HID -> {
                btnDiscoverable.text = getString(R.string.btn_retry_hid)
                btnDiscoverable.isEnabled = true
                btnDiscoverable.alpha = 1.0f
            }
            BtActionButtonMode.TURN_ON_BT -> {
                btnDiscoverable.text = getString(R.string.hero_action_turn_on_bt)
                btnDiscoverable.isEnabled = true
                btnDiscoverable.alpha = 1.0f
            }
            BtActionButtonMode.CYCLE_BT_FIRST -> {
                btnDiscoverable.text = getString(R.string.btn_discoverable_cycle_first)
                btnDiscoverable.isEnabled = true
                btnDiscoverable.alpha = 1.0f
            }
            BtActionButtonMode.CONNECTED_DISCOVERABLE -> {
                btnDiscoverable.text = getString(R.string.btn_make_discoverable_connected)
                btnDiscoverable.isEnabled = true
                btnDiscoverable.alpha = 1.0f
            }
            BtActionButtonMode.READY_DISCOVERABLE -> {
                btnDiscoverable.text = getString(R.string.btn_make_discoverable)
                btnDiscoverable.isEnabled = true
                btnDiscoverable.alpha = 1.0f
            }
        }
    }

    private fun renderIdleBroadcastBadge(profile: ControllerProfile) {
        val label = if (prefs.spoofControllerNameEnabled) {
            "Broadcast Name: ${profile.btDeviceName}"
        } else {
            "Broadcast Name: Phone Default"
        }
        tvBtBroadcastName.text = label
        tvBtBroadcastName.setTextColor(
            ContextCompat.getColor(
                this,
                if (prefs.spoofControllerNameEnabled) R.color.accent_cyan else R.color.text_secondary
            )
        )
    }

    private fun effectiveGuideHealth(snap: HidServiceSnapshot): BtIdentityHealth {
        if (snap.transportMode != TransportMode.BLUETOOTH_HID) return BtIdentityHealth.DISABLED
        if (snap.state == HidConnectionState.PERMISSION_REQUIRED ||
            snap.state == HidConnectionState.UNSUPPORTED
        ) {
            return BtIdentityHealth.DISABLED
        }
        if (snap.state == HidConnectionState.BT_DISABLED &&
            snap.btIdentityHealth == BtIdentityHealth.DISABLED
        ) {
            return BtIdentityHealth.BT_OFF
        }
        return snap.btIdentityHealth
    }

    private fun renderBtBroadcastBadge(snap: HidServiceSnapshot) {
        val adapterName = snap.activeBtAdapterName
        val identityName = adapterName ?: snap.activeProfile.btDeviceName
        val hostName = snap.connectedDeviceName ?: "Host"
        when (
            BtAutoPipeline.resolveBroadcastBadgeMode(
                hidState = snap.state,
                guideHealth = effectiveGuideHealth(snap),
                isNameSpoofed = snap.btNameSpoofed,
                adapterName = adapterName
            )
        ) {
            BtBadgeMode.CONNECTED_HOST -> {
                tvBtBroadcastName.text = getString(R.string.bt_connected_identity_fmt, hostName, identityName)
                tvBtBroadcastName.setTextColor(ContextCompat.getColor(this, R.color.accent_emerald))
            }
            BtBadgeMode.CONNECTING_HOST -> {
                tvBtBroadcastName.text = getString(R.string.bt_connecting_identity_fmt, hostName, identityName)
                tvBtBroadcastName.setTextColor(ContextCompat.getColor(this, R.color.status_amber))
            }
            BtBadgeMode.READY_TO_PAIR -> {
                tvBtBroadcastName.text = getString(R.string.bt_verified_identity_fmt, identityName)
                tvBtBroadcastName.setTextColor(ContextCompat.getColor(this, R.color.accent_emerald))
            }
            BtBadgeMode.BT_OFF -> {
                tvBtBroadcastName.text = getString(R.string.bt_broadcast_name_off)
                tvBtBroadcastName.setTextColor(ContextCompat.getColor(this, R.color.status_amber))
            }
            BtBadgeMode.HID_ERROR -> {
                tvBtBroadcastName.text = getString(R.string.bt_broadcast_name_hid_error)
                tvBtBroadcastName.setTextColor(ContextCompat.getColor(this, R.color.status_red))
            }
            BtBadgeMode.BROADCAST_NAME_MATCHED -> {
                tvBtBroadcastName.text = "Broadcast Name: $adapterName"
                tvBtBroadcastName.setTextColor(ContextCompat.getColor(this, R.color.accent_emerald))
            }
            BtBadgeMode.BROADCAST_NAME_PENDING -> {
                tvBtBroadcastName.text = "Broadcast Name: $adapterName"
                tvBtBroadcastName.setTextColor(
                    ContextCompat.getColor(
                        this,
                        if (prefs.spoofControllerNameEnabled) R.color.status_amber else R.color.text_secondary
                    )
                )
            }
            BtBadgeMode.IDLE_DEFAULT -> renderIdleBroadcastBadge(snap.activeProfile)
        }
    }

    private fun renderBtIdentityGuide(snap: HidServiceSnapshot, guideHealth: BtIdentityHealth) {
        val profileName = snap.activeProfile.btDeviceName
        when (guideHealth) {
            BtIdentityHealth.BT_OFF -> {
                cardBtIdentityGuide.visibility = View.GONE
            }
            BtIdentityHealth.NEEDS_BT_CYCLE -> {
                cardBtIdentityGuide.visibility = View.VISIBLE
                tvBtGuideTitle.text = getString(R.string.bt_guide_title_needs_cycle)
                tvBtGuideTitle.setTextColor(ContextCompat.getColor(this, R.color.status_amber))
                tvBtGuideDesc.text = getString(R.string.bt_guide_desc_needs_cycle, profileName)
                btnBtGuidePrimary.text = getString(R.string.bt_guide_btn_cycle)
                btnBtGuidePrimary.setBackgroundResource(R.drawable.bg_secondary_button)
                btnBtGuidePrimary.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
                btnBtGuideSecondary.visibility = View.GONE
            }
            BtIdentityHealth.AWAITING_BT_ON -> {
                cardBtIdentityGuide.visibility = View.VISIBLE
                tvBtGuideTitle.text = getString(R.string.bt_guide_title_awaiting_on)
                tvBtGuideTitle.setTextColor(ContextCompat.getColor(this, R.color.accent_emerald))
                tvBtGuideDesc.text = getString(R.string.bt_guide_desc_awaiting_on, profileName)
                btnBtGuidePrimary.text = getString(R.string.bt_guide_btn_turn_on_now)
                btnBtGuidePrimary.setBackgroundResource(R.drawable.bg_cta_button)
                btnBtGuidePrimary.setTextColor(ContextCompat.getColor(this, R.color.bg_obsidian))
                btnBtGuideSecondary.visibility = View.GONE
            }
            BtIdentityHealth.OEM_RENAME_BLOCKED -> {
                cardBtIdentityGuide.visibility = View.VISIBLE
                tvBtGuideTitle.text = getString(R.string.bt_guide_title_oem_blocked)
                tvBtGuideTitle.setTextColor(ContextCompat.getColor(this, R.color.status_red))
                tvBtGuideDesc.text = getString(R.string.bt_guide_desc_oem_blocked)
                btnBtGuidePrimary.text = getString(R.string.bt_guide_btn_use_wifi)
                btnBtGuidePrimary.setBackgroundResource(R.drawable.bg_secondary_button)
                btnBtGuidePrimary.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
                btnBtGuideSecondary.visibility = View.VISIBLE
            }
            else -> {
                cardBtIdentityGuide.visibility = View.GONE
            }
        }
    }

    private fun renderSnapshot(snap: HidServiceSnapshot) {
        val isWifi = snap.transportMode == TransportMode.WIFI_XINPUT
        highlightSelectedTransport(snap.transportMode)
        updateTransportHostCardVisibility(snap.transportMode)
        highlightSelectedProfile(snap.activeProfile)

        tvHeroTransportBadge.text = if (isWifi) "Wi-Fi Xbox" else "Bluetooth HID"
        if (snap.reportHz > 0) {
            tvHeroRatePill.text = "${snap.reportHz} Hz"
            tvHeroRatePill.setTextColor(ContextCompat.getColor(this, R.color.accent_emerald))
        } else {
            tvHeroRatePill.text = getString(R.string.hero_rate_standby)
            tvHeroRatePill.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }

        val isConnectedOrConnecting: Boolean
        if (isWifi) {
            isConnectedOrConnecting = snap.wifiState == WifiConnectionState.CONNECTED ||
                snap.wifiState == WifiConnectionState.CONNECTING

            val wifiColor = when (snap.wifiState) {
                WifiConnectionState.CONNECTED -> R.color.accent_emerald
                WifiConnectionState.CONNECTING, WifiConnectionState.DISCOVERING -> R.color.status_amber
                WifiConnectionState.ERROR -> R.color.status_red
                WifiConnectionState.IDLE -> R.color.accent_cyan
            }
            setPulseColor(wifiColor, animate = snap.wifiState == WifiConnectionState.CONNECTING || snap.wifiState == WifiConnectionState.DISCOVERING || snap.wifiState == WifiConnectionState.CONNECTED)
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, wifiColor))
            tvStatusTitle.text = when (snap.wifiState) {
                WifiConnectionState.CONNECTED ->
                    "Connected to ${snap.connectedWifiHost?.pcName ?: "PC"}"
                WifiConnectionState.CONNECTING ->
                    "Connecting to ${snap.connectedWifiHost?.pcName ?: "PC"}…"
                else -> snap.wifiState.label
            }
            tvStatusDetail.text = when {
                snap.errorMessage != null -> snap.errorMessage
                (snap.wifiState == WifiConnectionState.CONNECTED ||
                    snap.wifiState == WifiConnectionState.CONNECTING) &&
                    snap.connectedWifiHost != null ->
                    "${snap.connectedWifiHost.hostIp}:${snap.connectedWifiHost.udpPort} • Same-Wi-Fi XInput"
                else -> "Ultra-low-latency UDP Xbox 360 bridge"
            }
        } else {
            isConnectedOrConnecting = snap.state == HidConnectionState.CONNECTED ||
                snap.state == HidConnectionState.CONNECTING

            val statusColor = when (snap.state) {
                HidConnectionState.CONNECTED -> R.color.accent_emerald
                HidConnectionState.CONNECTING, HidConnectionState.REGISTERING -> R.color.status_amber
                HidConnectionState.ERROR,
                HidConnectionState.BT_DISABLED,
                HidConnectionState.UNSUPPORTED -> R.color.status_red
                else -> R.color.accent_cyan
            }
            setPulseColor(statusColor, animate = snap.state == HidConnectionState.CONNECTING || snap.state == HidConnectionState.REGISTERING || snap.state == HidConnectionState.CONNECTED)
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, statusColor))
            tvStatusTitle.text = when (snap.state) {
                HidConnectionState.CONNECTED -> "Connected to ${snap.connectedDeviceName ?: "Host"}"
                HidConnectionState.CONNECTING -> "Connecting to ${snap.connectedDeviceName ?: "Host"}…"
                else -> snap.state.label
            }
            tvStatusDetail.text = snap.errorMessage
                ?: "Profile: ${snap.activeProfile.displayName} • ${snap.activeProfile.sdpName}"
        }

        val guideHealth = effectiveGuideHealth(snap)
        val hasSavedTarget = hasSavedReconnectTarget(snap.transportMode, snap.pairedDevices)
        updateHeroActionButton(isConnectedOrConnecting, hasSavedTarget, snap.transportMode, guideHealth)

        renderBtIdentityGuide(snap, guideHealth)
        updateDiscoverableButtonState(snap)
        updateLaunchGateAndChecklist(snap)
        renderWifiHosts(snap)
        renderPairedBtDevices(snap)
        renderBtBroadcastBadge(snap)
        maybeHandleBtAlreadyOnConflict(snap, guideHealth)

        if (!isWifi) {
            val isBtOff = snap.state == HidConnectionState.BT_DISABLED ||
                guideHealth == BtIdentityHealth.BT_OFF
            if (isBtOff) {
                wasBtDisabledInUi = true
                hasAutoRequestedDiscoverableThisTurnOn = false
            } else if (wasBtDisabledInUi) {
                wasBtDisabledInUi = false
                hasAutoRequestedDiscoverableThisTurnOn = false
                if (!intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
                    hidService?.autoConnectIfNeeded(
                        lastBtAddress = prefs.lastBtAddress,
                        lastWifiIp = prefs.lastWifiIp,
                        lastWifiPort = prefs.lastWifiPort,
                        lastWifiName = prefs.lastWifiName
                    )
                }
            }
        }

        val savedBtAddr = prefs.lastBtAddress
        val hasBondedSavedTarget = !savedBtAddr.isNullOrBlank() &&
            snap.pairedDevices.any { it.address == savedBtAddr }
        val nextStep = if (isWifi) {
            AutoNextStep.NONE
        } else {
            BtAutoPipeline.nextAction(
                transportMode = snap.transportMode,
                hasPermissions = missingBluetoothPermissions().isEmpty(),
                hidState = snap.state,
                guideHealth = guideHealth,
                discoverableReady = isDiscoverableReady(snap),
                hasBondedSavedTarget = hasBondedSavedTarget,
                autoDiscoverableArmed = autoDiscoverableArmed
            )
        }

        val shouldAutoLaunch = (
            pendingLaunchOnConnect ||
                (prefs.instantLaunchEnabled && !intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false))
            ) &&
            isActivityResumed &&
            !isLaunchingGamepad &&
            LaunchFlowDecider.canOpenController(snap.transportMode, snap.state, snap.wifiState)
        if (shouldAutoLaunch) {
            pendingLaunchOnConnect = false
            autoDiscoverableArmed = false
            launchGamepad()
            return
        }

        if (nextStep == AutoNextStep.AUTO_DISCOVERABLE &&
            isActivityResumed &&
            !isLaunchingSystemBtFlow &&
            !hasAutoRequestedDiscoverableThisTurnOn &&
            !intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)
        ) {
            hasAutoRequestedDiscoverableThisTurnOn = true
            autoDiscoverableArmed = false
            pendingLaunchOnConnect = true
            onDiscoverableClicked()
        }
    }

    private fun setPulseColor(colorRes: Int, animate: Boolean = true) {
        val c = ContextCompat.getColor(this, colorRes)
        viewHeroPulseDot.backgroundTintList = ColorStateList.valueOf(c)
        if (::consoleHeroOrb.isInitialized) {
            consoleHeroOrb.setStatusColor(c, animateSweep = animate)
        }
    }

    private fun selectCockpitTab(index: Int) {
        tabConnectContainer.visibility = if (index == 0) View.VISIBLE else View.GONE
        tabTuneContainer.visibility = if (index == 1) View.VISIBLE else View.GONE
        tabIdentityContainer.visibility = if (index == 2) View.VISIBLE else View.GONE

        val activeText = ContextCompat.getColor(this, R.color.text_primary)
        val idleText = ContextCompat.getColor(this, R.color.text_secondary)

        btnTabConnect.setBackgroundResource(if (index == 0) R.drawable.bg_tab_active else R.drawable.bg_tab_idle)
        btnTabConnect.setTextColor(if (index == 0) activeText else idleText)

        btnTabTune.setBackgroundResource(if (index == 1) R.drawable.bg_tab_active else R.drawable.bg_tab_idle)
        btnTabTune.setTextColor(if (index == 1) activeText else idleText)

        btnTabIdentity.setBackgroundResource(if (index == 2) R.drawable.bg_tab_active else R.drawable.bg_tab_idle)
        btnTabIdentity.setTextColor(if (index == 2) activeText else idleText)
    }

    private fun hasSavedReconnectTarget(
        mode: TransportMode,
        pairedDevices: List<com.ismeetpandey.droidpad.bluetooth.PairedDeviceUi>
    ): Boolean {
        return if (mode == TransportMode.WIFI_XINPUT) {
            !prefs.lastWifiIp.isNullOrBlank()
        } else {
            val savedAddr = prefs.lastBtAddress
            !savedAddr.isNullOrBlank() && (pairedDevices.isEmpty() || pairedDevices.any { it.address == savedAddr })
        }
    }

    private fun updateHeroActionButton(
        isConnectedOrConnecting: Boolean,
        hasSavedTarget: Boolean,
        mode: TransportMode,
        guideHealth: BtIdentityHealth
    ) {
        val isBt = mode == TransportMode.BLUETOOTH_HID
        when {
            isConnectedOrConnecting -> {
                btnHeroAction.text = getString(R.string.hero_action_disconnect)
                btnHeroAction.setBackgroundResource(R.drawable.bg_danger_button)
                btnHeroAction.setTextColor(ContextCompat.getColor(this, R.color.status_red))
            }
            isBt && (guideHealth == BtIdentityHealth.BT_OFF || guideHealth == BtIdentityHealth.AWAITING_BT_ON) -> {
                btnHeroAction.text = getString(R.string.hero_action_turn_on_bt)
                btnHeroAction.setBackgroundResource(R.drawable.bg_cta_button)
                btnHeroAction.setTextColor(ContextCompat.getColor(this, R.color.bg_obsidian))
            }
            isBt && guideHealth == BtIdentityHealth.NEEDS_BT_CYCLE -> {
                btnHeroAction.text = getString(R.string.hero_action_cycle_bt)
                btnHeroAction.setBackgroundResource(R.drawable.bg_secondary_button)
                btnHeroAction.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
            }
            hasSavedTarget -> {
                btnHeroAction.text = getString(R.string.hero_action_reconnect)
                btnHeroAction.setBackgroundResource(R.drawable.bg_secondary_button)
                btnHeroAction.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
            }
            else -> {
                btnHeroAction.text = getString(R.string.hero_action_test)
                btnHeroAction.setBackgroundResource(R.drawable.bg_secondary_button)
                btnHeroAction.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
            }
        }
    }

    private fun onHeroActionClicked() {
        val snap = lastSnapshot ?: hidService?.getSnapshot()
        val mode = snap?.transportMode ?: prefs.transportMode
        val isWifi = mode == TransportMode.WIFI_XINPUT
        val isConnectedOrConnecting = if (snap == null) {
            false
        } else if (isWifi) {
            snap.wifiState == WifiConnectionState.CONNECTED ||
                snap.wifiState == WifiConnectionState.CONNECTING
        } else {
            snap.state == HidConnectionState.CONNECTED ||
                snap.state == HidConnectionState.CONNECTING
        }

        if (isConnectedOrConnecting) {
            pendingLaunchOnConnect = false
            autoDiscoverableArmed = false
            if (isWifi) {
                hidService?.disconnectWifiHost()
            } else {
                hidService?.disconnectCurrentDevice()
            }
            return
        }

        if (!isWifi && snap != null) {
            val guideHealth = effectiveGuideHealth(snap)
            if (guideHealth == BtIdentityHealth.BT_OFF || guideHealth == BtIdentityHealth.AWAITING_BT_ON) {
                triggerEnableBluetooth()
                return
            }
            if (guideHealth == BtIdentityHealth.NEEDS_BT_CYCLE) {
                triggerCycleBluetooth()
                return
            }
        }

        if (isWifi) {
            val ip = prefs.lastWifiIp
            if (!ip.isNullOrBlank()) {
                pendingLaunchOnConnect = true
                hidService?.setTransportMode(TransportMode.WIFI_XINPUT)
                hidService?.connectWifiManual(ip, prefs.lastWifiPort)
            } else {
                hidService?.testHapticAndRumble()
            }
        } else {
            val addr = prefs.lastBtAddress
            if (!addr.isNullOrBlank()) {
                pendingLaunchOnConnect = true
                autoDiscoverableArmed = false
                hidService?.setTransportMode(TransportMode.BLUETOOTH_HID)
                hidService?.connectDevice(addr)
            } else {
                pendingLaunchOnConnect = true
                autoDiscoverableArmed = true
                onDiscoverableClicked()
            }
        }
    }

    private fun armAutoBtPipeline() {
        intent.removeExtra(EXTRA_OPEN_SETTINGS)
        pendingLaunchOnConnect = true
        autoDiscoverableArmed = true
        hasAutoRequestedDiscoverableThisTurnOn = false
        hidService?.clearSuppressAutoReconnect()
        hidService?.autoConnectIfNeeded(
            lastBtAddress = prefs.lastBtAddress,
            lastWifiIp = prefs.lastWifiIp,
            lastWifiPort = prefs.lastWifiPort,
            lastWifiName = prefs.lastWifiName
        )
    }

    private fun onDiscoverableClicked() {
        val missingBt = missingBluetoothPermissions()
        if (missingBt.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missingBt, REQ_PERMISSIONS)
            return
        }
        val snap = lastSnapshot ?: hidService?.getSnapshot()
        val guideHealth = if (snap != null) effectiveGuideHealth(snap) else BtIdentityHealth.DISABLED
        val btnMode = BtAutoPipeline.resolveDiscoverableButtonMode(
            transportMode = snap?.transportMode ?: prefs.transportMode,
            hidState = snap?.state,
            guideHealth = guideHealth
        )
        when (btnMode) {
            BtActionButtonMode.PREPARING_HID -> {
                armAutoBtPipeline()
                Toast.makeText(this, "Preparing Bluetooth HID controller…", Toast.LENGTH_SHORT).show()
                return
            }
            BtActionButtonMode.RETRY_HID -> {
                armAutoBtPipeline()
                hidService?.retryHidRegistration()
                Toast.makeText(this, "Retrying Bluetooth HID registration…", Toast.LENGTH_SHORT).show()
                return
            }
            BtActionButtonMode.TURN_ON_BT -> {
                triggerEnableBluetooth()
                return
            }
            BtActionButtonMode.CYCLE_BT_FIRST -> {
                triggerCycleBluetooth(showManualHint = true)
                return
            }
            BtActionButtonMode.CONNECTED_DISCOVERABLE,
            BtActionButtonMode.READY_DISCOVERABLE -> Unit
        }

        pendingLaunchOnConnect = true
        hidService?.ensureControllerBtIdentityApplied()
        val discoverableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
        }
        isLaunchingSystemBtFlow = true
        try {
            startActivity(discoverableIntent)
        } catch (_: SecurityException) {
            isLaunchingSystemBtFlow = false
            requestMissingPermissions()
        } catch (_: ActivityNotFoundException) {
            isLaunchingSystemBtFlow = false
            Toast.makeText(this, "Bluetooth discoverability unavailable on this device", Toast.LENGTH_SHORT).show()
        }
    }

    private fun triggerEnableBluetooth() {
        armAutoBtPipeline()
        if (hidService?.tryAutoEnableBluetooth() == true) {
            Toast.makeText(this, "Turning Bluetooth ON automatically…", Toast.LENGTH_SHORT).show()
        } else {
            requestEnableBluetooth()
        }
    }

    private fun triggerCycleBluetooth(showManualHint: Boolean = false) {
        armAutoBtPipeline()
        if (hidService?.tryAutoCycleBluetooth() == true) {
            Toast.makeText(this, "Restarting Bluetooth OFF → ON automatically…", Toast.LENGTH_SHORT).show()
        } else {
            if (showManualHint) {
                Toast.makeText(
                    this,
                    "Toggle Bluetooth OFF → ON once — DroidPad will auto-resume.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            openBluetoothSettings()
        }
    }

    private fun maybeHandleBtAlreadyOnConflict(snap: HidServiceSnapshot, guideHealth: BtIdentityHealth) {
        val conflictResolved = snap.transportMode != TransportMode.BLUETOOTH_HID ||
            guideHealth == BtIdentityHealth.VERIFIED_CONTROLLER ||
            guideHealth == BtIdentityHealth.BT_OFF ||
            guideHealth == BtIdentityHealth.AWAITING_BT_ON ||
            snap.state == HidConnectionState.BT_DISABLED ||
            snap.state == HidConnectionState.CONNECTED
        if (conflictResolved) {
            btConflictDialog?.dismiss()
            btConflictDialog = null
            if (guideHealth == BtIdentityHealth.VERIFIED_CONTROLLER ||
                snap.state == HidConnectionState.CONNECTED
            ) {
                hasPromptedBtConflictThisSession = false
            }
            return
        }

        if (!isActivityResumed || isLaunchingSystemBtFlow) {
            return
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) && !snap.wasBtAlreadyOnAtLaunch) {
            return
        }
        val canAutoCycle = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
        if (!BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = snap.transportMode,
                hasPermissions = missingBluetoothPermissions().isEmpty(),
                hidState = snap.state,
                guideHealth = guideHealth,
                canAutoCycleSupported = canAutoCycle,
                alreadyPrompted = hasPromptedBtConflictThisSession,
                wasBtAlreadyOnAtLaunch = snap.wasBtAlreadyOnAtLaunch
            )
        ) {
            return
        }

        hasPromptedBtConflictThisSession = true
        btConflictDialog?.dismiss()
        val isHidError = snap.state == HidConnectionState.ERROR
        val isColdBtOn = snap.wasBtAlreadyOnAtLaunch && !isHidError && guideHealth != BtIdentityHealth.NEEDS_BT_CYCLE
        val title = when {
            isHidError -> getString(R.string.dialog_bt_conflict_hid_title)
            isColdBtOn -> getString(R.string.dialog_bt_already_on_title)
            else -> getString(R.string.dialog_bt_conflict_cycle_title)
        }
        val message = when {
            isHidError -> getString(R.string.dialog_bt_conflict_hid_msg)
            isColdBtOn -> getString(R.string.dialog_bt_already_on_msg)
            else -> getString(R.string.dialog_bt_conflict_cycle_msg, snap.activeProfile.btDeviceName)
        }
        val actionLabel = if (isColdBtOn) {
            getString(R.string.dialog_bt_already_on_action)
        } else {
            getString(R.string.dialog_bt_conflict_action)
        }
        btConflictDialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(actionLabel) { _, _ ->
                if (isColdBtOn) {
                    if (hidService?.tryAutoCycleBluetooth() == true) {
                        Toast.makeText(this, "Restarting Bluetooth OFF → ON…", Toast.LENGTH_SHORT).show()
                    } else {
                        openBluetoothSettings()
                        Toast.makeText(
                            this,
                            "Turn Bluetooth OFF → ON, then reopen DroidPad cleanly.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } else {
                    triggerCycleBluetooth(showManualHint = false)
                }
            }
            .setNegativeButton(getString(R.string.dialog_bt_already_on_continue), null)
            .setOnDismissListener { btConflictDialog = null }
            .show()
    }

    private fun onBtGuidePrimaryClicked() {
        val snap = lastSnapshot ?: hidService?.getSnapshot() ?: return
        when (effectiveGuideHealth(snap)) {
            BtIdentityHealth.BT_OFF,
            BtIdentityHealth.AWAITING_BT_ON -> triggerEnableBluetooth()
            BtIdentityHealth.NEEDS_BT_CYCLE -> triggerCycleBluetooth()
            BtIdentityHealth.OEM_RENAME_BLOCKED -> selectTransportMode(TransportMode.WIFI_XINPUT)
            else -> Unit
        }
    }

    private fun requestEnableBluetooth() {
        val missingBt = missingBluetoothPermissions()
        if (missingBt.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missingBt, REQ_PERMISSIONS)
            return
        }
        isLaunchingSystemBtFlow = true
        try {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (_: SecurityException) {
            isLaunchingSystemBtFlow = false
            requestMissingPermissions()
        } catch (_: ActivityNotFoundException) {
            isLaunchingSystemBtFlow = false
            openBluetoothSettings()
        }
    }

    private fun openBluetoothSettings() {
        isLaunchingSystemBtFlow = true
        try {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            isLaunchingSystemBtFlow = false
            Toast.makeText(this, "Bluetooth settings unavailable on this device", Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderWifiHosts(snap: HidServiceSnapshot) {
        val wifiColor = when (snap.wifiState) {
            WifiConnectionState.CONNECTED -> R.color.accent_emerald
            WifiConnectionState.CONNECTING, WifiConnectionState.DISCOVERING -> R.color.status_amber
            WifiConnectionState.ERROR -> R.color.status_red
            WifiConnectionState.IDLE -> R.color.text_secondary
        }
        tvMainWifiStatus.setTextColor(ContextCompat.getColor(this, wifiColor))
        val rateText = if (snap.reportHz > 0) "${snap.reportHz} Hz" else "Standby"
        tvMainWifiStatus.text = when (snap.wifiState) {
            WifiConnectionState.CONNECTED ->
                "Connected to ${snap.connectedWifiHost?.pcName} (${snap.connectedWifiHost?.hostIp}) • $rateText"
            WifiConnectionState.ERROR ->
                snap.errorMessage ?: snap.wifiState.label
            else -> snap.wifiState.label
        }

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

        mainWifiHostsContainer.removeAllViews()
        val dp = resources.displayMetrics.density
        if (snap.discoveredWifiHosts.isEmpty()) {
            mainWifiHostsContainer.addView(TextView(this).apply {
                text = "No PC bridge found yet. Run Run-DroidPad-XInput-Bridge.bat on Windows and tap Scan LAN."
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
                setPadding(0, (5 * dp).toInt(), 0, (5 * dp).toInt())
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = host.pcName
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
            })
            info.addView(TextView(this).apply {
                text = "${host.hostIp}:${host.udpPort}"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 11f
                typeface = Typeface.MONOSPACE
            })
            val btn = Button(this).apply {
                text = if (isConnected) "Disconnect" else "Connect"
                isAllCaps = false
                textSize = 12f
                stateListAnimator = null
                minimumHeight = (48 * dp).toInt()
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isConnected) R.color.status_red else R.color.accent_cyan
                    )
                )
                setBackgroundResource(
                    if (isConnected) R.drawable.bg_danger_button else R.drawable.bg_secondary_button
                )
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                setOnClickListener {
                    if (isConnected) {
                        pendingLaunchOnConnect = false
                        hidService?.disconnectWifiHost()
                    } else {
                        pendingLaunchOnConnect = true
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
        val signature = if (snap.pairedDevices.isEmpty()) {
            "EMPTY"
        } else {
            snap.pairedDevices.joinToString(";") { "${it.name}|${it.address}|${it.isConnected}" }
        }
        if (signature == lastRenderedBtSignature) return
        lastRenderedBtSignature = signature

        pairedDevicesContainer.removeAllViews()
        val dp = resources.displayMetrics.density
        if (snap.pairedDevices.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No paired hosts yet. Tap Discoverable and pair from your PC Bluetooth settings."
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
                setPadding(0, (5 * dp).toInt(), 0, (5 * dp).toInt())
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = device.name
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
            })
            info.addView(TextView(this).apply {
                text = device.address
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 11f
                typeface = Typeface.MONOSPACE
            })
            val btn = Button(this).apply {
                text = if (device.isConnected) "Disconnect" else "Connect"
                isAllCaps = false
                textSize = 12f
                stateListAnimator = null
                minimumHeight = (48 * dp).toInt()
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (device.isConnected) R.color.status_red else R.color.accent_cyan
                    )
                )
                setBackgroundResource(
                    if (device.isConnected) R.drawable.bg_danger_button else R.drawable.bg_secondary_button
                )
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                setOnClickListener {
                    if (device.isConnected) {
                        pendingLaunchOnConnect = false
                        autoDiscoverableArmed = false
                        hidService?.disconnectCurrentDevice()
                    } else {
                        intent.removeExtra(EXTRA_OPEN_SETTINGS)
                        pendingLaunchOnConnect = true
                        autoDiscoverableArmed = false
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

    private fun startAndBindHidService() {
        val intent = Intent(this, HidGamepadService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        startHidForegroundServiceIfPermitted()
    }

    private fun startHidForegroundServiceIfPermitted() {
        if (!canStartActiveTransport()) return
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

    private fun requiredBluetoothPermissions(): Array<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list += Manifest.permission.BLUETOOTH_CONNECT
            list += Manifest.permission.BLUETOOTH_ADVERTISE
            list += Manifest.permission.BLUETOOTH_SCAN
        }
        return list.toTypedArray()
    }

    private fun missingBluetoothPermissions(): Array<String> =
        requiredBluetoothPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()

    private fun isMissingNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED

    private fun updatePermissionCardVisibility() {
        val missingBt = missingBluetoothPermissions()
        val needsBt = prefs.transportMode == TransportMode.BLUETOOTH_HID
        val missingNotif = isMissingNotificationPermission()

        when {
            needsBt && missingBt.isNotEmpty() -> {
                cardPermissions.visibility = View.VISIBLE
                tvPermissionTitle.setTextColor(ContextCompat.getColor(this, R.color.status_amber))
                tvPermissionTitle.text = "Bluetooth Permissions Required"
                tvPermissionDesc.text =
                    "Grant Bluetooth Connect, Advertise, and Scan permissions to act as a Bluetooth HID gamepad — or switch to Same-Wi-Fi Xbox above."
                btnGrantPermissions.text = "Grant Permissions"
                btnDismissPermissions.visibility = View.GONE
            }
            missingNotif && !notificationPromptDismissed -> {
                cardPermissions.visibility = View.VISIBLE
                tvPermissionTitle.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
                tvPermissionTitle.text = "Background Controller Notification"
                tvPermissionDesc.text =
                    "Allow notifications so you can see live connection status and disconnect directly from the shade."
                btnGrantPermissions.text = "Allow Notifications"
                btnDismissPermissions.visibility = View.VISIBLE
            }
            else -> {
                cardPermissions.visibility = View.GONE
            }
        }
    }

    private fun requestMissingPermissions() {
        val list = mutableListOf<String>()
        if (prefs.transportMode == TransportMode.BLUETOOTH_HID) {
            list += missingBluetoothPermissions()
        }
        if (isMissingNotificationPermission()) {
            list += Manifest.permission.POST_NOTIFICATIONS
        }
        if (list.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, list.distinct().toTypedArray(), REQ_PERMISSIONS)
        }
    }
}
