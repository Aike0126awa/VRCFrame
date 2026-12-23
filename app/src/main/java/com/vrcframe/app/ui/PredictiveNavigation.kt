package com.vrcframe.app.ui

import android.util.Log
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private const val BACK_TAG = "VRCFrameBack"

/** Both layers stay composed. Gesture frames only update graphics layer properties. */
@Composable
internal fun <T : Any> PredictiveNavigation(
    destination: T?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (T?) -> Unit,
) {
    var foreground by remember { mutableStateOf(destination) }
    var width by remember { mutableIntStateOf(0) }
    var offset by remember { mutableFloatStateOf(0f) }
    // An epoch distinguishes a cancelled gesture that starts and ends in one frame.
    var gestureEpoch by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var fromRight by remember { mutableStateOf(false) }

    // AndroidX opens the flow on start. Some devices deliver the first progress
    // sample late, so reveal a small inset without guessing the swipe edge.
    val inset by animateFloatAsState(
        targetValue = if (dragging) 0.045f else 0f,
        animationSpec = tween(120),
        label = "Back gesture inset",
    )
    val canNavigateBack = destination != null
    PredictiveBackHandler(enabled = canNavigateBack) { events ->
        if (destination == null) return@PredictiveBackHandler
        val motion = BackMotion(width.toFloat())
        var samples = 0
        var peak = 0f
        var committed = false
        dragging = true
        gestureEpoch++
        fromRight = false
        Log.d(BACK_TAG, "collecting back events")
        try {
            events.collect { event ->
                if (samples++ == 0) {
                    fromRight = event.swipeEdge == BackEventCompat.EDGE_RIGHT
                    Log.d(BACK_TAG, "first edge=${event.swipeEdge} progress=${event.progress}")
                }
                peak = maxOf(peak, event.progress)
                offset = motion.offset(fromRight, event.touchX, event.progress)
            }
            committed = true
            onBack()
        } finally {
            Log.d(BACK_TAG, "committed=$committed samples=$samples peak=$peak offset=$offset")
            // Cancellation also reaches here. Settle in a separate composition coroutine,
            // never in the cancelled gesture collector.
            dragging = false
            gestureEpoch++
        }
    }

    LaunchedEffect(destination, dragging, gestureEpoch) {
        if (dragging) return@LaunchedEffect
        val epoch = gestureEpoch
        // A new gesture may start before Compose cancels the previous settling coroutine.
        fun update(value: Float) {
            if (epoch == gestureEpoch) offset = value
        }
        if (destination != null) {
            if (foreground != destination) {
                foreground = destination
                offset = 0.08f
            }
            if (offset != 0f) {
                animate(offset, 0f, animationSpec = tween(150)) { value, _ -> update(value) }
            }
            if (epoch == gestureEpoch) fromRight = false
        } else if (foreground != null) {
            val target = if (fromRight) -1f else 1f
            animate(offset, target, animationSpec = tween(180)) { value, _ -> update(value) }
            if (epoch != gestureEpoch) return@LaunchedEffect
            foreground = null
            offset = 0f
            fromRight = false
        }
    }

    Box(modifier.clipToBounds().onSizeChanged { width = it.width }) {
        val page = foreground
        Box(
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val reveal = (abs(offset) / BackMotion.PREVIEW_WIDTH).coerceAtMost(1f)
                val depth = if (page == null) 0f else 1f - reveal
                scaleX = 1f - 0.06f * depth
                scaleY = scaleX
                translationX = -size.width * offset * depth * 0.25f
            }.then(if (page == null) Modifier else Modifier.clearAndSetSemantics {}),
            contentAlignment = Alignment.TopCenter,
        ) { content(null) }
        if (page != null) {
            Surface(
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val amount = abs(offset).coerceAtMost(BackMotion.PREVIEW_WIDTH)
                    translationX = size.width * offset
                    scaleX = 1f - maxOf(inset, amount * 0.18f)
                    scaleY = scaleX
                    clip = scaleX < 1f
                    shape = RoundedCornerShape(((1f - scaleX) * 320f).dp)
                },
            ) {
                Box(contentAlignment = Alignment.TopCenter) { content(page) }
            }
        }
    }
}
