package app.universalmedia.feature.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockerTest {
    @Test
    fun blocksAdNetworksAndTheirSubdomains() {
        assertTrue(AdBlocker.isBlockedUrl("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
        assertTrue(AdBlocker.isBlockedUrl("https://securepubads.g.doubleclick.net/tag/js/gpt.js"))
        assertTrue(AdBlocker.isBlockedUrl("https://a.exoclick.com/tag.php?x=1"))
        assertTrue(AdBlocker.isBlockedUrl("https://ads.trafficjunky.net/ads?zone=1"))
        assertTrue(AdBlocker.isBlockedUrl("https://user@popads.net:443/pop.js"))
    }

    @Test
    fun leavesOrdinarySitesAndVideoAlone() {
        assertFalse(AdBlocker.isBlockedUrl("https://www.example.com/watch/1"))
        assertFalse(AdBlocker.isBlockedUrl("https://cdn.example.com/video/master.m3u8"))
        assertFalse(AdBlocker.isBlockedUrl("https://v.redd.it/abc/DASHPlaylist.mpd"))
        assertFalse(AdBlocker.isBlockedUrl("https://notdoubleclick.net/x")) // suffix must be a whole label
        assertFalse(AdBlocker.isBlockedUrl("https://imasdk.googleapis.com/js/sdkloader/ima3.js"))
        assertFalse(AdBlocker.isBlockedUrl(null))
    }
}
