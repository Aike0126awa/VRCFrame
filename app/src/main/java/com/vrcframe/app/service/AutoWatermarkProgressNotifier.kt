package com.vrcframe.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.vrcframe.app.R
import com.vrcframe.app.VrcFrameApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Manages silent heads-up progress & completion notifications for background auto-watermarking,
 * strictly isolated (ID 1002) from the foreground watcher notification (ID 1001).
 *
 * Android 16+ (API 36+) Live Updates / ColorOS 17 流体云:
 * - In-progress: clean progress bar, capsule shows percentage, title shows (i/N).
 * - Completed: in-place silent update on the exact same notification ID with setOnlyAlertOnce(true)
 *   so it stays/collapses into the top capsule "[VRCFrame] ✓", clickable to open the generated photo,
 *   auto-dismissing after 3 seconds (3.2s fallback cancel, immediately cancelled if new work arrives).
 */
object AutoWatermarkProgressNotifier {

    const val PROGRESS_NOTIFICATION_ID = 1002
    private const val ERROR_NOTIFICATION_ID = 1003

    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val MIN_PERCENT_DELTA = 5
    private const val MIN_UPDATE_INTERVAL_MS = 400L
    private const val IN_PROGRESS_SAFETY_TIMEOUT_MS = 30_000L
    private const val LIVE_RELAY_TIMEOUT_MS = 20_000L
    private const val COMPLETE_TIMEOUT_MS = 3_000L
    private const val COMPLETE_FALLBACK_CANCEL_MS = 3_200L
    private const val ERROR_AUTO_TIMEOUT_MS = 5_000L

    private val notifierScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val lock = Any()
    private var generation = 0L
    private var lastPostedPercent = -100
    private var lastPostedAtMs = 0L
    private var dismissJob: Job? = null

    fun cancelPendingDismiss() {
        synchronized(lock) {
            generation++
            dismissJob?.cancel()
            dismissJob = null
        }
    }

    fun resetThrottle() {
        synchronized(lock) {
            lastPostedPercent = -100
            lastPostedAtMs = 0L
        }
    }

    fun notifyProgress(
        context: Context,
        percent: Int,
        stageText: String,
        isLivePhoto: Boolean,
        currentIndex: Int,
        totalCount: Int,
        force: Boolean = false,
        twoStepLiveMode: Boolean = false,
        customTitle: String? = null,
        customShortText: String? = null,
    ) {
        if (!hasNotificationPermission(context)) return

        val clamped = percent.coerceIn(0, 100)
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            dismissJob?.cancel()
            dismissJob = null

            val shouldSkip = !force &&
                abs(clamped - lastPostedPercent) < MIN_PERCENT_DELTA &&
                (now - lastPostedAtMs) < MIN_UPDATE_INTERVAL_MS
            if (shouldSkip) return
            lastPostedPercent = clamped
            lastPostedAtMs = now
        }

        val safeTotal = totalCount.coerceAtLeast(1)
        val safeIdx = currentIndex.coerceIn(1, safeTotal)
        val queueSuffix = if (safeTotal > 1) " ($safeIdx/$safeTotal)" else ""
        val title = customTitle ?: if (isLivePhoto) {
            "正在处理实况$queueSuffix"
        } else {
            "正在加框$queueSuffix"
        }
        val shortText = (customShortText ?: "${clamped}%").take(6)

        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val resumePendingIntent = buildOpenAppPendingIntent(context.applicationContext)
        val notification = buildNotification(
            context = context,
            title = title,
            contentText = stageText,
            progress = clamped,
            shortCriticalText = shortText,
            isCompleted = false,
            twoStepLiveMode = twoStepLiveMode,
            contentIntent = resumePendingIntent,
            timeoutMs = IN_PROGRESS_SAFETY_TIMEOUT_MS,
        )
        nm.notify(PROGRESS_NOTIFICATION_ID, notification)
    }

    /**
     * Relay state between Stage-1 static frame (35%) and Stage-2 Live Photo MP4 append.
     * Holds the two-step segmented ProgressStyle at midpoint 35% without dismissing.
     */
    fun notifyWaitingForLivePhoto(context: Context) {
        if (!hasNotificationPermission(context)) return
        synchronized(lock) {
            dismissJob?.cancel()
            dismissJob = null
            lastPostedPercent = 35
            lastPostedAtMs = SystemClock.elapsedRealtime()
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val resumePendingIntent = buildOpenAppPendingIntent(context.applicationContext)
        val notification = buildNotification(
            context = context,
            title = "等待实况数据 (1/2)",
            contentText = "正在等待相机写入实况视频...",
            progress = 35,
            shortCriticalText = "实况...",
            isCompleted = false,
            twoStepLiveMode = true,
            contentIntent = resumePendingIntent,
            timeoutMs = LIVE_RELAY_TIMEOUT_MS,
        )
        nm.notify(PROGRESS_NOTIFICATION_ID, notification)
    }

    /**
     * In-place silent update on PROGRESS_NOTIFICATION_ID with setOnlyAlertOnce(true) so the
     * notification does not re-pop a big banner, showing "[VRCFrame] ✓" for 3s then auto-dismissing.
     */
    fun notifyBatchCompleted(
        context: Context,
        succeededCount: Int,
        lastOutputUri: Uri?,
    ) {
        if (succeededCount <= 0) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (!hasNotificationPermission(context)) return

        val appContext = context.applicationContext
        val myGen: Long
        synchronized(lock) {
            generation++
            myGen = generation
            dismissJob?.cancel()
            dismissJob = null
            lastPostedPercent = -100
            lastPostedAtMs = 0L
        }

        val title = if (succeededCount == 1) {
            "相框已生成"
        } else {
            "已为 $succeededCount 张照片添加相框"
        }
        val contentText = if (lastOutputUri != null) "点击查看图片" else "已保存至 Pictures/VRCFrame"
        val viewPendingIntent = lastOutputUri?.let { buildViewImagePendingIntent(appContext, it) }

        val notification = buildNotification(
            context = appContext,
            title = title,
            contentText = contentText,
            progress = 100,
            shortCriticalText = "✓",
            isCompleted = true,
            twoStepLiveMode = false,
            contentIntent = viewPendingIntent,
            timeoutMs = COMPLETE_TIMEOUT_MS,
        )
        nm.notify(PROGRESS_NOTIFICATION_ID, notification)

        val job = notifierScope.launch {
            delay(COMPLETE_FALLBACK_CANCEL_MS)
            val shouldCancel = synchronized(lock) { generation == myGen }
            if (shouldCancel) {
                nm.cancel(PROGRESS_NOTIFICATION_ID)
            }
        }
        synchronized(lock) {
            if (generation == myGen) {
                dismissJob = job
            } else {
                job.cancel()
            }
        }
    }

    fun notifyFailed(context: Context, reason: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (!hasNotificationPermission(context)) return

        val errorNotification = NotificationCompat.Builder(
            context,
            VrcFrameApp.CHANNEL_AUTO_WATERMARK_PROGRESS,
        )
            .setSmallIcon(R.drawable.ic_tile_watermark)
            .setContentTitle("VRCFrame 自动加框失败")
            .setContentText(reason.take(80))
            .setOngoing(false)
            .setAutoCancel(true)
            .setSilent(true)
            .setTimeoutAfter(ERROR_AUTO_TIMEOUT_MS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        nm.notify(ERROR_NOTIFICATION_ID, errorNotification)
    }

    fun cancelProgress(context: Context) {
        synchronized(lock) {
            dismissJob?.cancel()
            dismissJob = null
            lastPostedPercent = -100
            lastPostedAtMs = 0L
        }
        context.getSystemService(NotificationManager::class.java)?.cancel(PROGRESS_NOTIFICATION_ID)
    }

    private fun buildOpenAppPendingIntent(context: Context): PendingIntent {
        val openIntent = Intent(context, com.vrcframe.app.ui.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            3105,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildViewImagePendingIntent(context: Context, imageUri: Uri): PendingIntent {
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(imageUri, "image/jpeg")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val requestCode = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
        return PendingIntent.getActivity(
            context,
            requestCode,
            viewIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildNotification(
        context: Context,
        title: String,
        contentText: String,
        progress: Int,
        shortCriticalText: String,
        isCompleted: Boolean,
        twoStepLiveMode: Boolean,
        contentIntent: PendingIntent?,
        timeoutMs: Long,
    ): Notification {
        return if (Build.VERSION.SDK_INT >= 36) {
            val trackerIconRes = if (isCompleted) R.drawable.ic_check else R.drawable.ic_tracker_dot
            val progressStyle = Notification.ProgressStyle().apply {
                if (twoStepLiveMode) {
                    addProgressSegment(Notification.ProgressStyle.Segment(35))
                    addProgressSegment(Notification.ProgressStyle.Segment(65))
                    addProgressPoint(Notification.ProgressStyle.Point(35))
                } else {
                    addProgressSegment(Notification.ProgressStyle.Segment(100))
                }
                setProgress(progress)
                setProgressTrackerIcon(Icon.createWithResource(context, trackerIconRes))
            }

            val extras = Bundle().apply {
                putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
            }

            val builder = Notification.Builder(context, VrcFrameApp.CHANNEL_AUTO_WATERMARK_PROGRESS)
                .setSmallIcon(R.drawable.ic_tile_watermark)
                .setContentTitle(title)
                .setContentText(contentText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setStyle(progressStyle)
                .setShortCriticalText(shortCriticalText)
                .addExtras(extras)
                .setTimeoutAfter(timeoutMs)

            if (contentIntent != null) {
                builder.setContentIntent(contentIntent)
                if (isCompleted) {
                    builder.setAutoCancel(true)
                }
            }

            builder.build()
        } else {
            val builder = NotificationCompat.Builder(
                context,
                VrcFrameApp.CHANNEL_AUTO_WATERMARK_PROGRESS,
            )
                .setSmallIcon(R.drawable.ic_tile_watermark)
                .setContentTitle(title)
                .setContentText(contentText)
                .setProgress(100, progress, false)
                .setOngoing(!isCompleted)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setTimeoutAfter(timeoutMs)
                .setPriority(NotificationCompat.PRIORITY_HIGH)

            if (contentIntent != null) {
                builder.setContentIntent(contentIntent)
                if (isCompleted) {
                    builder.setAutoCancel(true)
                }
            }

            builder.build()
        }
    }

    fun isLiveUpdatesSupported(): Boolean = Build.VERSION.SDK_INT >= 36

    fun canPostPromotedNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return true
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { nm.canPostPromotedNotifications() }.getOrDefault(false)
    }

    fun openPromotedNotificationSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= 36) {
            val promoIntent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(promoIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Fallback below
            } catch (_: Throwable) {
                // Fallback below
            }
        }
        val fallbackIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallbackIntent) }
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }
}
