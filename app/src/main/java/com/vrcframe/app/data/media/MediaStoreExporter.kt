package com.vrcframe.app.data.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.vrcframe.app.data.model.PhotoMetadata
import com.vrcframe.app.data.model.ProcessResult
import com.vrcframe.app.data.model.WatermarkRenderParams
import com.vrcframe.app.engine.FrameLayoutSpec
import com.vrcframe.app.engine.FrameRenderer
import com.vrcframe.app.engine.livephoto.FramedGainMap
import com.vrcframe.app.engine.livephoto.JpegSegmentParser
import com.vrcframe.app.engine.livephoto.LivePhotoXmpCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MediaStoreExporter {

    const val OUTPUT_SUBFOLDER = "VRCFrame"
    val RELATIVE_OUTPUT_PATH: String = "${Environment.DIRECTORY_PICTURES}/$OUTPUT_SUBFOLDER"

    private val EXIF_TAGS_TO_COPY = arrayOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_LENS_MAKE,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
    )

    suspend fun exportStaticFramedPhoto(
        context: Context,
        sourceUri: Uri,
        metadata: PhotoMetadata,
        params: WatermarkRenderParams,
        jpegQuality: Int,
        onProgress: ((percent: Int, stageText: String) -> Unit)? = null,
    ): ProcessResult = withContext(Dispatchers.IO) {
        var sourceBitmap: Bitmap? = null
        var framedBitmap: Bitmap? = null
        val tempFile = File.createTempFile("vrcframe_out_", ".jpg", context.cacheDir)

        try {
            onProgress?.invoke(15, "正在读取原图...")
            sourceBitmap = FrameRenderer.decodeOrientedBitmap(
                context = context,
                uri = sourceUri,
                orientation = metadata.orientation,
                maxEdgePx = null,
            ) ?: return@withContext ProcessResult.Error("无法解码原始图片")

            onProgress?.invoke(55, "正在渲染拍立得相框...")
            framedBitmap = FrameRenderer.renderStaticFramedBitmap(sourceBitmap, params)

            FileOutputStream(tempFile).use { fos ->
                val ok = framedBitmap.compress(
                    Bitmap.CompressFormat.JPEG,
                    jpegQuality.coerceIn(70, 100),
                    fos,
                )
                if (!ok) {
                    return@withContext ProcessResult.Error("JPEG 编码失败")
                }
            }

            copyExifMetadata(
                context = context,
                sourceUri = sourceUri,
                targetJpegFile = tempFile,
                outWidth = framedBitmap.width,
                outHeight = framedBitmap.height,
            )

            val spec = FrameLayoutSpec.calculate(sourceBitmap.width, sourceBitmap.height)
            sourceBitmap.recycle()
            sourceBitmap = null
            framedBitmap.recycle()
            framedBitmap = null
            val map = ExifMetadataReader.openOriginalInputStream(context, sourceUri)?.use {
                FramedGainMap.render(it, metadata.orientation, spec)
            }
            if (map != null) {
                val xml = LivePhotoXmpCodec.staticHdrXmp(map.jpeg.size)
                val primary = JpegSegmentParser.injectOrReplaceXmp(tempFile.readBytes(), xml)
                tempFile.writeBytes(map.attach(primary))
            }

            onProgress?.invoke(90, "正在写入相册...")
            val outputName = buildOutputFileName(metadata.displayName)
            val savedUri = writeFileToMediaStore(context, tempFile, outputName)
                ?: return@withContext ProcessResult.Error("写入系统相册失败")

            onProgress?.invoke(100, "已完成")

            ProcessResult.Success(
                outputUri = savedUri,
                displayName = outputName,
                isLivePhoto = false,
            )
        } catch (t: Throwable) {
            ProcessResult.Error(t.message ?: "导出失败", t)
        } finally {
            framedBitmap?.recycle()
            sourceBitmap?.recycle()
            tempFile.delete()
        }
    }

    fun copyExifMetadata(
        context: Context,
        sourceUri: Uri,
        targetJpegFile: File,
        outWidth: Int,
        outHeight: Int,
    ) {
        runCatching {
            val targetExif = ExifInterface(targetJpegFile.absolutePath)
            ExifMetadataReader.openOriginalInputStream(context, sourceUri)?.use { srcStream ->
                val srcExif = ExifInterface(srcStream)
                for (tag in EXIF_TAGS_TO_COPY) {
                    val value = srcExif.getAttribute(tag)
                    if (value != null) {
                        targetExif.setAttribute(tag, value)
                    }
                }
            }
            targetExif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString(),
            )
            targetExif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, outWidth.toString())
            targetExif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, outHeight.toString())
            targetExif.setAttribute(ExifInterface.TAG_SOFTWARE, "VRCFrame")
            targetExif.saveAttributes()
        }
    }

    fun buildOutputFileName(sourceDisplayName: String): String {
        val base = sourceDisplayName
            .substringBeforeLast('.')
            .replace(Regex("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]"), "_")
            .take(40)
            .ifBlank { "IMG" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "VRCFrame_${base}_$stamp.jpg"
    }

    fun writeFileToMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
    ): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_OUTPUT_PATH)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return null
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                } ?: run {
                    resolver.delete(uri, null, null)
                    return null
                }
                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                uri
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                OUTPUT_SUBFOLDER,
            )
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, displayName)
            sourceFile.copyTo(outFile, overwrite = true)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(outFile.absolutePath),
                arrayOf("image/jpeg"),
                null,
            )
            Uri.fromFile(outFile)
        }
    }
}
