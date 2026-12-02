package com.ismeetpandey.droidpad.hid

/**
 * 6-axis motion sensor mapping modes.
 */
enum class GyroMode(
    val id: String,
    val displayName: String,
    val shortLabel: String
) {
    OFF("OFF", "Gyro Off", "Off"),
    TILT_STEER("TILT_STEER", "Tilt Steer (Left Stick X)", "Tilt"),
    GYRO_AIM("GYRO_AIM", "Gyro Aim (Right Stick)", "Aim");

    companion object {
        fun fromId(id: String?): GyroMode =
            values().firstOrNull { it.id == id } ?: OFF

        fun next(current: GyroMode): GyroMode = when (current) {
            OFF -> TILT_STEER
            TILT_STEER -> GYRO_AIM
            GYRO_AIM -> OFF
        }
    }
}
