package com.novamusic.player.data.youtube

import com.novamusic.player.data.discover.DiscoverHttpClient
import com.novamusic.player.data.discover.DiscoverHttpResponse
import com.novamusic.player.data.discover.DownloadedFileInfo
import com.novamusic.player.ui.player.buildBackgroundIFrameHtml
import com.novamusic.player.ui.player.buildBackgroundYouTubeEmbedUrl
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class OfficialMusicVideoMatcherTest {

    @Test
    fun buildCacheKey_prefersValidIsrcAndNormalizesTrackFallback() {
        val withIsrc = OfficialMusicVideoMatcher.TrackLookupInput(
            title = "Blinding Lights (Explicit)",
            artist = "The Weeknd",
            album = "After Hours",
            isrc = "us-ug1-19-04206"
        )
        assertEquals("isrc:USUG11904206", OfficialMusicVideoMatcher.buildCacheKey(withIsrc))

        val withoutIsrc = OfficialMusicVideoMatcher.TrackLookupInput(
            title = "Blinding Lights (Feat. Rosalia)",
            artist = "The Weeknd & Friends",
            album = "After Hours",
            isrc = "not-an-isrc"
        )
        assertEquals("track:the weeknd|blinding lights|after hours", OfficialMusicVideoMatcher.buildCacheKey(withoutIsrc))
    }

    @Test
    fun buildLookupQueries_ordersIsrcThenPrimaryThenAlbumFallback() {
        val input = OfficialMusicVideoMatcher.TrackLookupInput(
            title = "Starboy (ft. Daft Punk)",
            artist = "The Weeknd",
            album = "Starboy",
            isrc = "USUG11601119"
        )
        val queries = OfficialMusicVideoMatcher.buildLookupQueries(input)
        assertEquals("USUG11601119" to true, queries[0])
        assertEquals("The Weeknd Starboy official music video" to false, queries[1])
        // Album matches cleaned title, so no redundant 3rd query should be emitted.
        assertEquals(2, queries.size)

        val distinctAlbum = input.copy(album = "After Hours")
        val queriesWithAlbum = OfficialMusicVideoMatcher.buildLookupQueries(distinctAlbum)
        assertEquals(3, queriesWithAlbum.size)
        assertEquals("The Weeknd Starboy After Hours official music video" to false, queriesWithAlbum[2])
    }

    @Test
    fun verifyAndSelectBestMatch_prioritizesOfficialVevoOverTopicAndUnofficialUploads() {
        val track = OfficialMusicVideoMatcher.TrackLookupInput(
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            durationMs = 200_000L
        )
        val topicUpload = candidate(
            videoId = "TopicVid001",
            title = "Blinding Lights",
            channelTitle = "The Weeknd - Topic",
            durationMs = 200_000L,
            viewCount = 120_000_000L
        )
        val unofficialUpload = candidate(
            videoId = "FanUpload01",
            title = "The Weeknd - Blinding Lights (Official Music Video)",
            channelTitle = "RandomMusicClips",
            durationMs = 202_000L,
            viewCount = 50_000L
        )
        val officialVevo = candidate(
            videoId = "4NRXx6U8ABQ",
            title = "The Weeknd - Blinding Lights (Official Video)",
            channelTitle = "TheWeekndVEVO",
            durationMs = 262_000L,
            viewCount = 850_000_000L
        )

        val match = OfficialMusicVideoMatcher.verifyAndSelectBestMatch(
            input = track,
            candidates = listOf(topicUpload, unofficialUpload, officialVevo)
        )
        assertNotNull(match)
        assertEquals("4NRXx6U8ABQ", match!!.videoId)
        assertTrue(match.isOfficialChannel)
    }

    @Test
    fun verifyAndSelectBestMatch_acceptsVerifiedRecordLabelWhenArtistInTitleOrDescription() {
        val track = OfficialMusicVideoMatcher.TrackLookupInput(
            title = "Midnight Echo",
            artist = "Nova Artist",
            album = "Nightfall",
            durationMs = 210_000L
        )
        val labelUpload = candidate(
            videoId = "LabelVid001",
            title = "Midnight Echo (Official Music Video)",
            channelTitle = "Atlantic Records",
            description = "Official music video for Midnight Echo by Nova Artist from the album Nightfall.",
            durationMs = 215_000L,
            viewCount = 1_200_000L
        )

        val match = OfficialMusicVideoMatcher.verifyAndSelectBestMatch(
            input = track,
            candidates = listOf(labelUpload)
        )
        assertNotNull(match)
        assertEquals("LabelVid001", match!!.videoId)
        assertTrue(match.isVerifiedLabel)
    }

    @Test
    fun verifyAndSelectBestMatch_neverCrossMatchesDifferentArtistWithSameSongTitle() {
        val adeleHello = OfficialMusicVideoMatcher.TrackLookupInput(
            title = "Hello",
            artist = "Adele",
            album = "25",
            durationMs = 295_000L
        )
        val lionelRichieHello = candidate(
            videoId = "LionelHel01",
            title = "Lionel Richie - Hello (Official Music Video)",
            channelTitle = "LionelRichieVEVO",
            durationMs = 250_000L,
            viewCount = 400_000_000L
        )

        val match = OfficialMusicVideoMatcher.verifyAndSelectBestMatch(
            input = adeleHello,
            candidates = listOf(lionelRichieHello)
        )
        assertNull(match)
    }

    @Test
    fun verifyAndSelectBestMatch_rejectsCoversKaraokeReactionsAudioOnlyAndNonEmbeddable() {
        val track = OfficialMusicVideoMatcher.TrackLookupInput(
            title = "Shape of You",
            artist = "Ed Sheeran",
            durationMs = 233_000L
        )
        val badCandidates = listOf(
            candidate("CoverVid001", "Ed Sheeran - Shape of You (Cover)", "EdSheeranVEVO", 233_000L),
            candidate("Karaoke0001", "Ed Sheeran - Shape of You (Karaoke)", "SingKing", 233_000L),
            candidate("ReactVid001", "Ed Sheeran - Shape of You Reaction!", "MusicReacts", 233_000L),
            candidate("SlowedVid01", "Ed Sheeran - Shape of You (Slowed + Reverb)", "EdSheeranVEVO", 260_000L),
            candidate("RemixVid001", "Ed Sheeran - Shape of You (Club Remix)", "EdSheeranVEVO", 233_000L),
            candidate("AudioOnly01", "Ed Sheeran - Shape of You (Official Audio)", "Ed Sheeran", 233_000L),
            candidate("LyricsVid01", "Ed Sheeran - Shape of You (Official Lyric Video)", "Ed Sheeran", 233_000L),
            candidate("NoEmbed0001", "Ed Sheeran - Shape of You (Official Music Video)", "EdSheeranVEVO", 233_000L, embeddable = false),
            candidate("Unlisted001", "Ed Sheeran - Shape of You (Official Music Video)", "EdSheeranVEVO", 233_000L, privacyStatus = "unlisted"),
            candidate("Upcoming001", "Ed Sheeran - Shape of You (Official Music Video)", "EdSheeranVEVO", 233_000L, liveBroadcastContent = "upcoming"),
            candidate("TooLong0001", "Ed Sheeran - Shape of You (Official Music Video)", "EdSheeranVEVO", 550_000L),
            candidate("TooShort001", "Ed Sheeran - Shape of You (Official Music Video)", "EdSheeranVEVO", 120_000L)
        )

        val match = OfficialMusicVideoMatcher.verifyAndSelectBestMatch(
            input = track,
            candidates = badCandidates
        )
        assertNull(match)
    }

    @Test
    fun verifyAndSelectBestMatch_allowsRemixWhenRequestedByTrackTitle() {
        val track = OfficialMusicVideoMatcher.TrackLookupInput(
            title = "Levitating (Remix)",
            artist = "Dua Lipa",
            durationMs = 203_000L
        )
        val remixVideo = candidate(
            videoId = "RemixOk0001",
            title = "Dua Lipa - Levitating Remix (Official Music Video)",
            channelTitle = "Dua Lipa",
            durationMs = 215_000L,
            viewCount = 50_000_000L
        )
        val match = OfficialMusicVideoMatcher.verifyAndSelectBestMatch(track, listOf(remixVideo))
        assertNotNull(match)
        assertEquals("RemixOk0001", match!!.videoId)
    }

    @Test
    fun repositoryCache_persistsPositiveAndNegativeResultsAndNeverCachesOfflineFailures() = runBlocking {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "nova_mv_cache_test_${System.nanoTime()}")
        tempDir.mkdirs()
        try {
            val nowMs = AtomicLong(1_700_000_000_000L)
            val requestCount = AtomicInteger(0)
            var mode = "match"

            val fakeClient = object : DiscoverHttpClient {
                override fun isNetworkAvailable(): Boolean = mode != "offline"

                override suspend fun getJson(url: String, headers: Map<String, String>): String =
                    getResponse(url, headers).body

                override suspend fun getResponse(url: String, headers: Map<String, String>): DiscoverHttpResponse {
                    requestCount.incrementAndGet()
                    if (mode == "offline") throw IOException("No network")
                    return when {
                        url.contains("/search") && mode == "match" -> DiscoverHttpResponse(
                            200,
                            """
                            {
                              "items": [
                                {
                                  "id": {"kind": "youtube#video", "videoId": "4NRXx6U8ABQ"},
                                  "snippet": {
                                    "title": "The Weeknd - Blinding Lights (Official Video)",
                                    "channelTitle": "TheWeekndVEVO",
                                    "channelId": "UCF_fDSgPpBQuh1MsUTgIARQ",
                                    "liveBroadcastContent": "none",
                                    "description": "Official video for Blinding Lights",
                                    "thumbnails": {"high": {"url": "https://i.ytimg.com/vi/4NRXx6U8ABQ/hqdefault.jpg"}}
                                  }
                                }
                              ]
                            }
                            """.trimIndent()
                        )
                        url.contains("/search") -> DiscoverHttpResponse(200, """{"items":[]}""")
                        url.contains("/videos") -> DiscoverHttpResponse(
                            200,
                            """
                            {
                              "items": [
                                {
                                  "id": "4NRXx6U8ABQ",
                                  "contentDetails": {"duration": "PT4M22S"},
                                  "statistics": {"viewCount": "850000000"},
                                  "snippet": {"categoryId": "10", "liveBroadcastContent": "none"},
                                  "status": {"embeddable": true, "privacyStatus": "public"}
                                }
                              ]
                            }
                            """.trimIndent()
                        )
                        else -> DiscoverHttpResponse(404, "{}")
                    }
                }

                override suspend fun downloadFile(
                    url: String,
                    destinationFile: File,
                    headers: Map<String, String>,
                    onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit
                ): DownloadedFileInfo = throw UnsupportedOperationException()
            }

            val api = YouTubeApiService(fakeClient) { YouTubeConfig(apiKey = "test-api-key") }
            val repo1 = YouTubeRepository(apiService = api, cacheDir = tempDir, clockMs = { nowMs.get() })

            val weekndTrack = OfficialMusicVideoMatcher.TrackLookupInput(
                title = "Blinding Lights",
                artist = "The Weeknd",
                album = "After Hours",
                durationMs = 200_000L
            )

            // 1. Fresh lookup finds and caches verified official MV.
            val first = repo1.resolveOfficialMusicVideoForInput(weekndTrack)
            assertTrue(first is MusicVideoBackgroundState.Matched)
            assertEquals("4NRXx6U8ABQ", (first as MusicVideoBackgroundState.Matched).match.videoId)
            assertFalse(first.fromCache)
            val callsAfterFirst = requestCount.get()
            assertTrue(callsAfterFirst >= 1)

            // 2. New repository instance reads from disk cache with ZERO network calls.
            val repo2 = YouTubeRepository(apiService = api, cacheDir = tempDir, clockMs = { nowMs.get() })
            val cached = repo2.resolveOfficialMusicVideoForInput(weekndTrack)
            assertTrue(cached is MusicVideoBackgroundState.Matched)
            assertTrue((cached as MusicVideoBackgroundState.Matched).fromCache)
            assertEquals(callsAfterFirst, requestCount.get())

            // 3. Marking the video unembeddable replaces the cache entry with negative result.
            repo2.markOfficialMusicVideoUnembeddableForInput(weekndTrack, "4NRXx6U8ABQ")
            val afterBlock = repo2.resolveOfficialMusicVideoForInput(weekndTrack)
            assertTrue(afterBlock is MusicVideoBackgroundState.NoMatch)

            // 4. Offline error returns Unavailable and does NOT poison negative cache.
            val offlineTrack = OfficialMusicVideoMatcher.TrackLookupInput(
                title = "Offline Song",
                artist = "Offline Artist",
                durationMs = 190_000L
            )
            mode = "offline"
            val offlineResult = repo2.resolveOfficialMusicVideoForInput(offlineTrack)
            assertTrue(offlineResult is MusicVideoBackgroundState.Unavailable)
            val callsAfterOffline = requestCount.get()

            mode = "empty"
            val retryResult = repo2.resolveOfficialMusicVideoForInput(offlineTrack)
            assertTrue(retryResult is MusicVideoBackgroundState.NoMatch)
            assertTrue(requestCount.get() > callsAfterOffline)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun backgroundYouTubeEmbed_disablesCaptionsAndSuppressesRuntimeModules() {
        val url = buildBackgroundYouTubeEmbedUrl(
            videoId = "4NRXx6U8ABQ",
            origin = "https://com.novamusic.player"
        )
        assertTrue(url.contains("https://www.youtube.com/embed/4NRXx6U8ABQ?"))
        assertTrue(url.contains("cc_load_policy=0"))
        assertTrue(url.contains("iv_load_policy=3"))
        assertTrue(url.contains("controls=0"))
        assertTrue(url.contains("mute=1"))
        assertTrue(url.contains("autoplay=1"))
        assertTrue(url.contains("playsinline=1"))
        assertTrue(url.contains("enablejsapi=1"))
        assertTrue(url.contains("loop=1"))
        assertTrue(url.contains("playlist=4NRXx6U8ABQ"))
        assertTrue(url.contains("origin=https%3A%2F%2Fcom.novamusic.player"))
        assertTrue(url.contains("widget_referrer=https%3A%2F%2Fcom.novamusic.player"))

        val html = buildBackgroundIFrameHtml(
            videoId = "4NRXx6U8ABQ",
            origin = "https://com.novamusic.player"
        )
        assertTrue(html.contains("&amp;cc_load_policy=0"))
        assertTrue(html.contains("unloadModule('captions')"))
        assertTrue(html.contains("setOption('captions', 'track', {})"))
        assertTrue(html.contains("onApiChange"))
        assertTrue(html.contains("NovaYouTubeBg.onFirstFrame()"))
        assertTrue(html.contains("background: #000"))

        assertEquals("", buildBackgroundYouTubeEmbedUrl("invalid", "https://com.novamusic.player"))
        assertEquals("", buildBackgroundIFrameHtml("bad/id?x=1", "https://com.novamusic.player"))
    }

    private fun candidate(
        videoId: String,
        title: String,
        channelTitle: String,
        durationMs: Long,
        viewCount: Long = 100_000L,
        description: String = "",
        embeddable: Boolean? = true,
        privacyStatus: String = "public",
        liveBroadcastContent: String = "none"
    ): YouTubeVideoItem = YouTubeVideoItem(
        videoId = videoId,
        title = title,
        channelTitle = channelTitle,
        channelId = "UC_TEST_CHANNEL",
        thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
        durationMs = durationMs,
        viewCount = viewCount,
        description = description,
        categoryId = "10",
        kind = "youtube#video",
        liveBroadcastContent = liveBroadcastContent,
        embeddable = embeddable,
        privacyStatus = privacyStatus
    )
}
