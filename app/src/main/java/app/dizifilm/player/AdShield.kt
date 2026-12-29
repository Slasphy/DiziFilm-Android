package app.dizifilm.player

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

object AdShield {
    const val APP_HOST = "dizifilm.averoncognis.workers.dev"

    // Strict domain-only blocklist for known ad, popunder, adult/cam, and betting networks.
    // Never interferes with video players, HLS/WASM streams, or rotating video CDNs.
    private val blockedDomains = arrayOf(
        // Popunder & Ad Networks
        "popads.net", "popcash.net", "propellerads.com", "monetag.com", "adsterra.com",
        "hilltopads.net", "hilltopads.com", "clickadu.com", "clickadilla.com", "adcash.com",
        "admaven.com", "acscdn.com", "onclkds.com", "highperformanceformat.com",
        "profitablegate.com", "profitablecpmrate.com", "effectivegatecpm.com",
        "effectiveperformanceformat.com", "doubleclick.net", "googlesyndication.com",
        "googleadservices.com", "adsco.re", "360yield.com", "adform.net", "taboola.com",
        "outbrain.com", "mgid.com", "revcontent.com", "adskeeper.com", "adspyglass.com",
        "galaksion.com", "evadav.com", "richpush.co", "zeropark.com", "bidgear.com",
        "adnxs.com", "adsrvr.org", "pubmatic.com", "rubiconproject.com", "openx.net",
        "criteo.com", "criteo.net", "casalemedia.com", "sharethrough.com", "smartadserver.com",
        "amazon-adsystem.com", "an.yandex.ru", "wpadmngr.com", "betterbanner.org",
        "popmyads.com", "alchemmauls.com", "tagivi.com", "llvpn.com", "parklogic.com",

        // Adult / Explicit / Cam Ad Networks & Sites
        "exoclick.com", "exosrv.com", "realsrv.com", "tsyndicate.com", "magsrv.com",
        "pemsrv.com", "juicyads.com", "trafficjunky.com", "trafficjunky.net",
        "trafficstars.com", "trafficfactory.biz", "traffichaus.com", "ero-advertising.com",
        "plugrush.com", "adnium.com", "adxpansion.com", "twinrdengine.com",
        "chaturbate.com", "stripchat.com", "bongacams.com", "livejasmin.com",
        "cam4.com", "camsoda.com", "myfreecams.com", "flirt4free.com", "jerkmate.com",
        "onlyfans.com", "pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com",
        "redtube.com", "youporn.com", "tube8.com", "spankbang.com", "eporner.com",

        // Gambling / Betting Redirect Domains
        "1xbet.com", "1win.com", "mostbet.com", "melbet.com", "betway.com",
        "bet365.com", "pin-up.bet", "parimatch.com", "roobet.com", "bc.game", "stake.com"
    )

    fun shouldBlockUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") {
            return scheme != "about" && scheme != "blob" && scheme != "data"
        }

        val host = uri.host?.lowercase() ?: return false
        if (host.isEmpty() || host == APP_HOST) return false

        for (blocked in blockedDomains) {
            if (host == blocked || host.endsWith(".$blocked")) return true
        }

        return false
    }

    fun emptyBlockedResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "No Content",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )
    }
}
