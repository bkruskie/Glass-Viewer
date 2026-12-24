package app.universalmedia.media.playback

/** Random access to a file's bytes. */
internal interface ByteSource {
    val length: Long

    /** Fills [buffer] from [position]; returns how many bytes were read (0 at the end). */
    fun read(position: Long, buffer: ByteArray, count: Int = buffer.size): Int
}

/**
 * Places in a file where playback can start, found by walking the file's structure. For files that
 * were written without an index (typically streams saved piece by piece): players know how long
 * they are but refuse to skip in them. Only headers are read, so it is quick even on large files.
 */
internal class SeekIndex private constructor(
    val timesUs: LongArray,
    val positions: LongArray,
    val durationUs: Long,
) {
    /** Index of the last starting place at or before [timeUs]. */
    fun before(timeUs: Long): Int {
        val i = timesUs.binarySearch(timeUs)
        return if (i >= 0) i else (-i - 2).coerceAtLeast(0)
    }

    private class Builder {
        val times = ArrayList<Long>()
        val positions = ArrayList<Long>()
        fun add(timeUs: Long, position: Long) {
            // Times that jump back would send a skip to the wrong place.
            if (times.isEmpty() || timeUs > times.last()) { times += timeUs; positions += position }
        }
        fun build(endUs: Long): SeekIndex? =
            if (times.size < 2) null else SeekIndex(times.toLongArray(), positions.toLongArray(), maxOf(endUs, times.last()))
    }

    companion object {
        fun scan(source: ByteSource): SeekIndex? {
            val r = Reader(source)
            return try {
                when {
                    r.u32(0) == 0x1A45DFA3L -> matroska(r)
                    r.u32(4) == FTYP || r.u32(4) == STYP || r.u32(4) == MOOV -> fragmentedMp4(r)
                    r.u32(0) ushr 8 == 0x464C56L -> flv(r)
                    else -> null
                }
            } catch (e: IndexOutOfBoundsException) {
                null
            }
        }

        // ---- MP4 made of fragments (moof + mdat, repeated) ----

        private const val FTYP = 0x66747970L
        private const val STYP = 0x73747970L
        private const val MOOV = 0x6D6F6F76L
        private const val MOOF = 0x6D6F6F66L

        private class Track(val id: Long) { var timescale = 0L; var video = false; var defaultDuration = 0L; var defaultFlags = 0L }

        private inline fun Reader.boxes(from: Long, to: Long, each: (type: Long, body: Long, end: Long, start: Long) -> Boolean) {
            var at = from
            while (at + 8 <= to) {
                var size = u32(at)
                val type = u32(at + 4)
                var body = at + 8
                if (size == 1L) { size = u64(at + 8); body += 8 } else if (size == 0L) size = to - at
                if (size < body - at) return
                // A last piece cut short (an interrupted download) still counts up to where it ends.
                if (!each(type, body, minOf(at + size, to), at)) return
                at += size
            }
        }

        private fun fragmentedMp4(r: Reader): SeekIndex? {
            val tracks = HashMap<Long, Track>()
            val out = Builder()
            var main: Track? = null
            var endUs = 0L
            var pendingOther = -1L // a fragment of only sound just before: start there, so its sound isn't lost
            var usable = true
            r.boxes(0, r.length) { type, body, end, start ->
                if (type == MOOV) {
                    if (tracks.isEmpty()) {
                        readMoov(r, body, end, tracks)
                        main = tracks.values.firstOrNull { it.video } ?: tracks.values.firstOrNull()
                    }
                } else if (type == MOOF) {
                    val m = main
                    if (m == null || m.timescale <= 0) {
                        usable = false
                    } else {
                        var found = false
                        r.boxes(body, end) { t, b, e, _ ->
                            if (t == 0x74726166L && !found) { // traf
                                readTraf(r, b, e, m)?.let { f ->
                                    found = true
                                    val time = scale(f.start, m.timescale)
                                    if (f.time) { if (f.sync) out.add(time, if (pendingOther >= 0) pendingOther else start) } else usable = false
                                    endUs = maxOf(endUs, scale(f.start + f.duration, m.timescale))
                                }
                            }
                            true
                        }
                        if (found) pendingOther = -1 else if (pendingOther < 0) pendingOther = start
                    }
                }
                usable
            }
            return if (usable) out.build(endUs) else null
        }

        private fun scale(value: Long, timescale: Long): Long = value / timescale * 1_000_000 + value % timescale * 1_000_000 / timescale

        private fun readMoov(r: Reader, from: Long, to: Long, tracks: HashMap<Long, Track>) {
            fun track(id: Long) = tracks.getOrPut(id) { Track(id) }
            r.boxes(from, to) { type, body, end, _ ->
                when (type) {
                    0x7472616BL -> { // trak
                        var id = 0L
                        var timescale = 0L
                        var video = false
                        r.boxes(body, end) { t, b, e, _ ->
                            if (t == 0x746B6864L) id = r.u32(b + if (r.u8(b) == 1) 20 else 12) // tkhd
                            if (t == 0x6D646961L) r.boxes(b, e) { t2, b2, _, _ -> // mdia
                                if (t2 == 0x6D646864L) timescale = r.u32(b2 + if (r.u8(b2) == 1) 20 else 12) // mdhd
                                if (t2 == 0x68646C72L) video = r.u32(b2 + 8) == 0x76696465L // hdlr = vide
                                true
                            }
                            true
                        }
                        track(id).also { it.timescale = timescale; it.video = video }
                    }
                    0x6D766578L -> r.boxes(body, end) { t, b, _, _ -> // mvex
                        if (t == 0x74726578L) track(r.u32(b + 4)).also { it.defaultDuration = r.u32(b + 12); it.defaultFlags = r.u32(b + 20) } // trex
                        true
                    }
                }
                true
            }
        }

        private class Fragment(val start: Long, val time: Boolean, val duration: Long, val sync: Boolean)

        private fun readTraf(r: Reader, from: Long, to: Long, main: Track): Fragment? {
            var mine = false
            var defaultDuration = main.defaultDuration
            var defaultFlags = main.defaultFlags
            var start = -1L
            var duration = 0L
            var firstFlags = -1L
            r.boxes(from, to) { type, b, _, _ ->
                val flags = r.u32(b) and 0xFFFFFF
                when (type) {
                    0x74666864L -> { // tfhd
                        mine = r.u32(b + 4) == main.id
                        var at = b + 8
                        if (flags and 0x1L != 0L) at += 8
                        if (flags and 0x2L != 0L) at += 4
                        if (flags and 0x8L != 0L) { defaultDuration = r.u32(at); at += 4 }
                        if (flags and 0x10L != 0L) at += 4
                        if (flags and 0x20L != 0L) defaultFlags = r.u32(at)
                    }
                    0x74666474L -> if (mine) start = if (r.u8(b) == 1) r.u64(b + 4) else r.u32(b + 4) // tfdt
                    0x7472756EL -> if (mine) { // trun
                        val count = r.u32(b + 4)
                        var at = b + 8
                        if (flags and 0x1L != 0L) at += 4
                        val first = if (flags and 0x4L != 0L) r.u32(at).also { at += 4 } else -1L
                        val each = longArrayOf(0x100, 0x200, 0x400, 0x800).count { flags and it != 0L } * 4
                        if (firstFlags < 0) {
                            firstFlags = when {
                                first >= 0 -> first
                                flags and 0x400L != 0L && count > 0 ->
                                    r.u32(at + (if (flags and 0x100L != 0L) 4 else 0) + (if (flags and 0x200L != 0L) 4 else 0))
                                else -> defaultFlags
                            }
                        }
                        if (flags and 0x100L != 0L) {
                            for (i in 0 until count) duration += r.u32(at + i * each)
                        } else {
                            duration += defaultDuration * count
                        }
                    }
                }
                mine || type != 0x74666864L
            }
            if (!mine) return null
            return Fragment(start.coerceAtLeast(0), start >= 0, duration, firstFlags and 0x10000L == 0L || !main.video)
        }

        // ---- MKV / WebM without cues ----

        private const val SEGMENT = 0x18538067L
        private const val CLUSTER = 0x1F43B675L
        private const val INFO = 0x1549A966L
        private val inCluster = setOf(0xE7L, 0xA3L, 0xA0L, 0xA7L, 0xABL, 0xECL, 0xBFL, 0x5854L)

        private class Element(val id: Long, val body: Long, val size: Long) { val end get() = body + size }

        private fun Reader.element(at: Long): Element {
            val idLength = Integer.numberOfLeadingZeros(u8(at)) - 23
            if (idLength !in 1..4) throw IndexOutOfBoundsException()
            val id = uint(at, idLength)
            val sizeAt = at + idLength
            val sizeLength = Integer.numberOfLeadingZeros(u8(sizeAt)) - 23
            if (sizeLength !in 1..8) throw IndexOutOfBoundsException()
            val mask = (1L shl (7 * sizeLength)) - 1
            val size = uint(sizeAt, sizeLength) and mask
            return Element(id, sizeAt + sizeLength, if (size == mask) -1 else size)
        }

        private fun matroska(r: Reader): SeekIndex? {
            val out = Builder()
            var scaleNs = 1_000_000L
            var last = 0L
            var at = r.element(0).end
            val segment = r.element(at)
            if (segment.id != SEGMENT) return null
            at = segment.body
            try {
                while (at < r.length) {
                    val e = r.element(at)
                    if (e.id == INFO) {
                        var a = e.body
                        while (a < e.end) { val c = r.element(a); if (c.id == 0x2AD7B1L) scaleNs = r.uint(c.body, c.size.toInt()); a = c.end }
                    }
                    if (e.id != CLUSTER) {
                        if (e.size < 0) break
                        at = e.end
                        continue
                    }
                    val start = at
                    var a = e.body
                    var time = -1L
                    // With a known size only the time is needed; otherwise walk to the next cluster.
                    while (a < r.length && (e.size < 0 || (time < 0 && a < e.end))) {
                        val c = r.element(a)
                        if (c.id !in inCluster || c.size < 0) break
                        if (c.id == 0xE7L) time = r.uint(c.body, c.size.toInt())
                        a = c.end
                    }
                    if (time >= 0) { last = time * scaleNs / 1000; out.add(last, start) }
                    at = if (e.size >= 0) e.end else a
                    if (at <= start) break
                }
            } catch (e: IndexOutOfBoundsException) {
                // The file stops mid-piece; what was found up to there is good.
            }
            val spacing = if (out.times.size > 1) (out.times.last() - out.times.first()) / (out.times.size - 1) else 0
            return out.build(last + spacing)
        }

        // ---- FLV without a keyframe list ----

        private fun flv(r: Reader): SeekIndex? {
            val out = Builder()
            val hasVideo = r.u8(4) and 1 != 0
            var at = r.u32(5) + 4
            var last = 0L
            while (at + 12 <= r.length) {
                val type = r.u8(at) and 0x1F
                val size = r.uint(at + 1, 3)
                last = (r.uint(at + 4, 3) or (r.u8(at + 7).toLong() shl 24)) * 1000
                val key = if (hasVideo) type == 9 && size > 1 && r.u8(at + 11) shr 4 == 1 &&
                    !(r.u8(at + 11) and 0xF == 7 && r.u8(at + 12) == 0) else type == 8
                if (key) out.add(last, at)
                at += 11 + size + 4
            }
            return out.build(last)
        }
    }

    /** Big-endian numbers with a small read-ahead buffer. */
    private class Reader(private val source: ByteSource) {
        val length = source.length
        private val buffer = ByteArray(16 * 1024)
        private var start = 0L
        private var count = 0

        fun u8(at: Long): Int {
            if (at < start || at >= start + count) {
                if (at < 0 || at >= length) throw IndexOutOfBoundsException()
                start = at
                count = source.read(at, buffer).coerceAtLeast(0)
                if (count == 0) throw IndexOutOfBoundsException()
            }
            return buffer[(at - start).toInt()].toInt() and 0xFF
        }

        fun uint(at: Long, bytes: Int): Long {
            var v = 0L
            for (i in 0 until bytes) v = (v shl 8) or u8(at + i).toLong()
            return v
        }
        fun u32(at: Long): Long = uint(at, 4)
        fun u64(at: Long): Long = uint(at, 8)
    }
}
