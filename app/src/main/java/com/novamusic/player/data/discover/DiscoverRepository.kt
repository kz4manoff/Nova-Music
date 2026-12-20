package com.novamusic.player.data.discover

import com.novamusic.player.data.model.Song
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.database.dao.DiscoverDao
import com.novamusic.player.database.entities.DiscoverTrackCacheEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates online discovery feeds, debounced/paginated search, artist profiles,
 * TTL caching, personalized recommendations, offline downloads, and local Song resolution.
 */
class DiscoverRepository(
    val provider: DiscoverMusicProvider,
    private val downloadManager: DiscoverDownloadManager,
    private val discoverDao: DiscoverDao,
    private val musicRepository: MusicRepository
) {
    private val providerInfo: DiscoverProviderInfo = provider.info
    private var cachedFeed: DiscoverFeed? = null
    private val searchCache = ConcurrentHashMap<String, Pair<Long, DiscoverSearchResults>>()

    val downloads: Flow<List<DiscoverDownloadItem>> = downloadManager.downloads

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

    suspend fun loadFeed(forceRefresh: Boolean = false): Result<DiscoverFeed> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val existing = cachedFeed
        if (!forceRefresh && existing != null && (now - existing.loadedAtMs) < FEED_CACHE_TTL_MS) {
            return@withContext Result.success(existing)
        }
        runCatching {
            coroutineScope {
                val featuredDef = async { runCatching { provider.fetchFeaturedTracks(limit = 8) }.getOrDefault(emptyList()) }
                val trendingDef = async { provider.fetchTrendingTracks(DiscoverCategory.ALL, limit = 20, offset = 0).items }
                val albumsDef = async { runCatching { provider.fetchPopularAlbums(limit = 12, offset = 0).items }.getOrDefault(emptyList()) }
                val artistsDef = async { runCatching { provider.fetchPopularArtists(limit = 12, offset = 0).items }.getOrDefault(emptyList()) }
                val newReleasesDef = async { runCatching { provider.fetchNewReleases(limit = 16, offset = 0).items }.getOrDefault(emptyList()) }
                val recDef = async { loadRecommendations() }

                val featured = featuredDef.await()
                val trending = trendingDef.await()
                val albums = albumsDef.await()
                val artists = artistsDef.await()
                val newReleases = newReleasesDef.await()
                val (recommended, basis) = recDef.await()

                val allTracks = DiscoverSearchEngine.deduplicateTracks(featured + trending + newReleases + recommended)
                cacheTracks(allTracks)

                DiscoverFeed(
                    providerInfo = providerInfo,
                    featured = featured.ifEmpty { trending.take(5) },
                    trendingTracks = trending,
                    popularAlbums = albums,
                    popularArtists = artists,
                    newReleases = newReleases,
                    recommended = recommended,
                    recommendationBasis = basis,
                    loadedAtMs = now
                ).also { cachedFeed = it }
            }
        }
    }

    suspend fun loadTrendingByCategory(
        category: DiscoverCategory,
        limit: Int = 20,
        offset: Int = 0
    ): Result<DiscoverPageResult<DiscoverTrack>> = withContext(Dispatchers.IO) {
        runCatching {
            val page = provider.fetchTrendingTracks(category = category, limit = limit, offset = offset)
            cacheTracks(page.items)
            page
        }
    }

    suspend fun search(
        query: String,
        scope: DiscoverSearchScope = DiscoverSearchScope.ALL,
        category: DiscoverCategory = DiscoverCategory.ALL,
        limit: Int = 25,
        offset: Int = 0
    ): Result<DiscoverSearchResults> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val cacheKey = "${trimmed.lowercase()}|${scope.name}|${category.name}|$offset|$limit"
        val now = System.currentTimeMillis()
        searchCache[cacheKey]?.let { (ts, cached) ->
            if (now - ts < SEARCH_CACHE_TTL_MS) return@withContext Result.success(cached)
        }

        runCatching {
            coroutineScope {
                val needSongs = scope == DiscoverSearchScope.ALL || scope == DiscoverSearchScope.SONGS
                val needArtists = scope == DiscoverSearchScope.ALL || scope == DiscoverSearchScope.ARTISTS
                val needAlbums = scope == DiscoverSearchScope.ALL || scope == DiscoverSearchScope.ALBUMS
                val needPlaylists = scope == DiscoverSearchScope.ALL || scope == DiscoverSearchScope.PLAYLISTS

                val songsDef = async {
                    if (needSongs) provider.searchTracks(trimmed, category, limit, offset)
                    else DiscoverPageResult(emptyList(), null, false)
                }
                val artistsDef = async {
                    if (needArtists && trimmed.isNotEmpty()) {
                        runCatching { provider.searchArtists(trimmed, limit = 16, offset = offset) }
                            .getOrDefault(DiscoverPageResult(emptyList(), null, false))
                    } else if (needArtists && category == DiscoverCategory.ALL) {
                        runCatching { provider.fetchPopularArtists(limit = 12, offset = offset) }
                            .getOrDefault(DiscoverPageResult(emptyList(), null, false))
                    } else {
                        DiscoverPageResult(emptyList(), null, false)
                    }
                }
                val albumsDef = async {
                    if (needAlbums && (trimmed.isNotEmpty() || offset == 0)) {
                        runCatching {
                            if (trimmed.isNotEmpty()) provider.searchAlbums(trimmed, limit = 16, offset = offset)
                            else provider.fetchPopularAlbums(limit = 12, offset = offset)
                        }.getOrDefault(DiscoverPageResult(emptyList(), null, false))
                    } else {
                        DiscoverPageResult(emptyList(), null, false)
                    }
                }
                val playlistsDef = async {
                    if (needPlaylists && trimmed.isNotEmpty()) {
                        runCatching { provider.searchPlaylists(trimmed, limit = 12, offset = offset) }
                            .getOrDefault(DiscoverPageResult(emptyList(), null, false))
                    } else {
                        DiscoverPageResult(emptyList(), null, false)
                    }
                }

                val songsPage = songsDef.await()
                val artistsPage = artistsDef.await()
                val albumsPage = albumsDef.await()
                val playlistsPage = playlistsDef.await()

                val rankedSongs = DiscoverSearchEngine.rankTracks(songsPage.items, trimmed)
                val rankedArtists = DiscoverSearchEngine.rankArtists(artistsPage.items, trimmed)
                val uniqueAlbums = DiscoverSearchEngine.deduplicateAlbums(albumsPage.items)
                val uniquePlaylists = DiscoverSearchEngine.deduplicatePlaylists(playlistsPage.items)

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
                    songsHasMore = songsPage.hasMore,
                    songsNextOffset = songsPage.nextOffset,
                    albumsHasMore = albumsPage.hasMore,
                    albumsNextOffset = albumsPage.nextOffset,
                    playlistsHasMore = playlistsPage.hasMore,
                    playlistsNextOffset = playlistsPage.nextOffset,
                    artistsHasMore = artistsPage.hasMore,
                    artistsNextOffset = artistsPage.nextOffset
                ).also { searchCache[cacheKey] = now to it }
            }
        }
    }

    suspend fun loadArtistProfile(
        artist: DiscoverArtist,
        trackLimit: Int = 40,
        offset: Int = 0
    ): Result<DiscoverArtistProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val profile = provider.fetchArtistProfile(artist, trackLimit = trackLimit, offset = offset)
            cacheTracks(profile.allTracks + profile.collaborations + profile.singles)
            profile
        }
    }

    suspend fun loadAlbumTracks(album: DiscoverAlbum): Result<List<DiscoverTrack>> = withContext(Dispatchers.IO) {
        runCatching {
            val tracks = provider.fetchAlbumTracks(album)
            cacheTracks(tracks)
            tracks
        }
    }

    suspend fun loadPlaylistTracks(playlist: DiscoverPlaylist): Result<List<DiscoverTrack>> = withContext(Dispatchers.IO) {
        runCatching {
            val tracks = provider.fetchPlaylistTracks(playlist)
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
        tracks.map { track ->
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

    private suspend fun loadRecommendations(): Pair<List<DiscoverTrack>, String?> {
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
            provider.fetchRecommendations(topGenres, topArtists, limit = 18)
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

    companion object {
        private const val FEED_CACHE_TTL_MS = 5 * 60 * 1000L
        private const val SEARCH_CACHE_TTL_MS = 2 * 60 * 1000L
    }
}
