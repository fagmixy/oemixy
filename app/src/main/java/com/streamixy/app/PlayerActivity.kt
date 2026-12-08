package com.streamixy.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.json.JSONArray
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_STREAM_URL = "extra_stream_url"
        const val EXTRA_STREAMS_JSON = "extra_streams_json"
        const val EXTRA_START_INDEX = "extra_start_index"
        const val EXTRA_STREAM_TITLE = "extra_stream_title"
        const val EXTRA_DEFAULT_UA = "extra_default_ua"

        private const val PREFS_RESUME = "streamixy_resume_positions"
        private const val FALLBACK_UA =
            "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    }

    data class StreamVariant(
        val label: String,
        val url: String,
        val referer: String,
        val userAgent: String
    )

    data class QualityOption(
        val label: String,
        val isAuto: Boolean = false,
        val variantIndex: Int? = null,
        val trackGroupIndex: Int? = null,
        val trackIndex: Int? = null,
        val selected: Boolean = false
    )

    data class TrackOption(
        val label: String,
        val isOff: Boolean = false,
        val trackType: Int,
        val trackGroupIndex: Int? = null,
        val trackIndex: Int? = null,
        val selected: Boolean = false
    )

    private var player: ExoPlayer? = null
    private lateinit var trackSelector: DefaultTrackSelector
    private lateinit var playerView: PlayerView
    private lateinit var topOverlayBar: LinearLayout
    private lateinit var speedButton: Button
    private lateinit var qualityButton: Button
    private lateinit var audioSubButton: Button
    private lateinit var resizeButton: Button
    private lateinit var titleTextView: TextView
    private lateinit var streamInfoTextView: TextView
    private lateinit var loadingSpinner: ProgressBar
    private lateinit var seekBadge: TextView
    private lateinit var qualityOverlay: FrameLayout
    private lateinit var qualityHeading: TextView
    private lateinit var qualityListLayout: LinearLayout
    private lateinit var errorOverlay: FrameLayout
    private lateinit var errorMessageView: TextView
    private lateinit var retryButton: Button
    private lateinit var nextServerButton: Button

    private val streamVariants = mutableListOf<StreamVariant>()
    private var currentVariantIndex = 0
    private var selectedHlsHeight: Int? = null
    private var currentResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private var currentSpeed = 1.0f
    private var videoResolutionLabel = ""
    private var savedPositionMs = 0L
    private var resumeShownOnce = false
    private var streamTitle = "Streamixy"
    private var defaultUa = FALLBACK_UA

    private val uiHandler = Handler(Looper.getMainLooper())
    private val hideBadgeRunnable = Runnable {
        if (::seekBadge.isInitialized) seekBadge.visibility = View.GONE
    }
    private val saveProgressRunnable = object : Runnable {
        override fun run() {
            persistCurrentPosition()
            uiHandler.postDelayed(this, 5_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        defaultUa = intent.getStringExtra(EXTRA_DEFAULT_UA).orEmpty().ifBlank { FALLBACK_UA }
        streamTitle = intent.getStringExtra(EXTRA_STREAM_TITLE).orEmpty().ifBlank { "Streamixy" }

        parseIntentStreams()
        if (streamVariants.isEmpty()) {
            finish()
            return
        }

        savedPositionMs = loadSavedPosition()

        val rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        playerView = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            useController = true
            controllerShowTimeoutMs = 4500
            controllerAutoShow = true
            resizeMode = currentResizeMode
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        loadingSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = View.VISIBLE
            layoutParams = FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER)
        }

        seekBadge = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D90A0F17"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#55FFFFFF"))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        topOverlayBar = buildTopOverlayBar(streamTitle)
        qualityOverlay = buildMenuOverlay()
        errorOverlay = buildErrorOverlay()

        playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                topOverlayBar.visibility = visibility
            }
        )

        rootLayout.addView(playerView)
        rootLayout.addView(loadingSpinner)
        rootLayout.addView(seekBadge)
        rootLayout.addView(topOverlayBar)
        rootLayout.addView(qualityOverlay)
        rootLayout.addView(errorOverlay)
        setContentView(rootLayout)
    }

    override fun onStart() {
        super.onStart()
        if (player == null && streamVariants.isNotEmpty()) {
            initializePlayer(currentVariantIndex, seekPositionMs = savedPositionMs)
        }
        uiHandler.postDelayed(saveProgressRunnable, 5_000L)
    }

    private fun resumePrefsKey(): String = "pos_${streamTitle.trim()}"

    private fun loadSavedPosition(): Long {
        val prefs = getSharedPreferences(PREFS_RESUME, Context.MODE_PRIVATE)
        val pos = prefs.getLong(resumePrefsKey(), 0L)
        return if (pos > 15_000L) pos else 0L
    }

    private fun persistCurrentPosition() {
        val exo = player ?: return
        val pos = exo.currentPosition
        val dur = exo.duration
        val prefs = getSharedPreferences(PREFS_RESUME, Context.MODE_PRIVATE).edit()
        if (dur > 0 && pos >= dur - 20_000L) {
            prefs.remove(resumePrefsKey())
        } else if (pos > 15_000L) {
            prefs.putLong(resumePrefsKey(), pos)
        }
        prefs.apply()
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    private fun parseIntentStreams() {
        val streamsJson = intent.getStringExtra(EXTRA_STREAMS_JSON)
        val startIdx = intent.getIntExtra(EXTRA_START_INDEX, 0)
        if (!streamsJson.isNullOrBlank()) {
            try {
                val arr = JSONArray(streamsJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val url = obj.optString("url", "").trim()
                    if (url.isNotEmpty()) {
                        streamVariants.add(
                            StreamVariant(
                                label = obj.optString("label", "سيرفر ${i + 1}").ifBlank { "تلقائي" },
                                url = url,
                                referer = obj.optString("referer", ""),
                                userAgent = obj.optString("userAgent", defaultUa).ifBlank { defaultUa }
                            )
                        )
                    }
                }
                if (startIdx in streamVariants.indices) {
                    currentVariantIndex = startIdx
                }
                return
            } catch (_: Exception) {
                // Fallback below
            }
        }

        val singleUrl = intent.getStringExtra(EXTRA_STREAM_URL).orEmpty().trim()
        if (singleUrl.isNotEmpty()) {
            streamVariants.add(
                StreamVariant(
                    label = "تلقائي",
                    url = singleUrl,
                    referer = "",
                    userAgent = defaultUa
                )
            )
        }
    }

    private fun buildTopOverlayBar(titleStr: String): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setBackgroundColor(Color.parseColor("#D405070B"))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        val backBtn = createActionButton("رجوع") {
            persistCurrentPosition()
            releasePlayer()
            finish()
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        titleTextView = TextView(this).apply {
            text = titleStr
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
        }

        streamInfoTextView = TextView(this).apply {
            text = "Streamixy Pro Player"
            setTextColor(Color.parseColor("#9DB0C8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
        }

        titleCol.addView(titleTextView)
        titleCol.addView(streamInfoTextView)

        audioSubButton = createActionButton("الصوت / الترجمة") {
            openTracksMenu()
        }.apply {
            visibility = View.GONE
        }

        speedButton = createActionButton("السرعة: 1x") {
            openSpeedMenu()
        }

        resizeButton = createActionButton("الحجم: ملائم") {
            toggleResizeMode()
        }

        qualityButton = createActionButton("الجودة: تلقائي") {
            openQualityMenu()
        }

        bar.addView(backBtn)
        bar.addView(titleCol)
        bar.addView(audioSubButton)
        bar.addView(spacerView(8))
        bar.addView(speedButton)
        bar.addView(spacerView(8))
        bar.addView(resizeButton)
        bar.addView(spacerView(8))
        bar.addView(qualityButton)
        return bar
    }

    private fun spacerView(dpWidth: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(dpWidth), 1)
    }

    private fun createActionButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.WHITE)
            isFocusable = true
            isFocusableInTouchMode = false
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minHeight = dp(36)
            minimumHeight = dp(36)
            background = createFocusButtonDrawable()
            setOnClickListener { onClick() }
            setOnFocusChangeListener { v, hasFocus ->
                (v as Button).setTextColor(if (hasFocus) Color.parseColor("#05070B") else Color.WHITE)
            }
        }
    }

    private fun createFocusButtonDrawable(): android.graphics.drawable.StateListDrawable {
        val focused = GradientDrawable().apply {
            setColor(Color.parseColor("#EAF0F8"))
            cornerRadius = dp(6).toFloat()
            setStroke(dp(1), Color.WHITE)
        }
        val normal = GradientDrawable().apply {
            setColor(Color.parseColor("#CC141B26"))
            cornerRadius = dp(6).toFloat()
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        }
        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_pressed), focused)
            addState(intArrayOf(), normal)
        }
    }

    private fun buildMenuOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#CC000000"))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { closeMenuOverlay() }
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50C1119"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#2A3547"))
            }
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(dp(380), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }

        qualityHeading = TextView(this).apply {
            text = "اختر جودة العرض"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        qualityListLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        scroll.addView(qualityListLayout)
        card.addView(qualityHeading)
        card.addView(scroll)
        overlay.addView(card)
        return overlay
    }

    private fun buildErrorOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#E605070B"))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(22), dp(24), dp(22))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111722"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#334155"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(420), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }

        val heading = TextView(this).apply {
            text = "تعذر تشغيل الفيديو"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        }

        errorMessageView = TextView(this).apply {
            text = "حدث خطأ أثناء الاتصال بسيرفر البث"
            setTextColor(Color.parseColor("#B8C4D6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(18))
        }

        retryButton = createActionButton("إعادة المحاولة") {
            errorOverlay.visibility = View.GONE
            initializePlayer(currentVariantIndex, seekPositionMs = savedPositionMs)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        nextServerButton = createActionButton("تجربة جودة / رابط آخر") {
            errorOverlay.visibility = View.GONE
            val nextIdx = (currentVariantIndex + 1) % streamVariants.size
            initializePlayer(nextIdx, seekPositionMs = savedPositionMs)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val backBtn = createActionButton("رجوع") {
            persistCurrentPosition()
            releasePlayer()
            finish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        card.addView(heading)
        card.addView(errorMessageView)
        card.addView(retryButton)
        card.addView(nextServerButton)
        card.addView(backBtn)
        overlay.addView(card)
        return overlay
    }

    @SuppressLint("TrustAllX509TrustManager", "CustomX509TrustManager")
    private fun buildStreamOkHttpClient(variant: StreamVariant): OkHttpClient {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        }

        val webViewCookieJar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val cm = CookieManager.getInstance()
                val urlStr = url.toString()
                cookies.forEach { cm.setCookie(urlStr, it.toString()) }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val raw = CookieManager.getInstance().getCookie(url.toString()).orEmpty()
                if (raw.isBlank()) return emptyList()
                return raw.split(";").mapNotNull { part ->
                    val kv = part.trim().split("=", limit = 2)
                    if (kv.size == 2 && kv[0].isNotBlank()) {
                        Cookie.Builder()
                            .name(kv[0].trim())
                            .value(kv[1].trim())
                            .domain(url.host)
                            .build()
                    } else null
                }
            }
        }

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .cookieJar(webViewCookieJar)
            .addInterceptor { chain ->
                val reqBuilder = chain.request().newBuilder()
                    .header("User-Agent", variant.userAgent)
                    .header("Accept", "*/*")
                if (variant.referer.isNotBlank()) {
                    reqBuilder.header("Referer", variant.referer)
                }
                chain.proceed(reqBuilder.build())
            }
            .build()
    }

    private fun updateStreamInfoHeader() {
        val variant = streamVariants.getOrNull(currentVariantIndex) ?: return
        val kind = if (variant.url.contains(".m3u8", ignoreCase = true)) "HLS" else "MP4"
        val parts = listOfNotNull(
            variant.label.takeIf { it.isNotBlank() },
            videoResolutionLabel.takeIf { it.isNotBlank() },
            kind
        )
        streamInfoTextView.text = parts.joinToString(" • ")
    }

    private fun initializePlayer(variantIdx: Int, seekPositionMs: Long) {
        releasePlayer()
        errorOverlay.visibility = View.GONE
        loadingSpinner.visibility = View.VISIBLE
        videoResolutionLabel = ""

        currentVariantIndex = variantIdx.coerceIn(0, streamVariants.lastIndex)
        val variant = streamVariants[currentVariantIndex]
        updateStreamInfoHeader()

        trackSelector = DefaultTrackSelector(this).apply {
            setParameters(
                buildUponParameters()
                    .setAllowVideoMixedMimeTypeAdaptiveness(true)
                    .setAllowAudioMixedMimeTypeAdaptiveness(true)
            )
        }

        val httpFactory = OkHttpDataSource.Factory(buildStreamOkHttpClient(variant))
        val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 1_500, 3_000)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                playWhenReady = true
                setPlaybackSpeed(currentSpeed)
                setMediaItem(MediaItem.fromUri(variant.url))
                prepare()
                if (seekPositionMs > 0) {
                    seekTo(seekPositionMs)
                }
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> loadingSpinner.visibility = View.VISIBLE
                            Player.STATE_READY -> {
                                loadingSpinner.visibility = View.GONE
                                errorOverlay.visibility = View.GONE
                                if (seekPositionMs > 15_000L && !resumeShownOnce) {
                                    resumeShownOnce = true
                                    showSeekBadge("تم الاستكمال من ${formatTime(seekPositionMs)}")
                                }
                            }
                            Player.STATE_ENDED -> {
                                loadingSpinner.visibility = View.GONE
                                getSharedPreferences(PREFS_RESUME, Context.MODE_PRIVATE)
                                    .edit().remove(resumePrefsKey()).apply()
                            }
                            else -> Unit
                        }
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            videoResolutionLabel = "${videoSize.width}×${videoSize.height}"
                            updateStreamInfoHeader()
                        }
                    }

                    override fun onTracksChanged(tracks: Tracks) {
                        updateQualityButtonLabel()
                        updateAudioSubVisibility()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        loadingSpinner.visibility = View.GONE
                        val detail = error.cause?.localizedMessage ?: error.localizedMessage ?: "خطأ في التشغيل"
                        errorMessageView.text = "${variant.label}\n$detail"
                        nextServerButton.visibility =
                            if (streamVariants.size > 1) View.VISIBLE else View.GONE
                        errorOverlay.visibility = View.VISIBLE
                        retryButton.requestFocus()
                    }
                })
            }

        player = exoPlayer
        playerView.player = exoPlayer
        updateQualityButtonLabel()
        updateAudioSubVisibility()
        playerView.requestFocus()
    }

    private fun updateAudioSubVisibility() {
        val exo = player ?: return
        var audioCount = 0
        var textCount = 0
        for (group in exo.currentTracks.groups) {
            if (group.type == C.TRACK_TYPE_AUDIO && group.isSupported) audioCount += group.length
            if (group.type == C.TRACK_TYPE_TEXT && group.isSupported) textCount += group.length
        }
        audioSubButton.visibility = if (audioCount > 1 || textCount > 0) View.VISIBLE else View.GONE
    }

    private fun collectQualityOptions(): List<QualityOption> {
        val options = mutableListOf<QualityOption>()
        val exo = player

        val hlsTracks = mutableListOf<Triple<Int, Int, Int>>()
        if (exo != null) {
            val groups = exo.currentTracks.groups
            for (gIdx in 0 until groups.size) {
                val group = groups[gIdx]
                if (group.type == C.TRACK_TYPE_VIDEO && group.isSupported) {
                    for (tIdx in 0 until group.length) {
                        if (group.isTrackSupported(tIdx)) {
                            val format = group.getTrackFormat(tIdx)
                            if (format.height > 0) {
                                hlsTracks.add(Triple(format.height, gIdx, tIdx))
                            }
                        }
                    }
                }
            }
        }

        val distinctHls = hlsTracks
            .distinctBy { it.first }
            .sortedByDescending { it.first }

        if (distinctHls.size > 1) {
            options.add(
                QualityOption(
                    label = "تلقائي (Auto)",
                    isAuto = true,
                    selected = selectedHlsHeight == null
                )
            )
            for ((height, gIdx, tIdx) in distinctHls) {
                options.add(
                    QualityOption(
                        label = "${height}p",
                        trackGroupIndex = gIdx,
                        trackIndex = tIdx,
                        selected = selectedHlsHeight == height
                    )
                )
            }
            return options
        }

        if (streamVariants.isNotEmpty()) {
            streamVariants.forEachIndexed { idx, variant ->
                options.add(
                    QualityOption(
                        label = variant.label,
                        variantIndex = idx,
                        selected = idx == currentVariantIndex
                    )
                )
            }
        } else {
            options.add(QualityOption(label = "تلقائي", isAuto = true, selected = true))
        }
        return options
    }

    private fun updateQualityButtonLabel() {
        val opts = collectQualityOptions()
        val active = opts.firstOrNull { it.selected }
        qualityButton.text = "الجودة: ${active?.label ?: "تلقائي"}"
    }

    private fun openQualityMenu() {
        val options = collectQualityOptions()
        qualityHeading.text = "اختر جودة العرض"
        qualityListLayout.removeAllViews()

        var firstBtn: Button? = null
        var selectedBtn: Button? = null

        for (opt in options) {
            val labelText = if (opt.selected) "✓ ${opt.label}" else opt.label
            val btn = createActionButton(labelText) {
                applyQualityOption(opt)
                closeMenuOverlay()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            if (firstBtn == null) firstBtn = btn
            if (opt.selected) selectedBtn = btn
            qualityListLayout.addView(btn)
        }

        qualityOverlay.visibility = View.VISIBLE
        (selectedBtn ?: firstBtn)?.requestFocus()
    }

    private fun openSpeedMenu() {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        qualityHeading.text = "سرعة التشغيل"
        qualityListLayout.removeAllViews()

        var firstBtn: Button? = null
        var selectedBtn: Button? = null

        for (sp in speeds) {
            val label = if (sp == 1.0f) "1x (عادي)" else "${sp}x"
            val isSel = kotlin.math.abs(currentSpeed - sp) < 0.01f
            val btn = createActionButton(if (isSel) "✓ $label" else label) {
                currentSpeed = sp
                player?.setPlaybackSpeed(sp)
                speedButton.text = if (sp == 1.0f) "السرعة: 1x" else "السرعة: ${sp}x"
                closeMenuOverlay()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            if (firstBtn == null) firstBtn = btn
            if (isSel) selectedBtn = btn
            qualityListLayout.addView(btn)
        }

        qualityOverlay.visibility = View.VISIBLE
        (selectedBtn ?: firstBtn)?.requestFocus()
    }

    private fun openTracksMenu() {
        val exo = player ?: return
        qualityHeading.text = "الصوت والترجمة"
        qualityListLayout.removeAllViews()

        val options = mutableListOf<TrackOption>()
        options.add(
            TrackOption(
                label = "إيقاف الترجمة",
                isOff = true,
                trackType = C.TRACK_TYPE_TEXT,
                selected = exo.currentTracks.groups.none { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
            )
        )

        val groups = exo.currentTracks.groups
        for (gIdx in 0 until groups.size) {
            val group = groups[gIdx]
            if ((group.type == C.TRACK_TYPE_TEXT || group.type == C.TRACK_TYPE_AUDIO) && group.isSupported) {
                for (tIdx in 0 until group.length) {
                    if (group.isTrackSupported(tIdx)) {
                        val fmt = group.getTrackFormat(tIdx)
                        val kind = if (group.type == C.TRACK_TYPE_TEXT) "ترجمة" else "صوت"
                        val lang = fmt.label ?: fmt.language ?: "#${tIdx + 1}"
                        options.add(
                            TrackOption(
                                label = "$kind: $lang",
                                trackType = group.type,
                                trackGroupIndex = gIdx,
                                trackIndex = tIdx,
                                selected = group.isTrackSelected(tIdx)
                            )
                        )
                    }
                }
            }
        }

        var firstBtn: Button? = null
        for (opt in options) {
            val btn = createActionButton(if (opt.selected) "✓ ${opt.label}" else opt.label) {
                applyTrackOption(opt)
                closeMenuOverlay()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            if (firstBtn == null) firstBtn = btn
            qualityListLayout.addView(btn)
        }

        qualityOverlay.visibility = View.VISIBLE
        firstBtn?.requestFocus()
    }

    private fun applyTrackOption(option: TrackOption) {
        val exo = player ?: return
        if (option.isOff) {
            trackSelector.setParameters(
                trackSelector.buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            )
            return
        }
        val gIdx = option.trackGroupIndex ?: return
        val tIdx = option.trackIndex ?: return
        val groups = exo.currentTracks.groups
        if (gIdx in 0 until groups.size) {
            val group = groups[gIdx]
            trackSelector.setParameters(
                trackSelector.buildUponParameters()
                    .setTrackTypeDisabled(option.trackType, false)
                    .clearOverridesOfType(option.trackType)
                    .addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(tIdx)))
            )
        }
    }

    private fun closeMenuOverlay() {
        qualityOverlay.visibility = View.GONE
        playerView.requestFocus()
    }

    private fun applyQualityOption(option: QualityOption) {
        val exo = player ?: return

        if (option.variantIndex != null && option.variantIndex != currentVariantIndex) {
            val pos = exo.currentPosition
            selectedHlsHeight = null
            initializePlayer(option.variantIndex, seekPositionMs = pos)
            return
        }

        if (option.isAuto) {
            selectedHlsHeight = null
            trackSelector.setParameters(
                trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            )
            updateQualityButtonLabel()
            return
        }

        val gIdx = option.trackGroupIndex ?: return
        val tIdx = option.trackIndex ?: return
        val groups = exo.currentTracks.groups
        if (gIdx in 0 until groups.size) {
            val group = groups[gIdx]
            val height = group.getTrackFormat(tIdx).height
            selectedHlsHeight = height
            val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(tIdx))
            trackSelector.setParameters(
                trackSelector.buildUponParameters()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                    .addOverride(override)
            )
            updateQualityButtonLabel()
        }
    }

    private fun toggleResizeMode() {
        currentResizeMode = when (currentResizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT -> {
                resizeButton.text = "الحجم: ملء"
                AspectRatioFrameLayout.RESIZE_MODE_FILL
            }
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> {
                resizeButton.text = "الحجم: تكبير"
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
            else -> {
                resizeButton.text = "الحجم: ملائم"
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        }
        playerView.resizeMode = currentResizeMode
    }

    private fun showSeekBadge(text: String) {
        seekBadge.text = text
        seekBadge.visibility = View.VISIBLE
        uiHandler.removeCallbacks(hideBadgeRunnable)
        uiHandler.postDelayed(hideBadgeRunnable, 1100)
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

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (errorOverlay.visibility == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                persistCurrentPosition()
                releasePlayer()
                finish()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        if (qualityOverlay.visibility == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                closeMenuOverlay()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SETTINGS) {
            openQualityMenu()
            return true
        }

        if (!playerView.isControllerFullyVisible) {
            val exo = player
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (exo != null) {
                    exo.seekTo((exo.currentPosition - 10_000L).coerceAtLeast(0L))
                    showSeekBadge("⏪ -10 ث")
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (exo != null) {
                    val max = if (exo.duration > 0) exo.duration else Long.MAX_VALUE
                    exo.seekTo((exo.currentPosition + 10_000L).coerceAtMost(max))
                    showSeekBadge("⏩ +10 ث")
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    playerView.showController()
                    qualityButton.requestFocus()
                    return true
                }
            }
        }

        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (playerView.isControllerFullyVisible) {
                playerView.hideController()
                return true
            }
            persistCurrentPosition()
            releasePlayer()
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun releasePlayer() {
        persistCurrentPosition()
        player?.let {
            savedPositionMs = it.currentPosition.coerceAtLeast(0L)
        }
        if (::playerView.isInitialized) playerView.player = null
        player?.release()
        player = null
    }

    override fun onStop() {
        super.onStop()
        uiHandler.removeCallbacks(saveProgressRunnable)
        releasePlayer()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(saveProgressRunnable)
        uiHandler.removeCallbacks(hideBadgeRunnable)
        releasePlayer()
        super.onDestroy()
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
