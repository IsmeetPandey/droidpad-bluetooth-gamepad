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

enum class BtActionButtonMode {
    PREPARING_HID,
    RETRY_HID,
    TURN_ON_BT,
    CYCLE_BT_FIRST,
    CONNECTED_DISCOVERABLE,
    READY_DISCOVERABLE
}

enum class BtBadgeMode {
    CONNECTED_HOST,
    CONNECTING_HOST,
    READY_TO_PAIR,
    BT_OFF,
    HID_ERROR,
    BROADCAST_NAME_MATCHED,
    BROADCAST_NAME_PENDING,
    IDLE_DEFAULT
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
    @JvmOverloads
    fun shouldPromptBtAlreadyOnConflict(
        transportMode: TransportMode,
        hasPermissions: Boolean,
        hidState: HidConnectionState,
        guideHealth: BtIdentityHealth,
        canAutoCycleSupported: Boolean,
        alreadyPrompted: Boolean,
        wasBtAlreadyOnAtLaunch: Boolean = false
    ): Boolean {
        if (transportMode != TransportMode.BLUETOOTH_HID || !hasPermissions || alreadyPrompted) {
            return false
        }
        if (hidState == HidConnectionState.BT_DISABLED ||
            hidState == HidConnectionState.UNSUPPORTED ||
            hidState == HidConnectionState.PERMISSION_REQUIRED ||
            hidState == HidConnectionState.CONNECTED
        ) {
            return false
        }
        if (wasBtAlreadyOnAtLaunch) {
            return true
        }
        if (hidState == HidConnectionState.ERROR) {
            return true
        }
        return guideHealth == BtIdentityHealth.NEEDS_BT_CYCLE && !canAutoCycleSupported
    }

    /**
     * Resolves the Discoverable/Pair button state cleanly so an already-CONNECTED controller
     * never falls back to "Preparing HID…" even if identity verification is still settling.
     */
    fun resolveDiscoverableButtonMode(
        transportMode: TransportMode,
        hidState: HidConnectionState?,
        guideHealth: BtIdentityHealth
    ): BtActionButtonMode {
        if (hidState == HidConnectionState.CONNECTED &&
            transportMode == TransportMode.BLUETOOTH_HID
        ) {
            return BtActionButtonMode.CONNECTED_DISCOVERABLE
        }
        if (hidState == HidConnectionState.BT_DISABLED ||
            guideHealth == BtIdentityHealth.BT_OFF ||
            guideHealth == BtIdentityHealth.AWAITING_BT_ON
        ) {
            return BtActionButtonMode.TURN_ON_BT
        }
        if (hidState == HidConnectionState.ERROR &&
            transportMode == TransportMode.BLUETOOTH_HID
        ) {
            return BtActionButtonMode.RETRY_HID
        }
        if (guideHealth == BtIdentityHealth.NEEDS_BT_CYCLE) {
            return BtActionButtonMode.CYCLE_BT_FIRST
        }
        val readyForPairing = transportMode == TransportMode.BLUETOOTH_HID &&
            (hidState == HidConnectionState.READY || hidState == HidConnectionState.CONNECTING) &&
            guideHealth != BtIdentityHealth.APPLYING
        return if (readyForPairing) {
            BtActionButtonMode.READY_DISCOVERABLE
        } else {
            BtActionButtonMode.PREPARING_HID
        }
    }

    /**
     * Resolves the Broadcast / Identity status line so an active connection displays
     * the connected host name rather than "Ready to Pair as Controller".
     */
    fun resolveBroadcastBadgeMode(
        hidState: HidConnectionState,
        guideHealth: BtIdentityHealth,
        isNameSpoofed: Boolean,
        adapterName: String?
    ): BtBadgeMode = when {
        hidState == HidConnectionState.BT_DISABLED ||
            guideHealth == BtIdentityHealth.BT_OFF -> BtBadgeMode.BT_OFF
        hidState == HidConnectionState.ERROR -> BtBadgeMode.HID_ERROR
        hidState == HidConnectionState.CONNECTED -> BtBadgeMode.CONNECTED_HOST
        hidState == HidConnectionState.CONNECTING -> BtBadgeMode.CONNECTING_HOST
        guideHealth == BtIdentityHealth.VERIFIED_CONTROLLER -> BtBadgeMode.READY_TO_PAIR
        isNameSpoofed && !adapterName.isNullOrBlank() -> BtBadgeMode.BROADCAST_NAME_MATCHED
        !adapterName.isNullOrBlank() -> BtBadgeMode.BROADCAST_NAME_PENDING
        else -> BtBadgeMode.IDLE_DEFAULT
    }
}
