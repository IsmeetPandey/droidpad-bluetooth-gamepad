package com.ismeetpandey.droidpad.wifi

import com.ismeetpandey.droidpad.hid.DiscoveredHost

enum class WifiConnectionState(val label: String) {
    IDLE("Wi-Fi Ready"),
    DISCOVERING("Scanning LAN…"),
    CONNECTING("Connecting (Wi-Fi)…"),
    CONNECTED("Connected (Wi-Fi)"),
    ERROR("Wi-Fi Error")
}

/**
 * Pure Kotlin FSM tracking Same-Wi-Fi XInput LAN discovery, target host selection,
 * bidirectional heartbeat/rumble acknowledgements, stale host expiry, and timeout cleanup.
 */
class WifiXInputStateMachine {

    private data class HostEntry(
        val host: DiscoveredHost,
        val lastSeenMs: Long
    )

    var state: WifiConnectionState = WifiConnectionState.IDLE
        private set

    private val hostsByEndpoint = linkedMapOf<String, HostEntry>()
    val discoveredHosts: List<DiscoveredHost>
        get() = hostsByEndpoint.values.map { it.host }

    var connectedHost: DiscoveredHost? = null
        private set

    var errorMessage: String? = null
        private set

    var lastActivityMs: Long = 0L
        private set

    fun onDiscoveryStarted(): WifiConnectionState {
        errorMessage = null
        if (connectedHost == null) {
            state = WifiConnectionState.DISCOVERING
        }
        return state
    }

    fun onHostDiscovered(host: DiscoveredHost, nowMs: Long = 0L) {
        val key = "${host.hostIp}:${host.udpPort}"
        hostsByEndpoint[key] = HostEntry(host = host, lastSeenMs = nowMs)
    }

    fun pruneStaleHosts(nowMs: Long, staleMs: Long = 10_000L): Boolean {
        var removed = false
        val iter = hostsByEndpoint.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next().value
            if (entry.lastSeenMs > 0L && (nowMs - entry.lastSeenMs) > staleMs) {
                iter.remove()
                removed = true
            }
        }
        return removed
    }

    fun onDiscoveryStopped(): WifiConnectionState {
        if (state == WifiConnectionState.DISCOVERING) {
            state = if (connectedHost != null) WifiConnectionState.CONNECTED else WifiConnectionState.IDLE
        }
        return state
    }

    fun onConnectRequested(host: DiscoveredHost, nowMs: Long): WifiConnectionState {
        errorMessage = null
        connectedHost = host
        lastActivityMs = nowMs
        state = WifiConnectionState.CONNECTING
        return state
    }

    fun onAckReceived(nowMs: Long): WifiConnectionState {
        if (connectedHost == null) return state
        errorMessage = null
        lastActivityMs = nowMs
        state = WifiConnectionState.CONNECTED
        return state
    }

    fun onTimeoutCheck(nowMs: Long, timeoutMs: Long = 3500L): WifiConnectionState {
        if (connectedHost == null) return state
        if ((state == WifiConnectionState.CONNECTED || state == WifiConnectionState.CONNECTING) &&
            (nowMs - lastActivityMs) > timeoutMs
        ) {
            connectedHost = null
            errorMessage = "PC XInput Bridge timed out — ensure receiver is running"
            state = WifiConnectionState.ERROR
        }
        return state
    }

    fun onError(message: String): WifiConnectionState {
        connectedHost = null
        errorMessage = message
        state = WifiConnectionState.ERROR
        return state
    }

    fun onDisconnectRequested(): WifiConnectionState {
        connectedHost = null
        errorMessage = null
        state = WifiConnectionState.IDLE
        return state
    }

    fun canSendReports(): Boolean =
        connectedHost != null && (state == WifiConnectionState.CONNECTING || state == WifiConnectionState.CONNECTED)

    fun isConnectedForTelemetry(): Boolean =
        connectedHost != null && state == WifiConnectionState.CONNECTED
}
