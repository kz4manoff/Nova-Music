package com.novamusic.player.data.youtube

import com.novamusic.player.data.discover.DiscoverHttpClient
import com.novamusic.player.data.discover.DiscoverHttpResponse
import com.novamusic.player.data.discover.DownloadedFileInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

class YouTubeSearchEngineTest {

    private val nowMs: Long = YouTubeSearchEngine.parsePublishedAtMillis("2026-12-20T12:00:00Z")!!

    private fun track(
        id: String,
        title: String,
        channel: String,
        publishedAt: String = "2026-01-15T12:00:00Z",
        durationMs: Long = 195_000L,
        viewCount: Long = 500_000L,
        description: String = "",
        categoryId: String = "10",
        kind: String = "youtube#video",
        liveBroadcastContent: String = "none",
        matchedQueries: List<String> = emptyList()
    ) = YouTubeVideoItem(
        videoId = id,
        title = title,
        channelTitle = channel,
        publishedAt = publishedAt,
        durationMs = durationMs,
        viewCount = viewCount,
        description = description,
        categoryId = categoryId,
        kind = kind,
        liveBroadcastContent = liveBroadcastContent,
        matchedQueries = matchedQueries
    )

    @Test
    fun buildSearchPlan_generatesAllFourRelevanceQueriesAndSeparateNewReleasesQuery() {
        val plan = YouTubeSearchEngine.buildSearchPlan("Draganov")
        assertEquals(
            listOf(
                "Draganov",
                "Draganov music",
                "Draganov official audio",
                "Draganov latest releases"
            ),
            plan.relevanceQueries
        )
        assertEquals("Draganov", plan.newReleasesQuery)
    }

    @Test
    fun normalize_preservesDigitsAndMatchesMoroccanArtists() {
        assertEquals("7liwa", YouTubeSearchEngine.normalize("7liwa"))
        assertEquals("l7or", YouTubeSearchEngine.normalize("L7or"))
        assertEquals("dizzy dros", YouTubeSearchEngine.normalize("Dizzy DROS!"))
        assertEquals("elgrandetoto", YouTubeSearchEngine.normalize("ElGrandeToto"))

        val artists = listOf("Draganov", "ElGrandeToto", "Stormy", "Dizzy DROS", "7liwa", "Tagne", "Inkonnu", "L7or")
        for (artist in artists) {
            val official = track(
                id = "Art_${artist.filter { it.isLetterOrDigit() }}".padEnd(11, '0').take(11),
                title = "$artist - New Single (Clip Officiel)",
                channel = artist,
                viewCount = 1_200_000L
            )
            assertTrue("Expected $artist to pass relevance filter", YouTubeSearchEngine.isRelevantMusicVideo(official, artist))
        }
    }

    @Test
    fun filter_rejectsChannelsTutorialsInterviewsReactionsPodcastsAndNonMusicCategories() {
        val query = "ElGrandeToto"

        assertFalse(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("ChanOnly001", "ElGrandeToto Official", "ElGrandeToto", kind = "youtube#channel"),
                query
            )
        )
        assertFalse(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("TutVideo001", "How to make an ElGrandeToto type beat tutorial FL Studio", "Beat Maker"),
                query
            )
        )
        assertFalse(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("IntVideo001", "ElGrandeToto Full Interview - Podcast Episode 42", "Rap Radio"),
                query
            )
        )
        assertFalse(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("ReaVideo001", "First Time Hearing ElGrandeToto Reaction!", "React Bros"),
                query
            )
        )
        assertFalse(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("VlogVid0001", "ElGrandeToto Daily Vlog Behind the Scenes", "Vlogs MA"),
                query
            )
        )
        assertFalse(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("NewsVid0001", "ElGrandeToto Drama & Beef Explained News", "Morocco News"),
                query
            )
        )
        assertFalse(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("CatWrong001", "Random gaming clip mentioning ElGrandeToto", "GamerX", categoryId = "20"),
                query
            )
        )
        assertFalse(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("TooShort001", "ElGrandeToto teaser", "ElGrandeToto", durationMs = 20_000L),
                query
            )
        )
        assertFalse(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("Upcoming001", "ElGrandeToto - Premiere", "ElGrandeToto", liveBroadcastContent = "upcoming"),
                query
            )
        )

        // Official music video & official audio MUST pass
        assertTrue(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("GoodVid0001", "ElGrandeToto - SALGOAT (Official Music Video)", "ElGrandeToto"),
                query
            )
        )
        assertTrue(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("GoodAud0001", "ElGrandeToto - Blue Love (Audio Officiel)", "ElGrandeToto - Topic"),
                query
            )
        )

        // Spacing variant query "El Grande Toto" still matches channel "ElGrandeToto"
        assertTrue(
            YouTubeSearchEngine.isRelevantMusicVideo(
                track("GoodSpa0001", "ElGrandeToto - Diplomatico (Official Audio)", "ElGrandeToto"),
                "El Grande Toto"
            )
        )
    }

    @Test
    fun filter_allowsInterviewWhenUserExplicitlySearchesForInterview() {
        val itw = track("IntAllow001", "Dizzy DROS Full Interview 2026", "Skyrock", categoryId = "24", description = "Official video interview")
        // Still blocked if category != 10 without strong music cue; with music category passes:
        val musicItw = itw.copy(categoryId = "10")
        assertTrue(YouTubeSearchEngine.isRelevantMusicVideo(musicItw, "Dizzy DROS interview"))
    }

    @Test
    fun ranking_prioritizesExactArtistAndTrackAndRetainsPopularOlderHits() {
        val exactClassicHit = track(
            id = "ClassicHit1",
            title = "Draganov - 3DABI (Clip Officiel)",
            channel = "Draganov",
            publishedAt = "2020-05-10T12:00:00Z", // Older hit MUST be retained & rank high!
            viewCount = 28_000_000L,
            matchedQueries = listOf("Draganov", "Draganov music", "Draganov official audio")
        )
        val unrelatedMention = track(
            id = "Unrelated01",
            title = "Some Indie Song (prod. friend)",
            channel = "Random Uploader",
            publishedAt = "2026-12-01T12:00:00Z",
            viewCount = 4_000L,
            description = "Inspired by Draganov",
            matchedQueries = listOf("Draganov latest releases")
        )
        val recentOfficial = track(
            id = "RecentOff01",
            title = "Draganov - NEW ERA (Official Music Video)",
            channel = "Draganov",
            publishedAt = "2026-12-10T12:00:00Z",
            viewCount = 900_000L,
            matchedQueries = listOf("Draganov", "Draganov latest releases")
        )

        val ranked = YouTubeSearchEngine.rankResults(
            items = listOf(unrelatedMention, exactClassicHit, recentOfficial),
            rawQuery = "Draganov",
            bestRankByVideoId = mapOf("ClassicHit1" to 0, "RecentOff01" to 1, "Unrelated01" to 9),
            order = YouTubeSearchOrder.RELEVANCE,
            nowEpochMs = nowMs
        )

        assertEquals(3, ranked.size)
        // Both official Draganov tracks outrank unrelated mention; older classic hit is NOT filtered out
        assertTrue(ranked.any { it.videoId == "ClassicHit1" })
        assertTrue(ranked.any { it.videoId == "RecentOff01" })
        assertEquals("Unrelated01", ranked.last().videoId)
    }

    @Test
    fun deduplicateTracks_collapsesSameVideoAndReuploadsButKeepsDistinctVersions() {
        val official = track(
            id = "Official001",
            title = "Stormy - Africain (Official Music Video)",
            channel = "Stormy",
            durationMs = 200_000L,
            viewCount = 12_000_000L,
            matchedQueries = listOf("Stormy")
        ).copy(relevanceScore = 180.0)
        val sameIdDuplicate = official.copy(matchedQueries = listOf("Stormy official audio"), viewCount = 12_500_000L)
        val reupload = track(
            id = "Reupload001",
            title = "Stormy - Africain [Official Audio]",
            channel = "Stormy",
            durationMs = 202_000L,
            viewCount = 400_000L,
            matchedQueries = listOf("Stormy music")
        ).copy(relevanceScore = 140.0)
        val remix = track(
            id = "RemixVer001",
            title = "Stormy - Africain (Remix) (Official Audio)",
            channel = "Stormy",
            durationMs = 215_000L,
            viewCount = 2_000_000L,
            matchedQueries = listOf("Stormy")
        ).copy(relevanceScore = 160.0)

        val deduped = YouTubeSearchEngine.deduplicateTracks(listOf(reupload, official, sameIdDuplicate, remix))
        assertEquals(2, deduped.size)
        val main = deduped.first { it.videoId == "Official001" }
        assertEquals(12_500_000L, main.viewCount)
        assertTrue(main.matchedQueries.contains("Stormy"))
        assertTrue(main.matchedQueries.contains("Stormy official audio"))
        assertTrue(main.matchedQueries.contains("Stormy music"))
        assertTrue(deduped.any { it.videoId == "RemixVer001" })
    }

    @Test
    fun rankNewReleases_sortsStrictlyByDateDescendingAndFiltersNoise() {
        val newest = track("New00000001", "Tagne - December Drop (Official Audio)", "Tagne", publishedAt = "2026-12-18T10:00:00Z")
        val older = track("Old00000001", "Tagne - Summer Track (Clip Officiel)", "Tagne", publishedAt = "2025-07-01T10:00:00Z")
        val mid = track("Mid00000001", "Tagne - Autumn Single (Official Video)", "Tagne", publishedAt = "2026-10-05T10:00:00Z")
        val interview = track("Itw00000001", "Tagne Interview 2026", "Radio MA", publishedAt = "2026-12-19T10:00:00Z")

        val releases = YouTubeSearchEngine.rankNewReleases(
            items = listOf(older, interview, newest, mid),
            rawQuery = "Tagne",
            nowEpochMs = nowMs
        )

        assertEquals(listOf("New00000001", "Mid00000001", "Old00000001"), releases.map { it.videoId })
    }

    @Test
    fun repositorySearchWithRanking_executesMultiQueriesDedupesAndPaginates() = runBlocking {
        val recordedSearchUrls = CopyOnWriteArrayList<String>()

        fun searchJson(nextToken: String?, items: String): String {
            val tokenPart = if (nextToken != null) "\"nextPageToken\":\"$nextToken\"," else ""
            return "{$tokenPart\"pageInfo\":{\"totalResults\":50},\"items\":[$items]}"
        }

        fun itemJson(videoId: String, title: String, channel: String, publishedAt: String, kind: String = "youtube#video"): String = """
            {"id":{"kind":"$kind","videoId":"$videoId"},"snippet":{"title":"$title","channelTitle":"$channel","channelId":"UC_1","publishedAt":"$publishedAt","liveBroadcastContent":"none","thumbnails":{"high":{"url":"https://i.ytimg.com/vi/$videoId/hqdefault.jpg"}}}}
        """.trimIndent()

        val fakeClient = object : DiscoverHttpClient {
            override fun isNetworkAvailable(): Boolean = true
            override suspend fun getJson(url: String, headers: Map<String, String>): String = getResponse(url, headers).body

            override suspend fun getResponse(url: String, headers: Map<String, String>): DiscoverHttpResponse {
                if (url.contains("/search?")) {
                    recordedSearchUrls.add(url)
                    val isDate = url.contains("order=date")
                    val isPage2 = url.contains("pageToken=P2_")
                    val body = when {
                        isDate && !isPage2 -> searchJson(
                            "NR_P2",
                            listOf(
                                itemJson("InkonnuNew1", "Inkonnu - Latest 2026 (Official Video)", "Inkonnu", "2026-12-15T12:00:00Z"),
                                itemJson("InkonnuItw1", "Inkonnu Interview Full", "Talk Show", "2026-12-19T12:00:00Z"),
                                itemJson("InkonnuOld1", "Inkonnu - 2024 Release (Official Audio)", "Inkonnu", "2024-06-01T12:00:00Z")
                            ).joinToString(",")
                        )
                        isDate && isPage2 -> searchJson(
                            null,
                            itemJson("InkonnuP2N1", "Inkonnu - Nov Release (Official Audio)", "Inkonnu", "2026-11-20T12:00:00Z")
                        )
                        !isDate && isPage2 -> searchJson(
                            null,
                            listOf(
                                // Duplicate of page 1 item MUST be deduped on merge
                                itemJson("InkonnuHit1", "Inkonnu - Classic Hit (Clip Officiel)", "Inkonnu", "2021-04-12T12:00:00Z"),
                                itemJson("InkonnuP2A1", "Inkonnu - Deep Cut (Official Audio)", "Inkonnu - Topic", "2023-08-18T12:00:00Z")
                            ).joinToString(",")
                        )
                        else -> searchJson(
                            "P2_TOKEN",
                            listOf(
                                itemJson("ChanIgnore1", "Inkonnu Channel", "Inkonnu", "2022-01-01T00:00:00Z", kind = "youtube#channel"),
                                itemJson("InkonnuHit1", "Inkonnu - Classic Hit (Clip Officiel)", "Inkonnu", "2021-04-12T12:00:00Z"),
                                itemJson("InkonnuTut1", "Inkonnu FL Studio Tutorial", "BeatLab", "2026-09-01T12:00:00Z")
                            ).joinToString(",")
                        )
                    }
                    return DiscoverHttpResponse(200, body)
                }
                return DiscoverHttpResponse(
                    200,
                    """
                    {"items":[
                      {"id":"InkonnuHit1","contentDetails":{"duration":"PT3M40S"},"statistics":{"viewCount":"15000000"},"snippet":{"categoryId":"10"}},
                      {"id":"InkonnuNew1","contentDetails":{"duration":"PT3M12S"},"statistics":{"viewCount":"800000"},"snippet":{"categoryId":"10"}},
                      {"id":"InkonnuOld1","contentDetails":{"duration":"PT2M55S"},"statistics":{"viewCount":"2000000"},"snippet":{"categoryId":"10"}},
                      {"id":"InkonnuP2A1","contentDetails":{"duration":"PT3M05S"},"statistics":{"viewCount":"600000"},"snippet":{"categoryId":"10"}},
                      {"id":"InkonnuP2N1","contentDetails":{"duration":"PT3M15S"},"statistics":{"viewCount":"450000"},"snippet":{"categoryId":"10"}}
                    ]}
                    """.trimIndent()
                )
            }

            override suspend fun downloadFile(
                url: String,
                destinationFile: File,
                headers: Map<String, String>,
                onProgress: (Long, Long) -> Unit
            ): DownloadedFileInfo = error("Unused")
        }

        val api = YouTubeApiService(fakeClient) { YouTubeConfig(apiKey = "TEST_KEY", regionCode = "MA") }
        val repo = YouTubeRepository(apiService = api, clockMs = { nowMs })

        val first = repo.searchWithRanking("Inkonnu").getOrThrow()

        // 4 relevance queries + 1 separate date-sorted New Releases query = 5 search requests
        assertEquals(5, recordedSearchUrls.size)
        val decodedQueries = recordedSearchUrls.map { url ->
            val qParam = Regex("[?&]q=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            URLDecoder.decode(qParam, "UTF-8")
        }
        assertTrue(decodedQueries.contains("Inkonnu"))
        assertTrue(decodedQueries.contains("Inkonnu music"))
        assertTrue(decodedQueries.contains("Inkonnu official audio"))
        assertTrue(decodedQueries.contains("Inkonnu latest releases"))
        assertTrue(recordedSearchUrls.any { it.contains("order=date") })

        // Channel and tutorial filtered out; duplicate collapsed to single hit
        assertEquals(listOf("InkonnuHit1"), first.results.map { it.videoId })
        // New releases exclude interview and sort newest-first
        assertEquals(listOf("InkonnuNew1", "InkonnuOld1"), first.newReleases.map { it.videoId })
        assertTrue(first.hasMore)
        assertTrue(first.hasMoreNewReleases)

        // Paginate results via cursors (fetching 2 at a time)
        val page2 = repo.loadMoreSearchPages(
            rawQuery = "Inkonnu",
            cursors = first.pageCursors,
            maxCursorsPerBatch = 2
        ).getOrThrow()
        val merged = YouTubeSearchEngine.mergePaginatedResults(
            existing = first.results,
            incoming = page2.results,
            rawQuery = "Inkonnu",
            nowEpochMs = nowMs
        )
        assertEquals(2, merged.size)
        assertTrue(merged.any { it.videoId == "InkonnuHit1" })
        assertTrue(merged.any { it.videoId == "InkonnuP2A1" })

        // Remaining untouched cursors still queued for further pagination
        assertEquals(2, page2.pageCursors.size)
    }

    @Test
    fun repositorySearchWithRanking_toleratesPartialQueryFailure() = runBlocking {
        val fakeClient = object : DiscoverHttpClient {
            override fun isNetworkAvailable(): Boolean = true
            override suspend fun getJson(url: String, headers: Map<String, String>): String = getResponse(url, headers).body
            override suspend fun getResponse(url: String, headers: Map<String, String>): DiscoverHttpResponse {
                if (url.contains("/search?")) {
                    return if (url.contains("latest+releases") || url.contains("latest%20releases")) {
                        DiscoverHttpResponse(403, """{"error":{"code":403,"errors":[{"reason":"quotaExceeded"}]}}""")
                    } else {
                        DiscoverHttpResponse(
                            200,
                            """{"items":[{"id":{"kind":"youtube#video","videoId":"L7orTrack01"},"snippet":{"title":"L7or - Casablanca (Official Music Video)","channelTitle":"L7or","publishedAt":"2026-05-01T12:00:00Z","liveBroadcastContent":"none"}}]}"""
                        )
                    }
                }
                return DiscoverHttpResponse(
                    200,
                    """{"items":[{"id":"L7orTrack01","contentDetails":{"duration":"PT3M30S"},"statistics":{"viewCount":"3100000"},"snippet":{"categoryId":"10"}}]}"""
                )
            }
            override suspend fun downloadFile(url: String, destinationFile: File, headers: Map<String, String>, onProgress: (Long, Long) -> Unit): DownloadedFileInfo = error("Unused")
        }

        val api = YouTubeApiService(fakeClient) { YouTubeConfig(apiKey = "TEST_KEY", regionCode = "MA") }
        val repo = YouTubeRepository(apiService = api, clockMs = { nowMs })
        val res = repo.searchWithRanking("L7or").getOrThrow()

        assertEquals(listOf("L7orTrack01"), res.results.map { it.videoId })
        assertTrue(res.partialWarning?.contains("quota", ignoreCase = true) == true)
        assertNull(res.newReleasesNextPageToken)
    }

    @Test
    fun repository_isolatesRegionalAndGlobalCacheAndRejectsInvalidChannelId() = runBlocking {
        val searchCalls = CopyOnWriteArrayList<String>()
        val fakeClient = object : DiscoverHttpClient {
            override fun isNetworkAvailable(): Boolean = true
            override suspend fun getJson(url: String, headers: Map<String, String>): String = getResponse(url, headers).body
            override suspend fun getResponse(url: String, headers: Map<String, String>): DiscoverHttpResponse {
                if (url.contains("/search?")) {
                    searchCalls.add(url)
                    val vid = if (url.contains("regionCode=MA")) "RegOnlyVid1" else "GlobOnlyVd1"
                    return DiscoverHttpResponse(
                        200,
                        """{"items":[{"id":{"kind":"youtube#video","videoId":"$vid"},"snippet":{"title":"Artist - New Track","channelTitle":"Artist","publishedAt":"2026-12-19T12:00:00Z"}}]}"""
                    )
                }
                return DiscoverHttpResponse(200, """{"items":[]}""")
            }
            override suspend fun downloadFile(url: String, destinationFile: File, headers: Map<String, String>, onProgress: (Long, Long) -> Unit): DownloadedFileInfo = error("Unused")
        }

        val api = YouTubeApiService(fakeClient) { YouTubeConfig(apiKey = "TEST_KEY", regionCode = "MA") }
        val repo = YouTubeRepository(apiService = api, clockMs = { nowMs })

        val comp = repo.compareRegionalVsGlobalSearch("Draganov", order = YouTubeSearchOrder.DATE).getOrThrow()
        assertEquals(2, searchCalls.size)
        assertEquals(1, comp.regionalOnlyCount)
        assertEquals(1, comp.globalOnlyCount)
        assertEquals(0, comp.overlapCount)

        // Second call hits cache without extra network requests
        val cachedComp = repo.compareRegionalVsGlobalSearch("Draganov", order = YouTubeSearchOrder.DATE).getOrThrow()
        assertEquals(2, searchCalls.size)
        assertEquals(2, cachedComp.mergedItems.size)

        // Invalid channel ID rejected cleanly
        val invalidUploads = repo.fetchChannelUploads("not-a-channel-id")
        assertTrue(invalidUploads.isFailure)
        assertTrue(invalidUploads.exceptionOrNull() is YouTubeException.BadRequest)
    }
}
