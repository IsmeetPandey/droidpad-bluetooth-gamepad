package com.ismeetpandey.droidpad.bluetooth

import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.HidDescriptors
import com.ismeetpandey.droidpad.hid.TransportMode

/**
 * Pure Kotlin state machine governing Bluetooth HID readiness, SDP registration,
 * profile switching, and host connection transitions.
 */
class HidStateMachine(initialProfile: ControllerProfile = ControllerProfile.UNIVERSAL_XBOX) {

    companion object {
        const val STALE_SEND_FAILURE_THRESHOLD = 8
        const val CONNECTED_SEND_FAILURE_THRESHOLD = 16
        const val MAX_WEDGED_RECOVERIES = 2

        fun resolveGetReportReplyId(requestedId: Byte): Byte =
            if ((requestedId.toInt() and 0xFF) == 0) {
                HidDescriptors.REPORT_ID.toByte()
            } else {
                requestedId
            }

        fun shouldReconcileStaleBtLink(consecutiveFailures: Int, isProfileConnected: Boolean): Boolean =
            consecutiveFailures >= STALE_SEND_FAILURE_THRESHOLD && !isProfileConnected

        fun shouldRecoverWedgedBtChannel(
            consecutiveFailures: Int,
            isProfileConnected: Boolean,
            recoveryAttempts: Int,
            cooldownActive: Boolean
        ): Boolean =
            consecutiveFailures >= CONNECTED_SEND_FAILURE_THRESHOLD &&
                isProfileConnected &&
                recoveryAttempts < MAX_WEDGED_RECOVERIES &&
                !cooldownActive

        fun shouldSelfHealBtConnectionOnSend(
            transportMode: TransportMode,
            currentState: HidConnectionState,
            hasActiveDevice: Boolean,
            pendingReregister: Boolean,
            cooldownActive: Boolean
        ): Boolean =
            transportMode == TransportMode.BLUETOOTH_HID &&
                !pendingReregister &&
                !cooldownActive &&
                (!hasActiveDevice || currentState != HidConnectionState.CONNECTED)

        fun shouldPromoteAlreadyConnectedOnConnect(osConnectionState: Int): Boolean =
            osConnectionState == 2

        fun shouldAcceptConnectionCallback(
            transportMode: TransportMode,
            pendingReregister: Boolean,
            isGated: Boolean
        ): Boolean =
            transportMode == TransportMode.BLUETOOTH_HID &&
                !pendingReregister &&
                !isGated

        fun shouldSwapProfile(
            currentProfile: ControllerProfile,
            desiredProfile: ControllerProfile
        ): Boolean = currentProfile != desiredProfile

        fun reconcileSnapshotState(
            currentState: HidConnectionState,
            isAppRegistered: Boolean,
            hasLiveOsDevice: Boolean
        ): HidConnectionState {
            val isGated = currentState == HidConnectionState.UNSUPPORTED ||
                currentState == HidConnectionState.PERMISSION_REQUIRED ||
                currentState == HidConnectionState.BT_DISABLED
            if (isGated) return currentState
            return when {
                hasLiveOsDevice -> HidConnectionState.CONNECTED
                isAppRegistered && currentState == HidConnectionState.REGISTERING -> HidConnectionState.READY
                else -> currentState
            }
        }

        fun shouldReconcileBtTick(
            transportMode: TransportMode,
            currentState: HidConnectionState,
            hasProxy: Boolean,
            pendingReregister: Boolean = false
        ): Boolean =
            hasProxy &&
                !pendingReregister &&
                transportMode == TransportMode.BLUETOOTH_HID &&
                (currentState == HidConnectionState.CONNECTED ||
                    currentState == HidConnectionState.CONNECTING ||
                    currentState == HidConnectionState.READY ||
                    currentState == HidConnectionState.REGISTERING)
    }

    var state: HidConnectionState = HidConnectionState.REGISTERING
        private set

    var activeProfile: ControllerProfile = initialProfile
        private set

    var connectedDeviceName: String? = null
        private set

    var connectedDeviceAddress: String? = null
        private set

    var errorMessage: String? = null
        private set

    fun evaluateEnvironment(
        btSupported: Boolean,
        btEnabled: Boolean,
        hasPermissions: Boolean,
        clearError: Boolean = false
    ): HidConnectionState {
        val preserveError = state == HidConnectionState.ERROR && !clearError &&
            btSupported && btEnabled && hasPermissions
        if (!preserveError) {
            errorMessage = null
        }
        state = when {
            !btSupported -> {
                clearConnectedDevice()
                HidConnectionState.UNSUPPORTED
            }
            !hasPermissions -> {
                clearConnectedDevice()
                HidConnectionState.PERMISSION_REQUIRED
            }
            !btEnabled -> {
                clearConnectedDevice()
                HidConnectionState.BT_DISABLED
            }
            preserveError -> HidConnectionState.ERROR
            state == HidConnectionState.CONNECTED ||
                state == HidConnectionState.CONNECTING ||
                state == HidConnectionState.READY -> state
            else -> HidConnectionState.REGISTERING
        }
        return state
    }

    fun onProfileSwapRequested(profile: ControllerProfile): HidConnectionState {
        activeProfile = profile
        errorMessage = null
        clearConnectedDevice()
        if (!isGatedState()) {
            state = HidConnectionState.REGISTERING
        }
        return state
    }

    fun onAppRegistered(success: Boolean): HidConnectionState {
        if (isGatedState()) {
            clearConnectedDevice()
            return state
        }
        if (success) {
            errorMessage = null
            if (state == HidConnectionState.CONNECTING) {
                clearConnectedDevice()
            }
            if (state != HidConnectionState.CONNECTED) {
                state = HidConnectionState.READY
            }
        } else {
            clearConnectedDevice()
            errorMessage = "Failed to register Bluetooth HID SDP record"
            state = HidConnectionState.ERROR
        }
        return state
    }

    fun onAppUnregistered(): HidConnectionState {
        clearConnectedDevice()
        if (!isGatedState()) {
            state = HidConnectionState.REGISTERING
        }
        return state
    }

    fun onConnectRequested(deviceName: String?, deviceAddress: String): HidConnectionState {
        if (isGatedState()) {
            clearConnectedDevice()
            return state
        }
        errorMessage = null
        connectedDeviceName = deviceName?.takeIf { it.isNotBlank() } ?: deviceAddress
        connectedDeviceAddress = deviceAddress
        state = HidConnectionState.CONNECTING
        return state
    }

    fun onDeviceConnectionChanged(
        deviceName: String?,
        deviceAddress: String?,
        connected: Boolean,
        connecting: Boolean = false
    ): HidConnectionState {
        if (isGatedState()) {
            clearConnectedDevice()
            return state
        }
        errorMessage = null
        when {
            connected -> {
                connectedDeviceName =
                    deviceName?.takeIf { it.isNotBlank() } ?: deviceAddress ?: "Bluetooth Host"
                connectedDeviceAddress = deviceAddress
                state = HidConnectionState.CONNECTED
            }
            connecting -> {
                connectedDeviceName = deviceName?.takeIf { it.isNotBlank() } ?: deviceAddress
                connectedDeviceAddress = deviceAddress
                state = HidConnectionState.CONNECTING
            }
            else -> {
                clearConnectedDevice()
                if (state == HidConnectionState.CONNECTED || state == HidConnectionState.CONNECTING) {
                    state = HidConnectionState.READY
                }
            }
        }
        return state
    }

    fun onError(message: String): HidConnectionState {
        clearConnectedDevice()
        if (isGatedState()) {
            return state
        }
        errorMessage = message
        state = HidConnectionState.ERROR
        return state
    }

    fun onErrorPreservingActiveConnection(message: String): HidConnectionState {
        errorMessage = message
        if (state != HidConnectionState.CONNECTED &&
            state != HidConnectionState.CONNECTING &&
            !isGatedState()
        ) {
            clearConnectedDevice()
            state = HidConnectionState.ERROR
        }
        return state
    }

    /**
     * Records a host connection failure while preserving [HidConnectionState.READY]
     * whenever the HID SDP app itself remains registered, keeping Step 2 green and
     * Discoverable unlocked for re-pairing.
     */
    fun onConnectFailedPreservingReady(message: String): HidConnectionState {
        errorMessage = message
        if (isGatedState()) {
            clearConnectedDevice()
            return state
        }
        if (state != HidConnectionState.CONNECTED) {
            clearConnectedDevice()
            if (state == HidConnectionState.CONNECTING || state == HidConnectionState.READY) {
                state = HidConnectionState.READY
            }
        }
        return state
    }

    fun canSendReports(): Boolean = state == HidConnectionState.CONNECTED

    private fun isGatedState(): Boolean =
        state == HidConnectionState.UNSUPPORTED ||
            state == HidConnectionState.PERMISSION_REQUIRED ||
            state == HidConnectionState.BT_DISABLED

    private fun clearConnectedDevice() {
        connectedDeviceName = null
        connectedDeviceAddress = null
    }
}
