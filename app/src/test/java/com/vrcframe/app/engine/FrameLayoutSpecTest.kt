package com.vrcframe.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameLayoutSpecTest {

    @Test
    fun landscapeLayoutMatchesExpectedRatios() {
        val spec = FrameLayoutSpec.calculate(photoWidth = 1920, photoHeight = 1080)
        assertTrue(spec.isLandscape)
        assertEquals(63, spec.marginLeft) // 1920 * 0.033 = 63.36
        assertEquals(63, spec.marginRight)
        assertEquals(69, spec.marginTop) // 1080 * 0.064 = 69.12
        assertEquals(292, spec.marginBottom) // 1080 * 0.27 = 291.6
        assertEquals(1920 + 126, spec.canvasWidth)
        assertEquals(1080 + 69 + 292, spec.canvasHeight)
    }

    @Test
    fun portraitLayoutMatchesExpectedRatios() {
        val spec = FrameLayoutSpec.calculate(photoWidth = 1080, photoHeight = 1920)
        assertFalse(spec.isLandscape)
        assertEquals(49, spec.marginLeft) // 1080 * 0.045 = 48.6
        assertEquals(59, spec.marginTop) // 1080 * 0.055 = 59.4
        assertEquals(259, spec.marginBottom) // 1080 * 0.24 = 259.2
        assertEquals(1080 + 98, spec.canvasWidth)
        assertEquals(1920 + 59 + 259, spec.canvasHeight)
    }

    @Test
    fun squarePhotoUsesLandscapeBranch() {
        val spec = FrameLayoutSpec.calculate(photoWidth = 2000, photoHeight = 2000)
        assertTrue(spec.isLandscape)
        assertEquals(66, spec.marginLeft)
        assertEquals(128, spec.marginTop)
        assertEquals(540, spec.marginBottom)
    }

    @Test
    fun ellipsizeEndTruncatesLongLocationWithoutOverflow() {
        val measure: (String) -> Float = { it.length * 10f }
        val text = "云眠 Cloud Haven - 观影大厅 by 莉莉姆麻麻"
        val fitted = FrameLayoutSpec.ellipsizeEnd(text, maxWidth = 120f, measureWidth = measure)
        assertTrue(fitted.endsWith("..."))
        assertTrue(measure(fitted) <= 120f)
    }

    @Test
    fun ellipsizeEndReturnsEmptyWhenSpaceTooSmall() {
        val measure: (String) -> Float = { it.length * 10f }
        val fitted = FrameLayoutSpec.ellipsizeEnd("北京市", maxWidth = 20f, measureWidth = measure)
        assertEquals("", fitted)
    }
}
