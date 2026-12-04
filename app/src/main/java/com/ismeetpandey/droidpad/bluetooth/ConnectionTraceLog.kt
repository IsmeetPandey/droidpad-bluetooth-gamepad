package com.ismeetpandey.droidpad.bluetooth

import com.ismeetpandey.droidpad.hid.TransportMode

/**
 * Bounded, thread-safe connection trace ring buffer allowing users and testers
 * to inspect and copy live Bluetooth HID / Wi-Fi state transitions in one tap.
 */
class ConnectionTraceLog(private val maxEntries: Int = 40) {

    private val lock = Any()
    private val entries = ArrayDeque<String>(maxEntries)

    fun record(tag: String, message: String, elapsedMs: Long) {
        val line = "[+${elapsedMs}ms] $tag: $message"
        synchronized(lock) {
            if (entries.size >= maxEntries) {
                entries.removeFirst()
            }
            entries.addLast(line)
        }
    }

    fun snapshot(): List<String> = synchronized(lock) {
        entries.toList()
    }

    fun formatReport(
        versionName: String,
        sdkInt: Int,
        transportMode: TransportMode,
        hidState: HidConnectionState,
        identityHealth: BtIdentityHealth,
        adapterName: String?,
        bondedCount: Int,
        nullQos: Boolean,
        lastError: String?
    ): String = buildString {
        appendLine("DroidPad Diagnostics v$versionName (SDK $sdkInt)")
        appendLine(
            "Mode=${transportMode.name} | HID=${hidState.name} | Identity=${identityHealth.name}"
        )
        appendLine(
            "Adapter=${adapterName ?: "unknown"} | Bonded=$bondedCount | outQosNull=$nullQos"
        )
        if (!lastError.isNullOrBlank()) {
            appendLine("Error=$lastError")
        }
        appendLine("--- Events (newest last) ---")
        val lines = snapshot()
        if (lines.isEmpty()) {
            appendLine("(no events yet)")
        } else {
            for (line in lines) {
                appendLine(line)
            }
        }
    }.trimEnd()
}
