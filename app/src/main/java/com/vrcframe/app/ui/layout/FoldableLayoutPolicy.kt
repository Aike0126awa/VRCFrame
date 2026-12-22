package com.vrcframe.app.ui.layout

import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowLayoutInfo

enum class NavigationLayoutMode {
    BOTTOM_BAR,
    NAVIGATION_RAIL,
}

enum class PreviewLayoutMode {
    /** Standard phone, outer cover screen of large foldables, and ALL vertical flip foldables (< 600dp). */
    SINGLE_PANE,

    /** Unfolded large foldable or tablet (>= 600dp): fixed left preview + scrollable right controls. */
    DUAL_PANE,

    /** Large foldable (>= 600dp) in horizontal half-opened tabletop posture: top preview + bottom controls. */
    TABLETOP_SPLIT,
}

data class FoldFeatureSnapshot(
    val isHorizontal: Boolean,
    val isHalfOpened: Boolean,
    val hingeStartDp: Float,
    val hingeWidthDp: Float,
)

data class FoldableLayoutDecision(
    val navigationMode: NavigationLayoutMode,
    val previewMode: PreviewLayoutMode,
    val verticalHingeStartDp: Float? = null,
    val verticalHingeWidthDp: Float = 0f,
    val horizontalHingeStartDp: Float? = null,
    val horizontalHingeHeightDp: Float = 0f,
)

/**
 * Brand-agnostic adaptive layout policy for large horizontal foldables & tablets.
 *
 * Strictly requires `windowWidthDp >= 600f` to enable dual-pane, NavigationRail, or tabletop split.
 * When `windowWidthDp < 600f` (regular phones, folded outer screens, and vertical flip foldables
 * in any posture), any [FoldingFeature] is explicitly ignored.
 */
object FoldableLayoutPolicy {

    const val LARGE_SCREEN_MIN_WIDTH_DP = 600f
    private const val MIN_PANE_WIDTH_DP = 240f
    private const val MIN_TABLETOP_PANE_HEIGHT_DP = 180f

    fun extractSnapshot(
        layoutInfo: WindowLayoutInfo?,
        density: Float,
    ): FoldFeatureSnapshot? {
        if (layoutInfo == null || density <= 0f) return null
        val feature = layoutInfo.displayFeatures
            .filterIsInstance<FoldingFeature>()
            .firstOrNull() ?: return null
        val isHorizontal = feature.orientation == FoldingFeature.Orientation.HORIZONTAL
        val isHalfOpened = feature.state == FoldingFeature.State.HALF_OPENED
        val bounds = feature.bounds
        val startDp = (if (isHorizontal) bounds.top else bounds.left) / density
        val sizeDp = (if (isHorizontal) bounds.height() else bounds.width()) / density
        return FoldFeatureSnapshot(
            isHorizontal = isHorizontal,
            isHalfOpened = isHalfOpened,
            hingeStartDp = startDp,
            hingeWidthDp = sizeDp.coerceAtLeast(0f),
        )
    }

    fun resolve(
        windowWidthDp: Float,
        windowHeightDp: Float = 800f,
        foldFeature: FoldFeatureSnapshot? = null,
    ): FoldableLayoutDecision {
        // Explicitly exclude phones, outer cover screens, and vertical flip foldables (< 600dp)
        if (windowWidthDp < LARGE_SCREEN_MIN_WIDTH_DP) {
            return FoldableLayoutDecision(
                navigationMode = NavigationLayoutMode.BOTTOM_BAR,
                previewMode = PreviewLayoutMode.SINGLE_PANE,
            )
        }

        // Large screen (>= 600dp) + horizontal half-opened hinge -> tabletop split
        if (foldFeature != null && foldFeature.isHorizontal && foldFeature.isHalfOpened) {
            val validHinge = foldFeature.hingeStartDp >= MIN_TABLETOP_PANE_HEIGHT_DP &&
                (windowHeightDp - foldFeature.hingeStartDp - foldFeature.hingeWidthDp) >= MIN_TABLETOP_PANE_HEIGHT_DP
            return FoldableLayoutDecision(
                navigationMode = NavigationLayoutMode.NAVIGATION_RAIL,
                previewMode = PreviewLayoutMode.TABLETOP_SPLIT,
                horizontalHingeStartDp = if (validHinge) foldFeature.hingeStartDp else null,
                horizontalHingeHeightDp = if (validHinge) foldFeature.hingeWidthDp else 0f,
            )
        }

        // Large screen (>= 600dp) -> dual pane (optionally aligned to vertical book-mode hinge)
        val hasValidVerticalHinge = foldFeature != null &&
            !foldFeature.isHorizontal &&
            foldFeature.hingeStartDp >= MIN_PANE_WIDTH_DP &&
            (windowWidthDp - foldFeature.hingeStartDp - foldFeature.hingeWidthDp) >= MIN_PANE_WIDTH_DP

        return FoldableLayoutDecision(
            navigationMode = NavigationLayoutMode.NAVIGATION_RAIL,
            previewMode = PreviewLayoutMode.DUAL_PANE,
            verticalHingeStartDp = if (hasValidVerticalHinge) foldFeature!!.hingeStartDp else null,
            verticalHingeWidthDp = if (hasValidVerticalHinge) foldFeature!!.hingeWidthDp else 0f,
        )
    }
}
