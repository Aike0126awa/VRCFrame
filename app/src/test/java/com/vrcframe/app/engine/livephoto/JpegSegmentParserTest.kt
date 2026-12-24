package com.vrcframe.app.engine.livephoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class JpegSegmentParserTest {

    @Test
    fun ignoresEmbeddedExifThumbnailEoiAndFindsMp4AfterGainMap() {
        val out = ByteArrayOutputStream()
        // SOI
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))

        // APP1 EXIF containing an embedded thumbnail with FF D8 ... FF D9!
        val fakeExifPayload = byteArrayOf(
            'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0,
            0xFF.toByte(), 0xD8.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte(),
        )
        val exifSegLen = fakeExifPayload.size + 2
        out.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (exifSegLen ushr 8).toByte(), exifSegLen.toByte()))
        out.write(fakeExifPayload)

        // SOS + entropy-coded bytes (including stuffed FF 00) + true primary EOI
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x04, 0x01, 0x02))
        out.write(byteArrayOf(0x12, 0xFF.toByte(), 0x00, 0x34, 0xFF.toByte(), 0xD9.toByte()))
        val expectedPrimaryEnd = out.size()

        // Simulated ProXDR GainMap JPEG sitting between primary EOI and MP4
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x55, 0x66, 0xFF.toByte(), 0xD9.toByte()))
        val expectedMp4Start = out.size()

        // Minimal ISO BMFF MP4: 24-byte ftyp + 16-byte mdat
        val ftyp = ByteArray(24).apply {
            this[3] = 24
            this[4] = 'f'.code.toByte()
            this[5] = 't'.code.toByte()
            this[6] = 'y'.code.toByte()
            this[7] = 'p'.code.toByte()
            this[8] = 'm'.code.toByte()
            this[9] = 'p'.code.toByte()
            this[10] = '4'.code.toByte()
            this[11] = '2'.code.toByte()
        }
        val mdat = ByteArray(16).apply {
            this[3] = 16
            this[4] = 'm'.code.toByte()
            this[5] = 'd'.code.toByte()
            this[6] = 'a'.code.toByte()
            this[7] = 't'.code.toByte()
        }
        out.write(ftyp)
        out.write(mdat)
        val expectedMp4End = out.size()

        // Trailing non-ISO-BMFF proprietary blob (like ColorOS 17 post-mdat trailer)
        out.write(byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x9A.toByte(), 0x99.toByte(), 0x99.toByte(), 0x3F))

        val parsed = JpegSegmentParser.parse(out.toByteArray())
        assertNotNull(parsed)
        assertEquals(expectedPrimaryEnd, parsed!!.primaryJpegEndOffset)
        assertEquals(expectedMp4Start, parsed.mp4StartOffset)
        assertEquals(expectedMp4End, parsed.mp4BoxEndOffset)
    }

    @Test
    fun injectOrReplaceXmpReplacesCleanlyAndPreservesJpegStructure() {
        val baseJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x01, 0x02,
            0xFF.toByte(), 0xDA.toByte(), 0x00, 0x04, 0x01, 0x02,
            0xAA.toByte(), 0xBB.toByte(),
            0xFF.toByte(), 0xD9.toByte(),
        )
        val xmp1 = "<x:xmpmeta><test>1</test></x:xmpmeta>"
        val xmp2 = "<x:xmpmeta><test>updated_2</test></x:xmpmeta>"

        val withXmp1 = JpegSegmentParser.injectOrReplaceXmp(baseJpeg, xmp1)
        val parsed1 = JpegSegmentParser.parse(withXmp1)
        assertEquals(xmp1, parsed1?.standardXmpXml)
        assertEquals(withXmp1.size, parsed1?.primaryJpegEndOffset)

        val withXmp2 = JpegSegmentParser.injectOrReplaceXmp(withXmp1, xmp2)
        val parsed2 = JpegSegmentParser.parse(withXmp2)
        assertEquals(xmp2, parsed2?.standardXmpXml)
        assertEquals(withXmp2.size, parsed2?.primaryJpegEndOffset)
    }

    @Test
    fun verifiesRealColorOs17SamplesIfPresent() {
        val samplesDir = File("../samples")
        val liveFile = File(samplesDir, "live.jpg")
        val defaultFile = File(samplesDir, "default.jpg")
        assumeTrue(
            "Local samples/ directory not present; skipping real-sample check",
            liveFile.exists() && defaultFile.exists(),
        )

        val liveParsed = JpegSegmentParser.parse(liveFile.readBytes())
        assertNotNull(liveParsed)
        assertEquals(3341435, liveParsed!!.primaryJpegEndOffset)
        assertEquals(3818781, liveParsed.mp4StartOffset)
        assertEquals(3818781 + 4652997, liveParsed.mp4BoxEndOffset)

        val liveXmp = LivePhotoXmpCodec.parseXmp(liveParsed.standardXmpXml)
        assertTrue(liveXmp.isLivePhoto)
        assertEquals(812856L, liveXmp.presentationTimestampUs)
        assertEquals(4652997L, liveXmp.opCameraVideoLength)
        assertEquals("oplus", liveXmp.opCameraAttributes["MotionPhotoOwner"])

        val defaultParsed = JpegSegmentParser.parse(defaultFile.readBytes())
        assertNotNull(defaultParsed)
        assertNull(defaultParsed!!.mp4StartOffset)
        val defaultXmp = LivePhotoXmpCodec.parseXmp(defaultParsed.standardXmpXml)
        assertEquals(false, defaultXmp.isLivePhoto)

        val liveGpsFile = File(samplesDir, "live-gps.jpg")
        if (liveGpsFile.exists()) {
            val liveGpsParsed = JpegSegmentParser.parse(liveGpsFile.readBytes())
            assertNotNull(liveGpsParsed)
            assertEquals(3007787, liveGpsParsed!!.primaryJpegEndOffset)
            assertEquals(3404687, liveGpsParsed.mp4StartOffset)
            assertEquals(3404687 + 6968010, liveGpsParsed.mp4BoxEndOffset)
            val liveGpsXmp = LivePhotoXmpCodec.parseXmp(liveGpsParsed.standardXmpXml)
            assertTrue(liveGpsXmp.isLivePhoto)
            assertEquals(6968010L, liveGpsXmp.opCameraVideoLength)
        }
    }

    @Test
    fun colorOsCommonTrailerCannotMasqueradeAsAnMp4Box() {
        val mp4 = byteArrayOf(0, 0, 0, 16) + "ftypmp42isom".toByteArray() +
            byteArrayOf(0, 0, 0, 1) + "mdat".toByteArray() +
            java.nio.ByteBuffer.allocate(8).putLong(20L).array() + ByteArray(4)
        val trailer = byteArrayOf(0, 0, 0, 18) + "commonjxrs".toByteArray() + ByteArray(4)
        val file = mp4 + trailer
        assertEquals(mp4.size, JpegSegmentParser.computeCleanIsoBmffEnd(file, 0, mp4.size.toLong()))
        // A stale manufacturer length inside mdat must never truncate the video.
        assertEquals(file.size, JpegSegmentParser.computeCleanIsoBmffEnd(file, 0, 33L))
        assertEquals(file.size, JpegSegmentParser.computeCleanIsoBmffEnd(file, 0))
    }
}
