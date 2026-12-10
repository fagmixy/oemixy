package com.streamixy.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_STREAM_URL = "extra_stream_url"
        const val EXTRA_STREAM_TITLE = "extra_stream_title"
        const val EXTRA_STREAM_HEADERS = "extra_stream_headers"
        const val EXTRA_SERVERS_JSON = "extra_servers_json"

        private const val DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val PREFS_RESUME = "streamixy_playback_resume"
    }

    data class StreamServer(
        val label: String,
        val url: String,
        val headers: Map<String, String>,
        val quality: String
    )

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var loadingSpinner: ProgressBar

    private lateinit var topOverlay: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var streamInfoText: TextView
    private lateinit var btnQuality: Button
    private lateinit var btnServers: Button
    private lateinit var btnSpeed: Button
    private lateinit var btnTracks: Button
    private lateinit var btnAspect: Button

    private lateinit var seekToast: TextView
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var btnRetry: Button
    private lateinit var btnNextServer: Button
    private lateinit var btnErrorBack: Button

    private var streamTitle: String = ""
    private var currentUrl: String = ""
    private var currentHeaders: MutableMap<String, String> = mutableMapOf()
    private val serversList = mutableListOf<StreamServer>()
    private var currentServerIndex = 0

    private var currentResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private var currentSpeed = 1.0f
    private var activeVideoResolution = ""

    private val handler = Handler(Looper.getMainLooper())
    private val hideTopOverlayRunnable = Runnable {
        if (!hasFocusInside(topOverlay)) {
            topOverlay.visibility = View.GONE
        }
    }
    private val hideToastRunnable = Runnable {
        seekToast.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        currentUrl = intent.getStringExtra(EXTRA_STREAM_URL).orEmpty().trim()
        streamTitle = intent.getStringExtra(EXTRA_STREAM_TITLE).orEmpty().trim()
        currentHeaders = parseHeadersJson(intent.getStringExtra(EXTRA_STREAM_HEADERS).orEmpty())
        parseServersList(intent.getStringExtra(EXTRA_SERVERS_JSON).orEmpty())

        if (currentUrl.isBlank()) {
            finish()
            return
        }

        buildUi()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })

        startStream(currentUrl, currentHeaders, allowResume = true)
    }

    private fun parseHeadersJson(raw: String): MutableMap<String, String> {
        val map = mutableMapOf<String, String>()
        if (raw.isBlank()) return map
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (v.isNotBlank()) map[k] = v
            }
        }
        return map
    }

    private fun parseServersList(raw: String) {
        serversList.clear()
        if (raw.isNotBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url", "").trim()
                    if (url.isBlank()) continue
                    val label = obj.optString("server", obj.optString("name", "سيرفر ${i + 1}")).trim()
                    val quality = obj.optString("quality", "").trim()
                    val headersObj = obj.optJSONObject("headers")
                    val hdrs = if (headersObj != null) parseHeadersJson(headersObj.toString()) else emptyMap()
                    serversList.add(StreamServer(label, url, hdrs, quality))
                }
            }
        }
        currentServerIndex = serversList.indexOfFirst { it.url == currentUrl }.takeIf { it >= 0 } ?: 0
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        playerView = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            useController = true
            controllerAutoShow = true
            controllerHideOnTouch = true
            controllerShowTimeoutMs = 4500
            resizeMode = currentResizeMode
            setShowFastForwardButton(true)
            setShowRewindButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        loadingSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = View.VISIBLE
            layoutParams = FrameLayout.LayoutParams(dp(54), dp(54), Gravity.CENTER)
        }

        // Top Control Bar (Arabic RTL, TV D-Pad Focusable)
        topOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#CC080B10"))
            setPadding(dp(24), dp(14), dp(24), dp(12))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
            visibility = View.VISIBLE
        }

        val infoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        titleText = TextView(this).apply {
            text = streamTitle.ifBlank { "OEMixy Player" }
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        streamInfoText = TextView(this).apply {
            text = detectStreamBadge(currentUrl)
            setTextColor(Color.parseColor("#F5B942"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), 0, 0, 0)
        }

        infoRow.addView(titleText)
        infoRow.addView(streamInfoText)

        val buttonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        btnQuality = createControlButton("الجودة: تلقائي") { showQualityDialog() }
        btnServers = createControlButton("السيرفرات (${serversList.size.coerceAtLeast(1)})") { showServersDialog() }
        btnSpeed = createControlButton("السرعة: 1.0x") { showSpeedDialog() }
        btnTracks = createControlButton("الصوت / الترجمة") { showTracksDialog() }
        btnAspect = createControlButton("الأبعاد: ملائم") { cycleAspectRatio() }

        buttonsRow.addView(btnQuality)
        buttonsRow.addView(btnServers)
        buttonsRow.addView(btnSpeed)
        buttonsRow.addView(btnTracks)
        buttonsRow.addView(btnAspect)

        topOverlay.addView(infoRow)
        topOverlay.addView(buttonsRow)

        seekToast = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(18), dp(9), dp(18), dp(9))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DD101620"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#F5B942"))
            }
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            ).apply { bottomMargin = dp(96) }
        }

        // Arabic Error Overlay
        errorOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#E606080C"))
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        errorText = TextView(this).apply {
            text = "تعذر تشغيل هذا السيرفر"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(20))
        }

        val errorActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        btnRetry = createControlButton("إعادة المحاولة") {
            errorOverlay.visibility = View.GONE
            startStream(currentUrl, currentHeaders, allowResume = true)
        }
        btnNextServer = createControlButton("السيرفر التالي") {
            switchToNextServer()
        }
        btnErrorBack = createControlButton("رجوع") {
            releasePlayer()
            finish()
        }

        errorActions.addView(btnRetry)
        if (serversList.size > 1) errorActions.addView(btnNextServer)
        errorActions.addView(btnErrorBack)

        errorOverlay.addView(errorText)
        errorOverlay.addView(errorActions)

        root.addView(playerView)
        root.addView(loadingSpinner)
        root.addView(topOverlay)
        root.addView(seekToast)
        root.addView(errorOverlay)
        setContentView(root)

        playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                if (visibility == View.VISIBLE) {
                    topOverlay.visibility = View.VISIBLE
                    scheduleHideTopOverlay()
                } else if (!hasFocusInside(topOverlay)) {
                    topOverlay.visibility = View.GONE
                }
            }
        )
    }

    private fun createControlButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minHeight = dp(36)
            minimumHeight = dp(36)
            isFocusable = true
            isFocusableInTouchMode = true
            val normalBg = GradientDrawable().apply {
                setColor(Color.parseColor("#FF141B26"))
                cornerRadius = dp(6).toFloat()
                setStroke(dp(1), Color.parseColor("#354357"))
            }
            val focusedBg = GradientDrawable().apply {
                setColor(Color.parseColor("#FFF3F6FA"))
                cornerRadius = dp(6).toFloat()
                setStroke(dp(2), Color.parseColor("#F5B942"))
            }
            background = normalBg
            setOnFocusChangeListener { _, hasFocus ->
                background = if (hasFocus) focusedBg else normalBg
                setTextColor(if (hasFocus) Color.BLACK else Color.WHITE)
                if (hasFocus) {
                    topOverlay.visibility = View.VISIBLE
                    handler.removeCallbacks(hideTopOverlayRunnable)
                }
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(8)
            }
        }
    }

    private fun buildOkHttpClient(headers: Map<String, String>): OkHttpClient {
        val trustAll = arrayOf<TrustManager>(
            @SuppressLint("CustomX509TrustManager")
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, trustAll, SecureRandom())
        }

        val cookieJar = object : CookieJar {
            private val cm = CookieManager.getInstance()
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val urlStr = url.toString()
                for (c in cookies) {
                    cm.setCookie(urlStr, "${c.name}=${c.value}; path=${c.path}")
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val raw = runCatching { cm.getCookie(url.toString()) }.getOrNull().orEmpty()
                if (raw.isBlank()) return emptyList()
                return raw.split(";").mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx <= 0) return@mapNotNull null
                    val name = part.substring(0, idx).trim()
                    val value = part.substring(idx + 1).trim()
                    if (name.isEmpty()) return@mapNotNull null
                    Cookie.Builder()
                        .name(name)
                        .value(value)
                        .domain(url.host)
                        .path("/")
                        .build()
                }
            }
        }

        val ua = headers["User-Agent"] ?: DEFAULT_UA
        val ref = headers["Referer"] ?: headers["referer"]

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAll[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .cookieJar(cookieJar)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val reqBuilder = chain.request().newBuilder()
                    .header("User-Agent", ua)
                    .header("Accept", "*/*")
                if (!ref.isNullOrBlank()) {
                    reqBuilder.header("Referer", ref)
                }
                for ((k, v) in headers) {
                    if (!k.equals("User-Agent", true) && !k.equals("Referer", true) && v.isNotBlank()) {
                        reqBuilder.header(k, v)
                    }
                }
                chain.proceed(reqBuilder.build())
            }
            .build()
    }

    private fun startStream(url: String, headers: Map<String, String>, allowResume: Boolean) {
        releasePlayer()
        currentUrl = url
        currentHeaders = headers.toMutableMap()
        activeVideoResolution = ""
        errorOverlay.visibility = View.GONE
        loadingSpinner.visibility = View.VISIBLE
        streamInfoText.text = detectStreamBadge(url)
        btnQuality.text = "الجودة: تلقائي"

        val client = buildOkHttpClient(headers)
        val dataSourceFactory = OkHttpDataSource.Factory(client)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15000, 50000, 1500, 3000)
            .build()

        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()

        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                loadingSpinner.visibility = if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (playbackState == Player.STATE_ENDED) {
                    clearResumePosition()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    activeVideoResolution = "${videoSize.width}×${videoSize.height}"
                    updateStreamBadge()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                updateStreamBadge()
            }

            override fun onPlayerError(error: PlaybackException) {
                loadingSpinner.visibility = View.GONE
                val msg = "تعذر تشغيل السيرفر الحالي\n${error.errorCodeName}"
                errorText.text = msg
                errorOverlay.visibility = View.VISIBLE
                btnRetry.requestFocus()
            }
        })

        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(url))
        val lower = url.lowercase()
        if (lower.contains(".m3u8") || lower.contains("/master.txt") || lower.contains("/playlist")) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        } else if (lower.contains(".mpd")) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
        }

        if (allowResume) {
            val savedPos = getSavedResumePosition()
            if (savedPos > 10_000L) {
                exo.seekTo(savedPos)
                showSeekToast("استئناف من ${formatMs(savedPos)}")
            }
        }

        exo.repeatMode = Player.REPEAT_MODE_OFF
        exo.playWhenReady = true
        exo.setPlaybackSpeed(currentSpeed)
        exo.setMediaItem(mediaItemBuilder.build())
        exo.prepare()

        player = exo
        playerView.player = exo
        playerView.resizeMode = currentResizeMode
        scheduleHideTopOverlay()
    }

    private fun detectStreamBadge(url: String): String {
        val lower = url.lowercase()
        val format = when {
            lower.contains(".m3u8") -> "HLS"
            lower.contains(".mpd") -> "DASH"
            lower.contains(".mkv") -> "MKV"
            lower.contains(".mp4") -> "MP4"
            else -> "STREAM"
        }
        return if (activeVideoResolution.isNotBlank()) "$activeVideoResolution • $format" else format
    }

    private fun updateStreamBadge() {
        streamInfoText.text = detectStreamBadge(currentUrl)
    }

    private fun showQualityDialog() {
        val exo = player ?: return
        val groups = exo.currentTracks.groups
        data class QualityOption(
            val label: String,
            val height: Int,
            val group: TrackGroup?,
            val trackIndex: Int
        )

        val options = mutableListOf<QualityOption>()
        options.add(QualityOption("تلقائي (أفضل جودة)", Int.MAX_VALUE, null, -1))

        val seenHeights = mutableSetOf<String>()
        for (g in groups) {
            if (g.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val fmt = g.getTrackFormat(i)
                val h = fmt.height
                val w = fmt.width
                if (h <= 0) continue
                val key = "${w}x$h"
                if (seenHeights.add(key)) {
                    val bitrateKbps = if (fmt.bitrate > 0) " (${fmt.bitrate / 1000} kbps)" else ""
                    options.add(QualityOption("${h}p$bitrateKbps", h, g.mediaTrackGroup, i))
                }
            }
        }

        val sorted = listOf(options.first()) + options.drop(1).sortedByDescending { it.height }
        val labels = sorted.map { it.label }.toTypedArray()

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("اختر جودة الفيديو")
            .setItems(labels) { _, which ->
                val chosen = sorted[which]
                val builder = exo.trackSelectionParameters.buildUpon()
                if (chosen.group == null) {
                    builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                    btnQuality.text = "الجودة: تلقائي"
                } else {
                    builder.setOverrideForType(TrackSelectionOverride(chosen.group, chosen.trackIndex))
                    btnQuality.text = "الجودة: ${chosen.height}p"
                }
                exo.trackSelectionParameters = builder.build()
                showSeekToast("تم تغيير الجودة: ${chosen.label}")
            }
            .show()
    }

    private fun showServersDialog() {
        if (serversList.isEmpty()) {
            showSeekToast("لا توجد سيرفرات إضافية")
            return
        }
        val labels = serversList.mapIndexed { idx, s ->
            val q = if (s.quality.isNotBlank()) " [${s.quality}]" else ""
            val activeMark = if (idx == currentServerIndex) " ✓" else ""
            "${idx + 1}. ${s.label}$q$activeMark"
        }.toTypedArray()

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("تبديل السيرفر")
            .setItems(labels) { _, which ->
                val chosen = serversList[which]
                currentServerIndex = which
                val mergedHeaders = if (chosen.headers.isNotEmpty()) chosen.headers else currentHeaders
                startStream(chosen.url, mergedHeaders, allowResume = false)
                showSeekToast("السيرفر: ${chosen.label}")
            }
            .show()
    }

    private fun switchToNextServer() {
        if (serversList.size <= 1) return
        currentServerIndex = (currentServerIndex + 1) % serversList.size
        val next = serversList[currentServerIndex]
        val mergedHeaders = if (next.headers.isNotEmpty()) next.headers else currentHeaders
        startStream(next.url, mergedHeaders, allowResume = false)
        showSeekToast("جاري تجربة: ${next.label}")
    }

    private fun showSpeedDialog() {
        val speeds = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val labels = arrayOf("0.5x", "0.75x", "1.0x (عادي)", "1.25x", "1.5x", "2.0x")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("سرعة التشغيل")
            .setItems(labels) { _, which ->
                currentSpeed = speeds[which]
                player?.setPlaybackSpeed(currentSpeed)
                btnSpeed.text = "السرعة: ${currentSpeed}x"
                showSeekToast("السرعة ${currentSpeed}x")
            }
            .show()
    }

    private fun showTracksDialog() {
        val exo = player ?: return
        data class TrackItem(val title: String, val trackType: Int, val group: TrackGroup?, val index: Int)

        val list = mutableListOf<TrackItem>()
        list.add(TrackItem("إيقاف الترجمة", C.TRACK_TYPE_TEXT, null, -1))

        for (g in exo.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_AUDIO && g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val fmt = g.getTrackFormat(i)
                val prefix = if (g.type == C.TRACK_TYPE_AUDIO) "صوت" else "ترجمة"
                val lang = fmt.language ?: fmt.label ?: "مسار ${i + 1}"
                val active = if (g.isTrackSelected(i)) " ✓" else ""
                list.add(TrackItem("$prefix: $lang$active", g.type, g.mediaTrackGroup, i))
            }
        }

        val labels = list.map { it.title }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("الصوت والترجمة")
            .setItems(labels) { _, which ->
                val item = list[which]
                val builder = exo.trackSelectionParameters.buildUpon()
                if (item.group == null) {
                    builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                } else {
                    builder.setTrackTypeDisabled(item.trackType, false)
                    builder.setOverrideForType(TrackSelectionOverride(item.group, item.index))
                }
                exo.trackSelectionParameters = builder.build()
                showSeekToast(item.title)
            }
            .show()
    }

    private fun cycleAspectRatio() {
        currentResizeMode = when (currentResizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        playerView.resizeMode = currentResizeMode
        val label = when (currentResizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "ملء"
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "تكبير"
            else -> "ملائم"
        }
        btnAspect.text = "الأبعاد: $label"
        showSeekToast("الأبعاد: $label")
    }

    private fun scheduleHideTopOverlay() {
        handler.removeCallbacks(hideTopOverlayRunnable)
        handler.postDelayed(hideTopOverlayRunnable, 4800L)
    }

    private fun showSeekToast(msg: String) {
        seekToast.text = msg
        seekToast.visibility = View.VISIBLE
        handler.removeCallbacks(hideToastRunnable)
        handler.postDelayed(hideToastRunnable, 1600L)
    }

    private fun hasFocusInside(vg: ViewGroup): Boolean {
        for (i in 0 until vg.childCount) {
            val child = vg.getChildAt(i)
            if (child.hasFocus()) return true
            if (child is ViewGroup && hasFocusInside(child)) return true
        }
        return false
    }

    private fun resumeKey(): String {
        val basis = streamTitle.ifBlank { currentUrl.substringBefore("?") }
        return "pos_${basis.hashCode()}"
    }

    private fun saveResumePosition() {
        val exo = player ?: return
        val dur = exo.duration
        val pos = exo.currentPosition
        if (dur > 0 && pos > 10_000L && pos < (dur * 0.95).toLong()) {
            getSharedPreferences(PREFS_RESUME, Context.MODE_PRIVATE)
                .edit()
                .putLong(resumeKey(), pos)
                .apply()
        }
    }

    private fun getSavedResumePosition(): Long {
        return getSharedPreferences(PREFS_RESUME, Context.MODE_PRIVATE)
            .getLong(resumeKey(), 0L)
    }

    private fun clearResumePosition() {
        getSharedPreferences(PREFS_RESUME, Context.MODE_PRIVATE)
            .edit()
            .remove(resumeKey())
            .apply()
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (errorOverlay.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                handleBackAction()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            val topFocused = hasFocusInside(topOverlay)
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (topOverlay.visibility != View.VISIBLE) {
                        topOverlay.visibility = View.VISIBLE
                        btnQuality.requestFocus()
                        scheduleHideTopOverlay()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (topFocused) {
                        topOverlay.visibility = View.GONE
                        playerView.showController()
                        playerView.requestFocus()
                        return true
                    } else if (!playerView.isControllerFullyVisible) {
                        topOverlay.visibility = View.VISIBLE
                        playerView.showController()
                        scheduleHideTopOverlay()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (!topFocused && !playerView.isControllerFullyVisible) {
                        val exo = player ?: return true
                        val target = (exo.currentPosition - 10_000L).coerceAtLeast(0L)
                        exo.seekTo(target)
                        showSeekToast("-10 ث • ${formatMs(target)}")
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (!topFocused && !playerView.isControllerFullyVisible) {
                        val exo = player ?: return true
                        val target = (exo.currentPosition + 10_000L).coerceAtMost(exo.duration.coerceAtLeast(0L))
                        exo.seekTo(target)
                        showSeekToast("+10 ث • ${formatMs(target)}")
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER -> {
                    if (!topFocused && !playerView.isControllerFullyVisible) {
                        val exo = player ?: return true
                        if (exo.isPlaying) {
                            exo.pause()
                            showSeekToast("إيقاف مؤقت")
                        } else {
                            exo.play()
                            showSeekToast("تشغيل")
                        }
                        topOverlay.visibility = View.VISIBLE
                        playerView.showController()
                        scheduleHideTopOverlay()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MENU -> {
                    topOverlay.visibility = View.VISIBLE
                    btnServers.requestFocus()
                    scheduleHideTopOverlay()
                    return true
                }
                KeyEvent.KEYCODE_ESCAPE -> {
                    handleBackAction()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleBackAction() {
        if (errorOverlay.visibility == View.VISIBLE) {
            releasePlayer()
            finish()
            return
        }
        val topFocused = hasFocusInside(topOverlay)
        if (topFocused || topOverlay.visibility == View.VISIBLE || playerView.isControllerFullyVisible) {
            topOverlay.visibility = View.GONE
            playerView.hideController()
            playerView.requestFocus()
            return
        }
        saveResumePosition()
        releasePlayer()
        finish()
    }

    private fun hideSystemBars() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            v.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun releasePlayer() {
        saveResumePosition()
        handler.removeCallbacksAndMessages(null)
        if (::playerView.isInitialized) playerView.player = null
        player?.release()
        player = null
    }

    override fun onStop() {
        super.onStop()
        releasePlayer()
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayer()
    }
}
