package com.ismeetpandey.droidpad.hid

/**
 * Removes orphaned pointer IDs dropped by system gestures or multi-touch cancellations
 * without an explicit `ACTION_POINTER_UP`, preventing stuck one-direction stick drift.
 */
object PointerSlotSanitizer {

    fun pruneMissing(
        pointerIds: IntArray,
        livePointerIds: IntArray,
        onPrunedSlot: ((Int) -> Unit)? = null
    ): Int {
        var pruned = 0
        for (slot in pointerIds.indices) {
            val id = pointerIds[slot]
            if (id == -1) continue
            var stillLive = false
            for (live in livePointerIds) {
                if (live == id) {
                    stillLive = true
                    break
                }
            }
            if (!stillLive) {
                pointerIds[slot] = -1
                onPrunedSlot?.invoke(slot)
                pruned++
            }
        }
        return pruned
    }
}
