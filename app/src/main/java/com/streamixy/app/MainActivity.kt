package com.streamixy.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var updateManager: UpdateManager
    private var initialUpdateChecked = false

    @SuppressLint("SetJavaScriptEnabled", "AllowFileAccessFromFileURLs")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        updateManager = UpdateManager(this)

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#05070b"))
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
                cacheMode = WebSettings.LOAD_DEFAULT
            }

            addJavascriptInterface(TvBridge(), "AndroidBridge")

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url?.toString().orEmpty()
                    // Keep WebView strictly on local Streamixy assets/OTA (block all ad redirects)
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

        setContentView(webView)
        loadEntryPage()
    }

    private fun loadEntryPage() {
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
                    finish()
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private suspend fun executeHttpRequest(
        urlStr: String,
        method: String,
        headersJson: String,
        bodyStr: String?
    ): JSONObject = withContext(Dispatchers.IO) {
        val result = JSONObject()
        try {
            var currentUrl = urlStr
            var redirects = 0
            var responseCode = 0
            var responseBody = ""

            val headersMap = mutableMapOf<String, String>()
            if (headersJson.isNotBlank()) {
                val obj = JSONObject(headersJson)
                obj.keys().forEach { key ->
                    headersMap[key] = obj.optString(key, "")
                }
            }

            while (redirects < 5) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = if (method.equals("POST", ignoreCase = true)) "POST" else "GET"
                    connectTimeout = 12000
                    readTimeout = 15000
                    instanceFollowRedirects = false
                    setRequestProperty(
                        "User-Agent",
                        headersMap["User-Agent"]
                            ?: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                    )
                    setRequestProperty(
                        "Accept",
                        headersMap["Accept"] ?: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                    )
                    setRequestProperty("Accept-Language", headersMap["Accept-Language"] ?: "ar,en-US;q=0.9,en;q=0.8")
                    headersMap.forEach { (k, v) ->
                        if (v.isNotBlank()) setRequestProperty(k, v)
                    }
                    if (requestMethod == "POST" && !bodyStr.isNullOrEmpty()) {
                        doOutput = true
                        OutputStreamWriter(outputStream, Charsets.UTF_8).use { it.write(bodyStr) }
                    }
                }

                try {
                    responseCode = conn.responseCode
                    if (responseCode in 300..399) {
                        val location = conn.getHeaderField("Location")
                        if (!location.isNullOrBlank()) {
                            currentUrl = URL(URL(currentUrl), location).toString()
                            redirects++
                            continue
                        }
                    }
                    val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
                    responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    break
                } finally {
                    conn.disconnect()
                }
            }

            result.put("ok", responseCode in 200..299)
            result.put("status", responseCode)
            result.put("url", currentUrl)
            result.put("body", responseBody)
        } catch (e: Exception) {
            result.put("ok", false)
            result.put("status", 0)
            result.put("url", urlStr)
            result.put("body", "")
            result.put("error", e.message ?: "Network error")
        }
        result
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
            val v = updateManager.getInstalledVersion()
            return if (v > 0) v else 3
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
