package com.novamusic.player.audio

import com.novamusic.player.data.model.PlaybackMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourcePolicyTest {

    @Test
    fun `youtube tracks are never eligible for background ExoPlayer`() {
        assertEquals(
            PlaybackEngine.YOUTUBE_EMBEDDED_FOREGROUND,
            PlaybackSourcePolicy.classifySource(isYouTubeTrack = true, uriScheme = "https")
        )
        assertEquals(
            PlaybackEngine.YOUTUBE_EMBEDDED_FOREGROUND,
            PlaybackSourcePolicy.classifySource(isYouTubeTrack = true, uriScheme = "content")
        )
        assertFalse(PlaybackSourcePolicy.supportsTrueBackgroundPlayback(isYouTubeTrack = true, uriScheme = "https"))
    }

    @Test
    fun `local and licensed direct audio sources support background ExoPlayer`() {
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.classifySource(isYouTubeTrack = false, uriScheme = "content")
        )
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.classifySource(isYouTubeTrack = false, uriScheme = "file")
        )
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.classifySource(isYouTubeTrack = false, uriScheme = "https")
        )
        assertTrue(PlaybackSourcePolicy.supportsTrueBackgroundPlayback(isYouTubeTrack = false, uriScheme = "https"))
        assertTrue(PlaybackSourcePolicy.supportsTrueBackgroundPlayback(isYouTubeTrack = false, uriScheme = "content"))
    }

    @Test
    fun `unsupported schemes are rejected from ExoPlayer`() {
        assertEquals(
            PlaybackEngine.UNSUPPORTED,
            PlaybackSourcePolicy.classifySource(isYouTubeTrack = false, uriScheme = null)
        )
        assertEquals(
            PlaybackEngine.UNSUPPORTED,
            PlaybackSourcePolicy.classifySource(isYouTubeTrack = false, uriScheme = "javascript")
        )
        assertFalse(PlaybackSourcePolicy.supportsTrueBackgroundPlayback(isYouTubeTrack = false, uriScheme = ""))
    }

    @Test
    fun `wake lock uses network for remote streams and local for device files`() {
        assertEquals(WakeLockKind.NETWORK, PlaybackSourcePolicy.recommendedWakeLockForScheme("https"))
        assertEquals(WakeLockKind.NETWORK, PlaybackSourcePolicy.recommendedWakeLockForScheme("http"))
        assertEquals(WakeLockKind.LOCAL, PlaybackSourcePolicy.recommendedWakeLockForScheme("content"))
        assertEquals(WakeLockKind.LOCAL, PlaybackSourcePolicy.recommendedWakeLockForScheme("file"))
    }

    @Test
    fun `shuffle and repeat button transitions match expected Spotify-style controls`() {
        assertEquals(PlaybackMode.SHUFFLE, PlaybackSourcePolicy.nextShuffleMode(PlaybackMode.NORMAL))
        assertEquals(PlaybackMode.NORMAL, PlaybackSourcePolicy.nextShuffleMode(PlaybackMode.SHUFFLE))
        assertEquals(PlaybackMode.NORMAL, PlaybackSourcePolicy.nextShuffleMode(PlaybackMode.SMART_SHUFFLE))
        assertEquals(PlaybackMode.SHUFFLE, PlaybackSourcePolicy.nextShuffleMode(PlaybackMode.REPEAT_ALL))

        assertEquals(PlaybackMode.REPEAT_ALL, PlaybackSourcePolicy.nextRepeatMode(PlaybackMode.NORMAL))
        assertEquals(PlaybackMode.REPEAT_ALL, PlaybackSourcePolicy.nextRepeatMode(PlaybackMode.SHUFFLE))
        assertEquals(PlaybackMode.REPEAT_ONE, PlaybackSourcePolicy.nextRepeatMode(PlaybackMode.REPEAT_ALL))
        assertEquals(PlaybackMode.NORMAL, PlaybackSourcePolicy.nextRepeatMode(PlaybackMode.REPEAT_ONE))
    }

    @Test
    fun `routeTrack routes youtube strictly to official embedded player regardless of uri`() {
        assertTrue(PlaybackSourcePolicy.isYouTubeSource("youtube"))
        assertTrue(PlaybackSourcePolicy.isYouTubeSource(" YouTube "))
        assertFalse(PlaybackSourcePolicy.isYouTubeSource("audius"))
        assertFalse(PlaybackSourcePolicy.isYouTubeSource("nova_backend"))

        assertEquals(
            PlaybackEngine.YOUTUBE_EMBEDDED_FOREGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "youtube", uriScheme = null)
        )
        assertEquals(
            PlaybackEngine.YOUTUBE_EMBEDDED_FOREGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "youtube", uriScheme = "https")
        )
        assertEquals(
            PlaybackEngine.YOUTUBE_EMBEDDED_FOREGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "youtube", uriScheme = "")
        )
    }

    @Test
    fun `routeTrack routes authorized direct-audio providers, cloud catalog, and local files to ExoPlayer`() {
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "audius", uriScheme = "https")
        )
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "jamendo", uriScheme = "https")
        )
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "soundcloud", uriScheme = "https")
        )
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "audiomack", uriScheme = "https")
        )
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "nova_backend", uriScheme = "https")
        )
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = null, uriScheme = "content")
        )
        assertEquals(
            PlaybackEngine.EXOPLAYER_BACKGROUND,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "jamendo", uriScheme = "file", isDownloaded = true)
        )
    }

    @Test
    fun `routeTrack rejects bare video ids and spotify metadata-only tracks from ExoPlayer`() {
        assertEquals(
            PlaybackEngine.UNSUPPORTED,
            PlaybackSourcePolicy.routeTrack(sourceProvider = null, uriScheme = null)
        )
        assertEquals(
            PlaybackEngine.UNSUPPORTED,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "", uriScheme = "")
        )
        assertEquals(
            PlaybackEngine.UNSUPPORTED,
            PlaybackSourcePolicy.routeTrack(sourceProvider = "spotify", uriScheme = "https")
        )
    }

    @Test
    fun `shouldUseLicensedAudioResolver skips youtube, spotify, and already-direct https streams`() {
        assertFalse(PlaybackSourcePolicy.shouldUseLicensedAudioResolver("youtube", null))
        assertFalse(PlaybackSourcePolicy.shouldUseLicensedAudioResolver("youtube", "https://example.com/a.mp3"))
        assertFalse(PlaybackSourcePolicy.shouldUseLicensedAudioResolver("spotify", null))
        assertFalse(PlaybackSourcePolicy.shouldUseLicensedAudioResolver("nova_backend", "https://worker.example.com/api/stream/1"))
        assertFalse(PlaybackSourcePolicy.shouldUseLicensedAudioResolver("audius", "https://api.audius.co/v1/tracks/1/stream"))
        assertTrue(PlaybackSourcePolicy.shouldUseLicensedAudioResolver("audius", null))
    }
}
