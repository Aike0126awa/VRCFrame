package com.vrcframe.app.engine.livephoto

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import com.vrcframe.app.engine.FrameLayoutSpec
import com.vrcframe.app.engine.FrameRenderer
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.roundToInt

/** Works on pre-Android 14 devices too: the auxiliary image is a normal JPEG. */
internal object FramedGainMap {
    fun render(input: InputStream, orientation: Int, spec: FrameLayoutSpec): UltraHdrJpeg? {
        try {
            val original = UltraHdrJpeg.read(input) ?: return null
            val bytes = original.jpeg
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val pixels = bounds.outWidth.toLong() * bounds.outHeight
            if (pixels !in 1..minOf(24000000L, spec.photoWidth.toLong() * spec.photoHeight)) return null
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val map = FrameRenderer.applyExifOrientation(raw, orientation)
            try {
                val width = (spec.canvasWidth.toDouble() * map.width / spec.photoWidth).roundToInt()
                val height = (spec.canvasHeight.toDouble() * map.height / spec.photoHeight).roundToInt()
                val framed = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(framed)
                    // SDR-base gain maps in the supported camera formats use zero for unity gain.
                    canvas.drawColor(Color.BLACK)
                    canvas.scale(width.toFloat() / spec.canvasWidth, height.toFloat() / spec.canvasHeight)
                    canvas.drawBitmap(map, null, spec.photoRect, Paint(Paint.FILTER_BITMAP_FLAG))
                    val encoded = ByteArrayOutputStream()
                    if (!framed.compress(Bitmap.CompressFormat.JPEG, 100, encoded)) return null
                    return original.withPixels(encoded.toByteArray())
                } finally {
                    framed.recycle()
                }
            } finally {
                map.recycle()
            }
        } catch (e: Exception) {
            // A malformed optional map must not prevent export of the SDR base or motion track.
            Log.w("FramedGainMap", "Skipping unreadable gain map: ${e.javaClass.simpleName}")
            return null
        }
    }
}
