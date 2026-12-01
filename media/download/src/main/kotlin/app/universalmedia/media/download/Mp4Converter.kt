package app.universalmedia.media.download

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import app.universalmedia.core.database.MediaItemEntity
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Re-packages saved videos (.ts, .webm, .mkv, .mov…) as .mp4 so TVs can pause and skip them
 * (Roku Media Player can't with .ts). Uses Media3 Transformer, which copies the
 * video and sound as they are when it can (no quality loss, fast) and re-encodes
 * only when it must. The .ts is replaced only after the .mp4 checks out.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class Mp4Converter(private val env: DownloadEnvironment) {

    data class Progress(val title: String, val index: Int, val count: Int, val percent: Int)

    /** Where each requested video is: waiting, converting (percent), done, or failed (reason). */
    data class Queue(
        val waiting: List<Long> = emptyList(),
        val current: Long? = null,
        val percent: Int = 0,
        val done: Set<Long> = emptySet(),
        val failed: Map<Long, String> = emptyMap(),
    ) {
        val busy: Boolean get() = current != null || waiting.isNotEmpty()
    }

    private val _queue = MutableStateFlow(Queue())
    val queue: StateFlow<Queue> = _queue.asStateFlow()

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()
    // Runs apart from any screen, so leaving the screen doesn't stop a conversion.
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
    private val work = kotlinx.coroutines.channels.Channel<MediaItemEntity>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    private var batchOk = 0
    private var batchTotal = 0

    private val _lastResult = MutableStateFlow<String?>(null)
    /** A one-line summary once everything requested has finished. */
    val lastResult: StateFlow<String?> = _lastResult.asStateFlow()

    init {
        scope.launch {
            for (item in work) {
                _queue.value = _queue.value.let { it.copy(waiting = it.waiting - item.id, current = item.id, percent = 0) }
                val q = _queue.value
                val index = batchTotal - q.waiting.size
                val result = convertOne(item, index, batchTotal)
                if (result.isSuccess) batchOk++
                _queue.value = _queue.value.let {
                    if (result.isSuccess) it.copy(current = null, done = it.done + item.id)
                    else it.copy(current = null, failed = it.failed + (item.id to (result.exceptionOrNull()?.message ?: "Couldn't convert")))
                }
                _progress.value = null
                if (_queue.value.waiting.isEmpty()) {
                    _lastResult.value = if (batchOk == batchTotal) "Converted $batchOk to MP4." else "Converted $batchOk of $batchTotal. The others were kept as they were."
                    batchOk = 0
                    batchTotal = 0
                }
            }
        }
    }

    companion object {
        /** Any saved video that isn't MP4 already (.ts, .webm, .mkv, .mov…). */
        fun needsConversion(item: MediaItemEntity): Boolean {
            val mime = item.mimeType?.lowercase().orEmpty()
            val path = item.uri.substringBefore('?').lowercase()
            val isVideo = mime.startsWith("video/") || listOf(".ts", ".webm", ".mkv", ".mov", ".m2ts", ".3gp", ".avi").any { path.endsWith(it) }
            val isMp4 = mime == "video/mp4" || mime == "video/x-m4v" || path.endsWith(".mp4") || path.endsWith(".m4v")
            return isVideo && !isMp4
        }
    }

    /** Adds videos to convert, one after another. Ones already waiting or converting are skipped. */
    fun enqueue(items: List<MediaItemEntity>) {
        val q = _queue.value
        val fresh = items.filter { needsConversion(it) && it.id != q.current && it.id !in q.waiting }
        if (fresh.isEmpty()) return
        if (!q.busy) _lastResult.value = null
        batchTotal += fresh.size
        _queue.value = q.copy(waiting = q.waiting + fresh.map { it.id }, failed = q.failed - fresh.map { it.id }.toSet())
        fresh.forEach { work.trySend(it) }
    }

    private suspend fun convertOne(item: MediaItemEntity, index: Int, count: Int): Result<Uri> = runCatching {
        val context = env.context
        _progress.value = Progress(item.title, index, count, 0)
        val dir = File(context.cacheDir, "convert").apply { mkdirs() }
        val out = File(dir, "${item.id}.mp4").apply { delete() }
        try {
            export(Uri.parse(item.uri), out) { pct ->
                _progress.value = Progress(item.title, index, count, pct)
                _queue.value = _queue.value.copy(percent = pct)
            }
            _progress.value = Progress(item.title, index, count, 100)
            check(out.length() > 0) { "Nothing was written" }
            verify(Uri.parse(item.uri), out)
            val target = DownloadStorage(context).publish(
                out, FileNames.build(item.title, null, "mp4"), "video/mp4", isAudio = false,
                treeUri = null,
            )
            env.mediaItemDao.replaceFile(item.id, target.toString(), "video/mp4", out.length())
            // The .ts is no longer needed; files the app saved can be removed directly.
            withContext(Dispatchers.IO) { runCatching { context.contentResolver.delete(Uri.parse(item.uri), null, null) } }
            target
        } finally {
            out.delete()
        }
    }

    private suspend fun export(input: Uri, out: File, onProgress: (Int) -> Unit) = withContext(Dispatchers.Main) {
        var transformer: Transformer? = null
        val holder = ProgressHolder()
        // Progress is read while the export runs and stopped as soon as it ends (it used to keep
        // running, which held the conversion at 99% forever).
        val poll = launch {
            while (true) {
                transformer?.let { t ->
                    if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress.coerceAtMost(99))
                }
                delay(500)
            }
        }
        try {
            suspendCancellableCoroutine { cont ->
                val t = Transformer.Builder(env.context)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (cont.isActive) cont.resumeWith(Result.failure(exportException))
                        }
                    })
                    .build()
                transformer = t
                t.start(MediaItem.fromUri(input), out.absolutePath)
                cont.invokeOnCancellation { t.cancel() }
            }
        } finally {
            poll.cancel()
        }
        onProgress(100)
    }

    /** The .mp4 must have a picture, and sound if the original had sound. */
    private fun verify(input: Uri, out: File) {
        fun tracks(setup: (MediaExtractor) -> Unit): Pair<Boolean, Boolean> {
            val ex = MediaExtractor()
            return try {
                setup(ex)
                val mimes = (0 until ex.trackCount).mapNotNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
                mimes.any { it.startsWith("video") } to mimes.any { it.startsWith("audio") }
            } finally {
                ex.release()
            }
        }
        val (_, inAudio) = runCatching { tracks { it.setDataSource(env.context, input, null) } }.getOrDefault(true to false)
        val (outVideo, outAudio) = tracks { it.setDataSource(out.absolutePath) }
        check(outVideo) { "The converted file has no picture" }
        check(!inAudio || outAudio) { "The converted file lost its sound" }
    }
}
