package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class LayoutInputOptimizerTest {

    @Test
    fun racingWheelSupportsTrueCircularRimRotationAroundCenter() {
        val cx = 200f
        val cy = 300f
        val radius = 140f

        // Touch top of wheel (12 o'clock: 200, 180) -> rotate clockwise toward 3 o'clock (320, 300) = +90 deg
        val anchorAngle = LayoutInputOptimizer.computeAngleRad(200f, 180f, cx, cy)
        val steerRight = LayoutInputOptimizer.computeWheelSteer(
            touchX = 320f,
            touchY = 300f,
            downX = 200f,
            downY = 180f,
            centerX = cx,
            centerY = cy,
            wheelRadius = radius,
            anchorAngleRad = anchorAngle
        )
        assertTrue("Expected strong right steer (~0.82), got $steerRight", steerRight in 0.72f..0.92f)

        // Wrap across -PI / +PI boundary (touch 8 o'clock, rotate left cleanly)
        val leftStartAngle = LayoutInputOptimizer.computeAngleRad(cx - 100f, cy + 20f, cx, cy)
        val steerCounterCw = LayoutInputOptimizer.computeWheelSteer(
            touchX = cx - 80f,
            touchY = cy - 60f,
            downX = cx - 100f,
            downY = cy + 20f,
            centerX = cx,
            centerY = cy,
            wheelRadius = radius,
            anchorAngleRad = leftStartAngle
        )
        // Moving from bottom-left up toward 10 o'clock is clockwise (positive) without sign flip
        assertTrue("Expected positive wrap-safe steer, got $steerCounterCw", steerCounterCw > 0.35f)
        assertEquals(0f, LayoutInputOptimizer.wrapAngleDelta(2f * PI.toFloat()), 0.001f)
    }

    @Test
    fun racingPedalsEngageReliablyOnTapAndModulateSmoothly() {
        val pedalTop = 100f
        val pedalBottom = 400f
        // Even touching lower/middle comfortable region triggers > 0.55 so Gas/Brake always engage
        val lowerTap = LayoutInputOptimizer.computeRacingPedal(
            y = 340f,
            top = pedalTop,
            bottom = pedalBottom
        )
        assertTrue("Expected pedal >= 0.55f, got $lowerTap", lowerTap >= 0.55f)

        val upperHold = LayoutInputOptimizer.computeRacingPedal(
            y = 140f,
            top = pedalTop,
            bottom = pedalBottom
        )
        assertEquals(1.0f, upperHold, 0.02f)
    }

    @Test
    fun arcadeStickMirrorsHatIntoAnalogLeftStickForUniversalGameCompatibility() {
        val state = LayoutInputOptimizer.buildLayoutAwareAxes(
            layout = ControlLayout.ARCADE_FIGHTER,
            rawLeftX = 0f,
            rawLeftY = 0f,
            dpadDx = 0.707f,
            dpadDy = -0.707f,
            hatSwitch = 1, // North-East
            deadzone = 0.12f
        )
        assertTrue("Arcade UP+RIGHT should mirror positive leftX", state.first > 0.7f)
        assertTrue("Arcade UP+RIGHT should mirror negative leftY", state.second < -0.7f)

        // Racing layout preserves fine micro-steering near center instead of choking at 12% deadzone
        val microSteer = LayoutInputOptimizer.buildLayoutAwareAxes(
            layout = ControlLayout.RACING_WHEEL,
            rawLeftX = 0.08f,
            rawLeftY = 0f,
            dpadDx = 0f,
            dpadDy = 0f,
            hatSwitch = HidDescriptors.HAT_NEUTRAL,
            deadzone = 0.12f
        )
        assertTrue("Racing micro-steer should pass through cleanly, got ${microSteer.first}", microSteer.first > 0.04f)
        assertEquals(6, LayoutInputOptimizer.resolveEffectiveHat(ControlLayout.RACING_WHEEL, HidDescriptors.HAT_NEUTRAL, -0.45f))
        assertEquals(2, LayoutInputOptimizer.resolveEffectiveHat(ControlLayout.RACING_WHEEL, HidDescriptors.HAT_NEUTRAL, 0.45f))
        assertEquals(HidDescriptors.HAT_NEUTRAL, LayoutInputOptimizer.resolveEffectiveHat(ControlLayout.RACING_WHEEL, HidDescriptors.HAT_NEUTRAL, 0.10f))
    }
}
