package com.oemixy.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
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
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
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
        const val EXTRA_MEDIA_TITLE = "extra_media_title"
        const val EXTRA_SUBTITLES_JSON = "extra_subtitles_json"

        private const val DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val PREFS_RESUME = "oemixy_playback_resume"

        fun launchExternalPlayer(
            context: Context,
            url: String,
            title: String,
            headers: Map<String, String>
        ): Boolean {
            if (url.isBlank()) return false
            val lower = url.lowercase()
            val mime = when {
                lower.contains(".m3u8") -> "application/x-mpegURL"
                lower.contains(".mpd") -> "application/dash+xml"
                lower.contains(".mkv") -> "video/x-matroska"
                else -> "video/*"
            }
            val ua = headers["User-Agent"] ?: DEFAULT_UA
            val ref = headers["Referer"] ?: headers["referer"] ?: ""
            val headerArray = buildList {
                add("User-Agent"); add(ua)
                if (ref.isNotBlank()) {
                    add("Referer"); add(ref)
                }
                for ((k, v) in headers) {
                    if (!k.equals("User-Agent", true) && !k.equals("Referer", true) && v.isNotBlank()) {
                        add(k); add(v)
                    }
                }
            }.toTypedArray()

            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(url), mime)
                putExtra("title", title)
                putExtra("headers", headerArray)
                putExtra(
                    "android.media.intent.extra.HTTP_HEADERS",
                    Bundle().apply {
                        putString("User-Agent", ua)
                        if (ref.isNotBlank()) putString("Referer", ref)
                    }
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            return try {
                val chooser = Intent.createChooser(viewIntent, "تشغيل بواسطة قارئ خارجي (VLC / MX Player)")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(chooser)
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        }
    }

    data class StreamServer(
        val label: String,
        val url: String,
        val headers: Map<String, String>,
        val quality: String
    )

    data class ResolvedStream(
        val url: String,
        val mimeType: String?,
        val headers: Map<String, String>
    )

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var customSubtitleOverlay: CustomSubtitleOverlayView
    private lateinit var loadingSpinner: ProgressBar

    private lateinit var topOverlay: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var streamInfoText: TextView
    private lateinit var btnQuality: Button
    private lateinit var btnServers: Button
    private lateinit var btnSubtitles: Button
    private lateinit var btnQuickSubToggle: Button
    private lateinit var btnSpeed: Button
    private lateinit var btnAspect: Button
    private lateinit var btnExternal: Button

    // In-Player Subtitle Studio & Results Picker Overlays
    private lateinit var subtitleStudioOverlay: FrameLayout
    private lateinit var subtitleStudioContainer: LinearLayout
    private lateinit var subtitlePickerOverlay: FrameLayout
    private lateinit var subtitlePickerContainer: LinearLayout
    private lateinit var subtitlePickerStatus: TextView
    private lateinit var btnPickerApply: Button
    private lateinit var btnPickerCancel: Button

    private lateinit var seekToast: TextView
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var btnRetry: Button
    private lateinit var btnNextServer: Button
    private lateinit var btnErrorExternal: Button
    private lateinit var btnErrorBack: Button

    private var streamTitle: String = ""
    private var mediaTitle: String = ""
    private var mediaPrefsKey: String = ""
    private var currentUrl: String = ""
    private var currentHeaders: MutableMap<String, String> = mutableMapOf()
    private val serversList = mutableListOf<StreamServer>()
    private val externalSubtitles = mutableListOf<SubtitleCandidate>()

    private var selectedSubtitleId: String? = null
    private var selectedSubtitleLang: String? = null
    private var activeSubtitleCandidate: SubtitleCandidate? = null
    private var pendingPickedSubtitle: SubtitleCandidate? = null
    private var isSubSearchComplete = false
    private var isPickerSearching = false
    private var lastSubSearchNotes: List<String> = emptyList()
    private var subtitleStyleConfig: SubtitleStyleConfig = SubtitleStyleConfig()
    private var subtitleOffsetMs: Long = 0L
    private var activeExternalCues: List<TimedSubtitleCue> = emptyList()

    private var preferredQualityPreset: String = "auto"
    private var currentServerIndex = 0
    private var currentResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private var currentSpeed = 1.0f
    private var activeVideoResolution = ""

    private val handler = Handler(Looper.getMainLooper())
    private val subtitleSyncRunnable = object : Runnable {
        override fun run() {
            val exo = player
            if (exo != null && selectedSubtitleId != null && activeExternalCues.isNotEmpty() && subtitleStyleConfig.enabled) {
                val lines = SubtitleManager.lookupCuesAt(activeExternalCues, exo.currentPosition, subtitleOffsetMs)
                customSubtitleOverlay.setTextLines(lines)
                handler.postDelayed(this, 110L)
            }
        }
    }
    private val hideTopOverlayRunnable = Runnable {
        if (!hasFocusInside(topOverlay) &&
            subtitleStudioOverlay.visibility != View.VISIBLE &&
            subtitlePickerOverlay.visibility != View.VISIBLE
        ) {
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

        subtitleStyleConfig = SubtitleManager.getStyleConfig(this)
        preferredQualityPreset = getSharedPreferences("oemixy_ui_prefs", Context.MODE_PRIVATE)
            .getString("player_video_quality", "auto") ?: "auto"

        currentUrl = intent.getStringExtra(EXTRA_STREAM_URL).orEmpty().trim()
        streamTitle = intent.getStringExtra(EXTRA_STREAM_TITLE).orEmpty().trim()
        mediaTitle = intent.getStringExtra(EXTRA_MEDIA_TITLE).orEmpty().trim()
            .ifBlank { streamTitle.substringBefore(" (").substringBefore(" - ").trim() }
        mediaPrefsKey = SubtitleManager.mediaPrefsKey(mediaTitle, streamTitle)
        subtitleOffsetMs = SubtitleManager.getSubtitleOffset(this, mediaPrefsKey)

        currentHeaders = parseHeadersJson(intent.getStringExtra(EXTRA_STREAM_HEADERS).orEmpty())
        parseServersList(intent.getStringExtra(EXTRA_SERVERS_JSON).orEmpty())
        parseProvidedSubtitles(intent.getStringExtra(EXTRA_SUBTITLES_JSON).orEmpty())

        // Restore last remembered subtitle choice for this movie/episode if any
        SubtitleManager.getRememberedSubtitle(this, mediaPrefsKey)?.let { remembered ->
            if (externalSubtitles.none { it.remoteUrl == remembered.remoteUrl && it.provider == remembered.provider }) {
                externalSubtitles.add(0, remembered)
            }
            activeSubtitleCandidate = remembered
            selectedSubtitleId = remembered.id
            selectedSubtitleLang = remembered.langCode
        }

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

        startStream(currentUrl, currentHeaders, allowResume = true, customResumeMs = null)
        if (activeSubtitleCandidate != null && subtitleStyleConfig.enabled) {
            activateExternalSubtitle(activeSubtitleCandidate!!, silent = true)
        }
        fetchMultiLangSubtitlesAsync()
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

    private fun parseProvidedSubtitles(raw: String) {
        if (raw.isBlank()) return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url", "").trim()
                if (url.isBlank()) continue
                val code = SubtitleManager.normalizeLang(obj.optString("lang", obj.optString("code", "ar")))
                val label = obj.optString("label", SubtitleManager.langDisplayName(code)).trim()
                if (externalSubtitles.none { it.remoteUrl == url }) {
                    externalSubtitles.add(
                        SubtitleCandidate(
                            id = "provided_${i}_${url.hashCode()}",
                            provider = "source",
                            providerDisplay = "المصدر",
                            langCode = code,
                            label = label,
                            remoteUrl = url
                        )
                    )
                }
            }
        }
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
            // Hide ExoPlayer stock SubtitleView; CustomSubtitleOverlayView handles custom Arabic/contour rendering
            subtitleView?.visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        customSubtitleOverlay = CustomSubtitleOverlayView(this).apply {
            visibility = View.GONE
            applyStyle(subtitleStyleConfig)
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

        topOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#D407090E"))
            setPadding(dp(22), dp(14), dp(22), dp(12))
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

        val buttonsScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val buttonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        btnQuality = createControlButton(qualityPresetButtonLabel()) { showQualityDialog() }
        btnServers = createControlButton("السيرفرات (${serversList.size.coerceAtLeast(1)})") { showServersDialog() }
        btnQuickSubToggle = createControlButton(quickToggleLabel()) { toggleSubtitleMuteQuickly() }
        btnSubtitles = createControlButton("الترجمة والإعدادات") { openSubtitleStudio() }
        btnSpeed = createControlButton("السرعة: 1.0x") { showSpeedDialog() }
        btnAspect = createControlButton("الأبعاد: ملائم") { cycleAspectRatio() }
        btnExternal = createControlButton("قارئ خارجي ↗") { openInExternalPlayer() }

        buttonsRow.addView(btnQuality)
        buttonsRow.addView(btnServers)
        buttonsRow.addView(btnQuickSubToggle)
        buttonsRow.addView(btnSubtitles)
        buttonsRow.addView(btnSpeed)
        buttonsRow.addView(btnAspect)
        buttonsRow.addView(btnExternal)
        buttonsScroll.addView(buttonsRow)

        topOverlay.addView(infoRow)
        topOverlay.addView(buttonsScroll)

        setupSubtitleStudioOverlay()
        setupSubtitlePickerOverlay()

        seekToast = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(18), dp(9), dp(18), dp(9))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DD0C1018"))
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

        errorOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#EA05070B"))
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
            startStream(currentUrl, currentHeaders, allowResume = true, customResumeMs = null)
        }
        btnNextServer = createControlButton("السيرفر التالي") {
            switchToNextServer()
        }
        btnErrorExternal = createControlButton("تشغيل بقارئ خارجي ↗") {
            openInExternalPlayer()
        }
        btnErrorBack = createControlButton("رجوع") {
            releasePlayer()
            finish()
        }

        errorActions.addView(btnRetry)
        if (serversList.size > 1) errorActions.addView(btnNextServer)
        errorActions.addView(btnErrorExternal)
        errorActions.addView(btnErrorBack)

        errorOverlay.addView(errorText)
        errorOverlay.addView(errorActions)

        root.addView(playerView)
        root.addView(customSubtitleOverlay)
        root.addView(loadingSpinner)
        root.addView(topOverlay)
        root.addView(subtitleStudioOverlay)
        root.addView(subtitlePickerOverlay)
        root.addView(seekToast)
        root.addView(errorOverlay)
        setContentView(root)

        playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                if (subtitleStudioOverlay.visibility == View.VISIBLE || subtitlePickerOverlay.visibility == View.VISIBLE) {
                    return@ControllerVisibilityListener
                }
                if (visibility == View.VISIBLE) {
                    topOverlay.visibility = View.VISIBLE
                    scheduleHideTopOverlay()
                } else if (!hasFocusInside(topOverlay)) {
                    topOverlay.visibility = View.GONE
                }
            }
        )
    }

    private fun setupSubtitleStudioOverlay() {
        subtitleStudioOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#CC030509"))
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50B1018"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#44F5B942"))
            }
            setPadding(dp(20), dp(16), dp(20), dp(16))
            val w = (resources.displayMetrics.widthPixels * 0.78f).toInt().coerceIn(dp(340), dp(780))
            val h = (resources.displayMetrics.heightPixels * 0.84f).toInt().coerceIn(dp(320), dp(640))
            layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val studioTitle = TextView(this).apply {
            text = "إعدادات واختيار الترجمة (SRT)"
            setTextColor(Color.parseColor("#F5B942"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = createControlButton("إغلاق ✕") {
            closeSubtitleStudio()
        }
        headerRow.addView(studioTitle)
        headerRow.addView(closeBtn)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        subtitleStudioContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        scroll.addView(subtitleStudioContainer)

        card.addView(headerRow)
        card.addView(scroll)
        subtitleStudioOverlay.addView(card)
    }

    private fun setupSubtitlePickerOverlay() {
        subtitlePickerOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#D9030509"))
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50B1018"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#66F5B942"))
            }
            setPadding(dp(20), dp(16), dp(20), dp(16))
            val w = (resources.displayMetrics.widthPixels * 0.80f).toInt().coerceIn(dp(340), dp(780))
            val h = (resources.displayMetrics.heightPixels * 0.84f).toInt().coerceIn(dp(320), dp(620))
            layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }

        val titleView = TextView(this).apply {
            text = "تحميل الترجمة • OpenSubtitles / SubDL / Podnapisi"
            setTextColor(Color.parseColor("#F5B942"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }

        subtitlePickerStatus = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(10))
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        subtitlePickerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        scroll.addView(subtitlePickerContainer)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }

        btnPickerApply = createControlButton("Appliquer • تطبيق") {
            val chosen = pendingPickedSubtitle
            if (chosen == null) {
                showSeekToast("اختر ملف ترجمة أولاً")
                return@createControlButton
            }
            closeSubtitlePickerOverlay()
            activateExternalSubtitle(chosen, silent = false)
        }

        btnPickerCancel = createControlButton("Annuler • إلغاء") {
            closeSubtitlePickerOverlay()
        }

        actionsRow.addView(btnPickerCancel)
        actionsRow.addView(btnPickerApply)

        card.addView(titleView)
        card.addView(subtitlePickerStatus)
        card.addView(scroll)
        card.addView(actionsRow)
        subtitlePickerOverlay.addView(card)
    }

    private fun openSubtitlePickerOverlay() {
        val targetLang = subtitleStyleConfig.preferredLang
        val appLang = currentAppLang()
        val langLabel = SubtitleManager.langDisplayName(targetLang)

        pendingPickedSubtitle = activeSubtitleCandidate
        subtitlePickerOverlay.visibility = View.VISIBLE
        isPickerSearching = true
        subtitlePickerStatus.text = "جاري البحث عن ترجمة ($langLabel) في OpenSubtitles و SubDL و Podnapisi..."
        renderSubtitlePickerList()
        btnPickerCancel.requestFocus()

        lifecycleScope.launch {
            val result = SubtitleManager.searchSubtitlesForPlayer(
                context = this@PlayerActivity,
                mediaTitle = mediaTitle,
                streamTitle = streamTitle,
                targetLang = targetLang,
                appLang = appLang
            )
            if (isFinishing || isDestroyed) return@launch
            isPickerSearching = false
            lastSubSearchNotes = result.providerNotes

            for (sub in result.candidates) {
                if (externalSubtitles.none { it.provider == sub.provider && it.langCode == sub.langCode && it.remoteUrl == sub.remoteUrl }) {
                    externalSubtitles.add(sub)
                }
            }
            isSubSearchComplete = true

            val matching = result.candidates.ifEmpty {
                externalSubtitles.filter { it.langCode == targetLang }
            }
            if (pendingPickedSubtitle == null && matching.isNotEmpty()) {
                pendingPickedSubtitle = matching.first()
            }

            subtitlePickerStatus.text = if (matching.isNotEmpty()) {
                "تم العثور على ${matching.size} ترجمة ($langLabel) — اختر ثم اضغط تطبيق (Appliquer)"
            } else {
                val reason = result.providerNotes.take(2).joinToString(" • ")
                    .ifBlank { "تحقق من اتصال الإنترنت أو بيانات المزودين في الإعدادات" }
                "لم يتم العثور على ترجمات ($langLabel): $reason"
            }
            renderSubtitlePickerList()
            subtitlePickerContainer.post {
                val firstTarget = findFirstFocusable(subtitlePickerContainer) ?: btnPickerCancel
                firstTarget.requestFocus()
            }
        }
    }

    private fun closeSubtitlePickerOverlay() {
        subtitlePickerOverlay.visibility = View.GONE
        if (subtitleStudioOverlay.visibility == View.VISIBLE) {
            renderSubtitleStudioContent()
            subtitleStudioContainer.post {
                findFirstFocusable(subtitleStudioContainer)?.requestFocus()
            }
        } else {
            topOverlay.visibility = View.VISIBLE
            btnSubtitles.requestFocus()
            scheduleHideTopOverlay()
        }
    }

    private fun renderSubtitlePickerList() {
        subtitlePickerContainer.removeAllViews()
        val targetLang = subtitleStyleConfig.preferredLang
        val appLang = currentAppLang()

        val candidates = externalSubtitles
            .filter { !it.isAiTranslated }
            .sortedWith(
                compareBy<SubtitleCandidate> { if (it.langCode == targetLang) 0 else 1 }
                    .thenBy { if (it.id == activeSubtitleCandidate?.id) 0 else 1 }
            )

        if (isPickerSearching && candidates.isEmpty()) {
            subtitlePickerContainer.addView(TextView(this).apply {
                text = "جاري جلب قائمة الترجمات من المصادر..."
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(8), dp(18), dp(8), dp(18))
            })
            return
        }

        if (candidates.isEmpty()) {
            val noteText = if (lastSubSearchNotes.isNotEmpty()) {
                lastSubSearchNotes.joinToString("\n• ", prefix = "• ")
            } else {
                "لا توجد نتائج مطابقة حالياً."
            }
            subtitlePickerContainer.addView(TextView(this).apply {
                text = noteText
                setTextColor(Color.parseColor("#FCA5A5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(dp(10), dp(14), dp(10), dp(14))
            })
            return
        }

        for (sub in candidates) {
            val isSelected = pendingPickedSubtitle?.id == sub.id ||
                (pendingPickedSubtitle == null && activeSubtitleCandidate?.id == sub.id)
            val isLiveActive = selectedSubtitleId == sub.id

            val rowCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isFocusable = true
                isFocusableInTouchMode = true
                setPadding(dp(14), dp(10), dp(14), dp(10))
                val normalBg = GradientDrawable().apply {
                    setColor(if (isSelected) Color.parseColor("#182232") else Color.parseColor("#0F1520"))
                    cornerRadius = dp(9).toFloat()
                    setStroke(dp(1), Color.parseColor(if (isSelected) "#F5B942" else "#2B374B"))
                }
                val focusedBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#182232"))
                    cornerRadius = dp(9).toFloat()
                    setStroke(dp(3), Color.parseColor("#F5B942"))
                }
                background = normalBg
                setOnFocusChangeListener { _, hasFocus ->
                    background = if (hasFocus) focusedBg else normalBg
                }
                setOnClickListener {
                    if (pendingPickedSubtitle?.id == sub.id) {
                        closeSubtitlePickerOverlay()
                        activateExternalSubtitle(sub, silent = false)
                    } else {
                        pendingPickedSubtitle = sub
                        renderSubtitlePickerList()
                        btnPickerApply.requestFocus()
                    }
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            }

            val line1 = TextView(this).apply {
                val activeMark = if (isLiveActive) "✓ [مفعّلة] " else if (isSelected) "● " else ""
                text = "$activeMark${sub.displayReleaseTitle()}"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
            }

            val line2 = TextView(this).apply {
                text = sub.displayLangAndSource(appLang)
                setTextColor(Color.parseColor("#F5B942"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, dp(3), 0, 0)
            }

            rowCard.addView(line1)
            rowCard.addView(line2)
            subtitlePickerContainer.addView(rowCard)
        }
    }

    private fun openSubtitleStudio() {
        handler.removeCallbacks(hideTopOverlayRunnable)
        playerView.hideController()
        renderSubtitleStudioContent()
        subtitleStudioOverlay.visibility = View.VISIBLE
        subtitleStudioContainer.post {
            findFirstFocusable(subtitleStudioContainer)?.requestFocus()
        }
    }

    private fun closeSubtitleStudio() {
        subtitleStudioOverlay.visibility = View.GONE
        topOverlay.visibility = View.VISIBLE
        btnSubtitles.requestFocus()
        scheduleHideTopOverlay()
    }

    private fun findFirstFocusable(vg: ViewGroup): View? {
        for (i in 0 until vg.childCount) {
            val child = vg.getChildAt(i)
            if (child.isFocusable && child.visibility == View.VISIBLE) return child
            if (child is ViewGroup) {
                val found = findFirstFocusable(child)
                if (found != null) return found
            }
        }
        return null
    }

    private fun currentAppLang(): String {
        return getSharedPreferences("oemixy_ui_prefs", Context.MODE_PRIVATE)
            .getString("app_lang", "ar") ?: "ar"
    }

    private fun formatOffsetSec(offsetMs: Long): String {
        val sec = offsetMs / 1000.0
        return when {
            offsetMs > 0L -> String.format(java.util.Locale.US, "+%.1fs", sec)
            offsetMs < 0L -> String.format(java.util.Locale.US, "%.1fs", sec)
            else -> "0.0s"
        }
    }

    private fun refreshCurrentCueImmediately() {
        val exo = player ?: return
        if (selectedSubtitleId != null && activeExternalCues.isNotEmpty() && subtitleStyleConfig.enabled) {
            val lines = SubtitleManager.lookupCuesAt(activeExternalCues, exo.currentPosition, subtitleOffsetMs)
            customSubtitleOverlay.setTextLines(lines)
        }
    }

    private fun toggleSubtitleMuteQuickly() {
        val nextEnabled = !subtitleStyleConfig.enabled
        updateStyleConfig(subtitleStyleConfig.copy(enabled = nextEnabled))
        if (!nextEnabled) {
            handler.removeCallbacks(subtitleSyncRunnable)
            customSubtitleOverlay.clear()
            player?.let { exo ->
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
            updateSubButtonBadge()
            showSeekToast("تم كتم الترجمة")
        } else {
            val subToRestore = activeSubtitleCandidate
                ?: externalSubtitles.firstOrNull { it.id == selectedSubtitleId }
                ?: externalSubtitles.firstOrNull { it.langCode == subtitleStyleConfig.preferredLang }
                ?: externalSubtitles.firstOrNull()
            if (activeExternalCues.isNotEmpty() && selectedSubtitleId != null) {
                startSubtitleSyncLoopIfReady()
                refreshCurrentCueImmediately()
                updateSubButtonBadge()
                showSeekToast("تم إظهار الترجمة ✓")
            } else if (subToRestore != null) {
                activateExternalSubtitle(subToRestore, silent = false)
            } else {
                updateSubButtonBadge()
                openSubtitlePickerOverlay()
            }
        }
        if (subtitleStudioOverlay.visibility == View.VISIBLE) {
            renderSubtitleStudioContent()
        }
    }

    private fun renderSubtitleStudioContent() {
        subtitleStudioContainer.removeAllViews()

        fun addSectionTitle(title: String): TextView {
            val tv = TextView(this).apply {
                text = title
                setTextColor(Color.parseColor("#E2EBF5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(10), 0, dp(6))
            }
            subtitleStudioContainer.addView(tv)
            return tv
        }

        fun addButtonStrip(items: List<Triple<String, Boolean, () -> Unit>>) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(4))
            }
            val scrollH = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            for ((label, isActive, action) in items) {
                val b = createStudioOptionButton(label, isActive) {
                    action()
                    renderSubtitleStudioContent()
                }
                row.addView(b)
            }
            scrollH.addView(row)
            subtitleStudioContainer.addView(scrollH)
        }

        fun addSeekBarRow(
            maxVal: Int,
            currentProgress: Int,
            stepKey: Int,
            badgeProvider: (Int) -> String,
            onProgressChangedLive: (Int) -> Unit
        ) {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                val normalBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#111722"))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), Color.parseColor("#354357"))
                }
                val focusedBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#111722"))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(2), Color.parseColor("#F5B942"))
                }
                background = normalBg
                val badge = TextView(this@PlayerActivity).apply {
                    text = badgeProvider(currentProgress)
                    setTextColor(Color.parseColor("#F5B942"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    minWidth = dp(64)
                    gravity = Gravity.CENTER
                }
                val seek = SeekBar(this@PlayerActivity).apply {
                    max = maxVal
                    progress = currentProgress.coerceIn(0, maxVal)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    progressDrawable?.setTint(Color.parseColor("#F5B942"))
                    thumb?.setTint(Color.parseColor("#F5B942"))
                    setOnFocusChangeListener { _, hasFocus ->
                        this@apply.background = null
                        (parent as? View)?.background = if (hasFocus) focusedBg else normalBg
                    }
                    setOnKeyListener { _, keyCode, event ->
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            when (keyCode) {
                                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                    progress = (progress + stepKey).coerceIn(0, maxVal)
                                    badge.text = badgeProvider(progress)
                                    onProgressChangedLive(progress)
                                    return@setOnKeyListener true
                                }
                                KeyEvent.KEYCODE_DPAD_LEFT -> {
                                    progress = (progress - stepKey).coerceIn(0, maxVal)
                                    badge.text = badgeProvider(progress)
                                    onProgressChangedLive(progress)
                                    return@setOnKeyListener true
                                }
                            }
                        }
                        false
                    }
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            if (fromUser) {
                                badge.text = badgeProvider(p)
                                onProgressChangedLive(p)
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                addView(seek)
                addView(badge)
            }
            subtitleStudioContainer.addView(wrap)
        }

        // 0. Quick Download Subtitles + Quick Mute/Show Toggle
        val langName = SubtitleManager.shortLangName(subtitleStyleConfig.preferredLang, currentAppLang())
        addSectionTitle("0. تحميل الترجمة والتحكم السريع")
        val subIsOn = subtitleStyleConfig.enabled && (selectedSubtitleId != null || activeExternalCues.isNotEmpty())
        addButtonStrip(listOf(
            Triple("تحميل الترجمة ($langName) ⬇", false) {
                openSubtitlePickerOverlay()
            },
            Triple(if (subtitleStyleConfig.enabled) "كتم الترجمة ✕" else "إظهار الترجمة ✓", subIsOn) {
                toggleSubtitleMuteQuickly()
            },
            Triple("تفعيل الترجمة ✓", subtitleStyleConfig.enabled) {
                if (!subtitleStyleConfig.enabled) toggleSubtitleMuteQuickly()
            },
            Triple("إيقاف كامل", !subtitleStyleConfig.enabled && selectedSubtitleId == null) {
                updateStyleConfig(subtitleStyleConfig.copy(enabled = false))
                disableSubtitles()
            }
        ))

        // 1. Sync / Delay Offset (persisted per movie/episode)
        val offsetTitle = addSectionTitle("1. مزامنة وتأخير الترجمة (${formatOffsetSec(subtitleOffsetMs)})")
        val offsetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(4))
        }
        val offsetScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val offsetDeltas = listOf(
            -1000L to "-1.0s",
            -500L to "-0.5s",
            0L to "0.0s (افتراضي)",
            500L to "+0.5s",
            1000L to "+1.0s"
        )
        for ((delta, lbl) in offsetDeltas) {
            val isReset = delta == 0L
            offsetRow.addView(createStudioOptionButton(lbl, isReset && subtitleOffsetMs == 0L) {
                subtitleOffsetMs = if (isReset) 0L else (subtitleOffsetMs + delta).coerceIn(-60_000L, 60_000L)
                SubtitleManager.saveSubtitleOffset(this, mediaPrefsKey, subtitleOffsetMs)
                offsetTitle.text = "1. مزامنة وتأخير الترجمة (${formatOffsetSec(subtitleOffsetMs)})"
                refreshCurrentCueImmediately()
                showSeekToast("مزامنة الترجمة: ${formatOffsetSec(subtitleOffsetMs)}")
            })
        }
        offsetScroll.addView(offsetRow)
        subtitleStudioContainer.addView(offsetScroll)

        // 2. Active & Saved Subtitles list
        val statusSuffix = if (!isSubSearchComplete) " (جاري الفحص...)" else " (${externalSubtitles.size})"
        addSectionTitle("2. الترجمة المختارة والملفات المتوفرة$statusSuffix")
        val trackOptions = mutableListOf<Triple<String, Boolean, () -> Unit>>()
        val sortedSubs = externalSubtitles.sortedWith(
            compareBy<SubtitleCandidate> { if (it.id == selectedSubtitleId) 0 else 1 }
                .thenBy { if (it.langCode == subtitleStyleConfig.preferredLang) 0 else 1 }
        )
        for (sub in sortedSubs.take(12)) {
            val isActive = selectedSubtitleId == sub.id
            val shortRel = sub.displayReleaseTitle().take(28)
            trackOptions.add(Triple("${sub.langCode.uppercase()} • ${sub.providerDisplay} ($shortRel)", isActive) {
                activateExternalSubtitle(sub, silent = false)
            })
        }

        player?.currentTracks?.groups?.forEach { g ->
            if (g.type == C.TRACK_TYPE_TEXT || g.type == C.TRACK_TYPE_AUDIO) {
                for (i in 0 until g.length) {
                    if (!g.isTrackSupported(i)) continue
                    val fmt = g.getTrackFormat(i)
                    val prefix = if (g.type == C.TRACK_TYPE_AUDIO) "صوت" else "مدمجة"
                    val name = fmt.label ?: fmt.language ?: "مسار ${i + 1}"
                    val active = g.isTrackSelected(i) && selectedSubtitleId == null
                    trackOptions.add(Triple("$prefix: $name", active) {
                        val exo = player ?: return@Triple
                        if (g.type == C.TRACK_TYPE_TEXT) {
                            activeExternalCues = emptyList()
                            handler.removeCallbacks(subtitleSyncRunnable)
                            selectedSubtitleId = "embedded_${g.mediaTrackGroup.hashCode()}_$i"
                            selectedSubtitleLang = fmt.language ?: "und"
                            if (!subtitleStyleConfig.enabled) {
                                updateStyleConfig(subtitleStyleConfig.copy(enabled = true))
                            }
                        }
                        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(g.type, false)
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                            .build()
                        updateSubButtonBadge()
                        showSeekToast("تم التفعيل: $name")
                    })
                }
            }
        }
        if (trackOptions.isEmpty()) {
            trackOptions.add(Triple("ابحث عن ترجمة ($langName) ⬇", false) {
                openSubtitlePickerOverlay()
            })
        }
        addButtonStrip(trackOptions)

        // 3. Language & AI Translation
        addSectionTitle("3. لغة الترجمة والترجمة الذكية (.srt)")
        addButtonStrip(listOf(
            Triple("العربية (AR)", subtitleStyleConfig.preferredLang == "ar") {
                updateStyleConfig(subtitleStyleConfig.copy(preferredLang = "ar"))
                externalSubtitles.firstOrNull { it.langCode == "ar" }?.let { activateExternalSubtitle(it, silent = false) }
            },
            Triple("الفرنسية (FR)", subtitleStyleConfig.preferredLang == "fr") {
                updateStyleConfig(subtitleStyleConfig.copy(preferredLang = "fr"))
                externalSubtitles.firstOrNull { it.langCode == "fr" }?.let { activateExternalSubtitle(it, silent = false) }
            },
            Triple("الإنجليزية (EN)", subtitleStyleConfig.preferredLang == "en") {
                updateStyleConfig(subtitleStyleConfig.copy(preferredLang = "en"))
                externalSubtitles.firstOrNull { it.langCode == "en" }?.let { activateExternalSubtitle(it, silent = false) }
            },
            Triple("ترجمة AI إلى ${subtitleStyleConfig.preferredLang.uppercase()} ✨", false) {
                triggerAiSubtitleTranslation()
            }
        ))

        // 4. Font Size Long SeekBar (16sp - 64sp)
        addSectionTitle("4. حجم خط الترجمة (16sp — 64sp)")
        addSeekBarRow(
            maxVal = 48,
            currentProgress = (subtitleStyleConfig.sizeSp.toInt() - 16).coerceIn(0, 48),
            stepKey = 2,
            badgeProvider = { p -> "${16 + p} sp" },
            onProgressChangedLive = { p ->
                updateStyleConfig(subtitleStyleConfig.copy(sizeSp = (16 + p).toFloat()))
            }
        )

        // 5. Contour Thickness Long SeekBar (1% - 100%)
        addSectionTitle("5. سمك الخطوط العريضة (1% — 100%)")
        addButtonStrip(listOf(
            Triple("كونتور مفعّل ✓", subtitleStyleConfig.contourEnabled) {
                updateStyleConfig(subtitleStyleConfig.copy(contourEnabled = true))
            },
            Triple("كونتور معطّل ✕", !subtitleStyleConfig.contourEnabled) {
                updateStyleConfig(subtitleStyleConfig.copy(contourEnabled = false))
            }
        ))
        addSeekBarRow(
            maxVal = 99,
            currentProgress = (subtitleStyleConfig.contourPercent - 1).coerceIn(0, 99),
            stepKey = 5,
            badgeProvider = { p -> "${1 + p}%" },
            onProgressChangedLive = { p ->
                val pct = (1 + p).coerceIn(1, 100)
                updateStyleConfig(
                    subtitleStyleConfig.copy(
                        contourEnabled = true,
                        contourPercent = pct,
                        contourWidthDp = SubtitleStyleConfig.percentToContourDp(pct)
                    )
                )
            }
        )

        // 6. Eye-Friendly Font Colors
        addSectionTitle("6. لون خط الترجمة (ألوان مريحة للعين)")
        val textColors = listOf(
            "#FFFFFF" to "أبيض",
            "#F5B942" to "ذهبي ناعم",
            "#FDE047" to "أصفر دافئ",
            "#38BDF8" to "سماوي مريح",
            "#86EFAC" to "أخضر ناعم",
            "#C4B5FD" to "لافندر",
            "#FDA4AF" to "وردي هادئ",
            "#FDBA74" to "عنبر"
        )
        addButtonStrip(textColors.map { (hex, name) ->
            Triple(name, subtitleStyleConfig.textColor.equals(hex, true)) {
                updateStyleConfig(subtitleStyleConfig.copy(textColor = hex))
            }
        })

        // 7. Fonts (5 bundled Arabic fonts)
        addSectionTitle("7. نوع الخط (يدعم العربية)")
        val fonts = listOf(
            "cairo" to "Cairo",
            "tajawal" to "Tajawal",
            "noto_sans_arabic" to "Noto Sans Arabic",
            "amiri" to "Amiri",
            "readex_pro" to "Readex Pro"
        )
        addButtonStrip(fonts.map { (id, label) ->
            Triple(label, subtitleStyleConfig.fontId == id) {
                updateStyleConfig(subtitleStyleConfig.copy(fontId = id))
            }
        })

        // 8. Contour Color
        addSectionTitle("8. لون الخطوط العريضة")
        val contourColors = listOf(
            "#000000" to "أسود",
            "#1B263B" to "كحلي",
            "#7C1D26" to "عنابي",
            "#F5B942" to "ذهبي",
            "#FFFFFF" to "أبيض"
        )
        addButtonStrip(contourColors.map { (hex, name) ->
            Triple(name, subtitleStyleConfig.contourColor.equals(hex, true)) {
                updateStyleConfig(subtitleStyleConfig.copy(contourColor = hex))
            }
        })

        // 9. Background Toggle & 1% - 100% Opacity
        addSectionTitle("9. خلفية الترجمة والشفافية (${if (subtitleStyleConfig.bgEnabled) "${subtitleStyleConfig.bgOpacity}%" else "معطّلة"})")
        val bgControls = mutableListOf<Triple<String, Boolean, () -> Unit>>()
        bgControls.add(Triple("خلفية مفعّلة ✓", subtitleStyleConfig.bgEnabled) {
            updateStyleConfig(subtitleStyleConfig.copy(bgEnabled = true, bgMode = "black"))
        })
        bgControls.add(Triple("خلفية معطّلة ✕", !subtitleStyleConfig.bgEnabled) {
            updateStyleConfig(subtitleStyleConfig.copy(bgEnabled = false, bgMode = "transparent"))
        })
        listOf(15, 35, 55, 80, 100).forEach { pct ->
            bgControls.add(Triple("$pct%", subtitleStyleConfig.bgEnabled && subtitleStyleConfig.bgOpacity == pct) {
                updateStyleConfig(subtitleStyleConfig.copy(bgEnabled = true, bgOpacity = pct, bgMode = "black"))
            })
        }
        addButtonStrip(bgControls)

        // 10. Screen Vertical Position (1 = bottom -> 60 = upper screen)
        addSectionTitle("10. مكان الترجمة على الشاشة (${subtitleStyleConfig.verticalPos} / 60)")
        val posControls = mutableListOf<Triple<String, Boolean, () -> Unit>>()
        posControls.add(Triple("-5 أسفل", false) {
            val next = (subtitleStyleConfig.verticalPos - 5).coerceIn(1, 60)
            updateStyleConfig(subtitleStyleConfig.copy(verticalPos = next))
        })
        posControls.add(Triple("-1", false) {
            val next = (subtitleStyleConfig.verticalPos - 1).coerceIn(1, 60)
            updateStyleConfig(subtitleStyleConfig.copy(verticalPos = next))
        })
        posControls.add(Triple("+1", false) {
            val next = (subtitleStyleConfig.verticalPos + 1).coerceIn(1, 60)
            updateStyleConfig(subtitleStyleConfig.copy(verticalPos = next))
        })
        posControls.add(Triple("+5 أعلى", false) {
            val next = (subtitleStyleConfig.verticalPos + 5).coerceIn(1, 60)
            updateStyleConfig(subtitleStyleConfig.copy(verticalPos = next))
        })
        listOf(2, 8, 18, 35, 60).forEach { posVal ->
            posControls.add(Triple("$posVal", subtitleStyleConfig.verticalPos == posVal) {
                updateStyleConfig(subtitleStyleConfig.copy(verticalPos = posVal))
            })
        }
        addButtonStrip(posControls)
    }

    private fun createStudioOptionButton(label: String, isActive: Boolean, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = if (isActive) "✓ $label" else label
            isAllCaps = false
            setTextColor(if (isActive) Color.parseColor("#F5B942") else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            minHeight = dp(40)
            minimumHeight = dp(40)
            isFocusable = true
            isFocusableInTouchMode = true

            val normalBg = GradientDrawable().apply {
                setColor(if (isActive) Color.parseColor("#182232") else Color.parseColor("#111722"))
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), Color.parseColor(if (isActive) "#88F5B942" else "#354357"))
            }
            val focusedBg = GradientDrawable().apply {
                setColor(Color.parseColor("#182232"))
                cornerRadius = dp(7).toFloat()
                setStroke(dp(3), Color.parseColor("#F5B942"))
            }
            background = normalBg
            setOnFocusChangeListener { _, hasFocus ->
                background = if (hasFocus) focusedBg else normalBg
                setTextColor(if (hasFocus) Color.WHITE else if (isActive) Color.parseColor("#F5B942") else Color.WHITE)
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(8)
            }
        }
    }

    private fun updateStyleConfig(updated: SubtitleStyleConfig) {
        subtitleStyleConfig = updated
        SubtitleManager.saveStyleConfig(this, updated)
        customSubtitleOverlay.applyStyle(updated)
    }

    private fun startSubtitleSyncLoopIfReady() {
        handler.removeCallbacks(subtitleSyncRunnable)
        if (player != null && selectedSubtitleId != null && activeExternalCues.isNotEmpty() && subtitleStyleConfig.enabled) {
            handler.post(subtitleSyncRunnable)
        }
    }

    private fun disableSubtitles() {
        selectedSubtitleId = null
        selectedSubtitleLang = null
        activeSubtitleCandidate = null
        activeExternalCues = emptyList()
        SubtitleManager.saveRememberedSubtitle(this, mediaPrefsKey, null)
        handler.removeCallbacks(subtitleSyncRunnable)
        customSubtitleOverlay.clear()
        player?.let { exo ->
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }
        updateSubButtonBadge()
        showSeekToast("تم إيقاف الترجمة")
    }

    private fun activateExternalSubtitle(sub: SubtitleCandidate, silent: Boolean = false) {
        activeSubtitleCandidate = sub
        selectedSubtitleId = sub.id
        selectedSubtitleLang = sub.langCode
        if (!subtitleStyleConfig.enabled) {
            updateStyleConfig(subtitleStyleConfig.copy(enabled = true))
        }
        updateSubButtonBadge()
        if (!silent) showSeekToast("جاري تحميل ${sub.displayReleaseTitle()}...")

        lifecycleScope.launch {
            val uri = SubtitleManager.ensureLocalSrtFile(this@PlayerActivity, sub)
            if (uri == null) {
                if (!silent) showSeekToast("تعذر تحميل ملف SRT من ${sub.providerDisplay}")
                return@launch
            }
            sub.localUri = uri
            SubtitleManager.saveRememberedSubtitle(this@PlayerActivity, mediaPrefsKey, sub)

            val parsedCues = withContext(Dispatchers.IO) {
                uri.path?.let { SubtitleManager.parseCueFile(File(it)) }.orEmpty()
            }
            if (isFinishing || isDestroyed) return@launch
            val exo = player ?: return@launch

            if (parsedCues.isNotEmpty()) {
                activeExternalCues = parsedCues
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                startSubtitleSyncLoopIfReady()
                refreshCurrentCueImmediately()
                if (subtitleStudioOverlay.visibility == View.VISIBLE) {
                    renderSubtitleStudioContent()
                }
                if (!silent) showSeekToast("تم تطبيق: ${sub.displayReleaseTitle()} (${parsedCues.size} سطر)")
            } else {
                activeExternalCues = emptyList()
                val pos = exo.currentPosition
                startStream(currentUrl, currentHeaders, allowResume = false, customResumeMs = pos)
                if (!silent) showSeekToast("تم تطبيق: ${sub.displayReleaseTitle()}")
            }
        }
    }

    private fun triggerAiSubtitleTranslation() {
        val targetLang = subtitleStyleConfig.preferredLang
        val sourceCandidate = externalSubtitles.firstOrNull { it.langCode != targetLang && !it.isAiTranslated }
            ?: externalSubtitles.firstOrNull { !it.isAiTranslated }
        if (sourceCandidate == null) {
            showSeekToast("لا يوجد ملف SRT متاح للترجمة حالياً")
            return
        }

        showSeekToast("جاري تجهيز الترجمة الذكية...")
        lifecycleScope.launch {
            val srcUri = SubtitleManager.ensureLocalSrtFile(this@PlayerActivity, sourceCandidate)
            val srcFile = srcUri?.path?.let { File(it) }
            if (srcFile == null || !srcFile.exists()) {
                showSeekToast("تعذر قراءة ملف SRT المصدر للترجمة")
                return@launch
            }
            val subDir = File(cacheDir, "subtitles").apply { mkdirs() }
            val destFile = File(subDir, "sub_ai_${targetLang}_${srcFile.nameWithoutExtension}.srt")
            val appLang = currentAppLang()
            val result = SubtitleManager.aiTranslator.translateSrt(srcFile, targetLang, destFile, appLang)
            if (result.ok && result.translatedFile != null) {
                val aiCand = SubtitleCandidate(
                    id = "ai_${targetLang}_${System.currentTimeMillis()}",
                    provider = "ai",
                    providerDisplay = "AI",
                    langCode = targetLang,
                    label = "${SubtitleManager.langDisplayName(targetLang)} • AI",
                    remoteUrl = "",
                    localUri = Uri.fromFile(result.translatedFile),
                    isAiTranslated = true,
                    releaseName = "${sourceCandidate.displayReleaseTitle()} (AI)",
                    langDisplay = SubtitleManager.shortLangName(targetLang, appLang)
                )
                externalSubtitles.removeAll { it.isAiTranslated && it.langCode == targetLang }
                externalSubtitles.add(0, aiCand)
                if (!subtitleStyleConfig.enabled) {
                    updateStyleConfig(subtitleStyleConfig.copy(enabled = true))
                }
                activeSubtitleCandidate = aiCand
                selectedSubtitleId = aiCand.id
                selectedSubtitleLang = targetLang
                SubtitleManager.saveRememberedSubtitle(this@PlayerActivity, mediaPrefsKey, aiCand)
                updateSubButtonBadge()
                val parsedAiCues = withContext(Dispatchers.IO) {
                    SubtitleManager.parseCueFile(result.translatedFile)
                }
                if (parsedAiCues.isNotEmpty() && player != null) {
                    activeExternalCues = parsedAiCues
                    startSubtitleSyncLoopIfReady()
                    refreshCurrentCueImmediately()
                } else {
                    val pos = player?.currentPosition ?: 0L
                    startStream(currentUrl, currentHeaders, allowResume = false, customResumeMs = pos)
                }
                if (subtitleStudioOverlay.visibility == View.VISIBLE) renderSubtitleStudioContent()
            }
            showSeekToast(result.notice)
        }
    }

    private fun quickToggleLabel(): String {
        return if (subtitleStyleConfig.enabled) "ترجمة: مفعّلة ✓" else "ترجمة: مكتومة ✕"
    }

    private fun updateSubButtonBadge() {
        if (::btnQuickSubToggle.isInitialized) {
            btnQuickSubToggle.text = quickToggleLabel()
        }
        btnSubtitles.text = when {
            subtitleStyleConfig.enabled && selectedSubtitleLang != null ->
                "الترجمة: ${selectedSubtitleLang!!.uppercase()}"
            externalSubtitles.isNotEmpty() -> "الترجمة (${externalSubtitles.size})"
            else -> "الترجمة والإعدادات"
        }
    }

    private fun openInExternalPlayer() {
        val headersCopy = currentHeaders.toMap()
        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                resolvePlayableStream(currentUrl, headersCopy)
            }
            val ok = launchExternalPlayer(
                this@PlayerActivity,
                resolved.url,
                streamTitle.ifBlank { "OEMixy" },
                resolved.headers
            )
            if (!ok) {
                showSeekToast("لا يوجد قارئ فيديو خارجي مثبت (مثل VLC أو MX Player)")
            } else {
                player?.pause()
            }
        }
    }

    private fun createControlButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(11), dp(6), dp(11), dp(6))
            minHeight = dp(36)
            minimumHeight = dp(36)
            isFocusable = true
            isFocusableInTouchMode = true
            val normalBg = GradientDrawable().apply {
                setColor(Color.parseColor("#FF121720"))
                cornerRadius = dp(6).toFloat()
                setStroke(dp(1), Color.parseColor("#354357"))
            }
            val focusedBg = GradientDrawable().apply {
                setColor(Color.parseColor("#FF121720"))
                cornerRadius = dp(6).toFloat()
                setStroke(dp(3), Color.parseColor("#F5B942"))
            }
            background = normalBg
            setOnFocusChangeListener { _, hasFocus ->
                background = if (hasFocus) focusedBg else normalBg
                setTextColor(Color.WHITE)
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
                marginStart = dp(7)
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
            .readTimeout(25, TimeUnit.SECONDS)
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

    /**
     * Resolves download-server redirect chains and HTML landing pages to actual playable stream URLs
     * and detects MIME types (especially when download endpoints lack .mp4/.mkv extensions).
     */
    private fun resolvePlayableStream(rawUrl: String, headers: Map<String, String>): ResolvedStream {
        val lowerRaw = rawUrl.lowercase()
        if (lowerRaw.contains(".m3u8") || lowerRaw.contains("/master.txt")) {
            return ResolvedStream(rawUrl, MimeTypes.APPLICATION_M3U8, headers)
        }
        if (lowerRaw.contains(".mpd")) {
            return ResolvedStream(rawUrl, MimeTypes.APPLICATION_MPD, headers)
        }

        val client = buildOkHttpClient(headers)
        var candidateUrl = rawUrl
        val workingHeaders = headers.toMutableMap()

        for (hop in 0 until 2) {
            val req = Request.Builder()
                .url(candidateUrl)
                .header("Range", "bytes=0-65535")
                .build()
            val resolved = runCatching {
                client.newCall(req).execute().use { resp ->
                    val finalUrl = resp.request.url.toString()
                    val cType = (resp.header("Content-Type") ?: "").lowercase()
                    val cDisp = (resp.header("Content-Disposition") ?: "").lowercase()

                    if (cType.contains("text/html") || cType.contains("application/xhtml")) {
                        val html = resp.body?.string()?.take(250_000).orEmpty()
                        val extracted = extractMediaUrlFromHtml(html, finalUrl)
                        if (!extracted.isNullOrBlank() && extracted != finalUrl) {
                            workingHeaders["Referer"] = finalUrl
                            candidateUrl = extracted
                            return@use null
                        }
                    }

                    val mime = inferMimeType(finalUrl, cType, cDisp)
                    ResolvedStream(finalUrl, mime, workingHeaders)
                }
            }.getOrNull()

            if (resolved != null) return resolved
        }

        return ResolvedStream(candidateUrl, inferMimeType(candidateUrl, "", ""), workingHeaders)
    }

    private fun inferMimeType(url: String, contentType: String, contentDisp: String): String? {
        val combined = "${url.lowercase()} $contentType $contentDisp"
        return when {
            combined.contains(".m3u8") || combined.contains("mpegurl") -> MimeTypes.APPLICATION_M3U8
            combined.contains(".mpd") || combined.contains("dash+xml") -> MimeTypes.APPLICATION_MPD
            combined.contains(".mkv") || combined.contains("matroska") -> MimeTypes.VIDEO_MATROSKA
            combined.contains(".webm") || contentType.contains("video/webm") -> MimeTypes.VIDEO_WEBM
            combined.contains(".mp4") || contentType.contains("video/mp4") -> MimeTypes.VIDEO_MP4
            else -> null
        }
    }

    private fun extractMediaUrlFromHtml(html: String, baseUrl: String): String? {
        if (html.isBlank()) return null
        val cleaned = html.replace("\\/", "/")
        val patterns = listOf(
            Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<source[^>]+src=["']([^"']+\.(?:mp4|mkv|m3u8)[^"']*)["']""", RegexOption.IGNORE_CASE),
            Regex("""class=["'][^"']*download-link[^"']*["'][^>]*href=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""href=["']([^"']+\.(?:mp4|mkv|m3u8)(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE),
            Regex("""(?:file|src|url)\s*[:=]\s*["'](https?://[^"']+\.(?:mp4|mkv|m3u8)[^"']*)["']""", RegexOption.IGNORE_CASE),
            Regex("""https?://[^"'<>\s]+\.(?:mp4|mkv|m3u8)(?:\?[^"'<>\s]*)?""", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val raw = p.find(cleaned)?.groupValues?.lastOrNull { it.isNotBlank() }?.trim() ?: continue
            if (raw.contains("trailer", true) || raw.contains("logo", true)) continue
            val abs = runCatching { URL(URL(baseUrl), raw).toString() }.getOrDefault(raw)
            if (abs.startsWith("http")) return abs
        }
        return null
    }

    private fun startStream(
        url: String,
        headers: Map<String, String>,
        allowResume: Boolean,
        customResumeMs: Long?
    ) {
        releasePlayer()
        currentUrl = url
        currentHeaders = headers.toMutableMap()
        activeVideoResolution = ""
        errorOverlay.visibility = View.GONE
        loadingSpinner.visibility = View.VISIBLE
        streamInfoText.text = detectStreamBadge(url)
        btnQuality.text = qualityPresetButtonLabel()

        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                resolvePlayableStream(url, headers)
            }
            if (isFinishing || isDestroyed) return@launch
            prepareExoPlayer(resolved, allowResume, customResumeMs)
        }
    }

    private fun prepareExoPlayer(
        resolved: ResolvedStream,
        allowResume: Boolean,
        customResumeMs: Long?
    ) {
        val playUrl = resolved.url
        val playHeaders = resolved.headers
        currentUrl = playUrl
        currentHeaders = playHeaders.toMutableMap()
        streamInfoText.text = detectStreamBadge(playUrl)

        val client = buildOkHttpClient(playHeaders)
        val okHttpFactory = OkHttpDataSource.Factory(client)
        val dataSourceFactory = DefaultDataSource.Factory(this, okHttpFactory)
        val extractorsFactory = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)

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
                if (playbackState == Player.STATE_READY) {
                    startSubtitleSyncLoopIfReady()
                }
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

            override fun onCues(cueGroup: CueGroup) {
                if (activeExternalCues.isNotEmpty() && subtitleStyleConfig.enabled) {
                    return
                }
                if (subtitleStyleConfig.enabled && (selectedSubtitleLang != null || selectedSubtitleId != null)) {
                    customSubtitleOverlay.setCues(cueGroup.cues)
                } else {
                    customSubtitleOverlay.clear()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                loadingSpinner.visibility = View.GONE
                val msg = "تعذر تشغيل السيرفر الحالي\n${error.errorCodeName}\nيمكنك تجربة السيرفر التالي أو التشغيل بقارئ خارجي"
                errorText.text = msg
                errorOverlay.visibility = View.VISIBLE
                btnRetry.requestFocus()
            }
        })

        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(playUrl))
        if (!resolved.mimeType.isNullOrBlank()) {
            mediaItemBuilder.setMimeType(resolved.mimeType)
        }

        // Attach external SRT/VTT subtitles when no parsed cue array is active
        val subConfigs = if (activeExternalCues.isEmpty()) {
            externalSubtitles.mapNotNull { sub ->
                val subUri = sub.localUri ?: return@mapNotNull null
                val headText = runCatching {
                    subUri.path?.let { File(it).bufferedReader().use { br -> br.readLine().orEmpty() } }.orEmpty()
                }.getOrDefault("")
                val isVtt = subUri.toString().lowercase().contains(".vtt") || headText.startsWith("WEBVTT", true)
                val mime = if (isVtt) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                val isChosen = selectedSubtitleId == sub.id
                MediaItem.SubtitleConfiguration.Builder(subUri)
                    .setMimeType(mime)
                    .setLanguage(sub.langCode)
                    .setLabel(sub.label)
                    .setSelectionFlags(if (isChosen) (C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED) else 0)
                    .build()
            }
        } else {
            emptyList()
        }
        if (subConfigs.isNotEmpty()) {
            mediaItemBuilder.setSubtitleConfigurations(subConfigs)
        }

        val trackParams = exo.trackSelectionParameters.buildUpon()
        applyQualityPresetToBuilder(trackParams, preferredQualityPreset)
        if (activeExternalCues.isEmpty() && selectedSubtitleLang != null && selectedSubtitleId != null && subtitleStyleConfig.enabled) {
            trackParams.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            trackParams.setPreferredTextLanguage(selectedSubtitleLang)
        } else {
            trackParams.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            if (activeExternalCues.isEmpty()) customSubtitleOverlay.clear()
        }
        exo.trackSelectionParameters = trackParams.build()
        btnQuality.text = qualityPresetButtonLabel()

        if (customResumeMs != null && customResumeMs > 0L) {
            exo.seekTo(customResumeMs)
        } else if (allowResume) {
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
        playerView.subtitleView?.visibility = View.GONE
        playerView.resizeMode = currentResizeMode
        startSubtitleSyncLoopIfReady()
        scheduleHideTopOverlay()
    }

    private fun fetchMultiLangSubtitlesAsync() {
        lifecycleScope.launch {
            val targetLang = subtitleStyleConfig.preferredLang
            val res = SubtitleManager.searchSubtitlesForPlayer(
                context = this@PlayerActivity,
                mediaTitle = mediaTitle,
                streamTitle = streamTitle,
                targetLang = targetLang,
                appLang = currentAppLang()
            )
            lastSubSearchNotes = res.providerNotes
            for (sub in res.candidates) {
                if (externalSubtitles.none { it.provider == sub.provider && it.langCode == sub.langCode && it.remoteUrl == sub.remoteUrl }) {
                    externalSubtitles.add(sub)
                }
            }
            isSubSearchComplete = true
            if (subtitleStyleConfig.enabled && selectedSubtitleId == null && externalSubtitles.isNotEmpty()) {
                val match = externalSubtitles.firstOrNull { it.langCode == targetLang }
                    ?: externalSubtitles.firstOrNull()
                if (match != null) {
                    activateExternalSubtitle(match, silent = true)
                }
            }
            updateSubButtonBadge()
            if (subtitleStudioOverlay.visibility == View.VISIBLE) {
                renderSubtitleStudioContent()
            }
            if (subtitlePickerOverlay.visibility == View.VISIBLE) {
                renderSubtitlePickerList()
            }
        }
    }

    private fun qualityPresetButtonLabel(): String {
        val base = when (preferredQualityPreset) {
            "4k" -> "4K"
            "fhd" -> "FHD"
            "hd" -> "HD"
            "sd" -> "SD"
            else -> "تلقائي"
        }
        return if (activeVideoResolution.isNotBlank()) "الجودة: $base ($activeVideoResolution)" else "الجودة: $base"
    }

    private fun applyQualityPresetToBuilder(
        builder: androidx.media3.common.TrackSelectionParameters.Builder,
        preset: String
    ) {
        builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        when (preset) {
            "4k" -> builder.setMaxVideoSize(3840, 2160)
            "fhd" -> builder.setMaxVideoSize(1920, 1080)
            "hd" -> builder.setMaxVideoSize(1280, 720)
            "sd" -> builder.setMaxVideoSize(854, 480)
            else -> builder.clearVideoSizeConstraints()
        }
    }

    private fun extractServerHeight(srv: StreamServer): Int? {
        val combined = "${srv.quality} ${srv.label}".lowercase()
        return when {
            combined.contains("4k") || combined.contains("2160") -> 2160
            combined.contains("1080") || combined.contains("fhd") -> 1080
            combined.contains("720") || combined.contains("hd") -> 720
            combined.contains("480") || combined.contains("360") || combined.contains("sd") -> 480
            else -> null
        }
    }

    private fun findBestMatchingServerForPreset(preset: String): Int? {
        if (serversList.size <= 1 || preset == "auto") return null
        val targetH = when (preset) {
            "4k" -> 2160
            "fhd" -> 1080
            "hd" -> 720
            "sd" -> 480
            else -> return null
        }
        var exactIdx: Int? = null
        var fallbackIdx: Int? = null
        var bestDiff = Int.MAX_VALUE
        serversList.forEachIndexed { idx, srv ->
            val h = extractServerHeight(srv) ?: return@forEachIndexed
            if (h == targetH) {
                if (exactIdx == null) exactIdx = idx
            } else if (h <= targetH) {
                val diff = targetH - h
                if (diff < bestDiff) {
                    bestDiff = diff
                    fallbackIdx = idx
                }
            }
        }
        return exactIdx ?: fallbackIdx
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
        if (::btnQuality.isInitialized) {
            btnQuality.text = qualityPresetButtonLabel()
        }
    }

    private fun showQualityDialog() {
        val exo = player ?: return
        val groups = exo.currentTracks.groups
        data class QualityOption(
            val label: String,
            val presetKey: String?,
            val height: Int,
            val group: TrackGroup?,
            val trackIndex: Int,
            val serverIndex: Int? = null
        )

        val videoTracks = mutableListOf<Triple<Int, TrackGroup, Int>>()
        val seenKeys = mutableSetOf<String>()
        for (g in groups) {
            if (g.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val fmt = g.getTrackFormat(i)
                val h = fmt.height
                val w = fmt.width
                if (h <= 0) continue
                val key = "${w}x$h"
                if (seenKeys.add(key)) {
                    videoTracks.add(Triple(h, g.mediaTrackGroup, i))
                }
            }
        }

        val options = mutableListOf<QualityOption>()
        val activeTag = if (activeVideoResolution.isNotBlank()) " — الحالي: $activeVideoResolution" else ""
        options.add(QualityOption("تلقائي Auto (أفضل جودة متاحة)$activeTag", "auto", Int.MAX_VALUE, null, -1))
        options.add(QualityOption("4K (2160p كحد أقصى)", "4k", 2160, null, -1))
        options.add(QualityOption("Full HD (1080p كحد أقصى)", "fhd", 1080, null, -1))
        options.add(QualityOption("HD (720p كحد أقصى)", "hd", 720, null, -1))
        options.add(QualityOption("SD (480p كحد أقصى)", "sd", 480, null, -1))

        val sortedTracks = videoTracks.sortedByDescending { it.first }
        for ((h, tg, idx) in sortedTracks) {
            val fmt = tg.getFormat(idx)
            val bitrateKbps = if (fmt.bitrate > 0) " (${fmt.bitrate / 1000} kbps)" else ""
            options.add(QualityOption("مسار مباشر: ${h}p$bitrateKbps", null, h, tg, idx))
        }

        // Also offer server-level alternate resolution sources when present
        val seenServerIdx = mutableSetOf<Int>()
        serversList.forEachIndexed { idx, srv ->
            val h = extractServerHeight(srv)
            if (h != null && idx != currentServerIndex && seenServerIdx.add(idx)) {
                options.add(QualityOption("سيرفر بديل (${h}p): ${srv.label}", null, h, null, -1, idx))
            }
        }

        val labels = options.map { opt ->
            val mark = if (opt.presetKey != null && opt.presetKey == preferredQualityPreset) " ✓" else ""
            "${opt.label}$mark"
        }.toTypedArray()

        val hasMultiTrackOrServer = videoTracks.size > 1 || seenServerIdx.isNotEmpty()

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("جودة الفيديو ($activeVideoResolution)")
            .setItems(labels) { _, which ->
                val chosen = options[which]
                if (chosen.serverIndex != null) {
                    val srv = serversList[chosen.serverIndex]
                    val resumeMs = exo.currentPosition
                    currentServerIndex = chosen.serverIndex
                    val mergedHeaders = if (srv.headers.isNotEmpty()) srv.headers else currentHeaders
                    startStream(srv.url, mergedHeaders, allowResume = false, customResumeMs = resumeMs)
                    showSeekToast("التبديل إلى ${srv.label}")
                    return@setItems
                }

                if (chosen.presetKey != null) {
                    preferredQualityPreset = chosen.presetKey
                    getSharedPreferences("oemixy_ui_prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putString("player_video_quality", preferredQualityPreset)
                        .apply()

                    // If stream isn't adaptive multi-track and another server matches that resolution, offer instant switch
                    if (videoTracks.size <= 1) {
                        val altIdx = findBestMatchingServerForPreset(preferredQualityPreset)
                        if (altIdx != null && altIdx != currentServerIndex) {
                            val altSrv = serversList[altIdx]
                            val resumeMs = exo.currentPosition
                            currentServerIndex = altIdx
                            val mergedHeaders = if (altSrv.headers.isNotEmpty()) altSrv.headers else currentHeaders
                            startStream(altSrv.url, mergedHeaders, allowResume = false, customResumeMs = resumeMs)
                            showSeekToast("جودة ${chosen.label} عبر ${altSrv.label}")
                            return@setItems
                        }
                    }

                    val builder = exo.trackSelectionParameters.buildUpon()
                    applyQualityPresetToBuilder(builder, preferredQualityPreset)
                    exo.trackSelectionParameters = builder.build()
                    btnQuality.text = qualityPresetButtonLabel()

                    if (!hasMultiTrackOrServer && preferredQualityPreset != "auto") {
                        val curRes = activeVideoResolution.ifBlank { "ثابتة" }
                        showSeekToast("تنبيه: هذا البث بجودة ثابتة واحدة ($curRes) بدون مسارات متعددة")
                    } else {
                        showSeekToast("تم ضبط الجودة: ${chosen.label}")
                    }
                } else if (chosen.group != null) {
                    val builder = exo.trackSelectionParameters.buildUpon()
                        .clearVideoSizeConstraints()
                        .setOverrideForType(TrackSelectionOverride(chosen.group, chosen.trackIndex))
                    exo.trackSelectionParameters = builder.build()
                    btnQuality.text = "الجودة: ${chosen.height}p"
                    showSeekToast("تم اختيار المسار: ${chosen.height}p")
                }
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
                startStream(chosen.url, mergedHeaders, allowResume = false, customResumeMs = null)
                showSeekToast("السيرفر: ${chosen.label}")
            }
            .show()
    }

    private fun switchToNextServer() {
        if (serversList.size <= 1) return
        currentServerIndex = (currentServerIndex + 1) % serversList.size
        val next = serversList[currentServerIndex]
        val mergedHeaders = if (next.headers.isNotEmpty()) next.headers else currentHeaders
        startStream(next.url, mergedHeaders, allowResume = false, customResumeMs = null)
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
        handler.postDelayed(hideToastRunnable, 2200L)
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
        if (subtitlePickerOverlay.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                closeSubtitlePickerOverlay()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        if (subtitleStudioOverlay.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                closeSubtitleStudio()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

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
                    btnSubtitles.requestFocus()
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
        if (subtitlePickerOverlay.visibility == View.VISIBLE) {
            closeSubtitlePickerOverlay()
            return
        }
        if (subtitleStudioOverlay.visibility == View.VISIBLE) {
            closeSubtitleStudio()
            return
        }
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
        if (::customSubtitleOverlay.isInitialized) customSubtitleOverlay.clear()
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
