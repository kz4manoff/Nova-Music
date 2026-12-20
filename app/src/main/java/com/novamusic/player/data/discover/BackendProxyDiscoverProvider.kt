package com.novamusic.player.data.discover

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Optional backend proxy adapter for deployments that keep music-provider API keys and rate limits
 * strictly server-side (e.g., Cloudflare Workers / Pages Functions).
 *
 * Expected HTTPS JSON endpoints under [baseUrl]:
 * - `GET /v1/discover/featured?limit=10`
 * - `GET /v1/discover/trending?category=hip_hop&limit=20&offset=0`
 * - `GET /v1/discover/albums?limit=12&offset=0`
 * - `GET /v1/discover/artists?limit=12&offset=0`
 * - `GET /v1/discover/new-releases?limit=16&offset=0`
 * - `GET /v1/discover/albums/{id}/tracks`
 * - `GET /v1/discover/playlists/{id}/tracks`
 * - `GET /v1/discover/artists/{id}/tracks?limit=40&offset=0`
 * - `GET /v1/discover/recommendations?genres=...&artists=...&limit=16`
 * - `GET /v1/discover/search/tracks?q=...&category=...&limit=20&offset=0`
 * - `GET /v1/discover/search/albums?q=...&limit=20&offset=0`
 * - `GET /v1/discover/search/playlists?q=...&limit=20&offset=0`
 * - `GET /v1/discover/search/artists?q=...&limit=20&offset=0`
 */
class BackendProxyDiscoverProvider(
    private val baseUrl: String,
    private val httpClient: DiscoverHttpClient
) : DiscoverMusicProvider {

    private val cleanBase = baseUrl.trim().trimEnd('/')

    override val info: DiscoverProviderInfo = DiscoverProviderInfo(
        id = PROVIDER_ID,
        displayName = "NOVA Discover",
        attributionText = "Served via configured NOVA backend proxy.",
        requiresUserApiKey = false,
        isConfigured = DiscoverUrlValidator.isSafeHttpsUrl(cleanBase),
        setupInstructions = if (!DiscoverUrlValidator.isSafeHttpsUrl(cleanBase)) {
            "Configure NOVA_DISCOVER_BACKEND_URL with an HTTPS backend proxy base URL."
        } else null
    )

    override suspend fun fetchFeaturedTracks(limit: Int): List<DiscoverTrack> =
        parseTracksPage(get("/v1/discover/featured", mapOf("limit" to "$limit")), limit, 0).items

    override suspend fun fetchTrendingTracks(
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> = parseTracksPage(
        get(
            "/v1/discover/trending",
            mapOf("category" to category.name.lowercase(), "limit" to "$limit", "offset" to "$offset")
        ),
        limit,
        offset
    )

    override suspend fun fetchPopularAlbums(limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> =
        parseAlbumsPage(get("/v1/discover/albums", mapOf("limit" to "$limit", "offset" to "$offset")), limit, offset)

    override suspend fun fetchPopularArtists(limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> =
        parseArtistsPage(get("/v1/discover/artists", mapOf("limit" to "$limit", "offset" to "$offset")), limit, offset)

    override suspend fun fetchNewReleases(limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> =
        parseTracksPage(get("/v1/discover/new-releases", mapOf("limit" to "$limit", "offset" to "$offset")), limit, offset)

    override suspend fun fetchAlbumTracks(album: DiscoverAlbum): List<DiscoverTrack> =
        parseTracksPage(get("/v1/discover/albums/${enc(album.externalId)}/tracks", emptyMap()), 50, 0).items

    override suspend fun fetchPlaylistTracks(playlist: DiscoverPlaylist): List<DiscoverTrack> =
        parseTracksPage(get("/v1/discover/playlists/${enc(playlist.externalId)}/tracks", emptyMap()), 50, 0).items

    override suspend fun fetchArtistTracks(
        artist: DiscoverArtist,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> = parseTracksPage(
        get(
            "/v1/discover/artists/${enc(artist.externalId)}/tracks",
            mapOf("limit" to "$limit", "offset" to "$offset")
        ),
        limit,
        offset
    )

    override suspend fun fetchRecommendations(
        preferredGenres: List<String>,
        preferredArtists: List<String>,
        limit: Int
    ): List<DiscoverTrack> = parseTracksPage(
        get(
            "/v1/discover/recommendations",
            mapOf(
                "genres" to preferredGenres.joinToString(","),
                "artists" to preferredArtists.joinToString(","),
                "limit" to "$limit"
            )
        ),
        limit,
        0
    ).items

    override suspend fun searchTracks(
        query: String,
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> = parseTracksPage(
        get(
            "/v1/discover/search/tracks",
            mapOf(
                "q" to query.trim(),
                "category" to category.name.lowercase(),
                "limit" to "$limit",
                "offset" to "$offset"
            )
        ),
        limit,
        offset
    )

    override suspend fun searchAlbums(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> =
        parseAlbumsPage(
            get("/v1/discover/search/albums", mapOf("q" to query.trim(), "limit" to "$limit", "offset" to "$offset")),
            limit,
            offset
        )

    override suspend fun searchPlaylists(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverPlaylist> =
        parsePlaylistsPage(
            get("/v1/discover/search/playlists", mapOf("q" to query.trim(), "limit" to "$limit", "offset" to "$offset")),
            limit,
            offset
        )

    override suspend fun searchArtists(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> =
        parseArtistsPage(
            get("/v1/discover/search/artists", mapOf("q" to query.trim(), "limit" to "$limit", "offset" to "$offset")),
            limit,
            offset
        )

    private suspend fun get(path: String, params: Map<String, String>): String {
        if (!info.isConfigured) {
            throw DiscoverException.ProviderNotConfigured(
                info.setupInstructions ?: "NOVA Discover backend proxy URL is not configured."
            )
        }
        val qs = if (params.isEmpty()) "" else {
            "?" + params.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        }
        return httpClient.getJson("$cleanBase$path$qs")
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun parseTracksPage(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("items") ?: root.optJSONArray("data") ?: JSONArray()
        val items = ArrayList<DiscoverTrack>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val streamUrl = obj.optString("streamUrl").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
            if (id.isEmpty() || streamUrl == null) continue
            val dlAllowed = obj.optBoolean("isDownloadAllowed", false)
            val dlUrl = if (dlAllowed) {
                obj.optString("downloadUrl").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
            } else null
            items.add(
                DiscoverTrack(
                    externalId = id,
                    providerId = obj.optString("providerId").ifBlank { PROVIDER_ID },
                    title = obj.optString("title").ifBlank { "Untitled Track" },
                    artist = obj.optString("artist").ifBlank { "Unknown Artist" },
                    artistId = obj.optString("artistId"),
                    album = obj.optString("album").ifBlank { "Single" },
                    albumId = obj.optString("albumId"),
                    durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                    genre = obj.optString("genre").ifBlank { "Music" },
                    artworkUrl = obj.optString("artworkUrl").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                    streamUrl = streamUrl,
                    downloadUrl = dlUrl,
                    isDownloadAllowed = dlAllowed && dlUrl != null,
                    licenseLabel = obj.optString("licenseLabel").takeIf { it.isNotBlank() },
                    licenseUrl = obj.optString("licenseUrl").takeIf { it.isNotBlank() },
                    releaseDate = obj.optString("releaseDate").takeIf { it.isNotBlank() },
                    playCount = obj.optLong("playCount", 0L).coerceAtLeast(0L),
                    mimeType = obj.optString("mimeType").ifBlank { "audio/mpeg" }
                )
            )
        }
        val hasMore = root.optBoolean("hasMore", arr.length() >= limit)
        return DiscoverPageResult(items, if (hasMore) offset + arr.length() else null, hasMore)
    }

    private fun parseAlbumsPage(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("items") ?: root.optJSONArray("data") ?: JSONArray()
        val items = ArrayList<DiscoverAlbum>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue
            items.add(
                DiscoverAlbum(
                    externalId = id,
                    providerId = obj.optString("providerId").ifBlank { PROVIDER_ID },
                    title = obj.optString("title").ifBlank { "Album" },
                    artist = obj.optString("artist").ifBlank { "Unknown Artist" },
                    artistId = obj.optString("artistId"),
                    artworkUrl = obj.optString("artworkUrl").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                    releaseDate = obj.optString("releaseDate").takeIf { it.isNotBlank() },
                    trackCount = obj.optInt("trackCount", 0),
                    genre = obj.optString("genre").ifBlank { "Album" }
                )
            )
        }
        val hasMore = root.optBoolean("hasMore", arr.length() >= limit)
        return DiscoverPageResult(items, if (hasMore) offset + arr.length() else null, hasMore)
    }

    private fun parsePlaylistsPage(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverPlaylist> {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("items") ?: root.optJSONArray("data") ?: JSONArray()
        val items = ArrayList<DiscoverPlaylist>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue
            items.add(
                DiscoverPlaylist(
                    externalId = id,
                    providerId = obj.optString("providerId").ifBlank { PROVIDER_ID },
                    title = obj.optString("title").ifBlank { "Playlist" },
                    ownerName = obj.optString("ownerName").ifBlank { obj.optString("artist").ifBlank { "NOVA Curator" } },
                    artworkUrl = obj.optString("artworkUrl").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                    trackCount = obj.optInt("trackCount", 0),
                    description = obj.optString("description").takeIf { it.isNotBlank() }
                )
            )
        }
        val hasMore = root.optBoolean("hasMore", arr.length() >= limit)
        return DiscoverPageResult(items, if (hasMore) offset + arr.length() else null, hasMore)
    }

    private fun parseArtistsPage(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("items") ?: root.optJSONArray("data") ?: JSONArray()
        val items = ArrayList<DiscoverArtist>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue
            items.add(
                DiscoverArtist(
                    externalId = id,
                    providerId = obj.optString("providerId").ifBlank { PROVIDER_ID },
                    name = obj.optString("name").ifBlank { "Artist" },
                    handle = obj.optString("handle").takeIf { it.isNotBlank() },
                    artworkUrl = obj.optString("artworkUrl").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                    followerCount = obj.optLong("followerCount", 0L),
                    trackCount = obj.optInt("trackCount", 0),
                    bio = obj.optString("bio").takeIf { it.isNotBlank() },
                    location = obj.optString("location").takeIf { it.isNotBlank() },
                    isVerified = obj.optBoolean("isVerified", false)
                )
            )
        }
        val hasMore = root.optBoolean("hasMore", arr.length() >= limit)
        return DiscoverPageResult(items, if (hasMore) offset + arr.length() else null, hasMore)
    }

    companion object {
        const val PROVIDER_ID = "nova_backend"
    }
}
