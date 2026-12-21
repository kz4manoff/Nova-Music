package com.novamusic.player.data.discover

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Legitimate Jamendo API v3.0 music provider.
 *
 * - Endpoint base: https://api.jamendo.com/v3.0
 * - Requires a developer `client_id` passed strictly via BuildConfig/env (never hardcoded).
 * - Strictly enforces `audiodownload_allowed` before exposing download URLs.
 * - Preserves Creative Commons `license_ccurl` attribution metadata on every track.
 */
class JamendoDiscoverProvider(
    private val clientId: String,
    private val httpClient: DiscoverHttpClient,
    private val baseUrl: String = BASE_URL
) : DiscoverMusicProvider {

    override val info: DiscoverProviderInfo = DiscoverProviderInfo(
        id = PROVIDER_ID,
        displayName = "Jamendo",
        attributionText = "Streaming powered by Jamendo API v3.0 (Creative Commons & artist-authorized catalog).",
        requiresUserApiKey = true,
        isConfigured = clientId.isNotBlank(),
        setupInstructions = if (clientId.isBlank()) {
            "Register a free app on developer.jamendo.com and pass NOVA_JAMENDO_CLIENT_ID via Gradle property or env var."
        } else {
            null
        }
    )

    override suspend fun fetchFeaturedTracks(limit: Int): List<DiscoverTrack> {
        ensureConfigured()
        val url = buildUrl(
            path = "/tracks/",
            params = mapOf(
                "limit" to limit.coerceIn(1, 30).toString(),
                "order" to "popularity_week",
                "featured" to "1",
                "audioformat" to "mp32",
                "include" to "musicinfo+licenses"
            )
        )
        return parseTracksPage(httpClient.getJson(url), requestedLimit = limit, offset = 0).items
            .ifEmpty { fetchTrendingTracks(DiscoverCategory.ALL, limit = limit, offset = 0).items }
    }

    override suspend fun fetchTrendingTracks(
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val params = linkedMapOf(
            "limit" to limit.coerceIn(1, 50).toString(),
            "offset" to offset.coerceAtLeast(0).toString(),
            "order" to "popularity_week",
            "audioformat" to "mp32",
            "include" to "musicinfo+licenses"
        )
        if (category != DiscoverCategory.ALL) {
            when (category) {
                DiscoverCategory.MOROCCAN -> params["search"] = "morocco"
                DiscoverCategory.MOROCCAN_RAP -> params["search"] = "morocco rap"
                DiscoverCategory.TRENDING -> { /* default popularity_week */ }
                DiscoverCategory.NEW_RELEASES -> params["order"] = "releasedate_desc"
                else -> if (category.jamendoTag.isNotBlank()) params["tags"] = category.jamendoTag
            }
        }
        return parseTracksPage(httpClient.getJson(buildUrl("/tracks/", params)), limit, offset)
    }

    override suspend fun fetchPopularAlbums(limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
        ensureConfigured()
        val url = buildUrl(
            path = "/albums/",
            params = mapOf(
                "limit" to limit.coerceIn(1, 40).toString(),
                "offset" to offset.coerceAtLeast(0).toString(),
                "order" to "popularity_week"
            )
        )
        return parseAlbumsPage(httpClient.getJson(url), limit, offset)
    }

    override suspend fun fetchPopularArtists(limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> {
        ensureConfigured()
        val url = buildUrl(
            path = "/artists/",
            params = mapOf(
                "limit" to limit.coerceIn(1, 40).toString(),
                "offset" to offset.coerceAtLeast(0).toString(),
                "order" to "popularity_week",
                "hasimage" to "true"
            )
        )
        return parseArtistsPage(httpClient.getJson(url), limit, offset)
    }

    override suspend fun fetchNewReleases(limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val url = buildUrl(
            path = "/tracks/",
            params = mapOf(
                "limit" to limit.coerceIn(1, 40).toString(),
                "offset" to offset.coerceAtLeast(0).toString(),
                "order" to "releasedate_desc",
                "audioformat" to "mp32",
                "include" to "musicinfo+licenses"
            )
        )
        return parseTracksPage(httpClient.getJson(url), limit, offset)
    }

    override suspend fun fetchAlbumTracks(album: DiscoverAlbum): List<DiscoverTrack> {
        ensureConfigured()
        val url = buildUrl(
            path = "/tracks/",
            params = mapOf(
                "album_id" to album.externalId,
                "limit" to "50",
                "audioformat" to "mp32",
                "include" to "musicinfo+licenses"
            )
        )
        return parseTracksPage(httpClient.getJson(url), 50, 0).items
    }

    override suspend fun fetchPlaylistTracks(playlist: DiscoverPlaylist): List<DiscoverTrack> {
        ensureConfigured()
        if (playlist.embeddedTracks.isNotEmpty()) return playlist.embeddedTracks
        val url = buildUrl(
            path = "/playlists/tracks/",
            params = mapOf(
                "id" to playlist.externalId,
                "limit" to "50",
                "audioformat" to "mp32",
                "include" to "musicinfo+licenses"
            )
        )
        return parsePlaylistTracksResponse(httpClient.getJson(url))
    }

    override suspend fun fetchArtistTracks(
        artist: DiscoverArtist,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val url = buildUrl(
            path = "/tracks/",
            params = mapOf(
                "artist_id" to artist.externalId,
                "limit" to limit.coerceIn(1, 50).toString(),
                "offset" to offset.coerceAtLeast(0).toString(),
                "order" to "popularity_total",
                "audioformat" to "mp32",
                "include" to "musicinfo+licenses"
            )
        )
        return parseTracksPage(httpClient.getJson(url), limit, offset)
    }

    override suspend fun fetchArtistProfile(
        artist: DiscoverArtist,
        trackLimit: Int,
        offset: Int
    ): DiscoverArtistProfile {
        ensureConfigured()
        val tracksPage = fetchArtistTracks(artist, limit = trackLimit, offset = offset)
        val enrichedArtist = runCatching {
            val infoUrl = buildUrl(
                path = "/artists/musicinfo/",
                params = mapOf("id" to artist.externalId)
            )
            parseArtistMusicInfo(httpClient.getJson(infoUrl), artist)
        }.getOrDefault(artist)

        val albumsPage = runCatching {
            val url = buildUrl(
                path = "/albums/",
                params = mapOf(
                    "artist_id" to artist.externalId,
                    "limit" to "30",
                    "order" to "releasedate_desc"
                )
            )
            parseAlbumsPage(httpClient.getJson(url), 30, 0).items
        }.getOrDefault(emptyList())

        val (albums, singles) = DiscoverSearchEngine.partitionReleases(tracksPage.items, albumsPage)
        val collabs = runCatching {
            searchTracks(artist.name, category = DiscoverCategory.ALL, limit = 25, offset = 0).items
                .filter { DiscoverSearchEngine.isCollaboration(it, artist.name) }
        }.getOrDefault(emptyList())
        val allCollabs = DiscoverSearchEngine.deduplicateTracks(
            tracksPage.items.filter { DiscoverSearchEngine.isCollaboration(it, artist.name) } + collabs
        )
        val popular = tracksPage.items.sortedByDescending { it.playCount }.take(10)
        val related = runCatching {
            val primaryGenre = tracksPage.items.firstOrNull { it.genre.isNotBlank() && it.genre != "Music" }?.genre
            val query = primaryGenre ?: artist.name.split(" ").firstOrNull().orEmpty()
            if (query.isBlank()) emptyList()
            else DiscoverSearchEngine.filterRelatedArtists(
                candidates = searchArtists(query, limit = 15, offset = 0).items,
                targetArtistId = artist.externalId,
                targetArtistName = artist.name,
                limit = 10
            )
        }.getOrDefault(emptyList())

        return DiscoverArtistProfile(
            artist = enrichedArtist,
            popularTracks = popular,
            allTracks = tracksPage.items,
            albumsAndEps = albums,
            singles = singles,
            collaborations = allCollabs,
            relatedArtists = related,
            hasMoreTracks = tracksPage.hasMore,
            nextTracksOffset = tracksPage.nextOffset
        )
    }

    override suspend fun fetchRecommendations(
        preferredGenres: List<String>,
        preferredArtists: List<String>,
        limit: Int
    ): List<DiscoverTrack> {
        ensureConfigured()
        val tagQuery = preferredGenres
            .map { it.lowercase().replace(Regex("[^a-z0-9]"), "") }
            .filter { it.isNotBlank() && it != "unknown" && it != "music" }
            .distinct()
            .take(3)
            .joinToString("+")
        if (tagQuery.isBlank() && preferredArtists.isEmpty()) return emptyList()

        val params = linkedMapOf(
            "limit" to limit.coerceIn(1, 30).toString(),
            "order" to "popularity_month",
            "audioformat" to "mp32",
            "include" to "musicinfo+licenses"
        )
        if (tagQuery.isNotBlank()) {
            params["fuzzytags"] = tagQuery
        } else {
            params["search"] = preferredArtists.first()
        }
        return parseTracksPage(httpClient.getJson(buildUrl("/tracks/", params)), limit, 0).items
    }

    override suspend fun searchTracks(
        query: String,
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        ensureConfigured()
        val params = linkedMapOf(
            "limit" to limit.coerceIn(1, 50).toString(),
            "offset" to offset.coerceAtLeast(0).toString(),
            "order" to "relevance",
            "audioformat" to "mp32",
            "include" to "musicinfo+licenses"
        )
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            params["search"] = trimmed
        }
        if (category != DiscoverCategory.ALL) {
            when (category) {
                DiscoverCategory.MOROCCAN -> params["search"] = listOf(trimmed, "morocco").filter { it.isNotBlank() }.joinToString(" ")
                DiscoverCategory.MOROCCAN_RAP -> params["search"] = listOf(trimmed, "morocco rap").filter { it.isNotBlank() }.joinToString(" ")
                DiscoverCategory.TRENDING -> params["order"] = "popularity_week"
                DiscoverCategory.NEW_RELEASES -> params["order"] = "releasedate_desc"
                else -> if (category.jamendoTag.isNotBlank()) params["tags"] = category.jamendoTag
            }
        }
        return parseTracksPage(httpClient.getJson(buildUrl("/tracks/", params)), limit, offset)
    }

    override suspend fun searchAlbums(
        query: String,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverAlbum> {
        ensureConfigured()
        val params = linkedMapOf(
            "limit" to limit.coerceIn(1, 40).toString(),
            "offset" to offset.coerceAtLeast(0).toString(),
            "order" to "popularity_total"
        )
        if (query.isNotBlank()) params["namesearch"] = query.trim()
        return parseAlbumsPage(httpClient.getJson(buildUrl("/albums/", params)), limit, offset)
    }

    override suspend fun searchPlaylists(
        query: String,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverPlaylist> {
        ensureConfigured()
        val params = linkedMapOf(
            "limit" to limit.coerceIn(1, 40).toString(),
            "offset" to offset.coerceAtLeast(0).toString()
        )
        if (query.isNotBlank()) params["namesearch"] = query.trim()
        return parsePlaylistsPage(httpClient.getJson(buildUrl("/playlists/", params)), limit, offset)
    }

    override suspend fun searchArtists(
        query: String,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverArtist> {
        ensureConfigured()
        val params = linkedMapOf(
            "limit" to limit.coerceIn(1, 40).toString(),
            "offset" to offset.coerceAtLeast(0).toString(),
            "order" to "popularity_total",
            "hasimage" to "true"
        )
        if (query.isNotBlank()) params["namesearch"] = query.trim()
        return parseArtistsPage(httpClient.getJson(buildUrl("/artists/", params)), limit, offset)
    }

    private fun ensureConfigured() {
        if (clientId.isBlank()) {
            throw DiscoverException.ProviderNotConfigured(
                info.setupInstructions ?: "Jamendo client_id is not configured."
            )
        }
    }

    private fun buildUrl(path: String, params: Map<String, String>): String {
        val base = baseUrl.trimEnd('/')
        val fullParams = linkedMapOf(
            "client_id" to clientId.trim(),
            "format" to "json"
        )
        fullParams.putAll(params)
        val qs = fullParams.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$base$path?$qs"
    }

    companion object {
        const val PROVIDER_ID = "jamendo"
        const val BASE_URL = "https://api.jamendo.com/v3.0"

        internal fun parseTracksPage(
            rawJson: String,
            requestedLimit: Int,
            offset: Int
        ): DiscoverPageResult<DiscoverTrack> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Jamendo")
            val headers = root.optJSONObject("headers")
            if (headers != null && headers.safeOptString("status") == "failed") {
                val errorMsg = headers.safeOptString("error_message").ifBlank { "Jamendo API request failed." }
                val code = headers.optInt("code", 400)
                throw DiscoverException.ApiError(httpCode = code, message = errorMsg)
            }
            val arr = root.optJSONArray("results") ?: JSONArray()
            val items = ArrayList<DiscoverTrack>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseTrackObject(obj)?.let { items.add(it) }
            }
            val rawCount = arr.length()
            val hasMore = rawCount >= requestedLimit
            return DiscoverPageResult(
                items = items,
                nextOffset = if (hasMore) offset + rawCount else null,
                hasMore = hasMore
            )
        }

        private fun parseTrackObject(obj: JSONObject): DiscoverTrack? {
            val id = obj.safeOptString("id").trim()
            val streamUrl = obj.safeOptString("audio").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
            if (id.isEmpty() || streamUrl == null) return null

            val downloadAllowed = obj.optBoolean("audiodownload_allowed", false)
            val downloadUrl = if (downloadAllowed) {
                obj.safeOptString("audiodownload").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
            } else {
                null
            }
            val musicInfo = obj.optJSONObject("musicinfo")
            val genres = musicInfo?.optJSONObject("tags")?.optJSONArray("genres")
            val primaryGenre = if (genres != null && genres.length() > 0 && !genres.isNull(0)) {
                (genres.optString(0, "") ?: "").trim()
                    .replaceFirstChar { it.uppercase() }
                    .ifBlank { "Music" }
            } else {
                "Music"
            }
            val licenseUrl = obj.safeOptString("license_ccurl").trim().takeIf { it.isNotEmpty() }
            val licenseLabel = deriveCcLabel(licenseUrl)

            return DiscoverTrack(
                externalId = id,
                providerId = PROVIDER_ID,
                title = obj.safeOptString("name").trim().ifBlank { "Untitled Track" },
                artist = obj.safeOptString("artist_name").trim().ifBlank { "Unknown Artist" },
                artistId = obj.safeOptString("artist_id").trim(),
                album = obj.safeOptString("album_name").trim().ifBlank { "Single" },
                albumId = obj.safeOptString("album_id").trim(),
                durationMs = obj.optLong("duration", 0L).coerceAtLeast(0L) * 1000L,
                genre = primaryGenre,
                artworkUrl = obj.safeOptString("album_image").ifBlank { obj.safeOptString("image") }
                    .trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                streamUrl = streamUrl,
                downloadUrl = downloadUrl,
                isDownloadAllowed = downloadAllowed && downloadUrl != null,
                licenseLabel = licenseLabel,
                licenseUrl = licenseUrl,
                releaseDate = obj.safeOptString("releasedate").trim().takeIf { it.isNotEmpty() },
                mimeType = "audio/mpeg",
                fileExtension = "mp3",
                sourceUrl = obj.safeOptString("shareurl").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
            )
        }

        internal fun parsePlaylistTracksResponse(rawJson: String): List<DiscoverTrack> {
            val root = JSONObject(rawJson)
            val results = root.optJSONArray("results") ?: JSONArray()
            val out = ArrayList<DiscoverTrack>()
            for (i in 0 until results.length()) {
                val pl = results.optJSONObject(i) ?: continue
                val tracks = pl.optJSONArray("tracks") ?: continue
                for (j in 0 until tracks.length()) {
                    val t = tracks.optJSONObject(j) ?: continue
                    parseTrackObject(t)?.let { out.add(it) }
                }
            }
            return out
        }

        internal fun parsePlaylistsPage(
            rawJson: String,
            requestedLimit: Int,
            offset: Int
        ): DiscoverPageResult<DiscoverPlaylist> {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("results") ?: JSONArray()
            val items = ArrayList<DiscoverPlaylist>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.safeOptString("id").trim()
                if (id.isEmpty()) continue
                items.add(
                    DiscoverPlaylist(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = obj.safeOptString("name").trim().ifBlank { "Playlist" },
                        ownerName = obj.safeOptString("user_name").trim().ifBlank { "Jamendo Curator" },
                        artworkUrl = obj.safeOptString("image").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                        trackCount = obj.optInt("tracks_count", 0)
                    )
                )
            }
            val hasMore = arr.length() >= requestedLimit
            return DiscoverPageResult(
                items = items,
                nextOffset = if (hasMore) offset + arr.length() else null,
                hasMore = hasMore
            )
        }

        internal fun parseArtistMusicInfo(rawJson: String, fallback: DiscoverArtist): DiscoverArtist {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("results") ?: return fallback
            val obj = arr.optJSONObject(0) ?: return fallback
            val musicInfo = obj.optJSONObject("musicinfo")
            val bioRaw = musicInfo?.optJSONObject("description")?.safeOptString("en")
                ?.replace(Regex("<[^>]*>"), " ")
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            val image = obj.safeOptString("image").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
            return fallback.copy(
                artworkUrl = image ?: fallback.artworkUrl,
                bio = bioRaw ?: fallback.bio
            )
        }

        internal fun parseAlbumsPage(
            rawJson: String,
            requestedLimit: Int,
            offset: Int
        ): DiscoverPageResult<DiscoverAlbum> {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("results") ?: JSONArray()
            val items = ArrayList<DiscoverAlbum>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.safeOptString("id").trim()
                if (id.isEmpty()) continue
                items.add(
                    DiscoverAlbum(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = obj.safeOptString("name").trim().ifBlank { "Album" },
                        artist = obj.safeOptString("artist_name").trim().ifBlank { "Unknown Artist" },
                        artistId = obj.safeOptString("artist_id").trim(),
                        artworkUrl = obj.safeOptString("image").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
                        releaseDate = obj.safeOptString("releasedate").trim().takeIf { it.isNotEmpty() },
                        trackCount = obj.optInt("tracks_count", 0),
                        genre = "Music"
                    )
                )
            }
            val hasMore = arr.length() >= requestedLimit
            return DiscoverPageResult(
                items = items,
                nextOffset = if (hasMore) offset + arr.length() else null,
                hasMore = hasMore
            )
        }

        internal fun parseArtistsPage(
            rawJson: String,
            requestedLimit: Int,
            offset: Int
        ): DiscoverPageResult<DiscoverArtist> {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("results") ?: JSONArray()
            val items = ArrayList<DiscoverArtist>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.safeOptString("id").trim()
                if (id.isEmpty()) continue
                items.add(
                    DiscoverArtist(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        name = obj.safeOptString("name").trim().ifBlank { "Artist" },
                        handle = obj.safeOptString("shorturl").trim().takeIf { it.isNotEmpty() },
                        artworkUrl = obj.safeOptString("image").trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                    )
                )
            }
            val hasMore = arr.length() >= requestedLimit
            return DiscoverPageResult(
                items = items,
                nextOffset = if (hasMore) offset + arr.length() else null,
                hasMore = hasMore
            )
        }

        private fun deriveCcLabel(licenseUrl: String?): String? {
            if (licenseUrl.isNullOrBlank()) return "Jamendo Licensed"
            val lower = licenseUrl.lowercase()
            return when {
                lower.contains("by-nc-nd") -> "CC BY-NC-ND"
                lower.contains("by-nc-sa") -> "CC BY-NC-SA"
                lower.contains("by-nc") -> "CC BY-NC"
                lower.contains("by-nd") -> "CC BY-ND"
                lower.contains("by-sa") -> "CC BY-SA"
                lower.contains("/licenses/by") -> "CC BY"
                else -> "Creative Commons"
            }
        }

        private fun JSONObject.safeOptString(key: String, fallback: String = ""): String {
            if (isNull(key)) return fallback
            return optString(key, fallback) ?: fallback
        }
    }
}
