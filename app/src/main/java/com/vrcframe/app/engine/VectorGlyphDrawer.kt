package com.vrcframe.app.engine

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * Pure vector Path icon drawer matching the VRChat Prints solid glyphs (#555555).
 * Uses EVEN_ODD fill where cutouts are needed so icons render cleanly on both
 * opaque white backgrounds and transparent video overlays.
 */
object VectorGlyphDrawer {

    /**
     * Solid person silhouette: circular head + rounded-shoulder torso (matches VRChat Prints).
     */
    fun drawPersonIcon(
        canvas: Canvas,
        left: Float,
        centerY: Float,
        size: Float,
        paint: Paint,
    ): Float {
        val width = size * 0.78f
        val top = centerY - size * 0.5f
        val cx = left + width * 0.5f

        val path = Path().apply {
            // Head
            val headR = size * 0.21f
            val headCy = top + size * 0.24f
            addCircle(cx, headCy, headR, Path.Direction.CW)

            // Torso / shoulders (slightly narrower rounded-top silhouette)
            val bodyTop = top + size * 0.49f
            val bodyBottom = top + size * 0.96f
            val halfW = width * 0.48f
            val rect = RectF(cx - halfW, bodyTop, cx + halfW, bodyBottom)
            addRoundRect(
                rect,
                floatArrayOf(
                    halfW * 0.72f, halfW * 0.72f,
                    halfW * 0.72f, halfW * 0.72f,
                    size * 0.08f, size * 0.08f,
                    size * 0.08f, size * 0.08f,
                ),
                Path.Direction.CW,
            )
        }
        canvas.drawPath(path, paint)
        return width
    }

    /**
     * Solid calendar icon: two top binding tabs + solid body with a subtle top divider slit.
     */
    fun drawCalendarIcon(
        canvas: Canvas,
        left: Float,
        centerY: Float,
        size: Float,
        paint: Paint,
    ): Float {
        val width = size * 0.88f
        val top = centerY - size * 0.48f
        val bottom = top + size * 0.94f
        val right = left + width

        val path = Path().apply {
            fillType = Path.FillType.EVEN_ODD

            // Binding rings / tabs
            val tabW = width * 0.14f
            val tabH = size * 0.18f
            val tabR = tabW * 0.45f
            addRoundRect(
                RectF(left + width * 0.20f, top, left + width * 0.20f + tabW, top + tabH),
                tabR, tabR, Path.Direction.CW,
            )
            addRoundRect(
                RectF(right - width * 0.20f - tabW, top, right - width * 0.20f, top + tabH),
                tabR, tabR, Path.Direction.CW,
            )

            // Main solid body
            val bodyTop = top + size * 0.11f
            val cornerR = size * 0.10f
            addRoundRect(
                RectF(left, bodyTop, right, bottom),
                cornerR, cornerR, Path.Direction.CW,
            )

            // Subtle header divider slit (hollow via EVEN_ODD)
            val slitTop = bodyTop + size * 0.21f
            val slitH = size * 0.06f
            addRect(
                left + width * 0.10f,
                slitTop,
                right - width * 0.10f,
                slitTop + slitH,
                Path.Direction.CCW,
            )
        }
        canvas.drawPath(path, paint)
        return width
    }

    /**
     * Solid map pin (teardrop) with a circular hollow center dot via EVEN_ODD fill.
     */
    fun drawLocationPinIcon(
        canvas: Canvas,
        left: Float,
        centerY: Float,
        size: Float,
        paint: Paint,
    ): Float {
        val width = size * 0.72f
        val top = centerY - size * 0.49f
        val bottom = top + size * 0.98f
        val cx = left + width * 0.5f
        val headR = width * 0.48f
        val headCy = top + headR

        val path = Path().apply {
            fillType = Path.FillType.EVEN_ODD

            // Outer teardrop silhouette
            moveTo(cx, bottom)
            cubicTo(
                cx - headR * 0.22f, bottom - size * 0.24f,
                cx - headR, headCy + headR * 0.65f,
                cx - headR, headCy,
            )
            arcTo(
                RectF(cx - headR, headCy - headR, cx + headR, headCy + headR),
                180f,
                180f,
                false,
            )
            cubicTo(
                cx + headR, headCy + headR * 0.65f,
                cx + headR * 0.22f, bottom - size * 0.24f,
                cx, bottom,
            )
            close()

            // Hollow center dot
            addCircle(cx, headCy, headR * 0.36f, Path.Direction.CCW)
        }
        canvas.drawPath(path, paint)
        return width
    }
}
