package app.universalmedia.feature.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import android.webkit.CookieManager
import android.webkit.WebSettings
import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.MediaKind
import app.universalmedia.media.detection.HlsPlaylist
import app.universalmedia.media.detection.HlsPlaylistParser
import app.universalmedia.media.detection.HlsSegmentList
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Preview pictures for "Media on this page".
 *  - Whole files (MP4, WebM…): a real frame from the file, read over the network
 *    (only the start of the file is fetched for most MP4s).
 *  - Streams (HLS/DASH) and anything that fails: the page's poster picture.
 * Sent with the page's cookies and address, like the browser would. Kept in memory only.
 */
internal object MediaPreview {
    private const val WIDTH = 320
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val misses = java.util.concurrent.ConcurrentHashMap<String, Long>()
    // Frame grabbing can block on slow servers; give it its own threads and a time limit. Turns are
    // taken before the clock starts: with a queue, cards further down timed out while still waiting
    // and never got a picture.
    private val pool = Executors.newCachedThreadPool()
    private val turns = Semaphore(2)

    fun cached(item: DetectedMedia): Bitmap? = cache.get(key(item))

    // The picture depends on the file and, for streams, on the page's cover picture.
    private fun key(item: DetectedMedia) = item.mediaUrl + "|" + item.thumbnailUrl.orEmpty()

    suspend fun load(context: Context, item: DetectedMedia): Bitmap? = withContext(Dispatchers.IO) {
        val key = key(item)
        cache.get(key)?.let { return@withContext it }
        // Try again after a while: a busy moment shouldn't leave a card blank for good.
        misses[key]?.let { if (System.currentTimeMillis() - it < 30_000) return@withContext null }
        val headers = headersFor(context, item)
        // Pull a real frame for whole files AND for streams (HLS/DASH) so each item shows its
        // own picture; fall back to a declared image, then to a placeholder. Loaded lazily per
        // visible card and cached, with only two running at once.
        val canFrame = item.format.kind == MediaKind.VIDEO || item.format.kind == MediaKind.STREAM_MANIFEST
        val isStream = item.format.kind == MediaKind.STREAM_MANIFEST
        suspend fun picture() = item.thumbnailUrl?.let { if (it.startsWith("data:")) inline(it) else image(it, imageHeaders(it, headers)) }
        suspend fun frame() = if (canFrame) turns.withPermit { if (isStream) streamFrame(context, item, headers) ?: frameOf(item, headers) else frameOf(item, headers) } else null
        // A stream's own picture is one small download; a frame from it takes several.
        val bitmap = if (isStream || item.thumbnailUrl?.startsWith("data:") == true) picture() ?: frame() else frame() ?: picture()
        if (bitmap != null) cache.put(key, bitmap) else misses[key] = System.currentTimeMillis()
        bitmap
    }

    private fun headersFor(context: Context, item: DetectedMedia): Map<String, String> = buildMap {
        runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()?.let { put("User-Agent", it) }
        item.pageUrl?.let { put("Referer", it) }
        runCatching { CookieManager.getInstance().getCookie(item.mediaUrl) }.getOrNull()?.let { put("Cookie", it) }
    }

    /** Pictures often live on another server: send it its own cookies, never the video site's. */
    private fun imageHeaders(url: String, headers: Map<String, String>): Map<String, String> = buildMap {
        putAll(headers - "Cookie")
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.let { put("Cookie", it) }
    }

    /** The picture the page's script took of the video on screen. */
    private fun inline(data: String): Bitmap? = runCatching {
        val bytes = android.util.Base64.decode(data.substringAfter("base64,"), android.util.Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    /**
     * A frame from an HLS stream. Android's frame reader only takes files, so this downloads one
     * short piece of the lowest quality and reads the frame from that. Encrypted streams are left alone.
     */
    private fun streamFrame(context: Context, item: DetectedMedia, headers: Map<String, String>): Bitmap? {
        if (item.format != app.universalmedia.core.model.MediaFormat.HLS) return null
        val smallest = item.variants.filter { !it.audioOnly && it.format == app.universalmedia.core.model.MediaFormat.HLS }.minByOrNull { it.height ?: Int.MAX_VALUE }
        var url = smallest?.url ?: item.mediaUrl
        val task = pool.submit<Bitmap?> {
            val file = java.io.File.createTempFile("preview", ".bin", context.cacheDir)
            val reader = MediaMetadataRetriever()
            try {
                var text = bytes(url, headers)?.decodeToString() ?: return@submit null
                (HlsPlaylistParser.parse(text, url) as? HlsPlaylist.Master)?.let { master ->
                    url = master.variants.filter { !it.audioOnly }.minByOrNull { it.height ?: Int.MAX_VALUE }?.url ?: return@submit null
                    text = bytes(url, headers)?.decodeToString() ?: return@submit null
                }
                val list = HlsSegmentList.parse(text, url) ?: return@submit null
                // A little way in: the very start is often black.
                val piece = list.segments.getOrNull((list.segments.size / 10).coerceAtMost(3)) ?: return@submit null
                if (piece.key != null || list.unsupportedReason != null) return@submit null
                file.outputStream().use { out ->
                    list.initUrl?.let { out.write(bytes(it, headers, list.initByteRange?.rangeHeader) ?: return@submit null) }
                    out.write(bytes(piece.url, headers, piece.byteRange?.rangeHeader) ?: return@submit null)
                }
                reader.setDataSource(file.absolutePath)
                if (Build.VERSION.SDK_INT >= 27) {
                    reader.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, WIDTH, WIDTH)
                } else {
                    reader.frameAtTime?.let(::scaled)
                }
            } catch (e: Exception) {
                null
            } finally {
                runCatching { reader.release() }
                file.delete()
            }
        }
        return try {
            task.get(20, TimeUnit.SECONDS)
        } catch (e: Exception) {
            task.cancel(true)
            null
        }
    }

    /** Fetches a small resource with the cookies of its own server; null on any error or over 8 MB. */
    private fun bytes(url: String, headers: Map<String, String>, range: String? = null): ByteArray? = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        imageHeaders(url, headers).forEach { (k, v) -> connection.setRequestProperty(k, v) }
        range?.let { connection.setRequestProperty("Range", it) }
        try {
            if (connection.responseCode !in 200..299) null else connection.inputStream.use { it.readBytesLimited(8 * 1024 * 1024) }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun frameOf(item: DetectedMedia, headers: Map<String, String>): Bitmap? {
        // For a stream, point the retriever at the manifest itself (a variant URL may be a
        // video-only representation); for a whole file, use the file.
        val url = if (item.format.kind == MediaKind.STREAM_MANIFEST) item.mediaUrl else (item.bestVariant?.url ?: item.mediaUrl)
        val task = pool.submit<Bitmap?> {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(url, headers)
                val durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: item.durationMs ?: 0L
                // A frame a little way in: the very first is often black.
                val atUs = (durationMs * 1000 / 10).coerceIn(0, 5_000_000)
                if (Build.VERSION.SDK_INT >= 27) {
                    r.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, WIDTH, WIDTH)
                } else {
                    r.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let(::scaled)
                }
            } catch (e: Exception) {
                null
            } finally {
                runCatching { r.release() }
            }
        }
        return try {
            task.get(12, TimeUnit.SECONDS)
        } catch (e: Exception) {
            task.cancel(true)
            null
        }
    }

    private fun image(url: String, headers: Map<String, String>): Bitmap? = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
        try {
            if (connection.responseCode !in 200..299) return@runCatching null
            val bytes = connection.inputStream.use { input -> input.readBytesLimited(5 * 1024 * 1024) } ?: return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= WIDTH) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun java.io.InputStream.readBytesLimited(max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > max) return null
        }
        return out.toByteArray()
    }

    private fun scaled(b: Bitmap): Bitmap =
        if (b.width <= WIDTH) b else Bitmap.createScaledBitmap(b, WIDTH, (b.height * WIDTH.toFloat() / b.width).toInt().coerceAtLeast(1), true)
}
