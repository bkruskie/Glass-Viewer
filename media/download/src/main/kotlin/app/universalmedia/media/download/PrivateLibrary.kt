package app.universalmedia.media.download

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.universalmedia.core.database.MediaItemEntity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The private library: files inside the app's own storage (`files/library`). Gallery,
 * file managers and other apps can't see them; the app shares them one at a time
 * (play elsewhere, cast, share) through its FileProvider. They're removed if the app
 * is uninstalled.
 */
object PrivateLibrary {
    fun dir(context: Context, isAudio: Boolean): File =
        File(context.filesDir, if (isAudio) "library/Music" else "library/Videos").apply { mkdirs() }

    fun authority(context: Context) = context.packageName + ".files"

    fun isPrivate(context: Context, uri: Uri): Boolean =
        uri.authority == authority(context) && uri.path?.contains("/library/") == true

    /** Copies (or moves) [source] into the private library under a free name; returns its content:// address. */
    fun store(context: Context, source: File, fileName: String, isAudio: Boolean, move: Boolean): Uri {
        val dir = dir(context, isAudio)
        var dest = File(dir, fileName)
        var n = 1
        while (dest.exists()) {
            dest = File(dir, fileName.substringBeforeLast('.') + " ($n)." + fileName.substringAfterLast('.', "bin"))
            n++
        }
        if (!(move && source.renameTo(dest))) source.copyTo(dest)
        return FileProvider.getUriForFile(context, authority(context), dest)
    }

    /** Copies any readable file into the private library (streamed, no temp copy). */
    fun copyIn(context: Context, uri: Uri, fileName: String, isAudio: Boolean): Uri {
        val dir = dir(context, isAudio)
        var dest = File(dir, fileName)
        var n = 1
        while (dest.exists()) {
            dest = File(dir, fileName.substringBeforeLast('.') + " ($n)." + fileName.substringAfterLast('.', "bin"))
            n++
        }
        try {
            (context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("unreadable")).use { input ->
                dest.outputStream().use { input.copyTo(it, 1 shl 20) }
            }
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
        return FileProvider.getUriForFile(context, authority(context), dest)
    }

    /** Removes a visible copy if the app is allowed to; true when it's gone. */
    fun removeVisible(context: Context, uri: Uri): Boolean = runCatching {
        if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
            android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
        } else {
            context.contentResolver.delete(uri, null, null) > 0
        }
    }.getOrDefault(false)

    /**
     * One Android confirmation to delete visible copies the app may not remove by itself
     * (Android 11+). Null when there's nothing Android can ask about.
     */
    fun deleteRequest(context: Context, uris: List<Uri>): android.content.IntentSender? {
        if (android.os.Build.VERSION.SDK_INT < 30 || uris.isEmpty()) return null
        val media = uris.mapNotNull { uri ->
            when {
                uri.authority == MediaStore.AUTHORITY -> uri
                android.provider.DocumentsContract.isDocumentUri(context, uri) -> runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull()
                else -> null
            }
        }
        if (media.isEmpty()) return null
        return runCatching { MediaStore.createDeleteRequest(context.contentResolver, media).intentSender }.getOrNull()
    }

    data class MoveResult(val moved: Int, val failed: Int, val stillVisible: List<Uri>)

    /**
     * Moves every library file that's still visible (in Movies/Music/Downloads, shown in Gallery)
     * into the private library, then removes the visible copy. Copies the app can't remove itself
     * are returned in [MoveResult.stillVisible] so the screen can ask Android once for all of them.
     */
    suspend fun moveIn(env: DownloadEnvironment, items: List<MediaItemEntity>): MoveResult = withContext(Dispatchers.IO) {
        val context = env.context
        var moved = 0
        var failed = 0
        val stillVisible = mutableListOf<Uri>()
        for (item in items) {
            val uri = Uri.parse(item.uri)
            if (isPrivate(context, uri)) continue
            val isAudio = item.mimeType?.startsWith("audio") == true
            val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(item.mimeType ?: "")
                ?: item.uri.substringBefore('?').substringAfterLast('.', "mp4").take(5)
            val target = runCatching { copyIn(context, uri, FileNames.build(item.title, null, ext), isAudio) }.getOrNull()
            if (target == null) {
                failed++
                continue
            }
            env.mediaItemDao.replaceFile(item.id, target.toString(), item.mimeType ?: "video/mp4", item.sizeBytes)
            moved++
            if (!removeVisible(context, uri)) stillVisible += uri
        }
        MoveResult(moved, failed, stillVisible)
    }
}
