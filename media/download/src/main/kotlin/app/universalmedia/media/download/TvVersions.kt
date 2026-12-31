package app.universalmedia.media.download

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.universalmedia.core.database.MediaItemDao
import app.universalmedia.core.database.MediaItemEntity
import app.universalmedia.core.model.TvSupport
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Copies of videos made so any TV can play them. They aren't library items: when the library is
 * shared with a TV, the copy is sent in place of the original, under the same name. The original
 * is never changed.
 */
class TvVersions(private val env: DownloadEnvironment, private val scope: CoroutineScope) {

    data class State(
        /** Videos many TVs won't play and that have no TV version yet, with the reason. */
        val problems: Map<Long, String> = emptyMap(),
        val waiting: List<Long> = emptyList(),
        val currentTitle: String? = null,
        val currentId: Long? = null,
        val percent: Int = 0,
        /** How many TV versions exist, and the space they take. */
        val count: Int = 0,
        val bytes: Long = 0,
        val result: String? = null,
    ) {
        val busy: Boolean get() = currentId != null || waiting.isNotEmpty()
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val context: Context get() = env.context
    private val checked = java.util.concurrent.ConcurrentHashMap<Long, Pair<String, String>>() // id → address, reason ("" = fine)
    private var worker: Job? = null
    private val queue = java.util.concurrent.ConcurrentLinkedQueue<MediaItemEntity>()

    /** The TV version of a library item, if one was made. */
    fun fileFor(id: Long): File? = file(context, id).takeIf { it.isFile && it.length() > 0 }

    /** Looks through [items] for videos TVs won't play. Quick to repeat: each file is read once. */
    suspend fun check(items: List<MediaItemEntity>) = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<Long, String>()
        for (item in items) {
            if (!isCandidate(item)) continue
            val known = checked[item.id]?.takeIf { it.first == item.uri }?.second
                ?: (VideoExport.facts(context, Uri.parse(item.uri))?.let { TvSupport.problem(it) } ?: "").also { checked[item.id] = item.uri to it }
            if (known.isNotEmpty() && fileFor(item.id) == null) found[item.id] = known
        }
        _state.update { it.copy(problems = found) }
        measure()
    }

    // Every saved video, however old. That includes .ts streams: the ones in newer formats can't be
    // turned into MP4 by the app's own converter, so this is the only way they get to a TV.
    private fun isCandidate(item: MediaItemEntity): Boolean =
        item.mimeType?.let { it.startsWith("video") } ?: true

    /** Makes TV versions one after another. */
    @Synchronized
    fun make(items: List<MediaItemEntity>) {
        val s = _state.value
        val fresh = items.filter { it.id != s.currentId && it.id !in s.waiting }
        if (fresh.isEmpty()) return
        queue += fresh
        _state.update { it.copy(waiting = it.waiting + fresh.map { f -> f.id }, result = null) }
        if (worker?.isActive != true) startWorker()
    }

    private fun startWorker() {
        lateinit var me: Job
        me = scope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var made = 0
            var lastError: String? = null
            var failed = 0
            try {
                while (true) {
                    val item = queue.poll() ?: break
                    _state.update { it.copy(waiting = it.waiting - item.id, currentId = item.id, currentTitle = item.title, percent = 0) }
                    try {
                        makeOne(item)
                        made++
                        _state.update { it.copy(problems = it.problems - item.id) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        lastError = "“${item.title.take(40)}”: ${e.message ?: "couldn't be converted"}"
                    }
                }
            } finally {
                _state.update {
                    it.copy(
                        currentId = null, currentTitle = null, percent = 0, waiting = queue.map { q -> q.id },
                        result = when {
                            failed == 0 && made == 0 -> null
                            failed == 0 -> if (made == 1) "The TV version is ready." else "$made TV versions are ready."
                            made == 0 -> "Couldn't make it. $lastError"
                            else -> "Made $made. $failed didn't work. $lastError"
                        },
                    )
                }
                measure()
                // Something added in the last moment before finishing still gets its turn.
                synchronized(this@TvVersions) {
                    if (worker === me) {
                        worker = null
                        if (queue.isNotEmpty()) startWorker()
                    }
                }
            }
        }
        worker = me
        me.start()
    }

    /** Stops after throwing away the unfinished one; finished ones stay. */
    @Synchronized
    fun stop() {
        queue.clear()
        worker?.cancel()
    }

    /** Deletes every TV version. The originals stay. */
    suspend fun removeAll() = withContext(Dispatchers.IO) {
        dir(context).listFiles()?.forEach { it.delete() }
        _state.update { it.copy(result = null) }
        measure()
    }

    /** Drops TV versions whose video is gone for good. */
    suspend fun tidy(dao: MediaItemDao) = withContext(Dispatchers.IO) {
        val keep = (dao.observeAll().first() + dao.observeDeleted().first()).map { it.id }.toSet()
        dir(context).listFiles()?.forEach { f -> if (f.nameWithoutExtension.toLongOrNull() !in keep) f.delete() }
        measure()
    }

    private fun measure() {
        val files = dir(context).listFiles { f -> f.extension == "mp4" }.orEmpty()
        _state.update { it.copy(count = files.size, bytes = files.sumOf { f -> f.length() }) }
    }

    private suspend fun makeOne(item: MediaItemEntity) {
        val source = Uri.parse(item.uri)
        val facts = VideoExport.facts(context, source) ?: error("the phone couldn't read this file")
        checkNotNull(facts.videoMime) { "it has no picture" }
        val temp = File(context.cacheDir, "tv").apply { mkdirs() }
        val raw = File(temp, "${item.id}.mp4").apply { delete() }
        val part = File(dir(context), "${item.id}.part").apply { delete() }
        try {
            VideoExport.run(context, ExportJob(source, raw, tvFrame = TvSupport.frame(facts))) { p -> _state.update { it.copy(percent = p) } }
            val made = VideoExport.facts(context, Uri.fromFile(raw))
            checkNotNull(made?.videoMime) { "nothing usable was written" }
            TvSupport.problem(made!!)?.let { error("the phone could only make $it") }
            check(facts.audioMime == null || made.audioMime != null) { "the sound got lost" }
            val before = item.durationMs?.takeIf { it > 0 } ?: length(source)
            val after = length(Uri.fromFile(raw))
            if (before != null && before > 10_000 && after != null) check(after >= before * 0.95) { "it came out too short" }
            // Index first, so the TV starts without fetching the end of the file.
            val fast = runCatching { FastStart.process(raw, part) }.getOrDefault(false)
            if (!fast) { part.delete(); if (!raw.renameTo(part)) raw.copyTo(part, overwrite = true) }
            check(part.renameTo(file(context, item.id))) { "it couldn't be saved" }
        } finally {
            raw.delete()
            part.delete()
        }
    }

    private fun length(uri: Uri): Long? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally {
            r.release()
        }
    }.getOrNull()

    companion object {
        private fun dir(context: Context) = File(context.filesDir, "tv").apply { mkdirs() }
        private fun file(context: Context, id: Long) = File(dir(context), "$id.mp4")

        /** Removes the TV version that goes with an erased video. */
        fun forget(context: Context, id: Long) { file(context, id).delete() }

        /** Why many TVs won't play this video, or null when it's fine or can't be read. */
        fun problemOf(context: Context, uri: Uri): String? = VideoExport.facts(context, uri)?.let { TvSupport.problem(it) }
    }
}
