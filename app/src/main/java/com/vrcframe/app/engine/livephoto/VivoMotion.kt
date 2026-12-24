package com.vrcframe.app.engine.livephoto

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** OriginOS 7 stores two UUID boxes inside the declared MP4 and sometimes a second
 * camera payload between the JPEG and ftyp. Never search for UUID strings in mdat. */
internal object VivoMotion {
    private const val LIMIT = 4 * 1024 * 1024

    fun read(bytes: ByteArray, primary: Int, start: Int, end: Int): MotionEnvelope? {
        val data = ByteBuffer.wrap(bytes)
        var pos = start
        var first = -1
        while (pos <= end - 8) {
            val size = if (data.getInt(pos) == 1) {
                if (end - pos < 16) return null
                val extended = data.getLong(pos + 8)
                if (extended !in 16L..(end - pos).toLong()) return null
                extended.toInt()
            } else data.getInt(pos)
            if (size !in 8..(end - pos)) return null
            if (size >= 24 && String(bytes, pos + 4, 4) == "uuid") {
                when (String(bytes, pos + 8, 16)) {
                    "vivoMediaEStream" -> first = pos
                    "vivoMediaExtInfo" -> if (first >= start && pos + size == end && end - first <= LIMIT) {
                        val gap = start - primary
                        val prefix = if (gap in 23..LIMIT &&
                            String(bytes, primary + 3, 10) == "streamdata" &&
                            String(bytes, start - 11, 11) == "cameralbum!") {
                            bytes.copyOfRange(primary, start)
                        } else byteArrayOf()
                        return MotionEnvelope(prefix, bytes.copyOfRange(first, end))
                    }
                }
            }
            pos += size
        }
        return null
    }

    private data class Box(val pos: Int, val size: Int, val type: String) {
        val end get() = pos + size
    }

    private class Movie(file: RandomAccessFile) {
        val offset: Long
        val data: ByteBuffer
        val root: Box
        val header: Box
        val scale: Int

        init {
            file.seek(0)
            while (true) {
                val start = file.filePointer
                var length = file.readInt().toLong() and 0xffffffffL
                val type = file.readInt()
                if (length == 1L) length = file.readLong()
                require(length in 8..(file.length() - start))
                if (type == 0x6d6f6f76) {
                    require(length <= LIMIT && file.filePointer == start + 8)
                    offset = start
                    file.seek(start)
                    data = ByteBuffer.wrap(ByteArray(length.toInt()).also { file.readFully(it) })
                    break
                }
                file.seek(start + length)
            }
            root = Box(0, data.capacity(), "moov")
            header = child(root, "mvhd")
            scale = data.getInt(header.pos + if (data.get(header.pos + 8).toInt() == 1) 28 else 20)
            require(scale > 0)
        }

        fun children(box: Box) = sequence {
            var p = box.pos + 8
            while (p <= box.end - 8) {
                val size = data.getInt(p)
                require(size in 8..(box.end - p))
                yield(Box(p, size, String(data.array(), p + 4, 4)))
                p += size
            }
            require(p == box.end)
        }

        fun child(box: Box, type: String) = children(box).first { it.type == type }
        fun table(track: Box) = child(child(child(track, "mdia"), "minf"), "stbl")
        fun metadata() = children(root).firstOrNull {
            if (it.type != "trak") return@firstOrNull false
            val entry = child(table(it), "stsd")
            val signature = "mettapplication/livePhoto-meta"
            entry.size >= 20 + signature.length &&
                String(data.array(), entry.pos + 20, signature.length) == signature
        }
    }

    // Media3 drops mett. Restore only the observed unfragmented, version-0 OriginOS
    // layout. Copy metadata chunks, never the original video or its file offsets.
    fun restoreMetadata(source: File, encoded: File): Boolean {
        val sourceMovie = RandomAccessFile(source, "r").use { Movie(it) }
        val track = sourceMovie.metadata() ?: return false
        val target = RandomAccessFile(encoded, "r").use { Movie(it) }
        if (target.metadata() != null) return false
        val data = sourceMovie.data
        val table = sourceMovie.table(track)
        val offsets = sourceMovie.child(table, "co64")
        val sizes = sourceMovie.child(table, "stsz")
        val chunks = sourceMovie.child(table, "stsc")
        val count = data.getInt(offsets.pos + 12)
        require(count in 1..4096 && offsets.size == 16 + 8 * count)
        require(chunks.size == 16 + 12 * count && data.getInt(chunks.pos + 12) == count)
        require(data.getInt(sizes.pos + 12) == 0)
        val samples = data.getInt(sizes.pos + 16)
        require(samples in 1..65536 && sizes.size == 20 + 4 * samples)
        val payload = ByteArrayOutputStream()
        var sample = 0
        RandomAccessFile(source, "r").use { input ->
            repeat(count) { i ->
                val row = chunks.pos + 16 + 12 * i
                require(data.getInt(row) == i + 1)
                val n = data.getInt(row + 4)
                require(n in 1..(samples - sample))
                val field = offsets.pos + 16 + 8 * i
                input.seek(data.getLong(field))
                data.putLong(field, encoded.length() + 8 + payload.size())
                repeat(n) {
                    val length = data.getInt(sizes.pos + 20 + 4 * sample++)
                    require(length in 1..(LIMIT - payload.size()))
                    payload.write(ByteArray(length).also { input.readFully(it) })
                }
            }
        }
        require(sample == samples)
        fun rescale(field: Int) {
            val duration = data.getInt(field).toLong() and 0xffffffffL
            data.putInt(field, ((duration * target.scale + sourceMovie.scale / 2) / sourceMovie.scale).toInt())
        }
        val tkhd = sourceMovie.child(track, "tkhd")
        require(tkhd.size >= 32 && data.get(tkhd.pos + 8).toInt() == 0)
        val idField = target.header.end - 4
        // Some muxers use 0xffffffff as the next-track-id sentinel.
        val maxId = target.children(target.root).filter { it.type == "trak" }.maxOf {
            val header = target.child(it, "tkhd")
            val field = if (target.data.get(header.pos + 8).toInt() == 1) 28 else 20
            target.data.getInt(header.pos + field)
        }
        require(maxId in 1 until Int.MAX_VALUE - 1)
        val id = maxId + 1
        data.putInt(tkhd.pos + 20, id)
        target.data.putInt(idField, id + 1)
        rescale(tkhd.pos + 28)
        sourceMovie.children(track).firstOrNull { it.type == "edts" }?.let {
            val edits = sourceMovie.child(it, "elst")
            val n = data.getInt(edits.pos + 12)
            require(n in 1..64 && edits.size == 16 + 12 * n)
            repeat(n) { rescale(edits.pos + 16 + it * 12) }
        }
        // Leave existing media at its original offsets even for fast-start files.
        RandomAccessFile(encoded, "rw").use { out ->
            out.seek(out.length())
            out.writeInt(8 + payload.size())
            out.writeBytes("mdat")
            out.write(payload.toByteArray())
            target.data.putInt(0, target.root.size + track.size)
            out.write(target.data.array())
            out.write(data.array(), track.pos, track.size)
            out.seek(target.offset + 4)
            out.writeBytes("free")
        }
        return true
    }
}
