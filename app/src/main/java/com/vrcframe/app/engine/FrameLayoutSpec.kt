package com.vrcframe.app.engine

import android.graphics.RectF
import kotlin.math.roundToInt

data class FrameLayoutSpec(
    val photoWidth: Int,
    val photoHeight: Int,
    val isLandscape: Boolean,
    val marginLeft: Int,
    val marginRight: Int,
    val marginTop: Int,
    val marginBottom: Int,
    val canvasWidth: Int,
    val canvasHeight: Int,
    val textSizePx: Float,
    val iconSizePx: Float,
    val metadataCenterY: Float,
    val noteCenterY: Float,
    val minSideGapPx: Float,
) {
    val photoRect: RectF
        get() = RectF(
            marginLeft.toFloat(),
            marginTop.toFloat(),
            (marginLeft + photoWidth).toFloat(),
            (marginTop + photoHeight).toFloat(),
        )

    companion object {
        fun calculate(photoWidth: Int, photoHeight: Int): FrameLayoutSpec {
            require(photoWidth > 0 && photoHeight > 0) {
                "Photo dimensions must be positive: ${photoWidth}x${photoHeight}"
            }

            val isLandscape = photoWidth >= photoHeight

            val marginH: Int
            val marginTop: Int
            val marginBottom: Int
            val textSizePx: Float

            if (isLandscape) {
                marginH = (photoWidth * 0.033f).roundToInt().coerceAtLeast(1)
                marginTop = (photoHeight * 0.064f).roundToInt().coerceAtLeast(1)
                marginBottom = (photoHeight * 0.27f).roundToInt().coerceAtLeast(1)
                textSizePx = (marginBottom * 0.142f).coerceIn(
                    photoWidth * 0.017f,
                    photoWidth * 0.026f,
                )
            } else {
                marginH = (photoWidth * 0.045f).roundToInt().coerceAtLeast(1)
                marginTop = (photoWidth * 0.055f).roundToInt().coerceAtLeast(1)
                marginBottom = (photoWidth * 0.24f).roundToInt().coerceAtLeast(1)
                textSizePx = (marginBottom * 0.145f).coerceIn(
                    photoWidth * 0.028f,
                    photoWidth * 0.038f,
                )
            }

            val canvasWidth = photoWidth + marginH * 2
            val canvasHeight = photoHeight + marginTop + marginBottom

            // Metadata row sits ~22% of bottom chin height above the bottom canvas edge
            val metadataCenterY = canvasHeight - marginBottom * 0.22f

            // Optional Note sits centered in the open white area between photo bottom and metadata bar
            val photoBottom = (marginTop + photoHeight).toFloat()
            val metadataTopApprox = metadataCenterY - textSizePx * 0.65f
            val noteCenterY = photoBottom + (metadataTopApprox - photoBottom) * 0.50f

            val iconSizePx = textSizePx * 0.88f
            val minSideGapPx = textSizePx * 1.15f

            return FrameLayoutSpec(
                photoWidth = photoWidth,
                photoHeight = photoHeight,
                isLandscape = isLandscape,
                marginLeft = marginH,
                marginRight = marginH,
                marginTop = marginTop,
                marginBottom = marginBottom,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
                textSizePx = textSizePx,
                iconSizePx = iconSizePx,
                metadataCenterY = metadataCenterY,
                noteCenterY = noteCenterY,
                minSideGapPx = minSideGapPx,
            )
        }

        /**
         * Binary-search end ellipsis truncation so right-side location never collides with
         * left-side photographer text. Returns empty string if even ellipsis does not fit.
         */
        fun ellipsizeEnd(
            text: String,
            maxWidth: Float,
            measureWidth: (String) -> Float,
        ): String {
            if (text.isEmpty() || maxWidth <= 0f) return ""
            if (measureWidth(text) <= maxWidth) return text

            val ellipsis = "..."
            if (measureWidth(ellipsis) > maxWidth) return ""

            var low = 0
            var high = text.length
            var best = 0
            while (low <= high) {
                val mid = (low + high) ushr 1
                val candidate = text.substring(0, mid).trimEnd() + ellipsis
                if (measureWidth(candidate) <= maxWidth) {
                    best = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            return if (best <= 0) "" else text.substring(0, best).trimEnd() + ellipsis
        }
    }
}
