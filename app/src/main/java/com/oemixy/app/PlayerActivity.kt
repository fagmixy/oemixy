package com.oemixy.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
        private const val PREFS_UI = "oemixy_ui_prefs"
        private const val PREFS_RESUME = "oemixy_playback_resume"

        private const val KEY_APP_LANG = "app_lang"
        private const val KEY_PLAYER_QUALITY = "player_video_quality"
        private const val KEY_PLAYER_FONT_SCALE = "player_ui_font_scale"
        private const val KEY_PLAYER_SPACING = "player_ui_spacing_scale"
        private const val KEY_PLAYER_TEXT_COLOR = "player_ui_text_color"
        private const val KEY_PLAYER_ACCENT_COLOR = "player_ui_accent_color"
        private const val KEY_PLAYER_BORDER_COLOR = "player_ui_border_color"
        private const val KEY_PLAYER_BG_ALPHA = "player_ui_bg_alpha"
        private const val KEY_PLAYER_CLOCK_MODE = "player_clock_mode"
        private const val KEY_PLAYER_MOVIE_TIME_MODE = "player_movie_time_mode"

        const val VISIBILITY_ALWAYS = "always"
        const val VISIBILITY_CONTROLS = "controls"
        const val VISIBILITY_HIDDEN = "hidden"

        fun launchExternalPlayer(
            context: Context,
            url: String,
            title: String,
            headers: Map<String, String>
        ): Boolean {
            val cleanUrl = url.trim()
            if (cleanUrl.isBlank()) return false
            val parsedUri = runCatching { Uri.parse(cleanUrl) }.getOrNull() ?: return false
            val scheme = parsedUri.scheme?.lowercase(Locale.US).orEmpty()
            if (scheme !in setOf("http", "https", "rtsp", "rtmp", "content", "file")) {
                return false
            }

            val lower = cleanUrl.lowercase(Locale.US)
            val mime = when {
                lower.contains(".m3u8") || lower.contains("/master.txt") -> "application/x-mpegURL"
                lower.contains(".mpd") -> "application/dash+xml"
                lower.contains(".mkv") -> "video/x-matroska"
                lower.contains(".webm") -> "video/webm"
                lower.contains(".mp4") -> "video/mp4"
                else -> "video/*"
            }

            val ua = headers["User-Agent"]?.takeIf { it.isNotBlank() }
                ?: headers["user-agent"]?.takeIf { it.isNotBlank() }
                ?: DEFAULT_UA
            val ref = headers["Referer"]?.takeIf { it.isNotBlank() }
                ?: headers["referer"]?.takeIf { it.isNotBlank() }
                ?: ""

            val headerArray = buildList {
                add("User-Agent"); add(ua)
                if (ref.isNotBlank()) {
                    add("Referer"); add(ref)
                }
                for ((k, v) in headers) {
                    val key = k.trim()
                    val valClean = v.trim()
                    if (key.isNotBlank() &&
                        valClean.isNotBlank() &&
                        !key.equals("User-Agent", true) &&
                        !key.equals("Referer", true)
                    ) {
                        add(key); add(valClean)
                    }
                }
            }.toTypedArray()

            val headerBundle = Bundle().apply {
                putString("User-Agent", ua)
                if (ref.isNotBlank()) putString("Referer", ref)
                for ((k, v) in headers) {
                    val key = k.trim()
                    val valClean = v.trim()
                    if (key.isNotBlank() &&
                        valClean.isNotBlank() &&
                        !key.equals("User-Agent", true) &&
                        !key.equals("Referer", true)
                    ) {
                        putString(key, valClean)
                    }
                }
            }

            val safeTitle = title.ifBlank { "OEMixy Video" }
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(parsedUri, mime)
                putExtra("title", safeTitle)
                putExtra("headers", headerArray)
                putExtra("android.media.intent.extra.HTTP_HEADERS", headerBundle)
                putExtra("return_result", false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val appLang = runCatching {
                context.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                    .getString(KEY_APP_LANG, "ar") ?: "ar"
            }.getOrDefault("ar")
            val chooserLabel = when (appLang) {
                "fr" -> "Ouvrir avec un lecteur externe (VLC / MX Player)"
                "en" -> "Open with external player (VLC / MX Player)"
                else -> "تشغيل بواسطة قارئ خارجي (VLC / MX Player)"
            }

            return try {
                val pm = context.packageManager
                if (viewIntent.resolveActivity(pm) == null) {
                    return false
                }
                val chooser = Intent.createChooser(viewIntent, chooserLabel).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            } catch (_: Throwable) {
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

    data class PlayerAppearanceConfig(
        val fontScale: Float = 1.15f,
        val spacingScale: Float = 1.08f,
        val textColor: String = "#FFFFFF",
        val accentColor: String = "#22D3EE",
        val borderColor: String = "#F5B942",
        val bgOpacityPct: Int = 86,
        val clockMode: String = VISIBILITY_ALWAYS,
        val movieTimeMode: String = VISIBILITY_ALWAYS
    )

    data class ModalOptionItem(
        val title: String,
        val subtitle: String = "",
        val selected: Boolean = false,
        val onSelect: () -> Unit
    )

    private object PlayerStrings {
        fun lang(ctx: Context): String {
            return ctx.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .getString(KEY_APP_LANG, "ar") ?: "ar"
        }

        fun tr(lang: String, ar: String, fr: String, en: String): String = when (lang) {
            "fr" -> fr
            "en" -> en
            else -> ar
        }

        fun qualityShort(lang: String, preset: String): String = when (preset) {
            "4k" -> "4K"
            "fhd" -> "FHD"
            "hd" -> "HD"
            "sd" -> "SD"
            else -> tr(lang, "تلقائي", "Auto", "Auto")
        }

        fun aspectLabel(lang: String, mode: Int): String = when (mode) {
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> tr(lang, "ملء الشاشة", "Remplir", "Fill")
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> tr(lang, "تكبير", "Zoom", "Zoom")
            else -> tr(lang, "ملائم", "Ajusté", "Fit")
        }

        fun visibilityLabel(lang: String, mode: String): String = when (mode) {
            VISIBILITY_ALWAYS -> tr(lang, "دائماً على الشاشة", "Toujours visible", "Always on screen")
            VISIBILITY_CONTROLS -> tr(lang, "مع الطابلو فقط", "Avec les contrôles", "With controls only")
            else -> tr(lang, "مخفي", "Masqué", "Hidden")
        }
    }

    private var player: ExoPlayer? = null
    private lateinit var rootLayout: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var customSubtitleOverlay: CustomSubtitleOverlayView
    private lateinit var loadingSpinner: ProgressBar

    // Floating Always-On / Controls-Synced HUD (Clock + Movie Time)
    private lateinit var hudOverlay: LinearLayout
    private lateinit var hudClockText: TextView
    private lateinit var hudDividerText: TextView
    private lateinit var hudMovieTimeText: TextView

    // MX-Player-like Top Bar
    private lateinit var topOverlay: LinearLayout
    private lateinit var btnBackTop: Button
    private lateinit var titleText: TextView
    private lateinit var streamInfoText: TextView
    private lateinit var topClockText: TextView
    private lateinit var btnQuality: Button
    private lateinit var btnServers: Button
    private lateinit var btnQuickSubToggle: Button
    private lateinit var btnSubtitles: Button
    private lateinit var btnSpeed: Button
    private lateinit var btnPlayerSettings: Button
    private lateinit var btnExternal: Button

    // MX-Player-like Bottom Controller Bar
    private lateinit var bottomOverlay: LinearLayout
    private lateinit var elapsedTimeText: TextView
    private lateinit var totalTimeText: TextView
    private lateinit var playerSeekBar: SeekBar
    private lateinit var btnRewind10: Button
    private lateinit var btnPrevServer: Button
    private lateinit var btnPlayPause: Button
    private lateinit var btnNextServer: Button
    private lateinit var btnForward10: Button
    private lateinit var btnAspect: Button

    // Dark/Translucent Overlays (Zero white interiors)
    private lateinit var subtitleStudioOverlay: FrameLayout
    private lateinit var subtitleStudioCard: LinearLayout
    private lateinit var subtitleStudioTitle: TextView
    private lateinit var btnSubtitleStudioClose: Button
    private lateinit var subtitleStudioContainer: LinearLayout

    private lateinit var subtitlePickerOverlay: FrameLayout
    private lateinit var subtitlePickerCard: LinearLayout
    private lateinit var subtitlePickerTitle: TextView
    private lateinit var subtitlePickerContainer: LinearLayout
    private lateinit var subtitlePickerStatus: TextView
    private lateinit var btnPickerApply: Button
    private lateinit var btnPickerCancel: Button

    private lateinit var playerSettingsOverlay: FrameLayout
    private lateinit var playerSettingsCard: LinearLayout
    private lateinit var playerSettingsTitle: TextView
    private lateinit var btnPlayerSettingsClose: Button
    private lateinit var playerSettingsContainer: LinearLayout

    private lateinit var optionListOverlay: FrameLayout
    private lateinit var optionListCard: LinearLayout
    private lateinit var optionListTitle: TextView
    private lateinit var optionListSubtitle: TextView
    private lateinit var optionListContainer: LinearLayout
    private lateinit var btnOptionListClose: Button

    private lateinit var seekToast: TextView
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorCard: LinearLayout
    private lateinit var errorTitleText: TextView
    private lateinit var errorText: TextView
    private lateinit var btnRetry: Button
    private lateinit var btnNextServerError: Button
    private lateinit var btnErrorExternal: Button
    private lateinit var btnErrorBack: Button

    private var streamTitle: String = ""
    private var mediaTitle: String = ""
    private var mediaPrefsKey: String = ""
    private var currentUrl: String = ""
    private var initialHeaders: MutableMap<String, String> = mutableMapOf()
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

    private var playerAppearance = PlayerAppearanceConfig()
    private var preferredQualityPreset: String = "auto"
    private var currentServerIndex = 0
    private var currentResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private var currentSpeed = 1.0f
    private var activeVideoResolution = ""

    private var controlsVisible = true
    private var isUserScrubbing = false
    private var isResumingFromStop = false
    private var returnedFromExternalPlayer = false
    private var savedPosBeforeLifecycleStop = 0L
    private var lastFocusedBeforeModal: View? = null

    private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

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

    private val playerProgressHudRunnable = object : Runnable {
        override fun run() {
            updateClockAndProgressViews()
            handler.postDelayed(this, 500L)
        }
    }

    private val hideControlsRunnable = Runnable {
        val exo = player
        if (!isAnyModalOpen() && errorOverlay.visibility != View.VISIBLE && !isUserScrubbing) {
            if (exo == null || exo.isPlaying) {
                setControlsVisible(false)
            }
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
        playerAppearance = loadAppearanceConfig()
        preferredQualityPreset = getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
            .getString(KEY_PLAYER_QUALITY, "auto") ?: "auto"

        currentUrl = intent.getStringExtra(EXTRA_STREAM_URL).orEmpty().trim()
        streamTitle = intent.getStringExtra(EXTRA_STREAM_TITLE).orEmpty().trim()
        mediaTitle = intent.getStringExtra(EXTRA_MEDIA_TITLE).orEmpty().trim()
            .ifBlank { streamTitle.substringBefore(" (").substringBefore(" - ").trim() }
        mediaPrefsKey = SubtitleManager.mediaPrefsKey(mediaTitle, streamTitle)
        subtitleOffsetMs = SubtitleManager.getSubtitleOffset(this, mediaPrefsKey)

        initialHeaders = parseHeadersJson(intent.getStringExtra(EXTRA_STREAM_HEADERS).orEmpty())
        currentHeaders = initialHeaders.toMutableMap()
        parseServersList(intent.getStringExtra(EXTRA_SERVERS_JSON).orEmpty())
        parseProvidedSubtitles(intent.getStringExtra(EXTRA_SUBTITLES_JSON).orEmpty())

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
        applyAppearanceAndLocalization()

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
        val lang = currentAppLang()
        if (raw.isNotBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url", "").trim()
                    if (url.isBlank()) continue
                    val defaultSrv = PlayerStrings.tr(lang, "سيرفر ${i + 1}", "Serveur ${i + 1}", "Server ${i + 1}")
                    val label = obj.optString("server", obj.optString("name", defaultSrv)).trim()
                        .ifBlank { defaultSrv }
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
        val lang = currentAppLang()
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
                            providerDisplay = PlayerStrings.tr(lang, "المصدر", "Source", "Source"),
                            langCode = code,
                            label = label,
                            remoteUrl = url
                        )
                    )
                }
            }
        }
    }

    private fun loadAppearanceConfig(): PlayerAppearanceConfig {
        val prefs = getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
        return PlayerAppearanceConfig(
            fontScale = prefs.getFloat(KEY_PLAYER_FONT_SCALE, 1.15f).coerceIn(0.90f, 1.45f),
            spacingScale = prefs.getFloat(KEY_PLAYER_SPACING, 1.08f).coerceIn(0.90f, 1.35f),
            textColor = prefs.getString(KEY_PLAYER_TEXT_COLOR, "#FFFFFF") ?: "#FFFFFF",
            accentColor = prefs.getString(KEY_PLAYER_ACCENT_COLOR, "#22D3EE") ?: "#22D3EE",
            borderColor = prefs.getString(KEY_PLAYER_BORDER_COLOR, "#F5B942") ?: "#F5B942",
            bgOpacityPct = prefs.getInt(KEY_PLAYER_BG_ALPHA, 86).coerceIn(35, 96),
            clockMode = prefs.getString(KEY_PLAYER_CLOCK_MODE, VISIBILITY_ALWAYS) ?: VISIBILITY_ALWAYS,
            movieTimeMode = prefs.getString(KEY_PLAYER_MOVIE_TIME_MODE, VISIBILITY_ALWAYS) ?: VISIBILITY_ALWAYS
        )
    }

    private fun saveAppearanceConfig(updated: PlayerAppearanceConfig) {
        playerAppearance = updated
        getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_PLAYER_FONT_SCALE, updated.fontScale)
            .putFloat(KEY_PLAYER_SPACING, updated.spacingScale)
            .putString(KEY_PLAYER_TEXT_COLOR, updated.textColor)
            .putString(KEY_PLAYER_ACCENT_COLOR, updated.accentColor)
            .putString(KEY_PLAYER_BORDER_COLOR, updated.borderColor)
            .putInt(KEY_PLAYER_BG_ALPHA, updated.bgOpacityPct)
            .putString(KEY_PLAYER_CLOCK_MODE, updated.clockMode)
            .putString(KEY_PLAYER_MOVIE_TIME_MODE, updated.movieTimeMode)
            .apply()
        applyAppearanceAndLocalization()
    }

    private fun safeColor(hex: String, fallback: Int): Int {
        return runCatching { Color.parseColor(hex) }.getOrDefault(fallback)
    }

    private fun panelBgColorInt(extraAlphaBoost: Int = 0): Int {
        val pct = (playerAppearance.bgOpacityPct + extraAlphaBoost).coerceIn(35, 98)
        val alpha = ((pct / 100f) * 255f).toInt().coerceIn(80, 250)
        return Color.argb(alpha, 9, 13, 21)
    }

    private fun buildUi() {
        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        playerView = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            useController = false
            controllerAutoShow = false
            resizeMode = currentResizeMode
            subtitleView?.visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (!isAnyModalOpen() && errorOverlay.visibility != View.VISIBLE) {
                    toggleControlsVisibility()
                }
            }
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
            layoutParams = FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER)
        }

        // Persistent Mini HUD (Clock + Movie Time)
        hudOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(14)
                marginEnd = dp(18)
            }
        }

        hudClockText = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setShadowLayer(4f, 0f, 2f, Color.BLACK)
        }
        hudDividerText = TextView(this).apply {
            text = "  •  "
            typeface = Typeface.DEFAULT_BOLD
        }
        hudMovieTimeText = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setShadowLayer(4f, 0f, 2f, Color.BLACK)
        }
        hudOverlay.addView(hudClockText)
        hudOverlay.addView(hudDividerText)
        hudOverlay.addView(hudMovieTimeText)

        // Top Bar (MX Player style: Left Back + Full Title + Active Source/Server + Clock, Right Action Controls)
        topOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(18), dp(12), dp(18), dp(10))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
            visibility = View.VISIBLE
        }

        val topHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        btnBackTop = createControlButton("←") {
            saveResumePosition()
            releasePlayer()
            finish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
        }

        val titleStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        titleText = TextView(this).apply {
            text = streamTitle.ifBlank { "OEMixy Player" }
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        streamInfoText = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        titleStack.addView(titleText)
        titleStack.addView(streamInfoText)

        topClockText = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setPadding(dp(12), dp(4), dp(6), dp(4))
        }

        topHeaderRow.addView(btnBackTop)
        topHeaderRow.addView(titleStack)
        topHeaderRow.addView(topClockText)

        val buttonsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val buttonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        btnQuality = createControlButton("") { showQualityDialog() }
        btnServers = createControlButton("") { showServersDialog() }
        btnQuickSubToggle = createControlButton("") { toggleSubtitleMuteQuickly() }
        btnSubtitles = createControlButton("") { openSubtitleStudio() }
        btnSpeed = createControlButton("") { showSpeedDialog() }
        btnPlayerSettings = createControlButton("") { openPlayerSettingsOverlay() }
        btnExternal = createControlButton("") { openInExternalPlayer() }

        buttonsRow.addView(btnQuality)
        buttonsRow.addView(btnServers)
        buttonsRow.addView(btnQuickSubToggle)
        buttonsRow.addView(btnSubtitles)
        buttonsRow.addView(btnSpeed)
        buttonsRow.addView(btnPlayerSettings)
        buttonsRow.addView(btnExternal)
        buttonsScroll.addView(buttonsRow)

        topOverlay.addView(topHeaderRow)
        topOverlay.addView(buttonsScroll)

        // Bottom Bar (MX Player style: Elapsed Left + SeekBar + Total Right, Centered -10s / Prev / Play-Pause / Next / +10s / Aspect)
        bottomOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(20), dp(10), dp(20), dp(14))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            visibility = View.VISIBLE
        }

        val scrubRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        elapsedTimeText = TextView(this).apply {
            text = "00:00"
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setPadding(0, 0, dp(10), 0)
        }

        playerSeekBar = SeekBar(this).apply {
            max = 1000
            progress = 0
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    showControlsTemporarily()
                    v.scaleY = 1.25f
                } else {
                    v.scaleY = 1.0f
                }
            }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            seekByDeltaMs(10_000L)
                            showControlsTemporarily()
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            seekByDeltaMs(-10_000L)
                            showControlsTemporarily()
                            return@setOnKeyListener true
                        }
                    }
                }
                false
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val exo = player ?: return
                        val dur = exo.duration
                        if (dur > 0L) {
                            val targetMs = (dur * (progress / 1000.0)).toLong().coerceIn(0L, dur)
                            elapsedTimeText.text = formatMs(targetMs)
                        }
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {
                    isUserScrubbing = true
                    handler.removeCallbacks(hideControlsRunnable)
                }

                override fun onStopTrackingTouch(sb: SeekBar?) {
                    isUserScrubbing = false
                    val exo = player
                    if (exo != null && exo.duration > 0L && sb != null) {
                        val targetMs = (exo.duration * (sb.progress / 1000.0)).toLong().coerceIn(0L, exo.duration)
                        exo.seekTo(targetMs)
                        refreshCurrentCueImmediately()
                    }
                    scheduleHideControls()
                }
            })
        }

        totalTimeText = TextView(this).apply {
            text = "00:00"
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setPadding(dp(10), 0, 0, 0)
        }

        scrubRow.addView(elapsedTimeText)
        scrubRow.addView(playerSeekBar)
        scrubRow.addView(totalTimeText)

        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        btnRewind10 = createTransportButton("↺ 10") {
            seekByDeltaMs(-10_000L)
            showControlsTemporarily()
        }
        btnPrevServer = createTransportButton("⏮") {
            switchToPrevServer()
            showControlsTemporarily()
        }
        btnPlayPause = createTransportButton("⏸", isPrimaryPlay = true) {
            togglePlayPause()
            showControlsTemporarily()
        }
        btnNextServer = createTransportButton("⏭") {
            switchToNextServer()
            showControlsTemporarily()
        }
        btnForward10 = createTransportButton("10 ↻") {
            seekByDeltaMs(10_000L)
            showControlsTemporarily()
        }
        btnAspect = createTransportButton("⛶") {
            cycleAspectRatio()
            showControlsTemporarily()
        }

        transportRow.addView(btnRewind10)
        transportRow.addView(btnPrevServer)
        transportRow.addView(btnPlayPause)
        transportRow.addView(btnNextServer)
        transportRow.addView(btnForward10)
        transportRow.addView(btnAspect)

        bottomOverlay.addView(scrubRow)
        bottomOverlay.addView(transportRow)

        setupSubtitleStudioOverlay()
        setupSubtitlePickerOverlay()
        setupPlayerSettingsOverlay()
        setupOptionListOverlay()

        seekToast = TextView(this).apply {
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(20), dp(10), dp(20), dp(10))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            ).apply { bottomMargin = dp(128) }
        }

        errorOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#EB04060A"))
            setPadding(dp(24), dp(24), dp(24), dp(24))
            isClickable = true
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        errorCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(26), dp(22), dp(26), dp(22))
            layoutParams = LinearLayout.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.78f).toInt().coerceIn(dp(310), dp(680)),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        errorTitleText = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        }

        errorText = TextView(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(20))
        }

        val errorActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        btnRetry = createControlButton("") {
            errorOverlay.visibility = View.GONE
            startStream(currentUrl, currentHeaders, allowResume = true, customResumeMs = null)
        }
        btnNextServerError = createControlButton("") {
            switchToNextServer()
        }
        btnErrorExternal = createControlButton("") {
            openInExternalPlayer()
        }
        btnErrorBack = createControlButton("") {
            releasePlayer()
            finish()
        }

        errorActions.addView(btnRetry)
        errorActions.addView(btnNextServerError)
        errorActions.addView(btnErrorExternal)
        errorActions.addView(btnErrorBack)

        errorCard.addView(errorTitleText)
        errorCard.addView(errorText)
        errorCard.addView(errorActions)
        errorOverlay.addView(errorCard)

        rootLayout.addView(playerView)
        rootLayout.addView(customSubtitleOverlay)
        rootLayout.addView(loadingSpinner)
        rootLayout.addView(hudOverlay)
        rootLayout.addView(topOverlay)
        rootLayout.addView(bottomOverlay)
        rootLayout.addView(subtitleStudioOverlay)
        rootLayout.addView(subtitlePickerOverlay)
        rootLayout.addView(playerSettingsOverlay)
        rootLayout.addView(optionListOverlay)
        rootLayout.addView(seekToast)
        rootLayout.addView(errorOverlay)
        setContentView(rootLayout)
    }

    private fun setupSubtitleStudioOverlay() {
        subtitleStudioOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#D0030509"))
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        subtitleStudioCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            val w = (resources.displayMetrics.widthPixels * 0.80f).toInt().coerceIn(dp(340), dp(800))
            val h = (resources.displayMetrics.heightPixels * 0.86f).toInt().coerceIn(dp(320), dp(660))
            layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        subtitleStudioTitle = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnSubtitleStudioClose = createControlButton("✕") {
            closeSubtitleStudio()
        }
        headerRow.addView(subtitleStudioTitle)
        headerRow.addView(btnSubtitleStudioClose)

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

        subtitleStudioCard.addView(headerRow)
        subtitleStudioCard.addView(scroll)
        subtitleStudioOverlay.addView(subtitleStudioCard)
    }

    private fun setupSubtitlePickerOverlay() {
        subtitlePickerOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#DB030509"))
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        subtitlePickerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            val w = (resources.displayMetrics.widthPixels * 0.82f).toInt().coerceIn(dp(340), dp(800))
            val h = (resources.displayMetrics.heightPixels * 0.85f).toInt().coerceIn(dp(320), dp(640))
            layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }

        subtitlePickerTitle = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }

        subtitlePickerStatus = TextView(this).apply {
            text = ""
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

        btnPickerApply = createControlButton("Appliquer") {
            val chosen = pendingPickedSubtitle
            val lang = currentAppLang()
            if (chosen == null) {
                showSeekToast(PlayerStrings.tr(lang, "اختر ملف ترجمة أولاً", "Sélectionnez d'abord un sous-titre", "Select a subtitle file first"))
                return@createControlButton
            }
            closeSubtitlePickerOverlay()
            activateExternalSubtitle(chosen, silent = false)
        }

        btnPickerCancel = createControlButton("Annuler") {
            closeSubtitlePickerOverlay()
        }

        actionsRow.addView(btnPickerCancel)
        actionsRow.addView(btnPickerApply)

        subtitlePickerCard.addView(subtitlePickerTitle)
        subtitlePickerCard.addView(subtitlePickerStatus)
        subtitlePickerCard.addView(scroll)
        subtitlePickerCard.addView(actionsRow)
        subtitlePickerOverlay.addView(subtitlePickerCard)
    }

    private fun setupPlayerSettingsOverlay() {
        playerSettingsOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#D8030509"))
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        playerSettingsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            val w = (resources.displayMetrics.widthPixels * 0.80f).toInt().coerceIn(dp(340), dp(780))
            val h = (resources.displayMetrics.heightPixels * 0.85f).toInt().coerceIn(dp(320), dp(640))
            layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        playerSettingsTitle = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnPlayerSettingsClose = createControlButton("✕") {
            closePlayerSettingsOverlay()
        }
        headerRow.addView(playerSettingsTitle)
        headerRow.addView(btnPlayerSettingsClose)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        playerSettingsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        scroll.addView(playerSettingsContainer)

        playerSettingsCard.addView(headerRow)
        playerSettingsCard.addView(scroll)
        playerSettingsOverlay.addView(playerSettingsCard)
    }

    private fun setupOptionListOverlay() {
        optionListOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#DB030509"))
            isClickable = true
            setOnClickListener { closeOptionListOverlay() }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        optionListCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(20), dp(16), dp(20), dp(16))
            val w = (resources.displayMetrics.widthPixels * 0.72f).toInt().coerceIn(dp(320), dp(680))
            val h = (resources.displayMetrics.heightPixels * 0.80f).toInt().coerceIn(dp(280), dp(600))
            layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }

        optionListTitle = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        btnOptionListClose = createControlButton("✕") {
            closeOptionListOverlay()
        }
        headerRow.addView(optionListTitle)
        headerRow.addView(btnOptionListClose)

        optionListSubtitle = TextView(this).apply {
            setPadding(0, 0, 0, dp(10))
            visibility = View.GONE
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        optionListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(6))
        }
        scroll.addView(optionListContainer)

        optionListCard.addView(headerRow)
        optionListCard.addView(optionListSubtitle)
        optionListCard.addView(scroll)
        optionListOverlay.addView(optionListCard)
    }

    private fun showDarkOptionListOverlay(
        title: String,
        subtitle: String? = null,
        items: List<ModalOptionItem>
    ) {
        lastFocusedBeforeModal = currentFocus
        handler.removeCallbacks(hideControlsRunnable)
        val lang = currentAppLang()
        val accent = safeColor(playerAppearance.accentColor, Color.parseColor("#22D3EE"))
        val border = safeColor(playerAppearance.borderColor, Color.parseColor("#F5B942"))
        val textCol = safeColor(playerAppearance.textColor, Color.WHITE)
        val fs = playerAppearance.fontScale

        optionListCard.background = GradientDrawable().apply {
            setColor(panelBgColorInt(extraAlphaBoost = 8))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(140, Color.red(border), Color.green(border), Color.blue(border)))
        }
        optionListTitle.text = title
        optionListTitle.setTextColor(border)
        optionListTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * fs)

        if (!subtitle.isNullOrBlank()) {
            optionListSubtitle.text = subtitle
            optionListSubtitle.setTextColor(Color.parseColor("#CBD5E1"))
            optionListSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * fs)
            optionListSubtitle.visibility = View.VISIBLE
        } else {
            optionListSubtitle.visibility = View.GONE
        }

        btnOptionListClose.text = PlayerStrings.tr(lang, "إغلاق ✕", "Fermer ✕", "Close ✕")
        styleControlButton(btnOptionListClose)

        optionListContainer.removeAllViews()
        var preselectedView: View? = null

        for (item in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isFocusable = true
                isFocusableInTouchMode = true
                val padV = (dp(11) * playerAppearance.spacingScale).toInt()
                val padH = (dp(14) * playerAppearance.spacingScale).toInt()
                setPadding(padH, padV, padH, padV)

                val normalBg = GradientDrawable().apply {
                    setColor(if (item.selected) Color.parseColor("#18263A") else Color.parseColor("#101723"))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), if (item.selected) accent else Color.parseColor("#2E3B4E"))
                }
                val focusedBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#1E2F47"))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(3), border)
                }
                background = normalBg
                setOnFocusChangeListener { _, hasFocus ->
                    background = if (hasFocus) focusedBg else normalBg
                }
                setOnClickListener {
                    closeOptionListOverlay()
                    item.onSelect()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (dp(8) * playerAppearance.spacingScale).toInt()
                }
            }

            val line1 = TextView(this).apply {
                text = if (item.selected) "✓  ${item.title}" else item.title
                setTextColor(if (item.selected) accent else textCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f * fs)
                typeface = Typeface.DEFAULT_BOLD
            }
            row.addView(line1)

            if (item.subtitle.isNotBlank()) {
                val line2 = TextView(this).apply {
                    text = item.subtitle
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f * fs)
                    setPadding(0, dp(3), 0, 0)
                }
                row.addView(line2)
            }

            optionListContainer.addView(row)
            if (item.selected && preselectedView == null) {
                preselectedView = row
            }
        }

        optionListOverlay.visibility = View.VISIBLE
        optionListContainer.post {
            (preselectedView ?: findFirstFocusable(optionListContainer) ?: btnOptionListClose).requestFocus()
        }
    }

    private fun closeOptionListOverlay() {
        optionListOverlay.visibility = View.GONE
        restoreFocusAfterModal()
    }

    private fun openPlayerSettingsOverlay() {
        lastFocusedBeforeModal = currentFocus
        handler.removeCallbacks(hideControlsRunnable)
        renderPlayerSettingsContent()
        playerSettingsOverlay.visibility = View.VISIBLE
        playerSettingsContainer.post {
            (findFirstFocusable(playerSettingsContainer) ?: btnPlayerSettingsClose).requestFocus()
        }
    }

    private fun closePlayerSettingsOverlay() {
        playerSettingsOverlay.visibility = View.GONE
        restoreFocusAfterModal()
    }

    private fun renderPlayerSettingsContent() {
        val lang = currentAppLang()
        val border = safeColor(playerAppearance.borderColor, Color.parseColor("#F5B942"))
        val textCol = safeColor(playerAppearance.textColor, Color.WHITE)
        val fs = playerAppearance.fontScale

        playerSettingsCard.background = GradientDrawable().apply {
            setColor(panelBgColorInt(extraAlphaBoost = 8))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(140, Color.red(border), Color.green(border), Color.blue(border)))
        }
        playerSettingsTitle.text = PlayerStrings.tr(
            lang,
            "إعدادات مظهر القارئ والساعة",
            "Apparence du lecteur & Horloge",
            "Player Appearance & Clock"
        )
        playerSettingsTitle.setTextColor(border)
        playerSettingsTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * fs)
        btnPlayerSettingsClose.text = PlayerStrings.tr(lang, "إغلاق ✕", "Fermer ✕", "Close ✕")
        styleControlButton(btnPlayerSettingsClose)

        playerSettingsContainer.removeAllViews()

        fun addSection(title: String) {
            playerSettingsContainer.addView(TextView(this).apply {
                text = title
                setTextColor(textCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * fs)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(10), 0, dp(6))
            })
        }

        fun addStrip(items: List<Triple<String, Boolean, () -> Unit>>) {
            val scrollH = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(4))
            }
            for ((lbl, active, action) in items) {
                row.addView(createStudioOptionButton(lbl, active) {
                    action()
                    renderPlayerSettingsContent()
                })
            }
            scrollH.addView(row)
            playerSettingsContainer.addView(scrollH)
        }

        // 1. System Clock Visibility
        addSection(PlayerStrings.tr(
            lang,
            "1. إظهار الساعة الحالية (${PlayerStrings.visibilityLabel(lang, playerAppearance.clockMode)})",
            "1. Horloge système (${PlayerStrings.visibilityLabel(lang, playerAppearance.clockMode)})",
            "1. System Clock (${PlayerStrings.visibilityLabel(lang, playerAppearance.clockMode)})"
        ))
        addStrip(listOf(
            Triple(PlayerStrings.visibilityLabel(lang, VISIBILITY_ALWAYS), playerAppearance.clockMode == VISIBILITY_ALWAYS) {
                saveAppearanceConfig(playerAppearance.copy(clockMode = VISIBILITY_ALWAYS))
            },
            Triple(PlayerStrings.visibilityLabel(lang, VISIBILITY_CONTROLS), playerAppearance.clockMode == VISIBILITY_CONTROLS) {
                saveAppearanceConfig(playerAppearance.copy(clockMode = VISIBILITY_CONTROLS))
            },
            Triple(PlayerStrings.visibilityLabel(lang, VISIBILITY_HIDDEN), playerAppearance.clockMode == VISIBILITY_HIDDEN) {
                saveAppearanceConfig(playerAppearance.copy(clockMode = VISIBILITY_HIDDEN))
            }
        ))

        // 2. Movie Elapsed / Total Time Visibility
        addSection(PlayerStrings.tr(
            lang,
            "2. إظهار وقت الفيلم والمدة (${PlayerStrings.visibilityLabel(lang, playerAppearance.movieTimeMode)})",
            "2. Temps du film (${PlayerStrings.visibilityLabel(lang, playerAppearance.movieTimeMode)})",
            "2. Movie Time HUD (${PlayerStrings.visibilityLabel(lang, playerAppearance.movieTimeMode)})"
        ))
        addStrip(listOf(
            Triple(PlayerStrings.visibilityLabel(lang, VISIBILITY_ALWAYS), playerAppearance.movieTimeMode == VISIBILITY_ALWAYS) {
                saveAppearanceConfig(playerAppearance.copy(movieTimeMode = VISIBILITY_ALWAYS))
            },
            Triple(PlayerStrings.visibilityLabel(lang, VISIBILITY_CONTROLS), playerAppearance.movieTimeMode == VISIBILITY_CONTROLS) {
                saveAppearanceConfig(playerAppearance.copy(movieTimeMode = VISIBILITY_CONTROLS))
            },
            Triple(PlayerStrings.visibilityLabel(lang, VISIBILITY_HIDDEN), playerAppearance.movieTimeMode == VISIBILITY_HIDDEN) {
                saveAppearanceConfig(playerAppearance.copy(movieTimeMode = VISIBILITY_HIDDEN))
            }
        ))

        // 3. Control Panel & HUD Font Scale (TV readability)
        val pctLabel = "${(playerAppearance.fontScale * 100).toInt()}%"
        addSection(PlayerStrings.tr(
            lang,
            "3. تكبير خط القارئ والطابلو ($pctLabel)",
            "3. Taille de police des contrôles ($pctLabel)",
            "3. Player & Controls Font Size ($pctLabel)"
        ))
        addStrip(listOf(
            0.95f to "95%",
            1.05f to "105%",
            1.15f to "115% (TV)",
            1.30f to "130%",
            1.45f to "145%"
        ).map { (scale, label) ->
            Triple(label, kotlin.math.abs(playerAppearance.fontScale - scale) < 0.03f) {
                saveAppearanceConfig(playerAppearance.copy(fontScale = scale))
            }
        })

        // 4. Button Spacing & Padding
        addSection(PlayerStrings.tr(
            lang,
            "4. تباعد أزرار الطابلو",
            "4. Espacement des boutons",
            "4. Controls Spacing"
        ))
        addStrip(listOf(
            0.92f to PlayerStrings.tr(lang, "مضغوط", "Compact", "Compact"),
            1.08f to PlayerStrings.tr(lang, "مريح (افتراضي)", "Confort", "Comfortable"),
            1.28f to PlayerStrings.tr(lang, "واسع للتلفاز", "Large TV", "Wide TV")
        ).map { (sp, label) ->
            Triple(label, kotlin.math.abs(playerAppearance.spacingScale - sp) < 0.05f) {
                saveAppearanceConfig(playerAppearance.copy(spacingScale = sp))
            }
        })

        // 5. Accent / Seekbar / Primary Play Color
        addSection(PlayerStrings.tr(
            lang,
            "5. لون التمييز وشريط التقدم",
            "5. Couleur d'accent & barre de lecture",
            "5. Accent & Seekbar Color"
        ))
        addStrip(listOf(
            "#22D3EE" to PlayerStrings.tr(lang, "سماوي MX", "Cyan MX", "MX Cyan"),
            "#2196F3" to PlayerStrings.tr(lang, "أزرق ملكي", "Bleu", "Royal Blue"),
            "#F5B942" to PlayerStrings.tr(lang, "ذهبي", "Or", "Gold"),
            "#22C55E" to PlayerStrings.tr(lang, "أخضر", "Vert", "Emerald"),
            "#A855F7" to PlayerStrings.tr(lang, "بنفسجي", "Violet", "Violet")
        ).map { (hex, label) ->
            Triple(label, playerAppearance.accentColor.equals(hex, true)) {
                saveAppearanceConfig(playerAppearance.copy(accentColor = hex))
            }
        })

        // 6. Focus Border Color
        addSection(PlayerStrings.tr(
            lang,
            "6. لون إطار التركيز والحدود",
            "6. Couleur de bordure & focus",
            "6. Focus Border Color"
        ))
        addStrip(listOf(
            "#F5B942" to PlayerStrings.tr(lang, "ذهبي", "Or", "Gold"),
            "#22D3EE" to PlayerStrings.tr(lang, "سماوي", "Cyan", "Cyan"),
            "#FFFFFF" to PlayerStrings.tr(lang, "أبيض", "Blanc", "White"),
            "#22C55E" to PlayerStrings.tr(lang, "أخضر", "Vert", "Green")
        ).map { (hex, label) ->
            Triple(label, playerAppearance.borderColor.equals(hex, true)) {
                saveAppearanceConfig(playerAppearance.copy(borderColor = hex))
            }
        })

        // 7. Text Color
        addSection(PlayerStrings.tr(
            lang,
            "7. لون نصوص القارئ",
            "7. Couleur du texte",
            "7. Player Text Color"
        ))
        addStrip(listOf(
            "#FFFFFF" to PlayerStrings.tr(lang, "أبيض نقي", "Blanc pur", "Pure White"),
            "#FEF3C7" to PlayerStrings.tr(lang, "كريمي دافئ", "Crème doux", "Warm Cream"),
            "#BAE6FD" to PlayerStrings.tr(lang, "أزرق فاتح", "Bleu clair", "Light Sky"),
            "#BBF7D0" to PlayerStrings.tr(lang, "أخضر ناعم", "Vert doux", "Soft Mint")
        ).map { (hex, label) ->
            Triple(label, playerAppearance.textColor.equals(hex, true)) {
                saveAppearanceConfig(playerAppearance.copy(textColor = hex))
            }
        })

        // 8. Panel Background Opacity
        addSection(PlayerStrings.tr(
            lang,
            "8. شفافية خلفية الطابلو (${playerAppearance.bgOpacityPct}%)",
            "8. Opacité du panneau (${playerAppearance.bgOpacityPct}%)",
            "8. Panel Background Opacity (${playerAppearance.bgOpacityPct}%)"
        ))
        addStrip(listOf(45, 65, 86, 95).map { pct ->
            Triple("$pct%", playerAppearance.bgOpacityPct == pct) {
                saveAppearanceConfig(playerAppearance.copy(bgOpacityPct = pct))
            }
        })
    }

    private fun applyAppearanceAndLocalization() {
        val lang = currentAppLang()
        val fs = playerAppearance.fontScale
        val sp = playerAppearance.spacingScale
        val textCol = safeColor(playerAppearance.textColor, Color.WHITE)
        val accent = safeColor(playerAppearance.accentColor, Color.parseColor("#22D3EE"))
        val border = safeColor(playerAppearance.borderColor, Color.parseColor("#F5B942"))

        // Top & Bottom bar translucent dark backgrounds
        topOverlay.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(panelBgColorInt(extraAlphaBoost = 6), panelBgColorInt(extraAlphaBoost = -18))
        )
        bottomOverlay.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(panelBgColorInt(extraAlphaBoost = 6), panelBgColorInt(extraAlphaBoost = -18))
        )

        val topPadV = (dp(12) * sp).toInt()
        val topPadH = (dp(18) * sp).toInt()
        topOverlay.setPadding(topPadH, topPadV, topPadH, (dp(10) * sp).toInt())
        bottomOverlay.setPadding((dp(20) * sp).toInt(), (dp(10) * sp).toInt(), (dp(20) * sp).toInt(), (dp(14) * sp).toInt())

        // Typography & Colors
        titleText.setTextColor(textCol)
        titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * fs)

        streamInfoText.setTextColor(border)
        streamInfoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * fs)

        topClockText.setTextColor(textCol)
        topClockText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f * fs)

        elapsedTimeText.setTextColor(textCol)
        elapsedTimeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * fs)
        totalTimeText.setTextColor(textCol)
        totalTimeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * fs)

        // SeekBar tinting
        playerSeekBar.progressTintList = ColorStateList.valueOf(accent)
        playerSeekBar.secondaryProgressTintList = ColorStateList.valueOf(Color.argb(90, Color.red(accent), Color.green(accent), Color.blue(accent)))
        playerSeekBar.thumbTintList = ColorStateList.valueOf(accent)

        // HUD pill
        hudOverlay.background = GradientDrawable().apply {
            setColor(panelBgColorInt(extraAlphaBoost = -8))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.argb(95, Color.red(border), Color.green(border), Color.blue(border)))
        }
        hudClockText.setTextColor(textCol)
        hudClockText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f * fs)
        hudDividerText.setTextColor(border)
        hudDividerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f * fs)
        hudMovieTimeText.setTextColor(accent)
        hudMovieTimeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f * fs)

        // Localized Buttons
        btnBackTop.text = "←"
        btnQuality.text = qualityPresetButtonLabel()
        updateServerButtonAndInfo()
        updateSubButtonBadge()
        btnSpeed.text = "${PlayerStrings.tr(lang, "السرعة", "Vitesse", "Speed")}: ${currentSpeed}x"
        btnPlayerSettings.text = PlayerStrings.tr(lang, "⚙ المظهر والساعة", "⚙ Apparence", "⚙ Player UI")
        btnExternal.text = PlayerStrings.tr(lang, "خارجي ↗", "Externe ↗", "External ↗")

        val aspectStr = PlayerStrings.aspectLabel(lang, currentResizeMode)
        btnAspect.text = "⛶ $aspectStr"

        listOf(btnBackTop, btnQuality, btnServers, btnQuickSubToggle, btnSubtitles, btnSpeed, btnPlayerSettings, btnExternal)
            .forEach { styleControlButton(it) }

        styleTransportButton(btnRewind10, isPrimaryPlay = false)
        styleTransportButton(btnPrevServer, isPrimaryPlay = false)
        styleTransportButton(btnPlayPause, isPrimaryPlay = true)
        styleTransportButton(btnNextServer, isPrimaryPlay = false)
        styleTransportButton(btnForward10, isPrimaryPlay = false)
        styleTransportButton(btnAspect, isPrimaryPlay = false)

        val hasMultiServer = serversList.size > 1
        btnPrevServer.visibility = if (hasMultiServer) View.VISIBLE else View.GONE
        btnNextServer.visibility = if (hasMultiServer) View.VISIBLE else View.GONE
        btnNextServerError.visibility = if (hasMultiServer) View.VISIBLE else View.GONE

        // Subtitle Studio / Picker Chrome
        subtitleStudioCard.background = GradientDrawable().apply {
            setColor(panelBgColorInt(extraAlphaBoost = 8))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(120, Color.red(border), Color.green(border), Color.blue(border)))
        }
        subtitleStudioTitle.text = PlayerStrings.tr(
            lang,
            "إعدادات واختيار الترجمة (SRT)",
            "Sous-titres & Apparence (SRT)",
            "Subtitles & Studio (SRT)"
        )
        subtitleStudioTitle.setTextColor(border)
        subtitleStudioTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * fs)
        btnSubtitleStudioClose.text = PlayerStrings.tr(lang, "إغلاق ✕", "Fermer ✕", "Close ✕")
        styleControlButton(btnSubtitleStudioClose)

        subtitlePickerCard.background = GradientDrawable().apply {
            setColor(panelBgColorInt(extraAlphaBoost = 8))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(140, Color.red(border), Color.green(border), Color.blue(border)))
        }
        subtitlePickerTitle.text = PlayerStrings.tr(
            lang,
            "تحميل الترجمة • OpenSubtitles / SubDL / Podnapisi",
            "Télécharger sous-titres • OpenSubtitles / SubDL / Podnapisi",
            "Download Subtitles • OpenSubtitles / SubDL / Podnapisi"
        )
        subtitlePickerTitle.setTextColor(border)
        subtitlePickerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f * fs)
        subtitlePickerStatus.setTextColor(Color.parseColor("#CBD5E1"))
        subtitlePickerStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * fs)
        btnPickerApply.text = PlayerStrings.tr(lang, "تطبيق", "Appliquer", "Apply")
        btnPickerCancel.text = PlayerStrings.tr(lang, "إلغاء", "Annuler", "Cancel")
        styleControlButton(btnPickerApply)
        styleControlButton(btnPickerCancel)

        // Toast & Error Card
        seekToast.setTextColor(textCol)
        seekToast.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f * fs)
        seekToast.background = GradientDrawable().apply {
            setColor(panelBgColorInt(extraAlphaBoost = 6))
            cornerRadius = dp(9).toFloat()
            setStroke(dp(1), border)
        }

        errorCard.background = GradientDrawable().apply {
            setColor(panelBgColorInt(extraAlphaBoost = 8))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#EF4444"))
        }
        errorTitleText.text = PlayerStrings.tr(
            lang,
            "تعذر تشغيل الفيديو",
            "Impossible de lire cette vidéo",
            "Unable to Play Video"
        )
        errorTitleText.setTextColor(Color.parseColor("#FCA5A5"))
        errorTitleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f * fs)
        errorText.setTextColor(textCol)
        errorText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f * fs)

        btnRetry.text = PlayerStrings.tr(lang, "إعادة المحاولة", "Réessayer", "Retry")
        btnNextServerError.text = PlayerStrings.tr(lang, "السيرفر التالي", "Serveur suivant", "Next Server")
        btnErrorExternal.text = PlayerStrings.tr(lang, "قارئ خارجي ↗", "Lecteur externe ↗", "External Player ↗")
        btnErrorBack.text = PlayerStrings.tr(lang, "رجوع", "Retour", "Back")
        listOf(btnRetry, btnNextServerError, btnErrorExternal, btnErrorBack).forEach { styleControlButton(it) }

        updateClockAndProgressViews()
    }

    private fun updateServerButtonAndInfo() {
        val lang = currentAppLang()
        val srv = serversList.getOrNull(currentServerIndex)
        val srvName = srv?.label?.takeIf { it.isNotBlank() }
            ?: PlayerStrings.tr(lang, "البث المباشر", "Flux direct", "Direct Stream")
        val countSuffix = if (serversList.size > 1) " (${currentServerIndex + 1}/${serversList.size})" else ""
        if (::btnServers.isInitialized) {
            btnServers.text = "${PlayerStrings.tr(lang, "السيرفر", "Serveur", "Server")}: $srvName$countSuffix"
        }
        if (::streamInfoText.isInitialized) {
            val badge = detectStreamBadge(currentUrl)
            streamInfoText.text = "$srvName • $badge"
        }
    }

    private fun updateClockAndProgressViews() {
        val nowStr = clockFormat.format(Date())
        val exo = player
        val posMs = exo?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val durMs = exo?.duration?.takeIf { it > 0L } ?: 0L
        val posStr = formatMs(posMs)
        val durStr = if (durMs > 0L) formatMs(durMs) else "--:--"

        // Top Bar Clock (respects clockMode != HIDDEN)
        if (playerAppearance.clockMode != VISIBILITY_HIDDEN) {
            topClockText.text = nowStr
            topClockText.visibility = View.VISIBLE
        } else {
            topClockText.visibility = View.GONE
        }

        // Bottom Bar Seek & Times
        if (!isUserScrubbing) {
            elapsedTimeText.text = posStr
            totalTimeText.text = durStr
            playerSeekBar.progress = if (durMs > 0L) {
                ((posMs.toDouble() / durMs.toDouble()) * 1000.0).toInt().coerceIn(0, 1000)
            } else {
                0
            }
        }
        val isPlaying = exo?.isPlaying == true
        btnPlayPause.text = if (isPlaying) "⏸" else "▶"

        // Floating Mini HUD (handles ALWAYS vs CONTROLS vs HIDDEN for clock and movie time independently)
        val showClockInHud = when (playerAppearance.clockMode) {
            VISIBILITY_ALWAYS -> true
            VISIBILITY_CONTROLS -> controlsVisible
            else -> false
        }
        val showTimeInHud = when (playerAppearance.movieTimeMode) {
            VISIBILITY_ALWAYS -> true
            VISIBILITY_CONTROLS -> controlsVisible
            else -> false
        }
        // Avoid duplicating clock/time in floating HUD when top/bottom controls are already open unless ALWAYS
        val hideFloatingWhileBarsOpen = controlsVisible &&
            playerAppearance.clockMode != VISIBILITY_ALWAYS &&
            playerAppearance.movieTimeMode != VISIBILITY_ALWAYS

        if ((!showClockInHud && !showTimeInHud) || hideFloatingWhileBarsOpen || isAnyModalOpen() || errorOverlay.visibility == View.VISIBLE) {
            hudOverlay.visibility = View.GONE
        } else {
            // If controls are currently open, topClockText & bottomOverlay already show both cleanly;
            // keep floating HUD clean when bars are hidden, or when controls are open only show if helpful
            if (controlsVisible) {
                hudOverlay.visibility = View.GONE
            } else {
                hudOverlay.visibility = View.VISIBLE
                hudClockText.text = nowStr
                hudClockText.visibility = if (showClockInHud) View.VISIBLE else View.GONE
                hudMovieTimeText.text = "$posStr / $durStr"
                hudMovieTimeText.visibility = if (showTimeInHud) View.VISIBLE else View.GONE
                hudDividerText.visibility = if (showClockInHud && showTimeInHud) View.VISIBLE else View.GONE
            }
        }
    }

    private fun toggleControlsVisibility() {
        setControlsVisible(!controlsVisible)
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        topOverlay.visibility = if (visible) View.VISIBLE else View.GONE
        bottomOverlay.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            scheduleHideControls()
        } else {
            handler.removeCallbacks(hideControlsRunnable)
            if (hasFocusInside(topOverlay) || hasFocusInside(bottomOverlay)) {
                playerView.requestFocus()
            }
        }
        updateClockAndProgressViews()
    }

    private fun showControlsTemporarily(focusView: View? = null) {
        setControlsVisible(true)
        focusView?.requestFocus()
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, 4800L)
    }

    private fun isAnyModalOpen(): Boolean {
        return (::subtitleStudioOverlay.isInitialized && subtitleStudioOverlay.visibility == View.VISIBLE) ||
            (::subtitlePickerOverlay.isInitialized && subtitlePickerOverlay.visibility == View.VISIBLE) ||
            (::playerSettingsOverlay.isInitialized && playerSettingsOverlay.visibility == View.VISIBLE) ||
            (::optionListOverlay.isInitialized && optionListOverlay.visibility == View.VISIBLE)
    }

    private fun restoreFocusAfterModal() {
        val target = lastFocusedBeforeModal
        lastFocusedBeforeModal = null
        showControlsTemporarily()
        if (target != null && target.visibility == View.VISIBLE && target.isFocusable) {
            target.requestFocus()
        } else {
            btnPlayPause.requestFocus()
        }
    }

    private fun togglePlayPause() {
        val exo = player ?: return
        val lang = currentAppLang()
        if (exo.isPlaying) {
            exo.pause()
            showSeekToast(PlayerStrings.tr(lang, "إيقاف مؤقت", "Pause", "Paused"))
        } else {
            exo.play()
            showSeekToast(PlayerStrings.tr(lang, "تشغيل", "Lecture", "Playing"))
        }
        updateClockAndProgressViews()
    }

    private fun seekByDeltaMs(deltaMs: Long) {
        val exo = player ?: return
        val dur = exo.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (exo.currentPosition + deltaMs).coerceIn(0L, dur)
        exo.seekTo(target)
        refreshCurrentCueImmediately()
        val lang = currentAppLang()
        val secLabel = PlayerStrings.tr(lang, "ث", "s", "s")
        val sign = if (deltaMs >= 0) "+${deltaMs / 1000}" else "${deltaMs / 1000}"
        showSeekToast("$sign $secLabel • ${formatMs(target)}")
        updateClockAndProgressViews()
    }

    private fun openSubtitlePickerOverlay() {
        lastFocusedBeforeModal = currentFocus
        val targetLang = subtitleStyleConfig.preferredLang
        val appLang = currentAppLang()
        val langLabel = SubtitleManager.langDisplayName(targetLang)

        pendingPickedSubtitle = activeSubtitleCandidate
        subtitlePickerOverlay.visibility = View.VISIBLE
        isPickerSearching = true
        subtitlePickerStatus.text = PlayerStrings.tr(
            appLang,
            "جاري البحث عن ترجمة ($langLabel) في OpenSubtitles و SubDL و Podnapisi...",
            "Recherche de sous-titres ($langLabel) sur OpenSubtitles, SubDL et Podnapisi...",
            "Searching ($langLabel) subtitles on OpenSubtitles, SubDL & Podnapisi..."
        )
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
                PlayerStrings.tr(
                    appLang,
                    "تم العثور على ${matching.size} ترجمة ($langLabel) — اختر ثم اضغط تطبيق",
                    "${matching.size} sous-titres ($langLabel) trouvés — sélectionnez puis cliquez Appliquer",
                    "Found ${matching.size} subtitles ($langLabel) — select and tap Apply"
                )
            } else {
                val reason = result.providerNotes.take(2).joinToString(" • ")
                    .ifBlank {
                        PlayerStrings.tr(
                            appLang,
                            "تحقق من اتصال الإنترنت أو بيانات المزودين في الإعدادات",
                            "Vérifiez votre connexion ou les identifiants dans Paramètres",
                            "Check internet connection or provider credentials in Settings"
                        )
                    }
                PlayerStrings.tr(
                    appLang,
                    "لم يتم العثور على ترجمات ($langLabel): $reason",
                    "Aucun sous-titre trouvé ($langLabel) : $reason",
                    "No subtitles found ($langLabel): $reason"
                )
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
            restoreFocusAfterModal()
        }
    }

    private fun renderSubtitlePickerList() {
        subtitlePickerContainer.removeAllViews()
        val targetLang = subtitleStyleConfig.preferredLang
        val appLang = currentAppLang()
        val border = safeColor(playerAppearance.borderColor, Color.parseColor("#F5B942"))
        val accent = safeColor(playerAppearance.accentColor, Color.parseColor("#22D3EE"))
        val fs = playerAppearance.fontScale

        val candidates = externalSubtitles
            .filter { !it.isAiTranslated }
            .sortedWith(
                compareBy<SubtitleCandidate> { if (it.langCode == targetLang) 0 else 1 }
                    .thenBy { if (it.id == activeSubtitleCandidate?.id) 0 else 1 }
            )

        if (isPickerSearching && candidates.isEmpty()) {
            subtitlePickerContainer.addView(TextView(this).apply {
                text = PlayerStrings.tr(
                    appLang,
                    "جاري جلب قائمة الترجمات من المصادر...",
                    "Chargement des sous-titres...",
                    "Fetching subtitle results..."
                )
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * fs)
                setPadding(dp(8), dp(18), dp(8), dp(18))
            })
            return
        }

        if (candidates.isEmpty()) {
            val noteText = if (lastSubSearchNotes.isNotEmpty()) {
                lastSubSearchNotes.joinToString("\n• ", prefix = "• ")
            } else {
                PlayerStrings.tr(appLang, "لا توجد نتائج مطابقة حالياً.", "Aucun résultat trouvé.", "No matching results found.")
            }
            subtitlePickerContainer.addView(TextView(this).apply {
                text = noteText
                setTextColor(Color.parseColor("#FCA5A5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * fs)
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
                    setStroke(dp(1), if (isSelected) accent else Color.parseColor("#2B374B"))
                }
                val focusedBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#1D2A3E"))
                    cornerRadius = dp(9).toFloat()
                    setStroke(dp(3), border)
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
                val activeTag = PlayerStrings.tr(appLang, "[مفعّلة]", "[Actif]", "[Active]")
                val activeMark = if (isLiveActive) "✓ $activeTag " else if (isSelected) "● " else ""
                text = "$activeMark${sub.displayReleaseTitle()}"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f * fs)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
            }

            val line2 = TextView(this).apply {
                text = sub.displayLangAndSource(appLang)
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * fs)
                setPadding(0, dp(3), 0, 0)
            }

            rowCard.addView(line1)
            rowCard.addView(line2)
            subtitlePickerContainer.addView(rowCard)
        }
    }

    private fun openSubtitleStudio() {
        lastFocusedBeforeModal = currentFocus
        handler.removeCallbacks(hideControlsRunnable)
        renderSubtitleStudioContent()
        subtitleStudioOverlay.visibility = View.VISIBLE
        subtitleStudioContainer.post {
            (findFirstFocusable(subtitleStudioContainer) ?: btnSubtitleStudioClose).requestFocus()
        }
    }

    private fun closeSubtitleStudio() {
        subtitleStudioOverlay.visibility = View.GONE
        restoreFocusAfterModal()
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
        return PlayerStrings.lang(this)
    }

    private fun formatOffsetSec(offsetMs: Long): String {
        val sec = offsetMs / 1000.0
        return when {
            offsetMs > 0L -> String.format(Locale.US, "+%.1fs", sec)
            offsetMs < 0L -> String.format(Locale.US, "%.1fs", sec)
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
        val lang = currentAppLang()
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
            showSeekToast(PlayerStrings.tr(lang, "تم كتم الترجمة", "Sous-titres masqués", "Subtitles muted"))
        } else {
            val subToRestore = activeSubtitleCandidate
                ?: externalSubtitles.firstOrNull { it.id == selectedSubtitleId }
                ?: externalSubtitles.firstOrNull { it.langCode == subtitleStyleConfig.preferredLang }
                ?: externalSubtitles.firstOrNull()
            if (activeExternalCues.isNotEmpty() && selectedSubtitleId != null) {
                startSubtitleSyncLoopIfReady()
                refreshCurrentCueImmediately()
                updateSubButtonBadge()
                showSeekToast(PlayerStrings.tr(lang, "تم إظهار الترجمة ✓", "Sous-titres affichés ✓", "Subtitles enabled ✓"))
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
        val lang = currentAppLang()
        val border = safeColor(playerAppearance.borderColor, Color.parseColor("#F5B942"))
        val accent = safeColor(playerAppearance.accentColor, Color.parseColor("#22D3EE"))
        val textCol = safeColor(playerAppearance.textColor, Color.WHITE)
        val fs = playerAppearance.fontScale

        fun addSectionTitle(title: String): TextView {
            val tv = TextView(this).apply {
                text = title
                setTextColor(textCol)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * fs)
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
            val scrollH = HorizontalScrollView(this).apply {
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
                    setStroke(dp(2), border)
                }
                background = normalBg
                val badge = TextView(this@PlayerActivity).apply {
                    text = badgeProvider(currentProgress)
                    setTextColor(accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * fs)
                    typeface = Typeface.DEFAULT_BOLD
                    minWidth = dp(64)
                    gravity = Gravity.CENTER
                }
                val seek = SeekBar(this@PlayerActivity).apply {
                    max = maxVal
                    progress = currentProgress.coerceIn(0, maxVal)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    progressTintList = ColorStateList.valueOf(accent)
                    thumbTintList = ColorStateList.valueOf(accent)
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
        val langName = SubtitleManager.shortLangName(subtitleStyleConfig.preferredLang, lang)
        addSectionTitle(PlayerStrings.tr(lang, "0. تحميل الترجمة والتحكم السريع", "0. Téléchargement & Contrôle rapide", "0. Download & Quick Controls"))
        val subIsOn = subtitleStyleConfig.enabled && (selectedSubtitleId != null || activeExternalCues.isNotEmpty())
        addButtonStrip(listOf(
            Triple("${PlayerStrings.tr(lang, "تحميل الترجمة", "Télécharger", "Download")} ($langName) ⬇", false) {
                openSubtitlePickerOverlay()
            },
            Triple(
                if (subtitleStyleConfig.enabled) PlayerStrings.tr(lang, "كتم الترجمة ✕", "Masquer ✕", "Mute ✕")
                else PlayerStrings.tr(lang, "إظهار الترجمة ✓", "Afficher ✓", "Show ✓"),
                subIsOn
            ) {
                toggleSubtitleMuteQuickly()
            },
            Triple(PlayerStrings.tr(lang, "تفعيل الترجمة ✓", "Activer ✓", "Enable ✓"), subtitleStyleConfig.enabled) {
                if (!subtitleStyleConfig.enabled) toggleSubtitleMuteQuickly()
            },
            Triple(PlayerStrings.tr(lang, "إيقاف كامل", "Désactiver", "Turn Off"), !subtitleStyleConfig.enabled && selectedSubtitleId == null) {
                updateStyleConfig(subtitleStyleConfig.copy(enabled = false))
                disableSubtitles()
            }
        ))

        // 1. Sync / Delay Offset (persisted per movie/episode)
        val offsetHeaderPrefix = PlayerStrings.tr(lang, "1. مزامنة وتأخير الترجمة", "1. Synchronisation", "1. Subtitle Sync")
        val offsetTitle = addSectionTitle("$offsetHeaderPrefix (${formatOffsetSec(subtitleOffsetMs)})")
        val offsetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(4))
        }
        val offsetScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val offsetDeltas = listOf(
            -1000L to "-1.0s",
            -500L to "-0.5s",
            0L to PlayerStrings.tr(lang, "0.0s (افتراضي)", "0.0s (Défaut)", "0.0s (Reset)"),
            500L to "+0.5s",
            1000L to "+1.0s"
        )
        for ((delta, lbl) in offsetDeltas) {
            val isReset = delta == 0L
            offsetRow.addView(createStudioOptionButton(lbl, isReset && subtitleOffsetMs == 0L) {
                subtitleOffsetMs = if (isReset) 0L else (subtitleOffsetMs + delta).coerceIn(-60_000L, 60_000L)
                SubtitleManager.saveSubtitleOffset(this, mediaPrefsKey, subtitleOffsetMs)
                offsetTitle.text = "$offsetHeaderPrefix (${formatOffsetSec(subtitleOffsetMs)})"
                refreshCurrentCueImmediately()
                showSeekToast("${PlayerStrings.tr(lang, "مزامنة الترجمة", "Synchronisation", "Subtitle Sync")}: ${formatOffsetSec(subtitleOffsetMs)}")
            })
        }
        offsetScroll.addView(offsetRow)
        subtitleStudioContainer.addView(offsetScroll)

        // 2. Active & Saved Subtitles list
        val statusSuffix = if (!isSubSearchComplete) {
            PlayerStrings.tr(lang, " (جاري الفحص...)", " (Recherche...)", " (Scanning...)")
        } else {
            " (${externalSubtitles.size})"
        }
        addSectionTitle("${PlayerStrings.tr(lang, "2. الترجمة المختارة والملفات المتوفرة", "2. Pistes disponibles", "2. Active & Available Tracks")}$statusSuffix")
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
                    val prefix = if (g.type == C.TRACK_TYPE_AUDIO) {
                        PlayerStrings.tr(lang, "صوت", "Audio", "Audio")
                    } else {
                        PlayerStrings.tr(lang, "مدمجة", "Intégrée", "Embedded")
                    }
                    val name = fmt.label ?: fmt.language ?: "${PlayerStrings.tr(lang, "مسار", "Piste", "Track")} ${i + 1}"
                    val active = g.isTrackSelected(i) && (g.type == C.TRACK_TYPE_AUDIO || selectedSubtitleId == null)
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
                        showSeekToast("${PlayerStrings.tr(lang, "تم التفعيل", "Activé", "Enabled")}: $name")
                    })
                }
            }
        }
        if (trackOptions.isEmpty()) {
            trackOptions.add(Triple("${PlayerStrings.tr(lang, "ابحث عن ترجمة", "Chercher sous-titre", "Find subtitles")} ($langName) ⬇", false) {
                openSubtitlePickerOverlay()
            })
        }
        addButtonStrip(trackOptions)

        // 3. Language & AI Translation
        addSectionTitle(PlayerStrings.tr(lang, "3. لغة الترجمة والترجمة الذكية (.srt)", "3. Langue & Traduction IA (.srt)", "3. Language & AI Translation (.srt)"))
        addButtonStrip(listOf(
            Triple("${PlayerStrings.tr(lang, "العربية", "Arabe", "Arabic")} (AR)", subtitleStyleConfig.preferredLang == "ar") {
                updateStyleConfig(subtitleStyleConfig.copy(preferredLang = "ar"))
                externalSubtitles.firstOrNull { it.langCode == "ar" }?.let { activateExternalSubtitle(it, silent = false) }
            },
            Triple("${PlayerStrings.tr(lang, "الفرنسية", "Français", "French")} (FR)", subtitleStyleConfig.preferredLang == "fr") {
                updateStyleConfig(subtitleStyleConfig.copy(preferredLang = "fr"))
                externalSubtitles.firstOrNull { it.langCode == "fr" }?.let { activateExternalSubtitle(it, silent = false) }
            },
            Triple("${PlayerStrings.tr(lang, "الإنجليزية", "Anglais", "English")} (EN)", subtitleStyleConfig.preferredLang == "en") {
                updateStyleConfig(subtitleStyleConfig.copy(preferredLang = "en"))
                externalSubtitles.firstOrNull { it.langCode == "en" }?.let { activateExternalSubtitle(it, silent = false) }
            },
            Triple("${PlayerStrings.tr(lang, "ترجمة AI إلى", "Traduction IA →", "AI Translate →")} ${subtitleStyleConfig.preferredLang.uppercase()} ✨", false) {
                triggerAiSubtitleTranslation()
            }
        ))

        // 4. Font Size Long SeekBar (16sp - 64sp)
        addSectionTitle(PlayerStrings.tr(lang, "4. حجم خط الترجمة (16sp — 64sp)", "4. Taille du texte (16sp — 64sp)", "4. Subtitle Font Size (16sp — 64sp)"))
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
        addSectionTitle(PlayerStrings.tr(lang, "5. سمك الخطوط العريضة (1% — 100%)", "5. Épaisseur du contour (1% — 100%)", "5. Outline Thickness (1% — 100%)"))
        addButtonStrip(listOf(
            Triple(PlayerStrings.tr(lang, "كونتور مفعّل ✓", "Contour actif ✓", "Outline On ✓"), subtitleStyleConfig.contourEnabled) {
                updateStyleConfig(subtitleStyleConfig.copy(contourEnabled = true))
            },
            Triple(PlayerStrings.tr(lang, "كونتور معطّل ✕", "Contour inactif ✕", "Outline Off ✕"), !subtitleStyleConfig.contourEnabled) {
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
        addSectionTitle(PlayerStrings.tr(lang, "6. لون خط الترجمة (ألوان مريحة للعين)", "6. Couleur du texte", "6. Subtitle Color"))
        val textColors = listOf(
            "#FFFFFF" to PlayerStrings.tr(lang, "أبيض", "Blanc", "White"),
            "#F5B942" to PlayerStrings.tr(lang, "ذهبي ناعم", "Or doux", "Soft Gold"),
            "#FDE047" to PlayerStrings.tr(lang, "أصفر دافئ", "Jaune chaud", "Warm Yellow"),
            "#38BDF8" to PlayerStrings.tr(lang, "سماوي مريح", "Cyan doux", "Sky Blue"),
            "#86EFAC" to PlayerStrings.tr(lang, "أخضر ناعم", "Vert doux", "Soft Green"),
            "#C4B5FD" to PlayerStrings.tr(lang, "لافندر", "Lavande", "Lavender"),
            "#FDA4AF" to PlayerStrings.tr(lang, "وردي هادئ", "Rose doux", "Soft Rose"),
            "#FDBA74" to PlayerStrings.tr(lang, "عنبر", "Ambre", "Amber")
        )
        addButtonStrip(textColors.map { (hex, name) ->
            Triple(name, subtitleStyleConfig.textColor.equals(hex, true)) {
                updateStyleConfig(subtitleStyleConfig.copy(textColor = hex))
            }
        })

        // 7. Fonts
        addSectionTitle(PlayerStrings.tr(lang, "7. نوع الخط (يدعم العربية)", "7. Police d'écriture", "7. Font Family"))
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
        addSectionTitle(PlayerStrings.tr(lang, "8. لون الخطوط العريضة", "8. Couleur du contour", "8. Outline Color"))
        val contourColors = listOf(
            "#000000" to PlayerStrings.tr(lang, "أسود", "Noir", "Black"),
            "#1B263B" to PlayerStrings.tr(lang, "كحلي", "Bleu nuit", "Navy"),
            "#7C1D26" to PlayerStrings.tr(lang, "عنابي", "Bordeaux", "Burgundy"),
            "#F5B942" to PlayerStrings.tr(lang, "ذهبي", "Or", "Gold"),
            "#FFFFFF" to PlayerStrings.tr(lang, "أبيض", "Blanc", "White")
        )
        addButtonStrip(contourColors.map { (hex, name) ->
            Triple(name, subtitleStyleConfig.contourColor.equals(hex, true)) {
                updateStyleConfig(subtitleStyleConfig.copy(contourColor = hex))
            }
        })

        // 9. Background Toggle & Opacity
        val bgState = if (subtitleStyleConfig.bgEnabled) "${subtitleStyleConfig.bgOpacity}%" else PlayerStrings.tr(lang, "معطّلة", "Désactivé", "Off")
        addSectionTitle("${PlayerStrings.tr(lang, "9. خلفية الترجمة والشفافية", "9. Arrière-plan & Opacité", "9. Subtitle Background")} ($bgState)")
        val bgControls = mutableListOf<Triple<String, Boolean, () -> Unit>>()
        bgControls.add(Triple(PlayerStrings.tr(lang, "خلفية مفعّلة ✓", "Fond actif ✓", "Bg On ✓"), subtitleStyleConfig.bgEnabled) {
            updateStyleConfig(subtitleStyleConfig.copy(bgEnabled = true, bgMode = "black"))
        })
        bgControls.add(Triple(PlayerStrings.tr(lang, "خلفية معطّلة ✕", "Fond inactif ✕", "Bg Off ✕"), !subtitleStyleConfig.bgEnabled) {
            updateStyleConfig(subtitleStyleConfig.copy(bgEnabled = false, bgMode = "transparent"))
        })
        listOf(15, 35, 55, 80, 100).forEach { pct ->
            bgControls.add(Triple("$pct%", subtitleStyleConfig.bgEnabled && subtitleStyleConfig.bgOpacity == pct) {
                updateStyleConfig(subtitleStyleConfig.copy(bgEnabled = true, bgOpacity = pct, bgMode = "black"))
            })
        }
        addButtonStrip(bgControls)

        // 10. Screen Vertical Position
        addSectionTitle("${PlayerStrings.tr(lang, "10. مكان الترجمة على الشاشة", "10. Position verticale", "10. Vertical Position")} (${subtitleStyleConfig.verticalPos} / 60)")
        val posControls = mutableListOf<Triple<String, Boolean, () -> Unit>>()
        posControls.add(Triple(PlayerStrings.tr(lang, "-5 أسفل", "-5 Bas", "-5 Down"), false) {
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
        posControls.add(Triple(PlayerStrings.tr(lang, "+5 أعلى", "+5 Haut", "+5 Up"), false) {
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
        val accent = safeColor(playerAppearance.accentColor, Color.parseColor("#22D3EE"))
        val border = safeColor(playerAppearance.borderColor, Color.parseColor("#F5B942"))
        val textCol = safeColor(playerAppearance.textColor, Color.WHITE)
        val fs = playerAppearance.fontScale
        val sp = playerAppearance.spacingScale

        return Button(this).apply {
            text = if (isActive) "✓ $label" else label
            isAllCaps = false
            setTextColor(if (isActive) accent else textCol)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * fs)
            setPadding((dp(12) * sp).toInt(), (dp(7) * sp).toInt(), (dp(12) * sp).toInt(), (dp(7) * sp).toInt())
            minHeight = dp(42)
            minimumHeight = dp(42)
            isFocusable = true
            isFocusableInTouchMode = true

            val normalBg = GradientDrawable().apply {
                setColor(if (isActive) Color.parseColor("#182538") else Color.parseColor("#111722"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), if (isActive) accent else Color.parseColor("#354357"))
            }
            val focusedBg = GradientDrawable().apply {
                setColor(Color.parseColor("#1D2C42"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(3), border)
            }
            background = normalBg
            setOnFocusChangeListener { _, hasFocus ->
                background = if (hasFocus) focusedBg else normalBg
                setTextColor(if (hasFocus) Color.WHITE else if (isActive) accent else textCol)
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (dp(8) * sp).toInt()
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
        val lang = currentAppLang()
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
        showSeekToast(PlayerStrings.tr(lang, "تم إيقاف الترجمة", "Sous-titres désactivés", "Subtitles turned off"))
    }

    private fun activateExternalSubtitle(sub: SubtitleCandidate, silent: Boolean = false) {
        val lang = currentAppLang()
        activeSubtitleCandidate = sub
        selectedSubtitleId = sub.id
        selectedSubtitleLang = sub.langCode
        if (!subtitleStyleConfig.enabled) {
            updateStyleConfig(subtitleStyleConfig.copy(enabled = true))
        }
        updateSubButtonBadge()
        if (!silent) {
            showSeekToast("${PlayerStrings.tr(lang, "جاري تحميل", "Chargement", "Loading")} ${sub.displayReleaseTitle()}...")
        }

        lifecycleScope.launch {
            val uri = SubtitleManager.ensureLocalSrtFile(this@PlayerActivity, sub)
            if (uri == null) {
                if (!silent) {
                    showSeekToast(PlayerStrings.tr(
                        lang,
                        "تعذر تحميل ملف SRT من ${sub.providerDisplay}",
                        "Impossible de télécharger SRT depuis ${sub.providerDisplay}",
                        "Failed to download SRT from ${sub.providerDisplay}"
                    ))
                }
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
                if (!silent) {
                    val linesLabel = PlayerStrings.tr(lang, "سطر", "lignes", "lines")
                    showSeekToast("${PlayerStrings.tr(lang, "تم تطبيق", "Appliqué", "Applied")}: ${sub.displayReleaseTitle()} (${parsedCues.size} $linesLabel)")
                }
            } else {
                activeExternalCues = emptyList()
                val pos = exo.currentPosition
                startStream(currentUrl, currentHeaders, allowResume = false, customResumeMs = pos)
                if (!silent) {
                    showSeekToast("${PlayerStrings.tr(lang, "تم تطبيق", "Appliqué", "Applied")}: ${sub.displayReleaseTitle()}")
                }
            }
        }
    }

    private fun triggerAiSubtitleTranslation() {
        val appLang = currentAppLang()
        val targetLang = subtitleStyleConfig.preferredLang
        val sourceCandidate = externalSubtitles.firstOrNull { it.langCode != targetLang && !it.isAiTranslated }
            ?: externalSubtitles.firstOrNull { !it.isAiTranslated }
        if (sourceCandidate == null) {
            showSeekToast(PlayerStrings.tr(
                appLang,
                "لا يوجد ملف SRT متاح للترجمة حالياً",
                "Aucun fichier SRT source disponible",
                "No source SRT file available to translate"
            ))
            return
        }

        showSeekToast(PlayerStrings.tr(
            appLang,
            "جاري تجهيز الترجمة الذكية...",
            "Préparation de la traduction IA...",
            "Preparing AI translation..."
        ))
        lifecycleScope.launch {
            val srcUri = SubtitleManager.ensureLocalSrtFile(this@PlayerActivity, sourceCandidate)
            val srcFile = srcUri?.path?.let { File(it) }
            if (srcFile == null || !srcFile.exists()) {
                showSeekToast(PlayerStrings.tr(
                    appLang,
                    "تعذر قراءة ملف SRT المصدر للترجمة",
                    "Impossible de lire le fichier SRT source",
                    "Failed to read source SRT file"
                ))
                return@launch
            }
            val subDir = File(cacheDir, "subtitles").apply { mkdirs() }
            val destFile = File(subDir, "sub_ai_${targetLang}_${srcFile.nameWithoutExtension}.srt")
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
        val lang = currentAppLang()
        return if (subtitleStyleConfig.enabled) {
            PlayerStrings.tr(lang, "ترجمة: مفعّلة ✓", "Sous-titres: ON ✓", "Sub: ON ✓")
        } else {
            PlayerStrings.tr(lang, "ترجمة: مكتومة ✕", "Sous-titres: OFF ✕", "Sub: OFF ✕")
        }
    }

    private fun updateSubButtonBadge() {
        val lang = currentAppLang()
        if (::btnQuickSubToggle.isInitialized) {
            btnQuickSubToggle.text = quickToggleLabel()
        }
        if (::btnSubtitles.isInitialized) {
            btnSubtitles.text = when {
                subtitleStyleConfig.enabled && selectedSubtitleLang != null ->
                    "${PlayerStrings.tr(lang, "الترجمة", "Sous-titres", "Subtitles")}: ${selectedSubtitleLang!!.uppercase()}"
                externalSubtitles.isNotEmpty() ->
                    "${PlayerStrings.tr(lang, "الترجمة", "Sous-titres", "Subtitles")} (${externalSubtitles.size})"
                else ->
                    PlayerStrings.tr(lang, "الترجمة والإعدادات", "Sous-titres", "Subtitles")
            }
        }
    }

    private fun openInExternalPlayer() {
        val lang = currentAppLang()
        saveResumePosition()
        val currentPos = player?.currentPosition?.takeIf { it > 0L } ?: savedPosBeforeLifecycleStop
        if (currentPos > 0L) savedPosBeforeLifecycleStop = currentPos
        val headersCopy = currentHeaders.toMap()

        showSeekToast(PlayerStrings.tr(lang, "جاري تجهيز الرابط للقارئ الخارجي...", "Préparation du lecteur externe...", "Opening external player..."))
        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                runCatching { resolvePlayableStream(currentUrl, headersCopy) }
                    .getOrDefault(ResolvedStream(currentUrl, null, headersCopy))
            }
            if (isFinishing || isDestroyed) return@launch
            val ok = launchExternalPlayer(
                this@PlayerActivity,
                resolved.url,
                streamTitle.ifBlank { "OEMixy" },
                resolved.headers
            )
            if (!ok) {
                showSeekToast(PlayerStrings.tr(
                    lang,
                    "لا يوجد قارئ فيديو خارجي مثبت (مثل VLC أو MX Player)",
                    "Aucun lecteur externe installé (ex: VLC ou MX Player)",
                    "No external video player installed (e.g. VLC or MX Player)"
                ))
            } else {
                returnedFromExternalPlayer = true
                player?.pause()
                updateClockAndProgressViews()
            }
        }
    }

    private fun createControlButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            isFocusable = true
            isFocusableInTouchMode = true
            setOnClickListener { onClick() }
            styleControlButton(this)
        }
    }

    private fun styleControlButton(btn: Button) {
        val textCol = safeColor(playerAppearance.textColor, Color.WHITE)
        val border = safeColor(playerAppearance.borderColor, Color.parseColor("#F5B942"))
        val fs = playerAppearance.fontScale
        val sp = playerAppearance.spacingScale

        btn.setTextColor(textCol)
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * fs)
        btn.setPadding((dp(11) * sp).toInt(), (dp(6) * sp).toInt(), (dp(11) * sp).toInt(), (dp(6) * sp).toInt())
        btn.minHeight = dp(40)
        btn.minimumHeight = dp(40)

        val normalBg = GradientDrawable().apply {
            setColor(panelBgColorInt(extraAlphaBoost = 4))
            cornerRadius = dp(7).toFloat()
            setStroke(dp(1), Color.parseColor("#354357"))
        }
        val focusedBg = GradientDrawable().apply {
            setColor(Color.parseColor("#1D2A3F"))
            cornerRadius = dp(7).toFloat()
            setStroke(dp(3), border)
        }
        btn.background = if (btn.hasFocus()) focusedBg else normalBg
        btn.setOnFocusChangeListener { v, hasFocus ->
            v.background = if (hasFocus) focusedBg else normalBg
            (v as? Button)?.setTextColor(if (hasFocus) Color.WHITE else textCol)
            if (hasFocus && (v.parent == topOverlay || v.parent?.parent?.parent == topOverlay)) {
                setControlsVisible(true)
                handler.removeCallbacks(hideControlsRunnable)
            }
        }
        val lp = (btn.layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = (dp(7) * sp).toInt()
        btn.layoutParams = lp
    }

    private fun createTransportButton(label: String, isPrimaryPlay: Boolean = false, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            isFocusable = true
            isFocusableInTouchMode = true
            setOnClickListener { onClick() }
            styleTransportButton(this, isPrimaryPlay)
        }
    }

    private fun styleTransportButton(btn: Button, isPrimaryPlay: Boolean) {
        val textCol = safeColor(playerAppearance.textColor, Color.WHITE)
        val accent = safeColor(playerAppearance.accentColor, Color.parseColor("#22D3EE"))
        val border = safeColor(playerAppearance.borderColor, Color.parseColor("#F5B942"))
        val fs = playerAppearance.fontScale
        val sp = playerAppearance.spacingScale

        btn.setTextColor(if (isPrimaryPlay) Color.parseColor("#04101B") else textCol)
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, (if (isPrimaryPlay) 18f else 14f) * fs)
        btn.typeface = Typeface.DEFAULT_BOLD

        val w = if (isPrimaryPlay) (dp(88) * sp).toInt() else ViewGroup.LayoutParams.WRAP_CONTENT
        val h = if (isPrimaryPlay) dp(48) else dp(44)
        btn.minWidth = if (isPrimaryPlay) dp(80) else dp(52)
        btn.minHeight = h
        btn.minimumHeight = h
        btn.setPadding((dp(14) * sp).toInt(), dp(6), (dp(14) * sp).toInt(), dp(6))

        val normalBg = GradientDrawable().apply {
            setColor(if (isPrimaryPlay) accent else Color.argb(145, 17, 24, 36))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), if (isPrimaryPlay) Color.WHITE else Color.parseColor("#334155"))
        }
        val focusedBg = GradientDrawable().apply {
            setColor(if (isPrimaryPlay) accent else Color.parseColor("#1D2A3F"))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(3), border)
        }
        btn.background = if (btn.hasFocus()) focusedBg else normalBg
        btn.setOnFocusChangeListener { v, hasFocus ->
            v.background = if (hasFocus) focusedBg else normalBg
            if (hasFocus) {
                setControlsVisible(true)
                handler.removeCallbacks(hideControlsRunnable)
            }
        }
        btn.layoutParams = LinearLayout.LayoutParams(w, h).apply {
            marginStart = (dp(6) * sp).toInt()
            marginEnd = (dp(6) * sp).toInt()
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

    private fun resolvePlayableStream(rawUrl: String, headers: Map<String, String>): ResolvedStream {
        val lowerRaw = rawUrl.lowercase(Locale.US)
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
            val req = runCatching {
                Request.Builder()
                    .url(candidateUrl)
                    .header("Range", "bytes=0-65535")
                    .build()
            }.getOrNull() ?: break

            val resolved = runCatching {
                client.newCall(req).execute().use { resp ->
                    val finalUrl = resp.request.url.toString()
                    val cType = (resp.header("Content-Type") ?: "").lowercase(Locale.US)
                    val cDisp = (resp.header("Content-Disposition") ?: "").lowercase(Locale.US)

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
        val combined = "${url.lowercase(Locale.US)} $contentType $contentDisp"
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

    private fun headersForServer(server: StreamServer): MutableMap<String, String> {
        return when {
            server.headers.isNotEmpty() -> server.headers.toMutableMap()
            initialHeaders.isNotEmpty() -> initialHeaders.toMutableMap()
            else -> currentHeaders.toMutableMap()
        }
    }

    private fun startStream(
        url: String,
        headers: Map<String, String>,
        allowResume: Boolean,
        customResumeMs: Long?,
        autoPlay: Boolean = true
    ) {
        releasePlayer()
        currentUrl = url
        currentHeaders = headers.toMutableMap()
        activeVideoResolution = ""
        errorOverlay.visibility = View.GONE
        loadingSpinner.visibility = View.VISIBLE
        updateServerButtonAndInfo()
        btnQuality.text = qualityPresetButtonLabel()

        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                resolvePlayableStream(url, headers)
            }
            if (isFinishing || isDestroyed) return@launch
            prepareExoPlayer(resolved, allowResume, customResumeMs, autoPlay)
        }
    }

    private fun prepareExoPlayer(
        resolved: ResolvedStream,
        allowResume: Boolean,
        customResumeMs: Long?,
        autoPlay: Boolean
    ) {
        val playUrl = resolved.url
        val playHeaders = resolved.headers
        currentUrl = playUrl
        currentHeaders = playHeaders.toMutableMap()
        updateServerButtonAndInfo()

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
                    updateClockAndProgressViews()
                }
                if (playbackState == Player.STATE_ENDED) {
                    clearResumePosition()
                    setControlsVisible(true)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateClockAndProgressViews()
                if (!isPlaying && !isAnyModalOpen() && errorOverlay.visibility != View.VISIBLE) {
                    scheduleHideControls()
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
                val lang = currentAppLang()
                val srvName = serversList.getOrNull(currentServerIndex)?.label
                    ?: PlayerStrings.tr(lang, "السيرفر الحالي", "Serveur actuel", "Current Server")
                val reason = humanReadableErrorReason(lang, error)
                val hint = if (serversList.size > 1) {
                    PlayerStrings.tr(
                        lang,
                        "جرّب السيرفر التالي أو شغّل الفيديو عبر قارئ خارجي (VLC / MX Player).",
                        "Essayez le serveur suivant ou ouvrez avec un lecteur externe (VLC / MX Player).",
                        "Try switching to the next server or open in an external player (VLC / MX Player)."
                    )
                } else {
                    PlayerStrings.tr(
                        lang,
                        "يمكنك إعادة المحاولة أو التشغيل عبر قارئ خارجي (VLC / MX Player).",
                        "Vous pouvez réessayer ou ouvrir avec un lecteur externe (VLC / MX Player).",
                        "You can retry or open with an external player (VLC / MX Player)."
                    )
                }
                errorText.text = "$srvName\n$reason\n\n$hint"
                errorOverlay.visibility = View.VISIBLE
                setControlsVisible(false)
                btnRetry.requestFocus()
            }
        })

        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(playUrl))
        if (!resolved.mimeType.isNullOrBlank()) {
            mediaItemBuilder.setMimeType(resolved.mimeType)
        }

        val subConfigs = if (activeExternalCues.isEmpty()) {
            externalSubtitles.mapNotNull { sub ->
                val subUri = sub.localUri ?: return@mapNotNull null
                val headText = runCatching {
                    subUri.path?.let { File(it).bufferedReader().use { br -> br.readLine().orEmpty() } }.orEmpty()
                }.getOrDefault("")
                val isVtt = subUri.toString().lowercase(Locale.US).contains(".vtt") || headText.startsWith("WEBVTT", true)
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

        val lang = currentAppLang()
        if (customResumeMs != null && customResumeMs > 0L) {
            exo.seekTo(customResumeMs)
        } else if (allowResume) {
            val savedPos = getSavedResumePosition()
            if (savedPos > 10_000L) {
                exo.seekTo(savedPos)
                showSeekToast("${PlayerStrings.tr(lang, "استئناف من", "Reprise à", "Resuming at")} ${formatMs(savedPos)}")
            }
        }

        exo.repeatMode = Player.REPEAT_MODE_OFF
        exo.playWhenReady = autoPlay
        exo.setPlaybackSpeed(currentSpeed)
        exo.setMediaItem(mediaItemBuilder.build())
        exo.prepare()

        player = exo
        playerView.player = exo
        playerView.subtitleView?.visibility = View.GONE
        playerView.resizeMode = currentResizeMode
        startSubtitleSyncLoopIfReady()
        startHudLoop()
        setControlsVisible(true)
    }

    private fun humanReadableErrorReason(lang: String, error: PlaybackException): String {
        val codeName = error.errorCodeName
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> PlayerStrings.tr(
                lang,
                "رفض السيرفر الاتصال مؤقتاً أو انتهت صلاحية الرابط.",
                "Le serveur a refusé la connexion ou le lien a expiré.",
                "The server refused access or the stream link expired."
            )
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> PlayerStrings.tr(
                lang,
                "تعذر الاتصال بالإنترنت أو استغرق السيرفر وقتاً طويلاً للرد.",
                "Échec de connexion réseau ou délai dépassé.",
                "Network connection failed or the server timed out."
            )
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> PlayerStrings.tr(
                lang,
                "تنسيق الفيديو غير مدعوم أو الرابط لا يشير إلى ملف فيديو مباشر.",
                "Format vidéo non pris en charge ou lien invalide.",
                "Unsupported video format or link did not return a playable stream."
            )
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED -> PlayerStrings.tr(
                lang,
                "مشكلة في فك تشفير الفيديو على هذا الجهاز.",
                "Erreur de décodage vidéo sur cet appareil.",
                "Video decoder error on this device."
            )
            else -> "${PlayerStrings.tr(lang, "رمز الخطأ", "Code erreur", "Error code")}: $codeName"
        }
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
        val lang = currentAppLang()
        val base = PlayerStrings.qualityShort(lang, preferredQualityPreset)
        val prefix = PlayerStrings.tr(lang, "الجودة", "Qualité", "Quality")
        return if (activeVideoResolution.isNotBlank()) "$prefix: $base ($activeVideoResolution)" else "$prefix: $base"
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
        val combined = "${srv.quality} ${srv.label}".lowercase(Locale.US)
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
        val lower = url.lowercase(Locale.US)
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
        updateServerButtonAndInfo()
        if (::btnQuality.isInitialized) {
            btnQuality.text = qualityPresetButtonLabel()
        }
    }

    private fun showQualityDialog() {
        val exo = player ?: return
        val lang = currentAppLang()
        val groups = exo.currentTracks.groups
        data class QualityOption(
            val label: String,
            val subtitle: String,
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
        val activeTag = if (activeVideoResolution.isNotBlank()) {
            "${PlayerStrings.tr(lang, "الحالي", "Actuelle", "Current")}: $activeVideoResolution"
        } else ""

        options.add(QualityOption(
            PlayerStrings.tr(lang, "تلقائي Auto (أفضل جودة متاحة)", "Auto (Meilleure qualité)", "Auto (Best available)"),
            activeTag,
            "auto", Int.MAX_VALUE, null, -1
        ))
        options.add(QualityOption("4K (2160p)", PlayerStrings.tr(lang, "كحد أقصى", "Maximum", "Max cap"), "4k", 2160, null, -1))
        options.add(QualityOption("Full HD (1080p)", PlayerStrings.tr(lang, "كحد أقصى", "Maximum", "Max cap"), "fhd", 1080, null, -1))
        options.add(QualityOption("HD (720p)", PlayerStrings.tr(lang, "كحد أقصى", "Maximum", "Max cap"), "hd", 720, null, -1))
        options.add(QualityOption("SD (480p)", PlayerStrings.tr(lang, "كحد أقصى", "Maximum", "Max cap"), "sd", 480, null, -1))

        val sortedTracks = videoTracks.sortedByDescending { it.first }
        for ((h, tg, idx) in sortedTracks) {
            val fmt = tg.getFormat(idx)
            val bitrateKbps = if (fmt.bitrate > 0) "${fmt.bitrate / 1000} kbps" else ""
            options.add(QualityOption(
                "${PlayerStrings.tr(lang, "مسار مباشر", "Piste directe", "Direct Track")}: ${h}p",
                bitrateKbps,
                null, h, tg, idx
            ))
        }

        val seenServerIdx = mutableSetOf<Int>()
        serversList.forEachIndexed { idx, srv ->
            val h = extractServerHeight(srv)
            if (h != null && idx != currentServerIndex && seenServerIdx.add(idx)) {
                options.add(QualityOption(
                    "${PlayerStrings.tr(lang, "سيرفر بديل", "Serveur alternatif", "Alt Server")} (${h}p)",
                    srv.label,
                    null, h, null, -1, idx
                ))
            }
        }

        val hasMultiTrackOrServer = videoTracks.size > 1 || seenServerIdx.isNotEmpty()
        val modalItems = options.map { chosen ->
            ModalOptionItem(
                title = chosen.label,
                subtitle = chosen.subtitle,
                selected = chosen.presetKey != null && chosen.presetKey == preferredQualityPreset
            ) {
                if (chosen.serverIndex != null) {
                    val srv = serversList[chosen.serverIndex]
                    val resumeMs = exo.currentPosition
                    currentServerIndex = chosen.serverIndex
                    startStream(srv.url, headersForServer(srv), allowResume = false, customResumeMs = resumeMs)
                    showSeekToast("${PlayerStrings.tr(lang, "التبديل إلى", "Passage à", "Switching to")} ${srv.label}")
                    return@ModalOptionItem
                }

                if (chosen.presetKey != null) {
                    preferredQualityPreset = chosen.presetKey
                    getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_PLAYER_QUALITY, preferredQualityPreset)
                        .apply()

                    if (videoTracks.size <= 1) {
                        val altIdx = findBestMatchingServerForPreset(preferredQualityPreset)
                        if (altIdx != null && altIdx != currentServerIndex) {
                            val altSrv = serversList[altIdx]
                            val resumeMs = exo.currentPosition
                            currentServerIndex = altIdx
                            startStream(altSrv.url, headersForServer(altSrv), allowResume = false, customResumeMs = resumeMs)
                            showSeekToast("${chosen.label} • ${altSrv.label}")
                            return@ModalOptionItem
                        }
                    }

                    val builder = exo.trackSelectionParameters.buildUpon()
                    applyQualityPresetToBuilder(builder, preferredQualityPreset)
                    exo.trackSelectionParameters = builder.build()
                    btnQuality.text = qualityPresetButtonLabel()

                    if (!hasMultiTrackOrServer && preferredQualityPreset != "auto") {
                        val curRes = activeVideoResolution.ifBlank { PlayerStrings.tr(lang, "ثابتة", "Fixe", "Fixed") }
                        showSeekToast(PlayerStrings.tr(
                            lang,
                            "تنبيه: هذا البث بجودة ثابتة ($curRes) بدون مسارات متعددة",
                            "Flux à qualité unique ($curRes) sans multi-pistes",
                            "Single-quality stream ($curRes) without adaptive tracks"
                        ))
                    } else {
                        showSeekToast("${PlayerStrings.tr(lang, "تم ضبط الجودة", "Qualité réglée", "Quality set")}: ${chosen.label}")
                    }
                } else if (chosen.group != null) {
                    val builder = exo.trackSelectionParameters.buildUpon()
                        .clearVideoSizeConstraints()
                        .setOverrideForType(TrackSelectionOverride(chosen.group, chosen.trackIndex))
                    exo.trackSelectionParameters = builder.build()
                    btnQuality.text = "${PlayerStrings.tr(lang, "الجودة", "Qualité", "Quality")}: ${chosen.height}p"
                    showSeekToast("${chosen.height}p")
                }
            }
        }

        val modalTitle = "${PlayerStrings.tr(lang, "جودة الفيديو", "Qualité vidéo", "Video Quality")} ${if (activeVideoResolution.isNotBlank()) "($activeVideoResolution)" else ""}".trim()
        showDarkOptionListOverlay(modalTitle, null, modalItems)
    }

    private fun showServersDialog() {
        val lang = currentAppLang()
        if (serversList.isEmpty()) {
            showSeekToast(PlayerStrings.tr(lang, "لا توجد سيرفرات إضافية", "Aucun autre serveur", "No additional servers"))
            return
        }
        val items = serversList.mapIndexed { idx, s ->
            val qualityBadge = if (s.quality.isNotBlank()) s.quality else PlayerStrings.tr(lang, "افتراضي", "Standard", "Default")
            ModalOptionItem(
                title = "${idx + 1}. ${s.label}",
                subtitle = qualityBadge,
                selected = idx == currentServerIndex
            ) {
                val resumeMs = player?.currentPosition?.takeIf { it > 10_000L }
                currentServerIndex = idx
                startStream(s.url, headersForServer(s), allowResume = false, customResumeMs = resumeMs)
                showSeekToast("${PlayerStrings.tr(lang, "السيرفر", "Serveur", "Server")}: ${s.label}")
            }
        }
        showDarkOptionListOverlay(
            title = PlayerStrings.tr(lang, "تبديل السيرفر", "Changer de serveur", "Switch Server"),
            subtitle = PlayerStrings.tr(lang, "اختر السيرفر المناسب للبث", "Choisissez une source de lecture", "Select a playback source"),
            items = items
        )
    }

    private fun switchToNextServer() {
        if (serversList.size <= 1) return
        val lang = currentAppLang()
        val resumeMs = player?.currentPosition?.takeIf { it > 10_000L }
        currentServerIndex = (currentServerIndex + 1) % serversList.size
        val next = serversList[currentServerIndex]
        startStream(next.url, headersForServer(next), allowResume = false, customResumeMs = resumeMs)
        showSeekToast("${PlayerStrings.tr(lang, "جاري تجربة", "Chargement", "Trying")}: ${next.label}")
    }

    private fun switchToPrevServer() {
        if (serversList.size <= 1) return
        val lang = currentAppLang()
        val resumeMs = player?.currentPosition?.takeIf { it > 10_000L }
        currentServerIndex = if (currentServerIndex - 1 < 0) serversList.size - 1 else currentServerIndex - 1
        val prev = serversList[currentServerIndex]
        startStream(prev.url, headersForServer(prev), allowResume = false, customResumeMs = resumeMs)
        showSeekToast("${PlayerStrings.tr(lang, "جاري تجربة", "Chargement", "Trying")}: ${prev.label}")
    }

    private fun showSpeedDialog() {
        val lang = currentAppLang()
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val normalLbl = PlayerStrings.tr(lang, "عادي", "Normal", "Normal")
        val items = speeds.map { spd ->
            val lbl = if (spd == 1.0f) "1.0x ($normalLbl)" else "${spd}x"
            ModalOptionItem(
                title = lbl,
                selected = kotlin.math.abs(currentSpeed - spd) < 0.01f
            ) {
                currentSpeed = spd
                player?.setPlaybackSpeed(currentSpeed)
                btnSpeed.text = "${PlayerStrings.tr(lang, "السرعة", "Vitesse", "Speed")}: ${currentSpeed}x"
                showSeekToast("${PlayerStrings.tr(lang, "السرعة", "Vitesse", "Speed")} ${currentSpeed}x")
            }
        }
        showDarkOptionListOverlay(
            title = PlayerStrings.tr(lang, "سرعة التشغيل", "Vitesse de lecture", "Playback Speed"),
            subtitle = null,
            items = items
        )
    }

    private fun cycleAspectRatio() {
        val lang = currentAppLang()
        currentResizeMode = when (currentResizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        playerView.resizeMode = currentResizeMode
        val label = PlayerStrings.aspectLabel(lang, currentResizeMode)
        btnAspect.text = "⛶ $label"
        showSeekToast("${PlayerStrings.tr(lang, "الأبعاد", "Format", "Aspect")}: $label")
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
        if (pos > 0L) savedPosBeforeLifecycleStop = pos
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
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (optionListOverlay.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                closeOptionListOverlay()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        if (playerSettingsOverlay.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                closePlayerSettingsOverlay()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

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
            val bottomFocused = hasFocusInside(bottomOverlay)
            val anyControlFocused = topFocused || bottomFocused

            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (!controlsVisible) {
                        showControlsTemporarily(btnPlayPause)
                        return true
                    }
                    if (bottomFocused && playerSeekBar.hasFocus()) {
                        btnBackTop.requestFocus()
                        scheduleHideControls()
                        return true
                    }
                    if (bottomFocused && !playerSeekBar.hasFocus()) {
                        playerSeekBar.requestFocus()
                        scheduleHideControls()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (!controlsVisible) {
                        showControlsTemporarily(btnPlayPause)
                        return true
                    }
                    if (topFocused) {
                        playerSeekBar.requestFocus()
                        scheduleHideControls()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (!controlsVisible || (!anyControlFocused)) {
                        seekByDeltaMs(-10_000L)
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (!controlsVisible || (!anyControlFocused)) {
                        seekByDeltaMs(10_000L)
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER -> {
                    if (!controlsVisible || !anyControlFocused) {
                        togglePlayPause()
                        showControlsTemporarily(btnPlayPause)
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    togglePlayPause()
                    showControlsTemporarily(btnPlayPause)
                    return true
                }
                KeyEvent.KEYCODE_MENU -> {
                    showControlsTemporarily(btnPlayerSettings)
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
        if (optionListOverlay.visibility == View.VISIBLE) {
            closeOptionListOverlay()
            return
        }
        if (playerSettingsOverlay.visibility == View.VISIBLE) {
            closePlayerSettingsOverlay()
            return
        }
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
        if (controlsVisible || hasFocusInside(topOverlay) || hasFocusInside(bottomOverlay)) {
            setControlsVisible(false)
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

    private fun startHudLoop() {
        handler.removeCallbacks(playerProgressHudRunnable)
        handler.post(playerProgressHudRunnable)
    }

    private fun releasePlayer() {
        saveResumePosition()
        handler.removeCallbacksAndMessages(null)
        if (::customSubtitleOverlay.isInitialized) customSubtitleOverlay.clear()
        if (::playerView.isInitialized) playerView.player = null
        player?.release()
        player = null
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        playerAppearance = loadAppearanceConfig()
        applyAppearanceAndLocalization()

        if (isResumingFromStop && currentUrl.isNotBlank() && !isFinishing && !isDestroyed) {
            isResumingFromStop = false
            val resumeAt = savedPosBeforeLifecycleStop.takeIf { it > 0L }
                ?: getSavedResumePosition().takeIf { it > 0L }
            val shouldAutoPlay = !returnedFromExternalPlayer
            returnedFromExternalPlayer = false
            startStream(
                url = currentUrl,
                headers = currentHeaders,
                allowResume = true,
                customResumeMs = resumeAt,
                autoPlay = shouldAutoPlay
            )
            if (activeSubtitleCandidate != null && subtitleStyleConfig.enabled && activeExternalCues.isEmpty()) {
                activateExternalSubtitle(activeSubtitleCandidate!!, silent = true)
            }
            if (!shouldAutoPlay) {
                showControlsTemporarily(btnPlayPause)
            }
        } else {
            startHudLoop()
            startSubtitleSyncLoopIfReady()
        }
    }

    override fun onPause() {
        super.onPause()
        saveResumePosition()
        player?.pause()
        handler.removeCallbacks(playerProgressHudRunnable)
        handler.removeCallbacks(subtitleSyncRunnable)
    }

    override fun onStop() {
        super.onStop()
        isResumingFromStop = true
        releasePlayer()
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayer()
    }
}
