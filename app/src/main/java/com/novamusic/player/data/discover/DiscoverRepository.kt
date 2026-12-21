package com.novamusic.player.data.discover

import com.novamusic.player.data.model.Song
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.database.dao.DiscoverDao
import com.novamusic.player.database.entities.DiscoverTrackCacheEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates online discovery feeds, multi-provider debounced/paginated search,
 * artist profiles, TTL caching, in-flight request deduplication, personalized
 * recommendations, offline downloads, and local Song resolution.
 */
class DiscoverRepository(
    val provider: DiscoverMusicProvider,
    private val downloadManager: DiscoverDownloadManager,
    private val discoverDao: DiscoverDao,
    private val musicRepository: MusicRepository,
    val providerRegistry: DiscoverProviderRegistry? = null
) {
    private val providerInfo: DiscoverProviderInfo = provider.info
    private val feedMutex = Mutex()
    private var cachedFeed: DiscoverFeed? = null
    private var cachedFeedDisabledKey: String = ""
    private val searchCache = ConcurrentHashMap<String, Pair<Long, DiscoverSearchResults>>()
    private val inFlightSearches = ConcurrentHashMap<String, CompletableDeferred<Result<DiscoverSearchResults>>>()

    val downloads: Flow<List<DiscoverDownloadItem>> = downloadManager.downloads

    /** Recently discovered/cached playable tracks (backed by Room cache — zero schema migration). */
    fun observeRecentlyDiscovered(limit: Int = 16): Flow<List<DiscoverTrack>> =
        discoverDao.observeCachedTracks().map { entities ->
            entities.asSequence()
                .map { it.toTrack() }
                .filter { it.providerId != "youtube" && it.canStream }
                .distinctBy { "${it.providerId}:${it.externalId}" }
                .take(limit)
                .toList()
        }

    /** All cached or downloaded online tracks mapped to [Song] for Favorites/Playlists resolution. */
    val knownOnlineSongs: Flow<List<Song>> = combine(
        discoverDao.observeCachedTracks(),
        downloadManager.downloads
    ) { cached, dls ->
        val downloadMap = dls.filter { it.isAvailableOffline }.associateBy { it.songId }
        val result = LinkedHashMap<Long, Song>()
        for (dl in dls) {
            if (dl.isAvailableOffline) {
                result[dl.songId] = dl.toSong()
            }
        }
        for (entity in cached) {
            val localPath = downloadMap[entity.songId]?.localFilePath
            result.putIfAbsent(entity.songId, entity.toTrack().toSong(localFilePath = localPath))
        }
        result.values.toList()
    }

    fun getProviderStatuses(disabledProviderIds: Set<String>): List<DiscoverProviderStatus> =
        providerRegistry?.buildStatusList(disabledProviderIds) ?: listOf(
            DiscoverProviderStatus(
                id = provider.info.id,
                displayName = provider.info.displayName,
                description = provider.info.attributionText,
                availability = when {
                    provider.info.id in disabledProviderIds -> DiscoverProviderAvailability.DISABLED
                    !provider.info.isConfigured -> DiscoverProviderAvailability.NEEDS_CREDENTIALS
                    provider.info.metadataOnly -> DiscoverProviderAvailability.METADATA_ONLY
                    else -> DiscoverProviderAvailability.READY
                },
                isConfigured = provider.info.isConfigured,
                isEnabled = provider.info.id !in disabledProviderIds,
                supportsAudioStreaming = !provider.info.metadataOnly,
                supportsDownloads = provider.info.supportsDownloads,
                setupInstructions = provider.info.setupInstructions
            )
        )

    private fun resolveFeedProvider(disabledProviderIds: Set<String>): DiscoverMusicProvider {
        val registry = providerRegistry ?: return provider
        val active = registry.activeSearchProviders(disabledProviderIds)
        return active.firstOrNull { !it.info.metadataOnly }
            ?: active.firstOrNull()
            ?: UnconfiguredDiscoverProvider(
                DiscoverProviderInfo(
                    id = "unconfigured",
                    displayName = "All Audio Sources Disabled",
                    attributionText = "Enable Audius or another configured source in Discover Sources.",
                    requiresUserApiKey = false,
                    isConfigured = false,
                    setupInstructions = "Open Sources in Discover and enable at least one audio provider (such as Audius)."
                )
            )
    }

    private fun resolveEntityProvider(providerId: String): DiscoverMusicProvider =
        providerRegistry?.findAudioProviderById(providerId) ?: provider

    suspend fun loadFeed(
        forceRefresh: Boolean = false,
        disabledProviderIds: Set<String> = emptySet()
    ): Result<DiscoverFeed> = withContext(Dispatchers.IO) {
        val activeProvider = resolveFeedProvider(disabledProviderIds)
        val disabledKey = disabledProviderIds.sorted().joinToString(",")
        feedMutex.withLock {
            val now = System.currentTimeMillis()
            val existing = cachedFeed
            if (!forceRefresh && existing != null &&
                cachedFeedDisabledKey == disabledKey &&
                (now - existing.loadedAtMs) < FEED_CACHE_TTL_MS
            ) {
                return@withContext Result.success(existing)
            }
            if (!activeProvider.info.isConfigured) {
                return@withContext Result.failure(
                    DiscoverException.ProviderNotConfigured(
                        activeProvider.info.setupInstructions ?: "No online audio provider is enabled."
                    )
                )
            }

            runCatching {
                coroutineScope {
                    val featuredDef = async {
                        runCatching { activeProvider.fetchFeaturedTracks(limit = 8) }.getOrDefault(emptyList())
                    }
                    val trendingDef = async {
                        activeProvider.fetchTrendingTracks(DiscoverCategory.ALL, limit = 20, offset = 0).items
                    }
                    val albumsDef = async {
                        runCatching { activeProvider.fetchPopularAlbums(limit = 12, offset = 0).items }.getOrDefault(emptyList())
                    }
                    val artistsDef = async {
                        runCatching { activeProvider.fetchPopularArtists(limit = 12, offset = 0).items }.getOrDefault(emptyList())
                    }
                    val newReleasesDef = async {
                        runCatching { activeProvider.fetchNewReleases(limit = 16, offset = 0).items }.getOrDefault(emptyList())
                    }
                    val recDef = async { loadRecommendations(activeProvider) }

                    val featured = featuredDef.await()
                    val trending = trendingDef.await()
                    val albums = albumsDef.await()
                    val artists = artistsDef.await()
                    val newReleases = newReleasesDef.await()
                    val (recommended, basis) = recDef.await()

                    val allTracks = DiscoverSearchEngine.deduplicateTracks(featured + trending + newReleases + recommended)
                    cacheTracks(allTracks)
                    providerRegistry?.clearError(activeProvider.info.id)

                    DiscoverFeed(
                        providerInfo = activeProvider.info,
                        featured = featured.ifEmpty { trending.take(5) },
                        trendingTracks = trending,
                        popularAlbums = albums,
                        popularArtists = artists,
                        newReleases = newReleases,
                        recommended = recommended,
                        recommendationBasis = basis,
                        loadedAtMs = now
                    ).also {
                        cachedFeed = it
                        cachedFeedDisabledKey = disabledKey
                    }
                }
            }.onFailure { err ->
                providerRegistry?.recordError(activeProvider.info.id, err.message)
            }
        }
    }

    suspend fun loadTrendingByCategory(
        category: DiscoverCategory,
        limit: Int = 20,
        offset: Int = 0,
        disabledProviderIds: Set<String> = emptySet()
    ): Result<DiscoverPageResult<DiscoverTrack>> = withContext(Dispatchers.IO) {
        val activeProvider = resolveFeedProvider(disabledProviderIds)
        runCatching {
            val page = activeProvider.fetchTrendingTracks(category = category, limit = limit, offset = offset)
            cacheTracks(page.items)
            providerRegistry?.clearError(activeProvider.info.id)
            page
        }.onFailure { err ->
            providerRegistry?.recordError(activeProvider.info.id, err.message)
        }
    }

    suspend fun search(
        query: String,
        scope: DiscoverSearchScope = DiscoverSearchScope.ALL,
        category: DiscoverCategory = DiscoverCategory.ALL,
        limit: Int = 25,
        offset: Int = 0,
        disabledProviderIds: Set<String> = emptySet()
    ): Result<DiscoverSearchResults> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val disabledKey = disabledProviderIds.sorted().joinToString(",")
        val cacheKey = "${DiscoverSearchEngine.normalize(trimmed)}|${scope.name}|${category.name}|$offset|$limit|$disabledKey"
        val now = System.currentTimeMillis()
        searchCache[cacheKey]?.let { (ts, cached) ->
            if (now - ts < SEARCH_CACHE_TTL_MS) return@withContext Result.success(cached)
        }

        val activeProviders = providerRegistry?.activeSearchProviders(disabledProviderIds)
            ?: listOf(provider).filter { it.info.isConfigured && it.info.id !in disabledProviderIds }

        if (activeProviders.isEmpty()) {
            return@withContext Result.failure(
                DiscoverException.ProviderNotConfigured(
                    "All music sources are disabled or unconfigured. Enable a source in Discover Sources."
                )
            )
        }

        // Deduplicate concurrent identical requests.
        val deferred = CompletableDeferred<Result<DiscoverSearchResults>>()
        val existingInFlight = inFlightSearches.putIfAbsent(cacheKey, deferred)
        if (existingInFlight != null) {
            return@withContext existingInFlight.await()
        }

        try {
            val result = runCatching {
                coroutineScope {
                    val needSongs = scope == DiscoverSearchScope.ALL || scope == DiscoverSearchScope.SONGS
                    val needArtists = scope == DiscoverSearchScope.ALL || scope == DiscoverSearchScope.ARTISTS
                    val needAlbums = scope == DiscoverSearchScope.ALL || scope == DiscoverSearchScope.ALBUMS
                    val needPlaylists = scope == DiscoverSearchScope.ALL || scope == DiscoverSearchScope.PLAYLISTS

                    // Query each active provider in isolation so one failure never crashes Discover.
                    val perProviderResults = activeProviders.map { prov ->
                        async {
                            val songsRes = if (needSongs) {
                                runCatching { prov.searchTracks(trimmed, category, limit, offset) }
                            } else {
                                Result.success(DiscoverPageResult(emptyList(), null, false))
                            }
                            val artistsRes = if (needArtists && trimmed.isNotEmpty()) {
                                runCatching { prov.searchArtists(trimmed, limit = 14, offset = offset) }
                            } else if (needArtists && category == DiscoverCategory.ALL) {
                                runCatching { prov.fetchPopularArtists(limit = 12, offset = offset) }
                            } else {
                                Result.success(DiscoverPageResult(emptyList(), null, false))
                            }
                            val albumsRes = if (needAlbums && (trimmed.isNotEmpty() || offset == 0)) {
                                runCatching {
                                    if (trimmed.isNotEmpty()) prov.searchAlbums(trimmed, limit = 14, offset = offset)
                                    else prov.fetchPopularAlbums(limit = 12, offset = offset)
                                }
                            } else {
                                Result.success(DiscoverPageResult(emptyList(), null, false))
                            }
                            val playlistsRes = if (needPlaylists && trimmed.isNotEmpty()) {
                                runCatching { prov.searchPlaylists(trimmed, limit = 12, offset = offset) }
                            } else {
                                Result.success(DiscoverPageResult(emptyList(), null, false))
                            }

                            val firstErr = songsRes.exceptionOrNull()
                                ?: artistsRes.exceptionOrNull()
                                ?: albumsRes.exceptionOrNull()
                                ?: playlistsRes.exceptionOrNull()
                            if (firstErr != null && songsRes.isFailure) {
                                providerRegistry?.recordError(prov.info.id, firstErr.message)
                            } else {
                                providerRegistry?.clearError(prov.info.id)
                            }
                            ProviderSearchBucket(
                                songs = songsRes.getOrNull() ?: DiscoverPageResult(emptyList(), null, false),
                                artists = artistsRes.getOrNull() ?: DiscoverPageResult(emptyList(), null, false),
                                albums = albumsRes.getOrNull() ?: DiscoverPageResult(emptyList(), null, false),
                                playlists = playlistsRes.getOrNull() ?: DiscoverPageResult(emptyList(), null, false),
                                primaryError = songsRes.exceptionOrNull()
                            )
                        }
                    }.awaitAll()

                    val combinedSongs = perProviderResults.flatMap { it.songs.items }
                    val combinedArtists = perProviderResults.flatMap { it.artists.items }
                    val combinedAlbums = perProviderResults.flatMap { it.albums.items }
                    val combinedPlaylists = perProviderResults.flatMap { it.playlists.items }

                    val allFailed = perProviderResults.all { it.primaryError != null } &&
                        combinedSongs.isEmpty() && combinedArtists.isEmpty() &&
                        combinedAlbums.isEmpty() && combinedPlaylists.isEmpty()
                    if (allFailed) {
                        throw perProviderResults.firstNotNullOfOrNull { it.primaryError }
                            ?: DiscoverException.ApiError(500, "Unable to load search results.")
                    }

                    val rankedSongs = DiscoverSearchEngine.rankTracks(combinedSongs, trimmed)
                    val rankedArtists = DiscoverSearchEngine.rankArtists(combinedArtists, trimmed)
                    val uniqueAlbums = DiscoverSearchEngine.deduplicateAlbums(combinedAlbums)
                    val uniquePlaylists = DiscoverSearchEngine.deduplicatePlaylists(combinedPlaylists)

                    val topResult = DiscoverSearchEngine.selectTopResult(
                        query = trimmed,
                        artists = rankedArtists,
                        songs = rankedSongs,
                        albums = uniqueAlbums,
                        playlists = uniquePlaylists
                    )

                    val primaryArtistName = (topResult as? DiscoverTopResult.ArtistResult)?.artist?.name ?: trimmed
                    val collabs = if (primaryArtistName.isNotBlank()) {
                        rankedSongs.filter { DiscoverSearchEngine.isCollaboration(it, primaryArtistName) }
                    } else {
                        emptyList()
                    }
                    val relatedArtists = if (topResult is DiscoverTopResult.ArtistResult) {
                        DiscoverSearchEngine.filterRelatedArtists(
                            candidates = rankedArtists,
                            targetArtistId = topResult.artist.externalId,
                            targetArtistName = topResult.artist.name,
                            limit = 10
                        )
                    } else {
                        emptyList()
                    }

                    cacheTracks(rankedSongs)

                    DiscoverSearchResults(
                        query = trimmed,
                        category = category,
                        topResult = topResult,
                        songs = rankedSongs,
                        artists = rankedArtists,
                        albums = uniqueAlbums,
                        playlists = uniquePlaylists,
                        collaborations = collabs,
                        relatedArtists = relatedArtists,
                        songsHasMore = perProviderResults.any { it.songs.hasMore },
                        songsNextOffset = perProviderResults.mapNotNull { it.songs.nextOffset }.maxOrNull(),
                        albumsHasMore = perProviderResults.any { it.albums.hasMore },
                        albumsNextOffset = perProviderResults.mapNotNull { it.albums.nextOffset }.maxOrNull(),
                        playlistsHasMore = perProviderResults.any { it.playlists.hasMore },
                        playlistsNextOffset = perProviderResults.mapNotNull { it.playlists.nextOffset }.maxOrNull(),
                        artistsHasMore = perProviderResults.any { it.artists.hasMore },
                        artistsNextOffset = perProviderResults.mapNotNull { it.artists.nextOffset }.maxOrNull()
                    ).also { searchCache[cacheKey] = now to it }
                }
            }
            deferred.complete(result)
            result
        } finally {
            inFlightSearches.remove(cacheKey, deferred)
        }
    }

    suspend fun loadArtistProfile(
        artist: DiscoverArtist,
        trackLimit: Int = 40,
        offset: Int = 0
    ): Result<DiscoverArtistProfile> = withContext(Dispatchers.IO) {
        val targetProvider = resolveEntityProvider(artist.providerId)
        runCatching {
            val profile = targetProvider.fetchArtistProfile(artist, trackLimit = trackLimit, offset = offset)
            cacheTracks(profile.allTracks + profile.collaborations + profile.singles)
            profile
        }
    }

    suspend fun loadAlbumTracks(album: DiscoverAlbum): Result<List<DiscoverTrack>> = withContext(Dispatchers.IO) {
        val targetProvider = resolveEntityProvider(album.providerId)
        runCatching {
            val tracks = targetProvider.fetchAlbumTracks(album)
            cacheTracks(tracks)
            tracks
        }
    }

    suspend fun loadPlaylistTracks(playlist: DiscoverPlaylist): Result<List<DiscoverTrack>> = withContext(Dispatchers.IO) {
        val targetProvider = resolveEntityProvider(playlist.providerId)
        runCatching {
            val tracks = targetProvider.fetchPlaylistTracks(playlist)
            cacheTracks(tracks)
            tracks
        }
    }

    suspend fun resolvePlayableSong(track: DiscoverTrack): Song = withContext(Dispatchers.IO) {
        discoverDao.upsertCachedTrack(DiscoverTrackCacheEntity.fromTrack(track))
        val localPath = downloadManager.getLocalFilePath(track.stableSongId)
        track.toSong(localFilePath = localPath)
    }

    suspend fun resolvePlayableSongs(tracks: List<DiscoverTrack>): List<Song> = withContext(Dispatchers.IO) {
        cacheTracks(tracks)
        tracks.filter { it.canStream || downloadManager.getLocalFilePath(it.stableSongId) != null }
            .map { track ->
                val localPath = downloadManager.getLocalFilePath(track.stableSongId)
                track.toSong(localFilePath = localPath)
            }
    }

    suspend fun startDownload(track: DiscoverTrack): Result<Unit> = withContext(Dispatchers.IO) {
        discoverDao.upsertCachedTrack(DiscoverTrackCacheEntity.fromTrack(track))
        downloadManager.startDownload(track)
    }

    fun cancelDownload(songId: Long) = downloadManager.cancelDownload(songId)

    suspend fun retryDownload(item: DiscoverDownloadItem): Result<Unit> = downloadManager.retryDownload(item)

    suspend fun deleteDownload(songId: Long) = downloadManager.deleteDownload(songId)

    suspend fun cacheTrack(track: DiscoverTrack) = withContext(Dispatchers.IO) {
        discoverDao.upsertCachedTrack(DiscoverTrackCacheEntity.fromTrack(track))
    }

    suspend fun totalDownloadedBytes(): Long = downloadManager.totalDownloadedBytes()

    private suspend fun cacheTracks(tracks: List<DiscoverTrack>) {
        if (tracks.isEmpty()) return
        val now = System.currentTimeMillis()
        runCatching {
            discoverDao.upsertCachedTracks(tracks.map { DiscoverTrackCacheEntity.fromTrack(it, now) })
        }
    }

    private suspend fun loadRecommendations(activeProvider: DiscoverMusicProvider): Pair<List<DiscoverTrack>, String?> {
        val historyMap = runCatching { musicRepository.getPlaybackHistoryMap() }.getOrDefault(emptyMap())
        val favoriteIds = runCatching { musicRepository.getFavoriteSongIdSet() }.getOrDefault(emptySet())
        val localSongs = musicRepository.allSongs.value.associateBy { it.id }

        val seedIds = (historyMap.entries.sortedByDescending { it.value.playCount }.map { it.key } + favoriteIds)
            .distinct()
            .take(40)
        if (seedIds.size < 2) {
            return emptyList<DiscoverTrack>() to null
        }

        val genreCounts = HashMap<String, Int>()
        val artistCounts = HashMap<String, Int>()
        for (id in seedIds) {
            val song = localSongs[id] ?: discoverDao.getCachedTrack(id)?.toTrack()?.toSong() ?: continue
            val weight = (historyMap[id]?.playCount ?: 1) + if (id in favoriteIds) 2 else 0
            val g = song.genre.trim()
            if (g.isNotBlank() && !g.equals("Unknown", true) && !g.equals("Music", true)) {
                genreCounts[g] = (genreCounts[g] ?: 0) + weight
            }
            val a = song.artist.trim()
            if (a.isNotBlank() && !a.equals("Unknown Artist", true) && !a.equals("<unknown>", true)) {
                artistCounts[a] = (artistCounts[a] ?: 0) + weight
            }
        }

        val topGenres = genreCounts.entries.sortedByDescending { it.value }.map { it.key }.take(3)
        val topArtists = artistCounts.entries.sortedByDescending { it.value }.map { it.key }.take(3)
        if (topGenres.isEmpty() && topArtists.isEmpty()) {
            return emptyList<DiscoverTrack>() to null
        }

        val rawRecs = runCatching {
            activeProvider.fetchRecommendations(topGenres, topArtists, limit = 18)
        }.getOrDefault(emptyList())
        val ranked = DiscoverSearchEngine.rankRecommendations(rawRecs, topGenres, topArtists)
        val basis = buildString {
            append("Based on your ")
            if (topArtists.isNotEmpty()) append(topArtists.first())
            if (topArtists.isNotEmpty() && topGenres.isNotEmpty()) append(" & ")
            if (topGenres.isNotEmpty()) append(topGenres.first())
            append(" listening")
        }
        return ranked to basis
    }

    private data class ProviderSearchBucket(
        val songs: DiscoverPageResult<DiscoverTrack>,
        val artists: DiscoverPageResult<DiscoverArtist>,
        val albums: DiscoverPageResult<DiscoverAlbum>,
        val playlists: DiscoverPageResult<DiscoverPlaylist>,
        val primaryError: Throwable?
    )

    companion object {
        private const val FEED_CACHE_TTL_MS = 5 * 60 * 1000L
        private const val SEARCH_CACHE_TTL_MS = 2 * 60 * 1000L
    }
}
