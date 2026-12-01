package app.universalmedia.media.download

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TsDurationTest {
    private fun sample(): ByteArray = javaClass.classLoader!!.getResourceAsStream("sample.ts")!!.readBytes()

    @Test
    fun readsLengthFromStartAndEnd() {
        val bytes = sample()
        val head = bytes.copyOfRange(0, minOf(bytes.size, TsDuration.WINDOW))
        val tail = bytes.copyOfRange(maxOf(0, bytes.size - TsDuration.WINDOW), bytes.size)
        val ms = TsDuration.fromEnds(head, tail)
        assertNotNull(ms)
        // ffprobe's figure for the sample, within a frame or two.
        assertTrue("got $ms", kotlin.math.abs(ms!! - EXPECTED_MS) <= 100)
    }

    @Test
    fun tailStartingMidPacketStillWorks() {
        val bytes = sample()
        val tail = bytes.copyOfRange(bytes.size / 2 + 37, bytes.size)
        assertNotNull(TsDuration.fromEnds(bytes, tail))
    }

    @Test
    fun notATsFile() {
        assertNull(TsDuration.fromEnds(ByteArray(5000) { 1 }, ByteArray(5000) { 2 }))
    }

    companion object {
        /** (last PTS - first PTS) / 90, per ffprobe. */
        const val EXPECTED_MS = 2020L
    }
}
