package com.ismeetpandey.droidpad.hid

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure math helpers for normalizing analog sticks, triggers, and 8-way D-pad vectors
 * into USB/Bluetooth HID report values.
 */
object InputMath {

    /**
     * Applies a radial deadzone to a 2D stick vector, rescaling values outside [deadzone]
     * smoothly across `0..1` and clamping diagonal magnitudes to the unit circle.
     */
    fun applyRadialDeadzone(dx: Float, dy: Float, deadzone: Float): Pair<Float, Float> {
        if (!dx.isFinite() || !dy.isFinite()) return 0f to 0f
        val dz = if (deadzone.isFinite()) deadzone.coerceIn(0f, 0.9f) else 0f
        val mag = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= dz || mag <= 1e-6f) {
            return 0f to 0f
        }
        val clampedMag = mag.coerceAtMost(1f)
        val scaledMag = ((clampedMag - dz) / (1f - dz)).coerceIn(0f, 1f)
        val scale = scaledMag / mag
        val nx = (dx * scale).coerceIn(-1f, 1f)
        val ny = (dy * scale).coerceIn(-1f, 1f)
        return (if (nx.isFinite()) nx else 0f) to (if (ny.isFinite()) ny else 0f)
    }

    /** Maps a normalized axis value in `-1f..1f` symmetrically to a signed HID byte in `-127..127`. */
    fun floatAxisToSignedByte(value: Float): Byte {
        if (!value.isFinite()) return 0
        val clamped = value.coerceIn(-1f, 1f)
        val magnitude = (abs(clamped) * 127f).roundToInt().coerceIn(0, 127)
        val signed = if (clamped < 0f) -magnitude else magnitude
        return signed.toByte()
    }

    /**
     * Maps a normalized axis value in `-1f..1f` to an unsigned centered HID byte (`0..254`, rest = `127`)
     * so Windows `HidP_GetUsageValue` / `HidP_GetScaledUsageValue` and Chromium never hit signed wraparound.
     */
    fun floatAxisToCenteredByte(value: Float): Byte {
        if (!value.isFinite()) return HidDescriptors.AXIS_NEUTRAL_BYTE
        val clamped = value.coerceIn(-1f, 1f)
        val raw = 127 + (clamped * 127f).roundToInt()
        return raw.coerceIn(0, 254).toByte()
    }

    /** Maps a normalized trigger value in `0f..1f` to an unsigned HID byte (`0..255`). */
    fun floatTriggerToUnsignedByte(value: Float): Byte {
        if (!value.isFinite()) return 0
        val clamped = value.coerceIn(0f, 1f)
        return (clamped * 255f).roundToInt().coerceIn(0, 255).toByte()
    }

    /**
     * Converts a 2D screen-space vector (`+Y` down, `-Y` up) into a HID Hat Switch value
     * (`0` = N, `1` = NE, ..., `7` = NW, or [HidDescriptors.HAT_NEUTRAL] = `8` when below [threshold]).
     */
    fun vectorToHatSwitch(dx: Float, dy: Float, threshold: Float = 0.35f): Int {
        if (!dx.isFinite() || !dy.isFinite() || !threshold.isFinite()) {
            return HidDescriptors.HAT_NEUTRAL
        }
        val mag = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (!mag.isFinite() || mag < threshold) return HidDescriptors.HAT_NEUTRAL

        // Screen coordinates: +Y is down, -Y is up (North = 0 deg).
        val angleRad = atan2(dx.toDouble(), -dy.toDouble())
        var deg = Math.toDegrees(angleRad)
        if (deg < 0.0) deg += 360.0
        val sector = ((deg + 22.5) / 45.0).toInt() % 8
        return sector.coerceIn(0, 7)
    }
}
