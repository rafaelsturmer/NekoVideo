package com.nkls.nekovideo.components.helpers

/**
 * Failsafe guard for local playback progress persistence.
 *
 * Ensures that loading a paused item, scrubbing or seeking while paused without
 * pressing Play, or transient 0 ms positions cannot overwrite an already-saved
 * resume timestamp or mark an unplayed video as finished.
 */
class PlaybackProgressGuard {

    var trackedUri: String? = null
        private set

    var hasPlayedCurrentItem: Boolean = false
        private set

    var hasUnplayedSeek: Boolean = false
        private set

    var isScrubbing: Boolean = false
        private set

    var initialResumePositionMs: Long = 0L
        private set

    fun onMediaItemLoaded(uri: String?, initialPositionMs: Long = 0L) {
        trackedUri = uri
        hasPlayedCurrentItem = false
        hasUnplayedSeek = false
        isScrubbing = false
        initialResumePositionMs = initialPositionMs.coerceAtLeast(0L)
    }

    fun onPlaybackStarted(uri: String?) {
        if (uri.isNullOrBlank()) return
        if (trackedUri != uri) {
            trackedUri = uri
            initialResumePositionMs = 0L
        }
        hasPlayedCurrentItem = true
        if (!isScrubbing) {
            hasUnplayedSeek = false
        }
    }

    fun onScrubStateChanged(uri: String?, scrubbing: Boolean, isPlaying: Boolean) {
        if (uri != null && trackedUri != uri) {
            onMediaItemLoaded(uri)
        }
        isScrubbing = scrubbing
        if (scrubbing) {
            hasUnplayedSeek = true
        } else if (isPlaying) {
            hasPlayedCurrentItem = true
            hasUnplayedSeek = false
        }
    }

    fun onSeek(uri: String?, isActivelyPlaying: Boolean) {
        if (uri != null && trackedUri != uri) {
            onMediaItemLoaded(uri)
        }
        if (isScrubbing || !isActivelyPlaying) {
            hasUnplayedSeek = true
        }
    }

    fun canPersist(uri: String?, positionMs: Long, existingSavedPositionMs: Long = 0L): Boolean {
        if (uri.isNullOrBlank()) return false
        if (trackedUri != null && trackedUri != uri) return false
        if (!hasPlayedCurrentItem || isScrubbing || hasUnplayedSeek) return false
        if (positionMs <= 0L && (existingSavedPositionMs > 0L || initialResumePositionMs > 0L)) {
            return false
        }
        return true
    }

    fun canClearOnPlaybackEnded(uri: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        if (trackedUri != null && trackedUri != uri) return false
        return hasPlayedCurrentItem && !isScrubbing && !hasUnplayedSeek
    }

    fun reset() {
        trackedUri = null
        hasPlayedCurrentItem = false
        hasUnplayedSeek = false
        isScrubbing = false
        initialResumePositionMs = 0L
    }
}
