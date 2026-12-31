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
    val restrictSearchRegion: Boolean = false,
    val androidPackageName: String? = null,
    val androidCertSha1: String? = null
) {
    val isConfigured: Boolean
        get() = apiKey.trim().isNotEmpty()

    val normalizedRegionCode: String
        get() = regionCode.trim().uppercase().takeIf { it.matches(Regex("^[A-Z]{2}$")) } ?: "MA"

    /**
     * Returns a regionCode filter for `search.list` ONLY when [restrictSearchRegion] is enabled.
     * Defaults to null so diaspora and international releases from Moroccan artists aren't hidden.
     */
    val effectiveSearchRegionCode: String?
        get() = if (restrictSearchRegion) normalizedRegionCode else null
}

enum class YouTubeCategory(
    val label: String,
    val searchQuery: String
) {
    ALL("All", ""),
    MOROCCAN_RAP("Moroccan Rap", "rap marocain"),
    TRENDING("Trending", "music video"),
    NEW_MUSIC("New Music", "new music"),
    HIP_HOP("Hip-Hop", "hip hop music"),
    POP("Pop", "pop music"),
    RNB("R&B", "rnb music"),
    ELECTRONIC("Electronic", "electronic music"),
    AFRO("Afro", "afrobeats"),
    INTERNATIONAL("International", "international music")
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
    val relevanceScore: Double = 0.0,
    val embeddable: Boolean? = null,
    val privacyStatus: String = ""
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
     * Returns true only when [publishedAt] parses cleanly and falls within [maxAgeDays] of [nowEpochMs].
     * Never fabricates missing dates (returns false if [publishedAt] is null or invalid).
     */
    fun isPublishedWithinDays(nowEpochMs: Long, maxAgeDays: Int): Boolean {
        if (maxAgeDays < 0) return false
        val publishedEpoch = YouTubeUrlBuilder.parsePublishedAtEpochMs(publishedAt) ?: return false
        val ageMs = nowEpochMs - publishedEpoch
        val maxAgeMs = maxAgeDays.toLong() * 86_400_000L
        return ageMs >= -86_400_000L && ageMs <= maxAgeMs
    }

    /**
     * Merges two copies of the same [videoId], preserving the richest non-empty metadata fields.
     */
    fun mergeRichMetadata(other: YouTubeVideoItem): YouTubeVideoItem {
        val mergedQueries = (matchedQueries + other.matchedQueries).distinct()
        return copy(
            title = if (title.isNotBlank() && title != "Untitled Video") title else other.title,
            channelTitle = if (channelTitle.isNotBlank() && channelTitle != "YouTube") channelTitle else other.channelTitle,
            channelId = channelId.ifBlank { other.channelId },
            thumbnailUrl = thumbnailUrl ?: other.thumbnailUrl,
            publishedAt = publishedAt?.takeIf { it.isNotBlank() } ?: other.publishedAt?.takeIf { it.isNotBlank() },
            durationMs = maxOf(durationMs, other.durationMs),
            viewCount = maxOf(viewCount, other.viewCount),
            description = if (description.length >= other.description.length) description else other.description,
            categoryId = categoryId.ifBlank { other.categoryId },
            kind = kind.ifBlank { other.kind },
            liveBroadcastContent = if (liveBroadcastContent != "none") liveBroadcastContent else other.liveBroadcastContent,
            matchedQueries = mergedQueries,
            relevanceScore = maxOf(relevanceScore, other.relevanceScore),
            embeddable = embeddable ?: other.embeddable,
            privacyStatus = privacyStatus.ifBlank { other.privacyStatus }
        )
    }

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

    /**
     * Merges this page with [other], deduplicating by [YouTubeVideoItem.videoId] while keeping
     * the richest metadata and clearing [nextPageToken] if it repeats to prevent pagination loops.
     */
    fun mergeWith(other: YouTubeSearchPage): YouTubeSearchPage {
        val merged = LinkedHashMap<String, YouTubeVideoItem>(items.size + other.items.size)
        for (item in items) {
            val prev = merged[item.videoId]
            merged[item.videoId] = if (prev == null) item else prev.mergeRichMetadata(item)
        }
        for (item in other.items) {
            val prev = merged[item.videoId]
            merged[item.videoId] = if (prev == null) item else prev.mergeRichMetadata(item)
        }
        val prevToken = nextPageToken?.trim()
        val incomingToken = other.nextPageToken?.trim()?.takeIf { it.isNotBlank() }
        val safeNextToken = if (incomingToken != null && incomingToken == prevToken) null else incomingToken
        return YouTubeSearchPage(
            items = merged.values.toList(),
            nextPageToken = safeNextToken,
            totalResults = maxOf(totalResults, other.totalResults),
            fromCache = fromCache && other.fromCache
        )
    }
}

@Immutable
data class YouTubeRegionComparison(
    val query: String,
    val regionCode: String,
    val order: YouTubeSearchOrder,
    val regionalItems: List<YouTubeVideoItem>,
    val globalItems: List<YouTubeVideoItem>,
    val mergedItems: List<YouTubeVideoItem>,
    val regionalOnlyCount: Int,
    val globalOnlyCount: Int,
    val overlapCount: Int,
    val regionalNextPageToken: String? = null,
    val globalNextPageToken: String? = null
)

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

@Immutable
data class OfficialMusicVideoMatch(
    val videoId: String,
    val title: String,
    val channelTitle: String,
    val channelId: String = "",
    val thumbnailUrl: String? = null,
    val durationMs: Long = 0L,
    val matchScore: Double = 0.0,
    val isOfficialChannel: Boolean = false,
    val isVerifiedLabel: Boolean = false,
    val matchedByIsrc: Boolean = false
)

@Immutable
sealed interface MusicVideoBackgroundState {
    data object Idle : MusicVideoBackgroundState
    data object Searching : MusicVideoBackgroundState
    data class Matched(val match: OfficialMusicVideoMatch, val fromCache: Boolean = false) : MusicVideoBackgroundState
    data object NoMatch : MusicVideoBackgroundState
    data class Unavailable(val reason: String) : MusicVideoBackgroundState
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
    private val CHANNEL_ID_REGEX = Regex("^UC[A-Za-z0-9_-]{22}$")

    fun isValidVideoId(videoId: String?): Boolean =
        videoId != null && VIDEO_ID_REGEX.matches(videoId.trim())

    fun isValidChannelId(channelId: String?): Boolean =
        channelId != null && CHANNEL_ID_REGEX.matches(channelId.trim())

    /** Converts a canonical `UC...` channel ID into its YouTube uploads playlist ID (`UU...`). */
    fun uploadsPlaylistIdFromChannelId(channelId: String?): String? {
        val clean = channelId?.trim().orEmpty()
        if (!isValidChannelId(clean)) return null
        return "UU" + clean.substring(2)
    }

    /** Parses an ISO-8601 `publishedAt` timestamp into UTC epoch milliseconds, or null if absent/invalid. */
    fun parsePublishedAtEpochMs(iso: String?): Long? =
        YouTubeSearchEngine.parsePublishedAtMillis(iso)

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
