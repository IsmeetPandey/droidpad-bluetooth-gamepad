package com.ismeetpandey.droidpad.hid

/**
 * Selects which composite Bluetooth HID interface reports DroidPad drives while connected,
 * enabling zero-software operation across Gamepads, Keyboard+Mouse PC games, and Desktop/TV apps.
 */
enum class HidInputMode(
    val id: String,
    val shortLabel: String,
    val displayLabel: String
) {
    GAMEPAD(
        id = "GAMEPAD",
        shortLabel = "Pad",
        displayLabel = "Controller (Gamepad HID)"
    ),
    WEB_HYBRID(
        id = "WEB_HYBRID",
        shortLabel = "Pad+",
        displayLabel = "Pad+ (GTA 3 & Web Hybrid)"
    ),
    PC_KEYBOARD_MOUSE(
        id = "PC_KM",
        shortLabel = "K+M",
        displayLabel = "PC Key + Mouse (WASD + Aim)"
    ),
    DESKTOP_MEDIA(
        id = "DESKTOP",
        shortLabel = "Desk",
        displayLabel = "Desktop + YouTube + TV Remote"
    );

    companion object {
        fun fromId(id: String?): HidInputMode =
            values().firstOrNull { it.id == id } ?: GAMEPAD

        fun next(current: HidInputMode): HidInputMode = when (current) {
            GAMEPAD -> WEB_HYBRID
            WEB_HYBRID -> PC_KEYBOARD_MOUSE
            PC_KEYBOARD_MOUSE -> DESKTOP_MEDIA
            DESKTOP_MEDIA -> GAMEPAD
        }
    }
}
