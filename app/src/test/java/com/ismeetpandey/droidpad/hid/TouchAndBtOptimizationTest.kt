package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchAndBtOptimizationTest {

    @Test
    fun btReportPacerDropsDuplicateQuantizedFramesAndFastPathsButtonsAndNeutralRelease() {
        val neutral = HidReportEncoder.emptyReport()
        val prev = neutral.copyOf()
        prev[3] = 175.toByte() // Left stick X deflected right from 127 center

        // Exact duplicate 9-byte quantized frame -> skip to prevent BT ACL queue bloat
        assertFalse(
            BtReportPacer.shouldDispatch(
                prevBytes = prev,
                nextBytes = prev.copyOf(),
                elapsedNanos = 20_000_000L
            )
        )

        // Analog-only change under 8ms -> throttle to keep BT radio queue unblocked
        val analogTick = prev.copyOf().apply { this[3] = 180.toByte() }
        assertFalse(
            BtReportPacer.shouldDispatch(
                prevBytes = prev,
                nextBytes = analogTick,
                elapsedNanos = 3_000_000L
            )
        )

        // Analog-only change >= 8ms -> dispatch at up to 125 Hz
        assertTrue(
            BtReportPacer.shouldDispatch(
                prevBytes = prev,
                nextBytes = analogTick,
                elapsedNanos = 8_500_000L
            )
        )

        // Button press / D-Pad change -> 0ms fast path regardless of elapsed time
        val buttonPress = prev.copyOf().apply { this[0] = 0x01 }
        assertTrue(
            BtReportPacer.shouldDispatch(
                prevBytes = prev,
                nextBytes = buttonPress,
                elapsedNanos = 500_000L
            )
        )

        // Full neutral release (all fingers off) -> 0ms fast path so sticks never stay drifted
        assertTrue(
            BtReportPacer.shouldDispatch(
                prevBytes = prev,
                nextBytes = neutral,
                elapsedNanos = 500_000L
            )
        )

        // Analog trigger engage/release (0 <-> non-zero) -> 0ms fast path for instant Sprint/Match-Up
        val r2Pressed = neutral.copyOf().apply { this[9] = 255.toByte() }
        assertTrue(
            BtReportPacer.shouldDispatch(
                prevBytes = neutral,
                nextBytes = r2Pressed,
                elapsedNanos = 500_000L
            )
        )
        assertTrue(
            BtReportPacer.shouldDispatch(
                prevBytes = r2Pressed,
                nextBytes = neutral,
                elapsedNanos = 500_000L
            )
        )
        val l2Pressed = neutral.copyOf().apply { this[8] = 200.toByte() }
        assertTrue(
            BtReportPacer.shouldDispatch(
                prevBytes = neutral,
                nextBytes = l2Pressed,
                elapsedNanos = 500_000L
            )
        )
        assertFalse(
            BtReportPacer.shouldDispatch(
                prevBytes = l2Pressed,
                nextBytes = l2Pressed.copyOf(),
                elapsedNanos = 20_000_000L
            )
        )
    }

    @Test
    fun pointerSlotSanitizerDetectsAndClearsOrphanedPointers() {
        val slots = intArrayOf(10, 14, -1, -1)
        val liveIds = intArrayOf(10) // pointer 14 disappeared without ACTION_POINTER_UP

        val prunedCount = PointerSlotSanitizer.pruneMissing(slots, liveIds)
        assertTrue(prunedCount == 1)
        assertTrue(slots[0] == 10)
        assertTrue(slots[1] == -1)
    }

    @Test
    fun pointerSlotSanitizerInvokesSlotResetCallbackForEachPrunedSlot() {
        val slots = intArrayOf(4, 9, -1, 12)
        val liveIds = intArrayOf(9)
        val cleared = mutableListOf<Int>()

        val prunedCount = PointerSlotSanitizer.pruneMissing(slots, liveIds) { slot ->
            cleared.add(slot)
        }
        assertTrue(prunedCount == 2)
        assertTrue(cleared == listOf(0, 3))
    }

    @Test
    fun proStandardLayoutHasZeroOverlapBetweenRightCursorAndFaceButtonsAcrossScreens() {
        val configs = listOf(
            Triple(1920f, 1080f, 2.75f),
            Triple(2160f, 1080f, 2.75f),
            Triple(2400f, 1080f, 2.75f),
            Triple(1280f, 720f, 2.0f),
            Triple(2560f, 1600f, 2.0f)
        )
        for ((w, h, density) in configs) {
            val metrics = ControllerLayoutScale.compute(w, h, density)
            val pro = ControllerLayoutScale.solveProLayout(w, h, metrics)
            val westX = pro.faceCenterX - pro.faceOffset
            val westY = pro.faceCenterY
            val distRtoWest = kotlin.math.hypot(
                (pro.rightStickX - westX).toDouble(),
                (pro.rightStickY - westY).toDouble()
            ).toFloat()
            val minRtoWest = pro.stickOuterRadius + pro.faceBtnRadius + 6f
            assertTrue(
                "Right stick overlapped West face button on ${w}x$h: dist=$distRtoWest < min=$minRtoWest",
                distRtoWest >= minRtoWest
            )

            val distRtoDpad = kotlin.math.hypot(
                (pro.rightStickX - pro.dpadCenterX).toDouble(),
                (pro.rightStickY - pro.dpadCenterY).toDouble()
            ).toFloat()
            assertTrue(
                "Right stick overlapped D-pad on ${w}x$h: dist=$distRtoDpad",
                distRtoDpad >= pro.stickOuterRadius + pro.dpadRadius + 6f
            )

            val distLtoDpad = kotlin.math.hypot(
                (pro.leftStickX - pro.dpadCenterX).toDouble(),
                (pro.leftStickY - pro.dpadCenterY).toDouble()
            ).toFloat()
            assertTrue(
                "Left stick overlapped D-pad on ${w}x$h: dist=$distLtoDpad",
                distLtoDpad >= pro.stickOuterRadius + pro.dpadRadius + 6f
            )

            assertTrue(
                "Right stick center should sit left (<0.60w) on ${w}x$h: rx=${pro.rightStickX}",
                pro.rightStickX < w * 0.60f
            )
            assertTrue(
                "Right floating zone touched West button on ${w}x$h",
                pro.rightZoneRight <= westX - pro.faceBtnRadius
            )
        }
    }
}
