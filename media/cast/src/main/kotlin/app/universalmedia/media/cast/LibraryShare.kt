package app.universalmedia.media.cast

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking

/** A library file to offer. */
data class LibraryEntry(
    val id: String,
    val title: String,
    val uri: String,
    val mimeType: String,
    val sizeBytes: Long?,
    val durationMs: Long?,
    /** Path of the item's preview picture in app storage, if one was made. */
    val thumbnailPath: String? = null,
)

/**
 * "Share library with TVs": the phone becomes a DLNA media server on the Wi-Fi,
 * so a TV's own media app can browse and play it (Roku Media Player, Samsung and
 * LG media players, VLC, Xbox…). This works where pushing a video to the TV doesn't,
 * e.g. Roku TVs without the hidden "Play on Roku" player.
 * Off until the user turns it on; read-only; only on the local network.
 */
class LibraryShare(
    context: Context,
    private val server: LocalMediaServer,
    @Suppress("unused") private val scope: CoroutineScope,
    private val library: suspend () -> List<LibraryEntry>,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("library_share", Context.MODE_PRIVATE)
    private val uuid: String = prefs.getString("uuid", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("uuid", it).apply() }
    val name: String = "Universal Media (${Build.MODEL})"

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val active = AtomicBoolean(false)
    private var ssdpThread: Thread? = null
    private var lock: WifiManager.MulticastLock? = null
    private var location: String = ""

    /** True when the user turned sharing on (it comes back on when the app starts). */
    val enabled: Boolean get() = prefs.getBoolean("enabled", false)

    fun restore() {
        if (enabled) start()
    }

    /** Starts sharing; false when the phone isn't on Wi-Fi. */
    @Synchronized
    fun start(): Boolean {
        prefs.edit().putBoolean("enabled", true).apply()
        if (active.get()) return true
        val base = server.start() ?: return false
        location = "$base/dlna/desc.xml"
        server.dlnaRoutes = ::route
        active.set(true)
        lock = appContext.getSystemService(WifiManager::class.java)?.createMulticastLock("universal-media-share")?.apply {
            setReferenceCounted(false)
            acquire()
        }
        ssdpThread = Thread({ ssdpLoop() }, "library-share-ssdp").also { it.isDaemon = true; it.start() }
        _running.value = true
        return true
    }

    @Synchronized
    fun stop() {
        prefs.edit().putBoolean("enabled", false).apply()
        if (!active.getAndSet(false)) return
        runCatching { announce(alive = false) }
        server.dlnaRoutes = null
        ssdpThread?.interrupt()
        ssdpThread = null
        runCatching { lock?.release() }
        lock = null
        _running.value = false
    }

    // ---- HTTP: description, services, Browse ----

    private fun route(method: String, path: String, headers: Map<String, String>, body: ByteArray): LocalMediaServer.Reply? {
        if (!active.get()) return null
        val xml = "text/xml; charset=\"utf-8\""
        fun ok(text: String) = LocalMediaServer.Reply(200, xml, text.toByteArray())
        return when {
            path == "/dlna/desc.xml" -> ok(MediaServerProtocol.deviceDescription(uuid, name, location.substringBefore("/dlna/")))
            path == "/dlna/cd.xml" -> ok(MediaServerProtocol.contentDirectoryScpd)
            path == "/dlna/cm.xml" -> ok(MediaServerProtocol.connectionManagerScpd)
            path.startsWith("/dlna/event/") -> LocalMediaServer.Reply(
                200, "text/plain", ByteArray(0),
                mapOf("SID" to "uuid:" + UUID.randomUUID(), "TIMEOUT" to "Second-1800"),
            )
            path == "/dlna/control/cd" && method == "POST" -> {
                val text = String(body)
                when (MediaServerProtocol.soapAction(headers["soapaction"])) {
                    "Browse" -> ok(MediaServerProtocol.browseResponse(MediaServerProtocol.parseBrowse(text), shared()))
                    "GetSearchCapabilities" -> ok(MediaServerProtocol.soapResponse(MediaServerProtocol.CONTENT_DIRECTORY, "GetSearchCapabilities", listOf("SearchCaps" to "")))
                    "GetSortCapabilities" -> ok(MediaServerProtocol.soapResponse(MediaServerProtocol.CONTENT_DIRECTORY, "GetSortCapabilities", listOf("SortCaps" to "")))
                    "GetSystemUpdateID" -> ok(MediaServerProtocol.soapResponse(MediaServerProtocol.CONTENT_DIRECTORY, "GetSystemUpdateID", listOf("Id" to "1")))
                    else -> LocalMediaServer.Reply(500, xml, ByteArray(0))
                }
            }
            path == "/dlna/control/cm" && method == "POST" -> when (MediaServerProtocol.soapAction(headers["soapaction"])) {
                "GetProtocolInfo" -> ok(
                    MediaServerProtocol.soapResponse(
                        MediaServerProtocol.CONNECTION_MANAGER, "GetProtocolInfo",
                        listOf(
                            "Source" to listOf("video/mp4", "video/mp2t", "video/webm", "video/x-matroska", "audio/mpeg", "audio/mp4", "audio/aac")
                                .joinToString(",") { "http-get:*:$it:*" },
                            "Sink" to "",
                        ),
                    ),
                )
                "GetCurrentConnectionIDs" -> ok(MediaServerProtocol.soapResponse(MediaServerProtocol.CONNECTION_MANAGER, "GetCurrentConnectionIDs", listOf("ConnectionIDs" to "0")))
                else -> LocalMediaServer.Reply(500, xml, ByteArray(0))
            }
            else -> null
        }
    }

    private fun shared(): List<SharedMedia> = runBlocking { runCatching { library() }.getOrDefault(emptyList()) }.mapNotNull { e ->
        val (mime, ext) = dlnaType(e.mimeType, e.uri)
        val url = server.publishStable(e.id, Uri.parse(e.uri), mime, e.title, ext) ?: return@mapNotNull null
        val art = e.thumbnailPath?.let { java.io.File(it) }?.takeIf { it.isFile }?.let { file ->
            server.publishStable("art-" + e.id, Uri.fromFile(file), "image/jpeg", e.title, "jpg")
        }
        SharedMedia(e.id, e.title, mime, e.sizeBytes, e.durationMs, url, art)
    }

    // ---- SSDP: answer searches, announce ourselves ----

    private fun ssdpLoop() {
        val group = InetAddress.getByName("239.255.255.250")
        val socket = runCatching {
            MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(1900))
                @Suppress("DEPRECATION") joinGroup(group)
                soTimeout = 1_000
            }
        }.getOrNull()
        var lastAnnounce = 0L
        val buffer = ByteArray(2048)
        try {
            while (active.get() && !Thread.currentThread().isInterrupted) {
                if (System.currentTimeMillis() - lastAnnounce > 30_000) {
                    runCatching { announce(alive = true) }
                    lastAnnounce = System.currentTimeMillis()
                }
                if (socket == null) {
                    Thread.sleep(1_000)
                    continue
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (e: SocketTimeoutException) {
                    continue
                }
                val text = String(packet.data, 0, packet.length)
                val targets = MediaServerProtocol.matchSearch(text, uuid)
                if (targets.isEmpty()) continue
                DatagramSocket().use { reply ->
                    targets.forEach { st ->
                        val data = MediaServerProtocol.searchAnswer(st, uuid, location).toByteArray()
                        reply.send(DatagramPacket(data, data.size, packet.socketAddress))
                    }
                }
            }
        } catch (e: InterruptedException) {
            // stopping
        } catch (e: Exception) {
            // Wi-Fi went away; sharing stays "on" and resumes on the next start.
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun announce(alive: Boolean) {
        val group = InetAddress.getByName("239.255.255.250")
        DatagramSocket().use { s ->
            MediaServerProtocol.notificationTypes(uuid).forEach { nt ->
                val data = MediaServerProtocol.notify(nt, uuid, location, alive).toByteArray()
                s.send(DatagramPacket(data, data.size, group, 1900))
            }
        }
    }
}
