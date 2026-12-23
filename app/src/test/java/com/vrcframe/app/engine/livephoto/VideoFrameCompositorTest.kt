package com.vrcframe.app.engine.livephoto

import com.vrcframe.app.engine.FrameLayoutSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VideoFrameCompositorTest {

    private fun canvasXToNdc(x: Float, canvasWidth: Int): Float =
        2f * (x / canvasWidth.toFloat()) - 1f

    private fun canvasYToNdc(y: Float, canvasHeight: Int): Float =
        1f - 2f * (y / canvasHeight.toFloat())

    @Test
    fun landscapeNdcFourCornersMatchCanvasPhotoRect() {
        val coverSpec = FrameLayoutSpec.calculate(photoWidth = 4096, photoHeight = 3072)
        val compSpec = VideoFrameCompositor.computeCompositionSpec(
            visualVideoWidth = 1440,
            visualVideoHeight = 1080,
            coverLayoutSpec = coverSpec,
        )

        // 16-pixel hardware encoder alignment
        assertEquals(0, compSpec.outputCanvasWidth % 16)
        assertEquals(0, compSpec.outputCanvasHeight % 16)

        // Polaroid bottom chin > top margin -> video must shift UP (+Y in OpenGL NDC)
        assertTrue(compSpec.placement.translateY > 0f)

        val expectedLeft = canvasXToNdc(coverSpec.marginLeft.toFloat(), coverSpec.canvasWidth)
        val expectedRight = canvasXToNdc(
            (coverSpec.marginLeft + coverSpec.photoWidth).toFloat(),
            coverSpec.canvasWidth,
        )
        val expectedTop = canvasYToNdc(coverSpec.marginTop.toFloat(), coverSpec.canvasHeight)
        val expectedBottom = canvasYToNdc(
            (coverSpec.marginTop + coverSpec.photoHeight).toFloat(),
            coverSpec.canvasHeight,
        )

        val (tlX, tlY) = compSpec.placement.mapNdcPoint(-1f, +1f)
        val (trX, trY) = compSpec.placement.mapNdcPoint(+1f, +1f)
        val (blX, blY) = compSpec.placement.mapNdcPoint(-1f, -1f)
        val (brX, brY) = compSpec.placement.mapNdcPoint(+1f, -1f)

        assertEquals(expectedLeft, tlX, 1e-5f)
        assertEquals(expectedTop, tlY, 1e-5f)
        assertEquals(expectedRight, trX, 1e-5f)
        assertEquals(expectedTop, trY, 1e-5f)
        assertEquals(expectedLeft, blX, 1e-5f)
        assertEquals(expectedBottom, blY, 1e-5f)
        assertEquals(expectedRight, brX, 1e-5f)
        assertEquals(expectedBottom, brY, 1e-5f)
    }

    @Test
    fun portraitNdcFourCornersMatchCanvasPhotoRectWithRotationSwap() {
        // Portrait video encoded as 1920x1080 with 90-degree rotation -> visual 1080x1920
        val (visualW, visualH) = VideoFrameCompositor.computeVisualDimensions(
            rawWidth = 1920,
            rawHeight = 1080,
            rotationDegrees = 90,
        )
        assertEquals(1080, visualW)
        assertEquals(1920, visualH)

        val coverSpec = FrameLayoutSpec.calculate(photoWidth = 3072, photoHeight = 4096)
        val compSpec = VideoFrameCompositor.computeCompositionSpec(
            visualVideoWidth = visualW,
            visualVideoHeight = visualH,
            coverLayoutSpec = coverSpec,
        )

        assertEquals(0, compSpec.outputCanvasWidth % 16)
        assertEquals(0, compSpec.outputCanvasHeight % 16)
        assertTrue(compSpec.outputCanvasHeight > compSpec.outputCanvasWidth)
        assertTrue(compSpec.placement.translateY > 0f)

        val expectedLeft = canvasXToNdc(coverSpec.marginLeft.toFloat(), coverSpec.canvasWidth)
        val expectedRight = canvasXToNdc(
            (coverSpec.marginLeft + coverSpec.photoWidth).toFloat(),
            coverSpec.canvasWidth,
        )
        val expectedTop = canvasYToNdc(coverSpec.marginTop.toFloat(), coverSpec.canvasHeight)
        val expectedBottom = canvasYToNdc(
            (coverSpec.marginTop + coverSpec.photoHeight).toFloat(),
            coverSpec.canvasHeight,
        )

        val (tlX, tlY) = compSpec.placement.mapNdcPoint(-1f, +1f)
        val (brX, brY) = compSpec.placement.mapNdcPoint(+1f, -1f)

        assertEquals(expectedLeft, tlX, 1e-5f)
        assertEquals(expectedTop, tlY, 1e-5f)
        assertEquals(expectedRight, brX, 1e-5f)
        assertEquals(expectedBottom, brY, 1e-5f)

        // Aspect ratio of aligned output canvas stays very close to static framed cover
        val coverAspect = coverSpec.canvasWidth.toFloat() / coverSpec.canvasHeight.toFloat()
        val videoAspect = compSpec.outputCanvasWidth.toFloat() / compSpec.outputCanvasHeight.toFloat()
        assertTrue(abs(coverAspect - videoAspect) < 0.02f)
    }

    @Test
    fun rotationHandlingCoversAllAngles() {
        assertEquals(1920 to 1080, VideoFrameCompositor.computeVisualDimensions(1920, 1080, 0))
        assertEquals(1080 to 1920, VideoFrameCompositor.computeVisualDimensions(1920, 1080, 90))
        assertEquals(1920 to 1080, VideoFrameCompositor.computeVisualDimensions(1920, 1080, 180))
        assertEquals(1080 to 1920, VideoFrameCompositor.computeVisualDimensions(1920, 1080, 270))
    }

    @Test
    fun nativeCanvasKeepsHighResolutionAndNonAlignedTracks() {
        for ((w, h) in listOf(2880 to 3840, 1116 to 1488, 1752 to 984, 1296 to 1728)) {
            val cover = FrameLayoutSpec.calculate(w, h)
            val video = VideoFrameCompositor.sourceSizeSpec(w, h, cover)
            assertEquals(w, video.outputCanvasWidth)
            assertEquals(h, video.outputCanvasHeight)
            assertEquals(video.placement.scaleX, video.placement.scaleY, 0.00001f)
            assertTrue(video.placement.scaleY + video.placement.translateY <= 1f)
        }
    }
}
