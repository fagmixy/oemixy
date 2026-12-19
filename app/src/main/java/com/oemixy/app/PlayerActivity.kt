package com.oemixy.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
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
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "OEMixyPlayer"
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
        private const val KEY_SHOW_CLOCK_24H = "player_show_clock_24h"
        private const val KEY_SHOW_MOVIE_TIME = "player_show_movie_time"
        private const val KEY_PLAYER_BG_ALPHA = "player_ui_bg_alpha"
        private const val KEY_PLAYER_THEME_MODE = "player_ui_theme_mode"
        private const val KEY_SUB_FONT_SCALE_PCT = "player_sub_font_scale_pct"

        private const val AUTO_HIDE_DELAY_MS = 10_000L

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
            if (scheme !in setOf("http", "https", "rtsp", "rtmp", "content", "file")) return false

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
                    if (key.isNotBlank() && valClean.isNotBlank() &&
                        !key.equals("User-Agent", true) && !key.equals("Referer", true)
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
                    if (key.isNotBlank() && valClean.isNotBlank() &&
                        !key.equals("User-Agent", true) && !key.equals("Referer", true)
                    ) {
                        putString(key, valClean)
                    }
                }
            }

            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(parsedUri, mime)
                putExtra("title", title.ifBlank { "OEMixy Video" })
                putExtra("headers", headerArray)
                putExtra("android.media.intent.extra.HTTP_HEADERS", headerBundle)
                putExtra("return_result", false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val appLang = context.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .getString(KEY_APP_LANG, "ar") ?: "ar"
            val chooserLabel = when (appLang) {
                "fr" -> "Ouvrir avec un lecteur externe (VLC / MX Player)"
                "en" -> "Open with external player (VLC / MX Player)"
                else -> "تشغيل بواسطة قارئ خارجي (VLC / MX Player)"
            }

            return try {
                val pm = context.packageManager
                if (viewIntent.resolveActivity(pm) == null) return false
                context.startActivity(Intent.createChooser(viewIntent, chooserLabel).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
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
        val headers: Map<String, String>,
        val useScopedSslFallback: Boolean = false
    )

    data class ModalOptionItem(
        val title: String,
        val subtitle: String = "",
        val selected: Boolean = false,
        val onSelect: () -> Unit
    )

    private object PlayerStrings {
        fun tr(lang: String, ar: String, fr: String, en: String): String = when (lang) {
            "fr" -> fr
            "en" -> en
            else -> ar
        }

        fun qualityBadge(preset: String): String = when (preset) {
            "4k" -> "4K"
            "fhd" -> "FHD"
            "hd" -> "HD"
            "sd" -> "SD"
            else -> "AUTO"
        }

        fun aspectLabel(lang: String, mode: Int): String = when (mode) {
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> tr(lang, "ملء الشاشة", "Remplir", "Fill")
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> tr(lang, "تكبير", "Zoom", "Zoom")
            else -> tr(lang, "ملائم", "Ajusté", "Fit")
        }
    }

    /** Crisp vector-drawn icon button for Android TV (no bitmap blurring). */
    private class PlayerIconView(context: Context, private val kind: Kind) : FrameLayout(context) {
        enum class Kind { REWIND_10, PLAY, PAUSE, FORWARD_10, VOLUME_ON, VOLUME_OFF, CLOUD, ASPECT }

        private var activeKind: Kind = kind
        private var strokeColor = Color.WHITE
        private var isCircleStyle = true
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val path = Path()
        private val arcRect = RectF()

        init {
            setWillNotDraw(false)
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
        }

        fun setIconKind(newKind: Kind) {
            if (activeKind != newKind) {
                activeKind = newKind
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val s = minOf(width, height).toFloat()
            paint.color = strokeColor
            fillPaint.color = strokeColor
            textPaint.color = strokeColor

            when (activeKind) {
                Kind.PLAY -> {
                    val r = s * 0.28f
                    path.reset()
                    path.moveTo(cx - r * 0.58f, cy - r * 0.92f)
                    path.lineTo(cx + r * 0.96f, cy)
                    path.lineTo(cx - r * 0.58f, cy + r * 0.92f)
                    path.close()
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = s * 0.055f
                    canvas.drawPath(path, paint)
                }
                Kind.PAUSE -> {
                    val bw = s * 0.11f
                    val bh = s * 0.42f
                    val gap = s * 0.13f
                    val rad = bw * 0.35f
                    canvas.drawRoundRect(cx - gap - bw, cy - bh / 2f, cx - gap, cy + bh / 2f, rad, rad, fillPaint)
                    canvas.drawRoundRect(cx + gap, cy - bh / 2f, cx + gap + bw, cy + bh / 2f, rad, rad, fillPaint)
                }
                Kind.REWIND_10, Kind.FORWARD_10 -> {
                    val isFwd = activeKind == Kind.FORWARD_10
                    val r = s * 0.28f
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = s * 0.055f
                    arcRect.set(cx - r, cy - r + s * 0.03f, cx + r, cy + r + s * 0.03f)
                    val startA = if (isFwd) -90f else 270f
                    val sweepA = if (isFwd) 295f else -295f
                    canvas.drawArc(arcRect, startA, sweepA, false, paint)
                    // Arrow tip
                    val tipX = cx + (if (isFwd) r * 0.12f else -r * 0.12f)
                    val tipY = cy - r + s * 0.03f
                    val dir = if (isFwd) 1f else -1f
                    path.reset()
                    path.moveTo(tipX + dir * s * 0.08f, tipY - s * 0.09f)
                    path.lineTo(tipX - dir * s * 0.05f, tipY + s * 0.01f)
                    path.lineTo(tipX + dir * s * 0.08f, tipY + s * 0.09f)
                    canvas.drawPath(path, paint)
                    textPaint.textSize = s * 0.17f
                    canvas.drawText(if (isFwd) "+10s" else "-10s", cx, cy + s * 0.10f, textPaint)
                }
                Kind.VOLUME_ON, Kind.VOLUME_OFF -> {
                    val u = s * 0.11f
                    path.reset()
                    path.moveTo(cx - u * 2.1f, cy - u * 0.9f)
                    path.lineTo(cx - u * 1.1f, cy - u * 0.9f)
                    path.lineTo(cx + u * 0.1f, cy - u * 1.9f)
                    path.lineTo(cx + u * 0.1f, cy + u * 1.9f)
                    path.lineTo(cx - u * 1.1f, cy + u * 0.9f)
                    path.lineTo(cx - u * 2.1f, cy + u * 0.9f)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = s * 0.06f
                    if (activeKind == Kind.VOLUME_ON) {
                        arcRect.set(cx - u * 0.2f, cy - u * 1.1f, cx + u * 1.2f, cy + u * 1.1f)
                        canvas.drawArc(arcRect, -55f, 110f, false, paint)
                        arcRect.set(cx - u * 0.2f, cy - u * 1.9f, cx + u * 2.1f, cy + u * 1.9f)
                        canvas.drawArc(arcRect, -55f, 110f, false, paint)
                    } else {
                        canvas.drawLine(cx + u * 0.8f, cy - u * 0.8f, cx + u * 2.1f, cy + u * 0.8f, paint)
                        canvas.drawLine(cx + u * 2.1f, cy - u * 0.8f, cx + u * 0.8f, cy + u * 0.8f, paint)
                    }
                }
                Kind.CLOUD -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = s * 0.065f
                    val u = s * 0.11f
                    path.reset()
                    path.moveTo(cx - u * 2.0f, cy + u * 1.2f)
                    path.lineTo(cx + u * 2.0f, cy + u * 1.2f)
                    path.cubicTo(cx + u * 3.1f, cy + u * 1.2f, cx + u * 3.1f, cy - u * 0.5f, cx + u * 1.8f, cy - u * 0.5f)
                    path.cubicTo(cx + u * 1.6f, cy - u * 2.0f, cx - u * 0.6f, cy - u * 2.1f, cx - u * 1.0f, cy - u * 0.7f)
                    path.cubicTo(cx - u * 2.9f, cy - u * 0.9f, cx - u * 3.1f, cy + u * 1.2f, cx - u * 2.0f, cy + u * 1.2f)
                    canvas.drawPath(path, paint)
                }
                Kind.ASPECT -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = s * 0.06f
                    val w = s * 0.28f
                    val h = s * 0.10f
                    canvas.drawLine(cx - w, cy, cx + w, cy, paint)
                    path.reset()
                    path.moveTo(cx - w + h, cy - h)
                    path.lineTo(cx - w, cy)
                    path.lineTo(cx - w + h, cy + h)
                    path.moveTo(cx + w - h, cy - h)
                    path.lineTo(cx + w, cy)
                    path.lineTo(cx + w - h, cy + h)
                    canvas.drawPath(path, paint)
                }
            }
        }
    }

    private var player: ExoPlayer? = null
    private lateinit var audioManager: AudioManager
    private lateinit var rootLayout: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var customSubtitleOverlay: CustomSubtitleOverlayView
    private lateinit var loadingSpinner: ProgressBar

    // Top transparent corners (NO background, NO border)
    private lateinit var hudMovieTimeText: TextView
    private lateinit var hudClockText: TextView

    // Center transparent icon-only buttons
    private lateinit var centerControlsRow: LinearLayout
    private lateinit var btnRewind10: PlayerIconView
    private lateinit var btnPlayPause: PlayerIconView
    private lateinit var btnForward10: PlayerIconView
    private lateinit var btnMute: PlayerIconView

    // Bottom minimalist bar: Seekbar left + exact right icon pills (Cloud, FHD, CC, 1.0X, ↔, EXO)
    private lateinit var bottomOverlay: LinearLayout
    private lateinit var playerSeekBar: SeekBar
    private lateinit var btnServers: PlayerIconView
    private lateinit var btnQuality: Button
    private lateinit var btnCC: Button
    private lateinit var btnSpeed: Button
    private lateinit var btnAspect: PlayerIconView
    private lateinit var btnExoPicker: Button

    // Simplified 4-row CC popover (centered just above bottom bar)
    private lateinit var ccPopoverOverlay: FrameLayout
    private lateinit var ccPopoverCard: LinearLayout
    private lateinit var ccLangRow: LinearLayout
    private lateinit var ccLangLabel: TextView
    private lateinit var ccSyncMinus: Button
    private lateinit var ccSyncValue: TextView
    private lateinit var ccSyncPlus: Button
    private lateinit var ccDownloadRow: LinearLayout
    private lateinit var ccDownloadLabel: TextView
    private lateinit var ccTranslateRow: LinearLayout
    private lateinit var ccTranslateLabel: TextView

    // Subtitle Search/Download Picker Overlay (keeps Appliquer / Annuler)
    private lateinit var subtitlePickerOverlay: FrameLayout
    private lateinit var subtitlePickerCard: LinearLayout
    private lateinit var subtitlePickerTitle: TextView
    private lateinit var subtitlePickerStatus: TextView
    private lateinit var subtitlePickerContainer: LinearLayout
    private lateinit var btnPickerApply: Button
    private lateinit var btnPickerCancel: Button

    // Shared dark option picker (Servers, Quality, Speed, Language, EXO Internal/External)
    private lateinit var optionListOverlay: FrameLayout
    private lateinit var optionListCard: LinearLayout
    private lateinit var optionListTitle: TextView
    private lateinit var optionListSubtitle: TextView
    private lateinit var optionListContainer: LinearLayout
    private lateinit var btnOptionListClose: Button

    private lateinit var seekToast: TextView
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var btnRetry: Button
    private lateinit var btnNextServerError: Button
    private lateinit var btnErrorExternal: Button
    private lateinit var btnErrorBack: Button

    // Playback & headers state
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

    // App-Settings-only player appearance preferences
    private var showClock24h = true
    private var showMovieTime = true
    private var panelOpacityPct = 86
    private var panelThemeMode = "dark"
    private var preferredQualityPreset = "auto"

    private var currentServerIndex = 0
    private var currentResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private var currentSpeed = 1.0f
    private var activeVideoResolution = ""
    private var isMuted = false
    private var controlsVisible = true
    private var isUserScrubbing = false
    private var isResumingFromStop = false
    private var returnedFromExternalPlayer = false
    private var savedPosBeforeLifecycleStop = 0L
    private var lastFocusedBeforeModal: View? = null

    private val clockFormat = SimpleDateFormat("HH:mm", Locale.US)

    // Single shared lazy OkHttpClient + scoped stream-only SSL fallback client
    @Volatile
    private var activeRequestHeaders: Map<String, String> = emptyMap()

    private val sharedCookieJar = object : CookieJar {
        private val cm get() = runCatching { CookieManager.getInstance() }.getOrNull()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val u = url.toString()
            for (c in cookies) cm?.setCookie(u, "${c.name}=${c.value}; path=${c.path}")
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val raw = runCatching { cm?.getCookie(url.toString()) }.getOrNull().orEmpty()
            if (raw.isBlank()) return emptyList()
            return raw.split(";").mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val name = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim()
                if (name.isEmpty()) return@mapNotNull null
                Cookie.Builder().name(name).value(value).domain(url.host).path("/").build()
            }
        }
    }

    private fun buildStreamClient(allowLegacySslFallback: Boolean): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .cookieJar(sharedCookieJar)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val headers = activeRequestHeaders
                val ua = headers["User-Agent"] ?: headers["user-agent"] ?: DEFAULT_UA
                val ref = headers["Referer"] ?: headers["referer"]
                val reqBuilder = chain.request().newBuilder()
                    .header("User-Agent", ua)
                    .header("Accept", "*/*")
                if (!ref.isNullOrBlank()) reqBuilder.header("Referer", ref)
                for ((k, v) in headers) {
                    if (!k.equals("User-Agent", true) && !k.equals("Referer", true) && v.isNotBlank()) {
                        reqBuilder.header(k, v)
                    }
                }
                chain.proceed(reqBuilder.build())
            }

        if (allowLegacySslFallback) {
            // Strictly scoped fallback ONLY for legacy/mirror video stream hosts inside PlayerActivity
            val trustAll = arrayOf<TrustManager>(
                @SuppressLint("CustomX509TrustManager")
                object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
            )
            val ssl = SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
            builder.sslSocketFactory(ssl.socketFactory, trustAll[0] as X509TrustManager)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    private val strictStreamClient: OkHttpClient by lazy { buildStreamClient(allowLegacySslFallback = false) }
    private val legacyFallbackStreamClient: OkHttpClient by lazy { buildStreamClient(allowLegacySslFallback = true) }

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

    private val hudRunnable = object : Runnable {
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
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        hideSystemBars()

        loadAppSettings()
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
        updateLocalizedLabels()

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

    private fun currentAppLang(): String {
        return getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).getString(KEY_APP_LANG, "ar") ?: "ar"
    }

    private fun loadAppSettings() {
        val prefs = getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
        subtitleStyleConfig = SubtitleManager.getStyleConfig(this)
        preferredQualityPreset = prefs.getString(KEY_PLAYER_QUALITY, "auto") ?: "auto"
        showClock24h = prefs.getBoolean(KEY_SHOW_CLOCK_24H, true)
        showMovieTime = prefs.getBoolean(KEY_SHOW_MOVIE_TIME, true)
        panelOpacityPct = prefs.getInt(KEY_PLAYER_BG_ALPHA, 86).coerceIn(45, 96)
        panelThemeMode = prefs.getString(KEY_PLAYER_THEME_MODE, "dark") ?: "dark"
    }

    private fun panelBgColor(): Int {
        val alpha = ((panelOpacityPct / 100f) * 255f).toInt().coerceIn(115, 248)
        return when (panelThemeMode) {
            "slate" -> Color.argb(alpha, 20, 26, 36)
            "glass" -> Color.argb((alpha * 0.85f).toInt().coerceIn(95, 215), 14, 18, 26)
            else -> Color.argb(alpha, 15, 17, 22)
        }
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
            isFocusable = false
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
            indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
            visibility = View.VISIBLE
            layoutParams = FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER)
        }

        // Top-left Movie Time (NO background, NO border)
        hudMovieTimeText = TextView(this).apply {
            text = "00:00:00 / 00:00:00"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            fontFeatureSettings = "tnum"
            setShadowLayer(5f, 0f, 1.5f, Color.parseColor("#B0000000"))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                topMargin = dp(20)
                marginStart = dp(28)
            }
        }

        // Top-right 24-hour Clock (NO background, NO border)
        hudClockText = TextView(this).apply {
            text = clockFormat.format(Date())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            setShadowLayer(5f, 0f, 1.5f, Color.parseColor("#B0000000"))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(18)
                marginEnd = dp(28)
            }
        }

        // Center transparent icon-only buttons (-10s, ▶/❚❚, +10s, 🔊)
        centerControlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        btnRewind10 = createIconControl(PlayerIconView.Kind.REWIND_10, dp(52), dp(52)) {
            seekByDeltaMs(-10_000L)
            resetAutoHideTimer()
        }
        btnPlayPause = createIconControl(PlayerIconView.Kind.PAUSE, dp(68), dp(68), radiusDp = 12) {
            togglePlayPause()
            resetAutoHideTimer()
        }
        btnForward10 = createIconControl(PlayerIconView.Kind.FORWARD_10, dp(52), dp(52)) {
            seekByDeltaMs(10_000L)
            resetAutoHideTimer()
        }
        btnMute = createIconControl(PlayerIconView.Kind.VOLUME_ON, dp(48), dp(48)) {
            toggleMute()
            resetAutoHideTimer()
        }

        centerControlsRow.addView(btnRewind10, iconLp(dp(52), dp(52), endMargin = dp(18)))
        centerControlsRow.addView(btnPlayPause, iconLp(dp(68), dp(68), endMargin = dp(18)))
        centerControlsRow.addView(btnForward10, iconLp(dp(52), dp(52), endMargin = dp(18)))
        centerControlsRow.addView(btnMute, iconLp(dp(48), dp(48), endMargin = 0))

        // Bottom minimalist bar: thin white seekbar left + right icon pills in exact order
        bottomOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(26), dp(28), dp(26), dp(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.parseColor("#B8000000"), Color.parseColor("#44000000"), Color.TRANSPARENT)
            )
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        playerSeekBar = SeekBar(this).apply {
            max = 1000
            progress = 0
            isFocusable = true
            isFocusableInTouchMode = true
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            secondaryProgressTintList = ColorStateList.valueOf(Color.parseColor("#66FFFFFF"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#44FFFFFF"))
            thumb = ShapeDrawable(OvalShape()).apply {
                intrinsicWidth = dp(14)
                intrinsicHeight = dp(14)
                paint.color = Color.WHITE
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(18) }
            setOnFocusChangeListener { v, hasFocus ->
                v.scaleY = if (hasFocus) 1.35f else 1.0f
                if (hasFocus) {
                    showControlsTemporarily()
                }
            }
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        seekByDeltaMs(10_000L); resetAutoHideTimer(); return@setOnKeyListener true
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        seekByDeltaMs(-10_000L); resetAutoHideTimer(); return@setOnKeyListener true
                    }
                }
                false
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val exo = player ?: return
                        if (exo.duration > 0L) {
                            val targetMs = (exo.duration * (progress / 1000.0)).toLong()
                            hudMovieTimeText.text = "${formatHms(targetMs)} / ${formatHms(exo.duration)}"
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
                    resetAutoHideTimer()
                }
            })
        }

        // Exact order from approved mockup: ☁ · FHD · CC · 1.0X · ↔ · EXO
        btnServers = createIconControl(PlayerIconView.Kind.CLOUD, dp(42), dp(36), radiusDp = 8) {
            showServersDialog()
        }
        btnQuality = createPillButton(PlayerStrings.qualityBadge(preferredQualityPreset)) {
            showQualityDialog()
        }
        btnCC = createPillButton("CC") {
            toggleCcPopover()
        }
        btnSpeed = createPillButton("1.0X") {
            showSpeedDialog()
        }
        btnAspect = createIconControl(PlayerIconView.Kind.ASPECT, dp(40), dp(30), radiusDp = 6, bordered = true) {
            cycleAspectRatio()
            resetAutoHideTimer()
        }
        btnExoPicker = createPillButton("EXO") {
            showPlayerModePickerDialog()
        }

        bottomOverlay.addView(playerSeekBar)
        bottomOverlay.addView(btnServers, iconLp(dp(42), dp(36), endMargin = dp(8)))
        bottomOverlay.addView(btnQuality, pillLp(endMargin = dp(8)))
        bottomOverlay.addView(btnCC, pillLp(endMargin = dp(8)))
        bottomOverlay.addView(btnSpeed, pillLp(endMargin = dp(8)))
        bottomOverlay.addView(btnAspect, iconLp(dp(40), dp(30), endMargin = dp(8)))
        bottomOverlay.addView(btnExoPicker, pillLp(endMargin = 0))

        setupCcPopoverOverlay()
        setupSubtitlePickerOverlay()
        setupOptionListOverlay()

        seekToast = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(18), dp(9), dp(18), dp(9))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DD0F1218"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#55FFFFFF"))
            }
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            ).apply { bottomMargin = dp(90) }
        }

        setupErrorOverlay()

        rootLayout.addView(playerView)
        rootLayout.addView(customSubtitleOverlay)
        rootLayout.addView(loadingSpinner)
        rootLayout.addView(hudMovieTimeText)
        rootLayout.addView(hudClockText)
        rootLayout.addView(centerControlsRow)
        rootLayout.addView(bottomOverlay)
        rootLayout.addView(ccPopoverOverlay)
        rootLayout.addView(subtitlePickerOverlay)
        rootLayout.addView(optionListOverlay)
        rootLayout.addView(seekToast)
        rootLayout.addView(errorOverlay)
        setContentView(rootLayout)

        btnPlayPause.requestFocus()
    }

    private fun setupCcPopoverOverlay() {
        ccPopoverOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { closeCcPopover() }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        ccPopoverCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                setColor(panelBgColor())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(290), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply {
                bottomMargin = dp(76)
            }
        }

        // Row 1: Language
        ccLangRow = createPopoverRow("🌐") {
            closeCcPopover()
            showSubtitleLanguageDialog()
        }.also { row ->
            ccLangLabel = row.getChildAt(1) as TextView
        }

        // Row 2: Sync Offset (-100ms  0.0s  +100ms)
        val syncRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val syncIcon = TextView(this).apply {
            text = "⏱"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, 0, dp(8), 0)
        }
        ccSyncMinus = createSyncChip("-100ms") { adjustSubtitleOffset(-100L) }
        ccSyncValue = TextView(this).apply {
            text = formatOffsetSec(subtitleOffsetMs)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
            isFocusable = true
            setOnClickListener { adjustSubtitleOffset(-subtitleOffsetMs) }
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
        }
        ccSyncPlus = createSyncChip("+100ms") { adjustSubtitleOffset(100L) }
        syncRow.addView(syncIcon)
        syncRow.addView(ccSyncMinus)
        syncRow.addView(ccSyncValue)
        syncRow.addView(ccSyncPlus)

        // Row 3: Download Subtitles
        ccDownloadRow = createPopoverRow("⬇") {
            closeCcPopover()
            openSubtitlePickerOverlay()
        }.also { row ->
            ccDownloadLabel = row.getChildAt(1) as TextView
        }

        // Row 4: Auto-Translate -> AR
        ccTranslateRow = createPopoverRow("✨") {
            closeCcPopover()
            triggerAutoTranslateToArabic()
        }.also { row ->
            ccTranslateLabel = row.getChildAt(1) as TextView
        }

        ccPopoverCard.addView(ccLangRow)
        ccPopoverCard.addView(syncRow)
        ccPopoverCard.addView(ccDownloadRow)
        ccPopoverCard.addView(ccTranslateRow)
        ccPopoverOverlay.addView(ccPopoverCard)
    }

    private fun createPopoverRow(iconText: String, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                bottomMargin = dp(2)
            }
            val normal = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(9).toFloat()
            }
            val focused = GradientDrawable().apply {
                setColor(Color.parseColor("#2AFFFFFF"))
                cornerRadius = dp(9).toFloat()
                setStroke(dp(2), Color.parseColor("#F5B942"))
            }
            background = normal
            setOnFocusChangeListener { v, hasFocus -> v.background = if (hasFocus) focused else normal }
            setOnClickListener { onClick() }
        }
        val icon = TextView(this).apply {
            text = iconText
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(0, 0, dp(10), 0)
        }
        val label = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(icon)
        row.addView(label)
        return row
    }

    private fun createSyncChip(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8), 0, dp(8), 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(36)
            minimumHeight = dp(36)
            val normal = GradientDrawable().apply {
                setColor(Color.parseColor("#18FFFFFF"))
                cornerRadius = dp(7).toFloat()
            }
            val focused = GradientDrawable().apply {
                setColor(Color.parseColor("#2E3748"))
                cornerRadius = dp(7).toFloat()
                setStroke(dp(2), Color.parseColor("#F5B942"))
            }
            background = normal
            setOnFocusChangeListener { v, hasFocus ->
                v.background = if (hasFocus) focused else normal
                (v as? Button)?.setTextColor(if (hasFocus) Color.WHITE else Color.parseColor("#CBD5E1"))
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36))
        }
    }

    private fun setupSubtitlePickerOverlay() {
        subtitlePickerOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#DA04060A"))
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        subtitlePickerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = GradientDrawable().apply {
                setColor(panelBgColor())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            val w = (resources.displayMetrics.widthPixels * 0.80f).toInt().coerceIn(dp(340), dp(760))
            val h = (resources.displayMetrics.heightPixels * 0.82f).toInt().coerceIn(dp(300), dp(600))
            layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }

        subtitlePickerTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }

        subtitlePickerStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, 0, 0, dp(10))
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        subtitlePickerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(subtitlePickerContainer)

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }

        btnPickerCancel = createModalActionButton("Annuler") {
            closeSubtitlePickerOverlay()
        }
        btnPickerApply = createModalActionButton("Appliquer", primary = true) {
            val chosen = pendingPickedSubtitle
            val lang = currentAppLang()
            if (chosen == null) {
                showSeekToast(PlayerStrings.tr(lang, "اختر ملف ترجمة أولاً", "Sélectionnez d'abord un sous-titre", "Select a subtitle file first"))
                return@createModalActionButton
            }
            closeSubtitlePickerOverlay()
            activateExternalSubtitle(chosen, silent = false)
        }

        actionsRow.addView(btnPickerCancel)
        actionsRow.addView(btnPickerApply)

        subtitlePickerCard.addView(subtitlePickerTitle)
        subtitlePickerCard.addView(subtitlePickerStatus)
        subtitlePickerCard.addView(scroll)
        subtitlePickerCard.addView(actionsRow)
        subtitlePickerOverlay.addView(subtitlePickerCard)
    }

    private fun setupOptionListOverlay() {
        optionListOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#D604060A"))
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
            background = GradientDrawable().apply {
                setColor(panelBgColor())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            val w = (resources.displayMetrics.widthPixels * 0.62f).toInt().coerceIn(dp(300), dp(620))
            layoutParams = FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        optionListTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnOptionListClose = createModalActionButton("✕") { closeOptionListOverlay() }
        headerRow.addView(optionListTitle)
        headerRow.addView(btnOptionListClose)

        optionListSubtitle = TextView(this).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, 0, 0, dp(10))
            visibility = View.GONE
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        optionListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(optionListContainer)

        optionListCard.addView(headerRow)
        optionListCard.addView(optionListSubtitle)
        optionListCard.addView(scroll)
        optionListOverlay.addView(optionListCard)
    }

    private fun setupErrorOverlay() {
        errorOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#EB04060A"))
            isClickable = true
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(26), dp(22), dp(26), dp(22))
            background = GradientDrawable().apply {
                setColor(panelBgColor())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#F5B942"))
            }
            layoutParams = LinearLayout.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.72f).toInt().coerceIn(dp(300), dp(640)),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        errorText = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(18))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val lang = currentAppLang()
        btnRetry = createModalActionButton(PlayerStrings.tr(lang, "إعادة", "Réessayer", "Retry"), primary = true) {
            errorOverlay.visibility = View.GONE
            startStream(currentUrl, currentHeaders, allowResume = true, customResumeMs = null)
        }
        btnNextServerError = createModalActionButton(PlayerStrings.tr(lang, "السيرفر التالي", "Serveur suiv.", "Next Server")) {
            switchToNextServer()
        }
        btnErrorExternal = createModalActionButton("VLC / MX") {
            openInExternalPlayer()
        }
        btnErrorBack = createModalActionButton(PlayerStrings.tr(lang, "رجوع", "Retour", "Back")) {
            releasePlayer(); finish()
        }
        row.addView(btnRetry)
        row.addView(btnNextServerError)
        row.addView(btnErrorExternal)
        row.addView(btnErrorBack)
        card.addView(errorText)
        card.addView(row)
        errorOverlay.addView(card)
    }

    private fun createIconControl(
        kind: PlayerIconView.Kind,
        w: Int,
        h: Int,
        radiusDp: Int = 10,
        bordered: Boolean = false,
        onClick: () -> Unit
    ): PlayerIconView {
        return PlayerIconView(this, kind).apply {
            val normalBg = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(radiusDp).toFloat()
                if (bordered) setStroke(dp(1), Color.parseColor("#B3FFFFFF"))
            }
            val focusedBg = GradientDrawable().apply {
                setColor(Color.parseColor("#24000000"))
                cornerRadius = dp(radiusDp).toFloat()
                setStroke(dp(2), Color.parseColor("#F5B942"))
            }
            background = normalBg
            setOnFocusChangeListener { v, hasFocus ->
                v.background = if (hasFocus) focusedBg else normalBg
                if (hasFocus) showControlsTemporarily()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun createPillButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            isFocusable = true
            isFocusableInTouchMode = true
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            minWidth = dp(40)
            minimumWidth = dp(40)
            minHeight = dp(30)
            minimumHeight = dp(30)
            setPadding(dp(9), 0, dp(9), 0)
            val normal = GradientDrawable().apply {
                setColor(Color.parseColor("#1A000000"))
                cornerRadius = dp(6).toFloat()
                setStroke(dp(1), Color.parseColor("#B3FFFFFF"))
            }
            val focused = GradientDrawable().apply {
                setColor(Color.parseColor("#331A1D24"))
                cornerRadius = dp(6).toFloat()
                setStroke(dp(2), Color.parseColor("#F5B942"))
            }
            background = normal
            setOnFocusChangeListener { v, hasFocus ->
                v.background = if (hasFocus) focused else normal
                if (hasFocus) showControlsTemporarily()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun createModalActionButton(label: String, primary: Boolean = false, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            isFocusable = true
            isFocusableInTouchMode = true
            setTextColor(if (primary) Color.parseColor("#04101B") else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(8), dp(16), dp(8))
            minHeight = dp(42)
            minimumHeight = dp(42)
            val normal = GradientDrawable().apply {
                setColor(if (primary) Color.parseColor("#F5B942") else Color.parseColor("#24FFFFFF"))
                cornerRadius = dp(8).toFloat()
            }
            val focused = GradientDrawable().apply {
                setColor(if (primary) Color.parseColor("#FFCC66") else Color.parseColor("#3EFFFFFF"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(2), Color.WHITE)
            }
            background = normal
            setOnFocusChangeListener { v, hasFocus -> v.background = if (hasFocus) focused else normal }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)).apply {
                marginStart = dp(8)
            }
        }
    }

    private fun iconLp(w: Int, h: Int, endMargin: Int) = LinearLayout.LayoutParams(w, h).apply { marginEnd = endMargin }
    private fun pillLp(endMargin: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = endMargin }

    private fun updateLocalizedLabels() {
        val lang = currentAppLang()
        if (::ccLangLabel.isInitialized) {
            val activeLangTxt = if (subtitleStyleConfig.enabled && selectedSubtitleLang != null) {
                "${PlayerStrings.tr(lang, "اللغة", "Langue", "Language")} (${selectedSubtitleLang!!.uppercase()})"
            } else {
                PlayerStrings.tr(lang, "اللغة", "Langue", "Language")
            }
            ccLangLabel.text = activeLangTxt
        }
        if (::ccSyncValue.isInitialized) ccSyncValue.text = formatOffsetSec(subtitleOffsetMs)
        if (::ccDownloadLabel.isInitialized) {
            ccDownloadLabel.text = PlayerStrings.tr(lang, "تحميل الترجمة", "Télécharger sous-titres", "Download Subtitles")
        }
        if (::ccTranslateLabel.isInitialized) {
            ccTranslateLabel.text = PlayerStrings.tr(lang, "ترجمة تلقائية ← AR", "Traduction auto → AR", "Auto-Translate → AR")
        }
        if (::subtitlePickerTitle.isInitialized) {
            subtitlePickerTitle.text = PlayerStrings.tr(lang, "اختر ملف الترجمة", "Choisir un sous-titre", "Choose Subtitles")
        }
        if (::btnQuality.isInitialized) {
            btnQuality.text = PlayerStrings.qualityBadge(preferredQualityPreset)
        }
        if (::btnSpeed.isInitialized) {
            btnSpeed.text = "${if (currentSpeed == 1.0f) "1.0" else currentSpeed}X"
        }
        updateHudVisibility()
    }

    private fun updateHudVisibility() {
        hudMovieTimeText.visibility = if (showMovieTime && controlsVisible) View.VISIBLE else View.GONE
        hudClockText.visibility = if (showClock24h && controlsVisible) View.VISIBLE else View.GONE
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        val vis = if (visible) View.VISIBLE else View.GONE
        centerControlsRow.visibility = vis
        bottomOverlay.visibility = vis
        updateHudVisibility()
        if (visible) {
            resetAutoHideTimer()
        } else {
            handler.removeCallbacks(hideControlsRunnable)
        }
    }

    private fun showControlsTemporarily() {
        if (!controlsVisible) {
            setControlsVisible(true)
        } else {
            resetAutoHideTimer()
        }
    }

    private fun toggleControlsVisibility() {
        setControlsVisible(!controlsVisible)
    }

    private fun resetAutoHideTimer() {
        handler.removeCallbacks(hideControlsRunnable)
        if (!isAnyModalOpen() && errorOverlay.visibility != View.VISIBLE && !isUserScrubbing) {
            handler.postDelayed(hideControlsRunnable, AUTO_HIDE_DELAY_MS)
        }
    }

    private fun isAnyModalOpen(): Boolean {
        return ccPopoverOverlay.visibility == View.VISIBLE ||
            subtitlePickerOverlay.visibility == View.VISIBLE ||
            optionListOverlay.visibility == View.VISIBLE
    }

    private fun toggleCcPopover() {
        if (ccPopoverOverlay.visibility == View.VISIBLE) {
            closeCcPopover()
        } else {
            lastFocusedBeforeModal = currentFocus
            updateLocalizedLabels()
            ccPopoverCard.background = GradientDrawable().apply {
                setColor(panelBgColor())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            ccPopoverOverlay.visibility = View.VISIBLE
            handler.removeCallbacks(hideControlsRunnable)
            ccLangRow.requestFocus()
        }
    }

    private fun closeCcPopover() {
        ccPopoverOverlay.visibility = View.GONE
        lastFocusedBeforeModal?.requestFocus()
        resetAutoHideTimer()
    }

    private fun adjustSubtitleOffset(deltaMs: Long) {
        subtitleOffsetMs = (subtitleOffsetMs + deltaMs).coerceIn(-30_000L, 30_000L)
        SubtitleManager.saveSubtitleOffset(this, mediaPrefsKey, subtitleOffsetMs)
        ccSyncValue.text = formatOffsetSec(subtitleOffsetMs)
        refreshCurrentCueImmediately()
    }

    private fun formatOffsetSec(ms: Long): String {
        val sec = ms / 1000.0
        return String.format(Locale.US, "%+.1fs", sec).replace("+", if (ms > 0) "+" else "")
    }

    private fun openSubtitlePickerOverlay() {
        lastFocusedBeforeModal = currentFocus
        subtitlePickerOverlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideControlsRunnable)
        val lang = currentAppLang()
        subtitlePickerStatus.text = PlayerStrings.tr(lang, "جاري البحث في المزودين...", "Recherche des sous-titres...", "Searching subtitle providers...")
        renderSubtitlePickerList()
        if (!isPickerSearching) {
            isPickerSearching = true
            lifecycleScope.launch {
                val res = SubtitleManager.searchSubtitlesForPlayer(
                    context = this@PlayerActivity,
                    mediaTitle = mediaTitle,
                    streamTitle = streamTitle,
                    targetLang = subtitleStyleConfig.preferredLang,
                    appLang = lang
                )
                isPickerSearching = false
                lastSubSearchNotes = res.providerNotes
                for (sub in res.candidates) {
                    if (externalSubtitles.none { it.provider == sub.provider && it.langCode == sub.langCode && it.remoteUrl == sub.remoteUrl }) {
                        externalSubtitles.add(sub)
                    }
                }
                isSubSearchComplete = true
                if (!isFinishing && !isDestroyed && subtitlePickerOverlay.visibility == View.VISIBLE) {
                    renderSubtitlePickerList()
                }
            }
        }
    }

    private fun closeSubtitlePickerOverlay() {
        subtitlePickerOverlay.visibility = View.GONE
        lastFocusedBeforeModal?.requestFocus()
        resetAutoHideTimer()
    }

    private fun renderSubtitlePickerList() {
        val lang = currentAppLang()
        subtitlePickerContainer.removeAllViews()
        if (externalSubtitles.isEmpty()) {
            subtitlePickerStatus.text = if (isPickerSearching) {
                PlayerStrings.tr(lang, "جاري البحث...", "Recherche en cours...", "Searching...")
            } else {
                val noteSummary = lastSubSearchNotes.take(3).joinToString(" • ")
                noteSummary.ifBlank { PlayerStrings.tr(lang, "لا توجد ترجمات مطابقة حالياً", "Aucun sous-titre trouvé", "No matching subtitles found") }
            }
            return
        }
        subtitlePickerStatus.text = PlayerStrings.tr(
            lang,
            "${externalSubtitles.size} نتيجة متوفرة — اختر ثم اضغط Appliquer",
            "${externalSubtitles.size} résultats — choisissez puis Appliquer",
            "${externalSubtitles.size} results — pick one then Appliquer"
        )
        if (pendingPickedSubtitle == null) pendingPickedSubtitle = activeSubtitleCandidate ?: externalSubtitles.firstOrNull()

        externalSubtitles.forEachIndexed { idx, sub ->
            val isPicked = pendingPickedSubtitle?.id == sub.id
            val row = createOptionRowView(
                title = sub.displayReleaseTitle(),
                subtitle = sub.displayLangAndSource(lang),
                selected = isPicked
            ) {
                pendingPickedSubtitle = sub
                renderSubtitlePickerList()
                btnPickerApply.requestFocus()
            }
            subtitlePickerContainer.addView(row)
            if (idx == 0 && pendingPickedSubtitle?.id == sub.id) row.requestFocus()
        }
    }

    private fun showSubtitleLanguageDialog() {
        val lang = currentAppLang()
        val items = mutableListOf<ModalOptionItem>()
        items.add(
            ModalOptionItem(
                title = PlayerStrings.tr(lang, "إيقاف الترجمة", "Désactiver les sous-titres", "Turn Off Subtitles"),
                selected = !subtitleStyleConfig.enabled
            ) { disableSubtitles() }
        )
        for (sub in externalSubtitles.take(15)) {
            items.add(
                ModalOptionItem(
                    title = sub.displayReleaseTitle(),
                    subtitle = sub.displayLangAndSource(lang),
                    selected = subtitleStyleConfig.enabled && selectedSubtitleId == sub.id
                ) { activateExternalSubtitle(sub, silent = false) }
            )
        }
        showDarkOptionListOverlay(
            title = PlayerStrings.tr(lang, "لغة / ملف الترجمة", "Langue / Sous-titres", "Subtitle Language"),
            subtitle = null,
            items = items
        )
    }

    private fun showPlayerModePickerDialog() {
        val lang = currentAppLang()
        val items = listOf(
            ModalOptionItem(
                title = PlayerStrings.tr(lang, "المشغل الداخلي (ExoPlayer)", "Lecteur interne (ExoPlayer)", "Internal Player (ExoPlayer)"),
                subtitle = PlayerStrings.tr(lang, "مشغل OEMixy النشط حالياً", "Lecteur intégré actif", "Currently active built-in player"),
                selected = true
            ) { showSeekToast("ExoPlayer ✓") },
            ModalOptionItem(
                title = PlayerStrings.tr(lang, "مشغل خارجي (VLC / MX Player)", "Lecteur externe (VLC / MX Player)", "External Player (VLC / MX Player)"),
                subtitle = PlayerStrings.tr(lang, "تمرير الرابط والترويسات للتطبيق الخارجي", "Transférer le flux et les en-têtes", "Pass stream URL and headers externally"),
                selected = false
            ) { openInExternalPlayer() }
        )
        showDarkOptionListOverlay(
            title = PlayerStrings.tr(lang, "اختيار المشغل", "Choisir le lecteur", "Choose Player"),
            subtitle = null,
            items = items
        )
    }

    private fun showDarkOptionListOverlay(title: String, subtitle: String?, items: List<ModalOptionItem>) {
        lastFocusedBeforeModal = currentFocus
        optionListTitle.text = title
        if (!subtitle.isNullOrBlank()) {
            optionListSubtitle.text = subtitle
            optionListSubtitle.visibility = View.VISIBLE
        } else {
            optionListSubtitle.visibility = View.GONE
        }
        optionListContainer.removeAllViews()
        var focusTarget: View? = null
        items.forEachIndexed { idx, item ->
            val row = createOptionRowView(item.title, item.subtitle, item.selected) {
                closeOptionListOverlay()
                item.onSelect()
            }
            optionListContainer.addView(row)
            if (item.selected || (focusTarget == null && idx == 0)) focusTarget = row
        }
        optionListCard.background = GradientDrawable().apply {
            setColor(panelBgColor())
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        }
        optionListOverlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideControlsRunnable)
        focusTarget?.requestFocus()
    }

    private fun closeOptionListOverlay() {
        optionListOverlay.visibility = View.GONE
        lastFocusedBeforeModal?.requestFocus()
        resetAutoHideTimer()
    }

    private fun createOptionRowView(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            }
            val normal = GradientDrawable().apply {
                setColor(if (selected) Color.parseColor("#2CF5B942") else Color.parseColor("#12FFFFFF"))
                cornerRadius = dp(9).toFloat()
                if (selected) setStroke(dp(1), Color.parseColor("#F5B942"))
            }
            val focused = GradientDrawable().apply {
                setColor(Color.parseColor("#33FFFFFF"))
                cornerRadius = dp(9).toFloat()
                setStroke(dp(2), Color.parseColor("#F5B942"))
            }
            background = normal
            setOnFocusChangeListener { v, hasFocus -> v.background = if (hasFocus) focused else normal }
            setOnClickListener { onClick() }
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (subtitle.isNotBlank()) {
            textCol.addView(TextView(this).apply {
                text = subtitle
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        row.addView(textCol)
        if (selected) {
            row.addView(TextView(this).apply {
                text = "✓"
                setTextColor(Color.parseColor("#F5B942"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), 0, 0, 0)
            })
        }
        return row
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
                    val label = obj.optString("server", obj.optString("name", defaultSrv)).trim().ifBlank { defaultSrv }
                    val quality = obj.optString("quality", "").trim()
                    val hdrs = obj.optJSONObject("headers")?.let { parseHeadersJson(it.toString()) } ?: emptyMap()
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

    private fun togglePlayPause() {
        val exo = player ?: return
        if (exo.isPlaying) exo.pause() else exo.play()
        updatePlayPauseIcon()
    }

    private fun updatePlayPauseIcon() {
        val playing = player?.isPlaying == true
        btnPlayPause.setIconKind(if (playing) PlayerIconView.Kind.PAUSE else PlayerIconView.Kind.PLAY)
    }

    private fun toggleMute() {
        isMuted = !isMuted
        player?.volume = if (isMuted) 0f else 1f
        if (isMuted) {
            runCatching { audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0) }
        } else {
            runCatching { audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
        }
        btnMute.setIconKind(if (isMuted) PlayerIconView.Kind.VOLUME_OFF else PlayerIconView.Kind.VOLUME_ON)
    }

    private fun seekByDeltaMs(deltaMs: Long) {
        val exo = player ?: return
        val dur = exo.duration
        val next = if (dur > 0L) (exo.currentPosition + deltaMs).coerceIn(0L, dur) else (exo.currentPosition + deltaMs).coerceAtLeast(0L)
        exo.seekTo(next)
        refreshCurrentCueImmediately()
        showSeekToast(if (deltaMs > 0) "+${deltaMs / 1000}s" else "${deltaMs / 1000}s")
    }

    private fun cycleAspectRatio() {
        currentResizeMode = when (currentResizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        playerView.resizeMode = currentResizeMode
        showSeekToast(PlayerStrings.aspectLabel(currentAppLang(), currentResizeMode))
    }

    private fun disableSubtitles() {
        subtitleStyleConfig = subtitleStyleConfig.copy(enabled = false)
        SubtitleManager.saveStyleConfig(this, subtitleStyleConfig)
        activeExternalCues = emptyList()
        customSubtitleOverlay.clear()
        handler.removeCallbacks(subtitleSyncRunnable)
        player?.let { exo ->
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }
        showSeekToast(PlayerStrings.tr(currentAppLang(), "تم إيقاف الترجمة", "Sous-titres OFF", "Subtitles OFF"))
    }

    private fun activateExternalSubtitle(sub: SubtitleCandidate, silent: Boolean = false) {
        val lang = currentAppLang()
        activeSubtitleCandidate = sub
        selectedSubtitleId = sub.id
        selectedSubtitleLang = sub.langCode
        if (!subtitleStyleConfig.enabled) {
            subtitleStyleConfig = subtitleStyleConfig.copy(enabled = true)
            SubtitleManager.saveStyleConfig(this, subtitleStyleConfig)
        }
        if (!silent) showSeekToast("${PlayerStrings.tr(lang, "تحميل", "Chargement", "Loading")} ${sub.displayReleaseTitle()}...")

        lifecycleScope.launch {
            val uri = SubtitleManager.ensureLocalSrtFile(this@PlayerActivity, sub)
            if (uri == null) {
                if (!silent) showSeekToast(PlayerStrings.tr(lang, "تعذر تحميل ملف الترجمة", "Échec du téléchargement", "Failed to download subtitle"))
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
                if (!silent) showSeekToast("${sub.displayReleaseTitle()} (${parsedCues.size})")
            } else {
                activeExternalCues = emptyList()
                startStream(currentUrl, currentHeaders, allowResume = false, customResumeMs = exo.currentPosition)
            }
        }
    }

    private fun triggerAutoTranslateToArabic() {
        val appLang = currentAppLang()
        val sourceCandidate = activeSubtitleCandidate?.takeIf { !it.isAiTranslated }
            ?: externalSubtitles.firstOrNull { !it.isAiTranslated && it.langCode != "ar" }
            ?: externalSubtitles.firstOrNull { !it.isAiTranslated }
        if (sourceCandidate == null) {
            showSeekToast(PlayerStrings.tr(appLang, "حمّل ملف ترجمة أولاً للترجمة التلقائية", "Téléchargez d'abord un sous-titre", "Download a subtitle first"))
            return
        }
        showSeekToast(PlayerStrings.tr(appLang, "جاري الترجمة التلقائية إلى العربية...", "Traduction auto vers AR...", "Auto-translating to Arabic..."))
        lifecycleScope.launch {
            val srcUri = SubtitleManager.ensureLocalSrtFile(this@PlayerActivity, sourceCandidate)
            val srcFile = srcUri?.path?.let { File(it) }
            if (srcFile == null || !srcFile.exists()) {
                showSeekToast(PlayerStrings.tr(appLang, "تعذر قراءة الملف المصدر", "Impossible de lire la source", "Cannot read source subtitle"))
                return@launch
            }
            val result = SubtitleManager.autoTranslateToArabic(this@PlayerActivity, srcFile, appLang = appLang, targetLang = "ar")
            if (result.ok && result.translatedFile != null) {
                val aiCand = SubtitleCandidate(
                    id = "auto_ar_${System.currentTimeMillis()}",
                    provider = "ai",
                    providerDisplay = "Auto-AR",
                    langCode = "ar",
                    label = "العربية (Auto-Translate)",
                    remoteUrl = "",
                    localUri = Uri.fromFile(result.translatedFile),
                    isAiTranslated = true,
                    releaseName = "${sourceCandidate.displayReleaseTitle()} [AR]",
                    langDisplay = "العربية"
                )
                externalSubtitles.removeAll { it.isAiTranslated && it.langCode == "ar" }
                externalSubtitles.add(0, aiCand)
                activateExternalSubtitle(aiCand, silent = true)
            }
            showSeekToast(result.notice)
        }
    }

    private fun startSubtitleSyncLoopIfReady() {
        handler.removeCallbacks(subtitleSyncRunnable)
        if (player != null && selectedSubtitleId != null && activeExternalCues.isNotEmpty() && subtitleStyleConfig.enabled) {
            handler.post(subtitleSyncRunnable)
        }
    }

    private fun refreshCurrentCueImmediately() {
        val exo = player ?: return
        if (selectedSubtitleId != null && activeExternalCues.isNotEmpty() && subtitleStyleConfig.enabled) {
            val lines = SubtitleManager.lookupCuesAt(activeExternalCues, exo.currentPosition, subtitleOffsetMs)
            customSubtitleOverlay.setTextLines(lines)
        }
    }

    private fun startHudLoop() {
        handler.removeCallbacks(hudRunnable)
        handler.post(hudRunnable)
    }

    private fun updateClockAndProgressViews() {
        hudClockText.text = clockFormat.format(Date())
        val exo = player ?: return
        val pos = exo.currentPosition.coerceAtLeast(0L)
        val dur = exo.duration.coerceAtLeast(0L)
        hudMovieTimeText.text = "${formatHms(pos)} / ${formatHms(dur)}"
        if (!isUserScrubbing && dur > 0L) {
            playerSeekBar.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
        }
        updatePlayPauseIcon()
    }

    private fun resolvePlayableStream(rawUrl: String, headers: Map<String, String>): ResolvedStream {
        val lowerRaw = rawUrl.lowercase(Locale.US)
        if (lowerRaw.contains(".m3u8") || lowerRaw.contains("/master.txt")) {
            return ResolvedStream(rawUrl, MimeTypes.APPLICATION_M3U8, headers)
        }
        if (lowerRaw.contains(".mpd")) {
            return ResolvedStream(rawUrl, MimeTypes.APPLICATION_MPD, headers)
        }

        activeRequestHeaders = headers
        var candidateUrl = rawUrl
        val workingHeaders = headers.toMutableMap()
        var usedLegacySsl = false

        for (hop in 0 until 2) {
            val req = runCatching {
                Request.Builder().url(candidateUrl).header("Range", "bytes=0-65535").build()
            }.getOrNull() ?: break

            val resolved = runCatching {
                val clientToUse = if (usedLegacySsl) legacyFallbackStreamClient else strictStreamClient
                try {
                    clientToUse.newCall(req).execute().use { resp -> handleStreamProbeResponse(resp, workingHeaders) }
                } catch (sslErr: SSLException) {
                    if (!usedLegacySsl) {
                        Log.w(TAG, "Strict TLS failed on video mirror (${sslErr.javaClass.simpleName}); retrying with scoped media fallback.")
                        usedLegacySsl = true
                        legacyFallbackStreamClient.newCall(req).execute().use { resp ->
                            handleStreamProbeResponse(resp, workingHeaders, usedFallback = true)
                        }
                    } else throw sslErr
                }
            }.getOrNull()

            when {
                resolved is ProbeOutcome.Direct -> return resolved.stream
                resolved is ProbeOutcome.RedirectTo -> {
                    workingHeaders["Referer"] = resolved.referer
                    candidateUrl = resolved.nextUrl
                }
                else -> break
            }
        }

        return ResolvedStream(candidateUrl, inferMimeType(candidateUrl, "", ""), workingHeaders, usedLegacySsl)
    }

    private sealed class ProbeOutcome {
        data class Direct(val stream: ResolvedStream) : ProbeOutcome()
        data class RedirectTo(val nextUrl: String, val referer: String) : ProbeOutcome()
    }

    private fun handleStreamProbeResponse(
        resp: okhttp3.Response,
        workingHeaders: MutableMap<String, String>,
        usedFallback: Boolean = false
    ): ProbeOutcome? {
        val code = resp.code
        val finalUrl = resp.request.url.toString()
        val cType = (resp.header("Content-Type") ?: "").lowercase(Locale.US)
        val cDisp = (resp.header("Content-Disposition") ?: "").lowercase(Locale.US)

        // Direct HTTP 206 Partial Content or video Content-Type -> play download link as stream inside ExoPlayer
        if (code == 206 || cType.startsWith("video/") || cType.contains("mpegurl") || cType.contains("dash+xml")) {
            return ProbeOutcome.Direct(ResolvedStream(finalUrl, inferMimeType(finalUrl, cType, cDisp), workingHeaders, usedFallback))
        }
        if (cType.contains("text/html") || cType.contains("application/xhtml")) {
            val html = resp.body?.string()?.take(250_000).orEmpty()
            val extracted = extractMediaUrlFromHtml(html, finalUrl)
            if (!extracted.isNullOrBlank() && extracted != finalUrl) {
                return ProbeOutcome.RedirectTo(extracted, finalUrl)
            }
        }
        return ProbeOutcome.Direct(ResolvedStream(finalUrl, inferMimeType(finalUrl, cType, cDisp), workingHeaders, usedFallback))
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

    private fun headersForServer(server: StreamServer): MutableMap<String, String> = when {
        server.headers.isNotEmpty() -> server.headers.toMutableMap()
        initialHeaders.isNotEmpty() -> initialHeaders.toMutableMap()
        else -> currentHeaders.toMutableMap()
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
        btnQuality.text = PlayerStrings.qualityBadge(preferredQualityPreset)

        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) { resolvePlayableStream(url, headers) }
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
        currentUrl = resolved.url
        currentHeaders = resolved.headers.toMutableMap()
        activeRequestHeaders = currentHeaders

        val client = if (resolved.useScopedSslFallback) legacyFallbackStreamClient else strictStreamClient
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
                    handler.removeCallbacks(hideControlsRunnable)
                } else {
                    resetAutoHideTimer()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    activeVideoResolution = "${videoSize.width}×${videoSize.height}"
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                updateLocalizedLabels()
            }

            override fun onCues(cueGroup: CueGroup) {
                if (activeExternalCues.isNotEmpty() && subtitleStyleConfig.enabled) return
                if (subtitleStyleConfig.enabled && (selectedSubtitleLang != null || selectedSubtitleId != null)) {
                    customSubtitleOverlay.setCues(cueGroup.cues)
                } else {
                    customSubtitleOverlay.clear()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                loadingSpinner.visibility = View.GONE
                val lang = currentAppLang()
                val srvName = serversList.getOrNull(currentServerIndex)?.label ?: "Stream"
                errorText.text = "$srvName\n${error.errorCodeName}\n\n${PlayerStrings.tr(lang, "جرّب السيرفر التالي أو المشغل الخارجي VLC / MX", "Essayez le serveur suivant ou VLC / MX", "Try next server or VLC / MX")}"
                errorOverlay.visibility = View.VISIBLE
                setControlsVisible(false)
                btnRetry.requestFocus()
            }
        })

        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(resolved.url))
        if (!resolved.mimeType.isNullOrBlank()) mediaItemBuilder.setMimeType(resolved.mimeType)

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

        if (customResumeMs != null && customResumeMs > 0L) {
            exo.seekTo(customResumeMs)
        } else if (allowResume) {
            val savedPos = getSavedResumePosition()
            if (savedPos > 10_000L) {
                exo.seekTo(savedPos)
                showSeekToast("${PlayerStrings.tr(currentAppLang(), "استئناف من", "Reprise à", "Resuming at")} ${formatHms(savedPos)}")
            }
        }

        exo.repeatMode = Player.REPEAT_MODE_OFF
        exo.playWhenReady = autoPlay
        exo.setPlaybackSpeed(currentSpeed)
        exo.volume = if (isMuted) 0f else 1f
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

    private fun fetchMultiLangSubtitlesAsync() {
        lifecycleScope.launch {
            val res = SubtitleManager.searchSubtitlesForPlayer(
                context = this@PlayerActivity,
                mediaTitle = mediaTitle,
                streamTitle = streamTitle,
                targetLang = subtitleStyleConfig.preferredLang,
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
                val match = externalSubtitles.firstOrNull { it.langCode == subtitleStyleConfig.preferredLang }
                    ?: externalSubtitles.firstOrNull()
                if (match != null) activateExternalSubtitle(match, silent = true)
            }
        }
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
            if (h == targetH && exactIdx == null) exactIdx = idx
            else if (h <= targetH && (targetH - h) < bestDiff) {
                bestDiff = targetH - h
                fallbackIdx = idx
            }
        }
        return exactIdx ?: fallbackIdx
    }

    private fun showQualityDialog() {
        val exo = player ?: return
        val lang = currentAppLang()
        val presets = listOf("auto" to "Auto", "4k" to "4K (2160p)", "fhd" to "Full HD (1080p)", "hd" to "HD (720p)", "sd" to "SD (480p)")
        val items = mutableListOf<ModalOptionItem>()
        for ((key, lbl) in presets) {
            items.add(
                ModalOptionItem(
                    title = lbl,
                    subtitle = if (key == preferredQualityPreset && activeVideoResolution.isNotBlank()) activeVideoResolution else "",
                    selected = key == preferredQualityPreset
                ) {
                    preferredQualityPreset = key
                    getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).edit().putString(KEY_PLAYER_QUALITY, key).apply()
                    btnQuality.text = PlayerStrings.qualityBadge(key)
                    val altIdx = findBestMatchingServerForPreset(key)
                    if (altIdx != null && altIdx != currentServerIndex) {
                        val altSrv = serversList[altIdx]
                        currentServerIndex = altIdx
                        startStream(altSrv.url, headersForServer(altSrv), allowResume = false, customResumeMs = exo.currentPosition)
                        return@ModalOptionItem
                    }
                    val builder = exo.trackSelectionParameters.buildUpon()
                    applyQualityPresetToBuilder(builder, key)
                    exo.trackSelectionParameters = builder.build()
                }
            )
        }
        // Direct video tracks
        for (g in exo.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val fmt = g.getTrackFormat(i)
                if (fmt.height <= 0) continue
                items.add(
                    ModalOptionItem(title = "${fmt.width}×${fmt.height} (${fmt.height}p)") {
                        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                            .clearVideoSizeConstraints()
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                            .build()
                        btnQuality.text = if (fmt.height >= 2000) "4K" else if (fmt.height >= 1000) "FHD" else if (fmt.height >= 700) "HD" else "SD"
                    }
                )
            }
        }
        showDarkOptionListOverlay(PlayerStrings.tr(lang, "جودة الفيديو", "Qualité vidéo", "Video Quality"), null, items)
    }

    private fun showServersDialog() {
        val lang = currentAppLang()
        if (serversList.isEmpty()) {
            showSeekToast(PlayerStrings.tr(lang, "لا توجد سيرفرات إضافية", "Aucun autre serveur", "No additional servers"))
            return
        }
        val items = serversList.mapIndexed { idx, s ->
            ModalOptionItem(
                title = "${idx + 1}. ${s.label}",
                subtitle = s.quality,
                selected = idx == currentServerIndex
            ) {
                val resumeMs = player?.currentPosition?.takeIf { it > 10_000L }
                currentServerIndex = idx
                startStream(s.url, headersForServer(s), allowResume = false, customResumeMs = resumeMs)
            }
        }
        showDarkOptionListOverlay(PlayerStrings.tr(lang, "السيرفرات", "Serveurs", "Servers"), null, items)
    }

    private fun switchToNextServer() {
        if (serversList.size <= 1) return
        val resumeMs = player?.currentPosition?.takeIf { it > 10_000L }
        currentServerIndex = (currentServerIndex + 1) % serversList.size
        val next = serversList[currentServerIndex]
        startStream(next.url, headersForServer(next), allowResume = false, customResumeMs = resumeMs)
    }

    private fun showSpeedDialog() {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val items = speeds.map { sp ->
            ModalOptionItem(title = "${sp}X", selected = currentSpeed == sp) {
                currentSpeed = sp
                player?.setPlaybackSpeed(sp)
                btnSpeed.text = "${sp}X"
            }
        }
        showDarkOptionListOverlay(PlayerStrings.tr(currentAppLang(), "سرعة التشغيل", "Vitesse", "Speed"), null, items)
    }

    private fun openInExternalPlayer() {
        saveResumePosition()
        val pos = player?.currentPosition?.takeIf { it > 0L } ?: savedPosBeforeLifecycleStop
        if (pos > 0L) savedPosBeforeLifecycleStop = pos
        val headersCopy = currentHeaders.toMap()
        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                runCatching { resolvePlayableStream(currentUrl, headersCopy) }
                    .getOrDefault(ResolvedStream(currentUrl, null, headersCopy))
            }
            if (isFinishing || isDestroyed) return@launch
            val ok = launchExternalPlayer(this@PlayerActivity, resolved.url, streamTitle.ifBlank { "OEMixy" }, resolved.headers)
            if (ok) {
                returnedFromExternalPlayer = true
                player?.pause()
            } else {
                showSeekToast(PlayerStrings.tr(currentAppLang(), "لا يوجد مشغل خارجي مثبت (VLC/MX)", "Aucun lecteur externe", "No external player installed"))
            }
        }
    }

    private fun showSeekToast(msg: String) {
        seekToast.text = msg
        seekToast.visibility = View.VISIBLE
        handler.removeCallbacks(hideToastRunnable)
        handler.postDelayed(hideToastRunnable, 2400L)
    }

    private fun formatHms(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    private fun getSavedResumePosition(): Long = getSharedPreferences(PREFS_RESUME, Context.MODE_PRIVATE).getLong(mediaPrefsKey, 0L)
    private fun saveResumePosition() {
        val pos = player?.currentPosition ?: return
        val dur = player?.duration ?: 0L
        if (pos > 10_000L && (dur <= 0L || pos < dur - 20_000L)) {
            getSharedPreferences(PREFS_RESUME, Context.MODE_PRIVATE).edit().putLong(mediaPrefsKey, pos).apply()
        }
    }
    private fun clearResumePosition() {
        getSharedPreferences(PREFS_RESUME, Context.MODE_PRIVATE).edit().remove(mediaPrefsKey).apply()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN) {
            if (!isAnyModalOpen() && errorOverlay.visibility != View.VISIBLE) {
                if (!controlsVisible) showControlsTemporarily() else resetAutoHideTimer()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && !isAnyModalOpen() && errorOverlay.visibility != View.VISIBLE) {
            val code = event.keyCode
            if (!controlsVisible && code != KeyEvent.KEYCODE_BACK && code != KeyEvent.KEYCODE_ESCAPE) {
                setControlsVisible(true)
                btnPlayPause.requestFocus()
                return true
            }
            resetAutoHideTimer()
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_SPACE) {
                togglePlayPause(); return true
            }
            if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                seekByDeltaMs(10_000L); return true
            }
            if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                seekByDeltaMs(-10_000L); return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleBackAction() {
        when {
            optionListOverlay.visibility == View.VISIBLE -> closeOptionListOverlay()
            subtitlePickerOverlay.visibility == View.VISIBLE -> closeSubtitlePickerOverlay()
            ccPopoverOverlay.visibility == View.VISIBLE -> closeCcPopover()
            controlsVisible && errorOverlay.visibility != View.VISIBLE -> setControlsVisible(false)
            else -> {
                saveResumePosition()
                releasePlayer()
                finish()
            }
        }
    }

    private fun hideSystemBars() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun releasePlayer() {
        handler.removeCallbacks(subtitleSyncRunnable)
        handler.removeCallbacks(hudRunnable)
        handler.removeCallbacks(hideControlsRunnable)
        handler.removeCallbacks(hideToastRunnable)
        player?.let { exo ->
            runCatching { exo.stop() }
            runCatching { exo.release() }
        }
        player = null
        if (::playerView.isInitialized) playerView.player = null
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        loadAppSettings()
        if (::customSubtitleOverlay.isInitialized) {
            customSubtitleOverlay.applyStyle(subtitleStyleConfig)
        }
        if (::hudClockText.isInitialized) updateHudVisibility()
        if (isResumingFromStop && player == null && currentUrl.isNotBlank()) {
            isResumingFromStop = false
            startStream(
                currentUrl, currentHeaders, allowResume = false,
                customResumeMs = savedPosBeforeLifecycleStop.takeIf { it > 0L },
                autoPlay = !returnedFromExternalPlayer
            )
            returnedFromExternalPlayer = false
        } else if (player != null) {
            startHudLoop()
            startSubtitleSyncLoopIfReady()
        }
    }

    override fun onPause() {
        saveResumePosition()
        player?.currentPosition?.let { if (it > 0L) savedPosBeforeLifecycleStop = it }
        player?.pause()
        super.onPause()
    }

    override fun onStop() {
        saveResumePosition()
        player?.currentPosition?.let { if (it > 0L) savedPosBeforeLifecycleStop = it }
        isResumingFromStop = true
        releasePlayer()
        super.onStop()
    }

    override fun onDestroy() {
        saveResumePosition()
        releasePlayer()
        super.onDestroy()
    }
}
