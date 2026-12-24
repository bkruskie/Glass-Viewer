package app.universalmedia.core.model

/** How long deleted items can be brought back. */
object RecentlyDeleted {
    const val KEEP_DAYS = 30
    private const val DAY_MS = 86_400_000L

    /** Items deleted at or before this moment are due to be erased. */
    fun cutoff(now: Long): Long = now - KEEP_DAYS * DAY_MS

    /** Whole days left, counting a part day as one; 0 when it's due. */
    fun daysLeft(deletedAt: Long, now: Long): Int {
        val left = deletedAt + KEEP_DAYS * DAY_MS - now
        return if (left <= 0) 0 else ((left + DAY_MS - 1) / DAY_MS).toInt().coerceAtMost(KEEP_DAYS)
    }
}
