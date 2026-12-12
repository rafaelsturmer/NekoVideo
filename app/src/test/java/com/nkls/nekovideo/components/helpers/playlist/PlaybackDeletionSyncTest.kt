package com.nkls.nekovideo.components.helpers

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackDeletionSyncTest {

    @After
    fun tearDown() {
        PlaylistManager.clear()
    }

    @Test
    fun reconcilePlaylist_deletingCurrentFileUri_stopsPlayback() {
        val playlist = listOf(
            "file:///storage/emulated/0/Movies/first.mp4",
            "file:///storage/emulated/0/Movies/second.mp4"
        )

        val result = PlaybackDeletionSync.reconcilePlaylist(
            currentPlaylist = playlist,
            currentIndex = 0,
            removedPaths = listOf("/storage/emulated/0/Movies/first.mp4")
        )

        assertEquals(PlaybackDeletionSync.ReconcileResult.StopPlayback, result)
    }

    @Test
    fun reconcilePlaylist_deletingCurrentLockedUri_stopsPlayback() {
        val playlist = listOf(
            "locked:///storage/emulated/0/Private/abc123",
            "locked:///storage/emulated/0/Private/def456"
        )

        val result = PlaybackDeletionSync.reconcilePlaylist(
            currentPlaylist = playlist,
            currentIndex = 1,
            removedPaths = listOf("/storage/emulated/0/Private/def456")
        )

        assertEquals(PlaybackDeletionSync.ReconcileResult.StopPlayback, result)
    }

    @Test
    fun reconcilePlaylist_deletingParentFolderOfCurrentVideo_stopsPlayback() {
        val playlist = listOf(
            "file:///storage/emulated/0/Movies/Action/clip1.mp4",
            "file:///storage/emulated/0/Movies/Other/clip2.mp4"
        )

        val result = PlaybackDeletionSync.reconcilePlaylist(
            currentPlaylist = playlist,
            currentIndex = 0,
            removedPaths = listOf("/storage/emulated/0/Movies/Action")
        )

        assertEquals(PlaybackDeletionSync.ReconcileResult.StopPlayback, result)
    }

    @Test
    fun reconcilePlaylist_deletingSiblingBeforeCurrent_shiftsCurrentIndex() {
        val playlist = listOf(
            "file:///storage/emulated/0/Movies/v0.mp4",
            "file:///storage/emulated/0/Movies/v1.mp4",
            "file:///storage/emulated/0/Movies/v2.mp4"
        )

        val result = PlaybackDeletionSync.reconcilePlaylist(
            currentPlaylist = playlist,
            currentIndex = 2,
            removedPaths = listOf("/storage/emulated/0/Movies/v0.mp4")
        )

        assertEquals(
            PlaybackDeletionSync.ReconcileResult.RemoveQueuedItems(
                remainingPlaylist = listOf(
                    "file:///storage/emulated/0/Movies/v1.mp4",
                    "file:///storage/emulated/0/Movies/v2.mp4"
                ),
                newCurrentIndex = 1,
                removedIndicesDescending = listOf(0)
            ),
            result
        )
    }

    @Test
    fun reconcilePlaylist_deletingMultipleQueuedItemsBeforeAndAfter_updatesIndicesProperly() {
        val playlist = listOf(
            "file:///storage/emulated/0/Movies/v0.mp4",
            "file:///storage/emulated/0/Movies/v1.mp4",
            "file:///storage/emulated/0/Movies/v2.mp4",
            "file:///storage/emulated/0/Movies/v3.mp4",
            "file:///storage/emulated/0/Movies/v4.mp4"
        )

        val result = PlaybackDeletionSync.reconcilePlaylist(
            currentPlaylist = playlist,
            currentIndex = 2,
            removedPaths = listOf(
                "/storage/emulated/0/Movies/v0.mp4",
                "/storage/emulated/0/Movies/v1.mp4",
                "/storage/emulated/0/Movies/v4.mp4"
            )
        )

        assertEquals(
            PlaybackDeletionSync.ReconcileResult.RemoveQueuedItems(
                remainingPlaylist = listOf(
                    "file:///storage/emulated/0/Movies/v2.mp4",
                    "file:///storage/emulated/0/Movies/v3.mp4"
                ),
                newCurrentIndex = 0,
                removedIndicesDescending = listOf(4, 1, 0)
            ),
            result
        )
    }

    @Test
    fun reconcilePlaylist_unrelatedFilesOrPrefixSimilarFolder_returnsUnchanged() {
        val playlist = listOf(
            "file:///storage/emulated/0/Movies/Action2/clip.mp4",
            "file:///storage/emulated/0/Movies/Drama/clip2.mp4"
        )

        val result = PlaybackDeletionSync.reconcilePlaylist(
            currentPlaylist = playlist,
            currentIndex = 0,
            removedPaths = listOf(
                "/storage/emulated/0/Movies/Action",
                "/storage/emulated/0/Movies/Comedy/clip3.mp4"
            )
        )

        assertEquals(PlaybackDeletionSync.ReconcileResult.Unchanged, result)
    }

    @Test
    fun playlistManager_removeIndices_preservesShuffleAndUpdatesIndices() {
        val initial = listOf(
            "file:///storage/emulated/0/Movies/a.mp4",
            "file:///storage/emulated/0/Movies/b.mp4",
            "file:///storage/emulated/0/Movies/c.mp4",
            "file:///storage/emulated/0/Movies/d.mp4"
        )
        PlaylistManager.setPlaylist(initial, startIndex = 2, shuffle = false)
        PlaylistManager.setShuffleEnabled(true)

        val shuffled = PlaylistManager.getFullPlaylist()
        val currentPath = shuffled[PlaylistManager.getCurrentIndex()]
        val indicesToRemove = shuffled.indices.filter { shuffled[it] != currentPath }.take(2).sortedDescending()
        val expectedRemaining = shuffled.filterIndexed { index, _ -> index !in indicesToRemove }
        val expectedNewIndex = expectedRemaining.indexOf(currentPath)

        PlaylistManager.removeIndices(indicesToRemove, expectedNewIndex)

        assertTrue(PlaylistManager.isShuffleEnabled)
        assertEquals(expectedRemaining, PlaylistManager.getFullPlaylist())
        assertEquals(expectedNewIndex, PlaylistManager.getCurrentIndex())
        assertEquals(expectedNewIndex, PlaylistManager.getRequestedIndex())
    }
}
