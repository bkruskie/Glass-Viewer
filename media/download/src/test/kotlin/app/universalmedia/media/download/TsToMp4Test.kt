package app.universalmedia.media.download

import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TsToMp4Test {
    private fun sample(): File {
        val url = javaClass.classLoader!!.getResource("sample.ts")!!
        return File(url.toURI())
    }

    private fun topLevel(bytes: ByteArray): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i + 8 <= bytes.size) {
            val size = ByteBuffer.wrap(bytes, i, 4).int.toLong() and 0xFFFFFFFFL
            out += String(bytes, i + 4, 4)
            if (size < 8) break
            i += size.toInt()
        }
        return out
    }

    @Test
    fun convertsH264AacTsToFastStartMp4() {
        val input = sample()
        val output = File.createTempFile("tsmp4", ".mp4")
        val info = TsToMp4.convert({ input.inputStream() }, input.length(), output)
        val bytes = output.readBytes()
        assertEquals(listOf("ftyp", "moov", "mdat"), topLevel(bytes))
        assertTrue(info.hasAudio)
        assertTrue("duration ${info.durationMs}", info.durationMs in 1800..2100)
        val text = String(bytes, Charsets.ISO_8859_1)
        listOf("avcC", "esds", "stss", "ctts", "elst").forEach { assertTrue("missing $it", it in text) }
        // Width/height read from the SPS.
        assertEquals(160 to 90, TsToMp4.spsSize(spsOf(bytes)))
    }

    private fun spsOf(mp4: ByteArray): ByteArray {
        val i = String(mp4, Charsets.ISO_8859_1).indexOf("avcC") + 4
        val len = ((mp4[i + 6].toInt() and 0xFF) shl 8) or (mp4[i + 7].toInt() and 0xFF)
        return mp4.copyOfRange(i + 8, i + 8 + len)
    }
}
