package app.universalmedia.media.detection.adapters

import app.universalmedia.core.model.Availability
import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.MediaFormat
import app.universalmedia.core.model.MediaVariant
import app.universalmedia.media.detection.AvailabilityPolicy
import app.universalmedia.media.detection.FetchResult
import app.universalmedia.media.detection.GenericMediaAdapter
import app.universalmedia.media.detection.ManifestFetcher
import app.universalmedia.media.detection.MediaUrlClassifier
import app.universalmedia.media.detection.PageMetadata
import app.universalmedia.media.detection.PageSourceScanner
import app.universalmedia.media.detection.ResolveRequest
import app.universalmedia.media.detection.ResolveResult
import app.universalmedia.media.detection.SiteAdapter
import app.universalmedia.media.detection.UrlUtils

/**
 * A site-agnostic adapter for "watch pages": ordinary video pages that don't have a
 * dedicated adapter. It fetches the page's own HTML and reads the media the page
 * openly declares about itself, the standard ways sites expose it to players, search
 * engines and link previews (Open Graph `og:video`, Twitter cards, schema.org
 * `VideoObject`, `<video>`/`<source>`, and the HLS/DASH manifests listed in inline
 * player configuration). This is what lets detection reach the long tail of sites
 * without a hand-written integration for each one.
 *
 * It only looks at information the site publishes in its own page. It never signs in,
 * guesses private URLs, or works around a paywall: a page that gates its video behind
 * a login simply yields nothing here (or a clear "sign-in required" when the server
 * says so).
 */
class GenericWatchPageAdapter(
    private val fetcher: ManifestFetcher,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : SiteAdapter {
    override val id = "watch-page"
    override val displayName = "Web video page"

    // Path/subdomain shapes that overwhelmingly belong to a single video's page.
    // Kept deliberately narrow so the app doesn't fetch the HTML of every page you open.
    private val watchSegments = setOf(
        "watch", "video", "videos", "v", "embed", "player", "clip", "clips", "movie", "episode",
    )
    private val watchSubdomains = setOf("v", "media", "stream", "video", "videos", "player", "watch")

    override fun matches(url: String): Boolean {
        if (!UrlUtils.isHttp(url)) return false
        // Only pages. Files, manifests and stream pieces belong to the media adapter.
        if (MediaUrlClassifier.classify(url) != MediaUrlClassifier.Result.NotMedia) return false
        val host = UrlUtils.hostOf(url) ?: return false
        val sub = host.substringBefore('.')
        val path = url.substringAfter("://").substringAfter('/', "").substringBefore('#')
        val segments = path.substringBefore('?').split('/').filter { it.isNotBlank() }
        val query = path.substringAfter('?', "")
        return sub in watchSubdomains ||
            segments.any { it.lowercase() in watchSegments } ||
            Regex("(^|&)(v|video|vid|clip|media)=").containsMatchIn(query)
    }

    override suspend fun resolve(request: ResolveRequest): ResolveResult {
        val html = when (val r = fetcher.fetch(request.url, request.effectiveHeaders + ("Accept" to "text/html"))) {
            is FetchResult.Success -> r.body.take(MAX_HTML_CHARS) // what a page declares sits near the top
            is FetchResult.HttpError ->
                return if (r.code == 401 || r.code == 403) {
                    ResolveResult.Unavailable(Availability.AUTH_REQUIRED, AvailabilityPolicy.explainHttpStatus(r.code))
                } else {
                    ResolveResult.NotMedia
                }
            is FetchResult.Failure -> return ResolveResult.NotMedia
        }

        val declared = PageMetadata.read(html, request.url)
        // Manifests the page lists inline (HLS/DASH) plus the files it declares as its own.
        val candidateUrls = LinkedHashSet<String>().apply {
            addAll(PageSourceScanner.findManifestUrls(html))
            addAll(declared.urls)
            // Progressive files listed in the player config (common on video/tube sites).
            addAll(PageSourceScanner.findFileUrls(html))
        }

        val variants = candidateUrls.mapNotNull { url ->
            val classified = MediaUrlClassifier.classify(url)
            if (!MediaUrlClassifier.isActionable(classified)) return@mapNotNull null
            val format = (classified as MediaUrlClassifier.Result.Media).format
            url to format
        }

        // Prefer a stream manifest as the primary source, else the first progressive file.
        val primary = variants.firstOrNull { it.second == MediaFormat.HLS || it.second == MediaFormat.DASH }
            ?: variants.firstOrNull()
            ?: return ResolveResult.NotMedia

        val host = UrlUtils.hostOf(request.url)
        val title = declared.title
            ?: request.pageTitle?.takeIf { it.isNotBlank() }
            ?: UrlUtils.fileNameOf(primary.first)

        // Each distinct source becomes its own entry; the download engine expands a
        // manifest into qualities when the file is saved.
        val media = variants.distinctBy { it.first }.take(MAX_SOURCES).map { (url, format) ->
            DetectedMedia(
                id = GenericMediaAdapter.idFor(url),
                mediaUrl = url,
                format = format,
                origin = request.origin,
                detectedAtMillis = clock(),
                pageUrl = request.url,
                title = title,
                sourceHost = host,
                durationMs = declared.durationMs,
                thumbnailUrl = declared.posterUrl,
                variants = listOf(MediaVariant(url = url, format = format)),
            )
        }
        return ResolveResult.Found(media)
    }

    private companion object {
        const val MAX_SOURCES = 8
        const val MAX_HTML_CHARS = 1_500_000
    }
}
