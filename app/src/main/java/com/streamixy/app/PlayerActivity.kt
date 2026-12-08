package com.streamixy.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import org.json.JSONArray

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_STREAM_URL = "extra_stream_url"
        const val EXTRA_STREAMS_JSON = "extra_streams_json"
        const val EXTRA_START_INDEX = "extra_start_index"
        const val EXTRA_STREAM_TITLE = "extra_stream_title"

        private const val DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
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

    private var player: ExoPlayer? = null
    private lateinit var trackSelector: DefaultTrackSelector
    private lateinit var playerView: PlayerView
    private lateinit var topOverlayBar: LinearLayout
    private lateinit var qualityButton: Button
    private lateinit var resizeButton: Button
    private lateinit var titleTextView: TextView
    private lateinit var qualityOverlay: FrameLayout
    private lateinit var qualityListLayout: LinearLayout

    private val streamVariants = mutableListOf<StreamVariant>()
    private var currentVariantIndex = 0
    private var selectedHlsHeight: Int? = null
    private var currentResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemBars()

        parseIntentStreams()
        if (streamVariants.isEmpty()) {
            finish()
            return
        }

        val streamTitle = intent.getStringExtra(EXTRA_STREAM_TITLE).orEmpty().ifBlank { "Streamixy" }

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
            controllerShowTimeoutMs = 4000
            controllerAutoShow = true
            resizeMode = currentResizeMode
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        topOverlayBar = buildTopOverlayBar(streamTitle)
        qualityOverlay = buildQualityOverlay()

        playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                topOverlayBar.visibility = visibility
            }
        )

        rootLayout.addView(playerView)
        rootLayout.addView(topOverlayBar)
        rootLayout.addView(qualityOverlay)
        setContentView(rootLayout)

        initializePlayer(currentVariantIndex, seekPositionMs = 0L)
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
                                userAgent = obj.optString("userAgent", DEFAULT_UA).ifBlank { DEFAULT_UA }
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
                    userAgent = DEFAULT_UA
                )
            )
        }
    }

    private fun buildTopOverlayBar(streamTitle: String): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setBackgroundColor(Color.parseColor("#B805070B"))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        val backBtn = createActionButton("رجوع") {
            releasePlayer()
            finish()
        }

        titleTextView = TextView(this).apply {
            text = streamTitle
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        resizeButton = createActionButton("الحجم: ملائم") {
            toggleResizeMode()
        }

        val space = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), 1)
        }

        qualityButton = createActionButton("الجودة: تلقائي") {
            openQualityMenu()
        }

        bar.addView(backBtn)
        bar.addView(titleTextView)
        bar.addView(resizeButton)
        bar.addView(space)
        bar.addView(qualityButton)
        return bar
    }

    private fun createActionButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.WHITE)
            isFocusable = true
            isFocusableInTouchMode = false
            setPadding(dp(14), dp(6), dp(14), dp(6))
            minHeight = dp(38)
            minimumHeight = dp(38)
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

    private fun buildQualityOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#CC000000"))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { closeQualityMenu() }
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F00C1119"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#2A3547"))
            }
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(dp(340), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }

        val heading = TextView(this).apply {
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
        card.addView(heading)
        card.addView(scroll)
        overlay.addView(card)
        return overlay
    }

    private fun initializePlayer(variantIdx: Int, seekPositionMs: Long) {
        releasePlayer()

        currentVariantIndex = variantIdx.coerceIn(0, streamVariants.lastIndex)
        val variant = streamVariants[currentVariantIndex]

        trackSelector = DefaultTrackSelector(this).apply {
            setParameters(buildUponParameters().setAllowVideoMixedMimeTypeAdaptiveness(true))
        }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(variant.userAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)

        if (variant.referer.isNotBlank()) {
            httpFactory.setDefaultRequestProperties(
                mapOf(
                    "Referer" to variant.referer,
                    "Origin" to variant.referer.trimEnd('/')
                )
            )
        }

        val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory)

        val exoPlayer = ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                playWhenReady = true
                setMediaItem(MediaItem.fromUri(variant.url))
                prepare()
                if (seekPositionMs > 0) {
                    seekTo(seekPositionMs)
                }
                addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: Tracks) {
                        updateQualityButtonLabel()
                    }
                })
            }

        player = exoPlayer
        playerView.player = exoPlayer
        updateQualityButtonLabel()
        playerView.requestFocus()
    }

    private fun collectQualityOptions(): List<QualityOption> {
        val options = mutableListOf<QualityOption>()
        val exo = player

        // 1. Check HLS / DASH adaptive video tracks inside the current MediaItem
        val hlsTracks = mutableListOf<Triple<Int, Int, Int>>() // height, groupIdx, trackIdx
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

        // 2. Otherwise list explicit stream quality variants (e.g. Akwam 1080p / 720p / 480p MP4s)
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
        qualityListLayout.removeAllViews()

        var firstBtn: Button? = null
        var selectedBtn: Button? = null

        for (opt in options) {
            val labelText = if (opt.selected) "✓ ${opt.label}" else opt.label
            val btn = createActionButton(labelText) {
                applyQualityOption(opt)
                closeQualityMenu()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            }
            if (firstBtn == null) firstBtn = btn
            if (opt.selected) selectedBtn = btn
            qualityListLayout.addView(btn)
        }

        qualityOverlay.visibility = View.VISIBLE
        (selectedBtn ?: firstBtn)?.requestFocus()
    }

    private fun closeQualityMenu() {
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
        if (qualityOverlay.visibility == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                closeQualityMenu()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SETTINGS) {
            openQualityMenu()
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            releasePlayer()
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun releasePlayer() {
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

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
