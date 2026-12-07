package com.streamixy.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var updateManager: UpdateManager

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        updateManager = UpdateManager(this)

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#06080c"))
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
            }

            addJavascriptInterface(TvBridge(), "AndroidBridge")

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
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

        setContentView(webView)
        loadEntryPage()
    }

    private fun loadEntryPage() {
        val localHtml = File(filesDir, "streamixy/index.html")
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
        val escaped = message
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", " ")
        runOnUiThread {
            webView.evaluateJavascript(
                "if (window.onAndroidStatus) window.onAndroidStatus(\"$escaped\");",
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
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> {
                sendTvKey("OK") {}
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

    inner class TvBridge {
        @JavascriptInterface
        fun playStream(url: String, title: String) {
            if (url.isBlank()) return
            runOnUiThread {
                val intent = Intent(this@MainActivity, PlayerActivity::class.java).apply {
                    putExtra(PlayerActivity.EXTRA_STREAM_URL, url)
                    putExtra(PlayerActivity.EXTRA_STREAM_TITLE, title)
                }
                startActivity(intent)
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
    }
}
