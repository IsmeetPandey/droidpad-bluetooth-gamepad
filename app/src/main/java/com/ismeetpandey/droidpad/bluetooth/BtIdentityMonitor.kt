package com.ismeetpandey.droidpad.bluetooth

/**
 * Health states for Bluetooth controller identity spoofing and radio cycle recovery.
 */
enum class BtIdentityHealth {
    DISABLED,
    BT_OFF,
    AWAITING_BT_ON,
    APPLYING,
    NEEDS_BT_CYCLE,
    OEM_RENAME_BLOCKED,
    VERIFIED_CONTROLLER
}

/**
 * Pure Kotlin monitor tracking Bluetooth adapter identity spoofing health,
 * OFF->ON radio cycle transitions, and pending host auto-reconnect targets.
 */
class BtIdentityMonitor {

    var health: BtIdentityHealth = BtIdentityHealth.DISABLED
        private set

    var cycleOffObserved: Boolean = false
        private set

    var startupCycleGraceActive: Boolean = false
        private set

    var pendingReconnectAddress: String? = null
        private set

    fun onRenameAttempt(
        expectedName: String,
        readBackName: String?,
        success: Boolean,
        wasRadioAlreadyOn: Boolean,
        activeOrLastAddress: String?,
        verifiedNamesMatch: Boolean
    ): BtIdentityHealth {
        if (!success) {
            health = BtIdentityHealth.OEM_RENAME_BLOCKED
            cycleOffObserved = false
            startupCycleGraceActive = false
            capturePendingAddress(activeOrLastAddress)
            return health
        }

        val namesMatch = !readBackName.isNullOrBlank() && readBackName == expectedName
        if (!namesMatch) {
            // Async setName() grace: wait for ACTION_LOCAL_NAME_CHANGED or 1200ms verification timeout
            // before concluding OEM_RENAME_BLOCKED, preserving cycleOffObserved if mid-cycle.
            health = BtIdentityHealth.APPLYING
            startupCycleGraceActive = true
            capturePendingAddress(activeOrLastAddress)
            return health
        }

        if (verifiedNamesMatch) {
            health = BtIdentityHealth.VERIFIED_CONTROLLER
            cycleOffObserved = false
            startupCycleGraceActive = false
            return health
        }

        if (cycleOffObserved || !wasRadioAlreadyOn) {
            health = BtIdentityHealth.APPLYING
            startupCycleGraceActive = true
            return health
        }

        health = BtIdentityHealth.NEEDS_BT_CYCLE
        startupCycleGraceActive = false
        capturePendingAddress(activeOrLastAddress)
        return health
    }

    fun verifyPendingRenameTimeout(
        observedName: String?,
        expectedName: String,
        verifiedNamesMatch: Boolean,
        wasRadioAlreadyOn: Boolean,
        activeOrLastAddress: String?
    ): BtIdentityHealth {
        startupCycleGraceActive = false
        if (health != BtIdentityHealth.APPLYING) {
            return health
        }
        val namesMatch = !observedName.isNullOrBlank() && observedName == expectedName
        if (!namesMatch) {
            health = BtIdentityHealth.OEM_RENAME_BLOCKED
            cycleOffObserved = false
            capturePendingAddress(activeOrLastAddress)
            return health
        }
        if (verifiedNamesMatch) {
            health = BtIdentityHealth.VERIFIED_CONTROLLER
            cycleOffObserved = false
            return health
        }
        if (cycleOffObserved || !wasRadioAlreadyOn) {
            health = BtIdentityHealth.APPLYING
            return health
        }
        health = BtIdentityHealth.NEEDS_BT_CYCLE
        capturePendingAddress(activeOrLastAddress)
        return health
    }

    fun onLocalNameChanged(
        newName: String?,
        expectedName: String,
        btEnabled: Boolean,
        activeOrLastAddress: String?
    ): BtIdentityHealth {
        if (health == BtIdentityHealth.DISABLED) {
            return health
        }

        if (!btEnabled) {
            if (health == BtIdentityHealth.NEEDS_BT_CYCLE ||
                health == BtIdentityHealth.OEM_RENAME_BLOCKED ||
                health == BtIdentityHealth.AWAITING_BT_ON
            ) {
                health = BtIdentityHealth.AWAITING_BT_ON
                cycleOffObserved = true
                startupCycleGraceActive = true
            } else {
                health = BtIdentityHealth.BT_OFF
                cycleOffObserved = false
                startupCycleGraceActive = false
            }
            return health
        }

        val matches = !newName.isNullOrBlank() && newName == expectedName
        if (!matches) {
            // Preserve cycleOffObserved and APPLYING when startup/recovery ACTION_LOCAL_NAME_CHANGED
            // emits the old phone name during an active OFF->ON cycle or pending async setName().
            if ((cycleOffObserved || startupCycleGraceActive) &&
                (health == BtIdentityHealth.APPLYING || health == BtIdentityHealth.AWAITING_BT_ON)
            ) {
                health = BtIdentityHealth.APPLYING
                capturePendingAddress(activeOrLastAddress)
                return health
            }
            if (health != BtIdentityHealth.OEM_RENAME_BLOCKED) {
                health = BtIdentityHealth.NEEDS_BT_CYCLE
            }
            cycleOffObserved = false
            startupCycleGraceActive = false
            capturePendingAddress(activeOrLastAddress)
            return health
        }

        // Preserve NEEDS_BT_CYCLE when setName() echoes the expected name while BT stays ON.
        if (health == BtIdentityHealth.NEEDS_BT_CYCLE) {
            return health
        }
        // Preserve cycleOffObserved and keep APPLYING until onEnvironmentUpdated(..., isAppRegistered = true)
        // promotes to VERIFIED_CONTROLLER.
        if (health != BtIdentityHealth.VERIFIED_CONTROLLER) {
            health = BtIdentityHealth.APPLYING
        }
        return health
    }

    fun onEnvironmentUpdated(
        btEnabled: Boolean,
        hasPermission: Boolean,
        isBluetoothMode: Boolean,
        spoofEnabled: Boolean,
        expectedName: String,
        observedName: String?,
        isAppRegistered: Boolean
    ): BtIdentityHealth {
        if (!isBluetoothMode || !spoofEnabled || !hasPermission) {
            health = BtIdentityHealth.DISABLED
            cycleOffObserved = false
            startupCycleGraceActive = false
            pendingReconnectAddress = null
            return health
        }

        if (!btEnabled) {
            if (health == BtIdentityHealth.NEEDS_BT_CYCLE ||
                health == BtIdentityHealth.OEM_RENAME_BLOCKED ||
                health == BtIdentityHealth.AWAITING_BT_ON
            ) {
                health = BtIdentityHealth.AWAITING_BT_ON
                cycleOffObserved = true
                startupCycleGraceActive = true
            } else {
                health = BtIdentityHealth.BT_OFF
                cycleOffObserved = false
                startupCycleGraceActive = false
            }
            return health
        }

        val namesMatch = !observedName.isNullOrBlank() && observedName == expectedName

        when (health) {
            BtIdentityHealth.OEM_RENAME_BLOCKED -> {
                if (namesMatch) {
                    if (isAppRegistered) {
                        health = BtIdentityHealth.VERIFIED_CONTROLLER
                        cycleOffObserved = false
                        startupCycleGraceActive = false
                    } else {
                        health = BtIdentityHealth.APPLYING
                    }
                }
            }
            BtIdentityHealth.NEEDS_BT_CYCLE -> {
                // Remain NEEDS_BT_CYCLE until an OFF->ON cycle or verified rename occurs.
            }
            BtIdentityHealth.AWAITING_BT_ON -> {
                if (namesMatch && isAppRegistered) {
                    health = BtIdentityHealth.VERIFIED_CONTROLLER
                    cycleOffObserved = false
                    startupCycleGraceActive = false
                } else {
                    health = BtIdentityHealth.APPLYING
                    startupCycleGraceActive = true
                }
            }
            BtIdentityHealth.VERIFIED_CONTROLLER -> {
                if (!namesMatch && !observedName.isNullOrBlank()) {
                    health = BtIdentityHealth.NEEDS_BT_CYCLE
                    cycleOffObserved = false
                    startupCycleGraceActive = false
                } else if (!isAppRegistered) {
                    health = BtIdentityHealth.APPLYING
                }
            }
            BtIdentityHealth.DISABLED,
            BtIdentityHealth.BT_OFF,
            BtIdentityHealth.APPLYING -> {
                if (namesMatch) {
                    if (isAppRegistered) {
                        health = BtIdentityHealth.VERIFIED_CONTROLLER
                        cycleOffObserved = false
                        startupCycleGraceActive = false
                    } else {
                        health = BtIdentityHealth.APPLYING
                    }
                } else {
                    health = BtIdentityHealth.APPLYING
                }
            }
        }
        return health
    }

    fun consumePendingReconnectIfReady(isReady: Boolean): String? {
        if (!isReady || health != BtIdentityHealth.VERIFIED_CONTROLLER) return null
        val addr = pendingReconnectAddress
        pendingReconnectAddress = null
        return addr
    }

    private fun capturePendingAddress(address: String?) {
        if (!address.isNullOrBlank()) {
            pendingReconnectAddress = address
        }
    }
}
