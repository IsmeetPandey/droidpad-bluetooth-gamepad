package com.ismeetpandey.droidpad.hid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HidDescriptorsTest {

    @Test
    fun descriptor_startsWithGamepadApplicationCollectionAndReportId1() {
        val d = HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR
        assertTrue(d.size > 20)
        assertEquals(0x05.toByte(), d[0])
        assertEquals(0x01.toByte(), d[1])
        assertEquals(0x09.toByte(), d[2])
        assertEquals(0x05.toByte(), d[3])
        assertEquals(0xA1.toByte(), d[4])
        assertEquals(0x01.toByte(), d[5])
        assertEquals(0x85.toByte(), d[6])
        assertEquals(0x01.toByte(), d[7])
        assertEquals(0xC0.toByte(), d.last())
    }

    @Test
    fun descriptor_declaresCompositeReportIdsWithByteAlignedLengths() {
        val d = HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR
        var reportSize = 0
        var reportCount = 0
        var currentReportId = 0
        val inputBitsByReportId = mutableMapOf<Int, Int>()
        val outputBitsByReportId = mutableMapOf<Int, Int>()
        var i = 0
        while (i < d.size) {
            val prefix = d[i].toInt() and 0xFF
            val sizeCode = prefix and 0x03
            val dataLen = if (sizeCode == 3) 4 else sizeCode
            val type = (prefix shr 2) and 0x03
            val tag = (prefix shr 4) and 0x0F

            var value = 0
            for (b in 0 until dataLen) {
                value = value or ((d[i + 1 + b].toInt() and 0xFF) shl (8 * b))
            }

            if (type == 1 && tag == 8) currentReportId = value // Report ID
            if (type == 1 && tag == 7) reportSize = value      // Report Size
            if (type == 1 && tag == 9) reportCount = value     // Report Count
            if (type == 0 && tag == 8) {                       // Input
                inputBitsByReportId[currentReportId] = (inputBitsByReportId[currentReportId] ?: 0) + reportSize * reportCount
            }
            if (type == 0 && tag == 9) {                       // Output
                outputBitsByReportId[currentReportId] = (outputBitsByReportId[currentReportId] ?: 0) + reportSize * reportCount
            }

            i += 1 + dataLen
        }
        assertEquals(80, inputBitsByReportId[HidDescriptors.REPORT_ID_GAMEPAD])
        assertEquals(64, inputBitsByReportId[HidDescriptors.REPORT_ID_KEYBOARD])
        assertEquals(8, outputBitsByReportId[HidDescriptors.REPORT_ID_KEYBOARD])
        assertEquals(32, inputBitsByReportId[HidDescriptors.REPORT_ID_MOUSE])
        assertEquals(16, inputBitsByReportId[HidDescriptors.REPORT_ID_CONSUMER])
        assertEquals(HidDescriptors.REPORT_BYTE_LENGTH * 8, inputBitsByReportId[HidDescriptors.REPORT_ID_GAMEPAD])
    }

    @Test
    fun descriptor_usesUnsigned0To254AxesCenteredAt127WithMatchingPhysicalBounds() {
        val d = HidDescriptors.GAMEPAD_REPORT_DESCRIPTOR
        var currentReportId = 0
        var usagePage = 0
        var logicalMin = 0
        var logicalMax = 0
        var physicalMin = 0
        var physicalMax = 0
        var hasCenteredRightStickY = false
        var hasChromiumRightStickY = false
        var hasBrakeTrigger = false
        var hasAcceleratorTrigger = false
        var hasUnipolarDataInput = false
        var analogDataFound = false
        var i = 0
        while (i < d.size) {
            val prefix = d[i].toInt() and 0xFF
            val sizeCode = prefix and 0x03
            val dataLen = if (sizeCode == 3) 4 else sizeCode
            val type = (prefix shr 2) and 0x03
            val tag = (prefix shr 4) and 0x0F

            var value = 0
            for (b in 0 until dataLen) {
                value = value or ((d[i + 1 + b].toInt() and 0xFF) shl (8 * b))
            }
            val signedValue = when (dataLen) {
                1 -> value.toByte().toInt()
                2 -> value.toShort().toInt()
                else -> value
            }

            if (type == 1 && tag == 0) usagePage = value            // Usage Page
            if (type == 1 && tag == 8) currentReportId = value      // Report ID
            if (type == 1 && tag == 1) logicalMin = signedValue     // Logical Minimum
            if (type == 1 && tag == 2) logicalMax = signedValue     // Logical Maximum
            if (type == 1 && tag == 3) physicalMin = signedValue    // Physical Minimum
            if (type == 1 && tag == 4) physicalMax = signedValue    // Physical Maximum
            if (currentReportId == HidDescriptors.REPORT_ID_GAMEPAD) {
                if (type == 2 && tag == 0 && usagePage == 0x01 && value == 0x35) hasCenteredRightStickY = true
                if (type == 2 && tag == 0 && usagePage == 0x01 && value == 0x33) hasChromiumRightStickY = true
                if (type == 2 && tag == 0 && usagePage == 0x02 && value == 0xC5) hasBrakeTrigger = true
                if (type == 2 && tag == 0 && usagePage == 0x02 && value == 0xC4) hasAcceleratorTrigger = true
                if (type == 0 && tag == 8 && (value and 0x01) == 0) { // Input Data
                    if (usagePage == 0x01 && logicalMin == 0 && logicalMax == 255) {
                        hasUnipolarDataInput = true
                    }
                    if (usagePage == 0x01 && (hasCenteredRightStickY || hasChromiumRightStickY)) {
                        analogDataFound = true
                        assertEquals("Analog axes must use LogicalMin=0", 0, logicalMin)
                        assertEquals("Analog axes must use LogicalMax=254", 254, logicalMax)
                        assertEquals("Analog axes must use PhysicalMin=0", 0, physicalMin)
                        assertEquals("Analog axes must use PhysicalMax=254", 254, physicalMax)
                    }
                }
            }
            i += 1 + dataLen
        }
        assertTrue("Expected Right Stick Y (Rz)", hasCenteredRightStickY)
        assertTrue("Expected Right Stick Y (Rx for Chromium axes[3])", hasChromiumRightStickY)
        assertTrue("Expected Simulation Brake (L2) trigger", hasBrakeTrigger)
        assertTrue("Expected Simulation Accelerator (R2) trigger", hasAcceleratorTrigger)
        assertTrue("Expected analog axis block", analogDataFound)
        assertTrue(
            "0..255 unipolar axis resting at 0 becomes -1.0 (full UP) in Chromium RawInput & DirectInput",
            !hasUnipolarDataInput
        )
    }

    @Test
    fun profiles_containDistinctIdsAndExpectedSwitchSwap() {
        assertEquals(4, ControllerProfile.values().size)
        assertEquals("A", ControllerProfile.UNIVERSAL_XBOX.southLabel)
        assertEquals("B", ControllerProfile.SWITCH_STYLE.southLabel)
        assertEquals("A", ControllerProfile.SWITCH_STYLE.eastLabel)
        assertEquals("Y", ControllerProfile.SWITCH_STYLE.westLabel)
        assertEquals("X", ControllerProfile.SWITCH_STYLE.northLabel)
        assertEquals("✕", ControllerProfile.PLAYSTATION_STYLE.southLabel)
        assertEquals(ControllerProfile.PLAYSTATION_STYLE, ControllerProfile.fromId("PLAYSTATION_STYLE"))
        assertEquals(ControllerProfile.UNIVERSAL_XBOX, ControllerProfile.fromId("unknown"))
    }
}
