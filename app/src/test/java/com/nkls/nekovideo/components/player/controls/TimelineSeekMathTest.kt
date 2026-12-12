package com.nkls.nekovideo.components.player.controls

import com.nkls.nekovideo.components.player.TimelineSeekMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineSeekMathTest {

    @Test
    fun precisionScaleForVerticalOffsetDp_matchesAllFourTiers() {
        assertEquals(1.0, TimelineSeekMath.precisionScaleForVerticalOffsetDp(0f), 1e-6)
        assertEquals(1.0, TimelineSeekMath.precisionScaleForVerticalOffsetDp(55.9f), 1e-6)
        assertEquals(0.25, TimelineSeekMath.precisionScaleForVerticalOffsetDp(56f), 1e-6)
        assertEquals(0.25, TimelineSeekMath.precisionScaleForVerticalOffsetDp(111.9f), 1e-6)
        assertEquals(0.10, TimelineSeekMath.precisionScaleForVerticalOffsetDp(112f), 1e-6)
        assertEquals(0.10, TimelineSeekMath.precisionScaleForVerticalOffsetDp(167.9f), 1e-6)
        assertEquals(0.04, TimelineSeekMath.precisionScaleForVerticalOffsetDp(168f), 1e-6)
        assertEquals(0.04, TimelineSeekMath.precisionScaleForVerticalOffsetDp(250f), 1e-6)
    }

    @Test
    fun computeInitialScrubPositionMs_avoidsJumpWhenGrabbingNearThumb() {
        val durationMs = 18_000_000L // 5 hours
        val currentMs = 10_200_000L // 2:50:00
        val trackWidthPx = 1080f
        val slopPx = 72f // ~24dp at 3x density
        val thumbX = (currentMs.toDouble() / durationMs.toDouble()).toFloat() * trackWidthPx

        val (nearPos, grabbed) = TimelineSeekMath.computeInitialScrubPositionMs(
            touchX = thumbX + 30f,
            trackWidthPx = trackWidthPx,
            currentPositionMs = currentMs,
            durationMs = durationMs,
            thumbGrabSlopPx = slopPx
        )
        assertTrue(grabbed)
        assertEquals(currentMs.toDouble(), nearPos, 0.5)

        val (farPos, farGrabbed) = TimelineSeekMath.computeInitialScrubPositionMs(
            touchX = 270f,
            trackWidthPx = trackWidthPx,
            currentPositionMs = currentMs,
            durationMs = durationMs,
            thumbGrabSlopPx = slopPx
        )
        assertFalse(farGrabbed)
        assertEquals(4_500_000.0, farPos, 1.0)
    }

    @Test
    fun computeUpdatedScrubPositionMs_allowsFineSeeksOnFiveHourVideo() {
        val fiveHoursMs = 18_000_000L
        val twoHoursFiftyMinMs = 10_200_000.0
        val trackWidthPx = 1080f // ~360dp * 3

        // Small 3px (1dp) nudge while grabbing thumb at normal scale moves ~50s (no 4m10s dead zone)
        val afterSmallDrag = TimelineSeekMath.computeUpdatedScrubPositionMs(
            currentScrubPosMs = twoHoursFiftyMinMs,
            touchX = 615f,
            deltaX = 3f,
            trackWidthPx = trackWidthPx,
            durationMs = fiveHoursMs,
            scale = 1.0,
            useRelativeMode = true
        )
        assertEquals(twoHoursFiftyMinMs + 50_000.0, afterSmallDrag, 1.0)

        // Fine scrub 0.25x allows ~12.5s adjustment per 1dp, letting user hit 2:51:00 cleanly
        val afterFineDrag = TimelineSeekMath.computeUpdatedScrubPositionMs(
            currentScrubPosMs = twoHoursFiftyMinMs,
            touchX = 615f,
            deltaX = 14.4f, // 4.8dp drag -> 60s exact at 0.25x on 5h track
            trackWidthPx = trackWidthPx,
            durationMs = fiveHoursMs,
            scale = 0.25,
            useRelativeMode = true
        )
        assertEquals(10_260_000.0, afterFineDrag, 1.0) // 2:51:00

        // Ultra-fine scrub 0.04x allows ~2s per 1dp even on a 5-hour video
        val afterUltraFineDrag = TimelineSeekMath.computeUpdatedScrubPositionMs(
            currentScrubPosMs = twoHoursFiftyMinMs,
            touchX = 615f,
            deltaX = 15f, // 5dp drag
            trackWidthPx = trackWidthPx,
            durationMs = fiveHoursMs,
            scale = 0.04,
            useRelativeMode = true
        )
        assertEquals(twoHoursFiftyMinMs + 10_000.0, afterUltraFineDrag, 1.0) // +10s
    }
}
