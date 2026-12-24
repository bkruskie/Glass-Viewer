package app.universalmedia.media.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sample files are 12 seconds long with a keyframe every 2 seconds. */
class SeekIndexTest {
    private fun bytes(name: String) = javaClass.getResourceAsStream("/$name")!!.readBytes()

    private fun source(data: ByteArray) = object : ByteSource {
        override val length = data.size.toLong()
        override fun read(position: Long, buffer: ByteArray, count: Int): Int {
            val n = minOf(count.toLong(), length - position).toInt()
            data.copyInto(buffer, 0, position.toInt(), position.toInt() + n)
            return n
        }
    }

    private fun check(name: String, marker: (ByteArray, Int) -> Boolean, minimum: Int = 5) {
        val data = bytes(name)
        val index = SeekIndex.scan(source(data))
        assertNotNull(name, index)
        assertTrue("$name: ${index!!.timesUs.toList()}", index.timesUs.size >= minimum)
        index.positions.forEach { assertTrue("$name at $it", marker(data, it.toInt())) }
        assertTrue("$name length ${index.durationUs}", index.durationUs in 11_500_000..14_000_000)
        // Skipping to 7 s must start within the 2 s before it.
        assertTrue("$name", index.timesUs[index.before(7_000_000)] in 4_900_000..7_000_000)
        assertEquals(0, index.before(0))
    }

    private fun text(d: ByteArray, at: Int) = String(d, at, 4, Charsets.ISO_8859_1)

    @Test fun fragmentedMp4() = check("frag.mp4", { d, p -> text(d, p + 4) == "moof" })

    @Test fun mp4WithSoundAndPictureInSeparatePieces() = check("chunks.mp4", { d, p -> text(d, p + 4) == "moof" })

    @Test fun webmWithoutCues() = check("nocues.webm", { d, p -> d[p] == 0x1F.toByte() && d[p + 1] == 0x43.toByte() })

    @Test fun liveWebm() = check("live.webm", { d, p -> d[p] == 0x1F.toByte() && d[p + 1] == 0x43.toByte() })

    @Test fun flv() = check("plain.flv", { d, p -> d[p] == 9.toByte() })

    @Test fun ordinaryMp4IsLeftToThePlayer() = assertNull(SeekIndex.scan(source(bytes("plain.mp4"))))

    @Test
    fun cutOffAndDamagedFilesNeverCrash() {
        for (name in listOf("frag.mp4", "chunks.mp4", "nocues.webm", "live.webm", "plain.flv")) {
            val data = bytes(name)
            for (n in 0 until data.size step 997) SeekIndex.scan(source(data.copyOf(n)))
            val random = java.util.Random(1)
            repeat(200) {
                val broken = data.clone().also { d -> repeat(20) { d[random.nextInt(d.size)] = random.nextInt().toByte() } }
                SeekIndex.scan(source(broken))
            }
            assertNotNull(name, SeekIndex.scan(source(data.copyOf(data.size * 3 / 4))))
        }
    }
}
