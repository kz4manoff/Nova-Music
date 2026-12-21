package com.novamusic.player.data.discover

import org.json.JSONArray
import java.net.URLEncoder

/**
 * Optional Audiomack API v1 adapter.
 *
 * - Strictly requires official API approval & consumer key (`AUDIOMACK_CONSUMER_KEY`).
 * - Never scrapes web pages or assumes tracks are streamable/downloadable.
 * - Reports an honest unconfigured / approval-required state when credentials are absent.
 */
class AudiomackDiscoverProvider(
    private val consumerKey: String,
    private val httpClient: DiscoverHttpClient,
    private val baseUrl: String = BASE_URL
) : DiscoverMusicProvider {

    private val cleanKey = consumerKey.trim()
    private val cleanBase = baseUrl.trim().trimEnd('/').ifBlank { BASE_URL }

    override val info: DiscoverProviderInfo = DiscoverProviderInfo(
        id = PROVIDER_ID,
        displayName = "Audiomack",
        attributionText = "Official Audiomack API v1 (requires partner approval & credentials).",
        requiresUserApiKey = true,
        isConfigured = cleanKey.isNotBlank() && DiscoverUrlValidator.isSafeHttpsUrl(cleanBase),
        setupInstructions = if (cleanKey.isBlank()) {
            "Audiomack API access requires official approval. Set AUDIOMACK_CONSUMER_KEY once approved."
        } else {
            null
        },
        supportsDownloads = true,
        metadataOnly = false
    )

    private fun ensureConfigured() {
        if (!info.isConfigured) {
            throw DiscoverException.ProviderNotConfigured(
                info.setupInstructions ?: "Audiomack API approval and credentials are required."
            )
        }
    }

    override suspend fun fetchFeaturedTracks(limit: Int): List<DiscoverTrack> =
        fetchTrendingTracks(DiscoverCategory.ALL, limit, 0).items

    override suspend fun fetchTrendingTracks(
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val pageNum = (offset / limit.coerceAtLeast(1)) + 1
        val url = buildUrl(
            "/music/trending",
            mapOf("limit" to limit.coerceIn(1, 50).toString(), "page" to pageNum.toString())
        )
        return parseTracksPage(httpClient.getJson(url), limit, offset)
    }

    override suspend fun fetchPopularAlbums(limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
        ensureConfigured()
        val pageNum = (offset / limit.coerceAtLeast(1)) + 1
        val url = buildUrl("/search", mapOf("q" to "album", "show" to "albums", "limit" to limit.coerceIn(1, 30).toString(), "page" to pageNum.toString()))
        return parseAlbumsPage(httpClient.getJson(url), limit, offset)
    }

    override suspend fun fetchPopularArtists(limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> =
        searchArtists("music", limit, offset)

    override suspend fun fetchNewReleases(limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val pageNum = (offset / limit.coerceAtLeast(1)) + 1
        val url = buildUrl("/music/recent", mapOf("limit" to limit.coerceIn(1, 40).toString(), "page" to pageNum.toString()))
        return parseTracksPage(httpClient.getJson(url), limit, offset)
    }

    override suspend fun fetchAlbumTracks(album: DiscoverAlbum): List<DiscoverTrack> {
        ensureConfigured()
        val url = buildUrl("/music/album/${encPath(album.externalId)}", emptyMap())
        return parseTracksPage(httpClient.getJson(url), 50, 0).items
    }

    override suspend fun fetchArtistTracks(
        artist: DiscoverArtist,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val pageNum = (offset / limit.coerceAtLeast(1)) + 1
        val url = buildUrl(
            "/artist/${encPath(artist.externalId)}/uploads",
            mapOf("limit" to limit.coerceIn(1, 50).toString(), "page" to pageNum.toString())
        )
        return parseTracksPage(httpClient.getJson(url), limit, offset)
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
        val pageNum = (offset / limit.coerceAtLeast(1)) + 1
        val q = query.trim().ifBlank { category.searchKeyword.ifBlank { "hip hop" } }
        val url = buildUrl(
            "/search",
            mapOf("q" to q, "show" to "songs", "limit" to limit.coerceIn(1, 50).toString(), "page" to pageNum.toString())
        )
        return parseTracksPage(httpClient.getJson(url), limit, offset)
    }

    override suspend fun searchAlbums(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
        ensureConfigured()
        val pageNum = (offset / limit.coerceAtLeast(1)) + 1
        val url = buildUrl(
            "/search",
            mapOf("q" to query.trim().ifBlank { "album" }, "show" to "albums", "limit" to limit.coerceIn(1, 30).toString(), "page" to pageNum.toString())
        )
        return parseAlbumsPage(httpClient.getJson(url), limit, offset)
    }

    override suspend fun searchArtists(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> {
        ensureConfigured()
        val pageNum = (offset / limit.coerceAtLeast(1)) + 1
        val url = buildUrl(
            "/search",
            mapOf("q" to query.trim().ifBlank { "artist" }, "show" to "artists", "limit" to limit.coerceIn(1, 30).toString(), "page" to pageNum.toString())
        )
        return parseArtistsPage(httpClient.getJson(url), limit, offset)
    }

    private fun buildUrl(path: String, params: Map<String, String>): String {
        val full = linkedMapOf("oauth_consumer_key" to cleanKey)
        full.putAll(params)
        val qs = full.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$cleanBase$path?$qs"
    }

    private fun encPath(raw: String): String = URLEncoder.encode(raw.trim(), "UTF-8").replace("+", "%20")

    companion object {
        const val PROVIDER_ID = "audiomack"
        const val BASE_URL = "https://api.audiomack.com/v1"

        internal fun parseTracksPage(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Audiomack")
            val results = root.optJSONArray("results") ?: root.optJSONArray("tracks") ?: JSONArray()
            val items = ArrayList<DiscoverTrack>(results.length())
            for (i in 0 until results.length()) {
                val obj = results.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue

                val rawStream = DiscoverJsonHelper.safeOptString(obj, "streaming_url").trim()
                val streamUrl = rawStream.takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                val downloadAllowed = obj.optBoolean("downloadable", false) && !obj.optBoolean("streaming_only", false)
                val rawDownload = DiscoverJsonHelper.safeOptString(obj, "download_url").trim()
                val downloadUrl = if (downloadAllowed && DiscoverUrlValidator.isSafeHttpsUrl(rawDownload)) rawDownload else null
                val sourceUrl = DiscoverJsonHelper.safeOptString(obj, "url_slug").trim().takeIf { it.isNotEmpty() }
                    ?.let { slug ->
                        val artistSlug = DiscoverJsonHelper.safeOptString(obj.optJSONObject("uploader"), "url_slug").trim()
                        if (artistSlug.isNotEmpty()) "https://audiomack.com/$artistSlug/song/$slug" else null
                    }
                    ?: DiscoverJsonHelper.safeOptString(obj, "permalink_url").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }

                val artistName = DiscoverJsonHelper.safeOptString(obj, "artist").trim()
                    .ifBlank { DiscoverJsonHelper.safeOptString(obj.optJSONObject("uploader"), "name").trim() }
                    .ifBlank { "Unknown Artist" }

                items.add(
                    DiscoverTrack(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = DiscoverJsonHelper.safeOptString(obj, "title").trim().ifBlank { "Untitled Track" },
                        artist = artistName,
                        artistId = DiscoverJsonHelper.safeOptString(obj.optJSONObject("uploader"), "id").trim(),
                        album = DiscoverJsonHelper.safeOptString(obj, "album").trim().ifBlank { "Single" },
                        albumId = "",
                        durationMs = obj.optLong("duration", 0L).coerceAtLeast(0L) * 1000L,
                        genre = DiscoverJsonHelper.safeOptString(obj, "genre").trim().ifBlank { "Music" },
                        artworkUrl = DiscoverJsonHelper.safeOptString(obj, "image").trim()
                            .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                        streamUrl = streamUrl,
                        downloadUrl = downloadUrl,
                        isDownloadAllowed = downloadAllowed && downloadUrl != null,
                        licenseLabel = "Audiomack Licensed",
                        licenseUrl = null,
                        releaseDate = DiscoverJsonHelper.safeOptString(obj, "released").trim().takeIf { it.isNotEmpty() },
                        playCount = obj.optLong("plays", 0L).coerceAtLeast(0L),
                        mimeType = "audio/mpeg",
                        fileExtension = "mp3",
                        sourceUrl = sourceUrl
                    )
                )
            }
            val hasMore = results.length() >= limit
            return DiscoverPageResult(items, if (hasMore) offset + results.length() else null, hasMore)
        }

        internal fun parseAlbumsPage(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Audiomack")
            val results = root.optJSONArray("results") ?: JSONArray()
            val items = ArrayList<DiscoverAlbum>(results.length())
            for (i in 0 until results.length()) {
                val obj = results.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                items.add(
                    DiscoverAlbum(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = DiscoverJsonHelper.safeOptString(obj, "title").trim().ifBlank { "Album" },
                        artist = DiscoverJsonHelper.safeOptString(obj, "artist").trim().ifBlank { "Unknown Artist" },
                        artistId = DiscoverJsonHelper.safeOptString(obj.optJSONObject("uploader"), "id").trim(),
                        artworkUrl = DiscoverJsonHelper.safeOptString(obj, "image").trim()
                            .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                        releaseDate = DiscoverJsonHelper.safeOptString(obj, "released").trim().takeIf { it.isNotEmpty() },
                        trackCount = obj.optInt("track_count", 0),
                        genre = DiscoverJsonHelper.safeOptString(obj, "genre").trim().ifBlank { "Album" }
                    )
                )
            }
            val hasMore = results.length() >= limit
            return DiscoverPageResult(items, if (hasMore) offset + results.length() else null, hasMore)
        }

        internal fun parseArtistsPage(rawJson: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Audiomack")
            val results = root.optJSONArray("results") ?: JSONArray()
            val items = ArrayList<DiscoverArtist>(results.length())
            for (i in 0 until results.length()) {
                val obj = results.optJSONObject(i) ?: continue
                val id = DiscoverJsonHelper.safeOptString(obj, "id").trim()
                if (id.isEmpty()) continue
                items.add(
                    DiscoverArtist(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        name = DiscoverJsonHelper.safeOptString(obj, "name").trim().ifBlank { "Artist" },
                        handle = DiscoverJsonHelper.safeOptString(obj, "url_slug").trim().takeIf { it.isNotEmpty() }?.let { "@$it" },
                        artworkUrl = DiscoverJsonHelper.safeOptString(obj, "image").trim()
                            .takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                        followerCount = obj.optLong("follow_count", 0L).coerceAtLeast(0L),
                        bio = DiscoverJsonHelper.safeOptString(obj, "bio").trim().takeIf { it.isNotEmpty() },
                        isVerified = obj.optBoolean("verified", false)
                    )
                )
            }
            val hasMore = results.length() >= limit
            return DiscoverPageResult(items, if (hasMore) offset + results.length() else null, hasMore)
        }
    }
}
