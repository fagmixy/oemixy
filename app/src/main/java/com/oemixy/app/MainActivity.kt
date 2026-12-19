package com.oemixy.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_UI = "oemixy_ui_prefs"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_LAYOUT = "layout_mode"
        private const val KEY_LANG = "app_lang"
        private const val KEY_UI_QUALITY = "ui_quality"
        private const val KEY_UI_3D = "ui_3d_mode"
        private const val KEY_UI_FONT_SCALE = "ui_font_scale"
        private const val KEY_PLAYER_MODE = "player_mode"
        private const val PREFS_CF = "oemixy_cf_prefs"
        private const val CF_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
        private const val LONG_PRESS_MS = 500L

        @Volatile
        private var forceSoftwareWebLayer = false
    }

    private lateinit var rootContainer: FrameLayout
    private lateinit var webView: WebView
    private lateinit var updateManager: UpdateManager
    private lateinit var browserUa: String

    // Cloudflare WebView + TV Remote D-Pad Virtual Cursor
    private lateinit var cfOverlay: FrameLayout
    private lateinit var cfHintLabel: TextView
    private lateinit var challengeWebView: WebView
    private lateinit var virtualCursorView: VirtualCursorView
    private val cfMutex = Mutex()
    private var activeCfDeferred: CompletableDeferred<String?>? = null
    private var activeCfPollJob: Job? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isOkPressed = false
    private var isOkLongTriggered = false
    private var okHoldCount = 0
    private val okLongPressRunnable = Runnable {
        if (isOkPressed && !isOkLongTriggered) {
            isOkLongTriggered = true
            sendTvKey("LONG_OK") {}
        }
    }

    private var cfMoveStreak = 0
    private var initialUpdateChecked = false

    @Volatile
    private var pendingApkUpdateUrl: String = ""
    private var pendingInstallApkFile: File? = null

    private val unknownSourcesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val apkFile = pendingInstallApkFile
        val lang = currentLang()
        if (apkFile != null && apkFile.exists()) {
            val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                packageManager.canRequestPackageInstalls()
            if (canInstall) {
                pendingInstallApkFile = null
                launchApkInstaller(apkFile, lang)
            } else {
                val msg = when (lang) {
                    "fr" -> "Autorisation requise pour installer la mise à jour OEMixy"
                    "en" -> "Permission required to install OEMixy update"
                    else -> "يرجى السماح بتثبيت التطبيقات من OEMixy لإكمال التحديث"
                }
                notifyJsStatus(msg)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        updateManager = UpdateManager(this)
        browserUa = try {
            WebSettings.getDefaultUserAgent(this)
        } catch (_: Exception) {
            "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        }

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        seedDefaultSiteCookies(cookieManager)

        val prefs = getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
        val savedTheme = prefs.getString(KEY_THEME, "dark") ?: "dark"
        val savedLayout = prefs.getString(KEY_LAYOUT, "vertical") ?: "vertical"
        val initialTrans = savedTheme == "transparent"
        val initialBg = nativeBgColorForTheme(savedTheme)
        window.setBackgroundDrawable(ColorDrawable(initialBg))
        if (initialTrans) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { setTranslucent(initialTrans) }
        }
        applyOrientationForLayout(savedLayout)

        rootContainer = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(initialBg)
        }

        webView = WebView(this).apply {
            setBackgroundColor(initialBg)
            if (forceSoftwareWebLayer) {
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            }
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = true
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    safeBrowsingEnabled = false
                }
                userAgentString = browserUa
            }

            cookieManager.setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(TvBridge(), "AndroidBridge")

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString() ?: return super.shouldInterceptRequest(view, request)
                    val noStoreHeaders = mapOf(
                        "Access-Control-Allow-Origin" to "*",
                        "Cache-Control" to "no-store, no-cache, must-revalidate"
                    )
                    if (reqUrl.contains("/sources/") && reqUrl.contains(".js")) {
                        val relPart = reqUrl
                            .substringAfter("/sources/")
                            .substringBefore("?")
                            .substringBefore("#")
                            .trimStart('/')
                        if (relPart.isNotEmpty() && !relPart.contains("..")) {
                            val cleanRel = "sources/$relPart"
                            val overrideFile = updateManager.getOverriddenAssetFile(cleanRel)
                            val stream = runCatching {
                                (if (overrideFile != null) {
                                    openFileOrDecryptStream(overrideFile)
                                } else {
                                    null
                                }) ?: openAssetOrDecryptStream(cleanRel)
                            }.getOrNull()
                            if (stream != null) {
                                return WebResourceResponse(
                                    "application/javascript",
                                    "UTF-8",
                                    200,
                                    "OK",
                                    noStoreHeaders,
                                    stream
                                )
                            }
                        }
                    }
                    if (reqUrl.startsWith("file:///android_asset/index.html")) {
                        val stream = openAssetOrDecryptStream("index.html")
                            ?: """<!DOCTYPE html><html lang="ar" dir="rtl"><head><meta charset="utf-8"><style>body{background:#020306;color:#f5b942;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;text-align:center;padding:24px}</style></head><body><div><h2>تعذر فك تشفير واجهة OEMixy</h2><p style="color:#cbd5e1">تأكد من تطابق مفتاح التشفير OE_KEY أثناء بناء النسخة</p></div></body></html>"""
                                .byteInputStream(Charsets.UTF_8)
                        return WebResourceResponse(
                            "text/html",
                            "UTF-8",
                            200,
                            "OK",
                            noStoreHeaders,
                            stream
                        )
                    }
                    if (reqUrl.contains("/oemixy_ota/index.html")) {
                        val localHtml = updateManager.getLocalEntryFile()
                        val stream = (if (localHtml.exists()) {
                            runCatching { openFileOrDecryptStream(localHtml) }.getOrNull()
                        } else null) ?: openAssetOrDecryptStream("index.html")
                        if (stream != null) {
                            return WebResourceResponse(
                                "text/html",
                                "UTF-8",
                                200,
                                "OK",
                                noStoreHeaders,
                                stream
                            )
                        }
                    }
                    if (reqUrl.contains("/fonts/") && reqUrl.contains(".ttf")) {
                        val fontName = reqUrl.substringAfter("/fonts/").substringBefore("?").substringBefore("#").lowercase()
                        val fontRes = when (fontName) {
                            "cairo.ttf" -> R.font.cairo
                            "tajawal.ttf" -> R.font.tajawal
                            "noto_sans_arabic.ttf" -> R.font.noto_sans_arabic
                            "amiri.ttf" -> R.font.amiri
                            "readex_pro.ttf" -> R.font.readex_pro
                            else -> 0
                        }
                        if (fontRes != 0) {
                            val fontStream = runCatching { assets.open("fonts/$fontName") }.getOrNull()
                                ?: runCatching { resources.openRawResource(fontRes) }.getOrNull()
                            if (fontStream != null) {
                                return WebResourceResponse(
                                    "font/ttf",
                                    null,
                                    200,
                                    "OK",
                                    mapOf("Access-Control-Allow-Origin" to "*"),
                                    fontStream
                                )
                            }
                        }
                    }
                    if (reqUrl.contains("oemixy-mark.png")) {
                        val overrideMark = updateManager.getOverriddenAssetFile("oemixy-mark.png")
                        val markStream = runCatching {
                            overrideMark?.inputStream() ?: assets.open("oemixy-mark.png")
                        }.getOrNull()
                        if (markStream != null) {
                            return WebResourceResponse(
                                "image/png",
                                null,
                                200,
                                "OK",
                                mapOf("Access-Control-Allow-Origin" to "*"),
                                markStream
                            )
                        }
                    }
                    if (reqUrl.contains("/logos/")) {
                        val logoFile = reqUrl
                            .substringAfter("/logos/")
                            .substringBefore("?")
                            .substringBefore("#")
                            .trimStart('/')
                        if (logoFile.isNotEmpty() && !logoFile.contains("..")) {
                            val lower = logoFile.lowercase()
                            val mime = when {
                                lower.endsWith(".png") -> "image/png"
                                lower.endsWith(".webp") -> "image/webp"
                                lower.endsWith(".svg") -> "image/svg+xml"
                                else -> "image/jpeg"
                            }
                            val overrideLogo = updateManager.getOverriddenAssetFile("logos/$logoFile")
                            val stream = runCatching {
                                overrideLogo?.inputStream() ?: assets.open("logos/$logoFile")
                            }.getOrNull()
                            if (stream != null) {
                                return WebResourceResponse(
                                    mime,
                                    null,
                                    200,
                                    "OK",
                                    mapOf("Access-Control-Allow-Origin" to "*"),
                                    stream
                                )
                            }
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val p = getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                    val mode = p.getString(KEY_THEME, "dark") ?: "dark"
                    val layout = p.getString(KEY_LAYOUT, "vertical") ?: "vertical"
                    val lang = p.getString(KEY_LANG, "ar") ?: "ar"
                    val uiQuality = p.getString(KEY_UI_QUALITY, "auto") ?: "auto"
                    val ui3d = p.getBoolean(KEY_UI_3D, false)
                    val uiFontScale = p.getString(KEY_UI_FONT_SCALE, "md") ?: "md"
                    val playerMode = p.getString(KEY_PLAYER_MODE, "internal") ?: "internal"
                    applyThemeToWeb(mode)
                    applyLayoutToWeb(layout)
                    applyLangToWeb(lang)
                    applyUiQualityToWeb(uiQuality)
                    applyUi3dToWeb(ui3d)
                    applyUiFontScaleToWeb(uiFontScale)
                    applyPlayerModeToWeb(playerMode)
                    syncSubtitlePrefsToWeb()
                    syncPlayerAppearancePrefsToWeb()

                    if (!initialUpdateChecked) {
                        initialUpdateChecked = true
                        lifecycleScope.launch {
                            val check = updateManager.checkStartupUpdates(lang)
                            if (check.sourcesUpdatedSilently && check.updatedSourceFiles.isNotEmpty()) {
                                val arr = JSONArray(check.updatedSourceFiles).toString()
                                runOnUiThread {
                                    if (!isFinishing && !isDestroyed) {
                                        webView.evaluateJavascript(
                                            "if (window.onSourcesAutoUpdated) window.onSourcesAutoUpdated(${check.remoteSourcesVersion}, $arr);",
                                            null
                                        )
                                    }
                                }
                                notifyJsStatus(check.message)
                            }
                            if (check.appUpdateAvailable) {
                                pendingApkUpdateUrl = if (check.isApkUpdate) check.apkUrl else ""
                                notifyJsUpdateAvailable(
                                    check.remoteAppVersion,
                                    check.currentAppVersion,
                                    check.message
                                )
                            }
                        }
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    if (view === webView && !isFinishing && !isDestroyed) {
                        forceSoftwareWebLayer = true
                        runOnUiThread {
                            (view.parent as? ViewGroup)?.removeView(view)
                            runCatching { view.destroy() }
                            recreate()
                        }
                        return true
                    }
                    return super.onRenderProcessGone(view, detail)
                }
            }
        }

        setupChallengeOverlay(cookieManager)

        rootContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        rootContainer.addView(
            cfOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(rootContainer)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })

        loadEntryPage()
    }

    private fun currentLang(): String {
        return getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).getString(KEY_LANG, "ar") ?: "ar"
    }

    private fun applyOrientationForLayout(layout: String) {
        runCatching {
            requestedOrientation = if (layout == "phone") {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            } else {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
        }
    }

    private fun seedDefaultSiteCookies(cm: CookieManager) {
        val febToken = AssetVault.getFebboxToken()
        val tbToken = AssetVault.getTeleboxToken()
        runCatching {
            if (febToken.isNotBlank()) {
                cm.setCookie("https://www.febbox.com", "ui=$febToken; path=/")
                cm.setCookie("https://febbox.com", "ui=$febToken; path=/")
            }
            if (tbToken.isNotBlank()) {
                cm.setCookie("https://www.telebox.online", "token=$tbToken; path=/")
                cm.setCookie("https://telebox.online", "token=$tbToken; path=/")
            }
            cm.flush()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupChallengeOverlay(cookieManager: CookieManager) {
        cfOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#E6030508"))
            isClickable = true
        }

        val cardWidth = (resources.displayMetrics.widthPixels * 0.82f).toInt().coerceIn(dp(320), dp(920))
        val cardHeight = (resources.displayMetrics.heightPixels * 0.78f).toInt().coerceIn(dp(340), dp(620))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5080B10"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#F5B942"))
            }
            clipToOutline = true
            layoutParams = FrameLayout.LayoutParams(cardWidth, cardHeight, Gravity.CENTER)
        }

        cfHintLabel = TextView(this).apply {
            text = "التحقق من حماية الموقع • حرّك المؤشر بالأسهم واضغط OK على زر الإثبات (BACK للإلغاء)"
            setTextColor(Color.parseColor("#F5B942"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#FF0F141D"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }

        val webWrapper = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        challengeWebView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0A0E14"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                @Suppress("DEPRECATION")
                databaseEnabled = true
                userAgentString = browserUa
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                useWideViewPort = true
                loadWithOverviewMode = true
            }
            cookieManager.setAcceptThirdPartyCookies(this, true)
        }

        virtualCursorView = VirtualCursorView(this)

        webWrapper.addView(
            challengeWebView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        webWrapper.addView(
            virtualCursorView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        card.addView(cfHintLabel)
        card.addView(webWrapper)
        cfOverlay.addView(card)
    }

    private fun rootHostKey(urlStr: String): String {
        return runCatching {
            val host = URL(urlStr).host.lowercase().removePrefix("www.")
            val parts = host.split(".")
            if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else host
        }.getOrDefault("")
    }

    private fun exactHostKey(urlStr: String): String {
        return runCatching {
            URL(urlStr).host.lowercase().removePrefix("www.")
        }.getOrDefault("")
    }

    private fun markHostSolved(urlStr: String) {
        val root = rootHostKey(urlStr)
        val exact = exactHostKey(urlStr)
        val now = System.currentTimeMillis()
        val editor = getSharedPreferences(PREFS_CF, Context.MODE_PRIVATE).edit()
        if (root.isNotBlank()) editor.putLong("cf_solved_$root", now)
        if (exact.isNotBlank()) editor.putLong("cf_solved_$exact", now)
        editor.apply()
        runCatching { CookieManager.getInstance().flush() }
    }

    private fun clearHostSolved(urlStr: String) {
        val root = rootHostKey(urlStr)
        val exact = exactHostKey(urlStr)
        val editor = getSharedPreferences(PREFS_CF, Context.MODE_PRIVATE).edit()
        if (root.isNotBlank()) editor.remove("cf_solved_$root")
        if (exact.isNotBlank()) editor.remove("cf_solved_$exact")
        editor.apply()
    }

    private fun isHostSolvedRecently(urlStr: String): Boolean {
        val prefs = getSharedPreferences(PREFS_CF, Context.MODE_PRIVATE)
        val root = rootHostKey(urlStr)
        val exact = exactHostKey(urlStr)
        val tsRoot = if (root.isNotBlank()) prefs.getLong("cf_solved_$root", 0L) else 0L
        val tsExact = if (exact.isNotBlank()) prefs.getLong("cf_solved_$exact", 0L) else 0L
        val latest = maxOf(tsRoot, tsExact)
        return latest > 0L && (System.currentTimeMillis() - latest <= CF_TTL_MS)
    }

    private fun loadEntryPage(cacheBustVersion: Int? = null) {
        val localHtml = updateManager.getLocalEntryFile()
        if (updateManager.hasLocalOta() && localHtml.exists()) {
            val suffix = if (cacheBustVersion != null) {
                "?v=$cacheBustVersion&t=${System.currentTimeMillis()}"
            } else {
                "?v=${updateManager.getEffectiveVersion()}"
            }
            webView.loadUrl("file://${localHtml.absolutePath}$suffix")
        } else {
            val suffix = if (cacheBustVersion != null) {
                "?v=$cacheBustVersion&t=${System.currentTimeMillis()}"
            } else {
                ""
            }
            webView.loadUrl("file:///android_asset/index.html$suffix")
        }
    }

    private fun openFileOrDecryptStream(file: File): InputStream? {
        return runCatching {
            val head = ByteArray(8)
            val n = FileInputStream(file).use { it.read(head) }
            val isEnc = n == 8 && String(head, Charsets.US_ASCII) == "OEMXENC1"
            if (isEnc) {
                AssetVault.openDecryptedStreamStrict(file.readBytes())
            } else {
                FileInputStream(file)
            }
        }.getOrNull()
    }

    private fun openAssetOrDecryptStream(relPath: String): InputStream? {
        return runCatching {
            val head = ByteArray(8)
            val n = assets.open(relPath).use { it.read(head) }
            val isEnc = n == 8 && String(head, Charsets.US_ASCII) == "OEMXENC1"
            if (isEnc) {
                AssetVault.openAssetDecryptedStreamStrict(assets, relPath)
            } else {
                assets.open(relPath)
            }
        }.getOrNull()
    }

    private fun reloadEntryPage(cacheBustVersion: Int? = null) {
        runOnUiThread {
            loadEntryPage(cacheBustVersion)
        }
    }

    private fun sanitizeTheme(mode: String): String {
        return when (mode) {
            "transparent", "dark", "gray", "blue", "red", "violet", "emerald" -> mode
            else -> "dark"
        }
    }

    private fun nativeBgColorForTheme(mode: String): Int {
        return when (sanitizeTheme(mode)) {
            "transparent" -> Color.TRANSPARENT
            "gray" -> Color.parseColor("#14181F")
            "blue" -> Color.parseColor("#061124")
            "red" -> Color.parseColor("#1C070B")
            "violet" -> Color.parseColor("#120922")
            "emerald" -> Color.parseColor("#061B14")
            else -> Color.parseColor("#020306")
        }
    }

    private fun applyThemeToWeb(mode: String) {
        val clean = sanitizeTheme(mode)
        val isTrans = clean == "transparent"
        val bgColor = nativeBgColorForTheme(clean)
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            window.setBackgroundDrawable(ColorDrawable(bgColor))
            if (isTrans) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { setTranslucent(isTrans) }
            }
            rootContainer.setBackgroundColor(bgColor)
            webView.setBackgroundColor(bgColor)
            webView.evaluateJavascript(
                "if (window.onAndroidTheme) window.onAndroidTheme('$clean');",
                null
            )
        }
    }

    private fun applyLayoutToWeb(layout: String) {
        val clean = when (layout) {
            "horizontal" -> "horizontal"
            "grid" -> "grid"
            "phone" -> "phone"
            else -> "vertical"
        }
        runOnUiThread {
            applyOrientationForLayout(clean)
            webView.evaluateJavascript(
                "if (window.onAndroidLayout) window.onAndroidLayout('$clean');",
                null
            )
        }
    }

    private fun applyLangToWeb(lang: String) {
        val clean = when (lang) {
            "fr" -> "fr"
            "en" -> "en"
            else -> "ar"
        }
        runOnUiThread {
            webView.evaluateJavascript(
                "if (window.onAndroidLanguage) window.onAndroidLanguage('$clean');",
                null
            )
        }
    }

    private fun applyUiQualityToWeb(q: String) {
        val clean = if (q in listOf("auto", "4k", "fhd", "hd", "sd")) q else "auto"
        runOnUiThread {
            webView.evaluateJavascript("if (window.onAndroidUiQuality) window.onAndroidUiQuality('$clean');", null)
        }
    }

    private fun applyUi3dToWeb(enabled: Boolean) {
        runOnUiThread {
            webView.evaluateJavascript("if (window.onAndroidUi3d) window.onAndroidUi3d(${if (enabled) "true" else "false"});", null)
        }
    }

    private fun applyUiFontScaleToWeb(scale: String) {
        val clean = if (scale in listOf("sm", "md", "lg", "xl")) scale else "md"
        runOnUiThread {
            webView.evaluateJavascript("if (window.onAndroidFontScale) window.onAndroidFontScale('$clean');", null)
        }
    }

    private fun applyPlayerModeToWeb(mode: String) {
        val clean = if (mode in listOf("internal", "external", "ask")) mode else "internal"
        runOnUiThread {
            webView.evaluateJavascript("if (window.onAndroidPlayerMode) window.onAndroidPlayerMode('$clean');", null)
        }
    }

    private fun syncSubtitlePrefsToWeb() {
        val styleJson = SubtitleManager.getStyleConfig(this).toJson().toString()
        val credsJson = SubtitleManager.getProvidersConfig(this).toJson().toString()
        runOnUiThread {
            webView.evaluateJavascript(
                "if (window.onAndroidSubtitlePrefs) window.onAndroidSubtitlePrefs(${JSONObject.quote(styleJson)}, ${JSONObject.quote(credsJson)});",
                null
            )
        }
    }

    private fun syncPlayerAppearancePrefsToWeb() {
        val p = getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
        val obj = JSONObject().apply {
            put("showClock24h", p.getBoolean("player_show_clock_24h", true))
            put("showMovieTime", p.getBoolean("player_show_movie_time", true))
            put("bgAlpha", p.getInt("player_ui_bg_alpha", 86).coerceIn(45, 96))
            put("panelTheme", p.getString("player_ui_theme_mode", "dark") ?: "dark")
            put("subFontScalePct", p.getInt("player_sub_font_scale_pct", 100).coerceIn(95, 145))
        }.toString()
        runOnUiThread {
            webView.evaluateJavascript(
                "if (window.onAndroidPlayerAppearancePrefs) window.onAndroidPlayerAppearancePrefs(${JSONObject.quote(obj)});",
                null
            )
        }
    }

    private fun notifyJsStatus(message: String) {
        val escaped = escapeJs(message)
        runOnUiThread {
            webView.evaluateJavascript(
                "if (window.onAndroidStatus) window.onAndroidStatus(\"$escaped\");",
                null
            )
        }
    }

    private fun notifyJsUpdateAvailable(remoteVersion: Int, currentVersion: Int, message: String) {
        val escaped = escapeJs(message)
        runOnUiThread {
            webView.evaluateJavascript(
                "if (window.onUpdateAvailable) window.onUpdateAvailable($remoteVersion, $currentVersion, \"$escaped\");",
                null
            )
        }
    }

    private fun notifyJsNoUpdate(message: String) {
        val escaped = escapeJs(message)
        runOnUiThread {
            webView.evaluateJavascript(
                "if (window.onNoUpdateAvailable) window.onNoUpdateAvailable(\"$escaped\"); else if (window.onAndroidStatus) window.onAndroidStatus(\"$escaped\");",
                null
            )
        }
    }

    private fun escapeJs(text: String): String {
        return text
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", " ")
            .replace("\r", "")
    }

    private fun sendTvKey(keyName: String, onHandledFalse: () -> Unit) {
        val js = """
            (function() {
                if (typeof window.onTvKey === 'function') {
                    return Boolean(window.onTvKey('$keyName'));
                }
                return false;
            })();
        """.trimIndent()

        runOnUiThread {
            webView.evaluateJavascript(js) { rawResult ->
                val handled = rawResult?.trim() == "true"
                if (!handled) {
                    onHandledFalse()
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (cfOverlay.visibility == View.VISIBLE) {
            return handleCfOverlayKey(event)
        }

        val keyCode = event.keyCode
        val isOkKey = keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

        if (isOkKey) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    isOkPressed = true
                    isOkLongTriggered = false
                    okHoldCount = 0
                    mainHandler.removeCallbacks(okLongPressRunnable)
                    mainHandler.postDelayed(okLongPressRunnable, LONG_PRESS_MS)
                } else {
                    okHoldCount++
                    if (!isOkLongTriggered && (event.repeatCount >= 4 || okHoldCount >= 4)) {
                        isOkLongTriggered = true
                        mainHandler.removeCallbacks(okLongPressRunnable)
                        sendTvKey("LONG_OK") {}
                    }
                }
                return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                mainHandler.removeCallbacks(okLongPressRunnable)
                val wasLong = isOkLongTriggered
                isOkPressed = false
                isOkLongTriggered = false
                if (!wasLong) {
                    sendTvKey("OK") {}
                }
                return true
            }
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    sendTvKey("UP") {}
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    sendTvKey("DOWN") {}
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    sendTvKey("LEFT") {}
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    sendTvKey("RIGHT") {}
                    return true
                }
                KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_BOOKMARK,
                KeyEvent.KEYCODE_INFO -> {
                    sendTvKey("LONG_OK") {}
                    return true
                }
                KeyEvent.KEYCODE_SEARCH -> {
                    sendTvKey("SEARCH") {}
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
        if (cfOverlay.visibility == View.VISIBLE) {
            activeCfPollJob?.cancel()
            hideCfOverlay()
            activeCfDeferred?.complete(null)
            activeCfDeferred = null
            return
        }
        sendTvKey("BACK") {
            finishAndRemoveTask()
        }
    }

    private fun handleCfOverlayKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_UP) {
            cfMoveStreak = 0
            return code == KeyEvent.KEYCODE_DPAD_UP ||
                code == KeyEvent.KEYCODE_DPAD_DOWN ||
                code == KeyEvent.KEYCODE_DPAD_LEFT ||
                code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                code == KeyEvent.KEYCODE_DPAD_CENTER ||
                code == KeyEvent.KEYCODE_ENTER
        }

        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)

        cfMoveStreak = if (event.repeatCount > 0) (cfMoveStreak + 1).coerceAtMost(8) else 0
        val step = 24f + cfMoveStreak * 8f

        return when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                val edge = virtualCursorView.moveBy(0f, -step)
                if (edge) challengeWebView.scrollBy(0, -100)
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                val edge = virtualCursorView.moveBy(0f, step)
                if (edge) challengeWebView.scrollBy(0, 100)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                virtualCursorView.moveBy(-step, 0f)
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                virtualCursorView.moveBy(step, 0f)
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> {
                simulateWebTouchClick(virtualCursorView.cursorX, virtualCursorView.cursorY)
                true
            }
            KeyEvent.KEYCODE_ESCAPE -> {
                handleBackAction()
                true
            }
            else -> super.dispatchKeyEvent(event)
        }
    }

    private fun simulateWebTouchClick(x: Float, y: Float) {
        virtualCursorView.triggerClickPulse()
        val downTime = SystemClock.uptimeMillis()
        val downEvent = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val upEvent = MotionEvent.obtain(downTime, downTime + 55L, MotionEvent.ACTION_UP, x, y, 0)
        challengeWebView.dispatchTouchEvent(downEvent)
        challengeWebView.dispatchTouchEvent(upEvent)
        downEvent.recycle()
        upEvent.recycle()
    }

    private fun hideCfOverlay() {
        runOnUiThread {
            cfOverlay.visibility = View.GONE
            webView.requestFocus()
        }
    }

    private fun isCloudflareChallenge(html: String, status: Int): Boolean {
        if (html.isBlank()) return status == 403 || status == 503
        val lower = html.lowercase()
        val hasCfMarker = lower.contains("cf-chl") ||
            lower.contains("__cf_chl_") ||
            lower.contains("challenges.cloudflare.com") ||
            lower.contains("challenge-platform") ||
            lower.contains("<title>just a moment...</title>") ||
            lower.contains("<title>attention required! | cloudflare</title>") ||
            lower.contains("verify you are human") ||
            lower.contains("checking your browser")
        return hasCfMarker && (status == 403 || status == 503 || html.length < 400000)
    }

    private suspend fun executeHttpRequest(
        urlStr: String,
        headersJson: String
    ): JSONObject = withContext(Dispatchers.IO) {
        val customHeaders = mutableMapOf<String, String>()
        var useWebView = false
        var timeoutMs = 11000
        var postBody: String? = null
        var returnCookies = false
        var waitSelector = ""
        var autoSubmitView = false

        if (headersJson.isNotBlank()) {
            runCatching {
                val obj = JSONObject(headersJson)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    when {
                        k.equals("X-Use-WebView", true) -> useWebView = v == "1" || v.equals("true", true)
                        k.equals("X-Timeout-Ms", true) -> timeoutMs = v.toIntOrNull()?.coerceIn(2500, 30000) ?: 11000
                        k.equals("X-Body", true) -> postBody = v
                        k.equals("X-Return-Cookies", true) -> returnCookies = v == "1" || v.equals("true", true)
                        k.equals("X-Wait-Selector", true) -> waitSelector = v
                        k.equals("X-Auto-Submit-View", true) -> autoSubmitView = v == "1" || v.equals("true", true)
                        else -> customHeaders[k] = v
                    }
                }
            }
        }

        if (useWebView && postBody == null) {
            val recentlySolved = isHostSolvedRecently(urlStr)
            val html = solveInWebView(
                urlStr,
                customHeaders,
                interactiveOnChallenge = !recentlySolved,
                waitSelector = waitSelector,
                autoSubmitView = autoSubmitView
            )
            val cookies = runCatching { CookieManager.getInstance().getCookie(urlStr).orEmpty() }.getOrDefault("")
            return@withContext JSONObject().apply {
                put("ok", !html.isNullOrBlank())
                put("status", if (!html.isNullOrBlank()) 200 else 403)
                put("url", urlStr)
                put("body", html.orEmpty())
                if (returnCookies) put("cookies", cookies)
            }
        }

        var conn: HttpURLConnection? = null
        try {
            var currentUrl = urlStr
            var redirects = 0
            var responseCode = 0
            var finalUrl = urlStr
            var body = ""

            while (redirects <= 5) {
                val url = URL(currentUrl)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    useCaches = false
                    requestMethod = if (postBody != null && redirects == 0) "POST" else "GET"

                    setRequestProperty("User-Agent", browserUa)
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    setRequestProperty("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")

                    val cmCookies = runCatching { CookieManager.getInstance().getCookie(currentUrl) }.getOrNull()
                    if (!cmCookies.isNullOrBlank() && !customHeaders.keys.any { it.equals("Cookie", true) }) {
                        setRequestProperty("Cookie", cmCookies)
                    }

                    for ((k, v) in customHeaders) {
                        setRequestProperty(k, v)
                    }

                    if (postBody != null && redirects == 0) {
                        doOutput = true
                        if (!customHeaders.keys.any { it.equals("Content-Type", true) }) {
                            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                        }
                        if (postBody.isEmpty()) {
                            setFixedLengthStreamingMode(0)
                        } else {
                            outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(postBody) }
                        }
                    }
                }

                val setCookies = conn.headerFields["Set-Cookie"] ?: conn.headerFields["set-cookie"]
                if (!setCookies.isNullOrEmpty()) {
                    val cm = CookieManager.getInstance()
                    for (sc in setCookies) {
                        cm.setCookie(currentUrl, sc)
                    }
                    runCatching { cm.flush() }
                }

                responseCode = conn.responseCode
                finalUrl = conn.url.toString()

                if (responseCode in 301..308 && responseCode != 304) {
                    val loc = conn.getHeaderField("Location") ?: break
                    currentUrl = URL(url, loc).toString()
                    conn.disconnect()
                    redirects++
                    continue
                }

                val stream = if (responseCode in 200..399) conn.inputStream else conn.errorStream
                body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                break
            }

            if (postBody == null && isCloudflareChallenge(body, responseCode)) {
                clearHostSolved(urlStr)
                val solvedHtml = solveInWebView(urlStr, customHeaders, interactiveOnChallenge = true)
                if (!solvedHtml.isNullOrBlank() && !isCloudflareChallenge(solvedHtml, 200)) {
                    val cookies = runCatching { CookieManager.getInstance().getCookie(urlStr).orEmpty() }.getOrDefault("")
                    return@withContext JSONObject().apply {
                        put("ok", true)
                        put("status", 200)
                        put("url", urlStr)
                        put("body", solvedHtml)
                        if (returnCookies) put("cookies", cookies)
                    }
                }
            }

            val cookies = runCatching { CookieManager.getInstance().getCookie(finalUrl).orEmpty() }.getOrDefault("")
            JSONObject().apply {
                put("ok", responseCode in 200..299)
                put("status", responseCode)
                put("url", finalUrl)
                put("body", body)
                if (returnCookies) put("cookies", cookies)
            }
        } catch (e: Exception) {
            JSONObject().apply {
                put("ok", false)
                put("status", 0)
                put("url", urlStr)
                put("body", "")
                put("error", e.message ?: "Network error")
            }
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun solveInWebView(
        urlStr: String,
        headers: Map<String, String>,
        interactiveOnChallenge: Boolean,
        waitSelector: String = "",
        autoSubmitView: Boolean = false
    ): String? = cfMutex.withLock {
        val resultDeferred = CompletableDeferred<String?>()
        activeCfDeferred = resultDeferred
        var viewFormSubmitted = false
        var cfClearExtraWaits = 0

        withContext(Dispatchers.Main) {
            activeCfPollJob?.cancel()
            if (interactiveOnChallenge) {
                cfOverlay.visibility = View.VISIBLE
                virtualCursorView.resetToCenter()
            }

            challengeWebView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val loadedUrl = url ?: urlStr
                    if (loadedUrl == "about:blank") return

                    activeCfPollJob?.cancel()
                    activeCfPollJob = lifecycleScope.launch {
                        delay(400)
                        for (attempt in 0 until 95) {
                            if (resultDeferred.isCompleted) break
                            val snapshot = readChallengeDom(waitSelector)
                            val readyState = snapshot.first
                            val html = snapshot.second
                            val hasWaitMatch = snapshot.third
                            val isCf = isCloudflareChallenge(html, 200)

                            if (!isCf && autoSubmitView && !viewFormSubmitted && html.contains("name=\"View\"", true) && !html.contains("serversList", true)) {
                                viewFormSubmitted = true
                                withContext(Dispatchers.Main) {
                                    challengeWebView.evaluateJavascript(
                                        "(function(){var inp=document.querySelector('form input[name=\"View\"]');if(inp&&inp.form){inp.form.submit();return true;}return false;})();",
                                        null
                                    )
                                }
                                delay(900)
                                continue
                            }

                            if (!isCf && html.length > 500 && (readyState == "complete" || attempt > 4)) {
                                if (waitSelector.isNotBlank() && !hasWaitMatch && cfClearExtraWaits < 4) {
                                    cfClearExtraWaits++
                                    delay(450)
                                    continue
                                }
                                markHostSolved(urlStr)
                                markHostSolved(loadedUrl)
                                delay(150)
                                hideCfOverlay()
                                resultDeferred.complete(html)
                                break
                            }

                            if (interactiveOnChallenge && isCf && attempt >= 4 && cfOverlay.visibility != View.VISIBLE) {
                                runOnUiThread {
                                    cfOverlay.visibility = View.VISIBLE
                                    virtualCursorView.resetToCenter()
                                }
                            }
                            delay(450)
                        }
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true && !resultDeferred.isCompleted) {
                        hideCfOverlay()
                        resultDeferred.complete(null)
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    if (!resultDeferred.isCompleted) {
                        hideCfOverlay()
                        resultDeferred.complete(null)
                    }
                    return true
                }
            }

            challengeWebView.loadUrl(urlStr, headers)
        }

        val resolved = withTimeoutOrNull(50000L) {
            resultDeferred.await()
        }

        withContext(Dispatchers.Main) {
            activeCfPollJob?.cancel()
            activeCfPollJob = null
            if (!resultDeferred.isCompleted) resultDeferred.cancel()
            activeCfDeferred = null
            hideCfOverlay()
            challengeWebView.loadUrl("about:blank")
        }
        resolved
    }

    private suspend fun readChallengeDom(waitSelector: String = ""): Triple<String, String, Boolean> = withContext(Dispatchers.Main) {
        val deferred = CompletableDeferred<Triple<String, String, Boolean>>()
        val selArg = JSONObject.quote(waitSelector)
        challengeWebView.evaluateJavascript(
            "(function(){var sel=$selArg;var m=sel?Boolean(document.querySelector(sel)):true;return JSON.stringify({s:document.readyState,h:document.documentElement?document.documentElement.outerHTML:'',m:m});})();"
        ) { raw ->
            try {
                val unquoted = JSONObject("{\"v\":$raw}").optString("v", "{}")
                val parsed = JSONObject(unquoted)
                deferred.complete(
                    Triple(
                        parsed.optString("s", ""),
                        parsed.optString("h", ""),
                        parsed.optBoolean("m", true)
                    )
                )
            } catch (_: Exception) {
                deferred.complete(Triple("", "", false))
            }
        }
        withTimeoutOrNull(2500L) { deferred.await() } ?: Triple("", "", false)
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            v.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun installApkFile(apkFile: File, lang: String) {
        if (!apkFile.exists()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            pendingInstallApkFile = apkFile
            val msg = when (lang) {
                "fr" -> "Autorisez l'installation d'applications pour OEMixy puis revenez"
                "en" -> "Allow app installs for OEMixy to continue updating"
                else -> "اسمح بتثبيت التطبيقات من OEMixy لإكمال التحديث فوق النسخة الحالية"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            notifyJsStatus(msg)
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            runCatching {
                unknownSourcesLauncher.launch(intent)
            }.onFailure {
                pendingInstallApkFile = null
                launchApkInstaller(apkFile, lang)
            }
            return
        }
        launchApkInstaller(apkFile, lang)
    }

    private fun launchApkInstaller(apkFile: File, lang: String) {
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(installIntent)
        }.onFailure {
            val errMsg = when (lang) {
                "fr" -> "Impossible d'ouvrir l'installateur APK"
                "en" -> "Unable to open APK installer"
                else -> "تعذر فتح مثبت التحديث APK"
            }
            notifyJsStatus(errMsg)
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        activeCfPollJob?.cancel()
        activeCfPollJob = null
        activeCfDeferred?.cancel()
        activeCfDeferred = null
        if (::challengeWebView.isInitialized) {
            runCatching {
                (challengeWebView.parent as? ViewGroup)?.removeView(challengeWebView)
                challengeWebView.stopLoading()
                challengeWebView.destroy()
            }
        }
        if (::webView.isInitialized) {
            runCatching {
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.stopLoading()
                webView.destroy()
            }
        }
        super.onDestroy()
    }

    inner class TvBridge {
        @JavascriptInterface
        fun fetchUrl(requestId: String, urlStr: String, headersJson: String?) {
            lifecycleScope.launch {
                val result = executeHttpRequest(urlStr, headersJson.orEmpty())
                val jsonPayload = result.toString()
                runOnUiThread {
                    webView.evaluateJavascript(
                        "if (window.onNativeHttpResult) window.onNativeHttpResult(${JSONObject.quote(requestId)}, $jsonPayload);",
                        null
                    )
                }
            }
        }

        @JavascriptInterface
        fun setSiteCookie(urlStr: String, cookieStr: String) {
            if (urlStr.isBlank() || cookieStr.isBlank()) return
            runCatching {
                val cm = CookieManager.getInstance()
                for (part in cookieStr.split(";")) {
                    val trimmed = part.trim()
                    if (trimmed.contains("=")) {
                        cm.setCookie(urlStr, "$trimmed; path=/")
                    }
                }
                cm.flush()
            }
        }

        @JavascriptInterface
        fun getDefaultSourceToken(sourceId: String): String {
            return when (sourceId.trim().lowercase()) {
                "showbox", "febbox" -> AssetVault.getFebboxToken()
                "telebox" -> AssetVault.getTeleboxToken()
                else -> ""
            }
        }

        @JavascriptInterface
        fun openTvSearchInput(title: String?, prefill: String?) {
            val lang = currentLang()
            val hintText = when (lang) {
                "fr" -> "Tapez le nom du film ou de la série..."
                "en" -> "Type movie or series name..."
                else -> "اكتب اسم الفيلم أو المسلسل..."
            }
            val positiveText = when (lang) {
                "fr" -> "Rechercher"
                "en" -> "Search"
                else -> "بحث الآن"
            }
            val negativeText = when (lang) {
                "fr" -> "Annuler"
                "en" -> "Cancel"
                else -> "إلغاء"
            }
            val defaultTitle = when (lang) {
                "fr" -> "Recherche"
                "en" -> "Search"
                else -> "بحث"
            }

            runOnUiThread {
                val edit = EditText(this@MainActivity).apply {
                    setText(prefill.orEmpty())
                    setSelection(text.length)
                    hint = hintText
                    setHintTextColor(Color.parseColor("#8A99AD"))
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    isSingleLine = true
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    imeOptions = EditorInfo.IME_ACTION_SEARCH
                    setBackgroundColor(Color.parseColor("#FF101520"))
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }

                val wrap = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(10), dp(18), dp(6))
                    addView(edit)
                }

                val dialog = AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(title?.takeIf { it.isNotBlank() } ?: defaultTitle)
                    .setView(wrap)
                    .setPositiveButton(positiveText) { d, _ ->
                        val q = edit.text?.toString().orEmpty().trim()
                        d.dismiss()
                        if (q.isNotBlank()) submitNativeSearch(q) else notifyNativeSearchCanceled()
                    }
                    .setNegativeButton(negativeText) { d, _ ->
                        d.dismiss()
                        notifyNativeSearchCanceled()
                    }
                    .setOnCancelListener {
                        notifyNativeSearchCanceled()
                    }
                    .create()

                edit.setOnEditorActionListener { _, actionId, event ->
                    val isEnter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                    if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || isEnter) {
                        val q = edit.text?.toString().orEmpty().trim()
                        dialog.dismiss()
                        if (q.isNotBlank()) submitNativeSearch(q) else notifyNativeSearchCanceled()
                        true
                    } else {
                        false
                    }
                }

                dialog.setOnShowListener {
                    edit.requestFocus()
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    edit.postDelayed({
                        imm?.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
                    }, 120L)
                }
                dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
                dialog.show()
            }
        }

        private fun submitNativeSearch(query: String) {
            val quoted = JSONObject.quote(query)
            runOnUiThread {
                webView.requestFocus()
                webView.evaluateJavascript(
                    "if (window.onTvSearchSubmitted) window.onTvSearchSubmitted($quoted);",
                    null
                )
            }
        }

        private fun notifyNativeSearchCanceled() {
            runOnUiThread {
                webView.requestFocus()
                webView.evaluateJavascript(
                    "if (window.onTvSearchCanceled) window.onTvSearchCanceled();",
                    null
                )
            }
        }

        @JavascriptInterface
        fun playStream(url: String, title: String) {
            playStreamWithDetails(url, title, "", "", "", "")
        }

        @JavascriptInterface
        fun playStreamWithData(url: String, title: String, headersJson: String?, serversJson: String?) {
            playStreamWithDetails(url, title, headersJson, serversJson, "", "")
        }

        @JavascriptInterface
        fun playStreamWithDetails(
            url: String,
            title: String,
            headersJson: String?,
            serversJson: String?,
            mediaTitle: String?,
            subtitlesJson: String?
        ) {
            if (url.isBlank()) return
            runOnUiThread {
                val intent = Intent(this@MainActivity, PlayerActivity::class.java).apply {
                    putExtra(PlayerActivity.EXTRA_STREAM_URL, url)
                    putExtra(PlayerActivity.EXTRA_STREAM_TITLE, title)
                    putExtra(PlayerActivity.EXTRA_STREAM_HEADERS, headersJson.orEmpty())
                    putExtra(PlayerActivity.EXTRA_SERVERS_JSON, serversJson.orEmpty())
                    putExtra(PlayerActivity.EXTRA_MEDIA_TITLE, mediaTitle.orEmpty())
                    putExtra(PlayerActivity.EXTRA_SUBTITLES_JSON, subtitlesJson.orEmpty())
                }
                startActivity(intent)
            }
        }

        @JavascriptInterface
        fun playExternal(url: String, title: String, headersJson: String?) {
            if (url.isBlank()) return
            val hdrs = mutableMapOf<String, String>()
            if (!headersJson.isNullOrBlank()) {
                runCatching {
                    val obj = JSONObject(headersJson)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = obj.optString(k, "")
                        if (v.isNotBlank()) hdrs[k] = v
                    }
                }
            }
            runOnUiThread {
                val ok = PlayerActivity.launchExternalPlayer(this@MainActivity, url, title, hdrs)
                if (!ok) {
                    val msg = when (currentLang()) {
                        "fr" -> "Aucun lecteur externe installé (VLC ou MX Player)"
                        "en" -> "No external video player installed (VLC or MX Player)"
                        else -> "لا يوجد مشغل فيديو خارجي مثبت (مثل VLC أو MX Player)"
                    }
                    notifyJsStatus(msg)
                }
            }
        }

        @JavascriptInterface
        fun checkUpdates() {
            val lang = currentLang()
            lifecycleScope.launch {
                val check = updateManager.checkForManualUpdate(lang)
                if (check.updateAvailable) {
                    pendingApkUpdateUrl = if (check.isApkUpdate) check.apkUrl else ""
                    notifyJsUpdateAvailable(check.remoteVersion, check.currentVersion, check.message)
                } else if (check.reachable) {
                    pendingApkUpdateUrl = ""
                    notifyJsNoUpdate(check.message)
                } else {
                    notifyJsStatus(check.message)
                }
            }
        }

        @JavascriptInterface
        fun applyAvailableUpdate() {
            val lang = currentLang()
            val apkUrl = pendingApkUpdateUrl
            lifecycleScope.launch {
                if (apkUrl.isNotBlank()) {
                    val startMsg = when (lang) {
                        "fr" -> "Téléchargement de la mise à jour APK..."
                        "en" -> "Downloading APK update..."
                        else -> "جاري تحميل التحديث الجديد..."
                    }
                    notifyJsStatus(startMsg)
                    val apkFile = updateManager.downloadApkUpdate(apkUrl) { pct ->
                        val progressMsg = when (lang) {
                            "fr" -> "Téléchargement APK : $pct%"
                            "en" -> "Downloading APK: $pct%"
                            else -> "جاري تحميل التحديث: $pct%"
                        }
                        notifyJsStatus(progressMsg)
                    }
                    if (apkFile != null && apkFile.exists()) {
                        runOnUiThread {
                            installApkFile(apkFile, lang)
                        }
                    } else {
                        val failMsg = when (lang) {
                            "fr" -> "Échec du téléchargement de l'APK"
                            "en" -> "Failed to download APK update"
                            else -> "تعذر تحميل ملف التحديث APK، حاول مجدداً"
                        }
                        notifyJsStatus(failMsg)
                    }
                } else {
                    val loadingMsg = when (lang) {
                        "fr" -> "Téléchargement et installation de la mise à jour..."
                        "en" -> "Downloading and applying update..."
                        else -> "جاري تحميل وتثبيت التحديث..."
                    }
                    notifyJsStatus(loadingMsg)
                    val result = updateManager.checkAndApplyUpdate(force = true, lang = lang)
                    notifyJsStatus(result.message)
                    if (result.updated) {
                        delay(450)
                        reloadEntryPage(cacheBustVersion = result.version)
                    }
                }
            }
        }

        @JavascriptInterface
        fun setThemeMode(mode: String) {
            val clean = sanitizeTheme(mode)
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_THEME, clean)
                .apply()
            applyThemeToWeb(clean)
        }

        @JavascriptInterface
        fun setLayoutMode(mode: String) {
            val clean = when (mode) {
                "horizontal" -> "horizontal"
                "grid" -> "grid"
                "phone" -> "phone"
                else -> "vertical"
            }
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAYOUT, clean)
                .apply()
            applyLayoutToWeb(clean)
        }

        @JavascriptInterface
        fun setAppLanguage(lang: String) {
            val clean = when (lang) {
                "fr" -> "fr"
                "en" -> "en"
                else -> "ar"
            }
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LANG, clean)
                .apply()
            applyLangToWeb(clean)
        }

        @JavascriptInterface
        fun setUiQuality(quality: String) {
            val clean = if (quality in listOf("auto", "4k", "fhd", "hd", "sd")) quality else "auto"
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_UI_QUALITY, clean)
                .apply()
            applyUiQualityToWeb(clean)
        }

        @JavascriptInterface
        fun setUi3dMode(enabled: Boolean) {
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_UI_3D, enabled)
                .apply()
            applyUi3dToWeb(enabled)
        }

        @JavascriptInterface
        fun setUiFontScale(scale: String) {
            val clean = if (scale in listOf("sm", "md", "lg", "xl")) scale else "md"
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_UI_FONT_SCALE, clean)
                .apply()
            applyUiFontScaleToWeb(clean)
        }

        @JavascriptInterface
        fun setPlayerMode(mode: String) {
            val clean = if (mode in listOf("internal", "external", "ask")) mode else "internal"
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PLAYER_MODE, clean)
                .apply()
            applyPlayerModeToWeb(clean)
        }

        @JavascriptInterface
        fun setSubtitleConfig(json: String) {
            val parsed = SubtitleStyleConfig.fromJson(json)
            SubtitleManager.saveStyleConfig(this@MainActivity, parsed)
        }

        @JavascriptInterface
        fun setSubtitleProviders(json: String) {
            val parsed = SubtitleProvidersConfig.fromJson(json)
            SubtitleManager.saveProvidersConfig(this@MainActivity, parsed)
        }

        @JavascriptInterface
        fun setPlayerAppearancePrefs(json: String) {
            runCatching {
                val o = JSONObject(json)
                val themeMode = o.optString("panelTheme", "dark").takeIf { it in listOf("dark", "slate", "glass") } ?: "dark"
                getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).edit()
                    .putBoolean("player_show_clock_24h", o.optBoolean("showClock24h", true))
                    .putBoolean("player_show_movie_time", o.optBoolean("showMovieTime", true))
                    .putInt("player_ui_bg_alpha", o.optInt("bgAlpha", 86).coerceIn(45, 96))
                    .putString("player_ui_theme_mode", themeMode)
                    .putInt("player_sub_font_scale_pct", o.optInt("subFontScalePct", 100).coerceIn(95, 145))
                    .apply()
            }
        }

        @JavascriptInterface
        fun getAppVersion(): String {
            return "v${BuildConfig.VERSION_NAME}"
        }

        @JavascriptInterface
        fun exitApp() {
            runOnUiThread {
                finishAndRemoveTask()
            }
        }
    }

    private class VirtualCursorView(context: Context) : View(context) {
        var cursorX = 240f
            private set
        var cursorY = 160f
            private set

        private var pulseRadius = 0f

        private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFFFF")
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
        }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AA080C12")
            style = Paint.Style.FILL
        }

        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F5B942")
            style = Paint.Style.FILL
        }

        private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#88F5B942")
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }

        fun resetToCenter() {
            post {
                cursorX = (width * 0.38f).coerceAtLeast(50f)
                cursorY = (height * 0.46f).coerceAtLeast(50f)
                invalidate()
            }
        }

        fun moveBy(dx: Float, dy: Float): Boolean {
            val maxW = (width - 14f).coerceAtLeast(14f)
            val maxH = (height - 14f).coerceAtLeast(14f)
            val nextY = cursorY + dy
            val hitVerticalEdge = nextY < 14f || nextY > maxH
            cursorX = (cursorX + dx).coerceIn(14f, maxW)
            cursorY = nextY.coerceIn(14f, maxH)
            invalidate()
            return hitVerticalEdge
        }

        fun triggerClickPulse() {
            pulseRadius = 24f
            invalidate()
            postDelayed({
                pulseRadius = 0f
                invalidate()
            }, 180L)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (pulseRadius > 0f) {
                canvas.drawCircle(cursorX, cursorY, pulseRadius, pulsePaint)
            }
            canvas.drawCircle(cursorX, cursorY, 15f, fillPaint)
            canvas.drawCircle(cursorX, cursorY, 15f, outerRingPaint)
            canvas.drawCircle(cursorX, cursorY, 5f, dotPaint)
        }
    }
}
