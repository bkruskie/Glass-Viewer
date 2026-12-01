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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Re-packages saved streams (.ts) as .mp4 so TVs can pause and skip them
 * (Roku Media Player can't with .ts). Uses Media3 Transformer, which copies the
 * video and sound as they are when it can (no quality loss, fast) and re-encodes
 * only when it must. The .ts is replaced only after the .mp4 checks out.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class Mp4Converter(private val env: DownloadEnvironment) {

    data class Progress(val title: String, val index: Int, val count: Int, val percent: Int)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()
    private val lock = Mutex()
    // Runs apart from any screen, so leaving the screen doesn't stop a conversion.
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)

    private val _lastResult = MutableStateFlow<String?>(null)
    /** A one-line summary of the last batch, for the screen that started it. */
    val lastResult: StateFlow<String?> = _lastResult.asStateFlow()

    fun convertAllInBackground(items: List<MediaItemEntity>) {
        _lastResult.value = null
        scope.launch {
            val ok = convertAll(items)
            _lastResult.value = if (ok == items.size) "Converted $ok to MP4. Reopen the folder on the TV."
            else "Converted $ok of ${items.size}. The others were kept as they were."
        }
    }

    companion object {
        fun needsConversion(item: MediaItemEntity): Boolean {
            val mime = item.mimeType?.lowercase().orEmpty()
            return mime == "video/mp2t" || mime == "video/mpeg" || item.uri.substringBefore('?').lowercase().endsWith(".ts")
        }
    }

    /** Converts each item in turn; returns how many succeeded. */
    suspend fun convertAll(items: List<MediaItemEntity>): Int = lock.withLock {
        var ok = 0
        try {
            items.forEachIndexed { i, item -> if (convertOne(item, i + 1, items.size).isSuccess) ok++ }
        } finally {
            _progress.value = null
        }
        ok
    }

    suspend fun convert(item: MediaItemEntity): Result<Uri> = lock.withLock {
        try {
            convertOne(item, 1, 1)
        } finally {
            _progress.value = null
        }
    }

    private suspend fun convertOne(item: MediaItemEntity, index: Int, count: Int): Result<Uri> = runCatching {
        val context = env.context
        _progress.value = Progress(item.title, index, count, 0)
        val dir = File(context.cacheDir, "convert").apply { mkdirs() }
        val out = File(dir, "${item.id}.mp4").apply { delete() }
        try {
            export(Uri.parse(item.uri), out) { pct -> _progress.value = Progress(item.title, index, count, pct) }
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
