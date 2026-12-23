package com.vrcframe.app.engine.livephoto

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Non-video bytes on either side of the encoded MP4. Offsets are rebuilt, never copied. */
internal data class MotionEnvelope(val prefix: ByteArray, val trailer: ByteArray) {
    companion object {
        private val honorHeader = "HiHonor_ExtInfo".toByteArray().copyOf(20)

        fun hasHonorHeader(bytes: ByteArray, start: Int): Boolean =
            start >= honorHeader.size && start <= bytes.size &&
                honorHeader.indices.all { bytes[start - honorHeader.size + it] == honorHeader[it] }

        fun build(
            source: JpegSegmentParser.ParsedJpegInfo,
            videoLength: Long,
            autoPlay: ByteArray? = null,
        ): MotionEnvelope {
            require(videoLength > 0)
            if (source.vendorFormat == JpegSegmentParser.LivePhotoVendorFormat.SAMSUNG_ONE_UI) {
                return samsung(videoLength, autoPlay)
            }
            val prefix = if (source.hasHonorExtInfo) honorHeader.copyOf() else byteArrayOf()
            val trailer = source.huaweiHonorTrailerPrefix?.let {
                JpegSegmentParser.buildHuaweiHonorTrailer(it, videoLength + prefix.size)
            } ?: byteArrayOf()
            return MotionEnvelope(prefix, trailer)
        }

        // SEF 107: each entry has a 4-byte type, LE key length, key, and payload.
        // The directory stores backward distances from SEFH and includes the entry headers.
        private fun samsung(videoLength: Long, autoPlay: ByteArray?): MotionEnvelope {
            val entries = mutableListOf<Pair<Int, ByteArray>>()
            fun header(type: Int, key: String) {
                val bytes = ByteBuffer.allocate(8 + key.length).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(type).putInt(key.length).put(key.toByteArray()).array()
                entries += type to bytes
            }
            if (autoPlay != null && autoPlay.isNotEmpty()) header(0x0a330000, "MotionPhoto_AutoPlay")
            header(0x0a300000, "MotionPhoto_Data")
            val prefixSize = entries.sumOf { it.second.size } + (autoPlay?.size ?: 0)
            require(videoLength <= Int.MAX_VALUE - prefixSize)
            val prefix = ByteBuffer.allocate(prefixSize)
            val directorySize = 12 + 12 * entries.size
            val footer = ByteBuffer.allocate(directorySize + 8).order(ByteOrder.LITTLE_ENDIAN)
                .put("SEFH".toByteArray()).putInt(107).putInt(entries.size)
            for ((type, bytes) in entries) {
                val distance = prefixSize - prefix.position() + videoLength.toInt()
                val main = type == 0x0a300000
                prefix.put(bytes)
                if (!main) prefix.put(checkNotNull(autoPlay))
                footer.putInt(type).putInt(distance)
                    .putInt(bytes.size + if (main) videoLength.toInt() else checkNotNull(autoPlay).size)
            }
            footer.putInt(directorySize).put("SEFT".toByteArray())
            return MotionEnvelope(prefix.array(), footer.array())
        }
    }
}
