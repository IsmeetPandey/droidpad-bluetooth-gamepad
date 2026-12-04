package com.ismeetpandey.droidpad.hid

/**
 * USB/Bluetooth HID report constants and the byte-aligned Gamepad Report Descriptor.
 */
object HidDescriptors {
    const val REPORT_ID: Int = 1
    const val REPORT_BYTE_LENGTH: Int = 9
    const val HAT_NEUTRAL: Int = 8
    const val AXIS_NEUTRAL_BYTE: Byte = 127

    /**
     * 9-byte USB/Bluetooth HID Gamepad Input Report (Report ID 1):
     * - Bytes 0..1 : 16 digital buttons (1 bit each)
     * - Byte 2     : 4-bit Hat Switch (0..7 compass, 8 null) + 4-bit padding
     * - Bytes 3..6 : Unsigned centered 8-bit axes X, Y, Z, Rz (0..254, center = 127)
     * - Byte 7     : Unsigned centered 8-bit axis Rx (0..254, center = 127) mirroring Right Stick Y for Chromium RawInput axes[3]
     * - Byte 8     : Reserved constant padding (triggers use digital Buttons 7 & 8 / L2 & R2)
     */
    val GAMEPAD_REPORT_DESCRIPTOR: ByteArray = byteArrayOf(
        0x05.toByte(), 0x01.toByte(),       // Usage Page (Generic Desktop)
        0x09.toByte(), 0x05.toByte(),       // Usage (Game Pad)
        0xA1.toByte(), 0x01.toByte(),       // Collection (Application)
        0x85.toByte(), 0x01.toByte(),       //   Report ID (1)

        // 16 Digital Buttons (2 bytes)
        0x05.toByte(), 0x09.toByte(),       //   Usage Page (Button)
        0x19.toByte(), 0x01.toByte(),       //   Usage Minimum (Button 1)
        0x29.toByte(), 0x10.toByte(),       //   Usage Maximum (Button 16)
        0x15.toByte(), 0x00.toByte(),       //   Logical Minimum (0)
        0x25.toByte(), 0x01.toByte(),       //   Logical Maximum (1)
        0x75.toByte(), 0x01.toByte(),       //   Report Size (1)
        0x95.toByte(), 0x10.toByte(),       //   Report Count (16)
        0x81.toByte(), 0x02.toByte(),       //   Input (Data, Var, Abs)

        // 4-bit Hat Switch + 4-bit Constant Padding (1 byte)
        0x05.toByte(), 0x01.toByte(),       //   Usage Page (Generic Desktop)
        0x09.toByte(), 0x39.toByte(),       //   Usage (Hat switch)
        0x15.toByte(), 0x00.toByte(),       //   Logical Minimum (0)
        0x25.toByte(), 0x07.toByte(),       //   Logical Maximum (7)
        0x35.toByte(), 0x00.toByte(),       //   Physical Minimum (0)
        0x46.toByte(), 0x3B.toByte(), 0x01.toByte(), // Physical Maximum (315)
        0x65.toByte(), 0x14.toByte(),       //   Unit (Eng Rot: Angular Pos)
        0x75.toByte(), 0x04.toByte(),       //   Report Size (4)
        0x95.toByte(), 0x01.toByte(),       //   Report Count (1)
        0x81.toByte(), 0x42.toByte(),       //   Input (Data, Var, Abs, Null State)
        0x75.toByte(), 0x04.toByte(),       //   Report Size (4)
        0x95.toByte(), 0x01.toByte(),       //   Report Count (1)
        0x81.toByte(), 0x03.toByte(),       //   Input (Const, Var, Abs)

        // Reset unit, then 5 Unsigned Centered 8-bit Analog Axes (0..254, center = 127) with matching Physical bounds:
        // X (0x30), Y (0x31), Z (0x32), Rz (0x35) -> Standard Windows DirectInput / winmm / Android.
        // Rx (0x33) -> Mirrors Right Stick Y so Chromium RawInput populates axes[3] (Standard Right Stick Y).
        // Explicit PhysicalMin=0..PhysicalMax=254 prevents Chromium RawInput from skipping HidP_GetScaledUsageValue.
        0x65.toByte(), 0x00.toByte(),                   //   Unit (None)
        0x35.toByte(), 0x00.toByte(),                   //   Physical Minimum (0)
        0x46.toByte(), 0xFE.toByte(), 0x00.toByte(),    //   Physical Maximum (254)
        0x09.toByte(), 0x30.toByte(),                   //   Usage (X)
        0x09.toByte(), 0x31.toByte(),                   //   Usage (Y)
        0x09.toByte(), 0x32.toByte(),                   //   Usage (Z)
        0x09.toByte(), 0x35.toByte(),                   //   Usage (Rz)
        0x09.toByte(), 0x33.toByte(),                   //   Usage (Rx)
        0x15.toByte(), 0x00.toByte(),                   //   Logical Minimum (0)
        0x26.toByte(), 0xFE.toByte(), 0x00.toByte(),    //   Logical Maximum (254)
        0x75.toByte(), 0x08.toByte(),                   //   Report Size (8)
        0x95.toByte(), 0x05.toByte(),                   //   Report Count (5)
        0x81.toByte(), 0x02.toByte(),                   //   Input (Data, Var, Abs)

        // 1-byte constant padding in Byte 8:
        // Keeps the fixed 9-byte input report layout; digital L2/R2 map cleanly via Buttons 7 & 8.
        0x75.toByte(), 0x08.toByte(),       //   Report Size (8)
        0x95.toByte(), 0x01.toByte(),       //   Report Count (1)
        0x81.toByte(), 0x03.toByte(),       //   Input (Const, Var, Abs)

        0xC0.toByte()                       // End Collection
    )
}
