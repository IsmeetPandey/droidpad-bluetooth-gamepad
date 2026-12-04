package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class HidReportEncoderTest {

    @Test
    fun emptyReport_hasNeutralHatAndZeroedButtonsAxesAndTriggers() {
        val expected = byteArrayOf(0, 0, 8, 0, 0, 0, 0, 0, 0)
        assertArrayEquals(expected, HidReportEncoder.emptyReport())
        assertArrayEquals(expected, HidReportEncoder.encode(GamepadState()))
    }

    @Test
    fun encode_packs16DigitalButtonsAcrossFirstTwoBytesLittleEndian() {
        val mask = (1 shl GamepadButtons.BIT_SOUTH) or
            (1 shl GamepadButtons.BIT_R1) or
            (1 shl GamepadButtons.BIT_START) or
            (1 shl GamepadButtons.BIT_HOME)
        val report = HidReportEncoder.encode(GamepadState(buttonsMask = mask))

        assertEquals(9, report.size)
        assertEquals((0x01 or 0x20).toByte(), report[0]) // bits 0 and 5
        assertEquals((0x02 or 0x10).toByte(), report[1]) // bits 9 (1) and 12 (4)
    }

    @Test
    fun encode_packsHatSwitchIntoLowerNibbleOfByte2() {
        for (hat in 0..8) {
            val report = HidReportEncoder.encode(GamepadState(hatSwitch = hat))
            assertEquals(hat, report[2].toInt() and 0x0F)
        }
        val clamped = HidReportEncoder.encode(GamepadState(hatSwitch = 99))
        assertEquals(HidDescriptors.HAT_NEUTRAL, clamped[2].toInt() and 0x0F)
    }

    @Test
    fun encode_packsSignedAxesAndMirrorsRightYToChromiumRxWithZeroRestPadding() {
        val state = GamepadState(
            leftX = -1f,
            leftY = 1f,
            rightX = 0.5f,
            rightY = -0.5f,
            leftTrigger = 1.0f,
            rightTrigger = 0.5f
        )
        val report = HidReportEncoder.encode(state, deadzone = 0f)

        assertEquals((-127).toByte(), report[3])
        assertEquals(127.toByte(), report[4])
        assertEquals(64.toByte(), report[5])
        assertEquals((-64).toByte(), report[6]) // Rz (DirectInput / winmm Right Stick Y)
        assertEquals((-64).toByte(), report[7]) // Rx (Chromium RawInput axes[3] Right Stick Y)
        assertEquals(0.toByte(), report[8])     // Const zero padding
    }

    @Test
    fun encode_appliesDeadzoneToBothSticks() {
        val state = GamepadState(leftX = 0.1f, leftY = -0.1f, rightX = 0.1f, rightY = 0.1f)
        val report = HidReportEncoder.encode(state, deadzone = 0.2f)
        assertEquals(0.toByte(), report[3])
        assertEquals(0.toByte(), report[4])
        assertEquals(0.toByte(), report[5])
        assertEquals(0.toByte(), report[6])
    }

    @Test
    fun encodeInto_matchesEncodeAndSanitizesNanAndInfiniteInputs() {
        val buffer = ByteArray(HidDescriptors.REPORT_BYTE_LENGTH)
        val normalState = GamepadState(
            buttonsMask = 0x105,
            hatSwitch = 3,
            leftX = 0.6f,
            leftY = -0.4f,
            rightX = -0.8f,
            rightY = 0.2f,
            leftTrigger = 0.75f,
            rightTrigger = 0.25f
        )
        HidReportEncoder.encodeInto(normalState, deadzone = 0.15f, dest = buffer)
        assertArrayEquals(HidReportEncoder.encode(normalState, deadzone = 0.15f), buffer)

        val nanState = GamepadState(
            leftX = Float.NaN,
            leftY = 0.5f,
            rightX = Float.POSITIVE_INFINITY,
            rightY = Float.NEGATIVE_INFINITY,
            leftTrigger = Float.NaN,
            rightTrigger = Float.POSITIVE_INFINITY
        )
        HidReportEncoder.encodeInto(nanState, deadzone = Float.NaN, dest = buffer)
        assertArrayEquals(HidReportEncoder.emptyReport(), buffer)
    }
}
