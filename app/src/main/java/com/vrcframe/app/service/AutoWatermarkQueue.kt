package com.vrcframe.app.service

import android.net.Uri
import android.os.SystemClock

/**
 * Thread-safe, strictly serial in-memory FIFO queue owned by [CameraMonitorService].
 *
 * Also tracks recent static outputs (for 60s) to support ColorOS 17's two-stage Live Photo
 * write behavior: if a photo initially lands as a static JPEG and ColorOS appends the Live Photo
 * MP4 several seconds later (growing the file by >256 KB on the same MediaStore _ID), the queue
 * upgrades it to a true Live Photo and deletes the temporary Stage-1 static output so only ONE
 * final Live Photo remains in Pictures/VRCFrame/.
 */
object AutoWatermarkQueue {

    private const val MAX_SESSION_COMPLETED_IDS = 500
    private const val LIVE_UPGRADE_WINDOW_MS = 60_000L
    private const val LIVE_UPGRADE_MIN_GROWTH_BYTES = 256L * 1024L

    data class QueuedPhoto(
        val mediaId: Long,
        val contentUri: Uri,
        val initialSizeBytes: Long = 0L,
        val replacePreviousOutputUri: Uri? = null,
    )

    data class StaticOutputRecord(
        val mediaId: Long,
        val sourceSizeBytes: Long,
        val outputUri: Uri,
        val recordedAtElapsedMs: Long,
    )

    data class BatchProgressSnapshot(
        val currentIndex: Int,
        val totalCount: Int,
    )

    data class BatchSummary(
        val succeededCount: Int,
        val failedCount: Int,
        val lastOutputUri: Uri?,
        val lastErrorMessage: String?,
        val awaitingStage2LiveRelay: Boolean = false,
    )

    sealed interface PollResult {
        data class Next(
            val item: QueuedPhoto,
            val snapshot: BatchProgressSnapshot,
        ) : PollResult

        data class Drained(
            val summary: BatchSummary,
        ) : PollResult
    }

    private val lock = Any()
    private val pendingDeque = ArrayDeque<QueuedPhoto>()
    private val inFlightIds = HashSet<Long>()
    private val completedSessionIds = LinkedHashSet<Long>()
    private val recentStaticOutputs = HashMap<Long, StaticOutputRecord>()

    private var consumerActive = false
    private var batchTotal = 0
    private var batchProcessed = 0
    private var batchSucceeded = 0
    private var batchFailed = 0
    private var lastOutputUri: Uri? = null
    private var lastErrorMessage: String? = null
    private var awaitingStage2LiveRelay = false

    fun isInFlight(mediaId: Long): Boolean = synchronized(lock) {
        inFlightIds.contains(mediaId)
    }

    fun isKnownOrQueued(mediaId: Long): Boolean = synchronized(lock) {
        inFlightIds.contains(mediaId) || completedSessionIds.contains(mediaId)
    }

    /**
     * Checks if [mediaId] was recently exported as a Stage-1 static photo and has since grown
     * significantly (indicating ColorOS finished appending the Live Photo MP4).
     */
    fun findUpgradeableStaticOutput(mediaId: Long, currentSizeBytes: Long): StaticOutputRecord? =
        synchronized(lock) {
            pruneExpiredStaticRecordsLocked()
            val rec = recentStaticOutputs[mediaId] ?: return@synchronized null
            if (inFlightIds.contains(mediaId)) return@synchronized null
            if (currentSizeBytes >= rec.sourceSizeBytes + LIVE_UPGRADE_MIN_GROWTH_BYTES) {
                rec
            } else {
                null
            }
        }

    fun hasRecentStaticWatch(mediaId: Long): Boolean = synchronized(lock) {
        pruneExpiredStaticRecordsLocked()
        recentStaticOutputs.containsKey(mediaId)
    }

    /**
     * Enqueues a settled photo (`IS_PENDING == 0 && SIZE > 0`) for serial processing.
     */
    fun enqueue(
        mediaId: Long,
        contentUri: Uri,
        sourceSizeBytes: Long = 0L,
    ): Boolean {
        synchronized(lock) {
            if (inFlightIds.contains(mediaId) || completedSessionIds.contains(mediaId)) {
                return false
            }
            if (!consumerActive && pendingDeque.isEmpty()) {
                resetBatchLocked()
            }
            pendingDeque.addLast(
                QueuedPhoto(
                    mediaId = mediaId,
                    contentUri = contentUri,
                    initialSizeBytes = sourceSizeBytes,
                    replacePreviousOutputUri = null,
                )
            )
            inFlightIds.add(mediaId)
            batchTotal++
        }
        AutoWatermarkProgressNotifier.cancelPendingDismiss()
        return true
    }

    /**
     * Re-enqueues a previously static-exported photo after Stage-2 Live Photo MP4 append is detected.
     */
    fun enqueueLivePhotoUpgrade(
        mediaId: Long,
        contentUri: Uri,
        newSourceSizeBytes: Long,
        previousStaticOutputUri: Uri,
    ): Boolean {
        synchronized(lock) {
            if (inFlightIds.contains(mediaId)) return false
            recentStaticOutputs.remove(mediaId)
            if (!consumerActive && pendingDeque.isEmpty()) {
                resetBatchLocked()
            }
            pendingDeque.addLast(
                QueuedPhoto(
                    mediaId = mediaId,
                    contentUri = contentUri,
                    initialSizeBytes = newSourceSizeBytes,
                    replacePreviousOutputUri = previousStaticOutputUri,
                )
            )
            inFlightIds.add(mediaId)
            batchTotal++
        }
        AutoWatermarkProgressNotifier.cancelPendingDismiss()
        return true
    }

    fun pollNextOrDrain(): PollResult = synchronized(lock) {
        val next = pendingDeque.removeFirstOrNull()
        if (next != null) {
            consumerActive = true
            val currentIdx = (batchProcessed + 1).coerceAtMost(batchTotal.coerceAtLeast(1))
            PollResult.Next(
                item = next,
                snapshot = BatchProgressSnapshot(
                    currentIndex = currentIdx,
                    totalCount = batchTotal.coerceAtLeast(currentIdx),
                ),
            )
        } else {
            consumerActive = false
            val summary = BatchSummary(
                succeededCount = batchSucceeded,
                failedCount = batchFailed,
                lastOutputUri = lastOutputUri,
                lastErrorMessage = lastErrorMessage,
                awaitingStage2LiveRelay = awaitingStage2LiveRelay,
            )
            resetBatchLocked()
            PollResult.Drained(summary)
        }
    }

    fun currentBatchSnapshot(): BatchProgressSnapshot = synchronized(lock) {
        val total = batchTotal.coerceAtLeast(1)
        val current = (batchProcessed + 1).coerceIn(1, total)
        BatchProgressSnapshot(currentIndex = current, totalCount = total)
    }

    fun recordOutcome(
        mediaId: Long,
        succeeded: Boolean,
        outputUri: Uri? = null,
        wasLivePhoto: Boolean = false,
        sourceSizeBytes: Long = 0L,
        expectingStage2LiveUpgrade: Boolean = false,
        errorMessage: String? = null,
    ) = synchronized(lock) {
        inFlightIds.remove(mediaId)
        markSessionCompletedLocked(mediaId)
        batchProcessed++
        if (succeeded) {
            batchSucceeded++
            if (outputUri != null) {
                lastOutputUri = outputUri
                if (!wasLivePhoto && sourceSizeBytes > 0L) {
                    pruneExpiredStaticRecordsLocked()
                    recentStaticOutputs[mediaId] = StaticOutputRecord(
                        mediaId = mediaId,
                        sourceSizeBytes = sourceSizeBytes,
                        outputUri = outputUri,
                        recordedAtElapsedMs = SystemClock.elapsedRealtime(),
                    )
                    if (expectingStage2LiveUpgrade) {
                        awaitingStage2LiveRelay = true
                    }
                } else {
                    recentStaticOutputs.remove(mediaId)
                    awaitingStage2LiveRelay = false
                }
            }
        } else {
            batchFailed++
            if (!errorMessage.isNullOrBlank()) {
                lastErrorMessage = errorMessage
            }
        }
    }

    fun recordSkipped(mediaId: Long, markCompleted: Boolean) = synchronized(lock) {
        inFlightIds.remove(mediaId)
        if (markCompleted) {
            markSessionCompletedLocked(mediaId)
        }
        batchProcessed++
    }

    fun clearPendingOnServiceStop() = synchronized(lock) {
        pendingDeque.clear()
        inFlightIds.clear()
        recentStaticOutputs.clear()
        consumerActive = false
        resetBatchLocked()
    }

    private fun pruneExpiredStaticRecordsLocked() {
        val now = SystemClock.elapsedRealtime()
        val it = recentStaticOutputs.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value.recordedAtElapsedMs > LIVE_UPGRADE_WINDOW_MS) {
                it.remove()
            }
        }
    }

    private fun markSessionCompletedLocked(mediaId: Long) {
        completedSessionIds.remove(mediaId)
        completedSessionIds.add(mediaId)
        while (completedSessionIds.size > MAX_SESSION_COMPLETED_IDS) {
            val oldest = completedSessionIds.firstOrNull() ?: break
            completedSessionIds.remove(oldest)
        }
    }

    private fun resetBatchLocked() {
        batchTotal = 0
        batchProcessed = 0
        batchSucceeded = 0
        batchFailed = 0
        lastOutputUri = null
        lastErrorMessage = null
        awaitingStage2LiveRelay = false
    }
}
