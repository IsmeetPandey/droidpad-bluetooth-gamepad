package com.ismeetpandey.droidpad.hid

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Host discovered on the local Wi-Fi subnet via UDP broadcast beacon on port [WifiXInputProtocol.DISCOVERY_PORT].
 */
data class DiscoveredHost(
    val pcName: String,
    val hostIp: String,
    val udpPort: Int
)

/**
 * Bidirectional Xbox 360 haptic motor feedback & ack packet (`DR` 6 bytes LE).
 */
data class RumbleFeedback(
    val largeMotor: Int,
    val smallMotor: Int,
    val seq: Int
)

/**
 * Pure Kotlin encoder/decoder for the DroidPad v2.0 Same-Wi-Fi Xbox 360 XInput UDP wire protocol.
 */
object WifiXInputProtocol {
    const val DISCOVERY_PORT = 41891
    const val DEFAULT_DATA_PORT = 41892
    const val PACKET_VERSION = 2
    const val INPUT_PACKET_BYTES = 20
    const val RUMBLE_PACKET_BYTES = 6

    const val FLAG_INPUT = 0
    const val FLAG_KEEPALIVE = 1
    const val FLAG_DISCONNECT = 2

    const val DISCOVER_PROBE = "DROIDPAD_DISCOVER_V2"
    const val BEACON_PREFIX = "DROIDPAD_XINPUT_V2"

    // XUSB_GAMEPAD bitmasks (Xbox 360 virtual controller)
    const val XUSB_DPAD_UP = 0x0001
    const val XUSB_DPAD_DOWN = 0x0002
    const val XUSB_DPAD_LEFT = 0x0004
    const val XUSB_DPAD_RIGHT = 0x0008
    const val XUSB_START = 0x0010
    const val XUSB_BACK = 0x0020
    const val XUSB_L3 = 0x0040
    const val XUSB_R3 = 0x0080
    const val XUSB_LB = 0x0100
    const val XUSB_RB = 0x0200
    const val XUSB_GUIDE = 0x0400
    const val XUSB_A = 0x1000
    const val XUSB_B = 0x2000
    const val XUSB_X = 0x4000
    const val XUSB_Y = 0x8000

    fun mapButtonsAndHatToXusb(buttonsMask: Int, hatSwitch: Int): Int {
        var xusb = 0
        if ((buttonsMask and (1 shl GamepadButtons.BIT_SOUTH)) != 0) xusb = xusb or XUSB_A
        if ((buttonsMask and (1 shl GamepadButtons.BIT_EAST)) != 0) xusb = xusb or XUSB_B
        if ((buttonsMask and (1 shl GamepadButtons.BIT_WEST)) != 0) xusb = xusb or XUSB_X
        if ((buttonsMask and (1 shl GamepadButtons.BIT_NORTH)) != 0) xusb = xusb or XUSB_Y
        if ((buttonsMask and (1 shl GamepadButtons.BIT_L1)) != 0) xusb = xusb or XUSB_LB
        if ((buttonsMask and (1 shl GamepadButtons.BIT_R1)) != 0) xusb = xusb or XUSB_RB
        if ((buttonsMask and (1 shl GamepadButtons.BIT_SELECT)) != 0) xusb = xusb or XUSB_BACK
        if ((buttonsMask and (1 shl GamepadButtons.BIT_START)) != 0) xusb = xusb or XUSB_START
        if ((buttonsMask and (1 shl GamepadButtons.BIT_L3)) != 0) xusb = xusb or XUSB_L3
        if ((buttonsMask and (1 shl GamepadButtons.BIT_R3)) != 0) xusb = xusb or XUSB_R3
        if ((buttonsMask and (1 shl GamepadButtons.BIT_HOME)) != 0) xusb = xusb or XUSB_GUIDE

        xusb = xusb or when (hatSwitch) {
            0 -> XUSB_DPAD_UP
            1 -> XUSB_DPAD_UP or XUSB_DPAD_RIGHT
            2 -> XUSB_DPAD_RIGHT
            3 -> XUSB_DPAD_DOWN or XUSB_DPAD_RIGHT
            4 -> XUSB_DPAD_DOWN
            5 -> XUSB_DPAD_DOWN or XUSB_DPAD_LEFT
            6 -> XUSB_DPAD_LEFT
            7 -> XUSB_DPAD_UP or XUSB_DPAD_LEFT
            else -> 0
        }
        return xusb
    }

    /** Maps a normalized axis value in `-1f..1f` symmetrically to a signed 16-bit XInput axis (`-32767..32767`). */
    fun floatAxisToInt16(value: Float, invert: Boolean = false): Short {
        if (!value.isFinite()) return 0
        val clamped = value.coerceIn(-1f, 1f)
        val oriented = if (invert) -clamped else clamped
        val magnitude = (abs(oriented) * 32767f).roundToInt().coerceIn(0, 32767)
        val signed = if (oriented < 0f) -magnitude else magnitude
        return signed.toShort()
    }

    fun encodeInputPacket(
        state: GamepadState,
        deadzone: Float,
        seq: Long,
        flags: Int = FLAG_INPUT
    ): ByteArray = ByteArray(INPUT_PACKET_BYTES).also {
        encodeInputPacketInto(state, deadzone, seq, flags, it)
    }

    fun encodeInputPacketInto(
        state: GamepadState,
        deadzone: Float,
        seq: Long,
        flags: Int,
        dest: ByteArray
    ) {
        require(dest.size >= INPUT_PACKET_BYTES) {
            "Destination buffer must be at least $INPUT_PACKET_BYTES bytes"
        }
        dest[0] = 'D'.code.toByte()
        dest[1] = 'P'.code.toByte()
        dest[2] = PACKET_VERSION.toByte()
        dest[3] = (flags and 0xFF).toByte()

        // seq u32 LE
        dest[4] = (seq and 0xFF).toByte()
        dest[5] = ((seq shr 8) and 0xFF).toByte()
        dest[6] = ((seq shr 16) and 0xFF).toByte()
        dest[7] = ((seq shr 24) and 0xFF).toByte()

        val xusbButtons = mapButtonsAndHatToXusb(state.buttonsMask, state.hatSwitch)
        dest[8] = (xusbButtons and 0xFF).toByte()
        dest[9] = ((xusbButtons shr 8) and 0xFF).toByte()

        val (lx, ly) = applyDeadzoneSafe(state.leftX, state.leftY, deadzone)
        val (rx, ry) = applyDeadzoneSafe(state.rightX, state.rightY, deadzone)

        writeInt16Le(dest, 10, floatAxisToInt16(lx, invert = false))
        writeInt16Le(dest, 12, floatAxisToInt16(ly, invert = true))
        writeInt16Le(dest, 14, floatAxisToInt16(rx, invert = false))
        writeInt16Le(dest, 16, floatAxisToInt16(ry, invert = true))

        dest[18] = InputMath.floatTriggerToUnsignedByte(state.leftTrigger)
        dest[19] = InputMath.floatTriggerToUnsignedByte(state.rightTrigger)
    }

    fun parseRumblePacket(bytes: ByteArray, length: Int = bytes.size): RumbleFeedback? {
        if (length < RUMBLE_PACKET_BYTES || bytes.size < RUMBLE_PACKET_BYTES) return null
        if (bytes[0] != 'D'.code.toByte() || bytes[1] != 'R'.code.toByte()) return null
        val large = bytes[2].toInt() and 0xFF
        val small = bytes[3].toInt() and 0xFF
        val seq = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8)
        return RumbleFeedback(largeMotor = large, smallMotor = small, seq = seq)
    }

    fun parseDiscoveryBeacon(payload: String, senderIp: String): DiscoveredHost? {
        val trimmedIp = senderIp.trim()
        if (trimmedIp.isEmpty()) return null
        val parts = payload.trim().split('|')
        if (parts.size < 3) return null
        if (parts[0] != BEACON_PREFIX) return null
        val pcName = parts[1].trim()
        if (pcName.isEmpty()) return null
        val port = parts[2].trim().toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        return DiscoveredHost(pcName = pcName, hostIp = trimmedIp, udpPort = port)
    }

    private fun applyDeadzoneSafe(rawX: Float, rawY: Float, deadzone: Float): Pair<Float, Float> {
        if (!rawX.isFinite() || !rawY.isFinite()) return 0f to 0f
        val dz = if (deadzone.isFinite()) deadzone.coerceIn(0f, 0.9f) else 0f
        if (dz <= 0f) return rawX.coerceIn(-1f, 1f) to rawY.coerceIn(-1f, 1f)
        val mag = hypot(rawX.toDouble(), rawY.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= dz || mag <= 1e-6f) return 0f to 0f
        return InputMath.applyRadialDeadzone(rawX, rawY, dz)
    }

    private fun writeInt16Le(dest: ByteArray, offset: Int, value: Short) {
        val raw = value.toInt()
        dest[offset] = (raw and 0xFF).toByte()
        dest[offset + 1] = ((raw shr 8) and 0xFF).toByte()
    }
}
