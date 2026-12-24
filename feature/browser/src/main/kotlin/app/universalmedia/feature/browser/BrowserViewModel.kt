package app.universalmedia.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.universalmedia.core.database.BookmarkDao
import app.universalmedia.core.database.BookmarkEntity
import app.universalmedia.core.database.HistoryDao
import app.universalmedia.core.database.HistoryEntity
import app.universalmedia.core.datastore.SettingsRepository
import app.universalmedia.core.model.AppSettings
import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.DetectionOrigin
import app.universalmedia.media.detection.MediaDetectionEngine
import app.universalmedia.media.detection.PageMetadata
import app.universalmedia.media.detection.PageSourceScanner
import app.universalmedia.media.detection.ResolveRequest
import app.universalmedia.media.detection.ResolveResult
import app.universalmedia.media.detection.UrlUtils
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BrowserTab(
    val id: String,
    val url: String = "",
    val title: String = "",
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val detected: List<DetectedMedia> = emptyList(),
    /** Finds from before the address last changed without a new page (feeds load the next video early). */
    val earlier: List<DetectedMedia> = emptyList(),
    /** The video on screen, as the page's script reports it. */
    val playing: app.universalmedia.media.detection.NowPlaying? = null,
    val playingInMainFrame: Boolean = false,
    /** What the page's own data says about each of its videos. */
    val records: List<app.universalmedia.media.detection.PageRecord> = emptyList(),
    /** URL the WebView should load next; consumed by the UI. */
    val pendingLoad: String? = null,
    /** Last page URL handed to site adapters, to avoid resolving the same page twice. */
    val resolvedPageUrl: String? = null,
    /** The page's poster picture for its video, shown on streams found on this page. */
    val pagePoster: String? = null,
) {
    val isStartPage: Boolean get() = url.isBlank() && pendingLoad == null
    val displayTitle: String get() = title.ifBlank { UrlUtils.hostOf(url) ?: "New tab" }
}

/** What the media sheet lists for this tab, with the video on screen first. */
internal fun BrowserTab.arrangedMedia(): app.universalmedia.media.detection.ArrangedMedia =
    app.universalmedia.media.detection.PlayingNow.arrange(detected, earlier, playing, title, records)

data class BrowserUiState(
    val tabs: List<BrowserTab>,
    val activeTabId: String,
    val settings: AppSettings = AppSettings(),
    val isBookmarked: Boolean = false,
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val history: List<HistoryEntity> = emptyList(),
) {
    val activeTab: BrowserTab get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
}

/**
 * Owns browser tabs, history, bookmarks and in-page media detection.
 * Scoped to the Activity so tabs survive moving between app sections.
 * WebView instances live in [WebViewPool]; this class never touches a View.
 */
class BrowserViewModel(
    private val bookmarkDao: BookmarkDao,
    private val historyDao: HistoryDao,
    settingsRepository: SettingsRepository,
    private val detectionEngine: MediaDetectionEngine,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel(), BrowserEvents {

    private data class Session(val tabs: List<BrowserTab>, val activeTabId: String) {
        val activeTab: BrowserTab get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
    }

    private val session = MutableStateFlow(newTab().let { Session(listOf(it), it.id) })

    /** The real tabs, put aside while the app is open with the decoy PIN. */
    private var realSession: Session? = null

    /** With the decoy PIN the browser starts with one empty tab; the real tabs return afterwards. */
    fun setDecoy(on: Boolean) {
        val saved = realSession
        if (on && saved == null) {
            realSession = session.value
            session.value = newTab().let { Session(listOf(it), it.id) }
        } else if (!on && saved != null) {
            session.value = saved
            realSession = null
        }
    }

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** One-off user-facing notices (e.g. "Sign-in required"), shown as toasts. */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val settings: StateFlow<AppSettings> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val isBookmarked: Flow<Boolean> = session
        .map { it.activeTab.url }
        .distinctUntilChanged()
        .flatMapLatest { url -> if (url.isBlank()) flowOf(false) else bookmarkDao.observeIsBookmarked(url) }

    val uiState: StateFlow<BrowserUiState> = combine(
        session,
        settings,
        isBookmarked,
        bookmarkDao.observeAll(),
        historyDao.observeRecent(HISTORY_LIMIT),
    ) { s, st, bookmarked, bookmarks, history ->
        BrowserUiState(s.tabs, s.activeTabId, st, bookmarked, bookmarks, history)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        session.value.let { BrowserUiState(it.tabs, it.activeTabId) },
    )

    // ---- Commands from the UI -------------------------------------------------

    /** Handles text typed into the address bar. */
    fun submit(input: String) {
        val url = AddressBarResolver.resolve(input, settings.value.searchEngine)
        if (url.isNotEmpty()) load(session.value.activeTabId, url)
    }

    // Reading pages and stream lists can take a moment on big sites; keep it off the UI thread.
    private suspend fun resolveOffMain(r: ResolveRequest) =
        kotlinx.coroutines.withContext(Dispatchers.Default) { detectionEngine.resolve(r) }
    private suspend fun resolvePageOffMain(r: ResolveRequest) =
        kotlinx.coroutines.withContext(Dispatchers.Default) { detectionEngine.resolvePage(r) }

    /** Opens a web search for [query] in a new tab, keeping the current page. */
    fun searchWeb(query: String) {
        val url = AddressBarResolver.resolve(query.trim(), settings.value.searchEngine)
        if (url.isNotEmpty()) open(url, inNewTab = true)
    }

    /** Opens a URL, e.g. from a bookmark, history entry or another app. */
    fun open(url: String, inNewTab: Boolean = false) {
        if (inNewTab) {
            val tab = newTab(pendingLoad = url)
            session.update { it.copy(tabs = it.tabs + tab, activeTabId = tab.id) }
        } else {
            load(session.value.activeTabId, url)
        }
    }

    /**
     * A link shared from another app: open it in a new tab and analyse it right
     * away, so a direct file or a supported page shows its media immediately.
     */
    fun openShared(url: String) {
        val tab = newTab(pendingLoad = url).copy(resolvedPageUrl = url)
        session.update { it.copy(tabs = it.tabs + tab, activeTabId = tab.id) }
        viewModelScope.launch {
            val request = ResolveRequest(url = url, origin = DetectionOrigin.SHARE_INTENT)
            val result = when {
                detectionEngine.hasPageAdapter(url) -> resolvePageOffMain(request)
                detectionEngine.isCandidate(url) -> resolveOffMain(request)
                else -> ResolveResult.NotMedia // an ordinary page: in-page detection takes over as it loads
            }
            when (result) {
                is ResolveResult.Found -> addDetected(tab.id, result.media)
                is ResolveResult.Unavailable -> _messages.tryEmit(result.reason)
                ResolveResult.NotMedia -> Unit
            }
        }
    }

    fun newTabAndSelect() {
        val tab = newTab()
        session.update { it.copy(tabs = it.tabs + tab, activeTabId = tab.id) }
    }

    fun selectTab(id: String) = session.update { s -> if (s.tabs.any { it.id == id }) s.copy(activeTabId = id) else s }

    fun closeTab(id: String) = session.update { s ->
        val index = s.tabs.indexOfFirst { it.id == id }
        if (index < 0) return@update s
        val remaining = s.tabs.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            val fresh = newTab()
            Session(listOf(fresh), fresh.id)
        } else {
            val active = if (s.activeTabId == id) remaining[(index - 1).coerceAtLeast(0)].id else s.activeTabId
            Session(remaining, active)
        }
    }

    fun goHome() = updateTab(session.value.activeTabId) {
        it.copy(url = "", title = "", detected = emptyList(), earlier = emptyList(), records = emptyList(), playing = null, playingInMainFrame = false, pagePoster = null, isLoading = false, pendingLoad = null)
    }

    fun consumePendingLoad(tabId: String) = updateTab(tabId) { it.copy(pendingLoad = null) }

    fun toggleBookmark() {
        val tab = session.value.activeTab
        if (tab.url.isBlank()) return
        viewModelScope.launch {
            if (uiState.value.isBookmarked) {
                bookmarkDao.deleteByUrl(tab.url)
            } else {
                bookmarkDao.insert(BookmarkEntity(url = tab.url, title = tab.displayTitle, createdAt = clock()))
            }
        }
    }

    fun removeBookmark(url: String) {
        viewModelScope.launch { bookmarkDao.deleteByUrl(url) }
    }

    fun clearHistory() {
        viewModelScope.launch { historyDao.clear() }
    }

    /** Hides an organized entry and every quality it stands for. */
    fun dismissDetected(tabId: String, urls: Set<String>) = updateTab(tabId) { tab ->
        // With its repeats, or the same video would pop straight back up from another link.
        val gone = (tab.detected + tab.earlier).filter { it.mediaUrl in urls }
        fun hidden(m: DetectedMedia) = m.mediaUrl in urls || gone.any { app.universalmedia.media.detection.MediaGrouping.sameVideo(it, m) }
        tab.copy(detected = tab.detected.filterNot(::hidden), earlier = tab.earlier.filterNot(::hidden))
    }

    // ---- Events from WebView (see WebViewPool) -------------------------------

    // Counted off the UI thread without touching screen state, so ad-heavy pages stay fast.
    private val blockedCounts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private val blockedPage = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun blockedOn(tabId: String): Int = blockedCounts[tabId]?.get() ?: 0

    override fun onBlocked(tabId: String) {
        blockedCounts.getOrPut(tabId) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
    }

    override fun onNewWindow(tabId: String, url: String) {
        viewModelScope.launch { open(url, inNewTab = true) }
    }

    override fun onPageStarted(tabId: String, url: String) {
        if (url == BLANK) return
        if (blockedPage.put(tabId, url) != url) blockedCounts[tabId]?.set(0)
        updateTab(tabId) {
            // Our own load() already cleared the list; a new page from a link click clears
            // in-page finds but keeps what came from a shared link.
            val samePage = url == it.url
            val kept = if (samePage) it.detected else it.detected.filter { d -> d.origin == DetectionOrigin.SHARE_INTENT }
            // A new page has its own cover picture; don't show the last video's.
            it.copy(
                url = url, isLoading = true, progress = 5, detected = kept,
                earlier = if (samePage) it.earlier else emptyList(),
                records = if (samePage) it.records else emptyList(),
                playing = null, playingInMainFrame = false,
                pagePoster = if (samePage) it.pagePoster else null,
            )
        }
    }

    override fun onPageFinished(tabId: String, url: String, title: String) {
        if (url == BLANK) return
        updateTab(tabId) { it.copy(url = url, isLoading = false, progress = 100, title = title.ifBlank { it.title }) }
        recordHistory(url, title)
        resolvePageIfSupported(tabId, url, title)
    }

    override fun onUrlChanged(tabId: String, url: String) {
        if (url == BLANK) return
        updateTab(tabId) {
            // Sites that switch videos without reloading (only the address changes): start fresh too.
            // Only after the page has loaded: during a load this is just a redirect, and what was found stays.
            val newPage = !it.isLoading && it.url.isNotEmpty() && url.substringBefore('#') != it.url.substringBefore('#')
            if (newPage) {
                // Set aside rather than dropped: a feed has usually loaded the video being swiped to
                // already, and won't load it again.
                val (shared, found) = it.detected.partition { d -> d.origin == DetectionOrigin.SHARE_INTENT }
                it.copy(
                    url = url, pagePoster = null, detected = shared,
                    earlier = (found + it.earlier).distinctBy { d -> d.mediaUrl }.take(MAX_EARLIER_PER_TAB),
                )
            } else {
                it.copy(url = url)
            }
        }
        resolvePageIfSupported(tabId, url, null)
    }

    override fun onTitleChanged(tabId: String, title: String) = updateTab(tabId) { it.copy(title = title) }

    override fun onProgress(tabId: String, progress: Int) = updateTab(tabId) {
        it.copy(progress = progress, isLoading = progress < 100)
    }

    override fun onNavigationState(tabId: String, canGoBack: Boolean, canGoForward: Boolean) =
        updateTab(tabId) { it.copy(canGoBack = canGoBack, canGoForward = canGoForward) }

    /** Called on the WebView's network thread for every sub-resource. Must stay cheap. */
    override fun onResourceRequest(tabId: String, url: String, mimeHint: String?) = resolveFound(tabId, url, mimeHint, null)

    /** [declared] is what the page says about its own video (title, length), when known. */
    private fun resolveFound(tabId: String, url: String, mimeHint: String?, declared: PageMetadata.Declared?) {
        if (!settings.value.detectionEnabled) return
        if (declared == null && !detectionEngine.isCandidate(url, mimeHint)) return
        val tab = session.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.detected.any { it.mediaUrl == url }) return
        if (tab.earlier.any { it.mediaUrl == url }) {
            // Known from before the address changed and in use again: list it, no need to look it up twice.
            updateTab(tabId) { t ->
                val known = t.earlier.firstOrNull { it.mediaUrl == url } ?: return@updateTab t
                t.copy(detected = listOf(known) + t.detected, earlier = t.earlier - known)
            }
            return
        }
        viewModelScope.launch {
            val result = resolveOffMain(
                ResolveRequest(
                    url = url,
                    origin = DetectionOrigin.IN_APP_BROWSER,
                    pageUrl = tab.url.ifBlank { null },
                    pageTitle = declared?.title ?: tab.title,
                    mimeType = mimeHint,
                ),
            )
            if (result is ResolveResult.Found) {
                addDetected(tabId, result.media.map { m -> if (m.durationMs == null && declared?.durationMs != null) m.copy(durationMs = declared.durationMs) else m })
            }
        }
    }

    private val _saveRequests = MutableSharedFlow<DetectedMedia>(extraBufferCapacity = 4)

    /** Files a site offered through its own Download button; the screen saves them like any other. */
    val saveRequests: SharedFlow<DetectedMedia> = _saveRequests.asSharedFlow()

    override fun onDownloadRequested(tabId: String, url: String, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        val name = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
        val ext = name.substringAfterLast('.', "")
        val format = mimeType?.let { app.universalmedia.core.model.MediaFormat.fromMimeType(it) }
            ?: app.universalmedia.core.model.MediaFormat.fromExtension(ext)
        if (format == null || format.kind == app.universalmedia.core.model.MediaKind.SUBTITLE || format.kind == app.universalmedia.core.model.MediaKind.UNKNOWN) {
            _messages.tryEmit("“$name” isn't a video or song, so Universal Media doesn't save it. Open the page in your phone's browser to download it.")
            return
        }
        val tab = session.value.tabs.firstOrNull { it.id == tabId }
        val media = DetectedMedia(
            id = "dl" + url.hashCode().toUInt().toString(16),
            mediaUrl = url,
            format = format,
            origin = DetectionOrigin.IN_APP_BROWSER,
            detectedAtMillis = System.currentTimeMillis(),
            pageUrl = tab?.url?.ifBlank { null },
            title = name.substringBeforeLast('.').ifBlank { tab?.title },
            sourceHost = UrlUtils.hostOf(tab?.url ?: url),
            mimeType = mimeType ?: format.mimeTypes.firstOrNull(),
            variants = listOf(
                app.universalmedia.core.model.MediaVariant(
                    url = url,
                    format = format,
                    estimatedBytes = contentLength.takeIf { it > 0 },
                ),
            ),
        )
        _saveRequests.tryEmit(media)
    }

    override fun onPlayingNow(tabId: String, playing: app.universalmedia.media.detection.NowPlaying, mainFrame: Boolean) {
        val tab = session.value.tabs.firstOrNull { it.id == tabId } ?: return
        // An embedded player counts only when the page itself has no video on screen (ads are often embedded).
        if (!mainFrame && tab.playingInMainFrame) return
        updateTab(tabId) { it.copy(playing = playing, playingInMainFrame = mainFrame) }
        lookUpOnScreen(tabId)
        // It is a video even when its address doesn't look like one.
        // (Not on YouTube, whose terms don't allow saving videos this way.)
        playing.src?.takeIf { it.startsWith("http") && !isYouTube(it) && !isYouTube(tab.url) }?.let { src ->
            onResourceRequest(tabId, src, if (detectionEngine.isCandidate(src)) null else "video/mp4")
        }
    }

    override fun onPageData(tabId: String, text: String) {
        val pageUrl = session.value.tabs.firstOrNull { it.id == tabId }?.url ?: return
        if (!settings.value.detectionEnabled || isYouTube(pageUrl)) return
        viewModelScope.launch(Dispatchers.Default) { addRecords(tabId, app.universalmedia.media.detection.PageRecords.find(text)) }
    }

    private fun addRecords(tabId: String, found: List<app.universalmedia.media.detection.PageRecord>) {
        if (found.isEmpty()) return
        updateTab(tabId) { it.copy(records = (found + it.records).distinctBy { r -> r.urls.map(app.universalmedia.media.detection.PageRecords::pathOf).toSet() }.take(MAX_RECORDS_PER_TAB)) }
        lookUpOnScreen(tabId)
    }

    /** When the page's data names the video on screen but its links weren't seen yet, looks those up. */
    private fun lookUpOnScreen(tabId: String) {
        val tab = session.value.tabs.firstOrNull { it.id == tabId } ?: return
        val record = tab.playing?.let { app.universalmedia.media.detection.PlayingNow.recordOnScreen(tab.records, it) } ?: return
        val paths = record.urls.map(app.universalmedia.media.detection.PageRecords::pathOf).toSet()
        val known = (tab.detected + tab.earlier).any { m ->
            app.universalmedia.media.detection.MediaGrouping.urlsOf(m).any { app.universalmedia.media.detection.PageRecords.pathOf(it) in paths }
        }
        if (!known) record.urls.take(4).forEach { onResourceRequest(tabId, it, null) }
    }

    private fun isYouTube(url: String): Boolean {
        val host = UrlUtils.hostOf(url)?.lowercase() ?: return false
        return listOf("youtube.com", "youtube-nocookie.com", "youtu.be", "googlevideo.com").any { host == it || host.endsWith(".$it") }
    }

    override fun onPageMedia(tabId: String, urls: List<String>) {
        urls.forEach { onResourceRequest(tabId, it, null) }
    }

    override fun onPageSource(tabId: String, html: String) {
        if (!settings.value.detectionEnabled) return
        val pageUrl = session.value.tabs.firstOrNull { it.id == tabId }?.url?.ifBlank { null }
        viewModelScope.launch(Dispatchers.Default) {
            if (pageUrl == null || !isYouTube(pageUrl)) addRecords(tabId, app.universalmedia.media.detection.PageRecords.find(html))
            // What the page declares as its own video (Open Graph, JSON-LD, <video>, player setup).
            val declared = PageMetadata.read(html, pageUrl)
            // Only if the tab is still on the page this HTML came from.
            declared.posterUrl?.let { poster ->
                updateTab(tabId) { tab ->
                    if (pageUrl != null && tab.url != pageUrl) tab
                    else tab.copy(pagePoster = poster, detected = normalizePosters(tab.detected, poster))
                }
            }
            declared.urls.forEach { resolveFound(tabId, it, null, declared) }
            // Fill in the length for media the player already loaded, when the page states it.
            if (declared.durationMs != null) {
                updateTab(tabId) { tab ->
                    if (tab.detected.none { it.durationMs == null && it.mediaUrl in declared.urls }) tab
                    else tab.copy(detected = tab.detected.map { if (it.durationMs == null && it.mediaUrl in declared.urls) it.copy(durationMs = declared.durationMs) else it })
                }
            }
            PageSourceScanner.findManifestUrls(html).forEach { if (it !in declared.urls) onResourceRequest(tabId, it, null) }
        }
    }

    // ---- Internals ------------------------------------------------------------

    private fun load(tabId: String, url: String) = updateTab(tabId) {
        it.copy(url = url, pendingLoad = url, detected = emptyList(), earlier = emptyList(), records = emptyList(), playing = null, playingInMainFrame = false, pagePoster = null, isLoading = true, progress = 5, resolvedPageUrl = null)
    }

    /** Lets a dedicated site adapter describe the page itself (title, all qualities). */
    private fun resolvePageIfSupported(tabId: String, url: String, title: String?) {
        if (!settings.value.detectionEnabled || !detectionEngine.hasPageAdapter(url)) return
        val tab = session.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.resolvedPageUrl == url) return
        updateTab(tabId) { it.copy(resolvedPageUrl = url) }
        viewModelScope.launch {
            val result = resolvePageOffMain(
                ResolveRequest(url = url, origin = DetectionOrigin.IN_APP_BROWSER, pageTitle = title),
            )
            if (result is ResolveResult.Found) addDetected(tabId, result.media)
        }
    }

    /** Adds new finds; when the same file is found twice, keeps the richer description. */
    private fun addDetected(tabId: String, media: List<DetectedMedia>) = updateTab(tabId) { tab ->
        var list = tab.detected
        for (found in media) {
            val index = list.indexOfFirst { it.mediaUrl == found.mediaUrl || it.id == found.id }
            list = when {
                index < 0 -> listOf(found) + list
                found.variants.size > list[index].variants.size -> list.toMutableList().also { it[index] = found }
                else -> list
            }
        }
        if (list === tab.detected) tab else tab.copy(detected = normalizePosters(list, tab.pagePoster).take(MAX_DETECTED_PER_TAB))
    }

    /**
     * The page's social-share image is a good stand-in only when the page is one video. On a feed
     * of many videos it would make them all look identical, so once there's more than one we don't
     * attach it — each card then shows its own frame where it has one, or a neutral placeholder.
     */
    private fun normalizePosters(list: List<DetectedMedia>, poster: String?): List<DetectedMedia> {
        if (poster == null) return list
        return if (list.size <= 1) {
            list.map {
                if (it.thumbnailUrl == null && it.format.kind == app.universalmedia.core.model.MediaKind.STREAM_MANIFEST) {
                    it.copy(thumbnailUrl = poster)
                } else {
                    it
                }
            }
        } else {
            // Remove the shared page image we may have attached earlier when it was the only video.
            list.map { if (it.thumbnailUrl == poster) it.copy(thumbnailUrl = null) else it }
        }
    }

    private fun recordHistory(url: String, title: String) {
        if (!UrlUtils.isHttp(url)) return
        viewModelScope.launch {
            val now = clock()
            val last = historyDao.latestFor(url)
            if (last != null && now - last.visitedAt < HISTORY_MERGE_WINDOW_MS) {
                historyDao.touch(last.id, title.ifBlank { last.title }, now)
            } else {
                historyDao.insert(HistoryEntity(url = url, title = title.ifBlank { url }, visitedAt = now))
            }
        }
    }

    private fun updateTab(tabId: String, transform: (BrowserTab) -> BrowserTab) = session.update { s ->
        s.copy(tabs = s.tabs.map { if (it.id == tabId) transform(it) else it })
    }

    private fun newTab(pendingLoad: String? = null) = BrowserTab(
        id = UUID.randomUUID().toString(),
        url = pendingLoad.orEmpty(),
        pendingLoad = pendingLoad,
    )

    companion object {
        private const val BLANK = "about:blank"
        private const val HISTORY_LIMIT = 300
        private const val MAX_DETECTED_PER_TAB = 50
        private const val MAX_EARLIER_PER_TAB = 60
        private const val MAX_RECORDS_PER_TAB = 300
        private const val HISTORY_MERGE_WINDOW_MS = 30 * 60 * 1000L

        fun factory(
            bookmarkDao: BookmarkDao,
            historyDao: HistoryDao,
            settingsRepository: SettingsRepository,
            detectionEngine: MediaDetectionEngine,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { BrowserViewModel(bookmarkDao, historyDao, settingsRepository, detectionEngine) }
        }
    }
}
