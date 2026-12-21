package com.vrcframe.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class VrcFrameApp : Application() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return

            // Persistent low-importance channel for foreground camera monitor service
            val monitorChannel = NotificationChannel(
                CHANNEL_CAMERA_MONITOR,
                "后台自动加框监听",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "开启自动加框后显示的前台常驻通知"
                setShowBadge(false)
            }

            // Dedicated silent high-importance channel for heads-up & Android 16+ Live Updates
            val progressChannel = NotificationChannel(
                CHANNEL_AUTO_WATERMARK_PROGRESS,
                "自动加框进度",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "检测到新照片自动加框时的静音进度提示（支持实时更新 / 流体云）"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }

            nm.createNotificationChannel(monitorChannel)
            nm.createNotificationChannel(progressChannel)
        }
    }

    companion object {
        const val CHANNEL_CAMERA_MONITOR = "vrcframe_camera_monitor"
        const val CHANNEL_AUTO_WATERMARK_PROGRESS = "auto_watermark_progress"
    }
}
