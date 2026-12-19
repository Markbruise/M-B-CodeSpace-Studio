package com.markbruise.codespace

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val startupUpdateManifest = mutableStateOf<RemoteUpdateManifest?>(null)
    private val startupUpdateCheckSucceeded = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val studioApplication = application as StudioApplication
        val settingsRepository = studioApplication.settingsRepository
        setContent {
            StudioApp(
                settingsRepository = settingsRepository,
                projectStore = studioApplication.projectStore,
                gitHubIntegration = studioApplication.gitHubIntegration,
                aiAssistantService = studioApplication.aiAssistantService,
                extensionManager = studioApplication.extensionManager,
                updateCenterRepository = studioApplication.updateCenterRepository,
                startupUpdateManifest = startupUpdateManifest.value,
                startupUpdateCheckSucceeded = startupUpdateCheckSucceeded.value,
            )
        }
        automaticallyCheckForUpdates(studioApplication)
    }

    private fun automaticallyCheckForUpdates(application: StudioApplication) {
        lifecycleScope.launch {
            try {
                val manifest = withContext(Dispatchers.IO) {
                    application.updateCenterRepository.checkForUpdates(BuildConfig.VERSION_NAME)
                } ?: return@launch
                startupUpdateManifest.value = manifest
                startupUpdateCheckSucceeded.value = true
                if (manifest.isNewerThan(BuildConfig.VERSION_NAME)) {
                    postUpdateNotification(manifest.version)
                }
            } catch (error: IOException) {
                android.util.Log.w(
                    UPDATE_NOTIFICATION_CHANNEL,
                    "Automatic update check failed; using cached release information when available.",
                    error,
                )
                try {
                    startupUpdateManifest.value = withContext(Dispatchers.IO) {
                        application.updateCenterRepository.availableManifest()
                    }
                } catch (cacheError: IOException) {
                    android.util.Log.w(
                        UPDATE_NOTIFICATION_CHANNEL,
                        "No cached release information is available.",
                        cacheError,
                    )
                }
            }
        }
    }

    private fun postUpdateNotification(version: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(UPDATE_NOTIFICATION_CHANNEL) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    UPDATE_NOTIFICATION_CHANNEL,
                    "Studio updates",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            android.app.Notification.Builder(this, UPDATE_NOTIFICATION_CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            android.app.Notification.Builder(this)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("M-B CodeSpace Studio update available")
            .setContentText("Version $version is ready to review in Settings.")
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        manager.notify(UPDATE_NOTIFICATION_ID, notification)
    }

    private companion object {
        const val UPDATE_NOTIFICATION_CHANNEL = "studio-updates"
        const val UPDATE_NOTIFICATION_ID = 3001
    }
}
