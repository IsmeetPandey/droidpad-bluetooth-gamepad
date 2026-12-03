package com.ismeetpandey.droidpad.hid

import com.ismeetpandey.droidpad.bluetooth.BtIdentityHealth
import com.ismeetpandey.droidpad.bluetooth.HidConnectionState
import com.ismeetpandey.droidpad.wifi.WifiConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchFlowDeciderTest {

    @Test
    fun instantLaunchBlockedWhenNoReadyTargetOrBluetoothBroken() {
        assertFalse(
            LaunchFlowDecider.shouldInstantLaunch(
                openSettingsExtra = false,
                instantLaunchEnabled = true,
                hasPermissions = true,
                transportMode = TransportMode.BLUETOOTH_HID,
                btEnabled = false,
                lastBtAddress = "AA:BB:CC:DD:EE:FF",
                lastBtBonded = true,
                spoofEnabled = true,
                needsBtCycle = false,
                lastWifiIp = null
            )
        )
        assertFalse(
            LaunchFlowDecider.shouldInstantLaunch(
                openSettingsExtra = false,
                instantLaunchEnabled = true,
                hasPermissions = true,
                transportMode = TransportMode.BLUETOOTH_HID,
                btEnabled = true,
                lastBtAddress = null,
                lastBtBonded = false,
                spoofEnabled = true,
                needsBtCycle = false,
                lastWifiIp = null
            )
        )
        assertFalse(
            LaunchFlowDecider.shouldInstantLaunch(
                openSettingsExtra = false,
                instantLaunchEnabled = true,
                hasPermissions = true,
                transportMode = TransportMode.BLUETOOTH_HID,
                btEnabled = true,
                lastBtAddress = "AA:BB:CC:DD:EE:FF",
                lastBtBonded = true,
                spoofEnabled = true,
                needsBtCycle = true,
                lastWifiIp = null
            )
        )
        assertFalse(
            LaunchFlowDecider.shouldInstantLaunch(
                openSettingsExtra = false,
                instantLaunchEnabled = true,
                hasPermissions = true,
                transportMode = TransportMode.WIFI_XINPUT,
                btEnabled = false,
                lastBtAddress = null,
                lastBtBonded = false,
                spoofEnabled = false,
                needsBtCycle = false,
                lastWifiIp = ""
            )
        )
    }

    @Test
    fun instantLaunchSucceedsOnlyWhenActiveTransportAndHostAreReady() {
        assertTrue(
            LaunchFlowDecider.shouldInstantLaunch(
                openSettingsExtra = false,
                instantLaunchEnabled = true,
                hasPermissions = true,
                transportMode = TransportMode.BLUETOOTH_HID,
                btEnabled = true,
                lastBtAddress = "AA:BB:CC:DD:EE:FF",
                lastBtBonded = true,
                spoofEnabled = true,
                needsBtCycle = false,
                lastWifiIp = null
            )
        )
        assertTrue(
            LaunchFlowDecider.shouldInstantLaunch(
                openSettingsExtra = false,
                instantLaunchEnabled = true,
                hasPermissions = true,
                transportMode = TransportMode.WIFI_XINPUT,
                btEnabled = false,
                lastBtAddress = null,
                lastBtBonded = false,
                spoofEnabled = false,
                needsBtCycle = false,
                lastWifiIp = "192.168.1.42"
            )
        )
    }

    @Test
    fun serviceStopSelfBlockedWhileClientsStillBound() {
        assertEquals(
            ServiceStopAction.NONE,
            LaunchFlowDecider.decideIdleStopAction(
                keepAliveForCycle = true,
                hasBoundClients = false,
                isAnyActivityVisible = false,
                hasActiveConnection = false,
                isDiscoveryActive = false
            )
        )
        // Crucial fix: when UI minimizes while bound, remove foreground notification only; NEVER destroy bound executor!
        assertEquals(
            ServiceStopAction.DEMOTE_NOTIFICATION_ONLY,
            LaunchFlowDecider.decideIdleStopAction(
                keepAliveForCycle = false,
                hasBoundClients = true,
                isAnyActivityVisible = false,
                hasActiveConnection = false,
                isDiscoveryActive = false
            )
        )
        // Only stopSelf when completely unbound and idle.
        assertEquals(
            ServiceStopAction.STOP_FOREGROUND_AND_SELF,
            LaunchFlowDecider.decideIdleStopAction(
                keepAliveForCycle = false,
                hasBoundClients = false,
                isAnyActivityVisible = false,
                hasActiveConnection = false,
                isDiscoveryActive = false
            )
        )
        // Keep active foreground notification if Bluetooth HID / Wi-Fi host is live.
        assertEquals(
            ServiceStopAction.NONE,
            LaunchFlowDecider.decideIdleStopAction(
                keepAliveForCycle = false,
                hasBoundClients = true,
                isAnyActivityVisible = false,
                hasActiveConnection = true,
                isDiscoveryActive = false
            )
        )
        // Even if BT identity is verified, cycle keepalive off behaves deterministically.
        assertFalse(BtIdentityHealth.VERIFIED_CONTROLLER == BtIdentityHealth.NEEDS_BT_CYCLE)
    }

    @Test
    fun controllerOpenGateRequiresLiveConnectedHost() {
        assertFalse(
            LaunchFlowDecider.canOpenController(
                transportMode = TransportMode.BLUETOOTH_HID,
                hidState = HidConnectionState.REGISTERING,
                wifiState = WifiConnectionState.IDLE
            )
        )
        assertFalse(
            LaunchFlowDecider.canOpenController(
                transportMode = TransportMode.BLUETOOTH_HID,
                hidState = HidConnectionState.READY,
                wifiState = WifiConnectionState.IDLE
            )
        )
        assertFalse(
            LaunchFlowDecider.canOpenController(
                transportMode = TransportMode.BLUETOOTH_HID,
                hidState = HidConnectionState.CONNECTING,
                wifiState = WifiConnectionState.IDLE
            )
        )
        assertTrue(
            LaunchFlowDecider.canOpenController(
                transportMode = TransportMode.BLUETOOTH_HID,
                hidState = HidConnectionState.CONNECTED,
                wifiState = WifiConnectionState.IDLE
            )
        )

        assertFalse(
            LaunchFlowDecider.canOpenController(
                transportMode = TransportMode.WIFI_XINPUT,
                hidState = HidConnectionState.CONNECTED,
                wifiState = WifiConnectionState.CONNECTING
            )
        )
        assertTrue(
            LaunchFlowDecider.canOpenController(
                transportMode = TransportMode.WIFI_XINPUT,
                hidState = HidConnectionState.REGISTERING,
                wifiState = WifiConnectionState.CONNECTED
            )
        )
    }
}
