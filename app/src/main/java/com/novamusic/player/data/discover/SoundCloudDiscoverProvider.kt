package com.novamusic.player.data.discover

import org.json.JSONArray
import java.net.URLEncoder

/**
 * Official SoundCloud API adapter.
 *
 * - Strictly uses the official HTTPS SoundCloud API (`https://api.soundcloud.com`).
 * - Requires a valid OAuth bearer token / client credential configured via `SOUNDCLOUD_CLIENT_ID`
 *   (or server-side proxy). Never scrapes web pages or extracts unauthorized streams.
 * - Exposes a stream URL only when the API response reports `streamable == true` and provides
 *   a safe HTTPS `stream_url`.
 * - Exposes a download URL only when `downloadable == true` and provides a safe HTTPS `download_url`.
 */
class SoundCloudDiscoverProvider(
    private val credential: String,
    private val httpClient: DiscoverHttpClient,
    private val baseUrl: String = BASE_URL
) : DiscoverMusicProvider {

    private val cleanCredential = credential.trim()
    private val cleanBase = baseUrl.trim().trimEnd('/').ifBlank { BASE_URL }

    override val info: DiscoverProviderInfo = DiscoverProviderInfo(
        id = PROVIDER_ID,
        displayName = "SoundCloud",
        attributionText = "Powered by official SoundCloud API (requires OAuth token / developer app).",
        requiresUserApiKey = true,
        isConfigured = cleanCredential.isNotBlank() && DiscoverUrlValidator.isSafeHttpsUrl(cleanBase),
        setupInstructions = if (cleanCredential.isBlank()) {
            "Set SOUNDCLOUD_CLIENT_ID (OAuth access token or registered app credential) in env/Gradle properties to enable SoundCloud."
        } else {
            null
        },
        supportsDownloads = true,
        metadataOnly = false
    )

    private fun authHeaders(): Map<String, String> =
        if (cleanCredential.isNotBlank()) mapOf("Authorization" to "OAuth $cleanCredential") else emptyMap()

    private fun ensureConfigured() {
        if (!info.isConfigured) {
            throw DiscoverException.ProviderNotConfigured(
                info.setupInstructions ?: "SoundCloud credentials are not configured."
            )
        }
    }

    override suspend fun fetchFeaturedTracks(limit: Int): List<DiscoverTrack> =
        searchTracks("trending", DiscoverCategory.ALL, limit, 0).items

    override suspend fun fetchTrendingTracks(
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        val query = category.searchKeyword.ifBlank { "music" }
        return searchTracks(query, category, limit, offset)
    }

    override suspend fun fetchPopularAlbums(limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
        ensureConfigured()
        val url = buildUrl("/playlists", mapOf("q" to "album", "limit" to limit.coerceIn(1, 30).toString(), "offset" to offset.coerceAtLeast(0).toString()))
        return parsePlaylistsAsAlbums(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun fetchPopularArtists(limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> =
        searchArtists("music", limit, offset)

    override suspend fun fetchNewReleases(limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> =
        searchTracks("new release", DiscoverCategory.NEW_RELEASES, limit, offset)

    override suspend fun fetchAlbumTracks(album: DiscoverAlbum): List<DiscoverTrack> {
        ensureConfigured()
        if (album.embeddedTracks.isNotEmpty()) return album.embeddedTracks
        val url = buildUrl("/playlists/${encPath(album.externalId)}", emptyMap())
        return parseSinglePlaylistTracks(httpClient.getJson(url, authHeaders()))
    }

    override suspend fun fetchPlaylistTracks(playlist: DiscoverPlaylist): List<DiscoverTrack> {
        ensureConfigured()
        if (playlist.embeddedTracks.isNotEmpty()) return playlist.embeddedTracks
        val url = buildUrl("/playlists/${encPath(playlist.externalId)}", emptyMap())
        return parseSinglePlaylistTracks(httpClient.getJson(url, authHeaders()))
    }

    override suspend fun fetchArtistTracks(
        artist: DiscoverArtist,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val url = buildUrl(
            "/users/${encPath(artist.externalId)}/tracks",
            mapOf("limit" to limit.coerceIn(1, 50).toString(), "offset" to offset.coerceAtLeast(0).toString())
        )
        return parseTracksArray(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun fetchRecommendations(
        preferredGenres: List<String>,
        preferredArtists: List<String>,
        limit: Int
    ): List<DiscoverTrack> {
        val seed = preferredArtists.firstOrNull { it.isNotBlank() }
            ?: preferredGenres.firstOrNull { it.isNotBlank() }
            ?: return emptyList()
        return searchTracks(seed, DiscoverCategory.ALL, limit, 0).items
    }

    override suspend fun searchTracks(
        query: String,
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val effectiveQuery = listOf(query.trim(), if (query.isBlank()) category.searchKeyword else "")
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "music" }
        val url = buildUrl(
            "/tracks",
            mapOf(
                "q" to effectiveQuery,
                "limit" to limit.coerceIn(1, 50).toString(),
                "offset" to offset.coerceAtLeast(0).toString(),
                "linked_partitioning" to "1"
            )
        )
        return parseTracksResponse(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun searchAlbums(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
        ensureConfigured()
        val url = buildUrl(
            "/playlists",
            mapOf(
                "q" to query.trim().ifBlank { "album" },
                "limit" to limit.coerceIn(1, 30).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        return parsePlaylistsAsAlbums(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun searchPlaylists(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverPlaylist> {
        ensureConfigured()
        val url = buildUrl(
            "/playlists",
            mapOf(
                "q" to query.trim().ifBlank { "playlist" },
                "limit" to limit.coerceIn(1, 30).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        return parsePlaylistsResponse(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun searchArtists(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> {
        ensureConfigured()
        val url = buildUrl(
            "/users",
            mapOf(
                "q" to query.trim().ifBlank { "artist" },
                "limit" to limit.coerceIn(1, 30).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        return parseArtistsResponse(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    private fun buildUrl(path: String, params: Map<String, String>): String {
        val qs = if (params.isEmpty()) "" else {
            "?" + params.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
        }
        return "$cleanBase$path$qs"
    }

    private fun encPath(raw: String): String = URLEncoder.encode(raw.trim(), "UTF-8").replace("+", "%20")

    companion object {
        const val PROVIDER_ID = "soundcloud"
        const val BASE_URL = "https://api.soundcloud.com"

        internal fun parseTracksResponse(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) {
                throw DiscoverException.ApiError(502, "SoundCloud returned an empty response.")
            }
            return if (trimmed.startsWith("[")) {
                parseTracksArray(trimmed, limit, offset)
            } else {
                val root = DiscoverJsonHelper.parseObjectOrThrow(trimmed, "SoundCloud")
                val arr = root.optJSONArray("collection") ?: JSONArray()
                val hasNext = DiscoverJsonHelper.safeOptString(root, "next_href").isNotBlank()
                val items = parseTrackObjects(arr)
                DiscoverPageResult(
                    items = items,
                    nextOffset = if (hasNext) offset + arr.length() else null,
                    hasMore = hasNext
                )
            }
        }

        internal fun parseTracksArray(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> {
            val arr = try {
                JSONArray(rawJson.trim())
            } catch (e: Exception) {
                throw DiscoverException.ApiError(502, "SoundCloud returned an unexpected tracks format.", e)
            }
            val items = parseTrackObjects(arr)
            val hasMore = arr.length() >= limit
            return DiscoverPageResult(items, if (hasMore) offset + arr.length() else null, hasMore)
        }

        private fun parseTrackObjects(arr: JSONArray): List<DiscoverTrack> {
            val out = ArrayList<DiscoverTrack>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                val streamable = obj.optBoolean("streamable", false)
                val access = DiscoverJsonHelper.safeOptString(obj, "access").lowercase()
                val isBlocked = access == "blocked"
                if (isBlocked) continue

                val rawStreamUrl = DiscoverJsonHelper.safeOptString(obj, "stream_url").trim()
                val streamUrl = if (streamable && DiscoverUrlValidator.isSafeHttpsUrl(rawStreamUrl)) rawStreamUrl else null
                val downloadable = obj.optBoolean("downloadable", false)
                val rawDownloadUrl = DiscoverJsonHelper.safeOptString(obj, "download_url").trim()
                val downloadUrl = if (downloadable && DiscoverUrlValidator.isSafeHttpsUrl(rawDownloadUrl)) rawDownloadUrl else null

                val user = obj.optJSONObject("user")
                val artworkRaw = DiscoverJsonHelper.safeOptString(obj, "artwork_url")
                    .ifBlank { DiscoverJsonHelper.safeOptString(user, "avatar_url") }
                    .replace("-large.", "-t500x500.")
                    .trim()
                val permalink = DiscoverJsonHelper.safeOptString(obj, "permalink_url").trim()
                    .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }

                out.add(
                    DiscoverTrack(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = DiscoverJsonHelper.safeOptString(obj, "title").trim().ifBlank { "Untitled Track" },
                        artist = DiscoverJsonHelper.safeOptString(user, "username").trim().ifBlank { "Unknown Artist" },
                        artistId = DiscoverJsonHelper.safeOptString(user, "id").trim(),
                        album = "Single",
                        albumId = "",
                        durationMs = obj.optLong("duration", 0L).coerceAtLeast(0L),
                        genre = DiscoverJsonHelper.safeOptString(obj, "genre").trim().ifBlank { "Music" },
                        artworkUrl = artworkRaw.takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                        streamUrl = streamUrl,
                        downloadUrl = downloadUrl,
                        isDownloadAllowed = downloadable && downloadUrl != null,
                        licenseLabel = DiscoverJsonHelper.safeOptString(obj, "license").trim().takeIf { it.isNotEmpty() },
                        licenseUrl = null,
                        releaseDate = DiscoverJsonHelper.safeOptString(obj, "created_at").trim().takeIf { it.isNotEmpty() },
                        playCount = obj.optLong("playback_count", 0L).coerceAtLeast(0L),
                        mimeType = "audio/mpeg",
                        fileExtension = "mp3",
                        sourceUrl = permalink
                    )
                )
            }
            return out
        }

        private fun parseSinglePlaylistTracks(rawJson: String): List<DiscoverTrack> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "SoundCloud")
            val arr = root.optJSONArray("tracks") ?: JSONArray()
            return parseTrackObjects(arr)
        }

        internal fun parsePlaylistsAsAlbums(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
            val arr = extractArray(rawJson)
            val items = ArrayList<DiscoverAlbum>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                val user = obj.optJSONObject("user")
                val tracks = obj.optJSONArray("tracks")?.let { parseTrackObjects(it) }.orEmpty()
                items.add(
                    DiscoverAlbum(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = DiscoverJsonHelper.safeOptString(obj, "title").trim().ifBlank { "Album" },
                        artist = DiscoverJsonHelper.safeOptString(user, "username").trim().ifBlank { "SoundCloud Artist" },
                        artistId = DiscoverJsonHelper.safeOptString(user, "id").trim(),
                        artworkUrl = DiscoverJsonHelper.safeOptString(obj, "artwork_url").trim()
                            .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                        releaseDate = DiscoverJsonHelper.safeOptString(obj, "created_at").trim().takeIf { it.isNotEmpty() },
                        trackCount = obj.optInt("track_count", tracks.size),
                        genre = DiscoverJsonHelper.safeOptString(obj, "genre").trim().ifBlank { "Album" },
                        embeddedTracks = tracks,
                        sourceUrl = DiscoverJsonHelper.safeOptString(obj, "permalink_url").trim()
                            .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                    )
                )
            }
            val hasMore = arr.length() >= limit
            return DiscoverPageResult(items, if (hasMore) offset + arr.length() else null, hasMore)
        }

        internal fun parsePlaylistsResponse(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverPlaylist> {
            val arr = extractArray(rawJson)
            val items = ArrayList<DiscoverPlaylist>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                val user = obj.optJSONObject("user")
                val tracks = obj.optJSONArray("tracks")?.let { parseTrackObjects(it) }.orEmpty()
                items.add(
                    DiscoverPlaylist(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = DiscoverJsonHelper.safeOptString(obj, "title").trim().ifBlank { "Playlist" },
                        ownerName = DiscoverJsonHelper.safeOptString(user, "username").trim().ifBlank { "SoundCloud Curator" },
                        artworkUrl = DiscoverJsonHelper.safeOptString(obj, "artwork_url").trim()
                            .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                        trackCount = obj.optInt("track_count", tracks.size),
                        description = DiscoverJsonHelper.safeOptString(obj, "description").trim().takeIf { it.isNotEmpty() },
                        embeddedTracks = tracks,
                        sourceUrl = DiscoverJsonHelper.safeOptString(obj, "permalink_url").trim()
                            .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                    )
                )
            }
            val hasMore = arr.length() >= limit
            return DiscoverPageResult(items, if (hasMore) offset + arr.length() else null, hasMore)
        }

        internal fun parseArtistsResponse(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> {
            val arr = extractArray(rawJson)
            val items = ArrayList<DiscoverArtist>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                items.add(
                    DiscoverArtist(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        name = DiscoverJsonHelper.safeOptString(obj, "username").trim().ifBlank { "Artist" },
                        handle = DiscoverJsonHelper.safeOptString(obj, "permalink").trim().takeIf { it.isNotEmpty() }?.let { "@$it" },
                        artworkUrl = DiscoverJsonHelper.safeOptString(obj, "avatar_url").trim()
                            .replace("-large.", "-t500x500.")
                            .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                        followerCount = obj.optLong("followers_count", 0L).coerceAtLeast(0L),
                        trackCount = obj.optInt("track_count", 0).coerceAtLeast(0),
                        bio = DiscoverJsonHelper.safeOptString(obj, "description").trim().takeIf { it.isNotEmpty() },
                        location = DiscoverJsonHelper.safeOptString(obj, "city").trim().takeIf { it.isNotEmpty() },
                        isVerified = obj.optBoolean("verified", false),
                        sourceUrl = DiscoverJsonHelper.safeOptString(obj, "permalink_url").trim()
                            .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                    )
                )
            }
            val hasMore = arr.length() >= limit
            return DiscoverPageResult(items, if (hasMore) offset + arr.length() else null, hasMore)
        }

        private fun extractArray(rawJson: String): JSONArray {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) throw DiscoverException.ApiError(502, "SoundCloud returned an empty response.")
            return if (trimmed.startsWith("[")) {
                try {
                    JSONArray(trimmed)
                } catch (e: Exception) {
                    throw DiscoverException.ApiError(502, "SoundCloud returned an unexpected array format.", e)
                }
            } else {
                DiscoverJsonHelper.parseObjectOrThrow(trimmed, "SoundCloud").optJSONArray("collection") ?: JSONArray()
            }
        }
    }
}
