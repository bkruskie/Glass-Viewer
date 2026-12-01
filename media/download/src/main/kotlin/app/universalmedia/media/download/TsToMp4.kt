package app.universalmedia.media.download

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Re-packages an MPEG-TS file (what HLS downloads are) as MP4, in plain Kotlin:
 * no phone video tools, so it can't crash on unusual files the way they can.
 * Video and sound are copied as they are (H.264 + AAC), so quality is identical.
 *
 * Two passes over the input: the first learns every frame's size and timing, the
 * second writes them. The MP4 index comes first, so TVs start playing right away.
 */
object TsToMp4 {

    class UnsupportedFormatException(message: String) : IOException(message)

    private const val PACKET = 188
    private const val VIDEO_TIMESCALE = 90_000L

    // ---- Elementary samples -------------------------------------------------------------

    private class Sample(val size: Int, val dts: Long, val pts: Long, val sync: Boolean)

    /** Which track each written sample belongs to, in file order (1 = video, 0 = audio). */
    private class Order { val marks = ByteArrayOutputStream(1 shl 16) }

    private class VideoTrack {
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        val samples = ArrayList<Sample>()
    }

    private class AudioTrack {
        var profile = 1 // AAC LC (audio object type - 1)
        var sampleRateIndex = 4
        var channels = 2
        var firstPts: Long? = null
        val sizes = ArrayList<Int>()
    }

    private val sampleRates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    // ---- Public entry -------------------------------------------------------------------

    /**
     * @param open opens the .ts from the start (called twice).
     * @param totalBytes for progress; 0 if unknown.
     */
    /** What the converted file contains (so nobody has to open the original with the phone's tools to check). */
    data class Info(val hasAudio: Boolean, val durationMs: Long)

    fun convert(open: () -> InputStream, totalBytes: Long, output: File, onProgress: (Int) -> Unit = {}): Info {
        val video = VideoTrack()
        val audio = AudioTrack()
        val order = Order()
        // Pass 1: learn sizes, timing and the order samples come in (kept, so sound and picture stay interleaved).
        open().use { input ->
            demux(input, totalBytes, { onProgress(it * 45 / 100) }, video, audio, null, order)
        }
        if (video.samples.isEmpty()) throw UnsupportedFormatException("no H.264 video found (other video formats aren't supported yet)")
        val sps = video.sps ?: throw UnsupportedFormatException("the video has no SPS header")
        val pps = video.pps ?: throw UnsupportedFormatException("the video has no PPS header")

        val dataSize = video.samples.sumOf { it.size.toLong() } + audio.sizes.sumOf { it.toLong() }
        val ftyp = ftyp()
        // Offsets depend on the index's size, which doesn't depend on the offsets: build once to measure.
        val large = ftyp.size + 400_000L + video.samples.size * 40L + audio.sizes.size * 16L + dataSize > 0xFFFF_FFFFL
        val mdatHeader = if (dataSize + 8 > 0xFFFF_FFFFL) 16 else 8
        val marks = order.marks.toByteArray()
        val probe = moov(video, sps, pps, audio, 0, large, marks)
        val dataStart = ftyp.size.toLong() + probe.size + mdatHeader
        val moov = moov(video, sps, pps, audio, dataStart, large, marks)

        output.outputStream().buffered(1 shl 20).use { out ->
            out.write(ftyp)
            out.write(moov)
            DataOutputStream(out).apply {
                if (mdatHeader == 16) {
                    writeInt(1); writeBytes("mdat"); writeLong(dataSize + 16)
                } else {
                    writeInt((dataSize + 8).toInt()); writeBytes("mdat")
                }
            }
            // Pass 2: write the frames in the same order the index lists them.
            open().use { input ->
                val written = demux(input, totalBytes, { onProgress(45 + it * 55 / 100) }, VideoTrack(), AudioTrack(), Writer(out), null)
                if (written != dataSize) throw IOException("the file changed while converting")
            }
        }
        onProgress(100)
        val v = video.samples
        val durationMs = (v.last().dts - v.first().dts) * 1000 / VIDEO_TIMESCALE
        return Info(hasAudio = audio.sizes.isNotEmpty(), durationMs = durationMs)
    }

    /** Pass 2: writes each sample straight to the output, in the same order as pass 1 saw them. */
    private class Writer(val out: OutputStream) {
        var written = 0L
        fun write(bytes: ByteArray, off: Int, len: Int) {
            out.write(bytes, off, len)
            written += len
        }
        fun finish(): Long = written
    }

    // ---- MPEG-TS demuxing ---------------------------------------------------------------

    private class Pes {
        val data = ByteArrayOutputStream(256 * 1024)
        var pts = -1L
        var dts = -1L
        var started = false
    }

    /** Returns bytes written (pass 2) or 0. */
    private fun demux(
        raw: InputStream,
        totalBytes: Long,
        progress: (Int) -> Unit,
        video: VideoTrack,
        audio: AudioTrack,
        writer: Writer?,
        order: Order?,
    ): Long {
        val input = BufferedInputStream(raw, 1 shl 20)
        val packet = ByteArray(PACKET)
        var pmtPid = -1
        var videoPid = -1
        var audioPid = -1
        var unsupportedVideo: String? = null
        val pes = HashMap<Int, Pes>()
        val audioCarry = ByteArrayOutputStream()
        var read = 0L
        var lastPct = -1
        var videoUnwrap = Unwrap()
        var audioUnwrap = Unwrap()

        fun flushVideo(p: Pes) {
            if (!p.started || p.data.size() == 0) return
            val pts = videoUnwrap.next(p.pts)
            val dts = if (p.dts >= 0) videoUnwrap.peer(p.dts) else pts
            if (addVideoAccessUnit(p.data.toByteArray(), dts, pts, video, writer)) order?.marks?.write(1)
            p.data.reset()
        }

        fun flushAudio(p: Pes) {
            if (!p.started || p.data.size() == 0) return
            if (audio.firstPts == null && p.pts >= 0) audio.firstPts = audioUnwrap.next(p.pts)
            audioCarry.write(p.data.toByteArray())
            p.data.reset()
            val buf = audioCarry.toByteArray()
            val used = addAdtsFrames(buf, audio, writer, order)
            audioCarry.reset()
            if (used < buf.size) audioCarry.write(buf, used, buf.size - used)
        }

        while (true) {
            if (!readPacket(input, packet)) break
            read += PACKET
            if (totalBytes > 0) {
                val pct = (read * 100 / totalBytes).toInt().coerceIn(0, 100)
                if (pct != lastPct) { lastPct = pct; progress(pct) }
            }
            val unitStart = packet[1].toInt() and 0x40 != 0
            val pid = ((packet[1].toInt() and 0x1F) shl 8) or (packet[2].toInt() and 0xFF)
            val afc = (packet[3].toInt() shr 4) and 0x3
            var offset = 4
            if (afc == 2 || afc == 0) continue // no payload
            if (afc == 3) offset += 1 + (packet[4].toInt() and 0xFF)
            if (offset >= PACKET) continue

            when (pid) {
                0 -> if (unitStart) {
                    // PAT: first program's PMT.
                    val p = offset + 1 + (packet[offset].toInt() and 0xFF)
                    val sectionLength = ((packet[p + 1].toInt() and 0x0F) shl 8) or (packet[p + 2].toInt() and 0xFF)
                    var i = p + 8
                    val end = minOf(p + 3 + sectionLength - 4, PACKET)
                    while (i + 4 <= end) {
                        val program = ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
                        val mapPid = ((packet[i + 2].toInt() and 0x1F) shl 8) or (packet[i + 3].toInt() and 0xFF)
                        if (program != 0) { pmtPid = mapPid; break }
                        i += 4
                    }
                }
                pmtPid -> if (unitStart && videoPid < 0) {
                    val p = offset + 1 + (packet[offset].toInt() and 0xFF)
                    val sectionLength = ((packet[p + 1].toInt() and 0x0F) shl 8) or (packet[p + 2].toInt() and 0xFF)
                    val programInfo = ((packet[p + 10].toInt() and 0x0F) shl 8) or (packet[p + 11].toInt() and 0xFF)
                    var i = p + 12 + programInfo
                    val end = minOf(p + 3 + sectionLength - 4, PACKET)
                    while (i + 5 <= end) {
                        val type = packet[i].toInt() and 0xFF
                        val esPid = ((packet[i + 1].toInt() and 0x1F) shl 8) or (packet[i + 2].toInt() and 0xFF)
                        val infoLen = ((packet[i + 3].toInt() and 0x0F) shl 8) or (packet[i + 4].toInt() and 0xFF)
                        when (type) {
                            0x1B -> if (videoPid < 0) videoPid = esPid
                            0x24 -> unsupportedVideo = "H.265 (HEVC)"
                            0x0F -> if (audioPid < 0) audioPid = esPid
                        }
                        i += 5 + infoLen
                    }
                    if (videoPid < 0 && unsupportedVideo != null) {
                        throw UnsupportedFormatException("its video is $unsupportedVideo, which this converter can't do yet")
                    }
                }
                videoPid, audioPid -> {
                    val p = pes.getOrPut(pid) { Pes() }
                    var payload = offset
                    if (unitStart) {
                        if (pid == videoPid) flushVideo(p) else flushAudio(p)
                        // PES header
                        if (packet[payload].toInt() != 0 || packet[payload + 1].toInt() != 0 || packet[payload + 2].toInt() != 1) continue
                        val flags = packet[payload + 7].toInt() and 0xFF
                        val headerLen = packet[payload + 8].toInt() and 0xFF
                        p.pts = if (flags and 0x80 != 0) timestamp(packet, payload + 9) else -1
                        p.dts = if (flags and 0x40 != 0) timestamp(packet, payload + 14) else -1
                        p.started = true
                        payload += 9 + headerLen
                    }
                    if (p.started && payload < PACKET) p.data.write(packet, payload, PACKET - payload)
                }
            }
        }
        pes[videoPid]?.let { flushVideo(it) }
        pes[audioPid]?.let { flushAudio(it) }
        return writer?.finish() ?: 0L
    }

    /** Reads one 188-byte packet, re-syncing on 0x47 if the stream is misaligned. False at the end. */
    private fun readPacket(input: InputStream, packet: ByteArray): Boolean {
        var n = 0
        while (n < PACKET) {
            val r = input.read(packet, n, PACKET - n)
            if (r < 0) return false
            n += r
        }
        if (packet[0] == 0x47.toByte()) return true
        // Resync: drop bytes until a sync byte.
        var shift = 1
        while (shift < PACKET && packet[shift] != 0x47.toByte()) shift++
        System.arraycopy(packet, shift, packet, 0, PACKET - shift)
        var filled = PACKET - shift
        while (filled < PACKET) {
            val r = input.read(packet, filled, PACKET - filled)
            if (r < 0) return false
            filled += r
        }
        return packet[0] == 0x47.toByte() || readPacket(input, packet)
    }

    private fun timestamp(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0x0E) shl 29) or
            ((b[i + 1].toLong() and 0xFF) shl 22) or
            ((b[i + 2].toLong() and 0xFE) shl 14) or
            ((b[i + 3].toLong() and 0xFF) shl 7) or
            ((b[i + 4].toLong() and 0xFE) shr 1)

    /** 33-bit timestamps wrap every ~26.5 hours; keep them increasing. */
    private class Unwrap {
        private var last = -1L
        private var add = 0L
        fun next(ts: Long): Long {
            if (ts < 0) return last
            var v = ts + add
            if (last >= 0 && v < last - (1L shl 32)) { add += 1L shl 33; v += 1L shl 33 }
            last = v
            return v
        }
        fun peer(ts: Long): Long {
            var v = ts + add
            if (last >= 0 && v > last + (1L shl 32)) v -= 1L shl 33
            return v
        }
    }

    // ---- H.264 ------------------------------------------------------------------------

    private fun addVideoAccessUnit(au: ByteArray, dts: Long, pts: Long, video: VideoTrack, writer: Writer?): Boolean {
        val nals = splitAnnexB(au)
        var size = 0
        var sync = false
        val keep = ArrayList<IntArray>(nals.size)
        for (n in nals) {
            val type = au[n[0]].toInt() and 0x1F
            when (type) {
                7 -> if (video.sps == null) video.sps = au.copyOfRange(n[0], n[1])
                8 -> if (video.pps == null) video.pps = au.copyOfRange(n[0], n[1])
            }
            if (type == 9 || type == 7 || type == 8) continue // access unit delimiter / parameter sets go in the header
            if (type == 5) sync = true
            keep += n
            size += 4 + (n[1] - n[0])
        }
        if (size == 0) return false
        video.samples += Sample(size, dts, pts, sync)
        if (writer != null) {
            val len = ByteArray(4)
            for (n in keep) {
                val l = n[1] - n[0]
                len[0] = (l ushr 24).toByte(); len[1] = (l ushr 16).toByte(); len[2] = (l ushr 8).toByte(); len[3] = l.toByte()
                writer.write(len, 0, 4)
                writer.write(au, n[0], l)
            }
        }
        return true
    }

    /** [start, end) of each NAL unit in an Annex-B buffer (start codes removed, trailing zeros trimmed). */
    private fun splitAnnexB(b: ByteArray): List<IntArray> {
        val starts = ArrayList<Int>()
        var i = 0
        while (i + 2 < b.size) {
            if (b[i].toInt() == 0 && b[i + 1].toInt() == 0 && b[i + 2].toInt() == 1) {
                starts += i + 3
                i += 3
            } else {
                i++
            }
        }
        val out = ArrayList<IntArray>(starts.size)
        for ((k, s) in starts.withIndex()) {
            var e = if (k + 1 < starts.size) starts[k + 1] - 3 else b.size
            while (e > s && b[e - 1].toInt() == 0) e-- // the zero of a 4-byte start code, or trailing padding
            if (e > s) out += intArrayOf(s, e)
        }
        return out
    }

    /** Width and height from an SPS (cropping applied). */
    internal fun spsSize(sps: ByteArray): Pair<Int, Int> {
        val r = BitReader(unescape(sps), 1)
        val profile = r.bits(8)
        r.bits(16) // constraint flags + level
        r.ue() // sps id
        var chroma = 1
        if (profile in intArrayOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
            chroma = r.ue()
            if (chroma == 3) r.bits(1)
            r.ue(); r.ue(); r.bits(1)
            if (r.bits(1) == 1) {
                repeat(if (chroma != 3) 8 else 12) { idx ->
                    if (r.bits(1) == 1) {
                        var last = 8
                        var next = 8
                        repeat(if (idx < 6) 16 else 64) {
                            if (next != 0) next = (last + r.se() + 256) % 256
                            last = if (next == 0) last else next
                        }
                    }
                }
            }
        }
        r.ue() // log2_max_frame_num
        when (r.ue()) { // pic_order_cnt_type
            0 -> r.ue()
            1 -> { r.bits(1); r.se(); r.se(); repeat(r.ue()) { r.se() } }
        }
        r.ue(); r.bits(1)
        val wMbs = r.ue() + 1
        val hMapUnits = r.ue() + 1
        val frameMbsOnly = r.bits(1)
        if (frameMbsOnly == 0) r.bits(1)
        r.bits(1)
        var w = wMbs * 16
        var h = (2 - frameMbsOnly) * hMapUnits * 16
        if (r.bits(1) == 1) {
            val l = r.ue(); val rr = r.ue(); val t = r.ue(); val bt = r.ue()
            val cropX = if (chroma == 0) 1 else 2
            val cropY = (if (chroma == 1) 2 else 1) * (2 - frameMbsOnly)
            w -= (l + rr) * cropX
            h -= (t + bt) * cropY
        }
        return w to h
    }

    private fun unescape(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size)
        var zeros = 0
        for (x in b) {
            if (zeros >= 2 && x.toInt() == 3) { zeros = 0; continue }
            out.write(x.toInt())
            zeros = if (x.toInt() == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    private class BitReader(val b: ByteArray, startByte: Int) {
        var pos = startByte * 8
        fun bits(n: Int): Int {
            var v = 0
            repeat(n) {
                val byte = if (pos / 8 < b.size) b[pos / 8].toInt() else 0
                v = (v shl 1) or ((byte shr (7 - pos % 8)) and 1)
                pos++
            }
            return v
        }
        fun ue(): Int {
            var zeros = 0
            while (bits(1) == 0 && zeros < 31) zeros++
            return (1 shl zeros) - 1 + bits(zeros)
        }
        fun se(): Int {
            val k = ue()
            return if (k % 2 == 1) (k + 1) / 2 else -(k / 2)
        }
    }

    // ---- AAC (ADTS) -----------------------------------------------------------------------

    /** Parses whole ADTS frames from [b]; returns how many bytes were used (the rest waits for more data). */
    private fun addAdtsFrames(b: ByteArray, audio: AudioTrack, writer: Writer?, order: Order?): Int {
        var i = 0
        while (i + 7 <= b.size) {
            if ((b[i].toInt() and 0xFF) != 0xFF || (b[i + 1].toInt() and 0xF0) != 0xF0) { i++; continue }
            val protectionAbsent = b[i + 1].toInt() and 1
            val frameLen = ((b[i + 3].toInt() and 0x03) shl 11) or ((b[i + 4].toInt() and 0xFF) shl 3) or ((b[i + 5].toInt() and 0xE0) shr 5)
            if (frameLen < 7) { i++; continue }
            if (i + frameLen > b.size) break
            val header = if (protectionAbsent == 1) 7 else 9
            if (audio.sizes.isEmpty()) {
                audio.profile = (b[i + 2].toInt() shr 6) and 0x3
                audio.sampleRateIndex = (b[i + 2].toInt() shr 2) and 0xF
                audio.channels = ((b[i + 2].toInt() and 0x1) shl 2) or ((b[i + 3].toInt() shr 6) and 0x3)
            }
            val size = frameLen - header
            if (size > 0) {
                audio.sizes += size
                order?.marks?.write(0)
                writer?.write(b, i + header, size)
            }
            i += frameLen
        }
        return i
    }

    // ---- MP4 boxes --------------------------------------------------------------------------

    private class Box(val type: String) {
        val body = ByteArrayOutputStream()
        val d = DataOutputStream(body)
        fun bytes(): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).apply { writeInt(8 + body.size()); writeBytes(type); write(body.toByteArray()) }
            return out.toByteArray()
        }
    }

    private fun box(type: String, build: DataOutputStream.() -> Unit): ByteArray = Box(type).apply { d.build() }.bytes()
    private fun container(type: String, vararg children: ByteArray): ByteArray = box(type) { children.forEach { write(it) } }

    private fun ftyp() = box("ftyp") {
        writeBytes("isom"); writeInt(512); writeBytes("isom"); writeBytes("iso2"); writeBytes("avc1"); writeBytes("mp41")
    }

    private fun moov(video: VideoTrack, sps: ByteArray, pps: ByteArray, audio: AudioTrack, dataStart: Long, large: Boolean, marks: ByteArray): ByteArray {
        val v = video.samples
        // Presentation starts at the earliest picture; durations in decode order.
        val firstDts = v.first().dts
        val minPts = v.minOf { it.pts }
        val durations = LongArray(v.size) { i -> if (i + 1 < v.size) (v[i + 1].dts - v[i].dts).coerceAtLeast(1) else 0 }
        if (v.size > 1) durations[v.size - 1] = durations[v.size - 2] else durations[0] = 3000
        val videoMediaDuration = durations.sum()
        val sampleRate = sampleRates.getOrElse(audio.sampleRateIndex) { 44100 }
        val audioMediaDuration = audio.sizes.size * 1024L
        val audioStartPts = audio.firstPts ?: minPts
        val start = minOf(minPts, audioStartPts)
        val videoDelayMs = (minPts - start) * 1000 / VIDEO_TIMESCALE
        val audioDelayMs = (audioStartPts - start) * 1000 / VIDEO_TIMESCALE
        // Every picture is shown, so the presentation lasts as long as the media itself.
        val videoMs = (videoMediaDuration * 1000 + VIDEO_TIMESCALE - 1) / VIDEO_TIMESCALE
        val audioMs = audioMediaDuration * 1000 / sampleRate
        val hasAudio = audio.sizes.isNotEmpty()
        val movieMs = maxOf(videoDelayMs + videoMs, if (hasAudio) audioDelayMs + audioMs else 0)
        val (w, h) = runCatching { spsSize(sps) }.getOrDefault(1920 to 1080)

        // Chunk offsets: one sample per chunk, in the interleaved order they're written.
        var off = dataStart
        val videoOffsets = LongArray(v.size)
        val audioOffsets = LongArray(audio.sizes.size)
        var vi = 0
        var ai = 0
        for (m in marks) {
            if (m.toInt() == 1) { videoOffsets[vi] = off; off += v[vi].size; vi++ }
            else { audioOffsets[ai] = off; off += audio.sizes[ai]; ai++ }
        }

        val mvhd = box("mvhd") {
            writeInt(0); writeInt(0); writeInt(0); writeInt(1000); writeInt(movieMs.toInt())
            writeInt(0x00010000); writeShort(0x0100); write(ByteArray(10))
            matrix(); write(ByteArray(24)); writeInt(if (hasAudio) 3 else 2)
        }

        val avcC = box("avcC") {
            writeByte(1); writeByte(sps[1].toInt()); writeByte(sps[2].toInt()); writeByte(sps[3].toInt())
            writeByte(0xFF); writeByte(0xE1); writeShort(sps.size); write(sps)
            writeByte(1); writeShort(pps.size); write(pps)
        }
        val avc1 = box("avc1") {
            write(ByteArray(6)); writeShort(1); write(ByteArray(16))
            writeShort(w); writeShort(h); writeInt(0x00480000); writeInt(0x00480000); writeInt(0)
            writeShort(1); write(ByteArray(32)); writeShort(0x18); writeShort(-1)
            write(avcC)
        }
        val ctts = v.any { it.pts != it.dts }
        val videoStbl = container(
            "stbl",
            box("stsd") { writeInt(0); writeInt(1); write(avc1) },
            stts(durations),
            if (ctts) box("ctts") {
                writeInt(0x01000000) // version 1: signed offsets
                val runs = ArrayList<LongArray>()
                for (s in v) {
                    val o = s.pts - s.dts
                    if (runs.isNotEmpty() && runs.last()[1] == o) runs.last()[0]++ else runs += longArrayOf(1, o)
                }
                writeInt(runs.size); runs.forEach { writeInt(it[0].toInt()); writeInt(it[1].toInt()) }
            } else ByteArray(0),
            box("stss") {
                val sync = v.indices.filter { v[it].sync }.ifEmpty { listOf(0) }
                writeInt(0); writeInt(sync.size); sync.forEach { writeInt(it + 1) }
            },
            box("stsz") { writeInt(0); writeInt(0); writeInt(v.size); v.forEach { writeInt(it.size) } },
            box("stsc") { writeInt(0); writeInt(1); writeInt(1); writeInt(1); writeInt(1) },
            chunkOffsets(videoOffsets, large),
        )
        val videoTrak = container(
            "trak",
            tkhd(1, movieMsOf(videoDelayMs + videoMs), w, h, audio = false),
            edts(videoDelayMs, videoMs, mediaTime = minPts - firstDts),
            container(
                "mdia",
                mdhd(VIDEO_TIMESCALE, videoMediaDuration),
                hdlr("vide", "VideoHandler"),
                container("minf", box("vmhd") { writeInt(1); write(ByteArray(8)) }, dinf(), videoStbl),
            ),
        )
        if (!hasAudio) return container("moov", mvhd, videoTrak)

        val asc = ((audio.profile + 1) shl 11) or (audio.sampleRateIndex shl 7) or (audio.channels shl 3)
        val esds = box("esds") {
            writeInt(0)
            writeByte(0x03); writeByte(25); writeShort(2); writeByte(0)
            writeByte(0x04); writeByte(17); writeByte(0x40); writeByte(0x15)
            writeByte(0); writeShort(0x1800); writeInt(256_000); writeInt(128_000)
            writeByte(0x05); writeByte(2); writeShort(asc)
            writeByte(0x06); writeByte(1); writeByte(0x02)
        }
        val mp4a = box("mp4a") {
            write(ByteArray(6)); writeShort(1); write(ByteArray(8))
            writeShort(audio.channels.coerceAtLeast(1)); writeShort(16); writeInt(0)
            writeInt(sampleRate shl 16)
            write(esds)
        }
        val audioStbl = container(
            "stbl",
            box("stsd") { writeInt(0); writeInt(1); write(mp4a) },
            box("stts") { writeInt(0); writeInt(1); writeInt(audio.sizes.size); writeInt(1024) },
            box("stsz") { writeInt(0); writeInt(0); writeInt(audio.sizes.size); audio.sizes.forEach { writeInt(it) } },
            box("stsc") { writeInt(0); writeInt(1); writeInt(1); writeInt(1); writeInt(1) },
            chunkOffsets(audioOffsets, large),
        )
        val audioTrak = container(
            "trak",
            tkhd(2, movieMsOf(audioDelayMs + audioMs), 0, 0, audio = true),
            edts(audioDelayMs, audioMs, mediaTime = 0),
            container(
                "mdia",
                mdhd(sampleRate.toLong(), audioMediaDuration),
                hdlr("soun", "SoundHandler"),
                container("minf", box("smhd") { writeInt(0); writeInt(0) }, dinf(), audioStbl),
            ),
        )
        return container("moov", mvhd, videoTrak, audioTrak)
    }

    private fun movieMsOf(ms: Long) = ms

    private fun DataOutputStream.matrix() {
        intArrayOf(0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000).forEach { writeInt(it) }
    }

    private fun tkhd(id: Int, durationMs: Long, w: Int, h: Int, audio: Boolean) = box("tkhd") {
        writeInt(3); writeInt(0); writeInt(0); writeInt(id); writeInt(0); writeInt(durationMs.toInt())
        write(ByteArray(8)); writeShort(0); writeShort(if (audio) 1 else 0); writeShort(if (audio) 0x0100 else 0); writeShort(0)
        matrix(); writeInt(w shl 16); writeInt(h shl 16)
    }

    /** Edit list: an optional empty stretch (so both tracks line up), then the media from [mediaTime]. */
    private fun edts(delayMs: Long, durationMs: Long, mediaTime: Long) = container(
        "edts",
        box("elst") {
            val entries = if (delayMs > 0) 2 else 1
            writeInt(0); writeInt(entries)
            if (delayMs > 0) { writeInt(delayMs.toInt()); writeInt(-1); writeInt(0x00010000) }
            writeInt(durationMs.toInt()); writeInt(mediaTime.toInt()); writeInt(0x00010000)
        },
    )

    private fun mdhd(timescale: Long, duration: Long) = box("mdhd") {
        writeInt(0x01000000); writeLong(0); writeLong(0); writeInt(timescale.toInt()); writeLong(duration)
        writeShort(0x55C4); writeShort(0) // language "und"
    }

    private fun hdlr(type: String, name: String) = box("hdlr") {
        writeInt(0); writeInt(0); writeBytes(type); write(ByteArray(12)); writeBytes(name); writeByte(0)
    }

    private fun dinf() = container("dinf", box("dref") { writeInt(0); writeInt(1); write(box("url ") { writeInt(1) }) })

    private fun stts(durations: LongArray) = box("stts") {
        val runs = ArrayList<LongArray>()
        for (d in durations) if (runs.isNotEmpty() && runs.last()[1] == d) runs.last()[0]++ else runs += longArrayOf(1, d)
        writeInt(0); writeInt(runs.size); runs.forEach { writeInt(it[0].toInt()); writeInt(it[1].toInt()) }
    }

    private fun chunkOffsets(offsets: LongArray, large: Boolean) = if (large) {
        box("co64") { writeInt(0); writeInt(offsets.size); offsets.forEach { writeLong(it) } }
    } else {
        box("stco") { writeInt(0); writeInt(offsets.size); offsets.forEach { writeInt(it.toInt()) } }
    }
}
