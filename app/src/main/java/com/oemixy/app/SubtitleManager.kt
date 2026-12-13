package com.oemixy.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.webkit.CookieManager
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class SubtitleStyleConfig(
    val enabled: Boolean = false,
    val preferredLang: String = "ar",
    val fontId: String = "cairo",
    val sizeSp: Float = 22f,
    val textColor: String = "#FFFFFF",
    val contourEnabled: Boolean = true,
    val contourColor: String = "#000000",
    val contourWidthDp: Float = 2.5f,
    val bgEnabled: Boolean = false,
    val bgOpacity: Int = 80,
    val verticalPos: Int = 8,
    val bgMode: String = "transparent"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("preferredLang", preferredLang)
        put("fontId", fontId)
        put("sizeSp", sizeSp.toDouble())
        put("textColor", textColor)
        put("contourEnabled", contourEnabled)
        put("contourColor", contourColor)
        put("contourWidthDp", contourWidthDp.toDouble())
        put("bgEnabled", bgEnabled)
        put("bgOpacity", bgOpacity)
        put("verticalPos", verticalPos)
        put("bgMode", if (bgEnabled) "black" else "transparent")
    }

    companion object {
        fun fromJson(raw: String?): SubtitleStyleConfig {
            if (raw.isNullOrBlank()) return SubtitleStyleConfig()
            return runCatching {
                val o = JSONObject(raw)
                val legacyBgMode = o.optString("bgMode", "transparent")
                val bgEn = if (o.has("bgEnabled")) {
                    o.optBoolean("bgEnabled", false)
                } else {
                    legacyBgMode == "black"
                }
                val bgOp = o.optInt("bgOpacity", if (legacyBgMode == "black") 85 else 80).coerceIn(1, 100)
                val vPos = o.optInt("verticalPos", 8).coerceIn(1, 60)
                SubtitleStyleConfig(
                    enabled = o.optBoolean("enabled", false),
                    preferredLang = o.optString("preferredLang", "ar").takeIf { it in listOf("ar", "fr", "en") } ?: "ar",
                    fontId = o.optString("fontId", "cairo").takeIf {
                        it in listOf("cairo", "tajawal", "noto_sans_arabic", "amiri", "readex_pro")
                    } ?: "cairo",
                    sizeSp = o.optDouble("sizeSp", 22.0).toFloat().coerceIn(13f, 40f),
                    textColor = o.optString("textColor", "#FFFFFF").ifBlank { "#FFFFFF" },
                    contourEnabled = o.optBoolean("contourEnabled", true),
                    contourColor = o.optString("contourColor", "#000000").ifBlank { "#000000" },
                    contourWidthDp = o.optDouble("contourWidthDp", 2.5).toFloat().coerceIn(0.5f, 7f),
                    bgEnabled = bgEn,
                    bgOpacity = bgOp,
                    verticalPos = vPos,
                    bgMode = if (bgEn) "black" else "transparent"
                )
            }.getOrDefault(SubtitleStyleConfig())
        }
    }
}

data class ProviderCredential(
    val enabled: Boolean = true,
    val username: String = "",
    val password: String = "",
    val apiKey: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("username", username)
        put("password", password)
        put("apiKey", apiKey)
    }

    companion object {
        fun fromJson(o: JSONObject?): ProviderCredential {
            if (o == null) return ProviderCredential()
            return ProviderCredential(
                enabled = o.optBoolean("enabled", true),
                username = o.optString("username", ""),
                password = o.optString("password", ""),
                apiKey = o.optString("apiKey", "")
            )
        }
    }
}

data class SubtitleProvidersConfig(
    val subdl: ProviderCredential = ProviderCredential(enabled = true),
    val opensubtitles: ProviderCredential = ProviderCredential(enabled = true),
    val podnapisi: ProviderCredential = ProviderCredential(enabled = true),
    val subscene: ProviderCredential = ProviderCredential(enabled = true),
    val ai: ProviderCredential = ProviderCredential(enabled = true)
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("subdl", subdl.toJson())
        put("opensubtitles", opensubtitles.toJson())
        put("podnapisi", podnapisi.toJson())
        put("subscene", subscene.toJson())
        put("ai", ai.toJson())
    }

    companion object {
        fun fromJson(raw: String?): SubtitleProvidersConfig {
            if (raw.isNullOrBlank()) return SubtitleProvidersConfig()
            return runCatching {
                val o = JSONObject(raw)
                SubtitleProvidersConfig(
                    subdl = ProviderCredential.fromJson(o.optJSONObject("subdl")),
                    opensubtitles = ProviderCredential.fromJson(o.optJSONObject("opensubtitles")),
                    podnapisi = ProviderCredential.fromJson(o.optJSONObject("podnapisi")),
                    subscene = ProviderCredential.fromJson(o.optJSONObject("subscene")),
                    ai = ProviderCredential.fromJson(o.optJSONObject("ai"))
                )
            }.getOrDefault(SubtitleProvidersConfig())
        }
    }
}

data class SubtitleCandidate(
    val id: String,
    val provider: String,
    val providerDisplay: String,
    val langCode: String,
    val label: String,
    val remoteUrl: String,
    var localUri: Uri? = null,
    val isAiTranslated: Boolean = false
)

data class TimedSubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

data class AiTranslationResult(
    val ok: Boolean,
    val translatedFile: File?,
    val isPlaceholder: Boolean,
    val notice: String
)

interface AiSubtitleTranslator {
    suspend fun translateSrt(sourceSrtFile: File, targetLang: String, destFile: File, appLang: String): AiTranslationResult
}

/**
 * Fallback placeholder translator used when Firebase AI Logic is disabled/declined.
 * Produces valid playable SRT cues marked clearly as placeholder output so users know
 * Gemini AI translation requires enabling Firebase AI Logic.
 */
class PlaceholderAiSubtitleTranslator : AiSubtitleTranslator {
    override suspend fun translateSrt(
        sourceSrtFile: File,
        targetLang: String,
        destFile: File,
        appLang: String
    ): AiTranslationResult = withContext(Dispatchers.IO) {
        val raw = runCatching { sourceSrtFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (raw.isBlank()) {
            return@withContext AiTranslationResult(
                ok = false,
                translatedFile = null,
                isPlaceholder = true,
                notice = firebaseRequiredNotice(appLang)
            )
        }

        val langTag = when (targetLang) {
            "ar" -> "AR"
            "fr" -> "FR"
            else -> "EN"
        }
        val headerTag = when (appLang) {
            "fr" -> "[Aperçu IA ($langTag) — Firebase requis]"
            "en" -> "[AI Placeholder ($langTag) — Firebase required]"
            else -> "[معاينة ذكاء اصطناعي ($langTag) — يتطلب Firebase]"
        }

        val blocks = raw.replace("\r\n", "\n").trim().split(Regex("\n{2,}"))
        val out = StringBuilder()
        var seq = 1
        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            val tsIdx = lines.indexOfFirst { it.contains("-->") }
            if (tsIdx < 0) continue
            val timestamp = lines[tsIdx]
            val bodyLines = lines.drop(tsIdx + 1)
            if (bodyLines.isEmpty()) continue
            out.append(seq++).append('\n')
            out.append(timestamp).append('\n')
            out.append(headerTag).append('\n')
            for (l in bodyLines) {
                out.append(l).append('\n')
            }
            out.append('\n')
        }

        val finalSrt = out.toString()
        if (finalSrt.isBlank()) {
            return@withContext AiTranslationResult(
                ok = false,
                translatedFile = null,
                isPlaceholder = true,
                notice = firebaseRequiredNotice(appLang)
            )
        }

        destFile.parentFile?.mkdirs()
        destFile.writeText(finalSrt, Charsets.UTF_8)
        AiTranslationResult(
            ok = true,
            translatedFile = destFile,
            isPlaceholder = true,
            notice = firebaseRequiredNotice(appLang)
        )
    }

    private fun firebaseRequiredNotice(appLang: String): String = when (appLang) {
        "fr" -> "La traduction IA Gemini nécessite Firebase AI Logic (mode aperçu actif)."
        "en" -> "Gemini AI translation requires Firebase AI Logic (placeholder preview active)."
        else -> "ترجمة الذكاء الاصطناعي بـ Gemini تتطلب تفعيل Firebase AI Logic (تم إنشاء معاينة تجريبية)."
    }
}

object SubtitleManager {
    private const val PREFS_SUBS = "oemixy_subtitle_prefs"
    private const val KEY_STYLE_JSON = "subtitle_style_json"
    private const val KEY_PROVIDERS_JSON = "subtitle_providers_json"
    private const val DEFAULT_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    val aiTranslator: AiSubtitleTranslator = PlaceholderAiSubtitleTranslator()

    fun getStyleConfig(context: Context): SubtitleStyleConfig {
        val raw = context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE).getString(KEY_STYLE_JSON, null)
        return SubtitleStyleConfig.fromJson(raw)
    }

    fun saveStyleConfig(context: Context, config: SubtitleStyleConfig) {
        context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_STYLE_JSON, config.toJson().toString())
            .apply()
    }

    fun getProvidersConfig(context: Context): SubtitleProvidersConfig {
        val raw = context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE).getString(KEY_PROVIDERS_JSON, null)
        return SubtitleProvidersConfig.fromJson(raw)
    }

    fun saveProvidersConfig(context: Context, config: SubtitleProvidersConfig) {
        context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROVIDERS_JSON, config.toJson().toString())
            .apply()
    }

    fun getFontTypeface(context: Context, fontId: String): Typeface {
        val resId = when (fontId) {
            "tajawal" -> R.font.tajawal
            "noto_sans_arabic" -> R.font.noto_sans_arabic
            "amiri" -> R.font.amiri
            "readex_pro" -> R.font.readex_pro
            else -> R.font.cairo
        }
        return runCatching { ResourcesCompat.getFont(context, resId) }.getOrNull() ?: Typeface.DEFAULT_BOLD
    }

    fun getFontDisplayName(fontId: String): String = when (fontId) {
        "cairo" -> "Cairo • كايرو"
        "tajawal" -> "Tajawal • تجول"
        "noto_sans_arabic" -> "Noto Sans Arabic • نوتو"
        "amiri" -> "Amiri • أميري"
        "readex_pro" -> "Readex Pro • ريدكس"
        else -> "Cairo"
    }

    fun cleanSearchQuery(rawTitle: String): String {
        val cleaned = rawTitle
            .replace(Regex("^(?:فيلم|مسلسل|انمي|أنمي|الحلقة|حلقة|موسم|مشاهدة|تحميل)\\s+"), "")
            .replace(Regex("\\(\\d{4}\\)"), "")
            .replace(Regex("\\b(19|20)\\d{2}\\b"), "")
            .replace(
                Regex(
                    "مترجم(?:ة|ين)?|مدبلج(?:ة|ين)?|اون\\s*لاين|أون\\s*لاين|كامل|عربي|بالعربية|HD|4K|FHD|UHD|1080p|720p|480p|2160p|WEB-DL|WEBRip|BluRay|BRRip|HDRip|DVDRip|HDCAM|x264|x265|HEVC",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("[•|\\[\\]()]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        // If mixed Arabic label + English movie title (e.g. "الرعب Daniel Isn't Real"), prefer the Latin title for IMDb/OpenSubtitles matching
        val latinParts = Regex("[A-Za-z][A-Za-z0-9'’:&.\\- ]{2,}").findAll(cleaned)
            .map { it.value.trim() }
            .filter { it.length >= 2 }
            .joinToString(" ")
            .trim()
        return if (latinParts.length >= 3 && Regex("[\\u0600-\\u06FF]").containsMatchIn(cleaned)) {
            latinParts
        } else {
            cleaned
        }
    }

    fun parseCueFile(file: File): List<TimedSubtitleCue> {
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (raw.isBlank()) return emptyList()
        val normalized = raw
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val blocks = normalized.trim().split(Regex("\n{2,}"))
        val tsRegex = Regex(
            """(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->\s*(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})"""
        )

        fun toMs(hStr: String?, mStr: String, sStr: String, msStr: String): Long {
            val h = hStr?.toLongOrNull() ?: 0L
            val m = mStr.toLongOrNull() ?: 0L
            val s = sStr.toLongOrNull() ?: 0L
            val ms = msStr.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            return ((h * 3600L) + (m * 60L) + s) * 1000L + ms
        }

        val cues = ArrayList<TimedSubtitleCue>(blocks.size)
        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            val tsLineIdx = lines.indexOfFirst { it.contains("-->") }
            if (tsLineIdx < 0) continue
            val m = tsRegex.find(lines[tsLineIdx]) ?: continue
            val startMs = toMs(m.groupValues[1].ifBlank { null }, m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val endMs = toMs(m.groupValues[5].ifBlank { null }, m.groupValues[6], m.groupValues[7], m.groupValues[8])
            if (endMs <= startMs) continue

            val text = lines.drop(tsLineIdx + 1)
                .joinToString("\n")
                .replace(Regex("""\{\\[^}]*\}"""), "")
                .replace(Regex("""<[^>]+>"""), "")
                .trim()
            if (text.isNotBlank()) {
                cues.add(TimedSubtitleCue(startMs, endMs, text))
            }
        }
        cues.sortBy { it.startMs }
        return cues
    }

    fun lookupCuesAt(cues: List<TimedSubtitleCue>, positionMs: Long): List<String> {
        if (cues.isEmpty() || positionMs < 0L) return emptyList()
        val active = mutableListOf<String>()
        for (cue in cues) {
            if (cue.startMs > positionMs) break
            if (positionMs in cue.startMs..cue.endMs) {
                active.add(cue.text)
            }
        }
        return active
    }

    fun normalizeLang(code: String): String {
        val l = code.lowercase()
        return when {
            l.startsWith("ar") -> "ar"
            l.startsWith("fr") -> "fr"
            else -> "en"
        }
    }

    fun langDisplayName(code: String): String = when (normalizeLang(code)) {
        "ar" -> "العربية (AR)"
        "fr" -> "Français (FR)"
        else -> "English (EN)"
    }

    private fun buildClient(): OkHttpClient {
        val trustAll = arrayOf<TrustManager>(
            @SuppressLint("CustomX509TrustManager")
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        )
        val ssl = SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
        val jar = object : CookieJar {
            private val cm = runCatching { CookieManager.getInstance() }.getOrNull()
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val u = url.toString()
                for (c in cookies) cm?.setCookie(u, "${c.name}=${c.value}; path=${c.path}")
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val raw = runCatching { cm?.getCookie(url.toString()) }.getOrNull().orEmpty()
                if (raw.isBlank()) return emptyList()
                return raw.split(";").mapNotNull { p ->
                    val idx = p.indexOf('=')
                    if (idx <= 0) return@mapNotNull null
                    Cookie.Builder()
                        .name(p.substring(0, idx).trim())
                        .value(p.substring(idx + 1).trim())
                        .domain(url.host)
                        .path("/")
                        .build()
                }
            }
        }
        return OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trustAll[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .cookieJar(jar)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    suspend fun searchAllEnabledProviders(
        context: Context,
        mediaTitle: String
    ): List<SubtitleCandidate> = withContext(Dispatchers.IO) {
        val cleanName = cleanSearchQuery(mediaTitle)
        if (cleanName.length < 2) return@withContext emptyList()

        val creds = getProvidersConfig(context)
        val client = buildClient()
        val subCacheDir = File(context.cacheDir, "subtitles").apply { mkdirs() }

        val imdbPair = resolveImdbId(client, cleanName)
        val results = mutableListOf<SubtitleCandidate>()

        coroutineScope {
            val jobs = listOf(
                async {
                    if (creds.opensubtitles.enabled) {
                        searchOpenSubtitles(client, cleanName, imdbPair, creds.opensubtitles, subCacheDir)
                    } else emptyList()
                },
                async {
                    if (creds.subdl.enabled) {
                        searchSubDl(client, cleanName, imdbPair?.first.orEmpty(), creds.subdl, subCacheDir)
                    } else emptyList()
                },
                async {
                    if (creds.podnapisi.enabled) {
                        searchPodnapisi(client, cleanName)
                    } else emptyList()
                },
                async {
                    if (creds.subscene.enabled) {
                        searchSubscene(client, cleanName)
                    } else emptyList()
                }
            )
            for (batch in jobs.awaitAll()) {
                results.addAll(batch)
            }
        }

        // Deduplicate by remoteUrl or provider+lang
        val seen = mutableSetOf<String>()
        results.filter { seen.add("${it.provider}:${it.langCode}:${it.remoteUrl}") }
    }

    suspend fun ensureLocalSrtFile(
        context: Context,
        candidate: SubtitleCandidate
    ): Uri? = withContext(Dispatchers.IO) {
        candidate.localUri?.let { uri ->
            val path = uri.path
            if (path != null && File(path).exists() && File(path).length() > 20) return@withContext uri
        }
        if (candidate.remoteUrl.isBlank()) return@withContext null

        val subDir = File(context.cacheDir, "subtitles").apply { mkdirs() }
        val destFile = File(subDir, "sub_${candidate.provider}_${candidate.langCode}_${candidate.remoteUrl.hashCode()}.srt")
        if (destFile.exists() && destFile.length() > 25) {
            candidate.localUri = Uri.fromFile(destFile)
            return@withContext candidate.localUri
        }

        val client = buildClient()
        val creds = getProvidersConfig(context)

        // Subscene detail page requires extracting the actual /subtitles/download/... link first
        val actualDlUrl = if (candidate.provider == "subscene" && !candidate.remoteUrl.contains("/download")) {
            extractSubsceneDownloadUrl(client, candidate.remoteUrl) ?: candidate.remoteUrl
        } else if (candidate.provider == "opensubtitles" && candidate.remoteUrl.startsWith("os_file_id:")) {
            val fileId = candidate.remoteUrl.removePrefix("os_file_id:").toLongOrNull() ?: 0L
            fetchOpenSubtitlesDownloadUrl(client, fileId, creds.opensubtitles) ?: return@withContext null
        } else {
            candidate.remoteUrl
        }

        val req = Request.Builder()
            .url(actualDlUrl)
            .header("User-Agent", DEFAULT_UA)
            .header("Referer", actualDlUrl)
            .build()

        val bytes = runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.bytes() else null
            }
        }.getOrNull() ?: return@withContext null

        if (extractSrtFromBytes(bytes, destFile)) {
            candidate.localUri = Uri.fromFile(destFile)
            return@withContext candidate.localUri
        }
        null
    }

    private fun extractSrtFromBytes(bytes: ByteArray, destFile: File): Boolean {
        if (bytes.size < 12) return false
        return runCatching {
            // 1. Check ZIP header: PK\x03\x04
            if (bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
                ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val nm = entry.name.lowercase()
                        if (!entry.isDirectory && (nm.endsWith(".srt") || nm.endsWith(".vtt") || nm.endsWith(".ass"))) {
                            val raw = zis.readBytes()
                            val text = decodeSubtitleText(raw)
                            if (text.isNotBlank()) {
                                destFile.writeText(text, Charsets.UTF_8)
                                return@runCatching true
                            }
                        }
                        entry = zis.nextEntry
                    }
                }
                return@runCatching false
            }

            // 2. Check GZIP header: \x1F\x8B
            if (bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
                val raw = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
                val text = decodeSubtitleText(raw)
                if (text.isNotBlank()) {
                    destFile.writeText(text, Charsets.UTF_8)
                    return@runCatching true
                }
                return@runCatching false
            }

            // 3. Plain SRT/VTT bytes (skip HTML error pages)
            val text = decodeSubtitleText(bytes)
            if (text.contains("<html", true) || text.contains("<!doctype", true)) {
                return@runCatching false
            }
            if (text.contains("-->") || text.length > 30) {
                destFile.writeText(text, Charsets.UTF_8)
                return@runCatching true
            }
            false
        }.getOrDefault(false)
    }

    private fun decodeSubtitleText(raw: ByteArray): String {
        val utf8 = String(raw, Charsets.UTF_8)
        // Heuristic: if replacement char appears heavily, decode using Windows-1256 (common for Arabic SRT)
        if (utf8.count { it == '\uFFFD' } > 3) {
            return runCatching {
                String(raw, Charset.forName("windows-1256"))
            }.getOrDefault(utf8)
        }
        return utf8.removePrefix("\uFEFF")
    }

    private fun resolveImdbId(client: OkHttpClient, cleanName: String): Pair<String, String>? {
        val q = URLEncoder.encode(cleanName, "UTF-8")
        for (type in listOf("movie", "series")) {
            val req = Request.Builder()
                .url("https://v3-cinemeta.strem.io/catalog/$type/top/search=$q.json")
                .header("User-Agent", DEFAULT_UA)
                .build()
            val body = runCatching {
                client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
            }.getOrNull() ?: continue
            val metas = runCatching { JSONObject(body).optJSONArray("metas") }.getOrNull() ?: continue
            if (metas.length() > 0) {
                val imdbId = metas.optJSONObject(0)?.optString("imdb_id", "").orEmpty()
                if (imdbId.startsWith("tt")) return imdbId to type
            }
        }
        return null
    }

    private fun searchOpenSubtitles(
        client: OkHttpClient,
        cleanName: String,
        imdbPair: Pair<String, String>?,
        cred: ProviderCredential,
        subCacheDir: File
    ): List<SubtitleCandidate> {
        val out = mutableListOf<SubtitleCandidate>()

        // Official REST v1 if user entered an API key
        if (cred.apiKey.isNotBlank()) {
            runCatching {
                val q = URLEncoder.encode(cleanName, "UTF-8")
                val url = if (imdbPair != null) {
                    "https://api.opensubtitles.com/api/v1/subtitles?imdb_id=${imdbPair.first.removePrefix("tt")}&languages=ar,fr,en"
                } else {
                    "https://api.opensubtitles.com/api/v1/subtitles?query=$q&languages=ar,fr,en"
                }
                val req = Request.Builder()
                    .url(url)
                    .header("Api-Key", cred.apiKey.trim())
                    .header("User-Agent", "OEMixy v10")
                    .header("Accept", "application/json")
                    .build()
                val body = client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                val data = JSONObject(body ?: "{}").optJSONArray("data") ?: JSONArray()
                val picked = mutableSetOf<String>()
                for (i in 0 until data.length()) {
                    val attr = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
                    val lang = normalizeLang(attr.optString("language", "en"))
                    val fileId = attr.optJSONArray("files")?.optJSONObject(0)?.optLong("file_id", 0L) ?: 0L
                    if (fileId > 0L && picked.add("os_api_$lang")) {
                        val rel = attr.optString("release", "").take(32)
                        out.add(
                            SubtitleCandidate(
                                id = "os_api_${fileId}",
                                provider = "opensubtitles",
                                providerDisplay = "OpenSubtitles",
                                langCode = lang,
                                label = "${langDisplayName(lang)}${if (rel.isNotBlank()) " • $rel" else ""}",
                                remoteUrl = "os_file_id:$fileId"
                            )
                        )
                    }
                }
            }
        }

        // OpenSubtitles v3 Stremio bridge (works out-of-the-box for AR/FR/EN when user hasn't entered personal API key)
        if (out.isEmpty() && imdbPair != null) {
            runCatching {
                val (imdbId, mediaType) = imdbPair
                val req = Request.Builder()
                    .url("https://opensubtitles-v3.strem.io/subtitles/$mediaType/$imdbId.json")
                    .header("User-Agent", DEFAULT_UA)
                    .build()
                val body = client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                val arr = JSONObject(body ?: "{}").optJSONArray("subtitles") ?: JSONArray()
                val targets = listOf("ara" to "ar", "fre" to "fr", "fra" to "fr", "eng" to "en")
                val pickedLangs = mutableSetOf<String>()
                for ((osCode, iso2) in targets) {
                    if (pickedLangs.contains(iso2)) continue
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val l = obj.optString("lang", "").lowercase()
                        if (l == osCode || l == iso2) {
                            val dlUrl = obj.optString("url", "").trim()
                            if (dlUrl.startsWith("http")) {
                                pickedLangs.add(iso2)
                                val localFile = File(subCacheDir, "sub_os_${imdbId}_$iso2.srt")
                                val dlBytes = runCatching {
                                    client.newCall(Request.Builder().url(dlUrl).header("User-Agent", DEFAULT_UA).build())
                                        .execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null }
                                }.getOrNull()
                                var savedUri: Uri? = null
                                if (dlBytes != null && extractSrtFromBytes(dlBytes, localFile)) {
                                    savedUri = Uri.fromFile(localFile)
                                }
                                out.add(
                                    SubtitleCandidate(
                                        id = "os_${imdbId}_$iso2",
                                        provider = "opensubtitles",
                                        providerDisplay = "OpenSubtitles",
                                        langCode = iso2,
                                        label = "${langDisplayName(iso2)} • OpenSubtitles",
                                        remoteUrl = dlUrl,
                                        localUri = savedUri
                                    )
                                )
                                break
                            }
                        }
                    }
                }
            }
        }
        return out
    }

    private fun fetchOpenSubtitlesDownloadUrl(
        client: OkHttpClient,
        fileId: Long,
        cred: ProviderCredential
    ): String? {
        if (fileId <= 0L || cred.apiKey.isBlank()) return null
        return runCatching {
            var bearer = ""
            if (cred.username.isNotBlank() && cred.password.isNotBlank()) {
                val loginJson = JSONObject().apply {
                    put("username", cred.username.trim())
                    put("password", cred.password)
                }.toString().toRequestBody("application/json".toMediaType())
                val lReq = Request.Builder()
                    .url("https://api.opensubtitles.com/api/v1/login")
                    .post(loginJson)
                    .header("Api-Key", cred.apiKey.trim())
                    .header("User-Agent", "OEMixy v10")
                    .header("Accept", "application/json")
                    .build()
                val lBody = client.newCall(lReq).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                bearer = JSONObject(lBody ?: "{}").optString("token", "")
            }

            val dlBody = JSONObject().apply { put("file_id", fileId) }
                .toString().toRequestBody("application/json".toMediaType())
            val dReqBuilder = Request.Builder()
                .url("https://api.opensubtitles.com/api/v1/download")
                .post(dlBody)
                .header("Api-Key", cred.apiKey.trim())
                .header("User-Agent", "OEMixy v10")
                .header("Accept", "application/json")
            if (bearer.isNotBlank()) dReqBuilder.header("Authorization", "Bearer $bearer")

            val dResp = client.newCall(dReqBuilder.build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
            JSONObject(dResp ?: "{}").optString("link", "").takeIf { it.startsWith("http") }
        }.getOrNull()
    }

    private fun searchSubDl(
        client: OkHttpClient,
        cleanName: String,
        imdbId: String,
        cred: ProviderCredential,
        subCacheDir: File
    ): List<SubtitleCandidate> {
        if (cred.apiKey.isBlank()) return emptyList()
        val out = mutableListOf<SubtitleCandidate>()
        runCatching {
            val q = URLEncoder.encode(cleanName, "UTF-8")
            val apiKey = URLEncoder.encode(cred.apiKey.trim(), "UTF-8")
            val queryParam = if (imdbId.startsWith("tt")) "imdb_id=$imdbId" else "film_name=$q"
            val url = "https://api.subdl.com/api/v1/subtitles?api_key=$apiKey&$queryParam&languages=AR,FR,EN&subs_per_page=10"
            val req = Request.Builder().url(url).header("User-Agent", DEFAULT_UA).build()
            val body = client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
            val arr = JSONObject(body ?: "{}").optJSONArray("subtitles") ?: JSONArray()
            val picked = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lang = normalizeLang(obj.optString("lang", obj.optString("language", "en")))
                val dlPath = obj.optString("url", "").trim()
                if (dlPath.isBlank() || !picked.add(lang)) continue
                val dlUrl = if (dlPath.startsWith("http")) dlPath else "https://dl.subdl.com$dlPath"
                val rel = obj.optString("release_name", "").take(28)
                val dest = File(subCacheDir, "sub_subdl_${lang}_${dlUrl.hashCode()}.srt")
                var savedUri: Uri? = null
                val bytes = runCatching {
                    client.newCall(Request.Builder().url(dlUrl).header("User-Agent", DEFAULT_UA).build())
                        .execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null }
                }.getOrNull()
                if (bytes != null && extractSrtFromBytes(bytes, dest)) savedUri = Uri.fromFile(dest)
                out.add(
                    SubtitleCandidate(
                        id = "subdl_${lang}_$i",
                        provider = "subdl",
                        providerDisplay = "SubDL",
                        langCode = lang,
                        label = "${langDisplayName(lang)} • SubDL${if (rel.isNotBlank()) " ($rel)" else ""}",
                        remoteUrl = dlUrl,
                        localUri = savedUri
                    )
                )
            }
        }
        return out
    }

    private fun searchPodnapisi(
        client: OkHttpClient,
        cleanName: String
    ): List<SubtitleCandidate> {
        val out = mutableListOf<SubtitleCandidate>()
        val q = URLEncoder.encode(cleanName, "UTF-8")
        for (lang in listOf("ar", "fr", "en")) {
            runCatching {
                val url = "https://www.podnapisi.net/subtitles/search/?keywords=$q&language=$lang&sXML=1"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", DEFAULT_UA)
                    .build()
                val xml = client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                if (!xml.isNullOrBlank()) {
                    val m = Regex("<pid>([^<]+)</pid>").find(xml)
                    val pid = m?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    if (pid.isNotBlank()) {
                        val dlUrl = "https://www.podnapisi.net/subtitles/$pid/download"
                        out.add(
                            SubtitleCandidate(
                                id = "podnapisi_${lang}_$pid",
                                provider = "podnapisi",
                                providerDisplay = "Podnapisi",
                                langCode = lang,
                                label = "${langDisplayName(lang)} • Podnapisi",
                                remoteUrl = dlUrl
                            )
                        )
                    }
                }
            }
        }
        return out
    }

    private fun searchSubscene(
        client: OkHttpClient,
        cleanName: String
    ): List<SubtitleCandidate> {
        val out = mutableListOf<SubtitleCandidate>()
        runCatching {
            val q = URLEncoder.encode(cleanName, "UTF-8")
            val searchReq = Request.Builder()
                .url("https://subscene.com/subtitles/searchbytitle?query=$q")
                .header("User-Agent", DEFAULT_UA)
                .build()
            val html = client.newCall(searchReq).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                ?: return@runCatching
            val movieHref = Regex("""href="(/subtitles/[^"?#]+)"[^>]*>""").find(html)?.groupValues?.getOrNull(1)
                ?: return@runCatching
            val pageReq = Request.Builder()
                .url("https://subscene.com$movieHref")
                .header("User-Agent", DEFAULT_UA)
                .build()
            val listHtml = client.newCall(pageReq).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                ?: return@runCatching

            val targets = listOf("arabic" to "ar", "french" to "fr", "english" to "en")
            for ((langWord, iso2) in targets) {
                val subMatch = Regex("""href="(/subtitles/[^"]+/$langWord/\d+)"[^>]*>""", RegexOption.IGNORE_CASE)
                    .find(listHtml)?.groupValues?.getOrNull(1)
                if (!subMatch.isNullOrBlank()) {
                    out.add(
                        SubtitleCandidate(
                            id = "subscene_$iso2",
                            provider = "subscene",
                            providerDisplay = "Subscene",
                            langCode = iso2,
                            label = "${langDisplayName(iso2)} • Subscene",
                            remoteUrl = "https://subscene.com$subMatch"
                        )
                    )
                }
            }
        }
        return out
    }

    private fun extractSubsceneDownloadUrl(client: OkHttpClient, pageUrl: String): String? {
        return runCatching {
            val req = Request.Builder().url(pageUrl).header("User-Agent", DEFAULT_UA).build()
            val html = client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null } ?: return null
            val dlPath = Regex("""href="(/subtitles/download[^"]+)"[^>]*>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1) ?: return null
            "https://subscene.com$dlPath"
        }.getOrNull()
    }
}
