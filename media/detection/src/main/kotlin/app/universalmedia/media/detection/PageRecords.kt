package app.universalmedia.media.detection

import app.universalmedia.core.model.MediaKind

/** One video as a page's own data describes it: its links next to its own title, picture and ids. */
data class PageRecord(
    val urls: List<String>,
    val title: String? = null,
    val poster: String? = null,
    val durationMs: Long? = null,
    /** Ids, slugs and link pieces from the same entry, to match with the address bar or the player. */
    val keys: Set<String> = emptySet(),
)

/**
 * Reads the lists of videos that feeds keep in their page code or fetch while you scroll. No site
 * is special-cased: any object that holds a media link next to a title, picture or length counts.
 */
object PageRecords {
    private const val MAX_RECORDS = 300
    private const val MAX_URLS_PER_RECORD = 16
    private const val MAX_DEPTH = 60

    private val script = Regex("<script\\b[^>]*>(.*?)</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val jsonAttribute = Regex("=\"(\\[?\\{&quot;[^\"]*)\"|='(\\[?\\{\"[^']*)'")
    private val mediaHint = Regex("\\.(m3u8|mpd|mp4|m4v|webm|mov)\\b", RegexOption.IGNORE_CASE)

    /** [text] is a page's HTML, or JSON or HTML it fetched. */
    fun find(text: String): List<PageRecord> {
        if (!mediaHint.containsMatchIn(text)) return emptyList()
        val out = mutableListOf<PageRecord>()
        val start = text.trimStart().take(1)
        if (start == "{" || start == "[") {
            scan(text, out, 0)
        } else {
            script.findAll(text).map { it.groupValues[1] }.filter { mediaHint.containsMatchIn(it) }.forEach { scan(it, out, 0) }
            jsonAttribute.findAll(text).map { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }
                .filter { mediaHint.containsMatchIn(it) }
                .forEach { scan(it.replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&"), out, 0) }
        }
        return out.distinctBy { r -> r.urls.map(::pathOf).toSet() }.take(MAX_RECORDS)
    }

    /** A link without its server and its (often expiring) query, to recognise the same file again. */
    fun pathOf(url: String): String = url.substringAfter("://", url).substringAfter('/', "").substringBefore('?').substringBefore('#')

    /** Pieces of an address or a value that could name one video. */
    fun keysOf(value: String): List<String> =
        value.substringAfter("://", value).split('/', '?', '&', '=', '#', ' ', '"').filter { it.length in 6..80 && it.any(Char::isDigit) }

    private class Frame(val name: String?, val isArray: Boolean) {
        val scalars = LinkedHashMap<String, String>()
        val urls = LinkedHashSet<String>()
        var image: String? = null
        val children = mutableListOf<PageRecord>()
        var key: String? = null
    }

    private val imageKey = Regex("thumb|poster|image|img|cover|picture|preview|still", RegexOption.IGNORE_CASE)
    private val notImageKey = Regex("avatar|logo|icon|sprite|author|user|channel", RegexOption.IGNORE_CASE)
    private val lengthKey = Regex("(video_?)?(duration|length)(_?(in_?)?(seconds|secs|sec|ms|millis))?", RegexOption.IGNORE_CASE)
    private val qualityName = Regex("(\\d{3,4}p?\\d*|auto|hls|dash|mp4|hd|sd|high|low|medium|default|source|original)", RegexOption.IGNORE_CASE)

    private fun scan(s: String, out: MutableList<PageRecord>, nesting: Int) {
        val stack = ArrayList<Frame>()
        var i = 0
        var word = -1 // start of a bare word (an unquoted key, a number)

        fun value(v: String) {
            val top = stack.lastOrNull() ?: return
            val key = if (top.isArray) top.name else top.key
            top.key = null
            val url = if (v.startsWith("//")) "https:$v" else v
            if (UrlUtils.isHttp(url)) {
                val kind = (MediaUrlClassifier.classify(url) as? MediaUrlClassifier.Result.Media)?.format?.kind
                if (kind == MediaKind.VIDEO || kind == MediaKind.STREAM_MANIFEST) {
                    if (!PageSourceScanner.isPreview(url)) top.urls += url
                    return
                }
                val names = listOfNotNull(key, top.name)
                if (top.image == null && kind == null && names.any(imageKey::containsMatchIn) && names.none(notImageKey::containsMatchIn)) top.image = url
            }
            if (!top.isArray && key != null && v.length <= 600) top.scalars.putIfAbsent(key, v)
        }

        fun close() {
            val f = stack.removeAt(stack.lastIndex)
            val parent = stack.lastOrNull()
            if (!f.isArray) {
                val title = titleOf(f)
                val length = lengthOf(f)
                val ids = f.urls.map { PlayingNow.idsIn(pathOf(it)) }.filter { it.isNotEmpty() }
                // Links to several different videos under one heading are a list, not a video.
                val oneVideo = f.urls.size <= MAX_URLS_PER_RECORD && (ids.isEmpty() || ids.reduce { a, b -> a intersect b }.isNotEmpty())
                if (f.urls.isNotEmpty() && oneVideo && (title != null || f.image != null || length != null)) {
                    f.children += PageRecord(f.urls.toList(), title, f.image, length, keysOf(f))
                    f.urls.clear()
                } else if (f.urls.isEmpty() && f.children.size == 1) {
                    // The links sat one level deeper than the name or picture: complete the entry.
                    val c = f.children.single()
                    f.children[0] = c.copy(
                        title = c.title ?: title, poster = c.poster ?: f.image,
                        durationMs = c.durationMs ?: length, keys = c.keys + keysOf(f),
                    )
                }
            }
            if (parent == null) {
                out += f.children
            } else {
                parent.urls += f.urls
                // A picture inside its own little object ("thumb": {"url": …}) belongs to the entry around it.
                if (f.children.isEmpty() && parent.image == null) parent.image = f.image
                if (f.isArray && f.children.size > 1) out += f.children else parent.children += f.children
            }
        }

        fun endWord(at: Int) {
            if (word < 0) return
            val w = s.substring(word, at)
            word = -1
            val top = stack.lastOrNull() ?: return
            if (s.nextSolid(at) == ':' && !top.isArray) top.key = w else if (top.key != null) value(w)
        }

        while (i < s.length) {
            val c = s[i]
            if (c == '"' || c == '\'') {
                endWord(i)
                val end = s.stringEnd(i)
                if (end < 0) { i++; continue } // a stray apostrophe, not a string
                val raw = s.substring(i + 1, end)
                val top = stack.lastOrNull()
                if (top != null && !top.isArray && top.key == null && s.nextSolid(end + 1) == ':') {
                    top.key = raw
                } else {
                    val text = decode(raw)
                    val first = text.trimStart().firstOrNull()
                    if (nesting < 2 && text.length > 60 && (first == '{' || first == '[') && mediaHint.containsMatchIn(text)) {
                        top?.key = null
                        scan(text, out, nesting + 1) // JSON kept inside a string
                    } else {
                        value(text)
                    }
                }
                i = end + 1
                continue
            }
            if (c.isLetterOrDigit() || c == '_' || c == '$' || c == '.' || c == '-') {
                if (word < 0) word = i
            } else {
                endWord(i)
                when (c) {
                    '{', '[' -> if (stack.size < MAX_DEPTH) {
                        val top = stack.lastOrNull()
                        stack += Frame(if (top?.isArray == true) top.name else top?.key, c == '[')
                        top?.key = null
                    } else {
                        return
                    }
                    '}', ']' -> {
                        // Close to the matching bracket; code that doesn't pair up can't derail the rest.
                        val at = stack.indexOfLast { it.isArray == (c == ']') }
                        if (at >= 0) while (stack.size > at) close()
                    }
                    ',', ';' -> stack.lastOrNull()?.key = null
                }
            }
            i++
        }
        while (stack.isNotEmpty()) close()
    }

    private fun titleOf(f: Frame): String? {
        fun ok(v: String) = v.length in 3..400 && !UrlUtils.isHttp(v) && !qualityName.matches(v) && v.any(Char::isLetter)
        fun first(test: (String) -> Boolean) = f.scalars.entries.firstOrNull { test(it.key.lowercase()) && ok(it.value) }?.value
        return (first { it == "title" || it == "videotitle" || it == "video_title" }
            ?: first { it.endsWith("title") && "channel" !in it && "user" !in it && "page" !in it }
            ?: first { it == "caption" || it == "description" || it == "desc" }
            ?: first { it == "name" })?.replace(Regex("<[^>]+>|\\s+"), " ")?.trim()?.take(200)
    }

    private fun lengthOf(f: Frame): Long? {
        val (key, v) = f.scalars.entries.firstOrNull { lengthKey.matches(it.key) } ?: return null
        val seconds = if (':' in v) {
            val parts = v.split(':').map { it.trim().toIntOrNull() ?: return null }
            parts.fold(0) { a, b -> a * 60 + b }.toDouble()
        } else {
            v.toDoubleOrNull() ?: return null
        }
        val ms = if (key.lowercase().let { "ms" in it || "milli" in it } || seconds > 86_400) seconds else seconds * 1000
        return ms.toLong().takeIf { it > 0 }
    }

    private fun keysOf(f: Frame): Set<String> = f.scalars.values.filter { it.length <= 300 }
        .flatMap { v -> keysOf(v) + if (v.length in 5..80 && v.all(Char::isDigit)) listOf(v) else emptyList() }.toSet()

    private fun String.nextSolid(from: Int): Char? {
        var i = from
        while (i < length && this[i].isWhitespace()) i++
        return getOrNull(i)
    }

    /** End of the string starting at [start], or -1 when it never closes on its line. */
    private fun String.stringEnd(start: Int): Int {
        val quote = this[start]
        var i = start + 1
        while (i < length) {
            when (this[i]) {
                '\\' -> i++
                quote -> return i
                '\n' -> return -1
            }
            i++
        }
        return -1
    }

    private fun decode(raw: String): String {
        if ('\\' !in raw && '&' !in raw) return raw
        val b = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val n = raw[i + 1]) {
                    'u' -> {
                        val code = raw.substring(i + 2, minOf(i + 6, raw.length)).toIntOrNull(16)
                        if (code != null && i + 6 <= raw.length) { b.append(code.toChar()); i += 4 }
                    }
                    'n', 'r', 't' -> b.append(' ')
                    else -> b.append(n)
                }
                i += 2
            } else {
                b.append(c)
                i++
            }
        }
        return b.toString().replace("&amp;", "&").replace("&quot;", "\"").replace("&#039;", "'").replace("&#39;", "'")
    }
}
