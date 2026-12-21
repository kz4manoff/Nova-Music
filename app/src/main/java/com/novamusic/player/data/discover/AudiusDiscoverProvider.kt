package com.novamusic.player.data.discover

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Legitimate Audius API v1 music provider.
 *
 * - Official endpoint host: https://api.audius.co (public read/stream routes require `app_name`).
 * - Optional API key passed strictly via BuildConfig/env (never hardcoded).
 * - Filters out `is_stream_gated` and `is_unlisted` tracks so only authorized public streams play.
 * - Exposes download URL ONLY when `is_downloadable == true`. Never rips from `/stream`.
 */
class AudiusDiscoverProvider(
    private val httpClient: DiscoverHttpClient,
    private val apiHost: String = DiscoverProviderConfig.DEFAULT_AUDIUS_HOST,
    private val appName: String = DiscoverProviderConfig.DEFAULT_APP_NAME,
    private val apiKey: String = ""
) : DiscoverMusicProvider {

    private val cleanHost: String = apiHost.trim().trimEnd('/').ifBlank { DiscoverProviderConfig.DEFAULT_AUDIUS_HOST }

    override val info: DiscoverProviderInfo = DiscoverProviderInfo(
        id = PROVIDER_ID,
        displayName = "Audius",
        attributionText = "Streaming powered by Audius Open Music API v1 (artist-uploaded DRM-free catalog).",
        requiresUserApiKey = false,
        isConfigured = DiscoverUrlValidator.isSafeHttpsUrl(cleanHost),
        setupInstructions = null
    )

    private fun authHeaders(): Map<String, String> =
        if (apiKey.isNotBlank()) mapOf("X-API-Key" to apiKey.trim()) else emptyMap()

    override suspend fun fetchFeaturedTracks(limit: Int): List<DiscoverTrack> {
        val url = buildUrl(
            path = "/v1/tracks/trending",
            params = mapOf(
                "time" to "week",
                "limit" to limit.coerceIn(1, 25).toString()
            )
        )
        return parseTracksPage(
            rawJson = httpClient.getJson(url, authHeaders()),
            host = cleanHost,
            appName = appName,
            requestedLimit = limit,
            offset = 0
        ).items
    }

    override suspend fun fetchTrendingTracks(
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        if (category == DiscoverCategory.MOROCCAN ||
            category == DiscoverCategory.MOROCCAN_RAP ||
            category == DiscoverCategory.RAP ||
            category == DiscoverCategory.UNDERGROUND
        ) {
            return searchTracks(query = category.searchKeyword, category = DiscoverCategory.ALL, limit = limit, offset = offset)
        }
        if (category == DiscoverCategory.NEW_RELEASES) {
            return fetchNewReleases(limit = limit, offset = offset)
        }
        val params = linkedMapOf(
            "time" to "month",
            "limit" to limit.coerceIn(1, 50).toString(),
            "offset" to offset.coerceAtLeast(0).toString()
        )
        category.audiusGenre?.let { params["genre"] = it }
        val url = buildUrl("/v1/tracks/trending", params)
        return parseTracksPage(httpClient.getJson(url, authHeaders()), cleanHost, appName, limit, offset)
    }

    override suspend fun fetchPopularAlbums(limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> {
        val url = buildUrl(
            path = "/v1/playlists/trending",
            params = mapOf(
                "time" to "month",
                "limit" to limit.coerceIn(1, 40).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        val raw = runCatching { httpClient.getJson(url, authHeaders()) }
            .getOrElse {
                val fallback = buildUrl(
                    path = "/v1/playlists/search",
                    params = mapOf(
                        "query" to "album",
                        "limit" to limit.coerceIn(1, 40).toString(),
                        "offset" to offset.coerceAtLeast(0).toString()
                    )
                )
                httpClient.getJson(fallback, authHeaders())
            }
        return parseAlbumsPage(raw, cleanHost, appName, limit, offset)
    }

    override suspend fun fetchPopularArtists(limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> {
        val url = buildUrl(
            path = "/v1/users/search",
            params = mapOf(
                "query" to "music",
                "limit" to limit.coerceIn(1, 40).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        return parseArtistsPage(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    override suspend fun fetchNewReleases(limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> {
        val url = buildUrl(
            path = "/v1/tracks/trending",
            params = mapOf(
                "time" to "week",
                "limit" to limit.coerceIn(1, 40).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        val page = parseTracksPage(httpClient.getJson(url, authHeaders()), cleanHost, appName, limit, offset)
        val sorted = page.items.sortedByDescending { it.releaseDate.orEmpty() }
        return page.copy(items = sorted)
    }

    override suspend fun fetchAlbumTracks(album: DiscoverAlbum): List<DiscoverTrack> {
        if (album.embeddedTracks.isNotEmpty()) return album.embeddedTracks
        val url = buildUrl("/v1/playlists/${encodePathSegment(album.externalId)}/tracks", emptyMap())
        return parseTracksPage(httpClient.getJson(url, authHeaders()), cleanHost, appName, 50, 0).items
    }

    override suspend fun fetchPlaylistTracks(playlist: DiscoverPlaylist): List<DiscoverTrack> {
        if (playlist.embeddedTracks.isNotEmpty()) return playlist.embeddedTracks
        val url = buildUrl("/v1/playlists/${encodePathSegment(playlist.externalId)}/tracks", emptyMap())
        return parseTracksPage(httpClient.getJson(url, authHeaders()), cleanHost, appName, 50, 0).items
    }

    override suspend fun fetchArtistTracks(
        artist: DiscoverArtist,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        val url = buildUrl(
            path = "/v1/users/${encodePathSegment(artist.externalId)}/tracks",
            params = mapOf(
                "limit" to limit.coerceIn(1, 50).toString(),
                "offset" to offset.coerceAtLeast(0).toString(),
                "sort" to "plays"
            )
        )
        return parseTracksPage(httpClient.getJson(url, authHeaders()), cleanHost, appName, limit, offset)
    }

    override suspend fun fetchArtistProfile(
        artist: DiscoverArtist,
        trackLimit: Int,
        offset: Int
    ): DiscoverArtistProfile {
        val enrichedArtist = runCatching {
            val userUrl = buildUrl("/v1/users/${encodePathSegment(artist.externalId)}", emptyMap())
            parseSingleArtist(httpClient.getJson(userUrl, authHeaders())) ?: artist
        }.getOrDefault(artist)

        val tracksPage = fetchArtistTracks(enrichedArtist, limit = trackLimit, offset = offset)
        val userPlaylistsRaw = runCatching {
            val plUrl = buildUrl(
                path = "/v1/users/${encodePathSegment(enrichedArtist.externalId)}/playlists",
                params = mapOf("limit" to "30")
            )
            httpClient.getJson(plUrl, authHeaders())
        }.getOrNull()

        val albumsFromUser = userPlaylistsRaw?.let {
            parseAlbumsPage(it, cleanHost, appName, 30, 0, onlyAlbums = true).items
        }.orEmpty()
        val searchedAlbums = if (albumsFromUser.isEmpty()) {
            runCatching {
                searchAlbums(enrichedArtist.name, limit = 20, offset = 0).items
                    .filter { DiscoverSearchEngine.scoreTextMatch(it.artist, enrichedArtist.name) >= 70.0 }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val (albums, singles) = DiscoverSearchEngine.partitionReleases(
            tracksPage.items,
            albumsFromUser + searchedAlbums
        )

        val externalCollabs = runCatching {
            searchTracks(enrichedArtist.name, category = DiscoverCategory.ALL, limit = 25, offset = 0).items
                .filter { DiscoverSearchEngine.isCollaboration(it, enrichedArtist.name) }
        }.getOrDefault(emptyList())
        val collabs = DiscoverSearchEngine.deduplicateTracks(
            tracksPage.items.filter { DiscoverSearchEngine.isCollaboration(it, enrichedArtist.name) } + externalCollabs
        )

        val related = runCatching {
            val relUrl = buildUrl(
                path = "/v1/users/${encodePathSegment(enrichedArtist.externalId)}/related",
                params = mapOf("limit" to "12")
            )
            parseArtistsPage(httpClient.getJson(relUrl, authHeaders()), 12, 0).items
        }.getOrElse {
            val seed = tracksPage.items.firstOrNull { it.genre.isNotBlank() && it.genre != "Music" }?.genre
                ?: enrichedArtist.name
            runCatching {
                DiscoverSearchEngine.filterRelatedArtists(
                    candidates = searchArtists(seed, limit = 15, offset = 0).items,
                    targetArtistId = enrichedArtist.externalId,
                    targetArtistName = enrichedArtist.name,
                    limit = 10
                )
            }.getOrDefault(emptyList())
        }

        val popular = tracksPage.items.sortedByDescending { it.playCount }.take(10)
        return DiscoverArtistProfile(
            artist = enrichedArtist,
            popularTracks = popular,
            allTracks = tracksPage.items,
            albumsAndEps = albums,
            singles = singles,
            collaborations = collabs,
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
        val seedQuery = preferredArtists.firstOrNull { it.isNotBlank() && !it.equals("Unknown Artist", true) }
            ?: preferredGenres.firstOrNull { it.isNotBlank() && !it.equals("Unknown", true) && !it.equals("Music", true) }
            ?: return emptyList()
        return searchTracks(query = seedQuery, category = DiscoverCategory.ALL, limit = limit, offset = 0).items
    }

    override suspend fun searchTracks(
        query: String,
        category: DiscoverCategory,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverTrack> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() && category != DiscoverCategory.ALL) {
            return fetchTrendingTracks(category = category, limit = limit, offset = offset)
        }
        val effectiveQuery = trimmed.ifEmpty { category.searchKeyword.ifEmpty { "trending" } }
        val params = linkedMapOf(
            "query" to effectiveQuery,
            "limit" to limit.coerceIn(1, 50).toString(),
            "offset" to offset.coerceAtLeast(0).toString()
        )
        val url = buildUrl("/v1/tracks/search", params)
        val page = parseTracksPage(httpClient.getJson(url, authHeaders()), cleanHost, appName, limit, offset)
        val filtered = if (category != DiscoverCategory.ALL && category.audiusGenre != null && trimmed.isNotEmpty()) {
            val match = page.items.filter { it.genre.equals(category.audiusGenre, ignoreCase = true) }
            if (match.isNotEmpty()) match else page.items
        } else {
            page.items
        }
        return page.copy(items = filtered)
    }

    override suspend fun searchAlbums(
        query: String,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverAlbum> {
        val effectiveQuery = query.trim().ifEmpty { "album" }
        val url = buildUrl(
            path = "/v1/playlists/search",
            params = mapOf(
                "query" to effectiveQuery,
                "limit" to limit.coerceIn(1, 40).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        val raw = httpClient.getJson(url, authHeaders())
        val strictAlbums = parseAlbumsPage(raw, cleanHost, appName, limit, offset, onlyAlbums = true)
        return if (strictAlbums.items.isNotEmpty()) {
            strictAlbums
        } else {
            parseAlbumsPage(raw, cleanHost, appName, limit, offset, onlyAlbums = false)
        }
    }

    override suspend fun searchPlaylists(
        query: String,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverPlaylist> {
        val effectiveQuery = query.trim().ifEmpty { "mix" }
        val url = buildUrl(
            path = "/v1/playlists/search",
            params = mapOf(
                "query" to effectiveQuery,
                "limit" to limit.coerceIn(1, 40).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        return parsePlaylistsPage(httpClient.getJson(url, authHeaders()), cleanHost, appName, limit, offset)
    }

    override suspend fun searchArtists(
        query: String,
        limit: Int,
        offset: Int
    ): DiscoverPageResult<DiscoverArtist> {
        val effectiveQuery = query.trim().ifEmpty { "artist" }
        val url = buildUrl(
            path = "/v1/users/search",
            params = mapOf(
                "query" to effectiveQuery,
                "limit" to limit.coerceIn(1, 40).toString(),
                "offset" to offset.coerceAtLeast(0).toString()
            )
        )
        return parseArtistsPage(httpClient.getJson(url, authHeaders()), limit, offset)
    }

    private fun buildUrl(path: String, params: Map<String, String>): String {
        val fullParams = linkedMapOf("app_name" to appName)
        fullParams.putAll(params)
        val qs = fullParams.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$cleanHost$path?$qs"
    }

    private fun encodePathSegment(raw: String): String =
        URLEncoder.encode(raw.trim(), "UTF-8").replace("+", "%20")

    companion object {
        const val PROVIDER_ID = "audius"

        internal fun parseTracksPage(
            rawJson: String,
            host: String,
            appName: String,
            requestedLimit: Int,
            offset: Int
        ): DiscoverPageResult<DiscoverTrack> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Audius")
            val arr = root.optJSONArray("data") ?: JSONArray()
            val encodedApp = URLEncoder.encode(appName, "UTF-8")
            val cleanBase = host.trimEnd('/')
            val items = ArrayList<DiscoverTrack>(arr.length())

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("is_stream_gated", false) || obj.optBoolean("is_unlisted", false)) {
                    continue
                }
                val trackId = obj.safeOptString("id").trim()
                if (trackId.isEmpty()) continue
                val encodedId = URLEncoder.encode(trackId, "UTF-8")

                val user = obj.optJSONObject("user")
                val artworkObj = obj.optJSONObject("artwork")
                val artworkUrl = extractBestArtwork(artworkObj)

                val isDownloadable = obj.optBoolean("is_downloadable", false)
                val streamUrl = "$cleanBase/v1/tracks/$encodedId/stream?app_name=$encodedApp"
                val downloadUrl = if (isDownloadable) {
                    "$cleanBase/v1/tracks/$encodedId/download?app_name=$encodedApp"
                } else {
                    null
                }

                val permalink = obj.safeOptString("permalink").trim().takeIf { it.isNotEmpty() }
                    ?.let { path ->
                        if (path.startsWith("https://")) path else "https://audius.co/${path.trimStart('/')}"
                    }
                    ?.takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }

                items.add(
                    DiscoverTrack(
                        externalId = trackId,
                        providerId = PROVIDER_ID,
                        title = obj.safeOptString("title").trim().ifBlank { "Untitled Track" },
                        artist = user?.safeOptString("name")?.trim().orEmpty().ifBlank { "Unknown Artist" },
                        artistId = user?.safeOptString("id")?.trim().orEmpty(),
                        album = obj.safeOptString("genre").trim().ifBlank { "Single" },
                        albumId = "",
                        durationMs = obj.optLong("duration", 0L).coerceAtLeast(0L) * 1000L,
                        genre = obj.safeOptString("genre").trim().ifBlank { "Music" },
                        artworkUrl = artworkUrl,
                        streamUrl = streamUrl,
                        downloadUrl = downloadUrl,
                        isDownloadAllowed = isDownloadable,
                        licenseLabel = "Audius Open License",
                        licenseUrl = null,
                        releaseDate = obj.safeOptString("release_date").trim().takeIf { it.isNotEmpty() },
                        playCount = obj.optLong("play_count", 0L).coerceAtLeast(0L),
                        mimeType = "audio/mpeg",
                        fileExtension = "mp3",
                        sourceUrl = permalink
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

        internal fun parseAlbumsPage(
            rawJson: String,
            host: String,
            appName: String,
            requestedLimit: Int,
            offset: Int,
            onlyAlbums: Boolean = false
        ): DiscoverPageResult<DiscoverAlbum> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Audius")
            val arr = root.optJSONArray("data") ?: JSONArray()
            val items = ArrayList<DiscoverAlbum>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val isAlbum = obj.optBoolean("is_album", false)
                if (onlyAlbums && !isAlbum) continue
                val id = obj.safeOptString("id").trim()
                if (id.isEmpty()) continue
                val user = obj.optJSONObject("user")
                val artworkUrl = extractBestArtwork(obj.optJSONObject("artwork"))
                val embedded = obj.optJSONArray("tracks")?.let { tracksArr ->
                    val wrapper = JSONObject().put("data", tracksArr).toString()
                    parseTracksPage(wrapper, host, appName, tracksArr.length(), 0).items
                }.orEmpty()
                items.add(
                    DiscoverAlbum(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = obj.safeOptString("playlist_name").trim().ifBlank {
                            if (isAlbum) "Album" else "Playlist"
                        },
                        artist = user?.safeOptString("name")?.trim().orEmpty().ifBlank { "Audius Curator" },
                        artistId = user?.safeOptString("id")?.trim().orEmpty(),
                        artworkUrl = artworkUrl,
                        releaseDate = obj.safeOptString("release_date").trim().takeIf { it.isNotEmpty() },
                        trackCount = obj.optInt("track_count", embedded.size),
                        genre = if (isAlbum) "Album" else "Playlist",
                        embeddedTracks = embedded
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

        internal fun parsePlaylistsPage(
            rawJson: String,
            host: String,
            appName: String,
            requestedLimit: Int,
            offset: Int
        ): DiscoverPageResult<DiscoverPlaylist> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Audius")
            val arr = root.optJSONArray("data") ?: JSONArray()
            val items = ArrayList<DiscoverPlaylist>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("is_album", false)) continue
                val id = obj.safeOptString("id").trim()
                if (id.isEmpty()) continue
                val user = obj.optJSONObject("user")
                val artworkUrl = extractBestArtwork(obj.optJSONObject("artwork"))
                val embedded = obj.optJSONArray("tracks")?.let { tracksArr ->
                    val wrapper = JSONObject().put("data", tracksArr).toString()
                    parseTracksPage(wrapper, host, appName, tracksArr.length(), 0).items
                }.orEmpty()
                items.add(
                    DiscoverPlaylist(
                        externalId = id,
                        providerId = PROVIDER_ID,
                        title = obj.safeOptString("playlist_name").trim().ifBlank { "Playlist" },
                        ownerName = user?.safeOptString("name")?.trim().orEmpty().ifBlank { "Audius Curator" },
                        artworkUrl = artworkUrl,
                        trackCount = obj.optInt("track_count", embedded.size),
                        description = obj.safeOptString("description").trim().takeIf { it.isNotEmpty() },
                        embeddedTracks = embedded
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

        internal fun parseSingleArtist(rawJson: String): DiscoverArtist? {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Audius")
            val obj = root.optJSONObject("data") ?: return null
            return parseArtistObject(obj)
        }

        internal fun parseArtistsPage(
            rawJson: String,
            requestedLimit: Int,
            offset: Int
        ): DiscoverPageResult<DiscoverArtist> {
            val root = DiscoverJsonHelper.parseObjectOrThrow(rawJson, "Audius")
            val arr = root.optJSONArray("data") ?: JSONArray()
            val items = ArrayList<DiscoverArtist>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseArtistObject(obj)?.let { items.add(it) }
            }
            val hasMore = arr.length() >= requestedLimit
            return DiscoverPageResult(
                items = items,
                nextOffset = if (hasMore) offset + arr.length() else null,
                hasMore = hasMore
            )
        }

        private fun parseArtistObject(obj: JSONObject): DiscoverArtist? {
            val id = obj.safeOptString("id").trim()
            if (id.isEmpty()) return null
            val rawHandle = obj.safeOptString("handle").trim().takeIf { it.isNotEmpty() }
            return DiscoverArtist(
                externalId = id,
                providerId = PROVIDER_ID,
                name = obj.safeOptString("name").trim().ifBlank { "Artist" },
                handle = rawHandle?.let { "@$it" },
                artworkUrl = extractBestArtwork(obj.optJSONObject("profile_picture")),
                followerCount = obj.optLong("follower_count", 0L).coerceAtLeast(0L),
                trackCount = obj.optInt("track_count", 0).coerceAtLeast(0),
                bio = obj.safeOptString("bio").trim().takeIf { it.isNotEmpty() },
                location = obj.safeOptString("location").trim().takeIf { it.isNotEmpty() },
                isVerified = obj.optBoolean("is_verified", false),
                sourceUrl = rawHandle?.let { "https://audius.co/$it" }
            )
        }

        private fun extractBestArtwork(artworkObj: JSONObject?): String? {
            if (artworkObj == null) return null
            val candidates = listOf(
                artworkObj.safeOptString("1000x1000"),
                artworkObj.safeOptString("480x480"),
                artworkObj.safeOptString("150x150")
            )
            return candidates.map { it.trim() }.firstOrNull { DiscoverUrlValidator.isSafeHttpsUrl(it) }
        }

        private fun JSONObject.safeOptString(key: String, fallback: String = ""): String {
            if (isNull(key)) return fallback
            return optString(key, fallback) ?: fallback
        }
    }
}
