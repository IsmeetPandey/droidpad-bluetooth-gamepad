package com.ismeetpandey.droidpad.bluetooth

import com.ismeetpandey.droidpad.hid.TransportMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionTraceLogTest {

    @Test
    fun ringBufferRetainsNewestEntriesAndFormatsCopyableReport() {
        val log = ConnectionTraceLog(maxEntries = 3)
        log.record("BT", "state=ON", elapsedMs = 100L)
        log.record("PROXY", "acquired=true", elapsedMs = 220L)
        log.record("HID", "registerApp(nullQos=true)", elapsedMs = 310L)
        log.record("CONN", "connect=true", elapsedMs = 540L)

        val entries = log.snapshot()
        assertTrue(entries.size == 3)
        assertFalse(entries.any { it.contains("state=ON") })
        assertTrue(entries.last().contains("[+540ms] CONN: connect=true"))

        val report = log.formatReport(
            versionName = "2.8.2",
            sdkInt = 34,
            transportMode = TransportMode.BLUETOOTH_HID,
            hidState = HidConnectionState.READY,
            identityHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
            adapterName = "Xbox Wireless Controller",
            bondedCount = 1,
            nullQos = true,
            lastError = null
        )
        assertTrue(report.contains("DroidPad Diagnostics v2.8.2 (SDK 34)"))
        assertTrue(report.contains("HID=READY"))
        assertTrue(report.contains("Identity=VERIFIED_CONTROLLER"))
        assertTrue(report.contains("CONN: connect=true"))
    }
}
