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

        val topMargin = min(unit * 0.24f, safeH * 0.032f)
        val hudHeight = min(max(34f * safeDensity, unit * 0.84f), safeH * 0.115f)
        val triggerWidth = min(unit * 2.26f, safeW * 0.175f)
        val triggerHeight = min(max(36f * safeDensity, unit * 0.98f), safeH * 0.135f)
        val bumperHeight = min(max(32f * safeDensity, unit * 0.72f), safeH * 0.105f)
        val sysBtnWidth = min(max(44f * safeDensity, unit * 1.38f), safeW * 0.11f)
        val sysBtnHeight = min(max(28f * safeDensity, unit * 0.64f), safeH * 0.095f)

        val stickOuterRadius = min(max(42f * safeDensity, unit * 1.70f), min(safeW * 0.115f, safeH * 0.25f))
        val stickKnobRadius = stickOuterRadius * 0.41f
        val dpadRadius = min(max(38f * safeDensity, unit * 1.48f), min(safeW * 0.10f, safeH * 0.22f))

        val faceBtnRadius = min(max(20f * safeDensity, unit * 0.66f), min(safeW * 0.048f, safeH * 0.105f))
        val faceOffset = min(max(faceBtnRadius * 1.94f, unit * 1.24f), min(safeW * 0.098f, safeH * 0.21f))
            .coerceAtLeast(faceBtnRadius * 1.65f)
        val thumbBtnRadius = min(max(19f * safeDensity, unit * 0.48f), min(safeW * 0.042f, safeH * 0.088f))

        val wheelRadius = min(max(68f * safeDensity, unit * 2.48f), min(safeW * 0.165f, safeH * 0.34f))
        val pedalWidth = min(max(46f * safeDensity, unit * 1.52f), safeW * 0.12f)
        val pedalHeight = min(max(110f * safeDensity, unit * 3.35f), safeH * 0.46f)
        val racingFaceBtnRadius = min(max(19f * safeDensity, unit * 0.58f), min(safeW * 0.044f, safeH * 0.095f))
        val racingFaceOffset = max(racingFaceBtnRadius * 1.92f, min(unit * 1.08f, safeW * 0.082f))

        val arcadeDpadRadius = min(max(56f * safeDensity, unit * 2.16f), min(safeW * 0.145f, safeH * 0.30f))
        val arcadeBtnRadius = min(max(24f * safeDensity, unit * 0.80f), min(safeW * 0.054f, safeH * 0.115f))
        val arcadeColSpacing = max(arcadeBtnRadius * 2.16f, min(unit * 1.88f, safeW * 0.13f))
        val arcadeRowSpacing = max(arcadeBtnRadius * 2.22f, min(unit * 1.98f, safeH * 0.26f))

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
