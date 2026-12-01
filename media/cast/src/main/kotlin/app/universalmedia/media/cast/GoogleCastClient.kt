package app.universalmedia.media.cast

import android.content.Context
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Uses Google's free Default Media Receiver, so no receiver registration (and no fee) is needed. */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/**
 * Chromecast / Google TV support through the Cast SDK. Everything runs on the
 * main thread. If Google Play services is missing, this simply finds nothing.
 */
internal class GoogleCastClient(private val context: Context) {

    private var castContext: CastContext? = null
    private val router: MediaRouter? = runCatching { MediaRouter.getInstance(context) }.getOrNull()
    private val selector = MediaRouteSelector.Builder()
        .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
        .build()

    private val _routes = MutableStateFlow<List<MediaRouter.RouteInfo>>(emptyList())
    val routes: StateFlow<List<MediaRouter.RouteInfo>> = _routes.asStateFlow()

    private var pending: (() -> Unit)? = null
    var onSessionEnded: (() -> Unit)? = null
    var onSessionFailed: ((String) -> Unit)? = null

    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = runPending()
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = runPending()
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            pending = null
            connectTimeout?.let { handler.removeCallbacks(it) }
            onSessionFailed?.invoke(explain(error))
        }
        override fun onSessionEnded(session: CastSession, error: Int) { onSessionEnded?.invoke() }
        override fun onSessionStarting(session: CastSession) {}
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumeFailed(session: CastSession, error: Int) {}
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    fun init() {
        if (castContext != null) return
        runCatching {
            CastContext.getSharedInstance(context, Executors.newSingleThreadExecutor())
                .addOnSuccessListener { ctx ->
                    castContext = ctx
                    ctx.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
                }
        }
    }

    fun startDiscovery() {
        init()
        router?.addCallback(selector, routerCallback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        refresh()
    }

    fun stopDiscovery() {
        router?.removeCallback(routerCallback)
    }

    private fun refresh() {
        val r = router ?: return
        _routes.value = r.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(selector) }
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var connectTimeout: Runnable? = null

    private fun explain(error: Int): String {
        val name = runCatching { com.google.android.gms.cast.CastStatusCodes.getStatusCodeString(error) }.getOrNull()
        val why = when (error) {
            com.google.android.gms.cast.CastStatusCodes.NETWORK_ERROR,
            com.google.android.gms.cast.CastStatusCodes.TIMEOUT -> "The Chromecast didn't answer. Check it's on and on the same Wi-Fi as the phone (not a guest network)."
            com.google.android.gms.cast.CastStatusCodes.CANCELED,
            com.google.android.gms.cast.CastStatusCodes.INTERRUPTED -> "Connecting was cancelled. Try again."
            com.google.android.gms.cast.CastStatusCodes.APPLICATION_NOT_FOUND,
            com.google.android.gms.cast.CastStatusCodes.APPLICATION_NOT_RUNNING -> "The Chromecast couldn't open its media player. Restart the Chromecast and try again."
            com.google.android.gms.cast.CastStatusCodes.AUTHENTICATION_FAILED -> "The Chromecast refused the connection. Restart it and try again."
            else -> "Couldn't connect to the Chromecast."
        }
        return "$why (${name ?: "error"} $error)"
    }

    private fun runPending() {
        connectTimeout?.let { handler.removeCallbacks(it) }
        connectTimeout = null
        val action = pending
        pending = null
        action?.invoke()
    }

    private val session: CastSession? get() = castContext?.sessionManager?.currentCastSession

    /** Connects to [routeId] (starting a session if needed) and plays [url]. [name] finds it again if its id changed (e.g. renamed). */
    fun load(routeId: String, name: String, url: String, title: String, mimeType: String) {
        val r = router ?: throw CastException("Chromecast isn't available on this phone.")
        if (castContext == null) throw CastException("Google Cast is still starting or isn't available. Wait a moment and try again; it needs Google Play services.")
        val castRoutes = r.routes.filter { !it.isDefault && it.matchesSelector(selector) }
        val route = castRoutes.firstOrNull { it.id == routeId }
            ?: castRoutes.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: throw CastException(
                "Can't reach $name right now. Make sure it's on and on the same Wi-Fi as the phone, then open Connect and wait for it to appear.",
            )
        if (!route.isEnabled) throw CastException("$name is busy or asleep. Wake it with its remote and try again.")
        val routeId = route.id
        val start = {
            val media = MediaInfo.Builder(url)
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(mimeType)
                .setMetadata(
                    MediaMetadata(if (mimeType.startsWith("audio")) MediaMetadata.MEDIA_TYPE_MUSIC_TRACK else MediaMetadata.MEDIA_TYPE_MOVIE)
                        .apply { putString(MediaMetadata.KEY_TITLE, title) },
                )
                .build()
            session?.remoteMediaClient?.load(MediaLoadRequestData.Builder().setMediaInfo(media).setAutoplay(true).build())
            Unit
        }
        if (session?.isConnected == true && r.selectedRoute.id == routeId) {
            start()
        } else {
            pending = start
            // If the Chromecast never answers, say so instead of waiting forever.
            connectTimeout?.let { handler.removeCallbacks(it) }
            connectTimeout = Runnable {
                if (pending != null) {
                    pending = null
                    onSessionFailed?.invoke("$name didn't answer within 20 seconds. Check it's on and on the same Wi-Fi, or restart it.")
                }
            }.also { handler.postDelayed(it, 20_000) }
            r.selectRoute(route)
        }
    }

    fun play() { session?.remoteMediaClient?.play() }
    fun pause() { session?.remoteMediaClient?.pause() }
    fun seek(ms: Long) { session?.remoteMediaClient?.seek(MediaSeekOptions.Builder().setPosition(ms).build()) }

    fun changeVolume(delta: Double) {
        val s = session ?: return
        runCatching { s.volume = (s.volume + delta).coerceIn(0.0, 1.0) }
    }

    fun stop() {
        session?.remoteMediaClient?.stop()
        castContext?.sessionManager?.endCurrentSession(true)
    }

    fun status(): RemoteStatus? {
        val client = session?.remoteMediaClient ?: return null
        return RemoteStatus(
            positionMs = client.approximateStreamPosition,
            durationMs = client.streamDuration.coerceAtLeast(0),
            playing = client.isPlaying,
            ended = client.idleReason == com.google.android.gms.cast.MediaStatus.IDLE_REASON_FINISHED,
        )
    }
}
