package app.universalmedia.media.cast

/**
 * The MIME type and file extension TVs expect. Saved streams are MPEG-TS (video/mp2t), which
 * Roku Media Player and many TVs only list when it's called video/mpeg; quicktime/matroska
 * names are the DLNA ones too.
 */
fun dlnaType(mimeType: String, uri: String = ""): Pair<String, String> {
    val m = mimeType.lowercase().substringBefore(';').trim()
    val ext = uri.substringBefore('?').substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 }
    return when {
        m == "video/mp2t" || m == "video/mpeg-ts" || ext == "ts" || ext == "m2ts" -> "video/mpeg" to "ts"
        m == "video/mp4" || m == "video/x-m4v" -> "video/mp4" to "mp4"
        m == "video/quicktime" -> "video/quicktime" to "mov"
        m == "video/x-matroska" || m == "video/mkv" -> "video/x-matroska" to "mkv"
        m == "video/webm" -> "video/webm" to "webm"
        m == "audio/mpeg" || m == "audio/mp3" -> "audio/mpeg" to "mp3"
        m == "audio/mp4" || m == "audio/x-m4a" || m == "audio/aac" -> "audio/mp4" to "m4a"
        m.startsWith("audio/") -> m to (ext ?: m.substringAfter('/'))
        else -> (if (m.startsWith("video/")) m else "video/mp4") to (ext ?: "mp4")
    }
}

/** A library item offered to TVs (Roku Media Player, Samsung/LG media apps, VLC…). */
data class SharedMedia(
    val id: String,
    val title: String,
    val mimeType: String,
    val sizeBytes: Long?,
    val durationMs: Long?,
    /** Filled in by the server: where the TV fetches the file. */
    val url: String = "",
    /** A preview picture (JPEG) the TV shows as the item's poster; filled in by the server. */
    val artUrl: String? = null,
)

/**
 * UPnP / DLNA Media Server texts: device description, service descriptions,
 * ContentDirectory Browse answers and SSDP messages. Pure logic, unit tested.
 */
object MediaServerProtocol {
    const val DEVICE_TYPE = "urn:schemas-upnp-org:device:MediaServer:1"
    const val CONTENT_DIRECTORY = "urn:schemas-upnp-org:service:ContentDirectory:1"
    const val CONNECTION_MANAGER = "urn:schemas-upnp-org:service:ConnectionManager:1"

    const val ROOT = "0"
    const val VIDEOS = "videos"
    const val MUSIC = "music"
    const val ALL = "all"

    private const val SERVER = "Android UPnP/1.0 UniversalMedia/1.0"

    fun deviceDescription(uuid: String, name: String, base: String): String = """<?xml version="1.0" encoding="utf-8"?>
<root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:dlna="urn:schemas-dlna-org:device-1-0">
<specVersion><major>1</major><minor>0</minor></specVersion>
<URLBase>$base/</URLBase>
<device>
<deviceType>$DEVICE_TYPE</deviceType>
<friendlyName>${DlnaProtocol.escape(name)}</friendlyName>
<manufacturer>Universal Media</manufacturer>
<modelName>Universal Media</modelName>
<modelDescription>Your phone's video and music library</modelDescription>
<UDN>uuid:$uuid</UDN>
<dlna:X_DLNADOC>DMS-1.50</dlna:X_DLNADOC>
<serviceList>
<service><serviceType>$CONTENT_DIRECTORY</serviceType><serviceId>urn:upnp-org:serviceId:ContentDirectory</serviceId>
<SCPDURL>/dlna/cd.xml</SCPDURL><controlURL>/dlna/control/cd</controlURL><eventSubURL>/dlna/event/cd</eventSubURL></service>
<service><serviceType>$CONNECTION_MANAGER</serviceType><serviceId>urn:upnp-org:serviceId:ConnectionManager</serviceId>
<SCPDURL>/dlna/cm.xml</SCPDURL><controlURL>/dlna/control/cm</controlURL><eventSubURL>/dlna/event/cm</eventSubURL></service>
</serviceList>
</device>
</root>"""

    private fun arg(name: String, dir: String, variable: String) =
        "<argument><name>$name</name><direction>$dir</direction><relatedStateVariable>$variable</relatedStateVariable></argument>"

    private fun stateVar(name: String, type: String, events: Boolean = false) =
        "<stateVariable sendEvents=\"${if (events) "yes" else "no"}\"><name>$name</name><dataType>$type</dataType></stateVariable>"

    val contentDirectoryScpd: String = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>
<action><name>Browse</name><argumentList>${arg("ObjectID", "in", "A_ARG_TYPE_ObjectID")}${arg("BrowseFlag", "in", "A_ARG_TYPE_BrowseFlag")}${arg("Filter", "in", "A_ARG_TYPE_Filter")}${arg("StartingIndex", "in", "A_ARG_TYPE_Index")}${arg("RequestedCount", "in", "A_ARG_TYPE_Count")}${arg("SortCriteria", "in", "A_ARG_TYPE_SortCriteria")}${arg("Result", "out", "A_ARG_TYPE_Result")}${arg("NumberReturned", "out", "A_ARG_TYPE_Count")}${arg("TotalMatches", "out", "A_ARG_TYPE_Count")}${arg("UpdateID", "out", "A_ARG_TYPE_UpdateID")}</argumentList></action>
<action><name>GetSearchCapabilities</name><argumentList>${arg("SearchCaps", "out", "SearchCapabilities")}</argumentList></action>
<action><name>GetSortCapabilities</name><argumentList>${arg("SortCaps", "out", "SortCapabilities")}</argumentList></action>
<action><name>GetSystemUpdateID</name><argumentList>${arg("Id", "out", "SystemUpdateID")}</argumentList></action>
</actionList><serviceStateTable>
${stateVar("A_ARG_TYPE_ObjectID", "string")}${stateVar("A_ARG_TYPE_BrowseFlag", "string")}${stateVar("A_ARG_TYPE_Filter", "string")}${stateVar("A_ARG_TYPE_Index", "ui4")}${stateVar("A_ARG_TYPE_Count", "ui4")}${stateVar("A_ARG_TYPE_SortCriteria", "string")}${stateVar("A_ARG_TYPE_Result", "string")}${stateVar("A_ARG_TYPE_UpdateID", "ui4")}${stateVar("SearchCapabilities", "string")}${stateVar("SortCapabilities", "string")}${stateVar("SystemUpdateID", "ui4", true)}
</serviceStateTable></scpd>"""

    val connectionManagerScpd: String = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>
<action><name>GetProtocolInfo</name><argumentList>${arg("Source", "out", "SourceProtocolInfo")}${arg("Sink", "out", "SinkProtocolInfo")}</argumentList></action>
<action><name>GetCurrentConnectionIDs</name><argumentList>${arg("ConnectionIDs", "out", "CurrentConnectionIDs")}</argumentList></action>
</actionList><serviceStateTable>
${stateVar("SourceProtocolInfo", "string", true)}${stateVar("SinkProtocolInfo", "string", true)}${stateVar("CurrentConnectionIDs", "string", true)}
</serviceStateTable></scpd>"""

    data class Browse(val objectId: String, val metadata: Boolean, val start: Int, val count: Int)

    fun soapAction(headerValue: String?): String? = headerValue?.trim('"')?.substringAfter('#')?.ifBlank { null }

    fun parseBrowse(body: String): Browse {
        fun field(name: String) = Regex("<(?:\\w+:)?$name[^>]*>([\\s\\S]*?)</(?:\\w+:)?$name>").find(body)?.groupValues?.get(1)?.trim()
        return Browse(
            objectId = unescapeXml(field("ObjectID") ?: ROOT).ifBlank { ROOT },
            metadata = field("BrowseFlag") == "BrowseMetadata",
            start = field("StartingIndex")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            count = field("RequestedCount")?.toIntOrNull()?.takeIf { it > 0 } ?: Int.MAX_VALUE,
        )
    }

    private val containers = listOf(VIDEOS to "Videos", MUSIC to "Music", ALL to "All media")

    private fun isAudio(m: SharedMedia) = m.mimeType.startsWith("audio")

    private fun childrenOf(id: String, items: List<SharedMedia>): List<SharedMedia>? = when (id) {
        VIDEOS -> items.filter { !isAudio(it) }
        MUSIC -> items.filter { isAudio(it) }
        ALL -> items
        else -> null
    }

    /** Builds the Browse answer (SOAP body) for [request]. */
    fun browseResponse(request: Browse, items: List<SharedMedia>): String {
        val (entries, total) = when {
            request.metadata -> {
                val one = when (request.objectId) {
                    ROOT -> container(ROOT, "-1", "Universal Media", containers.size)
                    in containers.map { it.first } -> container(request.objectId, ROOT, containers.first { it.first == request.objectId }.second, childrenOf(request.objectId, items)!!.size)
                    else -> items.firstOrNull { "i:${it.id}" == request.objectId }?.let { item(it, if (isAudio(it)) MUSIC else VIDEOS) }
                }
                listOfNotNull(one) to (if (one == null) 0 else 1)
            }
            request.objectId == ROOT -> {
                val all = containers.map { (id, title) -> container(id, ROOT, title, childrenOf(id, items)!!.size) }
                all.drop(request.start).take(request.count) to all.size
            }
            else -> {
                val children = childrenOf(request.objectId, items).orEmpty()
                children.drop(request.start).take(request.count).map { item(it, request.objectId) } to children.size
            }
        }
        val didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" xmlns:dlna=\"urn:schemas-dlna-org:metadata-1-0/\">" +
            entries.joinToString("") + "</DIDL-Lite>"
        return soapResponse(
            CONTENT_DIRECTORY, "Browse",
            listOf("Result" to DlnaProtocol.escape(didl), "NumberReturned" to entries.size.toString(), "TotalMatches" to total.toString(), "UpdateID" to "1"),
        )
    }

    private fun container(id: String, parent: String, title: String, count: Int) =
        "<container id=\"$id\" parentID=\"$parent\" restricted=\"1\" searchable=\"0\" childCount=\"$count\">" +
            "<dc:title>${DlnaProtocol.escape(title)}</dc:title><upnp:class>object.container.storageFolder</upnp:class></container>"

    private fun item(m: SharedMedia, parent: String): String {
        val cls = if (isAudio(m)) "object.item.audioItem.musicTrack" else "object.item.videoItem"
        val attrs = buildString {
            append("protocolInfo=\"http-get:*:${m.mimeType}:${DlnaProtocol.DLNA_FEATURES}\"")
            m.sizeBytes?.let { append(" size=\"$it\"") }
            m.durationMs?.let { append(" duration=\"${DlnaProtocol.formatTime(it)}.000\"") }
        }
        return "<item id=\"i:${DlnaProtocol.escape(m.id)}\" parentID=\"$parent\" restricted=\"1\">" +
            "<dc:title>${DlnaProtocol.escape(m.title)}</dc:title><upnp:class>$cls</upnp:class>" +
            (m.artUrl?.let { "<upnp:albumArtURI dlna:profileID=\"JPEG_TN\">${DlnaProtocol.escape(it)}</upnp:albumArtURI>" } ?: "") +
            "<res $attrs>${DlnaProtocol.escape(m.url)}</res></item>"
    }

    fun soapResponse(serviceType: String, action: String, args: List<Pair<String, String>>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>")
        append("<u:${action}Response xmlns:u=\"$serviceType\">")
        args.forEach { (k, v) -> append("<$k>$v</$k>") }
        append("</u:${action}Response></s:Body></s:Envelope>")
    }

    // ---- SSDP ----

    fun notificationTypes(uuid: String) = listOf("upnp:rootdevice", "uuid:$uuid", DEVICE_TYPE, CONTENT_DIRECTORY, CONNECTION_MANAGER)

    private fun usn(uuid: String, nt: String) = if (nt == "uuid:$uuid") nt else "uuid:$uuid::$nt"

    /** The search targets in an M-SEARCH we should answer, or empty when it isn't for us. */
    fun matchSearch(message: String, uuid: String): List<String> {
        if (!message.startsWith("M-SEARCH", ignoreCase = true)) return emptyList()
        val st = message.lineSequence().firstOrNull { it.startsWith("ST:", ignoreCase = true) }?.substringAfter(':')?.trim() ?: return emptyList()
        val ours = notificationTypes(uuid)
        return when {
            st.equals("ssdp:all", ignoreCase = true) -> ours
            ours.any { it.equals(st, ignoreCase = true) } -> listOf(st)
            else -> emptyList()
        }
    }

    fun searchAnswer(st: String, uuid: String, location: String): String =
        "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nEXT:\r\nLOCATION: $location\r\nSERVER: $SERVER\r\n" +
            "ST: $st\r\nUSN: ${usn(uuid, st)}\r\nContent-Length: 0\r\n\r\n"

    fun notify(nt: String, uuid: String, location: String, alive: Boolean): String =
        "NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: $location\r\n" +
            "NT: $nt\r\nNTS: ${if (alive) "ssdp:alive" else "ssdp:byebye"}\r\nSERVER: $SERVER\r\nUSN: ${usn(uuid, nt)}\r\n\r\n"

    private fun unescapeXml(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
