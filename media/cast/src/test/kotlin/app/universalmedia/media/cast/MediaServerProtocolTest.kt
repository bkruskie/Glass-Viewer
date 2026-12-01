package app.universalmedia.media.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaServerProtocolTest {
    private val items = listOf(
        SharedMedia("1", "Beach & sun", "video/mp4", 1000, 61_000, "http://10.0.0.2:5000/m/a/beach.mp4"),
        SharedMedia("2", "Song", "audio/mpeg", 500, null, "http://10.0.0.2:5000/m/b/song.mp3"),
    )

    @Test
    fun browsesRootContainersAndItems() {
        val root = MediaServerProtocol.browseResponse(MediaServerProtocol.Browse("0", false, 0, 50), items)
        assertTrue(root.contains("<NumberReturned>3</NumberReturned>"))
        assertTrue(root.contains("&lt;container id=&quot;videos&quot;"))
        val videos = MediaServerProtocol.browseResponse(MediaServerProtocol.Browse("videos", false, 0, 50), items)
        assertTrue(videos.contains("<TotalMatches>1</TotalMatches>"))
        assertTrue(videos.contains("Beach &amp;amp; sun"))
        assertTrue(videos.contains("duration=&quot;0:01:01.000&quot;"))
        assertTrue(videos.contains("http://10.0.0.2:5000/m/a/beach.mp4"))
        val meta = MediaServerProtocol.browseResponse(MediaServerProtocol.Browse("i:2", true, 0, 1), items)
        assertTrue(meta.contains("musicTrack"))
    }

    @Test
    fun parsesBrowseAndAnswersSearches() {
        val b = MediaServerProtocol.parseBrowse(
            "<s:Envelope><s:Body><u:Browse xmlns:u=\"x\"><ObjectID>videos</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag>" +
                "<Filter>*</Filter><StartingIndex>5</StartingIndex><RequestedCount>0</RequestedCount></u:Browse></s:Body></s:Envelope>",
        )
        assertEquals(MediaServerProtocol.Browse("videos", false, 5, Int.MAX_VALUE), b)
        val all = MediaServerProtocol.matchSearch("M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\nMAN: \"ssdp:discover\"\r\n\r\n", "u1")
        assertEquals(5, all.size)
        assertEquals(listOf(MediaServerProtocol.DEVICE_TYPE), MediaServerProtocol.matchSearch("M-SEARCH * HTTP/1.1\r\nST: ${MediaServerProtocol.DEVICE_TYPE}\r\n\r\n", "u1"))
        assertTrue(MediaServerProtocol.matchSearch("M-SEARCH * HTTP/1.1\r\nST: roku:ecp\r\n\r\n", "u1").isEmpty())
        assertTrue(MediaServerProtocol.searchAnswer("upnp:rootdevice", "u1", "http://x/d.xml").contains("USN: uuid:u1::upnp:rootdevice"))
    }

    @Test
    fun savedStreamsAreOfferedAsMpegTs() {
        assertEquals("video/mpeg" to "ts", dlnaType("video/mp2t"))
        assertEquals("video/mp4" to "mp4", dlnaType("video/mp4", "content://media/1"))
        assertEquals("video/x-matroska" to "mkv", dlnaType("video/x-matroska"))
        assertEquals("audio/mpeg" to "mp3", dlnaType("audio/mpeg"))
    }
}
