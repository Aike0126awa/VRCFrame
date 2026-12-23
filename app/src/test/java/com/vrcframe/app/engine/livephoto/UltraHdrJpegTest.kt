package com.vrcframe.app.engine.livephoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class UltraHdrJpegTest {
    private val soi = byteArrayOf(-1, -40)
    private val scan = byteArrayOf(-1, -38, 0, 4, 0, 0, 3, 5, -1, -39)
    private val metadata = ("http://ns.adobe.com/xap/1.0/\u0000" +
        """<x xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/" hdrgm:Version="1.0"/>""").toByteArray()

    private fun indexedJpeg(offset: Int = 82 + scan.size): ByteArray {
        val aux = soi + byteArrayOf(-1, -31, 0, (metadata.size + 2).toByte()) + metadata + scan
        // Big-endian MPF containing two images, with an offset relative to the TIFF header.
        val mpf = ByteBuffer.allocate(90).apply {
            put(byteArrayOf(-1, -30, 0, 88, 77, 80, 70, 0, 77, 77, 0, 42))
            putInt(8)
            putShort(3)
            position(42)
            putShort(0xb002.toShort())
            putShort(7)
            putInt(32)
            putInt(50)
            position(78)
            putInt(aux.size)
            putInt(offset)
        }.array()
        return soi + mpf + scan + aux
    }

    @Test
    fun tablesFollowExifAndXmpEditsWithoutCountingTheVideo() {
        val map = UltraHdrJpeg.read(indexedJpeg().inputStream())!!
        val pixels = soi + scan
        val framed = map.withPixels(pixels)
        val video = ByteBuffer.allocate(64).putInt(64).put("ftyp".toByteArray()).array()
        val xml = LivePhotoXmpCodec.buildRemuxedXmp(
            LivePhotoXmpCodec.parseXmp(null), video.size.toLong(), gainMapLength = framed.jpeg.size,
        )
        val primary = JpegSegmentParser.injectOrReplaceXmp(soi + byteArrayOf(-1, -31, 0, 4, 1, 2) + scan, xml)
        val file = framed.attach(primary) + video
        val parsed = JpegSegmentParser.parse(file)!!
        assertEquals(primary.size + 90, parsed.primaryJpegEndOffset)
        assertEquals(file.size - video.size, parsed.mp4StartOffset)
        assertTrue(framed.jpeg.contentEquals(UltraHdrJpeg.read(file.inputStream())!!.jpeg))
        val info = LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml)
        assertEquals(64L, info.containerVideoLength)
        assertTrue(xml.indexOf("Item:Semantic=\"GainMap\"") < xml.indexOf("Item:Semantic=\"MotionPhoto\""))
    }

    @Test
    fun invalidIndexAndUnrelatedJpegDoNotAdvertiseHdr() {
        assertNull(UltraHdrJpeg.read(indexedJpeg(-1).inputStream()))
        assertNull(UltraHdrJpeg.read(indexedJpeg(Int.MAX_VALUE).inputStream()))
        assertNull(UltraHdrJpeg.read((soi + scan + soi + scan).inputStream()))
    }

    @Test
    fun staticColorOsSamplesRemainStaticWithNewGainMap() {
        val samples = listOf("default.jpg", "default-gps.jpg").map { File("../samples", it) }
        assumeTrue(samples.all { it.isFile })
        for (file in samples) {
            val source = file.readBytes()
            val map = UltraHdrJpeg.read(source.inputStream())!!
            val xml = LivePhotoXmpCodec.staticHdrXmp(map.jpeg.size)
            val output = map.attach(JpegSegmentParser.injectOrReplaceXmp(soi + scan, xml))
            val parsed = JpegSegmentParser.parse(output)!!
            assertNull(parsed.mp4StartOffset)
            assertTrue(!LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml).isLivePhoto)
            assertTrue(map.jpeg.contentEquals(UltraHdrJpeg.read(output.inputStream())!!.jpeg))
        }
    }
}
