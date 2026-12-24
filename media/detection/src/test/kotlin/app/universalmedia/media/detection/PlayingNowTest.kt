package app.universalmedia.media.detection

import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.DetectionOrigin
import app.universalmedia.core.model.MediaFormat
import app.universalmedia.core.model.MediaVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayingNowTest {
    private fun stream(id: String, seconds: Int?, height: Int = 720, at: Long = 0, title: String = "Feed") = DetectedMedia(
        id = id,
        mediaUrl = "https://cdn.example/hls/videos/202403/12/$id/720P_4000K_$id.mp4/master.m3u8?validfrom=1710000000",
        format = MediaFormat.HLS, origin = DetectionOrigin.IN_APP_BROWSER, detectedAtMillis = at, title = title,
        durationMs = seconds?.let { it * 1000L },
        variants = listOf(MediaVariant("https://cdn.example/hls/videos/202403/12/$id/720P_4000K_$id.mp4/index-v1.m3u8", MediaFormat.HLS, height = height)),
    )

    private fun file(name: String, at: Long = 0) = DetectedMedia(
        id = name, mediaUrl = "https://cdn.example/$name.mp4", format = MediaFormat.MP4, origin = DetectionOrigin.IN_APP_BROWSER,
        detectedAtMillis = at, title = "Feed",
    )

    @Test
    fun aVideoLoadedBeforeTheSwipeIsFoundAndFirst() {
        val next = stream("449222222", 31, title = "The one before")
        val after = stream("449333333", 45, height = 1080)
        val r = PlayingNow.arrange(
            current = listOf(after), earlier = listOf(next, stream("449111111", 20)),
            playing = NowPlaying("blob:https://site/x", 31_200, hints = "https://img.example/videos/202403/12/449222222/original/7.jpg"),
            pageTitle = "Second short",
        )
        assertEquals("449222222", r.playing?.id)
        assertEquals(listOf("449222222", "449333333"), r.items.map { it.id })
        assertEquals("Second short", r.items.first().title)
    }

    @Test
    fun lengthAloneIsEnoughWhenOnlyOneFits() {
        val items = listOf(stream("449111111", 20), stream("449222222", 31))
        assertEquals("449222222", PlayingNow.pick(items, NowPlaying("blob:x", 31_400))?.id)
        val twins = listOf(stream("449111111", 31), stream("449222222", 31))
        assertNull(PlayingNow.pick(twins, NowPlaying("blob:x", 31_000)))
    }

    @Test
    fun aDifferentLengthOverrulesAMatchingId() {
        assertNull(PlayingNow.pick(listOf(stream("449111111", 20)), NowPlaying("blob:x", 60_000, hints = "449111111")))
    }

    @Test
    fun directFilesMatchByAddress() {
        val r = PlayingNow.arrange(listOf(file("b"), file("a")), emptyList(), NowPlaying("https://cdn.example/a.mp4", null))
        assertEquals("a", r.items.first().id)
        assertEquals(2, r.items.size)
    }

    @Test
    fun datesFoldersAndTimestampsAreNotIds() {
        assertTrue(PlayingNow.idsIn("20240312 1710000000 202403").isEmpty())
        assertEquals(setOf("449222222"), PlayingNow.idsIn("/202403/12/449222222/7.jpg"))
        val shared = listOf(stream("449111111", null), stream("449222222", null))
        assertNull(PlayingNow.pick(shared, NowPlaying("blob:x", null, hints = "nothing useful")))
    }

    @Test
    fun withNothingNewTheLatestEarlierFindsAreOffered() {
        val r = PlayingNow.arrange(emptyList(), listOf(file("old", at = 1), file("new", at = 9)), null)
        assertEquals(listOf("new", "old"), r.items.map { it.id })
        assertNull(r.playing)
    }

    @Test
    fun ordinaryPagesAreUnchanged() {
        val current = listOf(stream("449111111", 20), stream("449222222", 31, height = 1080))
        val r = PlayingNow.arrange(current, listOf(stream("449333333", 9)), null)
        assertEquals(MediaGrouping.organize(current), r.items)
    }
}
