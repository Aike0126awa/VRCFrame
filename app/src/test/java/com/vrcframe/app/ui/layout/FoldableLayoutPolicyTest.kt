package com.vrcframe.app.ui.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoldableLayoutPolicyTest {

    @Test
    fun standardPhoneOrCoverScreen_usesBottomBarAndSinglePane() {
        val decision = FoldableLayoutPolicy.resolve(
            windowWidthDp = 390f,
            windowHeightDp = 844f,
            foldFeature = null,
        )
        assertEquals(NavigationLayoutMode.BOTTOM_BAR, decision.navigationMode)
        assertEquals(PreviewLayoutMode.SINGLE_PANE, decision.previewMode)
        assertNull(decision.verticalHingeStartDp)
    }

    @Test
    fun unfoldedLargeFoldableWithVerticalHinge_usesRailAndDualPaneAlignedToCrease() {
        val decision = FoldableLayoutPolicy.resolve(
            windowWidthDp = 840f,
            windowHeightDp = 720f,
            foldFeature = FoldFeatureSnapshot(
                isHorizontal = false,
                isHalfOpened = true,
                hingeStartDp = 416f,
                hingeWidthDp = 8f,
            ),
        )
        assertEquals(NavigationLayoutMode.NAVIGATION_RAIL, decision.navigationMode)
        assertEquals(PreviewLayoutMode.DUAL_PANE, decision.previewMode)
        assertEquals(416f, decision.verticalHingeStartDp)
        assertEquals(8f, decision.verticalHingeWidthDp)
    }

    @Test
    fun largeFoldableHorizontalHalfOpened_usesTabletopSplit() {
        val decision = FoldableLayoutPolicy.resolve(
            windowWidthDp = 720f,
            windowHeightDp = 760f,
            foldFeature = FoldFeatureSnapshot(
                isHorizontal = true,
                isHalfOpened = true,
                hingeStartDp = 376f,
                hingeWidthDp = 8f,
            ),
        )
        assertEquals(NavigationLayoutMode.NAVIGATION_RAIL, decision.navigationMode)
        assertEquals(PreviewLayoutMode.TABLETOP_SPLIT, decision.previewMode)
        assertEquals(376f, decision.horizontalHingeStartDp)
        assertEquals(8f, decision.horizontalHingeHeightDp)
    }

    @Test
    fun verticalFlipFoldable_below600dpWithHorizontalHinge_forcesSinglePane() {
        // Flip / Pocket phone in half-opened horizontal posture (< 600dp width):
        // MUST ignore FoldingFeature and stay in standard phone single-pane layout!
        val decision = FoldableLayoutPolicy.resolve(
            windowWidthDp = 412f,
            windowHeightDp = 915f,
            foldFeature = FoldFeatureSnapshot(
                isHorizontal = true,
                isHalfOpened = true,
                hingeStartDp = 450f,
                hingeWidthDp = 8f,
            ),
        )
        assertEquals(NavigationLayoutMode.BOTTOM_BAR, decision.navigationMode)
        assertEquals(PreviewLayoutMode.SINGLE_PANE, decision.previewMode)
        assertNull(decision.horizontalHingeStartDp)
    }
}
