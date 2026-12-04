package com.ismeetpandey.droidpad.bluetooth

import com.ismeetpandey.droidpad.hid.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BtAutoPipelineTest {

    @Test
    fun resolvesSavedTargetOnlyWhenBondedAndNotSuppressed() {
        assertNull(
            BtAutoPipeline.resolveTargetAddress(
                suppressAutoReconnect = true,
                pendingReconnectAddress = "AA:BB:CC:DD:EE:FF",
                pendingIdentityAddress = "11:22:33:44:55:66",
                desiredAutoBtAddress = "AA:BB:CC:DD:EE:FF",
                bondedAddresses = setOf("AA:BB:CC:DD:EE:FF", "11:22:33:44:55:66")
            )
        )
        // Before BT finishes bonding/enabling, empty bonded set -> null (keep desired address stored!)
        assertNull(
            BtAutoPipeline.resolveTargetAddress(
                suppressAutoReconnect = false,
                pendingReconnectAddress = null,
                pendingIdentityAddress = null,
                desiredAutoBtAddress = "AA:BB:CC:DD:EE:FF",
                bondedAddresses = emptySet()
            )
        )
        assertEquals(
            "AA:BB:CC:DD:EE:FF",
            BtAutoPipeline.resolveTargetAddress(
                suppressAutoReconnect = false,
                pendingReconnectAddress = null,
                pendingIdentityAddress = null,
                desiredAutoBtAddress = "AA:BB:CC:DD:EE:FF",
                bondedAddresses = setOf("AA:BB:CC:DD:EE:FF")
            )
        )
    }

    @Test
    fun nextActionDrivesEndToEndFlowAfterTurningOnBluetooth() {
        // 1. BT is off -> request enabling BT
        assertEquals(
            AutoNextStep.ENABLE_BLUETOOTH,
            BtAutoPipeline.nextAction(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.BT_DISABLED,
                guideHealth = BtIdentityHealth.BT_OFF,
                discoverableReady = false,
                hasBondedSavedTarget = true,
                autoDiscoverableArmed = true
            )
        )

        // 2. BT just turned ON, HID still registering -> wait
        assertEquals(
            AutoNextStep.WAIT_HID_READY,
            BtAutoPipeline.nextAction(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.REGISTERING,
                guideHealth = BtIdentityHealth.APPLYING,
                discoverableReady = false,
                hasBondedSavedTarget = true,
                autoDiscoverableArmed = true
            )
        )

        // 3. Step 2 needs cycle -> cycle BT
        assertEquals(
            AutoNextStep.CYCLE_BLUETOOTH,
            BtAutoPipeline.nextAction(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.NEEDS_BT_CYCLE,
                discoverableReady = false,
                hasBondedSavedTarget = true,
                autoDiscoverableArmed = true
            )
        )

        // 4. Step 2 ready + bonded saved host -> auto connect (no Discoverable popup!)
        assertEquals(
            AutoNextStep.AUTO_CONNECT_HOST,
            BtAutoPipeline.nextAction(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                discoverableReady = true,
                hasBondedSavedTarget = true,
                autoDiscoverableArmed = true
            )
        )

        // 5. Step 2 ready + no bonded host + armed from user BT turn-on -> auto discoverable
        assertEquals(
            AutoNextStep.AUTO_DISCOVERABLE,
            BtAutoPipeline.nextAction(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                discoverableReady = true,
                hasBondedSavedTarget = false,
                autoDiscoverableArmed = true
            )
        )

        // 6. Connected -> launch controller
        assertEquals(
            AutoNextStep.LAUNCH_GAMEPAD,
            BtAutoPipeline.nextAction(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.CONNECTED,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                discoverableReady = true,
                hasBondedSavedTarget = true,
                autoDiscoverableArmed = false
            )
        )
    }

    @Test
    fun coldBootConnectRetryOnlyTriggersOnceInsideBootWindow() {
        assertTrue(
            BtAutoPipeline.shouldRetryColdConnect(
                proxyConnectOk = false,
                inFreshBootWindow = true,
                retryAlreadyUsed = false
            )
        )
        assertFalse(
            BtAutoPipeline.shouldRetryColdConnect(
                proxyConnectOk = false,
                inFreshBootWindow = true,
                retryAlreadyUsed = true
            )
        )
        assertFalse(
            BtAutoPipeline.shouldRetryColdConnect(
                proxyConnectOk = false,
                inFreshBootWindow = false,
                retryAlreadyUsed = false
            )
        )
        assertFalse(
            BtAutoPipeline.shouldRetryColdConnect(
                proxyConnectOk = true,
                inFreshBootWindow = true,
                retryAlreadyUsed = false
            )
        )
    }

    @Test
    fun promptsBtRefreshOnlyWhenAlreadyOnConflictBlocksSetup() {
        // Android 13+ (cannot auto-cycle) + BT was already ON -> NEEDS_BT_CYCLE: MUST prompt
        assertTrue(
            BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.NEEDS_BT_CYCLE,
                canAutoCycleSupported = false,
                alreadyPrompted = false
            )
        )
        // Stalled / conflicting HID registration (ERROR): MUST prompt regardless of API level
        assertTrue(
            BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.ERROR,
                guideHealth = BtIdentityHealth.APPLYING,
                canAutoCycleSupported = true,
                alreadyPrompted = false
            )
        )
        // Already verified & smooth (no glitch): MUST NOT interrupt user
        assertFalse(
            BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                canAutoCycleSupported = false,
                alreadyPrompted = false
            )
        )
        // Already prompted once or BT < 13 where auto-cycle runs silently: MUST NOT prompt
        assertFalse(
            BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.NEEDS_BT_CYCLE,
                canAutoCycleSupported = false,
                alreadyPrompted = true
            )
        )
        assertFalse(
            BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.NEEDS_BT_CYCLE,
                canAutoCycleSupported = true,
                alreadyPrompted = false
            )
        )
        // BT is OFF or Wi-Fi mode: MUST NOT prompt
        assertFalse(
            BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.BT_DISABLED,
                guideHealth = BtIdentityHealth.BT_OFF,
                canAutoCycleSupported = false,
                alreadyPrompted = false
            )
        )
        assertFalse(
            BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = TransportMode.WIFI_XINPUT,
                hasPermissions = true,
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.NEEDS_BT_CYCLE,
                canAutoCycleSupported = false,
                alreadyPrompted = false
            )
        )
        // Cold launch with Bluetooth ALREADY ON before app opened -> MUST warn user to restart BT & app
        assertTrue(
            BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                canAutoCycleSupported = true,
                alreadyPrompted = false,
                wasBtAlreadyOnAtLaunch = true
            )
        )
        // Once connected or already prompted -> MUST NOT interrupt
        assertFalse(
            BtAutoPipeline.shouldPromptBtAlreadyOnConflict(
                transportMode = TransportMode.BLUETOOTH_HID,
                hasPermissions = true,
                hidState = HidConnectionState.CONNECTED,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                canAutoCycleSupported = true,
                alreadyPrompted = false,
                wasBtAlreadyOnAtLaunch = true
            )
        )
    }

    @Test
    fun uiStatusResolversNeverShowPreparingOrReadyToPairWhenConnected() {
        // Even if identity health temporarily reports APPLYING or NEEDS_BT_CYCLE while
        // already connected, the button MUST show CONNECTED_DISCOVERABLE (never PREPARING_HID)
        // and the broadcast badge MUST show CONNECTED_HOST (never READY_TO_PAIR).
        assertEquals(
            BtActionButtonMode.CONNECTED_DISCOVERABLE,
            BtAutoPipeline.resolveDiscoverableButtonMode(
                transportMode = TransportMode.BLUETOOTH_HID,
                hidState = HidConnectionState.CONNECTED,
                guideHealth = BtIdentityHealth.APPLYING
            )
        )
        assertEquals(
            BtBadgeMode.CONNECTED_HOST,
            BtAutoPipeline.resolveBroadcastBadgeMode(
                hidState = HidConnectionState.CONNECTED,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                isNameSpoofed = true,
                adapterName = "Xbox Wireless Controller"
            )
        )
        assertEquals(
            BtBadgeMode.CONNECTING_HOST,
            BtAutoPipeline.resolveBroadcastBadgeMode(
                hidState = HidConnectionState.CONNECTING,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                isNameSpoofed = true,
                adapterName = "Xbox Wireless Controller"
            )
        )
        assertEquals(
            BtBadgeMode.READY_TO_PAIR,
            BtAutoPipeline.resolveBroadcastBadgeMode(
                hidState = HidConnectionState.READY,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                isNameSpoofed = true,
                adapterName = "Xbox Wireless Controller"
            )
        )
        assertEquals(
            BtActionButtonMode.PREPARING_HID,
            BtAutoPipeline.resolveDiscoverableButtonMode(
                transportMode = TransportMode.BLUETOOTH_HID,
                hidState = HidConnectionState.REGISTERING,
                guideHealth = BtIdentityHealth.APPLYING
            )
        )
        assertEquals(
            BtActionButtonMode.RETRY_HID,
            BtAutoPipeline.resolveDiscoverableButtonMode(
                transportMode = TransportMode.BLUETOOTH_HID,
                hidState = HidConnectionState.ERROR,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER
            )
        )
        assertEquals(
            BtBadgeMode.BT_OFF,
            BtAutoPipeline.resolveBroadcastBadgeMode(
                hidState = HidConnectionState.BT_DISABLED,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                isNameSpoofed = true,
                adapterName = "Xbox Wireless Controller"
            )
        )
        assertEquals(
            BtBadgeMode.HID_ERROR,
            BtAutoPipeline.resolveBroadcastBadgeMode(
                hidState = HidConnectionState.ERROR,
                guideHealth = BtIdentityHealth.VERIFIED_CONTROLLER,
                isNameSpoofed = true,
                adapterName = "Xbox Wireless Controller"
            )
        )
    }
}
