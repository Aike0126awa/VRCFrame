package com.vrcframe.app.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import java.io.File
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.work.WorkManager
import com.vrcframe.app.R
import com.vrcframe.app.VrcFrameApp
import com.vrcframe.app.data.media.ExifMetadataReader
import com.vrcframe.app.data.model.ProcessResult
import com.vrcframe.app.data.model.WatermarkRenderParams
import com.vrcframe.app.data.prefs.SettingsRepository
import com.vrcframe.app.engine.livephoto.LivePhotoProcessor
import com.vrcframe.app.engine.livephoto.LivePhotoXmpCodec
import com.vrcframe.app.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.math.max

/**
 * Dedicated Foreground Service (foregroundServiceType="specialUse") that directly hosts BOTH:
 * 1. The MediaStore ContentObserver (90s sliding window + IS_PENDING follow-up rescans), AND
 * 2. The single-threaded serial watermarking consumer loop on its own SupervisorJob + Dispatchers.IO scope.
 *
 * Completely decoupled from WorkManager background throttling and Activity/ViewModel lifecycles.
 * Watcher notification (ID 1001, IMPORTANCE_LOW) is strictly isolated from progress/Live Updates (ID 1002).
 */
class CameraMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var overlayBubble: MonitorOverlayBubble

    private var contentObserver: ContentObserver? = null
    private var cameraFileObserver: FileObserver? = null
    private var debounceScanJob: Job? = null
    private var pendingRescanJob: Job? = null
    private var liveUpgradeCheckJob: Job? = null
    private var liveRelayTimeoutJob: Job? = null
    private var consumerJob: Job? = null
    private var monitorStartSec: Long = 0L

    private val cameraManager by lazy { getSystemService(CameraManager::class.java) }
    private var watchingCamera = false
    private val available = mutableSetOf<String>()
    private val busy = mutableSetOf<String>()
    private val closeReady = Runnable { AutoWatermarkProgressNotifier.cancelReady(this) }
    private val cameraCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            available.add(cameraId)
            if (busy.remove(cameraId) && busy.isEmpty()) mainHandler.postDelayed(closeReady, 500)
        }

        override fun onCameraUnavailable(cameraId: String) {
            // Ignore initial unavailable states and concurrent physical cameras.
            if (!watchingCamera || !available.remove(cameraId)) return
            if (busy.add(cameraId) && busy.size == 1) {
                mainHandler.removeCallbacks(closeReady)
                runCatching { AutoWatermarkProgressNotifier.cameraOpened(this@CameraMonitorService) }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(applicationContext)
        overlayBubble = MonitorOverlayBubble(applicationContext)
        monitorStartSec = System.currentTimeMillis() / 1000L
        activeInstance = this
        // Cancel any legacy WorkManager auto-watermark chains to avoid duplicate/cancelled jobs
        runCatching {
            val wm = WorkManager.getInstance(applicationContext)
            wm.cancelUniqueWork(AutoWatermarkWorker.UNIQUE_WORK_NAME)
            wm.cancelUniqueWork("vrcframe_serial_auto_watermark")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMonitoringAndSelf()
            return START_NOT_STICKY
        }

        if (!PermissionHelper.hasAutoMonitorPermissions(this)) {
            Log.w(WATCH_TAG, "Missing required permissions, stopping service")
            stopMonitoringAndSelf()
            return START_NOT_STICKY
        }

        promoteToForeground()
        if (!watchingCamera) runCatching {
            cameraManager?.registerAvailabilityCallback(cameraCallback, mainHandler)
            watchingCamera = true
        }.onFailure { Log.w(WATCH_TAG, "Camera availability unavailable", it) }
        registerCameraObserver()
        startCameraFileObserver()

        _isRunning.value = true
        serviceScope.launch {
            settingsRepository.updateAutoWatermarkEnabled(true)
            syncOverlayVisibility()
        }
        WatermarkTileService.requestTileSync(this)

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (watchingCamera) cameraManager?.unregisterAvailabilityCallback(cameraCallback)
        watchingCamera = false
        mainHandler.removeCallbacks(closeReady)
        closeReady.run()
        if (activeInstance === this) activeInstance = null
        mainHandler.post { overlayBubble.hide() }
        unregisterCameraObserver()
        stopCameraFileObserver()
        debounceScanJob?.cancel()
        pendingRescanJob?.cancel()
        liveUpgradeCheckJob?.cancel()
        liveRelayTimeoutJob?.cancel()
        consumerJob?.cancel()
        AutoWatermarkQueue.clearPendingOnServiceStop()
        AutoWatermarkProgressNotifier.cancelProgress(applicationContext)
        serviceScope.cancel()
        _isRunning.value = false
        WatermarkTileService.requestTileSync(this)
        super.onDestroy()
    }

    private fun stopMonitoringAndSelf() {
        serviceScope.launch { settingsRepository.updateAutoWatermarkEnabled(false) }
        mainHandler.post { overlayBubble.hide() }
        _isRunning.value = false
        WatermarkTileService.requestTileSync(this)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun promoteToForeground() {
        val notification = buildWatcherNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                WATCHER_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(WATCHER_NOTIFICATION_ID, notification)
        }
    }

    private fun buildWatcherNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            2001,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = Intent(this, CameraMonitorService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            2002,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, VrcFrameApp.CHANNEL_CAMERA_MONITOR)
            .setSmallIcon(R.drawable.ic_tile_watermark)
            .setContentTitle("VRCFrame 自动加框监听中")
            .setContentText("点击可快速唤醒并补扫刚拍的照片")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, "停止监听", stopPending)
            .build()
    }

    private suspend fun syncOverlayVisibility() {
        val enabled = settingsRepository.getSettings().overlayBubbleEnabled
        val canDraw = Settings.canDrawOverlays(applicationContext)
        mainHandler.post {
            if (enabled && canDraw && _isRunning.value) {
                overlayBubble.show(
                    onOpenApp = {
                        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        runCatching { startActivity(openIntent) }
                    },
                    onStopMonitor = {
                        stopMonitoringAndSelf()
                    },
                )
            } else {
                overlayBubble.hide()
            }
        }
    }

    private fun registerCameraObserver() {
        if (contentObserver != null) return
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                Log.i(WATCH_TAG, "ContentObserver.onChange selfChange=$selfChange uri=$uri")
                scheduleCameraScan()
            }
        }
        contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            true,
            observer,
        )
        contentObserver = observer
    }

    private fun unregisterCameraObserver() {
        contentObserver?.let {
            runCatching { contentResolver.unregisterContentObserver(it) }
        }
        contentObserver = null
    }

    /**
     * Kernel inotify FileObserver on DCIM/Camera — bypasses OEM ContentObserver IPC proxying
     * (e.g., ColorOS OplusHansManager p_service) directly inside this foreground service process.
     */
    private fun startCameraFileObserver() {
        if (cameraFileObserver != null) return
        @Suppress("DEPRECATION")
        val cameraDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
            "Camera",
        )
        if (!cameraDir.exists() || !cameraDir.isDirectory) return

        val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO
        val observer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(cameraDir, mask) {
                override fun onEvent(event: Int, path: String?) {
                    if (path != null && (path.endsWith(".jpg", true) || path.endsWith(".jpeg", true))) {
                        Log.i(WATCH_TAG, "FileObserver.onEvent event=$event path=$path")
                        scheduleCameraScan()
                    }
                }
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(cameraDir.absolutePath, mask) {
                override fun onEvent(event: Int, path: String?) {
                    if (path != null && (path.endsWith(".jpg", true) || path.endsWith(".jpeg", true))) {
                        Log.i(WATCH_TAG, "FileObserver.onEvent event=$event path=$path")
                        scheduleCameraScan()
                    }
                }
            }
        }
        runCatching {
            observer.startWatching()
            cameraFileObserver = observer
        }
    }

    private fun stopCameraFileObserver() {
        cameraFileObserver?.let { runCatching { it.stopWatching() } }
        cameraFileObserver = null
    }

    private fun scheduleCameraScan() {
        debounceScanJob?.cancel()
        debounceScanJob = serviceScope.launch {
            delay(OBSERVER_DEBOUNCE_MS)
            val hasPending = scanSlidingWindowCameraPhotos()
            if (hasPending) {
                schedulePendingFollowUpRescans()
            }
        }
    }

    private fun scheduleLivePhotoUpgradeChecks() {
        liveUpgradeCheckJob?.cancel()
        liveUpgradeCheckJob = serviceScope.launch {
            delay(3500L)
            scanSlidingWindowCameraPhotos()
            delay(5000L)
            scanSlidingWindowCameraPhotos()
        }
    }

    private fun schedulePendingFollowUpRescans() {
        pendingRescanJob?.cancel()
        pendingRescanJob = serviceScope.launch {
            delay(1500L)
            val stillPending = scanSlidingWindowCameraPhotos()
            if (stillPending) {
                delay(1500L)
                scanSlidingWindowCameraPhotos()
            }
        }
    }

    private suspend fun scanSlidingWindowCameraPhotos(quietIfEmpty: Boolean = false): Boolean {
        val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_ADDED,
            )
        } else {
            @Suppress("DEPRECATION")
            arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_ADDED,
            )
        }

        val nowSec = System.currentTimeMillis() / 1000L
        val windowStartSec = max(monitorStartSec - 2L, nowSec - SLIDING_WINDOW_SECONDS)
        val selection = "${MediaStore.Images.Media.DATE_ADDED} >= ?"
        val selectionArgs = arrayOf(windowStartSec.toString())
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} ASC, ${MediaStore.Images.Media._ID} ASC"

        val readyCandidates = mutableListOf<Triple<Long, Uri, Long>>()
        val upgradeCandidates = mutableListOf<Triple<Long, Uri, Pair<Long, Uri>>>()
        var sawPendingCameraPhoto = false

        runCatching {
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val pathIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                }
                val pendingIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING)
                } else {
                    -1
                }

                while (cursor.moveToNext()) {
                    if (idIdx < 0 || pathIdx < 0) continue
                    val path = cursor.getString(pathIdx).orEmpty()
                    if (!AutoWatermarkWorker.isEligibleCameraPath(path)) continue

                    val id = cursor.getLong(idIdx)
                    val dbSize = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val isPending = pendingIdx >= 0 && !cursor.isNull(pendingIdx) && cursor.getInt(pendingIdx) == 1

                    if (isPending || dbSize <= 0L) {
                        sawPendingCameraPhoto = true
                        continue
                    }

                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id,
                    )

                    // Check if a recently exported Stage-1 static photo just received its Stage-2 Live Photo MP4
                    if (AutoWatermarkQueue.hasRecentStaticWatch(id)) {
                        val actualSize = queryActualFileSize(contentUri, dbSize)
                        val upgradeRec = AutoWatermarkQueue.findUpgradeableStaticOutput(id, actualSize)
                        if (upgradeRec != null) {
                            Log.i(
                                WATCH_TAG,
                                "Detected Stage-2 Live Photo growth for id=$id: ${upgradeRec.sourceSizeBytes} -> $actualSize bytes",
                            )
                            upgradeCandidates.add(Triple(id, contentUri, actualSize to upgradeRec.outputUri))
                        }
                        continue
                    }

                    if (AutoWatermarkQueue.isKnownOrQueued(id)) continue
                    readyCandidates.add(Triple(id, contentUri, dbSize))
                }
            }
        }

        if (readyCandidates.isNotEmpty() || upgradeCandidates.isNotEmpty() || sawPendingCameraPhoto) {
            Log.i(
                WATCH_TAG,
                "Scan done: ready=${readyCandidates.size} upgrades=${upgradeCandidates.size} sawPending=$sawPendingCameraPhoto",
            )
        }

        var enqueuedAny = false
        for ((id, uri, sizeBytes) in readyCandidates) {
            if (settingsRepository.isMediaIdProcessed(id)) {
                continue
            }
            if (AutoWatermarkQueue.enqueue(id, uri, sizeBytes)) {
                Log.i(WATCH_TAG, "Enqueued id=$id size=$sizeBytes uri=$uri")
                enqueuedAny = true
            }
        }

        for ((id, uri, upgradeInfo) in upgradeCandidates) {
            val (newSize, oldStaticOutputUri) = upgradeInfo
            if (AutoWatermarkQueue.enqueueLivePhotoUpgrade(id, uri, newSize, oldStaticOutputUri)) {
                liveRelayTimeoutJob?.cancel()
                liveRelayTimeoutJob = null
                Log.i(WATCH_TAG, "Enqueued Live Photo upgrade id=$id newSize=$newSize replace=$oldStaticOutputUri")
                enqueuedAny = true
            }
        }

        if (enqueuedAny) {
            ensureSerialConsumerRunning()
        }

        return sawPendingCameraPhoto
    }

    @Synchronized
    private fun ensureSerialConsumerRunning() {
        if (consumerJob?.isActive == true) return
        consumerJob = serviceScope.launch {
            drainSerialQueue()
        }
    }

    private suspend fun drainSerialQueue() {
        while (true) {
            when (val poll = AutoWatermarkQueue.pollNextOrDrain()) {
                is AutoWatermarkQueue.PollResult.Drained -> {
                    val summary = poll.summary
                    when {
                        summary.awaitingStage2LiveRelay && summary.succeededCount > 0 -> {
                            // Hold at midpoint 35% waiting for Stage-2 MP4, with a 15s graceful fallback
                            AutoWatermarkProgressNotifier.notifyWaitingForLivePhoto(applicationContext)
                            scheduleLiveRelayFallbackTimeout(
                                fallbackCount = summary.succeededCount,
                                fallbackOutputUri = summary.lastOutputUri,
                            )
                        }
                        summary.succeededCount > 0 -> {
                            liveRelayTimeoutJob?.cancel()
                            liveRelayTimeoutJob = null
                            AutoWatermarkProgressNotifier.notifyBatchCompleted(
                                context = applicationContext,
                                succeededCount = summary.succeededCount,
                                lastOutputUri = summary.lastOutputUri,
                            )
                        }
                        summary.failedCount > 0 -> {
                            AutoWatermarkProgressNotifier.cancelProgress(applicationContext)
                            AutoWatermarkProgressNotifier.notifyFailed(
                                context = applicationContext,
                                reason = summary.lastErrorMessage ?: "部分照片处理失败",
                            )
                        }
                        else -> {
                            AutoWatermarkProgressNotifier.cancelProgress(applicationContext)
                        }
                    }
                    return
                }

                is AutoWatermarkQueue.PollResult.Next -> {
                    processSinglePhotoSafely(poll.item)
                }
            }
        }
    }

    private suspend fun processSinglePhotoSafely(item: AutoWatermarkQueue.QueuedPhoto) {
        val isUpgrade = item.replacePreviousOutputUri != null
        Log.i(WATCH_TAG, "Begin processing id=${item.mediaId} isUpgrade=$isUpgrade uri=${item.contentUri}")
        var outcomeRecorded = false
        try {
            withTimeout(SINGLE_PHOTO_TIMEOUT_MS) {
                if (!isUpgrade && settingsRepository.isMediaIdProcessed(item.mediaId)) {
                    AutoWatermarkQueue.recordSkipped(item.mediaId, markCompleted = true)
                    outcomeRecorded = true
                    return@withTimeout
                }

                when (waitForFileStability(item.contentUri)) {
                    StabilityResult.MISSING_OR_EXCLUDED -> {
                        AutoWatermarkQueue.recordSkipped(item.mediaId, markCompleted = true)
                        outcomeRecorded = true
                        return@withTimeout
                    }
                    StabilityResult.UNSTABLE -> {
                        Log.w(WATCH_TAG, "File size did not stabilize in time for mediaId=${item.mediaId}")
                        AutoWatermarkQueue.recordOutcome(
                            mediaId = item.mediaId,
                            succeeded = false,
                            errorMessage = "等待照片写入稳定超时",
                        )
                        outcomeRecorded = true
                        return@withTimeout
                    }
                    StabilityResult.READY -> Unit
                }

                val settledSourceSize = queryActualFileSize(item.contentUri, item.initialSizeBytes)
                val settings = settingsRepository.getSettings()
                val isStage1LiveCandidate = !isUpgrade &&
                    settings.preserveLivePhoto &&
                    detectStage1LiveFingerprint(item.contentUri)
                val useTwoStepLiveUi = isUpgrade || isStage1LiveCandidate

                if (isStage1LiveCandidate) {
                    Log.i(WATCH_TAG, "Stage-1 Live Photo fingerprint (oplus bit23) detected for id=${item.mediaId}")
                }

                AutoWatermarkProgressNotifier.resetThrottle()
                val startSnap = AutoWatermarkQueue.currentBatchSnapshot()
                AutoWatermarkProgressNotifier.notifyProgress(
                    context = applicationContext,
                    percent = if (isUpgrade) 38 else if (isStage1LiveCandidate) 5 else 10,
                    stageText = if (isUpgrade) "正在拆包实况视频..." else "正在生成静图相框...",
                    isLivePhoto = isUpgrade,
                    currentIndex = startSnap.currentIndex,
                    totalCount = startSnap.totalCount,
                    force = true,
                    twoStepLiveMode = useTwoStepLiveUi,
                    customTitle = when {
                        isUpgrade -> "正在合成实况 (2/2)"
                        isStage1LiveCandidate -> "正在加框 (1/2)"
                        else -> null
                    },
                )

                val resolvedWatermarkLang = com.vrcframe.app.data.model.ResolvedWatermarkLanguage.resolve(
                    watermarkLanguage = settings.watermarkLanguage,
                    appLanguage = settings.appLanguage,
                )
                val metadata = ExifMetadataReader.readMetadata(
                    context = applicationContext,
                    uri = item.contentUri,
                    granularity = settings.locationGranularity,
                    fallbackLocation = settings.fallbackLocation,
                    allowOnlineGeocoding = settings.allowOnlineGeocoding,
                    resolvedLanguage = resolvedWatermarkLang,
                )

                val renderParams = WatermarkRenderParams(
                    authorName = settings.authorName,
                    dateText = ExifMetadataReader.formatDate(metadata.takenTimeMillis, settings.dateFormat),
                    locationText = metadata.resolvedLocation,
                    noteText = "",
                    photographerLabel = resolvedWatermarkLang.photographerPrefix,
                )

                when (
                    val result = LivePhotoProcessor.processPhoto(
                        context = applicationContext,
                        sourceUri = item.contentUri,
                        metadata = metadata,
                        params = renderParams,
                        jpegQuality = settings.jpegQuality,
                        preserveLivePhoto = settings.preserveLivePhoto,
                        onProgress = { percent, stageText, isLive ->
                            val liveSnap = AutoWatermarkQueue.currentBatchSnapshot()
                            val mappedPct = when {
                                isUpgrade -> {
                                    // Map Media3 & remux (15..100) smoothly into Step 2 (38..98)
                                    (38 + ((percent.coerceIn(0, 100) * 60) / 100)).coerceIn(38, 98)
                                }
                                isStage1LiveCandidate && !isLive -> {
                                    // Map Stage-1 static render (0..100) into Step 1 (0..35)
                                    ((percent.coerceIn(0, 100) * 35) / 100).coerceIn(5, 35)
                                }
                                else -> percent
                            }
                            AutoWatermarkProgressNotifier.notifyProgress(
                                context = applicationContext,
                                percent = mappedPct,
                                stageText = if (isStage1LiveCandidate && !isLive) "正在生成静图相框..." else stageText,
                                isLivePhoto = isLive || isUpgrade,
                                currentIndex = liveSnap.currentIndex,
                                totalCount = liveSnap.totalCount,
                                twoStepLiveMode = useTwoStepLiveUi && !(isStage1LiveCandidate && isLive),
                                customTitle = when {
                                    isUpgrade -> "正在合成实况 (2/2)"
                                    isStage1LiveCandidate && !isLive -> "正在加框 (1/2)"
                                    else -> null
                                },
                            )
                        },
                    )
                ) {
                    is ProcessResult.Success -> {
                        item.replacePreviousOutputUri?.let { oldUri ->
                            val deleted = runCatching { contentResolver.delete(oldUri, null, null) }.getOrDefault(0)
                            Log.i(WATCH_TAG, "Replaced Stage-1 static copy $oldUri (deleted=$deleted)")
                        }
                        val expectingStage2 = isStage1LiveCandidate && !result.isLivePhoto
                        Log.i(
                            WATCH_TAG,
                            "Completed id=${item.mediaId} out=${result.outputUri} live=${result.isLivePhoto} expectingStage2=$expectingStage2",
                        )
                        settingsRepository.markMediaIdProcessed(item.mediaId)
                        AutoWatermarkQueue.recordOutcome(
                            mediaId = item.mediaId,
                            succeeded = true,
                            outputUri = result.outputUri,
                            wasLivePhoto = result.isLivePhoto,
                            sourceSizeBytes = settledSourceSize,
                            expectingStage2LiveUpgrade = expectingStage2,
                        )
                        if (!result.isLivePhoto && settings.preserveLivePhoto) {
                            scheduleLivePhotoUpgradeChecks()
                        }
                        outcomeRecorded = true
                    }
                    is ProcessResult.Error -> {
                        if (result.cause is CancellationException && result.cause !is TimeoutCancellationException) {
                            throw result.cause
                        }
                        Log.e(WATCH_TAG, "Auto-watermark failed for mediaId=${item.mediaId}: ${result.message}", result.cause)
                        AutoWatermarkQueue.recordOutcome(
                            mediaId = item.mediaId,
                            succeeded = false,
                            errorMessage = result.message,
                        )
                        outcomeRecorded = true
                    }
                }
            }
        } catch (tce: TimeoutCancellationException) {
            Log.e(WATCH_TAG, "Processing timed out for mediaId=${item.mediaId}", tce)
            if (!outcomeRecorded) {
                AutoWatermarkQueue.recordOutcome(
                    mediaId = item.mediaId,
                    succeeded = false,
                    errorMessage = "单张处理超时，已跳过",
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(WATCH_TAG, "Unexpected error/OOM processing mediaId=${item.mediaId}", t)
            if (!outcomeRecorded) {
                AutoWatermarkQueue.recordOutcome(
                    mediaId = item.mediaId,
                    succeeded = false,
                    errorMessage = t.message ?: t.javaClass.simpleName,
                )
            }
        }
    }

    private enum class StabilityResult {
        READY,
        UNSTABLE,
        MISSING_OR_EXCLUDED,
    }

    private suspend fun waitForFileStability(uri: Uri): StabilityResult {
        var lastSize = -1L
        var stableMatches = 0

        repeat(MAX_STABILITY_PROBES) { attempt ->
            val probe = probeMediaEntry(uri) ?: return StabilityResult.MISSING_OR_EXCLUDED
            if (!AutoWatermarkWorker.isEligibleCameraPath(probe.relativePathOrData)) {
                return StabilityResult.MISSING_OR_EXCLUDED
            }

            if (!probe.isPending && probe.sizeBytes > 0L) {
                if (probe.sizeBytes == lastSize && canDecodeImageBounds(uri)) {
                    stableMatches++
                    if (stableMatches >= REQUIRED_STABLE_MATCHES) {
                        return StabilityResult.READY
                    }
                } else {
                    lastSize = probe.sizeBytes
                    stableMatches = 0
                }
            } else {
                lastSize = -1L
                stableMatches = 0
            }

            if (attempt < MAX_STABILITY_PROBES - 1) {
                delay(STABILITY_CHECK_INTERVAL_MS)
            }
        }
        return StabilityResult.UNSTABLE
    }

    private fun scheduleLiveRelayFallbackTimeout(
        fallbackCount: Int,
        fallbackOutputUri: Uri?,
    ) {
        liveRelayTimeoutJob?.cancel()
        liveRelayTimeoutJob = serviceScope.launch {
            delay(LIVE_RELAY_FALLBACK_TIMEOUT_MS)
            // Graceful fallback to Stage-1 static photo if camera never appended Stage-2 MP4
            AutoWatermarkProgressNotifier.notifyBatchCompleted(
                context = applicationContext,
                succeededCount = fallbackCount,
                lastOutputUri = fallbackOutputUri,
            )
        }
    }

    private fun detectStage1LiveFingerprint(uri: Uri): Boolean {
        return runCatching {
            ExifMetadataReader.openOriginalInputStream(applicationContext, uri)?.use { stream ->
                val buf = ByteArray(32768)
                val read = stream.read(buf)
                if (read > 0) {
                    LivePhotoXmpCodec.hasOplusStage1LiveFingerprint(
                        if (read == buf.size) buf else buf.copyOf(read),
                    )
                } else {
                    false
                }
            } ?: false
        }.getOrDefault(false)
    }

    private fun queryActualFileSize(uri: Uri, fallbackSize: Long): Long {
        val afdLen = runCatching {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
        return if (afdLen > 0L) afdLen else fallbackSize
    }

    private fun canDecodeImageBounds(uri: Uri): Boolean {
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ExifMetadataReader.openOriginalInputStream(applicationContext, uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
            opts.outWidth > 0 && opts.outHeight > 0
        }.getOrDefault(false)
    }

    private data class MediaProbe(
        val sizeBytes: Long,
        val isPending: Boolean,
        val relativePathOrData: String,
    )

    private fun probeMediaEntry(uri: Uri): MediaProbe? {
        val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.IS_PENDING,
                MediaStore.MediaColumns.RELATIVE_PATH,
            )
        } else {
            @Suppress("DEPRECATION")
            arrayOf(
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATA,
            )
        }

        return runCatching {
            contentResolver.query(uri, projection, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L

                val isPending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val pIdx = c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                    pIdx >= 0 && !c.isNull(pIdx) && c.getInt(pIdx) == 1
                } else {
                    false
                }

                val path = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val rIdx = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    if (rIdx >= 0) c.getString(rIdx).orEmpty() else ""
                } else {
                    @Suppress("DEPRECATION")
                    val dIdx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (dIdx >= 0) c.getString(dIdx).orEmpty() else ""
                }

                MediaProbe(sizeBytes = size, isPending = isPending, relativePathOrData = path)
            }
        }.getOrNull()
    }

    companion object {
        private const val TAG = "CameraMonitorService"
        private const val WATCH_TAG = "VRCFrameWatch"
        const val WATCHER_NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.vrcframe.app.action.STOP_MONITOR"
        private const val OBSERVER_DEBOUNCE_MS = 350L
        private const val SLIDING_WINDOW_SECONDS = 600L
        private const val STABILITY_CHECK_INTERVAL_MS = 350L
        private const val REQUIRED_STABLE_MATCHES = 2
        private const val MAX_STABILITY_PROBES = 10
        private const val SINGLE_PHOTO_TIMEOUT_MS = 90_000L
        private const val LIVE_RELAY_FALLBACK_TIMEOUT_MS = 15_000L

        @Volatile
        private var activeInstance: CameraMonitorService? = null

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        /**
         * Triggered when user taps the persistent notification or returns to MainActivity,
         * immediately catching up any newly captured photos taken while OEM tombstone froze the process.
         */
        fun requestCatchUpScan() {
            activeInstance?.scheduleCameraScan()
        }

        fun refreshOverlayVisibility() {
            activeInstance?.let { svc ->
                svc.serviceScope.launch { svc.syncOverlayVisibility() }
            }
        }

        fun start(context: Context): Boolean {
            val intent = Intent(context, CameraMonitorService::class.java)
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: Throwable) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    Log.w(TAG, "Foreground service start blocked by OS background restrictions", e)
                } else {
                    Log.e(TAG, "Failed to start CameraMonitorService", e)
                }
                false
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, CameraMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            if (_isRunning.value) {
                runCatching { context.startService(intent) }
            } else {
                context.stopService(Intent(context, CameraMonitorService::class.java))
            }
        }
    }
}
