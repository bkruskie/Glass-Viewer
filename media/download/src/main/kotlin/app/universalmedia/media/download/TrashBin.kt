package app.universalmedia.media.download

import android.content.Context
import android.net.Uri
import app.universalmedia.core.database.MediaItemDao
import app.universalmedia.core.database.MediaItemEntity
import app.universalmedia.core.model.RecentlyDeleted
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Erases "Recently deleted" items for good. Until then their files stay where they were, inside
 * the app's private storage; only the library entry is hidden.
 */
object TrashBin {
    /** Erases everything whose 30 days are up. */
    suspend fun eraseExpired(context: Context, dao: MediaItemDao, now: Long = System.currentTimeMillis()) {
        dao.deletedBefore(RecentlyDeleted.cutoff(now)).forEach { erase(context, dao, it) }
    }

    /** Deletes the file, its pictures and its entry. False (and nothing forgotten) if the file is still there. */
    suspend fun erase(context: Context, dao: MediaItemDao, item: MediaItemEntity): Boolean = withContext(Dispatchers.IO) {
        val uri = Uri.parse(item.uri)
        val deleted = runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
        val gone = deleted || runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.close() }.isFailure
        if (gone) {
            listOfNotNull(item.thumbnailPath, item.coverPath).filter { it.isNotEmpty() }.forEach { runCatching { File(it).delete() } }
            TvVersions.forget(context, item.id)
            dao.delete(item.id)
        }
        gone
    }
}
