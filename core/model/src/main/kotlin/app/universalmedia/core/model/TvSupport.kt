package app.universalmedia.core.model

/** How a saved video was made, as far as a TV cares. */
data class VideoFacts(
    val videoMime: String?,
    /** Android's codec profile number, when known. */
    val profile: Int? = null,
    val width: Int = 0,
    val height: Int = 0,
    /** Quarter turns a player has to apply, in degrees; many TVs ignore it. */
    val rotation: Int = 0,
    val audioMime: String? = null,
)

/**
 * What practically every TV plays: H.264 up to 1920×1080 with AAC, MP3 or Dolby sound in an MP4.
 * Newer formats (HEVC, VP9, AV1) work only on some, mostly 4K, models, and a TV gives no way to ask.
 */
object TvSupport {
    private const val AVC = "video/avc"
    private val tvAudio = setOf("audio/mp4a-latm", "audio/mpeg", "audio/ac3", "audio/eac3")

    // 10-bit and extra-colour kinds of H.264, which TVs' H.264 decoders don't take.
    private const val AVC_HIGH10 = 0x10
    private const val AVC_HIGH422 = 0x20
    private const val AVC_HIGH444 = 0x40

    /** Why many TVs won't play this, in plain words; null when it should play anywhere. */
    fun problem(f: VideoFacts): String? {
        val video = f.videoMime ?: return null
        if (video != AVC) return "${name(video)} video, which only some newer TVs play"
        if (f.profile == AVC_HIGH10 || f.profile == AVC_HIGH422 || f.profile == AVC_HIGH444) return "a high-colour kind of H.264 that TVs don't play"
        if (f.width > 1920 || f.height > 1088) {
            return if (f.height > f.width && f.height <= 1920) "an upright video taller than most TVs accept" else "${f.width}×${f.height}, more than many TVs accept"
        }
        if (f.audioMime != null && f.audioMime !in tvAudio) return "${name(f.audioMime)} sound, which many TVs can't play in an MP4"
        return null
    }

    /**
     * Picture size for the TV version: never larger than the original or than 1920×1080. Upright
     * videos get a wide frame with bars at the sides, because TVs often ignore "turn this" marks.
     */
    fun frame(f: VideoFacts): Pair<Int, Int> {
        val turned = f.rotation % 180 != 0
        val w = (if (turned) f.height else f.width).takeIf { it > 0 } ?: 1920
        val h = (if (turned) f.width else f.height).takeIf { it > 0 } ?: 1080
        fun even(v: Double) = (v / 2).toInt().coerceAtLeast(1) * 2
        if (h > w) {
            val height = minOf(h, 1080)
            return minOf(even(height * 16.0 / 9), 1920) to even(height.toDouble())
        }
        val scale = minOf(1.0, 1920.0 / w, 1080.0 / h)
        return even(w * scale) to even(h * scale)
    }

    fun name(mime: String): String = when (mime) {
        AVC -> "H.264"
        "video/hevc" -> "HEVC (H.265)"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/x-vnd.on2.vp8" -> "VP8"
        "video/av01" -> "AV1"
        "video/dolby-vision" -> "Dolby Vision"
        "video/mp4v-es" -> "MPEG-4"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        else -> mime.substringAfter('/').uppercase()
    }
}
