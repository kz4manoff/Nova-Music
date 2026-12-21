package com.novamusic.player.data.discover

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.novamusic.player.data.model.Song
import java.io.File
import java.security.MessageDigest

/**
 * Curated discovery categories displayed on NOVA MUSIC's Discover screen.
 * Each category carries real provider tag/genre query mappings.
 */
enum class DiscoverCategory(
    val label: String,
    val jamendoTag: String,
    val audiusGenre: String?,
    val searchKeyword: String
) {
    ALL("All", "", null, ""),
    MOROCCAN_RAP("Moroccan Rap", "rap", "Hip-Hop/Rap", "moroccan rap"),
    HIP_HOP("Hip-Hop", "hiphop", "Hip-Hop/Rap", "hip hop"),
    RAP("Rap", "rap", "Hip-Hop/Rap", "rap"),
    TRENDING("Trending", "", null, "trending"),
    NEW_RELEASES("New Releases", "", null, "new music"),
    UNDERGROUND("Underground", "underground", "Hip-Hop/Rap", "underground rap"),
    POP("Pop", "pop", "Pop", "pop"),
    RNB("R&B", "rnb", "R&B/Soul", "rnb"),
    ELECTRONIC("Electronic", "electronic", "Electronic", "electronic"),
    AFRO("Afro", "afro", "World", "afrobeats"),
    MOROCCAN("Moroccan Music", "morocco", null, "moroccan"),
    INTERNATIONAL("International", "world", "World", "international");

    companion object {
        /** Primary Discover browse shelf order matching the redesigned experience. */
        val browseShelfCategories: List<DiscoverCategory> = listOf(
            MOROCCAN_RAP,
            HIP_HOP,
            RAP,
            TRENDING,
            NEW_RELEASES,
            UNDERGROUND,
            INTERNATIONAL
        )

        val browseCategories: List<DiscoverCategory> = entries.filter { it != ALL }
    }
}

enum class DiscoverSearchScope(val label: String) {
    ALL("All"),
    SONGS("Songs"),
    ARTISTS("Artists"),
    ALBUMS("Albums"),
    PLAYLISTS("Playlists")
}

enum class DiscoverTab(val label: String) {
    EXPLORE("Discover"),
    YOUTUBE("YouTube"),
    SEARCH("Search"),
    DOWNLOADS("Downloads")
}

/**
 * Search-suggestion-only list for Moroccan Rap discovery.
 * Never acts as a hardcoded music catalog — tapping a chip executes a real live search.
 */
object MoroccanRapSuggestions {
    val artistNames: List<String> = listOf(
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
data class FollowedArtistEntry(
    val providerId: String,
    val externalId: String,
    val name: String,
    val artworkUrl: String? = null,
    val followedAtMs: Long = 0L
) {
    val storageKey: String
        get() = "${providerId.lowercase().trim()}:${externalId.trim()}"

    fun toDiscoverArtist(): DiscoverArtist = DiscoverArtist(
        externalId = externalId,
        providerId = providerId,
        name = name,
        handle = null,
        artworkUrl = artworkUrl
    )
}

enum class DiscoverProviderAvailability {
    READY,
    NEEDS_CREDENTIALS,
    APPROVAL_REQUIRED,
    METADATA_ONLY,
    DISABLED
}

@Immutable
data class DiscoverProviderStatus(
    val id: String,
    val displayName: String,
    val description: String,
    val availability: DiscoverProviderAvailability,
    val isConfigured: Boolean,
    val isEnabled: Boolean,
    val supportsAudioStreaming: Boolean,
    val supportsDownloads: Boolean,
    val requiresApproval: Boolean = false,
    val setupInstructions: String? = null,
    val lastError: String? = null
)

@Immutable
data class DiscoverProviderInfo(
    val id: String,
    val displayName: String,
    val attributionText: String,
    val requiresUserApiKey: Boolean,
    val isConfigured: Boolean,
    val setupInstructions: String? = null,
    val supportsDownloads: Boolean = true,
    val metadataOnly: Boolean = false
)

data class DiscoverProviderConfig(
    val preferredProvider: String = "auto",
    val backendBaseUrl: String = "",
    val jamendoClientId: String = "",
    val audiusApiHost: String = DEFAULT_AUDIUS_HOST,
    val audiusApiKey: String = "",
    val soundCloudClientId: String = "",
    val audiomackConsumerKey: String = "",
    val spotifyClientId: String = "",
    val appName: String = DEFAULT_APP_NAME
) {
    companion object {
        const val DEFAULT_AUDIUS_HOST = "https://api.audius.co"
        const val DEFAULT_APP_NAME = "NOVA_MUSIC"
    }
}

@Immutable
data class DiscoverTrack(
    val externalId: String,
    val providerId: String,
    val title: String,
    val artist: String,
    val artistId: String,
    val album: String,
    val albumId: String,
    val durationMs: Long,
    val genre: String,
    val artworkUrl: String?,
    val streamUrl: String?,
    val downloadUrl: String?,
    val isDownloadAllowed: Boolean,
    val licenseLabel: String?,
    val licenseUrl: String?,
    val releaseDate: String? = null,
    val playCount: Long = 0L,
    val mimeType: String = "audio/mpeg",
    val fileExtension: String = "mp3",
    val sourceUrl: String? = null
) {
    val stableSongId: Long
        get() = DiscoverIdMapper.stableTrackId(providerId, externalId)

    val canStream: Boolean
        get() = DiscoverUrlValidator.isSafeHttpsUrl(streamUrl)

    val canDownload: Boolean
        get() = isDownloadAllowed && DiscoverUrlValidator.isSafeHttpsUrl(downloadUrl)

    /** Safe HTTPS original source link for the "Open Original Source" action. */
    fun resolveOriginalSourceUrl(): String? =
        listOfNotNull(sourceUrl, licenseUrl)
            .map { it.trim() }
            .firstOrNull { DiscoverUrlValidator.isSafeHttpsUrl(it) }

    fun toSong(localFilePath: String? = null): Song {
        val localExists = !localFilePath.isNullOrBlank() && runCatching { File(localFilePath).exists() }.getOrDefault(false)
        val resolvedUri = if (localExists) {
            Uri.fromFile(File(localFilePath!!))
        } else {
            streamUrl?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) } ?: Uri.EMPTY
        }
        val resolvedArtwork = artworkUrl?.takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
            ?.let { Uri.parse(it) }
            ?: Uri.EMPTY
        val numericAlbumId = DiscoverIdMapper.stableTrackId("${providerId}_album", albumId.ifBlank { album })
        val numericArtistId = DiscoverIdMapper.stableTrackId("${providerId}_artist", artistId.ifBlank { artist })

        return Song(
            id = stableSongId,
            title = title.ifBlank { "Untitled Track" },
            artist = artist.ifBlank { "Unknown Artist" },
            artistId = numericArtistId,
            album = album.ifBlank { "Single" },
            albumId = numericAlbumId,
            durationMs = durationMs.coerceAtLeast(0L),
            uri = resolvedUri,
            artworkUri = resolvedArtwork,
            path = if (localExists) localFilePath!! else streamUrl.orEmpty(),
            folderPath = if (localExists) File(localFilePath!!).parent.orEmpty() else "online://$providerId",
            folderName = if (localExists) "Offline Downloads" else providerId.replaceFirstChar { it.uppercase() },
            mimeType = mimeType.ifBlank { "audio/mpeg" },
            sizeBytes = if (localExists) runCatching { File(localFilePath!!).length() }.getOrDefault(0L) else 0L,
            dateAddedSec = 0L,
            trackNumber = 0,
            year = releaseDate?.take(4)?.toIntOrNull() ?: 0,
            genre = genre.ifBlank { "Music" },
            isOnline = true,
            sourceProvider = providerId,
            externalId = externalId,
            isDownloadAllowed = isDownloadAllowed,
            downloadUrl = downloadUrl,
            licenseLabel = licenseLabel,
            licenseUrl = licenseUrl,
            localCachePath = if (localExists) localFilePath else null,
            isDownloaded = localExists
        )
    }
}

@Immutable
data class DiscoverAlbum(
    val externalId: String,
    val providerId: String,
    val title: String,
    val artist: String,
    val artistId: String,
    val artworkUrl: String?,
    val releaseDate: String?,
    val trackCount: Int,
    val genre: String,
    val embeddedTracks: List<DiscoverTrack> = emptyList(),
    val sourceUrl: String? = null
)

@Immutable
data class DiscoverArtist(
    val externalId: String,
    val providerId: String,
    val name: String,
    val handle: String?,
    val artworkUrl: String?,
    val followerCount: Long = 0L,
    val trackCount: Int = 0,
    val bio: String? = null,
    val location: String? = null,
    val isVerified: Boolean = false,
    val sourceUrl: String? = null
)

@Immutable
data class DiscoverPlaylist(
    val externalId: String,
    val providerId: String,
    val title: String,
    val ownerName: String,
    val artworkUrl: String?,
    val trackCount: Int = 0,
    val description: String? = null,
    val embeddedTracks: List<DiscoverTrack> = emptyList(),
    val sourceUrl: String? = null
)

sealed interface DiscoverTopResult {
    data class ArtistResult(val artist: DiscoverArtist) : DiscoverTopResult
    data class TrackResult(val track: DiscoverTrack) : DiscoverTopResult
    data class AlbumResult(val album: DiscoverAlbum) : DiscoverTopResult
    data class PlaylistResult(val playlist: DiscoverPlaylist) : DiscoverTopResult
}

@Immutable
data class DiscoverSearchResults(
    val query: String,
    val category: DiscoverCategory = DiscoverCategory.ALL,
    val topResult: DiscoverTopResult? = null,
    val songs: List<DiscoverTrack> = emptyList(),
    val artists: List<DiscoverArtist> = emptyList(),
    val albums: List<DiscoverAlbum> = emptyList(),
    val playlists: List<DiscoverPlaylist> = emptyList(),
    val collaborations: List<DiscoverTrack> = emptyList(),
    val relatedArtists: List<DiscoverArtist> = emptyList(),
    val songsHasMore: Boolean = false,
    val songsNextOffset: Int? = null,
    val albumsHasMore: Boolean = false,
    val albumsNextOffset: Int? = null,
    val playlistsHasMore: Boolean = false,
    val playlistsNextOffset: Int? = null,
    val artistsHasMore: Boolean = false,
    val artistsNextOffset: Int? = null
) {
    val isEmpty: Boolean
        get() = songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty()
}

@Immutable
data class DiscoverArtistProfile(
    val artist: DiscoverArtist,
    val popularTracks: List<DiscoverTrack> = emptyList(),
    val allTracks: List<DiscoverTrack> = emptyList(),
    val albumsAndEps: List<DiscoverAlbum> = emptyList(),
    val singles: List<DiscoverTrack> = emptyList(),
    val collaborations: List<DiscoverTrack> = emptyList(),
    val relatedArtists: List<DiscoverArtist> = emptyList(),
    val hasMoreTracks: Boolean = false,
    val nextTracksOffset: Int? = null
)

@Immutable
data class DiscoverPageResult<T>(
    val items: List<T>,
    val nextOffset: Int?,
    val hasMore: Boolean
)

@Immutable
data class DiscoverFeed(
    val providerInfo: DiscoverProviderInfo,
    val featured: List<DiscoverTrack> = emptyList(),
    val trendingTracks: List<DiscoverTrack> = emptyList(),
    val popularAlbums: List<DiscoverAlbum> = emptyList(),
    val popularArtists: List<DiscoverArtist> = emptyList(),
    val newReleases: List<DiscoverTrack> = emptyList(),
    val recommended: List<DiscoverTrack> = emptyList(),
    val recommendationBasis: String? = null,
    val loadedAtMs: Long = 0L
)

enum class DiscoverDownloadStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELLED
}

@Immutable
data class DiscoverDownloadItem(
    val songId: Long,
    val externalId: String,
    val providerId: String,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val streamUrl: String?,
    val downloadUrl: String?,
    val licenseLabel: String?,
    val licenseUrl: String?,
    val localFilePath: String,
    val fileSizeBytes: Long,
    val mimeType: String,
    val downloadedAtMs: Long,
    val status: DiscoverDownloadStatus,
    val progress: Float = if (status == DiscoverDownloadStatus.COMPLETED) 1f else 0f,
    val errorMessage: String? = null
) {
    val isAvailableOffline: Boolean
        get() = status == DiscoverDownloadStatus.COMPLETED &&
            localFilePath.isNotBlank() &&
            runCatching { File(localFilePath).exists() }.getOrDefault(false)

    fun toTrack(): DiscoverTrack = DiscoverTrack(
        externalId = externalId,
        providerId = providerId,
        title = title,
        artist = artist,
        artistId = "",
        album = album,
        albumId = "",
        durationMs = durationMs,
        genre = genre,
        artworkUrl = artworkUrl,
        streamUrl = streamUrl,
        downloadUrl = downloadUrl,
        isDownloadAllowed = true,
        licenseLabel = licenseLabel,
        licenseUrl = licenseUrl,
        mimeType = mimeType
    )

    fun toSong(): Song = toTrack().toSong(localFilePath = localFilePath.takeIf { isAvailableOffline })
}

sealed class DiscoverException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class ProviderNotConfigured(val setupHint: String) : DiscoverException(setupHint)
    class NoInternet(message: String = "No internet connection. Downloaded tracks remain available offline.") :
        DiscoverException(message)
    class RateLimited(message: String = "Provider rate limit reached. Please try again in a moment.") :
        DiscoverException(message)
    class TrackUnavailable(message: String = "This track is currently unavailable from the provider.") :
        DiscoverException(message)
    class DownloadNotPermitted(message: String = "The artist/provider does not allow downloading this track.") :
        DiscoverException(message)
    class ApiError(val httpCode: Int, message: String, cause: Throwable? = null) :
        DiscoverException(message, cause)
}

/**
 * Generates collision-free deterministic negative Long IDs for online/downloaded tracks
 * so they never collide with Android MediaStore's positive IDs or sentinel values (-1L, 0L).
 */
object DiscoverIdMapper {
    private const val RESERVED_OFFSET = 1_000_000L

    fun stableTrackId(providerId: String, externalId: String): Long {
        val key = "${providerId.lowercase().trim()}:${externalId.trim()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        var hash = 0L
        for (i in 0 until 8) {
            hash = (hash shl 8) or (digest[i].toLong() and 0xFFL)
        }
        val positive = (hash and Long.MAX_VALUE) % (Long.MAX_VALUE - RESERVED_OFFSET - 1L)
        return -(positive + RESERVED_OFFSET)
    }

    fun isOnlineSongId(songId: Long): Boolean = songId <= -RESERVED_OFFSET
}

object DiscoverUrlValidator {
    fun isSafeHttpsUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val uri = java.net.URI(trimmed)
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    fun sanitizeFileSegment(raw: String, fallback: String = "track"): String {
        val cleaned = raw.lowercase()
            .replace(Regex("[^a-z0-9._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_', '.', '-')
            .take(64)
        return cleaned.ifBlank { fallback }
    }

    fun inferAudioExtension(mimeType: String?, url: String?): String {
        val mime = mimeType?.lowercase().orEmpty()
        when {
            mime.contains("flac") -> return "flac"
            mime.contains("ogg") -> return "ogg"
            mime.contains("opus") -> return "opus"
            mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> return "m4a"
            mime.contains("wav") -> return "wav"
            mime.contains("mpeg") || mime.contains("mp3") -> return "mp3"
        }
        val path = url?.substringBefore('?')?.lowercase().orEmpty()
        for (ext in listOf("mp3", "m4a", "flac", "ogg", "opus", "wav", "aac")) {
            if (path.endsWith(".$ext")) return ext
        }
        return "mp3"
    }
}

/**
 * Pure-JVM `org.json` helpers that guard against explicit JSON `null` values and malformed payloads.
 */
object DiscoverJsonHelper {
    fun safeOptString(obj: org.json.JSONObject?, key: String, fallback: String = ""): String {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return fallback
        return (obj.optString(key, fallback) ?: fallback).let { if (it == "null") fallback else it }
    }

    fun parseObjectOrThrow(rawJson: String, providerName: String): org.json.JSONObject {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            throw DiscoverException.ApiError(
                httpCode = 502,
                message = "$providerName returned an empty response."
            )
        }
        return try {
            org.json.JSONObject(trimmed)
        } catch (e: Exception) {
            throw DiscoverException.ApiError(
                httpCode = 502,
                message = "$providerName returned an unexpected response format.",
                cause = e
            )
        }
    }

    fun providerDisplayLabel(providerId: String): String = when (providerId.lowercase().trim()) {
        "audius" -> "AUDIUS"
        "jamendo" -> "JAMENDO"
        "youtube" -> "YOUTUBE"
        "soundcloud" -> "SOUNDCLOUD"
        "audiomack" -> "AUDIOMACK"
        "spotify" -> "SPOTIFY"
        "nova_backend" -> "NOVA"
        else -> providerId.uppercase().ifBlank { "ONLINE" }
    }
}

