package app.dizifilm.player

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    companion object {
        private const val HOME_URL = "https://dizifilm.averoncognis.workers.dev/"
        private const val SUB_API_BASE = "https://dizifilm.averoncognis.workers.dev/api/subtitles/"
        private const val DOWNLOAD_SUBFOLDER = "DiziFilmDownloads"
    }

    data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

    data class ActiveMedia(
        val imdbId: String = "",
        val title: String = "",
        val type: String = "movie",
        val season: Int = 1,
        val episode: Int = 1
    )

    private lateinit var webView: WebView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var loadingProgress: ProgressBar
    private lateinit var errorLayout: LinearLayout
    private lateinit var errorMessage: TextView
    private lateinit var retryButton: Button
    private lateinit var offlineOpenDownloadsBtn: Button

    // Native Downloads & Offline Player Views
    private lateinit var downloadsView: LinearLayout
    private lateinit var downloadsListContainer: LinearLayout
    private lateinit var downloadsBackBtn: Button
    private lateinit var downloadsRefreshBtn: Button

    private lateinit var offlinePlayerView: FrameLayout
    private lateinit var offlineVideoView: VideoView
    private lateinit var offlineSubtitleText: TextView
    private lateinit var offlineCloseBtn: Button
    private lateinit var offlineTitleText: TextView
    private lateinit var offlineSubMinusBtn: Button
    private lateinit var offlineSubPlusBtn: Button
    private lateinit var offlineSubOffsetText: TextView

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var activeMedia: ActiveMedia = ActiveMedia()
    private var pendingSubtitleTargetVideo: File? = null

    private var offlineCues: List<SubtitleCue> = emptyList()
    private var offlineSubOffsetMs: Long = 0L
    private val subHandler = Handler(Looper.getMainLooper())
    private val subTicker = object : Runnable {
        override fun run() {
            if (offlinePlayerView.visibility == View.VISIBLE && offlineCues.isNotEmpty()) {
                val posMs = offlineVideoView.currentPosition.toLong() - offlineSubOffsetMs
                val active = offlineCues.firstOrNull { posMs in it.startMs..it.endMs }
                if (active != null) {
                    offlineSubtitleText.text = active.text
                    offlineSubtitleText.visibility = View.VISIBLE
                } else {
                    offlineSubtitleText.visibility = View.GONE
                }
                subHandler.postDelayed(this, 150)
            }
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        filePathCallback?.onReceiveValue(uris)
        filePathCallback = null
    }

    private val attachSubtitleLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetVideo = pendingSubtitleTargetVideo
        pendingSubtitleTargetVideo = null
        if (uri != null && targetVideo != null) {
            try {
                val srtFile = companionSubtitleFile(targetVideo)
                contentResolver.openInputStream(uri)?.use { input ->
                    srtFile.outputStream().use { output -> input.copyTo(output) }
                }
                Toast.makeText(this, "Altyazı videoya eşleştirildi!", Toast.LENGTH_SHORT).show()
                refreshDownloadsList()
            } catch (_: Exception) {
                Toast.makeText(this, "Altyazı dosyası kopyalanamadı.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    inner class NativeBridge {
        @JavascriptInterface
        fun isShieldActive(): Boolean = true

        @JavascriptInterface
        fun openDownloads() {
            runOnUiThread { showDownloadsScreen() }
        }

        @JavascriptInterface
        fun setActiveMedia(jsonStr: String) {
            try {
                val obj = JSONObject(jsonStr)
                activeMedia = ActiveMedia(
                    imdbId = obj.optString("imdbId", ""),
                    title = obj.optString("title", ""),
                    type = obj.optString("type", "movie"),
                    season = obj.optInt("season", 1),
                    episode = obj.optInt("episode", 1)
                )
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        loadingProgress = findViewById(R.id.loadingProgress)
        errorLayout = findViewById(R.id.errorLayout)
        errorMessage = findViewById(R.id.errorMessage)
        retryButton = findViewById(R.id.retryButton)
        offlineOpenDownloadsBtn = findViewById(R.id.offlineOpenDownloadsBtn)

        downloadsView = findViewById(R.id.downloadsView)
        downloadsListContainer = findViewById(R.id.downloadsListContainer)
        downloadsBackBtn = findViewById(R.id.downloadsBackBtn)
        downloadsRefreshBtn = findViewById(R.id.downloadsRefreshBtn)

        offlinePlayerView = findViewById(R.id.offlinePlayerView)
        offlineVideoView = findViewById(R.id.offlineVideoView)
        offlineSubtitleText = findViewById(R.id.offlineSubtitleText)
        offlineCloseBtn = findViewById(R.id.offlineCloseBtn)
        offlineTitleText = findViewById(R.id.offlineTitleText)
        offlineSubMinusBtn = findViewById(R.id.offlineSubMinusBtn)
        offlineSubPlusBtn = findViewById(R.id.offlineSubPlusBtn)
        offlineSubOffsetText = findViewById(R.id.offlineSubOffsetText)

        setupWebView()
        setupDownloadsAndOfflinePlayer()
        setupBackNavigation()

        retryButton.setOnClickListener {
            errorLayout.visibility = View.GONE
            webView.visibility = View.VISIBLE
            if (webView.url.isNullOrBlank()) webView.loadUrl(HOME_URL) else webView.reload()
        }

        offlineOpenDownloadsBtn.setOnClickListener {
            showDownloadsScreen()
        }

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            webView.loadUrl(HOME_URL)
        }
    }

    private fun getDownloadsDir(): File {
        val base = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir
        val dir = File(base, DOWNLOAD_SUBFOLDER)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun companionSubtitleFile(videoFile: File): File {
        val baseName = videoFile.nameWithoutExtension
        return File(videoFile.parentFile, "$baseName.srt")
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").replace(Regex("_+"), "_").trim('_').take(70)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.setBackgroundColor(Color.parseColor("#080510"))
        webView.addJavascriptInterface(NativeBridge(), "DiziFilmNative")

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            displayZoomControls = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = userAgentString.replace("; wv", "")
        }
        webView.clearCache(false)

        // Intercept video/subtitle downloads -> save to app offline library + auto-download Turkish .SRT!
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (!url.startsWith("https://") && !url.startsWith("http://")) return@setDownloadListener
            handleIncomingDownload(url, userAgent, contentDisposition, mimeType)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                if (AdShield.shouldBlockUri(uri)) {
                    return AdShield.emptyBlockedResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val url = uri.toString()
                if (url.startsWith("magnet:", ignoreCase = true)) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                    } catch (_: Exception) {
                        runOnUiThread {
                            Toast.makeText(
                                this@MainActivity,
                                "Magnet bağlantısını açmak için TorrServe, Stremio veya VLC kurulu olmalıdır.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    return true
                }
                if (!url.startsWith("https://")) return true
                val host = uri.host?.lowercase() ?: ""
                if (request.isForMainFrame && host != AdShield.APP_HOST) {
                    return true
                }
                if (AdShield.shouldBlockUri(uri)) {
                    return true
                }
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    webView.visibility = View.GONE
                    errorLayout.visibility = View.VISIBLE
                    errorMessage.text = "İnternet bağlantısı yok. İndirdiğiniz dizi ve filmleri çevrimdışı izleyebilirsiniz."
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                CookieManager.getInstance().flush()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                return false
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 1..99) {
                    loadingProgress.visibility = View.VISIBLE
                    loadingProgress.progress = newProgress
                } else {
                    loadingProgress.visibility = View.GONE
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback

                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE
                webView.visibility = View.GONE

                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                setSystemBarsVisible(false)
            }

            override fun onHideCustomView() {
                exitCustomFullscreen()
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback

                val intent = try {
                    fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                } catch (_: Exception) {
                    Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                }

                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: ActivityNotFoundException) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }
        }
    }

    private fun handleIncomingDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        try {
            val isSub = url.contains(".srt", true) || url.contains(".vtt", true) || url.contains("/api/subtitles/", true)
            val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val ext = when {
                isSub -> ".srt"
                guessed.contains(".") -> "." + guessed.substringAfterLast('.').take(5)
                else -> ".mp4"
            }

            val media = activeMedia
            val baseName = if (media.title.isNotBlank()) {
                val cleanTitle = sanitizeFileName(media.title)
                if (media.type == "tv") {
                    String.format(Locale.US, "%s_S%02dE%02d", cleanTitle, media.season, media.episode)
                } else {
                    cleanTitle
                }
            } else {
                sanitizeFileName(guessed.substringBeforeLast('.').ifBlank { "DiziFilm_${System.currentTimeMillis()}" })
            }

            val fileName = "$baseName$ext"
            val targetDir = getDownloadsDir()
            val targetFile = File(targetDir, fileName)
            if (targetFile.exists()) targetFile.delete()

            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(if (media.title.isNotBlank()) media.title else fileName)
                setDescription(if (isSub) "Türkçe altyazı indiriliyor..." else "Çevrimdışı izleme için indiriliyor...")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrBlank()) addRequestHeader("Cookie", cookies)
                if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                setDestinationUri(Uri.fromFile(targetFile))
            }
            dm.enqueue(req)

            if (!isSub && media.imdbId.isNotBlank()) {
                fetchCompanionTurkishSubtitle(media, File(targetDir, "$baseName.srt"))
                Toast.makeText(
                    this,
                    "İndirme başladı + Türkçe altyazı eşleştiriliyor. İndirilenler sekmesinden izleyebilirsiniz.",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(this, "İndirme başladı: $fileName", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "İndirme başlatılamadı.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun fetchCompanionTurkishSubtitle(media: ActiveMedia, outputSrt: File) {
        thread {
            try {
                val kind = if (media.type == "tv") "tv" else "movie"
                val subUrl = "${SUB_API_BASE}$kind/${media.imdbId}?season=${media.season}&episode=${media.episode}&download=1"
                val conn = (URL(subUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 10000
                    requestMethod = "GET"
                }
                if (conn.responseCode == 200) {
                    conn.inputStream.use { inp ->
                        outputSrt.outputStream().use { out -> inp.copyTo(out) }
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun setupDownloadsAndOfflinePlayer() {
        downloadsBackBtn.setOnClickListener {
            downloadsView.visibility = View.GONE
            if (errorLayout.visibility != View.VISIBLE) {
                webView.visibility = View.VISIBLE
            }
        }
        downloadsRefreshBtn.setOnClickListener { refreshDownloadsList() }

        offlineCloseBtn.setOnClickListener { closeOfflinePlayer() }
        offlineSubMinusBtn.setOnClickListener {
            offlineSubOffsetMs -= 500L
            updateOfflineSubOffsetLabel()
        }
        offlineSubPlusBtn.setOnClickListener {
            offlineSubOffsetMs += 500L
            updateOfflineSubOffsetLabel()
        }
    }

    private fun showDownloadsScreen() {
        downloadsView.visibility = View.VISIBLE
        refreshDownloadsList()
    }

    private fun refreshDownloadsList() {
        downloadsListContainer.removeAllViews()
        val dir = getDownloadsDir()
        val videoExts = setOf("mp4", "mkv", "webm", "m4v", "3gp", "mov")
        val files = (dir.listFiles() ?: emptyArray())
            .filter { it.isFile && it.extension.lowercase(Locale.US) in videoExts }
            .sortedByDescending { it.lastModified() }

        if (files.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Henüz çevrimdışı indirilmiş video yok.\n\nBir dizi veya film oynatırken oynatıcıdaki İndir butonunu kullandığınızda dosya Türkçe altyazısıyla birlikte burada görünür."
                setTextColor(Color.parseColor("#B0A3CF"))
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(24, 96, 24, 24)
            }
            downloadsListContainer.addView(empty)
            return
        }

        val dp = resources.displayMetrics.density
        for (file in files) {
            val srtFile = companionSubtitleFile(file)
            val hasSub = srtFile.exists() && srtFile.length() > 10
            val sizeMb = String.format(Locale.US, "%.1f MB", file.length() / (1024.0 * 1024.0))

            val cardBg = GradientDrawable().apply {
                setColor(Color.parseColor("#1A1330"))
                setStroke((1 * dp).toInt(), Color.parseColor("#3D2A6B"))
                cornerRadius = 14 * dp
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * dp).toInt() }
            }

            val titleTv = TextView(this).apply {
                text = file.nameWithoutExtension.replace("_", " ")
                setTextColor(Color.parseColor("#F5F3FF"))
                textSize = 15.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }

            val metaTv = TextView(this).apply {
                text = "$sizeMb  •  ${if (hasSub) "TR Altyazı Hazır ✓" else "Altyazı Yok (Manuel Eklenebilir)"}"
                setTextColor(Color.parseColor(if (hasSub) "#C4B5FD" else "#9CA3AF"))
                textSize = 12f
                setPadding(0, (4 * dp).toInt(), 0, (10 * dp).toInt())
            }

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val playBtn = Button(this).apply {
                text = "▶ Çevrimdışı İzle"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#9333EA"))
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                setOnClickListener { playOfflineFile(file) }
            }

            val subBtn = Button(this).apply {
                text = "Altyazı Seç"
                isAllCaps = false
                setTextColor(Color.parseColor("#F5F3FF"))
                setBackgroundColor(Color.parseColor("#2A1E4D"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (8 * dp).toInt() }
                setOnClickListener {
                    pendingSubtitleTargetVideo = file
                    attachSubtitleLauncher.launch(arrayOf("*/*"))
                }
            }

            val delBtn = Button(this).apply {
                text = "Sil"
                isAllCaps = false
                setTextColor(Color.parseColor("#FEE2E2"))
                setBackgroundColor(Color.parseColor("#991B1B"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (8 * dp).toInt() }
                setOnClickListener {
                    file.delete()
                    if (srtFile.exists()) srtFile.delete()
                    Toast.makeText(this@MainActivity, "İndirilen video silindi.", Toast.LENGTH_SHORT).show()
                    refreshDownloadsList()
                }
            }

            btnRow.addView(playBtn)
            btnRow.addView(subBtn)
            btnRow.addView(delBtn)
            card.addView(titleTv)
            card.addView(metaTv)
            card.addView(btnRow)
            downloadsListContainer.addView(card)
        }
    }

    private fun playOfflineFile(videoFile: File) {
        val srtFile = companionSubtitleFile(videoFile)
        offlineCues = if (srtFile.exists()) parseSrtFile(srtFile) else emptyList()
        offlineSubOffsetMs = 0L
        updateOfflineSubOffsetLabel()

        offlineTitleText.text = videoFile.nameWithoutExtension.replace("_", " ")
        offlineSubtitleText.visibility = View.GONE
        offlinePlayerView.visibility = View.VISIBLE

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setSystemBarsVisible(false)

        val controller = MediaController(this)
        controller.setAnchorView(offlineVideoView)
        offlineVideoView.setMediaController(controller)
        offlineVideoView.setVideoURI(Uri.fromFile(videoFile))
        offlineVideoView.setOnPreparedListener {
            offlineVideoView.start()
            subHandler.removeCallbacks(subTicker)
            if (offlineCues.isNotEmpty()) subHandler.post(subTicker)
        }
        offlineVideoView.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "Video oynatılamadı.", Toast.LENGTH_SHORT).show()
            closeOfflinePlayer()
            true
        }
    }

    private fun closeOfflinePlayer() {
        subHandler.removeCallbacks(subTicker)
        if (offlineVideoView.isPlaying) offlineVideoView.stopPlayback()
        offlinePlayerView.visibility = View.GONE
        offlineSubtitleText.visibility = View.GONE
        offlineCues = emptyList()
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setSystemBarsVisible(true)
    }

    private fun updateOfflineSubOffsetLabel() {
        val sec = offlineSubOffsetMs / 1000.0
        val sign = if (sec > 0) "+" else ""
        offlineSubOffsetText.text = String.format(Locale.US, "%s%.1fs", sign, sec)
    }

    private fun parseSrtFile(file: File): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        try {
            val raw = file.readText(Charsets.UTF_8)
                .replace("\r", "")
                .replace(Regex("^WEBVTT[^\\n]*\\n?", RegexOption.IGNORE_CASE), "")
            for (block in raw.trim().split(Regex("\\n\\s*\\n"))) {
                val lines = block.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
                val idx = lines.indexOfFirst { it.contains("-->") }
                if (idx < 0) continue
                val parts = lines[idx].split("-->")
                if (parts.size < 2) continue
                val start = parseTimestampMs(parts[0])
                val end = parseTimestampMs(parts[1].trim().substringBefore(" "))
                val txt = lines.drop(idx + 1).joinToString("\n").replace(Regex("<[^>]+>"), "")
                if (txt.isNotBlank()) cues.add(SubtitleCue(start, end, txt))
            }
        } catch (_: Exception) {
        }
        return cues
    }

    private fun parseTimestampMs(ts: String): Long {
        val clean = ts.trim().replace(",", ".")
        val parts = clean.split(":")
        return try {
            when (parts.size) {
                3 -> ((parts[0].toLong() * 3600) + (parts[1].toLong() * 60)) * 1000L + (parts[2].toDouble() * 1000.0).toLong()
                2 -> (parts[0].toLong() * 60) * 1000L + (parts[1].toDouble() * 1000.0).toLong()
                else -> 0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    private fun exitCustomFullscreen() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        webView.visibility = View.VISIBLE

        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setSystemBarsVisible(true)
    }

    private fun setSystemBarsVisible(visible: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, visible)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    offlinePlayerView.visibility == View.VISIBLE -> closeOfflinePlayer()
                    downloadsView.visibility == View.VISIBLE -> {
                        downloadsView.visibility = View.GONE
                        if (errorLayout.visibility != View.VISIBLE) webView.visibility = View.VISIBLE
                    }
                    customView != null -> exitCustomFullscreen()
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        subHandler.removeCallbacks(subTicker)
        closeOfflinePlayer()
        exitCustomFullscreen()
        webView.destroy()
        super.onDestroy()
    }
}
