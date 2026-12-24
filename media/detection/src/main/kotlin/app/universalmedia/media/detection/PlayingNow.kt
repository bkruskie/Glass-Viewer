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
    /** A small picture of what is on screen ("data:image/jpeg;base64,…"), when the page allows one. */
    val frame: String? = null,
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
    fun arrange(
        current: List<DetectedMedia>,
        earlier: List<DetectedMedia>,
        playing: NowPlaying?,
        pageTitle: String? = null,
        records: List<PageRecord> = emptyList(),
    ): ArrangedMedia {
        val described = describer(records)
        val listed = MediaGrouping.organize(current.map(described))
        val everything = if (earlier.isEmpty()) listed else MediaGrouping.organize((current + earlier).map(described))
        val match = playing?.let { pick(everything, it, records) }
        if (match != null) {
            val urls = MediaGrouping.urlsOf(match)
            // Something loaded ahead was named after the video before it; use the name showing now.
            val loadedAhead = current.none { it.mediaUrl in urls }
            val ownTitle = recordOf(match, records)?.title
            val title = ownTitle ?: playing.title?.takeIf { it.isNotBlank() } ?: pageTitle?.takeIf { loadedAhead && it.isNotBlank() } ?: match.title
            val shown = match.copy(title = title, thumbnailUrl = playing.frame ?: match.thumbnailUrl ?: playing.poster?.takeIf { it.startsWith("http") })
            return ArrangedMedia(listOf(shown) + listed.filter { item -> MediaGrouping.urlsOf(item).none { it in urls } && !MediaGrouping.sameVideo(item, match) }, shown)
        }
        if (listed.any { !MediaGrouping.isAudio(it) } || earlier.isEmpty()) {
            // Can't tell for sure: put the ones whose length is closest to what's on screen at the top.
            val length = playing?.durationMs ?: return ArrangedMedia(listed, null)
            return ArrangedMedia(
                listed.sortedBy { item -> item.durationMs?.takeIf { !MediaGrouping.isAudio(item) }?.let { abs(it - length) } ?: Long.MAX_VALUE },
                null,
            )
        }
        // Nothing found since the switch: what was loaded just before is the best guess, newest first.
        val urls = listed.flatMap { MediaGrouping.urlsOf(it) }.toSet()
        val recent = MediaGrouping.organize(earlier).filter { item -> MediaGrouping.urlsOf(item).none { it in urls } }
            .sortedByDescending { it.detectedAtMillis }.take(MAX_GUESSES)
        return ArrangedMedia(recent + listed, null)
    }

    /** The one entry that is what's playing, or null when it can't be told apart with confidence. */
    fun pick(items: List<DetectedMedia>, playing: NowPlaying, records: List<PageRecord> = emptyList()): DetectedMedia? {
        val videos = items.filterNot(MediaGrouping::isAudio)
        val src = playing.src?.substringBefore('#')?.takeIf { it.startsWith("http") }
        if (src != null) videos.firstOrNull { item -> MediaGrouping.urlsOf(item).any { it.substringBefore('#') == src } }?.let { return it }

        // A clearly different length rules an entry out, whatever else matches.
        val length = playing.durationMs?.takeIf { it > 0 }
        val possible = videos.filter { v ->
            val d = v.durationMs
            length == null || d == null || d <= 0 || abs(d - length) <= RULED_OUT_MS
        }
        // Players report a stream's length to the millisecond, so even in a long feed one usually stands out.
        val byLength = if (length == null) emptyList() else {
            possible.mapNotNull { v -> v.durationMs?.takeIf { it > 0 }?.let { v to abs(it - length) } }.sortedBy { it.second }
        }
        val closest = byLength.firstOrNull()?.takeIf { (_, off) ->
            off <= SAME_LENGTH_MS && (byLength.getOrNull(1)?.second ?: Long.MAX_VALUE) - off >= STANDS_OUT_MS
        }
        val nearby = playing.hints + " " + playing.poster.orEmpty()
        val ids = idsIn(nearby)
        val fromPage = recordFor(records, PageRecords.keysOf(playing.pageUrl.orEmpty()), length)
        val fromPlayer = recordFor(records, PageRecords.keysOf(nearby) + ids, length)
        val paths = videos.associateWith { v -> MediaGrouping.urlsOf(v).map { it.substringBefore('?') } }
        val points = possible.associateWith { v ->
            // An id only counts when it belongs to this entry alone; shared ones are folders or users.
            val own = ids.count { id -> paths.getValue(v).any { hasId(it, id) } && videos.count { o -> paths.getValue(o).any { hasId(it, id) } } == 1 }
            var score = 0
            if (own > 0 || (fromPlayer != null && isRecord(v, fromPlayer))) score += 3
            if (closest?.first === v) score += if (closest.second <= EXACT_LENGTH_MS) 3 else 2
            // Weaker: some feeds leave the first video's address showing while you scroll.
            if (fromPage != null && isRecord(v, fromPage)) score += 2
            score
        }
        val best = points.values.maxOrNull() ?: return null
        return if (best == 0) null else points.filterValues { it == best }.keys.singleOrNull()
    }

    /** The page's own entry for what's on screen, if exactly one fits; its links may not have been looked up yet. */
    fun recordOnScreen(records: List<PageRecord>, playing: NowPlaying): PageRecord? {
        val nearby = playing.hints + " " + playing.poster.orEmpty()
        return recordFor(records, PageRecords.keysOf(nearby) + idsIn(nearby), playing.durationMs)
            ?: recordFor(records, PageRecords.keysOf(playing.pageUrl.orEmpty()), playing.durationMs)
    }

    private fun recordFor(records: List<PageRecord>, keys: Collection<String>, lengthMs: Long?): PageRecord? {
        if (keys.isEmpty()) return null
        val wanted = keys.toSet()
        // A key found in several entries (a user, a tag) says nothing about which one it is.
        val hits = wanted.mapNotNull { k -> records.filter { k in it.keys }.singleOrNull() }.distinct()
        return hits.singleOrNull()?.takeIf { r -> lengthMs == null || r.durationMs == null || abs(r.durationMs - lengthMs) <= RULED_OUT_MS }
    }

    private fun recordOf(item: DetectedMedia, records: List<PageRecord>): PageRecord? = records.firstOrNull { isRecord(item, it) }

    private fun isRecord(item: DetectedMedia, record: PageRecord): Boolean {
        val paths = record.urls.map(PageRecords::pathOf)
        if (MediaGrouping.urlsOf(item).any { PageRecords.pathOf(it) in paths }) return true
        val ids = idsIn(PageRecords.pathOf(item.mediaUrl))
        return ids.isNotEmpty() && item.durationMs != null && record.durationMs != null &&
            abs(item.durationMs!! - record.durationMs) <= RULED_OUT_MS && record.urls.any { idsIn(PageRecords.pathOf(it)) == ids }
    }

    /** Gives finds their own title, picture and length in place of the page's. */
    private fun describer(records: List<PageRecord>): (DetectedMedia) -> DetectedMedia {
        if (records.isEmpty()) return { it }
        return { item ->
            recordOf(item, records)?.let { r ->
                item.copy(title = r.title ?: item.title, thumbnailUrl = r.poster ?: item.thumbnailUrl, durationMs = item.durationMs ?: r.durationMs)
            } ?: item
        }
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
    private const val STANDS_OUT_MS = 150L
    private const val EXACT_LENGTH_MS = 60L
    private const val MAX_GUESSES = 5
}
