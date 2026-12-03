package com.ismeetpandey.droidpad.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BtIdentityMonitorTest {

    @Test
    fun startingWithBtOff_transitionsToBtOff() {
        val monitor = BtIdentityMonitor()
        assertEquals(BtIdentityHealth.DISABLED, monitor.health)

        monitor.onEnvironmentUpdated(
            btEnabled = false,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = null,
            isAppRegistered = false
        )

        assertEquals(BtIdentityHealth.BT_OFF, monitor.health)
        assertFalse(monitor.cycleOffObserved)
        assertNull(monitor.consumePendingReconnectIfReady(true))
    }

    @Test
    fun renamingWhileBtAlreadyOn_entersNeedsBtCycleAndPreservesPendingAddress() {
        val monitor = BtIdentityMonitor()
        monitor.onEnvironmentUpdated(
            btEnabled = true,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = "My Phone",
            isAppRegistered = false
        )

        monitor.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "Xbox Wireless Controller",
            success = true,
            wasRadioAlreadyOn = true,
            activeOrLastAddress = "11:22:33:44:55:66",
            verifiedNamesMatch = false
        )

        assertEquals(BtIdentityHealth.NEEDS_BT_CYCLE, monitor.health)
        assertEquals("11:22:33:44:55:66", monitor.pendingReconnectAddress)
        assertNull(monitor.consumePendingReconnectIfReady(true))

        // Subsequent rename attempt with null address still preserves pendingReconnectAddress
        monitor.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "Xbox Wireless Controller",
            success = true,
            wasRadioAlreadyOn = true,
            activeOrLastAddress = null,
            verifiedNamesMatch = false
        )
        assertEquals(BtIdentityHealth.NEEDS_BT_CYCLE, monitor.health)
        assertEquals("11:22:33:44:55:66", monitor.pendingReconnectAddress)
    }

    @Test
    fun renamingWhileBtAlreadyOn_whenVerifiedNamesMatch_isVerifiedController() {
        val monitor = BtIdentityMonitor()
        monitor.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "Xbox Wireless Controller",
            success = true,
            wasRadioAlreadyOn = true,
            activeOrLastAddress = "AA:BB:CC:DD:EE:FF",
            verifiedNamesMatch = true
        )

        assertEquals(BtIdentityHealth.VERIFIED_CONTROLLER, monitor.health)
        assertFalse(monitor.cycleOffObserved)
    }

    @Test
    fun togglingBtOffFromNeedsCycleOrBlocked_transitionsToAwaitingBtOn() {
        val monitor = BtIdentityMonitor()
        monitor.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "Xbox Wireless Controller",
            success = true,
            wasRadioAlreadyOn = true,
            activeOrLastAddress = "11:22:33:44:55:66",
            verifiedNamesMatch = false
        )
        assertEquals(BtIdentityHealth.NEEDS_BT_CYCLE, monitor.health)

        monitor.onEnvironmentUpdated(
            btEnabled = false,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = null,
            isAppRegistered = false
        )
        assertEquals(BtIdentityHealth.AWAITING_BT_ON, monitor.health)
        assertTrue(monitor.cycleOffObserved)
        assertEquals("11:22:33:44:55:66", monitor.pendingReconnectAddress)

        // Also verify transition from OEM_RENAME_BLOCKED -> AWAITING_BT_ON
        val blockedMonitor = BtIdentityMonitor()
        blockedMonitor.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "Stock ROM Name",
            success = false,
            wasRadioAlreadyOn = true,
            activeOrLastAddress = "AA:BB:CC:00:11:22",
            verifiedNamesMatch = false
        )
        assertEquals(BtIdentityHealth.OEM_RENAME_BLOCKED, blockedMonitor.health)

        blockedMonitor.onEnvironmentUpdated(
            btEnabled = false,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = null,
            isAppRegistered = false
        )
        assertEquals(BtIdentityHealth.AWAITING_BT_ON, blockedMonitor.health)
        assertTrue(blockedMonitor.cycleOffObserved)
        assertEquals("AA:BB:CC:00:11:22", blockedMonitor.pendingReconnectAddress)
    }

    @Test
    fun fullCycleOffThenOnWithMatchingNameAndRegisteredSdp_verifiesAndConsumesReconnectOnce() {
        val monitor = BtIdentityMonitor()
        monitor.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "Xbox Wireless Controller",
            success = true,
            wasRadioAlreadyOn = true,
            activeOrLastAddress = "11:22:33:44:55:66",
            verifiedNamesMatch = false
        )
        assertEquals(BtIdentityHealth.NEEDS_BT_CYCLE, monitor.health)

        // Radio turns OFF
        monitor.onEnvironmentUpdated(
            btEnabled = false,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = null,
            isAppRegistered = false
        )
        assertEquals(BtIdentityHealth.AWAITING_BT_ON, monitor.health)
        assertTrue(monitor.cycleOffObserved)

        // Radio turns back ON, name matches, SDP not yet registered
        monitor.onEnvironmentUpdated(
            btEnabled = true,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = "Xbox Wireless Controller",
            isAppRegistered = false
        )
        assertEquals(BtIdentityHealth.APPLYING, monitor.health)
        assertNull(monitor.consumePendingReconnectIfReady(false))

        // SDP registers READY
        monitor.onEnvironmentUpdated(
            btEnabled = true,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = "Xbox Wireless Controller",
            isAppRegistered = true
        )
        assertEquals(BtIdentityHealth.VERIFIED_CONTROLLER, monitor.health)
        assertFalse(monitor.cycleOffObserved)

        // Pending reconnect address consumed once
        assertEquals("11:22:33:44:55:66", monitor.consumePendingReconnectIfReady(true))
        assertNull(monitor.consumePendingReconnectIfReady(true))
        assertNull(monitor.pendingReconnectAddress)
    }

    @Test
    fun localNameChangedDriftingToWrongNameWhileBtOn_entersNeedsBtCycleAndCapturesAddress() {
        val monitor = BtIdentityMonitor()
        monitor.onEnvironmentUpdated(
            btEnabled = true,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = "Xbox Wireless Controller",
            isAppRegistered = true
        )
        assertEquals(BtIdentityHealth.VERIFIED_CONTROLLER, monitor.health)

        monitor.onLocalNameChanged(
            newName = "Realme Phone",
            expectedName = "Xbox Wireless Controller",
            btEnabled = true,
            activeOrLastAddress = "DE:AD:BE:EF:00:01"
        )

        assertEquals(BtIdentityHealth.NEEDS_BT_CYCLE, monitor.health)
        assertEquals("DE:AD:BE:EF:00:01", monitor.pendingReconnectAddress)

        // Echoing matching name via ACTION_LOCAL_NAME_CHANGED while BT is still ON must keep NEEDS_BT_CYCLE
        monitor.onLocalNameChanged(
            newName = "Xbox Wireless Controller",
            expectedName = "Xbox Wireless Controller",
            btEnabled = true,
            activeOrLastAddress = null
        )
        assertEquals(BtIdentityHealth.NEEDS_BT_CYCLE, monitor.health)
        assertEquals("DE:AD:BE:EF:00:01", monitor.pendingReconnectAddress)
    }

    @Test
    fun failedSetNameOrReadbackMismatch_transitionsToOemRenameBlocked() {
        val monitor = BtIdentityMonitor()
        monitor.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "Xbox Wireless Controller",
            success = false,
            wasRadioAlreadyOn = true,
            activeOrLastAddress = "AA:11:22:33:44:55",
            verifiedNamesMatch = false
        )
        assertEquals(BtIdentityHealth.OEM_RENAME_BLOCKED, monitor.health)
        assertEquals("AA:11:22:33:44:55", monitor.pendingReconnectAddress)

        val monitor2 = BtIdentityMonitor()
        monitor2.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "OEM Phone",
            success = true,
            wasRadioAlreadyOn = false,
            activeOrLastAddress = "BB:11:22:33:44:55",
            verifiedNamesMatch = false
        )
        assertEquals(BtIdentityHealth.OEM_RENAME_BLOCKED, monitor2.health)
        assertEquals("BB:11:22:33:44:55", monitor2.pendingReconnectAddress)
    }

    @Test
    fun switchingToWifiOrDisablingSpoof_transitionsToDisabledAndClearsPendingReconnect() {
        val monitor = BtIdentityMonitor()
        monitor.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "Xbox Wireless Controller",
            success = true,
            wasRadioAlreadyOn = true,
            activeOrLastAddress = "11:22:33:44:55:66",
            verifiedNamesMatch = false
        )
        assertEquals(BtIdentityHealth.NEEDS_BT_CYCLE, monitor.health)

        // Switch to Wi-Fi
        monitor.onEnvironmentUpdated(
            btEnabled = true,
            hasPermission = true,
            isBluetoothMode = false,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = "Xbox Wireless Controller",
            isAppRegistered = true
        )
        assertEquals(BtIdentityHealth.DISABLED, monitor.health)
        assertNull(monitor.pendingReconnectAddress)
        assertFalse(monitor.cycleOffObserved)

        // Re-create cycle state, then disable spoofing
        monitor.onEnvironmentUpdated(
            btEnabled = true,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = true,
            expectedName = "Xbox Wireless Controller",
            observedName = "My Phone",
            isAppRegistered = false
        )
        monitor.onRenameAttempt(
            expectedName = "Xbox Wireless Controller",
            readBackName = "Xbox Wireless Controller",
            success = true,
            wasRadioAlreadyOn = true,
            activeOrLastAddress = "11:22:33:44:55:66",
            verifiedNamesMatch = false
        )
        assertEquals(BtIdentityHealth.NEEDS_BT_CYCLE, monitor.health)

        monitor.onEnvironmentUpdated(
            btEnabled = true,
            hasPermission = true,
            isBluetoothMode = true,
            spoofEnabled = false,
            expectedName = "Xbox Wireless Controller",
            observedName = "My Phone",
            isAppRegistered = true
        )
        assertEquals(BtIdentityHealth.DISABLED, monitor.health)
        assertNull(monitor.pendingReconnectAddress)
        assertFalse(monitor.cycleOffObserved)
    }
}
