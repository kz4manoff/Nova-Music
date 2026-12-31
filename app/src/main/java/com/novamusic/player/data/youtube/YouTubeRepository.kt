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
import java.util.Calendar
import java.util.TimeZone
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
    private val uploadsCache = ConcurrentHashMap<String, CachedPage>()
    private val inFlightUploads = ConcurrentHashMap<String, CompletableDeferred<Result<YouTubeSearchPage>>>()
    private val officialVideoCache = ConcurrentHashMap<String, CachedOfficialVideoEntry>()
    private val inFlightOfficialVideoLookups = ConcurrentHashMap<String, CompletableDeferred<MusicVideoBackgroundState>>()
    private val officialVideoCacheMutex = Mutex()
    @Volatile
    private var officialVideoCacheLoaded = false
    private var cachedFeed: YouTubeFeed? = null

    private val _playbackRequest = MutableStateFlow<YouTubePlaybackRequest?>(null)
    val playbackRequest: StateFlow<YouTubePlaybackRequest?> = _playbackRequest.asStateFlow()

    data class CachedOfficialVideoEntry(
        val savedAtMs: Long,
        val match: OfficialMusicVideoMatch?
    )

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
                                val currentYear = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                                    timeInMillis = now
                                }.get(Calendar.YEAR)
                                apiService.searchMusicVideos(
                                    query = "official music video new release $currentYear",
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

                        val trending = YouTubeSearchEngine.deduplicateTracks(
                            trendingRes.getOrNull()?.items.orEmpty().filter { YouTubeSearchEngine.isRelevantMusicVideo(it) }
                        )
                        val moroccanRap = YouTubeSearchEngine.deduplicateTracks(
                            moroccanRapRes.getOrNull()?.items.orEmpty().filter { YouTubeSearchEngine.isRelevantMusicVideo(it) }
                        )
                        val newMusic = YouTubeSearchEngine.rankNewReleases(
                            items = newMusicRes.getOrNull()?.items.orEmpty(),
                            rawQuery = "",
                            nowEpochMs = now
                        )
                        val moroccanArtists = YouTubeSearchEngine.deduplicateTracks(
                            moroccanArtistsRes.getOrNull()?.items.orEmpty().filter { YouTubeSearchEngine.isRelevantMusicVideo(it) }
                        )
                        val international = YouTubeSearchEngine.deduplicateTracks(
                            internationalRes.getOrNull()?.items.orEmpty().filter { YouTubeSearchEngine.isRelevantMusicVideo(it) }
                        )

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
        val regionKey = apiService.config.effectiveSearchRegionCode.orEmpty()
        val cacheKey = "${effectiveQuery.lowercase()}|${order.apiValue}|$regionKey||$maxResults|$tokenKey"
        val now = clockMs()

        if (!forceRefresh) {
            searchCache[cacheKey]?.let { entry ->
                if ((now - entry.savedAtMs) < SEARCH_CACHE_TTL_MS) {
                    return@withContext Result.success(entry.page.copy(fromCache = true))
                }
            }
        }

        fetchSingleSearchPage(
            cacheKey = cacheKey,
            query = effectiveQuery,
            rawQueryForRanking = query.trim(),
            category = category,
            order = order,
            pageToken = pageToken,
            maxResults = maxResults,
            applyRanking = true,
            useTrendingChart = (category == YouTubeCategory.TRENDING && query.isBlank()),
            regionCode = apiService.config.effectiveSearchRegionCode
        )
    }

    /**
     * Complementary search combining a relevance query with fresh date-sorted uploads
     * (and optionally comparing regional vs global date-sorted results so diaspora/global drops
     * aren't missed). Preserves relevance results first, then appends unique fresh uploads
     * sorted newest-first without discarding API-matched items.
     */
    suspend fun searchComplementary(
        query: String,
        category: YouTubeCategory = YouTubeCategory.ALL,
        maxResults: Int = 15,
        compareRegionalAndGlobal: Boolean = false,
        forceRefresh: Boolean = false
    ): Result<YouTubeSearchPage> = withContext(Dispatchers.IO) {
        if (!apiService.isConfigured) {
            return@withContext Result.failure(YouTubeException.MissingApiKey())
        }
        val effectiveQuery = buildEffectiveQuery(query, category)
        if (effectiveQuery.isBlank()) {
            return@withContext Result.success(YouTubeSearchPage(items = emptyList()))
        }
        val region = apiService.config.normalizedRegionCode

        coroutineScope {
            val relevanceJob = async {
                fetchCachedSubQuery(
                    query = effectiveQuery,
                    category = category,
                    order = YouTubeSearchOrder.RELEVANCE,
                    pageToken = null,
                    maxResults = maxResults,
                    forceRefresh = forceRefresh,
                    useTrendingChart = false,
                    regionCode = apiService.config.effectiveSearchRegionCode
                )
            }
            val regionalDateJob = if (compareRegionalAndGlobal) {
                async {
                    fetchCachedSubQuery(
                        query = effectiveQuery,
                        category = category,
                        order = YouTubeSearchOrder.DATE,
                        pageToken = null,
                        maxResults = maxResults,
                        forceRefresh = forceRefresh,
                        useTrendingChart = false,
                        regionCode = region
                    )
                }
            } else null

            val globalDateJob = async {
                fetchCachedSubQuery(
                    query = effectiveQuery,
                    category = category,
                    order = YouTubeSearchOrder.DATE,
                    pageToken = null,
                    maxResults = maxResults,
                    forceRefresh = forceRefresh,
                    useTrendingChart = false,
                    regionCode = if (compareRegionalAndGlobal) null else apiService.config.effectiveSearchRegionCode
                )
            }

            val relevanceRes = relevanceJob.await()
            val regionalDateRes = regionalDateJob?.await()
            val globalDateRes = globalDateJob.await()

            val relevancePage = relevanceRes.getOrNull()
            val regionalDatePage = regionalDateRes?.getOrNull()
            val globalDatePage = globalDateRes.getOrNull()

            if (relevancePage == null && regionalDatePage == null && globalDatePage == null) {
                val err = relevanceRes.exceptionOrNull()
                    ?: globalDateRes.exceptionOrNull()
                    ?: regionalDateRes?.exceptionOrNull()
                    ?: YouTubeException.ApiError(500, null, "Unable to search YouTube right now.")
                return@coroutineScope Result.failure(err)
            }

            val mergedById = LinkedHashMap<String, YouTubeVideoItem>()
            relevancePage?.items.orEmpty().forEach { item ->
                val prev = mergedById[item.videoId]
                mergedById[item.videoId] = if (prev == null) item else prev.mergeRichMetadata(item)
            }
            val relevanceIds = mergedById.keys.toSet()

            val freshCandidates = mutableListOf<YouTubeVideoItem>()
            globalDatePage?.items.orEmpty().forEach { freshCandidates.add(it) }
            regionalDatePage?.items.orEmpty().forEach { freshCandidates.add(it) }

            val freshById = LinkedHashMap<String, YouTubeVideoItem>()
            for (item in freshCandidates) {
                if (item.videoId in relevanceIds) {
                    mergedById[item.videoId] = mergedById[item.videoId]!!.mergeRichMetadata(item)
                } else {
                    val prev = freshById[item.videoId]
                    freshById[item.videoId] = if (prev == null) item else prev.mergeRichMetadata(item)
                }
            }

            val sortedFresh = freshById.values.sortedWith(
                compareByDescending<YouTubeVideoItem> { YouTubeUrlBuilder.parsePublishedAtEpochMs(it.publishedAt) ?: 0L }
                    .thenByDescending { it.viewCount }
            )
            val finalItems = mergedById.values.toList() + sortedFresh
            val nextToken = relevancePage?.nextPageToken
                ?: globalDatePage?.nextPageToken
                ?: regionalDatePage?.nextPageToken
            val allCached = listOfNotNull(relevancePage, globalDatePage, regionalDatePage).all { it.fromCache }

            cacheMetadataInRoom(finalItems)
            Result.success(
                YouTubeSearchPage(
                    items = finalItems,
                    nextPageToken = nextToken,
                    totalResults = maxOf(
                        relevancePage?.totalResults ?: 0,
                        globalDatePage?.totalResults ?: 0,
                        regionalDatePage?.totalResults ?: 0
                    ),
                    fromCache = allCached
                )
            )
        }
    }

    /**
     * Compares regional (`regionCode` set) vs global (`regionCode` omitted) YouTube search results
     * to surface global-only / diaspora drops alongside regional hits.
     */
    suspend fun compareRegionalVsGlobalSearch(
        query: String,
        category: YouTubeCategory = YouTubeCategory.ALL,
        order: YouTubeSearchOrder = YouTubeSearchOrder.DATE,
        maxResults: Int = 15,
        regionCode: String = apiService.config.normalizedRegionCode,
        forceRefresh: Boolean = false
    ): Result<YouTubeRegionComparison> = withContext(Dispatchers.IO) {
        if (!apiService.isConfigured) {
            return@withContext Result.failure(YouTubeException.MissingApiKey())
        }
        val effectiveQuery = buildEffectiveQuery(query, category)
        val cleanRegion = regionCode.trim().uppercase().ifBlank { apiService.config.normalizedRegionCode }
        if (effectiveQuery.isBlank()) {
            return@withContext Result.success(
                YouTubeRegionComparison(
                    query = query,
                    regionCode = cleanRegion,
                    order = order,
                    regionalItems = emptyList(),
                    globalItems = emptyList(),
                    mergedItems = emptyList(),
                    regionalOnlyCount = 0,
                    globalOnlyCount = 0,
                    overlapCount = 0
                )
            )
        }

        coroutineScope {
            val regionalJob = async {
                fetchCachedSubQuery(
                    query = effectiveQuery,
                    category = category,
                    order = order,
                    pageToken = null,
                    maxResults = maxResults,
                    forceRefresh = forceRefresh,
                    useTrendingChart = false,
                    regionCode = cleanRegion
                )
            }
            val globalJob = async {
                fetchCachedSubQuery(
                    query = effectiveQuery,
                    category = category,
                    order = order,
                    pageToken = null,
                    maxResults = maxResults,
                    forceRefresh = forceRefresh,
                    useTrendingChart = false,
                    regionCode = null
                )
            }

            val regionalRes = regionalJob.await()
            val globalRes = globalJob.await()
            val regionalPage = regionalRes.getOrNull()
            val globalPage = globalRes.getOrNull()

            if (regionalPage == null && globalPage == null) {
                val err = globalRes.exceptionOrNull()
                    ?: regionalRes.exceptionOrNull()
                    ?: YouTubeException.ApiError(500, null, "Unable to compare regional and global search.")
                return@coroutineScope Result.failure(err)
            }

            val regionalItems = regionalPage?.items.orEmpty()
            val globalItems = globalPage?.items.orEmpty()
            val regionalIds = regionalItems.map { it.videoId }.toSet()
            val globalIds = globalItems.map { it.videoId }.toSet()

            val mergedMap = LinkedHashMap<String, YouTubeVideoItem>()
            (globalItems + regionalItems).forEach { item ->
                val prev = mergedMap[item.videoId]
                mergedMap[item.videoId] = if (prev == null) item else prev.mergeRichMetadata(item)
            }
            val mergedItems = when (order) {
                YouTubeSearchOrder.DATE -> mergedMap.values.sortedWith(
                    compareByDescending<YouTubeVideoItem> { YouTubeUrlBuilder.parsePublishedAtEpochMs(it.publishedAt) ?: 0L }
                        .thenByDescending { it.viewCount }
                )
                YouTubeSearchOrder.VIEW_COUNT -> mergedMap.values.sortedByDescending { it.viewCount }
                YouTubeSearchOrder.RELEVANCE -> mergedMap.values.toList()
            }

            cacheMetadataInRoom(mergedItems)
            Result.success(
                YouTubeRegionComparison(
                    query = query,
                    regionCode = cleanRegion,
                    order = order,
                    regionalItems = regionalItems,
                    globalItems = globalItems,
                    mergedItems = mergedItems,
                    regionalOnlyCount = (regionalIds - globalIds).size,
                    globalOnlyCount = (globalIds - regionalIds).size,
                    overlapCount = (regionalIds intersect globalIds).size,
                    regionalNextPageToken = regionalPage?.nextPageToken,
                    globalNextPageToken = globalPage?.nextPageToken
                )
            )
        }
    }

    /**
     * Fetches chronological uploads from a channel's official uploads playlist with caching
     * and in-flight request deduplication to conserve YouTube API quota.
     */
    suspend fun fetchChannelUploads(
        channelId: String,
        maxResults: Int = 15,
        pageToken: String? = null,
        forceRefresh: Boolean = false
    ): Result<YouTubeSearchPage> = withContext(Dispatchers.IO) {
        if (!apiService.isConfigured) {
            return@withContext Result.failure(YouTubeException.MissingApiKey())
        }
        val cleanChannelId = channelId.trim()
        if (!YouTubeUrlBuilder.isValidChannelId(cleanChannelId)) {
            return@withContext Result.failure(YouTubeException.BadRequest("Invalid YouTube channel ID."))
        }
        val tokenKey = pageToken?.trim().orEmpty()
        val cacheKey = "uploads|$cleanChannelId|$maxResults|$tokenKey"
        val now = clockMs()

        if (!forceRefresh) {
            uploadsCache[cacheKey]?.let { entry ->
                if ((now - entry.savedAtMs) < SEARCH_CACHE_TTL_MS) {
                    return@withContext Result.success(entry.page.copy(fromCache = true))
                }
            }
        }

        val newDeferred = CompletableDeferred<Result<YouTubeSearchPage>>()
        val existingDeferred = inFlightUploads.putIfAbsent(cacheKey, newDeferred)
        if (existingDeferred != null) {
            return@withContext existingDeferred.await()
        }

        try {
            val result = runCatching {
                val page = apiService.fetchChannelUploads(
                    channelId = cleanChannelId,
                    maxResults = maxResults,
                    pageToken = pageToken
                )
                uploadsCache[cacheKey] = CachedPage(savedAtMs = clockMs(), page = page)
                cacheMetadataInRoom(page.items)
                page
            }
            newDeferred.complete(result)
            result
        } finally {
            inFlightUploads.remove(cacheKey, newDeferred)
        }
    }

    /**
     * Multi-query music search built for accurate artist & track discovery:
     * 1. Runs relevance-sorted queries: exact query, "+ music", "+ official audio", "+ latest releases".
     * 2. Runs a separate date-sorted query for the New Releases section.
     * 3. Filters out channel-only results, tutorials, interviews, podcasts, reactions, and unrelated spam.
     * 4. Deduplicates across queries (preserving distinct versions like remix/live/acoustic).
     * 5. Ranks results using artist match, title match, official cues, YouTube relevance, popularity retention,
     *    and publication date (keeping relevant older hits visible).
     */
    suspend fun searchWithRanking(
        query: String,
        category: YouTubeCategory = YouTubeCategory.ALL,
        order: YouTubeSearchOrder = YouTubeSearchOrder.RELEVANCE,
        maxResultsPerQuery: Int = 12,
        forceRefresh: Boolean = false
    ): Result<YouTubeSmartSearchResult> = withContext(Dispatchers.IO) {
        if (!apiService.isConfigured) {
            return@withContext Result.failure(YouTubeException.MissingApiKey())
        }
        val cleanQuery = query.trim()
        val plan = YouTubeSearchEngine.buildSearchPlan(cleanQuery, category)
        if (plan.relevanceQueries.isEmpty()) {
            return@withContext Result.success(YouTubeSmartSearchResult(results = emptyList()))
        }
        val now = clockMs()
        val useTrendingChart = (category == YouTubeCategory.TRENDING && cleanQuery.isEmpty())

        coroutineScope {
            val relevanceJobs = plan.relevanceQueries.mapIndexed { idx, subQuery ->
                val subOrder = if (order == YouTubeSearchOrder.VIEW_COUNT && idx == 0) {
                    YouTubeSearchOrder.VIEW_COUNT
                } else {
                    YouTubeSearchOrder.RELEVANCE
                }
                async {
                    val result = fetchCachedSubQuery(
                        query = subQuery,
                        category = category,
                        order = subOrder,
                        pageToken = null,
                        maxResults = maxResultsPerQuery,
                        forceRefresh = forceRefresh,
                        useTrendingChart = useTrendingChart && idx == 0
                    )
                    Triple(subQuery, subOrder, result)
                }
            }

            val newReleasesQuery = plan.newReleasesQuery
            val newReleasesJob = if (!newReleasesQuery.isNullOrBlank() && !useTrendingChart) {
                async {
                    val res = fetchCachedSubQuery(
                        query = newReleasesQuery,
                        category = category,
                        order = YouTubeSearchOrder.DATE,
                        pageToken = null,
                        maxResults = 12,
                        forceRefresh = forceRefresh,
                        useTrendingChart = false
                    )
                    newReleasesQuery to res
                }
            } else {
                null
            }

            val relevanceOutcomes = relevanceJobs.map { it.await() }
            val newReleasesOutcome = newReleasesJob?.await()

            val allRawItems = mutableListOf<YouTubeVideoItem>()
            val bestRankByVideoId = HashMap<String, Int>()
            val cursors = mutableListOf<YouTubeQueryPageCursor>()
            val executedQueries = mutableListOf<String>()
            var anyFromCache = false
            var anyError: Throwable? = null

            for ((subQuery, subOrder, res) in relevanceOutcomes) {
                executedQueries.add(subQuery)
                res.onSuccess { page ->
                    if (page.fromCache) anyFromCache = true
                    page.items.forEachIndexed { rankIdx, item ->
                        val prevRank = bestRankByVideoId[item.videoId]
                        if (prevRank == null || rankIdx < prevRank) {
                            bestRankByVideoId[item.videoId] = rankIdx
                        }
                        allRawItems.add(item.copy(matchedQueries = listOf(subQuery)))
                    }
                    if (!page.nextPageToken.isNullOrBlank()) {
                        cursors.add(
                            YouTubeQueryPageCursor(
                                query = subQuery,
                                order = subOrder,
                                nextPageToken = page.nextPageToken
                            )
                        )
                    }
                }.onFailure { err ->
                    if (anyError == null) anyError = err
                }
            }

            val rawNewReleaseItems = mutableListOf<YouTubeVideoItem>()
            var newReleasesNextToken: String? = null
            newReleasesOutcome?.let { (nrQuery, res) ->
                executedQueries.add("$nrQuery [date]")
                res.onSuccess { page ->
                    if (page.fromCache) anyFromCache = true
                    rawNewReleaseItems.addAll(page.items.map { it.copy(matchedQueries = listOf("$nrQuery [date]")) })
                    newReleasesNextToken = page.nextPageToken?.takeIf { it.isNotBlank() }
                }.onFailure { err ->
                    if (anyError == null) anyError = err
                }
            }

            val allRelevanceSucceededZero = allRawItems.isEmpty() && rawNewReleaseItems.isEmpty()
            val primaryError = anyError
            if (allRelevanceSucceededZero && primaryError != null) {
                return@coroutineScope Result.failure(primaryError)
            }

            // Rank primary search results using relevance, artist/title match, popularity retention, & date.
            val rankedResults = YouTubeSearchEngine.rankResults(
                items = if (allRawItems.isNotEmpty()) allRawItems else rawNewReleaseItems,
                rawQuery = cleanQuery,
                bestRankByVideoId = bestRankByVideoId,
                order = order,
                nowEpochMs = now
            )

            // Build dedicated New Releases section strictly from date-sorted API results (filtered & newest-first).
            val rankedNewReleases = YouTubeSearchEngine.rankNewReleases(
                items = rawNewReleaseItems,
                rawQuery = cleanQuery,
                nowEpochMs = now
            )

            val partialWarning = anyError?.let { err ->
                if (err is YouTubeException.QuotaExceeded) {
                    "Some search variants couldn't load because the YouTube API quota was reached."
                } else {
                    "Showing best available results (some queries were temporarily unavailable)."
                }
            }

            cacheMetadataInRoom(rankedResults + rankedNewReleases)

            Result.success(
                YouTubeSmartSearchResult(
                    results = rankedResults,
                    newReleases = rankedNewReleases,
                    pageCursors = cursors,
                    newReleasesNextPageToken = newReleasesNextToken,
                    fromCache = anyFromCache && anyError == null,
                    queriesExecuted = executedQueries,
                    partialWarning = partialWarning
                )
            )
        }
    }

    /**
     * Paginates across active multi-query cursors, fetching up to [maxCursorsPerBatch]
     * pages per tap to load more relevant tracks while conserving daily API quota.
     */
    suspend fun loadMoreSearchPages(
        rawQuery: String,
        cursors: List<YouTubeQueryPageCursor>,
        order: YouTubeSearchOrder = YouTubeSearchOrder.RELEVANCE,
        maxResultsPerQuery: Int = 12,
        maxCursorsPerBatch: Int = 2
    ): Result<YouTubeSmartSearchResult> = withContext(Dispatchers.IO) {
        if (!apiService.isConfigured) {
            return@withContext Result.failure(YouTubeException.MissingApiKey())
        }
        if (cursors.isEmpty()) {
            return@withContext Result.success(YouTubeSmartSearchResult(results = emptyList(), pageCursors = emptyList()))
        }
        val cleanQuery = rawQuery.trim()
        val batchSize = maxCursorsPerBatch.coerceIn(1, cursors.size)
        val activeBatch = cursors.take(batchSize)
        val deferredRemaining = cursors.drop(batchSize)
        val now = clockMs()

        coroutineScope {
            val jobs = activeBatch.map { cursor ->
                async {
                    val res = fetchCachedSubQuery(
                        query = cursor.query,
                        category = YouTubeCategory.ALL,
                        order = cursor.order,
                        pageToken = cursor.nextPageToken,
                        maxResults = maxResultsPerQuery,
                        forceRefresh = false,
                        useTrendingChart = false
                    )
                    cursor to res
                }
            }

            val outcomes = jobs.map { it.await() }
            val incoming = mutableListOf<YouTubeVideoItem>()
            val nextCursors = mutableListOf<YouTubeQueryPageCursor>()
            val bestRank = HashMap<String, Int>()
            var anyFromCache = false
            var firstError: Throwable? = null

            for ((cursor, res) in outcomes) {
                res.onSuccess { page ->
                    if (page.fromCache) anyFromCache = true
                    page.items.forEachIndexed { idx, item ->
                        val prev = bestRank[item.videoId]
                        if (prev == null || idx < prev) bestRank[item.videoId] = idx
                        incoming.add(item.copy(matchedQueries = listOf(cursor.query)))
                    }
                    if (!page.nextPageToken.isNullOrBlank()) {
                        nextCursors.add(cursor.copy(nextPageToken = page.nextPageToken))
                    }
                }.onFailure { err ->
                    if (firstError == null) firstError = err
                }
            }

            // Round-robin: put untouched cursors ahead of just-fetched ones for fair coverage
            val updatedCursors = deferredRemaining + nextCursors

            val loadMoreError = firstError
            if (incoming.isEmpty() && loadMoreError != null) {
                return@coroutineScope Result.failure(loadMoreError)
            }

            val rankedIncoming = YouTubeSearchEngine.rankResults(
                items = incoming,
                rawQuery = cleanQuery,
                bestRankByVideoId = bestRank,
                order = order,
                nowEpochMs = now
            )
            cacheMetadataInRoom(rankedIncoming)

            Result.success(
                YouTubeSmartSearchResult(
                    results = rankedIncoming,
                    pageCursors = updatedCursors,
                    fromCache = anyFromCache,
                    queriesExecuted = activeBatch.map { it.query }
                )
            )
        }
    }

    /** Paginates the separate date-sorted New Releases carousel for the active query. */
    suspend fun loadMoreNewReleases(
        rawQuery: String,
        category: YouTubeCategory = YouTubeCategory.ALL,
        pageToken: String,
        maxResults: Int = 12
    ): Result<YouTubeSearchPage> = withContext(Dispatchers.IO) {
        if (!apiService.isConfigured) {
            return@withContext Result.failure(YouTubeException.MissingApiKey())
        }
        val cleanQuery = rawQuery.trim()
        val plan = YouTubeSearchEngine.buildSearchPlan(cleanQuery, category)
        val nrQuery = plan.newReleasesQuery ?: return@withContext Result.success(YouTubeSearchPage(items = emptyList()))
        val now = clockMs()
        fetchCachedSubQuery(
            query = nrQuery,
            category = category,
            order = YouTubeSearchOrder.DATE,
            pageToken = pageToken,
            maxResults = maxResults,
            forceRefresh = false,
            useTrendingChart = false
        ).map { page ->
            val filtered = YouTubeSearchEngine.rankNewReleases(
                items = page.items,
                rawQuery = cleanQuery,
                nowEpochMs = now
            )
            page.copy(items = filtered)
        }
    }

    private suspend fun fetchCachedSubQuery(
        query: String,
        category: YouTubeCategory,
        order: YouTubeSearchOrder,
        pageToken: String?,
        maxResults: Int,
        forceRefresh: Boolean,
        useTrendingChart: Boolean,
        regionCode: String? = apiService.config.effectiveSearchRegionCode,
        publishedAfterIso: String? = null
    ): Result<YouTubeSearchPage> {
        val tokenKey = pageToken?.trim().orEmpty()
        val regionKey = regionCode?.trim()?.uppercase().orEmpty()
        val cacheKey = "${query.lowercase()}|${order.apiValue}|$regionKey|${publishedAfterIso.orEmpty()}|$maxResults|$tokenKey"
        val now = clockMs()
        if (!forceRefresh) {
            searchCache[cacheKey]?.let { entry ->
                if ((now - entry.savedAtMs) < SEARCH_CACHE_TTL_MS) {
                    return Result.success(entry.page.copy(fromCache = true))
                }
            }
        }
        return fetchSingleSearchPage(
            cacheKey = cacheKey,
            query = query,
            rawQueryForRanking = "",
            category = category,
            order = order,
            pageToken = pageToken,
            maxResults = maxResults,
            applyRanking = false,
            useTrendingChart = useTrendingChart,
            regionCode = regionCode,
            publishedAfterIso = publishedAfterIso
        )
    }

    private suspend fun fetchSingleSearchPage(
        cacheKey: String,
        query: String,
        rawQueryForRanking: String,
        category: YouTubeCategory,
        order: YouTubeSearchOrder,
        pageToken: String?,
        maxResults: Int,
        applyRanking: Boolean,
        useTrendingChart: Boolean,
        regionCode: String? = apiService.config.effectiveSearchRegionCode,
        publishedAfterIso: String? = null
    ): Result<YouTubeSearchPage> {
        // Deduplicate concurrent identical requests so we never spend double quota (200 units instead of 100).
        val newDeferred = CompletableDeferred<Result<YouTubeSearchPage>>()
        val existingDeferred = inFlightSearches.putIfAbsent(cacheKey, newDeferred)
        if (existingDeferred != null) {
            return existingDeferred.await()
        }

        return try {
            val result = runCatching {
                val rawPage = if (useTrendingChart) {
                    apiService.fetchTrendingMusic(
                        regionCode = apiService.config.normalizedRegionCode,
                        maxResults = maxResults,
                        pageToken = pageToken
                    )
                } else {
                    apiService.searchMusicVideos(
                        query = query,
                        maxResults = maxResults,
                        pageToken = pageToken,
                        order = order,
                        regionCode = regionCode,
                        publishedAfterIso = publishedAfterIso
                    )
                }
                val finalPage = if (applyRanking) {
                    val rankMap = rawPage.items.mapIndexed { idx, item -> item.videoId to idx }.toMap()
                    val ranked = YouTubeSearchEngine.rankResults(
                        items = rawPage.items,
                        rawQuery = rawQueryForRanking,
                        bestRankByVideoId = rankMap,
                        order = order,
                        nowEpochMs = clockMs()
                    )
                    rawPage.copy(items = ranked)
                } else {
                    rawPage
                }
                searchCache[cacheKey] = CachedPage(savedAtMs = clockMs(), page = finalPage)
                cacheMetadataInRoom(finalPage.items)
                finalPage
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

    /**
     * Asynchronously resolves a verified, embeddable Official Music Video for [song].
     * Uses persistent disk + in-memory caching (30-day positive TTL, 24-hour negative TTL)
     * and in-flight deduplication so music starts immediately and API quota is conserved.
     */
    suspend fun resolveOfficialMusicVideo(song: Song): MusicVideoBackgroundState {
        val knownYtId = if (song.isYouTubeTrack) {
            song.externalId?.trim()?.takeIf { YouTubeUrlBuilder.isValidVideoId(it) }
        } else {
            null
        }
        val knownArtwork = song.artworkUri.toString().takeIf { it.startsWith("https://", ignoreCase = true) }
        return resolveOfficialMusicVideoForInput(
            lookupInput = OfficialMusicVideoMatcher.fromSong(song),
            knownYouTubeVideoId = knownYtId,
            knownYouTubeArtworkUrl = knownArtwork
        )
    }

    internal suspend fun resolveOfficialMusicVideoForInput(
        lookupInput: OfficialMusicVideoMatcher.TrackLookupInput,
        knownYouTubeVideoId: String? = null,
        knownYouTubeArtworkUrl: String? = null
    ): MusicVideoBackgroundState =
        withContext(Dispatchers.IO) {
            val cacheKey = OfficialMusicVideoMatcher.buildCacheKey(lookupInput)
            if (cacheKey.isBlank() || cacheKey == "track:||") {
                return@withContext MusicVideoBackgroundState.NoMatch
            }

            ensureOfficialVideoCacheLoaded()
            val now = clockMs()

            // Fast path: check persistent cache (works even when offline or without quota!)
            officialVideoCache[cacheKey]?.let { entry ->
                val ttl = if (entry.match != null) OFFICIAL_MV_POSITIVE_TTL_MS else OFFICIAL_MV_NEGATIVE_TTL_MS
                if ((now - entry.savedAtMs) < ttl) {
                    return@withContext if (entry.match != null) {
                        MusicVideoBackgroundState.Matched(entry.match, fromCache = true)
                    } else {
                        MusicVideoBackgroundState.NoMatch
                    }
                }
            }

            // If this track is already a known YouTube track, reuse its ID directly (1 quota unit for status check)
            if (knownYouTubeVideoId != null && YouTubeUrlBuilder.isValidVideoId(knownYouTubeVideoId)) {
                val ytId = knownYouTubeVideoId.trim()
                val directMatch = OfficialMusicVideoMatch(
                    videoId = ytId,
                    title = lookupInput.title,
                    channelTitle = lookupInput.artist,
                    thumbnailUrl = knownYouTubeArtworkUrl ?: YouTubeUrlBuilder.fallbackThumbnailUrl(ytId),
                    durationMs = lookupInput.durationMs,
                    matchScore = 100.0,
                    isOfficialChannel = true
                )
                if (!apiService.isConfigured) {
                    return@withContext MusicVideoBackgroundState.Matched(directMatch, fromCache = false)
                }
                val details = runCatching { apiService.fetchVideoDetails(listOf(ytId))[ytId] }.getOrNull()
                if (details != null &&
                    (details.embeddable == false ||
                        (details.privacyStatus.isNotBlank() && !details.privacyStatus.equals("public", ignoreCase = true)))
                ) {
                    putOfficialVideoCacheEntry(cacheKey, CachedOfficialVideoEntry(now, null))
                    return@withContext MusicVideoBackgroundState.NoMatch
                }
                val enriched = directMatch.copy(
                    thumbnailUrl = details?.thumbnailUrl ?: directMatch.thumbnailUrl,
                    durationMs = details?.durationMs?.takeIf { it > 0L } ?: directMatch.durationMs
                )
                putOfficialVideoCacheEntry(cacheKey, CachedOfficialVideoEntry(now, enriched))
                return@withContext MusicVideoBackgroundState.Matched(enriched, fromCache = false)
            }

            if (!apiService.isConfigured) {
                return@withContext MusicVideoBackgroundState.Unavailable(
                    "YouTube Data API v3 key is not configured."
                )
            }

            val queries = OfficialMusicVideoMatcher.buildLookupQueries(lookupInput)
            if (queries.isEmpty()) {
                putOfficialVideoCacheEntry(cacheKey, CachedOfficialVideoEntry(now, null))
                return@withContext MusicVideoBackgroundState.NoMatch
            }

            val newDeferred = CompletableDeferred<MusicVideoBackgroundState>()
            val existing = inFlightOfficialVideoLookups.putIfAbsent(cacheKey, newDeferred)
            if (existing != null) {
                return@withContext existing.await()
            }

            try {
                val resultState = runOfficialMusicVideoSearch(lookupInput, queries, cacheKey)
                newDeferred.complete(resultState)
                resultState
            } catch (t: Throwable) {
                val fallback = MusicVideoBackgroundState.Unavailable(t.message ?: "Unable to look up music video.")
                newDeferred.complete(fallback)
                fallback
            } finally {
                inFlightOfficialVideoLookups.remove(cacheKey, newDeferred)
            }
        }

    /**
     * Records a video as unembeddable/unavailable when the official IFrame player rejects it
     * (errors 100, 101, 150, 152) so future plays keep the album cover instead of retrying it.
     */
    suspend fun markOfficialMusicVideoUnembeddable(song: Song, failedVideoId: String) =
        markOfficialMusicVideoUnembeddableForInput(
            lookupInput = OfficialMusicVideoMatcher.fromSong(song),
            failedVideoId = failedVideoId
        )

    internal suspend fun markOfficialMusicVideoUnembeddableForInput(
        lookupInput: OfficialMusicVideoMatcher.TrackLookupInput,
        failedVideoId: String
    ) =
        withContext(Dispatchers.IO) {
            val cacheKey = OfficialMusicVideoMatcher.buildCacheKey(lookupInput)
            if (cacheKey.isBlank() || cacheKey == "track:||") return@withContext
            ensureOfficialVideoCacheLoaded()
            val current = officialVideoCache[cacheKey]
            if (current?.match == null || current.match.videoId == failedVideoId) {
                putOfficialVideoCacheEntry(
                    cacheKey = cacheKey,
                    entry = CachedOfficialVideoEntry(savedAtMs = clockMs(), match = null)
                )
            }
        }

    private suspend fun runOfficialMusicVideoSearch(
        lookupInput: OfficialMusicVideoMatcher.TrackLookupInput,
        queries: List<Pair<String, Boolean>>,
        cacheKey: String
    ): MusicVideoBackgroundState {
        val candidatesById = LinkedHashMap<String, YouTubeVideoItem>()
        val isrcMatchedIds = mutableSetOf<String>()
        var lastError: Throwable? = null
        var anyQuerySucceeded = false

        for ((index, pair) in queries.withIndex()) {
            val (queryText, isIsrcQuery) = pair
            // Skip album fallback query if earlier query already yielded a verified official match
            if (index >= 1 && !isIsrcQuery && candidatesById.isNotEmpty()) {
                val earlyMatch = OfficialMusicVideoMatcher.verifyAndSelectBestMatch(
                    input = lookupInput,
                    candidates = candidatesById.values.toList(),
                    matchedByIsrcIds = isrcMatchedIds
                )
                if (earlyMatch != null) {
                    putOfficialVideoCacheEntry(cacheKey, CachedOfficialVideoEntry(clockMs(), earlyMatch))
                    return MusicVideoBackgroundState.Matched(earlyMatch, fromCache = false)
                }
            }

            val pageResult = runCatching {
                apiService.searchMusicVideos(
                    query = queryText,
                    maxResults = 8,
                    order = YouTubeSearchOrder.RELEVANCE,
                    regionCode = null,
                    videoCategoryId = YouTubeApiService.MUSIC_CATEGORY_ID,
                    videoEmbeddableOnly = true
                )
            }

            pageResult.onSuccess { page ->
                anyQuerySucceeded = true
                page.items.forEach { item ->
                    val existing = candidatesById[item.videoId]
                    candidatesById[item.videoId] = if (existing == null) item else existing.mergeRichMetadata(item)
                    if (isIsrcQuery) {
                        isrcMatchedIds.add(item.videoId)
                    }
                }
            }.onFailure { err ->
                lastError = err
                if (err is YouTubeException.QuotaExceeded ||
                    err is YouTubeException.InvalidApiKey ||
                    err is YouTubeException.AccessNotConfigured
                ) {
                    return MusicVideoBackgroundState.Unavailable(err.message ?: "YouTube API unavailable.")
                }
                if (err is YouTubeException.NetworkError) {
                    // Offline: don't cache negative result so we can retry when online
                    return MusicVideoBackgroundState.Unavailable(err.message ?: "Offline.")
                }
            }

            // If ISRC returned a verified match, stop immediately to save quota
            if (isIsrcQuery && candidatesById.isNotEmpty()) {
                val isrcMatch = OfficialMusicVideoMatcher.verifyAndSelectBestMatch(
                    input = lookupInput,
                    candidates = candidatesById.values.toList(),
                    matchedByIsrcIds = isrcMatchedIds
                )
                if (isrcMatch != null) {
                    putOfficialVideoCacheEntry(cacheKey, CachedOfficialVideoEntry(clockMs(), isrcMatch))
                    return MusicVideoBackgroundState.Matched(isrcMatch, fromCache = false)
                }
            }
        }

        if (!anyQuerySucceeded && lastError != null) {
            return MusicVideoBackgroundState.Unavailable(lastError?.message ?: "Unable to search YouTube.")
        }

        val best = OfficialMusicVideoMatcher.verifyAndSelectBestMatch(
            input = lookupInput,
            candidates = candidatesById.values.toList(),
            matchedByIsrcIds = isrcMatchedIds
        )
        putOfficialVideoCacheEntry(cacheKey, CachedOfficialVideoEntry(clockMs(), best))
        return if (best != null) {
            MusicVideoBackgroundState.Matched(best, fromCache = false)
        } else {
            MusicVideoBackgroundState.NoMatch
        }
    }

    private suspend fun ensureOfficialVideoCacheLoaded() {
        if (officialVideoCacheLoaded) return
        officialVideoCacheMutex.withLock {
            if (officialVideoCacheLoaded) return
            val file = officialVideoCacheFile()
            if (file != null && file.exists()) {
                runCatching {
                    val root = JSONObject(file.readText(Charsets.UTF_8))
                    val entries = root.optJSONObject("entries") ?: JSONObject()
                    val keys = entries.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val obj = entries.optJSONObject(key) ?: continue
                        val savedAtMs = obj.optLong("savedAtMs", 0L)
                        val matchObj = obj.optJSONObject("match")
                        val match = if (matchObj != null) {
                            val videoId = matchObj.optString("videoId").trim()
                            if (YouTubeUrlBuilder.isValidVideoId(videoId)) {
                                OfficialMusicVideoMatch(
                                    videoId = videoId,
                                    title = matchObj.optString("title"),
                                    channelTitle = matchObj.optString("channelTitle"),
                                    channelId = matchObj.optString("channelId"),
                                    thumbnailUrl = matchObj.optString("thumbnailUrl").takeIf { it.isNotBlank() && it != "null" },
                                    durationMs = matchObj.optLong("durationMs", 0L),
                                    matchScore = matchObj.optDouble("matchScore", 0.0),
                                    isOfficialChannel = matchObj.optBoolean("isOfficialChannel", false),
                                    isVerifiedLabel = matchObj.optBoolean("isVerifiedLabel", false),
                                    matchedByIsrc = matchObj.optBoolean("matchedByIsrc", false)
                                )
                            } else null
                        } else null
                        officialVideoCache[key] = CachedOfficialVideoEntry(savedAtMs = savedAtMs, match = match)
                    }
                }
            }
            officialVideoCacheLoaded = true
        }
    }

    private suspend fun putOfficialVideoCacheEntry(cacheKey: String, entry: CachedOfficialVideoEntry) {
        officialVideoCache[cacheKey] = entry
        // Bound cache size cleanly (drop oldest entries past max)
        if (officialVideoCache.size > OFFICIAL_MV_CACHE_MAX_ENTRIES) {
            val overflow = officialVideoCache.size - OFFICIAL_MV_CACHE_MAX_ENTRIES
            officialVideoCache.entries
                .sortedBy { it.value.savedAtMs }
                .take(overflow)
                .forEach { officialVideoCache.remove(it.key) }
        }
        officialVideoCacheMutex.withLock {
            val file = officialVideoCacheFile() ?: return
            runCatching {
                val entriesJson = JSONObject()
                officialVideoCache.forEach { (key, value) ->
                    val entryObj = JSONObject().apply {
                        put("savedAtMs", value.savedAtMs)
                        val match = value.match
                        if (match != null) {
                            put(
                                "match",
                                JSONObject().apply {
                                    put("videoId", match.videoId)
                                    put("title", match.title)
                                    put("channelTitle", match.channelTitle)
                                    put("channelId", match.channelId)
                                    put("thumbnailUrl", match.thumbnailUrl ?: JSONObject.NULL)
                                    put("durationMs", match.durationMs)
                                    put("matchScore", match.matchScore)
                                    put("isOfficialChannel", match.isOfficialChannel)
                                    put("isVerifiedLabel", match.isVerifiedLabel)
                                    put("matchedByIsrc", match.matchedByIsrc)
                                }
                            )
                        } else {
                            put("match", JSONObject.NULL)
                        }
                    }
                    entriesJson.put(key, entryObj)
                }
                val root = JSONObject().apply { put("entries", entriesJson) }
                file.writeText(root.toString(), Charsets.UTF_8)
            }
        }
    }

    private fun officialVideoCacheFile(): File? {
        val dir = cacheDir ?: return null
        if (!dir.exists()) dir.mkdirs()
        return File(dir, OFFICIAL_MV_CACHE_FILENAME)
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
        const val OFFICIAL_MV_POSITIVE_TTL_MS = 30L * 24L * 60L * 60L * 1000L // 30 days for verified official MVs
        const val OFFICIAL_MV_NEGATIVE_TTL_MS = 24L * 60L * 60L * 1000L // 24 hours for no-match/unembeddable
        private const val OFFICIAL_MV_CACHE_MAX_ENTRIES = 500
        private const val FEED_CACHE_FILENAME = "youtube_discover_feed_v1.json"
        private const val OFFICIAL_MV_CACHE_FILENAME = "youtube_official_mv_cache_v1.json"
    }
}
