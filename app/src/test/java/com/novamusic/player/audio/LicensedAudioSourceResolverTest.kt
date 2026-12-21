package com.novamusic.player.audio

import com.novamusic.player.data.discover.AudiusDiscoverProvider
import com.novamusic.player.data.discover.DiscoverHttpClient
import com.novamusic.player.data.discover.DiscoverProviderConfig
import com.novamusic.player.data.discover.DiscoverProviderRegistry
import com.novamusic.player.data.discover.DiscoverTrack
import com.novamusic.player.data.discover.DownloadedFileInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LicensedAudioSourceResolverTest {

    private fun sampleTrack(
        providerId: String = "audius",
        title: String = "Love Nwantiti",
        artist: String = "ElGrandeToto",
        streamUrl: String? = "https://api.audius.co/v1/tracks/abc123/stream?app_name=NOVA_MUSIC",
        durationMs: Long = 200_000L
    ) = DiscoverTrack(
        externalId = "abc123",
        providerId = providerId,
        title = title,
        artist = artist,
        artistId = "art_1",
        album = "Single",
        albumId = "alb_1",
        durationMs = durationMs,
        genre = "Hip-Hop/Rap",
        artworkUrl = "https://example.com/art.jpg",
        streamUrl = streamUrl,
        downloadUrl = null,
        isDownloadAllowed = false,
        licenseLabel = "Audius DRM-free",
        licenseUrl = null
    )

    @Test
    fun `parseQuery strips YouTube noise and extracts artist and title`() {
        val parsed = AudioMatchScorer.parseQuery(
            rawTitle = "ElGrandeToto - Love Nwantiti (Official Video) ft. CKay [4K]",
            rawArtist = "ElGrandeToto VEVO"
        )
        assertEquals("ElGrandeToto", parsed.cleanArtist)
        assertEquals("Love Nwantiti", parsed.cleanTitle)
    }

    @Test
    fun `selectBestMatch accepts genuine licensed HTTPS stream`() {
        val query = TrackAudioQuery(
            title = "ElGrandeToto - Love Nwantiti (Official Music Video)",
            artist = "ElGrandeToto",
            sourceProviderId = "youtube",
            externalId = "yt123",
            durationMs = 205_000L
        )
        val match = AudioMatchScorer.selectBestMatch(
            query = query,
            candidates = listOf(
                sampleTrack(title = "Unrelated Song", artist = "Other Artist"),
                sampleTrack(title = "Love Nwantiti", artist = "ElGrandeToto", durationMs = 200_000L)
            )
        )
        assertNotNull(match)
        assertEquals("Love Nwantiti", match!!.title)
    }

    @Test
    fun `scoreCandidate rejects youtube, spotify, and non-https streams`() {
        val query = TrackAudioQuery(
            title = "Love Nwantiti",
            artist = "ElGrandeToto",
            sourceProviderId = "youtube",
            externalId = "yt123"
        )
        assertEquals(0.0, AudioMatchScorer.scoreCandidate(query, sampleTrack(providerId = "youtube")), 0.0001)
        assertEquals(0.0, AudioMatchScorer.scoreCandidate(query, sampleTrack(providerId = "spotify")), 0.0001)
        assertEquals(0.0, AudioMatchScorer.scoreCandidate(query, sampleTrack(streamUrl = "http://insecure.example/a.mp3")), 0.0001)
        assertEquals(0.0, AudioMatchScorer.scoreCandidate(query, sampleTrack(streamUrl = null)), 0.0001)
    }

    @Test
    fun `selectBestMatch returns null when no licensed track matches`() {
        val query = TrackAudioQuery(
            title = "Draganov - Morocco Freestyle (Clip Officiel)",
            artist = "Draganov",
            sourceProviderId = "youtube",
            externalId = "yt999"
        )
        val match = AudioMatchScorer.selectBestMatch(
            query = query,
            candidates = listOf(
                sampleTrack(title = "Random Beats Vol 1", artist = "Unknown DJ")
            )
        )
        assertNull(match)
    }

    @Test
    fun `streaming retry policy handles transient IO errors with exponential backoff`() {
        assertTrue(StreamingRetryPolicy.isRecoverableIoError(2000)) // ERROR_CODE_IO_UNSPECIFIED
        assertTrue(StreamingRetryPolicy.isRecoverableIoError(2001)) // ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        assertTrue(StreamingRetryPolicy.isRecoverableIoError(2002)) // ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        assertFalse(StreamingRetryPolicy.isRecoverableIoError(2004)) // BAD_HTTP_STATUS (403/404)
        assertFalse(StreamingRetryPolicy.isRecoverableIoError(4001)) // DECODER_INIT_FAILED

        assertEquals(1_500L, StreamingRetryPolicy.retryDelayMs(1))
        assertEquals(3_000L, StreamingRetryPolicy.retryDelayMs(2))
        assertEquals(6_000L, StreamingRetryPolicy.retryDelayMs(3))
    }

    @Test
    fun `resolver short-circuits youtube tracks without requiring Jamendo, SoundCloud, or Audiomack`() = runBlocking {
        var networkCalls = 0
        val failingClient = object : DiscoverHttpClient {
            override fun isNetworkAvailable(): Boolean = true
            override suspend fun getJson(url: String, headers: Map<String, String>): String {
                networkCalls++
                error("Unexpected network call for YouTube track: $url")
            }

            override suspend fun downloadFile(
                url: String,
                destinationFile: File,
                headers: Map<String, String>,
                onProgress: (Long, Long) -> Unit
            ): DownloadedFileInfo = error("Unexpected download call: $url")
        }
        val registry = DiscoverProviderRegistry(
            primaryProvider = AudiusDiscoverProvider(failingClient),
            config = DiscoverProviderConfig(preferredProvider = "none"),
            httpClient = failingClient,
            isYouTubeConfigured = { true }
        )
        val resolver = LicensedAudioSourceResolver(
            providerRegistry = registry,
            disabledProviderIdsProvider = { setOf("audius", "jamendo", "soundcloud", "audiomack", "spotify", "nova_backend") }
        )

        val result = resolver.resolve(
            TrackAudioQuery(
                title = "Draganov - Morocco",
                artist = "Draganov",
                sourceProviderId = "youtube",
                externalId = "dQw4w9WgXcQ",
                durationMs = 210_000L
            )
        )

        assertTrue(result is AudioSourceResolution.Unavailable)
        val unavailable = result as AudioSourceResolution.Unavailable
        assertTrue(unavailable.missingCredentials.isEmpty())
        assertFalse(unavailable.reason.contains("NOVA_JAMENDO_CLIENT_ID"))
        assertFalse(unavailable.reason.contains("SOUNDCLOUD_CLIENT_ID"))
        assertFalse(unavailable.reason.contains("AUDIOMACK_CONSUMER_KEY"))
        assertEquals(0, networkCalls)
    }
}
