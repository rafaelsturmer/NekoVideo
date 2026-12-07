package com.nkls.nekovideo.components.helpers.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.nkls.nekovideo.BuildConfig
import com.nkls.nekovideo.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

object AppUpdateManager {

    private const val TAG = "AppUpdateManager"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val DOWNLOAD_READ_TIMEOUT_MS = 30_000
    private const val PROGRESS_EMIT_INTERVAL_MS = 150L
    private const val MAX_REDIRECTS = 5

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hasCheckedOnLaunch = AtomicBoolean(false)

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var pendingInstallRelease: GitHubReleaseInfo? = null

    @Volatile
    private var pendingInstallFile: File? = null

    fun checkOnAppOpen(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            cleanupStaleUpdateFiles(appContext)
        }
        if (BuildConfig.DEBUG) return
        if (hasCheckedOnLaunch.compareAndSet(false, true)) {
            checkForUpdate(appContext, manual = false)
        }
    }

    fun checkForUpdate(context: Context, manual: Boolean = false) {
        val appContext = context.applicationContext
        if (activeJob?.isActive == true) return

        activeJob = scope.launch {
            try {
                _state.value = AppUpdateState.Checking(isManual = manual)

                val releaseJson = fetchLatestReleaseJson(BuildConfig.UPDATE_GITHUB_REPO, manual)
                if (releaseJson == null) {
                    if (!manual && _state.value is AppUpdateState.Checking) {
                        _state.value = AppUpdateState.Idle
                    }
                    return@launch
                }

                val release = AppUpdateVersionComparator.parseLatestReleaseJson(
                    json = releaseJson,
                    supportedAbis = Build.SUPPORTED_ABIS.toList(),
                    appPackageName = appContext.packageName
                )

                if (release == null || !AppUpdateVersionComparator.isNewerVersion(
                        release.tagName,
                        BuildConfig.VERSION_NAME
                    )
                ) {
                    _state.value = if (manual) AppUpdateState.UpToDate(manual) else AppUpdateState.Idle
                    return@launch
                }

                val apkFile = downloadApk(appContext, release)
                val validated = validateDownloadedApk(appContext, apkFile, manual)
                if (!validated) {
                    runCatching { apkFile.delete() }
                    return@launch
                }

                installDownloadedUpdate(appContext, release, apkFile)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update check/download failed", e)
                _state.value = if (manual) {
                    AppUpdateState.Error(
                        appContext.getString(R.string.update_error_generic),
                        isManual = true
                    )
                } else {
                    AppUpdateState.Idle
                }
            }
        }
    }

    fun resumeAfterPermissionGrant(context: Context) {
        val current = _state.value as? AppUpdateState.PermissionRequired ?: return
        val appContext = context.applicationContext
        if (appContext.packageManager.canRequestPackageInstalls()) {
            installDownloadedUpdate(appContext, current.release, current.apkFile)
        }
    }

    fun installReadyUpdate(context: Context) {
        val current = _state.value as? AppUpdateState.ReadyToInstall ?: return
        installDownloadedUpdate(context.applicationContext, current.release, current.apkFile)
    }

    fun markConfirmationLaunched() {
        val current = _state.value as? AppUpdateState.PendingUserConfirmation ?: return
        _state.value = AppUpdateState.ReadyToInstall(current.release, current.apkFile)
    }

    fun onInstallPendingUserAction(confirmIntent: Intent) {
        val release = pendingInstallRelease
        val apkFile = pendingInstallFile
        if (release != null && apkFile != null) {
            _state.value = AppUpdateState.PendingUserConfirmation(release, apkFile, confirmIntent)
        } else {
            Log.w(TAG, "Pending user action received without pending release metadata")
            _state.value = AppUpdateState.Idle
        }
    }

    fun onInstallSuccess() {
        pendingInstallFile?.let { file ->
            runCatching { file.delete() }
        }
        pendingInstallRelease = null
        pendingInstallFile = null
        _state.value = AppUpdateState.Idle
    }

    fun onInstallAborted() {
        pendingInstallRelease = null
        pendingInstallFile = null
        _state.value = AppUpdateState.Idle
    }

    fun onInstallFailure(statusMessage: String?) {
        val message = statusMessage?.takeIf { it.isNotBlank() } ?: "Falha na instalação"
        Log.e(TAG, "PackageInstaller error: $message")
        pendingInstallRelease = null
        pendingInstallFile = null
        _state.value = AppUpdateState.Error(message, isManual = true)
    }

    fun cancelUpdate() {
        activeJob?.cancel()
        activeJob = null
        pendingInstallRelease = null
        pendingInstallFile = null
        _state.value = AppUpdateState.Idle
    }

    fun dismissState() {
        pendingInstallRelease = null
        pendingInstallFile = null
        _state.value = AppUpdateState.Idle
    }

    private fun fetchLatestReleaseJson(repo: String, manual: Boolean): String? {
        val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
        val connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "NekoVideo/${BuildConfig.VERSION_NAME}")
        }
        return try {
            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> connection.inputStream.bufferedReader().use { it.readText() }
                HttpURLConnection.HTTP_NOT_FOUND -> {
                    _state.value = if (manual) AppUpdateState.UpToDate(manual) else AppUpdateState.Idle
                    null
                }
                else -> {
                    Log.w(TAG, "GitHub API returned HTTP $code")
                    if (manual) {
                        _state.value = AppUpdateState.Error(
                            "HTTP $code",
                            isManual = true
                        )
                    } else {
                        _state.value = AppUpdateState.Idle
                    }
                    null
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadApk(context: Context, release: GitHubReleaseInfo): File {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeTag = release.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val targetFile = File(updatesDir, "nekovideo-$safeTag.apk")

        if (targetFile.exists() && release.apkSizeBytes > 0L && targetFile.length() == release.apkSizeBytes) {
            return targetFile
        }

        val partFile = File(updatesDir, "nekovideo-$safeTag.apk.part")
        if (partFile.exists()) {
            partFile.delete()
        }

        var currentUrl = release.apkDownloadUrl
        var connection: HttpURLConnection? = null
        try {
            var redirects = 0
            while (true) {
                coroutineContext.ensureActive()
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = DOWNLOAD_READ_TIMEOUT_MS
                    setRequestProperty("User-Agent", "NekoVideo/${BuildConfig.VERSION_NAME}")
                }
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 ||
                    code == 308
                ) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                        throw IOException("Too many redirects while downloading APK")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    redirects++
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    conn.disconnect()
                    throw IOException("Unexpected HTTP status $code downloading APK")
                }
                connection = conn
                break
            }

            val totalBytes = connection!!.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var downloadedBytes = 0L
            var lastEmitAtMs = 0L
            _state.value = AppUpdateState.Downloading(release, 0L, totalBytes)

            connection.inputStream.use { input ->
                partFile.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmitAtMs >= PROGRESS_EMIT_INTERVAL_MS) {
                            lastEmitAtMs = now
                            _state.value = AppUpdateState.Downloading(release, downloadedBytes, totalBytes)
                        }
                    }
                    output.flush()
                }
            }

            _state.value = AppUpdateState.Downloading(release, downloadedBytes, totalBytes)

            if (partFile.length() <= 0L) {
                throw IOException("Downloaded APK is empty")
            }

            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
            return targetFile
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            throw e
        } finally {
            connection?.disconnect()
        }
    }

    private fun validateDownloadedApk(context: Context, apkFile: File, manual: Boolean): Boolean {
        val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        }

        if (archiveInfo == null) {
            _state.value = if (manual) {
                AppUpdateState.Error(context.getString(R.string.update_error_generic), isManual = true)
            } else {
                AppUpdateState.Idle
            }
            return false
        }

        if (archiveInfo.packageName != context.packageName) {
            Log.w(
                TAG,
                "Release APK package mismatch: expected=${context.packageName} actual=${archiveInfo.packageName}"
            )
            _state.value = AppUpdateState.Error(
                context.getString(R.string.update_error_package_mismatch),
                isManual = true
            )
            return false
        }

        return true
    }

    private fun installDownloadedUpdate(
        context: Context,
        release: GitHubReleaseInfo,
        apkFile: File
    ) {
        pendingInstallRelease = release
        pendingInstallFile = apkFile

        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.value = AppUpdateState.PermissionRequired(release, apkFile)
            return
        }

        _state.value = AppUpdateState.Installing(release, apkFile)

        try {
            val packageInstaller = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }

            val sessionId = packageInstaller.createSession(params)
            val session = packageInstaller.openSession(sessionId)
            var committed = false
            try {
                session.openWrite("base.apk", 0, apkFile.length()).use { output ->
                    apkFile.inputStream().use { input ->
                        input.copyTo(output)
                    }
                    session.fsync(output)
                }

                val receiverIntent = Intent(context, AppUpdateInstallReceiver::class.java).apply {
                    action = AppUpdateInstallReceiver.ACTION_INSTALL_RESULT
                }
                val pendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val callbackIntent = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    receiverIntent,
                    pendingIntentFlags
                )

                session.commit(callbackIntent.intentSender)
                committed = true
            } finally {
                if (!committed) {
                    runCatching { session.abandon() }
                }
                runCatching { session.close() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "PackageInstaller failed, falling back to ACTION_VIEW", e)
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                apkFile
            )
            val fallbackIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            _state.value = AppUpdateState.PendingUserConfirmation(release, apkFile, fallbackIntent)
        }
    }

    private fun cleanupStaleUpdateFiles(context: Context) {
        val updatesDir = File(context.cacheDir, "updates")
        if (!updatesDir.exists()) return
        val activePath = pendingInstallFile?.absolutePath
        updatesDir.listFiles()?.forEach { file ->
            if (file.absolutePath != activePath &&
                (file.name.endsWith(".apk") || file.name.endsWith(".part"))
            ) {
                runCatching { file.delete() }
            }
        }
    }
}
