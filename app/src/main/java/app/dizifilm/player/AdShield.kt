package app.dizifilm.player

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

object AdShield {
    const val APP_HOST = "dizifilm.averoncognis.workers.dev"

    private val whitelistedHosts = arrayOf(
        APP_HOST,
        "127.0.0.1",
        "localhost",
        "vidlink.pro",
        "vidsrc.to",
        "vidsrc.me",
        "vidsrc.sh",
        "vidnest.fun",
        "vidapi.ru",
        "vaplayer.ru",
        "vidapi.cloud",
        "stellarconductornexus.com",
        "cdn.jsdelivr.net",
        "cdnjs.cloudflare.com",
        "code.jquery.com",
        "ajax.googleapis.com",
        "fonts.googleapis.com",
        "fonts.gstatic.com",
        "image.tmdb.org",
        "api.themoviedb.org",
        "m.media-amazon.com",
        "images-na.ssl-images-amazon.com",
        "rest.opensubtitles.org",
        "opensubtitles-v3.strem.io",
        "v3-cinemeta.strem.io",
        "cdn.jwplayer.com",
        "www.gstatic.com",
        "challenges.cloudflare.com"
    )

    private val blockedDomains = arrayOf(
        // Rotating Scam Interstitial / Vignette / Tracker Domains
        "createlouisville.org", "verdedot.com", "mrktmtrcs.net", "dtscdn.com",
        "rqtrk.eu", "usrpubtrck.com", "onaudience.com", "nresystems.com",
        "newshinyd.com", "interlinecustomroofingllc.com", "weekendwoodworkingprojects.com",
        "yamaexchange.com", "histats.com", "amung.us",

        // Popunder, Clickjacking & Ad Networks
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
        "amazon-adsystem.com", "an.yandex.ru", "mc.yandex.ru", "scorecardresearch.com",
        "quantserve.com", "bidswitch.net", "pushwoosh.com", "onesignal.com", "vdo.ai",
        "spotxchange.com", "springserve.com", "lkqd.net", "vidazoo.com", "connatix.com",
        "wpadmngr.com", "betterbanner.org", "popmyads.com", "alchemmauls.com", "tagivi.com",
        "llvpn.com", "parklogic.com", "a-ads.com", "coinzilla.com", "bitmedia.io",
        "crwdcntrl.net", "bttrack.com", "cintnetworks.com", "turn.com", "dtssrv.com",
        "dtscout.com", "dtsedge.com", "agkn.com", "lijit.com", "ezoicanalytics.com",
        "gatekeeperconsent.com",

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

    private val blockedHostKeywords = arrayOf(
        "porn", "xxx", "hentai", "escort", "sexcam", "livecam", "webcam", "nsfw",
        "milf", "hookup", "erotic", "adultad", "camgirl", "stripchat", "chaturbate",
        "bongacams", "jerkmate", "popunder", "popads", "adserver", "adnetwork",
        "clicktracker", "casino", "jackpot", "roulette", "sportsbook", "bahis",
        "kumar", "1xbet", "mostbet", "melbet", "pinup"
    )

    private val rotatingInterstitialRegex = Regex(
        "^/(?:\\d{1,3}/[a-f0-9]{16,40}|\\d{1,2}|[a-z]{1,2}/[a-f0-9]{24,40})$",
        RegexOption.IGNORE_CASE
    )

    private val blockedPathPatterns = arrayOf(
        "/popunder", "/adserver", "/vast.xml", "/vpaid", "/preroll", "/midroll",
        "/pagead/", "/pop.js", "/popup.js", "/clicktracker", "/adframe", "/adbanner",
        "/dontfoid", "/vignette"
    )

    private val mediaExtensions = arrayOf(
        ".m3u8", ".mp4", ".ts", ".m4s", ".vtt", ".srt", ".wasm", ".key", ".mpd", ".woff", ".woff2"
    )

    fun shouldBlockUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") {
            return scheme != "about" && scheme != "blob" && scheme != "data"
        }

        val host = uri.host?.lowercase() ?: return false
        if (host.isEmpty()) return false

        for (allowed in whitelistedHosts) {
            if (host == allowed || host.endsWith(".$allowed")) return false
        }

        for (blocked in blockedDomains) {
            if (host == blocked || host.endsWith(".$blocked")) return true
        }

        for (kw in blockedHostKeywords) {
            if (host.contains(kw)) return true
        }

        val path = uri.path?.lowercase() ?: ""
        for (ext in mediaExtensions) {
            if (path.endsWith(ext)) return false
        }

        if (rotatingInterstitialRegex.matches(path)) return true

        val pathAndQuery = path + "?" + (uri.query?.lowercase() ?: "")
        for (pattern in blockedPathPatterns) {
            if (pathAndQuery.contains(pattern)) return true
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
