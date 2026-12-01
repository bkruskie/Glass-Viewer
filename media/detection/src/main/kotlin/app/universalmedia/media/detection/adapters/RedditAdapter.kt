package app.universalmedia.media.detection.adapters

import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.MediaFormat
import app.universalmedia.core.model.MediaVariant
import app.universalmedia.media.detection.FetchResult
import app.universalmedia.media.detection.GenericMediaAdapter
import app.universalmedia.media.detection.ManifestFetcher
import app.universalmedia.media.detection.MiniJsonAccess
import app.universalmedia.media.detection.ResolveRequest
import app.universalmedia.media.detection.ResolveResult
import app.universalmedia.media.detection.SiteAdapter
import app.universalmedia.media.detection.UrlUtils

/**
 * Reddit's hosted video (v.redd.it). Public posts expose their video as an open DASH
 * manifest; this adapter finds it from a post link (…/comments/…) via Reddit's public
 * JSON, or straight from a v.redd.it link. The DASH manifest carries both the video
 * and its separate audio track, which the player and download engine combine.
 *
 * Only public posts are read. A private or removed post returns nothing rather than any
 * attempt to reach restricted content.
 */
class RedditAdapter(
    private val fetcher: ManifestFetcher,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : SiteAdapter {
    override val id = "reddit"
    override val displayName = "Reddit"

    private val vReddit = Regex("^https?://v\\.redd\\.it/([A-Za-z0-9]+)/?(?:[?#].*)?$", RegexOption.IGNORE_CASE)
    private val postPath = Regex("/(?:r/[^/]+/)?comments/[A-Za-z0-9]+", RegexOption.IGNORE_CASE)

    override fun matches(url: String): Boolean {
        if (!UrlUtils.isHttp(url)) return false
        if (vReddit.containsMatchIn(url)) return true
        val host = UrlUtils.hostOf(url) ?: return false
        return (host == "reddit.com" || host.endsWith(".reddit.com")) && postPath.containsMatchIn(url)
    }

    override suspend fun resolve(request: ResolveRequest): ResolveResult {
        vReddit.find(request.url)?.let { m ->
            return single(dashOf(m.groupValues[1]), request, title = request.pageTitle)
        }

        // Reddit serves a public JSON view of any post by appending .json to its URL.
        val jsonUrl = request.url.substringBefore('?').substringBefore('#').trimEnd('/') + ".json"
        val body = when (val r = fetcher.fetch(jsonUrl, mapOf("Accept" to "application/json"))) {
            is FetchResult.Success -> r.body
            else -> return ResolveResult.NotMedia // private, removed, or rate-limited: nothing to show
        }

        val root = MiniJsonAccess.parse(body) ?: return ResolveResult.NotMedia
        val post = firstPost(root) ?: return ResolveResult.NotMedia
        val title = MiniJsonAccess.str(post, "title") ?: request.pageTitle

        val reddit = MiniJsonAccess.obj(MiniJsonAccess.obj(post, "secure_media"), "reddit_video")
            ?: MiniJsonAccess.obj(MiniJsonAccess.obj(post, "media"), "reddit_video")
        val dash = reddit?.let { MiniJsonAccess.str(it, "dash_url") }
            ?: reddit?.let { MiniJsonAccess.str(it, "fallback_url") }
                ?.let { fb -> Regex("v\\.redd\\.it/([A-Za-z0-9]+)").find(fb)?.groupValues?.get(1)?.let(::dashOf) }
            ?: return ResolveResult.NotMedia

        val durationMs = reddit.let { MiniJsonAccess.num(it, "duration") }?.let { (it * 1000).toLong() }
        return single(dash, request, title, durationMs)
    }

    private fun dashOf(id: String) = "https://v.redd.it/$id/DASHPlaylist.mpd"

    private fun single(
        url: String,
        request: ResolveRequest,
        title: String?,
        durationMs: Long? = null,
    ): ResolveResult = ResolveResult.Found(
        listOf(
            DetectedMedia(
                id = GenericMediaAdapter.idFor(url),
                mediaUrl = url,
                format = MediaFormat.DASH,
                origin = request.origin,
                detectedAtMillis = clock(),
                pageUrl = request.url,
                title = title?.takeIf { it.isNotBlank() } ?: "Reddit video",
                sourceHost = "v.redd.it",
                durationMs = durationMs,
                variants = listOf(MediaVariant(url = url, format = MediaFormat.DASH)),
            ),
        ),
    )

    /** The post object sits at listing[0].data.children[0].data; tolerate the single-object form too. */
    private fun firstPost(root: Any?): Map<String, Any?>? {
        val listing = (root as? List<*>)?.firstOrNull() ?: root
        val data = MiniJsonAccess.obj(listing as? Map<String, Any?> ?: return null, "data") ?: return null
        val child = MiniJsonAccess.arr(data, "children").firstOrNull() ?: return null
        return MiniJsonAccess.obj(child, "data")
    }
}
