package com.novamusic.player.data.discover

import com.novamusic.player.data.youtube.YouTubeApiService
import com.novamusic.player.data.youtube.YouTubeConfig
import com.novamusic.player.data.youtube.YouTubeException
import com.novamusic.player.data.youtube.YouTubeRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * Comprehensive unit tests for the redesigned NOVA MUSIC Discover multi-provider engine,
 * honest unconfigured/approval-required/metadata-only states, Arabic/Moroccan rap search
 * normalization, malformed JSON resilience, provider registry isolation, and YouTube API edge cases.
 */
class DiscoverRedesignAndProvidersTest {

    private val noopHttpClient = object : DiscoverHttpClient {
        override fun isNetworkAvailable(): Boolean = true
        override suspend fun getJson(url: String, headers: Map<String, String>): String =
            error("Unexpected network call: $url")

        override suspend fun downloadFile(
            url: String,
            destinationFile: File,
            headers: Map<String, String>,
            onProgress: (Long, Long) -> Unit
        ): DownloadedFileInfo = error("Unexpected download call: $url")
    }

    @Test
    fun backendProxyParser_handlesValidNullsSourceUrlAndMalformedJson() {
        val provider = BackendProxyDiscoverProvider("https://proxy.example.com", noopHttpClient)
        assertTrue(provider.info.isConfigured)

        val tracksJson = """
            {
              "items": [
                {
                  "id": "b1",
                  "title": "Atlas Groove",
                  "artist": "Kenza",
                  "artistId": "art-1",
                  "album": null,
                  "durationMs": 215000,
                  "genre": "Hip-Hop",
                  "artworkUrl": "https://cdn.example.com/art.jpg",
                  "streamUrl": "https://cdn.example.com/audio.mp3",
                  "downloadUrl": "https://cdn.example.com/audio-dl.mp3",
                  "isDownloadAllowed": true,
                  "sourceUrl": "https://source.example.com/track/b1",
                  "licenseLabel": null
                },
                {
                  "id": "b2",
                  "title": "Stream Only",
                  "artist": "Kenza",
                  "streamUrl": "https://cdn.example.com/stream2.mp3",
                  "downloadUrl": "https://cdn.example.com/should-be-dropped.mp3",
                  "isDownloadAllowed": false,
                  "sourceUrl": "http://insecure.example.com/b2"
                },
                {
                  "id": "b3",
                  "title": "Insecure Stream Rejected",
                  "streamUrl": "http://insecure.example.com/audio.mp3"
                }
              ],
              "hasMore": false
            }
        """.trimIndent()

        val tracks = provider.parseTracksPage(tracksJson, limit = 10, offset = 0)
        assertEquals(2, tracks.items.size)
        assertFalse(tracks.hasMore)

        val t1 = tracks.items[0]
        assertEquals("Single", t1.album)
        assertNull(t1.licenseLabel)
        assertTrue(t1.canStream)
        assertTrue(t1.canDownload)
        assertEquals("https://source.example.com/track/b1", t1.resolveOriginalSourceUrl())

        val t2 = tracks.items[1]
        assertFalse(t2.canDownload)
        assertNull(t2.downloadUrl)
        assertNull(t2.resolveOriginalSourceUrl())

        val albumsJson = """{"data":[{"id":"a1","title":"Night EP","artist":"Kenza","trackCount":5,"sourceUrl":"https://source.example.com/album/a1"}]}"""
        val albums = provider.parseAlbumsPage(albumsJson, limit = 10, offset = 0)
        assertEquals(1, albums.items.size)
        assertEquals("https://source.example.com/album/a1", albums.items[0].sourceUrl)

        val playlistsJson = """{"data":[{"id":"p1","title":"Maghreb Mix","artist":"NOVA","trackCount":12,"sourceUrl":"https://source.example.com/pl/p1"}]}"""
        val playlists = provider.parsePlaylistsPage(playlistsJson, limit = 10, offset = 0)
        assertEquals(1, playlists.items.size)
        assertEquals("NOVA", playlists.items[0].ownerName)

        val artistsJson = """{"data":[{"id":"u1","name":"Kenza","handle":null,"isVerified":true,"sourceUrl":"https://source.example.com/u/1"}]}"""
        val artists = provider.parseArtistsPage(artistsJson, limit = 10, offset = 0)
        assertEquals(1, artists.items.size)
        assertNull(artists.items[0].handle)
        assertTrue(artists.items[0].isVerified)

        assertThrowsApiError { provider.parseTracksPage("", 10, 0) }
        assertThrowsApiError { provider.parseTracksPage("{broken", 10, 0) }
    }

    @Test
    fun soundCloudProvider_reportsUnconfiguredAndEnforcesPermissions() = runBlocking {
        val unconfigured = SoundCloudDiscoverProvider("", noopHttpClient)
        assertFalse(unconfigured.info.isConfigured)
        assertNotNull(unconfigured.info.setupInstructions)
        var threw = false
        try {
            unconfigured.searchTracks("Draganov", DiscoverCategory.MOROCCAN_RAP, 10, 0)
        } catch (e: DiscoverException.ProviderNotConfigured) {
            threw = true
        }
        assertTrue(threw)

        val collectionJson = """
            {
              "collection": [
                {
                  "id": 123,
                  "title": "Casablanca Flow",
                  "duration": 180000,
                  "genre": "Rap",
                  "streamable": true,
                  "downloadable": true,
                  "access": "playable",
                  "stream_url": "https://api.soundcloud.com/tracks/123/stream",
                  "download_url": "https://api.soundcloud.com/tracks/123/download",
                  "permalink_url": "https://soundcloud.com/artist/casablanca-flow",
                  "artwork_url": "https://i1.sndcdn.com/art-large.jpg",
                  "license": null,
                  "user": {"id": 50, "username": "RabatMC"}
                },
                {
                  "id": 124,
                  "title": "Blocked Track",
                  "streamable": true,
                  "access": "blocked",
                  "stream_url": "https://api.soundcloud.com/tracks/124/stream"
                },
                {
                  "id": 125,
                  "title": "Preview Only",
                  "streamable": false,
                  "downloadable": false,
                  "access": "preview",
                  "stream_url": "https://api.soundcloud.com/tracks/125/stream",
                  "download_url": "https://api.soundcloud.com/tracks/125/download",
                  "user": {"id": 51, "username": "Other"}
                }
              ],
              "next_href": "https://api.soundcloud.com/tracks?offset=3"
            }
        """.trimIndent()

        val page = SoundCloudDiscoverProvider.parseTracksResponse(collectionJson, limit = 3, offset = 0)
        assertEquals(2, page.items.size)
        assertTrue(page.hasMore)
        assertEquals(3, page.nextOffset)

        val playable = page.items[0]
        assertTrue(playable.canStream)
        assertTrue(playable.canDownload)
        assertEquals("https://soundcloud.com/artist/casablanca-flow", playable.resolveOriginalSourceUrl())
        assertTrue(playable.artworkUrl!!.contains("-t500x500."))
        assertNull(playable.licenseLabel)

        val notStreamable = page.items[1]
        assertFalse(notStreamable.canStream)
        assertFalse(notStreamable.canDownload)
        assertNull(notStreamable.streamUrl)
        assertNull(notStreamable.downloadUrl)

        val arrayJson = """[{"id":999,"title":"Array Track","streamable":true,"stream_url":"https://api.soundcloud.com/tracks/999/stream","user":{"id":1,"username":"Solo"}}]"""
        val arrayPage = SoundCloudDiscoverProvider.parseTracksResponse(arrayJson, limit = 5, offset = 0)
        assertEquals(1, arrayPage.items.size)
        assertFalse(arrayPage.hasMore)

        assertThrowsApiError { SoundCloudDiscoverProvider.parseTracksResponse("", 10, 0) }
        assertThrowsApiError { SoundCloudDiscoverProvider.parseTracksResponse("{invalid", 10, 0) }
        assertThrowsApiError { SoundCloudDiscoverProvider.parseTracksArray("[invalid", 10, 0) }
    }

    @Test
    fun audiomackProvider_requiresApprovalAndBlocksStreamingOnlyDownloads() = runBlocking {
        val unconfigured = AudiomackDiscoverProvider("", noopHttpClient)
        assertFalse(unconfigured.info.isConfigured)
        assertTrue(unconfigured.info.setupInstructions!!.contains("approval", ignoreCase = true))
        var threw = false
        try {
            unconfigured.fetchTrendingTracks(DiscoverCategory.ALL, 10, 0)
        } catch (e: DiscoverException.ProviderNotConfigured) {
            threw = true
        }
        assertTrue(threw)

        val tracksJson = """
            {
              "results": [
                {
                  "id": "am1",
                  "title": "Oujda Lights",
                  "artist": "Studio Artist",
                  "duration": 200,
                  "genre": "Hip-Hop",
                  "streaming_url": "https://music.audiomack.com/am1.mp3",
                  "download_url": "https://music.audiomack.com/am1-dl.mp3",
                  "downloadable": true,
                  "streaming_only": false,
                  "url_slug": "oujda-lights",
                  "uploader": {"id": "up1", "name": "Studio Artist", "url_slug": "studio-artist"}
                },
                {
                  "id": "am2",
                  "title": "Streaming Only Track",
                  "artist": "Studio Artist",
                  "duration": 180,
                  "streaming_url": "https://music.audiomack.com/am2.mp3",
                  "download_url": "https://music.audiomack.com/am2-dl.mp3",
                  "downloadable": true,
                  "streaming_only": true,
                  "uploader": {"id": "up1", "name": "Studio Artist"}
                }
              ]
            }
        """.trimIndent()

        val page = AudiomackDiscoverProvider.parseTracksPage(tracksJson, limit = 10, offset = 0)
        assertEquals(2, page.items.size)
        assertTrue(page.items[0].canDownload)
        assertEquals("https://audiomack.com/studio-artist/song/oujda-lights", page.items[0].resolveOriginalSourceUrl())

        assertTrue(page.items[1].canStream)
        assertFalse(page.items[1].canDownload)
        assertNull(page.items[1].downloadUrl)

        assertThrowsApiError { AudiomackDiscoverProvider.parseTracksPage("", 10, 0) }
        assertThrowsApiError { AudiomackDiscoverProvider.parseTracksPage("not json", 10, 0) }
    }

    @Test
    fun spotifyProvider_isStrictlyMetadataOnlyAcrossAllParsers() = runBlocking {
        val unconfigured = SpotifyDiscoverProvider("", noopHttpClient)
        assertFalse(unconfigured.info.isConfigured)
        assertTrue(unconfigured.info.metadataOnly)
        assertFalse(unconfigured.info.supportsDownloads)
        var threw = false
        try {
            unconfigured.searchTracks("ElGrandeToto", DiscoverCategory.ALL, 10, 0)
        } catch (e: DiscoverException.ProviderNotConfigured) {
            threw = true
        }
        assertTrue(threw)

        val tracksJson = """
            {
              "tracks": {
                "items": [
                  {
                    "id": "sp_t1",
                    "name": "Metadata Track",
                    "duration_ms": 210000,
                    "popularity": 85,
                    "preview_url": "https://p.scdn.co/mp3-preview/should-never-be-exposed",
                    "external_urls": {"spotify": "https://open.spotify.com/track/sp_t1"},
                    "artists": [{"id": "sp_a1", "name": "ElGrandeToto"}],
                    "album": {
                      "id": "sp_alb1",
                      "name": "27",
                      "release_date": "2023-11-24",
                      "images": [{"url": "https://i.scdn.co/image/cover.jpg"}]
                    }
                  }
                ],
                "next": "https://api.spotify.com/v1/search?offset=1"
              }
            }
        """.trimIndent()

        val tracks = SpotifyDiscoverProvider.parseTracksSearchResponse(tracksJson, limit = 1, offset = 0)
        assertEquals(1, tracks.items.size)
        assertTrue(tracks.hasMore)
        val t = tracks.items[0]
        assertEquals("spotify", t.providerId)
        assertNull(t.streamUrl)
        assertNull(t.downloadUrl)
        assertFalse(t.isDownloadAllowed)
        assertFalse(t.canStream)
        assertFalse(t.canDownload)
        assertEquals("https://open.spotify.com/track/sp_t1", t.resolveOriginalSourceUrl())

        val albumsJson = """{"albums":{"items":[{"id":"alb1","name":"Caméléon","album_type":"album","total_tracks":16,"artists":[{"id":"a1","name":"ElGrandeToto"}],"images":[{"url":"https://i.scdn.co/image/a.jpg"}],"external_urls":{"spotify":"https://open.spotify.com/album/alb1"}}],"next":null}}"""
        val albums = SpotifyDiscoverProvider.parseAlbumsResponse(albumsJson, limit = 10, offset = 0)
        assertEquals(1, albums.items.size)
        assertEquals("https://open.spotify.com/album/alb1", albums.items[0].sourceUrl)

        val playlistsJson = """{"playlists":{"items":[{"id":"pl1","name":"Moroccan Rap","owner":{"display_name":"Spotify"},"tracks":{"total":50},"external_urls":{"spotify":"https://open.spotify.com/playlist/pl1"}}],"next":null}}"""
        val playlists = SpotifyDiscoverProvider.parsePlaylistsResponse(playlistsJson, limit = 10, offset = 0)
        assertEquals(1, playlists.items.size)
        assertEquals(50, playlists.items[0].trackCount)

        val artistsJson = """{"artists":{"items":[{"id":"ar1","name":"Draganov","followers":{"total":900000},"external_urls":{"spotify":"https://open.spotify.com/artist/ar1"}}],"next":null}}"""
        val artists = SpotifyDiscoverProvider.parseArtistsResponse(artistsJson, limit = 10, offset = 0)
        assertEquals(1, artists.items.size)
        assertEquals(900_000L, artists.items[0].followerCount)

        assertThrowsApiError { SpotifyDiscoverProvider.parseTracksSearchResponse("", 10, 0) }
        assertThrowsApiError { SpotifyDiscoverProvider.parseTracksSearchResponse("{bad", 10, 0) }
    }

    @Test
    fun providerRegistry_honorsDisabledProvidersClassifiesStatusesAndIsolatesErrors() {
        val config = DiscoverProviderConfig(
            preferredProvider = "auto",
            backendBaseUrl = "",
            jamendoClientId = "jamendo-id",
            soundCloudClientId = "",
            audiomackConsumerKey = "",
            spotifyClientId = "spotify-token"
        )
        val audius = AudiusDiscoverProvider(noopHttpClient)
        val registry = DiscoverProviderRegistry(
            primaryProvider = audius,
            config = config,
            httpClient = noopHttpClient,
            isYouTubeConfigured = { false }
        )

        val activeDefault = registry.activeSearchProviders(emptySet()).map { it.info.id }
        assertTrue("audius" in activeDefault)
        assertTrue("jamendo" in activeDefault)
        assertTrue("spotify" in activeDefault)
        assertFalse("soundcloud" in activeDefault)
        assertFalse("audiomack" in activeDefault)

        val activeWithDisabled = registry.activeSearchProviders(setOf("jamendo", "SPOTIFY")).map { it.info.id }
        assertEquals(listOf("audius"), activeWithDisabled)

        registry.recordError("jamendo", "Rate limited")
        assertEquals("Rate limited", registry.getLastError("jamendo"))
        assertNull(registry.getLastError("audius"))

        val statuses = registry.buildStatusList(setOf("jamendo")).associateBy { it.id }
        assertEquals(DiscoverProviderAvailability.READY, statuses["audius"]?.availability)
        assertEquals(DiscoverProviderAvailability.DISABLED, statuses["jamendo"]?.availability)
        assertEquals(DiscoverProviderAvailability.NEEDS_CREDENTIALS, statuses["youtube"]?.availability)
        assertEquals(DiscoverProviderAvailability.NEEDS_CREDENTIALS, statuses["soundcloud"]?.availability)
        assertEquals(DiscoverProviderAvailability.APPROVAL_REQUIRED, statuses["audiomack"]?.availability)
        assertEquals(DiscoverProviderAvailability.METADATA_ONLY, statuses["spotify"]?.availability)
        assertEquals("Rate limited", statuses["jamendo"]?.lastError)

        registry.clearError("jamendo")
        assertNull(registry.getLastError("jamendo"))
    }

    @Test
    fun searchEngine_normalizesArabicFrenchAndMoroccanRapAliases() {
        // Arabic tashkeel / tatweel / Alef / Yeh / Teh Marbuta normalization
        assertEquals("انشوده جميله", DiscoverSearchEngine.normalize("أُنْشُـودَة جَمِيلَةٌ"))
        assertEquals("علي", DiscoverSearchEngine.normalize("على"))
        assertEquals("cafe maroc", DiscoverSearchEngine.normalize("Café  Maroc!"))

        // Moroccan rap cross-script & spelling alias matching
        assertTrue(DiscoverSearchEngine.expandAliases("Draganov").contains("دراجانوف"))
        assertTrue(DiscoverSearchEngine.expandAliases("7liwa").contains("hliwa"))
        assertTrue(DiscoverSearchEngine.expandAliases("l7or").contains("lhor"))
        assertTrue(DiscoverSearchEngine.expandAliases("ElGrandeToto").contains("el grande toto"))

        assertTrue(DiscoverSearchEngine.scoreTextMatch("Draganov", "دراجانوف") >= 90.0)
        assertTrue(DiscoverSearchEngine.scoreTextMatch("7liwa", "hliwa") >= 90.0)
        assertTrue(DiscoverSearchEngine.scoreTextMatch("ElGrandeToto", "el grande toto") >= 90.0)
        assertTrue(DiscoverSearchEngine.scoreTextMatch("L7or", "الحر") >= 90.0)
    }

    @Test
    fun discoverModels_exposeExpectedCategoriesSuggestionsAndSafeSourceLinks() {
        val browse = DiscoverCategory.browseShelfCategories
        assertEquals(
            listOf(
                DiscoverCategory.MOROCCAN_RAP,
                DiscoverCategory.HIP_HOP,
                DiscoverCategory.RAP,
                DiscoverCategory.TRENDING,
                DiscoverCategory.NEW_RELEASES,
                DiscoverCategory.UNDERGROUND,
                DiscoverCategory.INTERNATIONAL
            ),
            browse
        )
        assertEquals(DiscoverTab.EXPLORE, DiscoverTab.entries.first())

        val suggestions = MoroccanRapSuggestions.artistNames
        assertTrue(
            suggestions.containsAll(
                listOf("Draganov", "ElGrandeToto", "Stormy", "Dizzy DROS", "7liwa", "Tagne", "Inkonnu", "L7or", "Don Bigg")
            )
        )

        val trackWithUnsafeSource = DiscoverTrack(
            externalId = "x1",
            providerId = "audius",
            title = "Test",
            artist = "Artist",
            artistId = "a1",
            album = "Single",
            albumId = "",
            durationMs = 100_000L,
            genre = "Rap",
            artworkUrl = null,
            streamUrl = "https://cdn.audius.co/x1",
            downloadUrl = null,
            isDownloadAllowed = false,
            licenseLabel = null,
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
            sourceUrl = "http://insecure.example.com/x1"
        )
        assertEquals("https://creativecommons.org/licenses/by/4.0/", trackWithUnsafeSource.resolveOriginalSourceUrl())
    }

    @Test
    fun jsonHelper_guardsAgainstNullEmptyMalformedAndMapsDisplayLabels() {
        val obj = DiscoverJsonHelper.parseObjectOrThrow("""{"a":null,"b":"null","c":"ok"}""", "Test")
        assertEquals("fb", DiscoverJsonHelper.safeOptString(obj, "a", "fb"))
        assertEquals("fb", DiscoverJsonHelper.safeOptString(obj, "b", "fb"))
        assertEquals("ok", DiscoverJsonHelper.safeOptString(obj, "c", "fb"))
        assertEquals("fb", DiscoverJsonHelper.safeOptString(null, "c", "fb"))

        assertThrowsApiError { DiscoverJsonHelper.parseObjectOrThrow("   ", "Test") }
        assertThrowsApiError { DiscoverJsonHelper.parseObjectOrThrow("[1,2,3]", "Test") }

        assertEquals("AUDIUS", DiscoverJsonHelper.providerDisplayLabel("audius"))
        assertEquals("SOUNDCLOUD", DiscoverJsonHelper.providerDisplayLabel("soundcloud"))
        assertEquals("AUDIOMACK", DiscoverJsonHelper.providerDisplayLabel("audiomack"))
        assertEquals("SPOTIFY", DiscoverJsonHelper.providerDisplayLabel("spotify"))
        assertEquals("NOVA", DiscoverJsonHelper.providerDisplayLabel("nova_backend"))
    }

    @Test
    fun youtubeApi_handlesRateLimitHttpErrorsMissingFieldsAndNetworkFailures() = runBlocking {
        assertTrue(YouTubeApiService.parseErrorResponse(429, "{}") is YouTubeException.QuotaExceeded)
        assertTrue(YouTubeApiService.parseErrorResponse(400, "not-json") is YouTubeException.BadRequest)
        assertTrue(YouTubeApiService.parseErrorResponse(401, "{}") is YouTubeException.Unauthorized)
        assertTrue(YouTubeApiService.parseErrorResponse(403, "{}") is YouTubeException.Forbidden)

        val emptySearch = YouTubeApiService.parseSearchResponse("""{"items":[{"id":{"videoId":"bad"},"snippet":{}}]}""")
        assertTrue(emptySearch.items.isEmpty())
        assertNull(emptySearch.nextPageToken)

        val nullFields = YouTubeApiService.parseSearchResponse(
            """{"nextPageToken":null,"items":[{"id":{"videoId":"AbCdEf12345"},"snippet":{"title":null,"channelTitle":null,"publishedAt":null,"thumbnails":null}}]}"""
        )
        assertEquals(1, nullFields.items.size)
        assertNull(nullFields.nextPageToken)
        assertEquals("Untitled Video", nullFields.items[0].title)
        assertEquals("YouTube", nullFields.items[0].channelTitle)

        val failingClient = object : DiscoverHttpClient {
            override fun isNetworkAvailable(): Boolean = true
            override suspend fun getJson(url: String, headers: Map<String, String>): String =
                getResponse(url, headers).body

            override suspend fun getResponse(url: String, headers: Map<String, String>): DiscoverHttpResponse {
                throw IOException("Connection reset")
            }

            override suspend fun downloadFile(
                url: String,
                destinationFile: File,
                headers: Map<String, String>,
                onProgress: (Long, Long) -> Unit
            ): DownloadedFileInfo = error("unused")
        }
        val repo = YouTubeRepository(YouTubeApiService(failingClient) { YouTubeConfig(apiKey = "DUMMY_TEST_ONLY") })
        val res = repo.search("Moroccan Rap")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is YouTubeException.NetworkError)
    }

    private fun assertThrowsApiError(block: () -> Unit) {
        var thrown = false
        try {
            block()
        } catch (e: DiscoverException.ApiError) {
            thrown = true
        }
        assertTrue("Expected DiscoverException.ApiError", thrown)
    }
}
