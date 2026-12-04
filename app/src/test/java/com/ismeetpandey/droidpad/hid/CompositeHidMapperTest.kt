package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositeHidMapperTest {

    @Test
    fun pcKeyboardMouseModeMapsWasdSprintMouseAimAndClicksWithoutPcCompanion() {
        val mapper = CompositeHidMapper()
        val kbd = ByteArray(HidDescriptors.KEYBOARD_REPORT_BYTE_LENGTH)
        val mouse = ByteArray(HidDescriptors.MOUSE_REPORT_BYTE_LENGTH)
        val consumer = ByteArray(HidDescriptors.CONSUMER_REPORT_BYTE_LENGTH)

        val state = GamepadState(
            buttonsMask = (1 shl GamepadButtons.BIT_L3) or
                (1 shl GamepadButtons.BIT_SOUTH) or
                (1 shl GamepadButtons.BIT_L2) or
                (1 shl GamepadButtons.BIT_R2),
            leftX = -0.8f,
            leftY = -0.8f,
            rightX = 0.7f,
            rightY = -0.5f,
            leftTrigger = 1f,
            rightTrigger = 1f
        )

        mapper.encode(
            mode = HidInputMode.PC_KEYBOARD_MOUSE,
            state = state,
            deadzone = 0.12f,
            allowScrollTick = true,
            outKeyboard = kbd,
            outMouse = mouse,
            outConsumer = consumer
        )

        // Left Shift modifier (L3) = bit 1 (0x02)
        assertEquals(0x02.toByte(), kbd[0])
        val keys = kbd.slice(2 until 8).map { it.toInt() and 0xFF }
        assertTrue("Expected W (0x1A) in keys=$keys", 0x1A in keys)
        assertTrue("Expected A (0x04) in keys=$keys", 0x04 in keys)
        assertTrue("Expected Space (0x2C) in keys=$keys", 0x2C in keys)

        // Mouse buttons: Right Click (bit 1 = L2) + Left Click (bit 0 = R2) = 0x03
        assertEquals(0x03.toByte(), mouse[0])
        assertTrue("Expected positive mouse dx, got ${mouse[1]}", mouse[1] > 0)
        assertTrue("Expected negative mouse dy, got ${mouse[2]}", mouse[2] < 0)
    }

    @Test
    fun desktopMediaModeMapsMouseClicksScrollWheelPlayPauseAndVolume() {
        val mapper = CompositeHidMapper()
        val kbd = ByteArray(HidDescriptors.KEYBOARD_REPORT_BYTE_LENGTH)
        val mouse = ByteArray(HidDescriptors.MOUSE_REPORT_BYTE_LENGTH)
        val consumer = ByteArray(HidDescriptors.CONSUMER_REPORT_BYTE_LENGTH)

        val state = GamepadState(
            buttonsMask = (1 shl GamepadButtons.BIT_SOUTH) or
                (1 shl GamepadButtons.BIT_R1) or
                (1 shl GamepadButtons.BIT_WEST) or
                (1 shl GamepadButtons.BIT_R2),
            rightX = 0.5f,
            rightY = 0f,
            rightTrigger = 1f
        )

        mapper.encode(
            mode = HidInputMode.DESKTOP_MEDIA,
            state = state,
            deadzone = 0.12f,
            allowScrollTick = true,
            outKeyboard = kbd,
            outMouse = mouse,
            outConsumer = consumer
        )

        assertEquals(0x01.toByte(), mouse[0]) // A = Left click
        assertTrue("Expected positive mouse dx", mouse[1] > 0)
        assertEquals((-1).toByte(), mouse[3]) // R1 = Scroll down (-1)
        // Consumer usage (Play/Pause = 0x00CD beats or Vol+ = 0x00E9 -> check encoded usage != 0)
        val usage = (consumer[0].toInt() and 0xFF) or ((consumer[1].toInt() and 0xFF) shl 8)
        assertEquals(0x00CD, usage)
    }
}
