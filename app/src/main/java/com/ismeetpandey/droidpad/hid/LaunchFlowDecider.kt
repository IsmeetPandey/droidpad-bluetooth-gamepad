package com.ismeetpandey.droidpad.hid

import com.ismeetpandey.droidpad.bluetooth.HidConnectionState
import com.ismeetpandey.droidpad.wifi.WifiConnectionState

enum class ServiceStopAction {
    NONE,
    DEMOTE_NOTIFICATION_ONLY,
    STOP_FOREGROUND_AND_SELF
}

/**
 * Pure decision rules for launch routing and bound foreground-service idle handling.
 */
object LaunchFlowDecider {

    fun canOpenController(
        transportMode: TransportMode,
        hidState: HidConnectionState,
        wifiState: WifiConnectionState
    ): Boolean = when (transportMode) {
        TransportMode.BLUETOOTH_HID -> hidState == HidConnectionState.CONNECTED
        TransportMode.WIFI_XINPUT -> wifiState == WifiConnectionState.CONNECTED
    }

    fun shouldInstantLaunch(
        openSettingsExtra: Boolean,
        instantLaunchEnabled: Boolean,
        hasPermissions: Boolean,
        transportMode: TransportMode,
        btEnabled: Boolean,
        lastBtAddress: String?,
        lastBtBonded: Boolean,
        spoofEnabled: Boolean,
        needsBtCycle: Boolean,
        lastWifiIp: String?
    ): Boolean {
        if (openSettingsExtra || !instantLaunchEnabled || !hasPermissions) return false
        return when (transportMode) {
            TransportMode.WIFI_XINPUT -> !lastWifiIp.isNullOrBlank()
            TransportMode.BLUETOOTH_HID -> {
                btEnabled &&
                    !lastBtAddress.isNullOrBlank() &&
                    lastBtBonded &&
                    (!spoofEnabled || !needsBtCycle)
            }
        }
    }

    fun decideIdleStopAction(
        keepAliveForCycle: Boolean,
        hasBoundClients: Boolean,
        isAnyActivityVisible: Boolean,
        hasActiveConnection: Boolean,
        isDiscoveryActive: Boolean
    ): ServiceStopAction {
        if (keepAliveForCycle || isAnyActivityVisible || hasActiveConnection || isDiscoveryActive) {
            return ServiceStopAction.NONE
        }
        return if (hasBoundClients) {
            ServiceStopAction.DEMOTE_NOTIFICATION_ONLY
        } else {
            ServiceStopAction.STOP_FOREGROUND_AND_SELF
        }
    }
}
