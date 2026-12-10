package com.streamixy.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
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
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class MainActivity : AppCompatActivity() {

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val PREFS_UI = "oemixy_ui_prefs"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_LAYOUT = "layout_mode"
        private const val PREFS_CF = "oemixy_cf_prefs"
        private const val CF_TTL_MS = 24L * 60L * 60L * 1000L // 24 hours
        private const val LONG_PRESS_MS = 500L

        private const val FASEL_COOKIE_VALUE = "c90b8d327537abd85965b485cc3d77fe545b7dee"
        private const val FEBBOX_UI_TOKEN =
            "eyJ0eXAiOiJKV1QiLCJhbGciOiJIUzI1NiJ9.eyJpYXQiOjE3OTY1MDgwODYsIm5iZiI6MTc5NjUwODA4NiwiZXhwIjoxODI3NjEyMTA2LCJkYXRhIjp7InVpZCI6NTYxNzYzLCJ0b2tlbiI6IjY0NzlhNWI2ZmY4NzcxZjU2MTc5Y2M3ODRmODIxYjU0In19.-hseuaePXNENEhZX2EfUwvILeOG6Etf1Tx1uHnppF7k"
    }

    private lateinit var rootContainer: FrameLayout
    private lateinit var webView: WebView
    private lateinit var updateManager: UpdateManager

    // Compact Floating Cloudflare WebView + TV Remote D-Pad Virtual Cursor + Auto-Click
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

    private val trustAllSslFactory by lazy {
        val trustAll = arrayOf<TrustManager>(
            @SuppressLint("CustomX509TrustManager")
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        SSLContext.getInstance("TLS").apply {
            init(null, trustAll, SecureRandom())
        }.socketFactory
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        updateManager = UpdateManager(this)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        seedDefaultSiteCookies(cookieManager)

        val prefs = getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
        val savedTheme = prefs.getString(KEY_THEME, "dark") ?: "dark"
        val savedLayout = prefs.getString(KEY_LAYOUT, "vertical") ?: "vertical"

        rootContainer = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(if (savedTheme == "transparent") Color.TRANSPARENT else Color.parseColor("#020306"))
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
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
                userAgentString = DESKTOP_UA
            }

            cookieManager.setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(TvBridge(), "AndroidBridge")

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString() ?: return super.shouldInterceptRequest(view, request)
                    if (reqUrl.contains("/sources/") && reqUrl.contains(".js")) {
                        val relPart = reqUrl.substringAfter("/sources/").substringBefore("?")
                        val cleanRel = "sources/${relPart.trimStart('/')}"
                        val overrideFile = updateManager.getOverriddenAssetFile(cleanRel)
                        if (overrideFile != null) {
                            return runCatching {
                                WebResourceResponse(
                                    "application/javascript",
                                    "UTF-8",
                                    overrideFile.inputStream()
                                )
                            }.getOrNull() ?: super.shouldInterceptRequest(view, request)
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val p = getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                    val mode = p.getString(KEY_THEME, "dark") ?: "dark"
                    val layout = p.getString(KEY_LAYOUT, "vertical") ?: "vertical"
                    applyThemeToWeb(mode)
                    applyLayoutToWeb(layout)

                    if (!initialUpdateChecked) {
                        initialUpdateChecked = true
                        lifecycleScope.launch {
                            val check = updateManager.checkStartupUpdates()
                            if (check.sourcesUpdatedSilently && check.updatedSourceFiles.isNotEmpty()) {
                                val arr = JSONArray(check.updatedSourceFiles).toString()
                                runOnUiThread {
                                    webView.evaluateJavascript(
                                        "if (window.onSourcesAutoUpdated) window.onSourcesAutoUpdated(${check.remoteSourcesVersion}, $arr);",
                                        null
                                    )
                                }
                                notifyJsStatus(check.message)
                            }
                            if (check.appUpdateAvailable) {
                                notifyJsUpdateAvailable(
                                    check.remoteAppVersion,
                                    check.currentAppVersion,
                                    check.message
                                )
                            } else if (!check.sourcesUpdatedSilently) {
                                notifyJsStatus("OEMixy v${updateManager.getEffectiveVersion()}")
                            }
                        }
                    }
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

    private fun seedDefaultSiteCookies(cm: CookieManager) {
        runCatching {
            val faselDomains = listOf(
                "https://www.faselhd.cc",
                "https://faselhd.cc",
                "https://faselhd.club",
                "https://www.faselhd.club"
            )
            for (dom in faselDomains) {
                val existing = cm.getCookie(dom).orEmpty()
                if (!existing.contains("cf_clearance") && !existing.contains(FASEL_COOKIE_VALUE)) {
                    cm.setCookie(dom, "cf_clearance=$FASEL_COOKIE_VALUE; path=/")
                }
                if (!existing.contains("fasel_session=")) {
                    cm.setCookie(dom, "fasel_session=$FASEL_COOKIE_VALUE; path=/")
                }
            }
            cm.setCookie("https://www.febbox.com", "ui=$FEBBOX_UI_TOKEN; path=/")
            cm.setCookie("https://febbox.com", "ui=$FEBBOX_UI_TOKEN; path=/")
            cm.flush()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupChallengeOverlay(cookieManager: CookieManager) {
        cfOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#B8030508"))
            isClickable = true
        }

        val cardWidth = (resources.displayMetrics.widthPixels * 0.56f).toInt().coerceIn(dp(440), dp(680))
        val cardHeight = (resources.displayMetrics.heightPixels * 0.58f).toInt().coerceIn(dp(290), dp(420))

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
            text = "التحقق الأمني التلقائي • جاري التخطي أو حرّك المؤشر واضغط OK"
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
                userAgentString = DESKTOP_UA
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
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

    private fun isHostSolvedToday(urlStr: String): Boolean {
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
            webView.loadUrl("file:///android_asset/index.html")
        }
    }

    private fun reloadEntryPage(cacheBustVersion: Int? = null) {
        runOnUiThread {
            webView.clearCache(true)
            loadEntryPage(cacheBustVersion)
        }
    }

    private fun applyThemeToWeb(mode: String) {
        val isTrans = mode == "transparent"
        runOnUiThread {
            rootContainer.setBackgroundColor(if (isTrans) Color.TRANSPARENT else Color.parseColor("#020306"))
            webView.setBackgroundColor(Color.TRANSPARENT)
            webView.evaluateJavascript(
                "if (window.onAndroidTheme) window.onAndroidTheme('${if (isTrans) "transparent" else "dark"}');",
                null
            )
        }
    }

    private fun applyLayoutToWeb(layout: String) {
        val clean = if (layout == "horizontal") "horizontal" else "vertical"
        runOnUiThread {
            webView.evaluateJavascript(
                "if (window.onAndroidLayout) window.onAndroidLayout('$clean');",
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
        val step = 22f + cfMoveStreak * 7f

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
        val upEvent = MotionEvent.obtain(downTime, downTime + 45L, MotionEvent.ACTION_UP, x, y, 0)
        challengeWebView.dispatchTouchEvent(downEvent)
        challengeWebView.dispatchTouchEvent(upEvent)
        downEvent.recycle()
        upEvent.recycle()
    }

    private fun tryAutoTapTurnstile() {
        val findBoxJs = """
            (function() {
                var vw = window.innerWidth || 1;
                var vh = window.innerHeight || 1;
                var candidates = document.querySelectorAll(
                    'iframe[src*="challenges.cloudflare.com"], iframe[title*="Cloudflare"], #challenge-stage iframe, .cf-turnstile iframe, input[type="checkbox"]'
                );
                for (var i = 0; i < candidates.length; i++) {
                    var r = candidates[i].getBoundingClientRect();
                    if (r && r.width > 12 && r.height > 12) {
                        return JSON.stringify({
                            rx: (r.left + Math.min(34, r.width * 0.18)) / vw,
                            ry: (r.top + r.height * 0.5) / vh
                        });
                    }
                }
                var stage = document.querySelector('#challenge-stage, .main-content');
                if (stage) {
                    var sr = stage.getBoundingClientRect();
                    if (sr && sr.width > 40 && sr.height > 40) {
                        return JSON.stringify({
                            rx: (sr.left + sr.width * 0.22) / vw,
                            ry: (sr.top + sr.height * 0.45) / vh
                        });
                    }
                }
                return "";
            })();
        """.trimIndent()

        runOnUiThread {
            challengeWebView.evaluateJavascript(findBoxJs) { raw ->
                try {
                    val unquoted = JSONObject("{\"v\":$raw}").optString("v", "")
                    if (unquoted.isBlank()) return@evaluateJavascript
                    val coords = JSONObject(unquoted)
                    val rx = coords.optDouble("rx", 0.35).toFloat().coerceIn(0.05f, 0.95f)
                    val ry = coords.optDouble("ry", 0.45).toFloat().coerceIn(0.05f, 0.95f)
                    val w = challengeWebView.width.toFloat()
                    val h = challengeWebView.height.toFloat()
                    if (w > 40f && h > 40f) {
                        val tx = w * rx
                        val ty = h * ry
                        virtualCursorView.setCursorPosition(tx, ty)
                        simulateWebTouchClick(tx, ty)
                    }
                } catch (_: Exception) {}
            }
        }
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
            lower.contains("checking your browser") ||
            lower.contains("ستوب! المخرج عايز كدة")
        return hasCfMarker && (status == 403 || status == 503 || html.length < 220000)
    }

    private suspend fun executeHttpRequest(
        urlStr: String,
        headersJson: String
    ): JSONObject = withContext(Dispatchers.IO) {
        val customHeaders = mutableMapOf<String, String>()
        var useWebView = false
        var timeoutMs = 9500
        var postBody: String? = null
        var returnCookies = false

        if (headersJson.isNotBlank()) {
            runCatching {
                val obj = JSONObject(headersJson)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    when {
                        k.equals("X-Use-WebView", true) -> useWebView = v == "1" || v.equals("true", true)
                        k.equals("X-Timeout-Ms", true) -> timeoutMs = v.toIntOrNull()?.coerceIn(2500, 28000) ?: 9500
                        k.equals("X-Body", true) -> postBody = v
                        k.equals("X-Return-Cookies", true) -> returnCookies = v == "1" || v.equals("true", true)
                        else -> customHeaders[k] = v
                    }
                }
            }
        }

        // Fast-path: if host was solved in last 24h OR caller explicitly asked for WebView,
        // load via Chromium WebView so Cloudflare/WAF sees consistent TLS fingerprint + cookies
        if (useWebView || (postBody == null && isHostSolvedToday(urlStr))) {
            val html = solveInWebView(urlStr, customHeaders, interactiveOnChallenge = true)
            if (!html.isNullOrBlank()) {
                val cookies = runCatching { CookieManager.getInstance().getCookie(urlStr).orEmpty() }.getOrDefault("")
                return@withContext JSONObject().apply {
                    put("ok", true)
                    put("status", 200)
                    put("url", urlStr)
                    put("body", html)
                    if (returnCookies) put("cookies", cookies)
                }
            } else if (useWebView) {
                return@withContext JSONObject().apply {
                    put("ok", false)
                    put("status", 403)
                    put("url", urlStr)
                    put("body", "")
                }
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
                    if (this is HttpsURLConnection) {
                        sslSocketFactory = trustAllSslFactory
                        setHostnameVerifier { _, _ -> true }
                    }
                    instanceFollowRedirects = false
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    useCaches = false
                    requestMethod = if (postBody != null && redirects == 0) "POST" else "GET"

                    setRequestProperty("User-Agent", DESKTOP_UA)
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
                        outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(postBody) }
                    }
                }

                val setCookies = conn.headerFields["Set-Cookie"] ?: conn.headerFields["set-cookie"]
                if (!setCookies.isNullOrEmpty()) {
                    val cm = CookieManager.getInstance()
                    for (sc in setCookies) {
                        cm.setCookie(currentUrl, sc)
                    }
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
        interactiveOnChallenge: Boolean
    ): String? = cfMutex.withLock {
        val resultDeferred = CompletableDeferred<String?>()
        activeCfDeferred = resultDeferred

        withContext(Dispatchers.Main) {
            activeCfPollJob?.cancel()
            challengeWebView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val loadedUrl = url ?: urlStr
                    if (loadedUrl == "about:blank") return

                    // Cancel any prior redirect poller so there's zero duplicate race condition
                    activeCfPollJob?.cancel()
                    activeCfPollJob = lifecycleScope.launch {
                        delay(350)
                        for (attempt in 0 until 80) {
                            if (resultDeferred.isCompleted) break
                            val snapshot = readChallengeDom()
                            val readyState = snapshot.first
                            val html = snapshot.second
                            val isCf = isCloudflareChallenge(html, 200)

                            if (!isCf && html.length > 1500 && (readyState == "complete" || attempt > 3)) {
                                markHostSolved(urlStr)
                                markHostSolved(loadedUrl)
                                delay(120)
                                hideCfOverlay()
                                resultDeferred.complete(html)
                                break
                            }

                            if (isCf && (attempt == 3 || attempt == 7 || attempt == 12)) {
                                tryAutoTapTurnstile()
                            }

                            if (interactiveOnChallenge && isCf && attempt >= 9 && cfOverlay.visibility != View.VISIBLE) {
                                runOnUiThread {
                                    cfOverlay.visibility = View.VISIBLE
                                    virtualCursorView.resetToCenter()
                                }
                            }
                            delay(420)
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
            }

            challengeWebView.loadUrl(urlStr, headers)
        }

        val resolved = withTimeoutOrNull(44000L) {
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

    private suspend fun readChallengeDom(): Pair<String, String> = withContext(Dispatchers.Main) {
        val deferred = CompletableDeferred<Pair<String, String>>()
        challengeWebView.evaluateJavascript(
            "(function(){return JSON.stringify({s:document.readyState,h:document.documentElement?document.documentElement.outerHTML:''});})();"
        ) { raw ->
            try {
                val unquoted = JSONObject("{\"v\":$raw}").optString("v", "{}")
                val parsed = JSONObject(unquoted)
                deferred.complete(parsed.optString("s", "") to parsed.optString("h", ""))
            } catch (_: Exception) {
                deferred.complete("" to "")
            }
        }
        withTimeoutOrNull(2500L) { deferred.await() } ?: ("" to "")
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            v.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(okLongPressRunnable)
        activeCfPollJob?.cancel()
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
        fun openTvSearchInput(title: String?, prefill: String?) {
            runOnUiThread {
                val edit = EditText(this@MainActivity).apply {
                    setText(prefill.orEmpty())
                    setSelection(text.length)
                    hint = "اكتب اسم الفيلم أو المسلسل..."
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
                    .setTitle(title?.takeIf { it.isNotBlank() } ?: "بحث")
                    .setView(wrap)
                    .setPositiveButton("بحث الآن") { d, _ ->
                        val q = edit.text?.toString().orEmpty().trim()
                        d.dismiss()
                        submitNativeSearch(q)
                    }
                    .setNegativeButton("إلغاء") { d, _ ->
                        d.dismiss()
                        webView.requestFocus()
                    }
                    .create()

                edit.setOnEditorActionListener { _, actionId, event ->
                    val isEnter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                    if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || isEnter) {
                        val q = edit.text?.toString().orEmpty().trim()
                        dialog.dismiss()
                        submitNativeSearch(q)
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
                    notifyJsStatus("لا يوجد مشغل فيديو خارجي مثبت (مثل VLC أو MX Player)")
                }
            }
        }

        @JavascriptInterface
        fun checkUpdates() {
            lifecycleScope.launch {
                notifyJsStatus("جاري التحقق من التحديثات وتنزيل الملفات...")
                val result = updateManager.checkAndApplyUpdate(force = true)
                notifyJsStatus(result.message)
                if (result.updated) {
                    delay(450)
                    reloadEntryPage(cacheBustVersion = result.version)
                }
            }
        }

        @JavascriptInterface
        fun applyAvailableUpdate() {
            checkUpdates()
        }

        @JavascriptInterface
        fun setThemeMode(mode: String) {
            val clean = if (mode == "transparent") "transparent" else "dark"
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_THEME, clean)
                .apply()
            applyThemeToWeb(clean)
        }

        @JavascriptInterface
        fun setLayoutMode(mode: String) {
            val clean = if (mode == "horizontal") "horizontal" else "vertical"
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAYOUT, clean)
                .apply()
            applyLayoutToWeb(clean)
        }

        @JavascriptInterface
        fun getAppVersion(): String {
            return "v${updateManager.getEffectiveVersion()}.${BuildConfig.VERSION_NAME.substringAfter('.', "0")}"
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

        fun setCursorPosition(x: Float, y: Float) {
            val maxW = (width - 14f).coerceAtLeast(14f)
            val maxH = (height - 14f).coerceAtLeast(14f)
            cursorX = x.coerceIn(14f, maxW)
            cursorY = y.coerceIn(14f, maxH)
            invalidate()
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
