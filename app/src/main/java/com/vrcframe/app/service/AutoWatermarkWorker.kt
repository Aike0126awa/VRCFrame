package com.vrcframe.app.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.vrcframe.app.data.media.MediaStoreExporter

/**
 * Legacy WorkManager entrypoint retained only as a safe no-op stub so any previously scheduled
 * jobs exit cleanly. All background auto-watermarking now executes directly inside
 * [CameraMonitorService] to avoid OS WorkManager throttling and premature job cancellation.
 */
class AutoWatermarkWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = Result.success()

    companion object {
        const val UNIQUE_WORK_NAME = "vrcframe_serial_auto_watermark_drain"

        /**
         * Ensures only DCIM/Camera photos are processed and Pictures/VRCFrame is strictly excluded.
         */
        internal fun isEligibleCameraPath(path: String): Boolean {
            val normalized = path.replace('\\', '/')
            if (normalized.contains(MediaStoreExporter.OUTPUT_SUBFOLDER, ignoreCase = true)) {
                return false
            }
            return normalized.contains("DCIM/Camera", ignoreCase = true)
        }
    }
}
