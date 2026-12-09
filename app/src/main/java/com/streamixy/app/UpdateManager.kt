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
        private const val PREFS_NAME = "oemixy_ota_prefs"
        private const val KEY_VERSION = "installed_version"
    }

    private val otaDir: File
        get() = File(context.filesDir, "oemixy_ota").apply {
            if (!exists()) mkdirs()
        }

    init {
        reconcileApkVersion()
    }

    private fun reconcileApkVersion() {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getInt(KEY_VERSION, 0)
        val apkCode = BuildConfig.VERSION_CODE
        if (apkCode > stored) {
            runCatching {
                val dir = File(context.filesDir, "oemixy_ota")
                if (dir.exists()) dir.deleteRecursively()
                val legacyDir = File(context.filesDir, "streamixy_ota")
                if (legacyDir.exists()) legacyDir.deleteRecursively()
            }
            prefs.edit().putInt(KEY_VERSION, apkCode).apply()
        }
    }

    fun getLocalEntryFile(): File {
        return File(otaDir, "index.html")
    }

    fun hasLocalOta(): Boolean {
        val entry = File(otaDir, "index.html")
        return entry.exists() && entry.length() > 500L
    }

    fun getInstalledVersion(): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_VERSION, 0)
    }

    fun getEffectiveVersion(): Int {
        return maxOf(BuildConfig.VERSION_CODE, getInstalledVersion())
    }

    private fun saveInstalledVersion(version: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_VERSION, version).apply()
    }

    data class UpdateCheckInfo(
        val available: Boolean,
        val remoteVersion: Int,
        val currentVersion: Int,
        val message: String
    )

    data class UpdateResult(
        val updated: Boolean,
        val version: Int,
        val message: String
    )

    suspend fun checkForUpdateAvailability(): UpdateCheckInfo =
        withContext(Dispatchers.IO) {
            val currentVersion = getEffectiveVersion()
            try {
                val bust = System.currentTimeMillis()
                val raw = downloadBytes("$MANIFEST_URL?t=$bust")
                    ?: return@withContext UpdateCheckInfo(
                        available = false,
                        remoteVersion = currentVersion,
                        currentVersion = currentVersion,
                        message = "تعذر التحقق من التحديثات"
                    )

                val manifestJson = JSONObject(raw.toString(Charsets.UTF_8))
                val remoteVersion = manifestJson.optInt("version", currentVersion)
                val hasUpdate = remoteVersion > currentVersion
                UpdateCheckInfo(
                    available = hasUpdate,
                    remoteVersion = remoteVersion,
                    currentVersion = currentVersion,
                    message = if (hasUpdate) {
                        "يتوفر تحديث جديد لـ OEMixy (v$remoteVersion) — اضغط تحديث الآن"
                    } else {
                        "OEMixy محدث (v$currentVersion)"
                    }
                )
            } catch (_: Exception) {
                UpdateCheckInfo(
                    available = false,
                    remoteVersion = currentVersion,
                    currentVersion = currentVersion,
                    message = "تعذر التحقق من التحديثات"
                )
            }
        }

    suspend fun checkAndApplyUpdate(force: Boolean = false): UpdateResult =
        withContext(Dispatchers.IO) {
            val currentVersion = getEffectiveVersion()
            val stagingDir = File(context.filesDir, "oemixy_ota_staging")
            try {
                val bust = System.currentTimeMillis()
                val manifestBytes = downloadBytes("$MANIFEST_URL?t=$bust")
                    ?: return@withContext UpdateResult(
                        updated = false,
                        version = currentVersion,
                        message = "تعذر الوصول إلى ملف التحديثات في fagmixy/streamixy"
                    )

                val manifestJson = JSONObject(manifestBytes.toString(Charsets.UTF_8))
                val remoteVersion = manifestJson.optInt("version", currentVersion)

                if (!force && remoteVersion <= currentVersion) {
                    return@withContext UpdateResult(
                        updated = false,
                        version = currentVersion,
                        message = "OEMixy محدث (v$currentVersion)"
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

                if (stagingDir.exists()) stagingDir.deleteRecursively()
                stagingDir.mkdirs()

                val stagedFiles = mutableListOf<Pair<String, File>>()
                for (i in 0 until filesArray.length()) {
                    val relPath = filesArray.getString(i).trim().removePrefix("/")
                    if (relPath.isBlank() || relPath.contains("..")) continue
                    val assetUrl = "$BASE_RAW_URL/app/src/main/assets/$relPath?t=${bust}_$i"
                    val rootUrl = "$BASE_RAW_URL/$relPath?t=${bust}_$i"
                    val bytes = downloadBytes(assetUrl) ?: downloadBytes(rootUrl)
                    if (bytes == null || bytes.isEmpty()) {
                        stagingDir.deleteRecursively()
                        return@withContext UpdateResult(
                            updated = false,
                            version = currentVersion,
                            message = "فشل تحميل الملف: $relPath"
                        )
                    }
                    val stageTarget = File(stagingDir, relPath)
                    stageTarget.parentFile?.mkdirs()
                    stageTarget.writeBytes(bytes)
                    stagedFiles.add(relPath to stageTarget)
                }

                val liveDir = otaDir
                val oldSources = File(liveDir, "sources")
                if (oldSources.exists()) oldSources.deleteRecursively()

                for ((relPath, stageFile) in stagedFiles) {
                    val outFile = File(liveDir, relPath)
                    outFile.parentFile?.mkdirs()
                    stageFile.copyTo(outFile, overwrite = true)
                }
                stagingDir.deleteRecursively()

                saveInstalledVersion(remoteVersion)
                UpdateResult(
                    updated = true,
                    version = remoteVersion,
                    message = "تم تحديث OEMixy إلى النسخة v$remoteVersion"
                )
            } catch (e: Exception) {
                runCatching { if (stagingDir.exists()) stagingDir.deleteRecursively() }
                UpdateResult(
                    updated = false,
                    version = getEffectiveVersion(),
                    message = "خطأ أثناء التحديث: ${e.message ?: "غير معروف"}"
                )
            }
        }

    private fun downloadBytes(urlStr: String): ByteArray? {
        val url = URL(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 12000
            useCaches = false
            defaultUseCaches = false
            setRequestProperty("User-Agent", "OEMixy-TV/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("Expires", "0")
        }
        return try {
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                conn.inputStream.use { it.readBytes() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }
}
