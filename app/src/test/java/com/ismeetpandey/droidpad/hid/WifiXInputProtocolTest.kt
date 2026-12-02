package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WifiXInputProtocolTest {

    @Test
    fun enums_resolveIdsWithSafeFallbacks() {
        assertEquals(TransportMode.WIFI_XINPUT, TransportMode.fromId("WIFI_XINPUT"))
        assertEquals(TransportMode.BLUETOOTH_HID, TransportMode.fromId("unknown"))
        assertEquals(TransportMode.BLUETOOTH_HID, TransportMode.fromId(null))

        assertEquals(ControlLayout.RACING_WHEEL, ControlLayout.fromId("RACING_WHEEL"))
        assertEquals(ControlLayout.ARCADE_FIGHTER, ControlLayout.fromId("ARCADE_FIGHTER"))
        assertEquals(ControlLayout.PRO_STANDARD, ControlLayout.fromId(null))

        assertEquals(GyroMode.GYRO_AIM, GyroMode.fromId("GYRO_AIM"))
        assertEquals(GyroMode.OFF, GyroMode.fromId("invalid"))
        assertEquals(GyroMode.TILT_STEER, GyroMode.next(GyroMode.OFF))
        assertEquals(GyroMode.GYRO_AIM, GyroMode.next(GyroMode.TILT_STEER))
        assertEquals(GyroMode.OFF, GyroMode.next(GyroMode.GYRO_AIM))
    }

    @Test
    fun mapButtonsAndHatToXusb_mapsFaceShouldersSystemAnd8WayDpad() {
        val mask = (1 shl GamepadButtons.BIT_SOUTH) or
            (1 shl GamepadButtons.BIT_NORTH) or
            (1 shl GamepadButtons.BIT_L1) or
            (1 shl GamepadButtons.BIT_R1) or
            (1 shl GamepadButtons.BIT_SELECT) or
            (1 shl GamepadButtons.BIT_START) or
            (1 shl GamepadButtons.BIT_L3) or
            (1 shl GamepadButtons.BIT_R3) or
            (1 shl GamepadButtons.BIT_HOME) or
            (1 shl GamepadButtons.BIT_L2) or
            (1 shl GamepadButtons.BIT_R2)

        val expectedBase = WifiXInputProtocol.XUSB_A or
            WifiXInputProtocol.XUSB_Y or
            WifiXInputProtocol.XUSB_LB or
            WifiXInputProtocol.XUSB_RB or
            WifiXInputProtocol.XUSB_BACK or
            WifiXInputProtocol.XUSB_START or
            WifiXInputProtocol.XUSB_L3 or
            WifiXInputProtocol.XUSB_R3 or
            WifiXInputProtocol.XUSB_GUIDE

        // Hat 1 = NE (Up + Right)
        val xusbNe = WifiXInputProtocol.mapButtonsAndHatToXusb(mask, 1)
        assertEquals(
            expectedBase or WifiXInputProtocol.XUSB_DPAD_UP or WifiXInputProtocol.XUSB_DPAD_RIGHT,
            xusbNe
        )

        // Hat 5 = SW (Down + Left)
        val xusbSw = WifiXInputProtocol.mapButtonsAndHatToXusb(0, 5)
        assertEquals(WifiXInputProtocol.XUSB_DPAD_DOWN or WifiXInputProtocol.XUSB_DPAD_LEFT, xusbSw)

        // Remaining compass sectors (E=2, SE=3, S=4, W=6, NW=7)
        assertEquals(WifiXInputProtocol.XUSB_DPAD_RIGHT, WifiXInputProtocol.mapButtonsAndHatToXusb(0, 2))
        assertEquals(WifiXInputProtocol.XUSB_DPAD_DOWN or WifiXInputProtocol.XUSB_DPAD_RIGHT, WifiXInputProtocol.mapButtonsAndHatToXusb(0, 3))
        assertEquals(WifiXInputProtocol.XUSB_DPAD_DOWN, WifiXInputProtocol.mapButtonsAndHatToXusb(0, 4))
        assertEquals(WifiXInputProtocol.XUSB_DPAD_LEFT, WifiXInputProtocol.mapButtonsAndHatToXusb(0, 6))
        assertEquals(WifiXInputProtocol.XUSB_DPAD_UP or WifiXInputProtocol.XUSB_DPAD_LEFT, WifiXInputProtocol.mapButtonsAndHatToXusb(0, 7))

        // Neutral hat
        assertEquals(0, WifiXInputProtocol.mapButtonsAndHatToXusb(0, HidDescriptors.HAT_NEUTRAL))
    }

    @Test
    fun encodeInputPacket_packs20ByteLittleEndianWithYInversionAndNanSafety() {
        val state = GamepadState(
            buttonsMask = (1 shl GamepadButtons.BIT_EAST) or (1 shl GamepadButtons.BIT_WEST),
            hatSwitch = 0, // North -> DPAD_UP
            leftX = 1.0f,
            leftY = -1.0f, // Screen up (-1) -> XInput +32767
            rightX = -0.5f,
            rightY = 1.0f, // Screen down (+1) -> XInput -32767
            leftTrigger = 0.5f,
            rightTrigger = 1.0f
        )

        val pkt = WifiXInputProtocol.encodeInputPacket(
            state = state,
            deadzone = 0f,
            seq = 0x01020304L,
            flags = WifiXInputProtocol.FLAG_INPUT
        )

        assertEquals(20, pkt.size)
        assertEquals('D'.code.toByte(), pkt[0])
        assertEquals('P'.code.toByte(), pkt[1])
        assertEquals(2.toByte(), pkt[2])
        assertEquals(0.toByte(), pkt[3])
        // seq u32 LE = 0x01020304
        assertEquals(0x04.toByte(), pkt[4])
        assertEquals(0x03.toByte(), pkt[5])
        assertEquals(0x02.toByte(), pkt[6])
        assertEquals(0x01.toByte(), pkt[7])
        // buttons u16 LE = XUSB_B (0x2000) | XUSB_X (0x4000) | XUSB_DPAD_UP (0x0001) = 0x6001
        val buttons = (pkt[8].toInt() and 0xFF) or ((pkt[9].toInt() and 0xFF) shl 8)
        assertEquals(0x6001, buttons)
        // lx = +32767, ly = +32767 (inverted from -1.0f)
        assertEquals(32767, readInt16Le(pkt, 10))
        assertEquals(32767, readInt16Le(pkt, 12))
        // rx = -16384, ry = -32767 (inverted from +1.0f)
        assertEquals(-16384, readInt16Le(pkt, 14))
        assertEquals(-32767, readInt16Le(pkt, 16))
        // lt = 128, rt = 255
        assertEquals(128, pkt[18].toInt() and 0xFF)
        assertEquals(255, pkt[19].toInt() and 0xFF)

        // NaN & Inf safety
        val nanState = GamepadState(
            leftX = Float.NaN,
            leftY = Float.POSITIVE_INFINITY,
            rightX = Float.NEGATIVE_INFINITY,
            rightY = Float.NaN,
            leftTrigger = Float.NaN,
            rightTrigger = Float.POSITIVE_INFINITY
        )
        val nanPkt = WifiXInputProtocol.encodeInputPacket(nanState, Float.NaN, 1L, WifiXInputProtocol.FLAG_KEEPALIVE)
        assertEquals(WifiXInputProtocol.FLAG_KEEPALIVE.toByte(), nanPkt[3])
        assertEquals(0, readInt16Le(nanPkt, 10))
        assertEquals(0, readInt16Le(nanPkt, 12))
        assertEquals(0, readInt16Le(nanPkt, 14))
        assertEquals(0, readInt16Le(nanPkt, 16))
        assertEquals(0, nanPkt[18].toInt() and 0xFF)
        assertEquals(0, nanPkt[19].toInt() and 0xFF)
    }

    @Test
    fun parseRumblePacket_andParseDiscoveryBeacon_validatePayloads() {
        val rumbleBytes = byteArrayOf(
            'D'.code.toByte(),
            'R'.code.toByte(),
            200.toByte(),
            120.toByte(),
            0x34.toByte(),
            0x12.toByte()
        )
        val rumble = WifiXInputProtocol.parseRumblePacket(rumbleBytes)
        assertNotNull(rumble)
        assertEquals(200, rumble!!.largeMotor)
        assertEquals(120, rumble.smallMotor)
        assertEquals(0x1234, rumble.seq)

        assertNull(WifiXInputProtocol.parseRumblePacket(byteArrayOf('D'.code.toByte(), 'P'.code.toByte(), 0, 0, 0, 0)))
        assertNull(WifiXInputProtocol.parseRumblePacket(byteArrayOf('D'.code.toByte(), 'R'.code.toByte(), 0)))
        assertNull(WifiXInputProtocol.parseRumblePacket(rumbleBytes, length = 5))

        val host = WifiXInputProtocol.parseDiscoveryBeacon("DROIDPAD_XINPUT_V2|DESKTOP-GAMING|41892\n", "192.168.1.42")
        assertNotNull(host)
        assertEquals("DESKTOP-GAMING", host!!.pcName)
        assertEquals("192.168.1.42", host.hostIp)
        assertEquals(41892, host.udpPort)

        assertNull(WifiXInputProtocol.parseDiscoveryBeacon("BAD_BEACON|PC|41892", "192.168.1.42"))
        assertNull(WifiXInputProtocol.parseDiscoveryBeacon("DROIDPAD_XINPUT_V2|PC|99999", "192.168.1.42"))
        assertNull(WifiXInputProtocol.parseDiscoveryBeacon("DROIDPAD_XINPUT_V2| |41892", "192.168.1.42"))
        assertNull(WifiXInputProtocol.parseDiscoveryBeacon("DROIDPAD_XINPUT_V2|PC|41892", "   "))
    }

    private fun readInt16Le(buf: ByteArray, offset: Int): Int {
        val lo = buf[offset].toInt() and 0xFF
        val hi = buf[offset + 1].toInt()
        return (hi shl 8) or lo
    }
}
