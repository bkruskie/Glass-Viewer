package app.universalmedia.feature.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import app.universalmedia.core.model.AppSettings
import org.json.JSONArray
import org.json.JSONTokener

/** Callbacks from WebView into the browser state holder. */
interface BrowserEvents {
    fun onPageStarted(tabId: String, url: String)
    fun onPageFinished(tabId: String, url: String, title: String)
    fun onUrlChanged(tabId: String, url: String)
    fun onTitleChanged(tabId: String, title: String)
    fun onProgress(tabId: String, progress: Int)
    fun onNavigationState(tabId: String, canGoBack: Boolean, canGoForward: Boolean)

    /** Invoked on a background thread for every resource the page requests. */
    fun onResourceRequest(tabId: String, url: String, mimeHint: String?)

    /** Media element sources found by the in-page probe. */
    fun onPageMedia(tabId: String, urls: List<String>)

    /** The video on screen right now. [mainFrame] is false for a player embedded from another site. */
    fun onPlayingNow(tabId: String, playing: app.universalmedia.media.detection.NowPlaying, mainFrame: Boolean) {}

    /** JSON or HTML the page fetched that mentions media (feeds load their next videos this way). */
    fun onPageData(tabId: String, text: String) {}

    /** The page's HTML, scanned for stream links embedded in player configuration. */
    fun onPageSource(tabId: String, html: String)

    /** The site offered a file through its own Download button or link. */
    fun onDownloadRequested(tabId: String, url: String, contentDisposition: String?, mimeType: String?, contentLength: Long) {}

    /** A link or button asked for a new window (target=_blank, window.open after a tap). */
    fun onNewWindow(tabId: String, url: String) {}

    /** An ad, tracker or pop-up was blocked on this tab. Background thread. */
    fun onBlocked(tabId: String) {}
}

/**
 * Activity-scoped owner of one WebView per tab, so pages keep their state while
 * the user moves between Browser, Library, etc. Destroy with [destroyAll].
 */
class WebViewPool(private val context: Context) {

    class FullscreenVideo(val view: View, val callback: WebChromeClient.CustomViewCallback)

    private val views = HashMap<String, WebView>()

    /** Non-null while a page shows a video in fullscreen. Observed by Compose. */
    var fullscreen by mutableStateOf<FullscreenVideo?>(null)
        private set

    fun obtain(tabId: String, events: BrowserEvents): WebView =
        views.getOrPut(tabId) { create(tabId, events) }

    fun peek(tabId: String): WebView? = views[tabId]

    fun retainOnly(tabIds: Set<String>) {
        (views.keys - tabIds).forEach(::release)
    }

    fun release(tabId: String) {
        views.remove(tabId)?.let { webView ->
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.destroy()
        }
    }

    fun destroyAll() {
        views.keys.toList().forEach(::release)
    }

    fun exitFullscreen() {
        fullscreen?.callback?.onCustomViewHidden()
        fullscreen = null
    }

    /** Read on WebView's network thread, so kept volatile. */
    @Volatile private var blockAds = true

    fun applySettings(webView: WebView, settings: AppSettings) {
        blockAds = settings.blockAds
        webView.settings.javaScriptEnabled = settings.javascriptEnabled
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, !settings.blockThirdPartyCookies)
    }

    /** Re-runs the in-page media probe, e.g. after the user started a player. */
    fun scanForMedia(tabId: String, events: BrowserEvents) {
        val webView = views[tabId] ?: return
        webView.evaluateJavascript(MEDIA_PROBE_JS) { events.onPageMedia(tabId, parseProbeResult(it)) }
        readPageSource(webView, tabId, events)
    }

    private fun readPageSource(webView: WebView, tabId: String, events: BrowserEvents) {
        if (!webView.settings.javaScriptEnabled) return
        webView.evaluateJavascript(PAGE_SOURCE_JS) { raw ->
            val html = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
            if (!html.isNullOrEmpty()) events.onPageSource(tabId, html)
        }
    }

    /** Wipes cookies, site storage, caches and back/forward history for every tab. */
    fun clearBrowsingData() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        views.values.forEach {
            it.clearCache(true)
            it.clearHistory()
            it.clearFormData()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(tabId: String, events: BrowserEvents): WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = true
            // Pages can't open windows on their own; a tap that asks for one goes through
            // onCreateWindow below, where pop-ups are filtered and real links open as a tab.
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(settings, true)
        }
        installLiveProbe(this, tabId, events)

        // A site's own Download button (YouTube Studio, Google Drive, Vimeo…): hand the file to the app.
        setDownloadListener { url, _, contentDisposition, mimeType, contentLength ->
            events.onDownloadRequested(tabId, url, contentDisposition, mimeType, contentLength)
        }
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                url?.let { events.onPageStarted(tabId, it) }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (view == null || url == null) return
                events.onPageFinished(tabId, url, view.title.orEmpty())
                events.onNavigationState(tabId, view.canGoBack(), view.canGoForward())
                readPageSource(view, tabId, events)
                // Many sites add their player a moment after the page loads; look again once.
                view.postDelayed({ if (view.url == url && views[tabId] === view) readPageSource(view, tabId, events) }, 4_000)
                if (view.settings.javaScriptEnabled && !liveProbeSupported) {
                    view.evaluateJavascript(MEDIA_PROBE_JS) { events.onPageMedia(tabId, parseProbeResult(it)) }
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (view == null || url == null) return
                events.onUrlChanged(tabId, url)
                events.onNavigationState(tabId, view.canGoBack(), view.canGoForward())
                // Sites that change video without a reload: read the page again once it settles.
                view.postDelayed({ if (view.url == url && views[tabId] === view) readPageSource(view, tabId, events) }, 2_000)
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString() ?: return null
                if (blockAds && !request.isForMainFrame && AdBlocker.isBlockedUrl(url)) {
                    events.onBlocked(tabId)
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                }
                // Otherwise observe only: the request continues untouched to the network.
                events.onResourceRequest(tabId, url, null)
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val scheme = request?.url?.scheme?.lowercase() ?: return false
                // Redirect ads: the page tries to send the whole tab to an ad network.
                if (blockAds && request.isForMainFrame && AdBlocker.isBlockedUrl(request.url.toString())) {
                    events.onBlocked(tabId)
                    return true
                }
                // Stay inside the browser for web content; block app-launching schemes (intent:, market:...).
                return scheme !in setOf("http", "https", "about", "data", "blob")
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                events.onProgress(tabId, newProgress)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                events.onTitleChanged(tabId, title.orEmpty())
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null || callback == null) return
                fullscreen = FullscreenVideo(view, callback)
            }

            override fun onHideCustomView() {
                fullscreen = null
            }

            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                if (view == null || resultMsg == null) return false
                // Pop-ups that weren't asked for by a tap are dropped outright.
                if (blockAds && !isUserGesture) {
                    events.onBlocked(tabId)
                    return false
                }
                // A plain link (target=_blank) names its address right away.
                val hit = view.hitTestResult
                val href = hit.extra?.takeIf {
                    hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                }
                if (href != null && (href.startsWith("http://") || href.startsWith("https://"))) {
                    if (blockAds && AdBlocker.isBlockedUrl(href)) events.onBlocked(tabId) else events.onNewWindow(tabId, href)
                    return false
                }
                // window.open from script: catch where the new window goes, then decide.
                val probe = WebView(view.context)
                var handled = false
                fun finish(url: String?) {
                    if (handled) return
                    handled = true
                    if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                        if (blockAds && AdBlocker.isBlockedUrl(url)) events.onBlocked(tabId) else events.onNewWindow(tabId, url)
                    }
                    probe.post { probe.stopLoading(); probe.destroy() }
                }
                probe.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, r: WebResourceRequest?): Boolean {
                        finish(r?.url?.toString())
                        return true
                    }
                    override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                        if (url != null && url != "about:blank") finish(url)
                    }
                }
                probe.postDelayed({ finish(null) }, 5_000) // never navigated (about:blank pop-up): drop it
                (resultMsg.obj as? WebView.WebViewTransport)?.webView = probe
                resultMsg.sendToTarget()
                return true
            }
        }
    }

    /**
     * Installs a script that runs before page scripts in every frame. It reports
     * media element sources (including players added later), and manifest
     * responses fetched by JavaScript players whose URLs have no telling
     * extension. Messages are treated as untrusted hints: each URL still goes
     * through the classifier and engine like any other request.
     */
    private fun installLiveProbe(webView: WebView, tabId: String, events: BrowserEvents) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            return
        }
        WebViewCompat.addWebMessageListener(webView, PROBE_OBJECT, setOf("*")) { _, message, _, isMainFrame, _ ->
            val data = message.data ?: return@addWebMessageListener
            if (data.length > 2_000_000) return@addWebMessageListener
            runCatching {
                val json = JSONObject(data)
                json.optString("j").takeIf { it.isNotEmpty() }?.let { text ->
                    events.onPageData(tabId, text)
                    return@runCatching
                }
                json.optJSONObject("now")?.let { now ->
                    fun text(key: String) = now.optString(key).takeIf { it.isNotBlank() && it != "null" }
                    events.onPlayingNow(
                        tabId,
                        app.universalmedia.media.detection.NowPlaying(
                            src = text("s"),
                            durationMs = now.optDouble("d", 0.0).takeIf { it > 0 }?.let { (it * 1000).toLong() },
                            hints = text("h").orEmpty(),
                            poster = text("p"),
                            title = text("t"),
                            pageUrl = text("l"),
                            frame = text("f")?.takeIf { it.startsWith("data:image/jpeg;base64,") },
                        ),
                        isMainFrame,
                    )
                    return@runCatching
                }
                val url = json.optString("u")
                val mime = json.optString("t").takeIf { it.isNotBlank() && it != "null" }
                if (url.startsWith("http")) events.onResourceRequest(tabId, url, mime)
            }
        }
        WebViewCompat.addDocumentStartJavaScript(webView, LIVE_PROBE_JS, setOf("*"))
    }

    private val liveProbeSupported: Boolean by lazy {
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }

    companion object {
        private const val PROBE_OBJECT = "UniversalMediaProbe"

        /** Returns the page HTML (capped at 3 MB), including inline player configuration. */
        private const val PAGE_SOURCE_JS =
            "(function(){try{var h=document.documentElement.outerHTML;return h.length>3000000?h.slice(0,3000000):h;}catch(e){return '';}})();"

        private const val LIVE_PROBE_JS = """
            (function() {
              if (window.__umProbe) return;
              window.__umProbe = true;
              var P = window.UniversalMediaProbe;
              if (!P) return;
              var sent = {}, count = 0;
              function abs(u) { try { return new URL(u, document.baseURI).href; } catch (e) { return null; } }
              function send(u, t) {
                try {
                  if (!u || typeof u !== 'string' || count > 3000) return;
                  if (u.indexOf('blob:') === 0 || u.indexOf('data:') === 0) return;
                  u = abs(u); if (!u) return;
                  var k = u + '|' + (t || '');
                  if (sent[k]) return;
                  sent[k] = 1; count++;
                  P.postMessage(JSON.stringify({ u: u, t: t || null }));
                } catch (e) {}
              }
              // Lists of videos the page fetches as you scroll: they name each video next to its link.
              function sendData(text) {
                try {
                  if (typeof text !== 'string' || text.length < 40 || text.length > 1500000) return;
                  if (!/\.(m3u8|mpd|mp4|m4v|webm|mov)\b/i.test(text) || text.slice(0, 7) === '#EXTM3U') return;
                  P.postMessage(JSON.stringify({ j: text }));
                } catch (e) {}
              }
              function isData(t) { return !!t && /json|html|text\/plain/i.test(t); }
              function isManifest(t) { return !!t && /mpegurl|dash\+xml/i.test(t); }
              function scan() {
                try {
                  var els = document.querySelectorAll('video, audio, video source, audio source');
                  for (var i = 0; i < els.length; i++) send(els[i].currentSrc || els[i].src, null);
                } catch (e) {}
              }
              ['play', 'loadedmetadata'].forEach(function(name) {
                document.addEventListener(name, function(e) {
                  var el = e.target;
                  if (el && (el.currentSrc || el.src)) send(el.currentSrc || el.src, null);
                }, true);
              });
              try {
                if (window.fetch) {
                  var origFetch = window.fetch;
                  window.fetch = function() {
                    var p = origFetch.apply(this, arguments);
                    try {
                      p.then(function(r) {
                        try { var t = r.headers.get('content-type'); if (isManifest(t)) send(r.url, t.split(';')[0]); else if (isData(t)) r.clone().text().then(sendData, function() {}); } catch (e) {}
                      }, function() {});
                    } catch (e) {}
                    return p;
                  };
                }
                var origOpen = XMLHttpRequest.prototype.open;
                XMLHttpRequest.prototype.open = function(method, url) {
                  try {
                    var xhr = this;
                    xhr.addEventListener('load', function() {
                      try {
                        var t = xhr.getResponseHeader('content-type');
                        if (isManifest(t)) send(xhr.responseURL || String(url), t.split(';')[0]);
                        else if (isData(t)) {
                          if (xhr.responseType === '' || xhr.responseType === 'text') sendData(xhr.responseText);
                          else if (xhr.responseType === 'json' && xhr.response) sendData(JSON.stringify(xhr.response));
                        }
                      } catch (e) {}
                    });
                  } catch (e) {}
                  return origOpen.apply(this, arguments);
                };
              } catch (e) {}
              // Which video is on screen: the one filling most of the view, a playing one before a paused one.
              var lastNow = '';
              function onScreen() {
                var best = null, bestScore = 0, vw = window.innerWidth, vh = window.innerHeight;
                var vids = document.querySelectorAll('video');
                for (var i = 0; i < vids.length; i++) {
                  var v = vids[i], r = v.getBoundingClientRect();
                  var w = Math.min(r.right, vw) - Math.max(r.left, 0), h = Math.min(r.bottom, vh) - Math.max(r.top, 0);
                  if (w <= 0 || h <= 0 || w * h < vw * vh * 0.1 || !(v.currentSrc || v.src || v.readyState)) continue;
                  var score = w * h * (v.paused ? 0.4 : 1);
                  if (score > bestScore) { bestScore = score; best = v; }
                }
                return best;
              }
              // Names, ids and pictures belonging to this video only: stop where another video joins in.
              function hintsFor(v) {
                var out = [], n = v;
                for (var depth = 0; n && n !== document.body && depth < 8; depth++, n = n.parentElement) {
                  if (depth > 0 && n.querySelectorAll('video').length > 1) break;
                  for (var i = 0; n.attributes && i < n.attributes.length; i++) {
                    var a = n.attributes[i];
                    if (a.name !== 'class' && a.value && a.value.length > 5 && a.value.length < 600) out.push(a.value);
                  }
                  var pics = depth > 0 ? n.querySelectorAll('img') : [];
                  for (var j = 0; j < pics.length && j < 3; j++) out.push(pics[j].currentSrc || pics[j].src || '');
                }
                return out.join(' ').slice(0, 3000);
              }
              // The video's name, if one is written inside its own part of the page.
              function nameFor(v) {
                for (var n = v.parentElement, depth = 0; n && n !== document.body && depth < 8; depth++, n = n.parentElement) {
                  if (n.querySelectorAll('video').length > 1) return null;
                  var c = n.querySelectorAll('h1, h2, h3, [class*="title" i], [class*="caption" i], [class*="desc" i]');
                  for (var i = 0; i < c.length && i < 6; i++) {
                    var s = (c[i].innerText || '').replace(/\s+/g, ' ').trim();
                    if (s.length > 3 && s.length < 200) return s;
                  }
                }
                return null;
              }
              // A small picture of what is on screen. Browsers refuse this for videos from another server.
              function frameOf(v) {
                try {
                  if (v.readyState < 2 || !v.videoWidth) return null;
                  var c = document.createElement('canvas');
                  c.width = 240; c.height = Math.max(1, Math.round(240 * v.videoHeight / v.videoWidth));
                  c.getContext('2d').drawImage(v, 0, 0, c.width, c.height);
                  var d = c.toDataURL('image/jpeg', 0.7);
                  return d.length < 200000 ? d : null;
                } catch (e) { return null; }
              }
              function reportNow() {
                try {
                  if (document.hidden) return;
                  var v = onScreen(); if (!v) return;
                  var s = v.currentSrc || v.src || '', d = isFinite(v.duration) ? v.duration : 0;
                  var ready = v.readyState >= 2 && v.currentTime > 0.3;
                  var key = location.href + '|' + s + '|' + d.toFixed(2) + '|' + (v.poster || '') + '|' + ready;
                  if (key === lastNow) return;
                  lastNow = key;
                  var t = null;
                  try { t = navigator.mediaSession && navigator.mediaSession.metadata && navigator.mediaSession.metadata.title; } catch (e) {}
                  if (!t) t = nameFor(v);
                  P.postMessage(JSON.stringify({ now: {
                    f: ready ? frameOf(v) : null,
                    s: s.indexOf('data:') === 0 ? '' : s.slice(0, 1500), d: d, h: hintsFor(v),
                    p: (v.poster || '').slice(0, 600), t: t ? String(t).slice(0, 200) : null, l: location.href.slice(0, 600)
                  } }));
                } catch (e) {}
              }
              ['playing', 'durationchange'].forEach(function(name) { document.addEventListener(name, reportNow, true); });
              setInterval(reportNow, 1000);
              var timer = null;
              function schedule() { if (timer) return; timer = setTimeout(function() { timer = null; scan(); }, 600); }
              function observe() {
                try {
                  new MutationObserver(schedule).observe(document.documentElement, {
                    childList: true, subtree: true, attributes: true, attributeFilter: ['src']
                  });
                  scan();
                } catch (e) {}
              }
              if (document.documentElement) observe(); else document.addEventListener('DOMContentLoaded', observe);
            })();
        """

        /** Collects the sources of <video>/<audio> elements; returns a JSON array string. */
        private const val MEDIA_PROBE_JS = """
            (function() {
              try {
                var out = [];
                document.querySelectorAll('video, audio, video source, audio source').forEach(function(e) {
                  var s = e.currentSrc || e.src;
                  if (s && s.indexOf('blob:') !== 0 && out.indexOf(s) < 0) out.push(s);
                });
                return JSON.stringify(out);
              } catch (err) { return '[]'; }
            })();
        """

        internal fun parseProbeResult(raw: String?): List<String> = try {
            val inner = raw?.let { JSONTokener(it).nextValue() } as? String ?: return emptyList()
            val array = JSONArray(inner)
            List(array.length()) { array.optString(it) }.filter { it.isNotBlank() }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
