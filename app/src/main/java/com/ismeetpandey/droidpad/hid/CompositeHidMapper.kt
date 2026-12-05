package com.ismeetpandey.droidpad.hid

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Translates [GamepadState] into hardware Bluetooth HID Keyboard (Report ID 2, 8B),
 * Relative Mouse + Wheel (Report ID 3, 4B), and Consumer Media (Report ID 4, 2B)
 * payloads with zero heap allocations on hot paths.
 */
class CompositeHidMapper {

    companion object {
        private const val MOD_LEFT_SHIFT = 0x02

        private const val KEY_A = 0x04
        private const val KEY_C = 0x06
        private const val KEY_D = 0x07
        private const val KEY_E = 0x08
        private const val KEY_F = 0x09
        private const val KEY_Q = 0x14
        private const val KEY_R = 0x15
        private const val KEY_S = 0x16
        private const val KEY_W = 0x1A
        private const val KEY_ENTER = 0x28
        private const val KEY_ESC = 0x29
        private const val KEY_BACKSPACE = 0x2A
        private const val KEY_TAB = 0x2B
        private const val KEY_SPACE = 0x2C
        private const val KEY_RIGHT = 0x4F
        private const val KEY_LEFT = 0x50
        private const val KEY_DOWN = 0x51
        private const val KEY_UP = 0x52

        private const val CONSUMER_MUTE = 0x00E2
        private const val CONSUMER_VOL_UP = 0x00E9
        private const val CONSUMER_VOL_DOWN = 0x00EA
        private const val CONSUMER_PLAY_PAUSE = 0x00CD
        private const val CONSUMER_HOME = 0x0223

        private const val STICK_DIGITAL_THRESHOLD = 0.28f
        private const val MAX_MOUSE_DELTA_PER_TICK = 24f
    }

    private var subPixelX = 0f
    private var subPixelY = 0f

    fun reset() {
        subPixelX = 0f
        subPixelY = 0f
    }

    fun hasContinuousMotion(mode: HidInputMode, state: GamepadState, deadzone: Float): Boolean {
        if (mode == HidInputMode.GAMEPAD) return false
        val dz = (if (deadzone.isFinite()) deadzone else 0.12f).coerceIn(0.05f, 0.45f)
        val stickActive = hypot(state.rightX.toDouble(), state.rightY.toDouble()) > dz
        if (stickActive) return true
        if (mode == HidInputMode.DESKTOP_MEDIA || mode == HidInputMode.WEB_HYBRID) {
            val l1 = (state.buttonsMask and (1 shl GamepadButtons.BIT_L1)) != 0
            val r1 = (state.buttonsMask and (1 shl GamepadButtons.BIT_R1)) != 0
            if (l1 || r1) return true
        }
        return false
    }

    fun encode(
        mode: HidInputMode,
        state: GamepadState,
        deadzone: Float,
        allowScrollTick: Boolean,
        outKeyboard: ByteArray,
        outMouse: ByteArray,
        outConsumer: ByteArray
    ) {
        outKeyboard.fill(0)
        outMouse.fill(0)
        outConsumer.fill(0)
        if (mode == HidInputMode.GAMEPAD) {
            reset()
            return
        }

        val buttons = state.buttonsMask
        val dz = (if (deadzone.isFinite()) deadzone else 0.12f).coerceIn(0.05f, 0.45f)

        var modifier = 0
        var keyCount = 0
        fun pushKey(code: Int) {
            if (code == 0 || keyCount >= 6) return
            for (i in 2 until 2 + keyCount) {
                if ((outKeyboard[i].toInt() and 0xFF) == code) return
            }
            outKeyboard[2 + keyCount] = code.toByte()
            keyCount++
        }

        val hat = state.hatSwitch
        val dpadUp = hat == 7 || hat == 0 || hat == 1
        val dpadRight = hat == 1 || hat == 2 || hat == 3
        val dpadDown = hat == 3 || hat == 4 || hat == 5
        val dpadLeft = hat == 5 || hat == 6 || hat == 7

        val (rxNorm, ryNorm) = LayoutInputOptimizer.applyRadialDeadzone(state.rightX, state.rightY, dz)
        var mouseButtons = 0
        var wheelDelta = 0
        var consumerUsage = 0

        fun encodeWasdAndDpadArrows() {
            if (state.leftY < -STICK_DIGITAL_THRESHOLD) pushKey(KEY_W)
            if (state.leftY > STICK_DIGITAL_THRESHOLD) pushKey(KEY_S)
            if (state.leftX < -STICK_DIGITAL_THRESHOLD) pushKey(KEY_A)
            if (state.leftX > STICK_DIGITAL_THRESHOLD) pushKey(KEY_D)
            if (dpadUp) pushKey(KEY_UP)
            if (dpadDown) pushKey(KEY_DOWN)
            if (dpadLeft) pushKey(KEY_LEFT)
            if (dpadRight) pushKey(KEY_RIGHT)
        }

        fun encodeScrollButtons() {
            if (allowScrollTick) {
                if ((buttons and (1 shl GamepadButtons.BIT_L1)) != 0) wheelDelta += 1
                if ((buttons and (1 shl GamepadButtons.BIT_R1)) != 0) wheelDelta -= 1
            }
        }

        when (mode) {
            HidInputMode.PC_KEYBOARD_MOUSE -> {
                encodeWasdAndDpadArrows()
                if ((buttons and (1 shl GamepadButtons.BIT_L3)) != 0) modifier = modifier or MOD_LEFT_SHIFT
                if ((buttons and (1 shl GamepadButtons.BIT_SOUTH)) != 0) pushKey(KEY_SPACE)
                if ((buttons and (1 shl GamepadButtons.BIT_EAST)) != 0) pushKey(KEY_C)
                if ((buttons and (1 shl GamepadButtons.BIT_WEST)) != 0) pushKey(KEY_R)
                if ((buttons and (1 shl GamepadButtons.BIT_NORTH)) != 0) pushKey(KEY_F)
                if ((buttons and (1 shl GamepadButtons.BIT_L1)) != 0) pushKey(KEY_Q)
                if ((buttons and (1 shl GamepadButtons.BIT_R1)) != 0) pushKey(KEY_E)
                if ((buttons and (1 shl GamepadButtons.BIT_SELECT)) != 0) pushKey(KEY_TAB)
                if ((buttons and (1 shl GamepadButtons.BIT_START)) != 0) pushKey(KEY_ESC)
                if ((buttons and (1 shl GamepadButtons.BIT_HOME)) != 0) pushKey(KEY_ENTER)

                if ((buttons and (1 shl GamepadButtons.BIT_R2)) != 0 || state.rightTrigger >= 0.5f) {
                    mouseButtons = mouseButtons or 0x01 // Left Click (Fire/Primary)
                }
                if ((buttons and (1 shl GamepadButtons.BIT_L2)) != 0 || state.leftTrigger >= 0.5f) {
                    mouseButtons = mouseButtons or 0x02 // Right Click (Scope/Secondary)
                }
                if ((buttons and (1 shl GamepadButtons.BIT_R3)) != 0) {
                    mouseButtons = mouseButtons or 0x04 // Middle Click
                }
            }

            HidInputMode.WEB_HYBRID -> {
                // GTA 3 (re3 Method=0) & Web Port Desktop Translation Layer:
                // Translates standard gamepad layout directly into desktop WASD + Mouse Look + GTA actions.
                encodeWasdAndDpadArrows()
                if ((buttons and (1 shl GamepadButtons.BIT_SOUTH)) != 0) modifier = modifier or MOD_LEFT_SHIFT // Sprint / Horn
                if ((buttons and (1 shl GamepadButtons.BIT_WEST)) != 0) pushKey(KEY_SPACE) // Jump / Handbrake
                if ((buttons and (1 shl GamepadButtons.BIT_NORTH)) != 0) pushKey(KEY_F) // Enter / Exit Car
                if ((buttons and (1 shl GamepadButtons.BIT_L3)) != 0) pushKey(KEY_R) // Radio
                if ((buttons and (1 shl GamepadButtons.BIT_SELECT)) != 0) pushKey(KEY_C) // Change Camera
                if ((buttons and (1 shl GamepadButtons.BIT_START)) != 0) pushKey(KEY_ESC) // Pause Menu
                if ((buttons and (1 shl GamepadButtons.BIT_HOME)) != 0) pushKey(KEY_ENTER) // Confirm / Enter

                if ((buttons and (1 shl GamepadButtons.BIT_EAST)) != 0 ||
                    (buttons and (1 shl GamepadButtons.BIT_R2)) != 0 ||
                    state.rightTrigger >= 0.5f
                ) {
                    mouseButtons = mouseButtons or 0x01 // Left Click (Fire / Fist)
                }
                if ((buttons and (1 shl GamepadButtons.BIT_L2)) != 0 || state.leftTrigger >= 0.5f) {
                    mouseButtons = mouseButtons or 0x02 // Right Click (Aim / Handbrake)
                }
                if ((buttons and (1 shl GamepadButtons.BIT_R3)) != 0) {
                    mouseButtons = mouseButtons or 0x04 // Middle Click (Look Behind)
                }
                encodeScrollButtons()
            }

            else -> {
                // DESKTOP_MEDIA mode: works on Desktop, Browsers, YouTube, Netflix, TV
                if (state.leftY < -STICK_DIGITAL_THRESHOLD || dpadUp) pushKey(KEY_UP)
                if (state.leftY > STICK_DIGITAL_THRESHOLD || dpadDown) pushKey(KEY_DOWN)
                if (state.leftX < -STICK_DIGITAL_THRESHOLD || dpadLeft) pushKey(KEY_LEFT)
                if (state.leftX > STICK_DIGITAL_THRESHOLD || dpadRight) pushKey(KEY_RIGHT)

                if ((buttons and (1 shl GamepadButtons.BIT_NORTH)) != 0) pushKey(KEY_F) // Fullscreen
                if ((buttons and (1 shl GamepadButtons.BIT_SELECT)) != 0) pushKey(KEY_BACKSPACE)
                if ((buttons and (1 shl GamepadButtons.BIT_START)) != 0) pushKey(KEY_ESC)
                if ((buttons and (1 shl GamepadButtons.BIT_L3)) != 0) pushKey(KEY_ENTER)

                if ((buttons and (1 shl GamepadButtons.BIT_SOUTH)) != 0) {
                    mouseButtons = mouseButtons or 0x01 // Left Click
                }
                if ((buttons and (1 shl GamepadButtons.BIT_EAST)) != 0) {
                    mouseButtons = mouseButtons or 0x02 // Right Click
                }
                encodeScrollButtons()

                consumerUsage = when {
                    (buttons and (1 shl GamepadButtons.BIT_WEST)) != 0 -> CONSUMER_PLAY_PAUSE
                    (buttons and (1 shl GamepadButtons.BIT_R2)) != 0 || state.rightTrigger >= 0.5f -> CONSUMER_VOL_UP
                    (buttons and (1 shl GamepadButtons.BIT_L2)) != 0 || state.leftTrigger >= 0.5f -> CONSUMER_VOL_DOWN
                    (buttons and (1 shl GamepadButtons.BIT_R3)) != 0 -> CONSUMER_MUTE
                    (buttons and (1 shl GamepadButtons.BIT_HOME)) != 0 -> CONSUMER_HOME
                    else -> 0
                }
            }
        }

        outKeyboard[0] = (modifier and 0xFF).toByte()
        outKeyboard[1] = 0

        val dxFloat = curveMouseAxis(rxNorm) * MAX_MOUSE_DELTA_PER_TICK + subPixelX
        val dyFloat = curveMouseAxis(ryNorm) * MAX_MOUSE_DELTA_PER_TICK + subPixelY
        val dx = dxFloat.roundToInt().coerceIn(-127, 127)
        val dy = dyFloat.roundToInt().coerceIn(-127, 127)
        if (rxNorm == 0f) subPixelX = 0f else subPixelX = (dxFloat - dx).coerceIn(-1f, 1f)
        if (ryNorm == 0f) subPixelY = 0f else subPixelY = (dyFloat - dy).coerceIn(-1f, 1f)

        outMouse[0] = (mouseButtons and 0x07).toByte()
        outMouse[1] = dx.toByte()
        outMouse[2] = dy.toByte()
        outMouse[3] = wheelDelta.coerceIn(-127, 127).toByte()

        outConsumer[0] = (consumerUsage and 0xFF).toByte()
        outConsumer[1] = ((consumerUsage shr 8) and 0xFF).toByte()
    }

    private fun curveMouseAxis(v: Float): Float {
        if (!v.isFinite() || v == 0f) return 0f
        return sign(v) * abs(v).pow(1.45f)
    }
}
