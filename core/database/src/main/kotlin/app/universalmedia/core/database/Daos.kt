package app.universalmedia.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE url = :url)")
    fun observeIsBookmarked(url: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE url = :url")
    suspend fun deleteByUrl(url: String)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY visitedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE url = :url ORDER BY visitedAt DESC LIMIT 1")
    suspend fun latestFor(url: String): HistoryEntity?

    @Insert
    suspend fun insert(entry: HistoryEntity): Long

    @Query("UPDATE history SET title = :title, visitedAt = :visitedAt WHERE id = :id")
    suspend fun touch(id: Long, title: String, visitedAt: Long)

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM history")
    suspend fun clear()
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun get(id: String): DownloadEntity?

    @Query("SELECT COUNT(*) FROM downloads WHERE mediaUrl = :mediaUrl AND status != 'CANCELLED'")
    suspend fun countForUrl(mediaUrl: String): Int

    @Upsert
    suspend fun upsert(download: DownloadEntity)

    @Query(
        "UPDATE downloads SET status = :status, downloadedBytes = :downloaded, totalBytes = :total, " +
            "errorMessage = :error, updatedAt = :updatedAt WHERE id = :id",
    )
    suspend fun updateProgress(id: String, status: String, downloaded: Long, total: Long?, error: String?, updatedAt: Long)

    @Query("UPDATE downloads SET status = :status, errorMessage = :error, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setStatus(id: String, status: String, error: String?, updatedAt: Long)

    @Query("UPDATE downloads SET resumeState = :state, downloadedBytes = :downloaded, totalBytes = :total, updatedAt = :updatedAt WHERE id = :id")
    suspend fun saveResume(id: String, state: String?, downloaded: Long, total: Long?, updatedAt: Long)

    @Query(
        "UPDATE downloads SET status = 'COMPLETED', destinationUri = :uri, downloadedBytes = :bytes, totalBytes = :bytes, " +
            "fileName = :fileName, mimeType = :mimeType, errorMessage = NULL, resumeState = NULL, updatedAt = :updatedAt WHERE id = :id",
    )
    suspend fun markCompleted(id: String, uri: String, fileName: String, mimeType: String, bytes: Long, updatedAt: Long)

    @Query("UPDATE downloads SET info = :info WHERE id = :id")
    suspend fun setInfo(id: String, info: String?)

    @Query("UPDATE downloads SET thumbnailPath = :path WHERE id = :id")
    suspend fun setThumbnail(id: String, path: String?)

    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'RUNNING')")
    suspend fun active(): List<DownloadEntity>

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinished()
}

@Dao
interface MediaItemDao {
    // Every list leaves out deleted items; only the "Recently deleted" queries below see them.
    @Query("SELECT * FROM media_items WHERE deletedAt IS NULL ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<MediaItemEntity>>

    @Query(
        "SELECT * FROM media_items WHERE deletedAt IS NULL AND (title LIKE '%' || :query || '%' " +
            "OR tags LIKE '%' || :query || '%' OR note LIKE '%' || :query || '%') ORDER BY addedAt DESC",
    )
    fun search(query: String): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE lastPlayedAt IS NOT NULL AND deletedAt IS NULL ORDER BY lastPlayedAt DESC LIMIT :limit")
    fun observeRecentlyPlayed(limit: Int): Flow<List<MediaItemEntity>>

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM media_items WHERE deletedAt IS NULL")
    fun observeTotalBytes(): Flow<Long>

    /** Ignores files that are already in the library (unique uri). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<MediaItemEntity>): List<Long>

    @Query("UPDATE media_items SET thumbnailPath = :path WHERE id = :id")
    suspend fun setThumbnail(id: Long, path: String?)

    @Query("SELECT * FROM media_items WHERE thumbnailPath IS NULL AND deletedAt IS NULL LIMIT :limit")
    suspend fun withoutThumbnail(limit: Int): List<MediaItemEntity>

    /** 0 = looked, length unknown (so it isn't tried again). */
    @Query("UPDATE media_items SET durationMs = :durationMs WHERE id = :id")
    suspend fun setDuration(id: Long, durationMs: Long)

    @Query("SELECT * FROM media_items WHERE durationMs IS NULL AND deletedAt IS NULL LIMIT :limit")
    suspend fun withoutDuration(limit: Int): List<MediaItemEntity>

    @Query("UPDATE media_items SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE media_items SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    /** Library folder (a label for organising; the file itself doesn't move). Null = no folder. */
    @Query("UPDATE media_items SET folder = :folder WHERE id = :id")
    suspend fun setFolder(id: Long, folder: String?)

    @Query("UPDATE media_items SET folder = :newName WHERE folder = :oldName")
    suspend fun renameFolder(oldName: String, newName: String?)

    /** After a file is converted (e.g. .ts → .mp4). */
    // A length that couldn't be read before (0) is looked up again for the new file.
    @Query("UPDATE media_items SET uri = :uri, mimeType = :mimeType, sizeBytes = :sizeBytes, durationMs = CASE WHEN durationMs = 0 THEN NULL ELSE durationMs END WHERE id = :id")
    suspend fun replaceFile(id: Long, uri: String, mimeType: String, sizeBytes: Long?)

    /** After a file is moved to another place on the phone. */
    @Query("UPDATE media_items SET uri = :uri WHERE id = :id")
    suspend fun setUri(id: Long, uri: String)

    @Query("UPDATE media_items SET playbackPositionMs = :positionMs, lastPlayedAt = :playedAt WHERE id = :id")
    suspend fun updatePlayback(id: Long, positionMs: Long, playedAt: Long)

    @Query("UPDATE media_items SET tags = :tags WHERE id = :id")
    suspend fun setTags(id: Long, tags: String?)

    @Query("UPDATE media_items SET note = :note WHERE id = :id")
    suspend fun setNote(id: Long, note: String?)

    @Query("UPDATE media_items SET coverPath = :coverPath WHERE id = :id")
    suspend fun setCover(id: Long, coverPath: String?)

    /** Biggest files first, for freeing up space. */
    @Query("SELECT * FROM media_items WHERE deletedAt IS NULL ORDER BY sizeBytes DESC LIMIT :limit")
    suspend fun largest(limit: Int): List<MediaItemEntity>

    /** Moves items to "Recently deleted" (a time) or back to the library (null). */
    @Query("UPDATE media_items SET deletedAt = :deletedAt WHERE id IN (:ids)")
    suspend fun setDeleted(ids: List<Long>, deletedAt: Long?)

    @Query("SELECT * FROM media_items WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeDeleted(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE deletedAt IS NOT NULL AND deletedAt <= :cutoff")
    suspend fun deletedBefore(cutoff: Long): List<MediaItemEntity>

    @Query("DELETE FROM media_items WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface VideoBookmarkDao {
    @Query("SELECT * FROM video_bookmarks WHERE mediaId = :mediaId ORDER BY positionMs")
    fun observeFor(mediaId: Long): Flow<List<VideoBookmarkEntity>>

    @Insert
    suspend fun add(bookmark: VideoBookmarkEntity): Long

    @Query("DELETE FROM video_bookmarks WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY name COLLATE NOCASE")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Insert
    suspend fun insert(playlist: PlaylistEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addItem(item: PlaylistItemEntity)

    @Query(
        "SELECT m.* FROM media_items m INNER JOIN playlist_items p ON p.mediaId = m.id " +
            "WHERE p.playlistId = :playlistId AND m.deletedAt IS NULL ORDER BY p.position",
    )
    fun observeItems(playlistId: Long): Flow<List<MediaItemEntity>>

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun delete(id: Long)

    @Query(
        "SELECT p.id AS id, p.name AS name, " +
            "(SELECT COUNT(*) FROM playlist_items i INNER JOIN media_items c ON c.id = i.mediaId " +
            "WHERE i.playlistId = p.id AND c.deletedAt IS NULL) AS count, " +
            "(SELECT m.thumbnailPath FROM playlist_items pi INNER JOIN media_items m ON m.id = pi.mediaId " +
            "WHERE pi.playlistId = p.id AND m.deletedAt IS NULL AND m.thumbnailPath IS NOT NULL AND m.thumbnailPath != '' ORDER BY pi.position LIMIT 1) AS cover " +
            "FROM playlists p ORDER BY p.name COLLATE NOCASE",
    )
    fun observeSummaries(): Flow<List<PlaylistSummary>>

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_items WHERE playlistId = :playlistId")
    suspend fun nextPosition(playlistId: Long): Int

    /** Returns -1 when the item is already in the playlist. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertItem(item: PlaylistItemEntity): Long

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND mediaId = :mediaId")
    suspend fun removeItem(playlistId: Long, mediaId: Long)

    @Query("UPDATE playlist_items SET position = :position WHERE playlistId = :playlistId AND mediaId = :mediaId")
    suspend fun setPosition(playlistId: Long, mediaId: Long, position: Int)

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)
}
