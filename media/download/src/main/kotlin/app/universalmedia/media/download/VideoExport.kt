package app.universalmedia.media.download

import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import app.universalmedia.core.model.VideoFacts
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the phone's video tools should do with a file. */
internal data class ExportJob(
    val input: Uri,
    val out: File,
    val startMs: Long = -1L,
    val endMs: Long = -1L,
    val maxHeight: Int = 0,
    /** Make it for TVs: H.264 and AAC in exactly this frame. */
    val tvFrame: Pair<Int, Int>? = null,
)

internal object VideoExport {
    /** [ConvertService] does one job at a time; starting another would silently end the first. */
    val turn = Mutex()

    /** Runs [job] in [ConvertService]'s own process and waits for it; cancelling stops the work. */
    suspend fun run(context: Context, job: ExportJob, onProgress: (Int) -> Unit) = turn.withLock {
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
            ConvertService.start(context, job, reply)
        } catch (e: Exception) {
            throw IllegalStateException("open the app to do this (Android blocked starting it in the background)")
        }
        try {
            while (!done.isCompleted) {
                delay(1_000)
                if (System.currentTimeMillis() - lastHeard.get() > 30_000) {
                    throw IllegalStateException("the phone's video tools stopped before finishing")
                }
            }
            done.await()
        } finally {
            if (!done.isCompleted) runCatching { context.stopService(Intent(context, ConvertService::class.java)) }
        }
    }

    /** Reads how a saved video was made; null when the phone can't read the file. */
    fun facts(context: Context, uri: Uri): VideoFacts? = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val tracks = (0 until ex.trackCount).map { ex.getTrackFormat(it) }
            fun MediaFormat.mime() = getString(MediaFormat.KEY_MIME).orEmpty()
            fun MediaFormat.int(key: String): Int? = if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null
            val video = tracks.firstOrNull { it.mime().startsWith("video/") }
            VideoFacts(
                videoMime = video?.mime(),
                profile = video?.int(MediaFormat.KEY_PROFILE),
                width = video?.int(MediaFormat.KEY_WIDTH) ?: 0,
                height = video?.int(MediaFormat.KEY_HEIGHT) ?: 0,
                rotation = video?.int(MediaFormat.KEY_ROTATION) ?: 0,
                audioMime = tracks.firstOrNull { it.mime().startsWith("audio/") }?.mime(),
            )
        } finally {
            ex.release()
        }
    }.getOrNull()
}
