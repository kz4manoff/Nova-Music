package com.novamusic.player.data.youtube

import com.novamusic.player.data.discover.DiscoverHttpClient
import com.novamusic.player.data.discover.DiscoverHttpResponse
import com.novamusic.player.data.discover.DownloadedFileInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class YouTubeModelsAndApiTest {

    @Test
    fun durationParser_handlesStandardIsoFormats() {
        assertEquals(222_000L, YouTubeDurationParser.parseIso8601ToMillis("PT3M42S"))
        assertEquals(3_661_000L, YouTubeDurationParser.parseIso8601ToMillis("PT1H1M1S"))
        assertEquals(45_000L, YouTubeDurationParser.parseIso8601ToMillis("PT45S"))
        assertEquals(180_000L, YouTubeDurationParser.parseIso8601ToMillis("PT3M"))
        assertEquals(0L, YouTubeDurationParser.parseIso8601ToMillis("INVALID"))
        assertEquals(0L, YouTubeDurationParser.parseIso8601ToMillis(""))
    }

    @Test
    fun urlBuilder_validatesVideoIdsAndGeneratesSafeHttpsUrls() {
        assertTrue(YouTubeUrlBuilder.isValidVideoId("dQw4w9WgXcQ"))
        assertTrue(YouTubeUrlBuilder.isValidVideoId("AbC-_123456"))
        assertFalse(YouTubeUrlBuilder.isValidVideoId("short"))
        assertFalse(YouTubeUrlBuilder.isValidVideoId("bad'id\"1234"))
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            YouTubeUrlBuilder.watchUrl("dQw4w9WgXcQ")
        )
        assertTrue(YouTubeUrlBuilder.embedUrl("dQw4w9WgXcQ").startsWith("https://www.youtube.com/embed/dQw4w9WgXcQ?"))
        assertEquals("https://www.youtube.com", YouTubeUrlBuilder.watchUrl("invalid!"))
    }

    @Test
    fun toDiscoverTrack_neverExposesStreamOrDownloadUrls() {
        val item = YouTubeVideoItem(
            videoId = "dQw4w9WgXcQ",
            title = "Test Track",
            channelTitle = "Test Artist",
            thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            publishedAt = "2025-05-01T12:00:00Z",
            durationMs = 200_000L,
            viewCount = 1_500_000L
        )
        val track = item.toDiscoverTrack()
        assertEquals(YOUTUBE_PROVIDER_ID, track.providerId)
        assertNull(track.streamUrl)
        assertNull(track.downloadUrl)
        assertFalse(track.isDownloadAllowed)
        assertFalse(track.canStream)
        assertFalse(track.canDownload)
        assertTrue(track.stableSongId < -1_000_000L)
    }

    @Test
    fun parseErrorResponse_classifiesQuotaInvalidKeyAndHttpErrors() {
        val quotaJson = """
            {"error":{"code":403,"message":"Quota exceeded","errors":[{"reason":"quotaExceeded"}]}}
        """.trimIndent()
        assertTrue(YouTubeApiService.parseErrorResponse(403, quotaJson) is YouTubeException.QuotaExceeded)

        val invalidKeyJson = """
            {"error":{"code":400,"message":"API key not valid","errors":[{"reason":"keyInvalid"}]}}
        """.trimIndent()
        assertTrue(YouTubeApiService.parseErrorResponse(400, invalidKeyJson) is YouTubeException.InvalidApiKey)

        val unauthJson = """{"error":{"code":401,"message":"Unauthorized"}}"""
        assertTrue(YouTubeApiService.parseErrorResponse(401, unauthJson) is YouTubeException.Unauthorized)

        val accessDisabledJson = """
            {"error":{"code":403,"message":"Disabled","errors":[{"reason":"accessNotConfigured"}]}}
        """.trimIndent()
        assertTrue(YouTubeApiService.parseErrorResponse(403, accessDisabledJson) is YouTubeException.AccessNotConfigured)
    }

    @Test
    fun apiServiceAndRepository_enrichDurationsAndCacheRepeatSearches() = runBlocking {
        val searchCalls = AtomicInteger(0)
        val detailsCalls = AtomicInteger(0)

        val searchPayload = """
            {
              "nextPageToken": "PAGE_2_TOKEN",
              "pageInfo": {"totalResults": 50},
              "items": [
                {
                  "id": {"videoId": "AbCdEf12345"},
                  "snippet": {
                    "title": "Track &amp; Title",
                    "channelTitle": "Draganov",
                    "channelId": "UC123",
                    "publishedAt": "2025-03-15T10:00:00Z",
                    "thumbnails": {
                      "high": {"url": "https://i.ytimg.com/vi/AbCdEf12345/hqdefault.jpg"}
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val detailsPayload = """
            {
              "items": [
                {
                  "id": "AbCdEf12345",
                  "contentDetails": {"duration": "PT3M18S"},
                  "statistics": {"viewCount": "4200000"}
                }
              ]
            }
        """.trimIndent()

        val fakeClient = object : DiscoverHttpClient {
            override fun isNetworkAvailable(): Boolean = true
            override suspend fun getJson(url: String, headers: Map<String, String>): String =
                getResponse(url, headers).body

            override suspend fun getResponse(url: String, headers: Map<String, String>): DiscoverHttpResponse {
                return if (url.contains("/search?")) {
                    searchCalls.incrementAndGet()
                    DiscoverHttpResponse(200, searchPayload)
                } else {
                    detailsCalls.incrementAndGet()
                    DiscoverHttpResponse(200, detailsPayload)
                }
            }

            override suspend fun downloadFile(
                url: String,
                destinationFile: File,
                headers: Map<String, String>,
                onProgress: (Long, Long) -> Unit
            ): DownloadedFileInfo = error("Not used in YouTube tests")
        }

        val api = YouTubeApiService(fakeClient) {
            YouTubeConfig(apiKey = "TEST_KEY_NOT_REAL", regionCode = "MA")
        }
        val repo = YouTubeRepository(apiService = api)

        val first = repo.search("Draganov").getOrThrow()
        assertEquals(1, first.items.size)
        assertEquals("Track & Title", first.items.first().title)
        assertEquals(198_000L, first.items.first().durationMs)
        assertEquals(4_200_000L, first.items.first().viewCount)
        assertEquals("PAGE_2_TOKEN", first.nextPageToken)
        assertFalse(first.fromCache)

        val second = repo.search("Draganov").getOrThrow()
        assertTrue(second.fromCache)
        assertEquals(1, searchCalls.get())
        assertEquals(1, detailsCalls.get())
    }

    @Test
    fun missingApiKey_failsGracefullyWithTypedException() = runBlocking {
        val fakeClient = object : DiscoverHttpClient {
            override fun isNetworkAvailable(): Boolean = true
            override suspend fun getJson(url: String, headers: Map<String, String>): String = error("Should not be called")
            override suspend fun downloadFile(
                url: String,
                destinationFile: File,
                headers: Map<String, String>,
                onProgress: (Long, Long) -> Unit
            ): DownloadedFileInfo = error("Should not be called")
        }
        val api = YouTubeApiService(fakeClient) { YouTubeConfig(apiKey = "") }
        val repo = YouTubeRepository(apiService = api)
        val result = repo.search("Draganov")
        assertTrue(result.isFailure)
        assertNotNull(result.exceptionOrNull())
        assertTrue(result.exceptionOrNull() is YouTubeException.MissingApiKey)
    }

    @Test
    fun parseSearchResponse_skipsChannelsAndPlaylistsAndKeepsVideosOnly() {
        val mixedPayload = """
            {
              "nextPageToken": "NEXT_1",
              "pageInfo": {"totalResults": 3},
              "items": [
                {
                  "id": {"kind": "youtube#channel", "channelId": "UC_CHANNEL_ONLY"},
                  "snippet": {"title": "Draganov Official Channel", "channelTitle": "Draganov"}
                },
                {
                  "id": {"kind": "youtube#playlist", "playlistId": "PL_LIST_ONLY"},
                  "snippet": {"title": "Draganov Best Hits", "channelTitle": "Fan Mix"}
                },
                {
                  "id": {"kind": "youtube#video", "videoId": "VidMusic001"},
                  "snippet": {
                    "title": "Draganov - Test Track (Clip Officiel)",
                    "channelTitle": "Draganov",
                    "channelId": "UC_DRAG",
                    "publishedAt": "2026-01-10T18:00:00Z",
                    "liveBroadcastContent": "none",
                    "description": "Official music video",
                    "thumbnails": {
                      "high": {"url": "https://i.ytimg.com/vi/VidMusic001/hqdefault.jpg"}
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val parsed = YouTubeApiService.parseSearchResponse(mixedPayload)
        assertEquals(1, parsed.items.size)
        assertEquals("VidMusic001", parsed.items.first().videoId)
        assertEquals("youtube#video", parsed.items.first().kind)
        assertEquals("none", parsed.items.first().liveBroadcastContent)
        assertEquals("NEXT_1", parsed.nextPageToken)
    }

    @Test
    fun parseVideoDetailsResponse_capturesCategoryAndBroadcastState() {
        val detailsJson = """
            {
              "items": [
                {
                  "id": "VidMusic001",
                  "contentDetails": {"duration": "PT3M25S"},
                  "statistics": {"viewCount": "9500000"},
                  "snippet": {
                    "categoryId": "10",
                    "liveBroadcastContent": "none",
                    "description": "Official Audio",
                    "thumbnails": {
                      "high": {"url": "https://i.ytimg.com/vi/VidMusic001/hqdefault.jpg"}
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val map = YouTubeApiService.parseVideoDetailsResponse(detailsJson)
        val entry = map["VidMusic001"]
        assertNotNull(entry)
        assertEquals(205_000L, entry!!.durationMs)
        assertEquals(9_500_000L, entry.viewCount)
        assertEquals("10", entry.categoryId)
        assertEquals("none", entry.liveBroadcastContent)
        assertEquals("Official Audio", entry.description)
    }
}
