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
