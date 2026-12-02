package com.ismeetpandey.droidpad.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.ismeetpandey.droidpad.bluetooth.HidConnectionState
import com.ismeetpandey.droidpad.bluetooth.HidServiceSnapshot
import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.GamepadButtons
import com.ismeetpandey.droidpad.hid.GamepadState
import com.ismeetpandey.droidpad.hid.HidDescriptors
import com.ismeetpandey.droidpad.hid.InputMath
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

class GamepadCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class ZoneType { LEFT_STICK, RIGHT_STICK, DPAD, BUTTON, EXIT_HUD }

    private data class ButtonControl(
        val bit: Int,
        val rect: RectF,
        val isRound: Boolean,
        val labelProvider: (ControllerProfile) -> String,
        val colorProvider: (ControllerProfile) -> Int
    )

    private data class PointerTarget(
        val zone: ZoneType,
        val buttonBit: Int = -1
    )

    var onStateChanged: ((GamepadState) -> Unit)? = null
    var onHapticTick: (() -> Unit)? = null
    var onExitRequested: (() -> Unit)? = null

    private var profile: ControllerProfile = ControllerProfile.UNIVERSAL_XBOX
    private var deadzone: Float = 0.12f
    private var snapshot: HidServiceSnapshot = HidServiceSnapshot()

    private val activePointers = mutableMapOf<Int, PointerTarget>()
    private var leftStickCenterX = 0f
    private var leftStickCenterY = 0f
    private var rightStickCenterX = 0f
    private var rightStickCenterY = 0f
    private var stickOuterRadius = 110f
    private var stickKnobRadius = 46f

    private var dpadCenterX = 0f
    private var dpadCenterY = 0f
    private var dpadRadius = 96f

    private var leftStickX = 0f
    private var leftStickY = 0f
    private var rightStickX = 0f
    private var rightStickY = 0f
    private var dpadDx = 0f
    private var dpadDy = 0f
    private var currentHat = HidDescriptors.HAT_NEUTRAL
    private var buttonsMask = 0
    private var leftTrigger = 0f
    private var rightTrigger = 0f

    private val hudBackRect = RectF()
    private val buttons = mutableListOf<ButtonControl>()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF07090F.toInt() }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1E293B.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val fillSurfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111827.toInt() }
    private val deadzonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x4438BDF8
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F2937.toInt() }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE6EDF7.toInt()
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC101521.toInt() }
    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE6EDF7.toInt()
        textAlign = Paint.Align.LEFT
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dpadActivePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun setProfile(newProfile: ControllerProfile) {
        profile = newProfile
        invalidate()
    }

    fun setDeadzone(fraction: Float) {
        deadzone = if (fraction.isFinite()) fraction.coerceIn(0.05f, 0.30f) else 0.12f
        invalidate()
    }

    fun updateConnectionHud(newSnapshot: HidServiceSnapshot) {
        snapshot = newSnapshot
        profile = newSnapshot.activeProfile
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val unit = min(w / 16f, h / 9f)
        stickOuterRadius = unit * 1.65f
        stickKnobRadius = unit * 0.68f
        dpadRadius = unit * 1.45f

        leftStickCenterX = w * 0.16f
        leftStickCenterY = h * 0.63f

        dpadCenterX = w * 0.36f
        dpadCenterY = h * 0.72f

        rightStickCenterX = w * 0.64f
        rightStickCenterY = h * 0.72f

        val faceCenterX = w * 0.84f
        val faceCenterY = h * 0.60f
        val faceOffset = unit * 1.18f
        val faceBtnR = unit * 0.62f

        buttons.clear()

        // Shoulder triggers & bumpers
        val trigW = unit * 2.1f
        val trigH = unit * 0.78f
        val bumpH = unit * 0.72f
        buttons += ButtonControl(
            GamepadButtons.BIT_L2,
            RectF(w * 0.04f, unit * 0.35f, w * 0.04f + trigW, unit * 0.35f + trigH),
            false,
            { it.l2Label },
            { it.secondaryColorHex }
        )
        buttons += ButtonControl(
            GamepadButtons.BIT_L1,
            RectF(w * 0.04f, unit * 1.25f, w * 0.04f + trigW, unit * 1.25f + bumpH),
            false,
            { it.l1Label },
            { it.accentColorHex }
        )
        buttons += ButtonControl(
            GamepadButtons.BIT_R2,
            RectF(w * 0.96f - trigW, unit * 0.35f, w * 0.96f, unit * 0.35f + trigH),
            false,
            { it.r2Label },
            { it.secondaryColorHex }
        )
        buttons += ButtonControl(
            GamepadButtons.BIT_R1,
            RectF(w * 0.96f - trigW, unit * 1.25f, w * 0.96f, unit * 1.25f + bumpH),
            false,
            { it.r1Label },
            { it.accentColorHex }
        )

        // Face buttons diamond
        fun addFace(
            bit: Int,
            cx: Float,
            cy: Float,
            radius: Float,
            label: (ControllerProfile) -> String,
            color: (ControllerProfile) -> Int
        ) {
            buttons += ButtonControl(
                bit,
                RectF(cx - radius, cy - radius, cx + radius, cy + radius),
                true,
                label,
                color
            )
        }
        addFace(GamepadButtons.BIT_SOUTH, faceCenterX, faceCenterY + faceOffset, faceBtnR, { it.southLabel }, { it.accentColorHex })
        addFace(GamepadButtons.BIT_EAST, faceCenterX + faceOffset, faceCenterY, faceBtnR, { it.eastLabel }, { 0xFFEF4444.toInt() })
        addFace(GamepadButtons.BIT_WEST, faceCenterX - faceOffset, faceCenterY, faceBtnR, { it.westLabel }, { 0xFF38BDF8.toInt() })
        addFace(GamepadButtons.BIT_NORTH, faceCenterX, faceCenterY - faceOffset, faceBtnR, { it.northLabel }, { 0xFFF59E0B.toInt() })

        // Center Select / Home / Start pill row
        val sysW = unit * 1.35f
        val sysH = unit * 0.65f
        val sysY = h * 0.34f
        buttons += ButtonControl(
            GamepadButtons.BIT_SELECT,
            RectF(w * 0.50f - sysW * 1.8f, sysY, w * 0.50f - sysW * 0.8f, sysY + sysH),
            false,
            { it.selectLabel },
            { it.secondaryColorHex }
        )
        buttons += ButtonControl(
            GamepadButtons.BIT_HOME,
            RectF(w * 0.50f - sysW * 0.5f, sysY, w * 0.50f + sysW * 0.5f, sysY + sysH),
            false,
            { it.homeLabel },
            { it.accentColorHex }
        )
        buttons += ButtonControl(
            GamepadButtons.BIT_START,
            RectF(w * 0.50f + sysW * 0.8f, sysY, w * 0.50f + sysW * 1.8f, sysY + sysH),
            false,
            { it.startLabel },
            { it.secondaryColorHex }
        )

        // L3 & R3 buttons above inner stick rims
        val thumbR = unit * 0.44f
        addFace(GamepadButtons.BIT_L3, leftStickCenterX + stickOuterRadius * 0.95f, leftStickCenterY - stickOuterRadius * 0.95f, thumbR, { "L3" }, { it.secondaryColorHex })
        addFace(GamepadButtons.BIT_R3, rightStickCenterX - stickOuterRadius * 0.95f, rightStickCenterY - stickOuterRadius * 0.95f, thumbR, { "R3" }, { it.secondaryColorHex })

        // Top-center HUD Back pill
        val hudW = min(w * 0.54f, unit * 7.2f)
        val hudH = unit * 0.76f
        hudBackRect.set(w * 0.50f - hudW * 0.5f, unit * 0.32f, w * 0.50f + hudW * 0.5f, unit * 0.32f + hudH)
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        drawHud(canvas)
        drawStick(canvas, leftStickCenterX, leftStickCenterY, leftStickX, leftStickY)
        drawStick(canvas, rightStickCenterX, rightStickCenterY, rightStickX, rightStickY)
        drawDpad(canvas)
        drawButtons(canvas)
    }

    private fun drawHud(canvas: Canvas) {
        canvas.drawRoundRect(hudBackRect, 22f, 22f, hudPaint)
        ringPaint.color = 0xFF243049.toInt()
        canvas.drawRoundRect(hudBackRect, 22f, 22f, ringPaint)

        dotPaint.color = when (snapshot.state) {
            HidConnectionState.CONNECTED -> 0xFF10B981.toInt()
            HidConnectionState.CONNECTING, HidConnectionState.REGISTERING -> 0xFFF59E0B.toInt()
            HidConnectionState.ERROR,
            HidConnectionState.BT_DISABLED,
            HidConnectionState.UNSUPPORTED -> 0xFFEF4444.toInt()
            else -> 0xFF00E5FF.toInt()
        }
        val dotR = 9f
        canvas.drawCircle(hudBackRect.left + 26f, hudBackRect.centerY(), dotR, dotPaint)

        val host = snapshot.connectedDeviceName ?: snapshot.state.label
        val dzPct = (deadzone * 100f).roundToInt()
        val label = "$host • ${profile.displayName} • ${snapshot.reportHz}Hz • DZ ${dzPct}% • Exit"
        val baseSize = hudBackRect.height() * 0.33f
        hudTextPaint.textSize = baseSize
        val availableWidth = (hudBackRect.width() - 60f).coerceAtLeast(1f)
        val measured = hudTextPaint.measureText(label)
        if (measured > availableWidth) {
            hudTextPaint.textSize = baseSize * (availableWidth / measured)
        }
        canvas.drawText(label, hudBackRect.left + 44f, hudBackRect.centerY() + hudTextPaint.textSize * 0.34f, hudTextPaint)
    }

    private fun drawStick(canvas: Canvas, cx: Float, cy: Float, normX: Float, normY: Float) {
        canvas.drawCircle(cx, cy, stickOuterRadius, fillSurfacePaint)
        ringPaint.color = 0xFF26334D.toInt()
        canvas.drawCircle(cx, cy, stickOuterRadius, ringPaint)
        canvas.drawCircle(cx, cy, stickOuterRadius * deadzone, deadzonePaint)

        val kx = cx + normX * (stickOuterRadius - stickKnobRadius * 0.55f)
        val ky = cy + normY * (stickOuterRadius - stickKnobRadius * 0.55f)
        knobPaint.color = if (normX != 0f || normY != 0f) profile.accentColorHex else 0xFF1F2937.toInt()
        canvas.drawCircle(kx, ky, stickKnobRadius, knobPaint)
        ringPaint.color = profile.secondaryColorHex
        canvas.drawCircle(kx, ky, stickKnobRadius, ringPaint)
    }

    private fun drawDpad(canvas: Canvas) {
        canvas.drawCircle(dpadCenterX, dpadCenterY, dpadRadius, fillSurfacePaint)
        ringPaint.color = 0xFF26334D.toInt()
        canvas.drawCircle(dpadCenterX, dpadCenterY, dpadRadius, ringPaint)

        val armW = dpadRadius * 0.34f
        val armL = dpadRadius * 0.78f
        dpadActivePaint.color = 0xFF1E293B.toInt()
        canvas.drawRoundRect(dpadCenterX - armW, dpadCenterY - armL, dpadCenterX + armW, dpadCenterY + armL, 12f, 12f, dpadActivePaint)
        canvas.drawRoundRect(dpadCenterX - armL, dpadCenterY - armW, dpadCenterX + armL, dpadCenterY + armW, 12f, 12f, dpadActivePaint)

        if (currentHat != HidDescriptors.HAT_NEUTRAL) {
            dpadActivePaint.color = profile.accentColorHex
            canvas.drawCircle(
                dpadCenterX + dpadDx * dpadRadius * 0.48f,
                dpadCenterY + dpadDy * dpadRadius * 0.48f,
                dpadRadius * 0.24f,
                dpadActivePaint
            )
        }
    }

    private fun drawButtons(canvas: Canvas) {
        for (btn in buttons) {
            val pressed = (buttonsMask and (1 shl btn.bit)) != 0
            val accent = btn.colorProvider(profile)
            fillSurfacePaint.color = if (pressed) accent else 0xFF111827.toInt()
            ringPaint.color = accent

            if (btn.isRound) {
                val r = btn.rect.width() * 0.5f
                canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), r, fillSurfacePaint)
                canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), r, ringPaint)
            } else {
                canvas.drawRoundRect(btn.rect, 16f, 16f, fillSurfacePaint)
                canvas.drawRoundRect(btn.rect, 16f, 16f, ringPaint)
            }

            textPaint.color = if (pressed) Color.BLACK else 0xFFE6EDF7.toInt()
            textPaint.textSize = btn.rect.height() * 0.38f
            val yOffset = (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(btn.labelProvider(profile), btn.rect.centerX(), btn.rect.centerY() - yOffset, textPaint)
        }
        fillSurfacePaint.color = 0xFF111827.toInt()
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width <= 0 || height <= 0) return false
        val action = event.actionMasked
        val idx = event.actionIndex

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (idx !in 0 until event.pointerCount) return true
                val pointerId = event.getPointerId(idx)
                val x = event.getX(idx)
                val y = event.getY(idx)
                if (!x.isFinite() || !y.isFinite()) return true
                val target = hitTest(x, y)
                if (target != null) {
                    activePointers[pointerId] = target
                    if (target.zone == ZoneType.BUTTON) {
                        onHapticTick?.invoke()
                    }
                    updatePointerState(target, x, y)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (p in 0 until event.pointerCount) {
                    val pointerId = event.getPointerId(p)
                    val target = activePointers[pointerId] ?: continue
                    val x = event.getX(p)
                    val y = event.getY(p)
                    if (!x.isFinite() || !y.isFinite()) continue
                    updatePointerState(target, x, y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (idx !in 0 until event.pointerCount) return true
                val pointerId = event.getPointerId(idx)
                val removed = activePointers.remove(pointerId)
                val x = event.getX(idx)
                val y = event.getY(idx)
                if (removed?.zone == ZoneType.EXIT_HUD && x.isFinite() && y.isFinite() && hudBackRect.contains(x, y)) {
                    activePointers.clear()
                    resetAllInputs()
                    emitState()
                    invalidate()
                    performClick()
                    onExitRequested?.invoke()
                    return true
                }
                recomputeFromActivePointers(event, skipPointerId = pointerId)
            }
            MotionEvent.ACTION_CANCEL -> {
                activePointers.clear()
                resetAllInputs()
            }
        }
        emitState()
        invalidate()
        return true
    }

    private fun hitTest(x: Float, y: Float): PointerTarget? {
        if (!x.isFinite() || !y.isFinite()) return null
        if (hudBackRect.contains(x, y)) return PointerTarget(ZoneType.EXIT_HUD)
        for (btn in buttons) {
            if (btn.rect.contains(x, y)) return PointerTarget(ZoneType.BUTTON, btn.bit)
        }
        if (hypot((x - leftStickCenterX).toDouble(), (y - leftStickCenterY).toDouble()) <= stickOuterRadius * 1.25) {
            return PointerTarget(ZoneType.LEFT_STICK)
        }
        if (hypot((x - rightStickCenterX).toDouble(), (y - rightStickCenterY).toDouble()) <= stickOuterRadius * 1.25) {
            return PointerTarget(ZoneType.RIGHT_STICK)
        }
        if (hypot((x - dpadCenterX).toDouble(), (y - dpadCenterY).toDouble()) <= dpadRadius * 1.2) {
            return PointerTarget(ZoneType.DPAD)
        }
        return null
    }

    private fun updatePointerState(target: PointerTarget, x: Float, y: Float) {
        when (target.zone) {
            ZoneType.LEFT_STICK -> {
                val (nx, ny) = normalizeCircle(x - leftStickCenterX, y - leftStickCenterY, stickOuterRadius)
                leftStickX = nx
                leftStickY = ny
            }
            ZoneType.RIGHT_STICK -> {
                val (nx, ny) = normalizeCircle(x - rightStickCenterX, y - rightStickCenterY, stickOuterRadius)
                rightStickX = nx
                rightStickY = ny
            }
            ZoneType.DPAD -> {
                val (nx, ny) = normalizeCircle(x - dpadCenterX, y - dpadCenterY, dpadRadius)
                dpadDx = nx
                dpadDy = ny
                currentHat = InputMath.vectorToHatSwitch(nx, ny)
            }
            ZoneType.BUTTON -> {
                buttonsMask = buttonsMask or (1 shl target.buttonBit)
                if (target.buttonBit == GamepadButtons.BIT_L2) leftTrigger = 1f
                if (target.buttonBit == GamepadButtons.BIT_R2) rightTrigger = 1f
            }
            ZoneType.EXIT_HUD -> Unit
        }
    }

    private fun recomputeFromActivePointers(event: MotionEvent, skipPointerId: Int) {
        var hasLeft = false
        var hasRight = false
        var hasDpad = false
        var newMask = 0
        var l2 = 0f
        var r2 = 0f

        for (p in 0 until event.pointerCount) {
            val pid = event.getPointerId(p)
            if (pid == skipPointerId) continue
            val target = activePointers[pid] ?: continue
            when (target.zone) {
                ZoneType.LEFT_STICK -> hasLeft = true
                ZoneType.RIGHT_STICK -> hasRight = true
                ZoneType.DPAD -> hasDpad = true
                ZoneType.BUTTON -> {
                    newMask = newMask or (1 shl target.buttonBit)
                    if (target.buttonBit == GamepadButtons.BIT_L2) l2 = 1f
                    if (target.buttonBit == GamepadButtons.BIT_R2) r2 = 1f
                }
                ZoneType.EXIT_HUD -> Unit
            }
        }
        if (!hasLeft) { leftStickX = 0f; leftStickY = 0f }
        if (!hasRight) { rightStickX = 0f; rightStickY = 0f }
        if (!hasDpad) { dpadDx = 0f; dpadDy = 0f; currentHat = HidDescriptors.HAT_NEUTRAL }
        buttonsMask = newMask
        leftTrigger = l2
        rightTrigger = r2
    }

    private fun resetAllInputs() {
        leftStickX = 0f; leftStickY = 0f
        rightStickX = 0f; rightStickY = 0f
        dpadDx = 0f; dpadDy = 0f
        currentHat = HidDescriptors.HAT_NEUTRAL
        buttonsMask = 0
        leftTrigger = 0f
        rightTrigger = 0f
    }

    private fun normalizeCircle(dx: Float, dy: Float, radius: Float): Pair<Float, Float> {
        if (!dx.isFinite() || !dy.isFinite() || !radius.isFinite() || radius <= 1e-4f) {
            return 0f to 0f
        }
        val mag = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= 1e-4f) return 0f to 0f
        val clamped = min(mag, radius) / radius
        return (dx / mag) * clamped to (dy / mag) * clamped
    }

    private fun emitState() {
        onStateChanged?.invoke(
            GamepadState(
                buttonsMask = buttonsMask,
                hatSwitch = currentHat,
                leftX = leftStickX,
                leftY = leftStickY,
                rightX = rightStickX,
                rightY = rightStickY,
                leftTrigger = leftTrigger,
                rightTrigger = rightTrigger
            )
        )
    }
}
