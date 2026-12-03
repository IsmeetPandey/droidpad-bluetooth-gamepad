package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI

class GyroMathTest {

    @Test
    fun computeTiltSteer_appliesDeadzoneAndClampsFullThrow() {
        // Inside 3 deg deadzone -> 0
        assertEquals(0f, GyroMath.computeTiltSteer(Math.toRadians(2.0).toFloat()), 1e-4f)
        assertEquals(0f, GyroMath.computeTiltSteer(Math.toRadians(-2.5).toFloat()), 1e-4f)

        // Halfway between 3 deg and 38 deg -> ~0.5
        val midRad = Math.toRadians(20.5).toFloat()
        assertEquals(0.5f, GyroMath.computeTiltSteer(midRad), 1e-3f)
        assertEquals(-0.5f, GyroMath.computeTiltSteer(-midRad), 1e-3f)

        // Saturated past 38 deg -> +/-1.0
        assertEquals(1.0f, GyroMath.computeTiltSteer((PI / 2).toFloat()), 1e-4f)
        assertEquals(-1.0f, GyroMath.computeTiltSteer((-PI / 2).toFloat()), 1e-4f)

        // Non-finite safe
        assertEquals(0f, GyroMath.computeTiltSteer(Float.NaN), 1e-4f)
        assertEquals(0f, GyroMath.computeTiltSteer(Float.POSITIVE_INFINITY), 1e-4f)
    }

    @Test
    fun remapSensorToDisplay_rotatesAxesAcrossAllFourOrientations() {
        val (x0, y0) = GyroMath.remapSensorToDisplay(1.0f, 0.5f, 0)
        assertEquals(1.0f, x0, 1e-5f)
        assertEquals(0.5f, y0, 1e-5f)

        val (x90, y90) = GyroMath.remapSensorToDisplay(1.0f, 0.5f, 1)
        assertEquals(-0.5f, x90, 1e-5f)
        assertEquals(1.0f, y90, 1e-5f)

        val (x180, y180) = GyroMath.remapSensorToDisplay(1.0f, 0.5f, 2)
        assertEquals(-1.0f, x180, 1e-5f)
        assertEquals(-0.5f, y180, 1e-5f)

        val (x270, y270) = GyroMath.remapSensorToDisplay(1.0f, 0.5f, 3)
        assertEquals(0.5f, x270, 1e-5f)
        assertEquals(-1.0f, y270, 1e-5f)

        val (xn, yn) = GyroMath.remapSensorToDisplay(Float.NaN, 0.5f, 0)
        assertEquals(0f, xn, 1e-5f)
        assertEquals(0f, yn, 1e-5f)
    }

    @Test
    fun computeGyroAim_scalesClampsAndGuardsNan() {
        val (ax, ay) = GyroMath.computeGyroAim(1.75f, -3.5f, displayRotation = 0, sensitivity = 1.0f)
        assertEquals(0.5f, ax, 1e-4f)
        assertEquals(-1.0f, ay, 1e-4f)

        val (cx, cy) = GyroMath.computeGyroAim(10f, -10f, displayRotation = 0, sensitivity = 2.0f)
        assertEquals(1.0f, cx, 1e-4f)
        assertEquals(-1.0f, cy, 1e-4f)

        val (nx, ny) = GyroMath.computeGyroAim(Float.NaN, Float.POSITIVE_INFINITY, displayRotation = 1)
        assertEquals(0f, nx, 1e-4f)
        assertEquals(0f, ny, 1e-4f)
    }

    @Test
    fun computeGyroAim_invertY_negatesVerticalAxisOnly() {
        val (nx, ny) = GyroMath.computeGyroAim(
            gyroXRadPerSec = 1.75f,
            gyroYRadPerSec = -1.75f,
            displayRotation = 0,
            sensitivity = 1.0f,
            invertY = false
        )
        val (ix, iy) = GyroMath.computeGyroAim(
            gyroXRadPerSec = 1.75f,
            gyroYRadPerSec = -1.75f,
            displayRotation = 0,
            sensitivity = 1.0f,
            invertY = true
        )
        assertEquals(0.5f, nx, 1e-4f)
        assertEquals(-0.5f, ny, 1e-4f)
        assertEquals(nx, ix, 1e-4f)
        assertEquals(-ny, iy, 1e-4f)

        // With display rotation 90 deg, Y axis still inverts cleanly
        val (rx, ry) = GyroMath.computeGyroAim(1.75f, 0.875f, displayRotation = 1, sensitivity = 1.0f, invertY = false)
        val (irx, iry) = GyroMath.computeGyroAim(1.75f, 0.875f, displayRotation = 1, sensitivity = 1.0f, invertY = true)
        assertEquals(rx, irx, 1e-4f)
        assertEquals(-ry, iry, 1e-4f)
    }

    @Test
    fun mergeStickAxis_clampsSumAndGuardsNan() {
        assertEquals(0.8f, GyroMath.mergeStickAxis(0.5f, 0.3f), 1e-5f)
        assertEquals(1.0f, GyroMath.mergeStickAxis(0.8f, 0.6f), 1e-5f)
        assertEquals(-1.0f, GyroMath.mergeStickAxis(-0.7f, -0.5f), 1e-5f)
        assertEquals(0.4f, GyroMath.mergeStickAxis(0.4f, Float.NaN), 1e-5f)
        assertEquals(0f, GyroMath.mergeStickAxis(Float.NaN, Float.NEGATIVE_INFINITY), 1e-5f)
    }

    @Test
    fun tiltRemapAxes_mapsAllFourRotationsCorrectly() {
        assertEquals(
            GyroMath.DisplayAxis.POS_X to GyroMath.DisplayAxis.POS_Y,
            GyroMath.tiltRemapAxes(0)
        )
        assertEquals(
            GyroMath.DisplayAxis.NEG_Y to GyroMath.DisplayAxis.POS_X,
            GyroMath.tiltRemapAxes(1)
        )
        assertEquals(
            GyroMath.DisplayAxis.NEG_X to GyroMath.DisplayAxis.NEG_Y,
            GyroMath.tiltRemapAxes(2)
        )
        assertEquals(
            GyroMath.DisplayAxis.POS_Y to GyroMath.DisplayAxis.NEG_X,
            GyroMath.tiltRemapAxes(3)
        )
        // Wraps cleanly via `and 3`
        assertEquals(
            GyroMath.DisplayAxis.POS_X to GyroMath.DisplayAxis.POS_Y,
            GyroMath.tiltRemapAxes(4)
        )
    }

    @Test
    fun computeGyroAim_filtersRestingMemsNoiseWhilePreservingSlowAim() {
        val (noiseX, noiseY) = GyroMath.computeGyroAim(
            gyroXRadPerSec = 0.02f,
            gyroYRadPerSec = -0.03f,
            displayRotation = 0,
            sensitivity = 1.0f
        )
        assertEquals(0f, noiseX, 1e-5f)
        assertEquals(0f, noiseY, 1e-5f)

        val (slowX, slowY) = GyroMath.computeGyroAim(
            gyroXRadPerSec = 0.25f,
            gyroYRadPerSec = 0f,
            displayRotation = 0,
            sensitivity = 1.0f
        )
        assertEquals(0.25f / 3.5f, slowX, 1e-4f)
        assertEquals(0f, slowY, 1e-5f)
    }
}
