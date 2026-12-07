package com.nkls.nekovideo.components.helpers.update

import android.content.Intent
import java.io.File

data class GitHubReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long
)

sealed class AppUpdateState {
    data object Idle : AppUpdateState()
    data class Checking(val isManual: Boolean) : AppUpdateState()
    data class Downloading(
        val release: GitHubReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateState()
    data class Installing(
        val release: GitHubReleaseInfo,
        val apkFile: File
    ) : AppUpdateState()
    data class PermissionRequired(
        val release: GitHubReleaseInfo,
        val apkFile: File
    ) : AppUpdateState()
    data class PendingUserConfirmation(
        val release: GitHubReleaseInfo,
        val apkFile: File,
        val confirmIntent: Intent
    ) : AppUpdateState()
    data class ReadyToInstall(
        val release: GitHubReleaseInfo,
        val apkFile: File
    ) : AppUpdateState()
    data class UpToDate(val isManual: Boolean) : AppUpdateState()
    data class Error(val message: String, val isManual: Boolean) : AppUpdateState()
}
