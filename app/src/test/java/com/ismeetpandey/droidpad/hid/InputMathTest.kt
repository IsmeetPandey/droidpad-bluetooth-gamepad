package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class InputMathTest {

    @Test
    fun radialDeadzone_zeroesInputInsideThreshold() {
        val (x, y) = InputMath.applyRadialDeadzone(0.08f, -0.05f, 0.15f)
        assertEquals(0f, x, 1e-5f)
        assertEquals(0f, y, 1e-5f)
    }

    @Test
    fun radialDeadzone_scalesSmoothlyFromEdgeToFullThrow() {
        val (midX, midY) = InputMath.applyRadialDeadzone(0.6f, 0f, 0.2f)
        assertEquals(0.5f, midX, 1e-4f)
        assertEquals(0f, midY, 1e-4f)

        val (maxX, maxY) = InputMath.applyRadialDeadzone(1.0f, 0f, 0.2f)
        assertEquals(1.0f, maxX, 1e-4f)
        assertEquals(0f, maxY, 1e-4f)
    }

    @Test
    fun radialDeadzone_clampsDiagonalOverflowToUnitCircle() {
        val (x, y) = InputMath.applyRadialDeadzone(1.0f, 1.0f, 0.15f)
        assertTrue(hypot(x.toDouble(), y.toDouble()) <= 1.0001)
    }

    @Test
    fun radialDeadzone_zeroDeadzonePreservesNormalizedInput() {
        val (x, y) = InputMath.applyRadialDeadzone(0.5f, -0.25f, 0f)
        assertEquals(0.5f, x, 1e-5f)
        assertEquals(-0.25f, y, 1e-5f)

        val (zx, zy) = InputMath.applyRadialDeadzone(0f, 0f, 0f)
        assertEquals(0f, zx, 1e-5f)
        assertEquals(0f, zy, 1e-5f)
    }

    @Test
    fun radialDeadzone_preservesNegativeSymmetry() {
        val (posX, posY) = InputMath.applyRadialDeadzone(0.6f, 0.3f, 0.2f)
        val (negX, negY) = InputMath.applyRadialDeadzone(-0.6f, -0.3f, 0.2f)
        assertEquals(-posX, negX, 1e-5f)
        assertEquals(-posY, negY, 1e-5f)

        val (maxNegX, maxNegY) = InputMath.applyRadialDeadzone(-1.0f, 0f, 0.2f)
        assertEquals(-1.0f, maxNegX, 1e-4f)
        assertEquals(0f, maxNegY, 1e-4f)
    }

    @Test
    fun nanInputs_defaultSafelyToZeroAndNeutral() {
        val (rx, ry) = InputMath.applyRadialDeadzone(Float.NaN, 0.5f, 0.15f)
        assertEquals(0f, rx, 1e-5f)
        assertEquals(0f, ry, 1e-5f)

        val (rx2, ry2) = InputMath.applyRadialDeadzone(0.5f, Float.NaN, 0.15f)
        assertEquals(0f, rx2, 1e-5f)
        assertEquals(0f, ry2, 1e-5f)

        val (rx3, ry3) = InputMath.applyRadialDeadzone(0.5f, 0f, Float.NaN)
        assertEquals(0.5f, rx3, 1e-5f)
        assertEquals(0f, ry3, 1e-5f)

        assertEquals(0.toByte(), InputMath.floatAxisToSignedByte(Float.NaN))
        assertEquals(0.toByte(), InputMath.floatAxisToSignedByte(Float.POSITIVE_INFINITY))
        assertEquals(0.toByte(), InputMath.floatTriggerToUnsignedByte(Float.NaN))
        assertEquals(0.toByte(), InputMath.floatTriggerToUnsignedByte(Float.NEGATIVE_INFINITY))
        assertEquals(HidDescriptors.HAT_NEUTRAL, InputMath.vectorToHatSwitch(Float.NaN, 0f))
        assertEquals(HidDescriptors.HAT_NEUTRAL, InputMath.vectorToHatSwitch(0f, Float.NaN))
    }

    @Test
    fun axisConversion_mapsRangeToSigned127WithNegativeSymmetry() {
        assertEquals((-127).toByte(), InputMath.floatAxisToSignedByte(-1.0f))
        assertEquals((-64).toByte(), InputMath.floatAxisToSignedByte(-0.5f))
        assertEquals(64.toByte(), InputMath.floatAxisToSignedByte(0.5f))
        assertEquals(0.toByte(), InputMath.floatAxisToSignedByte(0.0f))
        assertEquals(127.toByte(), InputMath.floatAxisToSignedByte(1.0f))
        assertEquals(127.toByte(), InputMath.floatAxisToSignedByte(2.0f))
        assertEquals((-127).toByte(), InputMath.floatAxisToSignedByte(-2.0f))
    }

    @Test
    fun triggerConversion_mapsRangeToUnsigned255() {
        assertEquals(0, InputMath.floatTriggerToUnsignedByte(0f).toInt() and 0xFF)
        assertEquals(128, InputMath.floatTriggerToUnsignedByte(0.5f).toInt() and 0xFF)
        assertEquals(255, InputMath.floatTriggerToUnsignedByte(1.0f).toInt() and 0xFF)
        assertEquals(255, InputMath.floatTriggerToUnsignedByte(1.5f).toInt() and 0xFF)
    }

    @Test
    fun vectorToHatSwitch_mapsEightCompassDirectionsAndNeutral() {
        assertEquals(8, InputMath.vectorToHatSwitch(0f, 0f))
        assertEquals(0, InputMath.vectorToHatSwitch(0f, -1f))   // N
        assertEquals(1, InputMath.vectorToHatSwitch(0.8f, -0.8f)) // NE
        assertEquals(2, InputMath.vectorToHatSwitch(1f, 0f))    // E
        assertEquals(3, InputMath.vectorToHatSwitch(0.8f, 0.8f))  // SE
        assertEquals(4, InputMath.vectorToHatSwitch(0f, 1f))    // S
        assertEquals(5, InputMath.vectorToHatSwitch(-0.8f, 0.8f)) // SW
        assertEquals(6, InputMath.vectorToHatSwitch(-1f, 0f))   // W
        assertEquals(7, InputMath.vectorToHatSwitch(-0.8f, -0.8f)) // NW
    }
}
