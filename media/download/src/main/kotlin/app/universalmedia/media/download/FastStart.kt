package app.universalmedia.media.download

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Moves an MP4's index (the `moov` box) in front of the video data (`mdat`), like
 * qt-faststart. Phones' muxers write the index last; TVs and other network players
 * (Roku Media Player especially) then have to fetch the end of the file before they
 * can start, and often stall. With the index first they play straight away.
 *
 * Chunk offsets inside the index (`stco` / `co64`) are shifted by the index's size.
 */
object FastStart {

    private class Box(val type: String, val offset: Long, val size: Long)

    /**
     * Writes a fast-start copy of [input] to [output]. Returns false (and writes nothing)
     * when [input] is already fast-start, isn't an MP4, or can't be safely rewritten.
     */
    fun process(input: File, output: File): Boolean =
        RandomAccessFile(input, "r").use { raf -> process(raf.channel, output) }

    /** True when the file's index already comes before its data (or it isn't an MP4 we can fix). */
    fun isFastStart(channel: FileChannel): Boolean {
        val boxes = topLevelBoxes(channel) ?: return true
        val moov = boxes.firstOrNull { it.type == "moov" } ?: return true
        val firstMdat = boxes.firstOrNull { it.type == "mdat" } ?: return true
        return moov.offset < firstMdat.offset
    }

    fun process(channel: FileChannel, output: File): Boolean {
        val boxes = topLevelBoxes(channel) ?: return false
        val moov = boxes.firstOrNull { it.type == "moov" } ?: return false
        val firstMdat = boxes.firstOrNull { it.type == "mdat" } ?: return false
        if (moov.offset < firstMdat.offset) return false // already fast-start
        if (moov.size > 256L * 1024 * 1024) return false

        val moovBuf = ByteBuffer.allocate(moov.size.toInt())
        readFully(channel, moov.offset, moovBuf)
        val moovBytes = moovBuf.array()
        if (!shiftOffsets(ByteBuffer.wrap(moovBytes), 8, moovBytes.size, moov.size)) return false

        output.outputStream().buffered(1 shl 20).use { out ->
            val buffer = ByteBuffer.allocate(1 shl 20)
            fun copy(box: Box) {
                var pos = box.offset
                var left = box.size
                while (left > 0) {
                    buffer.clear()
                    buffer.limit(minOf(buffer.capacity().toLong(), left).toInt())
                    val n = channel.read(buffer, pos)
                    if (n <= 0) throw java.io.EOFException("Truncated MP4")
                    out.write(buffer.array(), 0, n)
                    pos += n
                    left -= n
                }
            }
            var moovWritten = false
            for (box in boxes) {
                if (box === moov) continue
                if (box === firstMdat && !moovWritten) {
                    out.write(moovBytes)
                    moovWritten = true
                }
                copy(box)
            }
        }
        return true
    }

    private fun readFully(channel: FileChannel, position: Long, buf: ByteBuffer) {
        var pos = position
        while (buf.hasRemaining()) {
            val n = channel.read(buf, pos)
            if (n <= 0) throw java.io.EOFException("Truncated MP4")
            pos += n
        }
    }

    private fun topLevelBoxes(channel: FileChannel): List<Box>? {
        val length = channel.size()
        val list = mutableListOf<Box>()
        var pos = 0L
        val header = ByteBuffer.allocate(16)
        while (pos + 8 <= length) {
            header.clear()
            header.limit(if (pos + 16 <= length) 16 else 8)
            readFully(channel, pos, header)
            var size = header.getInt(0).toLong() and 0xFFFFFFFFL
            val type = String(ByteArray(4) { header.get(4 + it) }, Charsets.ISO_8859_1)
            if (size == 1L) {
                if (header.limit() < 16) return null
                size = header.getLong(8)
            } else if (size == 0L) {
                size = length - pos
            }
            if (size < 8 || pos + size > length) return null
            list += Box(type, pos, size)
            pos += size
        }
        return list.takeIf { pos == length && it.isNotEmpty() }
    }

    private val containers = setOf("moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "mvex", "udta")

    /** Adds [shift] to every chunk offset inside buf[start, end). False on overflow or bad data. */
    private fun shiftOffsets(buf: ByteBuffer, start: Int, end: Int, shift: Long): Boolean {
        var pos = start
        while (pos + 8 <= end) {
            var size = buf.getInt(pos).toLong() and 0xFFFFFFFFL
            val type = String(ByteArray(4) { buf.get(pos + 4 + it) }, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) {
                size = buf.getLong(pos + 8)
                header = 16
            } else if (size == 0L) {
                size = (end - pos).toLong()
            }
            if (size < header || pos + size > end) return false
            val boxEnd = (pos + size).toInt()
            when (type) {
                in containers -> if (!shiftOffsets(buf, pos + header, boxEnd, shift)) return false
                "stco" -> {
                    val count = buf.getInt(pos + header + 4)
                    var p = pos + header + 8
                    repeat(count) {
                        if (p + 4 > boxEnd) return false
                        val value = (buf.getInt(p).toLong() and 0xFFFFFFFFL) + shift
                        if (value > 0xFFFFFFFFL) return false // would need co64; leave the file as it was
                        buf.putInt(p, value.toInt())
                        p += 4
                    }
                }
                "co64" -> {
                    val count = buf.getInt(pos + header + 4)
                    var p = pos + header + 8
                    repeat(count) {
                        if (p + 8 > boxEnd) return false
                        buf.putLong(p, buf.getLong(p) + shift)
                        p += 8
                    }
                }
            }
            pos = boxEnd
        }
        return true
    }
}
