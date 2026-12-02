package com.ismeetpandey.droidpad.hid

/**
 * Active wireless transport used by DroidPad to stream controller reports.
 */
enum class TransportMode(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val subtitle: String
) {
    BLUETOOTH_HID(
        id = "BLUETOOTH_HID",
        displayName = "Bluetooth Classic HID",
        shortLabel = "BT HID",
        subtitle = "Zero-PC-software Bluetooth gamepad (Windows, Linux, macOS, Android TV)"
    ),
    WIFI_XINPUT(
        id = "WIFI_XINPUT",
        displayName = "Same-Wi-Fi XInput Bridge",
        shortLabel = "Wi-Fi XInput",
        subtitle = "Ultra-low-latency UDP Xbox 360 bridge with bidirectional rumble"
    );

    companion object {
        fun fromId(id: String?): TransportMode =
            values().firstOrNull { it.id == id } ?: BLUETOOTH_HID
    }
}
