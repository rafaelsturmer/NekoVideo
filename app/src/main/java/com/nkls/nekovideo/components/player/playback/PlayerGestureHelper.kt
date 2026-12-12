package com.nkls.nekovideo.components.player.playback

import kotlin.math.roundToInt

internal enum class DoubleTapAction {
    SEEK_BACKWARD,
    PLAY_PAUSE,
    SEEK_FORWARD
}

internal data class VolumeGestureTarget(
    val streamVolume: Int,
    val audioBoostPercent: Int,
    val displayPercent: Int
)

/**
 * Resolves whether a double-tap seeks backward, toggles playback in the center zone,
 * or seeks forward. Mid-chain taps keep seeking rather than pausing in the middle zone.
 */
internal fun resolveDoubleTapAction(
    tapX: Float,
    screenWidth: Float,
    centerPlayPauseEnabled: Boolean,
    hasActiveSeekChain: Boolean
): DoubleTapAction {
    return if (centerPlayPauseEnabled && !hasActiveSeekChain && screenWidth > 0f) {
        when {
            tapX < screenWidth * 0.35f -> DoubleTapAction.SEEK_BACKWARD
            tapX > screenWidth * 0.65f -> DoubleTapAction.SEEK_FORWARD
            else -> DoubleTapAction.PLAY_PAUSE
        }
    } else {
        if (tapX >= screenWidth / 2f) DoubleTapAction.SEEK_FORWARD else DoubleTapAction.SEEK_BACKWARD
    }
}

/**
 * Maps vertical swipe drag ratio onto device stream volume (0..100%) and software audio boost (100..200%).
 */
internal fun computeVolumeGestureTarget(
    initialStreamVolume: Int,
    maxStreamVolume: Int,
    initialBoostPercent: Int,
    dragDeltaRatio: Float,
    boostEnabled: Boolean
): VolumeGestureTarget {
    val safeMax = maxStreamVolume.coerceAtLeast(1)
    val clampedInitialStream = initialStreamVolume.coerceIn(0, safeMax)
    val startPercent = if (boostEnabled && clampedInitialStream >= safeMax && initialBoostPercent > 100) {
        initialBoostPercent.coerceIn(100, 200).toFloat()
    } else {
        clampedInitialStream * 100f / safeMax
    }
    val maxPercent = if (boostEnabled) 200f else 100f
    val rawTargetPercent = (startPercent + dragDeltaRatio * 100f).coerceIn(0f, maxPercent).roundToInt()

    return if (rawTargetPercent <= 100) {
        val streamVol = ((rawTargetPercent / 100f) * safeMax).roundToInt().coerceIn(0, safeMax)
        val display = ((streamVol * 100f) / safeMax).roundToInt()
        VolumeGestureTarget(
            streamVolume = streamVol,
            audioBoostPercent = 100,
            displayPercent = display
        )
    } else {
        VolumeGestureTarget(
            streamVolume = safeMax,
            audioBoostPercent = rawTargetPercent,
            displayPercent = rawTargetPercent
        )
    }
}
