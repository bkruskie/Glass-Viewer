package app.universalmedia.feature.browser

/**
 * Built-in ad, tracker and pop-up blocking for the in-app browser. A request is blocked
 * when its host is, or is a subdomain of, a listed ad/tracking/pop-up network. The list is
 * kept in the app (no download, no account, nothing sent anywhere) and errs on the side of
 * well-known ad networks so ordinary sites and their video players keep working.
 */
object AdBlocker {

    /** Ad servers, trackers and pop-up / pop-under / redirect networks. Matched by domain suffix. */
    private val blocked: Set<String> = """
        doubleclick.net googlesyndication.com googleadservices.com adservice.google.com
        pagead2.googlesyndication.com googletagservices.com google-analytics.com
        googletagmanager.com adsense.com
        adnxs.com adsrvr.org advertising.com amazon-adsystem.com aax.amazon-adsystem.com
        criteo.com criteo.net casalemedia.com pubmatic.com rubiconproject.com openx.net
        smartadserver.com yieldmo.com sharethrough.com teads.tv triplelift.com 33across.com
        indexww.com bidswitch.net contextweb.com districtm.io sovrn.com lijit.com
        media.net adform.net adition.com adtech.de serving-sys.com moatads.com
        doubleverify.com adsafeprotected.com scorecardresearch.com quantserve.com
        taboola.com outbrain.com revcontent.com mgid.com zergnet.com content.ad
        adroll.com bluekai.com krxd.net exelator.com demdex.net everesttech.net
        rlcdn.com agkn.com mathtag.com turn.com adsymptotic.com crwdcntrl.net
        hotjar.com mouseflow.com fullstory.com clarity.ms
        ads-twitter.com static.ads-twitter.com
        ads.linkedin.com analytics.tiktok.com ads.tiktok.com
        popads.net popcash.net propellerads.com propellerclick.com onclickads.net
        onclkds.com adsterra.com adsterratech.com a-ads.com adcash.com clickadu.com
        hilltopads.net hilltopads.com exoclick.com exosrv.com exdynsrv.com realsrv.com
        juicyads.com trafficjunky.net trafficjunky.com trafficstars.com tsyndicate.com
        trafficfactory.biz plugrush.com adxpansion.com ero-advertising.com
        twinrdsrv.com twinrdengine.com richpush.co pushnami.com pushengage.com
        zeroredirect1.com zeroredirect2.com adspyglass.com
        galaksion.com admaven.com ad-maven.com bebi.com clickaine.com
        monetag.com ads.monetag.com rtmark.net syndication.realsrv.com
        mondiad.net dolohen.com yllix.com cpmstar.com coinzilla.com bitmedia.io
        adskeeper.com adskeeper.co.uk vidoomy.com aniview.com connatix.com
        primis.tech playwire.com venatus.com ezoic.net ezoic.com
        mediavine.com adthrive.com cafemedia.com
    """.trim().split(Regex("\\s+")).toSet()

    /** True when [host] (e.g. "pagead2.googlesyndication.com") belongs to a blocked network. */
    fun isBlockedHost(host: String?): Boolean {
        var h = host?.lowercase()?.trimEnd('.') ?: return false
        while (true) {
            if (h in blocked) return true
            val dot = h.indexOf('.')
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false // stop at the registrable part
            h = h.substring(dot + 1)
        }
    }

    fun isBlockedUrl(url: String?): Boolean =
        isBlockedHost(url?.substringAfter("://", "")?.substringBefore('/')?.substringBefore('?')?.substringBefore(':')?.substringAfterLast('@'))
}
