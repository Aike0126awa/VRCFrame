package com.vrcframe.app.service

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.vrcframe.app.VrcFrameApp

data class PermissionStatus(
    val hasMediaRead: Boolean,
    val hasMediaLocation: Boolean,
    val hasNotifications: Boolean,
) {
    val allGrantedForAutoMonitor: Boolean
        get() = hasMediaRead && hasMediaLocation && hasNotifications
}

object PermissionHelper {

    fun requiredPermissionsForAutoMonitor(): Array<String> {
        return buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(Manifest.permission.ACCESS_MEDIA_LOCATION)
            }
        }.toTypedArray()
    }

    fun missingPermissionsForAutoMonitor(context: Context): Array<String> {
        return requiredPermissionsForAutoMonitor()
            .filterNot { isGranted(context, it) }
            .toTypedArray()
    }

    fun checkStatus(context: Context): PermissionStatus {
        val hasMediaRead = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(context, Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            isGranted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val hasMediaLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            isGranted(context, Manifest.permission.ACCESS_MEDIA_LOCATION)
        } else {
            true
        }
        val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        return PermissionStatus(
            hasMediaRead = hasMediaRead,
            hasMediaLocation = hasMediaLocation,
            hasNotifications = hasNotifications,
        )
    }

    fun hasAutoMonitorPermissions(context: Context): Boolean {
        return checkStatus(context).allGrantedForAutoMonitor
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return isGranted(context, Manifest.permission.POST_NOTIFICATIONS)
    }

    fun canPostPromotedNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < LiveUpdatesDevicePolicy.MIN_LIVE_UPDATES_SDK) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { nm.canPostPromotedNotifications() }.getOrDefault(false)
    }

    fun openPromotedNotificationSettings(context: Context) {
        launchPromotedNotificationSettings(
            context = context,
            addNewTaskFlag = true,
            launch = { context.startActivity(it) },
        )
    }

    /**
     * Attempts to launch the promoted notification settings screen via [launch],
     * falling back to the app's general notification settings if unavailable.
     * Keep [addNewTaskFlag] = false when using an ActivityResultLauncher so the result
     * callback is delivered only after the user returns from Settings.
     */
    fun launchPromotedNotificationSettings(
        context: Context,
        addNewTaskFlag: Boolean = false,
        launch: (Intent) -> Unit,
    ): Boolean {
        val candidateActions = buildList {
            if (Build.VERSION.SDK_INT >= LiveUpdatesDevicePolicy.MIN_LIVE_UPDATES_SDK) {
                add(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                add("android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS")
            }
            add(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }
        for (action in candidateActions) {
            val intent = Intent(action).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                if (addNewTaskFlag) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            try {
                launch(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Try next candidate
            } catch (_: SecurityException) {
                // Try next candidate
            } catch (_: Throwable) {
                // Try next candidate
            }
        }
        return false
    }

    fun openProgressChannelNotificationSettings(context: Context) {
        launchProgressChannelNotificationSettings(
            context = context,
            addNewTaskFlag = true,
            launch = { context.startActivity(it) },
        )
    }

    /**
     * Ensures the high-importance progress notification channel exists, then routes banner settings
     * according to the ROM:
     * - Huawei HarmonyOS / EMUI: Huawei's NotificationAllChannelSettingsActivity (holding the real
     *   banner toggle) requires signature|privileged ACCESS_INTERFACE, while AOSP's
     *   ACTION_APP_NOTIFICATION_SETTINGS opens a legacy screen without the toggle. Open the
     *   nearest reachable parent page (ACTION_APPLICATION_DETAILS_SETTINGS -> 1 tap to "通知管理").
     * - Default / other Chinese OEM ROMs (ColorOS, MagicOS, HyperOS, OriginOS, etc.):
     *   opens the app-level notification settings page (ACTION_APP_NOTIFICATION_SETTINGS).
     * - Recognized stock/AOSP/One UI environments: opens the dedicated progress channel settings
     *   page (ACTION_CHANNEL_NOTIFICATION_SETTINGS), falling back to app notification settings.
     */
    fun launchProgressChannelNotificationSettings(
        context: Context,
        addNewTaskFlag: Boolean = false,
        launch: (Intent) -> Unit,
    ): Boolean {
        VrcFrameApp.ensureProgressNotificationChannel(context)
        if (LiveUpdatesDevicePolicy.isHarmonyOrEmuiRom(context)) {
            if (launchAppDetailsSettings(context, addNewTaskFlag, launch)) {
                return true
            }
            return launchAppNotificationSettings(
                context = context,
                addNewTaskFlag = addNewTaskFlag,
                launch = launch,
            )
        }
        if (LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(context)) {
            return launchAppNotificationSettings(
                context = context,
                addNewTaskFlag = addNewTaskFlag,
                launch = launch,
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channelIntent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, VrcFrameApp.CHANNEL_AUTO_WATERMARK_PROGRESS)
                if (addNewTaskFlag) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            try {
                launch(channelIntent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Fallback below
            } catch (_: SecurityException) {
                // Fallback below
            } catch (_: Throwable) {
                // Fallback below
            }
        }

        return launchAppNotificationSettings(
            context = context,
            addNewTaskFlag = addNewTaskFlag,
            launch = launch,
        )
    }

    fun launchAppNotificationSettings(
        context: Context,
        addNewTaskFlag: Boolean = false,
        launch: (Intent) -> Unit,
    ): Boolean {
        VrcFrameApp.ensureProgressNotificationChannel(context)
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            if (addNewTaskFlag) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching { launch(intent) }.isSuccess
    }

    fun launchAppDetailsSettings(
        context: Context,
        addNewTaskFlag: Boolean = false,
        launch: (Intent) -> Unit,
    ): Boolean {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).apply {
            if (addNewTaskFlag) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching { launch(intent) }.isSuccess
    }

    fun buildOverlayPermissionIntent(context: Context, addNewTaskFlag: Boolean = false): Intent {
        return Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            if (addNewTaskFlag) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    private fun isGranted(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED
    }
}
