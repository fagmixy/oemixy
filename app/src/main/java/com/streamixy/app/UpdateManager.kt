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

    val otaDir: File
        get() = File(context.filesDir, "streamixy_ota").apply {
            if (!exists()) mkdirs()
        }

    init {
        syncBundledVersion()
    }

    private fun syncBundledVersion() {
        val bundled = BuildConfig.VERSION_CODE
        val otaVersion = getOtaVersionOnly()
        if (otaVersion in 1 until bundled && hasLocalOta()) {
            // A newer APK was installed; discard older OTA files so bundled assets take priority
            otaDir.deleteRecursively()
            otaDir.mkdirs()
            saveInstalledVersion(bundled)
        }
    }

    private fun getOtaVersionOnly(): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_VERSION, 0)
    }

    fun getLocalEntryFile(): File = File(otaDir, "index.html")

    fun hasLocalOta(): Boolean = getLocalEntryFile().exists()

    fun getInstalledVersion(): Int {
        return maxOf(BuildConfig.VERSION_CODE, getOtaVersionOnly())
    }

    private fun saveInstalledVersion(version: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_VERSION, version).apply()
    }

    fun getOtaSourceFiles(): List<String> {
        val sourcesDir = File(otaDir, "sources")
        if (!sourcesDir.exists() || !sourcesDir.isDirectory) return emptyList()
        return sourcesDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".js") }
            ?.sortedBy { it.name }
            ?.map { "sources/${it.name}" }
            ?: emptyList()
    }

    data class UpdateResult(
        val updated: Boolean,
        val version: Int,
        val message: String
    )

    data class UpdateAvailability(
        val hasUpdate: Boolean,
        val remoteVersion: Int,
        val currentVersion: Int,
        val message: String
    )

    suspend fun checkForUpdateAvailability(): UpdateAvailability =
        withContext(Dispatchers.IO) {
            val currentVersion = getInstalledVersion()
            try {
                val bust = System.currentTimeMillis()
                val manifestText = downloadText("$MANIFEST_URL?t=$bust")
                    ?: return@withContext UpdateAvailability(
                        hasUpdate = false,
                        remoteVersion = currentVersion,
                        currentVersion = currentVersion,
                        message = "Streamixy جاهز (v$currentVersion)"
                    )
                val manifestJson = JSONObject(manifestText)
                val remoteVersion = manifestJson.optInt("version", BuildConfig.VERSION_CODE)
                if (remoteVersion > currentVersion) {
                    UpdateAvailability(
                        hasUpdate = true,
                        remoteVersion = remoteVersion,
                        currentVersion = currentVersion,
                        message = "يتوفر تحديث جديد (v$remoteVersion)"
                    )
                } else {
                    UpdateAvailability(
                        hasUpdate = false,
                        remoteVersion = remoteVersion,
                        currentVersion = currentVersion,
                        message = "Streamixy محدث (v$currentVersion)"
                    )
                }
            } catch (_: Exception) {
                UpdateAvailability(
                    hasUpdate = false,
                    remoteVersion = currentVersion,
                    currentVersion = currentVersion,
                    message = "Streamixy جاهز (v$currentVersion)"
                )
            }
        }

    suspend fun checkAndApplyUpdate(force: Boolean = false): UpdateResult =
        withContext(Dispatchers.IO) {
            try {
                val bust = System.currentTimeMillis()
                val manifestText = downloadText("$MANIFEST_URL?t=$bust")
                    ?: return@withContext UpdateResult(
                        updated = false,
                        version = getInstalledVersion(),
                        message = "تعذر الاتصال بمركز التحديثات"
                    )

                val manifestJson = JSONObject(manifestText)
                val remoteVersion = manifestJson.optInt("version", BuildConfig.VERSION_CODE)
                val currentVersion = getInstalledVersion()

                if (!force && remoteVersion <= currentVersion) {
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
                        message = "لا توجد ملفات للتحديث"
                    )
                }

                val stagingDir = File(context.filesDir, "streamixy_ota_staging")
                if (stagingDir.exists()) stagingDir.deleteRecursively()
                stagingDir.mkdirs()

                val downloaded = mutableListOf<Pair<String, String>>()
                for (i in 0 until filesArray.length()) {
                    val relPath = filesArray.getString(i).trim().removePrefix("/")
                    if (relPath.isEmpty() || relPath.contains("..")) continue
                    val fileUrl = "$BASE_RAW_URL/$relPath?t=$bust"
                    val content = downloadText(fileUrl)
                        ?: run {
                            stagingDir.deleteRecursively()
                            return@withContext UpdateResult(
                                updated = false,
                                version = currentVersion,
                                message = "تعذر تحميل الملف: $relPath"
                            )
                        }
                    downloaded.add(relPath to content)
                }

                if (downloaded.isEmpty()) {
                    stagingDir.deleteRecursively()
                    return@withContext UpdateResult(
                        updated = false,
                        version = currentVersion,
                        message = "لم يتم تحميل أي ملفات جديدة"
                    )
                }

                for ((relPath, content) in downloaded) {
                    val outFile = File(stagingDir, relPath)
                    outFile.parentFile?.mkdirs()
                    outFile.writeText(content, Charsets.UTF_8)
                }

                val oldSources = File(otaDir, "sources")
                if (oldSources.exists()) oldSources.deleteRecursively()

                for ((relPath, _) in downloaded) {
                    val srcFile = File(stagingDir, relPath)
                    val dstFile = File(otaDir, relPath)
                    dstFile.parentFile?.mkdirs()
                    srcFile.copyTo(dstFile, overwrite = true)
                }
                stagingDir.deleteRecursively()

                val appliedVersion = maxOf(remoteVersion, BuildConfig.VERSION_CODE)
                saveInstalledVersion(appliedVersion)
                UpdateResult(
                    updated = true,
                    version = appliedVersion,
                    message = "تم تحديث التطبيق بنجاح (v$appliedVersion)"
                )
            } catch (e: Exception) {
                UpdateResult(
                    updated = false,
                    version = getInstalledVersion(),
                    message = "تعذر التحديث: ${e.message ?: "خطأ في الشبكة"}"
                )
            }
        }

    private fun downloadText(urlStr: String): String? {
        val url = URL(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 12000
            useCaches = false
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Streamixy-TV/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Cache-Control", "no-cache")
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
