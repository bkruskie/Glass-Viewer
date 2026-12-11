package app.universalmedia.media.download

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import app.universalmedia.core.database.MediaItemEntity
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * One-off video edits — saving a section as a new clip, and making a smaller copy for sharing —
 * run in [ConvertService]'s own process, so a phone video-tool crash can't take the app down.
 * Results land in the private library as new items; the originals are untouched.
 */
class MediaEditor(private val env: DownloadEnvironment) {

    data class Job(val title: String, val percent: Int)

    private val _job = MutableStateFlow<Job?>(null)
    val job: StateFlow<Job?> = _job.asStateFlow()

    /** Saves the section between [startMs] and [endMs] as a new MP4 (streams copied, no quality loss). */
    suspend fun clip(source: Uri, title: String, startMs: Long, endMs: Long): Result<Uri> =
        run(source, "$title (clip)", startMs = startMs, endMs = endMs, maxHeight = 0)

    /** Makes a smaller, lower-resolution copy for sharing (re-encoded to at most [maxHeight]p). */
    suspend fun compress(source: Uri, title: String, maxHeight: Int = 720): Result<Uri> =
        run(source, "$title (small)", startMs = -1L, endMs = -1L, maxHeight = maxHeight)

    private suspend fun run(
        source: Uri,
        title: String,
        startMs: Long,
        endMs: Long,
        maxHeight: Int,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        _job.value = Job(title, 0)
        val dir = File(env.context.cacheDir, "edits").apply { mkdirs() }
        val out = File(dir, "edit_${System.currentTimeMillis()}.mp4")
        try {
            export(source, out, startMs, endMs, maxHeight) { p -> _job.value = Job(title, p) }
            val uri = DownloadStorage(env.context).publish(
                out, FileNames.build(title, null, "mp4"), "video/mp4", isAudio = false, treeUri = null,
                private = true, moveSource = true,
            )
            val now = System.currentTimeMillis()
            val size = runCatching { env.context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull()
            val thumb = runCatching { Thumbnails.create(env.context, uri, "edit-$now", false) }.getOrNull()
            env.mediaItemDao.insertAll(
                listOf(
                    MediaItemEntity(
                        uri = uri.toString(), title = title, mimeType = "video/mp4",
                        sizeBytes = size, durationMs = null, addedAt = now, thumbnailPath = thumb,
                    ),
                ),
            )
            Result.success(uri)
        } catch (e: Exception) {
            out.delete()
            Result.failure(e)
        } finally {
            _job.value = null
        }
    }

    private suspend fun export(
        input: Uri,
        out: File,
        startMs: Long,
        endMs: Long,
        maxHeight: Int,
        onProgress: (Int) -> Unit,
    ) {
        val done = CompletableDeferred<Unit>()
        val lastHeard = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        val reply = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                lastHeard.set(System.currentTimeMillis())
                when (resultCode) {
                    ConvertService.RESULT_PROGRESS ->
                        resultData?.getInt(ConvertService.KEY_PERCENT, -1)?.takeIf { it >= 0 }?.let { onProgress(it.coerceAtMost(99)) }
                    ConvertService.RESULT_DONE -> done.complete(Unit)
                    ConvertService.RESULT_ERROR -> done.completeExceptionally(
                        IllegalStateException(resultData?.getString(ConvertService.KEY_MESSAGE) ?: "couldn't export"),
                    )
                }
            }
        }
        try {
            ConvertService.start(env.context, input, out.absolutePath, reply, startMs, endMs, maxHeight)
        } catch (e: Exception) {
            throw IllegalStateException("open the app to do this (Android blocked starting it in the background)")
        }
        while (!done.isCompleted) {
            delay(1_000)
            if (System.currentTimeMillis() - lastHeard.get() > 30_000) {
                runCatching { env.context.stopService(android.content.Intent(env.context, ConvertService::class.java)) }
                throw IllegalStateException("the phone's video tools stopped before finishing")
            }
        }
        done.await()
    }
}
