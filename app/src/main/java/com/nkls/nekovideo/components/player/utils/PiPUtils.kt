package com.nkls.nekovideo.components.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.annotation.RequiresApi
import kotlin.math.roundToInt

/**
 * Utilitários para Picture-in-Picture
 */
object PiPUtils {

    private const val MIN_ASPECT_RATIO = 0.42
    private const val MAX_ASPECT_RATIO = 2.38

    internal data class PiPRect(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    internal fun computeClampedAspectRatioPair(videoWidth: Int, videoHeight: Int): Pair<Int, Int> {
        if (videoWidth <= 0 || videoHeight <= 0) return 16 to 9
        val ratio = videoWidth.toDouble() / videoHeight.toDouble()
        return when {
            ratio < MIN_ASPECT_RATIO -> 42 to 100
            ratio > MAX_ASPECT_RATIO -> 238 to 100
            else -> videoWidth to videoHeight
        }
    }

    internal fun computeFittedSourceRect(
        container: PiPRect,
        aspectWidth: Int,
        aspectHeight: Int
    ): PiPRect? {
        val containerW = container.right - container.left
        val containerH = container.bottom - container.top
        if (containerW <= 0 || containerH <= 0 || aspectWidth <= 0 || aspectHeight <= 0) {
            return null
        }

        val targetRatio = aspectWidth.toDouble() / aspectHeight.toDouble()
        val containerRatio = containerW.toDouble() / containerH.toDouble()

        val fittedW: Int
        val fittedH: Int
        if (containerRatio > targetRatio) {
            fittedH = containerH
            fittedW = (containerH * targetRatio).roundToInt().coerceIn(1, containerW)
        } else {
            fittedW = containerW
            fittedH = (containerW / targetRatio).roundToInt().coerceIn(1, containerH)
        }

        val left = container.left + (containerW - fittedW) / 2
        val top = container.top + (containerH - fittedH) / 2
        return PiPRect(left, top, left + fittedW, top + fittedH)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun createPiPParams(
        context: Context,
        isPlaying: Boolean,
        videoWidth: Int = 0,
        videoHeight: Int = 0,
        sourceRectHint: Rect? = null,
        autoEnterEnabled: Boolean = false
    ): PictureInPictureParams {
        val actions = ArrayList<RemoteAction>()

        actions.add(
            createRemoteAction(
                context,
                android.R.drawable.ic_media_previous,
                "Previous",
                PiPConstants.REQUEST_CODE_PREVIOUS
            )
        )

        actions.add(
            createRemoteAction(
                context,
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (isPlaying) "Pause" else "Play",
                PiPConstants.REQUEST_CODE_PLAY_PAUSE
            )
        )

        actions.add(
            createRemoteAction(
                context,
                android.R.drawable.ic_media_next,
                "Next",
                PiPConstants.REQUEST_CODE_NEXT
            )
        )

        val (aspectW, aspectH) = computeClampedAspectRatioPair(videoWidth, videoHeight)
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(aspectW, aspectH))
            .setActions(actions)

        if (sourceRectHint != null && !sourceRectHint.isEmpty) {
            builder.setSourceRectHint(sourceRectHint)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnterEnabled)
            builder.setSeamlessResizeEnabled(true)
        }

        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun createDisabledAutoPiPParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(false)
        }
        return builder.build()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun createRemoteAction(
        context: Context,
        iconResId: Int,
        title: String,
        requestCode: Int
    ): RemoteAction {
        val intent = Intent("PIP_CONTROL").apply {
            setPackage(context.packageName)
            putExtra("action", requestCode)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val icon = Icon.createWithResource(context, iconResId)

        return RemoteAction(icon, title, title, pendingIntent)
    }
}
