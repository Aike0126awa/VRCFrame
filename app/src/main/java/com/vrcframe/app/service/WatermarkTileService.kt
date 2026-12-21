package com.vrcframe.app.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.vrcframe.app.ui.MainActivity

/**
 * Quick Settings tile ("VRC 水印") to toggle background DCIM/Camera auto-watermarking.
 *
 * - Syncs tile state from CameraMonitorService.isRunning in onStartListening().
 * - Validates required permissions before starting; if missing, launches MainActivity via
 *   API 34+ startActivityAndCollapse(PendingIntent) (with legacy fallback on API < 34).
 */
class WatermarkTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileWithServiceState()
    }

    override fun onClick() {
        super.onClick()
        if (CameraMonitorService.isRunning.value) {
            CameraMonitorService.stop(applicationContext)
            updateTileUi(active = false)
            return
        }

        if (!PermissionHelper.hasAutoMonitorPermissions(applicationContext)) {
            openAppForPermissions()
            updateTileUi(active = false)
            return
        }

        val started = CameraMonitorService.start(applicationContext)
        if (!started) {
            openAppForPermissions()
        }
        updateTileUi(active = started)
    }

    private fun syncTileWithServiceState() {
        updateTileUi(active = CameraMonitorService.isRunning.value)
    }

    private fun updateTileUi(active: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "监听中" else "已关闭"
        }
        tile.updateTile()
    }

    private fun openAppForPermissions() {
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_SETTINGS_FOR_PERMISSIONS, true)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                applicationContext,
                1001,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        fun requestTileSync(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, WatermarkTileService::class.java),
                )
            }
        }
    }
}
