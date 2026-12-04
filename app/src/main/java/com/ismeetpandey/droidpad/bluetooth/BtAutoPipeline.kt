package com.ismeetpandey.droidpad.bluetooth

import com.ismeetpandey.droidpad.hid.TransportMode

enum class AutoNextStep {
    NONE,
    ENABLE_BLUETOOTH,
    CYCLE_BLUETOOTH,
    WAIT_HID_READY,
    AUTO_CONNECT_HOST,
    AUTO_DISCOVERABLE,
    LAUNCH_GAMEPAD
}

/**
 * Pure Kotlin state-driven planner for DroidPad's seamless Bluetooth auto-setup flow:
 * once the user grants permissions / turns on Bluetooth, drives Step 1 -> Step 2 -> Step 3 -> Launch
 * without leaving steps half-complete.
 */
object BtAutoPipeline {

    fun resolveTargetAddress(
        suppressAutoReconnect: Boolean,
        pendingReconnectAddress: String?,
        pendingIdentityAddress: String?,
        desiredAutoBtAddress: String?,
        bondedAddresses: Set<String>
    ): String? {
        if (suppressAutoReconnect || bondedAddresses.isEmpty()) return null
        val candidates = arrayOf(
            pendingReconnectAddress,
            pendingIdentityAddress,
            desiredAutoBtAddress
        )
        for (addr in candidates) {
            if (!addr.isNullOrBlank() && bondedAddresses.contains(addr)) {
                return addr
            }
        }
        return null
    }

    fun nextAction(
        transportMode: TransportMode,
        hasPermissions: Boolean,
        hidState: HidConnectionState,
        guideHealth: BtIdentityHealth,
        discoverableReady: Boolean,
        hasBondedSavedTarget: Boolean,
        autoDiscoverableArmed: Boolean
    ): AutoNextStep {
        if (transportMode != TransportMode.BLUETOOTH_HID || !hasPermissions) {
            return AutoNextStep.NONE
        }
        return when {
            hidState == HidConnectionState.CONNECTED -> AutoNextStep.LAUNCH_GAMEPAD
            hidState == HidConnectionState.BT_DISABLED ||
                guideHealth == BtIdentityHealth.BT_OFF -> AutoNextStep.ENABLE_BLUETOOTH
            guideHealth == BtIdentityHealth.NEEDS_BT_CYCLE -> AutoNextStep.CYCLE_BLUETOOTH
            hidState == HidConnectionState.CONNECTING -> AutoNextStep.NONE
            !discoverableReady || hidState != HidConnectionState.READY -> AutoNextStep.WAIT_HID_READY
            hasBondedSavedTarget -> AutoNextStep.AUTO_CONNECT_HOST
            autoDiscoverableArmed -> AutoNextStep.AUTO_DISCOVERABLE
            else -> AutoNextStep.NONE
        }
    }

    fun shouldRetryColdConnect(
        proxyConnectOk: Boolean,
        inFreshBootWindow: Boolean,
        retryAlreadyUsed: Boolean
    ): Boolean = !proxyConnectOk && inFreshBootWindow && !retryAlreadyUsed

    /**
     * Only interrupt the user about "Bluetooth already ON" when a real conflict blocks setup:
     * - Identity swap requires an OFF->ON cycle that Android 13+ cannot execute silently, OR
     * - Another HID app / stale OS stack slot blocked registration ([HidConnectionState.ERROR]).
     * Verified returning sessions remain untouched with zero popup or restart friction.
     */
    fun shouldPromptBtAlreadyOnConflict(
        transportMode: TransportMode,
        hasPermissions: Boolean,
        hidState: HidConnectionState,
        guideHealth: BtIdentityHealth,
        canAutoCycleSupported: Boolean,
        alreadyPrompted: Boolean
    ): Boolean {
        if (transportMode != TransportMode.BLUETOOTH_HID || !hasPermissions || alreadyPrompted) {
            return false
        }
        if (hidState == HidConnectionState.BT_DISABLED ||
            hidState == HidConnectionState.UNSUPPORTED ||
            hidState == HidConnectionState.PERMISSION_REQUIRED
        ) {
            return false
        }
        if (hidState == HidConnectionState.ERROR) {
            return true
        }
        return guideHealth == BtIdentityHealth.NEEDS_BT_CYCLE && !canAutoCycleSupported
    }
}
