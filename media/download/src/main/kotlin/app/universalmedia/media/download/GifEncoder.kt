package app.universalmedia.media.download

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * A small, dependency-free animated-GIF writer (GIF89a). It maps each frame to the 216-colour
 * web palette (fast, exact mapping, no search) and compresses with GIF's LZW. Good enough for
 * short looping clips; it is not a photographic-quality encoder.
 *
 * Frames are ARGB_8888 pixel arrays (as from Bitmap.getPixels), all the same size.
 */
object GifEncoder {

    /** The 6×6×6 web palette, padded to 256 entries. */
    private val palette: IntArray = IntArray(256).also { p ->
        var i = 0
        for (r in 0..5) for (g in 0..5) for (b in 0..5) {
            p[i++] = (51 * r shl 16) or (51 * g shl 8) or (51 * b)
        }
    }

    fun encode(out: OutputStream, frames: List<IntArray>, width: Int, height: Int, delayMs: Int) {
        require(frames.isNotEmpty()) { "no frames" }
        writeHeader(out, width, height)
        writeGlobalColorTable(out)
        writeLoopExtension(out)
        val delayCs = (delayMs / 10).coerceIn(2, 65535) // GIF delay is in 1/100 s
        for (frame in frames) {
            writeGraphicControl(out, delayCs)
            writeImageDescriptor(out, width, height)
            val indexed = toIndexed(frame)
            Lzw.compress(out, indexed, 8)
        }
        out.write(0x3B) // trailer
    }

    private fun toIndexed(argb: IntArray): ByteArray {
        val out = ByteArray(argb.size)
        for (i in argb.indices) {
            val c = argb[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            // Nearest of the 6 levels per channel.
            val r6 = (r + 25) / 51
            val g6 = (g + 25) / 51
            val b6 = (b + 25) / 51
            out[i] = (r6 * 36 + g6 * 6 + b6).toByte()
        }
        return out
    }

    private fun writeHeader(out: OutputStream, w: Int, h: Int) {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(out, w)
        writeShort(out, h)
        out.write(0xF7) // global colour table, 256 entries (2^(7+1))
        out.write(0) // background colour index
        out.write(0) // pixel aspect ratio
    }

    private fun writeGlobalColorTable(out: OutputStream) {
        for (c in palette) {
            out.write((c ushr 16) and 0xFF)
            out.write((c ushr 8) and 0xFF)
            out.write(c and 0xFF)
        }
    }

    private fun writeLoopExtension(out: OutputStream) {
        out.write(0x21)
        out.write(0xFF)
        out.write(0x0B)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(0x03)
        out.write(0x01)
        writeShort(out, 0) // loop forever
        out.write(0x00)
    }

    private fun writeGraphicControl(out: OutputStream, delayCs: Int) {
        out.write(0x21)
        out.write(0xF9)
        out.write(0x04)
        out.write(0x00) // no transparency, no disposal
        writeShort(out, delayCs)
        out.write(0x00)
        out.write(0x00)
    }

    private fun writeImageDescriptor(out: OutputStream, w: Int, h: Int) {
        out.write(0x2C)
        writeShort(out, 0)
        writeShort(out, 0)
        writeShort(out, w)
        writeShort(out, h)
        out.write(0x00) // no local colour table
    }

    private fun writeShort(out: OutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    /** GIF variable-length LZW, emitted as sub-blocks of at most 255 bytes. */
    private object Lzw {
        fun compress(out: OutputStream, pixels: ByteArray, minCodeSize: Int) {
            out.write(minCodeSize)
            val clearCode = 1 shl minCodeSize
            val eoiCode = clearCode + 1
            var codeSize = minCodeSize + 1
            var nextCode = eoiCode + 1
            val dict = HashMap<String, Int>()
            fun reset() {
                dict.clear()
                for (i in 0 until clearCode) dict[i.toString()] = i
                codeSize = minCodeSize + 1
                nextCode = eoiCode + 1
            }

            val buffer = ByteArrayOutputStream()
            var bitBuffer = 0
            var bitCount = 0
            fun flushSubBlocks(force: Boolean) {
                while (buffer.size() >= 255 || (force && buffer.size() > 0)) {
                    val bytes = buffer.toByteArray()
                    val take = minOf(255, bytes.size)
                    out.write(take)
                    out.write(bytes, 0, take)
                    buffer.reset()
                    if (take < bytes.size) buffer.write(bytes, take, bytes.size - take)
                    if (!force) break
                }
            }
            fun emit(code: Int) {
                bitBuffer = bitBuffer or (code shl bitCount)
                bitCount += codeSize
                while (bitCount >= 8) {
                    buffer.write(bitBuffer and 0xFF)
                    bitBuffer = bitBuffer ushr 8
                    bitCount -= 8
                    if (buffer.size() >= 255) flushSubBlocks(false)
                }
            }

            reset()
            emit(clearCode)
            var current = pixels[0].toInt().and(0xFF).toString()
            for (i in 1 until pixels.size) {
                val k = pixels[i].toInt().and(0xFF)
                val combined = "$current,$k"
                if (dict.containsKey(combined)) {
                    current = combined
                } else {
                    emit(dict[current]!!)
                    if (nextCode < 4096) {
                        dict[combined] = nextCode++
                        if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
                    } else {
                        emit(clearCode)
                        reset()
                    }
                    current = k.toString()
                }
            }
            emit(dict[current]!!)
            emit(eoiCode)
            // Flush remaining bits.
            if (bitCount > 0) {
                buffer.write(bitBuffer and 0xFF)
            }
            flushSubBlocks(true)
            out.write(0x00) // block terminator
        }
    }
}
