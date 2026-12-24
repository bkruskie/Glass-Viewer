package app.universalmedia.media.detection

import app.universalmedia.core.model.DetectedMedia
import kotlin.math.abs

/** What a page's script says about the video on screen right now. */
data class NowPlaying(
    /** The element's own address; often "blob:", which says nothing about the real source. */
    val src: String?,
    val durationMs: Long?,
    /** Attributes and picture addresses found right around the video. */
    val hints: String = "",
    val poster: String? = null,
    val title: String? = null,
    val pageUrl: String? = null,
)

/** The media to list, and which one (always first in [items]) is on screen, if known. */
data class ArrangedMedia(val items: List<DetectedMedia>, val playing: DetectedMedia?)

/**
 * Finds the video being watched among everything a page loaded. Feeds of short videos load
 * several ahead and often switch without a new page, so the newest or sharpest find is
 * usually not the one on screen.
 */
object PlayingNow {

    /**
     * @param current finds since the address last changed
     * @param earlier finds from before that, on the same page load (feeds load the next video early)
     */
    fun arrange(current: List<DetectedMedia>, earlier: List<DetectedMedia>, playing: NowPlaying?, pageTitle: String? = null): ArrangedMedia {
        val listed = MediaGrouping.organize(current)
        val everything = if (earlier.isEmpty()) listed else MediaGrouping.organize(current + earlier)
        val match = playing?.let { pick(everything, it) }
        if (match != null) {
            val urls = MediaGrouping.urlsOf(match)
            // Something loaded ahead was named after the video before it; use the name showing now.
            val loadedAhead = current.none { it.mediaUrl in urls }
            val title = playing.title?.takeIf { it.isNotBlank() } ?: pageTitle?.takeIf { loadedAhead && it.isNotBlank() } ?: match.title
            val shown = match.copy(title = title, thumbnailUrl = match.thumbnailUrl ?: playing.poster?.takeIf { it.startsWith("http") })
            return ArrangedMedia(listOf(shown) + listed.filter { item -> MediaGrouping.urlsOf(item).none { it in urls } }, shown)
        }
        if (listed.any { !MediaGrouping.isAudio(it) } || earlier.isEmpty()) return ArrangedMedia(listed, null)
        // Nothing found since the switch: what was loaded just before is the best guess, newest first.
        val urls = listed.flatMap { MediaGrouping.urlsOf(it) }.toSet()
        val recent = MediaGrouping.organize(earlier).filter { item -> MediaGrouping.urlsOf(item).none { it in urls } }
            .sortedByDescending { it.detectedAtMillis }.take(MAX_GUESSES)
        return ArrangedMedia(recent + listed, null)
    }

    /** The one entry that is what's playing, or null when it can't be told apart with confidence. */
    fun pick(items: List<DetectedMedia>, playing: NowPlaying): DetectedMedia? {
        val videos = items.filterNot(MediaGrouping::isAudio)
        val src = playing.src?.substringBefore('#')?.takeIf { it.startsWith("http") }
        if (src != null) videos.firstOrNull { item -> MediaGrouping.urlsOf(item).any { it.substringBefore('#') == src } }?.let { return it }

        // A clearly different length rules an entry out, whatever else matches.
        val length = playing.durationMs?.takeIf { it > 0 }
        val possible = videos.filter { v ->
            val d = v.durationMs
            length == null || d == null || d <= 0 || abs(d - length) <= RULED_OUT_MS
        }
        val sameLength = possible.filter { v -> length != null && v.durationMs != null && abs(v.durationMs!! - length) <= SAME_LENGTH_MS }
        val ids = idsIn(playing.hints + " " + playing.poster.orEmpty() + " " + playing.pageUrl.orEmpty())
        val paths = videos.associateWith { v -> MediaGrouping.urlsOf(v).map { it.substringBefore('?') } }
        val points = possible.associateWith { v ->
            // An id only counts when it belongs to this entry alone; shared ones are folders or users.
            val own = ids.count { id -> paths.getValue(v).any { hasId(it, id) } && videos.count { o -> paths.getValue(o).any { hasId(it, id) } } == 1 }
            (if (own > 0) 2 else 0) + (if (sameLength.size == 1 && sameLength.single() === v) 1 else 0)
        }
        val best = points.values.maxOrNull() ?: return null
        return if (best == 0) null else points.filterValues { it == best }.keys.singleOrNull()
    }

    private val digits = Regex("(?<!\\d)\\d{7,}(?!\\d)")
    private val dateOrTime = Regex("(19|20)\\d{2}(0[1-9]|1[0-2])([0-2]\\d|3[01])|1[5-9]\\d{8}|1[5-9]\\d{11}")
    private val mixed = Regex("(?<![A-Za-z0-9])(?=[A-Za-z0-9]*\\d)(?=[A-Za-z0-9]*[A-Za-z])[A-Za-z0-9]{10,}(?![A-Za-z0-9])")

    /** Long numbers and codes that look like a video's id; not dates or timestamps. */
    internal fun idsIn(text: String): Set<String> =
        (digits.findAll(text).map { it.value }.filterNot { dateOrTime.matches(it) } + mixed.findAll(text).map { it.value }).toSet()

    private fun hasId(path: String, id: String): Boolean {
        var i = path.indexOf(id)
        while (i >= 0) {
            val before = path.getOrNull(i - 1)
            val after = path.getOrNull(i + id.length)
            if (before?.isLetterOrDigit() != true && after?.isLetterOrDigit() != true) return true
            i = path.indexOf(id, i + 1)
        }
        return false
    }

    private const val SAME_LENGTH_MS = 1_000L
    private const val RULED_OUT_MS = 3_000L
    private const val MAX_GUESSES = 5
}
