package com.novamusic.player.data.discover

import org.json.JSONArray
import java.net.URLEncoder

/**
 * Optional metadata-only Spotify Web API v1 adapter.
 *
 * - Strictly discovery metadata only (tracks, artists, albums, playlists).
 * - NEVER exposes audio stream URLs, NEVER exposes download URLs, NEVER feeds ExoPlayer,
 *   and NEVER attempts to bypass Spotify Premium or DRM.
 * - Requires a valid OAuth bearer token configured externally via `SPOTIFY_CLIENT_ID`
 *   (or server-side token exchange proxy).
 */
class SpotifyDiscoverProvider(
    private val accessToken: String,
    private val httpClient: DiscoverHttpClient,
    private val baseUrl: String = BASE_URL
) : DiscoverMusicProvider {

    private val cleanToken = accessToken.trim()
    private val cleanBase = baseUrl.trim().trimEnd('/').ifBlank { BASE_URL }

    override val info: DiscoverProviderInfo = DiscoverProviderInfo(
        id = PROVIDER_ID,
        displayName = "Spotify",
        attributionText = "Metadata discovery only via Spotify Web API (opens in Spotify; no in-app audio extraction).",
        requiresUserApiKey = true,
        isConfigured = cleanToken.isNotBlank() && DiscoverUrlValidator.isSafeHttpsUrl(cleanBase),
        setupInstructions = if (cleanToken.isBlank()) {
            "Configure SPOTIFY_CLIENT_ID / OAuth bearer token via server-side proxy or env to enable metadata-only Spotify discovery."
        } else {
            null
        },
        supportsDownloads = false,
        metadataOnly = true
    )

    private fun authHeaders(): Map<String, String> =
        if (cleanToken.isNotBlank()) mapOf("Authorization" to "Bearer $cleanToken") else emptyMap()

    private fun ensureConfigured() {
        if (!info.isConfigured) {
            throw DiscoverException.ProviderNotConfigured(
                info.setupInstructions ?: "Spotify API credentials are not configured."
            )
        }
    }

    override suspend fun fetchFeaturedTracks(limit: Int): List<DiscoverTrack> =
        searchTracks("moroccan rap", DiscoverCategory.MOROCCAN_RAP, limit, 0).items

    override suspend fun fetchTrendingTracks(
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> =
        searchTracks(category.searchKeyword.ifBlank { "trending" }, category, limit, offset)

    override suspend fun fetchPopularAlbums(limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
        ensureConfigured()
        val url = buildUrl(
            "/browse/new-releases",
            mapOf("limit" to limit.coerceIn(1, 30).toString(), "offset" to offset.coerceAtLeast(0).toString())
        )
        return parseAlbumsResponse(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun fetchPopularArtists(limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> =
        searchArtists("hip hop", limit, offset)

    override suspend fun fetchNewReleases(limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> =
        searchTracks("new release", DiscoverCategory.NEW_RELEASES, limit, offset)

    override suspend fun fetchAlbumTracks(album: DiscoverAlbum): List<DiscoverTrack> {
        ensureConfigured()
        val url = buildUrl("/albums/${encPath(album.externalId)}/tracks", mapOf("limit" to "50"))
        val root = DiscoverJsonHelper.parseObjectOrThrow(httpClient.getJson(url, authHeaders()), "Spotify")
        val arr = root.optJSONArray("items") ?: JSONArray()
        return parseTrackObjects(arr, fallbackAlbum = album.title, fallbackAlbumId = album.externalId, fallbackArtwork = album.artworkUrl)
    }

    override suspend fun fetchArtistTracks(
        artist: DiscoverArtist,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val url = buildUrl("/artists/${encPath(artist.externalId)}/top-tracks", mapOf("market" to "MA"))
        val root = DiscoverJsonHelper.parseObjectOrThrow(httpClient.getJson(url, authHeaders()), "Spotify")
        val arr = root.optJSONArray("tracks") ?: JSONArray()
        return DiscoverPageResult(parseTrackObjects(arr), null, false)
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
        val q = query.trim().ifBlank { category.searchKeyword.ifBlank { "music" } }
        val url = buildUrl(
            "/search",
            mapOf("q" to q, "type" to "track", "limit" to limit.coerceIn(1, 50).toString(), "offset" to offset.coerceAtLeast(0).toString())
        )
        return parseTracksSearchResponse(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun searchAlbums(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
        ensureConfigured()
        val url = buildUrl(
            "/search",
            mapOf("q" to query.trim().ifBlank { "album" }, "type" to "album", "limit" to limit.coerceIn(1, 30).toString(), "offset" to offset.coerceAtLeast(0).toString())
        )
        return parseAlbumsResponse(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun searchPlaylists(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverPlaylist> {
        ensureConfigured()
        val url = buildUrl(
            "/search",
            mapOf("q" to query.trim().ifBlank { "playlist" }, "type" to "playlist", "limit" to limit.coerceIn(1, 30).toString(), "offset" to offset.coerceAtLeast(0).toString())
        )
        return parsePlaylistsResponse(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun searchArtists(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> {
        ensureConfigured()
        val url = buildUrl(
            "/search",
            mapOf("q" to query.trim().ifBlank { "artist" }, "type" to "artist", "limit" to limit.coerceIn(1, 30).toString(), "offset" to offset.coerceAtLeast(0).toString())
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
        const val PROVIDER_ID = "spotify"
        const val BASE_URL = "https://api.spotify.com/v1"

        internal fun parseTracksSearchResponse(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Spotify")
            val tracksObj = root.optJSONObject("tracks") ?: return DiscoverPageResult(emptyList(), null, false)
            val arr = tracksObj.optJSONArray("items") ?: JSONArray()
            val hasNext = DiscoverJsonHelper.safeOptString(tracksObj, "next").isNotBlank()
            return DiscoverPageResult(
                items = parseTrackObjects(arr),
                nextOffset = if (hasNext) offset + arr.length() else null,
                hasMore = hasNext
            )
        }

        private fun parseTrackObjects(
            arr: JSONArray,
            fallbackAlbum: String = "Single",
            fallbackAlbumId: String = "",
            fallbackArtwork: String? = null
        ): List<DiscoverTrack> {
            val out = ArrayList<DiscoverTrack>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                val artistsArr = obj.optJSONArray("artists")
                val primaryArtist = artistsArr?.optJSONObject(0)
                val artistNames = buildList {
                    if (artistsArr != null) {
                        for (j in 0 until artistsArr.length()) {
                            val name = DiscoverJsonHelper.safeOptString(artistsArr.optJSONObject(j), "name").trim()
                            if (name.isNotEmpty()) add(name)
                        }
                    }
                }.joinToString(", ").ifBlank { "Unknown Artist" }

                val albumObj = obj.optJSONObject("album")
                val artwork = extractFirstImage(albumObj?.optJSONArray("images")) ?: fallbackArtwork
                val spotifyUrl = DiscoverJsonHelper.safeOptString(obj.optJSONObject("external_urls"), "spotify")
                    .trim()
                    .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }

                // Metadata-only: strictly NEVER expose streamUrl, downloadUrl, or isDownloadAllowed.
                out.add(
                    DiscoverTrack(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = DiscoverJsonHelper.safeOptString(obj, "name").trim().ifBlank { "Untitled Track" },
                        artist = artistNames,
                        artistId = DiscoverJsonHelper.safeOptString(primaryArtist, "id").trim(),
                        album = DiscoverJsonHelper.safeOptString(albumObj, "name").trim().ifBlank { fallbackAlbum },
                        albumId = DiscoverJsonHelper.safeOptString(albumObj, "id").trim().ifBlank { fallbackAlbumId },
                        durationMs = obj.optLong("duration_ms", 0L).coerceAtLeast(0L),
                        genre = "Music",
                        artworkUrl = artwork,
                        streamUrl = null,
                        downloadUrl = null,
                        isDownloadAllowed = false,
                        licenseLabel = "Spotify (Open in app)",
                        licenseUrl = spotifyUrl,
                        releaseDate = DiscoverJsonHelper.safeOptString(albumObj, "release_date").trim().takeIf { it.isNotEmpty() },
                        playCount = obj.optLong("popularity", 0L).coerceAtLeast(0L),
                        mimeType = "audio/mpeg",
                        fileExtension = "mp3",
                        sourceUrl = spotifyUrl
                    )
                )
            }
            return out
        }

        internal fun parseAlbumsResponse(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Spotify")
            val albumsObj = root.optJSONObject("albums") ?: return DiscoverPageResult(emptyList(), null, false)
            val arr = albumsObj.optJSONArray("items") ?: JSONArray()
            val items = ArrayList<DiscoverAlbum>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                val primaryArtist = obj.optJSONArray("artists")?.optJSONObject(0)
                items.add(
                    DiscoverAlbum(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = DiscoverJsonHelper.safeOptString(obj, "name").trim().ifBlank { "Album" },
                        artist = DiscoverJsonHelper.safeOptString(primaryArtist, "name").trim().ifBlank { "Unknown Artist" },
                        artistId = DiscoverJsonHelper.safeOptString(primaryArtist, "id").trim(),
                        artworkUrl = extractFirstImage(obj.optJSONArray("images")),
                        releaseDate = DiscoverJsonHelper.safeOptString(obj, "release_date").trim().takeIf { it.isNotEmpty() },
                        trackCount = obj.optInt("total_tracks", 0),
                        genre = DiscoverJsonHelper.safeOptString(obj, "album_type").trim().ifBlank { "Album" },
                        sourceUrl = DiscoverJsonHelper.safeOptString(obj.optJSONObject("external_urls"), "spotify")
                            .trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                    )
                )
            }
            val hasNext = DiscoverJsonHelper.safeOptString(albumsObj, "next").isNotBlank()
            return DiscoverPageResult(items, if (hasNext) offset + arr.length() else null, hasNext)
        }

        internal fun parsePlaylistsResponse(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverPlaylist> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Spotify")
            val plObj = root.optJSONObject("playlists") ?: return DiscoverPageResult(emptyList(), null, false)
            val arr = plObj.optJSONArray("items") ?: JSONArray()
            val items = ArrayList<DiscoverPlaylist>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                items.add(
                    DiscoverPlaylist(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = DiscoverJsonHelper.safeOptString(obj, "name").trim().ifBlank { "Playlist" },
                        ownerName = DiscoverJsonHelper.safeOptString(obj.optJSONObject("owner"), "display_name").trim().ifBlank { "Spotify" },
                        artworkUrl = extractFirstImage(obj.optJSONArray("images")),
                        trackCount = obj.optJSONObject("tracks")?.optInt("total", 0) ?: 0,
                        description = DiscoverJsonHelper.safeOptString(obj, "description").trim().takeIf { it.isNotEmpty() },
                        sourceUrl = DiscoverJsonHelper.safeOptString(obj.optJSONObject("external_urls"), "spotify")
                            .trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                    )
                )
            }
            val hasNext = DiscoverJsonHelper.safeOptString(plObj, "next").isNotBlank()
            return DiscoverPageResult(items, if (hasNext) offset + arr.length() else null, hasNext)
        }

        internal fun parseArtistsResponse(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Spotify")
            val artistsObj = root.optJSONObject("artists") ?: return DiscoverPageResult(emptyList(), null, false)
            val arr = artistsObj.optJSONArray("items") ?: JSONArray()
            val items = ArrayList<DiscoverArtist>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                items.add(
                    DiscoverArtist(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        name = DiscoverJsonHelper.safeOptString(obj, "name").trim().ifBlank { "Artist" },
                        handle = null,
                        artworkUrl = extractFirstImage(obj.optJSONArray("images")),
                        followerCount = obj.optJSONObject("followers")?.optLong("total", 0L)?.coerceAtLeast(0L) ?: 0L,
                        isVerified = false,
                        sourceUrl = DiscoverJsonHelper.safeOptString(obj.optJSONObject("external_urls"), "spotify")
                            .trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                    )
                )
            }
            val hasNext = DiscoverJsonHelper.safeOptString(artistsObj, "next").isNotBlank()
            return DiscoverPageResult(items, if (hasNext) offset + arr.length() else null, hasNext)
        }

        private fun extractFirstImage(images: JSONArray?): String? {
            if (images == null || images.length() == 0) return null
            val url = DiscoverJsonHelper.safeOptString(images.optJSONObject(0), "url").trim()
            return url.takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
        }
    }
}
