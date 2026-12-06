package com.ismeetpandey.droidpad.hid

import kotlin.math.hypot

/**
 * Encodes [GamepadState] into the 9-byte binary payload matching [HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR].
 */
object HidReportEncoder {

    /** Returns a neutral 10-byte report with all buttons released, hat neutral (`8`), centered `127` axes, and `0` triggers. */
    fun emptyReport(): ByteArray = byteArrayOf(
        0,
        0,
        HidDescriptors.HAT_NEUTRAL.toByte(),
        HidDescriptors.AXIS_NEUTRAL_BYTE,
        HidDescriptors.AXIS_NEUTRAL_BYTE,
        HidDescriptors.AXIS_NEUTRAL_BYTE,
        HidDescriptors.AXIS_NEUTRAL_BYTE,
        HidDescriptors.AXIS_NEUTRAL_BYTE,
        0,
        0
    )

    /**
     * Packs [state] into a newly allocated 9-byte array after applying radial [deadzone]
     * to both analog sticks when `deadzone > 0f`.
     */
    fun encode(state: GamepadState, deadzone: Float = 0f): ByteArray =
        ByteArray(HidDescriptors.REPORT_BYTE_LENGTH).also { encodeInto(state, deadzone, it) }

    /**
     * Zero-allocation encoder that packs [state] into [dest] (must be at least
     * [HidDescriptors.REPORT_BYTE_LENGTH] bytes) with `NaN`/non-finite axis and trigger guards.
     */
    fun encodeInto(state: GamepadState, deadzone: Float, dest: ByteArray) {
        require(dest.size >= HidDescriptors.REPORT_BYTE_LENGTH) {
            "Destination buffer must be at least ${HidDescriptors.REPORT_BYTE_LENGTH} bytes"
        }
        val hat = if (state.hatSwitch in 0..8) state.hatSwitch else HidDescriptors.HAT_NEUTRAL
        dest[0] = (state.buttonsMask and 0xFF).toByte()
        dest[1] = ((state.buttonsMask shr 8) and 0xFF).toByte()
        dest[2] = (hat and 0x0F).toByte()
        encodeAxisPairInto(state.leftX, state.leftY, deadzone, dest, 3)
        encodeAxisPairInto(state.rightX, state.rightY, deadzone, dest, 5)
        dest[7] = dest[6] // Signed -127..127 Rx mirror of Right Stick Y for Chromium RawInput axes[3]
        dest[8] = InputMath.floatTriggerToUnsignedByte(state.leftTrigger)
        dest[9] = InputMath.floatTriggerToUnsignedByte(state.rightTrigger)
    }

    private fun encodeAxisPairInto(
        rawX: Float,
        rawY: Float,
        deadzone: Float,
        dest: ByteArray,
        offset: Int
    ) {
        if (!rawX.isFinite() || !rawY.isFinite()) {
            dest[offset] = HidDescriptors.AXIS_NEUTRAL_BYTE
            dest[offset + 1] = HidDescriptors.AXIS_NEUTRAL_BYTE
            return
        }
        val dz = if (deadzone.isFinite()) deadzone.coerceIn(0f, 0.9f) else 0f
        if (dz <= 0f) {
            dest[offset] = InputMath.floatAxisToCenteredByte(rawX)
            dest[offset + 1] = InputMath.floatAxisToCenteredByte(rawY)
            return
        }
        val mag = hypot(rawX.toDouble(), rawY.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= dz || mag <= 1e-6f) {
            dest[offset] = HidDescriptors.AXIS_NEUTRAL_BYTE
            dest[offset + 1] = HidDescriptors.AXIS_NEUTRAL_BYTE
            return
        }
        val clampedMag = mag.coerceAtMost(1f)
        val scaledMag = ((clampedMag - dz) / (1f - dz)).coerceIn(0f, 1f)
        val scale = scaledMag / mag
        val nx = (rawX * scale).coerceIn(-1f, 1f)
        val ny = (rawY * scale).coerceIn(-1f, 1f)
        dest[offset] = InputMath.floatAxisToCenteredByte(if (nx.isFinite()) nx else 0f)
        dest[offset + 1] = InputMath.floatAxisToCenteredByte(if (ny.isFinite()) ny else 0f)
    }
}
