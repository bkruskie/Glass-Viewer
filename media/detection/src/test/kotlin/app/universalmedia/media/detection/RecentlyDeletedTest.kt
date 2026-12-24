package app.universalmedia.media.detection

import app.universalmedia.core.model.RecentlyDeleted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentlyDeletedTest {
    private val day = 86_400_000L
    private val deleted = 1_800_000_000_000L

    @Test
    fun countsDownThirtyDays() {
        assertEquals(30, RecentlyDeleted.daysLeft(deleted, deleted))
        assertEquals(30, RecentlyDeleted.daysLeft(deleted, deleted + 1))
        assertEquals(1, RecentlyDeleted.daysLeft(deleted, deleted + 30 * day - 1))
        assertEquals(0, RecentlyDeleted.daysLeft(deleted, deleted + 30 * day))
    }

    @Test
    fun neverErasedWhileDaysRemain() {
        val justBefore = deleted + 30 * day - 1
        assertTrue(deleted > RecentlyDeleted.cutoff(justBefore))
        assertTrue(deleted <= RecentlyDeleted.cutoff(justBefore + 1))
    }

    @Test
    fun aClockSetBackNeverShowsMoreThanThirty() {
        assertEquals(30, RecentlyDeleted.daysLeft(deleted, deleted - 5 * day))
    }
}
