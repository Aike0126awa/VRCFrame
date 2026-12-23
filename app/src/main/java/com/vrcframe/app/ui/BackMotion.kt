package com.vrcframe.app.ui

/** One system gesture. Positive values reveal the parent from the left. */
internal class BackMotion(private val widthPx: Float) {
    private var startX: Float? = null
    private var direction = 0f
    private var receivedProgress = false

    fun offset(fromRight: Boolean, touchX: Float, progress: Float): Float {
        if (direction == 0f) direction = if (fromRight) -1f else 1f
        val system = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        if (system > 0f) receivedProgress = true
        // Stay on the platform timeline even when the user reverses all the way to zero.
        if (receivedProgress) return direction * system * PREVIEW_WIDTH

        // Only for devices sending zero progress with real touch coordinates.
        if (widthPx <= 0f || !touchX.isFinite()) return 0f
        val origin = startX ?: touchX.also { startX = it }
        val distance = (touchX - origin) * direction / widthPx
        return direction * distance.coerceIn(0f, PREVIEW_WIDTH)
    }

    companion object {
        const val PREVIEW_WIDTH = 0.48f
    }
}
