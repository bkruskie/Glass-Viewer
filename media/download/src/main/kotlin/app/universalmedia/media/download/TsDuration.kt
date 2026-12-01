package app.universalmedia.media.download

/**
 * Reads how long a saved stream (.ts) is, which Android's media tools often can't tell.
 * Looks at the presentation times of the first and last stretch of the file only, so it's
 * quick even for big files.
 */
object TsDuration {
    private const val PACKET = 188
    /** How much of the start and the end of the file to look at. */
    const val WINDOW = 2 * 1024 * 1024

    /**
     * [head] is the first bytes of the file and [tail] the last bytes (they may overlap for
     * small files). Returns the length in ms, or null when no timestamps were found.
     */
    fun fromEnds(head: ByteArray, tail: ByteArray): Long? {
        val first = timestamps(head).minOrNull() ?: return null
        val last = timestamps(tail).maxOrNull() ?: return null
        val ticks = last - first
        if (ticks <= 0) return null
        return ticks / 90 // 90 kHz clock
    }

    /** All PES presentation timestamps (video and audio) in a chunk of TS packets. */
    internal fun timestamps(data: ByteArray): List<Long> {
        val start = syncOffset(data) ?: return emptyList()
        val out = ArrayList<Long>()
        var i = start
        while (i + PACKET <= data.size) {
            if (data[i].toInt() != 0x47) {
                // Lost sync (a chunk can start mid-packet): find it again.
                val next = syncOffset(data, i + 1) ?: break
                i = next
                continue
            }
            val unitStart = data[i + 1].toInt() and 0x40 != 0
            val adaptation = (data[i + 3].toInt() shr 4) and 0x3
            if (unitStart && adaptation and 0x1 != 0) {
                var p = i + 4
                if (adaptation and 0x2 != 0) p += 1 + (data[p].toInt() and 0xFF)
                pts(data, p, i + PACKET)?.let(out::add)
            }
            i += PACKET
        }
        return out
    }

    private fun pts(d: ByteArray, p: Int, end: Int): Long? {
        if (p + 14 > end) return null
        if (d[p].toInt() != 0 || d[p + 1].toInt() != 0 || d[p + 2].toInt() != 1) return null
        val streamId = d[p + 3].toInt() and 0xFF
        val isAv = streamId in 0xC0..0xEF
        if (!isAv) return null
        val flags = (d[p + 7].toInt() and 0xFF) shr 6
        if (flags and 0x2 == 0) return null
        val b = p + 9
        return ((d[b].toLong() and 0x0E) shl 29) or
            ((d[b + 1].toLong() and 0xFF) shl 22) or
            ((d[b + 2].toLong() and 0xFE) shl 14) or
            ((d[b + 3].toLong() and 0xFF) shl 7) or
            ((d[b + 4].toLong() and 0xFE) shr 1)
    }

    /** First offset where packets line up (0x47 at three consecutive packet starts). */
    private fun syncOffset(d: ByteArray, from: Int = 0): Int? {
        var i = from
        while (i + 2 * PACKET < d.size) {
            if (d[i].toInt() == 0x47 && d[i + PACKET].toInt() == 0x47 && d[i + 2 * PACKET].toInt() == 0x47) return i
            i++
        }
        return null
    }
}
