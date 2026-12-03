package com.ismeetpandey.droidpad.wifi

import com.ismeetpandey.droidpad.hid.DiscoveredHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiXInputStateMachineTest {

    @Test
    fun discoveryLifecycle_deduplicatesAndUpdatesHostsByIpAndPort() {
        val sm = WifiXInputStateMachine()
        assertEquals(WifiConnectionState.IDLE, sm.state)

        assertEquals(WifiConnectionState.DISCOVERING, sm.onDiscoveryStarted())
        sm.onHostDiscovered(DiscoveredHost("GAMING-PC", "192.168.1.20", 41892))
        sm.onHostDiscovered(DiscoveredHost("GAMING-PC-RENAMED", "192.168.1.20", 41892))
        sm.onHostDiscovered(DiscoveredHost("LIVING-ROOM", "192.168.1.35", 41892))

        assertEquals(2, sm.discoveredHosts.size)
        assertEquals(
            "GAMING-PC-RENAMED",
            sm.discoveredHosts.first { it.hostIp == "192.168.1.20" }.pcName
        )

        assertEquals(WifiConnectionState.IDLE, sm.onDiscoveryStopped())
    }

    @Test
    fun connectionLifecycle_handlesAckTimeoutAndManualDisconnect() {
        val sm = WifiXInputStateMachine()
        val host = DiscoveredHost("GAMING-PC", "192.168.1.20", 41892)

        assertEquals(WifiConnectionState.CONNECTING, sm.onConnectRequested(host, nowMs = 1000L))
        assertTrue(sm.canSendReports())
        assertEquals(host, sm.connectedHost)

        assertEquals(WifiConnectionState.CONNECTED, sm.onAckReceived(nowMs = 1050L))
        assertTrue(sm.canSendReports())

        // Before timeout threshold -> remains CONNECTED
        assertEquals(WifiConnectionState.CONNECTED, sm.onTimeoutCheck(nowMs = 3000L, timeoutMs = 4000L))

        // Past timeout threshold -> transitions to ERROR and clears host
        assertEquals(WifiConnectionState.ERROR, sm.onTimeoutCheck(nowMs = 6000L, timeoutMs = 4000L))
        assertFalse(sm.canSendReports())
        assertNull(sm.connectedHost)

        // Reconnect and explicit disconnect
        sm.onConnectRequested(host, nowMs = 7000L)
        sm.onAckReceived(nowMs = 7020L)
        assertEquals(WifiConnectionState.IDLE, sm.onDisconnectRequested())
        assertNull(sm.connectedHost)
        assertFalse(sm.canSendReports())
    }

    @Test
    fun discoveryExpiry_prunesStaleHostsAfterThreshold() {
        val sm = WifiXInputStateMachine()
        val hostA = DiscoveredHost("PC-A", "192.168.1.10", 41892)
        val hostB = DiscoveredHost("PC-B", "192.168.1.11", 41892)

        sm.onDiscoveryStarted()
        sm.onHostDiscovered(hostA, nowMs = 1000L)
        sm.onHostDiscovered(hostB, nowMs = 3000L)

        // Neither expired yet at 5500ms with staleMs = 5000ms
        assertFalse(sm.pruneStaleHosts(nowMs = 5500L, staleMs = 5000L))
        assertEquals(2, sm.discoveredHosts.size)

        // hostA expired at 6500ms, hostB still fresh
        assertTrue(sm.pruneStaleHosts(nowMs = 6500L, staleMs = 5000L))
        assertEquals(listOf(hostB), sm.discoveredHosts)
    }

    @Test
    fun connectingTimeout_andErrorTransitions_cleanUpStateSafely() {
        val sm = WifiXInputStateMachine()
        val host = DiscoveredHost("UNREACHABLE-PC", "192.168.1.99", 41892)

        // Ack when no host is selected is a no-op
        assertEquals(WifiConnectionState.IDLE, sm.onAckReceived(nowMs = 500L))

        // Connect without ack times out after default 3500ms watchdog
        sm.onConnectRequested(host, nowMs = 1000L)
        assertEquals(WifiConnectionState.CONNECTING, sm.onTimeoutCheck(nowMs = 4000L))
        assertEquals(WifiConnectionState.ERROR, sm.onTimeoutCheck(nowMs = 4600L))
        assertNull(sm.connectedHost)
        assertFalse(sm.canSendReports())

        // Discovery started while connected keeps CONNECTED state
        sm.onConnectRequested(host, nowMs = 5000L)
        sm.onAckReceived(nowMs = 5050L)
        assertEquals(WifiConnectionState.CONNECTED, sm.onDiscoveryStarted())
        assertEquals(WifiConnectionState.CONNECTED, sm.onDiscoveryStopped())

        // Explicit error clears connected host and sets errorMessage
        assertEquals(WifiConnectionState.ERROR, sm.onError("Socket failure"))
        assertEquals("Socket failure", sm.errorMessage)
        assertNull(sm.connectedHost)
        assertFalse(sm.canSendReports())
    }

    @Test
    fun backgroundMinimizeTimeoutWindow_holdsConnectionAt5sAndTimesOutPast8s() {
        val sm = WifiXInputStateMachine()
        val host = DiscoveredHost("GAMING-PC", "192.168.1.20", 41892)

        sm.onConnectRequested(host, nowMs = 10_000L)
        sm.onAckReceived(nowMs = 10_050L)
        assertEquals(WifiConnectionState.CONNECTED, sm.state)

        // 5000ms minimize/doze burst stays CONNECTED under 8000ms timeout
        assertEquals(WifiConnectionState.CONNECTED, sm.onTimeoutCheck(nowMs = 15_050L, timeoutMs = 8000L))
        assertTrue(sm.canSendReports())
        assertEquals(host, sm.connectedHost)

        // Keepalive ack refreshes activity window
        assertEquals(WifiConnectionState.CONNECTED, sm.onAckReceived(nowMs = 15_100L))
        assertEquals(WifiConnectionState.CONNECTED, sm.onTimeoutCheck(nowMs = 22_500L, timeoutMs = 8000L))

        // Exceeding 8000ms without ack times out cleanly
        assertEquals(WifiConnectionState.ERROR, sm.onTimeoutCheck(nowMs = 23_200L, timeoutMs = 8000L))
        assertNull(sm.connectedHost)
        assertFalse(sm.canSendReports())
    }

    @Test
    fun telemetryConnectedCheck_isFalseWhileConnectingAndTrueOnlyWhenConnected() {
        val sm = WifiXInputStateMachine()
        val host = DiscoveredHost("GAMING-PC", "192.168.1.20", 41892)

        assertFalse(sm.isConnectedForTelemetry())

        sm.onConnectRequested(host, nowMs = 1000L)
        assertTrue(sm.canSendReports())
        assertFalse(sm.isConnectedForTelemetry())

        sm.onAckReceived(nowMs = 1050L)
        assertTrue(sm.isConnectedForTelemetry())

        sm.onDisconnectRequested()
        assertFalse(sm.isConnectedForTelemetry())
    }
}
