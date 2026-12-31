package com.novamusic.player.audio

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Stores and validates optional per-track cinematic video artwork URLs.
 *
 * Security & policy rules:
 * - Only legitimate direct `https://` or `content://` video URLs are accepted.
 * - No hardcoded demo videos.
 * - Never accepts or derives streams from YouTube metadata/watch/embed URLs.
 */
object VideoArtworkStore {

    private const val PREFS_NAME = "nova_video_artwork"
    private const val KEY_MAP_JSON = "track_video_urls"

    private val _version = MutableStateFlow(0)
    /** Increments whenever any track's associated video URL changes so UI updates immediately. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private val BLOCKED_HOST_TOKENS = listOf(
        "youtube.com",
        "youtu.be",
        "youtube-nocookie.com",
        "googlevideo.com",
        "music.youtube.com"
    )

    private val ALLOWED_EXTENSIONS = setOf("mp4", "m4v", "webm", "mov", "m3u8")

    fun buildTrackKey(songId: Long, externalId: String?): String =
        "${songId}_${externalId.orEmpty()}"

    fun validateUrlError(rawUrl: String?): String? {
        val candidate = rawUrl?.trim().orEmpty()
        if (candidate.isEmpty()) return "Enter a direct https:// video URL or pick a local video file."
        if (candidate.startsWith("content://", ignoreCase = true)) {
            return null
        }
        if (!candidate.startsWith("https://", ignoreCase = true)) {
            return "Only secure https:// video URLs or picked local video files are supported."
        }
        val afterScheme = candidate.substringAfter("://")
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
        if (host.isBlank()) {
            return "That URL is missing a valid host name."
        }
        if (BLOCKED_HOST_TOKENS.any { token -> host == token || host.endsWith(".$token") }) {
            return "YouTube links cannot be used as motion artwork sources. Use a direct video URL or local video file."
        }
        val pathPart = afterScheme.substringAfter('/', missingDelimiterValue = "")
            .substringBefore('?')
            .substringBefore('#')
        val ext = pathPart.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        if (ext.isNotEmpty() && ext !in ALLOWED_EXTENSIONS) {
            return "Unsupported video format (.$ext). Use MP4, M4V, WebM, MOV, or M3U8."
        }
        return null
    }

    fun isValidVideoArtworkUrl(rawUrl: String?): Boolean = validateUrlError(rawUrl) == null

    fun resolveValidUrl(songVideoArtworkUrl: String?, storedUrl: String?): String? {
        return when {
            isValidVideoArtworkUrl(songVideoArtworkUrl) -> songVideoArtworkUrl!!.trim()
            isValidVideoArtworkUrl(storedUrl) -> storedUrl!!.trim()
            else -> null
        }
    }

    fun getUrlForTrack(context: Context, trackKey: String): String? {
        if (trackKey.isBlank()) return null
        val json = readMap(context)
        val stored = json.optString(trackKey, "").ifBlank { null }
        return stored?.takeIf { isValidVideoArtworkUrl(it) }
    }

    fun setUrlForTrack(context: Context, trackKey: String, videoUrl: String?): Boolean {
        if (trackKey.isBlank()) return false
        val cleaned = videoUrl?.trim().orEmpty()
        val json = readMap(context)
        if (cleaned.isEmpty()) {
            json.remove(trackKey)
            writeMap(context, json)
            return true
        }
        if (!isValidVideoArtworkUrl(cleaned)) return false
        json.put(trackKey, cleaned)
        writeMap(context, json)
        return true
    }

    private fun readMap(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MAP_JSON, "{}").orEmpty()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun writeMap(context: Context, map: JSONObject) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_MAP_JSON, map.toString()).apply()
        _version.value = _version.value + 1
    }
}
