package com.nkls.nekovideo.components.helpers

/**
 * Reconciles active playback playlists and saved paths when files or folders
 * are deleted or hidden from the library.
 */
object PlaybackDeletionSync {

    sealed class ReconcileResult {
        object Unchanged : ReconcileResult()
        object StopPlayback : ReconcileResult()
        data class RemoveQueuedItems(
            val remainingPlaylist: List<String>,
            val newCurrentIndex: Int,
            val removedIndicesDescending: List<Int>
        ) : ReconcileResult()
    }

    fun normalizePath(uriOrPath: String): String {
        val stripped = when {
            uriOrPath.startsWith("locked://") -> uriOrPath.removePrefix("locked://")
            uriOrPath.startsWith("file://") -> uriOrPath.removePrefix("file://")
            else -> uriOrPath
        }
        return stripped.trimEnd('/')
    }

    fun isPathAffected(candidateUriOrPath: String, removedPath: String): Boolean {
        val itemPath = normalizePath(candidateUriOrPath)
        val targetPath = normalizePath(removedPath)
        if (itemPath.isBlank() || targetPath.isBlank()) return false
        return itemPath == targetPath || itemPath.startsWith("$targetPath/")
    }

    fun isAnyPathAffected(candidateUriOrPath: String, removedPaths: Collection<String>): Boolean =
        removedPaths.any { isPathAffected(candidateUriOrPath, it) }

    fun reconcilePlaylist(
        currentPlaylist: List<String>,
        currentIndex: Int,
        removedPaths: Collection<String>
    ): ReconcileResult {
        if (currentPlaylist.isEmpty() || removedPaths.isEmpty()) {
            return ReconcileResult.Unchanged
        }

        val affectedIndices = mutableSetOf<Int>()
        currentPlaylist.forEachIndexed { index, uri ->
            if (isAnyPathAffected(uri, removedPaths)) {
                affectedIndices.add(index)
            }
        }
        if (affectedIndices.isEmpty()) {
            return ReconcileResult.Unchanged
        }

        val safeCurrentIndex = currentIndex.coerceIn(0, currentPlaylist.lastIndex)
        if (safeCurrentIndex in affectedIndices || affectedIndices.size >= currentPlaylist.size) {
            return ReconcileResult.StopPlayback
        }

        val remainingPlaylist = currentPlaylist.filterIndexed { index, _ -> index !in affectedIndices }
        val removedBeforeCurrent = affectedIndices.count { it < safeCurrentIndex }
        val newCurrentIndex = (safeCurrentIndex - removedBeforeCurrent).coerceIn(0, remainingPlaylist.lastIndex)

        return ReconcileResult.RemoveQueuedItems(
            remainingPlaylist = remainingPlaylist,
            newCurrentIndex = newCurrentIndex,
            removedIndicesDescending = affectedIndices.sortedDescending()
        )
    }
}
