package com.novamusic.player.service

/**
 * Shared Media3 SessionCommand actions and Bundle keys synchronizing playback mode
 * across MusicService, Android media notifications / lock screen, and AudioPlayerManager.
 */
object PlaybackSessionContract {
    const val ACTION_CYCLE_PLAYBACK_MODE = "com.novamusic.player.action.CYCLE_PLAYBACK_MODE"
    const val ACTION_SET_PLAYBACK_MODE = "com.novamusic.player.action.SET_PLAYBACK_MODE"

    const val EXTRA_PLAYBACK_MODE = "extra_playback_mode"
    const val EXTRA_RESTORE_ONLY = "extra_restore_only"
    const val EXTRA_ORIGINAL_QUEUE_IDS = "extra_original_queue_ids"

    const val ACTION_WIDGET_PLAY_PAUSE = "com.novamusic.player.action.WIDGET_PLAY_PAUSE"
    const val ACTION_WIDGET_NEXT = "com.novamusic.player.action.WIDGET_NEXT"
    const val ACTION_WIDGET_PREVIOUS = "com.novamusic.player.action.WIDGET_PREVIOUS"

    const val ACTION_PREVIEW_FADE = "com.novamusic.player.action.PREVIEW_FADE"
    const val EXTRA_FADE_PREVIEW_IN_SEC = "extra_fade_preview_in_sec"
    const val EXTRA_FADE_PREVIEW_OUT_SEC = "extra_fade_preview_out_sec"

    const val ACTION_SMART_CROSSFADE_NEXT = "com.novamusic.player.action.SMART_CROSSFADE_NEXT"
    const val ACTION_PREVIEW_CROSSFADE = "com.novamusic.player.action.PREVIEW_CROSSFADE"
}
