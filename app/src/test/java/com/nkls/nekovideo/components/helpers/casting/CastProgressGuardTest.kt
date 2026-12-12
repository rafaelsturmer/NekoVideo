package com.nkls.nekovideo.components.helpers.casting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastProgressGuardTest {

    @Test
    fun failedReceiverStayingAtZero_preservesInitialPositionOnDisconnect() {
        val guard = CastProgressGuard()
        val initialPositionMs = 11_861_718L

        guard.onTrackLoadStarted(initialPositionMs)

        // Receiver fails to start or cannot open the video and keeps reporting position = 0
        guard.onReceiverStatus(reportedPositionMs = 0L, isPlaying = false)
        repeat(5) {
            guard.onReceiverStatus(reportedPositionMs = 0L, isPlaying = true)
        }

        assertFalse(guard.hasConfirmedPlayback)
        assertNull(guard.persistablePositionMs())
        assertEquals(initialPositionMs, guard.resolveHandoffPositionMs())
    }

    @Test
    fun receiverIgnoringInitialResumeSeek_preservesInitialTimestamp() {
        val guard = CastProgressGuard()
        val initialPositionMs = 11_940_000L

        guard.onTrackLoadStarted(initialPositionMs)
        guard.onReceiverStatus(reportedPositionMs = 15_000L, isPlaying = true)

        assertFalse(guard.hasConfirmedPlayback)
        assertNull(guard.persistablePositionMs())
        assertEquals(initialPositionMs, guard.resolveHandoffPositionMs())
    }

    @Test
    fun confirmedResumeFollowedByZeroReset_keepsLastConfirmedPosition() {
        val guard = CastProgressGuard()

        guard.onTrackLoadStarted(11_940_000L)
        guard.onInitialResumeConfirmed(11_942_000L)
        assertTrue(guard.hasConfirmedPlayback)
        assertEquals(11_942_000L, guard.persistablePositionMs())

        guard.onReceiverStatus(reportedPositionMs = 13_500_000L, isPlaying = true)
        assertEquals(13_500_000L, guard.persistablePositionMs())

        // Receiver crashes / stops and starts reporting 0
        guard.onReceiverStatus(reportedPositionMs = 0L, isPlaying = false)
        guard.onReceiverStatus(reportedPositionMs = 0L, isPlaying = true)

        assertEquals(13_500_000L, guard.persistablePositionMs())
        assertEquals(13_500_000L, guard.resolveHandoffPositionMs())
    }

    @Test
    fun keyframeAlignedResumeWithinTolerance_confirmsViaStatus() {
        val guard = CastProgressGuard()
        val initialPositionMs = 100_000L

        guard.onTrackLoadStarted(initialPositionMs)
        // Paused near target does not confirm yet
        guard.onReceiverStatus(reportedPositionMs = 97_000L, isPlaying = false)
        assertFalse(guard.hasConfirmedPlayback)

        // Playing within tolerance (100_000 - 5_000 = 95_000) confirms
        guard.onReceiverStatus(reportedPositionMs = 97_000L, isPlaying = true)
        assertTrue(guard.hasConfirmedPlayback)
        assertEquals(97_000L, guard.persistablePositionMs())
        assertEquals(97_000L, guard.resolveHandoffPositionMs())
    }

    @Test
    fun freshTrackStartingFromZero_ignoresZeroAndConfirmsPositivePlayback() {
        val guard = CastProgressGuard()

        guard.onTrackLoadStarted(0L)
        guard.onReceiverStatus(reportedPositionMs = 0L, isPlaying = true)
        assertFalse(guard.hasConfirmedPlayback)
        assertNull(guard.persistablePositionMs())
        assertEquals(0L, guard.resolveHandoffPositionMs())

        guard.onReceiverStatus(reportedPositionMs = 4_000L, isPlaying = true)
        assertTrue(guard.hasConfirmedPlayback)
        assertEquals(4_000L, guard.persistablePositionMs())
        assertEquals(4_000L, guard.resolveHandoffPositionMs())

        // Subsequent reset to 0 does not discard confirmed position
        guard.onReceiverStatus(reportedPositionMs = 0L, isPlaying = false)
        assertEquals(4_000L, guard.persistablePositionMs())
        assertEquals(4_000L, guard.resolveHandoffPositionMs())
    }

    @Test
    fun manualSeek_requiresPlaybackAtNewTargetAndIgnoresStalePreSeekPolls() {
        val guard = CastProgressGuard()

        guard.onTrackLoadStarted(1_200_000L)
        guard.onInitialResumeConfirmed(1_205_000L)
        assertEquals(1_205_000L, guard.persistablePositionMs())

        // User seeks backward to 300_000 ms while paused
        guard.onManualSeekSucceeded(300_000L)
        assertNull(guard.persistablePositionMs())
        assertEquals(1_205_000L, guard.resolveHandoffPositionMs())

        // Stale poll from old higher position must NOT falsely confirm the backward seek
        guard.onReceiverStatus(reportedPositionMs = 1_206_000L, isPlaying = true)
        assertNull(guard.persistablePositionMs())
        assertEquals(1_205_000L, guard.resolveHandoffPositionMs())

        // Paused poll at new target waits until playback runs
        guard.onReceiverStatus(reportedPositionMs = 301_000L, isPlaying = false)
        assertNull(guard.persistablePositionMs())

        // Playing near target confirms new position
        guard.onReceiverStatus(reportedPositionMs = 302_000L, isPlaying = true)
        assertEquals(302_000L, guard.persistablePositionMs())
        assertEquals(302_000L, guard.resolveHandoffPositionMs())

        // Seeking back to 0 confirms only once playback reaches positive opening window
        guard.onManualSeekSucceeded(0L)
        assertNull(guard.persistablePositionMs())
        guard.onReceiverStatus(reportedPositionMs = 0L, isPlaying = true)
        assertNull(guard.persistablePositionMs())
        guard.onReceiverStatus(reportedPositionMs = 2_000L, isPlaying = true)
        assertEquals(2_000L, guard.persistablePositionMs())
        assertEquals(2_000L, guard.resolveHandoffPositionMs())
    }

    @Test
    fun reset_clearsAllTrackingState() {
        val guard = CastProgressGuard()
        guard.onTrackLoadStarted(60_000L)
        guard.onInitialResumeConfirmed(61_000L)

        guard.reset()

        assertEquals(0L, guard.initialStartPositionMs)
        assertEquals(0L, guard.pendingResumeTargetMs)
        assertFalse(guard.hasConfirmedPlayback)
        assertEquals(0L, guard.lastConfirmedPositionMs)
        assertNull(guard.persistablePositionMs())
        assertEquals(0L, guard.resolveHandoffPositionMs())
    }
}
