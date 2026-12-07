package com.nkls.nekovideo.components.helpers.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat

class AppUpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_RESULT) return

        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE
        )
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java
                )
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    AppUpdateManager.onInstallPendingUserAction(confirmIntent)
                } else {
                    Log.w("AppUpdateInstallReceiver", "STATUS_PENDING_USER_ACTION missing EXTRA_INTENT")
                    AppUpdateManager.onInstallFailure(statusMessage)
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdateManager.onInstallSuccess()
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                AppUpdateManager.onInstallAborted()
            }

            else -> {
                Log.e("AppUpdateInstallReceiver", "Install failed ($status): $statusMessage")
                AppUpdateManager.onInstallFailure(statusMessage)
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "com.nkls.nekovideo.ACTION_APP_UPDATE_INSTALL_RESULT"
    }
}
