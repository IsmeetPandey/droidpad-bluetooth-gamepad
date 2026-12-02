package com.ismeetpandey.droidpad.hid

/**
 * Distinct on-screen control layouts tailored to different game genres.
 */
enum class ControlLayout(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val subtitle: String
) {
    PRO_STANDARD(
        id = "PRO_STANDARD",
        displayName = "Pro Standard",
        shortLabel = "Pro",
        subtitle = "Dual floating sticks, 8-way D-pad, diamond face buttons & analog triggers"
    ),
    RACING_WHEEL(
        id = "RACING_WHEEL",
        displayName = "Racing Wheel",
        shortLabel = "Racing",
        subtitle = "Interactive steering wheel + tall analog Throttle/Brake pedals & paddles"
    ),
    ARCADE_FIGHTER(
        id = "ARCADE_FIGHTER",
        displayName = "Arcade Fighter",
        shortLabel = "Arcade",
        subtitle = "Oversized 8-way fight D-pad & 6-button arcade grid"
    );

    companion object {
        fun fromId(id: String?): ControlLayout =
            values().firstOrNull { it.id == id } ?: PRO_STANDARD
    }
}
