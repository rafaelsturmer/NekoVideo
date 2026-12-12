package com.nkls.nekovideo.components.player.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerGestureHelperTest {

    @Test
    fun resolveDoubleTapAction_usesCenterZoneWhenEnabledAndNotSeeking() {
        val width = 1000f

        assertEquals(
            DoubleTapAction.SEEK_BACKWARD,
            resolveDoubleTapAction(tapX = 349f, screenWidth = width, centerPlayPauseEnabled = true, hasActiveSeekChain = false)
        )
        assertEquals(
            DoubleTapAction.PLAY_PAUSE,
            resolveDoubleTapAction(tapX = 350f, screenWidth = width, centerPlayPauseEnabled = true, hasActiveSeekChain = false)
        )
        assertEquals(
            DoubleTapAction.PLAY_PAUSE,
            resolveDoubleTapAction(tapX = 500f, screenWidth = width, centerPlayPauseEnabled = true, hasActiveSeekChain = false)
        )
        assertEquals(
            DoubleTapAction.PLAY_PAUSE,
            resolveDoubleTapAction(tapX = 650f, screenWidth = width, centerPlayPauseEnabled = true, hasActiveSeekChain = false)
        )
        assertEquals(
            DoubleTapAction.SEEK_FORWARD,
            resolveDoubleTapAction(tapX = 651f, screenWidth = width, centerPlayPauseEnabled = true, hasActiveSeekChain = false)
        )
    }

    @Test
    fun resolveDoubleTapAction_fallsBackToSplitScreenWhenDisabledOrInSeekChain() {
        val width = 1000f

        assertEquals(
            DoubleTapAction.SEEK_BACKWARD,
            resolveDoubleTapAction(tapX = 499f, screenWidth = width, centerPlayPauseEnabled = false, hasActiveSeekChain = false)
        )
        assertEquals(
            DoubleTapAction.SEEK_FORWARD,
            resolveDoubleTapAction(tapX = 500f, screenWidth = width, centerPlayPauseEnabled = false, hasActiveSeekChain = false)
        )
        assertEquals(
            DoubleTapAction.SEEK_FORWARD,
            resolveDoubleTapAction(tapX = 500f, screenWidth = width, centerPlayPauseEnabled = true, hasActiveSeekChain = true)
        )
        assertEquals(
            DoubleTapAction.SEEK_BACKWARD,
            resolveDoubleTapAction(tapX = 450f, screenWidth = width, centerPlayPauseEnabled = true, hasActiveSeekChain = true)
        )
    }

    @Test
    fun computeVolumeGestureTarget_scalesStreamAndBoostSeamlessly() {
        val boostStart = computeVolumeGestureTarget(
            initialStreamVolume = 10,
            maxStreamVolume = 15,
            initialBoostPercent = 100,
            dragDeltaRatio = 0f,
            boostEnabled = true
        )
        assertEquals(VolumeGestureTarget(streamVolume = 10, audioBoostPercent = 100, displayPercent = 67), boostStart)

        val intoBoost = computeVolumeGestureTarget(
            initialStreamVolume = 15,
            maxStreamVolume = 15,
            initialBoostPercent = 100,
            dragDeltaRatio = 0.50f,
            boostEnabled = true
        )
        assertEquals(VolumeGestureTarget(streamVolume = 15, audioBoostPercent = 150, displayPercent = 150), intoBoost)

        val downFromBoostBelow100 = computeVolumeGestureTarget(
            initialStreamVolume = 15,
            maxStreamVolume = 15,
            initialBoostPercent = 160,
            dragDeltaRatio = -0.80f,
            boostEnabled = true
        )
        assertEquals(VolumeGestureTarget(streamVolume = 12, audioBoostPercent = 100, displayPercent = 80), downFromBoostBelow100)

        val clampedWithoutBoost = computeVolumeGestureTarget(
            initialStreamVolume = 15,
            maxStreamVolume = 15,
            initialBoostPercent = 140,
            dragDeltaRatio = 0.40f,
            boostEnabled = false
        )
        assertEquals(VolumeGestureTarget(streamVolume = 15, audioBoostPercent = 100, displayPercent = 100), clampedWithoutBoost)

        val clampedAtMaxBoost = computeVolumeGestureTarget(
            initialStreamVolume = 15,
            maxStreamVolume = 15,
            initialBoostPercent = 190,
            dragDeltaRatio = 0.50f,
            boostEnabled = true
        )
        assertEquals(VolumeGestureTarget(streamVolume = 15, audioBoostPercent = 200, displayPercent = 200), clampedAtMaxBoost)
    }
}
