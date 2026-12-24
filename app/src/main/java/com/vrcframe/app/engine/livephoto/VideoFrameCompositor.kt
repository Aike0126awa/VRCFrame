package com.vrcframe.app.engine.livephoto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.vrcframe.app.data.model.WatermarkRenderParams
import com.vrcframe.app.engine.FrameLayoutSpec
import com.vrcframe.app.engine.FrameRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure OpenGL NDC placement parameters (Y-up: +1 top, -1 bottom).
 * Maps input video NDC [-1, +1] x [-1, +1] onto the Polaroid photo cutout rect.
 */
data class VideoPlacementTransform(
    val scaleX: Float,
    val scaleY: Float,
    val translateX: Float,
    val translateY: Float,
) {
    fun mapNdcPoint(x: Float, y: Float): Pair<Float, Float> {
        return (x * scaleX + translateX) to (y * scaleY + translateY)
    }

    fun toAndroidMatrix(): Matrix {
        return Matrix().apply {
            postScale(scaleX, scaleY)
            postTranslate(translateX, translateY)
        }
    }
}

data class VideoCompositionSpec(
    val visualInputWidth: Int,
    val visualInputHeight: Int,
    val outputCanvasWidth: Int,
    val outputCanvasHeight: Int,
    val placement: VideoPlacementTransform,
)

object VideoFrameCompositor {

    private const val TAG = "VideoFrameCompositor"
    private const val LEGACY_CANVAS_EDGE = 2160
    private const val ALIGNMENT_PX = 16
    private const val SAMPLE_BUFFER_SIZE = 1024 * 1024 // 1 MB

    /**
     * Returns upright visual (width, height) after applying MP4 rotation metadata (90/270 swaps).
     */
    fun computeVisualDimensions(
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int,
    ): Pair<Int, Int> {
        val normalized = ((rotationDegrees % 360) + 360) % 360
        return if (normalized == 90 || normalized == 270) {
            rawHeight to rawWidth
        } else {
            rawWidth to rawHeight
        }
    }

    /**
     * Computes 16-pixel-aligned output video canvas dimensions matching [coverLayoutSpec]'s exact
     * aspect ratio, plus the OpenGL NDC (Y-up) transform placing the video inside the cutout.
     */
    fun computeCompositionSpec(
        visualVideoWidth: Int,
        visualVideoHeight: Int,
        coverLayoutSpec: FrameLayoutSpec,
    ): VideoCompositionSpec {
        require(visualVideoWidth > 0 && visualVideoHeight > 0) {
            "Video visual dimensions must be positive: ${visualVideoWidth}x${visualVideoHeight}"
        }

        val photoScale = min(
            visualVideoWidth.toFloat() / coverLayoutSpec.photoWidth.toFloat(),
            visualVideoHeight.toFloat() / coverLayoutSpec.photoHeight.toFloat(),
        ).coerceIn(0.1f, 1.0f)

        var targetW = coverLayoutSpec.canvasWidth * photoScale
        var targetH = coverLayoutSpec.canvasHeight * photoScale

        val longest = max(targetW, targetH)
        // Use the 1.2.1-Pre frame for every source. High-resolution clips keep
        // their long edge instead of inheriting the old 2160-pixel ceiling.
        val sourceEdge = max(visualVideoWidth, visualVideoHeight)
        val targetEdge = if (sourceEdge > LEGACY_CANVAS_EDGE) sourceEdge.toFloat()
            else min(longest, LEGACY_CANVAS_EDGE.toFloat())
        val canvasScale = targetEdge / longest
        targetW *= canvasScale
        targetH *= canvasScale

        val alignedW = alignTo16(targetW)
        val alignedH = alignTo16(targetH)

        // OpenGL NDC: x in [-1, +1] left->right, y in [-1, +1] bottom->top.
        // Because Polaroid bottom margin > top margin, translateY > 0 shifts video UP in NDC.
        val canvasW = coverLayoutSpec.canvasWidth.toFloat()
        val canvasH = coverLayoutSpec.canvasHeight.toFloat()

        val scaleX = coverLayoutSpec.photoWidth.toFloat() / canvasW
        val scaleY = coverLayoutSpec.photoHeight.toFloat() / canvasH
        val translateX = (2f * coverLayoutSpec.marginLeft + coverLayoutSpec.photoWidth) / canvasW - 1f
        val translateY = (coverLayoutSpec.marginBottom - coverLayoutSpec.marginTop).toFloat() / canvasH

        return VideoCompositionSpec(
            visualInputWidth = visualVideoWidth,
            visualInputHeight = visualVideoHeight,
            outputCanvasWidth = alignedW,
            outputCanvasHeight = alignedH,
            placement = VideoPlacementTransform(
                scaleX = scaleX,
                scaleY = scaleY,
                translateX = translateX,
                translateY = translateY,
            ),
        )
    }

    internal fun alignTo16(value: Float): Int {
        val rounded = (value / ALIGNMENT_PX).roundToInt() * ALIGNMENT_PX
        return rounded.coerceAtLeast(64)
    }

    data class VideoTrackInfo(
        val visualWidth: Int,
        val visualHeight: Int,
        val rotationDegrees: Int,
    )

    fun readVideoTrackInfo(mp4File: File): VideoTrackInfo {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(mp4File.absolutePath)
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            require(rawW > 0 && rawH > 0) { "无法读取内嵌视频分辨率 (${rawW}x${rawH})" }
            val (visualW, visualH) = computeVisualDimensions(rawW, rawH, rotation)
            return VideoTrackInfo(visualW, visualH, ((rotation % 360) + 360) % 360)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Zero-reencode remux using Android native MediaExtractor + MediaMuxer to strip any
     * non-standard ColorOS private `meta`/gyroscope tracks or quirky edit lists while preserving
     * primary video/audio tracks and orientation hint.
     */
    fun sanitizeMp4Tracks(
        inputMp4: File,
        sanitizedMp4: File,
        rotationHint: Int,
    ): String {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            extractor.setDataSource(inputMp4.absolutePath)

            var selectedVideoTrack = -1
            var selectedAudioTrack = -1
            var maxInputSize = SAMPLE_BUFFER_SIZE

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                when {
                    selectedVideoTrack < 0 && mime.startsWith("video/") -> {
                        selectedVideoTrack = i
                        if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                            maxInputSize = max(maxInputSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                        }
                    }
                    selectedAudioTrack < 0 && mime.startsWith("audio/") -> {
                        selectedAudioTrack = i
                    }
                }
            }

            require(selectedVideoTrack >= 0) { "内嵌实况 MP4 中未找到视频轨道" }

            if (sanitizedMp4.exists()) sanitizedMp4.delete()
            muxer = MediaMuxer(sanitizedMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer.setOrientationHint(rotationHint)

            val trackIndexMap = HashMap<Int, Int>()
            val videoFormat = extractor.getTrackFormat(selectedVideoTrack)
            val videoMime = requireNotNull(videoFormat.getString(MediaFormat.KEY_MIME))
            val outVideoTrack = muxer.addTrack(videoFormat)
            trackIndexMap[selectedVideoTrack] = outVideoTrack
            extractor.selectTrack(selectedVideoTrack)

            if (selectedAudioTrack >= 0) {
                val outAudioTrack = muxer.addTrack(extractor.getTrackFormat(selectedAudioTrack))
                trackIndexMap[selectedAudioTrack] = outAudioTrack
                extractor.selectTrack(selectedAudioTrack)
            }

            muxer.start()
            muxerStarted = true

            // KEY_MAX_INPUT_SIZE can approach an uncompressed 8K frame. On API 28+
            // allocate for compressed samples as they arrive, retaining one buffer.
            val sizedSamples = android.os.Build.VERSION.SDK_INT >= 28
            var buffer = ByteBuffer.allocateDirect(if (sizedSamples) SAMPLE_BUFFER_SIZE else maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()
            val lastPtsByTrack = HashMap<Int, Long>()

            while (true) {
                val srcTrack = extractor.sampleTrackIndex
                if (srcTrack < 0) break
                val dstTrack = trackIndexMap[srcTrack]
                if (dstTrack == null) {
                    extractor.advance()
                    continue
                }

                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    val bytes = extractor.sampleSize
                    if (bytes > buffer.capacity()) {
                        require(bytes <= inputMp4.length() && bytes <= Int.MAX_VALUE)
                        buffer = ByteBuffer.allocateDirect(bytes.toInt())
                    }
                }
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                val prevPts = lastPtsByTrack[dstTrack]
                val safePts = if (prevPts != null && rawPts <= prevPts) prevPts + 1L else rawPts
                lastPtsByTrack[dstTrack] = safePts

                val extractorFlags = extractor.sampleFlags
                var codecFlags = 0
                if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                }

                bufferInfo.set(0, sampleSize, safePts, codecFlags)
                muxer.writeSampleData(dstTrack, buffer, bufferInfo)
                extractor.advance()
            }
            return videoMime
        } finally {
            if (muxer != null) {
                if (muxerStarted) {
                    runCatching { muxer.stop() }
                }
                runCatching { muxer.release() }
            }
            runCatching { extractor.release() }
        }
    }

    /**
     * Uses hardware-accelerated Media3 Transformer to place [inputMp4] inside the Polaroid
     * transparent cutout and composite the matching white frame + vector watermark overlay,
     * preserving the original audio track and frame rate.
     */
    @OptIn(UnstableApi::class)
    suspend fun compositeFramedVideo(
        context: Context,
        inputMp4: File,
        outputMp4: File,
        coverLayoutSpec: FrameLayoutSpec,
        params: WatermarkRenderParams,
        onVideoProgress: ((Int) -> Unit)? = null,
    ) {
        val sanitizedMp4 = File.createTempFile("vrc_live_clean_", ".mp4", context.cacheDir)

        try {
            val (trackInfo, sourceMime) = withContext(Dispatchers.IO) {
                val info = readVideoTrackInfo(inputMp4)
                val mime = sanitizeMp4Tracks(
                    inputMp4 = inputMp4,
                    sanitizedMp4 = sanitizedMp4,
                    rotationHint = info.rotationDegrees,
                )
                info to mime
            }

            suspend fun encode(spec: VideoCompositionSpec, mime: String? = null) {
                val overlay = withContext(Dispatchers.Default) {
                    // Only the transparent overlay is subsampled, never the video surface.
                    val divisor = if (max(spec.outputCanvasWidth, spec.outputCanvasHeight) > 4096) 2 else 1
                    FrameRenderer.renderVideoOverlayBitmap(
                        spec.outputCanvasWidth / divisor, spec.outputCanvasHeight / divisor,
                        coverLayoutSpec, params,
                    )
                }
                try {
                    runTransformerOnMain(context, sanitizedMp4, outputMp4, spec, overlay, onVideoProgress, mime)
                } finally {
                    overlay.recycle()
                }
            }

            val spec = computeCompositionSpec(trackInfo.visualWidth, trackInfo.visualHeight, coverLayoutSpec)
            if (max(trackInfo.visualWidth, trackInfo.visualHeight) <= LEGACY_CANVAS_EDGE) {
                encode(spec)
                return
            }
            val width = spec.outputCanvasWidth
            val height = spec.outputCanvasHeight
            val alternate = if (sourceMime == MediaFormat.MIMETYPE_VIDEO_HEVC) {
                MediaFormat.MIMETYPE_VIDEO_AVC
            } else {
                MediaFormat.MIMETYPE_VIDEO_HEVC
            }
            for (mime in listOf(sourceMime, alternate)) {
                try {
                    encode(spec, mime)
                    val encoded = withContext(Dispatchers.IO) { readVideoTrackInfo(outputMp4) }
                    if (encoded.visualWidth == width && encoded.visualHeight == height) return
                    Log.w(TAG, "$mime returned ${encoded.visualWidth}x${encoded.visualHeight} for ${width}x$height")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: RuntimeException) {
                    Log.w(TAG, "Framed export failed for $mime", failure)
                }
            }
            error("Cannot encode Motion Photo at ${width}x$height")
        } finally {
            sanitizedMp4.delete()
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun runTransformerOnMain(
        context: Context,
        inputMp4: File,
        outputMp4: File,
        compSpec: VideoCompositionSpec,
        overlayBitmap: Bitmap,
        onVideoProgress: ((Int) -> Unit)?,
        videoMime: String?,
    ) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val presentation = Presentation.createForWidthAndHeight(
                compSpec.outputCanvasWidth,
                compSpec.outputCanvasHeight,
                Presentation.LAYOUT_STRETCH_TO_FIT,
            )

            val placementMatrix = compSpec.placement.toAndroidMatrix()
            val placementEffect = MatrixTransformation { _ -> placementMatrix }

            val staticOverlay = BitmapOverlay.createStaticBitmapOverlay(
                overlayBitmap,
                androidx.media3.effect.StaticOverlaySettings.Builder().setScale(
                    compSpec.outputCanvasWidth.toFloat() / overlayBitmap.width,
                    compSpec.outputCanvasHeight.toFloat() / overlayBitmap.height,
                ).build(),
            )
            val overlayEffect = OverlayEffect(listOf(staticOverlay))

            val videoEffects: List<Effect> = listOf(
                presentation,
                placementEffect,
                overlayEffect,
            )

            val editedMediaItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(inputMp4)))
                .setEffects(Effects(emptyList(), videoEffects))
                .build()

            val sequence = EditedMediaItemSequence.Builder(editedMediaItem).build()
            val composition = Composition.Builder(listOf(sequence))
                .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                .build()

            val progressHandler = Handler(Looper.getMainLooper())
            val progressHolder = ProgressHolder()
            var progressRunnable: Runnable? = null

            fun stopProgressPolling() {
                progressRunnable?.let { progressHandler.removeCallbacks(it) }
                progressRunnable = null
            }

            val transformer = Transformer.Builder(context)
                .apply { if (videoMime != null) setVideoMimeType(videoMime) }
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setEnableFallback(max(compSpec.visualInputWidth, compSpec.visualInputHeight) <= LEGACY_CANVAS_EDGE)
                        .build(),
                )
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        stopProgressPolling()
                        onVideoProgress?.invoke(100)
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        stopProgressPolling()
                        val rootCause = findRootCause(exportException)
                        val detail = buildString {
                            append(exportException.errorCodeName)
                            append(": ")
                            append(exportException.message ?: "Export error")
                            if (rootCause !== exportException) {
                                append(" | root=")
                                append(rootCause.javaClass.simpleName)
                                append(": ")
                                append(rootCause.message ?: "unknown")
                            }
                        }
                        Log.e(TAG, "Media3 Transformer failed -> $detail", exportException)
                        if (cont.isActive) {
                            cont.resumeWithException(IllegalStateException(detail, exportException))
                        }
                    }
                })
                .build()

            cont.invokeOnCancellation {
                stopProgressPolling()
                runCatching { transformer.cancel() }
            }

            if (outputMp4.exists()) outputMp4.delete()
            transformer.start(composition, outputMp4.absolutePath)

            if (onVideoProgress != null) {
                val poll = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        val state = transformer.getProgress(progressHolder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onVideoProgress.invoke(progressHolder.progress.coerceIn(0, 100))
                        }
                        progressHandler.postDelayed(this, 250L)
                    }
                }
                progressRunnable = poll
                progressHandler.postDelayed(poll, 250L)
            }
        }
    }

    private fun findRootCause(t: Throwable): Throwable {
        var cur: Throwable = t
        var guard = 0
        while (cur.cause != null && cur.cause !== cur && guard < 16) {
            cur = cur.cause!!
            guard++
        }
        return cur
    }
}
