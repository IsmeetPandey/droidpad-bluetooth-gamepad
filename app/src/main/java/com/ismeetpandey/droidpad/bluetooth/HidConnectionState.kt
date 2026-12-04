package com.ismeetpandey.droidpad.bluetooth

import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.DiscoveredHost
import com.ismeetpandey.droidpad.hid.HidInputMode
import com.ismeetpandey.droidpad.hid.RumbleFeedback
import com.ismeetpandey.droidpad.hid.TransportMode
import com.ismeetpandey.droidpad.wifi.WifiConnectionState

/**
 * Lifecycle states for the Bluetooth Classic HID virtual gamepad service.
 */
enum class HidConnectionState(val label: String) {
    UNSUPPORTED("Bluetooth HID Unsupported"),
    BT_DISABLED("Bluetooth Off"),
    PERMISSION_REQUIRED("Permission Needed"),
    REGISTERING("Registering HID Profile"),
    READY("Ready to Pair"),
    CONNECTING("Connecting…"),
    CONNECTED("Connected"),
    ERROR("HID Error")
}

/**
 * UI representation of a bonded Bluetooth host device.
 */
data class PairedDeviceUi(
    val name: String,
    val address: String,
    val isConnected: Boolean
)

/**
 * Immutable snapshot of wireless gamepad service state published to bound UI listeners.
 */
data class HidServiceSnapshot(
    val state: HidConnectionState = HidConnectionState.REGISTERING,
    val activeProfile: ControllerProfile = ControllerProfile.UNIVERSAL_XBOX,
    val connectedDeviceName: String? = null,
    val connectedDeviceAddress: String? = null,
    val pairedDevices: List<PairedDeviceUi> = emptyList(),
    val reportHz: Int = 0,
    val errorMessage: String? = null,
    val transportMode: TransportMode = TransportMode.BLUETOOTH_HID,
    val hidInputMode: HidInputMode = HidInputMode.GAMEPAD,
    val wifiState: WifiConnectionState = WifiConnectionState.IDLE,
    val discoveredWifiHosts: List<DiscoveredHost> = emptyList(),
    val connectedWifiHost: DiscoveredHost? = null,
    val lastRumble: RumbleFeedback = RumbleFeedback(0, 0, 0),
    val activeBtAdapterName: String? = null,
    val btNameSpoofed: Boolean = false,
    val btIdentityHealth: BtIdentityHealth = BtIdentityHealth.DISABLED,
    val wasBtAlreadyOnAtLaunch: Boolean = false,
    val diagnosticsReport: String = ""
) {
    val activeWifiHost: DiscoveredHost?
        get() = connectedWifiHost
}
