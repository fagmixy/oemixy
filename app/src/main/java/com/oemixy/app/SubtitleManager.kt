package com.oemixy.app

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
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
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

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
    val opensubtitlesOrg: ProviderCredential = ProviderCredential(enabled = true),
    val opensubtitlesCom: ProviderCredential = ProviderCredential(enabled = true),
    val subsource: ProviderCredential = ProviderCredential(enabled = true),
    val subscene: ProviderCredential = ProviderCredential(enabled = true),
    val addic7ed: ProviderCredential = ProviderCredential(enabled = true),
    val ai: ProviderCredential = ProviderCredential(enabled = true)
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("subdl", subdl.toJson())
        put("opensubtitles_org", opensubtitlesOrg.toJson())
        put("opensubtitles_com", opensubtitlesCom.toJson())
        put("subsource", subsource.toJson())
        put("subscene", subscene.toJson())
        put("addic7ed", addic7ed.toJson())
        put("ai", ai.toJson())
    }

    companion object {
        fun fromJson(raw: String?): SubtitleProvidersConfig {
            if (raw.isNullOrBlank()) return SubtitleProvidersConfig()
            return runCatching {
                val o = JSONObject(raw)
                val legacyOs = o.optJSONObject("opensubtitles")
                val osOrgObj = o.optJSONObject("opensubtitles_org") ?: legacyOs
                val osComObj = o.optJSONObject("opensubtitles_com") ?: legacyOs
                // Strip API keys from username/password-only providers
                val osOrg = ProviderCredential.fromJson(osOrgObj).copy(apiKey = "")
                val osCom = ProviderCredential.fromJson(osComObj).copy(apiKey = "")
                val subSrc = ProviderCredential.fromJson(o.optJSONObject("subsource")).copy(apiKey = "")
                val subScn = ProviderCredential.fromJson(o.optJSONObject("subscene")).copy(apiKey = "")
                val addic = ProviderCredential.fromJson(o.optJSONObject("addic7ed")).copy(apiKey = "")
                // SubDL uses API key only
                val subDl = ProviderCredential.fromJson(o.optJSONObject("subdl")).copy(username = "", password = "")
                // AI uses optional Gemini API key
                val aiCfg = ProviderCredential.fromJson(o.optJSONObject("ai")).copy(username = "", password = "")

                SubtitleProvidersConfig(
                    subdl = subDl,
                    opensubtitlesOrg = osOrg,
                    opensubtitlesCom = osCom,
                    subsource = subSrc,
                    subscene = subScn,
                    addic7ed = addic,
                    ai = aiCfg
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

internal data class RawSrtBlock(
    val index: Int,
    val timestamp: String,
    val text: String
)

private object SrtBlockCodec {
    fun parseBlocks(raw: String): List<RawSrtBlock> {
        val normalized = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isBlank()) return emptyList()
        val rawBlocks = normalized.split(Regex("\n{2,}"))
        val out = ArrayList<RawSrtBlock>(rawBlocks.size)
        var seq = 1
        for (blk in rawBlocks) {
            val lines = blk.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            val tsIdx = lines.indexOfFirst { it.contains("-->") }
            if (tsIdx < 0) continue
            val ts = lines[tsIdx].trim()
            val body = lines.drop(tsIdx + 1)
                .joinToString("\n")
                .replace(Regex("""\{\\[^}]*\}"""), "")
                .replace(Regex("""<[^>]+>"""), "")
                .trim()
            if (body.isBlank()) continue
            out.add(RawSrtBlock(seq++, ts, body))
        }
        return out
    }

    fun buildSrt(blocks: List<RawSrtBlock>, translatedTexts: List<String>): String {
        val sb = StringBuilder()
        for (i in blocks.indices) {
            val blk = blocks[i]
            val body = translatedTexts.getOrNull(i)?.trim().takeUnless { it.isNullOrBlank() } ?: blk.text
            sb.append(blk.index).append('\n')
            sb.append(blk.timestamp).append('\n')
            sb.append(body).append("\n\n")
        }
        return sb.toString()
    }
}

/**
 * Default free batch translator using translate.googleapis.com gtx endpoint.
 * Strictly preserves SRT block numbers and timestamps.
 */
class BatchFreeSubtitleTranslator(
    private val clientProvider: () -> OkHttpClient
) : AiSubtitleTranslator {
    companion object {
        private const val TAG = "OEMixySubTrans"
        private const val BATCH_SIZE = 18
        private const val DELIM = "\n@@@OEMIXY_SEP@@@\n"
        private val DELIM_SPLIT = Regex("""\s*@@@OEMIXY_SEP@@@\s*""")
    }

    override suspend fun translateSrt(
        sourceSrtFile: File,
        targetLang: String,
        destFile: File,
        appLang: String
    ): AiTranslationResult = withContext(Dispatchers.IO) {
        val raw = runCatching { sourceSrtFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        val blocks = SrtBlockCodec.parseBlocks(raw)
        if (blocks.isEmpty()) {
            return@withContext AiTranslationResult(
                ok = false,
                translatedFile = null,
                isPlaceholder = false,
                notice = tr(appLang, "ملف الترجمة فارغ أو غير صالح", "Fichier de sous-titres invalide", "Subtitle file is empty or invalid")
            )
        }

        val tl = SubtitleManager.normalizeLang(targetLang)
        val client = clientProvider()
        val translated = ArrayList<String>(blocks.size)
        var failedBatches = 0

        for (start in blocks.indices step BATCH_SIZE) {
            val end = minOf(start + BATCH_SIZE, blocks.size)
            val batch = blocks.subList(start, end)
            val joined = batch.joinToString(DELIM) { it.text.replace("\n", " | ") }
            val resultTexts = translateBatchHttp(client, joined, tl, batch.size)
            if (resultTexts != null && resultTexts.size == batch.size) {
                for (t in resultTexts) {
                    translated.add(t.replace(Regex("""\s*\|\s*"""), "\n").trim())
                }
            } else {
                // Retry line-by-line within small batch if delimiter got shifted
                val perLine = ArrayList<String>(batch.size)
                var okAny = false
                for (item in batch) {
                    val single = translateSingleHttp(client, item.text, tl)
                    if (!single.isNullOrBlank()) {
                        perLine.add(single)
                        okAny = true
                    } else {
                        perLine.add(item.text)
                    }
                }
                if (!okAny) failedBatches++
                translated.addAll(perLine)
            }
        }

        if (failedBatches > 0 && translated.indices.all { translated[it] == blocks[it].text }) {
            return@withContext AiTranslationResult(
                ok = false,
                translatedFile = null,
                isPlaceholder = false,
                notice = tr(appLang, "تعذر الاتصال بخدمة الترجمة التلقائية", "Impossible de contacter le service de traduction", "Unable to reach auto-translate service")
            )
        }

        val srtOut = SrtBlockCodec.buildSrt(blocks, translated)
        destFile.parentFile?.mkdirs()
        destFile.writeText(srtOut, Charsets.UTF_8)

        val notice = if (failedBatches == 0) {
            tr(
                appLang,
                "تمت الترجمة التلقائية وحفظ الملف (${blocks.size} سطر) ✓",
                "Traduction auto terminée (${blocks.size} lignes) ✓",
                "Auto-translated & saved (${blocks.size} lines) ✓"
            )
        } else {
            tr(
                appLang,
                "تمت الترجمة جزئياً (${blocks.size} سطر، تعذرت $failedBatches دفعة)",
                "Traduction partielle (${blocks.size} lignes)",
                "Partially translated (${blocks.size} lines)"
            )
        }
        AiTranslationResult(ok = true, translatedFile = destFile, isPlaceholder = false, notice = notice)
    }

    private fun translateBatchHttp(client: OkHttpClient, joinedText: String, targetLang: String, expectedCount: Int): List<String>? {
        return try {
            val encoded = URLEncoder.encode(joinedText, "UTF-8")
            val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t&q=$encoded"
            val req = Request.Builder().url(url).header("User-Agent", SubtitleManager.DEFAULT_UA).build()
            val body = client.newCall(req).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else {
                    Log.w(TAG, "Free batch translate HTTP ${r.code}")
                    null
                }
            } ?: return null
            val full = parseGtxTranslation(body)
            val parts = full.split(DELIM_SPLIT).map { it.trim() }
            if (parts.size == expectedCount) parts else null
        } catch (t: Throwable) {
            Log.w(TAG, "Free batch translate error: ${t.javaClass.simpleName}")
            null
        }
    }

    private fun translateSingleHttp(client: OkHttpClient, text: String, targetLang: String): String? {
        return try {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t&q=$encoded"
            val req = Request.Builder().url(url).header("User-Agent", SubtitleManager.DEFAULT_UA).build()
            val body = client.newCall(req).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else null
            } ?: return null
            parseGtxTranslation(body).trim().takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseGtxTranslation(jsonBody: String): String {
        val root = JSONArray(jsonBody)
        val segs = root.optJSONArray(0) ?: return ""
        val sb = StringBuilder()
        for (i in 0 until segs.length()) {
            val seg = segs.optJSONArray(i) ?: continue
            sb.append(seg.optString(0, ""))
        }
        return sb.toString()
    }

    private fun tr(appLang: String, ar: String, fr: String, en: String): String = when (appLang) {
        "fr" -> fr
        "en" -> en
        else -> ar
    }
}

/**
 * Optional Gemini Free Tier subtitle translator using the user's own API key from Settings.
 * Strictly preserves SRT block numbering and timestamps; falls back to free batch translator if needed.
 */
class GeminiSubtitleTranslator(
    private val apiKey: String,
    private val clientProvider: () -> OkHttpClient
) : AiSubtitleTranslator {
    companion object {
        private const val TAG = "OEMixyGeminiTrans"
        private const val BATCH_SIZE = 28
    }

    override suspend fun translateSrt(
        sourceSrtFile: File,
        targetLang: String,
        destFile: File,
        appLang: String
    ): AiTranslationResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return@withContext AiTranslationResult(false, null, false, "Gemini API key missing")
        }
        val raw = runCatching { sourceSrtFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        val blocks = SrtBlockCodec.parseBlocks(raw)
        if (blocks.isEmpty()) {
            return@withContext AiTranslationResult(false, null, false, "Invalid subtitle file")
        }

        val langName = when (SubtitleManager.normalizeLang(targetLang)) {
            "ar" -> "natural Arabic (Modern Standard Arabic suitable for movies)"
            "fr" -> "natural French"
            else -> "natural English"
        }

        val client = clientProvider()
        val translated = ArrayList<String>(blocks.size)
        var okBatches = 0

        for (start in blocks.indices step BATCH_SIZE) {
            val end = minOf(start + BATCH_SIZE, blocks.size)
            val batch = blocks.subList(start, end)
            val inputArr = JSONArray()
            for (b in batch) inputArr.put(b.text)

            val prompt = "Translate each subtitle entry in the following JSON array into $langName. " +
                "Return ONLY a valid JSON array of strings with the exact same length (${batch.size}) and order. " +
                "Preserve line breaks inside entries. Do not add markdown fences or explanations.\n\n$inputArr"

            val reqJson = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                ))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.2)
                    put("responseMimeType", "application/json")
                })
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=${URLEncoder.encode(cleanKey, "UTF-8")}"
            val req = Request.Builder()
                .url(url)
                .post(reqJson.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val batchResult = runCatching {
                client.newCall(req).execute().use { r ->
                    val respText = r.body?.string().orEmpty()
                    if (!r.isSuccessful) {
                        Log.w(TAG, "Gemini HTTP ${r.code}: ${respText.take(200)}")
                        return@use null
                    }
                    val text = JSONObject(respText)
                        .optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")
                        ?.optJSONObject(0)?.optString("text", "")?.trim().orEmpty()
                    val cleaned = text.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                    val arr = JSONArray(cleaned)
                    if (arr.length() != batch.size) return@use null
                    List(arr.length()) { i -> arr.optString(i, batch[i].text) }
                }
            }.getOrNull()

            if (batchResult != null) {
                okBatches++
                translated.addAll(batchResult)
            } else {
                // Abort Gemini if first batch fails (e.g., invalid key/quota) so caller falls back cleanly
                if (okBatches == 0) {
                    return@withContext AiTranslationResult(false, null, false, "Gemini failed")
                }
                translated.addAll(batch.map { it.text })
            }
        }

        val srtOut = SrtBlockCodec.buildSrt(blocks, translated)
        destFile.parentFile?.mkdirs()
        destFile.writeText(srtOut, Charsets.UTF_8)
        val okMsg = when (appLang) {
            "fr" -> "Traduit avec Gemini AI (${blocks.size} lignes) ✓"
            "en" -> "Translated with Gemini AI (${blocks.size} lines) ✓"
            else -> "تمت الترجمة بواسطة Gemini AI (${blocks.size} سطر) ✓"
        }
        AiTranslationResult(ok = true, translatedFile = destFile, isPlaceholder = false, notice = okMsg)
    }
}

object SubtitleManager {
    private const val TAG = "OEMixySubtitles"
    private const val PREFS_SUBS = "oemixy_subtitle_prefs"
    private const val KEY_STYLE_JSON = "subtitle_style_json"
    private const val KEY_LEGACY_PROVIDERS_JSON = "subtitle_providers_json"
    private const val SECURE_KEY_PROVIDERS_JSON = "subtitle_providers_v2"
    internal const val DEFAULT_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val sharedClient: OkHttpClient by lazy {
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
        OkHttpClient.Builder()
            .cookieJar(jar)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val defaultFreeTranslator = BatchFreeSubtitleTranslator { sharedClient }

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
        val secureRaw = SecureCredentialStore.getSecret(context, SECURE_KEY_PROVIDERS_JSON)
        if (!secureRaw.isNullOrBlank()) {
            return SubtitleProvidersConfig.fromJson(secureRaw)
        }
        // One-time migration from legacy plaintext SharedPreferences -> Android Keystore
        val prefs = context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE)
        val legacyRaw = prefs.getString(KEY_LEGACY_PROVIDERS_JSON, null)
        if (!legacyRaw.isNullOrBlank()) {
            val migrated = SubtitleProvidersConfig.fromJson(legacyRaw)
            if (SecureCredentialStore.putSecret(context, SECURE_KEY_PROVIDERS_JSON, migrated.toJson().toString())) {
                prefs.edit().remove(KEY_LEGACY_PROVIDERS_JSON).apply()
            }
            return migrated
        }
        return SubtitleProvidersConfig()
    }

    fun saveProvidersConfig(context: Context, config: SubtitleProvidersConfig) {
        val ok = SecureCredentialStore.putSecret(context, SECURE_KEY_PROVIDERS_JSON, config.toJson().toString())
        if (ok) {
            context.getSharedPreferences(PREFS_SUBS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LEGACY_PROVIDERS_JSON)
                .apply()
        } else {
            Log.e(TAG, "Refused to persist credentials in plaintext because Keystore encryption failed.")
        }
    }

    /**
     * Auto-translate any local SRT/VTT file to Arabic (or targetLang) and save as *_ar.srt.
     * Uses user-entered Gemini API key first when present; falls back cleanly to free batch translator.
     */
    suspend fun autoTranslateToArabic(
        context: Context,
        sourceSrtFile: File,
        appLang: String = "ar",
        targetLang: String = "ar"
    ): AiTranslationResult {
        val subDir = File(context.cacheDir, "subtitles").apply { mkdirs() }
        val cleanTag = normalizeLang(targetLang)
        val baseName = sourceSrtFile.nameWithoutExtension.replace(Regex("_[a-z]{2}$"), "")
        val destFile = File(subDir, "${baseName}_$cleanTag.srt")
        val creds = getProvidersConfig(context)
        val geminiKey = creds.ai.apiKey.trim()

        if (creds.ai.enabled && geminiKey.isNotBlank()) {
            val gemRes = GeminiSubtitleTranslator(geminiKey) { sharedClient }
                .translateSrt(sourceSrtFile, cleanTag, destFile, appLang)
            if (gemRes.ok) return gemRes
            Log.w(TAG, "Gemini translation failed; falling back to free batch engine.")
        }
        return defaultFreeTranslator.translateSrt(sourceSrtFile, cleanTag, destFile, appLang)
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
        val rawBytes = runCatching { file.readBytes() }.getOrNull() ?: return emptyList()
        val raw = decodeSubtitleText(rawBytes)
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
        val client = sharedClient
        val subCacheDir = File(context.cacheDir, "subtitles").apply { mkdirs() }
        val imdbPair = resolveImdbId(client, cleanName, preferSeries = qInfo.episode != null)
        val isSeries = (imdbPair?.second == "series") || qInfo.episode != null

        val notes = java.util.Collections.synchronizedList(mutableListOf<String>())
        val results = mutableListOf<SubtitleCandidate>()

        coroutineScope {
            val jobs = listOf(
                async {
                    if (creds.subdl.enabled) {
                        searchSubDl(
                            client, cleanName, imdbPair?.first.orEmpty(), isSeries,
                            qInfo.season, qInfo.episode, normTarget, appLang, creds.subdl, notes
                        )
                    } else emptyList()
                },
                async {
                    if (creds.opensubtitlesCom.enabled) {
                        searchOpenSubtitlesCom(
                            client, cleanName, imdbPair, qInfo.season, qInfo.episode,
                            normTarget, appLang, creds.opensubtitlesCom, subCacheDir, notes
                        )
                    } else emptyList()
                },
                async {
                    if (creds.opensubtitlesOrg.enabled) {
                        searchOpenSubtitlesOrg(
                            client, cleanName, imdbPair, qInfo.season, qInfo.episode,
                            normTarget, appLang, creds.opensubtitlesOrg, notes
                        )
                    } else emptyList()
                },
                async {
                    if (creds.subsource.enabled) {
                        searchSubsource(
                            client, cleanName, qInfo.season, qInfo.episode,
                            normTarget, appLang, creds.subsource, notes
                        )
                    } else emptyList()
                },
                async {
                    if (creds.subscene.enabled) {
                        searchSubscene(
                            client, cleanName, normTarget, appLang, creds.subscene, notes
                        )
                    } else emptyList()
                },
                async {
                    if (creds.addic7ed.enabled) {
                        searchAddic7ed(
                            client, cleanName, qInfo.season, qInfo.episode,
                            normTarget, appLang, creds.addic7ed, notes
                        )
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
                        "subdl" -> 0
                        "opensubtitles_com" -> 1
                        "opensubtitles_org" -> 2
                        "subsource" -> 3
                        "subscene" -> 4
                        "addic7ed" -> 5
                        else -> 6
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

        val client = sharedClient
        val (actualDlUrl, refererHeader) = when (candidate.provider) {
            "subscene" -> {
                val dl = if (!candidate.remoteUrl.contains("/download")) {
                    extractSubsceneDownloadUrl(client, candidate.remoteUrl) ?: candidate.remoteUrl
                } else candidate.remoteUrl
                dl to "https://sub-scene.com/"
            }
            "addic7ed" -> candidate.remoteUrl to "https://www.addic7ed.com/"
            "subsource" -> candidate.remoteUrl to "https://subsource.net/"
            "subdl" -> candidate.remoteUrl to "https://subdl.com/"
            "opensubtitles_org" -> candidate.remoteUrl to "https://www.opensubtitles.org/"
            else -> candidate.remoteUrl to candidate.remoteUrl
        }

        val req = Request.Builder()
            .url(actualDlUrl)
            .header("User-Agent", DEFAULT_UA)
            .header("Referer", refererHeader)
            .build()

        val bytes = runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.d(TAG, "Download failed [${candidate.provider}] HTTP ${resp.code}")
                    null
                } else resp.body?.bytes()
            }
        }.getOrNull() ?: return@withContext null

        if (extractSrtFromBytes(bytes, destFile, candidate.langCode)) {
            candidate.localUri = Uri.fromFile(destFile)
            return@withContext candidate.localUri
        }
        null
    }

    private fun extractSrtFromBytes(bytes: ByteArray, destFile: File, preferredLang: String = "ar"): Boolean {
        if (bytes.size < 12) return false
        return runCatching {
            // 1. ZIP archive: pick the best matching .srt/.vtt/.ass file
            if (bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
                var bestName = ""
                var bestBytes: ByteArray? = null
                var bestScore = -1
                ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val nm = entry.name.lowercase()
                        if (!entry.isDirectory && (nm.endsWith(".srt") || nm.endsWith(".vtt") || nm.endsWith(".ass"))) {
                            val raw = zis.readBytes()
                            var score = raw.size / 1024
                            if (nm.endsWith(".srt")) score += 500
                            if (nm.endsWith(".vtt")) score += 250
                            if (nm.contains(preferredLang) || (preferredLang == "ar" && nm.contains("arab"))) score += 1000
                            if (score > bestScore && raw.size > 40) {
                                bestScore = score
                                bestName = nm
                                bestBytes = raw
                            }
                        }
                        entry = zis.nextEntry
                    }
                }
                val chosen = bestBytes ?: return@runCatching false
                val text = decodeSubtitleText(chosen)
                if (text.isNotBlank()) {
                    Log.d(TAG, "Extracted subtitle from ZIP: $bestName (${chosen.size}B)")
                    destFile.writeText(text, Charsets.UTF_8)
                    return@runCatching true
                }
                return@runCatching false
            }

            // 2. GZIP stream
            if (bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
                val raw = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
                val text = decodeSubtitleText(raw)
                if (text.isNotBlank()) {
                    destFile.writeText(text, Charsets.UTF_8)
                    return@runCatching true
                }
                return@runCatching false
            }

            // 3. Plain SRT/VTT (skip HTML error pages)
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

    /**
     * Detects BOM (UTF-8 / UTF-16LE / UTF-16BE), tries strict UTF-8 decoding,
     * and otherwise compares Windows-1256 vs ISO-8859-1 using Arabic character ratio.
     */
    internal fun decodeSubtitleText(raw: ByteArray): String {
        if (raw.isEmpty()) return ""
        // 1. Check BOM headers
        if (raw.size >= 3 &&
            raw[0] == 0xEF.toByte() && raw[1] == 0xBB.toByte() && raw[2] == 0xBF.toByte()
        ) {
            return String(raw, 3, raw.size - 3, Charsets.UTF_8)
        }
        if (raw.size >= 2 && raw[0] == 0xFF.toByte() && raw[1] == 0xFE.toByte()) {
            return String(raw, 2, raw.size - 2, Charsets.UTF_16LE)
        }
        if (raw.size >= 2 && raw[0] == 0xFE.toByte() && raw[1] == 0xFF.toByte()) {
            return String(raw, 2, raw.size - 2, Charsets.UTF_16BE)
        }

        // 2. Strict UTF-8 check
        val strictUtf8 = runCatching {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(raw)).toString()
        }.getOrNull()
        if (strictUtf8 != null) {
            return strictUtf8.removePrefix("\uFEFF")
        }

        // 3. Fallback: score Windows-1256 vs ISO-8859-1 by Arabic character density & control chars
        val win1256 = runCatching { String(raw, Charset.forName("windows-1256")) }.getOrDefault("")
        val latin1 = runCatching { String(raw, Charsets.ISO_8859_1) }.getOrDefault("")
        val arabicChars = win1256.count { it in '\u0600'..'\u06FF' }
        val win1256Ctrl = win1256.count { it == '\uFFFD' || (it.code in 0x80..0x9F) }
        val latinHighJunk = latin1.count { it.code in 0xC0..0xFF }

        return if (arabicChars > 10 && arabicChars * 2 >= latinHighJunk && win1256Ctrl < 10) {
            win1256.removePrefix("\uFEFF")
        } else if (win1256.count { it == '\uFFFD' } < latin1.count { it == '\uFFFD' }) {
            win1256.removePrefix("\uFEFF")
        } else {
            latin1.removePrefix("\uFEFF")
        }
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

    private fun searchSubDl(
        client: OkHttpClient,
        cleanName: String,
        imdbId: String,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        targetLang: String,
        appLang: String,
        cred: ProviderCredential,
        notes: MutableList<String>
    ): List<SubtitleCandidate> {
        if (cred.apiKey.isBlank()) {
            notes.add("SubDL: يتطلب إدخال API Key في الإعدادات")
            return emptyList()
        }
        val out = mutableListOf<SubtitleCandidate>()
        runCatching {
            val q = URLEncoder.encode(cleanName, "UTF-8")
            val apiKey = URLEncoder.encode(cred.apiKey.trim(), "UTF-8")
            val queryParam = if (imdbId.startsWith("tt")) "imdb_id=$imdbId" else "film_name=$q"
            val typeParam = if (isSeries) "&type=tv" else "&type=movie"
            val epParams = buildString {
                if (season != null) append("&season_number=$season")
                if (episode != null) append("&episode_number=$episode")
            }
            val langUpper = targetLang.uppercase()
            val url = "https://api.subdl.com/api/v1/subtitles?api_key=$apiKey&$queryParam$typeParam$epParams&languages=$langUpper&subs_per_page=15"
            val req = Request.Builder().url(url).header("User-Agent", DEFAULT_UA).build()
            val (code, body) = client.newCall(req).execute().use { r ->
                r.code to r.body?.string().orEmpty()
            }
            Log.d(TAG, "SubDL HTTP $code | body=${body.take(300)}")

            if (code !in 200..299 || body.isBlank()) {
                notes.add("SubDL: HTTP $code")
                return@runCatching
            }
            val rootJson = JSONObject(body)
            if (!rootJson.optBoolean("status", true)) {
                val msg = rootJson.optString("error", rootJson.optString("message", "")).ifBlank { "تحقق من API Key" }
                notes.add("SubDL: $msg")
                return@runCatching
            }
            val arr = rootJson.optJSONArray("subtitles") ?: JSONArray()
            for (i in 0 until arr.length()) {
                if (out.size >= 12) break
                val obj = arr.optJSONObject(i) ?: continue
                val lang = normalizeLang(obj.optString("lang", obj.optString("language", targetLang)))
                if (lang != targetLang) continue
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
            if (out.isEmpty()) notes.add("SubDL: لا توجد نتائج لـ $langUpper")
        }.onFailure { err ->
            Log.w(TAG, "SubDL error: ${err.javaClass.simpleName}")
            notes.add("SubDL: تعذر الاتصال")
        }
        return out
    }

    private fun searchOpenSubtitlesCom(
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
        // Attempt web session login if username/password provided (no API key used)
        if (cred.username.isNotBlank() && cred.password.isNotBlank()) {
            runCatching {
                val form = FormBody.Builder()
                    .add("user[email]", cred.username.trim())
                    .add("user[password]", cred.password)
                    .build()
                val req = Request.Builder()
                    .url("https://www.opensubtitles.com/en/users/sign_in")
                    .post(form)
                    .header("User-Agent", DEFAULT_UA)
                    .header("Referer", "https://www.opensubtitles.com/en/users/sign_in")
                    .build()
                client.newCall(req).execute().use { r ->
                    Log.d(TAG, "OpenSubtitles.com web login HTTP ${r.code}")
                }
            }
        }
        // Public Stremio v3 bridge works reliably without requiring an API key
        if (imdbPair != null) {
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
                    if (added >= 10) break
                    val obj = arr.optJSONObject(i) ?: continue
                    val l = obj.optString("lang", "").lowercase()
                    if (l in targetIso3) {
                        val dlUrl = obj.optString("url", "").trim()
                        if (dlUrl.startsWith("http")) {
                            val rawTitle = obj.optString("SubFileName", obj.optString("id", "")).trim()
                            val rel = if (rawTitle.length > 3 && !rawTitle.all { it.isDigit() }) rawTitle else "$cleanName #${added + 1}"
                            out.add(
                                SubtitleCandidate(
                                    id = "os_com_${imdbId}_${targetLang}_$added",
                                    provider = "opensubtitles_com",
                                    providerDisplay = "OpenSubtitles.com",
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
                // Keep English fallback cached silently if targetLang has 0 hits (handy for Auto-Translate → AR!)
                if (added == 0 && targetLang != "en") {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val l = obj.optString("lang", "").lowercase()
                        if (l == "eng" || l == "en") {
                            val dlUrl = obj.optString("url", "").trim()
                            if (dlUrl.startsWith("http")) {
                                val localFile = File(subCacheDir, "sub_oscom_${imdbId}_en.srt")
                                out.add(
                                    SubtitleCandidate(
                                        id = "os_com_${imdbId}_en_fb",
                                        provider = "opensubtitles_com",
                                        providerDisplay = "OpenSubtitles.com",
                                        langCode = "en",
                                        label = "$cleanName • ${shortLangName("en", appLang)}",
                                        remoteUrl = dlUrl,
                                        localUri = if (localFile.exists() && localFile.length() > 25) Uri.fromFile(localFile) else null,
                                        releaseName = "$cleanName (EN)",
                                        langDisplay = shortLangName("en", appLang)
                                    )
                                )
                                break
                            }
                        }
                    }
                }
            }
        }
        if (out.none { it.langCode == targetLang }) {
            notes.add("OpenSubtitles.com: لا توجد نتائج لـ ${targetLang.uppercase()}")
        }
        return out
    }

    private fun searchOpenSubtitlesOrg(
        client: OkHttpClient,
        cleanName: String,
        imdbPair: Pair<String, String>?,
        season: Int?,
        episode: Int?,
        targetLang: String,
        appLang: String,
        cred: ProviderCredential,
        notes: MutableList<String>
    ): List<SubtitleCandidate> {
        if (cred.username.isBlank() || cred.password.isBlank()) {
            notes.add("OpenSubtitles.org: يتطلب اسم المستخدم وكلمة المرور")
            return emptyList()
        }
        val out = mutableListOf<SubtitleCandidate>()
        runCatching {
            val userEsc = escapeXml(cred.username.trim())
            val passEsc = escapeXml(cred.password)
            val loginXml = """<?xml version="1.0"?><methodCall><methodName>LogIn</methodName><params><param><value><string>$userEsc</string></value></param><param><value><string>$passEsc</string></value></param><param><value><string>en</string></value></param><param><value><string>OEMixyTV v11</string></value></param></params></methodCall>"""
            val lReq = Request.Builder()
                .url("https://api.opensubtitles.org/xml-rpc")
                .post(loginXml.toRequestBody("text/xml".toMediaType()))
                .header("User-Agent", "OEMixyTV v11")
                .build()
            val lBody = client.newCall(lReq).execute().use { r ->
                val b = r.body?.string().orEmpty()
                Log.d(TAG, "OpenSubtitles.org LogIn HTTP ${r.code}")
                if (r.isSuccessful) b else ""
            }
            val token = Regex("""<name>token</name>\s*<value>\s*<string>([^<]+)</string>""", RegexOption.IGNORE_CASE)
                .find(lBody)?.groupValues?.getOrNull(1).orEmpty()
            if (token.isBlank()) {
                notes.add("OpenSubtitles.org: فشل تسجيل الدخول")
                return@runCatching
            }

            val iso3 = when (targetLang) {
                "ar" -> "ara"
                "fr" -> "fre"
                else -> "eng"
            }
            val searchStruct = buildString {
                append("<struct>")
                append("<member><name>sublanguageid</name><value><string>$iso3</string></value></member>")
                if (imdbPair != null) {
                    val num = imdbPair.first.removePrefix("tt").trimStart('0').ifBlank { imdbPair.first.removePrefix("tt") }
                    append("<member><name>imdbid</name><value><string>$num</string></value></member>")
                } else {
                    append("<member><name>query</name><value><string>${escapeXml(cleanName)}</string></value></member>")
                }
                if (season != null) append("<member><name>season</name><value><string>$season</string></value></member>")
                if (episode != null) append("<member><name>episode</name><value><string>$episode</string></value></member>")
                append("</struct>")
            }
            val sXml = """<?xml version="1.0"?><methodCall><methodName>SearchSubtitles</methodName><params><param><value><string>${escapeXml(token)}</string></value></param><param><value><array><data><value>$searchStruct</value></data></array></value></param></params></methodCall>"""
            val sReq = Request.Builder()
                .url("https://api.opensubtitles.org/xml-rpc")
                .post(sXml.toRequestBody("text/xml".toMediaType()))
                .header("User-Agent", "OEMixyTV v11")
                .build()
            val sBody = client.newCall(sReq).execute().use { r -> if (r.isSuccessful) r.body?.string().orEmpty() else "" }
            val structMatches = Regex("<struct>([\\s\\S]*?)</struct>").findAll(sBody)
            var idx = 0
            for (sm in structMatches) {
                if (out.size >= 10) break
                val block = sm.groupValues[1]
                val dl = xmlMember(block, "SubDownloadLink")
                if (!dl.startsWith("http")) continue
                val rel = xmlMember(block, "MovieReleaseName").ifBlank { xmlMember(block, "SubFileName") }.ifBlank { cleanName }
                out.add(
                    SubtitleCandidate(
                        id = "os_org_${targetLang}_${idx++}_${dl.hashCode()}",
                        provider = "opensubtitles_org",
                        providerDisplay = "OpenSubtitles.org",
                        langCode = targetLang,
                        label = "$rel • ${shortLangName(targetLang, appLang)}",
                        remoteUrl = dl,
                        releaseName = rel,
                        langDisplay = shortLangName(targetLang, appLang)
                    )
                )
            }
            if (out.isEmpty()) notes.add("OpenSubtitles.org: لا توجد نتائج مطابقة")
        }.onFailure { err ->
            Log.w(TAG, "OpenSubtitles.org error: ${err.javaClass.simpleName}")
            notes.add("OpenSubtitles.org: تعذر الاتصال")
        }
        return out
    }

    private fun searchSubsource(
        client: OkHttpClient,
        cleanName: String,
        season: Int?,
        episode: Int?,
        targetLang: String,
        appLang: String,
        cred: ProviderCredential,
        notes: MutableList<String>
    ): List<SubtitleCandidate> {
        val out = mutableListOf<SubtitleCandidate>()
        runCatching {
            // Optional login session
            if (cred.username.isNotBlank() && cred.password.isNotBlank()) {
                val loginJson = JSONObject().apply {
                    put("email", cred.username.trim())
                    put("password", cred.password)
                }.toString().toRequestBody("application/json".toMediaType())
                val lReq = Request.Builder()
                    .url("https://api.subsource.net/api/v1/user/login")
                    .post(loginJson)
                    .header("User-Agent", DEFAULT_UA)
                    .header("Origin", "https://subsource.net")
                    .header("Referer", "https://subsource.net/")
                    .build()
                client.newCall(lReq).execute().use { r ->
                    Log.d(TAG, "Subsource login HTTP ${r.code}")
                }
            }

            val q = URLEncoder.encode(cleanName, "UTF-8")
            val searchReq = Request.Builder()
                .url("https://api.subsource.net/api/v1/movies/search?searchType=text&q=$q")
                .header("User-Agent", DEFAULT_UA)
                .header("Referer", "https://subsource.net/")
                .build()
            val (sCode, sBody) = client.newCall(searchReq).execute().use { r ->
                r.code to r.body?.string().orEmpty()
            }
            if (sCode !in 200..299 || sBody.isBlank()) {
                notes.add("Subsource: HTTP $sCode")
                return@runCatching
            }
            val dataArr = JSONObject(sBody).optJSONArray("data") ?: JSONArray()
            val firstMovie = dataArr.optJSONObject(0) ?: run {
                notes.add("Subsource: لا توجد نتائج")
                return@runCatching
            }
            val movieId = firstMovie.optString("movieId", firstMovie.optString("id", ""))
            if (movieId.isBlank()) return@runCatching
            val langWord = when (targetLang) {
                "ar" -> "arabic"
                "fr" -> "french"
                else -> "english"
            }
            val subUrl = buildString {
                append("https://api.subsource.net/api/v1/subtitles?movieId=${URLEncoder.encode(movieId, "UTF-8")}&language=$langWord")
                if (season != null) append("&season=$season")
                if (episode != null) append("&episode=$episode")
            }
            val subReq = Request.Builder()
                .url(subUrl)
                .header("User-Agent", DEFAULT_UA)
                .header("Referer", "https://subsource.net/")
                .build()
            val (subCode, subBody) = client.newCall(subReq).execute().use { r ->
                r.code to r.body?.string().orEmpty()
            }
            if (subCode !in 200..299 || subBody.isBlank()) {
                notes.add("Subsource: HTTP $subCode")
                return@runCatching
            }
            val subs = JSONObject(subBody).optJSONArray("data") ?: JSONArray()
            for (i in 0 until subs.length()) {
                if (out.size >= 8) break
                val item = subs.optJSONObject(i) ?: continue
                val sid = item.optString("subtitleId", item.optString("id", ""))
                val dlUrl = item.optString("downloadUrl", "").ifBlank {
                    if (sid.isNotBlank()) "https://api.subsource.net/api/v1/subtitles/$sid/download" else ""
                }
                if (dlUrl.isBlank()) continue
                val rel = item.optString("releaseInfo", item.optString("name", "")).trim().ifBlank { cleanName }
                out.add(
                    SubtitleCandidate(
                        id = "subsource_${targetLang}_$sid",
                        provider = "subsource",
                        providerDisplay = "Subsource",
                        langCode = targetLang,
                        label = "$rel • ${shortLangName(targetLang, appLang)}",
                        remoteUrl = dlUrl,
                        releaseName = rel,
                        langDisplay = shortLangName(targetLang, appLang)
                    )
                )
            }
        }.onFailure { err ->
            Log.w(TAG, "Subsource error: ${err.javaClass.simpleName}")
            notes.add("Subsource: تعذر الاتصال (قد يتطلب تحدي حماية)")
        }
        return out
    }

    private fun searchSubscene(
        client: OkHttpClient,
        cleanName: String,
        targetLang: String,
        appLang: String,
        cred: ProviderCredential,
        notes: MutableList<String>
    ): List<SubtitleCandidate> {
        val out = mutableListOf<SubtitleCandidate>()
        runCatching {
            if (cred.username.isNotBlank() && cred.password.isNotBlank()) {
                val form = FormBody.Builder()
                    .add("username", cred.username.trim())
                    .add("password", cred.password)
                    .build()
                val lReq = Request.Builder()
                    .url("https://sub-scene.com/login")
                    .post(form)
                    .header("User-Agent", DEFAULT_UA)
                    .header("Referer", "https://sub-scene.com/")
                    .build()
                client.newCall(lReq).execute().use { r -> Log.d(TAG, "Subscene login HTTP ${r.code}") }
            }

            val q = URLEncoder.encode(cleanName, "UTF-8")
            val searchReq = Request.Builder()
                .url("https://sub-scene.com/search?query=$q")
                .header("User-Agent", DEFAULT_UA)
                .header("Referer", "https://sub-scene.com/")
                .build()
            val html = client.newCall(searchReq).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else {
                    notes.add("Subscene: HTTP ${r.code}")
                    null
                }
            } ?: return@runCatching

            val movieHref = Regex("""href=["'](/subscene/\d+|/subtitles/[^"'?#]+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1) ?: return@runCatching
            val pageUrl = if (movieHref.startsWith("http")) movieHref else "https://sub-scene.com$movieHref"
            val pageReq = Request.Builder()
                .url(pageUrl)
                .header("User-Agent", DEFAULT_UA)
                .header("Referer", "https://sub-scene.com/")
                .build()
            val listHtml = client.newCall(pageReq).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                ?: return@runCatching

            val langWord = when (targetLang) {
                "ar" -> "arabic"
                "fr" -> "french"
                else -> "english"
            }
            val matches = Regex(
                """href=["'](/subtitle/\d+|/subtitles/[^"']+/$langWord/\d+)["'][^>]*>([\s\S]*?)</a>""",
                RegexOption.IGNORE_CASE
            ).findAll(listHtml).take(10)
            var idx = 0
            for (m in matches) {
                val subMatch = m.groupValues[1]
                val innerText = m.groupValues[2].replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
                if (innerText.contains("arabic", true) && targetLang != "ar") continue
                if (innerText.contains("french", true) && targetLang != "fr") continue
                val rel = innerText.replace(Regex("^(Arabic|French|English)\\s+", RegexOption.IGNORE_CASE), "")
                    .ifBlank { cleanName }
                val fullUrl = if (subMatch.startsWith("http")) subMatch else "https://sub-scene.com$subMatch"
                out.add(
                    SubtitleCandidate(
                        id = "subscene_${targetLang}_${idx++}",
                        provider = "subscene",
                        providerDisplay = "Subscene",
                        langCode = targetLang,
                        label = "$rel • ${shortLangName(targetLang, appLang)}",
                        remoteUrl = fullUrl,
                        releaseName = rel,
                        langDisplay = shortLangName(targetLang, appLang)
                    )
                )
            }
        }.onFailure { err ->
            Log.w(TAG, "Subscene error: ${err.javaClass.simpleName}")
            notes.add("Subscene: تعذر الاتصال")
        }
        return out
    }

    private fun searchAddic7ed(
        client: OkHttpClient,
        cleanName: String,
        season: Int?,
        episode: Int?,
        targetLang: String,
        appLang: String,
        cred: ProviderCredential,
        notes: MutableList<String>
    ): List<SubtitleCandidate> {
        val out = mutableListOf<SubtitleCandidate>()
        runCatching {
            if (cred.username.isNotBlank() && cred.password.isNotBlank()) {
                val form = FormBody.Builder()
                    .add("username", cred.username.trim())
                    .add("password", cred.password)
                    .add("remember", "true")
                    .add("Submit", "Log in")
                    .build()
                val lReq = Request.Builder()
                    .url("https://www.addic7ed.com/dologin.php")
                    .post(form)
                    .header("User-Agent", DEFAULT_UA)
                    .header("Referer", "https://www.addic7ed.com/login.php")
                    .build()
                client.newCall(lReq).execute().use { r -> Log.d(TAG, "Addic7ed login HTTP ${r.code}") }
            }

            val epQuery = if (season != null && episode != null) {
                "$cleanName S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"
            } else cleanName
            val q = URLEncoder.encode(epQuery, "UTF-8")
            val searchReq = Request.Builder()
                .url("https://www.addic7ed.com/search.php?search=$q&Submit=Search")
                .header("User-Agent", DEFAULT_UA)
                .header("Referer", "https://www.addic7ed.com/")
                .build()
            val html = client.newCall(searchReq).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else {
                    notes.add("Addic7ed: HTTP ${r.code}")
                    null
                }
            } ?: return@runCatching

            val langName = when (targetLang) {
                "ar" -> "Arabic"
                "fr" -> "French"
                else -> "English"
            }
            val dlMatches = Regex("""href=["'](/(?:original|updated)/\d+/\d+)["']""", RegexOption.IGNORE_CASE)
                .findAll(html).take(8)
            var idx = 0
            for (m in dlMatches) {
                val path = m.groupValues[1]
                // Narrow context check around link for target language
                val start = (m.range.first - 400).coerceAtLeast(0)
                val end = (m.range.last + 200).coerceAtMost(html.length)
                val snippet = html.substring(start, end)
                if (!snippet.contains(langName, ignoreCase = true) && snippet.contains("language", ignoreCase = true)) {
                    continue
                }
                val rel = "$epQuery #${idx + 1}"
                out.add(
                    SubtitleCandidate(
                        id = "addic7ed_${targetLang}_${idx++}",
                        provider = "addic7ed",
                        providerDisplay = "Addic7ed",
                        langCode = targetLang,
                        label = "$rel • ${shortLangName(targetLang, appLang)}",
                        remoteUrl = "https://www.addic7ed.com$path",
                        releaseName = rel,
                        langDisplay = shortLangName(targetLang, appLang)
                    )
                )
            }
            if (out.isEmpty()) notes.add("Addic7ed: لا توجد نتائج مطابقة")
        }.onFailure { err ->
            Log.w(TAG, "Addic7ed error: ${err.javaClass.simpleName}")
            notes.add("Addic7ed: تعذر الاتصال")
        }
        return out
    }

    private fun extractSubsceneDownloadUrl(client: OkHttpClient, pageUrl: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(pageUrl)
                .header("User-Agent", DEFAULT_UA)
                .header("Referer", "https://sub-scene.com/")
                .build()
            val html = client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null } ?: return null
            val dlPath = Regex("""href=["'](/subtitles/download[^"']+|/download/\d+[^"']*)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1) ?: return null
            if (dlPath.startsWith("http")) dlPath else "https://sub-scene.com$dlPath"
        }.getOrNull()
    }

    private fun escapeXml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    private fun xmlMember(structBlock: String, name: String): String {
        val m = Regex(
            """<name>${Regex.escape(name)}</name>\s*<value>\s*(?:<string>)?([^<]*)(?:</string>)?\s*</value>""",
            RegexOption.IGNORE_CASE
        ).find(structBlock)
        return m?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }
}
