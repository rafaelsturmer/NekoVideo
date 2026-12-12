package com.nkls.nekovideo.components.helpers.casting

/**
 * Protects saved video progress during Cast sessions.
 *
 * Receivers that fail to open a video, stay at 0 ms, ignore an initial resume
 * seek, or reset back to 0 ms must not overwrite the user's saved timestamp.
 */
class CastProgressGuard {

    companion object {
        const val RESUME_TARGET_TOLERANCE_MS = 5_000L
        const val MANUAL_SEEK_TOLERANCE_MS = 10_000L
        const val MANUAL_SEEK_FORWARD_WINDOW_MS = 25_000L
        const val ZERO_SEEK_CONFIRM_UPPER_MS = 30_000L
    }

    @Volatile
    var initialStartPositionMs: Long = 0L
        private set

    @Volatile
    var pendingResumeTargetMs: Long = 0L
        private set

    @Volatile
    var hasConfirmedPlayback: Boolean = false
        private set

    @Volatile
    var lastConfirmedPositionMs: Long = 0L
        private set

    private var pendingManualSeekTargetMs: Long? = null

    @Synchronized
    fun onTrackLoadStarted(startPositionMs: Long) {
        val clamped = startPositionMs.coerceAtLeast(0L)
        initialStartPositionMs = clamped
        pendingResumeTargetMs = if (clamped >= 1_000L) (clamped / 1_000L) * 1_000L else 0L
        hasConfirmedPlayback = false
        lastConfirmedPositionMs = 0L
        pendingManualSeekTargetMs = null
    }

    @Synchronized
    fun onInitialResumeConfirmed(confirmedPositionMs: Long) {
        if (confirmedPositionMs <= 0L) return
        pendingResumeTargetMs = 0L
        hasConfirmedPlayback = true
        lastConfirmedPositionMs = confirmedPositionMs
    }

    @Synchronized
    fun onManualSeekSucceeded(targetPositionMs: Long) {
        pendingManualSeekTargetMs = targetPositionMs.coerceAtLeast(0L)
    }

    @Synchronized
    fun onReceiverStatus(reportedPositionMs: Long, isPlaying: Boolean) {
        if (reportedPositionMs <= 0L) return

        val manualTarget = pendingManualSeekTargetMs
        if (manualTarget != null) {
            val reachedTarget = if (manualTarget == 0L) {
                isPlaying && reportedPositionMs in 1L..ZERO_SEEK_CONFIRM_UPPER_MS
            } else {
                val lowerBound = (manualTarget - MANUAL_SEEK_TOLERANCE_MS).coerceAtLeast(1_000L)
                val upperBound = manualTarget + MANUAL_SEEK_FORWARD_WINDOW_MS
                isPlaying && reportedPositionMs in lowerBound..upperBound
            }
            if (reachedTarget) {
                pendingManualSeekTargetMs = null
                pendingResumeTargetMs = 0L
                hasConfirmedPlayback = true
                lastConfirmedPositionMs = reportedPositionMs
            }
            return
        }

        if (pendingResumeTargetMs > 0L) {
            val minAccepted = (pendingResumeTargetMs - RESUME_TARGET_TOLERANCE_MS).coerceAtLeast(1_000L)
            if (isPlaying && reportedPositionMs >= minAccepted) {
                pendingResumeTargetMs = 0L
                hasConfirmedPlayback = true
                lastConfirmedPositionMs = reportedPositionMs
            }
            return
        }

        if (isPlaying) {
            hasConfirmedPlayback = true
            lastConfirmedPositionMs = reportedPositionMs
        } else if (hasConfirmedPlayback) {
            lastConfirmedPositionMs = reportedPositionMs
        }
    }

    @Synchronized
    fun persistablePositionMs(): Long? {
        if (!hasConfirmedPlayback) return null
        if (pendingResumeTargetMs != 0L) return null
        if (pendingManualSeekTargetMs != null) return null
        return lastConfirmedPositionMs.takeIf { it > 0L }
    }

    @Synchronized
    fun resolveHandoffPositionMs(): Long = when {
        hasConfirmedPlayback && lastConfirmedPositionMs > 0L -> lastConfirmedPositionMs
        initialStartPositionMs > 0L -> initialStartPositionMs
        else -> 0L
    }

    @Synchronized
    fun reset() {
        initialStartPositionMs = 0L
        pendingResumeTargetMs = 0L
        hasConfirmedPlayback = false
        lastConfirmedPositionMs = 0L
        pendingManualSeekTargetMs = null
    }
}
