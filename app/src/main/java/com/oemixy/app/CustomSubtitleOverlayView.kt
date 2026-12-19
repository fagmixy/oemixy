package com.oemixy.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import androidx.media3.common.text.Cue

/**
 * Lightweight custom subtitle renderer supporting:
 * - Bundled Arabic/Latin TrueType fonts (Cairo, Tajawal, Noto Sans Arabic, Amiri, Readex Pro)
 * - Configurable text size & text color
 * - Optional crisp contour outline (stroke color + thickness)
 * - Transparent or solid black rounded background box
 */
class CustomSubtitleOverlayView(context: Context) : View(context) {

    private var linesText: String = ""
    private var styleConfig: SubtitleStyleConfig = SubtitleStyleConfig()
    private var fontScalePct: Int = 100
    private var styleVersion: Int = 0

    // Cached StaticLayout instances to prevent per-frame allocations on Android TV
    private var cachedFillLayout: StaticLayout? = null
    private var cachedStrokeLayout: StaticLayout? = null
    private var cachedText: String = ""
    private var cachedMaxLayoutWidth: Int = -1
    private var cachedStyleVersion: Int = -1
    private var cachedMaxLineW: Float = 0f
    private var cachedBlockH: Float = 0f

    private val fillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val strokePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC04060A")
        style = Paint.Style.FILL
    }

    private val bgRect = RectF()

    init {
        isClickable = false
        isFocusable = false
        fontScalePct = readAppFontScalePct(context)
        applyStyle(SubtitleManager.getStyleConfig(context))
    }

    private fun readAppFontScalePct(ctx: Context): Int {
        return ctx.getSharedPreferences("oemixy_ui_prefs", Context.MODE_PRIVATE)
            .getInt("player_sub_font_scale_pct", 100)
            .coerceIn(95, 145)
    }

    fun applyFontScalePercent(pct: Int) {
        val next = pct.coerceIn(95, 145)
        if (next != fontScalePct) {
            fontScalePct = next
            applyStyle(styleConfig)
        }
    }

    fun applyStyle(config: SubtitleStyleConfig) {
        fontScalePct = readAppFontScalePct(context)
        styleConfig = config
        val typeface = SubtitleManager.getFontTypeface(context, config.fontId)
        val scaledSizeSp = (config.sizeSp.coerceIn(16f, 64f) * (fontScalePct / 100f)).coerceIn(16f, 72f)
        val pxSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            scaledSizeSp,
            resources.displayMetrics
        )
        val effectiveDp = SubtitleStyleConfig.percentToContourDp(config.contourPercent.coerceIn(1, 100))
        val strokePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            effectiveDp,
            resources.displayMetrics
        )

        val textColorInt = runCatching { Color.parseColor(config.textColor) }.getOrDefault(Color.WHITE)
        val contourColorInt = runCatching { Color.parseColor(config.contourColor) }.getOrDefault(Color.BLACK)

        fillPaint.apply {
            this.typeface = typeface
            this.textSize = pxSize
            this.color = textColorInt
            if (!config.contourEnabled) {
                setShadowLayer(4f, 0f, 2f, Color.BLACK)
            } else {
                clearShadowLayer()
            }
        }

        strokePaint.apply {
            this.typeface = typeface
            this.textSize = pxSize
            this.color = contourColorInt
            this.strokeWidth = strokePx * 2f
        }

        val clampedAlpha = if (config.bgEnabled) {
            ((config.bgOpacity.coerceIn(1, 100) / 100f) * 255f).toInt().coerceIn(3, 255)
        } else {
            0
        }
        bgPaint.color = Color.argb(clampedAlpha, 4, 6, 10)

        styleVersion++
        invalidateLayoutCache()
        invalidate()
    }

    private fun invalidateLayoutCache() {
        cachedFillLayout = null
        cachedStrokeLayout = null
        cachedText = ""
        cachedMaxLayoutWidth = -1
        cachedMaxLineW = 0f
        cachedBlockH = 0f
    }

    private fun ensureLayouts(text: String, maxLayoutWidth: Int) {
        if (cachedFillLayout != null &&
            cachedText == text &&
            cachedMaxLayoutWidth == maxLayoutWidth &&
            cachedStyleVersion == styleVersion &&
            (!styleConfig.contourEnabled || cachedStrokeLayout != null)
        ) {
            return
        }

        val fill = StaticLayout.Builder
            .obtain(text, 0, text.length, fillPaint, maxLayoutWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(true)
            .build()

        var maxLineW = 0f
        for (i in 0 until fill.lineCount) {
            maxLineW = maxOf(maxLineW, fill.getLineWidth(i))
        }

        val stroke = if (styleConfig.contourEnabled) {
            StaticLayout.Builder
                .obtain(text, 0, text.length, strokePaint, maxLayoutWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.15f)
                .setIncludePad(true)
                .build()
        } else {
            null
        }

        cachedFillLayout = fill
        cachedStrokeLayout = stroke
        cachedText = text
        cachedMaxLayoutWidth = maxLayoutWidth
        cachedStyleVersion = styleVersion
        cachedMaxLineW = maxLineW
        cachedBlockH = fill.height.toFloat()
    }

    fun setCues(cues: List<Cue>) {
        val cleaned = cues.mapNotNull { cue ->
            val raw = cue.text?.toString()?.trim()
            if (raw.isNullOrBlank()) null
            else raw.replace(Regex("""\{\\[^}]*\}"""), "").replace(Regex("<[^>]+>"), "").trim()
        }.filter { it.isNotBlank() }

        setTextLines(cleaned)
    }

    fun setTextLines(lines: List<String>) {
        val nextText = lines.mapNotNull { line ->
            val clean = line.replace(Regex("""\{\\[^}]*\}"""), "").replace(Regex("<[^>]+>"), "").trim()
            clean.ifBlank { null }
        }.joinToString("\n")

        if (nextText == linesText && visibility == (if (nextText.isBlank()) GONE else VISIBLE)) {
            return
        }
        linesText = nextText
        if (nextText.isBlank()) {
            invalidateLayoutCache()
            visibility = GONE
        } else {
            visibility = VISIBLE
            invalidate()
        }
    }

    fun clear() {
        linesText = ""
        invalidateLayoutCache()
        visibility = GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val text = linesText
        if (text.isBlank() || width <= 0 || height <= 0) return

        val horizontalPadding = (width * 0.06f).toInt().coerceAtLeast(24)
        val maxLayoutWidth = (width - horizontalPadding * 2).coerceAtLeast(100)

        ensureLayouts(text, maxLayoutWidth)
        val fillLayout = cachedFillLayout ?: return
        val strokeLayout = cachedStrokeLayout

        val blockW = (cachedMaxLineW + dp(28)).coerceAtMost(maxLayoutWidth.toFloat())
        val blockH = cachedBlockH
        val posPct = styleConfig.verticalPos.coerceIn(1, 60)
        val bottomMargin = dp(10).toFloat() + (height * (posPct / 100f))
        val minTop = dp(12).toFloat()
        val maxTop = (height - blockH - dp(8)).coerceAtLeast(minTop)
        val startY = (height - bottomMargin - blockH).coerceIn(minTop, maxTop)
        val startX = (width - maxLayoutWidth) / 2f

        if (styleConfig.bgEnabled) {
            val boxLeft = ((width - blockW) / 2f - dp(8)).coerceAtLeast(dp(8).toFloat())
            val boxRight = ((width + blockW) / 2f + dp(8)).coerceAtMost((width - dp(8)).toFloat())
            val boxTop = (startY - dp(6)).coerceAtLeast(dp(4).toFloat())
            val boxBottom = (startY + blockH + dp(6)).coerceAtMost((height - dp(4)).toFloat())
            bgRect.set(boxLeft, boxTop, boxRight, boxBottom)
            val radius = dp(8).toFloat()
            canvas.drawRoundRect(bgRect, radius, radius, bgPaint)
        }

        canvas.save()
        canvas.translate(startX, startY)

        if (styleConfig.contourEnabled && strokeLayout != null) {
            strokeLayout.draw(canvas)
        }

        fillLayout.draw(canvas)
        canvas.restore()
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            v.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
