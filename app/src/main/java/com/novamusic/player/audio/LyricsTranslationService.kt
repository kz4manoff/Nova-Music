package com.novamusic.player.audio

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

enum class LyricsLanguage(
    val code: String,
    val label: String,
    val isRtl: Boolean = false
) {
    EN("en", "English"),
    FR("fr", "French"),
    AR("ar", "Arabic", isRtl = true)
}

enum class LyricsDisplayMode(val label: String) {
    ORIGINAL("Original"),
    DUAL("Dual"),
    TRANSLATION_ONLY("Translated")
}

data class LyricsTranslationOutcome(
    val lines: List<String>,
    val targetLanguage: LyricsLanguage,
    val attribution: String = "Translated via MyMemory",
    val fromCache: Boolean = false
)

/**
 * Real line-preserving lyrics translation service backed by the MyMemory REST API
 * (`https://api.mymemory.translated.net/get`). No placeholder or mock translations are produced.
 * Preserves line association strictly and caches successful results per track/language/content hash.
 */
object LyricsTranslationService {

    private const val ENDPOINT = "https://api.mymemory.translated.net/get"
    private const val CACHE_DIR_NAME = "lyrics_translations"
    private const val ATTRIBUTION = "Translated via MyMemory"
    private const val MAX_BATCH_CHARS = 420
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val LINE_SEPARATOR = " ||| "

    fun isRtlLanguage(code: String?): Boolean =
        code.equals("ar", ignoreCase = true) || code.equals("he", ignoreCase = true) || code.equals("fa", ignoreCase = true)

    fun buildCacheKey(trackKey: String, targetLanguage: LyricsLanguage, originalLines: List<String>): String {
        val raw = buildString {
            append(trackKey.trim())
            append('\n')
            append(targetLanguage.code)
            append('\n')
            originalLines.forEach { line ->
                append(line)
                append('\n')
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun detectSourceLanguageHint(lines: List<String>): String {
        val sample = lines.joinToString(" ").take(400)
        val hasArabic = sample.any { it in '\u0600'..'\u06FF' }
        if (hasArabic) return "ar"
        val hasFrenchAccents = sample.any { it in "éèêëàâîïôùûçœ" }
        if (hasFrenchAccents) return "fr"
        return "en"
    }

    suspend fun translateLyrics(
        context: Context,
        trackKey: String,
        originalLines: List<String>,
        targetLanguage: LyricsLanguage
    ): Result<LyricsTranslationOutcome> = withContext(Dispatchers.IO) {
        if (originalLines.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No lyrics available to translate."))
        }

        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val cacheKey = buildCacheKey(trackKey, targetLanguage, originalLines)
        val cacheFile = File(cacheDir, "$cacheKey.json")

        readCachedTranslation(cacheFile, originalLines.size, targetLanguage)?.let { cached ->
            return@withContext Result.success(cached)
        }

        val sourceHint = detectSourceLanguageHint(originalLines)
        if (sourceHint == targetLanguage.code) {
            // Try translating via opposite common source language when text is already in detected hint
            return@withContext translateWithPair(
                cacheFile = cacheFile,
                originalLines = originalLines,
                sourceLang = "autodetect",
                targetLanguage = targetLanguage
            )
        }

        translateWithPair(
            cacheFile = cacheFile,
            originalLines = originalLines,
            sourceLang = sourceHint,
            targetLanguage = targetLanguage
        )
    }

    private fun translateWithPair(
        cacheFile: File,
        originalLines: List<String>,
        sourceLang: String,
        targetLanguage: LyricsLanguage
    ): Result<LyricsTranslationOutcome> {
        return runCatching {
            val translatedLines = MutableList(originalLines.size) { "" }
            val batches = buildBatches(originalLines)

            for (batch in batches) {
                val joined = batch.joinToString(LINE_SEPARATOR) { it.second }
                val encodedQuery = URLEncoder.encode(joined, Charsets.UTF_8.name())
                val langPair = URLEncoder.encode("$sourceLang|${targetLanguage.code}", Charsets.UTF_8.name())
                val url = URL("$ENDPOINT?q=$encodedQuery&langpair=$langPair")
                val responseText = executeGet(url)
                val parsed = parseMyMemoryResponse(responseText)
                val splitLines = parsed.split(Regex("""\s*\|\|\|\s*"""))

                if (splitLines.size == batch.size) {
                    batch.forEachIndexed { localIdx, (originalIdx, originalText) ->
                        translatedLines[originalIdx] = splitLines[localIdx].trim().ifBlank { originalText }
                    }
                } else {
                    // Fallback per-line translation to guarantee strict 1-to-1 line alignment
                    for ((originalIdx, originalText) in batch) {
                        val trimmed = originalText.trim()
                        if (trimmed.isEmpty()) {
                            translatedLines[originalIdx] = ""
                        } else {
                            val lineQuery = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
                            val lineUrl = URL("$ENDPOINT?q=$lineQuery&langpair=$langPair")
                            val lineResp = executeGet(lineUrl)
                            translatedLines[originalIdx] = parseMyMemoryResponse(lineResp).ifBlank { originalText }
                        }
                    }
                }
            }

            writeCachedTranslation(cacheFile, targetLanguage, translatedLines)
            LyricsTranslationOutcome(
                lines = translatedLines,
                targetLanguage = targetLanguage,
                attribution = ATTRIBUTION,
                fromCache = false
            )
        }
    }

    internal fun buildBatches(lines: List<String>, maxChars: Int = MAX_BATCH_CHARS): List<List<Pair<Int, String>>> {
        val result = mutableListOf<List<Pair<Int, String>>>()
        var current = mutableListOf<Pair<Int, String>>()
        var currentChars = 0

        lines.forEachIndexed { idx, line ->
            val sanitized = line.replace("|||", "/").trim()
            val projected = if (current.isEmpty()) sanitized.length else currentChars + LINE_SEPARATOR.length + sanitized.length
            if (current.isNotEmpty() && projected > maxChars) {
                result.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(idx to sanitized)
            currentChars = if (current.size == 1) sanitized.length else currentChars + LINE_SEPARATOR.length + sanitized.length
        }
        if (current.isNotEmpty()) result.add(current)
        return result
    }

    internal fun parseMyMemoryResponse(rawJson: String): String {
        val root = JSONObject(rawJson)
        val status = root.optInt("responseStatus", 200)
        val responseData = root.optJSONObject("responseData")
        val translatedText = responseData?.optString("translatedText", "").orEmpty().trim()
        if (status !in 200..299) {
            val detail = root.optString("responseDetails", "").ifBlank { "Translation service error ($status)." }
            throw IllegalStateException(detail)
        }
        if (translatedText.isBlank()) {
            throw IllegalStateException("Translation service returned empty text.")
        }
        return decodeHtmlEntities(translatedText)
    }

    internal fun decodeHtmlEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }

    private fun executeGet(url: URL): String {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "NOVA-MUSIC-Android")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Translation request failed (HTTP $code).")
            }
            body
        } finally {
            conn.disconnect()
        }
    }

    internal fun readCachedTranslation(
        cacheFile: File,
        expectedLineCount: Int,
        targetLanguage: LyricsLanguage
    ): LyricsTranslationOutcome? {
        if (!cacheFile.exists() || !cacheFile.canRead()) return null
        return runCatching {
            val json = JSONObject(cacheFile.readText(Charsets.UTF_8))
            if (json.optString("targetLang") != targetLanguage.code) return null
            val arr = json.optJSONArray("lines") ?: return null
            if (arr.length() != expectedLineCount) return null
            val lines = List(arr.length()) { i -> arr.optString(i, "") }
            LyricsTranslationOutcome(
                lines = lines,
                targetLanguage = targetLanguage,
                attribution = json.optString("attribution", ATTRIBUTION),
                fromCache = true
            )
        }.getOrNull()
    }

    internal fun writeCachedTranslation(
        cacheFile: File,
        targetLanguage: LyricsLanguage,
        lines: List<String>
    ) {
        runCatching {
            val arr = JSONArray()
            lines.forEach { arr.put(it) }
            val json = JSONObject()
                .put("targetLang", targetLanguage.code)
                .put("attribution", ATTRIBUTION)
                .put("cachedAtMs", System.currentTimeMillis())
                .put("lines", arr)
            cacheFile.writeText(json.toString(), Charsets.UTF_8)
        }
    }
}
