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
}
