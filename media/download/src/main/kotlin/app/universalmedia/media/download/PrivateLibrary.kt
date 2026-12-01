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

    data class MoveResult(val moved: Int, val skipped: Int)

    /**
     * Moves saved files that are public (in Movies/Music, visible in Gallery) into the private
     * library. Only files the app saved itself are moved and their public copy removed;
     * files added from elsewhere are left alone.
     */
    suspend fun moveIn(env: DownloadEnvironment, items: List<MediaItemEntity>): MoveResult = withContext(Dispatchers.IO) {
        val context = env.context
        val resolver = context.contentResolver
        var moved = 0
        var skipped = 0
        val tmpDir = File(context.cacheDir, "move").apply { mkdirs() }
        for (item in items) {
            val uri = Uri.parse(item.uri)
            if (isPrivate(context, uri)) continue
            val ours = uri.authority == MediaStore.AUTHORITY || uri.authority == authority(context)
            if (!ours) {
                skipped++
                continue
            }
            val isAudio = item.mimeType?.startsWith("audio") == true
            val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(item.mimeType ?: "") ?: "mp4"
            val tmp = File(tmpDir, "${item.id}.$ext")
            val ok = runCatching {
                (resolver.openInputStream(uri) ?: error("unreadable")).use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 20) } }
                val target = store(context, tmp, FileNames.build(item.title, null, ext), isAudio, move = true)
                // Remove the public copy; if Android won't let us, undo so nothing is lost or doubled.
                val removed = runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
                if (!removed) {
                    runCatching { resolver.delete(target, null, null) }
                    error("public copy can't be removed")
                }
                env.mediaItemDao.replaceFile(item.id, target.toString(), item.mimeType ?: "video/mp4", item.sizeBytes)
            }.isSuccess
            tmp.delete()
            if (ok) moved++ else skipped++
        }
        MoveResult(moved, skipped)
    }
}
