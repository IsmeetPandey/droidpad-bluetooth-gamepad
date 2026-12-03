package com.ismeetpandey.droidpad.hid

/**
 * Supported virtual controller profiles defining Bluetooth SDP identity,
 * UI accent palette, and face/shoulder button labels.
 */
enum class ControllerProfile(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val btDeviceName: String,
    val sdpName: String,
    val sdpDescription: String,
    val sdpProvider: String,
    val accentColorHex: Int,
    val secondaryColorHex: Int,
    val southLabel: String,
    val eastLabel: String,
    val westLabel: String,
    val northLabel: String,
    val l1Label: String,
    val r1Label: String,
    val l2Label: String,
    val r2Label: String,
    val selectLabel: String,
    val startLabel: String,
    val homeLabel: String
) {
    UNIVERSAL_XBOX(
        id = "UNIVERSAL_XBOX",
        displayName = "Universal Xbox",
        subtitle = "PC, Steam & Cloud Gaming (A/B/X/Y)",
        btDeviceName = "Xbox Wireless Controller",
        sdpName = "Xbox Wireless Controller",
        sdpDescription = "Bluetooth Wireless Gamepad",
        sdpProvider = "Microsoft",
        accentColorHex = 0xFF107C10.toInt(),
        secondaryColorHex = 0xFF00E5FF.toInt(),
        southLabel = "A",
        eastLabel = "B",
        westLabel = "X",
        northLabel = "Y",
        l1Label = "LB",
        r1Label = "RB",
        l2Label = "LT",
        r2Label = "RT",
        selectLabel = "View",
        startLabel = "Menu",
        homeLabel = "Guide"
    ),
    PLAYSTATION_STYLE(
        id = "PLAYSTATION_STYLE",
        displayName = "PlayStation Style",
        subtitle = "DualShock / DualSense Layout (✕ ○ □ △)",
        btDeviceName = "DualSense Wireless Controller",
        sdpName = "Wireless Controller",
        sdpDescription = "Wireless Gamepad",
        sdpProvider = "Sony Interactive",
        accentColorHex = 0xFF0070D1.toInt(),
        secondaryColorHex = 0xFF38BDF8.toInt(),
        southLabel = "✕",
        eastLabel = "○",
        westLabel = "□",
        northLabel = "△",
        l1Label = "L1",
        r1Label = "R1",
        l2Label = "L2",
        r2Label = "R2",
        selectLabel = "Share",
        startLabel = "Options",
        homeLabel = "PS"
    ),
    SWITCH_STYLE(
        id = "SWITCH_STYLE",
        displayName = "Switch Pro Style",
        subtitle = "Swapped B/A & Y/X Face Layout",
        btDeviceName = "Pro Controller",
        sdpName = "Pro Controller",
        sdpDescription = "Switch Wireless Controller",
        sdpProvider = "Nintendo",
        accentColorHex = 0xFFE60012.toInt(),
        secondaryColorHex = 0xFFFF5252.toInt(),
        southLabel = "B",
        eastLabel = "A",
        westLabel = "Y",
        northLabel = "X",
        l1Label = "L",
        r1Label = "R",
        l2Label = "ZL",
        r2Label = "ZR",
        selectLabel = "-",
        startLabel = "+",
        homeLabel = "Home"
    ),
    MOBILE_ARCADE(
        id = "MOBILE_ARCADE",
        displayName = "Mobile & Arcade",
        subtitle = "High-Contrast Emulators & Racing",
        btDeviceName = "DroidPad Controller",
        sdpName = "DroidPad Wireless Controller",
        sdpDescription = "Arcade Wireless Gamepad",
        sdpProvider = "DroidPad",
        accentColorHex = 0xFFFF9800.toInt(),
        secondaryColorHex = 0xFFFFD54F.toInt(),
        southLabel = "A",
        eastLabel = "B",
        westLabel = "X",
        northLabel = "Y",
        l1Label = "L1",
        r1Label = "R1",
        l2Label = "L2",
        r2Label = "R2",
        selectLabel = "Coin",
        startLabel = "Start",
        homeLabel = "Menu"
    );

    companion object {
        /** Optimal default profile for PC, Steam & Bluetooth HID compatibility. */
        val AUTO_BEST_PROFILE: ControllerProfile = UNIVERSAL_XBOX

        /** Resolves a [ControllerProfile] by [id], defaulting to [UNIVERSAL_XBOX]. */
        fun fromId(id: String?): ControllerProfile =
            values().firstOrNull { it.id == id } ?: UNIVERSAL_XBOX

        /** Returns true if [name] matches any spoofed controller Bluetooth adapter name. */
        fun isSpoofedBtName(name: String?): Boolean =
            !name.isNullOrBlank() && values().any { it.btDeviceName == name }

        /**
         * Returns true when changing identity profile or spoofing mode requires a clean
         * service/app restart so Bluetooth registers fresh HID SDP and adapter metadata.
         */
        fun requiresRestartForIdentityChange(
            currentEffectiveProfile: ControllerProfile,
            targetProfile: ControllerProfile,
            currentSpoofEnabled: Boolean,
            targetSpoofEnabled: Boolean
        ): Boolean =
            currentEffectiveProfile != targetProfile || currentSpoofEnabled != targetSpoofEnabled
    }
}
