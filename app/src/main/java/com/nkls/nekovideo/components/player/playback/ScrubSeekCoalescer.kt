package com.nkls.nekovideo.components.player.playback

/**
 * Coalesces rapid live-scrubbing seeks so the decoder finishes rendering each
 * keyframe before starting the next seek, avoiding mid-decode stalls and frame freezes.
 */
internal class ScrubSeekCoalescer {
    companion object {
        const val MIN_BUFFERING_READY_MS = 35L
        const val MAX_FRAME_WAIT_MS = 120L
    }

    var isScrubbing: Boolean = false
        private set
    var pendingPauseAfterScrub: Boolean = false
        private set
    var inFlight: Boolean = false
        private set
    var coalescedPositionMs: Long? = null
        private set

    private var dispatchedAtMs: Long = 0L
    private var displayedPicturesAtSeek: Int = 0

    fun onScrubStart() {
        isScrubbing = true
        pendingPauseAfterScrub = false
    }

    fun onSeekRequested(
        positionMs: Long,
        nowMs: Long,
        currentDisplayedPictures: Int
    ): Long? {
        if (!isScrubbing) {
            coalescedPositionMs = null
            inFlight = false
            pendingPauseAfterScrub = false
            return positionMs
        }

        val frameRendered = currentDisplayedPictures != displayedPicturesAtSeek
        val timedOut = (nowMs - dispatchedAtMs) >= MAX_FRAME_WAIT_MS
        if (!inFlight || frameRendered || timedOut) {
            inFlight = true
            dispatchedAtMs = nowMs
            displayedPicturesAtSeek = currentDisplayedPictures
            coalescedPositionMs = null
            return positionMs
        }

        coalescedPositionMs = positionMs
        return null
    }

    fun onProgressCheck(
        nowMs: Long,
        currentDisplayedPictures: Int,
        bufferingComplete: Boolean
    ): Pair<Long?, Boolean> {
        if (!inFlight) return null to false

        val elapsed = nowMs - dispatchedAtMs
        val frameRendered = currentDisplayedPictures != displayedPicturesAtSeek
        val bufferSettled = bufferingComplete && elapsed >= MIN_BUFFERING_READY_MS
        val timedOut = elapsed >= MAX_FRAME_WAIT_MS
        if (!frameRendered && !bufferSettled && !timedOut) {
            return null to false
        }

        val nextSeek = if (isScrubbing) coalescedPositionMs else null
        if (nextSeek != null) {
            coalescedPositionMs = null
            inFlight = true
            dispatchedAtMs = nowMs
            displayedPicturesAtSeek = currentDisplayedPictures
            return nextSeek to false
        }

        inFlight = false
        val pauseNow = pendingPauseAfterScrub
        pendingPauseAfterScrub = false
        return null to pauseNow
    }

    fun onScrubEnd(
        shouldPauseWhenDone: Boolean,
        nowMs: Long,
        currentDisplayedPictures: Int
    ): Pair<Long?, Boolean> {
        isScrubbing = false
        val finalPos = coalescedPositionMs
        coalescedPositionMs = null

        return if (finalPos != null) {
            inFlight = true
            dispatchedAtMs = nowMs
            displayedPicturesAtSeek = currentDisplayedPictures
            pendingPauseAfterScrub = shouldPauseWhenDone
            finalPos to false
        } else if (shouldPauseWhenDone && inFlight) {
            pendingPauseAfterScrub = true
            null to false
        } else {
            inFlight = false
            pendingPauseAfterScrub = false
            null to shouldPauseWhenDone
        }
    }

    fun reset() {
        isScrubbing = false
        pendingPauseAfterScrub = false
        inFlight = false
        dispatchedAtMs = 0L
        displayedPicturesAtSeek = 0
        coalescedPositionMs = null
    }
}
