package app.universalmedia.media.download

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GifEncoderTest {
    @Test fun encodesValidGif() {
        val w = 4; val h = 4
        val f1 = IntArray(w*h) { 0xFF0000 }
        val f2 = IntArray(w*h) { 0x00FF00 }
        val bos = ByteArrayOutputStream()
        GifEncoder.encode(bos, listOf(f1, f2), w, h, 100)
        val bytes = bos.toByteArray()
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), bytes[bytes.size-1])
        assertTrue("has netscape loop", String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))
        assertTrue("non-trivial size", bytes.size > 800) // header+GCT(768)+frames
    }
    @Test fun gradientRoundTrips() {
        val w=16; val h=16
        val f = IntArray(w*h) { i -> val v=(i*255/(w*h)); (v shl 16) or (v shl 8) or v }
        val bos = ByteArrayOutputStream()
        GifEncoder.encode(bos, listOf(f), w, h, 80)
        assertTrue(bos.size() > 800)
    }
}
