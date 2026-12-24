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
    fun highResolutionKeepsLongEdgeAndOriginalFrameProportions() {
        for ((w, h) in listOf(2880 to 3840, 4320 to 7680, 3840 to 2160)) {
            val cover = FrameLayoutSpec.calculate(w, h)
            val video = VideoFrameCompositor.computeCompositionSpec(w, h, cover)
            assertEquals(maxOf(w, h), maxOf(video.outputCanvasWidth, video.outputCanvasHeight))
            assertEquals(cover.canvasWidth.toFloat() / cover.canvasHeight,
                video.outputCanvasWidth.toFloat() / video.outputCanvasHeight, 0.01f)
        }
    }

    @Test
    fun colorOsRestoresPre121FrameAndVideoDimensions() {
        fun verify(w: Int, h: Int, track: VideoFrameCompositor.VideoTrackInfo,
                   coverSize: Pair<Int, Int>, videoSize: Pair<Int, Int>) {
            val cover = FrameLayoutSpec.calculate(w, h)
            assertEquals(coverSize, cover.canvasWidth to cover.canvasHeight)
            val video = VideoFrameCompositor.computeCompositionSpec(track.visualWidth, track.visualHeight, cover)
            assertEquals(videoSize, video.outputCanvasWidth to video.outputCanvasHeight)
            assertEquals(cover.marginLeft / cover.canvasWidth.toFloat(),
                (1f - video.placement.scaleX) / 2f, 0.00001f)
        }
        verify(3072, 4096, VideoFrameCompositor.VideoTrackInfo(1296, 1728, 270),
            3348 to 5002, 1408 to 2112)
        verify(4096, 2304, VideoFrameCompositor.VideoTrackInfo(1920, 1080, 0),
            4366 to 3073, 2048 to 1440)
    }

    @Test
    fun allCoversAndVideoShareNormalizedPhotoBounds() {
        for ((w, h) in listOf(1920 to 1080, 1080 to 1920, 1296 to 1728,
                4320 to 7680, 2880 to 3840, 1440 to 1920, 1752 to 984)) {
            val cover = FrameLayoutSpec.calculate(w * 2, h * 2)
            val video = VideoFrameCompositor.computeCompositionSpec(w, h, cover)
            val cw = cover.canvasWidth.toFloat()
            val ch = cover.canvasHeight.toFloat()
            assertEquals(cw / ch, video.outputCanvasWidth.toFloat() / video.outputCanvasHeight, 0.02f)
            val (left, top) = video.placement.mapNdcPoint(-1f, 1f)
            val (right, bottom) = video.placement.mapNdcPoint(1f, -1f)
            assertEquals(canvasXToNdc(cover.marginLeft.toFloat(), cover.canvasWidth), left, 0.0005f)
            assertEquals(canvasYToNdc(cover.marginTop.toFloat(), cover.canvasHeight), top, 0.0005f)
            assertEquals(canvasXToNdc(cw - cover.marginRight, cover.canvasWidth), right, 0.0005f)
            assertEquals(canvasYToNdc(ch - cover.marginBottom, cover.canvasHeight), bottom, 0.0005f)
        }
    }
}
