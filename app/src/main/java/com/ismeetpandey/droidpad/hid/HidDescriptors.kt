package com.ismeetpandey.droidpad.hid

/**
 * USB/Bluetooth HID report constants and the byte-aligned Gamepad Report Descriptor.
 */
object HidDescriptors {
    const val REPORT_ID_GAMEPAD: Int = 1
    const val REPORT_ID_KEYBOARD: Int = 2
    const val REPORT_ID_MOUSE: Int = 3
    const val REPORT_ID_CONSUMER: Int = 4
    const val REPORT_ID: Int = REPORT_ID_GAMEPAD

    const val REPORT_BYTE_LENGTH: Int = 10
    const val KEYBOARD_REPORT_BYTE_LENGTH: Int = 8
    const val MOUSE_REPORT_BYTE_LENGTH: Int = 4
    const val CONSUMER_REPORT_BYTE_LENGTH: Int = 2

    const val HAT_NEUTRAL: Int = 8
    const val AXIS_NEUTRAL_BYTE: Byte = 127

    /**
     * Returns expected input payload byte length for a given HID report ID (0 maps to ID 1).
     */
    fun inputReportLengthForId(reportId: Int): Int? = when (reportId) {
        0, REPORT_ID_GAMEPAD -> REPORT_BYTE_LENGTH
        REPORT_ID_KEYBOARD -> KEYBOARD_REPORT_BYTE_LENGTH
        REPORT_ID_MOUSE -> MOUSE_REPORT_BYTE_LENGTH
        REPORT_ID_CONSUMER -> CONSUMER_REPORT_BYTE_LENGTH
        else -> null
    }

    /**
     * Composite Bluetooth HID Report Descriptor exposing 4 byte-aligned interfaces:
     * - Report ID 1 (Gamepad, 9B): 16 buttons, 4-bit Hat + 4-bit pad, 5 centered axes (0..254, center 127), 1B pad
     * - Report ID 2 (Keyboard, 8B in / 1B LED out): modifiers, reserved, 6-key NKRO rollover
     * - Report ID 3 (Mouse, 4B): L/R/M click buttons + relative dx, dy, wheel (-127..127)
     * - Report ID 4 (Consumer Media, 2B): 16-bit Consumer Usage code (Play/Pause, Vol+/-, Mute, Home)
     */
    val GAMEPAD_REPORT_DESCRIPTOR: ByteArray = byteArrayOf(
        // === Collection 1: Gamepad (Report ID 1) ===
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

        // Reset unit, then 5 Unsigned Centered 8-bit Analog Axes (0..254, center = 127)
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

        // 2 Unsigned 8-bit Analog Triggers (Bytes 8..9: Brake = L2/LT, Accelerator = R2/RT, 0..255)
        0x05.toByte(), 0x02.toByte(),                   //   Usage Page (Simulation Controls)
        0x09.toByte(), 0xC5.toByte(),                   //   Usage (Brake)
        0x09.toByte(), 0xC4.toByte(),                   //   Usage (Accelerator)
        0x15.toByte(), 0x00.toByte(),                   //   Logical Minimum (0)
        0x26.toByte(), 0xFF.toByte(), 0x00.toByte(),    //   Logical Maximum (255)
        0x35.toByte(), 0x00.toByte(),                   //   Physical Minimum (0)
        0x46.toByte(), 0xFF.toByte(), 0x00.toByte(),    //   Physical Maximum (255)
        0x75.toByte(), 0x08.toByte(),                   //   Report Size (8)
        0x95.toByte(), 0x02.toByte(),                   //   Report Count (2)
        0x81.toByte(), 0x02.toByte(),                   //   Input (Data, Var, Abs)
        0xC0.toByte(),                                  // End Collection (Gamepad)

        // === Collection 2: Standard HID Keyboard (Report ID 2) ===
        0x05.toByte(), 0x01.toByte(),       // Usage Page (Generic Desktop)
        0x09.toByte(), 0x06.toByte(),       // Usage (Keyboard)
        0xA1.toByte(), 0x01.toByte(),       // Collection (Application)
        0x85.toByte(), 0x02.toByte(),       //   Report ID (2)
        0x35.toByte(), 0x00.toByte(),       //   Physical Minimum (0) - reset global
        0x45.toByte(), 0x00.toByte(),       //   Physical Maximum (0) - reset global
        0x65.toByte(), 0x00.toByte(),       //   Unit (None)
        // Modifier byte
        0x05.toByte(), 0x07.toByte(),       //   Usage Page (Keyboard/Keypad)
        0x19.toByte(), 0xE0.toByte(),       //   Usage Minimum (Left Control)
        0x29.toByte(), 0xE7.toByte(),       //   Usage Maximum (Right GUI)
        0x15.toByte(), 0x00.toByte(),       //   Logical Minimum (0)
        0x25.toByte(), 0x01.toByte(),       //   Logical Maximum (1)
        0x75.toByte(), 0x01.toByte(),       //   Report Size (1)
        0x95.toByte(), 0x08.toByte(),       //   Report Count (8)
        0x81.toByte(), 0x02.toByte(),       //   Input (Data, Var, Abs)
        // Reserved byte
        0x95.toByte(), 0x01.toByte(),       //   Report Count (1)
        0x75.toByte(), 0x08.toByte(),       //   Report Size (8)
        0x81.toByte(), 0x01.toByte(),       //   Input (Const)
        // 5 LED output bits + 3 pad bits
        0x95.toByte(), 0x05.toByte(),       //   Report Count (5)
        0x75.toByte(), 0x01.toByte(),       //   Report Size (1)
        0x05.toByte(), 0x08.toByte(),       //   Usage Page (LEDs)
        0x19.toByte(), 0x01.toByte(),       //   Usage Minimum (Num Lock)
        0x29.toByte(), 0x05.toByte(),       //   Usage Maximum (Kana)
        0x91.toByte(), 0x02.toByte(),       //   Output (Data, Var, Abs)
        0x95.toByte(), 0x01.toByte(),       //   Report Count (1)
        0x75.toByte(), 0x03.toByte(),       //   Report Size (3)
        0x91.toByte(), 0x01.toByte(),       //   Output (Const)
        // 6-key rollover keycode array
        0x95.toByte(), 0x06.toByte(),       //   Report Count (6)
        0x75.toByte(), 0x08.toByte(),       //   Report Size (8)
        0x15.toByte(), 0x00.toByte(),       //   Logical Minimum (0)
        0x26.toByte(), 0xE7.toByte(), 0x00.toByte(), // Logical Maximum (231)
        0x05.toByte(), 0x07.toByte(),       //   Usage Page (Keyboard/Keypad)
        0x19.toByte(), 0x00.toByte(),       //   Usage Minimum (0)
        0x29.toByte(), 0xE7.toByte(),       //   Usage Maximum (231)
        0x81.toByte(), 0x00.toByte(),       //   Input (Data, Array)
        0xC0.toByte(),                      // End Collection (Keyboard)

        // === Collection 3: Relative Mouse & Scroll Wheel (Report ID 3) ===
        0x05.toByte(), 0x01.toByte(),       // Usage Page (Generic Desktop)
        0x09.toByte(), 0x02.toByte(),       // Usage (Mouse)
        0xA1.toByte(), 0x01.toByte(),       // Collection (Application)
        0x85.toByte(), 0x03.toByte(),       //   Report ID (3)
        0x09.toByte(), 0x01.toByte(),       //   Usage (Pointer)
        0xA1.toByte(), 0x00.toByte(),       //   Collection (Physical)
        0x05.toByte(), 0x09.toByte(),       //     Usage Page (Button)
        0x19.toByte(), 0x01.toByte(),       //     Usage Minimum (Button 1)
        0x29.toByte(), 0x03.toByte(),       //     Usage Maximum (Button 3)
        0x15.toByte(), 0x00.toByte(),       //     Logical Minimum (0)
        0x25.toByte(), 0x01.toByte(),       //     Logical Maximum (1)
        0x95.toByte(), 0x03.toByte(),       //     Report Count (3)
        0x75.toByte(), 0x01.toByte(),       //     Report Size (1)
        0x81.toByte(), 0x02.toByte(),       //     Input (Data, Var, Abs)
        0x95.toByte(), 0x01.toByte(),       //     Report Count (1)
        0x75.toByte(), 0x05.toByte(),       //     Report Size (5)
        0x81.toByte(), 0x01.toByte(),       //     Input (Const)
        0x05.toByte(), 0x01.toByte(),       //     Usage Page (Generic Desktop)
        0x09.toByte(), 0x30.toByte(),       //     Usage (X)
        0x09.toByte(), 0x31.toByte(),       //     Usage (Y)
        0x09.toByte(), 0x38.toByte(),       //     Usage (Wheel)
        0x15.toByte(), 0x81.toByte(),       //     Logical Minimum (-127)
        0x25.toByte(), 0x7F.toByte(),       //     Logical Maximum (127)
        0x75.toByte(), 0x08.toByte(),       //     Report Size (8)
        0x95.toByte(), 0x03.toByte(),       //     Report Count (3)
        0x81.toByte(), 0x06.toByte(),       //     Input (Data, Var, Rel)
        0xC0.toByte(),                      //   End Collection (Physical)
        0xC0.toByte(),                      // End Collection (Mouse)

        // === Collection 4: Consumer Media Remote (Report ID 4) ===
        0x05.toByte(), 0x0C.toByte(),       // Usage Page (Consumer)
        0x09.toByte(), 0x01.toByte(),       // Usage (Consumer Control)
        0xA1.toByte(), 0x01.toByte(),       // Collection (Application)
        0x85.toByte(), 0x04.toByte(),       //   Report ID (4)
        0x15.toByte(), 0x00.toByte(),       //   Logical Minimum (0)
        0x26.toByte(), 0xFF.toByte(), 0x03.toByte(), // Logical Maximum (1023)
        0x19.toByte(), 0x00.toByte(),       //   Usage Minimum (0)
        0x2A.toByte(), 0xFF.toByte(), 0x03.toByte(), // Usage Maximum (1023)
        0x75.toByte(), 0x10.toByte(),       //   Report Size (16)
        0x95.toByte(), 0x01.toByte(),       //   Report Count (1)
        0x81.toByte(), 0x00.toByte(),       //   Input (Data, Array, Abs)
        0xC0.toByte()                       // End Collection (Consumer)
    )
}
