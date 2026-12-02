package com.ismeetpandey.droidpad.hid

/**
 * Encodes [GamepadState] into the 9-byte binary payload matching [HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR].
 */
object HidReportEncoder {

    /** Returns a neutral 9-byte report with all buttons released, hat neutral (`8`), and axes zeroed. */
    fun emptyReport(): ByteArray = byteArrayOf(
        0,
        0,
        HidDescriptors.HAT_NEUTRAL.toByte(),
        0,
        0,
        0,
        0,
        0,
        0
    )

    /**
     * Packs [state] into 9 bytes after applying radial [deadzone] to both analog sticks when `deadzone > 0f`.
     */
    fun encode(state: GamepadState, deadzone: Float = 0f): ByteArray {
        val (lx, ly) = if (deadzone > 0f) {
            InputMath.applyRadialDeadzone(state.leftX, state.leftY, deadzone)
        } else {
            state.leftX to state.leftY
        }
        val (rx, ry) = if (deadzone > 0f) {
            InputMath.applyRadialDeadzone(state.rightX, state.rightY, deadzone)
        } else {
            state.rightX to state.rightY
        }
        val hat = if (state.hatSwitch in 0..8) state.hatSwitch else HidDescriptors.HAT_NEUTRAL

        return byteArrayOf(
            (state.buttonsMask and 0xFF).toByte(),
            ((state.buttonsMask shr 8) and 0xFF).toByte(),
            (hat and 0x0F).toByte(),
            InputMath.floatAxisToSignedByte(lx),
            InputMath.floatAxisToSignedByte(ly),
            InputMath.floatAxisToSignedByte(rx),
            InputMath.floatAxisToSignedByte(ry),
            InputMath.floatTriggerToUnsignedByte(state.leftTrigger),
            InputMath.floatTriggerToUnsignedByte(state.rightTrigger)
        )
    }
}
