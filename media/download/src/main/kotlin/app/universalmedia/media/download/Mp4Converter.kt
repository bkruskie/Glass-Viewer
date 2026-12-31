package app.universalmedia.media.download

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import app.universalmedia.core.database.MediaItemEntity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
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
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.Default +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("Mp4Converter", "Conversion failed", e) },
    )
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

    private fun isTs(item: MediaItemEntity): Boolean {
        val mime = item.mimeType?.lowercase().orEmpty()
        val path = item.uri.substringBefore('?').lowercase()
        return mime == "video/mp2t" || mime == "video/mpeg" || path.endsWith(".ts") || path.endsWith(".m2ts")
    }

    companion object {
        /** Any saved video that isn't MP4 already (.ts, .webm, .mkv, .mov…). */
        /** Streams saved as .ts, which the in-app converter handles exactly. Used for auto-convert. */
        fun needsAutoConversion(item: MediaItemEntity): Boolean {
            val mime = item.mimeType?.lowercase().orEmpty()
            val path = item.uri.substringBefore('?').lowercase()
            return mime == "video/mp2t" || mime == "video/mpeg" || path.endsWith(".ts") || path.endsWith(".m2ts")
        }

        fun needsConversion(item: MediaItemEntity): Boolean {
            val mime = item.mimeType?.lowercase().orEmpty()
            val path = item.uri.substringBefore('?').lowercase()
            val isVideo = mime.startsWith("video/") || listOf(".ts", ".webm", ".mkv", ".mov", ".m2ts", ".3gp", ".avi").any { path.endsWith(it) }
            val isMp4 = mime == "video/mp4" || mime == "video/x-m4v" || path.endsWith(".mp4") || path.endsWith(".m4v")
            return isVideo && !isMp4
        }
    }

    @Volatile private var preparing = false

    /**
     * Makes saved MP4s start quickly on TVs: moves each file's index to the front when it's at
     * the end (MP4s made on phones, including earlier conversions). Runs quietly in the background;
     * files the app can't write to are left as they are.
     */
    fun prepareForTv(items: List<MediaItemEntity>) {
        if (preparing) return
        preparing = true
        scope.launch(Dispatchers.IO) {
            try {
                val resolver = env.context.contentResolver
                val dir = File(env.context.cacheDir, "convert").apply { mkdirs() }
                for (item in items) {
                    val mime = item.mimeType?.lowercase().orEmpty()
                    if (mime != "video/mp4" && !item.uri.lowercase().substringBefore('?').endsWith(".mp4")) continue
                    if (item.id == _queue.value.current) continue
                    val uri = Uri.parse(item.uri)
                    val tmp = File(dir, "${item.id}.tv.mp4")
                    runCatching {
                        val changed = resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                            java.io.FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                                if (FastStart.isFastStart(ch)) false else FastStart.process(ch, tmp)
                            }
                        } ?: false
                        if (changed) {
                            (resolver.openOutputStream(uri, "wt") ?: error("not writable")).use { o -> tmp.inputStream().use { it.copyTo(o, 1 shl 20) } }
                            env.mediaItemDao.replaceFile(item.id, item.uri, item.mimeType ?: "video/mp4", tmp.length())
                        }
                    }
                    tmp.delete()
                }
            } finally {
                preparing = false
            }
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
            val source = Uri.parse(item.uri)
            val onPct: (Int) -> Unit = { pct ->
                _progress.value = Progress(item.title, index, count, pct)
                _queue.value = _queue.value.copy(percent = pct)
            }
            val final: File
            var known: TsToMp4.Info? = null
            if (isTs(item)) {
                // Saved streams: our own converter (plain Kotlin, no phone video tools, can't crash on odd files).
                val size = item.sizeBytes ?: runCatching {
                    context.contentResolver.openAssetFileDescriptor(source, "r")?.use { it.length }
                }.getOrNull() ?: 0L
                known = withContext(Dispatchers.IO) {
                    try {
                        TsToMp4.convert(
                            { context.contentResolver.openInputStream(source) ?: throw java.io.IOException("the file couldn't be read") },
                            size, out, onPct,
                        )
                    } catch (e: TsToMp4.UnsupportedFormatException) {
                        throw IllegalStateException(e.message)
                    }
                }
                final = out // index already first
            } else {
                export(source, out, onPct)
                _progress.value = Progress(item.title, index, count, 100)
                check(out.length() > 0) { "Nothing was written" }
                // Index first, so TVs (Roku) can start playing without fetching the end of the file.
                val fast = File(dir, "${item.id}.fast.mp4").apply { delete() }
                final = if (withContext(Dispatchers.IO) { runCatching { FastStart.process(out, fast) }.getOrDefault(false) }) {
                    out.delete()
                    fast.renameTo(out)
                    out
                } else {
                    fast.delete()
                    out
                }
            }
            verify(Uri.parse(item.uri), final, known)
            // The MP4 goes where the original was: private stays private (moved, not copied, to save space).
            val length = out.length()
            val target = DownloadStorage(context).publish(
                out, FileNames.build(item.title, null, "mp4"), "video/mp4", isAudio = false,
                treeUri = null, private = PrivateLibrary.isPrivate(context, Uri.parse(item.uri)), moveSource = true,
            )
            env.mediaItemDao.replaceFile(item.id, target.toString(), "video/mp4", length)
            // The .ts is no longer needed; files the app saved can be removed directly.
            withContext(Dispatchers.IO) { runCatching { context.contentResolver.delete(Uri.parse(item.uri), null, null) } }
            target
        } finally {
            out.delete()
        }
    }

    /**
     * Runs the re-packaging in [ConvertService]'s own process. If that process dies (the phone's
     * video tools crashed on this file), the app stays open and this fails with a clear reason.
     */
    private suspend fun export(input: Uri, out: File, onProgress: (Int) -> Unit) = VideoExport.turn.withLock {
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        val lastHeard = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        val reply = object : android.os.ResultReceiver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: android.os.Bundle?) {
                lastHeard.set(System.currentTimeMillis())
                when (resultCode) {
                    ConvertService.RESULT_PROGRESS -> resultData?.getInt(ConvertService.KEY_PERCENT, -1)?.takeIf { it >= 0 }
                        ?.let { onProgress(it.coerceAtMost(99)) }
                    ConvertService.RESULT_DONE -> done.complete(Unit)
                    ConvertService.RESULT_ERROR -> done.completeExceptionally(
                        IllegalStateException(resultData?.getString(ConvertService.KEY_MESSAGE) ?: "couldn't convert"),
                    )
                }
            }
        }
        try {
            ConvertService.start(env.context, ExportJob(input, out), reply)
        } catch (e: Exception) {
            throw IllegalStateException("open the app to convert (Android blocked starting it in the background)")
        }
        // Wait for the result, checking the converter is still alive.
        while (!done.isCompleted) {
            delay(1_000)
            if (System.currentTimeMillis() - lastHeard.get() > 20_000) {
                runCatching { env.context.stopService(android.content.Intent(env.context, ConvertService::class.java)) }
                throw IllegalStateException(whyConverterStopped())
            }
        }
        done.await()
        onProgress(100)
    }

    /** Asks Android why the converter process ended (Android 11+), in plain words. */
    private fun whyConverterStopped(): String {
        if (android.os.Build.VERSION.SDK_INT < 30) return "the phone's video tools stopped on this file"
        val am = env.context.getSystemService(android.app.ActivityManager::class.java) ?: return "the phone's video tools stopped on this file"
        val exit = runCatching { am.getHistoricalProcessExitReasons(null, 0, 10) }.getOrNull()
            ?.firstOrNull { it.processName.endsWith(":convert") && System.currentTimeMillis() - it.timestamp < 120_000 }
            ?: return "the phone's video tools stopped on this file"
        return when (exit.reason) {
            android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "the phone's video tools crashed on this file (its format trips up this phone)"
            android.app.ApplicationExitInfo.REASON_CRASH -> "the converter crashed" + (exit.description?.let { " ($it)" } ?: "")
            android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "the phone ran out of memory (close other apps and try again)"
            android.app.ApplicationExitInfo.REASON_ANR -> "the phone's video tools hung on this file"
            android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android stopped it for using too much power"
            else -> "the phone's video tools stopped on this file (reason ${exit.reason}${exit.description?.let { ", $it" } ?: ""})"
        }
    }

    /** The .mp4 must have a picture, and sound if the original had sound. */
    private fun verify(input: Uri, out: File, known: TsToMp4.Info? = null) {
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
        // For .ts files the converter already knows; don't open the original with the phone's tools.
        val inAudio = known?.hasAudio
            ?: runCatching { tracks { it.setDataSource(env.context, input, null) } }.getOrDefault(true to false).second
        val (outVideo, outAudio) = tracks { it.setDataSource(out.absolutePath) }
        check(outVideo) { "the converted file has no picture" }
        check(!inAudio || outAudio) { "the converted file lost its sound" }
        // Same length as the original (within 5 %), so a cut-short file never replaces it.
        fun duration(setup: (android.media.MediaMetadataRetriever) -> Unit): Long? = runCatching {
            val r = android.media.MediaMetadataRetriever()
            try {
                setup(r)
                r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } finally {
                r.release()
            }
        }.getOrNull()
        val before = known?.durationMs ?: duration { it.setDataSource(env.context, input) }
        val after = duration { it.setDataSource(out.absolutePath) }
        if (before != null && before > 10_000 && after != null) {
            check(after >= before * 0.95) { "the converted file came out shorter than the original" }
        }
    }
}
