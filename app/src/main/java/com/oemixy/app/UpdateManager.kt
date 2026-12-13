package com.oemixy.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class UpdateManager(private val context: Context) {

    companion object {
        private const val BASE_RAW_URL =
            "https://raw.githubusercontent.com/fagmixy/oemixy/main"
        private const val MANIFEST_URL = "$BASE_RAW_URL/manifest.json"
        private const val GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/fagmixy/oemixy/releases/latest"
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
                val updateCache = File(context.cacheDir, "updates")
                if (updateCache.exists()) updateCache.deleteRecursively()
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

    data class ApkReleaseInfo(
        val versionCode: Int,
        val versionLabel: String,
        val apkUrl: String
    )

    data class UpdateCheckInfo(
        val appUpdateAvailable: Boolean,
        val isApkUpdate: Boolean,
        val apkUrl: String,
        val remoteAppVersion: Int,
        val currentAppVersion: Int,
        val sourcesUpdatedSilently: Boolean,
        val remoteSourcesVersion: Int,
        val updatedSourceFiles: List<String>,
        val message: String
    )

    data class ManualCheckResult(
        val reachable: Boolean,
        val updateAvailable: Boolean,
        val isApkUpdate: Boolean,
        val apkUrl: String,
        val remoteVersion: Int,
        val currentVersion: Int,
        val message: String
    )

    data class UpdateResult(
        val updated: Boolean,
        val version: Int,
        val message: String
    )

    private fun localizedUpToDate(lang: String): String {
        return when (lang) {
            "fr" -> "Vous avez la dernière mise à jour"
            "en" -> "You have the latest update"
            else -> "أنت تملك آخر تحديث"
        }
    }

    private fun localizedNewUpdate(lang: String, remoteVer: Int, isApk: Boolean): String {
        return when (lang) {
            "fr" -> if (isApk) "Nouvelle version APK disponible (v$remoteVer)" else "Nouvelle mise à jour disponible (v$remoteVer)"
            "en" -> if (isApk) "New APK version available (v$remoteVer)" else "New update available (v$remoteVer)"
            else -> if (isApk) "يتوفر تحديث جديد للتطبيق APK (v$remoteVer) — سيتم التثبيت فوق النسخة الحالية" else "يتوفر تحديث جديد لتطبيق OEMixy (v$remoteVer)"
        }
    }

    private fun localizedCheckFailed(lang: String): String {
        return when (lang) {
            "fr" -> "Impossible de vérifier les mises à jour. Vérifiez votre connexion."
            "en" -> "Unable to check for updates. Check your internet connection."
            else -> "تعذر التحقق من التحديثات، تأكد من الاتصال بالإنترنت"
        }
    }

    private fun localizedSourcesSynced(lang: String): String {
        return when (lang) {
            "fr" -> "Sources mises à jour automatiquement ✓"
            "en" -> "Sources updated automatically ✓"
            else -> "تم تحديث المصادر تلقائياً ✓"
        }
    }

    private fun parseApkCodeFromText(text: String): Int {
        // Matches -c12 or (12) first, then v12
        val codeMatch = Regex("""(?:^|[-_(\s])c(\d+)\b|\((\d+)\)""", RegexOption.IGNORE_CASE).find(text)
        if (codeMatch != null) {
            val num = (codeMatch.groupValues[1].ifBlank { codeMatch.groupValues[2] }).toIntOrNull()
            if (num != null && num > 0) return num
        }
        val verMatch = Regex("""v(\d+)(?:\.\d+)?""", RegexOption.IGNORE_CASE).find(text)
        return verMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    private fun fetchLatestGitHubApkRelease(manifestJson: JSONObject?): ApkReleaseInfo? {
        // 1. Optional direct override inside manifest.json
        if (manifestJson != null) {
            val mApkVer = manifestJson.optInt("apkVersion", 0)
            val mApkUrl = manifestJson.optString("apkUrl", "").trim()
            if (mApkVer > BuildConfig.VERSION_CODE && mApkUrl.startsWith("http")) {
                return ApkReleaseInfo(mApkVer, "v$mApkVer", mApkUrl)
            }
        }

        // 2. Query GitHub Releases latest API for fagmixy/oemixy
        return runCatching {
            val bytes = downloadBytes(
                "$GITHUB_LATEST_RELEASE_API?t=${System.currentTimeMillis()}",
                extraHeaders = mapOf("Accept" to "application/vnd.github+json")
            ) ?: return@runCatching null

            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            val tagName = json.optString("tag_name", "")
            val relName = json.optString("name", "")
            val assets = json.optJSONArray("assets") ?: JSONArray()

            var apkAssetUrl = ""
            var apkAssetName = ""
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val dl = asset.optString("browser_download_url", "")
                if (name.endsWith(".apk", ignoreCase = true) && dl.startsWith("http")) {
                    apkAssetUrl = dl
                    apkAssetName = name
                    break
                }
            }
            if (apkAssetUrl.isBlank()) return@runCatching null

            val parsedCode = maxOf(
                parseApkCodeFromText(tagName),
                parseApkCodeFromText(relName),
                parseApkCodeFromText(apkAssetName)
            )
            if (parsedCode <= 0) return@runCatching null

            ApkReleaseInfo(
                versionCode = parsedCode,
                versionLabel = relName.ifBlank { tagName.ifBlank { "v$parsedCode" } },
                apkUrl = apkAssetUrl
            )
        }.getOrNull()
    }

    /**
     * Automatic startup check against fagmixy/oemixy:
     * 1. Checks GitHub Releases (and manifest.json) for a newer APK versionCode > BuildConfig.VERSION_CODE.
     * 2. Checks manifest.json for silent sources updates or web OTA updates.
     */
    suspend fun checkStartupUpdates(lang: String = "ar"): UpdateCheckInfo = withContext(Dispatchers.IO) {
        val currentAppVer = getEffectiveVersion()
        val currentSrcVer = getEffectiveSourcesVersion()
        try {
            val bust = System.currentTimeMillis()
            val raw = downloadBytes("$MANIFEST_URL?t=$bust")
            val manifestJson = raw?.let { runCatching { JSONObject(it.toString(Charsets.UTF_8)) }.getOrNull() }

            val apkRelease = fetchLatestGitHubApkRelease(manifestJson)
            if (apkRelease != null && apkRelease.versionCode > BuildConfig.VERSION_CODE) {
                return@withContext UpdateCheckInfo(
                    appUpdateAvailable = true,
                    isApkUpdate = true,
                    apkUrl = apkRelease.apkUrl,
                    remoteAppVersion = apkRelease.versionCode,
                    currentAppVersion = BuildConfig.VERSION_CODE,
                    sourcesUpdatedSilently = false,
                    remoteSourcesVersion = currentSrcVer,
                    updatedSourceFiles = emptyList(),
                    message = localizedNewUpdate(lang, apkRelease.versionCode, isApk = true)
                )
            }

            if (manifestJson == null) {
                return@withContext UpdateCheckInfo(
                    appUpdateAvailable = false,
                    isApkUpdate = false,
                    apkUrl = "",
                    remoteAppVersion = currentAppVer,
                    currentAppVersion = currentAppVer,
                    sourcesUpdatedSilently = false,
                    remoteSourcesVersion = currentSrcVer,
                    updatedSourceFiles = emptyList(),
                    message = "OEMixy v$currentAppVer"
                )
            }

            val remoteAppVer = manifestJson.optInt("version", currentAppVer)
            val remoteSrcVer = manifestJson.optInt("sourcesVersion", remoteAppVer)

            var sourcesSynced = false
            val syncedFiles = mutableListOf<String>()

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
                        val finalBytes = if (relPath.endsWith(".js") || relPath.endsWith(".html")) {
                            AssetVault.encryptIfConfigured(bytes)
                        } else bytes
                        out.writeBytes(finalBytes)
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
                isApkUpdate = false,
                apkUrl = "",
                remoteAppVersion = remoteAppVer,
                currentAppVersion = currentAppVer,
                sourcesUpdatedSilently = sourcesSynced,
                remoteSourcesVersion = remoteSrcVer,
                updatedSourceFiles = syncedFiles,
                message = when {
                    hasAppUpdate -> localizedNewUpdate(lang, remoteAppVer, isApk = false)
                    sourcesSynced -> localizedSourcesSynced(lang)
                    else -> "OEMixy v$currentAppVer"
                }
            )
        } catch (_: Exception) {
            UpdateCheckInfo(
                appUpdateAvailable = false,
                isApkUpdate = false,
                apkUrl = "",
                remoteAppVersion = currentAppVer,
                currentAppVersion = currentAppVer,
                sourcesUpdatedSilently = false,
                remoteSourcesVersion = currentSrcVer,
                updatedSourceFiles = emptyList(),
                message = "OEMixy v$currentAppVer"
            )
        }
    }

    /**
     * Checks GitHub fagmixy/oemixy Releases (for APK updates) and manifest.json (for OTA web/sources updates).
     */
    suspend fun checkForManualUpdate(lang: String = "ar"): ManualCheckResult = withContext(Dispatchers.IO) {
        val currentVersion = getEffectiveVersion()
        val currentSrcVersion = getEffectiveSourcesVersion()
        try {
            val bust = System.currentTimeMillis()
            val manifestBytes = downloadBytes("$MANIFEST_URL?t=$bust")
            val manifestJson = manifestBytes?.let { runCatching { JSONObject(it.toString(Charsets.UTF_8)) }.getOrNull() }

            val apkRelease = fetchLatestGitHubApkRelease(manifestJson)
            if (apkRelease != null && apkRelease.versionCode > BuildConfig.VERSION_CODE) {
                return@withContext ManualCheckResult(
                    reachable = true,
                    updateAvailable = true,
                    isApkUpdate = true,
                    apkUrl = apkRelease.apkUrl,
                    remoteVersion = apkRelease.versionCode,
                    currentVersion = BuildConfig.VERSION_CODE,
                    message = localizedNewUpdate(lang, apkRelease.versionCode, isApk = true)
                )
            }

            if (manifestJson == null && apkRelease == null) {
                return@withContext ManualCheckResult(
                    reachable = false,
                    updateAvailable = false,
                    isApkUpdate = false,
                    apkUrl = "",
                    remoteVersion = currentVersion,
                    currentVersion = currentVersion,
                    message = localizedCheckFailed(lang)
                )
            }

            val remoteVersion = manifestJson?.optInt("version", currentVersion) ?: currentVersion
            val remoteSrcVersion = manifestJson?.optInt("sourcesVersion", remoteVersion) ?: currentSrcVersion

            val hasWebUpdate = remoteVersion > currentVersion || remoteSrcVersion > currentSrcVersion
            if (hasWebUpdate) {
                val targetVer = maxOf(remoteVersion, remoteSrcVersion)
                ManualCheckResult(
                    reachable = true,
                    updateAvailable = true,
                    isApkUpdate = false,
                    apkUrl = "",
                    remoteVersion = targetVer,
                    currentVersion = currentVersion,
                    message = localizedNewUpdate(lang, targetVer, isApk = false)
                )
            } else {
                ManualCheckResult(
                    reachable = true,
                    updateAvailable = false,
                    isApkUpdate = false,
                    apkUrl = "",
                    remoteVersion = currentVersion,
                    currentVersion = currentVersion,
                    message = localizedUpToDate(lang)
                )
            }
        } catch (_: Exception) {
            ManualCheckResult(
                reachable = false,
                updateAvailable = false,
                isApkUpdate = false,
                apkUrl = "",
                remoteVersion = currentVersion,
                currentVersion = currentVersion,
                message = localizedCheckFailed(lang)
            )
        }
    }

    suspend fun downloadApkUpdate(
        apkUrl: String,
        onProgress: (Int) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply {
            if (!exists()) mkdirs()
        }
        val outFile = File(updatesDir, "oemixy-update.apk")
        val tmpFile = File(updatesDir, "oemixy-update.apk.tmp")
        if (tmpFile.exists()) tmpFile.delete()

        var currentUrl = apkUrl
        for (redirect in 0 until 6) {
            val url = URL(currentUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 30000
                useCaches = false
                setRequestProperty("User-Agent", "OEMixy-TV/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
            }
            try {
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val loc = conn.getHeaderField("Location") ?: return@withContext null
                    currentUrl = URL(url, loc).toString()
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) return@withContext null

                val totalBytes = conn.contentLengthLong
                var downloaded = 0L
                var lastReportedPct = -1
                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct >= lastReportedPct + 5 || pct == 100) {
                                    lastReportedPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
                if (tmpFile.exists() && tmpFile.length() > 500_000L) {
                    if (outFile.exists()) outFile.delete()
                    if (tmpFile.renameTo(outFile)) {
                        return@withContext outFile
                    }
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                    return@withContext outFile
                }
                return@withContext null
            } catch (_: Exception) {
                runCatching { if (tmpFile.exists()) tmpFile.delete() }
                return@withContext null
            } finally {
                conn.disconnect()
            }
        }
        null
    }

    suspend fun checkAndApplyUpdate(force: Boolean = false, lang: String = "ar"): UpdateResult =
        withContext(Dispatchers.IO) {
            val currentVersion = getEffectiveVersion()
            val stagingDir = File(context.filesDir, "oemixy_ota_staging")
            try {
                val bust = System.currentTimeMillis()
                val manifestBytes = downloadBytes("$MANIFEST_URL?t=$bust")
                    ?: return@withContext UpdateResult(
                        updated = false,
                        version = currentVersion,
                        message = localizedCheckFailed(lang)
                    )

                val manifestJson = JSONObject(manifestBytes.toString(Charsets.UTF_8))
                val remoteVersion = manifestJson.optInt("version", currentVersion)
                val remoteSrcVersion = manifestJson.optInt("sourcesVersion", remoteVersion)

                if (!force && remoteVersion <= currentVersion && remoteSrcVersion <= getEffectiveSourcesVersion()) {
                    return@withContext UpdateResult(
                        updated = false,
                        version = currentVersion,
                        message = localizedUpToDate(lang)
                    )
                }

                val filesArray: JSONArray = manifestJson.optJSONArray("files") ?: JSONArray()
                if (filesArray.length() == 0) {
                    return@withContext UpdateResult(
                        updated = false,
                        version = currentVersion,
                        message = localizedCheckFailed(lang)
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
                            message = localizedCheckFailed(lang)
                        )
                    }
                    val stageTarget = File(stagingDir, relPath)
                    stageTarget.parentFile?.mkdirs()
                    val finalBytes = if (relPath.endsWith(".js") || relPath.endsWith(".html")) {
                        AssetVault.encryptIfConfigured(bytes)
                    } else bytes
                    stageTarget.writeBytes(finalBytes)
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
                val okMsg = when (lang) {
                    "fr" -> "OEMixy mis à jour vers v$remoteVersion ✓"
                    "en" -> "OEMixy updated to v$remoteVersion ✓"
                    else -> "تم تحديث OEMixy والمصادر إلى v$remoteVersion ✓"
                }
                UpdateResult(
                    updated = true,
                    version = remoteVersion,
                    message = okMsg
                )
            } catch (_: Exception) {
                runCatching { if (stagingDir.exists()) stagingDir.deleteRecursively() }
                UpdateResult(
                    updated = false,
                    version = getEffectiveVersion(),
                    message = localizedCheckFailed(lang)
                )
            }
        }

    private fun downloadBytes(
        urlStr: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): ByteArray? {
        var currentUrl = urlStr
        for (redirect in 0 until 4) {
            val url = URL(currentUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 10000
                readTimeout = 12000
                useCaches = false
                defaultUseCaches = false
                setRequestProperty("User-Agent", "OEMixy-TV/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", extraHeaders["Accept"] ?: "application/json, text/plain, */*")
                setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
                setRequestProperty("Pragma", "no-cache")
                setRequestProperty("Expires", "0")
                for ((k, v) in extraHeaders) {
                    if (!k.equals("Accept", true)) setRequestProperty(k, v)
                }
            }
            try {
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val loc = conn.getHeaderField("Location") ?: return null
                    currentUrl = URL(url, loc).toString()
                    continue
                }
                return if (code == HttpURLConnection.HTTP_OK) {
                    conn.inputStream.use { it.readBytes() }
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }
        return null
    }
}
