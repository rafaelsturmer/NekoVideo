package com.nkls.nekovideo.components.helpers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressGuardTest {

    private val videoUri = "file:///storage/emulated/0/Movies/sample.mkv"
    private val otherUri = "file:///storage/emulated/0/Movies/other.mkv"

    @Test
    fun pausedLoad_blocksPersistenceUntilPlaybackStarts() {
        val guard = PlaybackProgressGuard()

        guard.onMediaItemLoaded(videoUri, initialPositionMs = 11_861_718L)
        assertFalse(guard.hasPlayedCurrentItem)
        assertFalse(guard.canPersist(videoUri, positionMs = 0L, existingSavedPositionMs = 11_861_718L))
        assertFalse(guard.canPersist(videoUri, positionMs = 11_861_718L, existingSavedPositionMs = 11_861_718L))

        guard.onPlaybackStarted(videoUri)
        assertTrue(guard.hasPlayedCurrentItem)
        assertTrue(guard.canPersist(videoUri, positionMs = 11_862_500L, existingSavedPositionMs = 11_861_718L))
    }

    @Test
    fun closingDuringInitialBufferingBeforePlaybackStarts_blocksPersistence() {
        val guard = PlaybackProgressGuard()

        guard.onMediaItemLoaded(videoUri, initialPositionMs = 600_000L)

        assertFalse(guard.canPersist(videoUri, positionMs = 600_000L, existingSavedPositionMs = 600_000L))
        assertFalse(guard.canClearOnPlaybackEnded(videoUri))
    }

    @Test
    fun playThenPause_persistsProgressCleanly() {
        val guard = PlaybackProgressGuard()

        guard.onMediaItemLoaded(videoUri, initialPositionMs = 60_000L)
        guard.onPlaybackStarted(videoUri)

        assertTrue(guard.canPersist(videoUri, positionMs = 120_000L, existingSavedPositionMs = 60_000L))
        assertTrue(guard.canClearOnPlaybackEnded(videoUri))
    }

    @Test
    fun accidentalSeekbarScrubWhilePaused_blocksOverwriteUntilPlayPressed() {
        val guard = PlaybackProgressGuard()

        guard.onMediaItemLoaded(videoUri, initialPositionMs = 600_000L)
        guard.onPlaybackStarted(videoUri)
        assertTrue(guard.canPersist(videoUri, positionMs = 610_000L, existingSavedPositionMs = 600_000L))

        // User paused and accidentally tapped/dragged the seekbar without pressing Play
        guard.onScrubStateChanged(videoUri, scrubbing = true, isPlaying = false)
        guard.onSeek(videoUri, isActivelyPlaying = false)
        guard.onScrubStateChanged(videoUri, scrubbing = false, isPlaying = false)

        assertTrue(guard.hasUnplayedSeek)
        assertFalse(guard.canPersist(videoUri, positionMs = 10_000L, existingSavedPositionMs = 610_000L))
        assertFalse(guard.canClearOnPlaybackEnded(videoUri))

        // Pressing Play confirms the new position and unlocks persistence
        guard.onPlaybackStarted(videoUri)
        assertFalse(guard.hasUnplayedSeek)
        assertTrue(guard.canPersist(videoUri, positionMs = 10_500L, existingSavedPositionMs = 610_000L))
    }

    @Test
    fun accidentalDoubleTapOrGestureSeekWhilePaused_blocksUntilPlayPressed() {
        val guard = PlaybackProgressGuard()

        guard.onMediaItemLoaded(videoUri, initialPositionMs = 500_000L)
        guard.onPlaybackStarted(videoUri)

        guard.onSeek(videoUri, isActivelyPlaying = false)
        assertTrue(guard.hasUnplayedSeek)
        assertFalse(guard.canPersist(videoUri, positionMs = 510_000L, existingSavedPositionMs = 500_000L))

        guard.onPlaybackStarted(videoUri)
        assertFalse(guard.hasUnplayedSeek)
        assertTrue(guard.canPersist(videoUri, positionMs = 511_000L, existingSavedPositionMs = 500_000L))
    }

    @Test
    fun scrubbingWhilePlaying_blocksMidScrubAndAllowsAfterScrubEnds() {
        val guard = PlaybackProgressGuard()

        guard.onMediaItemLoaded(videoUri, initialPositionMs = 100_000L)
        guard.onPlaybackStarted(videoUri)

        guard.onScrubStateChanged(videoUri, scrubbing = true, isPlaying = true)
        guard.onSeek(videoUri, isActivelyPlaying = false)
        assertFalse(guard.canPersist(videoUri, positionMs = 200_000L, existingSavedPositionMs = 100_000L))

        guard.onScrubStateChanged(videoUri, scrubbing = false, isPlaying = true)
        assertFalse(guard.hasUnplayedSeek)
        assertTrue(guard.canPersist(videoUri, positionMs = 200_000L, existingSavedPositionMs = 100_000L))
    }

    @Test
    fun doubleTapSeekWhileActivelyPlaying_remainsPersistable() {
        val guard = PlaybackProgressGuard()

        guard.onMediaItemLoaded(videoUri, initialPositionMs = 100_000L)
        guard.onPlaybackStarted(videoUri)

        guard.onSeek(videoUri, isActivelyPlaying = true)
        assertFalse(guard.hasUnplayedSeek)
        assertTrue(guard.canPersist(videoUri, positionMs = 110_000L, existingSavedPositionMs = 100_000L))
    }

    @Test
    fun transientZeroPosition_blockedWhenExistingOrInitialResumeIsPositive() {
        val guard = PlaybackProgressGuard()

        guard.onMediaItemLoaded(videoUri, initialPositionMs = 900_000L)
        guard.onPlaybackStarted(videoUri)

        assertFalse(guard.canPersist(videoUri, positionMs = 0L, existingSavedPositionMs = 900_000L))
        assertFalse(guard.canPersist(videoUri, positionMs = 0L, existingSavedPositionMs = 0L))
        assertTrue(guard.canPersist(videoUri, positionMs = 1_000L, existingSavedPositionMs = 900_000L))
    }

    @Test
    fun switchingUriOrResetting_clearsConfirmationState() {
        val guard = PlaybackProgressGuard()

        guard.onMediaItemLoaded(videoUri, initialPositionMs = 0L)
        guard.onPlaybackStarted(videoUri)
        assertTrue(guard.canPersist(videoUri, positionMs = 25_000L, existingSavedPositionMs = 0L))

        // Different URI mismatch is blocked until loaded/started
        assertFalse(guard.canPersist(otherUri, positionMs = 25_000L, existingSavedPositionMs = 0L))

        guard.onMediaItemLoaded(otherUri, initialPositionMs = 0L)
        assertFalse(guard.hasPlayedCurrentItem)
        assertFalse(guard.canPersist(otherUri, positionMs = 5_000L, existingSavedPositionMs = 0L))

        guard.reset()
        assertFalse(guard.hasPlayedCurrentItem)
        assertFalse(guard.canPersist(videoUri, positionMs = 25_000L, existingSavedPositionMs = 0L))
    }
}
