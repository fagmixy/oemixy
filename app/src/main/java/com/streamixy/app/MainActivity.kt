package com.streamixy.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var webView: WebView
    private var challengeWebView: WebView? = null
    private lateinit var updateManager: UpdateManager
    private var initialUpdateChecked = false
    private lateinit var defaultBrowserUa: String
    private val webViewFetchMutex = Mutex()

    @SuppressLint("SetJavaScriptEnabled", "AllowFileAccessFromFileURLs")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        updateManager = UpdateManager(this)
        defaultBrowserUa = try {
            WebSettings.getDefaultUserAgent(this)
        } catch (_: Exception) {
            "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
        }

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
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
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = false
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_NO_CACHE
            }

            addJavascriptInterface(TvBridge(), "AndroidBridge")

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url?.toString().orEmpty()
                    return !url.startsWith("file://")
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!initialUpdateChecked) {
                        initialUpdateChecked = true
                        lifecycleScope.launch {
                            val result = updateManager.checkAndApplyUpdate(force = false)
                            notifyJsStatus(result.message)
                            if (result.updated) {
                                reloadEntryPage()
                            }
                        }
                    }
                }
            }
        }

        rootContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(rootContainer)
        loadEntryPage()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun getOrCreateChallengeWebView(): WebView {
        challengeWebView?.let { return it }
        val wv = WebView(this).apply {
            alpha = 0f
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
            visibility = View.VISIBLE
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                userAgentString = defaultBrowserUa
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                loadsImagesAutomatically = false
                blockNetworkImage = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        }
        rootContainer.addView(wv, 0, FrameLayout.LayoutParams(1, 1))
        challengeWebView = wv
        return wv
    }

    private fun loadEntryPage() {
        webView.clearCache(true)
        val localHtml = updateManager.getLocalEntryFile()
        if (localHtml.exists()) {
            webView.loadUrl("file://${localHtml.absolutePath}")
        } else {
            webView.loadUrl("file:///android_asset/index.html")
        }
    }

    private fun reloadEntryPage() {
        runOnUiThread {
            loadEntryPage()
        }
    }

    private fun notifyJsStatus(message: String) {
        val escaped = JSONObject.quote(message)
        runOnUiThread {
            webView.evaluateJavascript(
                "if (window.onAndroidStatus) window.onAndroidStatus($escaped);",
                null
            )
        }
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

        webView.evaluateJavascript(js) { rawResult ->
            val handled = rawResult?.trim() == "true"
            if (!handled) {
                onHandledFalse()
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                sendTvKey("UP") {}
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                sendTvKey("DOWN") {}
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                sendTvKey("LEFT") {}
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                sendTvKey("RIGHT") {}
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> {
                sendTvKey("OK") {}
                true
            }
            KeyEvent.KEYCODE_SEARCH -> {
                sendTvKey("SEARCH") {}
                true
            }
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE -> {
                sendTvKey("BACK") {
                    finishAndRemoveTask()
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun isChallengeResponse(code: Int, cfHeader: String?, body: String): Boolean {
        if (code == 403 || code == 503 || code == 429) {
            if (!cfHeader.isNullOrBlank()) return true
            if (body.contains("_cf_chl_opt", ignoreCase = true) ||
                body.contains("Just a moment", ignoreCase = true) ||
                body.contains("cf-browser-verification", ignoreCase = true) ||
                body.contains("ddos-guard", ignoreCase = true) ||
                body.contains("Checking your browser", ignoreCase = true)
            ) {
                return true
            }
        }
        return false
    }

    private suspend fun fetchViaWebView(
        urlStr: String,
        headersMap: Map<String, String>
    ): JSONObject = webViewFetchMutex.withLock {
        val result = JSONObject()
        try {
            withContext(Dispatchers.Main) {
                val wv = getOrCreateChallengeWebView()
                val pageStarted = CompletableDeferred<Unit>()
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val nextUrl = request?.url?.toString().orEmpty()
                        // Stay on HTTP/HTTPS only; block intent:// or ad schemes
                        return !nextUrl.startsWith("http://") && !nextUrl.startsWith("https://")
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (!pageStarted.isCompleted) {
                            pageStarted.complete(Unit)
                        }
                    }
                }

                val extraHeaders = mutableMapOf<String, String>()
                headersMap.forEach { (k, v) ->
                    if (!k.equals("X-Use-WebView", ignoreCase = true) && v.isNotBlank()) {
                        extraHeaders[k] = v
                    }
                }
                if (extraHeaders.isEmpty()) {
                    wv.loadUrl(urlStr)
                } else {
                    wv.loadUrl(urlStr, extraHeaders)
                }
            }

            // Poll until Cloudflare/JS challenge resolves and real content appears
            var finalUrl = urlStr
            var finalHtml = ""
            val deadline = System.currentTimeMillis() + 15000L

            while (System.currentTimeMillis() < deadline) {
                delay(450)
                val probe = withContext(Dispatchers.Main) {
                    val d = CompletableDeferred<String>()
                    val wv = challengeWebView
                    if (wv == null) {
                        d.complete("{}")
                    } else {
                        val js = """
                            (function() {
                                try {
                                    var t = (document.title || '').toLowerCase();
                                    var h = document.documentElement ? document.documentElement.outerHTML : '';
                                    var blocked = t.indexOf('just a moment') !== -1 ||
                                        t.indexOf('attention required') !== -1 ||
                                        t.indexOf('ddos-guard') !== -1 ||
                                        h.indexOf('_cf_chl_opt') !== -1 ||
                                        h.indexOf('cf-browser-verification') !== -1 ||
                                        h.indexOf('Checking your browser before accessing') !== -1;
                                    return JSON.stringify({
                                        ready: document.readyState,
                                        blocked: blocked,
                                        len: h.length,
                                        url: location.href,
                                        html: blocked ? '' : h
                                    });
                                } catch (e) {
                                    return JSON.stringify({ error: String(e) });
                                }
                            })();
                        """.trimIndent()
                        wv.evaluateJavascript(js) { res ->
                            d.complete(res ?: "{}")
                        }
                    }
                    d.await()
                }

                val cleanJson = try {
                    if (probe.startsWith("\"")) JSONObject("{\"v\":$probe}").getString("v") else probe
                } catch (_: Exception) {
                    "{}"
                }
                val obj = try {
                    JSONObject(cleanJson)
                } catch (_: Exception) {
                    JSONObject()
                }

                val blocked = obj.optBoolean("blocked", true)
                val ready = obj.optString("ready", "loading")
                val len = obj.optInt("len", 0)
                val html = obj.optString("html", "")
                val u = obj.optString("url", urlStr)

                if (!blocked && len > 500 && (ready == "complete" || ready == "interactive" || len > 2500)) {
                    finalUrl = u
                    finalHtml = html
                    CookieManager.getInstance().flush()
                    break
                }
            }

            withContext(Dispatchers.Main) {
                challengeWebView?.loadUrl("about:blank")
            }

            val ok = finalHtml.isNotBlank()
            result.put("ok", ok)
            result.put("status", if (ok) 200 else 403)
            result.put("url", finalUrl)
            result.put("body", finalHtml)
            result.put("userAgent", defaultBrowserUa)
            if (!ok) {
                result.put("error", "تعذر تجاوز حماية الموقع عبر WebView")
            }
        } catch (e: Exception) {
            result.put("ok", false)
            result.put("status", 0)
            result.put("url", urlStr)
            result.put("body", "")
            result.put("error", e.message ?: "WebView fetch error")
        }
        result
    }

    private suspend fun executeHttpRequest(
        urlStr: String,
        method: String,
        headersJson: String,
        bodyStr: String?
    ): JSONObject {
        val headersMap = mutableMapOf<String, String>()
        if (headersJson.isNotBlank()) {
            try {
                val obj = JSONObject(headersJson)
                obj.keys().forEach { key ->
                    headersMap[key] = obj.optString(key, "")
                }
            } catch (_: Exception) {
                // Ignore invalid JSON headers
            }
        }

        val forceWebView = headersMap["X-Use-WebView"] == "1" && method.equals("GET", ignoreCase = true)
        if (forceWebView) {
            return fetchViaWebView(urlStr, headersMap)
        }

        val httpRes = withContext(Dispatchers.IO) {
            val result = JSONObject()
            var needsChallengeFallback = false
            try {
                var currentUrl = urlStr
                var redirects = 0
                var responseCode = 0
                var responseBody = ""
                var cfMitigated: String? = null
                val cookieMgr = CookieManager.getInstance()

                while (redirects < 6) {
                    val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = if (method.equals("POST", ignoreCase = true)) "POST" else "GET"
                        connectTimeout = 12000
                        readTimeout = 16000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", headersMap["User-Agent"]?.takeIf { it.isNotBlank() } ?: defaultBrowserUa)
                        setRequestProperty(
                            "Accept",
                            headersMap["Accept"]?.takeIf { it.isNotBlank() }
                                ?: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                        )
                        setRequestProperty(
                            "Accept-Language",
                            headersMap["Accept-Language"]?.takeIf { it.isNotBlank() } ?: "ar,en-US;q=0.9,en;q=0.8"
                        )
                        val existingCookies = cookieMgr.getCookie(currentUrl)
                        if (!existingCookies.isNullOrBlank()) {
                            setRequestProperty("Cookie", existingCookies)
                        }
                        headersMap.forEach { (k, v) ->
                            if (!k.equals("X-Use-WebView", ignoreCase = true) && v.isNotBlank()) {
                                setRequestProperty(k, v)
                            }
                        }
                        if (requestMethod == "POST" && !bodyStr.isNullOrEmpty()) {
                            doOutput = true
                            OutputStreamWriter(outputStream, Charsets.UTF_8).use { it.write(bodyStr) }
                        }
                    }

                    try {
                        responseCode = conn.responseCode
                        conn.headerFields?.forEach { (key, values) ->
                            if (key != null && key.equals("Set-Cookie", ignoreCase = true)) {
                                values?.forEach { c -> cookieMgr.setCookie(currentUrl, c) }
                            }
                        }

                        if (responseCode in 300..399) {
                            val location = conn.getHeaderField("Location")
                            if (!location.isNullOrBlank()) {
                                currentUrl = URL(URL(currentUrl), location).toString()
                                redirects++
                                continue
                            }
                        }
                        cfMitigated = conn.getHeaderField("cf-mitigated")
                        val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
                        responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                        break
                    } finally {
                        conn.disconnect()
                    }
                }

                if (method.equals("GET", ignoreCase = true) &&
                    isChallengeResponse(responseCode, cfMitigated, responseBody)
                ) {
                    needsChallengeFallback = true
                }

                result.put("ok", responseCode in 200..299)
                result.put("status", responseCode)
                result.put("url", currentUrl)
                result.put("body", responseBody)
                result.put("userAgent", defaultBrowserUa)
                result.put("needsChallengeFallback", needsChallengeFallback)
            } catch (e: Exception) {
                result.put("ok", false)
                result.put("status", 0)
                result.put("url", urlStr)
                result.put("body", "")
                result.put("userAgent", defaultBrowserUa)
                result.put("error", e.message ?: "Network error")
            }
            result
        }

        if (httpRes.optBoolean("needsChallengeFallback", false)) {
            return fetchViaWebView(urlStr, headersMap)
        }
        return httpRes
    }

    override fun onDestroy() {
        challengeWebView?.destroy()
        challengeWebView = null
        super.onDestroy()
    }

    inner class TvBridge {
        @JavascriptInterface
        fun playStream(url: String, title: String) {
            if (url.isBlank()) return
            val arr = JSONArray().apply {
                put(JSONObject().apply {
                    put("label", "تلقائي")
                    put("url", url)
                })
            }
            playStreams(arr.toString(), 0, title)
        }

        @JavascriptInterface
        fun playStreams(streamsJson: String, startIndex: Int, title: String) {
            if (streamsJson.isBlank()) return
            runOnUiThread {
                val intent = Intent(this@MainActivity, PlayerActivity::class.java).apply {
                    putExtra(PlayerActivity.EXTRA_STREAMS_JSON, streamsJson)
                    putExtra(PlayerActivity.EXTRA_START_INDEX, startIndex)
                    putExtra(PlayerActivity.EXTRA_STREAM_TITLE, title)
                    putExtra(PlayerActivity.EXTRA_DEFAULT_UA, defaultBrowserUa)
                }
                startActivity(intent)
            }
        }

        @JavascriptInterface
        fun fetchUrl(
            callbackId: String,
            url: String,
            method: String,
            headersJson: String,
            body: String
        ) {
            lifecycleScope.launch {
                val json = executeHttpRequest(url, method, headersJson, body)
                val payload = json.toString()
                runOnUiThread {
                    webView.evaluateJavascript(
                        "if (window.__onNativeHttp) window.__onNativeHttp(${JSONObject.quote(callbackId)}, $payload);",
                        null
                    )
                }
            }
        }

        @JavascriptInterface
        fun checkUpdates() {
            lifecycleScope.launch {
                notifyJsStatus("جاري التحقق من التحديثات...")
                val result = updateManager.checkAndApplyUpdate(force = true)
                notifyJsStatus(result.message)
                if (result.updated) {
                    reloadEntryPage()
                }
            }
        }

        @JavascriptInterface
        fun setThemeMode(mode: String) {
            runOnUiThread {
                val isTransparent = mode == "transparent"
                window.setBackgroundDrawable(
                    ColorDrawable(if (isTransparent) Color.TRANSPARENT else Color.BLACK)
                )
                webView.setBackgroundColor(if (isTransparent) Color.TRANSPARENT else Color.BLACK)
            }
        }

        @JavascriptInterface
        fun exitApp() {
            runOnUiThread {
                finishAndRemoveTask()
            }
        }

        @JavascriptInterface
        fun getAvailableSourceScripts(): String {
            val scripts = if (updateManager.hasLocalOta()) {
                val otaScripts = updateManager.getOtaSourceFiles()
                if (otaScripts.isNotEmpty()) otaScripts else listBundledAssetSources()
            } else {
                listBundledAssetSources()
            }
            return JSONArray(scripts).toString()
        }

        @JavascriptInterface
        fun getInstalledVersion(): Int {
            return updateManager.getInstalledVersion()
        }

        private fun listBundledAssetSources(): List<String> {
            return try {
                assets.list("sources")
                    ?.filter { it.endsWith(".js") }
                    ?.sorted()
                    ?.map { "sources/$it" }
                    ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
