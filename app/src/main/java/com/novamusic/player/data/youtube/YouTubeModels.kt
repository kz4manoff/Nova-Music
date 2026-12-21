package com.novamusic.player.data.youtube

import androidx.compose.runtime.Immutable
import com.novamusic.player.data.discover.DiscoverIdMapper
import com.novamusic.player.data.discover.DiscoverTrack
import com.novamusic.player.data.model.Song
import com.novamusic.player.utils.FormatUtils
import java.net.URLEncoder

const val YOUTUBE_PROVIDER_ID = "youtube"

/**
 * Runtime configuration for YouTube Data API v3.
 * Never hardcode an API key here; supply it via local.properties or CI environment variables.
 */
@Immutable
data class YouTubeConfig(
    val apiKey: String = "",
    val regionCode: String = "MA",
    val androidPackageName: String? = null,
    val androidCertSha1: String? = null
) {
    val isConfigured: Boolean
        get() = apiKey.trim().isNotEmpty()

    val normalizedRegionCode: String
        get() = regionCode.trim().uppercase().takeIf { it.matches(Regex("^[A-Z]{2}$")) } ?: "MA"
}

enum class YouTubeCategory(
    val label: String,
    val searchQuery: String
) {
    ALL("All", ""),
    MOROCCAN_RAP("Moroccan Rap", "rap marocain official music video"),
    TRENDING("Trending", "official music video"),
    NEW_MUSIC("New Music", "new music official video"),
    HIP_HOP("Hip-Hop", "hip hop official music video"),
    POP("Pop", "pop music official video"),
    RNB("R&B", "rnb official music video"),
    ELECTRONIC("Electronic", "electronic music official video"),
    AFRO("Afro", "afrobeats official music video"),
    INTERNATIONAL("International", "international hit music official video")
}

enum class YouTubeSearchOrder(val apiValue: String, val label: String) {
    RELEVANCE("relevance", "Relevant"),
    DATE("date", "Newest"),
    VIEW_COUNT("viewCount", "Most Viewed")
}

/**
 * Search suggestions ONLY — never used as fabricated music results.
 * Selecting a chip triggers a real YouTube Data API v3 search.
 */
object YouTubeArtistSuggestions {
    val moroccanRapArtists: List<String> = listOf(
        "Draganov",
        "ElGrandeToto",
        "Stormy",
        "Dizzy DROS",
        "7liwa",
        "Tagne",
        "Inkonnu",
        "L7or",
        "Don Bigg"
    )
}

@Immutable
data class YouTubeVideoItem(
    val videoId: String,
    val title: String,
    val channelTitle: String,
    val channelId: String = "",
    val thumbnailUrl: String? = null,
    val publishedAt: String? = null,
    val durationMs: Long = 0L,
    val viewCount: Long = 0L,
    val description: String = "",
    val categoryId: String = "",
    val kind: String = "youtube#video",
    val liveBroadcastContent: String = "none",
    val matchedQueries: List<String> = emptyList(),
    val relevanceScore: Double = 0.0
) {
    val stableSongId: Long
        get() = DiscoverIdMapper.stableTrackId(YOUTUBE_PROVIDER_ID, videoId)

    val durationFormatted: String
        get() = if (durationMs > 0L) FormatUtils.formatDuration(durationMs) else ""

    val publishedDateLabel: String
        get() = YouTubeUrlBuilder.formatPublishedDate(publishedAt)

    val viewCountLabel: String
        get() = if (viewCount > 0L) "${FormatUtils.formatCompactCount(viewCount)} views" else ""

    val watchUrl: String
        get() = YouTubeUrlBuilder.watchUrl(videoId)

    val embedUrl: String
        get() = YouTubeUrlBuilder.embedUrl(videoId)

    /**
     * Converts to [DiscoverTrack] strictly for NOVA MUSIC playlist/favorites metadata persistence.
     * [streamUrl] and [downloadUrl] are intentionally null and [isDownloadAllowed] is false
     * so YouTube videos are NEVER passed to Media3 ExoPlayer or downloaded unofficially.
     */
    fun toDiscoverTrack(): DiscoverTrack = DiscoverTrack(
        externalId = videoId,
        providerId = YOUTUBE_PROVIDER_ID,
        title = title.ifBlank { "YouTube Video" },
        artist = channelTitle.ifBlank { "YouTube" },
        artistId = channelId.ifBlank { channelTitle },
        album = "YouTube",
        albumId = "youtube_music",
        durationMs = durationMs.coerceAtLeast(0L),
        genre = "YouTube",
        artworkUrl = thumbnailUrl?.takeIf { it.startsWith("https://", ignoreCase = true) },
        streamUrl = null,
        downloadUrl = null,
        isDownloadAllowed = false,
        licenseLabel = "YouTube",
        licenseUrl = watchUrl,
        releaseDate = publishedAt?.take(10),
        playCount = viewCount,
        mimeType = "video/youtube",
        fileExtension = "yt"
    )
}

@Immutable
data class YouTubeSearchPage(
    val items: List<YouTubeVideoItem>,
    val nextPageToken: String? = null,
    val totalResults: Int = 0,
    val fromCache: Boolean = false
) {
    val hasMore: Boolean
        get() = !nextPageToken.isNullOrBlank()
}

@Immutable
data class YouTubeQueryPageCursor(
    val query: String,
    val order: YouTubeSearchOrder,
    val nextPageToken: String
)

@Immutable
data class YouTubeSmartSearchResult(
    val results: List<YouTubeVideoItem>,
    val newReleases: List<YouTubeVideoItem> = emptyList(),
    val pageCursors: List<YouTubeQueryPageCursor> = emptyList(),
    val newReleasesNextPageToken: String? = null,
    val fromCache: Boolean = false,
    val queriesExecuted: List<String> = emptyList(),
    val partialWarning: String? = null
) {
    val hasMore: Boolean
        get() = pageCursors.isNotEmpty()

    val hasMoreNewReleases: Boolean
        get() = !newReleasesNextPageToken.isNullOrBlank()
}

@Immutable
data class YouTubeFeed(
    val trendingMusic: List<YouTubeVideoItem> = emptyList(),
    val moroccanRap: List<YouTubeVideoItem> = emptyList(),
    val newMusic: List<YouTubeVideoItem> = emptyList(),
    val moroccanArtists: List<YouTubeVideoItem> = emptyList(),
    val internationalMusic: List<YouTubeVideoItem> = emptyList(),
    val loadedAtMs: Long = 0L,
    val fromCache: Boolean = false,
    val partialWarning: String? = null
)

@Immutable
data class YouTubePlaybackRequest(
    val items: List<YouTubeVideoItem>,
    val currentIndex: Int = 0,
    val startedAtMs: Long = System.currentTimeMillis()
) {
    val currentItem: YouTubeVideoItem?
        get() = items.getOrNull(currentIndex)
}

val Song.isYouTubeTrack: Boolean
    get() = sourceProvider.equals(YOUTUBE_PROVIDER_ID, ignoreCase = true)

fun Song.toYouTubeVideoItemOrNull(): YouTubeVideoItem? {
    if (!isYouTubeTrack) return null
    val id = externalId?.trim().orEmpty()
    if (!YouTubeUrlBuilder.isValidVideoId(id)) return null
    val thumb = artworkUri.toString().takeIf { it.startsWith("https://", ignoreCase = true) }
        ?: YouTubeUrlBuilder.fallbackThumbnailUrl(id)
    return YouTubeVideoItem(
        videoId = id,
        title = title.ifBlank { "YouTube Video" },
        channelTitle = artist.ifBlank { "YouTube" },
        thumbnailUrl = thumb,
        publishedAt = year.takeIf { it > 1990 }?.let { "$it" },
        durationMs = durationMs.coerceAtLeast(0L)
    )
}

sealed class YouTubeException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class MissingApiKey(
        message: String = "YouTube Data API v3 key is not configured. Add YOUTUBE_API_KEY in local.properties or GitHub Actions secrets."
    ) : YouTubeException(message)

    class QuotaExceeded(
        message: String = "YouTube API daily quota has been reached. Try again later or use cached results."
    ) : YouTubeException(message)

    class InvalidApiKey(
        message: String = "YouTube API key is invalid or restricted. Check your Google Cloud API key settings and Android app restriction."
    ) : YouTubeException(message)

    class AccessNotConfigured(
        message: String = "YouTube Data API v3 is not enabled for this Google Cloud project."
    ) : YouTubeException(message)

    class BadRequest(message: String) : YouTubeException(message)
    class Unauthorized(message: String) : YouTubeException(message)
    class Forbidden(message: String) : YouTubeException(message)
    class NetworkError(message: String, cause: Throwable? = null) : YouTubeException(message, cause)
    class ApiError(val httpCode: Int, val reason: String?, message: String) : YouTubeException(message)
}

object YouTubeDurationParser {
    private val ISO_DURATION_REGEX = Regex(
        "^P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?$"
    )

    fun parseIso8601ToMillis(raw: String?): Long {
        val text = raw?.trim()?.uppercase().orEmpty()
        if (text.isEmpty()) return 0L
        val match = ISO_DURATION_REGEX.matchEntire(text) ?: return 0L
        val days = match.groupValues[1].toLongOrNull() ?: 0L
        val hours = match.groupValues[2].toLongOrNull() ?: 0L
        val minutes = match.groupValues[3].toLongOrNull() ?: 0L
        val seconds = match.groupValues[4].toLongOrNull() ?: 0L
        val totalSeconds = days * 86_400L + hours * 3_600L + minutes * 60L + seconds
        return totalSeconds * 1_000L
    }
}

object YouTubeUrlBuilder {
    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    fun isValidVideoId(videoId: String?): Boolean =
        videoId != null && VIDEO_ID_REGEX.matches(videoId.trim())

    fun watchUrl(videoId: String): String {
        val clean = videoId.trim()
        return if (isValidVideoId(clean)) {
            "https://www.youtube.com/watch?v=$clean"
        } else {
            "https://www.youtube.com"
        }
    }

    fun embedUrl(videoId: String): String {
        val clean = videoId.trim()
        return if (isValidVideoId(clean)) {
            "https://www.youtube.com/embed/$clean?enablejsapi=1&playsinline=1&rel=0&modestbranding=1"
        } else {
            "https://www.youtube.com"
        }
    }

    fun fallbackThumbnailUrl(videoId: String): String {
        val clean = videoId.trim()
        return if (isValidVideoId(clean)) {
            "https://i.ytimg.com/vi/$clean/hqdefault.jpg"
        } else {
            ""
        }
    }

    fun encodeParam(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    fun formatPublishedDate(iso: String?): String {
        val raw = iso?.trim().orEmpty()
        if (raw.length < 10) return raw
        return raw.substring(0, 10)
    }

    fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }
}
