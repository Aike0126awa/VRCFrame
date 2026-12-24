package com.vrcframe.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.vrcframe.app.R
import com.vrcframe.app.VrcFrameApp
import com.vrcframe.app.data.model.LiveUpdatesMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    // In-memory only. Never retain the notification text, photo URI or other metadata.
    private val lastResult = MutableStateFlow<Int?>(null)
    val lastPromotionResult = lastResult.asStateFlow()
    private var inspection: Job? = null

    private val lock = Any()
    private val classicBatch = ClassicNotificationBatch()
    private var lastStage: String? = null
    private var generation = 0L
    private var lastPostedPercent = -100
    private var lastPostedAtMs = 0L
    private var dismissJob: Job? = null

    @Volatile
    private var liveUpdatesMode: LiveUpdatesMode = LiveUpdatesMode.AUTO

    fun setLiveUpdatesMode(mode: LiveUpdatesMode) {
        liveUpdatesMode = mode
    }

    fun cancelPendingDismiss() {
        synchronized(lock) {
            generation++
            dismissJob?.cancel()
            dismissJob = null
        }
    }

    fun resetThrottle() {
        synchronized(lock) {
            lastStage = null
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

            val shouldSkip = !force && stageText == lastStage &&
                abs(clamped - lastPostedPercent) < MIN_PERCENT_DELTA &&
                (now - lastPostedAtMs) < MIN_UPDATE_INTERVAL_MS
            if (shouldSkip) return
            lastStage = stageText
            lastPostedPercent = clamped
            lastPostedAtMs = now
        }

        val safeTotal = totalCount.coerceAtLeast(1)
        val safeIdx = currentIndex.coerceIn(1, safeTotal)
        val queueSuffix = if (safeTotal > 1) " ($safeIdx/$safeTotal)" else ""
        val title = customTitle ?: if (isLivePhoto) {
            context.getString(R.string.notif_processing_live, queueSuffix)
        } else {
            context.getString(R.string.notif_processing_static, queueSuffix)
        }
        val shortText = (customShortText ?: "${clamped}%").take(6)

        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val resumePendingIntent = buildOpenAppPendingIntent(context.applicationContext)
        postProgressNotification(
            context = context,
            notificationManager = nm,
            title = title,
            contentText = stageText,
            progress = clamped,
            shortCriticalText = shortText,
            isCompleted = false,
            twoStepLiveMode = twoStepLiveMode,
            contentIntent = resumePendingIntent,
            timeoutMs = IN_PROGRESS_SAFETY_TIMEOUT_MS,
        )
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
            lastStage = null
            lastPostedPercent = 35
            lastPostedAtMs = SystemClock.elapsedRealtime()
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val resumePendingIntent = buildOpenAppPendingIntent(context.applicationContext)
        postProgressNotification(
            context = context,
            notificationManager = nm,
            title = context.getString(R.string.notif_waiting_live_title),
            contentText = context.getString(R.string.notif_waiting_live_text),
            progress = 35,
            shortCriticalText = context.getString(R.string.notif_waiting_live_short),
            isCompleted = false,
            twoStepLiveMode = true,
            contentIntent = resumePendingIntent,
            timeoutMs = LIVE_RELAY_TIMEOUT_MS,
        )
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
            lastStage = null
            lastPostedPercent = -100
            lastPostedAtMs = 0L
        }

        val title = if (succeededCount == 1) {
            appContext.getString(R.string.notif_complete_single)
        } else {
            appContext.getString(R.string.notif_complete_multi, succeededCount)
        }
        val contentText = if (lastOutputUri != null) {
            appContext.getString(R.string.notif_complete_tap_view)
        } else {
            appContext.getString(R.string.notif_complete_saved_dir)
        }
        val viewPendingIntent = lastOutputUri?.let { buildViewImagePendingIntent(appContext, it) }

        val live = postProgressNotification(
            context = appContext,
            notificationManager = nm,
            title = title,
            contentText = contentText,
            progress = 100,
            shortCriticalText = "✓",
            isCompleted = true,
            twoStepLiveMode = false,
            contentIntent = viewPendingIntent,
            timeoutMs = COMPLETE_TIMEOUT_MS,
        )

        if (!live) return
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
            .setContentTitle(context.getString(R.string.notif_failed_title))
            .setContentText(reason.take(80))
            .setOngoing(false)
            .setAutoCancel(true)
            .setSilent(true)
            .setTimeoutAfter(ERROR_AUTO_TIMEOUT_MS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        nm.notify(ERROR_NOTIFICATION_ID, errorNotification)
    }

    private const val READY_ID = 8471

    fun cancelReady(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(READY_ID)
    }

    fun cameraOpened(context: Context) {
        if (synchronized(lock) { classicBatch.activeTag != null }) return
        if (!hasNotificationPermission(context)) return
        val tier = LiveUpdatesDevicePolicy.resolveSupportTier(context)
        if (LiveUpdatesDevicePolicy.shouldUseLiveUpdates(tier, liveUpdatesMode) &&
            canPostPromotedNotifications(context) &&
            (tier == LiveUpdatesSupportTier.VERIFIED || lastResult.value !in
                listOf(R.string.live_result_standard, R.string.live_result_failed, R.string.live_result_structure))
        ) return
        val notification = NotificationCompat.Builder(context, VrcFrameApp.CHANNEL_AUTO_WATERMARK_PROGRESS)
            .setSmallIcon(R.drawable.ic_tile_watermark)
            .setContentTitle(context.getString(R.string.notif_ready))
            .setContentIntent(buildOpenAppPendingIntent(context))
            .setAutoCancel(true)
            .setTimeoutAfter(5000L)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(READY_ID, notification)
    }

    fun cancelProgress(context: Context) {
        val tag = synchronized(lock) {
            dismissJob?.cancel()
            dismissJob = null
            lastStage = null
            lastPostedPercent = -100
            lastPostedAtMs = 0L
            classicBatch.cancel()
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (tag != null) manager.cancel(tag, PROGRESS_NOTIFICATION_ID)
        manager.cancel(PROGRESS_NOTIFICATION_ID)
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

    @androidx.annotation.RequiresApi(36)
    private fun inspectPromotion(manager: NotificationManager) {
        synchronized(lock) {
            if (inspection?.isActive == true) return
            inspection = notifierScope.launch(Dispatchers.IO) {
                // notify() is asynchronous. Inspect the system copy, not the local builder.
                delay(350)
                val active = runCatching {
                    manager.activeNotifications.firstOrNull {
                        it.id == PROGRESS_NOTIFICATION_ID && it.tag == null
                    }?.notification
                }.getOrNull()
                val result = when {
                    active == null -> R.string.live_result_unknown
                    active.flags and Notification.FLAG_PROMOTED_ONGOING != 0 -> R.string.live_result_promoted
                    !active.hasPromotableCharacteristics() -> R.string.live_result_structure
                    else -> R.string.live_result_standard
                }
                synchronized(lock) {
                    if (inspection == coroutineContext[Job]) lastResult.value = result
                }
            }
        }
    }

    private fun postProgressNotification(
        context: Context,
        notificationManager: NotificationManager,
        title: String,
        contentText: String,
        progress: Int,
        shortCriticalText: String,
        isCompleted: Boolean,
        twoStepLiveMode: Boolean,
        contentIntent: PendingIntent?,
        timeoutMs: Long,
    ): Boolean {
        val tier = LiveUpdatesDevicePolicy.resolveSupportTier(context)
        val shouldAttemptLiveUpdates = LiveUpdatesDevicePolicy.shouldUseLiveUpdates(
            tier = tier,
            mode = liveUpdatesMode,
        )
        val allowed = shouldAttemptLiveUpdates && canPostPromotedNotifications(context)
        // A successful notify() does not imply promotion. Check the actual progress
        // notification before deciding whether to expire the completion capsule.
        val promoted = isCompleted && allowed && tier != LiveUpdatesSupportTier.VERIFIED &&
            Build.VERSION.SDK_INT >= 36 && runCatching {
                notificationManager.activeNotifications.any {
                    it.id == PROGRESS_NOTIFICATION_ID && it.tag == null &&
                        it.notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0
                }
            }.getOrDefault(false)
        val standardFinish = isCompleted && allowed && !LiveUpdatesDevicePolicy.expireCompletion(tier, promoted)
        // Once a batch falls back, keep its identity even if promotion becomes available again.
        val continuingClassic = synchronized(lock) { classicBatch.activeTag != null }
        if (allowed && !standardFinish && !continuingClassic &&
            Build.VERSION.SDK_INT >= LiveUpdatesDevicePolicy.MIN_LIVE_UPDATES_SDK
        ) {
            val postedLiveUpdate = runCatching {
                val liveNotification = buildLiveUpdatesNotification(
                    context = context,
                    title = title,
                    contentText = contentText,
                    progress = progress,
                    shortCriticalText = shortCriticalText,
                    isCompleted = isCompleted,
                    twoStepLiveMode = twoStepLiveMode,
                    contentIntent = contentIntent,
                    timeoutMs = timeoutMs,
                )
                notificationManager.notify(PROGRESS_NOTIFICATION_ID, liveNotification)
            }.isSuccess
            if (postedLiveUpdate) {
                inspectPromotion(notificationManager)
                return true
            }
        }

        synchronized(lock) {
            inspection?.cancel()
            inspection = null
            lastResult.value = when {
                standardFinish -> R.string.live_result_standard
                !shouldAttemptLiveUpdates -> null
                !allowed -> R.string.live_result_permission
                else -> R.string.live_result_failed
            }
        }
        val post = synchronized(lock) { classicBatch.next(isCompleted) }
        val classicNotification = buildClassicProgressNotification(
            context = context,
            title = title,
            contentText = contentText,
            progress = progress,
            isCompleted = isCompleted,
            silent = post.silentFromStart,
            contentIntent = contentIntent,
            timeoutMs = if (isCompleted) 0L else timeoutMs,
        )
        runCatching {
            if (!continuingClassic) {
                cancelReady(context)
                // Remove any untagged Live Update when falling back to classic.
                if (shouldAttemptLiveUpdates) notificationManager.cancel(PROGRESS_NOTIFICATION_ID)
            }
            notificationManager.notify(post.tag, PROGRESS_NOTIFICATION_ID, classicNotification)
        }.onFailure {
            synchronized(lock) {
                if (!continuingClassic && classicBatch.activeTag == post.tag) classicBatch.cancel()
            }
        }
        return false
    }

    private fun buildLiveUpdatesNotification(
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

        return builder.build()
    }

    private fun buildClassicProgressNotification(
        context: Context,
        title: String,
        contentText: String,
        progress: Int,
        isCompleted: Boolean,
        silent: Boolean,
        contentIntent: PendingIntent?,
        timeoutMs: Long,
    ): Notification {
        val builder = NotificationCompat.Builder(
            context,
            VrcFrameApp.CHANNEL_AUTO_WATERMARK_PROGRESS,
        )
            .setSmallIcon(if (isCompleted) R.drawable.ic_check else R.drawable.ic_tile_watermark)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(!isCompleted)
            .setOnlyAlertOnce(true)
            .apply { if (silent) setSilent(true) }
            .setTimeoutAfter(timeoutMs)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (!isCompleted) {
            builder.setProgress(100, progress, false)
        } else {
            builder.setProgress(0, 0, false)
        }

        if (contentIntent != null) {
            builder.setContentIntent(contentIntent)
            if (isCompleted) {
                builder.setAutoCancel(true)
            }
        }

        return builder.build()
    }

    fun isLiveUpdatesSupported(): Boolean =
        Build.VERSION.SDK_INT >= LiveUpdatesDevicePolicy.MIN_LIVE_UPDATES_SDK

    fun canPostPromotedNotifications(context: Context): Boolean =
        PermissionHelper.canPostPromotedNotifications(context)

    fun openPromotedNotificationSettings(context: Context) {
        PermissionHelper.openPromotedNotificationSettings(context)
    }

    private fun hasNotificationPermission(context: Context): Boolean =
        PermissionHelper.hasNotificationPermission(context)
}
