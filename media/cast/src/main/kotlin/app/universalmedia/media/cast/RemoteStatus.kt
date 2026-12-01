package app.universalmedia.media.cast

data class RemoteStatus(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val ended: Boolean = false,
)

/** The Roku has no "Play on Roku" player for apps to send video to (newer Roku OS / Roku TVs). */
internal class RokuNoPlayerException : Exception("No Play on Roku player")
