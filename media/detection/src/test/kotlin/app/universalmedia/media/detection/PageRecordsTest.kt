package app.universalmedia.media.detection

import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.DetectionOrigin
import app.universalmedia.core.model.MediaFormat
import app.universalmedia.core.model.MediaVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageRecordsTest {
    private fun url(id: String, host: String = "a.cdn.example", token: String = "1") = "https://$host/hls/$id/1080P_$id.mp4/master.m3u8?t=$token"

    private fun entry(id: String, key: String, seconds: Int) =
        """{"vkey":"$key","title":"Clip $key \u0026 more","duration":$seconds,"user":{"name":"Someone","avatar":"https:\/\/i.example\/a.jpg"},
           "thumb":{"url":"https:\/\/i.example\/$id.jpg"},
           "sources":[{"quality":"1080","format":"hls","videoUrl":"${url(id).replace("/", "\\/")}"},{"quality":"720","title":"720p","videoUrl":"${url(id).replace("1080P", "720P").replace("/", "\\/")}"}]}"""

    private val feed = "<html><body><p>Don't break on this</p><script>var it = 'x'; window.FEED = {title:\"Shorts\", items: [" +
        listOf(entry("449111111", "6a1f0c11", 20), entry("449222222", "6a1f0c22", 31), entry("449333333", "6a1f0c33", 31)).joinToString(",") +
        "]}; if (a < b) { go('it'); }</script></body></html>"

    private fun found(id: String, seconds: Double, host: String = "a.cdn.example", token: String = "9", at: Long = 0) = DetectedMedia(
        id = "$id$host$token", mediaUrl = url(id, host, token), format = MediaFormat.HLS, origin = DetectionOrigin.IN_APP_BROWSER,
        detectedAtMillis = at, title = "The page's title", durationMs = (seconds * 1000).toLong(),
        variants = listOf(MediaVariant("https://$host/hls/$id/1080P_$id.mp4/index.m3u8?t=$token", MediaFormat.HLS, height = 1080)),
    )

    @Test
    fun readsEachVideosOwnTitlePictureAndLength() {
        val r = PageRecords.find(feed)
        assertEquals(3, r.size)
        assertEquals("Clip 6a1f0c22 & more", r[1].title)
        assertEquals("https://i.example/449222222.jpg", r[1].poster)
        assertEquals(31_000L, r[1].durationMs)
        assertEquals(2, r[1].urls.size)
        assertTrue("6a1f0c22" in r[1].keys)
    }

    @Test
    fun readsFetchedJsonAttributesAndJsonInsideStrings() {
        assertEquals(1, PageRecords.find(entry("449111111", "6a1f0c11", 20)).size)
        val attr = "<div data-video=\"{&quot;caption&quot;:&quot;Hello there&quot;,&quot;src&quot;:&quot;https://c.example/v/abc.mp4&quot;}\"></div>"
        assertEquals("Hello there", PageRecords.find(attr).single().title)
        val nested = "<script>self.push([1,\"[{\\\"title\\\":\\\"Inner one\\\",\\\"playUrl\\\":\\\"https:\\/\\/c.example\\/v\\/abc.mp4\\\",\\\"pad\\\":\\\"xxxxxxxxxxxxxxxx\\\"}]\"])</script>"
        assertEquals("Inner one", PageRecords.find(nested).single().title)
    }

    @Test
    fun survivesBrokenCode() {
        assertTrue(PageRecords.find("<script>}}]] var u='https://c.example/x.mp4'; {{{[ \"</script>").isEmpty())
        assertTrue(PageRecords.find("{".repeat(5000) + ".mp4").isEmpty())
    }

    @Test
    fun theAddressPicksTheRightShortAndItGetsItsOwnName() {
        val items = listOf(found("449111111", 20.0), found("449222222", 31.0), found("449333333", 31.0))
        val r = PlayingNow.arrange(items, emptyList(), NowPlaying("blob:x", 31_000, pageUrl = "https://site.example/shorties/6a1f0c33"), "The page's title", PageRecords.find(feed))
        assertEquals("Clip 6a1f0c33 & more", r.playing?.title)
        assertEquals("https://i.example/449333333.jpg", r.playing?.thumbnailUrl)
        assertEquals(3, r.items.map { it.title }.distinct().size)
    }

    @Test
    fun theSameShortFromTwoServersIsOneCardAndStillFound() {
        val items = listOf(found("449222222", 31.0), found("449222222", 31.04, host = "b.cdn.example", token = "7"), found("449111111", 20.0))
        assertEquals(2, MediaGrouping.organize(items).size)
        val r = PlayingNow.arrange(items, emptyList(), NowPlaying("blob:x", 31_000))
        assertNotNull(r.playing)
        assertEquals(2, r.items.size)
    }

    @Test
    fun lengthsAFractionApartAreToldApart() {
        val items = (0 until 39).map { found("4490000${10 + it}", 30 + it * 0.2) }
        val r = PlayingNow.arrange(items, emptyList(), NowPlaying("blob:x", 33_010))
        assertEquals(33_000L, r.playing?.durationMs)
    }

    @Test
    fun aStaleAddressDoesNotBeatThePlayer() {
        val items = listOf(found("449222222", 31.0), found("449333333", 32.5))
        val r = PlayingNow.arrange(items, emptyList(), NowPlaying("blob:x", 32_500, pageUrl = "https://site.example/shorties/6a1f0c22"), null, PageRecords.find(feed))
        assertEquals(32_500L, r.playing?.durationMs)
    }

    @Test
    fun unknownVideosAreListedClosestLengthFirst() {
        val items = listOf(found("449111111", 20.0), found("449222222", 60.0), found("449333333", 60.05))
        val r = PlayingNow.arrange(items, emptyList(), NowPlaying("blob:x", 60_025))
        assertNull(r.playing)
        assertEquals(20_000L, r.items.last().durationMs)
    }

    @Test
    fun filesInAUsersFolderStaySeparate() {
        val a = found("449111111", 20.0)
        val clip1 = a.copy(id = "1", mediaUrl = "https://c.example/u/12345678/one.mp4", format = MediaFormat.MP4, variants = emptyList(), durationMs = null)
        val clip2 = clip1.copy(id = "2", mediaUrl = "https://c.example/u/12345678/two.mp4")
        assertEquals(2, MediaGrouping.organize(listOf(clip1, clip2)).size)
    }

    @Test
    fun filterKeepsOnlyMatchingQualities() {
        val both = found("449111111", 20.0).let {
            it.copy(variants = it.variants + MediaVariant("https://c.example/449111111_720.mp4", MediaFormat.MP4, height = 720))
        }
        assertEquals(1080, MediaFilter(height = 1080).apply(both)?.variants?.single()?.height)
        assertEquals("https://c.example/449111111_720.mp4", MediaFilter(format = MediaFormat.MP4).apply(both)?.mediaUrl)
        assertNull(MediaFilter(MediaFormat.MP4, 1080).apply(both))
        assertEquals(both, MediaFilter().apply(both))
        assertEquals(listOf(1080, 720), MediaFilter.heightsIn(listOf(both)))
    }
}
