package com.nkls.nekovideo.components.player.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrubSeekCoalescerTest {

    @Test
    fun rapidRequests_dispatchFirstAndCoalesceUntilFrameOrTimeout() {
        val coalescer = ScrubSeekCoalescer()
        coalescer.onScrubStart()

        assertEquals(10_000L, coalescer.onSeekRequested(10_000L, nowMs = 1_000L, currentDisplayedPictures = 5))
        assertTrue(coalescer.inFlight)

        assertNull(coalescer.onSeekRequested(20_000L, nowMs = 1_015L, currentDisplayedPictures = 5))
        assertNull(coalescer.onSeekRequested(35_000L, nowMs = 1_030L, currentDisplayedPictures = 5))
        assertEquals(35_000L, coalescer.coalescedPositionMs)

        // Premature buffering=100% before MIN_BUFFERING_READY_MS must not abort decode
        assertEquals(null to false, coalescer.onProgressCheck(nowMs = 1_030L, currentDisplayedPictures = 5, bufferingComplete = true))

        // Frame render unblocks immediately and dispatches the latest coalesced target
        assertEquals(35_000L to false, coalescer.onProgressCheck(nowMs = 1_040L, currentDisplayedPictures = 6, bufferingComplete = false))
        assertNull(coalescer.coalescedPositionMs)
        assertTrue(coalescer.inFlight)

        // Fallback release via bufferingComplete >= MIN_BUFFERING_READY_MS and MAX_FRAME_WAIT_MS timeout
        assertNull(coalescer.onSeekRequested(50_000L, nowMs = 1_050L, currentDisplayedPictures = 6))
        assertEquals(50_000L to false, coalescer.onProgressCheck(nowMs = 1_075L, currentDisplayedPictures = 6, bufferingComplete = true))

        assertNull(coalescer.onSeekRequested(70_000L, nowMs = 1_090L, currentDisplayedPictures = 6))
        assertEquals(70_000L to false, coalescer.onProgressCheck(nowMs = 1_195L, currentDisplayedPictures = 6, bufferingComplete = false))
    }

    @Test
    fun onScrubEnd_flushesFinalPositionAndDefersPauseUntilRendered() {
        val coalescer = ScrubSeekCoalescer()
        coalescer.onScrubStart()

        assertEquals(15_000L, coalescer.onSeekRequested(15_000L, nowMs = 2_000L, currentDisplayedPictures = 10))
        assertNull(coalescer.onSeekRequested(45_000L, nowMs = 2_020L, currentDisplayedPictures = 10))

        val (finalSeek, pauseNow) = coalescer.onScrubEnd(
            shouldPauseWhenDone = true,
            nowMs = 2_030L,
            currentDisplayedPictures = 10
        )
        assertEquals(45_000L, finalSeek)
        assertFalse(pauseNow)
        assertTrue(coalescer.pendingPauseAfterScrub)
        assertFalse(coalescer.isScrubbing)

        // Not rendered yet -> keep waiting
        assertEquals(null to false, coalescer.onProgressCheck(nowMs = 2_050L, currentDisplayedPictures = 10, bufferingComplete = false))

        // Rendered -> complete final frame and signal deferred pause
        assertEquals(null to true, coalescer.onProgressCheck(nowMs = 2_060L, currentDisplayedPictures = 11, bufferingComplete = false))
        assertFalse(coalescer.inFlight)
        assertFalse(coalescer.pendingPauseAfterScrub)
    }

    @Test
    fun nonScrubSeek_bypassesCoalescerImmediately() {
        val coalescer = ScrubSeekCoalescer()

        assertEquals(12_000L, coalescer.onSeekRequested(12_000L, nowMs = 500L, currentDisplayedPictures = 2))
        assertFalse(coalescer.inFlight)
        assertEquals(22_000L, coalescer.onSeekRequested(22_000L, nowMs = 505L, currentDisplayedPictures = 2))
        assertFalse(coalescer.inFlight)
    }
}
