package com.vrcframe.app.engine.livephoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

class MultiOemLivePhotoTest {

    private fun minimalJpeg(): ByteArray = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(),
        0xFF.toByte(), 0xDA.toByte(), 0x00, 0x04, 0x00, 0x00,
        0x11, 0x22,
        0xFF.toByte(), 0xD9.toByte(),
    )

    private fun makeBox(type: String, payloadSize: Int): ByteArray {
        val total = 8 + payloadSize
        val buf = ByteBuffer.allocate(total)
        buf.putInt(total)
        buf.put(type.toByteArray(Charsets.US_ASCII))
        return buf.array()
    }

    @Test
    fun parseSamsungOneUi_skipsAutoPlay_andStripsSeftFooter() {
        val out = ByteArrayOutputStream()
        out.write(minimalJpeg())
        // Low-res AutoPlay clip inside SEF
        out.write("MotionPhoto_AutoPlay".toByteArray(Charsets.US_ASCII))
        out.write(makeBox("ftyp", 16))
        out.write(makeBox("mdat", 64))
        // Real full-res MotionPhoto_Data clip
        out.write("MotionPhoto_Data".toByteArray(Charsets.US_ASCII))
        val expectedMp4Start = out.size()
        out.write(makeBox("ftyp", 16))
        out.write(makeBox("mdat", 512))
        out.write(makeBox("moov", 40))
        val expectedMp4End = out.size()
        // Samsung SEFH...SEFT footer
        out.write("SEFH_dummy_footer_SEFT".toByteArray(Charsets.US_ASCII))

        val parsed = JpegSegmentParser.parse(out.toByteArray())
        assertNotNull(parsed)
        assertEquals(JpegSegmentParser.LivePhotoVendorFormat.SAMSUNG_ONE_UI, parsed!!.vendorFormat)
        assertEquals(expectedMp4Start, parsed.mp4StartOffset)
        assertEquals(expectedMp4End, parsed.mp4BoxEndOffset)
    }

    @Test
    fun parseAndRemuxHuaweiLiveTrailer_preservesExactBoundaries() {
        val mp4 = ByteArrayOutputStream().apply {
            write(makeBox("ftyp", 16))
            write(makeBox("moov", 32))
            write(makeBox("mdat", 256))
        }.toByteArray()

        val prefix = "873:504             "
        val trailer = JpegSegmentParser.buildHuaweiHonorTrailer(prefix, mp4.size.toLong())

        val source = ByteArrayOutputStream().apply {
            write(minimalJpeg())
            write(mp4)
            write(trailer)
        }.toByteArray()

        val parsed = JpegSegmentParser.parse(source)!!
        assertEquals(JpegSegmentParser.LivePhotoVendorFormat.HUAWEI_HONOR_LIVE, parsed.vendorFormat)
        assertEquals(prefix, parsed.huaweiHonorTrailerPrefix)
        assertEquals(mp4.size, parsed.mp4BoxEndOffset!! - parsed.mp4StartOffset!!)

        // Remux with new MP4 size
        val newMp4 = ByteArrayOutputStream().apply {
            write(makeBox("ftyp", 16))
            write(makeBox("mdat", 400))
        }.toByteArray()
        val newTrailer = JpegSegmentParser.buildHuaweiHonorTrailer(prefix, newMp4.size.toLong())
        val xmp = LivePhotoXmpCodec.buildRemuxedXmp(
            original = LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml),
            newMp4LengthBytes = newMp4.size.toLong(),
            trailingBytesAfterMp4 = newTrailer.size.toLong(),
        )
        val remuxed = ByteArrayOutputStream().apply {
            write(JpegSegmentParser.injectOrReplaceXmp(minimalJpeg(), xmp))
            write(newMp4)
            write(newTrailer)
        }.toByteArray()

        val reparsed = JpegSegmentParser.parse(remuxed)!!
        assertEquals(newMp4.size, reparsed.mp4BoxEndOffset!! - reparsed.mp4StartOffset!!)
        assertTrue(LivePhotoXmpCodec.parseXmp(reparsed.standardXmpXml).isLivePhoto)
    }

    @Test
    fun realSamples_endToEndParseAndRemuxVerification() {
        val samplesDir = listOf(File("samples"), File("../samples")).firstOrNull { it.isDirectory }
        assumeTrue("Local samples/ directory not present (CI environment); skipping", samplesDir != null)

        val liveSampleExpectations = mapOf(
            "HarmonyOS 4,2 Live.jpg" to JpegSegmentParser.LivePhotoVendorFormat.HUAWEI_HONOR_LIVE,
            "MagicOS 11 A17 Live.jpg" to JpegSegmentParser.LivePhotoVendorFormat.HUAWEI_HONOR_LIVE,
            "HyperOS 3 Live.jpg" to JpegSegmentParser.LivePhotoVendorFormat.MICRO_VIDEO_V1,
            "HyperOS 4 Live_01.jpg" to JpegSegmentParser.LivePhotoVendorFormat.MOTION_PHOTO_V2,
            "HyperOS 4 Live_02.jpg" to JpegSegmentParser.LivePhotoVendorFormat.MOTION_PHOTO_V2,
            "OneUI 9 Live.jpg" to JpegSegmentParser.LivePhotoVendorFormat.SAMSUNG_ONE_UI,
            "ZTE MyOS 13.jpg" to JpegSegmentParser.LivePhotoVendorFormat.MOTION_PHOTO_V2,
            "live-gps.jpg" to JpegSegmentParser.LivePhotoVendorFormat.COLOROS_OLIVE,
            "live.jpg" to JpegSegmentParser.LivePhotoVendorFormat.COLOROS_OLIVE,
        )

        for ((fileName, expectedVendor) in liveSampleExpectations) {
            val file = File(samplesDir!!, fileName)
            if (!file.exists()) continue

            val bytes = file.readBytes()
            val parsed = JpegSegmentParser.parse(bytes)
            assertNotNull("Failed to parse $fileName", parsed)
            assertEquals("Vendor mismatch for $fileName", expectedVendor, parsed!!.vendorFormat)

            val mp4Start = parsed.mp4StartOffset
            assertNotNull("Missing mp4Start for $fileName", mp4Start)
            val xmpInfo = LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml)
            val mp4End = LivePhotoProcessor.resolveCleanMp4End(
                totalBytes = bytes.size,
                mp4Start = mp4Start!!,
                mp4BoxEndOffset = parsed.mp4BoxEndOffset,
                xmpInfo = xmpInfo,
            )
            val mp4Len = mp4End - mp4Start
            assertTrue("MP4 too small for $fileName: $mp4Len", mp4Len > 100_000)
            // Verify extracted MP4 starts with 'ftyp'
            assertEquals('f'.code.toByte(), bytes[mp4Start + 4])
            assertEquals('t'.code.toByte(), bytes[mp4Start + 5])
            assertEquals('y'.code.toByte(), bytes[mp4Start + 6])
            assertEquals('p'.code.toByte(), bytes[mp4Start + 7])

            // For OneUI 9, ensure we picked the 4.25MB full-res MotionPhoto_Data (NOT the 473KB AutoPlay clip!)
            if (fileName == "OneUI 9 Live.jpg") {
                assertTrue("OneUI 9 MP4 should be > 4 MB, got $mp4Len", mp4Len > 4_000_000)
            }

            // Round-trip remux into temp file and verify byte-exact boundaries, then delete
            val tempOut = File.createTempFile("vrc_verify_", ".jpg")
            try {
                val huaweiTrailer = if (
                    parsed.vendorFormat == JpegSegmentParser.LivePhotoVendorFormat.HUAWEI_HONOR_LIVE &&
                    parsed.huaweiHonorTrailerPrefix != null
                ) {
                    JpegSegmentParser.buildHuaweiHonorTrailer(
                        parsed.huaweiHonorTrailerPrefix!!,
                        mp4Len.toLong(),
                    )
                } else {
                    null
                }
                val newXmp = LivePhotoXmpCodec.buildRemuxedXmp(
                    original = xmpInfo,
                    newMp4LengthBytes = mp4Len.toLong(),
                    trailingBytesAfterMp4 = huaweiTrailer?.size?.toLong() ?: 0L,
                )
                val coverWithXmp = JpegSegmentParser.injectOrReplaceXmp(minimalJpeg(), newXmp)
                tempOut.outputStream().use { fos ->
                    fos.write(coverWithXmp)
                    fos.write(bytes, mp4Start, mp4Len)
                    if (huaweiTrailer != null) fos.write(huaweiTrailer)
                }

                val remuxBytes = tempOut.readBytes()
                val reparsed = JpegSegmentParser.parse(remuxBytes)!!
                assertEquals("Remux MP4 start mismatch for $fileName", coverWithXmp.size, reparsed.mp4StartOffset)
                assertEquals("Remux MP4 length mismatch for $fileName", mp4Len, reparsed.mp4BoxEndOffset!! - reparsed.mp4StartOffset!!)
            } finally {
                tempOut.delete()
            }
        }
    }
}
