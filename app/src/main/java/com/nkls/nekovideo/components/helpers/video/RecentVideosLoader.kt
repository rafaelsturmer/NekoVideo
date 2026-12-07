package com.nkls.nekovideo.components.helpers

import android.content.Context
import android.provider.MediaStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class RecentVideoEntry(
    val videoPath: String,
    val folderPath: String,
    val title: String,
    val durationMs: Long,
    val dateAddedSec: Long
)

object RecentVideosLoader {

    suspend fun load(
        context: Context,
        showPrivateFolders: Boolean,
        limit: Int = 20
    ): List<RecentVideoEntry> = withContext(Dispatchers.IO) {
        val result = ArrayList<RecentVideoEntry>(limit)
        val seenPaths = HashSet<String>(limit)
        val projection = arrayOf(
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DATE_MODIFIED
        )
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC, ${MediaStore.Video.Media.DATE_MODIFIED} DESC"

        runCatching {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                val nameIdx = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val durationIdx = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                val addedIdx = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
                val modifiedIdx = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)

                if (dataIdx < 0) return@use

                while (cursor.moveToNext() && result.size < limit) {
                    val path = cursor.getString(dataIdx) ?: continue
                    if (!seenPaths.add(path)) continue

                    val file = File(path)
                    if (!file.exists() || !file.isFile) continue

                    val ext = file.extension.lowercase()
                    if (ext !in supportedVideoExtensions) continue

                    val parentDir = file.parentFile ?: continue
                    val folderPath = parentDir.absolutePath

                    // Skip Android/data and Android/obb system directories
                    if (path.contains("/Android/data/") || path.contains("/Android/obb/")) continue

                    // Never expose locked folders in the home recent strip
                    if (FolderLockManager.isLocked(folderPath)) continue

                    if (!showPrivateFolders && isHiddenOrNomediaPath(parentDir)) continue

                    val title = if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                            ?: file.nameWithoutExtension
                    } else {
                        file.nameWithoutExtension
                    }

                    val durationMs = if (durationIdx >= 0) cursor.getLong(durationIdx).coerceAtLeast(0L) else 0L
                    val dateAdded = when {
                        addedIdx >= 0 && cursor.getLong(addedIdx) > 0L -> cursor.getLong(addedIdx)
                        modifiedIdx >= 0 -> cursor.getLong(modifiedIdx)
                        else -> file.lastModified() / 1000L
                    }

                    result.add(
                        RecentVideoEntry(
                            videoPath = path,
                            folderPath = folderPath,
                            title = title,
                            durationMs = durationMs,
                            dateAddedSec = dateAdded
                        )
                    )
                }
            }
        }

        result
    }

    private fun isHiddenOrNomediaPath(dir: File): Boolean {
        var current: File? = dir
        while (current != null) {
            val name = current.name
            if (name.startsWith(".")) return true
            if (File(current, ".nomedia").exists()) return true
            if (name == "0" || name == "emulated" || name == "storage") break
            current = current.parentFile
        }
        return false
    }
}
