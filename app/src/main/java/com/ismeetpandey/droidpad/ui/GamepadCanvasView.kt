package com.ismeetpandey.droidpad.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.ismeetpandey.droidpad.bluetooth.HidConnectionState
import com.ismeetpandey.droidpad.bluetooth.HidServiceSnapshot
import com.ismeetpandey.droidpad.hid.ControlLayout
import com.ismeetpandey.droidpad.hid.ControllerLayoutScale
import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.LayoutScaleMetrics
import com.ismeetpandey.droidpad.hid.GamepadButtons
import com.ismeetpandey.droidpad.hid.GamepadState
import com.ismeetpandey.droidpad.hid.GyroMath
import com.ismeetpandey.droidpad.hid.GyroMode
import com.ismeetpandey.droidpad.hid.HidDescriptors
import com.ismeetpandey.droidpad.hid.HidInputMode
import com.ismeetpandey.droidpad.hid.InputMath
import com.ismeetpandey.droidpad.hid.LayoutInputOptimizer
import com.ismeetpandey.droidpad.hid.PointerSlotSanitizer
import com.ismeetpandey.droidpad.hid.TransportMode
import com.ismeetpandey.droidpad.wifi.WifiConnectionState
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class GamepadCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private companion object {
        const val MAX_POINTERS = 16

        const val ZONE_NONE = 0
        const val ZONE_LEFT_STICK = 1
        const val ZONE_RIGHT_STICK = 2
        const val ZONE_DPAD = 3
        const val ZONE_BUTTON = 4
        const val ZONE_ANALOG_LEFT = 5
        const val ZONE_ANALOG_RIGHT = 6
        const val ZONE_STEERING_WHEEL = 7
        const val ZONE_HUD_CONN = 8
        const val ZONE_HUD_GYRO = 9
        const val ZONE_HUD_GYRO_RECENTER = 10
        const val ZONE_HUD_SETTINGS = 11
        const val ZONE_HUD_EXIT = 12
        const val ZONE_HUD_INPUT_MODE = 13

        const val ICON_RECENTER = "\u21BB"
        const val ICON_SETTINGS = "\u2699"
        const val ICON_EXIT = "\u2715"
        const val AXIS_EMIT_EPSILON = 0.002f
    }

    private class ButtonControl(
        val bit: Int,
        val rect: RectF,
        val isRound: Boolean,
        private val labelProvider: (ControllerProfile) -> String,
        private val colorProvider: (ControllerProfile) -> Int,
        initialProfile: ControllerProfile
    ) {
        var btnLabel: String = labelProvider(initialProfile)
            private set
        var btnColor: Int = colorProvider(initialProfile)
            private set

        fun updateForProfile(profile: ControllerProfile) {
            btnLabel = labelProvider(profile)
            btnColor = colorProvider(profile)
        }
    }

    var onStateChanged: ((GamepadState) -> Unit)? = null
    var onHapticTick: (() -> Unit)? = null
    var onExitRequested: (() -> Unit)? = null
    var onConnectionHudClicked: (() -> Unit)? = null
    var onGyroCycleRequested: (() -> Unit)? = null
    var onInputModeCycleRequested: (() -> Unit)? = null
    var onGyroRecenterRequested: (() -> Unit)? = null
    var onSettingsRequested: (() -> Unit)? = null

    private var profile: ControllerProfile = ControllerProfile.UNIVERSAL_XBOX
    private var controlLayout: ControlLayout = ControlLayout.PRO_STANDARD
    private var gyroMode: GyroMode = GyroMode.OFF
    private var hidInputMode: HidInputMode = HidInputMode.GAMEPAD
    private var floatingSticksEnabled: Boolean = true
    private var deadzone: Float = 0.12f
    private var snapshot: HidServiceSnapshot = HidServiceSnapshot()

    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(12f)

    // Pre-allocated parallel pointer tracking arrays (zero allocations in onTouchEvent)
    private val pointerIds = IntArray(MAX_POINTERS) { -1 }
    private val pointerZones = IntArray(MAX_POINTERS) { ZONE_NONE }
    private val pointerBits = IntArray(MAX_POINTERS) { -1 }
    private val pointerDownX = FloatArray(MAX_POINTERS)
    private val pointerDownY = FloatArray(MAX_POINTERS)
    private val pointerLastX = FloatArray(MAX_POINTERS)
    private val pointerLastY = FloatArray(MAX_POINTERS)
    private val pointerMovedBeyondSlop = BooleanArray(MAX_POINTERS)
    private val wheelAnchorAngleRad = FloatArray(MAX_POINTERS)
    private val lastWheelHapticBucket = IntArray(MAX_POINTERS)

    // Hit-test scratch outputs (zero allocations)
    private var hitZone = ZONE_NONE
    private var hitBit = -1

    // Normalize-circle scratch outputs (zero allocations)
    private var normOutX = 0f
    private var normOutY = 0f

    // Layout geometry
    private var unitSize = 60f
    private var lastMetrics: LayoutScaleMetrics? = null
    private var hasLeftStick = true
    private var hasRightStick = true
    private var hasDpad = true
    private var hasSteeringWheel = false
    private var isTallPedalMode = false

    private var restLeftCenterX = 0f
    private var restLeftCenterY = 0f
    private var activeLeftAnchorX = 0f
    private var activeLeftAnchorY = 0f

    private var restRightCenterX = 0f
    private var restRightCenterY = 0f
    private var activeRightAnchorX = 0f
    private var activeRightAnchorY = 0f

    private var stickOuterRadius = 110f
    private var stickKnobRadius = 46f

    private val leftStickZoneRect = RectF()
    private val rightStickZoneRect = RectF()

    private var dpadCenterX = 0f
    private var dpadCenterY = 0f
    private var dpadRadius = 96f

    private var wheelCenterX = 0f
    private var wheelCenterY = 0f
    private var wheelRadius = 150f

    private val leftTriggerRect = RectF()
    private val rightTriggerRect = RectF()

    private val hudConnRect = RectF()
    private val hudInputModeRect = RectF()
    private val hudGyroRect = RectF()
    private val hudGyroRecenterRect = RectF()
    private val hudSettingsRect = RectF()
    private val hudExitRect = RectF()

    private val buttons = ArrayList<ButtonControl>(16)

    // Touch input state
    private var leftStickX = 0f
    private var leftStickY = 0f
    private var rightStickX = 0f
    private var rightStickY = 0f
    private var dpadDx = 0f
    private var dpadDy = 0f
    private var currentHat = HidDescriptors.HAT_NEUTRAL
    private var touchButtonsMask = 0
    private var touchLeftTrigger = 0f
    private var touchRightTrigger = 0f

    // External (gyro + volume key) input state
    private var extGyroLeftX = 0f
    private var extGyroRightX = 0f
    private var extGyroRightY = 0f
    private var extKeyButtonsMask = 0
    private var extKeyLeftTrigger = 0f
    private var extKeyRightTrigger = 0f

    // Last emitted state cache to avoid redundant allocations / reports
    private var hasEmittedOnce = false
    private var lastEmittedButtons = 0
    private var lastEmittedHat = HidDescriptors.HAT_NEUTRAL
    private var lastEmittedLeftX = 0f
    private var lastEmittedLeftY = 0f
    private var lastEmittedRightX = 0f
    private var lastEmittedRightY = 0f
    private var lastEmittedLeftTrig = 0f
    private var lastEmittedRightTrig = 0f

    // Pre-allocated drawing objects (zero allocations in onDraw)
    private val tempRect = RectF()
    private val hudTextSb = StringBuilder(96)
    private val triggerTextSb = StringBuilder(24)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF263244.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val fillSurfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val deadzonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x4400E5FF
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val stickZoneHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1800E5FF
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0D1117.toInt() }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF1F5F9.toInt()
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF94A3B8.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEB0A0F1A.toInt() }
    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF1F5F9.toInt()
        textAlign = Paint.Align.LEFT
    }
    private val hudCenterTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF1F5F9.toInt()
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dpadActivePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stickHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbcapPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbcapActivePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stickWellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hardwareRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF334155.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
    }
    private val pedalFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cachedShaderOuterR = -1f
    private var cachedShaderKnobR = -1f
    private var cachedShaderAccent = 0
    private var stickHaloShader: Shader? = null
    private var stickWellShader: Shader? = null
    private var knobIdleShader: Shader? = null
    private var knobActiveShader: Shader? = null
    private val wheelSpokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF334155.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val wheelMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00E5FF.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    fun setProfile(newProfile: ControllerProfile) {
        if (profile == newProfile) return
        profile = newProfile
        refreshButtonCaches()
        invalidate()
    }

    fun setLayout(newLayout: ControlLayout) {
        if (controlLayout == newLayout) return
        controlLayout = newLayout
        clearAllPointers()
        resetTouchInputs()
        if (width > 0 && height > 0) {
            buildGeometryForLayout(width, height)
        }
        emitStateIfChanged(force = true)
        invalidate()
    }

    fun setFloatingSticksEnabled(enabled: Boolean) {
        floatingSticksEnabled = enabled
        if (!enabled) {
            activeLeftAnchorX = restLeftCenterX
            activeLeftAnchorY = restLeftCenterY
            activeRightAnchorX = restRightCenterX
            activeRightAnchorY = restRightCenterY
        }
        invalidate()
    }

    fun setGyroMode(mode: GyroMode) {
        if (gyroMode == mode) return
        gyroMode = mode
        if (width > 0 && height > 0) {
            val metrics = lastMetrics ?: ControllerLayoutScale.compute(
                width.toFloat(),
                height.toFloat(),
                resources.displayMetrics.density
            )
            layoutHudRects(width.toFloat(), metrics)
        }
        invalidate()
    }

    fun setHidInputMode(mode: HidInputMode) {
        if (hidInputMode == mode) return
        hidInputMode = mode
        invalidate()
    }

    fun setDeadzone(fraction: Float) {
        deadzone = if (fraction.isFinite()) fraction.coerceIn(0.05f, 0.30f) else 0.12f
        invalidate()
    }

    fun updateConnectionHud(newSnapshot: HidServiceSnapshot) {
        snapshot = newSnapshot
        hidInputMode = newSnapshot.hidInputMode
        if (profile != newSnapshot.activeProfile) {
            profile = newSnapshot.activeProfile
            refreshButtonCaches()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            invalidate()
        } else {
            postInvalidate()
        }
    }

    private fun refreshButtonCaches() {
        for (i in 0 until buttons.size) {
            buttons[i].updateForProfile(profile)
        }
    }

    fun setExternalInputs(
        gyroLeftX: Float,
        gyroRightX: Float,
        gyroRightY: Float,
        keyButtonsMask: Int,
        keyLeftTrigger: Float,
        keyRightTrigger: Float
    ) {
        extGyroLeftX = if (gyroLeftX.isFinite()) gyroLeftX.coerceIn(-1f, 1f) else 0f
        extGyroRightX = if (gyroRightX.isFinite()) gyroRightX.coerceIn(-1f, 1f) else 0f
        extGyroRightY = if (gyroRightY.isFinite()) gyroRightY.coerceIn(-1f, 1f) else 0f
        extKeyButtonsMask = keyButtonsMask
        extKeyLeftTrigger = if (keyLeftTrigger.isFinite()) keyLeftTrigger.coerceIn(0f, 1f) else 0f
        extKeyRightTrigger = if (keyRightTrigger.isFinite()) keyRightTrigger.coerceIn(0f, 1f) else 0f
        emitStateIfChanged(force = false)
        invalidate()
    }

    fun forceEmitCurrentState() {
        emitStateIfChanged(force = true)
    }

    fun resetAllInputsAndNotify() {
        clearAllPointers()
        resetTouchInputs()
        extGyroLeftX = 0f
        extGyroRightX = 0f
        extGyroRightY = 0f
        extKeyButtonsMask = 0
        extKeyLeftTrigger = 0f
        extKeyRightTrigger = 0f
        activeLeftAnchorX = restLeftCenterX
        activeLeftAnchorY = restLeftCenterY
        activeRightAnchorX = restRightCenterX
        activeRightAnchorY = restRightCenterY
        emitStateIfChanged(force = true)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        resetAllInputsAndNotify()
        buildGeometryForLayout(w, h)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            resetAllInputsAndNotify()
        }
    }

    override fun onDetachedFromWindow() {
        clearAllPointers()
        resetTouchInputs()
        extGyroLeftX = 0f
        extGyroRightX = 0f
        extGyroRightY = 0f
        extKeyButtonsMask = 0
        extKeyLeftTrigger = 0f
        extKeyRightTrigger = 0f
        emitStateIfChanged(force = true)
        super.onDetachedFromWindow()
    }

    private fun buildGeometryForLayout(w: Int, h: Int) {
        val wf = w.toFloat()
        val hf = h.toFloat()
        val m = ControllerLayoutScale.compute(wf, hf, resources.displayMetrics.density)
        lastMetrics = m
        val unit = m.unit
        unitSize = unit

        buttons.clear()

        // Top HUD Pills (separated non-overlapping pills centered between shoulder triggers)
        val topMargin = m.topMargin
        val hudH = m.hudHeight
        val trigMarginX = wf * 0.04f
        val trigW = m.triggerWidth
        layoutHudRects(wf, m)

        // Center Select / Home / Start pill row
        val sysW = m.sysBtnWidth
        val sysH = m.sysBtnHeight
        val sysY = topMargin + hudH + unit * 0.24f
        addRectButton(GamepadButtons.BIT_SELECT, wf * 0.50f - sysW * 1.72f, sysY, wf * 0.50f - sysW * 0.72f, sysY + sysH, { it.selectLabel }, { it.secondaryColorHex })
        addRectButton(GamepadButtons.BIT_HOME, wf * 0.50f - sysW * 0.50f, sysY, wf * 0.50f + sysW * 0.50f, sysY + sysH, { it.homeLabel }, { it.accentColorHex })
        addRectButton(GamepadButtons.BIT_START, wf * 0.50f + sysW * 0.72f, sysY, wf * 0.50f + sysW * 1.72f, sysY + sysH, { it.startLabel }, { it.secondaryColorHex })

        when (controlLayout) {
            ControlLayout.PRO_STANDARD -> buildProStandardLayout(wf, hf, m, topMargin, trigMarginX, trigW)
            ControlLayout.RACING_WHEEL -> buildRacingWheelLayout(wf, hf, m, topMargin, trigMarginX, trigW)
            ControlLayout.ARCADE_FIGHTER -> buildArcadeFighterLayout(wf, hf, m, topMargin, trigMarginX, trigW)
        }

        activeLeftAnchorX = restLeftCenterX
        activeLeftAnchorY = restLeftCenterY
        activeRightAnchorX = restRightCenterX
        activeRightAnchorY = restRightCenterY
    }

    private fun layoutHudRects(
        wf: Float,
        m: LayoutScaleMetrics
    ) {
        val unit = m.unit
        val topMargin = m.topMargin
        val hudH = m.hudHeight
        val trigMarginX = wf * 0.04f
        val trigW = m.triggerWidth
        val leftShoulderRight = trigMarginX + trigW
        val rightShoulderLeft = wf - trigMarginX - trigW
        val hudSpanLeft = max(wf * 0.19f, leftShoulderRight + unit * 0.18f)
        val hudSpanRight = min(wf * 0.81f, rightShoulderLeft - unit * 0.18f)
        val hudGap = unit * 0.13f
        val maxHudTotalWidth = (rightShoulderLeft - leftShoulderRight - unit * 0.32f).coerceAtLeast(unit * 4.2f)
        val hudTotalWidth = min((hudSpanRight - hudSpanLeft).coerceAtLeast(unit * 4.2f), maxHudTotalWidth)

        val recenterActive = gyroMode != GyroMode.OFF
        val iconW = hudH * 1.12f
        val numGaps = if (recenterActive) 5 else 4
        val fixedIconsW = iconW * (if (recenterActive) 3 else 2)
        val flexAvail = (hudTotalWidth - fixedIconsW - hudGap * numGaps).coerceAtLeast(unit * 2.8f)
        val connW = flexAvail * 0.48f
        val modeW = flexAvail * 0.25f
        val gyroW = flexAvail - connW - modeW

        val totalUsedW = connW + modeW + gyroW + fixedIconsW + hudGap * numGaps
        val startX = (wf - totalUsedW) * 0.5f

        hudConnRect.set(startX, topMargin, startX + connW, topMargin + hudH)
        hudInputModeRect.set(hudConnRect.right + hudGap, topMargin, hudConnRect.right + hudGap + modeW, topMargin + hudH)
        hudGyroRect.set(hudInputModeRect.right + hudGap, topMargin, hudInputModeRect.right + hudGap + gyroW, topMargin + hudH)
        val nextX: Float
        if (recenterActive) {
            hudGyroRecenterRect.set(
                hudGyroRect.right + hudGap,
                topMargin,
                hudGyroRect.right + hudGap + iconW,
                topMargin + hudH
            )
            nextX = hudGyroRecenterRect.right + hudGap
        } else {
            hudGyroRecenterRect.setEmpty()
            nextX = hudGyroRect.right + hudGap
        }
        hudSettingsRect.set(nextX, topMargin, nextX + iconW, topMargin + hudH)
        hudExitRect.set(
            hudSettingsRect.right + hudGap,
            topMargin,
            hudSettingsRect.right + hudGap + iconW,
            topMargin + hudH
        )
    }

    private fun buildProStandardLayout(
        wf: Float,
        hf: Float,
        m: LayoutScaleMetrics,
        topMargin: Float,
        trigMarginX: Float,
        trigW: Float
    ) {
        val unit = m.unit
        hasLeftStick = true
        hasRightStick = true
        hasDpad = true
        hasSteeringWheel = false
        isTallPedalMode = false

        val pro = ControllerLayoutScale.solveProLayout(wf, hf, m)
        stickOuterRadius = pro.stickOuterRadius
        stickKnobRadius = pro.stickKnobRadius
        dpadRadius = pro.dpadRadius

        restLeftCenterX = pro.leftStickX
        restLeftCenterY = pro.leftStickY

        dpadCenterX = pro.dpadCenterX
        dpadCenterY = pro.dpadCenterY

        restRightCenterX = pro.rightStickX
        restRightCenterY = pro.rightStickY

        val faceCenterX = pro.faceCenterX
        val faceCenterY = pro.faceCenterY
        val faceOffset = pro.faceOffset
        val faceBtnR = pro.faceBtnRadius

        // Analog L2 / R2 bars + digital L1 / R1 bumpers scaled by screen size
        val trigH = m.triggerHeight
        val bumpH = m.bumperHeight
        val bumpY = topMargin + trigH + unit * 0.14f
        leftTriggerRect.set(trigMarginX, topMargin, trigMarginX + trigW, topMargin + trigH)
        rightTriggerRect.set(wf - trigMarginX - trigW, topMargin, wf - trigMarginX, topMargin + trigH)

        addRectButton(GamepadButtons.BIT_L1, trigMarginX, bumpY, trigMarginX + trigW, bumpY + bumpH, { it.l1Label }, { it.accentColorHex })
        addRectButton(GamepadButtons.BIT_R1, wf - trigMarginX - trigW, bumpY, wf - trigMarginX, bumpY + bumpH, { it.r1Label }, { it.accentColorHex })

        // Extended floating stick quadrants kept strictly clear of D-Pad & West button
        val leftZoneLeft = unit * 0.22f
        val leftZoneTop = bumpY + bumpH + unit * 0.16f
        val leftZoneRight = pro.leftZoneRight
        val leftZoneBottom = max(leftZoneTop + unit, hf - unit * 0.20f)
        leftStickZoneRect.set(leftZoneLeft, leftZoneTop, leftZoneRight, leftZoneBottom)

        val rightZoneLeft = pro.rightZoneLeft
        val rightZoneTop = hf * 0.38f
        val rightZoneRight = pro.rightZoneRight
        val rightZoneBottom = max(rightZoneTop + unit, hf - unit * 0.20f)
        rightStickZoneRect.set(rightZoneLeft, rightZoneTop, rightZoneRight, rightZoneBottom)

        // Face buttons diamond
        addRoundButton(GamepadButtons.BIT_SOUTH, faceCenterX, faceCenterY + faceOffset, faceBtnR, { it.southLabel }, { it.accentColorHex })
        addRoundButton(GamepadButtons.BIT_EAST, faceCenterX + faceOffset, faceCenterY, faceBtnR, { it.eastLabel }, { 0xFFEF4444.toInt() })
        addRoundButton(GamepadButtons.BIT_WEST, faceCenterX - faceOffset, faceCenterY, faceBtnR, { it.westLabel }, { 0xFF38BDF8.toInt() })
        addRoundButton(GamepadButtons.BIT_NORTH, faceCenterX, faceCenterY - faceOffset, faceBtnR, { it.northLabel }, { 0xFFF59E0B.toInt() })

        // L3 & R3 placed cleanly above floating stick quadrants in the upper-inner pockets
        val thumbR = pro.thumbBtnRadius
        val sysRowY = topMargin + m.hudHeight + unit * 0.24f + m.sysBtnHeight * 0.5f
        val sysHalfOuter = m.sysBtnWidth * 1.72f
        val leftPocketCenter = ((trigMarginX + trigW) + (wf * 0.50f - sysHalfOuter)) * 0.5f
        val rightPocketCenter = ((wf * 0.50f + sysHalfOuter) + (wf - trigMarginX - trigW)) * 0.5f
        addRoundButton(GamepadButtons.BIT_L3, leftPocketCenter, sysRowY, thumbR, { "L3" }, { it.secondaryColorHex })
        addRoundButton(GamepadButtons.BIT_R3, rightPocketCenter, sysRowY, thumbR, { "R3" }, { it.secondaryColorHex })
    }

    private fun buildRacingWheelLayout(
        wf: Float,
        hf: Float,
        m: LayoutScaleMetrics,
        topMargin: Float,
        trigMarginX: Float,
        trigW: Float
    ) {
        val unit = m.unit
        hasLeftStick = false
        hasRightStick = false
        hasDpad = false
        hasSteeringWheel = true
        isTallPedalMode = true

        wheelCenterX = wf * 0.20f
        wheelCenterY = hf * 0.62f
        wheelRadius = m.wheelRadius

        // L1 / R1 paddle shifters
        val paddleY = topMargin + unit * 0.14f
        val paddleH = max(m.bumperHeight, unit * 0.85f)
        addRectButton(GamepadButtons.BIT_L1, trigMarginX, paddleY, trigMarginX + trigW, paddleY + paddleH, { it.l1Label }, { it.accentColorHex })
        addRectButton(GamepadButtons.BIT_R1, wf - trigMarginX - trigW, paddleY, wf - trigMarginX, paddleY + paddleH, { it.r1Label }, { it.accentColorHex })

        // Tall vertical Brake (L2) and Throttle (R2) analog slide gauges
        val pedalW = m.pedalWidth
        val pedalH = m.pedalHeight
        val pedalTop = hf * 0.56f - pedalH * 0.45f
        val r2Right = wf - trigMarginX
        val l2Right = r2Right - pedalW - unit * 0.42f
        leftTriggerRect.set(l2Right - pedalW, pedalTop, l2Right, pedalTop + pedalH)
        rightTriggerRect.set(r2Right - pedalW, pedalTop, r2Right, pedalTop + pedalH)

        // Scaled A/B/X/Y diamond in center-right
        val faceCenterX = wf * 0.53f
        val faceCenterY = hf * 0.64f
        val faceOffset = m.racingFaceOffset
        val faceBtnR = m.racingFaceBtnRadius
        addRoundButton(GamepadButtons.BIT_SOUTH, faceCenterX, faceCenterY + faceOffset, faceBtnR, { it.southLabel }, { it.accentColorHex })
        addRoundButton(GamepadButtons.BIT_EAST, faceCenterX + faceOffset, faceCenterY, faceBtnR, { it.eastLabel }, { 0xFFEF4444.toInt() })
        addRoundButton(GamepadButtons.BIT_WEST, faceCenterX - faceOffset, faceCenterY, faceBtnR, { it.westLabel }, { 0xFF38BDF8.toInt() })
        addRoundButton(GamepadButtons.BIT_NORTH, faceCenterX, faceCenterY - faceOffset, faceBtnR, { it.northLabel }, { 0xFFF59E0B.toInt() })
    }

    private fun buildArcadeFighterLayout(
        wf: Float,
        hf: Float,
        m: LayoutScaleMetrics,
        topMargin: Float,
        trigMarginX: Float,
        trigW: Float
    ) {
        hasLeftStick = false
        hasRightStick = false
        hasDpad = true
        hasSteeringWheel = false
        isTallPedalMode = false

        // Oversized 8-way fight D-pad on left scaled for screen size
        dpadCenterX = wf * 0.22f
        dpadCenterY = hf * 0.63f
        dpadRadius = m.arcadeDpadRadius

        // Analog L2 / R2 bars in upper corners
        val trigH = m.triggerHeight
        leftTriggerRect.set(trigMarginX, topMargin, trigMarginX + trigW, topMargin + trigH)
        rightTriggerRect.set(wf - trigMarginX - trigW, topMargin, wf - trigMarginX, topMargin + trigH)

        // 6-button 2x3 fight grid on right (Top: X, Y, RB | Bottom: A, B, LB)
        val colSpacing = m.arcadeColSpacing
        val rowSpacing = m.arcadeRowSpacing
        val gridRightCenter = wf * 0.875f
        val col1X = gridRightCenter - colSpacing * 2f
        val col2X = gridRightCenter - colSpacing
        val col3X = gridRightCenter
        val row1Y = hf * 0.52f
        val row2Y = row1Y + rowSpacing
        val fightBtnR = m.arcadeBtnRadius

        addRoundButton(GamepadButtons.BIT_WEST, col1X, row1Y, fightBtnR, { it.westLabel }, { 0xFF38BDF8.toInt() })
        addRoundButton(GamepadButtons.BIT_NORTH, col2X, row1Y, fightBtnR, { it.northLabel }, { 0xFFF59E0B.toInt() })
        addRoundButton(GamepadButtons.BIT_R1, col3X, row1Y, fightBtnR, { it.r1Label }, { it.accentColorHex })

        addRoundButton(GamepadButtons.BIT_SOUTH, col1X, row2Y, fightBtnR, { it.southLabel }, { it.accentColorHex })
        addRoundButton(GamepadButtons.BIT_EAST, col2X, row2Y, fightBtnR, { it.eastLabel }, { 0xFFEF4444.toInt() })
        addRoundButton(GamepadButtons.BIT_L1, col3X, row2Y, fightBtnR, { it.l1Label }, { it.secondaryColorHex })
    }

    private fun addRectButton(
        bit: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        labelProvider: (ControllerProfile) -> String,
        colorProvider: (ControllerProfile) -> Int
    ) {
        buttons.add(ButtonControl(bit, RectF(left, top, right, bottom), false, labelProvider, colorProvider, profile))
    }

    private fun addRoundButton(
        bit: Int,
        cx: Float,
        cy: Float,
        radius: Float,
        labelProvider: (ControllerProfile) -> String,
        colorProvider: (ControllerProfile) -> Int
    ) {
        buttons.add(
            ButtonControl(
                bit,
                RectF(cx - radius, cy - radius, cx + radius, cy + radius),
                true,
                labelProvider,
                colorProvider,
                profile
            )
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        drawHud(canvas)

        val (drawLx, drawLy) = LayoutInputOptimizer.buildLayoutAwareAxes(
            layout = controlLayout,
            rawLeftX = leftStickX,
            rawLeftY = leftStickY,
            dpadDx = dpadDx,
            dpadDy = dpadDy,
            hatSwitch = currentHat,
            deadzone = deadzone
        )
        val (drawRx, drawRy) = LayoutInputOptimizer.applyRadialDeadzone(rightStickX, rightStickY, deadzone)
        val mergedLeftX = GyroMath.mergeStickAxis(drawLx, extGyroLeftX)
        val mergedRightX = GyroMath.mergeStickAxis(drawRx, extGyroRightX)
        val mergedRightY = GyroMath.mergeStickAxis(drawRy, extGyroRightY)
        val mergedLeftTrig = max(touchLeftTrigger, extKeyLeftTrigger)
        val mergedRightTrig = max(touchRightTrigger, extKeyRightTrigger)
        var mergedButtons = touchButtonsMask or extKeyButtonsMask
        if (mergedLeftTrig >= 0.5f) mergedButtons = mergedButtons or (1 shl GamepadButtons.BIT_L2)
        if (mergedRightTrig >= 0.5f) mergedButtons = mergedButtons or (1 shl GamepadButtons.BIT_R2)

        if (hasLeftStick) {
            if (floatingSticksEnabled) {
                canvas.drawRoundRect(leftStickZoneRect, 24f, 24f, stickZoneHintPaint)
            }
            drawStick(canvas, activeLeftAnchorX, activeLeftAnchorY, mergedLeftX, drawLy)
        }
        if (hasRightStick) {
            if (floatingSticksEnabled) {
                canvas.drawRoundRect(rightStickZoneRect, 24f, 24f, stickZoneHintPaint)
            }
            drawStick(canvas, activeRightAnchorX, activeRightAnchorY, mergedRightX, mergedRightY)
        }
        if (hasSteeringWheel) {
            drawSteeringWheel(canvas, mergedLeftX)
        }
        if (hasDpad) {
            drawDpad(canvas)
        }

        drawAnalogTrigger(
            canvas,
            leftTriggerRect,
            mergedLeftTrig,
            profile.l2Label,
            if (isTallPedalMode) "BRAKE" else null,
            profile.secondaryColorHex
        )
        drawAnalogTrigger(
            canvas,
            rightTriggerRect,
            mergedRightTrig,
            profile.r2Label,
            if (isTallPedalMode) "GAS" else null,
            profile.accentColorHex
        )
        drawButtons(canvas, mergedButtons)
    }

    private fun drawHud(canvas: Canvas) {
        // 1) Connection Status Pill: [● Wi-Fi • Host • 62Hz ▾] or Standby
        canvas.drawRoundRect(hudConnRect, 20f, 20f, hudPaint)
        ringPaint.strokeWidth = 2.5f
        ringPaint.color = 0xFF1F293B.toInt()
        canvas.drawRoundRect(hudConnRect, 20f, 20f, ringPaint)

        val isWifi = snapshot.transportMode == TransportMode.WIFI_XINPUT
        dotPaint.color = if (isWifi) {
            when (snapshot.wifiState) {
                WifiConnectionState.CONNECTED -> 0xFF10B981.toInt()
                WifiConnectionState.CONNECTING, WifiConnectionState.DISCOVERING -> 0xFFF59E0B.toInt()
                WifiConnectionState.ERROR -> 0xFFEF4444.toInt()
                WifiConnectionState.IDLE -> 0xFF00E5FF.toInt()
            }
        } else {
            when (snapshot.state) {
                HidConnectionState.CONNECTED -> 0xFF10B981.toInt()
                HidConnectionState.CONNECTING, HidConnectionState.REGISTERING -> 0xFFF59E0B.toInt()
                HidConnectionState.ERROR,
                HidConnectionState.BT_DISABLED,
                HidConnectionState.UNSUPPORTED -> 0xFFEF4444.toInt()
                else -> 0xFF00E5FF.toInt()
            }
        }
        val dotR = 8f
        canvas.drawCircle(hudConnRect.left + 22f, hudConnRect.centerY(), dotR, dotPaint)

        hudTextSb.setLength(0)
        if (isWifi) {
            val isWifiLive = snapshot.wifiState == WifiConnectionState.CONNECTED
            hudTextSb.append("Wi-Fi • ")
            val wifiName = snapshot.connectedWifiHost?.pcName
            hudTextSb.append(wifiName ?: snapshot.wifiState.label)
            hudTextSb.append(" • ")
            if (isWifiLive && snapshot.reportHz > 0) {
                hudTextSb.append(snapshot.reportHz)
                hudTextSb.append("Hz")
            } else if (!isWifiLive) {
                hudTextSb.append("Tap to Connect")
            } else {
                hudTextSb.append("Standby")
            }
        } else {
            val isBtLive = snapshot.state == HidConnectionState.CONNECTED
            hudTextSb.append("BT • ")
            val btLabel = snapshot.connectedDeviceName
                ?: if (snapshot.state == HidConnectionState.REGISTERING) "Preparing HID" else snapshot.state.label
            hudTextSb.append(btLabel)
            hudTextSb.append(" • ")
            if (isBtLive && snapshot.reportHz > 0) {
                hudTextSb.append(snapshot.reportHz)
                hudTextSb.append("Hz")
            } else if (!isBtLive) {
                hudTextSb.append("Tap to Connect")
            } else {
                hudTextSb.append("Ready")
            }
        }
        hudTextSb.append(" ▾")

        val baseSize = hudConnRect.height() * 0.34f
        hudTextPaint.textSize = baseSize
        val connAvailW = (hudConnRect.width() - 48f).coerceAtLeast(1f)
        val connMeasured = hudTextPaint.measureText(hudTextSb, 0, hudTextSb.length)
        if (connMeasured > connAvailW) {
            hudTextPaint.textSize = baseSize * (connAvailW / connMeasured)
        }
        val connY = hudConnRect.centerY() - (hudTextPaint.descent() + hudTextPaint.ascent()) * 0.5f
        canvas.drawText(hudTextSb, 0, hudTextSb.length, hudConnRect.left + 38f, connY, hudTextPaint)

        // 2) Input Mode Pill: [Mode: Pad / Pad+ / K+M / Desk] (or [Mode: XInput] on Wi-Fi)
        canvas.drawRoundRect(hudInputModeRect, 20f, 20f, hudPaint)
        ringPaint.color = if (!isWifi && hidInputMode != HidInputMode.GAMEPAD) profile.accentColorHex else 0xFF1F293B.toInt()
        canvas.drawRoundRect(hudInputModeRect, 20f, 20f, ringPaint)

        hudTextSb.setLength(0)
        hudTextSb.append("Mode: ")
        hudTextSb.append(if (isWifi) "XInput" else hidInputMode.shortLabel)

        hudCenterTextPaint.color = when {
            isWifi -> 0xFF94A3B8.toInt()
            hidInputMode != HidInputMode.GAMEPAD -> profile.accentColorHex
            else -> 0xFFF1F5F9.toInt()
        }
        hudCenterTextPaint.textSize = baseSize
        val modeZoneW = (hudInputModeRect.width() - 16f).coerceAtLeast(1f)
        val modeMeasured = hudCenterTextPaint.measureText(hudTextSb, 0, hudTextSb.length)
        if (modeMeasured > modeZoneW) {
            hudCenterTextPaint.textSize = baseSize * (modeZoneW / modeMeasured)
        }
        val modeLabelY = hudInputModeRect.centerY() - (hudCenterTextPaint.descent() + hudCenterTextPaint.ascent()) * 0.5f
        canvas.drawText(hudTextSb, 0, hudTextSb.length, hudInputModeRect.centerX(), modeLabelY, hudCenterTextPaint)

        // 3) Gyro Mode Pill: [Gyro: Off/Tilt/Aim]
        canvas.drawRoundRect(hudGyroRect, 20f, 20f, hudPaint)
        ringPaint.color = if (gyroMode != GyroMode.OFF) profile.secondaryColorHex else 0xFF1F293B.toInt()
        canvas.drawRoundRect(hudGyroRect, 20f, 20f, ringPaint)

        hudTextSb.setLength(0)
        hudTextSb.append("Gyro: ")
        hudTextSb.append(gyroMode.shortLabel)

        hudCenterTextPaint.color = if (gyroMode != GyroMode.OFF) profile.secondaryColorHex else 0xFFF1F5F9.toInt()
        hudCenterTextPaint.textSize = baseSize
        val gyroLabelZoneW = (hudGyroRect.width() - 16f).coerceAtLeast(1f)
        val gyroMeasured = hudCenterTextPaint.measureText(hudTextSb, 0, hudTextSb.length)
        if (gyroMeasured > gyroLabelZoneW) {
            hudCenterTextPaint.textSize = baseSize * (gyroLabelZoneW / gyroMeasured)
        }
        val gyroLabelY = hudGyroRect.centerY() - (hudCenterTextPaint.descent() + hudCenterTextPaint.ascent()) * 0.5f
        canvas.drawText(hudTextSb, 0, hudTextSb.length, hudGyroRect.centerX(), gyroLabelY, hudCenterTextPaint)

        // 3) Separate Gyro Recenter Pill: [↻] (only when Gyro != OFF)
        if (gyroMode != GyroMode.OFF && hudGyroRecenterRect.width() > 1f) {
            canvas.drawRoundRect(hudGyroRecenterRect, 20f, 20f, hudPaint)
            ringPaint.color = profile.secondaryColorHex
            canvas.drawRoundRect(hudGyroRecenterRect, 20f, 20f, ringPaint)

            hudCenterTextPaint.color = profile.secondaryColorHex
            hudCenterTextPaint.textSize = hudGyroRecenterRect.height() * 0.44f
            val recY = hudGyroRecenterRect.centerY() - (hudCenterTextPaint.descent() + hudCenterTextPaint.ascent()) * 0.5f
            canvas.drawText(ICON_RECENTER, hudGyroRecenterRect.centerX(), recY, hudCenterTextPaint)
        }

        // 4) Settings Pill: [⚙]
        canvas.drawRoundRect(hudSettingsRect, 20f, 20f, hudPaint)
        ringPaint.color = 0xFF1F293B.toInt()
        canvas.drawRoundRect(hudSettingsRect, 20f, 20f, ringPaint)

        hudCenterTextPaint.color = 0xFFF1F5F9.toInt()
        hudCenterTextPaint.textSize = hudSettingsRect.height() * 0.44f
        val settingsY = hudSettingsRect.centerY() - (hudCenterTextPaint.descent() + hudCenterTextPaint.ascent()) * 0.5f
        canvas.drawText(ICON_SETTINGS, hudSettingsRect.centerX(), settingsY, hudCenterTextPaint)

        // 5) Exit Pill: [✕]
        canvas.drawRoundRect(hudExitRect, 20f, 20f, hudPaint)
        ringPaint.color = 0xFF334155.toInt()
        canvas.drawRoundRect(hudExitRect, 20f, 20f, ringPaint)

        hudCenterTextPaint.color = 0xFFEF4444.toInt()
        hudCenterTextPaint.textSize = hudExitRect.height() * 0.40f
        val exitY = hudExitRect.centerY() - (hudCenterTextPaint.descent() + hudCenterTextPaint.ascent()) * 0.5f
        canvas.drawText(ICON_EXIT, hudExitRect.centerX(), exitY, hudCenterTextPaint)

        ringPaint.strokeWidth = 4f
    }

    private fun ensureStickShaders() {
        val accent = profile.accentColorHex
        if (stickHaloShader != null &&
            cachedShaderOuterR == stickOuterRadius &&
            cachedShaderKnobR == stickKnobRadius &&
            cachedShaderAccent == accent
        ) {
            return
        }
        val outerR = stickOuterRadius.coerceAtLeast(1f)
        val knobR = stickKnobRadius.coerceAtLeast(1f)
        cachedShaderOuterR = stickOuterRadius
        cachedShaderKnobR = stickKnobRadius
        cachedShaderAccent = accent

        val haloStrong = (accent and 0x00FFFFFF) or 0x55000000
        val haloMid = (accent and 0x00FFFFFF) or 0x1A000000
        stickHaloShader = RadialGradient(
            0f,
            0f,
            outerR,
            intArrayOf(haloStrong, haloMid, Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        stickWellShader = RadialGradient(
            0f,
            0f,
            outerR,
            intArrayOf(0xFF060911.toInt(), 0xFF0A0F1A.toInt(), 0xFF0E1624.toInt()),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        knobIdleShader = RadialGradient(
            -knobR * 0.22f,
            -knobR * 0.28f,
            knobR * 1.15f,
            intArrayOf(0xFF232E40.toInt(), 0xFF131A26.toInt(), 0xFF080C12.toInt()),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
        val activeCenter = mixColor(accent, 0xFFFFFFFF.toInt(), 0.22f)
        val activeEdge = mixColor(accent, 0xFF05070B.toInt(), 0.55f)
        knobActiveShader = RadialGradient(
            -knobR * 0.22f,
            -knobR * 0.28f,
            knobR * 1.15f,
            intArrayOf(activeCenter, accent, activeEdge),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun mixColor(a: Int, b: Int, ratioB: Float): Int {
        val t = ratioB.coerceIn(0f, 1f)
        val r = ((Color.red(a) * (1f - t)) + (Color.red(b) * t)).roundToInt()
        val g = ((Color.green(a) * (1f - t)) + (Color.green(b) * t)).roundToInt()
        val bl = ((Color.blue(a) * (1f - t)) + (Color.blue(b) * t)).roundToInt()
        return Color.rgb(r, g, bl)
    }

    private fun drawStick(canvas: Canvas, cx: Float, cy: Float, normX: Float, normY: Float) {
        ensureStickShaders()
        val deflection = kotlin.math.hypot(normX.toDouble(), normY.toDouble()).toFloat().coerceIn(0f, 1f)

        canvas.save()
        canvas.translate(cx, cy)
        stickWellPaint.shader = stickWellShader
        canvas.drawCircle(0f, 0f, stickOuterRadius, stickWellPaint)
        if (deflection > 0.02f) {
            stickHaloPaint.shader = stickHaloShader
            stickHaloPaint.alpha = (60 + (deflection * 195f)).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(0f, 0f, stickOuterRadius, stickHaloPaint)
        }
        // Cardinal gimbal ticks (N, E, S, W)
        val tickInner = stickOuterRadius * 0.87f
        val tickOuter = stickOuterRadius * 0.97f
        canvas.drawLine(0f, -tickInner, 0f, -tickOuter, tickPaint)
        canvas.drawLine(0f, tickInner, 0f, tickOuter, tickPaint)
        canvas.drawLine(-tickInner, 0f, -tickOuter, 0f, tickPaint)
        canvas.drawLine(tickInner, 0f, tickOuter, 0f, tickPaint)

        hardwareRimPaint.color = if (deflection > 0.05f) {
            mixColor(0xFF263244.toInt(), profile.accentColorHex, deflection * 0.65f)
        } else {
            0xFF222D3E.toInt()
        }
        canvas.drawCircle(0f, 0f, stickOuterRadius, hardwareRimPaint)
        canvas.drawCircle(0f, 0f, stickOuterRadius * deadzone, deadzonePaint)
        canvas.restore()

        val kx = cx + normX * (stickOuterRadius - stickKnobRadius * 0.55f)
        val ky = cy + normY * (stickOuterRadius - stickKnobRadius * 0.55f)
        val isActive = deflection > 0.01f
        canvas.save()
        canvas.translate(kx, ky)
        if (isActive) {
            thumbcapActivePaint.shader = knobActiveShader
            canvas.drawCircle(0f, 0f, stickKnobRadius, thumbcapActivePaint)
        } else {
            thumbcapPaint.shader = knobIdleShader
            canvas.drawCircle(0f, 0f, stickKnobRadius, thumbcapPaint)
        }
        ringPaint.color = if (isActive) profile.accentColorHex else profile.secondaryColorHex
        canvas.drawCircle(0f, 0f, stickKnobRadius, ringPaint)
        // Subtle concave inner dish ring
        hardwareRimPaint.color = if (isActive) 0x55FFFFFF else 0xFF253246.toInt()
        canvas.drawCircle(0f, 0f, stickKnobRadius * 0.60f, hardwareRimPaint)
        canvas.restore()
    }

    private fun drawSteeringWheel(canvas: Canvas, steerX: Float) {
        fillSurfacePaint.color = Color.BLACK
        canvas.drawCircle(wheelCenterX, wheelCenterY, wheelRadius, fillSurfacePaint)

        val rimThickness = wheelRadius * 0.14f
        ringPaint.strokeWidth = rimThickness
        ringPaint.color = if (abs(steerX) > 0.05f) profile.accentColorHex else 0xFF263244.toInt()
        canvas.drawCircle(wheelCenterX, wheelCenterY, wheelRadius - rimThickness * 0.5f, ringPaint)

        // Rotated wheel spokes & top center alignment stripe
        canvas.save()
        canvas.rotate(steerX * 115f, wheelCenterX, wheelCenterY)

        wheelSpokePaint.strokeWidth = wheelRadius * 0.13f
        val innerEdge = wheelRadius * 0.24f
        val outerEdge = wheelRadius - rimThickness
        canvas.drawLine(wheelCenterX - outerEdge, wheelCenterY, wheelCenterX - innerEdge, wheelCenterY, wheelSpokePaint)
        canvas.drawLine(wheelCenterX + innerEdge, wheelCenterY, wheelCenterX + outerEdge, wheelCenterY, wheelSpokePaint)
        canvas.drawLine(wheelCenterX, wheelCenterY + innerEdge, wheelCenterX, wheelCenterY + outerEdge, wheelSpokePaint)

        // Top 12-o'clock motorsport marker
        wheelMarkerPaint.strokeWidth = rimThickness * 0.9f
        wheelMarkerPaint.color = profile.secondaryColorHex
        val markerY = wheelCenterY - (wheelRadius - rimThickness * 0.5f)
        canvas.drawLine(wheelCenterX - wheelRadius * 0.12f, markerY, wheelCenterX + wheelRadius * 0.12f, markerY, wheelMarkerPaint)

        canvas.restore()

        // Inner hub
        val hubR = wheelRadius * 0.28f
        knobPaint.color = 0xFF0D1117.toInt()
        canvas.drawCircle(wheelCenterX, wheelCenterY, hubR, knobPaint)
        ringPaint.strokeWidth = 4f
        ringPaint.color = profile.secondaryColorHex
        canvas.drawCircle(wheelCenterX, wheelCenterY, hubR, ringPaint)

        triggerTextSb.setLength(0)
        triggerTextSb.append((steerX * 100f).roundToInt())
        triggerTextSb.append('%')
        textPaint.color = 0xFFF1F5F9.toInt()
        textPaint.textSize = hubR * 0.56f
        val ty = wheelCenterY - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(triggerTextSb, 0, triggerTextSb.length, wheelCenterX, ty, textPaint)
    }

    private fun drawDpad(canvas: Canvas) {
        fillSurfacePaint.color = 0xFF070A10.toInt()
        canvas.drawCircle(dpadCenterX, dpadCenterY, dpadRadius, fillSurfacePaint)
        ringPaint.color = 0xFF222D3E.toInt()
        canvas.drawCircle(dpadCenterX, dpadCenterY, dpadRadius, ringPaint)

        val armW = dpadRadius * 0.34f
        val armL = dpadRadius * 0.78f
        dpadActivePaint.color = 0xFF111827.toInt()
        canvas.drawRoundRect(dpadCenterX - armW, dpadCenterY - armL, dpadCenterX + armW, dpadCenterY + armL, 12f, 12f, dpadActivePaint)
        canvas.drawRoundRect(dpadCenterX - armL, dpadCenterY - armW, dpadCenterX + armL, dpadCenterY + armW, 12f, 12f, dpadActivePaint)
        hardwareRimPaint.color = 0xFF253246.toInt()
        canvas.drawCircle(dpadCenterX, dpadCenterY, dpadRadius * 0.16f, hardwareRimPaint)

        if (currentHat != HidDescriptors.HAT_NEUTRAL) {
            dpadActivePaint.color = (profile.accentColorHex and 0x00FFFFFF) or 0x44000000
            canvas.drawCircle(
                dpadCenterX + dpadDx * dpadRadius * 0.48f,
                dpadCenterY + dpadDy * dpadRadius * 0.48f,
                dpadRadius * 0.32f,
                dpadActivePaint
            )
            dpadActivePaint.color = profile.accentColorHex
            canvas.drawCircle(
                dpadCenterX + dpadDx * dpadRadius * 0.48f,
                dpadCenterY + dpadDy * dpadRadius * 0.48f,
                dpadRadius * 0.21f,
                dpadActivePaint
            )
        }
    }

    private fun drawAnalogTrigger(
        canvas: Canvas,
        rect: RectF,
        value: Float,
        label: String,
        subLabel: String?,
        accentColor: Int
    ) {
        if (rect.width() <= 0f || rect.height() <= 0f) return

        fillSurfacePaint.color = 0xFF080C14.toInt()
        canvas.drawRoundRect(rect, 16f, 16f, fillSurfacePaint)

        val clamped = value.coerceIn(0f, 1f)
        if (clamped > 0.005f) {
            val fillTop = rect.bottom - rect.height() * clamped
            canvas.save()
            canvas.clipRect(rect.left, fillTop, rect.right, rect.bottom)
            pedalFillPaint.color = accentColor
            canvas.drawRoundRect(rect, 16f, 16f, pedalFillPaint)
            pedalFillPaint.color = 0x33FFFFFF
            canvas.drawRect(rect.left, fillTop, rect.right, (fillTop + 4f).coerceAtMost(rect.bottom), pedalFillPaint)
            canvas.restore()
        }

        if (isTallPedalMode) {
            val notchY = rect.bottom - rect.height() * 0.52f
            tickPaint.color = if (clamped >= 0.52f) 0xCCFFFFFF.toInt() else 0xFF334155.toInt()
            canvas.drawLine(rect.left + 8f, notchY, rect.left + 18f, notchY, tickPaint)
            canvas.drawLine(rect.right - 18f, notchY, rect.right - 8f, notchY, tickPaint)
            tickPaint.color = 0xFF334155.toInt()
        }

        ringPaint.color = if (clamped > 0.02f) accentColor else 0xFF253246.toInt()
        canvas.drawRoundRect(rect, 16f, 16f, ringPaint)

        val pct = (clamped * 100f).roundToInt()
        triggerTextSb.setLength(0)
        triggerTextSb.append(label)
        if (pct > 0) {
            triggerTextSb.append(' ')
            triggerTextSb.append(pct)
            triggerTextSb.append('%')
        }

        textPaint.color = if (clamped >= 0.55f) Color.BLACK else 0xFFF1F5F9.toInt()
        val labelSize = if (isTallPedalMode) rect.width() * 0.24f else rect.height() * 0.34f
        textPaint.textSize = labelSize
        val cy = if (subLabel != null) rect.centerY() - labelSize * 0.45f else rect.centerY()
        val yPos = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(triggerTextSb, 0, triggerTextSb.length, rect.centerX(), yPos, textPaint)

        if (subLabel != null) {
            subTextPaint.color = if (clamped >= 0.55f) Color.BLACK else 0xFF94A3B8.toInt()
            subTextPaint.textSize = labelSize * 0.72f
            val subY = rect.centerY() + labelSize * 0.85f - (subTextPaint.descent() + subTextPaint.ascent()) * 0.5f
            canvas.drawText(subLabel, rect.centerX(), subY, subTextPaint)
        }

        fillSurfacePaint.color = Color.BLACK
    }

    private fun drawButtons(canvas: Canvas, activeMask: Int) {
        for (i in 0 until buttons.size) {
            val btn = buttons[i]
            val pressed = (activeMask and (1 shl btn.bit)) != 0
            val accent = btn.btnColor
            fillSurfacePaint.color = if (pressed) accent else 0xFF0B1018.toInt()
            ringPaint.color = if (pressed) mixColor(accent, 0xFFFFFFFF.toInt(), 0.35f) else accent

            if (btn.isRound) {
                val r = btn.rect.width() * 0.5f
                if (pressed) {
                    dotPaint.color = (accent and 0x00FFFFFF) or 0x44000000
                    canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), r * 1.18f, dotPaint)
                }
                canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), r, fillSurfacePaint)
                canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), r, ringPaint)
                hardwareRimPaint.color = if (pressed) 0x55FFFFFF else 0x1AFFFFFF
                canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), r * 0.82f, hardwareRimPaint)
            } else {
                canvas.drawRoundRect(btn.rect, 16f, 16f, fillSurfacePaint)
                canvas.drawRoundRect(btn.rect, 16f, 16f, ringPaint)
            }

            textPaint.color = if (pressed) Color.BLACK else 0xFFF1F5F9.toInt()
            textPaint.textSize = btn.rect.height() * 0.38f
            val yOffset = (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(btn.btnLabel, btn.rect.centerX(), btn.rect.centerY() - yOffset, textPaint)
        }
        fillSurfacePaint.color = Color.BLACK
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
                if (action == MotionEvent.ACTION_DOWN && event.pointerCount <= 1) {
                    clearAllPointers()
                    resetTouchInputs()
                    activeLeftAnchorX = restLeftCenterX
                    activeLeftAnchorY = restLeftCenterY
                    activeRightAnchorX = restRightCenterX
                    activeRightAnchorY = restRightCenterY
                } else if (pruneOrphanedPointers(event) > 0) {
                    recomputeFromActivePointers(event, skipPointerId = -1)
                }
                if (idx !in 0 until event.pointerCount) return true
                val pointerId = event.getPointerId(idx)
                val x = event.getX(idx)
                val y = event.getY(idx)
                if (!x.isFinite() || !y.isFinite()) return true

                hitTest(x, y)
                if (hitZone != ZONE_NONE && (!isSinglePointerZone(hitZone) || countActivePointersForZone(hitZone) == 0)) {
                    val slot = allocatePointerSlot(pointerId)
                    if (slot >= 0) {
                        pointerZones[slot] = hitZone
                        pointerBits[slot] = hitBit
                        pointerDownX[slot] = x
                        pointerDownY[slot] = y
                        pointerLastX[slot] = x
                        pointerLastY[slot] = y
                        pointerMovedBeyondSlop[slot] = false
                        if (hitZone == ZONE_STEERING_WHEEL) {
                            wheelAnchorAngleRad[slot] = LayoutInputOptimizer.computeAngleRad(
                                x = x,
                                y = y,
                                centerX = wheelCenterX,
                                centerY = wheelCenterY
                            )
                            lastWheelHapticBucket[slot] = 0
                        }

                        if (hitZone == ZONE_BUTTON ||
                            hitZone == ZONE_ANALOG_LEFT ||
                            hitZone == ZONE_ANALOG_RIGHT ||
                            hitZone == ZONE_LEFT_STICK ||
                            hitZone == ZONE_RIGHT_STICK ||
                            hitZone == ZONE_STEERING_WHEEL ||
                            hitZone == ZONE_HUD_CONN ||
                            hitZone == ZONE_HUD_INPUT_MODE ||
                            hitZone == ZONE_HUD_GYRO ||
                            hitZone == ZONE_HUD_GYRO_RECENTER ||
                            hitZone == ZONE_HUD_SETTINGS ||
                            hitZone == ZONE_HUD_EXIT
                        ) {
                            onHapticTick?.invoke()
                        }

                        if (floatingSticksEnabled) {
                            if (hitZone == ZONE_LEFT_STICK && countActivePointersForZone(ZONE_LEFT_STICK) == 1) {
                                anchorFloatingLeftStick(x, y)
                            } else if (hitZone == ZONE_RIGHT_STICK && countActivePointersForZone(ZONE_RIGHT_STICK) == 1) {
                                anchorFloatingRightStick(x, y)
                            }
                        }
                        updatePointerState(slot, x, y, isDown = true)
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                var needsButtonMaskRebuild = false
                val prunedMissingSlots = pruneOrphanedPointers(event) > 0
                for (p in 0 until event.pointerCount) {
                    val pointerId = event.getPointerId(p)
                    val slot = findPointerSlot(pointerId)
                    if (slot < 0) continue
                    val x = event.getX(p)
                    val y = event.getY(p)
                    if (!x.isFinite() || !y.isFinite()) continue
                    pointerLastX[slot] = x
                    pointerLastY[slot] = y
                    if (!pointerMovedBeyondSlop[slot]) {
                        val dx = abs(x - pointerDownX[slot])
                        val dy = abs(y - pointerDownY[slot])
                        if (dx > touchSlopPx || dy > touchSlopPx) {
                            pointerMovedBeyondSlop[slot] = true
                        }
                    }
                    if (pointerZones[slot] == ZONE_BUTTON) {
                        val nextBit = hitTestPlayableButtonBit(x, y)
                        if (nextBit != pointerBits[slot]) {
                            pointerBits[slot] = nextBit
                            needsButtonMaskRebuild = true
                            if (nextBit >= 0) {
                                onHapticTick?.invoke()
                            }
                        }
                    } else {
                        handlePointerMove(slot)
                    }
                }
                if (prunedMissingSlots) {
                    recomputeFromActivePointers(event, skipPointerId = -1)
                } else if (needsButtonMaskRebuild) {
                    rebuildTouchButtonsMaskFromSlots()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (idx !in 0 until event.pointerCount) {
                    if (action == MotionEvent.ACTION_UP) {
                        clearAllPointers()
                        resetTouchInputs()
                        activeLeftAnchorX = restLeftCenterX
                        activeLeftAnchorY = restLeftCenterY
                        activeRightAnchorX = restRightCenterX
                        activeRightAnchorY = restRightCenterY
                        emitStateIfChanged(force = false)
                        invalidate()
                    }
                    return true
                }
                val pointerId = event.getPointerId(idx)
                val slot = findPointerSlot(pointerId)
                val removedZone = if (slot >= 0) pointerZones[slot] else ZONE_NONE
                if (slot >= 0) {
                    clearPointerSlot(slot)
                }

                val x = event.getX(idx)
                val y = event.getY(idx)
                var hudTriggered = false
                if (x.isFinite() && y.isFinite()) {
                    when (removedZone) {
                        ZONE_HUD_CONN -> if (hudConnRect.contains(x, y)) {
                            resetAllInputsAndNotify()
                            performClick()
                            onConnectionHudClicked?.invoke()
                            return true
                        }
                        ZONE_HUD_INPUT_MODE -> if (hudInputModeRect.contains(x, y)) {
                            performClick()
                            onInputModeCycleRequested?.invoke()
                            hudTriggered = true
                        }
                        ZONE_HUD_GYRO_RECENTER -> if (gyroMode != GyroMode.OFF && hudGyroRecenterRect.contains(x, y)) {
                            performClick()
                            onGyroRecenterRequested?.invoke()
                            hudTriggered = true
                        }
                        ZONE_HUD_GYRO -> if (hudGyroRect.contains(x, y)) {
                            performClick()
                            onGyroCycleRequested?.invoke()
                            hudTriggered = true
                        }
                        ZONE_HUD_SETTINGS -> if (hudSettingsRect.contains(x, y)) {
                            resetAllInputsAndNotify()
                            performClick()
                            onSettingsRequested?.invoke()
                            return true
                        }
                        ZONE_HUD_EXIT -> if (hudExitRect.contains(x, y)) {
                            resetAllInputsAndNotify()
                            performClick()
                            onExitRequested?.invoke()
                            return true
                        }
                    }
                }
                if (action == MotionEvent.ACTION_UP) {
                    clearAllPointers()
                    resetTouchInputs()
                    activeLeftAnchorX = restLeftCenterX
                    activeLeftAnchorY = restLeftCenterY
                    activeRightAnchorX = restRightCenterX
                    activeRightAnchorY = restRightCenterY
                } else {
                    pruneOrphanedPointers(event)
                    recomputeFromActivePointers(event, skipPointerId = pointerId)
                }
                if (hudTriggered) {
                    emitStateIfChanged(force = false)
                    invalidate()
                    return true
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                clearAllPointers()
                resetTouchInputs()
                activeLeftAnchorX = restLeftCenterX
                activeLeftAnchorY = restLeftCenterY
                activeRightAnchorX = restRightCenterX
                activeRightAnchorY = restRightCenterY
            }
        }

        emitStateIfChanged(force = false)
        invalidate()
        return true
    }

    private fun anchorFloatingLeftStick(x: Float, y: Float) {
        val margin = stickKnobRadius + unitSize * 0.12f
        val minX = margin.coerceAtMost(width * 0.5f)
        val maxX = max(minX, width - margin)
        val minY = max(hudConnRect.bottom + stickKnobRadius * 0.8f, margin)
        val maxY = max(minY, height - margin)
        activeLeftAnchorX = x.coerceIn(minX, maxX)
        activeLeftAnchorY = y.coerceIn(minY, maxY)
    }

    private fun anchorFloatingRightStick(x: Float, y: Float) {
        val margin = stickKnobRadius + unitSize * 0.12f
        val minX = margin.coerceAtMost(width * 0.5f)
        val maxX = max(minX, width - margin)
        val minY = max(hudConnRect.bottom + stickKnobRadius * 0.8f, margin)
        val maxY = max(minY, height - margin)
        activeRightAnchorX = x.coerceIn(minX, maxX)
        activeRightAnchorY = y.coerceIn(minY, maxY)
    }

    private fun hitTestPlayableButtonBit(x: Float, y: Float): Int {
        for (i in 0 until buttons.size) {
            val btn = buttons[i]
            val inside = if (btn.isRound) {
                val r = btn.rect.width() * 0.56f
                val dx = x - btn.rect.centerX()
                val dy = y - btn.rect.centerY()
                (dx * dx + dy * dy) <= (r * r)
            } else {
                btn.rect.contains(x, y)
            }
            if (inside) return btn.bit
        }
        return -1
    }

    private fun hitTest(x: Float, y: Float) {
        hitZone = ZONE_NONE
        hitBit = -1
        if (!x.isFinite() || !y.isFinite()) return

        if (hudConnRect.contains(x, y)) {
            hitZone = ZONE_HUD_CONN
            return
        }
        if (hudInputModeRect.contains(x, y)) {
            hitZone = ZONE_HUD_INPUT_MODE
            return
        }
        if (gyroMode != GyroMode.OFF && hudGyroRecenterRect.contains(x, y)) {
            hitZone = ZONE_HUD_GYRO_RECENTER
            return
        }
        if (hudGyroRect.contains(x, y)) {
            hitZone = ZONE_HUD_GYRO
            return
        }
        if (hudSettingsRect.contains(x, y)) {
            hitZone = ZONE_HUD_SETTINGS
            return
        }
        if (hudExitRect.contains(x, y)) {
            hitZone = ZONE_HUD_EXIT
            return
        }

        val matchedBtnBit = hitTestPlayableButtonBit(x, y)
        if (matchedBtnBit >= 0) {
            hitZone = ZONE_BUTTON
            hitBit = matchedBtnBit
            return
        }

        val trigPad = unitSize * 0.10f
        if (x in (leftTriggerRect.left - trigPad)..(leftTriggerRect.right + trigPad) &&
            y in (leftTriggerRect.top - trigPad)..(leftTriggerRect.bottom + trigPad)
        ) {
            hitZone = ZONE_ANALOG_LEFT
            return
        }
        if (x in (rightTriggerRect.left - trigPad)..(rightTriggerRect.right + trigPad) &&
            y in (rightTriggerRect.top - trigPad)..(rightTriggerRect.bottom + trigPad)
        ) {
            hitZone = ZONE_ANALOG_RIGHT
            return
        }

        if (hasSteeringWheel && hypot((x - wheelCenterX).toDouble(), (y - wheelCenterY).toDouble()) <= wheelRadius * 1.25) {
            hitZone = ZONE_STEERING_WHEEL
            return
        }

        if (hasDpad && hypot((x - dpadCenterX).toDouble(), (y - dpadCenterY).toDouble()) <= dpadRadius * 1.22) {
            hitZone = ZONE_DPAD
            return
        }

        if (hasLeftStick) {
            val nearRest = hypot((x - activeLeftAnchorX).toDouble(), (y - activeLeftAnchorY).toDouble()) <= stickOuterRadius * 1.40
            if (nearRest || (floatingSticksEnabled && leftStickZoneRect.contains(x, y))) {
                hitZone = ZONE_LEFT_STICK
                return
            }
        }

        if (hasRightStick) {
            val nearRest = hypot((x - activeRightAnchorX).toDouble(), (y - activeRightAnchorY).toDouble()) <= stickOuterRadius * 1.40
            if (nearRest || (floatingSticksEnabled && rightStickZoneRect.contains(x, y))) {
                hitZone = ZONE_RIGHT_STICK
                return
            }
        }
    }

    private fun updatePointerState(slot: Int, x: Float, y: Float, isDown: Boolean) {
        when (pointerZones[slot]) {
            ZONE_LEFT_STICK -> {
                normalizeCircleInto(x - activeLeftAnchorX, y - activeLeftAnchorY, stickOuterRadius)
                leftStickX = normOutX
                leftStickY = normOutY
            }
            ZONE_RIGHT_STICK -> {
                normalizeCircleInto(x - activeRightAnchorX, y - activeRightAnchorY, stickOuterRadius)
                rightStickX = normOutX
                rightStickY = normOutY
            }
            ZONE_DPAD -> {
                normalizeCircleInto(x - dpadCenterX, y - dpadCenterY, dpadRadius)
                dpadDx = normOutX
                dpadDy = normOutY
                val prevHat = currentHat
                currentHat = InputMath.vectorToHatSwitch(normOutX, normOutY)
                if (currentHat != prevHat && currentHat != HidDescriptors.HAT_NEUTRAL) {
                    onHapticTick?.invoke()
                }
            }
            ZONE_STEERING_WHEEL -> {
                leftStickX = LayoutInputOptimizer.computeWheelSteer(
                    touchX = x,
                    touchY = y,
                    downX = pointerDownX[slot],
                    downY = pointerDownY[slot],
                    centerX = wheelCenterX,
                    centerY = wheelCenterY,
                    wheelRadius = wheelRadius,
                    anchorAngleRad = wheelAnchorAngleRad[slot]
                )
                leftStickY = 0f
                val steerBucket = (abs(leftStickX) * 3f).toInt()
                if (!isDown && steerBucket > lastWheelHapticBucket[slot] && steerBucket > 0) {
                    onHapticTick?.invoke()
                }
                lastWheelHapticBucket[slot] = steerBucket
            }
            ZONE_BUTTON -> {
                val bit = pointerBits[slot]
                if (bit >= 0) {
                    touchButtonsMask = touchButtonsMask or (1 shl bit)
                }
            }
            ZONE_ANALOG_LEFT -> {
                val prevTrig = touchLeftTrigger
                touchLeftTrigger = computeAnalogTriggerValue(slot, leftTriggerRect, y, isDown)
                if (!isDown && prevTrig < 0.5f && touchLeftTrigger >= 0.5f) {
                    onHapticTick?.invoke()
                }
            }
            ZONE_ANALOG_RIGHT -> {
                val prevTrig = touchRightTrigger
                touchRightTrigger = computeAnalogTriggerValue(slot, rightTriggerRect, y, isDown)
                if (!isDown && prevTrig < 0.5f && touchRightTrigger >= 0.5f) {
                    onHapticTick?.invoke()
                }
            }
        }
    }

    private fun computeAnalogTriggerValue(slot: Int, rect: RectF, y: Float, isDown: Boolean): Float {
        if (isTallPedalMode && rect.height() > 1f) {
            return LayoutInputOptimizer.computeRacingPedal(y, rect.top, rect.bottom)
        }
        if (isDown || !pointerMovedBeyondSlop[slot]) {
            return 1.0f
        }
        val dragSpan = max(rect.height(), unitSize * 1.9f)
        val deltaDown = (y - pointerDownY[slot]).coerceAtLeast(0f)
        return (1.0f - (deltaDown / dragSpan) * 0.45f).coerceIn(0.55f, 1.0f)
    }

    private fun handlePointerMove(slot: Int) {
        updatePointerState(slot, pointerLastX[slot], pointerLastY[slot], isDown = false)
    }

    private fun recomputeFromActivePointers(event: MotionEvent, skipPointerId: Int) {
        for (p in 0 until event.pointerCount) {
            val pid = event.getPointerId(p)
            if (pid == skipPointerId) continue
            val slot = findPointerSlot(pid)
            if (slot < 0) continue
            val x = event.getX(p)
            val y = event.getY(p)
            if (!x.isFinite() || !y.isFinite()) continue
            pointerLastX[slot] = x
            pointerLastY[slot] = y
            if (!pointerMovedBeyondSlop[slot]) {
                val dx = abs(x - pointerDownX[slot])
                val dy = abs(y - pointerDownY[slot])
                if (dx > touchSlopPx || dy > touchSlopPx) {
                    pointerMovedBeyondSlop[slot] = true
                }
            }
        }

        var hasLeft = false
        var hasRight = false
        var hasActiveDpad = false
        var hasWheel = false
        var hasLeftTrig = false
        var hasRightTrig = false
        var newMask = 0

        for (slot in 0 until MAX_POINTERS) {
            if (pointerIds[slot] == -1) continue
            when (pointerZones[slot]) {
                ZONE_LEFT_STICK -> {
                    hasLeft = true
                    handlePointerMove(slot)
                }
                ZONE_RIGHT_STICK -> {
                    hasRight = true
                    handlePointerMove(slot)
                }
                ZONE_DPAD -> {
                    hasActiveDpad = true
                    handlePointerMove(slot)
                }
                ZONE_STEERING_WHEEL -> {
                    hasWheel = true
                    handlePointerMove(slot)
                }
                ZONE_ANALOG_LEFT -> {
                    hasLeftTrig = true
                    handlePointerMove(slot)
                }
                ZONE_ANALOG_RIGHT -> {
                    hasRightTrig = true
                    handlePointerMove(slot)
                }
                ZONE_BUTTON -> {
                    val bit = pointerBits[slot]
                    if (bit >= 0) newMask = newMask or (1 shl bit)
                }
            }
        }

        if (!hasLeft && !hasWheel) {
            leftStickX = 0f
            leftStickY = 0f
        }
        if (!hasLeft) {
            activeLeftAnchorX = restLeftCenterX
            activeLeftAnchorY = restLeftCenterY
        }
        if (!hasRight) {
            rightStickX = 0f
            rightStickY = 0f
            activeRightAnchorX = restRightCenterX
            activeRightAnchorY = restRightCenterY
        }
        if (!hasActiveDpad) {
            dpadDx = 0f
            dpadDy = 0f
            currentHat = HidDescriptors.HAT_NEUTRAL
        }
        if (!hasLeftTrig) touchLeftTrigger = 0f
        if (!hasRightTrig) touchRightTrigger = 0f
        touchButtonsMask = newMask
    }

    private fun resetTouchInputs() {
        leftStickX = 0f; leftStickY = 0f
        rightStickX = 0f; rightStickY = 0f
        dpadDx = 0f; dpadDy = 0f
        currentHat = HidDescriptors.HAT_NEUTRAL
        touchButtonsMask = 0
        touchLeftTrigger = 0f
        touchRightTrigger = 0f
    }

    private fun normalizeCircleInto(dx: Float, dy: Float, radius: Float) {
        if (!dx.isFinite() || !dy.isFinite() || !radius.isFinite() || radius <= 1e-4f) {
            normOutX = 0f
            normOutY = 0f
            return
        }
        val mag = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= 1e-4f) {
            normOutX = 0f
            normOutY = 0f
            return
        }
        val clamped = min(mag, radius) / radius
        normOutX = (dx / mag) * clamped
        normOutY = (dy / mag) * clamped
    }

    private fun rebuildTouchButtonsMaskFromSlots() {
        var mask = 0
        for (slot in 0 until MAX_POINTERS) {
            if (pointerIds[slot] != -1 && pointerZones[slot] == ZONE_BUTTON) {
                val bit = pointerBits[slot]
                if (bit >= 0) mask = mask or (1 shl bit)
            }
        }
        touchButtonsMask = mask
    }

    private fun axisDiffers(next: Float, prev: Float): Boolean =
        (next == 0f && prev != 0f) || abs(next - prev) >= AXIS_EMIT_EPSILON

    private fun emitStateIfChanged(force: Boolean) {
        val (touchLx, touchLy) = LayoutInputOptimizer.buildLayoutAwareAxes(
            layout = controlLayout,
            rawLeftX = leftStickX,
            rawLeftY = leftStickY,
            dpadDx = dpadDx,
            dpadDy = dpadDy,
            hatSwitch = currentHat,
            deadzone = deadzone
        )
        val (touchRx, touchRy) = LayoutInputOptimizer.applyRadialDeadzone(rightStickX, rightStickY, deadzone)

        val mergedLeftX = GyroMath.mergeStickAxis(touchLx, extGyroLeftX)
        val mergedRightX = GyroMath.mergeStickAxis(touchRx, extGyroRightX)
        val mergedRightY = GyroMath.mergeStickAxis(touchRy, extGyroRightY)
        val mergedLeftTrig = max(touchLeftTrigger, extKeyLeftTrigger)
        val mergedRightTrig = max(touchRightTrigger, extKeyRightTrigger)
        var mergedButtons = touchButtonsMask or extKeyButtonsMask
        if (mergedLeftTrig >= 0.5f) mergedButtons = mergedButtons or (1 shl GamepadButtons.BIT_L2)
        if (mergedRightTrig >= 0.5f) mergedButtons = mergedButtons or (1 shl GamepadButtons.BIT_R2)

        val effectiveHat = LayoutInputOptimizer.resolveEffectiveHat(controlLayout, currentHat, mergedLeftX)

        val changed = !hasEmittedOnce ||
            mergedButtons != lastEmittedButtons ||
            effectiveHat != lastEmittedHat ||
            axisDiffers(mergedLeftX, lastEmittedLeftX) ||
            axisDiffers(touchLy, lastEmittedLeftY) ||
            axisDiffers(mergedRightX, lastEmittedRightX) ||
            axisDiffers(mergedRightY, lastEmittedRightY) ||
            axisDiffers(mergedLeftTrig, lastEmittedLeftTrig) ||
            axisDiffers(mergedRightTrig, lastEmittedRightTrig)

        if (!force && !changed) return

        hasEmittedOnce = true
        lastEmittedButtons = mergedButtons
        lastEmittedHat = effectiveHat
        lastEmittedLeftX = mergedLeftX
        lastEmittedLeftY = touchLy
        lastEmittedRightX = mergedRightX
        lastEmittedRightY = mergedRightY
        lastEmittedLeftTrig = mergedLeftTrig
        lastEmittedRightTrig = mergedRightTrig

        onStateChanged?.invoke(
            GamepadState(
                buttonsMask = mergedButtons,
                hatSwitch = effectiveHat,
                leftX = mergedLeftX,
                leftY = touchLy,
                rightX = mergedRightX,
                rightY = mergedRightY,
                leftTrigger = mergedLeftTrig,
                rightTrigger = mergedRightTrig
            )
        )
    }

    private fun allocatePointerSlot(pointerId: Int): Int {
        val existing = findPointerSlot(pointerId)
        if (existing >= 0) return existing
        for (i in 0 until MAX_POINTERS) {
            if (pointerIds[i] == -1) {
                pointerIds[i] = pointerId
                return i
            }
        }
        return -1
    }

    private fun findPointerSlot(pointerId: Int): Int {
        for (i in 0 until MAX_POINTERS) {
            if (pointerIds[i] == pointerId) return i
        }
        return -1
    }

    private fun countActivePointersForZone(zone: Int): Int {
        var count = 0
        for (i in 0 until MAX_POINTERS) {
            if (pointerIds[i] != -1 && pointerZones[i] == zone) count++
        }
        return count
    }

    private fun isSinglePointerZone(zone: Int): Boolean =
        zone == ZONE_LEFT_STICK ||
            zone == ZONE_RIGHT_STICK ||
            zone == ZONE_DPAD ||
            zone == ZONE_STEERING_WHEEL ||
            zone == ZONE_ANALOG_LEFT ||
            zone == ZONE_ANALOG_RIGHT

    private fun pruneOrphanedPointers(event: MotionEvent): Int {
        val count = event.pointerCount
        val liveIds = IntArray(count) { idx -> event.getPointerId(idx) }
        return PointerSlotSanitizer.pruneMissing(pointerIds, liveIds) { slot ->
            clearPointerSlot(slot)
        }
    }

    private fun clearPointerSlot(slot: Int) {
        pointerIds[slot] = -1
        pointerZones[slot] = ZONE_NONE
        pointerBits[slot] = -1
        pointerDownX[slot] = 0f
        pointerDownY[slot] = 0f
        pointerLastX[slot] = 0f
        pointerLastY[slot] = 0f
        pointerMovedBeyondSlop[slot] = false
        wheelAnchorAngleRad[slot] = 0f
        lastWheelHapticBucket[slot] = 0
    }

    private fun clearAllPointers() {
        for (i in 0 until MAX_POINTERS) {
            clearPointerSlot(i)
        }
    }
}
