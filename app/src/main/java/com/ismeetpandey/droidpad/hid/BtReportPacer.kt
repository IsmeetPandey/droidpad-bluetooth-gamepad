package com.ismeetpandey.droidpad.hid

/**
 * Eliminates Bluetooth ACL queue bufferbloat from high-refresh (120-240 Hz) touch digitizers
 * while guaranteeing 0 ms dispatch on digital buttons, D-pad changes, and full neutral releases.
 */
object BtReportPacer {

    const val DEFAULT_MIN_ANALOG_INTERVAL_NANOS: Long = 8_000_000L // ~125 Hz cap for analog-only motion

    fun shouldDispatch(
        prevBytes: ByteArray,
        nextBytes: ByteArray,
        elapsedNanos: Long,
        minAnalogIntervalNanos: Long = DEFAULT_MIN_ANALOG_INTERVAL_NANOS
    ): Boolean {
        if (prevBytes.size < HidDescriptors.REPORT_BYTE_LENGTH ||
            nextBytes.size < HidDescriptors.REPORT_BYTE_LENGTH
        ) {
            return true
        }
        var identical = true
        for (i in 0 until HidDescriptors.REPORT_BYTE_LENGTH) {
            if (prevBytes[i] != nextBytes[i]) {
                identical = false
                break
            }
        }
        if (identical) return false

        // Digital buttons (bytes 0..1) or Hat switch (byte 2) changed -> dispatch immediately (0 ms delay)
        if (prevBytes[0] != nextBytes[0] ||
            prevBytes[1] != nextBytes[1] ||
            prevBytes[2] != nextBytes[2]
        ) {
            return true
        }

        // Analog trigger engage/release (0 <-> non-zero) -> dispatch immediately (0 ms delay)
        val prevL2Zero = prevBytes[8].toInt() == 0
        val nextL2Zero = nextBytes[8].toInt() == 0
        val prevR2Zero = prevBytes[9].toInt() == 0
        val nextR2Zero = nextBytes[9].toInt() == 0
        if (prevL2Zero != nextL2Zero || prevR2Zero != nextR2Zero) {
            return true
        }

        // Returning to full neutral (all buttons released, hat=8, axes=127, triggers=0) -> dispatch immediately
        val isNextNeutral = (nextBytes[0].toInt() == 0 &&
            nextBytes[1].toInt() == 0 &&
            (nextBytes[2].toInt() and 0x0F) == HidDescriptors.HAT_NEUTRAL &&
            nextBytes[3] == HidDescriptors.AXIS_NEUTRAL_BYTE &&
            nextBytes[4] == HidDescriptors.AXIS_NEUTRAL_BYTE &&
            nextBytes[5] == HidDescriptors.AXIS_NEUTRAL_BYTE &&
            nextBytes[6] == HidDescriptors.AXIS_NEUTRAL_BYTE &&
            nextBytes[7] == HidDescriptors.AXIS_NEUTRAL_BYTE &&
            nextBytes[8].toInt() == 0 &&
            nextBytes[9].toInt() == 0)
        if (isNextNeutral) return true

        return elapsedNanos >= minAnalogIntervalNanos
    }
}
