package app.universalmedia.media.detection

import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.MediaFormat

/** The user's choice of format and resolution for the list of found media. Null = any. */
data class MediaFilter(val format: MediaFormat? = null, val height: Int? = null) {
    val isActive: Boolean get() = format != null || height != null

    /** Only the matching qualities of [item]; null when it has none. */
    fun apply(item: DetectedMedia): DetectedMedia? {
        if (!isActive) return item
        val variants = item.variants.filter { (format == null || it.format == format) && (height == null || it.height == height) }
        if (variants.isEmpty()) return null
        val first = variants.first()
        val sameSource = first.format == item.format && (first.manifestUrl != null || first.url == item.mediaUrl)
        return item.copy(variants = variants, format = first.format, mediaUrl = if (sameSource) item.mediaUrl else first.manifestUrl ?: first.url)
    }

    companion object {
        fun formatsIn(items: List<DetectedMedia>): List<MediaFormat> = items.flatMap { i -> i.variants.map { it.format } }.distinct().sortedBy { it.ordinal }
        fun heightsIn(items: List<DetectedMedia>): List<Int> = items.flatMap { i -> i.variants.mapNotNull { it.height } }.distinct().sortedDescending()
    }
}
