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
        private const val KEY_SOURCES_VERSION = "installed_sources_version"
    }

    val otaDir: File
        get() = File(context.filesDir, "oemixy_ota").apply {
            if (!exists()) mkdirs()
        }

    init {
        reconcileApkVersion()
    }

    private fun reconcileApkVersion() {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getInt(KEY_VERSION, 0)
        val storedSrc = prefs.getInt(KEY_SOURCES_VERSION, 0)
        val apkCode = BuildConfig.VERSION_CODE
        if (apkCode > stored) {
            runCatching {
                val dir = File(context.filesDir, "oemixy_ota")
                if (dir.exists()) dir.deleteRecursively()
                val legacyDir = File(context.filesDir, "streamixy_ota")
                if (legacyDir.exists()) legacyDir.deleteRecursively()
            }
            prefs.edit()
                .putInt(KEY_VERSION, apkCode)
                .putInt(KEY_SOURCES_VERSION, maxOf(apkCode, storedSrc))
                .apply()
        }
    }

    fun getLocalEntryFile(): File = File(otaDir, "index.html")

    fun getOverriddenAssetFile(relPath: String): File? {
        val clean = relPath.trim().removePrefix("/")
        if (clean.isBlank() || clean.contains("..")) return null
        val f = File(otaDir, clean)
        return if (f.exists() && f.isFile && f.length() > 120L) f else null
    }

    fun listInstalledSourceFiles(): List<String> {
        val srcDir = File(otaDir, "sources")
        if (!srcDir.exists() || !srcDir.isDirectory) return emptyList()
        return srcDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".js") && it.length() > 80L }
            ?.map { "sources/${it.name}" }
            ?.sorted()
            ?: emptyList()
    }

    fun hasLocalOta(): Boolean {
        val entry = File(otaDir, "index.html")
        return entry.exists() && entry.length() > 500L
    }

    fun getInstalledVersion(): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_VERSION, 0)
    }

    fun getEffectiveVersion(): Int {
        return maxOf(BuildConfig.VERSION_CODE, getInstalledVersion())
    }

    fun getEffectiveSourcesVersion(): Int {
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SOURCES_VERSION, 0)
        return maxOf(BuildConfig.VERSION_CODE, stored)
    }

    private fun saveInstalledVersion(version: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_VERSION, version).apply()
    }

    private fun saveInstalledSourcesVersion(version: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_SOURCES_VERSION, version).apply()
    }

    data class UpdateCheckInfo(
        val appUpdateAvailable: Boolean,
        val remoteAppVersion: Int,
        val currentAppVersion: Int,
        val sourcesUpdatedSilently: Boolean,
        val remoteSourcesVersion: Int,
        val updatedSourceFiles: List<String>,
        val message: String
    )

    data class UpdateResult(
        val updated: Boolean,
        val version: Int,
        val message: String
    )

    /**
     * Split-channel OTA check on startup:
     * 1. If remote "sourcesVersion" > local sourcesVersion (new sites or scraper fixes on GitHub),
     *    download and apply all sources JS files silently in background without showing a modal!
     * 2. If remote "version" (app/UI version) > local version, notify JS to show the update modal.
     */
    suspend fun checkStartupUpdates(): UpdateCheckInfo = withContext(Dispatchers.IO) {
        val currentAppVer = getEffectiveVersion()
        val currentSrcVer = getEffectiveSourcesVersion()
        try {
            val bust = System.currentTimeMillis()
            val raw = downloadBytes("$MANIFEST_URL?t=$bust")
                ?: return@withContext UpdateCheckInfo(
                    appUpdateAvailable = false,
                    remoteAppVersion = currentAppVer,
                    currentAppVersion = currentAppVer,
                    sourcesUpdatedSilently = false,
                    remoteSourcesVersion = currentSrcVer,
                    updatedSourceFiles = emptyList(),
                    message = "OEMixy محدث (v$currentAppVer)"
                )

            val manifestJson = JSONObject(raw.toString(Charsets.UTF_8))
            val remoteAppVer = manifestJson.optInt("version", currentAppVer)
            val remoteSrcVer = manifestJson.optInt("sourcesVersion", remoteAppVer)

            var sourcesSynced = false
            val syncedFiles = mutableListOf<String>()

            // Silent auto-update for sites/sources when remote sourcesVersion is newer
            // (and app version didn't jump ahead requiring full index.html replacement)
            if (remoteSrcVer > currentSrcVer && remoteAppVer <= currentAppVer) {
                val filesArray = manifestJson.optJSONArray("files") ?: JSONArray()
                val sourcePaths = mutableListOf<String>()
                for (i in 0 until filesArray.length()) {
                    val p = filesArray.optString(i, "").trim().removePrefix("/")
                    if (p.startsWith("sources/") && p.endsWith(".js") && !p.contains("..")) {
                        sourcePaths.add(p)
                    }
                }
                if (sourcePaths.isNotEmpty()) {
                    val stagingSources = File(context.filesDir, "oemixy_src_staging")
                    if (stagingSources.exists()) stagingSources.deleteRecursively()
                    stagingSources.mkdirs()

                    var allOk = true
                    for ((idx, relPath) in sourcePaths.withIndex()) {
                        val assetUrl = "$BASE_RAW_URL/app/src/main/assets/$relPath?t=${bust}_$idx"
                        val rootUrl = "$BASE_RAW_URL/$relPath?t=${bust}_$idx"
                        val bytes = downloadBytes(assetUrl) ?: downloadBytes(rootUrl)
                        if (bytes == null || bytes.isEmpty()) {
                            allOk = false
                            break
                        }
                        val out = File(stagingSources, relPath)
                        out.parentFile?.mkdirs()
                        out.writeBytes(bytes)
                    }

                    if (allOk) {
                        val liveSources = File(otaDir, "sources")
                        if (liveSources.exists()) liveSources.deleteRecursively()
                        liveSources.mkdirs()
                        val stagedSrcDir = File(stagingSources, "sources")
                        stagedSrcDir.listFiles()?.forEach { f ->
                            if (f.isFile) {
                                f.copyTo(File(liveSources, f.name), overwrite = true)
                                syncedFiles.add("sources/${f.name}")
                            }
                        }
                        saveInstalledSourcesVersion(remoteSrcVer)
                        sourcesSynced = true
                    }
                    runCatching { stagingSources.deleteRecursively() }
                }
            }

            val hasAppUpdate = remoteAppVer > currentAppVer
            UpdateCheckInfo(
                appUpdateAvailable = hasAppUpdate,
                remoteAppVersion = remoteAppVer,
                currentAppVersion = currentAppVer,
                sourcesUpdatedSilently = sourcesSynced,
                remoteSourcesVersion = remoteSrcVer,
                updatedSourceFiles = syncedFiles,
                message = when {
                    hasAppUpdate -> "يتوفر تحديث جديد لتطبيق OEMixy (v$remoteAppVer) — اضغط تحديث الآن"
                    sourcesSynced -> "تم تحديث المواقع والأقسام تلقائياً ✓"
                    else -> "OEMixy محدث (v$currentAppVer)"
                }
            )
        } catch (_: Exception) {
            UpdateCheckInfo(
                appUpdateAvailable = false,
                remoteAppVersion = currentAppVer,
                currentAppVersion = currentAppVer,
                sourcesUpdatedSilently = false,
                remoteSourcesVersion = currentSrcVer,
                updatedSourceFiles = emptyList(),
                message = "OEMixy v$currentAppVer"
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
                val remoteSrcVersion = manifestJson.optInt("sourcesVersion", remoteVersion)

                if (!force && remoteVersion <= currentVersion && remoteSrcVersion <= getEffectiveSourcesVersion()) {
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
                saveInstalledSourcesVersion(remoteSrcVersion)
                UpdateResult(
                    updated = true,
                    version = remoteVersion,
                    message = "تم تحديث OEMixy والمواقع إلى v$remoteVersion ✓"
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
