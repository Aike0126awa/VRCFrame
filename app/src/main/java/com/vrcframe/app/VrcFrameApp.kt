package com.vrcframe.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.vrcframe.app.data.prefs.SettingsRepository
import com.vrcframe.app.service.AutoWatermarkProgressNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class VrcFrameApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        appScope.launch {
            SettingsRepository(applicationContext).settingsFlow.collect { settings ->
                AutoWatermarkProgressNotifier.setLiveUpdatesMode(settings.liveUpdatesMode)
            }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return

            // Persistent low-importance channel for foreground camera monitor service
            val monitorChannel = NotificationChannel(
                CHANNEL_CAMERA_MONITOR,
                getString(R.string.channel_monitor_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.channel_monitor_desc)
                setShowBadge(false)
            }

            nm.createNotificationChannel(monitorChannel)
            ensureProgressNotificationChannel(applicationContext)
        }
    }

    companion object {
        const val CHANNEL_CAMERA_MONITOR = "vrcframe_camera_monitor"
        const val CHANNEL_AUTO_WATERMARK_PROGRESS = "auto_watermark_progress"

        fun ensureProgressNotificationChannel(context: android.content.Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val progressChannel = NotificationChannel(
                CHANNEL_AUTO_WATERMARK_PROGRESS,
                context.getString(R.string.channel_progress_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.channel_progress_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(progressChannel)
        }
    }
}
