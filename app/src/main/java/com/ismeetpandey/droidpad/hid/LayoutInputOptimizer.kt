package com.ismeetpandey.droidpad.hid

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign

/**
 * Functional input calibration across Pro Standard, Racing Wheel, and Arcade Fighter layouts
 * so on-screen controls behave accurately in Android, Windows, and browser games.
 */
object LayoutInputOptimizer {

    private const val FULL_LOCK_ANGLE_RAD = (110.0 * PI / 180.0).toFloat()
    private const val RACING_CENTER_DEADZONE_CAP = 0.025f

    fun computeAngleRad(x: Float, y: Float, centerX: Float, centerY: Float): Float =
        atan2((y - centerY).toDouble(), (x - centerX).toDouble()).toFloat()

    fun wrapAngleDelta(deltaRad: Float): Float {
        if (!deltaRad.isFinite()) return 0f
        var d = deltaRad
        val twoPi = (2.0 * PI).toFloat()
        while (d > PI.toFloat()) d -= twoPi
        while (d < -PI.toFloat()) d += twoPi
        return d
    }

    /**
     * Combines circular rim rotation (`atan2` around wheel center) with hub horizontal drag
     * when near the wheel hub, and applies a smooth racing response curve (`pow(1.12)`) for
     * precise center-lane control while reaching full lock cleanly at +/-110 deg.
     */
    fun computeWheelSteer(
        touchX: Float,
        touchY: Float,
        downX: Float,
        downY: Float,
        centerX: Float,
        centerY: Float,
        wheelRadius: Float,
        anchorAngleRad: Float
    ): Float {
        if (!touchX.isFinite() || !touchY.isFinite() || wheelRadius <= 1f) return 0f
        val curDist = hypot((touchX - centerX).toDouble(), (touchY - centerY).toDouble()).toFloat()
        val downDist = hypot((downX - centerX).toDouble(), (downY - centerY).toDouble()).toFloat()
        val rimBlend = (min(curDist, downDist) / (wheelRadius * 0.28f)).coerceIn(0f, 1f)

        val curAngle = computeAngleRad(touchX, touchY, centerX, centerY)
        val angularDelta = wrapAngleDelta(curAngle - anchorAngleRad)
        val angularNorm = (angularDelta / FULL_LOCK_ANGLE_RAD).coerceIn(-1f, 1f)

        val linearSpan = (wheelRadius * 0.88f).coerceAtLeast(1f)
        val linearNorm = ((touchX - downX) / linearSpan).coerceIn(-1f, 1f)

        val blended = (angularNorm * rimBlend + linearNorm * (1f - rimBlend)).coerceIn(-1f, 1f)
        val shaped = sign(blended) * abs(blended).pow(1.12f)
        return shaped.coerceIn(-1f, 1f)
    }

    /**
     * Racing Brake/Gas vertical pedal curve: pressing anywhere in the pedal comfortably engages
     * >= 55% (guaranteeing digital L2/R2 + strong acceleration even near the bottom half), while
     * sliding smoothly toward the top reaches 100%.
     */
    fun computeRacingPedal(y: Float, top: Float, bottom: Float): Float {
        val height = bottom - top
        if (!y.isFinite() || !height.isFinite() || height <= 1f) return 1.0f
        val rawFraction = ((bottom - y) / height).coerceIn(0f, 1f)
        // Map lower 0..0.75 span to 0.52..1.00 so comfortable mid/top thumb holds hit full gas
        return (0.52f + (rawFraction / 0.75f).coerceIn(0f, 1f) * 0.48f).coerceIn(0.52f, 1.0f)
    }

    /**
     * Returns layout-calibrated `(leftX, leftY)`:
     * - [ControlLayout.RACING_WHEEL]: preserves fine micro-steering near center (capped deadzone <= 2.5%).
     * - [ControlLayout.ARCADE_FIGHTER]: mirrors the 8-way fight pad (`dpadDx`, `dpadDy` / `hatSwitch`)
     *   into `leftX/leftY` so both D-Pad-only and Stick-only fighting games respond cleanly.
     * - [ControlLayout.PRO_STANDARD]: applies smooth radial deadzone consistently for visual & HID sync.
     */
    fun buildLayoutAwareAxes(
        layout: ControlLayout,
        rawLeftX: Float,
        rawLeftY: Float,
        dpadDx: Float,
        dpadDy: Float,
        hatSwitch: Int,
        deadzone: Float
    ): Pair<Float, Float> {
        val safeDz = if (deadzone.isFinite()) deadzone.coerceIn(0f, 0.9f) else 0f
        return when (layout) {
            ControlLayout.RACING_WHEEL -> {
                val wheelDz = min(safeDz, RACING_CENTER_DEADZONE_CAP)
                applyRadialDeadzone(rawLeftX, 0f, wheelDz)
            }
            ControlLayout.ARCADE_FIGHTER -> {
                if (hatSwitch in 0..7) {
                    val (hx, hy) = hatToStickVector(hatSwitch)
                    hx to hy
                } else if (abs(dpadDx) > 0.01f || abs(dpadDy) > 0.01f) {
                    dpadDx.coerceIn(-1f, 1f) to dpadDy.coerceIn(-1f, 1f)
                } else {
                    0f to 0f
                }
            }
            ControlLayout.PRO_STANDARD -> applyRadialDeadzone(rawLeftX, rawLeftY, safeDz)
        }
    }

    private fun hatToStickVector(hat: Int): Pair<Float, Float> = when (hat) {
        0 -> 0f to -1f
        1 -> 0.85f to -0.85f
        2 -> 1f to 0f
        3 -> 0.85f to 0.85f
        4 -> 0f to 1f
        5 -> -0.85f to 0.85f
        6 -> -1f to 0f
        7 -> -0.85f to -0.85f
        else -> 0f to 0f
    }

    fun applyRadialDeadzone(rawX: Float, rawY: Float, dz: Float): Pair<Float, Float> {
        if (!rawX.isFinite() || !rawY.isFinite()) return 0f to 0f
        val mag = hypot(rawX.toDouble(), rawY.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= dz || mag <= 1e-6f) return 0f to 0f
        val clamped = min(mag, 1f)
        val scaled = ((clamped - dz) / (1f - dz)).coerceIn(0f, 1f)
        return ((rawX / mag) * scaled).coerceIn(-1f, 1f) to ((rawY / mag) * scaled).coerceIn(-1f, 1f)
    }

    /**
     * In [ControlLayout.RACING_WHEEL] (which has no separate D-pad), mirrors steering deflections
     * beyond 30% onto Hat Left/Right (`6`/`2`) so D-pad-only racing games and menus steer cleanly.
     */
    fun resolveEffectiveHat(layout: ControlLayout, rawHat: Int, mergedLeftX: Float): Int {
        if (layout != ControlLayout.RACING_WHEEL) return rawHat
        return when {
            mergedLeftX <= -0.30f -> 6
            mergedLeftX >= 0.30f -> 2
            else -> HidDescriptors.HAT_NEUTRAL
        }
    }
}
