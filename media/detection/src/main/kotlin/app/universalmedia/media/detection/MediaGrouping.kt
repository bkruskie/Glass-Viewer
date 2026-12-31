package app.universalmedia.media.detection

import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.MediaKind
import app.universalmedia.core.model.MediaVariant

/**
 * Turns the raw list of finds on a page into one entry per video, each with its
 * qualities sorted best first:
 *  - quality playlists already listed by a stream's master are folded into it;
 *  - files that differ only by a resolution in their link ("…_720p.mp4",
 *    "…/1080/…") become one entry with several qualities;
 *  - resolutions are read from links when the source doesn't state them;
 *  - videos come first (highest quality first), then audio.
 */
object MediaGrouping {

    private val resolutionToken = Regex("(?<![0-9A-Za-z])(2160|1440|1080|720|540|480|360|240|144)[pP]?(?![0-9])")

    /** Resolution in a link, e.g. 720 for ".../720p/index.m3u8" or "clip_1080.mp4". */
    fun heightFromUrl(url: String): Int? {
        val path = url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/', "")
        return resolutionToken.findAll(path).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    }

    fun organize(items: List<DetectedMedia>): List<DetectedMedia> {
        if (items.isEmpty()) return items

        // 1. Fold entries that are just one quality of another entry's stream.
        val listed = items.flatMap { item -> item.variants.filter { it.url != item.mediaUrl }.map { it.url } }.toHashSet()
        val remaining = items.filter { it.variants.size > 1 || it.mediaUrl !in listed }

        // 2. Fill in resolutions from links.
        val withHeights = remaining.map { item ->
            val variants = item.variants.ifEmpty { listOf(MediaVariant(url = item.mediaUrl, format = item.format)) }
                .map { v -> if (v.height != null || v.audioOnly) v else v.copy(height = heightFromUrl(v.url)) }
            item.copy(variants = variants)
        }

        // 3. Merge single-quality entries that are the same video at different resolutions.
        val merged = mutableListOf<DetectedMedia>()
        val groups = LinkedHashMap<String, MutableList<DetectedMedia>>()
        for (item in withHeights) {
            val single = item.variants.singleOrNull()
            val key = if (single?.height != null && item.variants.size == 1) groupKey(item, single.url) else null
            if (key == null) merged += item else groups.getOrPut(key) { mutableListOf() } += item
        }
        for (group in groups.values) {
            if (group.size == 1) {
                merged += group.single()
                continue
            }
            val variants = group.map { it.variants.single() }
                .distinctBy { it.height }
                .sortedWith(byQuality)
            val best = group.first { it.variants.single().url == variants.first().url }
            merged += best.copy(
                mediaUrl = variants.first().url,
                variants = variants,
                durationMs = group.firstNotNullOfOrNull { it.durationMs },
                title = group.firstNotNullOfOrNull { it.title?.takeIf(String::isNotBlank) } ?: best.title,
                thumbnailUrl = group.firstNotNullOfOrNull { it.thumbnailUrl },
            )
        }

        // 3b. Fold the same video found again under another server name or a fresh link.
        val distinct = mutableListOf<Pair<Identity, DetectedMedia>>()
        for (item in merged) {
            val id = identityOf(item)
            val at = distinct.indexOfFirst { sameVideo(it.first, id) }
            if (at < 0) distinct += id to item else distinct[at] = mergeRepeat(distinct[at].second, item).let { identityOf(it) to it }
        }
        merged.clear()
        distinct.mapTo(merged) { it.second }

        // 4. Fold duplicate detections of the same video (same title, host, length and qualities —
        //    e.g. the same short re-detected with a fresh token) into one card. Different videos
        //    that merely share a generic title are left separate.
        val byDup = LinkedHashMap<String, MutableList<DetectedMedia>>()
        val titleMerged = mutableListOf<DetectedMedia>()
        for (item in merged) {
            val key = duplicateKey(item)
            if (key == null) titleMerged += item else byDup.getOrPut(key) { mutableListOf() } += item
        }
        for (group in byDup.values) {
            titleMerged += if (group.size == 1) group.single() else mergeSameTitle(group)
        }

        // 5. Put the preferred download first inside each card (MP4/progressive before a stream),
        //    then order the list: videos with a downloadable file first, by quality, then audio.
        return titleMerged
            .map { it.copy(variants = it.variants.sortedWith(byQuality)) }
            .sortedWith(
                compareBy<DetectedMedia> { if (isAudio(it)) 1 else 0 }
                    .thenBy { if (hasFileVariant(it)) 0 else 1 }
                    .thenByDescending { it.variants.firstOrNull()?.height ?: 0 }
                    .thenByDescending { it.variants.size },
            )
    }

    private class Identity(val paths: Set<String>, val ids: Set<String>, val durationMs: Long?, val audio: Boolean)

    private fun identityOf(item: DetectedMedia): Identity {
        val paths = urlsOf(item).map(PageRecords::pathOf).filter { it.isNotEmpty() }.toSet()
        return Identity(paths, PlayingNow.idsIn(PageRecords.pathOf(item.mediaUrl)), item.durationMs?.takeIf { it > 0 }, isAudio(item))
    }

    private fun sameVideo(a: Identity, b: Identity): Boolean {
        if (a.audio || b.audio) return false
        val lengthsKnown = a.durationMs != null && b.durationMs != null
        val sameLength = lengthsKnown && kotlin.math.abs(a.durationMs!! - b.durationMs!!) <= 1_000
        if (lengthsKnown && !sameLength) return false
        val sharedPath = a.paths.any { it in b.paths }
        // A path alone can be generic ("/play.mp4?id=…"), and an id alone can be a user's folder.
        return if (sharedPath) sameLength || a.ids.isNotEmpty() else sameLength && a.ids.isNotEmpty() && a.ids == b.ids
    }

    /** True when both entries are the same video, whatever server or expiring link they came from. */
    fun sameVideo(a: DetectedMedia, b: DetectedMedia): Boolean = sameVideo(identityOf(a), identityOf(b))

    /** [again] adds only qualities [first] doesn't have; its links to the same ones are repeats. */
    private fun mergeRepeat(first: DetectedMedia, again: DetectedMedia): DetectedMedia {
        val have = first.variants.map { Triple(it.format, it.height, it.audioOnly) }.toSet()
        val extra = again.variants.filter { it.height != null && Triple(it.format, it.height, it.audioOnly) !in have }
        return first.copy(
            variants = first.variants + extra,
            durationMs = first.durationMs ?: again.durationMs,
            thumbnailUrl = first.thumbnailUrl ?: again.thumbnailUrl,
        )
    }

    /** Combines same-title entries: all qualities together, an MP4/file chosen as the default. */
    private fun mergeSameTitle(group: List<DetectedMedia>): DetectedMedia {
        val variants = group.flatMap { it.variants }.distinctBy { it.url }.sortedWith(byQuality)
        val primaryVariant = variants.firstOrNull { !isStream(it) } ?: variants.first()
        val base = group.firstOrNull { it.variants.any { v -> v.url == primaryVariant.url } } ?: group.first()
        return base.copy(
            mediaUrl = primaryVariant.manifestUrl ?: primaryVariant.url,
            format = primaryVariant.format,
            variants = variants,
            durationMs = group.firstNotNullOfOrNull { it.durationMs },
            title = group.firstNotNullOfOrNull { it.title?.takeIf(String::isNotBlank) } ?: base.title,
            thumbnailUrl = group.firstNotNullOfOrNull { it.thumbnailUrl },
        )
    }

    private fun isStream(v: MediaVariant): Boolean = v.format.kind == MediaKind.STREAM_MANIFEST
    private fun hasFileVariant(m: DetectedMedia): Boolean = m.variants.any { !isStream(it) && !it.audioOnly }

    /** A title reduced for grouping: site suffix dropped, spacing and case normalized. Null if too generic. */
    private fun normalizeTitle(title: String?): String? {
        val t = title?.substringBeforeLast('|')?.trim()?.lowercase()?.replace(Regex("\\s+"), " ") ?: return null
        return t.takeIf { it.length >= 4 }
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://", "").substringBefore('/').substringBefore(':').removePrefix("www.")

    /**
     * Identifies a video strongly enough that two detections sharing this key are the same clip,
     * not two different clips with a similar title: normalized title + host + length + the sorted heights.
     * Null (don't fold) for audio or when the title is too generic to trust.
     */
    private fun duplicateKey(item: DetectedMedia): String? {
        if (isAudio(item)) return null
        val title = normalizeTitle(item.title) ?: return null
        // Clips on one page often share its title, so the length and the qualities must both be
        // known and equal; otherwise a different video would be hidden inside this card.
        val seconds = item.durationMs?.takeIf { it > 0 }?.div(1000) ?: return null
        val heights = item.variants.mapNotNull { it.height }.sorted().takeIf { it.isNotEmpty() } ?: return null
        // Different ids in the links mean different videos, however alike the rest is (feeds share one title).
        val ids = PlayingNow.idsIn(PageRecords.pathOf(item.mediaUrl)).sorted().joinToString(",")
        return title + "|" + ids + "|" + hostOf(item.mediaUrl) + "|" + seconds + "|" + heights.joinToString(",")
    }

    fun isAudio(media: DetectedMedia): Boolean =
        media.format.kind == MediaKind.AUDIO || (media.variants.isNotEmpty() && media.variants.all { it.audioOnly })

    /** Every URL an organized entry stands for (used to hide it as a whole). */
    fun urlsOf(media: DetectedMedia): Set<String> = (media.variants.map { it.url } + media.mediaUrl).toSet()

    // Video before audio; a downloadable file (MP4/WebM…) before a stream; then by quality.
    // This puts the best MP4 first in each card, so Save defaults to it with streams as fallback.
    private val newerCodec = Regex("(^|[ ,])(hvc1|hev1|dvh1|dvhe|vp0?9|av01)", RegexOption.IGNORE_CASE)
    private val byQuality = compareBy<MediaVariant> { it.audioOnly }
        .thenBy { if (it.format.kind == MediaKind.STREAM_MANIFEST) 1 else 0 }
        .thenByDescending { it.height ?: 0 }
        // At the same resolution, H.264 first: it plays on every TV; the newer ones don't.
        .thenBy { v -> if (newerCodec.containsMatchIn(v.codecs.orEmpty())) 1 else 0 }
        .thenByDescending { it.bitrate ?: 0L }
        .thenByDescending { it.estimatedBytes ?: 0L }

    private fun groupKey(item: DetectedMedia, url: String): String? {
        val path = url.substringBefore('?').substringBefore('#')
        if (resolutionToken.find(path) == null) return null
        return item.format.name + "|" + (item.pageUrl ?: "") + "|" + resolutionToken.replace(path, "{h}")
    }
}
