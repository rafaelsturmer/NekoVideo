package com.nkls.nekovideo.components.player

import kotlin.math.abs
import kotlin.math.roundToLong

object TimelineSeekMath {

    const val THUMB_GRAB_SLOP_DP = 24f

    fun precisionScaleForVerticalOffsetDp(verticalOffsetDp: Float): Double {
        return when {
            verticalOffsetDp < 56f -> 1.0
            verticalOffsetDp < 112f -> 0.25
            verticalOffsetDp < 168f -> 0.10
            else -> 0.04
        }
    }

    fun computeInitialScrubPositionMs(
        touchX: Float,
        trackWidthPx: Float,
        currentPositionMs: Long,
        durationMs: Long,
        thumbGrabSlopPx: Float
    ): Pair<Double, Boolean> {
        if (durationMs <= 0L || trackWidthPx <= 0f) return 0.0 to false

        val clampedCurrent = currentPositionMs.coerceIn(0L, durationMs).toDouble()
        val thumbX = (clampedCurrent / durationMs.toDouble()) * trackWidthPx
        if (abs(touchX - thumbX) <= thumbGrabSlopPx) {
            return clampedCurrent to true
        }

        val fraction = (touchX / trackWidthPx).coerceIn(0f, 1f).toDouble()
        return (fraction * durationMs.toDouble()) to false
    }

    fun computeUpdatedScrubPositionMs(
        currentScrubPosMs: Double,
        touchX: Float,
        deltaX: Float,
        trackWidthPx: Float,
        durationMs: Long,
        scale: Double,
        useRelativeMode: Boolean
    ): Double {
        if (durationMs <= 0L || trackWidthPx <= 0f) return 0.0

        return if (!useRelativeMode && scale == 1.0) {
            val fraction = (touchX / trackWidthPx).coerceIn(0f, 1f).toDouble()
            fraction * durationMs.toDouble()
        } else {
            val deltaMs = (deltaX.toDouble() / trackWidthPx.toDouble()) * durationMs.toDouble() * scale
            (currentScrubPosMs + deltaMs).coerceIn(0.0, durationMs.toDouble())
        }
    }

    fun toPositionMs(scrubPositionMs: Double, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        return scrubPositionMs.roundToLong().coerceIn(0L, durationMs)
    }
}
