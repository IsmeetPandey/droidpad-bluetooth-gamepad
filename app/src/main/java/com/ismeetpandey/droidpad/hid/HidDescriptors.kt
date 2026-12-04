package com.ismeetpandey.droidpad.hid

/**
 * USB/Bluetooth HID report constants and the byte-aligned Gamepad Report Descriptor.
 */
object HidDescriptors {
    const val REPORT_ID: Int = 1
    const val REPORT_BYTE_LENGTH: Int = 9
    const val HAT_NEUTRAL: Int = 8

    /**
     * 9-byte USB/Bluetooth HID Gamepad Input Report (Report ID 1):
     * - Bytes 0..1 : 16 digital buttons (1 bit each)
     * - Byte 2     : 4-bit Hat Switch (0..7 compass, 8 null) + 4-bit padding
     * - Bytes 3..6 : Signed 8-bit axes X, Y, Z, Rz (-127..127)
     * - Bytes 7..8 : Unsigned 8-bit triggers Brake, Accelerator (0..255 on Simulation Page 0x02)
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

        // Reset unit/physical limits, then 4 Signed 8-bit Analog Sticks (4 bytes)
        0x65.toByte(), 0x00.toByte(),       //   Unit (None)
        0x35.toByte(), 0x00.toByte(),       //   Physical Minimum (0)
        0x45.toByte(), 0x00.toByte(),       //   Physical Maximum (0)
        0x09.toByte(), 0x30.toByte(),       //   Usage (X)
        0x09.toByte(), 0x31.toByte(),       //   Usage (Y)
        0x09.toByte(), 0x32.toByte(),       //   Usage (Z)
        0x09.toByte(), 0x35.toByte(),       //   Usage (Rz)
        0x15.toByte(), 0x81.toByte(),       //   Logical Minimum (-127)
        0x25.toByte(), 0x7F.toByte(),       //   Logical Maximum (127)
        0x75.toByte(), 0x08.toByte(),       //   Report Size (8)
        0x95.toByte(), 0x04.toByte(),       //   Report Count (4)
        0x81.toByte(), 0x02.toByte(),       //   Input (Data, Var, Abs)

        // 2 Unsigned 8-bit Analog Triggers via Simulation Controls (2 bytes):
        // Avoid Generic Desktop Rx (0x33) / Ry (0x34) which Windows DirectInput & games
        // treat as centered camera/rotation axes (0 at rest = -1.0 full UP/LEFT scroll drift).
        0x05.toByte(), 0x02.toByte(),       //   Usage Page (Simulation Controls)
        0x09.toByte(), 0xC5.toByte(),       //   Usage (Brake)       -> Left Trigger (LT)
        0x09.toByte(), 0xC4.toByte(),       //   Usage (Accelerator) -> Right Trigger (RT)
        0x15.toByte(), 0x00.toByte(),       //   Logical Minimum (0)
        0x26.toByte(), 0xFF.toByte(), 0x00.toByte(), // Logical Maximum (255, 16-bit unsigned)
        0x75.toByte(), 0x08.toByte(),       //   Report Size (8)
        0x95.toByte(), 0x02.toByte(),       //   Report Count (2)
        0x81.toByte(), 0x02.toByte(),       //   Input (Data, Var, Abs)

        0xC0.toByte()                       // End Collection
    )
}
