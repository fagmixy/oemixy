package com.streamixy.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class UpdateManager(private val context: Context) {

    companion object {
        private const val BASE_RAW_URL =
            "https://raw.githubusercontent.com/fagmixy/streamixy/main"
        private const val MANIFEST_URL = "$BASE_RAW_URL/manifest.json"
        private const val PREFS_NAME = "streamixy_ota_prefs"
        private const val KEY_VERSION = "installed_version"
    }

    private val otaDir: File
        get() = File(context.filesDir, "streamixy_ota").apply {
            if (!exists()) mkdirs()
        }

    fun getLocalEntryFile(): File {
        return File(otaDir, "index.html")
    }

    fun hasLocalOta(): Boolean {
        return File(otaDir, "index.html").exists()
    }

    fun getInstalledVersion(): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_VERSION, 0)
    }

    private fun saveInstalledVersion(version: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_VERSION, version).apply()
    }

    data class UpdateResult(
        val updated: Boolean,
        val version: Int,
        val message: String
    )

    suspend fun checkAndApplyUpdate(force: Boolean = false): UpdateResult =
        withContext(Dispatchers.IO) {
            try {
                val bust = System.currentTimeMillis()
                val manifestText = downloadText("$MANIFEST_URL?t=$bust")
                    ?: return@withContext UpdateResult(
                        updated = false,
                        version = getInstalledVersion(),
                        message = "تعذر الوصول إلى manifest.json في fagmixy/streamixy"
                    )

                val manifestJson = JSONObject(manifestText)
                val remoteVersion = manifestJson.optInt("version", 1)
                val currentVersion = getInstalledVersion()

                if (!force && remoteVersion <= currentVersion && hasLocalOta()) {
                    return@withContext UpdateResult(
                        updated = false,
                        version = currentVersion,
                        message = "Streamixy محدث (v$currentVersion)"
                    )
                }

                val filesArray: JSONArray = manifestJson.optJSONArray("files") ?: JSONArray()
                if (filesArray.length() == 0) {
                    return@withContext UpdateResult(
                        updated = false,
                        version = currentVersion,
                        message = "قائمة الملفات فارغة في manifest.json"
                    )
                }

                for (i in 0 until filesArray.length()) {
                    val relPath = filesArray.getString(i).trim().removePrefix("/")
                    val fileUrl = "$BASE_RAW_URL/$relPath?t=$bust"
                    val content = downloadText(fileUrl)
                        ?: return@withContext UpdateResult(
                            updated = false,
                            version = currentVersion,
                            message = "فشل تحميل الملف: $relPath"
                        )

                    val outFile = File(otaDir, relPath)
                    outFile.parentFile?.mkdirs()
                    outFile.writeText(content, Charsets.UTF_8)
                }

                saveInstalledVersion(remoteVersion)
                UpdateResult(
                    updated = true,
                    version = remoteVersion,
                    message = "تم تحديث Streamixy إلى النسخة v$remoteVersion"
                )
            } catch (e: Exception) {
                UpdateResult(
                    updated = false,
                    version = getInstalledVersion(),
                    message = "خطأ أثناء التحديث: ${e.message ?: "غير معروف"}"
                )
            }
        }

    private fun downloadText(urlStr: String): String? {
        val url = URL(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("User-Agent", "Streamixy-TV/1.0")
        }
        return try {
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }
}
