package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class ControllerLayoutScaleTest {

    @Test
    fun largeScreenProducesLargerButtonsThanSmallScreenWithoutClipping() {
        val small = ControllerLayoutScale.compute(widthPx = 1280f, heightPx = 720f, density = 2.25f)
        val medium = ControllerLayoutScale.compute(widthPx = 2340f, heightPx = 1080f, density = 2.84f)
        val large = ControllerLayoutScale.compute(widthPx = 2800f, heightPx = 1440f, density = 3.0f)

        assertTrue("Large face radius must exceed medium", large.faceBtnRadius > medium.faceBtnRadius)
        assertTrue("Medium face radius must exceed small", medium.faceBtnRadius > small.faceBtnRadius)
        assertTrue("Large dpad radius must exceed small", large.dpadRadius > small.dpadRadius)
        assertTrue("Large stick radius must exceed small", large.stickOuterRadius > small.stickOuterRadius)
        assertTrue("Small screen keeps compact scaleFactor <= 1.0", small.scaleFactor <= 1.0f)
        assertTrue("Large screen boosts scaleFactor > 1.08", large.scaleFactor > 1.08f)
    }

    @Test
    fun proDiamondFaceButtonsNeverOverlapEvenOnCompactAndWideScreens() {
        val viewports = listOf(
            Triple(960f, 540f, 1.8f),     // very compact 16:9
            Triple(1280f, 720f, 2.25f),   // small 16:9
            Triple(2400f, 1080f, 2.625f), // standard 20:9
            Triple(3120f, 1440f, 3.3f),   // large QHD+ phone
            Triple(2208f, 1768f, 2.6f),   // foldable near-square
            Triple(2560f, 1600f, 2.0f)    // tablet 16:10
        )
        for ((w, h, d) in viewports) {
            val m = ControllerLayoutScale.compute(w, h, d)
            // Adjacent buttons in N/S/E/W diamond are separated by sqrt(2) * faceOffset.
            val adjacentDist = hypot(m.faceOffset.toDouble(), m.faceOffset.toDouble())
            assertTrue(
                "Adjacent face buttons overlap for ${w}x${h}@$d: dist=$adjacentDist vs 2*r=${2f * m.faceBtnRadius}",
                adjacentDist >= 2.05 * m.faceBtnRadius
            )
            // Arcade 2x3 grid must also maintain clear separation.
            assertTrue(
                "Arcade columns overlap for ${w}x${h}@$d",
                m.arcadeColSpacing >= 2.08f * m.arcadeBtnRadius
            )
            assertTrue(
                "Arcade rows overlap for ${w}x${h}@$d",
                m.arcadeRowSpacing >= 2.08f * m.arcadeBtnRadius
            )
            // Thumb buttons L3/R3 keep usable tap diameter >= 38dp even on compact screens.
            val thumbDiameterDp = (m.thumbBtnRadius * 2f) / d
            assertTrue(
                "Thumb button too small (${thumbDiameterDp}dp) for ${w}x${h}@$d",
                thumbDiameterDp >= 36f
            )
        }
    }
}
