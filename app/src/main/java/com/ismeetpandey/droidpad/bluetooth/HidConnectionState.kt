package com.ismeetpandey.droidpad.bluetooth

import com.ismeetpandey.droidpad.hid.ControllerProfile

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
 * Immutable snapshot of Bluetooth HID service state published to bound UI listeners.
 */
data class HidServiceSnapshot(
    val state: HidConnectionState = HidConnectionState.REGISTERING,
    val activeProfile: ControllerProfile = ControllerProfile.UNIVERSAL_XBOX,
    val connectedDeviceName: String? = null,
    val connectedDeviceAddress: String? = null,
    val pairedDevices: List<PairedDeviceUi> = emptyList(),
    val reportHz: Int = 0,
    val errorMessage: String? = null
)
