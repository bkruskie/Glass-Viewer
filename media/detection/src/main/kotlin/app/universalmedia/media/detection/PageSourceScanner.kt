package app.universalmedia.media.detection

/**
 * Finds stream links that a page embeds in its own HTML or player configuration
 * (common on video sites, which list their HLS/DASH manifests in inline JSON
 * before playback starts). Only manifests are collected: whole-file links on a
 * page are often thumbnails or previews of other videos, and real files are
 * still caught when the player loads them.
 */
object PageSourceScanner {

    private const val MAX_RESULTS = 24

    private val manifestUrl = Regex(
        "https?://[^\\s\"'<>\\\\]+?\\.(?:m3u8|mpd)(?:\\?[^\\s\"'<>\\\\]*)?(?=[\\s\"'<>\\\\,)]|$)",
        RegexOption.IGNORE_CASE,
    )

    // Whole-file video URLs (what many video-site players list in their config before playback).
    private val fileUrl = Regex(
        "https?://[^\\s\"'<>\\\\]+?\\.(?:mp4|m4v|webm|mov|mkv|flv|f4v|ogv)(?:\\?[^\\s\"'<>\\\\]*)?(?=[\\s\"'<>\\\\,)]|$)",
        RegexOption.IGNORE_CASE,
    )

    // Paths that are previews/sprites/posters rather than the video itself.
    private val notTheVideo = Regex(
        "(?:thumb|sprite|poster|screenshot|preview|/images?/|/img/|cover|avatar|logo|icon)",
        RegexOption.IGNORE_CASE,
    )

    /** A hover preview, sprite or picture rather than the video itself. */
    internal fun isPreview(url: String): Boolean = notTheVideo.containsMatchIn(url.substringAfter("://"))

    fun findManifestUrls(html: String): List<String> {
        val text = unescape(html)
        return manifestUrl.findAll(text)
            .map { it.value.trimEnd('.', ',', ';') }
            .filter { UrlUtils.isHttp(it) }
            .distinct()
            .take(MAX_RESULTS)
            .toList()
    }

    /**
     * Whole-file video links a page lists in its player configuration. Previews, sprites and
     * posters are filtered out; any real file the player later loads is still caught by the
     * normal request monitoring, so missing one here is harmless.
     */
    fun findFileUrls(html: String): List<String> {
        val text = unescape(html)
        return fileUrl.findAll(text)
            .map { it.value.trimEnd('.', ',', ';') }
            .filter { UrlUtils.isHttp(it) && !notTheVideo.containsMatchIn(it) }
            .distinct()
            .take(MAX_RESULTS)
            .toList()
    }

    /** Undoes the escaping used when links sit inside JSON or HTML attributes. */
    internal fun unescape(s: String): String = s
        .replace("\\/", "/")
        .replace("\\u002F", "/", ignoreCase = true)
        .replace("\\u0026", "&", ignoreCase = true)
        .replace("\\u003D", "=", ignoreCase = true)
        .replace("&amp;", "&")
        .replace("&#x2F;", "/", ignoreCase = true)
        .replace("&#47;", "/")
}
