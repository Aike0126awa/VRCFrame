package com.vrcframe.app.engine.livephoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
        // Short AutoPlay clip inside SEF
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
            "ZTE Nubia NebulaAIOS1 Live.jpg" to JpegSegmentParser.LivePhotoVendorFormat.MOTION_PHOTO_V2,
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
                assertEquals(3608109 until 4082048, parsed.samsungAutoPlay)
                assertTrue("OneUI 9 MP4 should be > 4 MB, got $mp4Len", mp4Len > 4_000_000)
            }

            // Round-trip remux into temp file and verify byte-exact boundaries, then delete
            val tempOut = File.createTempFile("vrc_verify_", ".jpg")
            try {
                val envelope = MotionEnvelope.build(parsed, mp4Len.toLong())
                if (fileName == "MagicOS 11 A17 Live.jpg") {
                    assertTrue(parsed.hasHonorExtInfo)
                    assertEquals(20, envelope.prefix.size)
                    assertTrue(String(envelope.trailer).endsWith("LIVE_${mp4Len + 20}".padEnd(20)))
                }
                val map = UltraHdrJpeg.read(bytes.inputStream())
                assertEquals(fileName, parsed.standardXmpXml?.contains("hdrgm:Version") == true, map != null)
                val newXmp = LivePhotoXmpCodec.buildRemuxedXmp(
                    original = xmpInfo,
                    newMp4LengthBytes = mp4Len.toLong(),
                    trailingBytesAfterMp4 = envelope.trailer.size.toLong(),
                    primaryPadding = envelope.prefix.size,
                    gainMapLength = map?.jpeg?.size ?: 0,
                )
                val coverWithXmp = JpegSegmentParser.injectOrReplaceXmp(minimalJpeg(), newXmp)
                tempOut.outputStream().use { fos ->
                    fos.write(map?.attach(coverWithXmp) ?: coverWithXmp)
                    fos.write(envelope.prefix)
                    fos.write(bytes, mp4Start, mp4Len)
                    fos.write(envelope.trailer)
                }

                val remuxBytes = tempOut.readBytes()
                val reparsed = JpegSegmentParser.parse(remuxBytes)!!
                val outputXmp = LivePhotoXmpCodec.parseXmp(reparsed.standardXmpXml)
                assertTrue(outputXmp.isLivePhoto)
                assertEquals(mp4Len.toLong() + envelope.trailer.size, outputXmp.containerVideoLength)
                assertEquals(xmpInfo.presentationTimestampUs, outputXmp.presentationTimestampUs)
                if (map != null) {
                    val reread = UltraHdrJpeg.read(remuxBytes.inputStream())
                    assertTrue(fileName, map.jpeg.contentEquals(reread?.jpeg))
                }
                if (expectedVendor == JpegSegmentParser.LivePhotoVendorFormat.COLOROS_OLIVE) {
                    assertEquals(xmpInfo.opCameraAttributes + ("VideoLength" to mp4Len.toString()), outputXmp.opCameraAttributes)
                }
                assertEquals("Remux MP4 start mismatch for $fileName",
                    remuxBytes.size - envelope.trailer.size - mp4Len, reparsed.mp4StartOffset)
                assertEquals("Remux MP4 length mismatch for $fileName", mp4Len, reparsed.mp4BoxEndOffset!! - reparsed.mp4StartOffset!!)
            } finally {
                tempOut.delete()
            }
        }
    }

    @Test
    fun samsungRebuildsBothBackwardIndexEntriesWithNewSizes() {
        val preview = makeBox("ftyp", 16) + makeBox("mdat", 75)
        val main = makeBox("ftyp", 16) + makeBox("mdat", 838) + makeBox("moov", 64)
        val source = JpegSegmentParser.ParsedJpegInfo(0, null, null, null,
            JpegSegmentParser.LivePhotoVendorFormat.SAMSUNG_ONE_UI)
        val envelope = MotionEnvelope.build(source, main.size.toLong(), preview)
        val file = minimalJpeg() + envelope.prefix + main + envelope.trailer
        val directory = file.size - envelope.trailer.size
        val input = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("SEFH", String(file, directory, 4))
        assertEquals(2, input.getInt(directory + 8))
        assertEquals(36, input.getInt(file.size - 8))
        assertEquals("SEFT", String(file, file.size - 4, 4))
        for ((i, track) in listOf(preview, main).withIndex()) {
            val entry = directory + 12 + i * 12
            val start = directory - input.getInt(entry + 4)
            val end = start + input.getInt(entry + 8)
            assertEquals(if (i == 0) 0x0a330000 else 0x0a300000, input.getInt(entry))
            assertEquals(input.getInt(entry), input.getInt(start))
            assertTrue(track.contentEquals(file.copyOfRange(start + 8 + input.getInt(start + 4), end)))
        }
        val parsed = JpegSegmentParser.parse(file)!!
        assertEquals(directory - main.size, parsed.mp4StartOffset)
        assertEquals(preview.size, parsed.samsungAutoPlay!!.count())
        assertEquals(directory, parsed.mp4BoxEndOffset)
    }

    @Test
    fun honorPrefixIsCountedOnlyWhenPresentAndSurvivesResizing() {
        val header = "HiHonor_ExtInfo".toByteArray().copyOf(20)
        val mp4 = makeBox("ftyp", 16) + makeBox("mdat", 150)
        val prefix = "v2_f35".padEnd(20) + "190:1000".padEnd(20)
        val source = minimalJpeg() + header + mp4 +
            JpegSegmentParser.buildHuaweiHonorTrailer(prefix, mp4.size + 20L)
        val envelope = MotionEnvelope.build(JpegSegmentParser.parse(source)!!, 1234567)
        assertTrue(header.contentEquals(envelope.prefix))
        assertEquals(prefix + "LIVE_1234587".padEnd(20), String(envelope.trailer))
        val huawei = JpegSegmentParser.parse(minimalJpeg() + mp4 +
            JpegSegmentParser.buildHuaweiHonorTrailer("873:504".padEnd(20), mp4.size.toLong()))!!
        val plain = MotionEnvelope.build(huawei, 1234567)
        assertTrue(plain.prefix.isEmpty())
        assertTrue(String(plain.trailer).endsWith("LIVE_1234567".padEnd(20)))
    }

    @Test
    fun nubiaRealSampleUsesStandardMotionPhotoWithoutLegacyOffset() {
        val sample = File("../samples/ZTE Nubia NebulaAIOS1 Live.jpg")
        assumeTrue("Nubia sample unavailable", sample.isFile)
        val bytes = sample.readBytes()
        val parsed = JpegSegmentParser.parse(bytes)!!
        val xmp = LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml)
        assertTrue(xmp.isLivePhoto)
        assertEquals(3466978L, xmp.containerVideoLength)
        assertEquals(null, xmp.microVideoOffset)
        assertEquals(bytes.size - 3466978, parsed.mp4StartOffset)
        assertEquals(bytes.size, parsed.mp4BoxEndOffset)
    }
}
