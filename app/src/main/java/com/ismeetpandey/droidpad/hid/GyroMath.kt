package com.ismeetpandey.droidpad.hid

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Pure Kotlin sensor fusion helpers for Tilt Steering and Gyro Aiming across Android display rotations.
 */
object GyroMath {

    const val GYRO_NOISE_FLOOR_RAD_PER_SEC: Float = 0.045f

    /**
     * Display-aligned coordinate axes used to remap the rotation matrix in
     * `SensorManager.remapCoordinateSystem` across Android display rotations.
     */
    enum class DisplayAxis {
        POS_X,
        POS_Y,
        NEG_X,
        NEG_Y
    }

    /**
     * Returns the `(displayX, displayY)` sensor-axis mapping for `SensorManager.remapCoordinateSystem`
     * matching `Surface.ROTATION_0` (0), `ROTATION_90` (1), `ROTATION_180` (2), `ROTATION_270` (3).
     */
    fun tiltRemapAxes(displayRotation: Int): Pair<DisplayAxis, DisplayAxis> =
        when (displayRotation and 3) {
            1 -> DisplayAxis.NEG_Y to DisplayAxis.POS_X
            2 -> DisplayAxis.NEG_X to DisplayAxis.NEG_Y
            3 -> DisplayAxis.POS_Y to DisplayAxis.NEG_X
            else -> DisplayAxis.POS_X to DisplayAxis.POS_Y
        }

    /**
     * Remaps sensor-frame `(rawX, rawY)` into landscape/portrait display coordinates
     * matching `Surface.ROTATION_0` (0), `ROTATION_90` (1), `ROTATION_180` (2), `ROTATION_270` (3).
     */
    fun remapSensorToDisplay(rawX: Float, rawY: Float, displayRotation: Int): Pair<Float, Float> {
        if (!rawX.isFinite() || !rawY.isFinite()) return 0f to 0f
        return when (displayRotation and 3) {
            1 -> -rawY to rawX
            2 -> -rawX to -rawY
            3 -> rawY to -rawX
            else -> rawX to rawY
        }
    }

    /**
     * Maps a recentered steering roll angle in radians into `-1f..1f` Left Stick X with linear deadzone.
     */
    fun computeTiltSteer(
        rollDeltaRad: Float,
        maxTiltDeg: Float = 38f,
        deadzoneDeg: Float = 3f
    ): Float {
        if (!rollDeltaRad.isFinite() || !maxTiltDeg.isFinite() || !deadzoneDeg.isFinite()) return 0f
        val maxDeg = maxTiltDeg.coerceAtLeast(5f)
        val dzDeg = deadzoneDeg.coerceIn(0f, maxDeg - 1f)
        val deg = Math.toDegrees(rollDeltaRad.toDouble()).toFloat()
        val absDeg = abs(deg)
        if (absDeg <= dzDeg) return 0f
        val norm = ((absDeg - dzDeg) / (maxDeg - dzDeg)).coerceIn(0f, 1f)
        return if (deg < 0f) -norm else norm
    }

    /**
     * Maps angular velocity (`rad/s`) into right-stick camera aim offsets (`-1f..1f`).
     */
    fun computeGyroAim(
        gyroXRadPerSec: Float,
        gyroYRadPerSec: Float,
        displayRotation: Int,
        sensitivity: Float = 1.0f,
        invertY: Boolean = false
    ): Pair<Float, Float> {
        if (!gyroXRadPerSec.isFinite() || !gyroYRadPerSec.isFinite() || !sensitivity.isFinite()) {
            return 0f to 0f
        }
        val (rx, ry) = remapSensorToDisplay(gyroXRadPerSec, gyroYRadPerSec, displayRotation)
        if (hypot(rx.toDouble(), ry.toDouble()).toFloat() < GYRO_NOISE_FLOOR_RAD_PER_SEC) {
            return 0f to 0f
        }
        val sens = sensitivity.coerceIn(0.25f, 3.0f)
        val refRadPerSec = 3.5f
        val outX = ((rx / refRadPerSec) * sens).coerceIn(-1f, 1f)
        val sy = ((ry / refRadPerSec) * sens).coerceIn(-1f, 1f)
        val finalY = if (invertY) -sy else sy
        return (if (outX.isFinite()) outX else 0f) to (if (finalY.isFinite()) finalY else 0f)
    }

    /**
     * Combines touch stick deflection and gyro contribution cleanly within `-1f..1f`.
     */
    fun mergeStickAxis(touchAxis: Float, gyroAxis: Float): Float {
        val t = if (touchAxis.isFinite()) touchAxis else 0f
        val g = if (gyroAxis.isFinite()) gyroAxis else 0f
        return (t + g).coerceIn(-1f, 1f)
    }
}
