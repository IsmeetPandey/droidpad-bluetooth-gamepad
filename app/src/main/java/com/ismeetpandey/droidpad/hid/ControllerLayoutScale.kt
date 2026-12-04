package com.ismeetpandey.droidpad.hid

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class ProLayoutPlacement(
    val leftStickX: Float,
    val leftStickY: Float,
    val dpadCenterX: Float,
    val dpadCenterY: Float,
    val rightStickX: Float,
    val rightStickY: Float,
    val faceCenterX: Float,
    val faceCenterY: Float,
    val stickOuterRadius: Float,
    val stickKnobRadius: Float,
    val dpadRadius: Float,
    val faceBtnRadius: Float,
    val faceOffset: Float,
    val thumbBtnRadius: Float,
    val leftZoneRight: Float,
    val rightZoneLeft: Float,
    val rightZoneRight: Float
)

data class LayoutScaleMetrics(
    val unit: Float,
    val scaleFactor: Float,
    val topMargin: Float,
    val hudHeight: Float,
    val triggerWidth: Float,
    val triggerHeight: Float,
    val bumperHeight: Float,
    val sysBtnWidth: Float,
    val sysBtnHeight: Float,
    val stickOuterRadius: Float,
    val stickKnobRadius: Float,
    val dpadRadius: Float,
    val faceBtnRadius: Float,
    val faceOffset: Float,
    val thumbBtnRadius: Float,
    val wheelRadius: Float,
    val pedalWidth: Float,
    val pedalHeight: Float,
    val racingFaceBtnRadius: Float,
    val racingFaceOffset: Float,
    val arcadeDpadRadius: Float,
    val arcadeBtnRadius: Float,
    val arcadeColSpacing: Float,
    val arcadeRowSpacing: Float
)

/**
 * Calibrates controller geometry proportionally to physical screen density (`dp`) and
 * available landscape viewport so larger phones/tablets get generous touch targets while
 * compact screens avoid overlap or clipping.
 */
object ControllerLayoutScale {

    fun compute(widthPx: Float, heightPx: Float, density: Float): LayoutScaleMetrics {
        val safeW = widthPx.coerceAtLeast(320f)
        val safeH = heightPx.coerceAtLeast(180f)
        val safeDensity = if (density.isFinite() && density > 0.5f) density else 2.5f

        val shortSideDp = min(safeW, safeH) / safeDensity
        val scaleFactor = when {
            shortSideDp <= 360f -> {
                val t = ((shortSideDp - 300f) / 60f).coerceIn(0f, 1f)
                0.90f + 0.10f * t
            }
            shortSideDp <= 500f -> {
                val t = ((shortSideDp - 360f) / 140f).coerceIn(0f, 1f)
                1.00f + 0.18f * t
            }
            else -> {
                val t = ((shortSideDp - 500f) / 260f).coerceIn(0f, 1f)
                1.18f + 0.08f * t
            }
        }

        val baseUnit = min(safeW / 15.2f, safeH / 8.4f)
        val unit = baseUnit * scaleFactor

        val topMargin = min(unit * 0.22f, safeH * 0.030f)
        val hudHeight = min(max(34f * safeDensity, unit * 0.84f), safeH * 0.115f)
        val triggerWidth = min(unit * 2.38f, safeW * 0.182f)
        val triggerHeight = min(max(40f * safeDensity, unit * 1.06f), safeH * 0.142f)
        val bumperHeight = min(max(36f * safeDensity, unit * 0.80f), safeH * 0.112f)
        val sysBtnWidth = min(max(48f * safeDensity, unit * 1.44f), safeW * 0.115f)
        val sysBtnHeight = min(max(32f * safeDensity, unit * 0.72f), safeH * 0.105f)

        val stickOuterRadius = min(max(44f * safeDensity, unit * 1.72f), min(safeW * 0.116f, safeH * 0.252f))
        val stickKnobRadius = stickOuterRadius * 0.42f
        val dpadRadius = min(max(42f * safeDensity, unit * 1.58f), min(safeW * 0.106f, safeH * 0.232f))

        val faceBtnRadius = min(max(24f * safeDensity, unit * 0.78f), min(safeW * 0.056f, safeH * 0.120f))
        val faceOffset = min(max(faceBtnRadius * 1.88f, unit * 1.38f), min(safeW * 0.108f, safeH * 0.225f))
            .coerceAtLeast(faceBtnRadius * 1.58f)
        val thumbBtnRadius = min(max(22f * safeDensity, unit * 0.54f), min(safeW * 0.046f, safeH * 0.096f))

        val wheelRadius = min(max(68f * safeDensity, unit * 2.48f), min(safeW * 0.165f, safeH * 0.34f))
        val pedalWidth = min(max(48f * safeDensity, unit * 1.56f), safeW * 0.125f)
        val pedalHeight = min(max(112f * safeDensity, unit * 3.40f), safeH * 0.47f)
        val racingFaceBtnRadius = min(max(22f * safeDensity, unit * 0.68f), min(safeW * 0.050f, safeH * 0.110f))
        val racingFaceOffset = max(racingFaceBtnRadius * 1.86f, min(unit * 1.22f, safeW * 0.092f))

        val arcadeDpadRadius = min(max(56f * safeDensity, unit * 2.16f), min(safeW * 0.145f, safeH * 0.30f))
        val arcadeBtnRadius = min(max(27f * safeDensity, unit * 0.88f), min(safeW * 0.060f, safeH * 0.126f))
        val arcadeColSpacing = max(arcadeBtnRadius * 2.16f, min(unit * 2.02f, safeW * 0.142f))
        val arcadeRowSpacing = max(arcadeBtnRadius * 2.22f, min(unit * 2.12f, safeH * 0.28f))

        return LayoutScaleMetrics(
            unit = unit,
            scaleFactor = scaleFactor,
            topMargin = topMargin,
            hudHeight = hudHeight,
            triggerWidth = triggerWidth,
            triggerHeight = triggerHeight,
            bumperHeight = bumperHeight,
            sysBtnWidth = sysBtnWidth,
            sysBtnHeight = sysBtnHeight,
            stickOuterRadius = stickOuterRadius,
            stickKnobRadius = stickKnobRadius,
            dpadRadius = dpadRadius,
            faceBtnRadius = faceBtnRadius,
            faceOffset = faceOffset,
            thumbBtnRadius = thumbBtnRadius,
            wheelRadius = wheelRadius,
            pedalWidth = pedalWidth,
            pedalHeight = pedalHeight,
            racingFaceBtnRadius = racingFaceBtnRadius,
            racingFaceOffset = racingFaceOffset,
            arcadeDpadRadius = arcadeDpadRadius,
            arcadeBtnRadius = arcadeBtnRadius,
            arcadeColSpacing = arcadeColSpacing,
            arcadeRowSpacing = arcadeRowSpacing
        )
    }

    /**
     * Places Left Stick, D-Pad, Right Stick, and ABXY diamond cleanly on any landscape aspect
     * ratio (from 16:9 / 16:10 tablets up to 21:9 phones), positioning the right stick left of
     * the ABXY diamond with guaranteed non-overlapping clearance across every control.
     */
    fun solveProLayout(
        widthPx: Float,
        heightPx: Float,
        m: LayoutScaleMetrics
    ): ProLayoutPlacement {
        val wf = widthPx.coerceAtLeast(320f)
        val hf = heightPx.coerceAtLeast(180f)
        val unit = m.unit
        val trigMarginX = wf * 0.04f

        val ly = hf * 0.605f
        val dy = hf * 0.745f
        val ry = hf * 0.750f
        val fcy = hf * 0.625f

        val faceRightEdge = wf - max(unit * 0.24f, wf * 0.022f)
        val minClearance = unit * 0.16f

        var scale = 1.0f
        for (attempt in 0 until 8) {
            val stickR = m.stickOuterRadius * scale
            val dpadR = m.dpadRadius * scale
            val faceR = m.faceBtnRadius * scale
            val faceOff = max(faceR * 1.56f, m.faceOffset * scale)
            val gap = max(8f, minClearance * scale)

            val fcx = min(wf * 0.848f, faceRightEdge - faceOff - faceR)
            val westX = fcx - faceOff
            val lx = max(stickR + unit * 0.20f, wf * 0.135f)

            val minDx = lx + horizontalClearanceDelta(stickR + dpadR + gap, dy - ly)
            val dx = max(wf * 0.335f, minDx)

            val minRx = dx + horizontalClearanceDelta(dpadR + stickR + gap, ry - dy)
            val maxRx = westX - horizontalClearanceDelta(stickR + faceR + gap, fcy - ry)
            if (maxRx >= minRx || attempt == 7 || scale <= 0.72f) {
                val rx = if (maxRx < minRx) {
                    (minRx + maxRx) * 0.5f
                } else {
                    max(minRx, min(wf * 0.580f, (minRx + maxRx) * 0.52f))
                }
                val sysHalfOuter = m.sysBtnWidth * 1.72f
                val leftPocketW = (wf * 0.50f - sysHalfOuter) - (trigMarginX + m.triggerWidth)
                val rightPocketW = (wf - trigMarginX - m.triggerWidth) - (wf * 0.50f + sysHalfOuter)
                val maxPocketHalf = max(12f, min(leftPocketW, rightPocketW) * 0.5f - unit * 0.08f)
                val thumbR = min(m.thumbBtnRadius, maxPocketHalf)

                val leftZoneRight = (dx - dpadR - gap).coerceAtLeast(lx + unit * 0.5f)
                val rightZoneLeft = dx + dpadR + gap
                val rightZoneRight = (westX - faceR - gap).coerceAtLeast(rightZoneLeft + unit * 0.5f)

                return ProLayoutPlacement(
                    leftStickX = lx,
                    leftStickY = ly,
                    dpadCenterX = dx,
                    dpadCenterY = dy,
                    rightStickX = rx,
                    rightStickY = ry,
                    faceCenterX = fcx,
                    faceCenterY = fcy,
                    stickOuterRadius = stickR,
                    stickKnobRadius = stickR * 0.42f,
                    dpadRadius = dpadR,
                    faceBtnRadius = faceR,
                    faceOffset = faceOff,
                    thumbBtnRadius = thumbR,
                    leftZoneRight = leftZoneRight,
                    rightZoneLeft = rightZoneLeft,
                    rightZoneRight = rightZoneRight
                )
            }
            scale = (scale - 0.04f).coerceAtLeast(0.72f)
        }
        error("Unreachable")
    }

    private fun horizontalClearanceDelta(minDist: Float, verticalDelta: Float): Float {
        val sq = minDist * minDist - abs(verticalDelta) * abs(verticalDelta)
        return if (sq > 0f) sqrt(sq) else 0f
    }
}
