package com.ismeetpandey.droidpad.bluetooth

import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.HidDescriptors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidStateMachineTest {

    @Test
    fun evaluateEnvironment_returnsGatedStatesBeforeRegistering() {
        val sm = HidStateMachine()
        assertEquals(HidConnectionState.UNSUPPORTED, sm.evaluateEnvironment(false, true, true))
        assertEquals(HidConnectionState.PERMISSION_REQUIRED, sm.evaluateEnvironment(true, true, false))
        assertEquals(HidConnectionState.BT_DISABLED, sm.evaluateEnvironment(true, false, true))
        assertEquals(HidConnectionState.REGISTERING, sm.evaluateEnvironment(true, true, true))
    }

    @Test
    fun registrationAndDeviceConnectionLifecycle_transitionsCleanly() {
        val sm = HidStateMachine(ControllerProfile.UNIVERSAL_XBOX)
        sm.evaluateEnvironment(true, true, true)

        assertEquals(HidConnectionState.READY, sm.onAppRegistered(true))
        assertFalse(sm.canSendReports())

        assertEquals(HidConnectionState.CONNECTING, sm.onConnectRequested("My-Laptop", "AA:BB:CC:DD:EE:FF"))
        assertEquals("My-Laptop", sm.connectedDeviceName)
        assertEquals("AA:BB:CC:DD:EE:FF", sm.connectedDeviceAddress)
        assertFalse(sm.canSendReports())

        assertEquals(
            HidConnectionState.CONNECTED,
            sm.onDeviceConnectionChanged("My-Laptop", "AA:BB:CC:DD:EE:FF", connected = true)
        )
        assertTrue(sm.canSendReports())

        assertEquals(
            HidConnectionState.READY,
            sm.onDeviceConnectionChanged("My-Laptop", "AA:BB:CC:DD:EE:FF", connected = false)
        )
        assertNull(sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)
        assertFalse(sm.canSendReports())
    }

    @Test
    fun profileSwap_clearsErrorAndEntersRegistering() {
        val sm = HidStateMachine()
        sm.onError("SDP busy")
        assertEquals(HidConnectionState.ERROR, sm.state)

        assertEquals(HidConnectionState.REGISTERING, sm.onProfileSwapRequested(ControllerProfile.SWITCH_STYLE))
        assertEquals(ControllerProfile.SWITCH_STYLE, sm.activeProfile)
        assertNull(sm.errorMessage)
    }

    @Test
    fun failedRegistration_entersErrorState() {
        val sm = HidStateMachine()
        assertEquals(HidConnectionState.ERROR, sm.onAppRegistered(false))
        assertFalse(sm.canSendReports())
    }

    @Test
    fun onAppUnregistered_preservesGatedStatesAndResetsActiveStateToRegistering() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(true, true, true)
        sm.onAppRegistered(true)
        assertEquals(HidConnectionState.REGISTERING, sm.onAppUnregistered())

        sm.evaluateEnvironment(true, false, true)
        assertEquals(HidConnectionState.BT_DISABLED, sm.onAppUnregistered())

        sm.evaluateEnvironment(true, true, false)
        assertEquals(HidConnectionState.PERMISSION_REQUIRED, sm.onAppUnregistered())

        sm.evaluateEnvironment(false, true, true)
        assertEquals(HidConnectionState.UNSUPPORTED, sm.onAppUnregistered())
    }

    @Test
    fun onConnectRequested_fallsBackToAddressWhenNameIsNull() {
        val sm = HidStateMachine()
        sm.onAppRegistered(true)
        sm.onConnectRequested(null, "11:22:33:44:55:66")
        assertEquals(HidConnectionState.CONNECTING, sm.state)
        assertEquals("11:22:33:44:55:66", sm.connectedDeviceName)
        assertEquals("11:22:33:44:55:66", sm.connectedDeviceAddress)
    }

    @Test
    fun evaluateEnvironment_preservesConnectingReadyAndConnectedWhenEnvIsValid() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(true, true, true)
        sm.onAppRegistered(true)
        assertEquals(HidConnectionState.READY, sm.evaluateEnvironment(true, true, true))

        sm.onConnectRequested("Host", "AA:BB:CC:DD:EE:01")
        assertEquals(HidConnectionState.CONNECTING, sm.evaluateEnvironment(true, true, true))

        sm.onDeviceConnectionChanged("Host", "AA:BB:CC:DD:EE:01", connected = true)
        assertEquals(HidConnectionState.CONNECTED, sm.evaluateEnvironment(true, true, true))
    }

    @Test
    fun onDeviceConnectionChanged_connectingTrue_entersConnectingWithFallbackName() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(true, true, true)
        sm.onAppRegistered(true)

        assertEquals(
            HidConnectionState.CONNECTING,
            sm.onDeviceConnectionChanged(null, "11:22:33:44:55:66", connected = false, connecting = true)
        )
        assertEquals("11:22:33:44:55:66", sm.connectedDeviceName)
        assertEquals("11:22:33:44:55:66", sm.connectedDeviceAddress)
        assertFalse(sm.canSendReports())
    }

    @Test
    fun onDeviceConnectionChanged_connectedWithNullNameAndAddress_usesFallbackHostLabel() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(true, true, true)
        sm.onAppRegistered(true)

        assertEquals(
            HidConnectionState.CONNECTED,
            sm.onDeviceConnectionChanged(null, null, connected = true)
        )
        assertEquals("Bluetooth Host", sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)
        assertTrue(sm.canSendReports())
    }

    @Test
    fun onAppRegisteredTrue_preservesGatedStatesAndClearsStaleConnectingDevice() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(true, false, true)
        assertEquals(HidConnectionState.BT_DISABLED, sm.onAppRegistered(true))
        assertNull(sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)

        sm.evaluateEnvironment(true, true, false)
        assertEquals(HidConnectionState.PERMISSION_REQUIRED, sm.onAppRegistered(true))

        sm.evaluateEnvironment(false, true, true)
        assertEquals(HidConnectionState.UNSUPPORTED, sm.onAppRegistered(true))

        sm.evaluateEnvironment(true, true, true)
        sm.onAppRegistered(true)
        sm.onConnectRequested("Stale-Host", "AA:BB:CC:DD:EE:11")
        assertEquals(HidConnectionState.CONNECTING, sm.state)

        assertEquals(HidConnectionState.READY, sm.onAppRegistered(true))
        assertNull(sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)
    }

    @Test
    fun onAppRegisteredFalse_preservesBtDisabledAndTransitionsReadyToError() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(true, false, true)
        assertEquals(HidConnectionState.BT_DISABLED, sm.onAppRegistered(false))
        assertNull(sm.errorMessage)

        sm.evaluateEnvironment(true, true, true)
        assertEquals(HidConnectionState.READY, sm.onAppRegistered(true))
        assertEquals(HidConnectionState.ERROR, sm.onAppRegistered(false))
        assertEquals("Failed to register Bluetooth HID SDP record", sm.errorMessage)
        assertNull(sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)
    }

    @Test
    fun onError_clearsConnectedDeviceInfo() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(true, true, true)
        sm.onAppRegistered(true)
        sm.onDeviceConnectionChanged("Gaming-PC", "AA:BB:CC:DD:EE:22", connected = true)
        assertTrue(sm.canSendReports())

        assertEquals(HidConnectionState.ERROR, sm.onError("Link lost"))
        assertEquals("Link lost", sm.errorMessage)
        assertNull(sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)
        assertFalse(sm.canSendReports())
    }

    @Test
    fun onProfileSwapRequested_resetsConnectedToRegisteringAndPreservesBtDisabled() {
        val sm = HidStateMachine(ControllerProfile.UNIVERSAL_XBOX)
        sm.evaluateEnvironment(true, true, true)
        sm.onAppRegistered(true)
        sm.onDeviceConnectionChanged("Gaming-PC", "AA:BB:CC:DD:EE:33", connected = true)

        assertEquals(
            HidConnectionState.REGISTERING,
            sm.onProfileSwapRequested(ControllerProfile.PLAYSTATION_STYLE)
        )
        assertEquals(ControllerProfile.PLAYSTATION_STYLE, sm.activeProfile)
        assertNull(sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)
        assertFalse(sm.canSendReports())

        sm.evaluateEnvironment(true, false, true)
        assertEquals(
            HidConnectionState.BT_DISABLED,
            sm.onProfileSwapRequested(ControllerProfile.MOBILE_ARCADE)
        )
        assertEquals(ControllerProfile.MOBILE_ARCADE, sm.activeProfile)
        assertNull(sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)
    }

    @Test
    fun onErrorPreservingActiveConnection_keepsConnectedDeviceIntact() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(true, true, true)
        sm.onAppRegistered(true)
        sm.onDeviceConnectionChanged("Host-A", "AA:BB:CC:DD:EE:44", connected = true)

        assertEquals(
            HidConnectionState.CONNECTED,
            sm.onErrorPreservingActiveConnection("Device not paired — pair in Android Bluetooth settings")
        )
        assertEquals("Host-A", sm.connectedDeviceName)
        assertEquals("AA:BB:CC:DD:EE:44", sm.connectedDeviceAddress)
        assertEquals("Device not paired — pair in Android Bluetooth settings", sm.errorMessage)
        assertTrue(sm.canSendReports())
    }

    @Test
    fun onError_preservesGatedStates() {
        val sm = HidStateMachine()

        sm.evaluateEnvironment(btSupported = false, btEnabled = false, hasPermissions = false)
        assertEquals(HidConnectionState.UNSUPPORTED, sm.onError("Proxy error"))
        assertNull(sm.errorMessage)

        sm.evaluateEnvironment(btSupported = true, btEnabled = true, hasPermissions = false)
        assertEquals(HidConnectionState.PERMISSION_REQUIRED, sm.onError("Proxy error"))
        assertNull(sm.errorMessage)

        sm.evaluateEnvironment(btSupported = true, btEnabled = false, hasPermissions = true)
        assertEquals(HidConnectionState.BT_DISABLED, sm.onError("Proxy error"))
        assertNull(sm.errorMessage)
    }

    @Test
    fun btDisabledThenEnabled_recoversThroughRegisteringToReadyPreservingInitialProfile() {
        val sm = HidStateMachine(ControllerProfile.PLAYSTATION_STYLE)
        assertEquals(ControllerProfile.PLAYSTATION_STYLE, sm.activeProfile)

        sm.evaluateEnvironment(btSupported = true, btEnabled = true, hasPermissions = true)
        assertEquals(HidConnectionState.READY, sm.onAppRegistered(true))
        assertEquals(
            HidConnectionState.CONNECTED,
            sm.onDeviceConnectionChanged("LivingRoom-PC", "AA:BB:CC:DD:EE:99", connected = true)
        )
        assertTrue(sm.canSendReports())

        // BT toggled off while connected -> must drop connection and enter BT_DISABLED
        assertEquals(
            HidConnectionState.BT_DISABLED,
            sm.evaluateEnvironment(btSupported = true, btEnabled = false, hasPermissions = true)
        )
        assertNull(sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)
        assertFalse(sm.canSendReports())

        // BT toggled back on -> must re-enter REGISTERING and accept fresh SDP registration
        assertEquals(
            HidConnectionState.REGISTERING,
            sm.evaluateEnvironment(btSupported = true, btEnabled = true, hasPermissions = true)
        )
        assertEquals(HidConnectionState.READY, sm.onAppRegistered(true))
        assertEquals(ControllerProfile.PLAYSTATION_STYLE, sm.activeProfile)
    }

    @Test
    fun getReportReplyIdAndStaleBtLinkDetectionWorkDeterministically() {
        assertEquals(
            HidDescriptors.REPORT_ID.toByte(),
            HidStateMachine.resolveGetReportReplyId(0)
        )
        assertEquals(
            HidDescriptors.REPORT_ID.toByte(),
            HidStateMachine.resolveGetReportReplyId(HidDescriptors.REPORT_ID.toByte())
        )
        assertFalse(HidStateMachine.shouldReconcileStaleBtLink(consecutiveFailures = 4, isProfileConnected = false))
        assertFalse(HidStateMachine.shouldReconcileStaleBtLink(consecutiveFailures = 10, isProfileConnected = true))
        assertTrue(HidStateMachine.shouldReconcileStaleBtLink(consecutiveFailures = 8, isProfileConnected = false))
    }

    @Test
    fun connectFailurePreservesReadyStateSoDiscoverableRemainsEnabled() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(btSupported = true, btEnabled = true, hasPermissions = true)
        assertEquals(HidConnectionState.READY, sm.onAppRegistered(true))

        sm.onConnectRequested("Old-Laptop", "11:22:33:44:55:66")
        assertEquals(HidConnectionState.CONNECTING, sm.state)

        val next = sm.onConnectFailedPreservingReady("Connect failed — pair from host Bluetooth settings first")
        assertEquals(HidConnectionState.READY, next)
        assertNull(sm.connectedDeviceName)
        assertNull(sm.connectedDeviceAddress)
        assertEquals("Connect failed — pair from host Bluetooth settings first", sm.errorMessage)
    }

    @Test
    fun reconcileSnapshotState_escapesStuckRegisteringWhenRegisteredOrConnected() {
        // If OS proxy already has a connected device even while state machine was stuck in REGISTERING,
        // reconciliation must immediately promote to CONNECTED.
        assertEquals(
            HidConnectionState.CONNECTED,
            HidStateMachine.reconcileSnapshotState(
                currentState = HidConnectionState.REGISTERING,
                isAppRegistered = true,
                hasLiveOsDevice = true
            )
        )
        assertEquals(
            HidConnectionState.CONNECTED,
            HidStateMachine.reconcileSnapshotState(
                currentState = HidConnectionState.REGISTERING,
                isAppRegistered = false,
                hasLiveOsDevice = true
            )
        )
        // If SDP app is registered without an attached host, stuck REGISTERING must settle to READY.
        assertEquals(
            HidConnectionState.READY,
            HidStateMachine.reconcileSnapshotState(
                currentState = HidConnectionState.REGISTERING,
                isAppRegistered = true,
                hasLiveOsDevice = false
            )
        )
        // BT ticker must reconcile across all active BT states, not just CONNECTED.
        assertTrue(
            HidStateMachine.shouldReconcileBtTick(
                com.ismeetpandey.droidpad.hid.TransportMode.BLUETOOTH_HID,
                HidConnectionState.REGISTERING,
                hasProxy = true
            )
        )
        assertFalse(
            HidStateMachine.shouldReconcileBtTick(
                com.ismeetpandey.droidpad.hid.TransportMode.WIFI_XINPUT,
                HidConnectionState.CONNECTED,
                hasProxy = true
            )
        )
    }

    @Test
    fun evaluateEnvironment_preservesErrorUntilExplicitRecovery_andRespectsPendingReregister() {
        val sm = HidStateMachine()
        sm.evaluateEnvironment(btSupported = true, btEnabled = true, hasPermissions = true)
        sm.onError("HID registration failed after 3 attempts.")
        assertEquals(HidConnectionState.ERROR, sm.state)

        // Routine environment poll while BT is still ON must NOT wipe ERROR into REGISTERING
        val retained = sm.evaluateEnvironment(btSupported = true, btEnabled = true, hasPermissions = true)
        assertEquals(HidConnectionState.ERROR, retained)
        assertEquals("HID registration failed after 3 attempts.", sm.errorMessage)

        // Explicit retry resets back into REGISTERING cleanly
        val retried = sm.evaluateEnvironment(
            btSupported = true,
            btEnabled = true,
            hasPermissions = true,
            clearError = true
        )
        assertEquals(HidConnectionState.REGISTERING, retried)
        assertNull(sm.errorMessage)

        // During pending unregistration/re-registration, bt ticker must NOT prematurely reconcile
        assertFalse(
            HidStateMachine.shouldReconcileBtTick(
                transportMode = com.ismeetpandey.droidpad.hid.TransportMode.BLUETOOTH_HID,
                currentState = HidConnectionState.REGISTERING,
                hasProxy = true,
                pendingReregister = true
            )
        )
    }

    @Test
    fun shouldRecoverWedgedBtChannel_detectsSilentSendStallEvenWhileConnected() {
        assertFalse(
            HidStateMachine.shouldRecoverWedgedBtChannel(
                consecutiveFailures = 15,
                isProfileConnected = true,
                recoveryAttempts = 0,
                cooldownActive = false
            )
        )
        assertTrue(
            HidStateMachine.shouldRecoverWedgedBtChannel(
                consecutiveFailures = 16,
                isProfileConnected = true,
                recoveryAttempts = 0,
                cooldownActive = false
            )
        )
        assertFalse(
            HidStateMachine.shouldRecoverWedgedBtChannel(
                consecutiveFailures = 16,
                isProfileConnected = true,
                recoveryAttempts = HidStateMachine.MAX_WEDGED_RECOVERIES,
                cooldownActive = false
            )
        )
        assertFalse(
            HidStateMachine.shouldRecoverWedgedBtChannel(
                consecutiveFailures = 16,
                isProfileConnected = true,
                recoveryAttempts = 0,
                cooldownActive = true
            )
        )
    }

    @Test
    fun shouldSelfHealBtConnectionOnSend_triggersOnlyWhenBtNotConnectedOutsideCooldown() {
        assertTrue(
            HidStateMachine.shouldSelfHealBtConnectionOnSend(
                transportMode = com.ismeetpandey.droidpad.hid.TransportMode.BLUETOOTH_HID,
                currentState = HidConnectionState.READY,
                hasActiveDevice = false,
                pendingReregister = false,
                cooldownActive = false
            )
        )
        assertTrue(
            HidStateMachine.shouldSelfHealBtConnectionOnSend(
                transportMode = com.ismeetpandey.droidpad.hid.TransportMode.BLUETOOTH_HID,
                currentState = HidConnectionState.CONNECTED,
                hasActiveDevice = false,
                pendingReregister = false,
                cooldownActive = false
            )
        )
        assertFalse(
            HidStateMachine.shouldSelfHealBtConnectionOnSend(
                transportMode = com.ismeetpandey.droidpad.hid.TransportMode.BLUETOOTH_HID,
                currentState = HidConnectionState.CONNECTED,
                hasActiveDevice = true,
                pendingReregister = false,
                cooldownActive = false
            )
        )
        assertFalse(
            HidStateMachine.shouldSelfHealBtConnectionOnSend(
                transportMode = com.ismeetpandey.droidpad.hid.TransportMode.BLUETOOTH_HID,
                currentState = HidConnectionState.READY,
                hasActiveDevice = false,
                pendingReregister = false,
                cooldownActive = true
            )
        )
    }

    @Test
    fun shouldPromoteAlreadyConnectedOnConnect_acceptsOnlyStateConnected() {
        assertTrue(HidStateMachine.shouldPromoteAlreadyConnectedOnConnect(2))
        assertFalse(HidStateMachine.shouldPromoteAlreadyConnectedOnConnect(1))
        assertFalse(HidStateMachine.shouldPromoteAlreadyConnectedOnConnect(0))
    }

    @Test
    fun shouldAcceptConnectionCallback_allowsBtEvenBeforeAppStatusArrives() {
        assertTrue(
            HidStateMachine.shouldAcceptConnectionCallback(
                transportMode = com.ismeetpandey.droidpad.hid.TransportMode.BLUETOOTH_HID,
                pendingReregister = false,
                isGated = false
            )
        )
        assertFalse(
            HidStateMachine.shouldAcceptConnectionCallback(
                transportMode = com.ismeetpandey.droidpad.hid.TransportMode.BLUETOOTH_HID,
                pendingReregister = true,
                isGated = false
            )
        )
        assertFalse(
            HidStateMachine.shouldAcceptConnectionCallback(
                transportMode = com.ismeetpandey.droidpad.hid.TransportMode.WIFI_XINPUT,
                pendingReregister = false,
                isGated = false
            )
        )
        assertFalse(
            HidStateMachine.shouldAcceptConnectionCallback(
                transportMode = com.ismeetpandey.droidpad.hid.TransportMode.BLUETOOTH_HID,
                pendingReregister = false,
                isGated = true
            )
        )
    }

    @Test
    fun shouldSwapProfile_onlyWhenProfileActuallyChanged() {
        assertFalse(
            HidStateMachine.shouldSwapProfile(
                currentProfile = ControllerProfile.UNIVERSAL_XBOX,
                desiredProfile = ControllerProfile.UNIVERSAL_XBOX
            )
        )
        assertTrue(
            HidStateMachine.shouldSwapProfile(
                currentProfile = ControllerProfile.UNIVERSAL_XBOX,
                desiredProfile = ControllerProfile.PLAYSTATION_STYLE
            )
        )
    }
}
