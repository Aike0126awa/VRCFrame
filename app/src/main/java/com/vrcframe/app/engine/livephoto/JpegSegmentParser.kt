package com.vrcframe.app.engine.livephoto

import java.io.ByteArrayOutputStream

/**
 * Strict JPEG segment parser & writer.
 *
 * Properly walks JPEG markers (SOI -> segments by 2-byte length -> SOS -> entropy scan -> real EOI)
 * so embedded EXIF thumbnails containing FF D9 never cause false EOI detection.
 */
object JpegSegmentParser {

    private val XMP_STANDARD_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
    private val FTYP_MAGIC = byteArrayOf('f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
    private val SAMSUNG_MOTION_PHOTO_DATA = "MotionPhoto_Data".toByteArray(Charsets.US_ASCII)
    private val SAMSUNG_AUTO_PLAY = "MotionPhoto_AutoPlay".toByteArray(Charsets.US_ASCII)
    private val SAMSUNG_SEFT_MAGIC = "SEFT".toByteArray(Charsets.US_ASCII)
    private val HUAWEI_LIVE_REGEX = Regex("LIVE_(\\d+)\\s*$")

    enum class LivePhotoVendorFormat {
        NONE,
        MOTION_PHOTO_V2,
        MICRO_VIDEO_V1,
        COLOROS_OLIVE,
        SAMSUNG_ONE_UI,
        HUAWEI_HONOR_LIVE,
    }

    data class ParsedJpegInfo(
        val primaryJpegEndOffset: Int,
        val standardXmpXml: String?,
        val mp4StartOffset: Int?,
        val mp4BoxEndOffset: Int?,
        val vendorFormat: LivePhotoVendorFormat = LivePhotoVendorFormat.NONE,
        val huaweiHonorTrailerPrefix: String? = null,
        val hasHonorExtInfo: Boolean = false,
        val samsungAutoPlay: IntRange? = null,
    )

    /**
     * Parses [bytes] to locate the true primary JPEG EOI, extract the Standard XMP packet (if any),
     * and scan past the primary JPEG EOI (skipping any ProXDR GainMap JPEG) for an ISO BMFF `ftyp` box.
     */
    fun parse(bytes: ByteArray): ParsedJpegInfo? {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) {
            return null
        }

        var pos = 2
        var xmpXml: String? = null
        var primaryEnd: Int? = null

        while (pos + 1 < bytes.size) {
            if ((bytes[pos].toInt() and 0xFF) != 0xFF) {
                pos++
                continue
            }
            while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) {
                pos++
            }
            if (pos >= bytes.size) break

            val marker = bytes[pos].toInt() and 0xFF
            pos++

            if (marker == 0xD9) {
                primaryEnd = pos
                break
            }

            // Standalone markers without length
            if (marker == 0x01 || marker in 0xD0..0xD7) {
                continue
            }

            if (pos + 2 > bytes.size) break
            val segLen = readUInt16BE(bytes, pos)
            if (segLen < 2 || pos + segLen > bytes.size) break

            if (marker == 0xE1 && xmpXml == null) {
                val payloadStart = pos + 2
                val payloadLen = segLen - 2
                if (payloadLen > XMP_STANDARD_HEADER.size &&
                    startsWith(bytes, payloadStart, XMP_STANDARD_HEADER)
                ) {
                    val xmlStart = payloadStart + XMP_STANDARD_HEADER.size
                    val xmlLen = payloadLen - XMP_STANDARD_HEADER.size
                    xmpXml = String(bytes, xmlStart, xmlLen, Charsets.UTF_8).trimEnd('\u0000')
                }
            }

            if (marker == 0xDA) {
                // Start of Scan: skip SOS header then scan entropy-coded stream to true EOI
                var scan = pos + segLen
                while (scan + 1 < bytes.size) {
                    if ((bytes[scan].toInt() and 0xFF) == 0xFF) {
                        val next = bytes[scan + 1].toInt() and 0xFF
                        when {
                            next == 0x00 -> scan += 2 // byte stuffing
                            next == 0xFF -> scan += 1 // fill bytes
                            next in 0xD0..0xD7 -> scan += 2 // RST0..RST7
                            next == 0xD9 -> {
                                primaryEnd = scan + 2
                                break
                            }
                            else -> {
                                // Unexpected marker inside scan (e.g. progressive DHT/SOS); walk segment if length-bearing
                                scan += 2
                            }
                        }
                    } else {
                        scan++
                    }
                }
                break
            }

            pos += segLen
        }

        val eoiEnd = primaryEnd ?: bytes.size
        val xmpInfo = LivePhotoXmpCodec.parseXmp(xmpXml)

        // 1. Samsung One UI: "MotionPhoto_Data" directly precedes the real full-res MP4
        // (skipping any earlier low-res "MotionPhoto_AutoPlay" preview clip in SEF)
        val samsungDataStart = findSamsungMotionPhotoDataMp4Start(bytes, eoiEnd)
        val mp4Start = samsungDataStart
            ?: findXmpGuidedMp4Start(bytes, eoiEnd, xmpInfo)
            ?: findMp4FtypStart(bytes, eoiEnd)
        val mp4End = mp4Start?.let { computeCleanIsoBmffEnd(bytes, it, xmpInfo.opCameraVideoLength) }

        val huaweiTrailerPrefix = if (mp4End != null && mp4End < bytes.size) {
            extractHuaweiHonorTrailerPrefix(bytes, mp4End)
        } else {
            null
        }

        val vendorFormat = when {
            mp4Start == null -> LivePhotoVendorFormat.NONE
            xmpInfo.opCameraAttributes.isNotEmpty() -> LivePhotoVendorFormat.COLOROS_OLIVE
            samsungDataStart != null || hasSamsungSeftTail(bytes) -> LivePhotoVendorFormat.SAMSUNG_ONE_UI
            huaweiTrailerPrefix != null -> LivePhotoVendorFormat.HUAWEI_HONOR_LIVE
            xmpInfo.microVideoOffset != null && xmpInfo.containerVideoLength == null ->
                LivePhotoVendorFormat.MICRO_VIDEO_V1
            else -> LivePhotoVendorFormat.MOTION_PHOTO_V2
        }

        return ParsedJpegInfo(
            primaryJpegEndOffset = eoiEnd,
            standardXmpXml = xmpXml,
            mp4StartOffset = mp4Start,
            mp4BoxEndOffset = mp4End,
            vendorFormat = vendorFormat,
            huaweiHonorTrailerPrefix = huaweiTrailerPrefix,
            samsungAutoPlay = samsungDataStart?.let { findSamsungPreview(bytes, eoiEnd, it) },
            hasHonorExtInfo = huaweiTrailerPrefix != null && mp4Start != null &&
                MotionEnvelope.hasHonorHeader(bytes, mp4Start),
        )
    }

    private fun findSamsungPreview(bytes: ByteArray, from: Int, main: Int): IntRange? {
        val marker = indexOfBytes(bytes, SAMSUNG_AUTO_PLAY, from)
        if (marker < 0) return null
        val start = marker + SAMSUNG_AUTO_PLAY.size
        if (start >= main || !isValidFtypBoxAt(bytes, start)) return null
        val end = computeCleanIsoBmffEnd(bytes, start)
        if (end > main - SAMSUNG_MOTION_PHOTO_DATA.size || end - start <= 32) return null
        return start until end
    }

    /**
     * Locates Samsung One UI's full-resolution `MotionPhoto_Data` MP4 box after [searchFrom],
     * avoiding false matches on the shorter `MotionPhoto_AutoPlay` clip that precedes it.
     */
    private fun findSamsungMotionPhotoDataMp4Start(bytes: ByteArray, searchFrom: Int): Int? {
        val markerPos = indexOfBytes(bytes, SAMSUNG_MOTION_PHOTO_DATA, searchFrom.coerceAtLeast(0))
        if (markerPos < 0) return null
        val candidate = markerPos + SAMSUNG_MOTION_PHOTO_DATA.size
        return if (isValidFtypBoxAt(bytes, candidate)) candidate else null
    }

    /**
     * Uses XMP `Container:Directory` `Item:Length` or `GCamera:MicroVideoOffset` to jump directly
     * to the exact MP4 start when the MP4 sits at `fileSize - length`.
     */
    private fun findXmpGuidedMp4Start(
        bytes: ByteArray,
        eoiEnd: Int,
        xmpInfo: LivePhotoXmpCodec.LivePhotoXmpInfo,
    ): Int? {
        val candidates = listOfNotNull(
            xmpInfo.containerVideoLength,
            xmpInfo.microVideoOffset,
        )
        for (len in candidates) {
            if (len <= 32L || len >= bytes.size.toLong()) continue
            val start = (bytes.size.toLong() - len).toInt()
            if (start >= eoiEnd && isValidFtypBoxAt(bytes, start)) {
                return start
            }
        }
        return null
    }

    private fun isValidFtypBoxAt(bytes: ByteArray, offset: Int): Boolean {
        if (offset < 0 || offset + 16 > bytes.size) return false
        if (bytes[offset + 4] != FTYP_MAGIC[0] ||
            bytes[offset + 5] != FTYP_MAGIC[1] ||
            bytes[offset + 6] != FTYP_MAGIC[2] ||
            bytes[offset + 7] != FTYP_MAGIC[3]
        ) {
            return false
        }
        val boxSize = readUInt32BE(bytes, offset)
        if (boxSize !in 16L..128L || offset + boxSize > bytes.size) return false
        // HyperOS embeds a HEIC edit source after the JPEG/R gain map.
        return when (String(bytes, offset + 8, 4, Charsets.US_ASCII)) {
            "heic", "heix", "hevc", "hevx", "mif1", "msf1", "avif", "avis" -> false
            else -> true
        }
    }

    private fun hasSamsungSeftTail(bytes: ByteArray): Boolean {
        if (bytes.size < SAMSUNG_SEFT_MAGIC.size) return false
        return startsWith(bytes, bytes.size - SAMSUNG_SEFT_MAGIC.size, SAMSUNG_SEFT_MAGIC)
    }

    /**
     * Detects Huawei HarmonyOS (`873:504             LIVE_7217824        `) and Honor MagicOS
     * (`v2_f35              190:1000            LIVE_8165178        `) trailing metadata blocks,
     * returning the fixed-width prefix before `LIVE_<len>` so it can be cleanly rewritten on export.
     */
    private fun extractHuaweiHonorTrailerPrefix(bytes: ByteArray, mp4End: Int): String? {
        val tailLen = bytes.size - mp4End
        if (tailLen !in 20..120) return null
        val tailStr = String(bytes, mp4End, tailLen, Charsets.US_ASCII)
        val match = HUAWEI_LIVE_REGEX.find(tailStr) ?: return null
        return tailStr.substring(0, match.range.first)
    }

    fun buildHuaweiHonorTrailer(prefix: String, newMp4LengthBytes: Long): ByteArray {
        val liveField = "LIVE_$newMp4LengthBytes".padEnd(20, ' ')
        return (prefix + liveField).toByteArray(Charsets.US_ASCII)
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, start: Int): Int {
        if (needle.isEmpty() || start + needle.size > haystack.size) return -1
        val max = haystack.size - needle.size
        outer@ for (i in start..max) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    /**
     * Searches for an ISO BMFF `ftyp` box (`[4-byte big-endian size] 'f' 't' 'y' 'p'`)
     * starting at or after [searchFrom].
     */
    fun findMp4FtypStart(bytes: ByteArray, searchFrom: Int): Int? {
        val start = searchFrom.coerceAtLeast(0)
        var i = start + 4
        val limit = bytes.size - 8
        while (i <= limit) {
            if (bytes[i] == FTYP_MAGIC[0] &&
                bytes[i + 1] == FTYP_MAGIC[1] &&
                bytes[i + 2] == FTYP_MAGIC[2] &&
                bytes[i + 3] == FTYP_MAGIC[3]
            ) {
                if (isValidFtypBoxAt(bytes, i - 4)) {
                    return i - 4
                }
            }
            i++
        }
        return null
    }

    /**
     * Walks valid top-level ISO BMFF boxes from [mp4Start] to find the end of the standard MP4
     * container, excluding proprietary trailing metadata (such as ColorOS 17's post-mdat blob).
     */
    fun computeCleanIsoBmffEnd(bytes: ByteArray, mp4Start: Int, opVideoLength: Long? = null): Int {
        var pos = mp4Start.toLong()
        val total = bytes.size.toLong()
        while (pos + 8L <= total) {
            // Some ColorOS trailers start with a size and "common", which otherwise
            // looks like a valid comm box. Only stop at a verified top-level boundary.
            if (pos - mp4Start == opVideoLength && pos + 10 <= total &&
                startsWith(bytes, pos.toInt() + 4, "common".toByteArray()) &&
                startsWith(bytes, bytes.size - 8, "jxrs".toByteArray())
            ) break
            val size32 = readUInt32BE(bytes, pos.toInt())
            val typeOk = isValidAsciiFourCC(bytes, pos.toInt() + 4)
            if (!typeOk) break

            val boxSize = when {
                size32 == 1L && pos + 16L <= total -> readUInt64BE(bytes, pos.toInt() + 8)
                size32 == 0L -> total - pos
                size32 >= 8L -> size32
                else -> break
            }
            if (boxSize < 8L || pos + boxSize > total) break
            pos += boxSize
        }
        return pos.toInt()
    }

    /**
     * Injects or replaces the Standard XMP APP1 segment inside a JPEG byte array,
     * stripping any pre-existing Standard/Extended XMP APP1 segments cleanly.
     */
    fun injectOrReplaceXmp(jpegBytes: ByteArray, xmpXml: String): ByteArray {
        require(
            jpegBytes.size >= 4 &&
                (jpegBytes[0].toInt() and 0xFF) == 0xFF &&
                (jpegBytes[1].toInt() and 0xFF) == 0xD8
        ) { "Input is not a valid JPEG" }

        val xmlBytes = xmpXml.toByteArray(Charsets.UTF_8)
        val xmpPayloadLen = XMP_STANDARD_HEADER.size + xmlBytes.size
        require(xmpPayloadLen + 2 <= 0xFFFF) { "XMP packet exceeds single APP1 segment limit" }

        val out = ByteArrayOutputStream(jpegBytes.size + xmpPayloadLen + 16)
        // Write SOI
        out.write(0xFF)
        out.write(0xD8)

        var pos = 2
        var xmpInserted = false

        fun writeXmpSegment() {
            if (xmpInserted) return
            val segLen = xmpPayloadLen + 2
            out.write(0xFF)
            out.write(0xE1)
            out.write((segLen ushr 8) and 0xFF)
            out.write(segLen and 0xFF)
            out.write(XMP_STANDARD_HEADER)
            out.write(xmlBytes)
            xmpInserted = true
        }

        val extendedXmpPrefix = "http://ns.adobe.com/xmp/extension/\u0000".toByteArray(Charsets.US_ASCII)

        while (pos + 1 < jpegBytes.size) {
            if ((jpegBytes[pos].toInt() and 0xFF) != 0xFF) {
                writeXmpSegment()
                out.write(jpegBytes, pos, jpegBytes.size - pos)
                return out.toByteArray()
            }
            val markerStart = pos
            while (pos < jpegBytes.size && (jpegBytes[pos].toInt() and 0xFF) == 0xFF) {
                pos++
            }
            if (pos >= jpegBytes.size) break
            val marker = jpegBytes[pos].toInt() and 0xFF
            pos++

            if (marker == 0xDA || marker == 0xD9) {
                // Insert XMP right before SOS/EOI if not inserted yet
                writeXmpSegment()
                out.write(jpegBytes, markerStart, jpegBytes.size - markerStart)
                return out.toByteArray()
            }

            if (marker == 0x01 || marker in 0xD0..0xD7) {
                out.write(jpegBytes, markerStart, pos - markerStart)
                continue
            }

            if (pos + 2 > jpegBytes.size) {
                writeXmpSegment()
                out.write(jpegBytes, markerStart, jpegBytes.size - markerStart)
                return out.toByteArray()
            }

            val segLen = readUInt16BE(jpegBytes, pos)
            val segEnd = (pos + segLen).coerceAtMost(jpegBytes.size)

            val isExistingXmp = marker == 0xE1 && segLen > 2 && (
                startsWith(jpegBytes, pos + 2, XMP_STANDARD_HEADER) ||
                    startsWith(jpegBytes, pos + 2, extendedXmpPrefix)
                )

            if (isExistingXmp) {
                // Replace existing XMP in place (drop old standard/extended XMP)
                writeXmpSegment()
            } else {
                // Keep APP0 / EXIF APP1 / ICC / DQT / SOF etc.
                out.write(jpegBytes, markerStart, segEnd - markerStart)
                // Insert right after EXIF APP1 if we just wrote it
                if (!xmpInserted && marker == 0xE1) {
                    writeXmpSegment()
                }
            }
            pos = segEnd
        }

        writeXmpSegment()
        return out.toByteArray()
    }

    private fun isValidAsciiFourCC(bytes: ByteArray, offset: Int): Boolean {
        if (offset + 4 > bytes.size) return false
        for (i in 0 until 4) {
            val c = bytes[offset + i].toInt() and 0xFF
            if (c !in 0x20..0x7E) return false
        }
        return true
    }

    private fun startsWith(bytes: ByteArray, offset: Int, prefix: ByteArray): Boolean {
        if (offset + prefix.size > bytes.size) return false
        for (i in prefix.indices) {
            if (bytes[offset + i] != prefix[i]) return false
        }
        return true
    }

    private fun readUInt16BE(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }

    private fun readUInt32BE(bytes: ByteArray, offset: Int): Long {
        return ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)
    }

    private fun readUInt64BE(bytes: ByteArray, offset: Int): Long {
        var result = 0L
        for (i in 0 until 8) {
            result = (result shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return result
    }
}
