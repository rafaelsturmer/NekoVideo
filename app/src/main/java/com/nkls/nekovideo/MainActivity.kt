package com.nkls.nekovideo

import android.app.PictureInPictureParams
import android.app.PictureInPictureUiState
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import com.nkls.nekovideo.components.OptimizedThumbnailManager
import com.nkls.nekovideo.components.helpers.DLNACastManager
import com.nkls.nekovideo.components.helpers.FilesManager
import com.nkls.nekovideo.components.helpers.PinnedFoldersStore
import com.nkls.nekovideo.components.helpers.PlaylistManager
import com.nkls.nekovideo.components.helpers.VideoTagStore
import com.nkls.nekovideo.components.pages.mainscreen.MainScreen
import com.nkls.nekovideo.components.player.MediaControllerManager
import com.nkls.nekovideo.components.player.PiPUtils
import com.nkls.nekovideo.language.LanguageManager
import com.nkls.nekovideo.services.FolderVideoScanner
import com.nkls.nekovideo.theme.NekoVideoTheme
import com.nkls.nekovideo.theme.ThemeManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var themeManager: ThemeManager

    private fun applySystemBarsForTheme(themeMode: String) {
        val isDarkTheme = when (themeMode) {
            "light" -> false
            "dark" -> true
            else -> {
                val nightModeFlags = resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK
                nightModeFlags == android.content.res.Configuration.UI_MODE_NIGHT_YES
            }
        }

        enableEdgeToEdge(
            statusBarStyle = if (isDarkTheme) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT
                )
            },
            navigationBarStyle = if (isDarkTheme) {
                SystemBarStyle.dark(android.graphics.Color.BLACK)
            } else {
                SystemBarStyle.light(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT
                )
            }
        )
    }

    var externalVideoReceived = false
        private set

    private var _externalVideoReceived = mutableStateOf(false)

    // Função para resetar (chamada do MainScreen)
    fun resetExternalVideoFlag() {
        externalVideoReceived = false
        _externalVideoReceived.value = false
    }

    // NOVO: Variável para controlar intent da notificação
    private var lastIntentAction: String? = null
    private var lastIntentTime: Long = 0

    private var _openPlayerRequestCount = mutableIntStateOf(0)
    private var _lastIntentAction = mutableStateOf<String?>(null)
    private var _lastIntentTime = mutableStateOf(0L)
    private var _openFolderPath = mutableStateOf<String?>(null)


    private var _isInPiPMode = mutableStateOf(false)
    val isInPiPMode: Boolean get() = _isInPiPMode.value
    val isInPiPModeState get() = _isInPiPMode  // ✅ Expor State para Compose observar
    private var _isTransitioningToPiP = mutableStateOf(false)
    val isTransitioningToPiP: Boolean get() = _isTransitioningToPiP.value
    val isTransitioningToPiPState get() = _isTransitioningToPiP
    private var isPlayerOverlayVisible = false
    private var lastPiPParams: PictureInPictureParams? = null

    private fun isPlaybackActiveForScreenOn(): Boolean {
        val controller = MediaControllerManager.getCurrentController() ?: return false
        return controller.isPlaying ||
            (controller.playWhenReady && controller.playbackState == Player.STATE_BUFFERING)
    }

    fun setPlayerOverlayVisible(visible: Boolean) {
        isPlayerOverlayVisible = visible
        if (!visible) {
            disableAutoPiP()
        }
    }

    fun disableAutoPiP() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            updatePiPParams(PiPUtils.createDisabledAutoPiPParams())
        }
    }

    // ✅ FUNÇÕES PIP
    fun enterPiPMode(params: PictureInPictureParams? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                _isTransitioningToPiP.value = true
                val targetParams = params ?: lastPiPParams ?: PiPUtils.createPiPParams(
                    this,
                    isPlaying = isPlaybackActiveForScreenOn()
                )

                if (!enterPictureInPictureMode(targetParams)) {
                    _isTransitioningToPiP.value = false
                }
            } catch (e: Exception) {
                _isTransitioningToPiP.value = false
                Log.e("MainActivity", "Erro ao entrar em PiP: ${e.message}")
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun updatePiPParams(params: PictureInPictureParams) {
        lastPiPParams = params
        try {
            setPictureInPictureParams(params)
        } catch (e: Exception) {
            Log.e("MainActivity", "Erro ao atualizar PiP params: ${e.message}")
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    override fun onPictureInPictureUiStateChanged(pipState: PictureInPictureUiState) {
        super.onPictureInPictureUiStateChanged(pipState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            if (pipState.isTransitioningToPip) {
                _isTransitioningToPiP.value = true
            } else if (!_isInPiPMode.value) {
                _isTransitioningToPiP.value = false
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        _isTransitioningToPiP.value = false
        _isInPiPMode.value = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            keepScreenOn(isPlaybackActiveForScreenOn())
        }

        Log.d("MainActivity", "PiP mode: $isInPictureInPictureMode")
    }

    private fun handleExternalMediaIntent(intent: Intent) {
        val clipUris = intent.clipData?.let { clip ->
            (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        }.orEmpty()

        val uris = when (intent.action) {
            Intent.ACTION_VIEW -> {
                if (clipUris.size > 1) clipUris else listOfNotNull(intent.data ?: clipUris.firstOrNull())
            }
            Intent.ACTION_SEND -> listOfNotNull(
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: clipUris.firstOrNull()
                    ?: intent.data
            )
            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.takeIf { it.isNotEmpty() } ?: clipUris
            }
            else -> emptyList()
        }
        val videos = uris.filterIsInstance<Uri>().filter {
            when (it.scheme) {
                "content", "file", "http", "https" -> true
                else -> false
            }
        }
        if (videos.isNotEmpty()) handleExternalVideos(videos)
    }

    private fun handleExternalVideos(uris: List<Uri>) {
        lifecycleScope.launch {
            try {
                val paths = uris.map { it.toString() }.filter { it.isNotEmpty() }
                if (paths.isEmpty()) return@launch

                PlaylistManager.setPlaylist(paths, startIndex = 0, shuffle = false)
                MediaPlaybackService.startWithPlaylist(this@MainActivity, paths, 0)

                // Sinaliza para a composição abrir o overlay
                _externalVideoReceived.value = true
            } catch (e: Exception) {
                Log.e("MainActivity", "Erro ao processar vídeos externos", e)
            }
        }
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val currentTime = System.currentTimeMillis()
        lastIntentTime = currentTime
        lastIntentAction = intent?.action


        when (intent?.action) {
            "OPEN_PLAYER" -> {
                _openPlayerRequestCount.intValue += 1
            }
            Intent.ACTION_VIEW, Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> handleExternalMediaIntent(intent)
            null -> {
                Log.d("MainActivity", "   ⚠️ Action NULL")
            }
            else -> {
                Log.d("MainActivity", "   ❓ Action desconhecida: ${intent.action}")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        themeManager = ThemeManager(this)
        LanguageManager.initialize()
        com.nkls.nekovideo.components.helpers.TagSyncBridge.attach(this)
        VideoTagStore.resumePendingAutomaticBackup(this)

        applySystemBarsForTheme(themeManager.themeMode.value)
        FilesManager.SecureFoldersVisibility.resetOnAppStart(this)

        // PROCESSAR intent inicial
        handleNotificationIntent(intent)
        _lastIntentAction.value = lastIntentAction
        _lastIntentTime.value = lastIntentTime

        PinnedFoldersStore.load(this)

        setContent {
            val currentTheme by themeManager.themeMode.collectAsState()
            val configuration = LocalConfiguration.current

            val openPlayerRequestCount = _openPlayerRequestCount.intValue
            val actionState = _lastIntentAction.value
            val timeState = _lastIntentTime.value
            val folderPathState = _openFolderPath.value
            val externalVideoState = _externalVideoReceived.value

            LaunchedEffect(currentTheme, configuration.uiMode) {
                applySystemBarsForTheme(currentTheme)
            }

            NekoVideoTheme(themeManager = themeManager) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MainScreen(
                        hostActivity = this@MainActivity,
                        intent = intent,
                        themeManager = themeManager,
                        openPlayerRequestCount = openPlayerRequestCount,
                        lastAction = actionState,
                        lastTime = timeState,
                        openFolderPath = folderPathState,
                        externalVideoReceived = externalVideoState,
                        onFolderPathConsumed = { _openFolderPath.value = null }
                    )
                }
            }
        }

        OptimizedThumbnailManager.startPeriodicCleanup()

        // One-time migration: limpa cache centralizado antigo
        OptimizedThumbnailManager.clearOldCentralizedCache(this)
    }

    fun keepScreenOn(keep: Boolean) {
        if (keep) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun pausePlaybackForBackgroundIfNeeded() {
        if (isFinishing) return

        val backgroundPlaybackEnabled = getSharedPreferences("nekovideo_settings", Context.MODE_PRIVATE)
            .getBoolean("background_playback", true)
        if (!backgroundPlaybackEnabled && !_isInPiPMode.value) {
            val controller = MediaControllerManager.getCurrentController()
            if (controller != null) {
                MediaPlaybackService.pauseForBackground(this)
            }
        }
    }

    override fun onUserLeaveHint() {
        val autoPiPEnabled = getSharedPreferences("nekovideo_settings", Context.MODE_PRIVATE)
            .getBoolean("auto_pip", true)
        val playWhenReady = MediaControllerManager.getCurrentController()?.playWhenReady == true
        val shouldAutoEnterPiP = autoPiPEnabled &&
            isPlayerOverlayVisible &&
            playWhenReady &&
            !DLNACastManager.getInstance(this).isConnected &&
            !_isInPiPMode.value

        if (shouldAutoEnterPiP) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                _isTransitioningToPiP.value = true
            }
            if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S) {
                enterPiPMode()
            }
        } else {
            pausePlaybackForBackgroundIfNeeded()
        }
        super.onUserLeaveHint()
    }

    override fun onStart() {
        super.onStart()
        if (isInPictureInPictureMode || _isInPiPMode.value) {
            keepScreenOn(isPlaybackActiveForScreenOn())
        }
    }

    override fun onPause() {
        super.onPause()
        val inPiP = isInPictureInPictureMode || _isInPiPMode.value || _isTransitioningToPiP.value
        if (!inPiP || !isPlaybackActiveForScreenOn()) {
            keepScreenOn(false)
        }
        OptimizedThumbnailManager.cancelLoading("")
    }

    override fun onStop() {
        super.onStop()
        _isTransitioningToPiP.value = false
        keepScreenOn(false)
        pausePlaybackForBackgroundIfNeeded()
    }

    override fun onDestroy() {
        // Se o player está pausado quando a Activity é destruída (ex: botão back),
        // para o serviço e zera a playlist para não contaminar um cast futuro
        val controller = MediaControllerManager.getCurrentController()
        if (controller != null && !controller.isPlaying) {
            PlaylistManager.clear()
            MediaPlaybackService.stopService(this)
        }
        VideoTagStore.flushAutomaticBackupNow(this)
        super.onDestroy()
        MediaControllerManager.disconnect()
        OptimizedThumbnailManager.stopPeriodicCleanup()
        OptimizedThumbnailManager.clearCache()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Log.d("BackDebug", "═══════════════════════════════════════")
        Log.d("BackDebug", "📱 onNewIntent - Voltou ao app!")
        Log.d("BackDebug", "   Action: ${intent.action}")
        Log.d("BackDebug", "   Data: ${intent.data}")
        Log.d("BackDebug", "═══════════════════════════════════════")

        setIntent(intent)
        handleNotificationIntent(intent)

        // Atualizar states
        _lastIntentAction.value = lastIntentAction
        _lastIntentTime.value = lastIntentTime

    }

    override fun onResume() {
        super.onResume()
        _isTransitioningToPiP.value = false
        FolderVideoScanner.startStartupScan(this)
        Log.d("BackDebug", "📱 onResume - App em primeiro plano")
    }

}

fun Context.findActivity(): ComponentActivity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is ComponentActivity) return context
        context = context.baseContext
    }
    return null
}

