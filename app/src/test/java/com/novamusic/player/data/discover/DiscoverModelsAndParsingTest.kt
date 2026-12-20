package com.novamusic.player.data.discover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DiscoverModelsAndParsingTest {

    private val noopHttpClient = object : DiscoverHttpClient {
        override fun isNetworkAvailable(): Boolean = false
        override suspend fun getJson(url: String, headers: Map<String, String>): String = error("unused")
        override suspend fun downloadFile(
            url: String,
            destinationFile: File,
            headers: Map<String, String>,
            onProgress: (Long, Long) -> Unit
        ): DownloadedFileInfo = error("unused")
    }

    @Test
    fun idMapperProducesDeterministicCollisionFreeNegativeIds() {
        val id1 = DiscoverIdMapper.stableTrackId("audius", "abc123")
        val id2 = DiscoverIdMapper.stableTrackId("audius", "abc123")
        val id3 = DiscoverIdMapper.stableTrackId("jamendo", "abc123")
        assertEquals(id1, id2)
        assertNotEquals(id1, id3)
        assertTrue(DiscoverIdMapper.isOnlineSongId(id1))
        assertTrue(id1 <= -1_000_000L)
        assertFalse(DiscoverIdMapper.isOnlineSongId(42L))
    }

    @Test
    fun urlValidatorRejectsInsecureAndBlankUrls() {
        assertTrue(DiscoverUrlValidator.isSafeHttpsUrl("https://api.audius.co/v1/tracks"))
        assertFalse(DiscoverUrlValidator.isSafeHttpsUrl("http://api.audius.co/v1/tracks"))
        assertFalse(DiscoverUrlValidator.isSafeHttpsUrl("file:///etc/passwd"))
        assertFalse(DiscoverUrlValidator.isSafeHttpsUrl(""))
        assertFalse(DiscoverUrlValidator.isSafeHttpsUrl(null))
        assertEquals("safe_track_1", DiscoverUrlValidator.sanitizeFileSegment("Safe Track #1!"))
        assertEquals("m4a", DiscoverUrlValidator.inferAudioExtension("audio/mp4", null))
        assertEquals("flac", DiscoverUrlValidator.inferAudioExtension(null, "https://cdn.example.com/song.flac?x=1"))
    }

    @Test
    fun jamendoParserEnforcesAudioDownloadAllowedAndLicenseMetadata() {
        val json = """
            {
              "headers": {"status": "success", "code": 0},
              "results": [
                {
                  "id": "1001",
                  "name": "Casablanca Nights",
                  "artist_name": "Atlas Flow",
                  "artist_id": "55",
                  "album_name": "Maghreb Beats",
                  "album_id": "77",
                  "duration": 185,
                  "audio": "https://mp3d.jamendo.com/track/1001/stream",
                  "audiodownload": "https://mp3d.jamendo.com/track/1001/download",
                  "audiodownload_allowed": true,
                  "license_ccurl": "https://creativecommons.org/licenses/by-nc-sa/3.0/",
                  "album_image": "https://usercontent.jamendo.com/1001.jpg",
                  "releasedate": "2026-01-12",
                  "musicinfo": {"tags": {"genres": ["hiphop"]}}
                },
                {
                  "id": "1002",
                  "name": "Stream Only Track",
                  "artist_name": "Atlas Flow",
                  "artist_id": "55",
                  "album_name": "Single",
                  "album_id": "78",
                  "duration": 150,
                  "audio": "https://mp3d.jamendo.com/track/1002/stream",
                  "audiodownload": "https://mp3d.jamendo.com/track/1002/download",
                  "audiodownload_allowed": false,
                  "license_ccurl": "https://creativecommons.org/licenses/by/4.0/"
                }
              ]
            }
        """.trimIndent()

        val page = JamendoDiscoverProvider.parseTracksPage(json, requestedLimit = 10, offset = 0)
        assertEquals(2, page.items.size)
        assertFalse(page.hasMore)

        val allowed = page.items[0]
        assertTrue(allowed.canDownload)
        assertNotNull(allowed.downloadUrl)
        assertEquals("CC BY-NC-SA", allowed.licenseLabel)
        assertEquals(185_000L, allowed.durationMs)
        assertEquals("Hiphop", allowed.genre)

        val streamOnly = page.items[1]
        assertFalse(streamOnly.canDownload)
        assertFalse(streamOnly.isDownloadAllowed)
        assertNull(streamOnly.downloadUrl)
        assertEquals("CC BY", streamOnly.licenseLabel)
    }

    @Test
    fun audiusParserFiltersGatedTracksEnforcesDownloadableAndSeparatesAlbums() {
        val tracksJson = """
            {
              "data": [
                {
                  "id": "tr1",
                  "title": "Rabat Pulse",
                  "genre": "Hip-Hop/Rap",
                  "duration": 200,
                  "play_count": 12000,
                  "is_stream_gated": false,
                  "is_unlisted": false,
                  "is_downloadable": true,
                  "artwork": {"1000x1000": "https://cdn.audius.co/1000.jpg"},
                  "user": {"id": "u1", "name": "Draganov"}
                },
                {
                  "id": "tr_gated",
                  "title": "Locked Track",
                  "is_stream_gated": true,
                  "is_downloadable": true,
                  "user": {"id": "u1", "name": "Draganov"}
                },
                {
                  "id": "tr_nodl",
                  "title": "Stream Only",
                  "is_stream_gated": false,
                  "is_downloadable": false,
                  "user": {"id": "u1", "name": "Draganov"}
                }
              ]
            }
        """.trimIndent()

        val page = AudiusDiscoverProvider.parseTracksPage(tracksJson, "https://api.audius.co", "NOVA_MUSIC", 10, 0)
        assertEquals(2, page.items.size)
        assertTrue(page.items[0].canDownload)
        assertTrue(page.items[0].downloadUrl!!.contains("/download"))
        assertFalse(page.items[1].canDownload)
        assertNull(page.items[1].downloadUrl)

        val collectionsJson = """
            {
              "data": [
                {"id": "alb1", "playlist_name": "Kass", "is_album": true, "track_count": 8, "user": {"id": "u1", "name": "Draganov"}},
                {"id": "pl1", "playlist_name": "Night Drive Mix", "is_album": false, "track_count": 20, "user": {"id": "u2", "name": "Curator"}}
              ]
            }
        """.trimIndent()
        val albumsOnly = AudiusDiscoverProvider.parseAlbumsPage(collectionsJson, "https://api.audius.co", "NOVA_MUSIC", 10, 0, onlyAlbums = true)
        val playlistsOnly = AudiusDiscoverProvider.parsePlaylistsPage(collectionsJson, "https://api.audius.co", "NOVA_MUSIC", 10, 0)
        assertEquals(1, albumsOnly.items.size)
        assertEquals("alb1", albumsOnly.items[0].externalId)
        assertEquals(1, playlistsOnly.items.size)
        assertEquals("pl1", playlistsOnly.items[0].externalId)

        val artistJson = """
            {
              "data": {
                "id": "u1",
                "name": "Draganov",
                "handle": "draganov",
                "bio": "Moroccan rapper & producer",
                "location": "Oujda",
                "is_verified": true,
                "follower_count": 50000,
                "track_count": 25
              }
            }
        """.trimIndent()
        val artist = AudiusDiscoverProvider.parseSingleArtist(artistJson)
        assertNotNull(artist)
        assertEquals("Oujda", artist!!.location)
        assertEquals("Moroccan rapper & producer", artist.bio)
        assertTrue(artist.isVerified)
    }

    @Test
    fun searchEngineNormalizesPromotesArtistAndDeduplicates() {
        assertEquals("cafe draganov", DiscoverSearchEngine.normalize("Café  Draganóv!"))
        assertTrue(DiscoverSearchEngine.scoreTextMatch("Draganov", "dragnov") > 40.0)

        val artist = DiscoverArtist("u1", "audius", "Draganov", "@draganov", null, followerCount = 50_000, trackCount = 30)
        val otherArtist = DiscoverArtist("u2", "audius", "Lbenj", "@lbenj", null, followerCount = 30_000, trackCount = 15)
        val t1 = DiscoverTrack("t1", "audius", "Galbi", "Draganov", "u1", "Single", "", 190_000L, "Hip-Hop/Rap", null, "https://example.com/1", null, false, null, null, playCount = 1000)
        val t1Dup = t1.copy()
        val collab = DiscoverTrack("t2", "audius", "Night (feat. Lbenj)", "Draganov", "u1", "Album X", "a1", 210_000L, "Hip-Hop/Rap", null, "https://example.com/2", null, false, null, null, playCount = 5000)
        val album = DiscoverAlbum("a1", "audius", "Album X", "Draganov", "u1", null, "2026-01-01", 8, "Album")

        val merged = DiscoverSearchEngine.mergePaginatedTracks(listOf(t1, collab), listOf(t1Dup))
        assertEquals(2, merged.size)

        assertTrue(DiscoverSearchEngine.isCollaboration(collab, "Draganov"))
        assertFalse(DiscoverSearchEngine.isCollaboration(t1, "Draganov"))

        val (albums, singles) = DiscoverSearchEngine.partitionReleases(merged, listOf(album))
        assertEquals(1, albums.size)
        assertEquals(1, singles.size)
        assertEquals("t1", singles[0].externalId)

        val top = DiscoverSearchEngine.selectTopResult("Draganov", listOf(artist, otherArtist), merged, albums, emptyList())
        assertTrue(top is DiscoverTopResult.ArtistResult)
        assertEquals("Draganov", (top as DiscoverTopResult.ArtistResult).artist.name)

        val related = DiscoverSearchEngine.filterRelatedArtists(listOf(artist, otherArtist), "u1", "Draganov")
        assertEquals(1, related.size)
        assertEquals("Lbenj", related[0].name)
    }

    @Test
    fun providerFactorySelectsExpectedAdapterPriority() {
        val backend = DiscoverProviderFactory.create(
            DiscoverProviderConfig(preferredProvider = "auto", backendBaseUrl = "https://nova.example.com", jamendoClientId = "cid"),
            noopHttpClient
        )
        assertEquals("nova_backend", backend.info.id)

        val jamendo = DiscoverProviderFactory.create(
            DiscoverProviderConfig(preferredProvider = "auto", jamendoClientId = "cid"),
            noopHttpClient
        )
        assertEquals("jamendo", jamendo.info.id)

        val audius = DiscoverProviderFactory.create(
            DiscoverProviderConfig(preferredProvider = "auto"),
            noopHttpClient
        )
        assertEquals("audius", audius.info.id)

        val disabled = DiscoverProviderFactory.create(
            DiscoverProviderConfig(preferredProvider = "none"),
            noopHttpClient
        )
        assertFalse(disabled.info.isConfigured)
    }
}
