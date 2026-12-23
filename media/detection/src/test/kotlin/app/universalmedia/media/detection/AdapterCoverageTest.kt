package app.universalmedia.media.detection

import app.universalmedia.core.model.Availability
import app.universalmedia.core.model.DetectionOrigin
import app.universalmedia.core.model.MediaFormat
import app.universalmedia.media.detection.adapters.GenericWatchPageAdapter
import app.universalmedia.media.detection.adapters.RedditAdapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdapterCoverageTest {

    private fun found(r: ResolveResult): List<app.universalmedia.core.model.DetectedMedia> =
        (r as ResolveResult.Found).media

    // ---- Generic watch page ----------------------------------------------------

    private val watchHtml = """
        <html><head>
          <meta property="og:title" content="A talk worth watching">
          <meta property="og:video" content="https://cdn.example.com/talk/master.m3u8">
          <meta property="og:image" content="https://cdn.example.com/talk/poster.jpg">
          <meta property="og:video:duration" content="630">
          <script>var player = {sources:[{file:"https://cdn.example.com/talk/720.mp4"}]};</script>
        </head><body></body></html>
    """.trimIndent()

    @Test
    fun genericWatchPageReadsDeclaredMedia() = runBlocking {
        val page = "https://talks.example.com/video/42"
        val fetcher = FakeFetcher(bodies = mapOf(page to watchHtml))
        val adapter = GenericWatchPageAdapter(fetcher)
        assertTrue(adapter.matches(page))
        val media = found(adapter.resolve(ResolveRequest(page, DetectionOrigin.IN_APP_BROWSER)))
        // The HLS manifest is the primary source; the declared MP4 is a second entry.
        val primary = media.first()
        assertEquals(MediaFormat.HLS, primary.format)
        assertEquals("A talk worth watching", primary.title)
        assertEquals("https://cdn.example.com/talk/poster.jpg", primary.thumbnailUrl)
        assertEquals(630_000L, primary.durationMs)
        assertTrue(media.any { it.format == MediaFormat.MP4 })
    }

    @Test
    fun genericWatchPageIgnoresPagesWithoutMedia() = runBlocking {
        val page = "https://news.example.com/watch/story"
        val fetcher = FakeFetcher(bodies = mapOf(page to "<html><head><title>Just text</title></head></html>"))
        val r = GenericWatchPageAdapter(fetcher).resolve(ResolveRequest(page, DetectionOrigin.IN_APP_BROWSER))
        assertTrue(r is ResolveResult.NotMedia)
    }

    @Test
    fun genericWatchPageReportsSignIn() = runBlocking {
        val page = "https://members.example.com/video/99"
        val fetcher = FakeFetcher(errors = mapOf(page to 403))
        val r = GenericWatchPageAdapter(fetcher).resolve(ResolveRequest(page, DetectionOrigin.IN_APP_BROWSER))
        assertEquals(Availability.AUTH_REQUIRED, (r as ResolveResult.Unavailable).availability)
    }

    @Test
    fun genericWatchPageMatchesOnlyVideoLikeUrls() {
        val a = GenericWatchPageAdapter(FakeFetcher())
        assertTrue(a.matches("https://site.example/watch?v=abc"))
        assertTrue(a.matches("https://v.example.com/path"))
        assertTrue(a.matches("https://site.example/embed/xyz"))
        assertFalse(a.matches("https://site.example/about/team"))
        assertFalse(a.matches("https://www.example.com/"))
        // Media requests under a /video/ path are files, not pages: the media adapter keeps them.
        assertFalse(a.matches("https://cdn.example.com/video/123/master.m3u8"))
        assertFalse(a.matches("https://cdn.example.com/video/123/seg-1.ts"))
        assertFalse(a.matches("https://site.example/view/article"))
    }

    @Test
    fun mediaRequestsStillGetQualitiesWithWatchAdapterRegistered() = runBlocking {
        val m3u8 = "https://cdn.example.com/video/123/master.m3u8"
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720\n720.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\n360.m3u8\n"
        val fetcher = FakeFetcher(bodies = mapOf(m3u8 to master))
        val engine = MediaDetectionEngine(listOf(RedditAdapter(fetcher), GenericWatchPageAdapter(fetcher)), GenericMediaAdapter(fetcher))
        val media = found(engine.resolve(ResolveRequest(m3u8, DetectionOrigin.IN_APP_BROWSER))).first()
        assertEquals(2, media.variants.size)
    }

    // ---- Reddit ----------------------------------------------------------------

    private val redditJson = """
        [{"kind":"Listing","data":{"children":[{"kind":"t3","data":{
            "title":"Otter does a trick",
            "secure_media":{"reddit_video":{
                "dash_url":"https://v.redd.it/abc123xyz/DASHPlaylist.mpd",
                "fallback_url":"https://v.redd.it/abc123xyz/DASH_720.mp4?source=fallback",
                "duration":17}}}}]}},
         {"kind":"Listing","data":{"children":[]}}]
    """.trimIndent()

    @Test
    fun redditPostResolvesDash() = runBlocking {
        val post = "https://www.reddit.com/r/aww/comments/abc123/otter_does_a_trick/"
        // Reddit JSON is fetched from the post URL + ".json" (trailing slash trimmed).
        val fetcher = FakeFetcher(bodies = mapOf("https://www.reddit.com/r/aww/comments/abc123/otter_does_a_trick.json" to redditJson))
        val media = found(RedditAdapter(fetcher).resolve(ResolveRequest(post, DetectionOrigin.IN_APP_BROWSER))).first()
        assertEquals(MediaFormat.DASH, media.format)
        assertEquals("Otter does a trick", media.title)
        assertEquals("https://v.redd.it/abc123xyz/DASHPlaylist.mpd", media.mediaUrl)
        assertEquals(17_000L, media.durationMs)
    }

    @Test
    fun vredditLinkResolvesDirectly() = runBlocking {
        val media = found(
            RedditAdapter(FakeFetcher()).resolve(
                ResolveRequest("https://v.redd.it/abc123xyz", DetectionOrigin.SHARE_INTENT, pageTitle = "Clip"),
            ),
        ).first()
        assertEquals("https://v.redd.it/abc123xyz/DASHPlaylist.mpd", media.mediaUrl)
        assertEquals(MediaFormat.DASH, media.format)
    }

    @Test
    fun redditMatchesPostsAndVreddit() {
        val a = RedditAdapter(FakeFetcher())
        assertTrue(a.matches("https://www.reddit.com/r/x/comments/abc/t/"))
        assertTrue(a.matches("https://v.redd.it/abc123"))
        assertFalse(a.matches("https://www.reddit.com/r/x/"))
        assertFalse(a.matches("https://v.redd.it/abc123/DASH_720.mp4"))
    }
}

class FileScanAndFormatTest {
    @Test
    fun findsProgressivePlayerSourcesAndSkipsThumbnails() {
        val html = """
            <script>var flashvars={
              video_url:"https:\/\/cdn.site.com\/v\/720.mp4?t=1",
              video_alt_url:'https://cdn.site.com/v/480.mp4',
              preview_url:"https://cdn.site.com/thumbs/preview.mp4",
              poster:"https://cdn.site.com/img/poster.jpg"};</script>
        """.trimIndent()
        val urls = app.universalmedia.media.detection.PageSourceScanner.findFileUrls(html)
        org.junit.Assert.assertTrue(urls.contains("https://cdn.site.com/v/720.mp4?t=1"))
        org.junit.Assert.assertTrue(urls.contains("https://cdn.site.com/v/480.mp4"))
        org.junit.Assert.assertTrue(urls.none { it.contains("preview") })
    }

    @Test
    fun recognizesMoreVideoFormats() {
        for (ext in listOf("flv", "ogv", "mpg", "avi", "wmv", "m4v", "mkv", "mov")) {
            val r = MediaUrlClassifier.classify("https://x.example/a.$ext")
            org.junit.Assert.assertTrue("$ext should be media", r is MediaUrlClassifier.Result.Media)
        }
    }
}

class GroupingPreferenceTest {
    private fun media(title: String, url: String, format: app.universalmedia.core.model.MediaFormat, variants: List<app.universalmedia.core.model.MediaVariant>, durationMs: Long? = null) =
        app.universalmedia.core.model.DetectedMedia(
            id = url, mediaUrl = url, format = format,
            origin = app.universalmedia.core.model.DetectionOrigin.IN_APP_BROWSER,
            detectedAtMillis = 0, pageUrl = "https://s/feed", title = title, variants = variants, durationMs = durationMs,
        )

    private fun v(url: String, format: app.universalmedia.core.model.MediaFormat, height: Int?) =
        app.universalmedia.core.model.MediaVariant(url = url, format = format, height = height)

    @Test
    fun foldsTrueDuplicatesOfTheSameShort() {
        val f = app.universalmedia.core.model.MediaFormat.DASH
        val a = media("Clip A | Tik.Porn", "https://cdn.s/a1.mpd?token=1", f, listOf(v("https://cdn.s/a1.mpd?token=1", f, 1920)), 19_000)
        val aDup = media("Clip A | Tik.Porn", "https://cdn.s/a2.mpd?token=2", f, listOf(v("https://cdn.s/a2.mpd?token=2", f, 1920)), 19_000)
        val b = media("Clip B | Tik.Porn", "https://cdn.s/b.mpd", f, listOf(v("https://cdn.s/b.mpd", f, 1920)))
        val out = MediaGrouping.organize(listOf(a, aDup, b))
        org.junit.Assert.assertEquals(2, out.size) // the two "Clip A" detections fold into one
    }

    @Test
    fun differentTitlesNeverFold() {
        val f = app.universalmedia.core.model.MediaFormat.DASH
        val a = media("Totally different clip | Tik.Porn", "https://cdn.s/a.mpd", f, listOf(v("https://cdn.s/a.mpd", f, 1920)))
        val b = media("Another unrelated clip | Tik.Porn", "https://cdn.s/b.mpd", f, listOf(v("https://cdn.s/b.mpd", f, 1920)))
        org.junit.Assert.assertEquals(2, MediaGrouping.organize(listOf(a, b)).size)
    }

    @Test
    fun mp4ListedBeforeStreamWithinACard() {
        val mp4 = app.universalmedia.core.model.MediaFormat.MP4
        val dash = app.universalmedia.core.model.MediaFormat.DASH
        val item = media("Mixed", "https://cdn.s/x", dash, listOf(v("https://cdn.s/x.mpd", dash, 1080), v("https://cdn.s/x_720.mp4", mp4, 720)))
        val out = MediaGrouping.organize(listOf(item)).first()
        org.junit.Assert.assertEquals(mp4, out.variants.first().format) // MP4 is the default even at lower height
    }

    @Test
    fun sortsWhenOnlySomeSizesAndBitratesAreKnown() {
        val f = app.universalmedia.core.model.MediaFormat.MP4
        val known = v("https://cdn.s/1.mp4", f, 720).copy(estimatedBytes = 5_000_000_000L, bitrate = 900_000L)
        val unknown = v("https://cdn.s/2.mp4", f, 720)
        val sizeOnly = v("https://cdn.s/3.mp4", f, 720).copy(estimatedBytes = 10L)
        val out = MediaGrouping.organize(listOf(media("Clip", "https://cdn.s/x", f, listOf(unknown, known, sizeOnly)))).first()
        org.junit.Assert.assertEquals(listOf(known, sizeOnly, unknown), out.variants)
        org.junit.Assert.assertNotNull(out.bestVariant)
    }

    @Test
    fun sameTitleButDifferentOrUnknownLengthStaysSeparate() {
        val f = app.universalmedia.core.model.MediaFormat.MP4
        val a = media("Page title", "https://cdn.s/a.mp4", f, listOf(v("https://cdn.s/a.mp4", f, 720)), 27_000)
        val b = media("Page title", "https://cdn.s/b.mp4", f, listOf(v("https://cdn.s/b.mp4", f, 720)), 19_000)
        val c = media("Page title", "https://cdn.s/c.mp4", f, listOf(v("https://cdn.s/c.mp4", f, null)))
        val d = media("Page title", "https://cdn.s/d.mp4", f, listOf(v("https://cdn.s/d.mp4", f, null)))
        org.junit.Assert.assertEquals(4, MediaGrouping.organize(listOf(a, b, c, d)).size)
    }
}
