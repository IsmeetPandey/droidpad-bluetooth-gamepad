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
}
