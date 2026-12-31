package app.universalmedia.media.detection

import app.universalmedia.core.model.TvSupport
import app.universalmedia.core.model.VideoFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvSupportTest {
    private val plain = VideoFacts("video/avc", profile = 8, width = 1920, height = 1080, audioMime = "audio/mp4a-latm")

    @Test
    fun ordinaryVideosAreLeftAlone() {
        assertNull(TvSupport.problem(plain))
        assertNull(TvSupport.problem(plain.copy(height = 1088)))
        assertNull(TvSupport.problem(plain.copy(audioMime = null, width = 640, height = 360)))
        assertNull(TvSupport.problem(VideoFacts(null)))
    }

    @Test
    fun newerCodecsAndSizesAreFlagged() {
        for (m in listOf("video/hevc", "video/av01", "video/x-vnd.on2.vp9")) assertNotNull(TvSupport.problem(plain.copy(videoMime = m)))
        assertNotNull(TvSupport.problem(plain.copy(profile = 0x10)))
        assertNotNull(TvSupport.problem(plain.copy(width = 3840, height = 2160)))
        assertNotNull(TvSupport.problem(plain.copy(audioMime = "audio/opus")))
        assertTrue(TvSupport.problem(plain.copy(width = 1080, height = 1920))!!.startsWith("an upright"))
    }

    @Test
    fun theTvVersionAlwaysFitsAndIsNeverUpright() {
        assertEquals(1920 to 1080, TvSupport.frame(plain.copy(width = 3840, height = 2160)))
        assertEquals(1280 to 720, TvSupport.frame(plain.copy(width = 1280, height = 720)))
        assertEquals(1920 to 1080, TvSupport.frame(plain.copy(width = 1080, height = 1920)))
        assertEquals(1920 to 1080, TvSupport.frame(plain.copy(rotation = 90)))
        assertEquals(1920 to 804, TvSupport.frame(plain.copy(width = 3840, height = 1608)))
        for (w in 100..4000 step 37) for (h in 100..4000 step 41) {
            val (a, b) = TvSupport.frame(plain.copy(width = w, height = h))
            assertTrue("$w x $h -> $a x $b", a in 2..1920 && b in 2..1080 && a % 2 == 0 && b % 2 == 0)
            assertNull(TvSupport.problem(plain.copy(width = a, height = b)))
        }
    }
}
