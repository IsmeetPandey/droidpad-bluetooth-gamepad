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
        val namesMatch = !readBackName.isNullOrBlank() && readBackName == expectedName
        if (!success || !namesMatch) {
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
            } else {
                health = BtIdentityHealth.BT_OFF
                cycleOffObserved = false
            }
            return health
        }

        val matches = !newName.isNullOrBlank() && newName == expectedName
        if (!matches) {
            if (health != BtIdentityHealth.OEM_RENAME_BLOCKED) {
                health = BtIdentityHealth.NEEDS_BT_CYCLE
            }
            cycleOffObserved = false
            capturePendingAddress(activeOrLastAddress)
            return health
        }

        // Preserve NEEDS_BT_CYCLE when setName() echoes the expected name while BT stays ON.
        if (health == BtIdentityHealth.OEM_RENAME_BLOCKED) {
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
            } else {
                health = BtIdentityHealth.BT_OFF
                cycleOffObserved = false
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
                } else {
                    health = BtIdentityHealth.APPLYING
                }
            }
            BtIdentityHealth.VERIFIED_CONTROLLER -> {
                if (!namesMatch && !observedName.isNullOrBlank()) {
                    health = BtIdentityHealth.NEEDS_BT_CYCLE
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
