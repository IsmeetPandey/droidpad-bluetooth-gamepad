package com.ismeetpandey.droidpad.hid

import kotlin.math.max
import kotlin.math.min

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
}
