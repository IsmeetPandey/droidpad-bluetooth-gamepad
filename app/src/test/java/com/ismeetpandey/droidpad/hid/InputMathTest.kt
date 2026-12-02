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
    fun axisConversion_mapsRangeToSigned127() {
        assertEquals((-127).toByte(), InputMath.floatAxisToSignedByte(-1.0f))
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
