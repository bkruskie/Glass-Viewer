package app.universalmedia.media.download

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.universalmedia.core.database.MediaItemEntity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Turns a section of a video into a looping GIF, saved privately in the library. Frames are
 * sampled on the phone and encoded with [GifEncoder]; it's meant for short, small clips, so the
 * range is capped and the picture is scaled down.
 */
class GifMaker(private val env: DownloadEnvironment) {

    suspend fun make(source: Uri, title: String, startMs: Long, endMs: Long): Result<Uri> = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(env.context, source)
            val from = startMs.coerceAtLeast(0)
            val to = endMs.coerceAtMost(from + MAX_SPAN_MS).coerceAtLeast(from + 300)
            val step = 1000L / FPS
            val times = generateSequence(from) { it + step }.takeWhile { it <= to }.take(MAX_FRAMES).toList()

            var w = 0
            var h = 0
            val frames = ArrayList<IntArray>(times.size)
            for (t in times) {
                val frame = retriever.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST, MAX_WIDTH, MAX_WIDTH)
                    ?: continue
                val scaled = if (frame.width > MAX_WIDTH) {
                    val ratio = MAX_WIDTH.toFloat() / frame.width
                    Bitmap.createScaledBitmap(frame, MAX_WIDTH, (frame.height * ratio).toInt().coerceAtLeast(1), true)
                } else {
                    frame
                }
                if (w == 0) { w = scaled.width; h = scaled.height }
                if (scaled.width != w || scaled.height != h) { scaled.recycle(); continue }
                val px = IntArray(w * h)
                scaled.getPixels(px, 0, w, 0, 0, w, h)
                frames.add(px)
                if (scaled !== frame) scaled.recycle()
                frame.recycle()
            }
            if (frames.isEmpty() || w == 0) return@withContext Result.failure(IllegalStateException("couldn't read frames"))

            val dir = File(env.context.cacheDir, "edits").apply { mkdirs() }
            val out = File(dir, "gif_${System.currentTimeMillis()}.gif")
            out.outputStream().use { GifEncoder.encode(it, frames, w, h, (1000 / FPS).toInt()) }

            val uri = DownloadStorage(env.context).publish(
                out, FileNames.build("$title (gif)", null, "gif"), "image/gif", isAudio = false, treeUri = null,
                private = true, moveSource = true,
            )
            val now = System.currentTimeMillis()
            val size = runCatching { env.context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull()
            env.mediaItemDao.insertAll(
                listOf(
                    MediaItemEntity(
                        uri = uri.toString(), title = "$title (gif)", mimeType = "image/gif",
                        sizeBytes = size, durationMs = null, addedAt = now, folder = "GIFs",
                    ),
                ),
            )
            Result.success(uri)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private companion object {
        const val FPS = 10L
        const val MAX_SPAN_MS = 6_000L
        const val MAX_FRAMES = 60
        const val MAX_WIDTH = 320
    }
}
