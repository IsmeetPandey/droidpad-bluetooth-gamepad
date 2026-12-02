package com.ismeetpandey.droidpad.hid

/**
 * Bit positions (0..15) for digital buttons packed into bytes 0..1 of the HID report.
 */
object GamepadButtons {
    const val BIT_SOUTH = 0
    const val BIT_EAST = 1
    const val BIT_WEST = 2
    const val BIT_NORTH = 3
    const val BIT_L1 = 4
    const val BIT_R1 = 5
    const val BIT_L2 = 6
    const val BIT_R2 = 7
    const val BIT_SELECT = 8
    const val BIT_START = 9
    const val BIT_L3 = 10
    const val BIT_R3 = 11
    const val BIT_HOME = 12
    const val BIT_MISC = 13
}

/**
 * Immutable snapshot of current gamepad controls prior to deadzone filtering and byte packing.
 */
data class GamepadState(
    val buttonsMask: Int = 0,
    val hatSwitch: Int = HidDescriptors.HAT_NEUTRAL,
    val leftX: Float = 0f,
    val leftY: Float = 0f,
    val rightX: Float = 0f,
    val rightY: Float = 0f,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f
)
