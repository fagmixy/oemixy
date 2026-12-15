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
    val contourPercent: Int = 36,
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
        put("contourPercent", contourPercent)
        put("contourWidthDp", contourWidthDp.toDouble())
        put("bgEnabled", bgEnabled)
        put("bgOpacity", bgOpacity)
        put("verticalPos", verticalPos)
        put("bgMode", if (bgEnabled) "black" else "transparent")
    }

    companion object {
        fun percentToContourDp(percent: Int): Float {
            val pct = percent.coerceIn(1, 100)
            return 0.4f + (pct / 100f) * 7.6f
        }

        fun contourDpToPercent(dp: Float): Int {
            val clamped = dp.coerceIn(0.4f, 8.0f)
            return (((clamped - 0.4f) / 7.6f) * 100f).toInt().coerceIn(1, 100)
        }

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
                val hasPct = o.has("contourPercent")
                val rawDp = o.optDouble("contourWidthDp", 2.5).toFloat().coerceIn(0.4f, 8.0f)
                val cPct = if (hasPct) {
                    o.optInt("contourPercent", 36).coerceIn(1, 100)
                } else {
                    contourDpToPercent(rawDp)
                }
                val cDp = if (hasPct) percentToContourDp(cPct) else rawDp

                SubtitleStyleConfig(
                    enabled = o.optBoolean("enabled", false),
                    preferredLang = o.optString("preferredLang", "ar").takeIf { it in listOf("ar", "fr", "en") } ?: "ar",
                    fontId = o.optString("fontId", "cairo").takeIf {
                        it in listOf("cairo", "tajawal", "noto_sans_arabic", "amiri", "readex_pro")
                    } ?: "cairo",
                    sizeSp = o.optDouble("sizeSp", 22.0).toFloat().coerceIn(16f, 64f),
                    textColor = o.optString("textColor", "#FFFFFF").ifBlank { "#FFFFFF" },
                    contourEnabled = o.optBoolean("contourEnabled", true),
                    contourColor = o.optString("contourColor", "#000000").ifBlank { "#000000" },
                    contourPercent = cPct,
                    contourWidthDp = cDp,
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
    val isAiTranslated: Boolean = false,
    val releaseName: String = "",
    val langDisplay: String = ""
) {
    fun displayReleaseTitle(): String = releaseName.ifBlank { label }
    fun displayLangAndSource(appLang: String = "ar"): String {
        val langWord = langDisplay.ifBlank { SubtitleManager.shortLangName(langCode, appLang) }
        return "$langWord • $providerDisplay"
    }
}

data class SubtitleSearchResult(
    val candidates: List<SubtitleCandidate>,
    val providerNotes: List<String>,
    val cleanQuery: String,
    val season: Int?,
    val episode: Int?
)

data class MediaQueryInfo(
    val cleanTitle: String,
    val season: Int? = null,
    val episode: Int? = null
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

    private const val KEY_MEM_SUB_PREFIX = "mem_sub_"
    private const val KEY_OFFSET_PREFIX = "sub_offset_"

    fun mediaPrefsKey(mediaTitle: String, streamTitle: String): String {
        val info = extractMediaQueryInfo(mediaTitle, streamTitle)
        val epTag = if (info.season != null || info.episode != null) {
            "_s${info.season ?: 1}e${info.episode ?: 0}"
        } else {
            ""
        }
        val base = info.cleanTitle.lowercase().replace(Regex("\\s+"), "_").ifBlank { streamTitle.lowercase() }
        return "${base}$epTag".hashCode().toString()
    }

    fun getSubtitleOffset(context: Context, mediaKey: String): Long {
        if (mediaKey.isBlank()) return 0L
        return context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE)
            .getLong("$KEY_OFFSET_PREFIX$mediaKey", 0L)
    }

    fun saveSubtitleOffset(context: Context, mediaKey: String, offsetMs: Long) {
        if (mediaKey.isBlank()) return
        context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE)
            .edit()
            .putLong("$KEY_OFFSET_PREFIX$mediaKey", offsetMs)
            .apply()
    }

    fun saveRememberedSubtitle(context: Context, mediaKey: String, candidate: SubtitleCandidate?) {
        if (mediaKey.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE)
        if (candidate == null) {
            prefs.edit().remove("$KEY_MEM_SUB_PREFIX$mediaKey").apply()
            return
        }
        val obj = JSONObject().apply {
            put("id", candidate.id)
            put("provider", candidate.provider)
            put("providerDisplay", candidate.providerDisplay)
            put("langCode", candidate.langCode)
            put("label", candidate.label)
            put("remoteUrl", candidate.remoteUrl)
            put("localPath", candidate.localUri?.path.orEmpty())
            put("isAiTranslated", candidate.isAiTranslated)
            put("releaseName", candidate.releaseName)
            put("langDisplay", candidate.langDisplay)
        }
        prefs.edit().putString("$KEY_MEM_SUB_PREFIX$mediaKey", obj.toString()).apply()
    }

    fun getRememberedSubtitle(context: Context, mediaKey: String): SubtitleCandidate? {
        if (mediaKey.isBlank()) return null
        val raw = context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE)
            .getString("$KEY_MEM_SUB_PREFIX$mediaKey", null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            val lp = o.optString("localPath", "")
            val uri = if (lp.isNotBlank() && File(lp).exists() && File(lp).length() > 20) {
                Uri.fromFile(File(lp))
            } else {
                null
            }
            val remote = o.optString("remoteUrl", "")
            if (uri == null && remote.isBlank()) return@runCatching null
            SubtitleCandidate(
                id = o.optString("id", ""),
                provider = o.optString("provider", ""),
                providerDisplay = o.optString("providerDisplay", ""),
                langCode = o.optString("langCode", "ar"),
                label = o.optString("label", ""),
                remoteUrl = remote,
                localUri = uri,
                isAiTranslated = o.optBoolean("isAiTranslated", false),
                releaseName = o.optString("releaseName", ""),
                langDisplay = o.optString("langDisplay", "")
            )
        }.getOrNull()
    }

    fun extractMediaQueryInfo(mediaTitle: String, streamTitle: String = ""): MediaQueryInfo {
        val combined = "$mediaTitle $streamTitle"
        var season: Int? = null
        var episode: Int? = null

        val sxe = Regex("""\bS(\d{1,2})\s*E(\d{1,3})\b""", RegexOption.IGNORE_CASE).find(combined)
            ?: Regex("""\b(\d{1,2})x(\d{1,3})\b""", RegexOption.IGNORE_CASE).find(combined)
        if (sxe != null) {
            season = sxe.groupValues[1].toIntOrNull()
            episode = sxe.groupValues[2].toIntOrNull()
        } else {
            val sMatch = Regex("""(?:Season|الموسم|موسم)\s*(\d{1,2})""", RegexOption.IGNORE_CASE).find(combined)
            val eMatch = Regex("""(?:Episode|Ep|الحلقة|حلقة)\s*(\d{1,3})""", RegexOption.IGNORE_CASE).find(combined)
            if (sMatch != null) season = sMatch.groupValues[1].toIntOrNull()
            if (eMatch != null) episode = eMatch.groupValues[1].toIntOrNull()
        }
        if (episode != null && season == null) season = 1

        val stripped = mediaTitle
            .replace(Regex("""\bS\d{1,2}\s*E\d{1,3}\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""(?:Season|الموسم|موسم)\s*\d{1,2}""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""(?:Episode|Ep|الحلقة|حلقة)\s*\d{1,3}""", RegexOption.IGNORE_CASE), "")
            .trim()
        return MediaQueryInfo(cleanSearchQuery(stripped.ifBlank { mediaTitle }), season, episode)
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

    fun lookupCuesAt(cues: List<TimedSubtitleCue>, positionMs: Long, offsetMs: Long = 0L): List<String> {
        val effectivePos = positionMs - offsetMs
        if (cues.isEmpty() || effectivePos < 0L) return emptyList()
        val active = mutableListOf<String>()
        for (cue in cues) {
            if (cue.startMs > effectivePos) break
            if (effectivePos in cue.startMs..cue.endMs) {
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

    fun shortLangName(code: String, appLang: String = "ar"): String {
        val norm = normalizeLang(code)
        return when (appLang) {
            "fr" -> when (norm) {
                "ar" -> "arabe"
                "fr" -> "français"
                else -> "anglais"
            }
            "en" -> when (norm) {
                "ar" -> "Arabic"
                "fr" -> "French"
                else -> "English"
            }
            else -> when (norm) {
                "ar" -> "العربية"
                "fr" -> "الفرنسية"
                else -> "الإنجليزية"
            }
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
    ): List<SubtitleCandidate> {
        val style = getStyleConfig(context)
        return searchSubtitlesForPlayer(
            context = context,
            mediaTitle = mediaTitle,
            streamTitle = "",
            targetLang = style.preferredLang,
            appLang = "ar"
        ).candidates
    }

    suspend fun searchSubtitlesForPlayer(
        context: Context,
        mediaTitle: String,
        streamTitle: String = "",
        targetLang: String = "ar",
        appLang: String = "ar"
    ): SubtitleSearchResult = withContext(Dispatchers.IO) {
        val qInfo = extractMediaQueryInfo(mediaTitle, streamTitle)
        val cleanName = qInfo.cleanTitle
        val normTarget = normalizeLang(targetLang)
        if (cleanName.length < 2) {
            return@withContext SubtitleSearchResult(
                candidates = emptyList(),
                providerNotes = listOf("اسم الفيلم أو المسلسل غير كافٍ للبحث"),
                cleanQuery = cleanName,
                season = qInfo.season,
                episode = qInfo.episode
            )
        }

        val creds = getProvidersConfig(context)
        val client = buildClient()
        val subCacheDir = File(context.cacheDir, "subtitles").apply { mkdirs() }
        val imdbPair = resolveImdbId(client, cleanName, preferSeries = qInfo.episode != null)

        val notes = java.util.Collections.synchronizedList(mutableListOf<String>())
        val results = mutableListOf<SubtitleCandidate>()

        coroutineScope {
            val jobs = listOf(
                async {
                    if (creds.opensubtitles.enabled) {
                        searchOpenSubtitles(
                            client, cleanName, imdbPair, qInfo.season, qInfo.episode,
                            normTarget, appLang, creds.opensubtitles, subCacheDir, notes
                        )
                    } else {
                        notes.add("OpenSubtitles: معطّل من الإعدادات")
                        emptyList()
                    }
                },
                async {
                    if (creds.subdl.enabled) {
                        searchSubDl(
                            client, cleanName, imdbPair?.first.orEmpty(), qInfo.season, qInfo.episode,
                            normTarget, appLang, creds.subdl, subCacheDir, notes
                        )
                    } else {
                        notes.add("SubDL: معطّل من الإعدادات")
                        emptyList()
                    }
                },
                async {
                    if (creds.podnapisi.enabled) {
                        searchPodnapisi(client, cleanName, qInfo.season, qInfo.episode, normTarget, appLang, notes)
                    } else {
                        notes.add("Podnapisi: معطّل من الإعدادات")
                        emptyList()
                    }
                },
                async {
                    if (creds.subscene.enabled) {
                        searchSubscene(client, cleanName, normTarget, appLang)
                    } else emptyList()
                }
            )
            for (batch in jobs.awaitAll()) {
                results.addAll(batch)
            }
        }

        val seen = mutableSetOf<String>()
        val deduped = results.filter { seen.add("${it.provider}:${it.langCode}:${it.remoteUrl}") }
        val sorted = deduped.sortedWith(
            compareBy<SubtitleCandidate> { if (it.langCode == normTarget) 0 else 1 }
                .thenBy {
                    when (it.provider) {
                        "opensubtitles" -> 0
                        "subdl" -> 1
                        "podnapisi" -> 2
                        else -> 3
                    }
                }
        )

        SubtitleSearchResult(
            candidates = sorted,
            providerNotes = notes.toList(),
            cleanQuery = cleanName,
            season = qInfo.season,
            episode = qInfo.episode
        )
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

    private fun resolveImdbId(client: OkHttpClient, cleanName: String, preferSeries: Boolean = false): Pair<String, String>? {
        val q = URLEncoder.encode(cleanName, "UTF-8")
        val order = if (preferSeries) listOf("series", "movie") else listOf("movie", "series")
        for (type in order) {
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
        season: Int?,
        episode: Int?,
        targetLang: String,
        appLang: String,
        cred: ProviderCredential,
        subCacheDir: File,
        notes: MutableList<String>
    ): List<SubtitleCandidate> {
        val out = mutableListOf<SubtitleCandidate>()
        val langsCsv = "$targetLang,ar,fr,en".split(",").distinct().joinToString(",")

        // Official REST v1 if user entered an API key
        if (cred.apiKey.isNotBlank()) {
            runCatching {
                val q = URLEncoder.encode(cleanName, "UTF-8")
                val base = if (imdbPair != null) {
                    "https://api.opensubtitles.com/api/v1/subtitles?imdb_id=${imdbPair.first.removePrefix("tt")}&languages=$targetLang"
                } else {
                    "https://api.opensubtitles.com/api/v1/subtitles?query=$q&languages=$targetLang"
                }
                val epParams = buildString {
                    if (season != null && episode != null) {
                        append("&season_number=$season&episode_number=$episode")
                    }
                }
                val url = base + epParams
                val req = Request.Builder()
                    .url(url)
                    .header("Api-Key", cred.apiKey.trim())
                    .header("User-Agent", "OEMixy v11")
                    .header("Accept", "application/json")
                    .build()
                val respPair = client.newCall(req).execute().use { r ->
                    r.code to r.body?.string().orEmpty()
                }
                if (respPair.first in 200..299 && respPair.second.isNotBlank()) {
                    val data = JSONObject(respPair.second).optJSONArray("data") ?: JSONArray()
                    for (i in 0 until data.length()) {
                        if (out.size >= 10) break
                        val attr = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
                        val lang = normalizeLang(attr.optString("language", targetLang))
                        val fileObj = attr.optJSONArray("files")?.optJSONObject(0)
                        val fileId = fileObj?.optLong("file_id", 0L) ?: 0L
                        if (fileId > 0L) {
                            val rawFileName = fileObj?.optString("file_name", "").orEmpty().trim()
                            val rel = attr.optString("release", "").trim().ifBlank { rawFileName }.ifBlank { cleanName }
                            out.add(
                                SubtitleCandidate(
                                    id = "os_api_${fileId}",
                                    provider = "opensubtitles",
                                    providerDisplay = "OpenSubtitles",
                                    langCode = lang,
                                    label = "$rel • ${shortLangName(lang, appLang)}",
                                    remoteUrl = "os_file_id:$fileId",
                                    releaseName = rel,
                                    langDisplay = shortLangName(lang, appLang)
                                )
                            )
                        }
                    }
                } else if (respPair.first == 401 || respPair.first == 403) {
                    notes.add("OpenSubtitles: مفتاح API أو بيانات الدخول غير صالحة (${respPair.first})")
                } else if (respPair.first == 429) {
                    notes.add("OpenSubtitles: تم تجاوز حد الطلبات مؤقتاً (429)")
                } else if (respPair.first >= 400) {
                    notes.add("OpenSubtitles: خطأ من الخادم (${respPair.first})")
                }
            }.onFailure {
                notes.add("OpenSubtitles: تعذر الاتصال بالخادم")
            }
        }

        // OpenSubtitles v3 Stremio bridge fallback / free results
        if (out.isEmpty() && imdbPair != null) {
            runCatching {
                val (imdbId, mediaType) = imdbPair
                val idPath = if (mediaType == "series" && season != null && episode != null) {
                    "$imdbId:$season:$episode"
                } else {
                    imdbId
                }
                val req = Request.Builder()
                    .url("https://opensubtitles-v3.strem.io/subtitles/$mediaType/$idPath.json")
                    .header("User-Agent", DEFAULT_UA)
                    .build()
                val body = client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                val arr = JSONObject(body ?: "{}").optJSONArray("subtitles") ?: JSONArray()
                val targetIso3 = when (targetLang) {
                    "ar" -> listOf("ara", "ar")
                    "fr" -> listOf("fre", "fra", "fr")
                    else -> listOf("eng", "en")
                }
                var added = 0
                for (i in 0 until arr.length()) {
                    if (added >= 8) break
                    val obj = arr.optJSONObject(i) ?: continue
                    val l = obj.optString("lang", "").lowercase()
                    if (l in targetIso3) {
                        val dlUrl = obj.optString("url", "").trim()
                        if (dlUrl.startsWith("http")) {
                            val rawTitle = obj.optString("SubFileName", obj.optString("id", "")).trim()
                            val rel = if (rawTitle.length > 3 && !rawTitle.all { it.isDigit() }) {
                                rawTitle
                            } else {
                                "$cleanName (${if (season != null && episode != null) "S${season}E${episode} " else ""}#${added + 1})"
                            }
                            out.add(
                                SubtitleCandidate(
                                    id = "os_v3_${imdbId}_${targetLang}_$added",
                                    provider = "opensubtitles",
                                    providerDisplay = "OpenSubtitles",
                                    langCode = targetLang,
                                    label = "$rel • ${shortLangName(targetLang, appLang)}",
                                    remoteUrl = dlUrl,
                                    releaseName = rel,
                                    langDisplay = shortLangName(targetLang, appLang)
                                )
                            )
                            added++
                        }
                    }
                }
                // Keep backup language cache only if no targetLang found in OpenSubtitles at all
                if (added == 0 && cred.apiKey.isBlank()) {
                    for (langIso in langsCsv.split(",")) {
                        if (langIso == targetLang) continue
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            if (normalizeLang(obj.optString("lang", "")) == langIso) {
                                val dlUrl = obj.optString("url", "").trim()
                                if (dlUrl.startsWith("http")) {
                                    val localFile = File(subCacheDir, "sub_os_${imdbId}_$langIso.srt")
                                    out.add(
                                        SubtitleCandidate(
                                            id = "os_${imdbId}_$langIso",
                                            provider = "opensubtitles",
                                            providerDisplay = "OpenSubtitles",
                                            langCode = langIso,
                                            label = "$cleanName • ${shortLangName(langIso, appLang)}",
                                            remoteUrl = dlUrl,
                                            localUri = if (localFile.exists() && localFile.length() > 25) Uri.fromFile(localFile) else null,
                                            releaseName = "$cleanName (${langIso.uppercase()})",
                                            langDisplay = shortLangName(langIso, appLang)
                                        )
                                    )
                                    break
                                }
                            }
                        }
                    }
                }
            }
        }
        if (out.none { it.langCode == targetLang } && cred.apiKey.isBlank()) {
            notes.add("OpenSubtitles: لا توجد نتائج لـ $targetLang (يُنصح بإدخال API Key)")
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
                    .header("User-Agent", "OEMixy v11")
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
                .header("User-Agent", "OEMixy v11")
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
        season: Int?,
        episode: Int?,
        targetLang: String,
        appLang: String,
        cred: ProviderCredential,
        @Suppress("UNUSED_PARAMETER") subCacheDir: File,
        notes: MutableList<String>
    ): List<SubtitleCandidate> {
        if (cred.apiKey.isBlank()) {
            notes.add("SubDL: يتطلب إدخال مفتاح API Key في الإعدادات")
            return emptyList()
        }
        val out = mutableListOf<SubtitleCandidate>()
        runCatching {
            val q = URLEncoder.encode(cleanName, "UTF-8")
            val apiKey = URLEncoder.encode(cred.apiKey.trim(), "UTF-8")
            val queryParam = if (imdbId.startsWith("tt")) "imdb_id=$imdbId" else "film_name=$q"
            val epParams = buildString {
                if (season != null) append("&season_number=$season")
                if (episode != null) append("&episode_number=$episode")
            }
            val url = "https://api.subdl.com/api/v1/subtitles?api_key=$apiKey&$queryParam$epParams&languages=${targetLang.uppercase()}&subs_per_page=15"
            val req = Request.Builder().url(url).header("User-Agent", DEFAULT_UA).build()
            val respPair = client.newCall(req).execute().use { r ->
                r.code to r.body?.string().orEmpty()
            }
            if (respPair.first !in 200..299 || respPair.second.isBlank()) {
                notes.add("SubDL: خطأ من الخادم (${respPair.first})")
                return@runCatching
            }
            val rootJson = JSONObject(respPair.second)
            if (!rootJson.optBoolean("status", true)) {
                val msg = rootJson.optString("message", "").ifBlank { "تحقق من مفتاح API Key" }
                notes.add("SubDL: $msg")
                return@runCatching
            }
            val arr = rootJson.optJSONArray("subtitles") ?: JSONArray()
            for (i in 0 until arr.length()) {
                if (out.size >= 10) break
                val obj = arr.optJSONObject(i) ?: continue
                val lang = normalizeLang(obj.optString("lang", obj.optString("language", targetLang)))
                val dlPath = obj.optString("url", "").trim()
                if (dlPath.isBlank()) continue
                val dlUrl = if (dlPath.startsWith("http")) dlPath else "https://dl.subdl.com$dlPath"
                val rel = obj.optString("release_name", obj.optString("name", "")).trim().ifBlank { cleanName }
                out.add(
                    SubtitleCandidate(
                        id = "subdl_${lang}_${i}_${dlUrl.hashCode()}",
                        provider = "subdl",
                        providerDisplay = "SubDL",
                        langCode = lang,
                        label = "$rel • ${shortLangName(lang, appLang)}",
                        remoteUrl = dlUrl,
                        releaseName = rel,
                        langDisplay = shortLangName(lang, appLang)
                    )
                )
            }
            if (out.isEmpty()) notes.add("SubDL: لا توجد نتائج مطابقة")
        }.onFailure {
            notes.add("SubDL: تعذر الاتصال بالخادم")
        }
        return out
    }

    private fun searchPodnapisi(
        client: OkHttpClient,
        cleanName: String,
        season: Int?,
        episode: Int?,
        targetLang: String,
        appLang: String,
        notes: MutableList<String>
    ): List<SubtitleCandidate> {
        val out = mutableListOf<SubtitleCandidate>()
        val q = URLEncoder.encode(cleanName, "UTF-8")
        runCatching {
            val epParams = buildString {
                if (season != null) append("&sS=$season")
                if (episode != null) append("&sE=$episode")
            }
            val url = "https://www.podnapisi.net/subtitles/search/?keywords=$q&language=$targetLang$epParams&sXML=1"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DEFAULT_UA)
                .build()
            val respPair = client.newCall(req).execute().use { r ->
                r.code to r.body?.string().orEmpty()
            }
            val xml = respPair.second
            if (respPair.first !in 200..299 || xml.isBlank()) {
                notes.add("Podnapisi: تعذر جلب النتائج (${respPair.first})")
                return@runCatching
            }
            val subtitleBlocks = Regex("<subtitle>([\\s\\S]*?)</subtitle>").findAll(xml).toList()
            for (blk in subtitleBlocks) {
                if (out.size >= 10) break
                val inner = blk.groupValues[1]
                val pid = Regex("<pid>([^<]+)</pid>").find(inner)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (pid.isBlank()) continue
                val relTag = Regex("<release>([^<]+)</release>").find(inner)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val titleTag = Regex("<title>([^<]+)</title>").find(inner)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val rel = relTag.ifBlank { titleTag }.ifBlank { "$cleanName ($pid)" }
                val dlUrl = "https://www.podnapisi.net/subtitles/$pid/download"
                out.add(
                    SubtitleCandidate(
                        id = "podnapisi_${targetLang}_$pid",
                        provider = "podnapisi",
                        providerDisplay = "Podnapisi",
                        langCode = targetLang,
                        label = "$rel • ${shortLangName(targetLang, appLang)}",
                        remoteUrl = dlUrl,
                        releaseName = rel,
                        langDisplay = shortLangName(targetLang, appLang)
                    )
                )
            }
            if (out.isEmpty()) notes.add("Podnapisi: لا توجد نتائج مطابقة")
        }.onFailure {
            notes.add("Podnapisi: تعذر الاتصال بالخادم")
        }
        return out
    }

    private fun searchSubscene(
        client: OkHttpClient,
        cleanName: String,
        targetLang: String,
        appLang: String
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

            val langWord = when (targetLang) {
                "ar" -> "arabic"
                "fr" -> "french"
                else -> "english"
            }
            val matches = Regex(
                """href="(/subtitles/[^"]+/$langWord/\d+)"[^>]*>([\s\S]*?)</a>""",
                RegexOption.IGNORE_CASE
            ).findAll(listHtml).take(6)
            var idx = 0
            for (m in matches) {
                val subMatch = m.groupValues[1]
                val innerText = m.groupValues[2].replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
                val rel = innerText.replace(Regex("^(Arabic|French|English)\\s+", RegexOption.IGNORE_CASE), "")
                    .ifBlank { cleanName }
                out.add(
                    SubtitleCandidate(
                        id = "subscene_${targetLang}_${idx++}",
                        provider = "subscene",
                        providerDisplay = "Subscene",
                        langCode = targetLang,
                        label = "$rel • ${shortLangName(targetLang, appLang)}",
                        remoteUrl = "https://subscene.com$subMatch",
                        releaseName = rel,
                        langDisplay = shortLangName(targetLang, appLang)
                    )
                )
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
