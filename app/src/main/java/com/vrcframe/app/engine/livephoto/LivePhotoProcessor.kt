package com.vrcframe.app.engine.livephoto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.vrcframe.app.data.media.ExifMetadataReader
import com.vrcframe.app.data.media.MediaStoreExporter
import com.vrcframe.app.data.model.PhotoMetadata
import com.vrcframe.app.data.model.ProcessResult
import com.vrcframe.app.data.model.WatermarkRenderParams
import com.vrcframe.app.engine.FrameLayoutSpec
import com.vrcframe.app.engine.FrameRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * End-to-end ColorOS O Live Photo / Google Motion Photo processor:
 * 1. Demux: strict JPEG marker walk + XMP + ISO BMFF `ftyp` fallback -> primary JPEG + clean MP4.
 * 2. Dual-track render: full-res framed cover JPEG + hardware-accelerated Media3 framed MP4.
 * 3. Remux: rewrite clean XMP (dynamic OpCamera:* passthrough, exact track lengths, reframed gain map)
 *    and rebuild the source format’s motion envelope before saving to Pictures/VRCFrame/.
 */
object LivePhotoProcessor {

    /**
     * Quick detection helper for UI badge display.
     */
    suspend fun detectIsLivePhoto(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val bytes = ExifMetadataReader.openOriginalInputStream(context, uri)?.use { it.readBytes() }
            ?: return@withContext false
        val parsed = JpegSegmentParser.parse(bytes) ?: return@withContext false
        if (parsed.mp4StartOffset == null) return@withContext false
        val xmp = LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml)
        xmp.isLivePhoto || (parsed.mp4BoxEndOffset != null && parsed.mp4BoxEndOffset > parsed.mp4StartOffset + 32)
    }

    /**
     * Processes [sourceUri]. If it is a Live Photo and [preserveLivePhoto] is true, runs the full
     * Demux -> Dual-track Render -> XMP Remux pipeline; otherwise delegates to static JPEG export.
     */
    suspend fun processPhoto(
        context: Context,
        sourceUri: Uri,
        metadata: PhotoMetadata,
        params: WatermarkRenderParams,
        jpegQuality: Int,
        preserveLivePhoto: Boolean,
        onStageChange: ((String) -> Unit)? = null,
        onProgress: ((percent: Int, stageText: String, isLivePhoto: Boolean) -> Unit)? = null,
    ): ProcessResult {
        if (!preserveLivePhoto) {
            return MediaStoreExporter.exportStaticFramedPhoto(
                context = context,
                sourceUri = sourceUri,
                metadata = metadata,
                params = params,
                jpegQuality = jpegQuality,
                onProgress = { pct, stage -> onProgress?.invoke(pct, stage, false) },
            )
        }

        val sourceBytes = withContext(Dispatchers.IO) {
            ExifMetadataReader.openOriginalInputStream(context, sourceUri)?.use { it.readBytes() }
        } ?: return ProcessResult.Error("无法读取原始图片数据")

        val parsed = JpegSegmentParser.parse(sourceBytes)
        val mp4Start = parsed?.mp4StartOffset
        if (parsed == null || mp4Start == null) {
            return MediaStoreExporter.exportStaticFramedPhoto(
                context = context,
                sourceUri = sourceUri,
                metadata = metadata,
                params = params,
                jpegQuality = jpegQuality,
                onProgress = { pct, stage -> onProgress?.invoke(pct, stage, false) },
            )
        }

        val xmpInfo = LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml)
        val mp4End = resolveCleanMp4End(sourceBytes.size, mp4Start, parsed.mp4BoxEndOffset, xmpInfo)
        if (mp4End <= mp4Start + 32) {
            return MediaStoreExporter.exportStaticFramedPhoto(
                context = context,
                sourceUri = sourceUri,
                metadata = metadata,
                params = params,
                jpegQuality = jpegQuality,
                onProgress = { pct, stage -> onProgress?.invoke(pct, stage, false) },
            )
        }

        val vivo = if (xmpInfo.vivoAttributes.isNotEmpty()) {
            VivoMotion.read(sourceBytes, parsed.primaryJpegEndOffset, mp4Start, mp4End)
        } else null
        val cacheDir = context.cacheDir
        val inputMp4File = File.createTempFile("vrc_live_in_", ".mp4", cacheDir)
        val outputMp4File = File.createTempFile("vrc_live_out_", ".mp4", cacheDir)
        val coverJpegFile = File.createTempFile("vrc_live_cover_", ".jpg", cacheDir)
        val finalRemuxFile = File.createTempFile("vrc_live_final_", ".jpg", cacheDir)

        var coverSourceBitmap: Bitmap? = null
        var framedCoverBitmap: Bitmap? = null

        return try {
            // 1. Demux embedded MP4 to temp file and flush completely before MediaExtractor/Media3 reads it
            onStageChange?.invoke("正在拆包实况照片...")
            onProgress?.invoke(15, "正在拆包实况照片...", true)
            withContext(Dispatchers.IO) {
                FileOutputStream(inputMp4File).use { fos ->
                    fos.write(sourceBytes, mp4Start, mp4End - mp4Start - (vivo?.trailer?.size ?: 0))
                    fos.flush()
                    fos.fd.sync()
                }
            }

            // 2. Render full-resolution framed cover JPEG
            onStageChange?.invoke("正在绘制实况静态封面...")
            onProgress?.invoke(30, "正在渲染实况静图相框...", true)
            val coverSpec = withContext(Dispatchers.IO) {
                val end = parsed.primaryJpegEndOffset
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(sourceBytes, 0, end, bounds)
                val spec: FrameLayoutSpec
                if (metadata.orientation in 0..1 && bounds.outWidth.toLong() * bounds.outHeight > 20_000_000) {
                    spec = FrameLayoutSpec.calculate(bounds.outWidth, bounds.outHeight)
                    framedCoverBitmap = FrameRenderer.renderLargeCover(sourceBytes, end, spec, params)
                } else {
                    val raw = checkNotNull(BitmapFactory.decodeByteArray(sourceBytes, 0, end))
                    val cover = FrameRenderer.applyExifOrientation(raw, metadata.orientation)
                    coverSourceBitmap = cover
                    spec = FrameLayoutSpec.calculate(cover.width, cover.height)
                    framedCoverBitmap = FrameRenderer.renderStaticFramedBitmap(cover, params, spec)
                }

                FileOutputStream(coverJpegFile).use { fos ->
                    val ok = framedCoverBitmap!!.compress(
                        Bitmap.CompressFormat.JPEG,
                        jpegQuality.coerceIn(70, 100),
                        fos,
                    )
                    if (!ok) throw IllegalStateException("封面 JPEG 编码失败")
                }

                MediaStoreExporter.copyExifMetadata(
                    context = context,
                    sourceUri = sourceUri,
                    targetJpegFile = coverJpegFile,
                    outWidth = framedCoverBitmap!!.width,
                    outHeight = framedCoverBitmap!!.height,
                )
                spec
            }

            // Recycle cover bitmaps early before starting Media3 hardware video encoding
            framedCoverBitmap?.recycle()
            framedCoverBitmap = null
            coverSourceBitmap?.recycle()
            coverSourceBitmap = null

            // 3. Hardware-accelerated Media3 video framing with transparent cutout overlay
            onStageChange?.invoke("正在硬件加速合成实况视频...")
            onProgress?.invoke(35, "正在编码实况动态视频...", true)
            VideoFrameCompositor.compositeFramedVideo(
                context = context,
                inputMp4 = inputMp4File,
                outputMp4 = outputMp4File,
                coverLayoutSpec = coverSpec,
                params = params,
                onVideoProgress = { videoPct ->
                    val mapped = 35 + ((videoPct * 55) / 100)
                    onProgress?.invoke(mapped.coerceIn(35, 90), "正在编码实况动态视频...", true)
                },
            )

            // Samsung stores a separate short clip, not a downscaled copy of the main timeline.
            // Reuse the input scratch file now that the main transformation has finished.
            val autoPlay = parsed.samsungAutoPlay?.let { range ->
                withContext(Dispatchers.IO) {
                    val preview = File.createTempFile("vrc_live_preview_", ".mp4", cacheDir)
                    try {
                        inputMp4File.outputStream().use { it.write(sourceBytes, range.first, range.last - range.first + 1) }
                        VideoFrameCompositor.compositeFramedVideo(context, inputMp4File, preview, coverSpec, params)
                        preview.readBytes()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        android.util.Log.w("LivePhotoProcessor", "Omitting unavailable SEF preview", failure)
                        null
                    } finally {
                        preview.delete()
                    }
                }
            }

            // 4. Remux: rewrite clean XMP with exact new MP4 length & concatenate JPEG + MP4
            onStageChange?.invoke("正在回封实况元数据并保存...")
            onProgress?.invoke(95, "正在重封装并写入相册...", true)
            val result = withContext(Dispatchers.IO) {
                if (vivo != null) VivoMotion.restoreMetadata(inputMp4File, outputMp4File)
                val newMp4Length = outputMp4File.length()
                if (newMp4Length <= 0L) {
                    throw IllegalStateException("合成后的实况视频为空")
                }

                val coverBytes = coverJpegFile.readBytes()
                val map = FramedGainMap.render(sourceBytes.inputStream(), metadata.orientation, coverSpec)
                val envelope = vivo ?: MotionEnvelope.build(parsed, newMp4Length, autoPlay)
                val xml = LivePhotoXmpCodec.buildRemuxedXmp(
                    original = xmpInfo,
                    newMp4LengthBytes = newMp4Length,
                    trailingBytesAfterMp4 = envelope.trailer.size.toLong(),
                    primaryPadding = envelope.prefix.size,
                    gainMapLength = map?.jpeg?.size ?: 0,
                )
                val primary = JpegSegmentParser.injectOrReplaceXmp(coverBytes, xml)
                FileOutputStream(finalRemuxFile).use { fos ->
                    fos.write(map?.attach(primary) ?: primary)
                    fos.write(envelope.prefix)
                    outputMp4File.inputStream().use { it.copyTo(fos) }
                    fos.write(envelope.trailer)
                }

                val outputName = MediaStoreExporter.buildOutputFileName(metadata.displayName)
                val savedUri = MediaStoreExporter.writeFileToMediaStore(
                    context = context,
                    sourceFile = finalRemuxFile,
                    displayName = outputName,
                ) ?: throw IllegalStateException("写入系统相册失败")

                onProgress?.invoke(100, "已完成", true)
                ProcessResult.Success(
                    outputUri = savedUri,
                    displayName = outputName,
                    isLivePhoto = true,
                )
            }
            result
        } catch (t: Throwable) {
            ProcessResult.Error("实况处理失败：${t.message ?: t.javaClass.simpleName}", t)
        } finally {
            framedCoverBitmap?.recycle()
            coverSourceBitmap?.recycle()
            inputMp4File.delete()
            outputMp4File.delete()
            coverJpegFile.delete()
            finalRemuxFile.delete()
        }
    }

    internal fun resolveCleanMp4End(
        totalBytes: Int,
        mp4Start: Int,
        mp4BoxEndOffset: Int?,
        xmpInfo: LivePhotoXmpCodec.LivePhotoXmpInfo,
    ): Int {
        // Priority 1: valid ISO BMFF box walk end (strips ColorOS 17 trailing non-box blob)
        if (mp4BoxEndOffset != null && mp4BoxEndOffset > mp4Start + 32 && mp4BoxEndOffset <= totalBytes) {
            return mp4BoxEndOffset
        }
        // Priority 2: OpCamera:VideoLength if within file bounds
        val opLen = xmpInfo.opCameraVideoLength
        if (opLen != null && opLen > 32L && mp4Start + opLen <= totalBytes) {
            return (mp4Start + opLen).toInt()
        }
        return totalBytes
    }
}
