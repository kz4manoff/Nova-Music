package com.novamusic.player.data.youtube

import com.novamusic.player.data.model.Song
import com.novamusic.player.database.dao.DiscoverDao
import com.novamusic.player.database.entities.DiscoverTrackCacheEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates YouTube Data API v3 queries with:
 * - TTL in-memory caching + optional persistent JSON cache on disk (saves daily API quota)
 * - In-flight request deduplication (never fires duplicate calls for identical queries)
 * - Manual `nextPageToken` pagination
 * - Metadata-only persistence in Room (`discover_track_cache`) for NOVA MUSIC playlists & favorites
 */
class YouTubeRepository(
    private val apiService: YouTubeApiService,
    private val discoverDao: DiscoverDao? = null,
    private val cacheDir: File? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    val isConfigured: Boolean
        get() = apiService.isConfigured

    private val feedMutex = Mutex()
    private val searchCache = ConcurrentHashMap<String, CachedPage>()
    private val inFlightSearches = ConcurrentHashMap<String, CompletableDeferred<Result<YouTubeSearchPage>>>()
    private var cachedFeed: YouTubeFeed? = null

    private val _playbackRequest = MutableStateFlow<YouTubePlaybackRequest?>(null)
    val playbackRequest: StateFlow<YouTubePlaybackRequest?> = _playbackRequest.asStateFlow()

    data class CachedPage(
        val savedAtMs: Long,
        val page: YouTubeSearchPage
    )

    suspend fun loadDiscoverFeed(forceRefresh: Boolean = false): Result<YouTubeFeed> =
        withContext(Dispatchers.IO) {
            if (!apiService.isConfigured) {
                return@withContext Result.failure(YouTubeException.MissingApiKey())
            }
            feedMutex.withLock {
                val now = clockMs()
                val mem = cachedFeed
                if (!forceRefresh && mem != null && (now - mem.loadedAtMs) < FEED_CACHE_TTL_MS) {
                    return@withContext Result.success(mem.copy(fromCache = true))
                }
                if (!forceRefresh) {
                    val disk = readFeedFromDisk(now)
                    if (disk != null) {
                        cachedFeed = disk
                        return@withContext Result.success(disk.copy(fromCache = true))
                    }
                }

                runCatching {
                    val region = apiService.config.normalizedRegionCode
                    coroutineScope {
                        val trendingDef = async {
                            runCatching {
                                apiService.fetchTrendingMusic(regionCode = region, maxResults = 15)
                            }
                        }
                        val moroccanRapDef = async {
                            runCatching {
                                apiService.searchMusicVideos(
                                    query = "rap marocain official music video",
                                    maxResults = 12,
                                    order = YouTubeSearchOrder.RELEVANCE,
                                    regionCode = "MA"
                                )
                            }
                        }
                        val newMusicDef = async {
                            runCatching {
                                apiService.searchMusicVideos(
                                    query = "official music video new release 2025",
                                    maxResults = 10,
                                    order = YouTubeSearchOrder.DATE,
                                    regionCode = region
                                )
                            }
                        }
                        val moroccanArtistsDef = async {
                            runCatching {
                                apiService.searchMusicVideos(
                                    query = "Draganov OR ElGrandeToto OR Stormy OR Dizzy DROS official",
                                    maxResults = 12,
                                    order = YouTubeSearchOrder.VIEW_COUNT,
                                    regionCode = "MA"
                                )
                            }
                        }
                        val internationalDef = async {
                            runCatching {
                                apiService.fetchTrendingMusic(regionCode = "US", maxResults = 12)
                            }
                        }

                        val trendingRes = trendingDef.await()
                        val moroccanRapRes = moroccanRapDef.await()
                        val newMusicRes = newMusicDef.await()
                        val moroccanArtistsRes = moroccanArtistsDef.await()
                        val internationalRes = internationalDef.await()

                        val trending = trendingRes.getOrNull()?.items.orEmpty()
                        val moroccanRap = moroccanRapRes.getOrNull()?.items.orEmpty()
                        val newMusic = newMusicRes.getOrNull()?.items.orEmpty()
                        val moroccanArtists = moroccanArtistsRes.getOrNull()?.items.orEmpty()
                        val international = internationalRes.getOrNull()?.items.orEmpty()

                        val allEmpty = trending.isEmpty() && moroccanRap.isEmpty() &&
                            newMusic.isEmpty() && moroccanArtists.isEmpty() && international.isEmpty()
                        if (allEmpty) {
                            val primaryError = trendingRes.exceptionOrNull()
                                ?: moroccanRapRes.exceptionOrNull()
                                ?: newMusicRes.exceptionOrNull()
                                ?: moroccanArtistsRes.exceptionOrNull()
                                ?: internationalRes.exceptionOrNull()
                            throw primaryError ?: YouTubeException.ApiError(
                                httpCode = 500,
                                reason = null,
                                message = "No YouTube music results could be loaded right now."
                            )
                        }

                        val warnings = buildList {
                            listOf(
                                trendingRes.exceptionOrNull(),
                                moroccanRapRes.exceptionOrNull(),
                                newMusicRes.exceptionOrNull(),
                                moroccanArtistsRes.exceptionOrNull(),
                                internationalRes.exceptionOrNull()
                            ).filterNotNull().firstOrNull()?.let { err ->
                                add(
                                    if (err is YouTubeException.QuotaExceeded) {
                                        "Some sections couldn't refresh because the YouTube API quota was reached."
                                    } else {
                                        "Some YouTube sections are temporarily unavailable."
                                    }
                                )
                            }
                        }.firstOrNull()

                        val feed = YouTubeFeed(
                            trendingMusic = trending,
                            moroccanRap = moroccanRap,
                            newMusic = newMusic,
                            moroccanArtists = moroccanArtists,
                            internationalMusic = international,
                            loadedAtMs = now,
                            fromCache = false,
                            partialWarning = warnings
                        )
                        cachedFeed = feed
                        writeFeedToDisk(feed)
                        cacheMetadataInRoom(trending + moroccanRap + newMusic + moroccanArtists + international)
                        feed
                    }
                }.onFailure { err ->
                    // On quota/network failure, gracefully serve stale cached feed if available.
                    val stale = mem ?: readFeedFromDisk(now, ignoreTtl = true)
                    if (stale != null && (err is YouTubeException.QuotaExceeded || err is YouTubeException.NetworkError)) {
                        return@withContext Result.success(
                            stale.copy(
                                fromCache = true,
                                partialWarning = err.message
                            )
                        )
                    }
                }
            }
        }

    suspend fun search(
        query: String,
        category: YouTubeCategory = YouTubeCategory.ALL,
        order: YouTubeSearchOrder = YouTubeSearchOrder.RELEVANCE,
        pageToken: String? = null,
        maxResults: Int = 15,
        forceRefresh: Boolean = false
    ): Result<YouTubeSearchPage> = withContext(Dispatchers.IO) {
        if (!apiService.isConfigured) {
            return@withContext Result.failure(YouTubeException.MissingApiKey())
        }
        val effectiveQuery = buildEffectiveQuery(query, category)
        if (effectiveQuery.isBlank()) {
            return@withContext Result.success(YouTubeSearchPage(items = emptyList()))
        }

        val tokenKey = pageToken?.trim().orEmpty()
        val cacheKey = "${effectiveQuery.lowercase()}|${order.apiValue}|$maxResults|$tokenKey"
        val now = clockMs()

        if (!forceRefresh) {
            searchCache[cacheKey]?.let { entry ->
                if ((now - entry.savedAtMs) < SEARCH_CACHE_TTL_MS) {
                    return@withContext Result.success(entry.page.copy(fromCache = true))
                }
            }
        }

        // Deduplicate concurrent identical requests so we never spend double quota (200 units instead of 100).
        val newDeferred = CompletableDeferred<Result<YouTubeSearchPage>>()
        val existingDeferred = inFlightSearches.putIfAbsent(cacheKey, newDeferred)
        if (existingDeferred != null) {
            return@withContext existingDeferred.await()
        }

        try {
            val result = runCatching {
                val page = if (category == YouTubeCategory.TRENDING && query.isBlank()) {
                    apiService.fetchTrendingMusic(
                        regionCode = apiService.config.normalizedRegionCode,
                        maxResults = maxResults,
                        pageToken = pageToken
                    )
                } else {
                    apiService.searchMusicVideos(
                        query = effectiveQuery,
                        maxResults = maxResults,
                        pageToken = pageToken,
                        order = order
                    )
                }
                searchCache[cacheKey] = CachedPage(savedAtMs = clockMs(), page = page)
                cacheMetadataInRoom(page.items)
                page
            }
            newDeferred.complete(result)
            result
        } finally {
            inFlightSearches.remove(cacheKey, newDeferred)
        }
    }

    suspend fun cacheForPlaylist(item: YouTubeVideoItem) = withContext(Dispatchers.IO) {
        cacheMetadataInRoom(listOf(item))
    }

    fun requestPlayback(items: List<YouTubeVideoItem>, startIndex: Int = 0) {
        if (items.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, items.lastIndex)
        _playbackRequest.value = YouTubePlaybackRequest(
            items = items,
            currentIndex = safeIndex,
            startedAtMs = clockMs()
        )
    }

    fun requestPlaybackFromSong(song: Song, queue: List<Song> = listOf(song)): Boolean {
        val ytItems = queue.mapNotNull { it.toYouTubeVideoItemOrNull() }
        val target = song.toYouTubeVideoItemOrNull() ?: return false
        val effective = if (ytItems.any { it.videoId == target.videoId }) ytItems else listOf(target)
        val idx = effective.indexOfFirst { it.videoId == target.videoId }.coerceAtLeast(0)
        requestPlayback(effective, idx)
        return true
    }

    fun playNextInYouTubeQueue(item: YouTubeVideoItem) {
        val current = _playbackRequest.value
        if (current == null) {
            requestPlayback(listOf(item), 0)
            return
        }
        val mutable = current.items.filterNot { it.videoId == item.videoId }.toMutableList()
        val currentId = current.currentItem?.videoId
        val activeIdx = mutable.indexOfFirst { it.videoId == currentId }.coerceAtLeast(0)
        val insertAt = (activeIdx + 1).coerceAtMost(mutable.size)
        mutable.add(insertAt, item)
        _playbackRequest.value = current.copy(items = mutable, currentIndex = activeIdx)
    }

    fun addToYouTubeQueue(item: YouTubeVideoItem) {
        val current = _playbackRequest.value
        if (current == null) {
            requestPlayback(listOf(item), 0)
            return
        }
        if (current.items.any { it.videoId == item.videoId }) return
        _playbackRequest.value = current.copy(items = current.items + item)
    }

    fun jumpToQueueIndex(index: Int) {
        val current = _playbackRequest.value ?: return
        if (index in current.items.indices) {
            _playbackRequest.value = current.copy(currentIndex = index, startedAtMs = clockMs())
        }
    }

    fun playNextQueuedVideo() {
        val current = _playbackRequest.value ?: return
        if (current.items.size <= 1) return
        val next = (current.currentIndex + 1) % current.items.size
        _playbackRequest.value = current.copy(currentIndex = next, startedAtMs = clockMs())
    }

    fun playPreviousQueuedVideo() {
        val current = _playbackRequest.value ?: return
        if (current.items.size <= 1) return
        val prev = if (current.currentIndex > 0) current.currentIndex - 1 else current.items.lastIndex
        _playbackRequest.value = current.copy(currentIndex = prev, startedAtMs = clockMs())
    }

    fun dismissPlayer() {
        _playbackRequest.value = null
    }

    private fun buildEffectiveQuery(rawQuery: String, category: YouTubeCategory): String {
        val q = rawQuery.trim()
        return when {
            q.isNotEmpty() && category != YouTubeCategory.ALL && category != YouTubeCategory.TRENDING -> {
                "$q ${category.searchQuery}".trim()
            }
            q.isNotEmpty() -> q
            category != YouTubeCategory.ALL -> category.searchQuery
            else -> ""
        }
    }

    private suspend fun cacheMetadataInRoom(items: List<YouTubeVideoItem>) {
        val dao = discoverDao ?: return
        if (items.isEmpty()) return
        val now = clockMs()
        runCatching {
            val entities = items.distinctBy { it.videoId }
                .map { DiscoverTrackCacheEntity.fromTrack(it.toDiscoverTrack(), now) }
            dao.upsertCachedTracks(entities)
        }
    }

    private fun feedCacheFile(): File? {
        val dir = cacheDir ?: return null
        if (!dir.exists()) dir.mkdirs()
        return File(dir, FEED_CACHE_FILENAME)
    }

    private fun writeFeedToDisk(feed: YouTubeFeed) {
        val file = feedCacheFile() ?: return
        runCatching {
            val root = JSONObject()
            root.put("loadedAtMs", feed.loadedAtMs)
            root.put("trendingMusic", encodeItems(feed.trendingMusic))
            root.put("moroccanRap", encodeItems(feed.moroccanRap))
            root.put("newMusic", encodeItems(feed.newMusic))
            root.put("moroccanArtists", encodeItems(feed.moroccanArtists))
            root.put("internationalMusic", encodeItems(feed.internationalMusic))
            file.writeText(root.toString(), Charsets.UTF_8)
        }
    }

    private fun readFeedFromDisk(nowMs: Long, ignoreTtl: Boolean = false): YouTubeFeed? {
        val file = feedCacheFile() ?: return null
        if (!file.exists()) return null
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val loadedAtMs = root.optLong("loadedAtMs", 0L)
            if (!ignoreTtl && (nowMs - loadedAtMs) >= FEED_CACHE_TTL_MS) return null
            val feed = YouTubeFeed(
                trendingMusic = decodeItems(root.optJSONArray("trendingMusic")),
                moroccanRap = decodeItems(root.optJSONArray("moroccanRap")),
                newMusic = decodeItems(root.optJSONArray("newMusic")),
                moroccanArtists = decodeItems(root.optJSONArray("moroccanArtists")),
                internationalMusic = decodeItems(root.optJSONArray("internationalMusic")),
                loadedAtMs = loadedAtMs,
                fromCache = true
            )
            if (feed.trendingMusic.isEmpty() && feed.moroccanRap.isEmpty() &&
                feed.newMusic.isEmpty() && feed.moroccanArtists.isEmpty() && feed.internationalMusic.isEmpty()
            ) null else feed
        }.getOrNull()
    }

    private fun encodeItems(items: List<YouTubeVideoItem>): JSONArray = JSONArray().apply {
        items.forEach { item ->
            put(
                JSONObject().apply {
                    put("videoId", item.videoId)
                    put("title", item.title)
                    put("channelTitle", item.channelTitle)
                    put("channelId", item.channelId)
                    put("thumbnailUrl", item.thumbnailUrl ?: JSONObject.NULL)
                    put("publishedAt", item.publishedAt ?: JSONObject.NULL)
                    put("durationMs", item.durationMs)
                    put("viewCount", item.viewCount)
                }
            )
        }
    }

    private fun decodeItems(array: JSONArray?): List<YouTubeVideoItem> {
        if (array == null) return emptyList()
        val list = mutableListOf<YouTubeVideoItem>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val videoId = obj.optString("videoId").trim()
            if (!YouTubeUrlBuilder.isValidVideoId(videoId)) continue
            list.add(
                YouTubeVideoItem(
                    videoId = videoId,
                    title = obj.optString("title"),
                    channelTitle = obj.optString("channelTitle"),
                    channelId = obj.optString("channelId"),
                    thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() && it != "null" },
                    publishedAt = obj.optString("publishedAt").takeIf { it.isNotBlank() && it != "null" },
                    durationMs = obj.optLong("durationMs", 0L),
                    viewCount = obj.optLong("viewCount", 0L)
                )
            )
        }
        return list
    }

    companion object {
        const val FEED_CACHE_TTL_MS = 30 * 60 * 1000L // 30 min feed cache to conserve daily YouTube quota
        const val SEARCH_CACHE_TTL_MS = 10 * 60 * 1000L // 10 min search cache
        private const val FEED_CACHE_FILENAME = "youtube_discover_feed_v1.json"
    }
}
