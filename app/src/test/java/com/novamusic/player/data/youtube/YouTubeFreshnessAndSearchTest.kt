package com.novamusic.player.data.youtube

import com.novamusic.player.data.discover.DiscoverHttpClient
import com.novamusic.player.data.discover.DiscoverHttpResponse
import com.novamusic.player.data.discover.DownloadedFileInfo
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verifies that YouTube Discover search does not hide legitimate newly released Moroccan rap,
 * avoids overly restrictive filters by default, supports relevance + date complementary modes,
 * compares regional vs global search, expands Arabic/French/Latin spellings, paginates safely
 * without duplicates, supports official channel uploads playlists, and conserves API quota.
 */
class YouTubeFreshnessAndSearchTest {

    private class RecordingHttpClient(
        private val responder: suspend (String) -> DiscoverHttpResponse
    ) : DiscoverHttpClient {
        val requestedUrls = CopyOnWriteArrayList<String>()

        override fun isNetworkAvailable(): Boolean = true
        override suspend fun getJson(url: String, headers: Map<String, String>): String =
            getResponse(url, headers).body

        override suspend fun getResponse(url: String, headers: Map<String, String>): DiscoverHttpResponse {
            requestedUrls.add(url)
            return responder(url)
        }

        override suspend fun downloadFile(
            url: String,
            destinationFile: File,
            headers: Map<String, String>,
            onProgress: (Long, Long) -> Unit
        ): DownloadedFileInfo = error("Not used")
    }

    private fun emptyDetailsJson() = """{"items":[]}"""

    @Test
    fun searchMusicVideos_omitsRestrictiveDefaultsAndKeepsShortOrExtraWordTitles() = runBlocking {
        val searchJson = """
            {
              "nextPageToken": "NEXT_PAGE_1",
              "items": [
                {
                  "id": {"videoId": "NewDrop1234"},
                  "snippet": {
                    "title": "New Track (Clip Officiel) - Audio Freestyle Teaser #Shorts",
                    "channelTitle": "Draganov",
                    "channelId": "UC1234567890123456789012",
                    "publishedAt": "2026-12-19T19:00:00Z",
                    "thumbnails": {"high": {"url": "https://i.ytimg.com/vi/NewDrop1234/hqdefault.jpg"}}
                  }
                }
              ]
            }
        """.trimIndent()
        val detailsJson = """
            {
              "items": [
                {
                  "id": "NewDrop1234",
                  "snippet": {"publishedAt": "2026-12-19T19:00:00Z"},
                  "contentDetails": {"duration": "PT42S"},
                  "statistics": {"viewCount": "125000"}
                }
              ]
            }
        """.trimIndent()

        val client = RecordingHttpClient { url ->
            when {
                url.contains("/search?") -> DiscoverHttpResponse(200, searchJson)
                url.contains("/videos?") -> DiscoverHttpResponse(200, detailsJson)
                else -> DiscoverHttpResponse(200, emptyDetailsJson())
            }
        }
        val api = YouTubeApiService(client) { YouTubeConfig(apiKey = "TEST_KEY", regionCode = "MA") }
        val page = api.searchMusicVideos("Draganov", order = YouTubeSearchOrder.DATE)

        val searchUrl = client.requestedUrls.first { it.contains("/search?") }
        assertFalse("videoCategoryId must not be forced", searchUrl.contains("videoCategoryId="))
        assertFalse("videoEmbeddable must not be forced", searchUrl.contains("videoEmbeddable="))
        assertFalse("topicId must not be forced", searchUrl.contains("topicId="))
        assertFalse("regionCode must not be forced when restrictSearchRegion=false", searchUrl.contains("regionCode="))
        assertFalse("publishedAfter must not be mandatory", searchUrl.contains("publishedAfter="))
        assertTrue(searchUrl.contains("order=date"))

        assertEquals(1, page.items.size)
        val item = page.items.first()
        assertEquals(42_000L, item.durationMs)
        assertEquals("2026-12-19T19:00:00Z", item.publishedAt)
        assertEquals("NEXT_PAGE_1", page.nextPageToken)
    }

    @Test
    fun configAndSearch_respectsOptionalRegionRestrictionAndPublishedAfter() = runBlocking {
        val unrestrictedCfg = YouTubeConfig(apiKey = "TEST", regionCode = "MA", restrictSearchRegion = false)
        assertNull(unrestrictedCfg.effectiveSearchRegionCode)
        assertEquals("MA", unrestrictedCfg.normalizedRegionCode)

        val restrictedCfg = YouTubeConfig(apiKey = "TEST", regionCode = "ma", restrictSearchRegion = true)
        assertEquals("MA", restrictedCfg.effectiveSearchRegionCode)

        val client = RecordingHttpClient { DiscoverHttpResponse(200, """{"items":[]}""") }
        val api = YouTubeApiService(client) { restrictedCfg }
        api.searchMusicVideos(
            query = "ElGrandeToto",
            order = YouTubeSearchOrder.DATE,
            publishedAfterIso = "2026-12-01T00:00:00Z"
        )
        val url = client.requestedUrls.single()
        assertTrue(url.contains("regionCode=MA"))
        assertTrue(url.contains("publishedAfter=2026-12-01T00%3A00%3A00Z"))
    }

    @Test
    fun queryExpander_generatesArabicFrenchAndLatinVariantsWithoutOfficialSuffix() {
        val rapVariants = YouTubeQueryExpander.expandVariants("rap marocain")
        assertTrue(rapVariants.contains("rap marocain"))
        assertTrue(rapVariants.contains("moroccan rap"))
        assertTrue(rapVariants.contains("راب مغربي"))

        val artistVariants = YouTubeQueryExpander.expandVariants("Draganov")
        assertTrue(artistVariants.contains("Draganov"))
        assertTrue(artistVariants.contains("دراجانوف"))

        val hliwaOr = YouTubeQueryExpander.buildOrQuery("7liwa")
        assertTrue(hliwaOr.contains("7liwa"))
        assertTrue(hliwaOr.contains("hliwa"))
        assertTrue(hliwaOr.contains("حليوة"))
        assertFalse(YouTubeCategory.MOROCCAN_RAP.searchQuery.contains("official", ignoreCase = true))
        assertFalse(YouTubeCategory.NEW_MUSIC.searchQuery.contains("official", ignoreCase = true))
    }

    @Test
    fun complementarySearchAndRegionComparison_mergesFreshAndGlobalOnlyReleasesWithoutDuplicates() = runBlocking {
        val client = RecordingHttpClient { url ->
            when {
                url.contains("/search?") && url.contains("order=relevance") -> DiscoverHttpResponse(
                    200,
                    """{"nextPageToken":"REL_2","items":[{"id":{"videoId":"ClassicHit1"},"snippet":{"title":"Classic","channelTitle":"Artist","publishedAt":"2023-05-01T12:00:00Z"}}]}"""
                )
                url.contains("/search?") && url.contains("order=date") && url.contains("regionCode=MA") -> DiscoverHttpResponse(
                    200,
                    """{"items":[{"id":{"videoId":"RegionalNew"},"snippet":{"title":"Regional Fresh","channelTitle":"Artist","publishedAt":"2026-12-18T12:00:00Z"}},{"id":{"videoId":"ClassicHit1"},"snippet":{"title":"Classic","channelTitle":"Artist","publishedAt":"2023-05-01T12:00:00Z"}}]}"""
                )
                url.contains("/search?") && url.contains("order=date") -> DiscoverHttpResponse(
                    200,
                    """{"nextPageToken":"DATE_2","items":[{"id":{"videoId":"GlobalDrop1"},"snippet":{"title":"Diaspora Drop","channelTitle":"Artist","publishedAt":"2026-12-20T09:00:00Z"}}]}"""
                )
                else -> DiscoverHttpResponse(200, emptyDetailsJson())
            }
        }
        val repo = YouTubeRepository(YouTubeApiService(client) { YouTubeConfig(apiKey = "TEST", regionCode = "MA") })

        val merged = repo.searchComplementary(
            query = "Draganov",
            compareRegionalAndGlobal = true
        ).getOrThrow()
        val ids = merged.items.map { it.videoId }
        assertEquals(listOf("ClassicHit1", "GlobalDrop1", "RegionalNew"), ids)
        assertEquals("REL_2", merged.nextPageToken)

        val comparison = repo.compareRegionalVsGlobalSearch("Draganov", order = YouTubeSearchOrder.DATE).getOrThrow()
        assertEquals(1, comparison.globalOnlyCount)
        assertEquals(2, comparison.regionalOnlyCount)
        assertEquals("GlobalDrop1", comparison.mergedItems.first().videoId)
    }

    @Test
    fun channelUploads_usesChannelsAndPlaylistItemsAndCachesRequests() = runBlocking {
        val channelId = "UC1234567890123456789012"
        val playlistId = "UU1234567890123456789012"
        assertTrue(YouTubeUrlBuilder.isValidChannelId(channelId))
        assertEquals(playlistId, YouTubeUrlBuilder.uploadsPlaylistIdFromChannelId(channelId))

        val playlistCalls = AtomicInteger(0)
        val client = RecordingHttpClient { url ->
            when {
                url.contains("/channels?") -> DiscoverHttpResponse(
                    200,
                    """{"items":[{"id":"$channelId","contentDetails":{"relatedPlaylists":{"uploads":"$playlistId"}}}]}"""
                )
                url.contains("/playlistItems?") -> {
                    playlistCalls.incrementAndGet()
                    DiscoverHttpResponse(
                        200,
                        """
                        {
                          "nextPageToken": "PL_PAGE_2",
                          "items": [
                            {
                              "snippet": {
                                "title": "Deleted video",
                                "resourceId": {"videoId": "DeletedVid1"}
                              }
                            },
                            {
                              "snippet": {
                                "title": "Fresh Official Upload",
                                "videoOwnerChannelTitle": "Draganov",
                                "videoOwnerChannelId": "$channelId",
                                "publishedAt": "2026-12-19T12:00:00Z",
                                "resourceId": {"videoId": "UploadNew01"}
                              },
                              "contentDetails": {
                                "videoId": "UploadNew01",
                                "videoPublishedAt": "2026-12-20T08:00:00Z"
                              }
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                }
                url.contains("/videos?") -> DiscoverHttpResponse(
                    200,
                    """{"items":[{"id":"UploadNew01","contentDetails":{"duration":"PT2M55S"},"statistics":{"viewCount":"99000"},"snippet":{"publishedAt":"2026-12-20T08:00:00Z"}}]}"""
                )
                else -> DiscoverHttpResponse(200, emptyDetailsJson())
            }
        }

        val repo = YouTubeRepository(YouTubeApiService(client) { YouTubeConfig(apiKey = "TEST") })
        val first = repo.fetchChannelUploads(channelId, maxResults = 10).getOrThrow()
        assertEquals(1, first.items.size)
        assertEquals("UploadNew01", first.items[0].videoId)
        assertEquals("2026-12-20T08:00:00Z", first.items[0].publishedAt)
        assertEquals(175_000L, first.items[0].durationMs)
        assertEquals("PL_PAGE_2", first.nextPageToken)
        assertFalse(first.fromCache)

        val second = repo.fetchChannelUploads(channelId, maxResults = 10).getOrThrow()
        assertTrue(second.fromCache)
        assertEquals(1, playlistCalls.get())
    }

    @Test
    fun paginationMerge_deduplicatesPreservesRicherMetadataAndPreventsTokenLoops() {
        val page1 = YouTubeSearchPage(
            items = listOf(
                YouTubeVideoItem(videoId = "VideoA12345", title = "A", channelTitle = "Ch", durationMs = 0L, viewCount = 100L),
                YouTubeVideoItem(videoId = "VideoB12345", title = "B", channelTitle = "Ch", publishedAt = "2026-12-19T10:00:00Z")
            ),
            nextPageToken = "TOKEN_2"
        )
        val page2SameToken = YouTubeSearchPage(
            items = listOf(
                YouTubeVideoItem(videoId = "VideoA12345", title = "A", channelTitle = "Ch", durationMs = 180_000L, viewCount = 500L, publishedAt = "2026-12-20T10:00:00Z"),
                YouTubeVideoItem(videoId = "VideoC12345", title = "C", channelTitle = "Ch", publishedAt = "2026-12-18T10:00:00Z")
            ),
            nextPageToken = "TOKEN_2"
        )

        val merged = page1.mergeWith(page2SameToken)
        assertEquals(listOf("VideoA12345", "VideoB12345", "VideoC12345"), merged.items.map { it.videoId })
        assertEquals(180_000L, merged.items[0].durationMs)
        assertEquals(500L, merged.items[0].viewCount)
        assertEquals("2026-12-20T10:00:00Z", merged.items[0].publishedAt)
        assertNull("Repeated nextPageToken must be cleared to prevent infinite loops", merged.nextPageToken)
    }

    @Test
    fun publishedAtParserAndFeedLatestReleases_neverFabricateDatesAndDedupConcurrentSearches() = runBlocking {
        val recentEpoch = YouTubeUrlBuilder.parsePublishedAtEpochMs("2026-12-19T12:00:00Z")
        assertNotNull(recentEpoch)
        assertNull(YouTubeUrlBuilder.parsePublishedAtEpochMs(null))
        assertNull(YouTubeUrlBuilder.parsePublishedAtEpochMs("not-a-date"))

        val videoWithoutDate = YouTubeVideoItem(videoId = "NoDate12345", title = "Unknown Date", channelTitle = "Ch", publishedAt = null)
        assertFalse(videoWithoutDate.isPublishedWithinDays(recentEpoch!!, maxAgeDays = 7))

        val recentVideo = YouTubeVideoItem(videoId = "Recent12345", title = "Fresh", channelTitle = "Ch", publishedAt = "2026-12-18T12:00:00Z")
        assertTrue(recentVideo.isPublishedWithinDays(recentEpoch, maxAgeDays = 7))
        assertFalse(recentVideo.isPublishedWithinDays(recentEpoch + 30L * 86_400_000L, maxAgeDays = 7))

        val searchCalls = AtomicInteger(0)
        val slowClient = RecordingHttpClient { url ->
            if (url.contains("/search?")) {
                searchCalls.incrementAndGet()
                delay(40)
                DiscoverHttpResponse(200, """{"items":[{"id":{"videoId":"DedupVid123"},"snippet":{"title":"Hit","channelTitle":"Ch","publishedAt":"2026-12-19T00:00:00Z"}}]}""")
            } else {
                DiscoverHttpResponse(200, emptyDetailsJson())
            }
        }
        val repo = YouTubeRepository(YouTubeApiService(slowClient) { YouTubeConfig(apiKey = "TEST") })
        val d1 = async { repo.search("Stormy", order = YouTubeSearchOrder.DATE) }
        val d2 = async { repo.search("Stormy", order = YouTubeSearchOrder.DATE) }
        assertEquals(d1.await().getOrThrow().items.size, d2.await().getOrThrow().items.size)
        assertEquals("Concurrent identical searches must be deduplicated into 1 API call", 1, searchCalls.get())
    }
}
