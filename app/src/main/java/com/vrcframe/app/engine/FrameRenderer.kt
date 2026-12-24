package com.vrcframe.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.vrcframe.app.data.media.ExifMetadataReader
import com.vrcframe.app.data.model.WatermarkRenderParams
import kotlin.math.max
import kotlin.math.roundToInt

object FrameRenderer {

    private const val COLOR_BACKGROUND = Color.WHITE
    private const val COLOR_TEXT = 0xFF262626.toInt()
    private const val COLOR_NOTE = 0xFF3A3A3A.toInt()
    private const val COLOR_ICON = 0xFF555555.toInt()

    /**
     * Renders the complete Polaroid-style VRChat Prints framed bitmap at full resolution.
     */
    @Suppress("DEPRECATION")
    internal fun renderLargeCover(bytes: ByteArray, end: Int, spec: FrameLayoutSpec,
                                  params: WatermarkRenderParams): Bitmap {
        val decoder = requireNotNull(android.graphics.BitmapRegionDecoder.newInstance(bytes, 0, end, false))
        try {
            val out = Bitmap.createBitmap(spec.canvasWidth, spec.canvasHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(COLOR_BACKGROUND)
            for (y in 0 until spec.photoHeight step 512) {
                val rect = android.graphics.Rect(0, y, spec.photoWidth, minOf(y + 512, spec.photoHeight))
                val strip = requireNotNull(decoder.decodeRegion(rect, null))
                try {
                    rect.offset(spec.marginLeft, spec.marginTop)
                    canvas.drawBitmap(strip, null, rect, null)
                } finally {
                    strip.recycle()
                }
            }
            drawWatermarkDecorations(canvas, spec, params)
            return out
        } finally {
            decoder.recycle()
        }
    }

    fun renderStaticFramedBitmap(
        sourcePhoto: Bitmap,
        params: WatermarkRenderParams,
        spec: FrameLayoutSpec = FrameLayoutSpec.calculate(sourcePhoto.width, sourcePhoto.height),
    ): Bitmap {
        val profile = sourcePhoto.colorSpace
        val out = if (profile != null && profile.isWideGamut && profile.model == android.graphics.ColorSpace.Model.RGB) {
            Bitmap.createBitmap(spec.canvasWidth, spec.canvasHeight, Bitmap.Config.ARGB_8888, true, profile)
        } else {
            Bitmap.createBitmap(spec.canvasWidth, spec.canvasHeight, Bitmap.Config.ARGB_8888)
        }
        val canvas = Canvas(out)

        canvas.drawColor(COLOR_BACKGROUND)

        val photoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(sourcePhoto, null, spec.photoRect, photoPaint)

        drawWatermarkDecorations(canvas, spec, params)
        return out
    }

    /**
     * Renders a transparent-cutout frame overlay at [targetCanvasWidth] x [targetCanvasHeight]
     * for Phase 2 Media3 video compositing. The photo area is 100% transparent (PorterDuff.CLEAR)
     * while borders, icons, and text align 1:1 with the static cover JPEG.
     */
    fun renderVideoOverlayBitmap(
        targetCanvasWidth: Int,
        targetCanvasHeight: Int,
        spec: FrameLayoutSpec,
        params: WatermarkRenderParams,
    ): Bitmap {
        val out = Bitmap.createBitmap(targetCanvasWidth, targetCanvasHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val scaleX = targetCanvasWidth.toFloat() / spec.canvasWidth.toFloat()
        val scaleY = targetCanvasHeight.toFloat() / spec.canvasHeight.toFloat()

        canvas.drawColor(COLOR_BACKGROUND)
        canvas.save()
        canvas.scale(scaleX, scaleY)

        // Punch transparent hole where the video frame sits
        val clearPaint = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        canvas.drawRect(spec.photoRect, clearPaint)

        drawWatermarkDecorations(canvas, spec, params)
        canvas.restore()
        return out
    }

    private fun drawWatermarkDecorations(
        canvas: Canvas,
        spec: FrameLayoutSpec,
        params: WatermarkRenderParams,
    ) {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = COLOR_TEXT
            textSize = spec.textSizePx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            isLinearText = true
        }

        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_ICON
            style = Paint.Style.FILL
        }

        val fontMetrics = textPaint.fontMetrics
        val baselineY = spec.metadataCenterY - (fontMetrics.ascent + fontMetrics.descent) * 0.5f

        val photoLeft = spec.marginLeft.toFloat()
        val photoRight = (spec.marginLeft + spec.photoWidth).toFloat()

        // --- Left side: "<photographerLabel>" [person icon] <authorName> ---
        val photographerLabel = params.photographerLabel.ifBlank { "Taken by" }
        var cursorX = photoLeft
        canvas.drawText(photographerLabel, cursorX, baselineY, textPaint)
        cursorX += textPaint.measureText(photographerLabel)

        val author = params.authorName.trim()
        if (author.isNotEmpty()) {
            cursorX += spec.textSizePx * 0.30f
            val personWidth = VectorGlyphDrawer.drawPersonIcon(
                canvas = canvas,
                left = cursorX,
                centerY = spec.metadataCenterY,
                size = spec.iconSizePx,
                paint = iconPaint,
            )
            cursorX += personWidth + spec.textSizePx * 0.28f
            canvas.drawText(author, cursorX, baselineY, textPaint)
            cursorX += textPaint.measureText(author)
        }

        val leftEndX = cursorX

        // --- Right side: [calendar icon] <date>   [pin icon] <location> ---
        val dateText = params.dateText.trim()
        val rawLocation = params.locationText.trim()

        val calendarIconW = spec.iconSizePx * 0.88f
        val pinIconW = spec.iconSizePx * 0.72f
        val iconTextGap = spec.textSizePx * 0.22f
        val dateToPinGap = spec.textSizePx * 0.42f

        val datePartWidth = if (dateText.isNotEmpty()) {
            calendarIconW + iconTextGap + textPaint.measureText(dateText)
        } else {
            0f
        }

        val maxRightTotalWidth = (photoRight - leftEndX - spec.minSideGapPx).coerceAtLeast(0f)

        val displayLocation = if (rawLocation.isNotEmpty()) {
            val prefixWidth = if (datePartWidth > 0f) {
                datePartWidth + dateToPinGap + pinIconW + iconTextGap
            } else {
                pinIconW + iconTextGap
            }
            val maxLocWidth = (maxRightTotalWidth - prefixWidth).coerceAtLeast(0f)
            FrameLayoutSpec.ellipsizeEnd(rawLocation, maxLocWidth) { textPaint.measureText(it) }
        } else {
            ""
        }

        val locationPartWidth = if (displayLocation.isNotEmpty()) {
            pinIconW + iconTextGap + textPaint.measureText(displayLocation)
        } else {
            0f
        }

        val totalRightWidth = when {
            datePartWidth > 0f && locationPartWidth > 0f ->
                datePartWidth + dateToPinGap + locationPartWidth
            datePartWidth > 0f -> datePartWidth
            locationPartWidth > 0f -> locationPartWidth
            else -> 0f
        }

        if (totalRightWidth > 0f && totalRightWidth <= (photoRight - leftEndX)) {
            var rightCursorX = photoRight - totalRightWidth

            if (datePartWidth > 0f) {
                VectorGlyphDrawer.drawCalendarIcon(
                    canvas = canvas,
                    left = rightCursorX,
                    centerY = spec.metadataCenterY,
                    size = spec.iconSizePx,
                    paint = iconPaint,
                )
                rightCursorX += calendarIconW + iconTextGap
                canvas.drawText(dateText, rightCursorX, baselineY, textPaint)
                rightCursorX += textPaint.measureText(dateText)
                if (locationPartWidth > 0f) {
                    rightCursorX += dateToPinGap
                }
            }

            if (locationPartWidth > 0f) {
                VectorGlyphDrawer.drawLocationPinIcon(
                    canvas = canvas,
                    left = rightCursorX,
                    centerY = spec.metadataCenterY,
                    size = spec.iconSizePx,
                    paint = iconPaint,
                )
                rightCursorX += pinIconW + iconTextGap
                canvas.drawText(displayLocation, rightCursorX, baselineY, textPaint)
            }
        }

        // --- Optional centered Note (only drawn if user explicitly entered one) ---
        val note = params.noteText.trim()
        if (note.isNotEmpty()) {
            val notePaint = Paint(textPaint).apply {
                color = COLOR_NOTE
                textSize = spec.textSizePx * 0.96f
                textAlign = Paint.Align.CENTER
            }
            val maxNoteWidth = spec.photoWidth * 0.88f
            val fittedNote = FrameLayoutSpec.ellipsizeEnd(note, maxNoteWidth) {
                notePaint.measureText(it)
            }
            if (fittedNote.isNotEmpty()) {
                val nm = notePaint.fontMetrics
                val noteBaselineY = spec.noteCenterY - (nm.ascent + nm.descent) * 0.5f
                canvas.drawText(
                    fittedNote,
                    photoLeft + spec.photoWidth * 0.5f,
                    noteBaselineY,
                    notePaint,
                )
            }
        }
    }

    /**
     * Decodes a bitmap from [uri] applying EXIF orientation so the returned Bitmap is upright.
     * Pass [maxEdgePx] > 0 for fast preview decoding, or null for full original resolution.
     */
    fun decodeOrientedBitmap(
        context: Context,
        uri: Uri,
        orientation: Int,
        maxEdgePx: Int? = null,
    ): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ExifMetadataReader.openOriginalInputStream(context, uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        val sampleSize = if (maxEdgePx != null && maxEdgePx > 0) {
            calculateInSampleSize(rawW, rawH, maxEdgePx)
        } else {
            1
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rawBitmap = ExifMetadataReader.openOriginalInputStream(context, uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val oriented = applyExifOrientation(rawBitmap, orientation)
        if (maxEdgePx != null && maxEdgePx > 0) {
            val maxDim = max(oriented.width, oriented.height)
            if (maxDim > maxEdgePx) {
                val scale = maxEdgePx.toFloat() / maxDim.toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    oriented,
                    (oriented.width * scale).roundToInt().coerceAtLeast(1),
                    (oriented.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
                if (scaled !== oriented) oriented.recycle()
                return scaled
            }
        }
        return oriented
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var inSampleSize = 1
        var longest = max(width, height)
        while (longest / 2 >= maxEdge) {
            inSampleSize *= 2
            longest /= 2
        }
        return inSampleSize
    }

    fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
        )
        if (transformed !== bitmap) {
            bitmap.recycle()
        }
        return transformed
    }
}
