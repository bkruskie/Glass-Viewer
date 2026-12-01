package app.universalmedia.core.model

enum class SearchEngine(val displayName: String, val queryTemplate: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    STARTPAGE("Startpage", "https://www.startpage.com/do/search?q=%s"),
    BRAVE("Brave Search", "https://search.brave.com/search?q=%s"),
    GOOGLE("Google", "https://www.google.com/search?q=%s"),
}

/** All user preferences. Stored locally only; nothing is synced anywhere. */
data class AppSettings(
    // Detection
    val detectionEnabled: Boolean = true,
    val detectionNotifications: Boolean = true,
    // Browser
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val javascriptEnabled: Boolean = true,
    val blockThirdPartyCookies: Boolean = true,
    /** Block ads, trackers and pop-ups in the in-app browser. */
    val blockAds: Boolean = true,
    // Downloads (consumed by the download engine, Milestone 3)
    val wifiOnlyDownloads: Boolean = false,
    /** Turn the app with the phone on every screen, even when the phone's Auto rotate is off. */
    val rotateWithPhone: Boolean = true,
    /** Save downloads inside the app, where Gallery and other apps can't see them. */
    val privateStorage: Boolean = true,
    val maxConcurrentDownloads: Int = 3,
    /** Library › Shorts: videos up to this long, in seconds. */
    val shortsMaxSeconds: Int = 120,
    /** Storage Access Framework tree URI chosen by the user; null = Movies/Music "Universal Media". */
    val downloadTreeUri: String? = null,
    // Appearance
    val pureBlackTheme: Boolean = false,
)
