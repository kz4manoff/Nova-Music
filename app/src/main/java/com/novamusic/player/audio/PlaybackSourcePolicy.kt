package com.novamusic.player.audio

import com.novamusic.player.data.model.PlaybackMode

/**
 * Classifies which playback engine may legally and technically play a track.
 *
 * YouTube items MUST always use the official embedded IFrame player in the foreground.
 * Local files and licensed direct audio streams use Media3 ExoPlayer inside [com.novamusic.player.service.MusicService].
 */
enum class PlaybackEngine {
    EXOPLAYER_BACKGROUND,
    YOUTUBE_EMBEDDED_FOREGROUND,
    UNSUPPORTED
}

/**
 * Hardware wake-lock requirement for Media3 ExoPlayer background playback when the screen turns off.
 */
enum class WakeLockKind {
    LOCAL,
    NETWORK
}

object PlaybackSourcePolicy {

    private val LOCAL_SCHEMES = setOf("content", "file")
    private val REMOTE_DIRECT_AUDIO_SCHEMES = setOf("http", "https")
    private const val YOUTUBE_PROVIDER_ID = "youtube"
    private const val SPOTIFY_PROVIDER_ID = "spotify"

    fun isYouTubeSource(sourceProvider: String?): Boolean =
        sourceProvider?.trim()?.equals(YOUTUBE_PROVIDER_ID, ignoreCase = true) == true

    /**
     * Routes a track strictly by its authoritative source provider and URI scheme:
     * - YouTube tracks -> official embedded YouTube IFrame Player API (foreground only)
     * - Spotify metadata-only tracks -> unsupported for direct playback
     * - Local files (`content://`, `file://`) -> Media3 ExoPlayer (background supported)
     * - Authorized direct-audio providers & cloud catalog tracks (`https://`, `http://`) -> Media3 ExoPlayer
     * - Missing/blank/non-audio schemes (including bare YouTube video IDs) -> unsupported
     */
    fun routeTrack(
        sourceProvider: String?,
        uriScheme: String?,
        isDownloaded: Boolean = false
    ): PlaybackEngine {
        val normalizedScheme = uriScheme?.trim()?.lowercase().orEmpty()
        if (isDownloaded && normalizedScheme in LOCAL_SCHEMES) {
            return PlaybackEngine.EXOPLAYER_BACKGROUND
        }
        val provider = sourceProvider?.trim()?.lowercase().orEmpty()
        if (provider == YOUTUBE_PROVIDER_ID) {
            return PlaybackEngine.YOUTUBE_EMBEDDED_FOREGROUND
        }
        if (provider == SPOTIFY_PROVIDER_ID) {
            return PlaybackEngine.UNSUPPORTED
        }
        return when {
            normalizedScheme in LOCAL_SCHEMES -> PlaybackEngine.EXOPLAYER_BACKGROUND
            normalizedScheme in REMOTE_DIRECT_AUDIO_SCHEMES -> PlaybackEngine.EXOPLAYER_BACKGROUND
            else -> PlaybackEngine.UNSUPPORTED
        }
    }

    /**
     * Only non-YouTube, non-Spotify tracks without an already-resolved HTTPS stream URL
     * should ever consult [OnlineAudioSourceResolver].
     */
    fun shouldUseLicensedAudioResolver(
        sourceProvider: String?,
        directStreamUrl: String?
    ): Boolean {
        val provider = sourceProvider?.trim()?.lowercase().orEmpty()
        if (provider == YOUTUBE_PROVIDER_ID || provider == SPOTIFY_PROVIDER_ID) {
            return false
        }
        val stream = directStreamUrl?.trim().orEmpty()
        return !(stream.startsWith("https://", ignoreCase = true) && stream.length > 10)
    }

    fun classifySource(isYouTubeTrack: Boolean, uriScheme: String?): PlaybackEngine {
        if (isYouTubeTrack) return PlaybackEngine.YOUTUBE_EMBEDDED_FOREGROUND
        val normalized = uriScheme?.trim()?.lowercase().orEmpty()
        return when {
            normalized in LOCAL_SCHEMES -> PlaybackEngine.EXOPLAYER_BACKGROUND
            normalized in REMOTE_DIRECT_AUDIO_SCHEMES -> PlaybackEngine.EXOPLAYER_BACKGROUND
            else -> PlaybackEngine.UNSUPPORTED
        }
    }

    fun supportsTrueBackgroundPlayback(isYouTubeTrack: Boolean, uriScheme: String?): Boolean =
        classifySource(isYouTubeTrack, uriScheme) == PlaybackEngine.EXOPLAYER_BACKGROUND

    fun recommendedWakeLockForScheme(uriScheme: String?): WakeLockKind {
        val normalized = uriScheme?.trim()?.lowercase().orEmpty()
        return if (normalized in REMOTE_DIRECT_AUDIO_SCHEMES) {
            WakeLockKind.NETWORK
        } else {
            WakeLockKind.LOCAL
        }
    }

    fun nextShuffleMode(current: PlaybackMode): PlaybackMode = when (current) {
        PlaybackMode.SHUFFLE, PlaybackMode.SMART_SHUFFLE -> PlaybackMode.NORMAL
        else -> PlaybackMode.SHUFFLE
    }

    fun nextRepeatMode(current: PlaybackMode): PlaybackMode = when (current) {
        PlaybackMode.REPEAT_ALL -> PlaybackMode.REPEAT_ONE
        PlaybackMode.REPEAT_ONE -> PlaybackMode.NORMAL
        else -> PlaybackMode.REPEAT_ALL
    }
}
