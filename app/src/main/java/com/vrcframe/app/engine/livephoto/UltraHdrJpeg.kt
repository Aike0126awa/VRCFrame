package com.vrcframe.app.engine.livephoto

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A JPEG/R auxiliary image. MPF offsets are relative to the TIFF byte order marker. */
internal class UltraHdrJpeg private constructor(val jpeg: ByteArray, private val iso: ByteArray) {
    companion object {
        private const val MPF_SIZE = 90
        private const val MAX_MAP_BYTES = 32 * 1024 * 1024
        private const val ISO = "urn:iso:std:iso:ts:21496:-1\u0000"
        private const val XMP = "http://ns.adobe.com/xap/1.0/\u0000"

        private fun ByteArray.matches(at: Int, text: String) =
            at >= 0 && at <= size - text.length && text.indices.all { (this[at + it].toInt() and 255) == text[it].code }

        /** Read only JPEG headers and the indexed secondary image. Never buffer the appended video. */
        fun read(input: InputStream): UltraHdrJpeg? {
            val stream = DataInputStream(input.buffered())
            if (stream.readUnsignedShort() != 0xffd8) return null
            var pos = 2
            var start = 0L
            var length = 0
            var iso = byteArrayOf()
            while (pos < 4 * 1024 * 1024) {
                val marker = stream.readUnsignedShort()
                if (marker == 0xffda || marker == 0xffd9) {
                    pos += 2
                    break
                }
                if (marker !in 0xff01..0xfffe) return null
                val size = stream.readUnsignedShort()
                if (size < 2) return null
                if (marker == 0xffe2) {
                    val data = ByteArray(size - 2)
                    stream.readFully(data)
                    if (data.matches(0, ISO)) iso = data
                    if (data.matches(0, "MPF\u0000") && data.size >= 14) {
                        val order = when {
                            data.matches(4, "MM") -> ByteOrder.BIG_ENDIAN
                            data.matches(4, "II") -> ByteOrder.LITTLE_ENDIAN
                            else -> return null
                        }
                        val tiff = ByteBuffer.wrap(data).order(order)
                        val ifd = tiff.getInt(8)
                        if (ifd !in 8..data.size - 6) return null
                        val count = tiff.getShort(4 + ifd).toInt() and 0xffff
                        for (i in 0 until count) {
                            val tag = 6 + ifd + i * 12
                            if (tag + 12 > data.size) return null
                            if (tiff.getShort(tag).toInt() and 0xffff != 0xb002) continue
                            val table = tiff.getInt(tag + 8)
                            if (tiff.getInt(tag + 4) < 32 || table !in 0..data.size - 36) return null
                            length = tiff.getInt(table + 24)
                            start = pos + 8L + tiff.getInt(table + 28)
                        }
                    }
                } else if (!skipFully(stream, size - 2)) return null
                pos += size + 2
            }
            if (length !in 4..MAX_MAP_BYTES || start !in pos.toLong()..268435456L) return null
            if (!skipFully(stream, start.toInt() - pos)) return null
            val map = ByteArray(length)
            stream.readFully(map)
            if (!map.matches(0, "\u00ff\u00d8")) return null
            // Do not treat a second camera view, thumbnail or MP4 as a gain map.
            val candidate = UltraHdrJpeg(map, iso)
            return candidate.takeIf { it.metadata().isNotEmpty() }
        }

        private fun skipFully(stream: DataInputStream, size: Int): Boolean {
            var left = size
            while (left > 0) {
                val n = stream.skipBytes(left)
                if (n == 0) {
                    if (stream.read() < 0) return false
                    left--
                } else left -= n
            }
            return true
        }
    }

    // Preserve the camera's gain curve, ISO 21496-1 parameters and OplusScale, but not
    // obsolete auxiliary MPF offsets or EXIF thumbnails of the unframed photo.
    private fun metadata(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var pos = 2
        while (pos + 4 <= jpeg.size && jpeg[pos].toInt() == -1) {
            val marker = jpeg[pos + 1].toInt() and 255
            if (marker !in 0xe0..0xef) break
            val size = (jpeg[pos + 2].toInt() and 255) * 256 + (jpeg[pos + 3].toInt() and 255)
            if (size < 2 || pos + size + 2 > jpeg.size) return byteArrayOf()
            val hdrXmp = marker == 0xe1 && jpeg.matches(pos + 4, XMP) &&
                String(jpeg, pos + 4, size - 2, Charsets.UTF_8).contains("http://ns.adobe.com/hdr-gain-map/")
            if (hdrXmp || (marker == 0xe2 && jpeg.matches(pos + 4, ISO))) {
                out.write(jpeg, pos, size + 2)
            }
            pos += size + 2
        }
        return out.toByteArray()
    }

    fun withPixels(encoded: ByteArray): UltraHdrJpeg {
        val meta = metadata()
        require(meta.isNotEmpty() && encoded.size >= 4)
        val out = ByteArray(encoded.size + meta.size)
        encoded.copyInto(out, endIndex = 2)
        meta.copyInto(out, 2)
        encoded.copyInto(out, 2 + meta.size, 2)
        return UltraHdrJpeg(out, iso)
    }

    /** Call last, after EXIF and XMP edits. Both sizes and the relative offset must be final. */
    fun attach(primary: ByteArray): ByteArray {
        var insertion = 2
        while (insertion + 4 <= primary.size && primary[insertion].toInt() == -1 &&
            (primary[insertion + 1].toInt() and 255) in 0xe0..0xef
        ) {
            val length = (primary[insertion + 2].toInt() and 255) * 256 + (primary[insertion + 3].toInt() and 255)
            require(length >= 2 && insertion + length + 2 <= primary.size)
            insertion += 2 + length
        }
        val primarySize = primary.size + MPF_SIZE + if (iso.isEmpty()) 0 else iso.size + 4
        val out = ByteBuffer.allocate(primarySize + jpeg.size).order(ByteOrder.BIG_ENDIAN)
        out.put(primary, 0, insertion)
        if (iso.isNotEmpty()) out.putShort(0xffe2.toShort()).putShort((iso.size + 2).toShort()).put(iso)
        val tiff = out.position() + 8
        out.putShort(0xffe2.toShort()).putShort((MPF_SIZE - 2).toShort()).putInt(0x4d504600)
        out.putInt(0x4d4d002a).putInt(8).putShort(3)
        out.putInt(0xb0000007.toInt()).putInt(4).putInt(0x30313030)
        out.putInt(0xb0010004.toInt()).putInt(1).putInt(2)
        out.putInt(0xb0020007.toInt()).putInt(32).putInt(50).putInt(0)
        out.putInt(0x030000).putInt(primarySize).putLong(0)
        out.putInt(0).putInt(jpeg.size).putInt(primarySize - tiff).putInt(0)
        out.put(primary, insertion, primary.size - insertion)
        check(out.position() == primarySize)
        return out.put(jpeg).array()
    }
}
