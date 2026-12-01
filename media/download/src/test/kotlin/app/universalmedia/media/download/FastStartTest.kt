package app.universalmedia.media.download

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FastStartTest {
    private fun box(type: String, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply { writeInt(8 + body.size); writeBytes(type); write(body) }
        return out.toByteArray()
    }

    private fun stco(offsets: List<Int>): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply { writeInt(0); writeInt(offsets.size); offsets.forEach { writeInt(it) } }
        return box("stco", out.toByteArray())
    }

    @Test
    fun movesIndexInFrontAndShiftsChunkOffsets() {
        val ftyp = box("ftyp", "isom0000".toByteArray())
        val payload = "AAAABBBBCCCCDDDD".toByteArray()
        val mdat = box("mdat", payload)
        val chunk1 = ftyp.size + 8 // start of payload
        val chunk2 = chunk1 + 8 // "CCCC"
        val moov = box("moov", box("trak", box("mdia", box("minf", box("stbl", stco(listOf(chunk1, chunk2)))))))
        val input = File.createTempFile("fstart", ".mp4").apply { writeBytes(ftyp + mdat + moov) }
        val output = File.createTempFile("fstart", ".out")
        assertTrue(FastStart.process(input, output))

        val bytes = output.readBytes()
        assertEquals(input.length(), output.length())
        assertEquals("moov", String(bytes, ftyp.size + 4, 4))
        assertEquals("mdat", String(bytes, ftyp.size + moov.size + 4, 4))
        // Offsets now point at the same data in the new file.
        val stcoPos = bytes.indices.first { String(bytes, it, 4) == "stco" } - 4
        val buf = ByteBuffer.wrap(bytes)
        val first = buf.getInt(stcoPos + 16)
        val second = buf.getInt(stcoPos + 20)
        assertEquals("AAAA", String(bytes, first, 4))
        assertEquals("CCCC", String(bytes, second, 4))

        // Running it again changes nothing.
        assertFalse(FastStart.process(output, File.createTempFile("fstart", ".again")))
    }
}
