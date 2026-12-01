package app.universalmedia.media.cast

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

class CastException(message: String) : Exception(message)

enum class CastKind { GOOGLE_CAST, DLNA, ROKU, TV_BROWSER }

/** [address] is the TV's IP where the protocol needs it (Roku), so a cast never depends on a fresh scan. */
data class CastDevice(val id: String, val name: String, val kind: CastKind, val detail: String? = null, val address: String? = null)

/** Something to play on the TV. [uri] may be content:// (served by the phone) or http(s). */
data class CastItem(val title: String, val uri: String, val mimeType: String?)

data class ActiveCast(
    val device: CastDevice,
    val item: CastItem,
    val status: RemoteStatus = RemoteStatus(),
    val connecting: Boolean = true,
    val error: String? = null,
    /** Started on the TV itself (e.g. Roku Media Player playing from the shared library), not from the phone. */
    val startedOnTv: Boolean = false,
)

/**
 * One API over every way of reaching a TV: Google Cast, DLNA/UPnP and the TV's
 * own web browser. Local files are streamed by [LocalMediaServer], so the TV
 * pulls the video itself and the phone stays free.
 * Call from the main thread.
 */
class CastManager(context: Context, http: OkHttpClient, private val scope: CoroutineScope) {

    private val appContext = context.applicationContext
    private val server = LocalMediaServer(appContext)

    /** The phone's small web server, shared with [LibraryShare]. */
    val mediaServer: LocalMediaServer get() = server
    private val dlna = DlnaClient(appContext, http)
    private val google = GoogleCastClient(appContext)

    private val dlnaRenderers = MutableStateFlow<Map<String, DlnaRenderer>>(emptyMap())
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val _active = MutableStateFlow<ActiveCast?>(null)
    val active: StateFlow<ActiveCast?> = _active.asStateFlow()

    init {
        // A Roku playing from the shared library: show a remote for it, as if it were cast from here.
        server.onLibraryPlay = { title, uri, mime, ip -> onTvPlayingLibrary(title, uri, mime, ip) }
    }

    private fun onTvPlayingLibrary(title: String, uri: String, mime: String, ip: String) {
        val tv = _networkTvs.value.firstOrNull { it.kind == NetworkTv.Kind.ROKU && it.host == ip } ?: return
        val current = _active.value
        if (current != null && current.device.address == ip && current.item.uri == uri) return
        if (current != null && !current.startedOnTv) return // the phone is already casting something
        val device = CastDevice(tv.id, tv.name, CastKind.ROKU, listOfNotNull("Roku", tv.model).joinToString(" "), address = tv.host)
        statusJob?.cancel()
        _active.value = ActiveCast(device, CastItem(title, uri, mime), connecting = false, startedOnTv = true)
        startStatusPolling()
    }

    private val _networkTvs = MutableStateFlow<List<NetworkTv>>(emptyList())
    /** Every TV seen on the Wi-Fi, castable or not, with advice for each. */
    val networkTvs: StateFlow<List<NetworkTv>> = _networkTvs.asStateFlow()
    private val airplay = AirPlayDiscovery(appContext)

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    /** Address to open on a TV's web browser, e.g. http://192.168.1.20:41234/tv (null off Wi-Fi). */
    val tvBrowserAddress: StateFlow<String?> get() = server.baseUrl

    private var discoveryJob: Job? = null
    private var statusJob: Job? = null

    init {
        google.onSessionEnded = { _active.value = null }
        google.onSessionFailed = { message -> _active.update { it?.copy(connecting = false, error = message) } }
        scope.launch(Dispatchers.Main) { google.routes.collect { rebuildDevices() } }
    }

    fun startDiscovery() {
        if (discoveryJob?.isActive == true) return
        scope.launch(Dispatchers.IO) { server.start() }.invokeOnCompletion { scope.launch(Dispatchers.Main) { rebuildDevices() } }
        google.startDiscovery()
        airplay.start { publishTvs() }
        discoveryJob = scope.launch {
            while (isActive) {
                _searching.value = true
                val found = runCatching { dlna.discover() }.getOrDefault(emptyList())
                if (found.isNotEmpty()) dlnaRenderers.update { old -> old + found.associateBy { it.usn } }
                val tvs = runCatching { dlna.scanAll() }.getOrDefault(emptyList())
                if (tvs.isNotEmpty()) scannedTvs = (scannedTvs + tvs.associateBy { it.id })
                publishTvs()
                _searching.value = false
                withContext(Dispatchers.Main) { rebuildDevices() }
                delay(15_000)
            }
        }
    }

    fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        _searching.value = false
        google.stopDiscovery()
        airplay.stop()
    }

    @Volatile private var scannedTvs: Map<String, NetworkTv> = emptyMap()

    private fun publishTvs() {
        val scanned = scannedTvs.values.toList()
        val names = scanned.map { it.name.lowercase() }.toSet()
        val airplayOnly = airplay.names.filter { it.lowercase() !in names }.map {
            NetworkTv("airplay:$it", it, TvClassifier.brandOf(it), null, "", NetworkTv.Kind.AIRPLAY)
        }
        _networkTvs.value = (scanned + airplayOnly).sortedWith(compareBy({ it.kind.ordinal }, { it.name }))
        scope.launch(Dispatchers.Main) { rebuildDevices() }
    }

    private fun rebuildDevices() {
        val list = mutableListOf<CastDevice>()
        // The Cast route's description is the app the device is running (or blank); show that, not a status.
        google.routes.value.forEach { list += CastDevice(it.id, it.name, CastKind.GOOGLE_CAST, it.description?.toString()?.ifBlank { null }) }
        dlnaRenderers.value.values.sortedBy { it.friendlyName }.forEach { r ->
            list += CastDevice(r.usn, r.friendlyName, CastKind.DLNA, listOfNotNull(r.manufacturer, r.modelName).joinToString(" ").ifBlank { null })
        }
        _networkTvs.value.filter { it.kind == NetworkTv.Kind.ROKU }.forEach { tv ->
            list += CastDevice(tv.id, tv.name, CastKind.ROKU, listOfNotNull("Roku", tv.model, "· experimental").joinToString(" "), address = tv.host)
        }
        server.baseUrl.value?.let { base ->
            list += CastDevice("tv-browser", "Any TV with a web browser", CastKind.TV_BROWSER, "Open $base/tv on the TV")
        }
        _devices.value = list
    }

    /** Starts playing [item] on [device]. Errors are reported in [active]. */
    fun cast(device: CastDevice, item: CastItem) {
        stopCurrent(keepState = false)
        _active.value = ActiveCast(device, item)
        scope.launch {
            try {
                val mime = item.mimeType?.substringBefore(';')?.ifBlank { null } ?: guessMime(item.uri)
                val url = withContext(Dispatchers.IO) { reachableUrl(item, mime) }
                when (device.kind) {
                    CastKind.GOOGLE_CAST -> {
                        val routeId = googleRouteFor(device)
                        // Chromecast plays MPEG-TS only inside HLS, like Roku.
                        val (playUrl, playMime) = tsAsHls(item, url, mime)
                        withContext(Dispatchers.Main) { google.load(routeId, device.name, playUrl, item.title, playMime) }
                    }
                    CastKind.DLNA -> dlna.load(rendererFor(device), url, item.title, mime)
                    CastKind.ROKU -> {
                        // Roku plays MPEG-TS only inside HLS, so wrap saved .ts files in a playlist.
                        val (playUrl, playMime) = tsAsHls(item, url, mime)
                        try {
                            dlna.rokuPlay(rokuHost(device), playUrl, playMime, item.title)
                        } catch (e: RokuNoPlayerException) {
                            throw CastException(rokuFallback(device))
                        }
                    }
                    CastKind.TV_BROWSER -> server.webReceiver.load(url, item.title)
                }
                _active.update { it?.copy(connecting = false, error = null) }
                startStatusPolling()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _active.update { it?.copy(connecting = false, error = e.message ?: "Couldn't start playback on the TV.") }
            }
        }
    }

    fun play() = control { device ->
        when (device.kind) {
            CastKind.GOOGLE_CAST -> withContext(Dispatchers.Main) { google.play() }
            CastKind.DLNA -> renderer(device)?.let { dlna.play(it) }
            CastKind.ROKU -> if (_active.value?.status?.let { it.durationMs > 0 && !it.playing } == true) dlna.rokuKey(rokuHost(device), "Play")
            CastKind.TV_BROWSER -> server.webReceiver.send("play")
        }
    }

    fun pause() = control { device ->
        when (device.kind) {
            CastKind.GOOGLE_CAST -> withContext(Dispatchers.Main) { google.pause() }
            CastKind.DLNA -> renderer(device)?.let { dlna.pause(it) }
            CastKind.ROKU -> if (_active.value?.status?.playing == true) dlna.rokuKey(rokuHost(device), "Play") // Play toggles
            CastKind.TV_BROWSER -> server.webReceiver.send("pause")
        }
    }

    fun seekTo(ms: Long) = control { device ->
        when (device.kind) {
            CastKind.GOOGLE_CAST -> withContext(Dispatchers.Main) { google.seek(ms) }
            CastKind.DLNA -> renderer(device)?.let { dlna.seek(it, ms) }
            CastKind.ROKU -> {
                // Roku can't jump to a time from an app; back = Instant Replay, forward = a short fast-forward.
                val host = rokuHost(device)
                val now = _active.value?.status?.positionMs ?: 0
                if (ms < now) {
                    dlna.rokuKey(host, "InstantReplay")
                } else {
                    dlna.rokuKey(host, "Fwd")
                    delay(1_200)
                    dlna.rokuKey(host, "Play")
                }
            }
            CastKind.TV_BROWSER -> server.webReceiver.send("seek", ms)
        }
    }

    fun changeVolume(up: Boolean) = control { device ->
        when (device.kind) {
            CastKind.GOOGLE_CAST -> withContext(Dispatchers.Main) { google.changeVolume(if (up) 0.1 else -0.1) }
            CastKind.DLNA -> renderer(device)?.let { dlna.changeVolume(it, if (up) 5 else -5) }
            CastKind.ROKU -> dlna.rokuKey(rokuHost(device), if (up) "VolumeUp" else "VolumeDown")
            CastKind.TV_BROWSER -> server.webReceiver.send(if (up) "vol+" else "vol-")
        }
    }

    /** Stops playback on the TV and ends the session. */
    fun stop() = stopCurrent(keepState = false)

    private fun stopCurrent(keepState: Boolean) {
        val current = _active.value ?: return
        statusJob?.cancel()
        if (!keepState) _active.value = null
        scope.launch {
            runCatching {
                when (current.device.kind) {
                    CastKind.GOOGLE_CAST -> withContext(Dispatchers.Main) { google.stop() }
                    CastKind.DLNA -> renderer(current.device)?.let { dlna.stop(it) }
                    // Back stops the video but stays in Roku Media Player; Home leaves the Roku's player.
                    CastKind.ROKU -> dlna.rokuKey(rokuHost(current.device), if (current.startedOnTv) "Back" else "Home")
                    CastKind.TV_BROWSER -> server.webReceiver.load(null, "")
                }
            }
        }
    }

    private fun control(block: suspend (CastDevice) -> Unit) {
        val device = _active.value?.device ?: return
        scope.launch {
            try {
                block(device)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _active.update { it?.copy(error = e.message ?: "The TV didn't respond.") }
            }
        }
    }

    private var idlePolls = 0

    private fun startStatusPolling() {
        statusJob?.cancel()
        idlePolls = 0
        statusJob = scope.launch {
            while (isActive) {
                val device = _active.value?.device ?: break
                val status = runCatching {
                    when (device.kind) {
                        CastKind.GOOGLE_CAST -> withContext(Dispatchers.Main) { google.status() }
                        CastKind.DLNA -> renderer(device)?.let { dlna.status(it) }
                        CastKind.ROKU -> dlna.rokuStatus(rokuHost(device))
                        CastKind.TV_BROWSER -> server.webReceiver.let { w ->
                            RemoteStatus(w.positionMs, w.durationMs, playing = !w.paused)
                        }
                    }
                }.getOrNull()
                if (status != null) _active.update { it?.copy(status = status) }
                // Started on the TV and the TV has stopped: the remote goes away.
                val now = _active.value
                if (now != null && now.startedOnTv) {
                    idlePolls = if (status == null || status.ended || (status.durationMs == 0L && !status.playing)) idlePolls + 1 else 0
                    if (idlePolls >= 8) {
                        _active.value = null
                        break
                    }
                }
                delay(1_000)
            }
        }
    }

    /** Set by the app: the "Share library with TVs" server, used when a Roku can't take pushed video. */
    var libraryShare: (() -> LibraryShare)? = null

    /**
     * This Roku has no player that apps can send video to. Share the library instead and
     * open Roku Media Player, where the phone shows up as a media server.
     */
    private suspend fun rokuFallback(device: CastDevice): String {
        val share = libraryShare?.invoke()
        val shared = share?.start() == true
        val launched = dlna.rokuLaunch(rokuHost(device), "2213")
        val name = share?.name ?: "Universal Media"
        return when {
            !shared -> "This Roku can't take videos sent from apps. Use Smart View to mirror the screen instead."
            launched in 200..299 ->
                "This Roku can't take videos sent from apps, so your library is now shared on the Wi-Fi. " +
                    "Roku Media Player is opening on the TV: choose “$name”, then Videos."
            else ->
                "This Roku can't take videos sent from apps, so your library is now shared on the Wi-Fi. " +
                    "On the TV, install the free Roku Media Player app from the Roku Channel Store, open it and choose “$name”, then Videos."
        }
    }

    private fun rokuHost(device: CastDevice): String =
        device.address ?: _networkTvs.value.firstOrNull { it.id == device.id || it.name == device.name }?.host
            ?: throw CastException("Couldn't reach ${device.name}. Make sure it's on and on the same Wi-Fi, then try again.")

    /** Google lists a device only while it's searching; search again briefly instead of failing. */
    private suspend fun googleRouteFor(device: CastDevice): String {
        fun find() = google.routes.value.firstOrNull { it.id == device.id } ?: google.routes.value.firstOrNull { it.name == device.name }
        find()?.let { return it.id }
        withContext(Dispatchers.Main) { google.startDiscovery() }
        repeat(16) {
            delay(500)
            find()?.let { return it.id }
        }
        throw CastException("Couldn't reach ${device.name}. Make sure it's on and on the same Wi-Fi, then try again.")
    }

    /** Looks for the TV again before giving up, matching by name if its id changed. */
    private suspend fun rendererFor(device: CastDevice): DlnaRenderer {
        fun find() = dlnaRenderers.value[device.id] ?: dlnaRenderers.value.values.firstOrNull { it.friendlyName == device.name }
        find()?.let { return it }
        val found = runCatching { dlna.discover() }.getOrDefault(emptyList())
        if (found.isNotEmpty()) dlnaRenderers.update { old -> old + found.associateBy { it.usn } }
        return find() ?: throw CastException("Couldn't reach ${device.name}. Make sure it's on and on the same Wi-Fi, then try again.")
    }

    private fun renderer(device: CastDevice): DlnaRenderer? =
        dlnaRenderers.value[device.id] ?: dlnaRenderers.value.values.firstOrNull { it.friendlyName == device.name }

    /** Wraps a single .ts file in an HLS playlist for players that only take TS inside HLS. */
    private fun tsAsHls(item: CastItem, url: String, mime: String): Pair<String, String> {
        val isTs = mime.contains("mp2t", true) || url.substringBefore('?').endsWith(".ts", true)
        if (!isTs) return url to mime
        val local = Uri.parse(item.uri).takeIf { it.scheme == "content" || it.scheme == "file" }
        val playlist = server.publishTsAsHls(url, local) ?: throw CastException("Connect to Wi-Fi to play on a TV.")
        return playlist to "application/x-mpegURL"
    }

    /** TVs can't read content:// links, so local files go through the phone's media server. */
    private fun reachableUrl(item: CastItem, mime: String): String {
        val uri = Uri.parse(item.uri)
        return when (uri.scheme?.lowercase()) {
            "http", "https" -> item.uri
            "content", "file" -> server.publish(uri, mime, item.title)
                ?: throw CastException("Connect to Wi-Fi to play on a TV.")
            else -> throw CastException("This item can't be played on a TV.")
        }
    }

    private fun guessMime(uri: String): String {
        val ext = uri.substringBefore('?').substringAfterLast('.', "").lowercase()
        return when (ext) {
            "m3u8" -> "application/x-mpegURL"
            "mpd" -> "application/dash+xml"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "ts" -> "video/mp2t"
            else -> "video/mp4"
        }
    }
}
