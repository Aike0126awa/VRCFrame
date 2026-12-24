package com.vrcframe.app.engine.livephoto

import com.vrcframe.app.engine.FrameLayoutSpec
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class OriginHyperTest {
    private fun sample(name: String): ByteArray {
        val file = File("../samples", "$name.jpg")
        assumeTrue(file.isFile)
        return file.readBytes()
    }

    @Test fun heicEditIsNotVideo() {
        val box = byteArrayOf(0, 0, 0, 16) + "ftypheicmif1".toByteArray()
        assertNull(JpegSegmentParser.findMp4FtypStart(box, 0))
        assertEquals(16, JpegSegmentParser.findMp4FtypStart(
            box + byteArrayOf(0, 0, 0, 16) + "ftypmp42isom".toByteArray(), 0))
    }

    @Test fun xiaomiStatic() {
        val bytes = sample("Xiaomi 18 HyperOS 4")
        assertNull(JpegSegmentParser.parse(bytes)!!.mp4StartOffset)
        val map = UltraHdrJpeg.read(bytes.inputStream())!!
        assertEquals(488898, map.jpeg.size)
    }

    @Test fun xiaomiMotion() {
        val bytes = sample("Xiaomi 18 Pro Max HyerOS 4")
        val parsed = JpegSegmentParser.parse(bytes)!!
        val info = LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml)
        val layout = FrameLayoutSpec.calculate(3072, 4552)
        val video = VideoFrameCompositor.computeCompositionSpec(1296, 1920, layout)
        assertEquals(3348 to 5458, layout.canvasWidth to layout.canvasHeight)
        assertEquals(1328 to 2160, video.outputCanvasWidth to video.outputCanvasHeight)
        assertEquals(1488284L, info.presentationTimestampUs)
        assertTrue(info.miDescriptor!!.contains("video_madrid_image"))
        assertEquals(2954982, parsed.mp4StartOffset)
        val map = UltraHdrJpeg.read(bytes.inputStream())!!
        assertEquals(518350, map.jpeg.size)
        val xml = LivePhotoXmpCodec.buildRemuxedXmp(info, 1316396, gainMapLength = map.jpeg.size)
        val cover = map.attach(JpegSegmentParser.injectOrReplaceXmp(bytes.copyOf(parsed.primaryJpegEndOffset), xml))
        val output = cover + bytes.copyOfRange(parsed.mp4StartOffset!!, bytes.size)
        assertEquals(cover.size, JpegSegmentParser.parse(output)!!.mp4StartOffset)
        assertArrayEquals(map.jpeg, UltraHdrJpeg.read(output.inputStream())!!.jpeg)
        assertEquals(info.miDescriptor, LivePhotoXmpCodec.parseXmp(xml).miDescriptor)
    }

    @Test fun vivo8K() = vivo(1, 4320, 7680, 1666000, 471806, 471994)
    @Test fun vivo4K() = vivo(2, 2880, 3840, 934566, 0, 459314)
    @Test fun vivo2K() = vivo(3, 1440, 1920, 691274, 0, 455990)

    private fun vivo(index: Int, width: Int, height: Int, time: Long, gap: Int, tail: Int) {
        val bytes = sample("vivo X500 Pro Max OriginOS 7_$index")
        val parsed = JpegSegmentParser.parse(bytes)!!
        val start = parsed.mp4StartOffset!!
        val info = LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml)
        assertEquals(time, info.presentationTimestampUs)
        assertEquals("1.0.0.9", info.vivoAttributes["VMediaKitVersion"])
        assertEquals(bytes.size, parsed.mp4BoxEndOffset)
        assertEquals(bytes.size.toLong() - start, info.containerVideoLength)
        val envelope = VivoMotion.read(bytes, parsed.primaryJpegEndOffset, start, bytes.size)!!
        assertEquals(gap, envelope.prefix.size)
        assertEquals(tail, envelope.trailer.size)
        val cover = if (index == 1) FrameLayoutSpec.calculate(4608, 8192)
            else FrameLayoutSpec.calculate(3072, 4096)
        val spec = VideoFrameCompositor.computeCompositionSpec(width, height, cover)
        assertEquals(cover.canvasWidth.toFloat() / cover.canvasHeight,
            spec.outputCanvasWidth.toFloat() / spec.outputCanvasHeight, 0.005f)
        assertEquals(cover.photoWidth.toFloat() / cover.canvasWidth, spec.placement.scaleX, 0.00001f)
        assertTrue(spec.outputCanvasHeight >= height)
        val source = File.createTempFile("origin", ".mp4")
        val target = File.createTempFile("encoded", ".mp4")
        try {
            source.outputStream().use { it.write(bytes, start, bytes.size - start - tail) }
            // Stand-in for an encoder output with only video/audio tracks.
            val base = sample("Xiaomi 18 Pro Max HyerOS 4")
            target.outputStream().use { it.write(base, 2954982, 1316396) }
            assertEquals(index != 1, VivoMotion.restoreMetadata(source, target))
            assertFalse(VivoMotion.restoreMetadata(source, target))
            val xml = LivePhotoXmpCodec.buildRemuxedXmp(info, target.length(), tail.toLong(), gap)
            assertEquals(info.vivoAttributes, LivePhotoXmpCodec.parseXmp(xml).vivoAttributes)
            val primary = JpegSegmentParser.injectOrReplaceXmp(bytes.copyOf(parsed.primaryJpegEndOffset), xml)
            val output = primary + envelope.prefix + target.readBytes() + envelope.trailer
            val check = JpegSegmentParser.parse(output)!!
            assertEquals(primary.size + gap, check.mp4StartOffset)
            assertEquals(output.size, check.mp4BoxEndOffset)
            assertEquals(target.length() + tail, LivePhotoXmpCodec.parseXmp(check.standardXmpXml).containerVideoLength)
        } finally {
            source.delete()
            target.delete()
        }
    }
}
