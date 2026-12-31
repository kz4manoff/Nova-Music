package com.novamusic.player.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.novamusic.player.data.model.AccentColorOption
import com.novamusic.player.data.model.ArtworkStyle
import com.novamusic.player.data.model.AudioFocusBehavior
import com.novamusic.player.data.model.AudioQualityMode
import com.novamusic.player.data.model.NavBarAppearance
import com.novamusic.player.data.model.NotificationAppearance
import com.novamusic.player.data.model.PlaybackMode
import com.novamusic.player.data.model.PlayerAnimationStyle
import com.novamusic.player.data.model.RepeatModeOption
import com.novamusic.player.data.model.RescanInterval
import com.novamusic.player.data.model.SmartSilenceScope
import com.novamusic.player.data.model.SmartSilenceSensitivity
import com.novamusic.player.data.model.SortDirection
import com.novamusic.player.data.model.SortOrder
import com.novamusic.player.data.model.ThemeMode
import com.novamusic.player.audio.AudioEffectsPersistenceState
import com.novamusic.player.audio.ReverbConfig
import com.novamusic.player.audio.ReverbMode
import com.novamusic.player.audio.ReverbPreset
import com.novamusic.player.audio.SlowedPitchMode
import com.novamusic.player.audio.SmartSilenceConfig
import com.novamusic.player.audio.SpatialConfig
import com.novamusic.player.audio.SpatialPreset
import com.novamusic.player.audio.TrackFadeConfig
import com.novamusic.player.audio.TrackTransitionEngine
import com.novamusic.player.data.discover.FollowedArtistEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "nova_preferences")

data class AppSettings(
    // General
    val languageTag: String = "",
    val themeMode: ThemeMode = ThemeMode.AMOLED,
    val dynamicColors: Boolean = true,
    val hapticFeedback: Boolean = true,
    val keepScreenOn: Boolean = false,
    // Appearance
    val accentColor: AccentColorOption = AccentColorOption.CRIMSON_PULSE,
    val artworkStyle: ArtworkStyle = ArtworkStyle.ROUNDED_CARD,
    val blurIntensity: Float = 1.0f,
    val playerAnimationStyle: PlayerAnimationStyle = PlayerAnimationStyle.FLUID,
    val navBarAppearance: NavBarAppearance = NavBarAppearance.FLOATING_GLASS,
    val interfaceAnimations: Boolean = true,
    val autoMusicVideoBackground: Boolean = true,
    // Playback
    val audioQuality: AudioQualityMode = AudioQualityMode.HIGH_RES,
    val gaplessPlayback: Boolean = true,
    val smoothTransitionsEnabled: Boolean = false,
    val crossfadeSeconds: Int = TrackTransitionEngine.DEFAULT_CROSSFADE_SECONDS,
    val smartSilenceEnabled: Boolean = false,
    val smartSilenceSensitivity: SmartSilenceSensitivity = SmartSilenceSensitivity.MEDIUM,
    val smartSilenceMinDurationMs: Int = SmartSilenceConfig.DEFAULT_MIN_SILENCE_MS,
    val smartSilenceScope: SmartSilenceScope = SmartSilenceScope.ALL_TRACKS,
    val replayGainEnabled: Boolean = false,
    val resumePlaybackOnStart: Boolean = true,
    val autoplayEnabled: Boolean = true,
    val audioFocusBehavior: AudioFocusBehavior = AudioFocusBehavior.PAUSE_ON_LOSS,
    // Library & Storage
    val minTrackDurationSec: Int = 10,
    val rescanInterval: RescanInterval = RescanInterval.ON_START,
    val excludedFolders: Set<String> = emptySet(),
    val highResArtwork: Boolean = true,
    val lastScanTimestampMs: Long = 0L,
    // Notifications
    val notificationsEnabled: Boolean = true,
    val updateNotificationsEnabled: Boolean = true,
    val broadcastNotificationsEnabled: Boolean = true,
    val lockScreenControls: Boolean = true,
    val showNotificationArtwork: Boolean = true,
    val notificationAppearance: NotificationAppearance = NotificationAppearance.ARTWORK_GLOW,
    // Library Sorting
    val sortOrder: SortOrder = SortOrder.NAME,
    val sortDirection: SortDirection = SortDirection.ASCENDING,
    // Headphones & Routing
    val pauseOnHeadphonesDisconnect: Boolean = true,
    val resumeOnHeadphonesConnect: Boolean = false,
    // Automatic App Updates & Push Notifications
    val autoCheckUpdates: Boolean = true,
    val wifiOnlyUpdateDownloads: Boolean = false,
    val lastUpdateCheckMs: Long = 0L,
    val dismissedUpdateVersionCode: Int = 0,
    val lastNotifiedUpdateVersionCode: Int = 0,
    val dismissedUpdateNotificationVersionCode: Int = 0,
    val fcmToken: String = "",
    val fcmSubscribedTopic: String = "",
    val lastFcmMessageId: String = "",
    val hasPromptedNotificationPermission: Boolean = false,
    val deviceInstallationId: String = "",
    val lastSyncedFcmToken: String = "",
    val lastSyncedBroadcastUrl: String = "",
    val lastSyncedAppVersionCode: Int = 0,
    val lastBackendSyncMs: Long = 0L,
    val lastBroadcastMessageId: String = "",
    val lastBroadcastRegStatus: String = "",
    val lastBroadcastRegHttpCode: Int = 0,
    val lastBroadcastRegResponse: String = "",
    val lastBroadcastRegAttemptMs: Long = 0L
)

data class PlaybackPersistenceState(
    val lastSongId: Long = -1L,
    val lastPositionMs: Long = 0L,
    val queueSongIds: List<Long> = emptyList(),
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeOption = RepeatModeOption.OFF,
    val playbackMode: PlaybackMode = PlaybackMode.NORMAL,
    val originalQueueSongIds: List<Long> = emptyList()
)

data class EqualizerPersistenceState(
    val isEnabled: Boolean = false,
    val presetName: String = "Normal",
    val bandLevelsMillibels: List<Int> = emptyList(),
    val bassBoostStrength: Int = 0,
    val virtualizerStrength: Int = 0,
    val loudnessGainMillibels: Int = 0,
    val preampGainDb: Float = 0f
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT_COLOR = stringPreferencesKey("accent_color")
        val LANGUAGE_TAG = stringPreferencesKey("language_tag")
        val DYNAMIC_COLORS = booleanPreferencesKey("dynamic_colors")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")

        val ARTWORK_STYLE = stringPreferencesKey("artwork_style")
        val BLUR_INTENSITY = floatPreferencesKey("blur_intensity")
        val PLAYER_ANIM_STYLE = stringPreferencesKey("player_anim_style")
        val NAV_BAR_APPEARANCE = stringPreferencesKey("nav_bar_appearance")
        val INTERFACE_ANIMATIONS = booleanPreferencesKey("interface_animations")
        val AUTO_MUSIC_VIDEO_BACKGROUND = booleanPreferencesKey("auto_music_video_background")

        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val GAPLESS_PLAYBACK = booleanPreferencesKey("gapless_playback")
        val SMOOTH_TRANSITIONS_ENABLED = booleanPreferencesKey("smooth_transitions_enabled")
        val CROSSFADE_SECONDS = intPreferencesKey("crossfade_seconds")
        val SMART_SILENCE_ENABLED = booleanPreferencesKey("smart_silence_enabled")
        val SMART_SILENCE_SENSITIVITY = stringPreferencesKey("smart_silence_sensitivity")
        val SMART_SILENCE_MIN_DURATION_MS = intPreferencesKey("smart_silence_min_duration_ms")
        val SMART_SILENCE_SCOPE = stringPreferencesKey("smart_silence_scope")
        val REPLAY_GAIN = booleanPreferencesKey("replay_gain")
        val RESUME_PLAYBACK = booleanPreferencesKey("resume_playback")
        val AUTOPLAY_ENABLED = booleanPreferencesKey("autoplay_enabled")
        val AUDIO_FOCUS_BEHAVIOR = stringPreferencesKey("audio_focus_behavior")

        val MIN_DURATION_SEC = intPreferencesKey("min_duration_sec")
        val RESCAN_INTERVAL = stringPreferencesKey("rescan_interval")
        val EXCLUDED_FOLDERS = stringSetPreferencesKey("excluded_folders")
        val HIGH_RES_ARTWORK = booleanPreferencesKey("high_res_artwork")
        val LAST_SCAN_TIMESTAMP_MS = longPreferencesKey("last_scan_timestamp_ms")

        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val UPDATE_NOTIFICATIONS_ENABLED = booleanPreferencesKey("update_notifications_enabled")
        val BROADCAST_NOTIFICATIONS_ENABLED = booleanPreferencesKey("broadcast_notifications_enabled")
        val LOCK_SCREEN_CONTROLS = booleanPreferencesKey("lock_screen_controls")
        val SHOW_NOTIFICATION_ARTWORK = booleanPreferencesKey("show_notification_artwork")
        val NOTIFICATION_APPEARANCE = stringPreferencesKey("notification_appearance")

        val SORT_ORDER = stringPreferencesKey("sort_order")
        val SORT_DIRECTION = stringPreferencesKey("sort_direction")

        val LAST_SONG_ID = longPreferencesKey("last_song_id")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val LAST_QUEUE_IDS = stringPreferencesKey("last_queue_ids")
        val SHUFFLE_ENABLED = booleanPreferencesKey("shuffle_enabled")
        val REPEAT_MODE = stringPreferencesKey("repeat_mode")
        val PLAYBACK_MODE = stringPreferencesKey("playback_mode")
        val SMART_ORIGINAL_QUEUE_IDS = stringPreferencesKey("smart_original_queue_ids")

        val EQ_ENABLED = booleanPreferencesKey("eq_enabled")
        val EQ_PRESET = stringPreferencesKey("eq_preset")
        val EQ_BANDS_CSV = stringPreferencesKey("eq_bands_csv")
        val EQ_BASS_BOOST = intPreferencesKey("eq_bass_boost")
        val EQ_VIRTUALIZER = intPreferencesKey("eq_virtualizer")
        val EQ_LOUDNESS = intPreferencesKey("eq_loudness")
        val EQ_PREAMP_DB = floatPreferencesKey("eq_preamp_db")

        val PAUSE_ON_HEADPHONES_DISCONNECT = booleanPreferencesKey("pause_on_headphones_disconnect")
        val RESUME_ON_HEADPHONES_CONNECT = booleanPreferencesKey("resume_on_headphones_connect")

        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val WIFI_ONLY_UPDATE_DOWNLOADS = booleanPreferencesKey("wifi_only_update_downloads")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val DISMISSED_UPDATE_VERSION_CODE = intPreferencesKey("dismissed_update_version_code")
        val LAST_NOTIFIED_UPDATE_VERSION_CODE = intPreferencesKey("last_notified_update_version_code")
        val DISMISSED_UPDATE_NOTIFICATION_VERSION_CODE = intPreferencesKey("dismissed_update_notification_version_code")
        val FCM_TOKEN = stringPreferencesKey("fcm_token")
        val FCM_SUBSCRIBED_TOPIC = stringPreferencesKey("fcm_subscribed_topic")
        val LAST_FCM_MESSAGE_ID = stringPreferencesKey("last_fcm_message_id")
        val HAS_PROMPTED_NOTIFICATION_PERMISSION = booleanPreferencesKey("has_prompted_notification_permission")
        val DEVICE_INSTALLATION_ID = stringPreferencesKey("device_installation_id")
        val LAST_SYNCED_FCM_TOKEN = stringPreferencesKey("last_synced_fcm_token")
        val LAST_SYNCED_BROADCAST_URL = stringPreferencesKey("last_synced_broadcast_url")
        val LAST_SYNCED_APP_VERSION_CODE = intPreferencesKey("last_synced_app_version_code")
        val LAST_BACKEND_SYNC_MS = longPreferencesKey("last_backend_sync_ms")
        val LAST_BROADCAST_MESSAGE_ID = stringPreferencesKey("last_broadcast_message_id")
        val LAST_BROADCAST_REG_STATUS = stringPreferencesKey("last_broadcast_reg_status")
        val LAST_BROADCAST_REG_HTTP_CODE = intPreferencesKey("last_broadcast_reg_http_code")
        val LAST_BROADCAST_REG_RESPONSE = stringPreferencesKey("last_broadcast_reg_response")
        val LAST_BROADCAST_REG_ATTEMPT_MS = longPreferencesKey("last_broadcast_reg_attempt_ms")

        val DISCOVER_RECENT_SEARCHES = stringPreferencesKey("discover_recent_searches_json")
        val DISCOVER_FOLLOWED_ARTISTS = stringPreferencesKey("discover_followed_artists_json")
        val DISCOVER_DISABLED_PROVIDERS = stringSetPreferencesKey("discover_disabled_providers")

        // Audio Effects Pro & Per-Track Fade Persistence
        val REVERB_ENABLED = booleanPreferencesKey("fx_reverb_enabled")
        val REVERB_MODE = stringPreferencesKey("fx_reverb_mode")
        val REVERB_PRESET = stringPreferencesKey("fx_reverb_preset")
        val REVERB_INTENSITY = floatPreferencesKey("fx_reverb_intensity")
        val REVERB_ROOM_SIZE = floatPreferencesKey("fx_reverb_room_size")
        val REVERB_DECAY_SEC = floatPreferencesKey("fx_reverb_decay_sec")
        val REVERB_WET_DRY = floatPreferencesKey("fx_reverb_wet_dry")
        val SLOWED_SPEED = floatPreferencesKey("fx_slowed_speed")
        val SLOWED_PITCH_MODE = stringPreferencesKey("fx_slowed_pitch_mode")
        val SLOWED_INTENSITY = floatPreferencesKey("fx_slowed_intensity")
        val SLOWED_DECAY_SEC = floatPreferencesKey("fx_slowed_decay_sec")
        val SLOWED_WET_DRY = floatPreferencesKey("fx_slowed_wet_dry")
        val STADIUM_ROOM_SIZE = floatPreferencesKey("fx_stadium_room_size")
        val STADIUM_DECAY_SEC = floatPreferencesKey("fx_stadium_decay_sec")
        val STADIUM_WET_DRY = floatPreferencesKey("fx_stadium_wet_dry")
        val STADIUM_INTENSITY = floatPreferencesKey("fx_stadium_intensity")

        val SPATIAL_ENABLED = booleanPreferencesKey("fx_spatial_enabled")
        val SPATIAL_PRESET = stringPreferencesKey("fx_spatial_preset")
        val SPATIAL_WIDENING_3D = booleanPreferencesKey("fx_spatial_widening_3d")
        val SPATIAL_VIRTUAL_SURROUND = booleanPreferencesKey("fx_spatial_virtual_surround")
        val SPATIAL_WIDTH = floatPreferencesKey("fx_spatial_width")
        val SPATIAL_DEPTH = floatPreferencesKey("fx_spatial_depth")
        val SPATIAL_BALANCE = floatPreferencesKey("fx_spatial_balance")
        val SPATIAL_INTENSITY = floatPreferencesKey("fx_spatial_intensity")

        val FADE_GLOBAL_IN_ENABLED = booleanPreferencesKey("fx_fade_global_in_enabled")
        val FADE_GLOBAL_IN_SEC = floatPreferencesKey("fx_fade_global_in_sec")
        val FADE_GLOBAL_OUT_ENABLED = booleanPreferencesKey("fx_fade_global_out_enabled")
        val FADE_GLOBAL_OUT_SEC = floatPreferencesKey("fx_fade_global_out_sec")
        val FADE_TRACK_OVERRIDES_JSON = stringPreferencesKey("fx_fade_track_overrides_json")

        val NOVA_PREMIUM_PREVIEW_UNLOCKED = booleanPreferencesKey("nova_premium_preview_unlocked")
    }

    val appSettings: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            languageTag = prefs[Keys.LANGUAGE_TAG] ?: "",
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.AMOLED,
            dynamicColors = prefs[Keys.DYNAMIC_COLORS] ?: true,
            hapticFeedback = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: false,
            accentColor = AccentColorOption.fromStorageKey(prefs[Keys.ACCENT_COLOR]),
            artworkStyle = prefs[Keys.ARTWORK_STYLE]?.let { runCatching { ArtworkStyle.valueOf(it) }.getOrNull() }
                ?: ArtworkStyle.ROUNDED_CARD,
            blurIntensity = (prefs[Keys.BLUR_INTENSITY] ?: 1.0f).coerceIn(0.25f, 1.5f),
            playerAnimationStyle = prefs[Keys.PLAYER_ANIM_STYLE]?.let {
                runCatching { PlayerAnimationStyle.valueOf(it) }.getOrNull()
            } ?: PlayerAnimationStyle.FLUID,
            navBarAppearance = prefs[Keys.NAV_BAR_APPEARANCE]?.let {
                runCatching { NavBarAppearance.valueOf(it) }.getOrNull()
            } ?: NavBarAppearance.FLOATING_GLASS,
            interfaceAnimations = prefs[Keys.INTERFACE_ANIMATIONS] ?: true,
            autoMusicVideoBackground = prefs[Keys.AUTO_MUSIC_VIDEO_BACKGROUND] ?: true,
            audioQuality = prefs[Keys.AUDIO_QUALITY]?.let {
                runCatching { AudioQualityMode.valueOf(it) }.getOrNull()
            } ?: AudioQualityMode.HIGH_RES,
            gaplessPlayback = prefs[Keys.GAPLESS_PLAYBACK] ?: true,
            smoothTransitionsEnabled = prefs[Keys.SMOOTH_TRANSITIONS_ENABLED]
                ?: ((prefs[Keys.CROSSFADE_SECONDS] ?: 0) > 0),
            crossfadeSeconds = (prefs[Keys.CROSSFADE_SECONDS] ?: 0).let { saved ->
                if (saved > 0) TrackTransitionEngine.clampCrossfadeSeconds(saved)
                else TrackTransitionEngine.DEFAULT_CROSSFADE_SECONDS
            },
            smartSilenceEnabled = prefs[Keys.SMART_SILENCE_ENABLED] ?: false,
            smartSilenceSensitivity = SmartSilenceSensitivity.fromStorageKey(prefs[Keys.SMART_SILENCE_SENSITIVITY]),
            smartSilenceMinDurationMs = (prefs[Keys.SMART_SILENCE_MIN_DURATION_MS]
                ?: SmartSilenceConfig.DEFAULT_MIN_SILENCE_MS)
                .coerceIn(SmartSilenceConfig.MIN_ALLOWED_SILENCE_MS, SmartSilenceConfig.MAX_ALLOWED_SILENCE_MS),
            smartSilenceScope = SmartSilenceScope.fromStorageKey(prefs[Keys.SMART_SILENCE_SCOPE]),
            replayGainEnabled = prefs[Keys.REPLAY_GAIN] ?: false,
            resumePlaybackOnStart = prefs[Keys.RESUME_PLAYBACK] ?: true,
            autoplayEnabled = prefs[Keys.AUTOPLAY_ENABLED] ?: true,
            audioFocusBehavior = prefs[Keys.AUDIO_FOCUS_BEHAVIOR]?.let {
                runCatching { AudioFocusBehavior.valueOf(it) }.getOrNull()
            } ?: AudioFocusBehavior.PAUSE_ON_LOSS,
            minTrackDurationSec = prefs[Keys.MIN_DURATION_SEC] ?: 10,
            rescanInterval = prefs[Keys.RESCAN_INTERVAL]?.let {
                runCatching { RescanInterval.valueOf(it) }.getOrNull()
            } ?: RescanInterval.ON_START,
            excludedFolders = prefs[Keys.EXCLUDED_FOLDERS] ?: emptySet(),
            highResArtwork = prefs[Keys.HIGH_RES_ARTWORK] ?: true,
            lastScanTimestampMs = prefs[Keys.LAST_SCAN_TIMESTAMP_MS] ?: 0L,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            updateNotificationsEnabled = prefs[Keys.UPDATE_NOTIFICATIONS_ENABLED] ?: true,
            broadcastNotificationsEnabled = prefs[Keys.BROADCAST_NOTIFICATIONS_ENABLED] ?: true,
            lockScreenControls = prefs[Keys.LOCK_SCREEN_CONTROLS] ?: true,
            showNotificationArtwork = prefs[Keys.SHOW_NOTIFICATION_ARTWORK] ?: true,
            notificationAppearance = prefs[Keys.NOTIFICATION_APPEARANCE]?.let {
                runCatching { NotificationAppearance.valueOf(it) }.getOrNull()
            } ?: NotificationAppearance.ARTWORK_GLOW,
            sortOrder = prefs[Keys.SORT_ORDER]?.let { runCatching { SortOrder.valueOf(it) }.getOrNull() }
                ?: SortOrder.NAME,
            sortDirection = prefs[Keys.SORT_DIRECTION]?.let { runCatching { SortDirection.valueOf(it) }.getOrNull() }
                ?: SortDirection.ASCENDING,
            pauseOnHeadphonesDisconnect = prefs[Keys.PAUSE_ON_HEADPHONES_DISCONNECT] ?: true,
            resumeOnHeadphonesConnect = prefs[Keys.RESUME_ON_HEADPHONES_CONNECT] ?: false,
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            wifiOnlyUpdateDownloads = prefs[Keys.WIFI_ONLY_UPDATE_DOWNLOADS] ?: false,
            lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L,
            dismissedUpdateVersionCode = prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] ?: 0,
            lastNotifiedUpdateVersionCode = prefs[Keys.LAST_NOTIFIED_UPDATE_VERSION_CODE] ?: 0,
            dismissedUpdateNotificationVersionCode = prefs[Keys.DISMISSED_UPDATE_NOTIFICATION_VERSION_CODE] ?: 0,
            fcmToken = prefs[Keys.FCM_TOKEN] ?: "",
            fcmSubscribedTopic = prefs[Keys.FCM_SUBSCRIBED_TOPIC] ?: "",
            lastFcmMessageId = prefs[Keys.LAST_FCM_MESSAGE_ID] ?: "",
            hasPromptedNotificationPermission = prefs[Keys.HAS_PROMPTED_NOTIFICATION_PERMISSION] ?: false,
            deviceInstallationId = prefs[Keys.DEVICE_INSTALLATION_ID] ?: "",
            lastSyncedFcmToken = prefs[Keys.LAST_SYNCED_FCM_TOKEN] ?: "",
            lastSyncedBroadcastUrl = prefs[Keys.LAST_SYNCED_BROADCAST_URL] ?: "",
            lastSyncedAppVersionCode = prefs[Keys.LAST_SYNCED_APP_VERSION_CODE] ?: 0,
            lastBackendSyncMs = prefs[Keys.LAST_BACKEND_SYNC_MS] ?: 0L,
            lastBroadcastMessageId = prefs[Keys.LAST_BROADCAST_MESSAGE_ID] ?: "",
            lastBroadcastRegStatus = prefs[Keys.LAST_BROADCAST_REG_STATUS] ?: "",
            lastBroadcastRegHttpCode = prefs[Keys.LAST_BROADCAST_REG_HTTP_CODE] ?: 0,
            lastBroadcastRegResponse = prefs[Keys.LAST_BROADCAST_REG_RESPONSE] ?: "",
            lastBroadcastRegAttemptMs = prefs[Keys.LAST_BROADCAST_REG_ATTEMPT_MS] ?: 0L
        )
    }

    val equalizerState: Flow<EqualizerPersistenceState> = context.dataStore.data.map { prefs ->
        val bandsCsv = prefs[Keys.EQ_BANDS_CSV].orEmpty()
        val bands = if (bandsCsv.isBlank()) {
            emptyList()
        } else {
            bandsCsv.split(",").mapNotNull { it.trim().toIntOrNull() }
        }
        EqualizerPersistenceState(
            isEnabled = prefs[Keys.EQ_ENABLED] ?: false,
            presetName = prefs[Keys.EQ_PRESET] ?: "Normal",
            bandLevelsMillibels = bands,
            bassBoostStrength = prefs[Keys.EQ_BASS_BOOST] ?: 0,
            virtualizerStrength = prefs[Keys.EQ_VIRTUALIZER] ?: 0,
            loudnessGainMillibels = prefs[Keys.EQ_LOUDNESS] ?: 0,
            preampGainDb = prefs[Keys.EQ_PREAMP_DB] ?: 0f
        )
    }

    suspend fun getPlaybackPersistenceState(): PlaybackPersistenceState {
        val prefs = context.dataStore.data.first()
        val queueIds = prefs[Keys.LAST_QUEUE_IDS]
            .orEmpty()
            .split(",")
            .mapNotNull { it.trim().toLongOrNull() }
        val originalQueueIds = prefs[Keys.SMART_ORIGINAL_QUEUE_IDS]
            .orEmpty()
            .split(",")
            .mapNotNull { it.trim().toLongOrNull() }
        val shuffleEnabled = prefs[Keys.SHUFFLE_ENABLED] ?: false
        val repeat = prefs[Keys.REPEAT_MODE]?.let {
            runCatching { RepeatModeOption.valueOf(it) }.getOrNull()
        } ?: RepeatModeOption.OFF
        val playbackMode = PlaybackMode.fromStorageKey(prefs[Keys.PLAYBACK_MODE])
            ?: PlaybackMode.fromLegacy(shuffleEnabled = shuffleEnabled, repeatMode = repeat)

        return PlaybackPersistenceState(
            lastSongId = prefs[Keys.LAST_SONG_ID] ?: -1L,
            lastPositionMs = prefs[Keys.LAST_POSITION_MS] ?: 0L,
            queueSongIds = queueIds,
            shuffleEnabled = shuffleEnabled,
            repeatMode = repeat,
            playbackMode = playbackMode,
            originalQueueSongIds = originalQueueIds
        )
    }

    suspend fun getEqualizerPersistenceStateOnce(): EqualizerPersistenceState {
        return equalizerState.first()
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAccentColor(accent: AccentColorOption) {
        context.dataStore.edit { it[Keys.ACCENT_COLOR] = accent.name }
    }

    suspend fun setLanguageTag(tag: String) {
        context.dataStore.edit { it[Keys.LANGUAGE_TAG] = tag }
    }

    suspend fun setDynamicColors(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DYNAMIC_COLORS] = enabled }
    }

    suspend fun setHapticFeedback(enabled: Boolean) {
        context.dataStore.edit { it[Keys.HAPTIC_FEEDBACK] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setArtworkStyle(style: ArtworkStyle) {
        context.dataStore.edit { it[Keys.ARTWORK_STYLE] = style.name }
    }

    suspend fun setBlurIntensity(intensity: Float) {
        context.dataStore.edit { it[Keys.BLUR_INTENSITY] = intensity.coerceIn(0.25f, 1.5f) }
    }

    suspend fun setPlayerAnimationStyle(style: PlayerAnimationStyle) {
        context.dataStore.edit { it[Keys.PLAYER_ANIM_STYLE] = style.name }
    }

    suspend fun setNavBarAppearance(appearance: NavBarAppearance) {
        context.dataStore.edit { it[Keys.NAV_BAR_APPEARANCE] = appearance.name }
    }

    suspend fun setInterfaceAnimations(enabled: Boolean) {
        context.dataStore.edit { it[Keys.INTERFACE_ANIMATIONS] = enabled }
    }

    suspend fun setAutoMusicVideoBackground(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_MUSIC_VIDEO_BACKGROUND] = enabled }
    }

    suspend fun setAudioQuality(quality: AudioQualityMode) {
        context.dataStore.edit { it[Keys.AUDIO_QUALITY] = quality.name }
    }

    suspend fun setGaplessPlayback(enabled: Boolean) {
        context.dataStore.edit { it[Keys.GAPLESS_PLAYBACK] = enabled }
    }

    suspend fun setSmoothTransitionsEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SMOOTH_TRANSITIONS_ENABLED] = enabled
            if (enabled) {
                val current = prefs[Keys.CROSSFADE_SECONDS] ?: 0
                if (current <= 0) {
                    prefs[Keys.CROSSFADE_SECONDS] = TrackTransitionEngine.DEFAULT_CROSSFADE_SECONDS
                }
            }
        }
    }

    suspend fun setCrossfadeSeconds(seconds: Int) {
        context.dataStore.edit { prefs ->
            if (seconds <= 0) {
                prefs[Keys.SMOOTH_TRANSITIONS_ENABLED] = false
            } else {
                prefs[Keys.SMOOTH_TRANSITIONS_ENABLED] = true
                prefs[Keys.CROSSFADE_SECONDS] = TrackTransitionEngine.clampCrossfadeSeconds(seconds)
            }
        }
    }

    suspend fun setSmartSilenceEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SMART_SILENCE_ENABLED] = enabled }
    }

    suspend fun setSmartSilenceSensitivity(sensitivity: SmartSilenceSensitivity) {
        context.dataStore.edit { it[Keys.SMART_SILENCE_SENSITIVITY] = sensitivity.name }
    }

    suspend fun setSmartSilenceMinDurationMs(durationMs: Int) {
        context.dataStore.edit {
            it[Keys.SMART_SILENCE_MIN_DURATION_MS] = durationMs.coerceIn(
                SmartSilenceConfig.MIN_ALLOWED_SILENCE_MS,
                SmartSilenceConfig.MAX_ALLOWED_SILENCE_MS
            )
        }
    }

    suspend fun setSmartSilenceScope(scope: SmartSilenceScope) {
        context.dataStore.edit { it[Keys.SMART_SILENCE_SCOPE] = scope.name }
    }

    suspend fun setReplayGainEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.REPLAY_GAIN] = enabled }
    }

    suspend fun setResumePlayback(enabled: Boolean) {
        context.dataStore.edit { it[Keys.RESUME_PLAYBACK] = enabled }
    }

    suspend fun setAutoplayEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTOPLAY_ENABLED] = enabled }
    }

    suspend fun setAudioFocusBehavior(behavior: AudioFocusBehavior) {
        context.dataStore.edit { it[Keys.AUDIO_FOCUS_BEHAVIOR] = behavior.name }
    }

    suspend fun setMinTrackDurationSec(seconds: Int) {
        context.dataStore.edit { it[Keys.MIN_DURATION_SEC] = seconds }
    }

    suspend fun setRescanInterval(interval: RescanInterval) {
        context.dataStore.edit { it[Keys.RESCAN_INTERVAL] = interval.name }
    }

    suspend fun setExcludedFolders(folders: Set<String>) {
        context.dataStore.edit { it[Keys.EXCLUDED_FOLDERS] = folders }
    }

    suspend fun toggleExcludedFolder(folderPath: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.EXCLUDED_FOLDERS].orEmpty().toMutableSet()
            if (!current.add(folderPath)) {
                current.remove(folderPath)
            }
            prefs[Keys.EXCLUDED_FOLDERS] = current
        }
    }

    suspend fun setHighResArtwork(enabled: Boolean) {
        context.dataStore.edit { it[Keys.HIGH_RES_ARTWORK] = enabled }
    }

    suspend fun setLastScanTimestampMs(timestampMs: Long) {
        context.dataStore.edit { it[Keys.LAST_SCAN_TIMESTAMP_MS] = timestampMs }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setUpdateNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.UPDATE_NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setBroadcastNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BROADCAST_NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setLockScreenControls(enabled: Boolean) {
        context.dataStore.edit { it[Keys.LOCK_SCREEN_CONTROLS] = enabled }
    }

    suspend fun setShowNotificationArtwork(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_NOTIFICATION_ARTWORK] = enabled }
    }

    suspend fun setNotificationAppearance(appearance: NotificationAppearance) {
        context.dataStore.edit { it[Keys.NOTIFICATION_APPEARANCE] = appearance.name }
    }

    suspend fun setSort(order: SortOrder, direction: SortDirection) {
        context.dataStore.edit {
            it[Keys.SORT_ORDER] = order.name
            it[Keys.SORT_DIRECTION] = direction.name
        }
    }

    suspend fun savePlaybackState(
        songId: Long,
        positionMs: Long,
        queueIds: List<Long>,
        playbackMode: PlaybackMode,
        originalQueueIds: List<Long>? = null
    ) {
        val shuffleEnabled = playbackMode == PlaybackMode.SHUFFLE || playbackMode == PlaybackMode.SMART_SHUFFLE
        val repeatMode = when (playbackMode) {
            PlaybackMode.REPEAT_ALL -> RepeatModeOption.ALL
            PlaybackMode.REPEAT_ONE -> RepeatModeOption.ONE
            else -> RepeatModeOption.OFF
        }
        context.dataStore.edit {
            it[Keys.LAST_SONG_ID] = songId
            it[Keys.LAST_POSITION_MS] = positionMs
            it[Keys.LAST_QUEUE_IDS] = queueIds.joinToString(",")
            it[Keys.SHUFFLE_ENABLED] = shuffleEnabled
            it[Keys.REPEAT_MODE] = repeatMode.name
            it[Keys.PLAYBACK_MODE] = playbackMode.name
            if (originalQueueIds != null) {
                if (originalQueueIds.isEmpty()) {
                    it.remove(Keys.SMART_ORIGINAL_QUEUE_IDS)
                } else {
                    it[Keys.SMART_ORIGINAL_QUEUE_IDS] = originalQueueIds.joinToString(",")
                }
            }
        }
    }

    suspend fun savePlaybackMode(
        playbackMode: PlaybackMode,
        originalQueueIds: List<Long>? = null
    ) {
        val shuffleEnabled = playbackMode == PlaybackMode.SHUFFLE || playbackMode == PlaybackMode.SMART_SHUFFLE
        val repeatMode = when (playbackMode) {
            PlaybackMode.REPEAT_ALL -> RepeatModeOption.ALL
            PlaybackMode.REPEAT_ONE -> RepeatModeOption.ONE
            else -> RepeatModeOption.OFF
        }
        context.dataStore.edit {
            it[Keys.PLAYBACK_MODE] = playbackMode.name
            it[Keys.SHUFFLE_ENABLED] = shuffleEnabled
            it[Keys.REPEAT_MODE] = repeatMode.name
            if (originalQueueIds != null) {
                if (originalQueueIds.isEmpty()) {
                    it.remove(Keys.SMART_ORIGINAL_QUEUE_IDS)
                } else {
                    it[Keys.SMART_ORIGINAL_QUEUE_IDS] = originalQueueIds.joinToString(",")
                }
            }
        }
    }

    suspend fun saveEqualizerState(state: EqualizerPersistenceState) {
        context.dataStore.edit {
            it[Keys.EQ_ENABLED] = state.isEnabled
            it[Keys.EQ_PRESET] = state.presetName
            it[Keys.EQ_BANDS_CSV] = state.bandLevelsMillibels.joinToString(",")
            it[Keys.EQ_BASS_BOOST] = state.bassBoostStrength
            it[Keys.EQ_VIRTUALIZER] = state.virtualizerStrength
            it[Keys.EQ_LOUDNESS] = state.loudnessGainMillibels
            it[Keys.EQ_PREAMP_DB] = state.preampGainDb
        }
    }

    suspend fun setPauseOnHeadphonesDisconnect(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PAUSE_ON_HEADPHONES_DISCONNECT] = enabled }
    }

    suspend fun setResumeOnHeadphonesConnect(enabled: Boolean) {
        context.dataStore.edit { it[Keys.RESUME_ON_HEADPHONES_CONNECT] = enabled }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun setWifiOnlyUpdateDownloads(enabled: Boolean) {
        context.dataStore.edit { it[Keys.WIFI_ONLY_UPDATE_DOWNLOADS] = enabled }
    }

    suspend fun setLastUpdateCheckMs(timestampMs: Long) {
        context.dataStore.edit { it[Keys.LAST_UPDATE_CHECK_MS] = timestampMs }
    }

    suspend fun setDismissedUpdateVersionCode(versionCode: Int) {
        context.dataStore.edit { it[Keys.DISMISSED_UPDATE_VERSION_CODE] = versionCode }
    }

    suspend fun setLastNotifiedUpdateVersionCode(versionCode: Int) {
        context.dataStore.edit { it[Keys.LAST_NOTIFIED_UPDATE_VERSION_CODE] = versionCode }
    }

    suspend fun setDismissedUpdateNotificationVersionCode(versionCode: Int) {
        context.dataStore.edit { it[Keys.DISMISSED_UPDATE_NOTIFICATION_VERSION_CODE] = versionCode }
    }

    suspend fun clearStaleUpdateNotificationStateIfInstalled(installedVersionCode: Int) {
        context.dataStore.edit { prefs ->
            val notifiedCode = prefs[Keys.LAST_NOTIFIED_UPDATE_VERSION_CODE] ?: 0
            if (notifiedCode > 0 && installedVersionCode >= notifiedCode) {
                prefs[Keys.LAST_NOTIFIED_UPDATE_VERSION_CODE] = 0
            }
            val dismissedNotifCode = prefs[Keys.DISMISSED_UPDATE_NOTIFICATION_VERSION_CODE] ?: 0
            if (dismissedNotifCode > 0 && installedVersionCode >= dismissedNotifCode) {
                prefs[Keys.DISMISSED_UPDATE_NOTIFICATION_VERSION_CODE] = 0
            }
            val dismissedDialogCode = prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] ?: 0
            if (dismissedDialogCode > 0 && installedVersionCode >= dismissedDialogCode) {
                prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] = 0
            }
        }
    }

    suspend fun saveFcmToken(token: String) {
        context.dataStore.edit { it[Keys.FCM_TOKEN] = token }
    }

    suspend fun saveFcmSubscribedTopic(topic: String) {
        context.dataStore.edit { it[Keys.FCM_SUBSCRIBED_TOPIC] = topic }
    }

    suspend fun recordUpdateNotificationPosted(versionCode: Int, messageId: String?) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.LAST_NOTIFIED_UPDATE_VERSION_CODE] ?: 0
            if (versionCode > current) {
                prefs[Keys.LAST_NOTIFIED_UPDATE_VERSION_CODE] = versionCode
            }
            if (!messageId.isNullOrBlank()) {
                prefs[Keys.LAST_FCM_MESSAGE_ID] = messageId.trim()
            }
        }
    }

    suspend fun setHasPromptedNotificationPermission(prompted: Boolean) {
        context.dataStore.edit { it[Keys.HAS_PROMPTED_NOTIFICATION_PERMISSION] = prompted }
    }

    suspend fun getOrCreateDeviceInstallationId(): String {
        var resolved = ""
        context.dataStore.edit { prefs ->
            val existing = prefs[Keys.DEVICE_INSTALLATION_ID]?.trim().orEmpty()
            if (existing.isNotEmpty()) {
                resolved = existing
            } else {
                val created = java.util.UUID.randomUUID().toString()
                prefs[Keys.DEVICE_INSTALLATION_ID] = created
                resolved = created
            }
        }
        return resolved
    }

    suspend fun recordBackendDeviceSynced(
        token: String,
        endpointUrl: String,
        versionCode: Int,
        syncedAtMs: Long
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_SYNCED_FCM_TOKEN] = token
            prefs[Keys.LAST_SYNCED_BROADCAST_URL] = endpointUrl
            prefs[Keys.LAST_SYNCED_APP_VERSION_CODE] = versionCode
            prefs[Keys.LAST_BACKEND_SYNC_MS] = syncedAtMs
        }
    }

    suspend fun recordBackendRegistrationAttempt(
        statusLabel: String,
        httpCode: Int,
        responsePreview: String,
        attemptAtMs: Long
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_BROADCAST_REG_STATUS] = statusLabel.take(64)
            prefs[Keys.LAST_BROADCAST_REG_HTTP_CODE] = httpCode
            prefs[Keys.LAST_BROADCAST_REG_RESPONSE] = responsePreview.take(400)
            prefs[Keys.LAST_BROADCAST_REG_ATTEMPT_MS] = attemptAtMs
        }
    }

    suspend fun saveLastBroadcastMessageId(messageId: String) {
        if (messageId.isBlank()) return
        context.dataStore.edit { it[Keys.LAST_BROADCAST_MESSAGE_ID] = messageId.trim() }
    }

    // ---- Discover Persistence (DataStore — zero Room schema migration required) ----

    val discoverRecentSearches: Flow<List<String>> = context.dataStore.data.map { prefs ->
        decodeStringList(prefs[Keys.DISCOVER_RECENT_SEARCHES])
    }

    val discoverFollowedArtists: Flow<List<FollowedArtistEntry>> = context.dataStore.data.map { prefs ->
        decodeFollowedArtists(prefs[Keys.DISCOVER_FOLLOWED_ARTISTS])
    }

    val disabledDiscoverProviders: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        prefs[Keys.DISCOVER_DISABLED_PROVIDERS] ?: DEFAULT_DISABLED_DISCOVER_PROVIDERS
    }

    suspend fun addDiscoverRecentSearch(query: String, maxItems: Int = 10) {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return
        context.dataStore.edit { prefs ->
            val current = decodeStringList(prefs[Keys.DISCOVER_RECENT_SEARCHES])
            val updated = (listOf(cleaned) + current.filterNot { it.equals(cleaned, ignoreCase = true) })
                .take(maxItems)
            prefs[Keys.DISCOVER_RECENT_SEARCHES] = encodeStringList(updated)
        }
    }

    suspend fun removeDiscoverRecentSearch(query: String) {
        val cleaned = query.trim()
        context.dataStore.edit { prefs ->
            val updated = decodeStringList(prefs[Keys.DISCOVER_RECENT_SEARCHES])
                .filterNot { it.equals(cleaned, ignoreCase = true) }
            prefs[Keys.DISCOVER_RECENT_SEARCHES] = encodeStringList(updated)
        }
    }

    suspend fun clearDiscoverRecentSearches() {
        context.dataStore.edit { it.remove(Keys.DISCOVER_RECENT_SEARCHES) }
    }

    suspend fun toggleFollowDiscoverArtist(entry: FollowedArtistEntry) {
        context.dataStore.edit { prefs ->
            val current = decodeFollowedArtists(prefs[Keys.DISCOVER_FOLLOWED_ARTISTS]).toMutableList()
            val existingIndex = current.indexOfFirst { it.storageKey == entry.storageKey }
            if (existingIndex >= 0) {
                current.removeAt(existingIndex)
            } else {
                current.add(0, entry.copy(followedAtMs = System.currentTimeMillis()))
            }
            prefs[Keys.DISCOVER_FOLLOWED_ARTISTS] = encodeFollowedArtists(current.take(200))
        }
    }

    suspend fun setDiscoverProviderEnabled(providerId: String, enabled: Boolean) {
        val key = providerId.lowercase().trim()
        if (key.isEmpty()) return
        context.dataStore.edit { prefs ->
            val disabled = (prefs[Keys.DISCOVER_DISABLED_PROVIDERS] ?: DEFAULT_DISABLED_DISCOVER_PROVIDERS).toMutableSet()
            if (enabled) {
                disabled.remove(key)
            } else {
                disabled.add(key)
            }
            prefs[Keys.DISCOVER_DISABLED_PROVIDERS] = disabled
        }
    }

    private fun encodeStringList(items: List<String>): String = JSONArray().apply {
        items.forEach { put(it) }
    }.toString()

    private fun decodeStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i, "").trim()
                    if (value.isNotEmpty() && value != "null") add(value)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeFollowedArtists(entries: List<FollowedArtistEntry>): String = JSONArray().apply {
        entries.forEach { entry ->
            put(
                JSONObject().apply {
                    put("providerId", entry.providerId)
                    put("externalId", entry.externalId)
                    put("name", entry.name)
                    put("artworkUrl", entry.artworkUrl ?: JSONObject.NULL)
                    put("followedAtMs", entry.followedAtMs)
                }
            )
        }
    }.toString()

    private fun decodeFollowedArtists(raw: String?): List<FollowedArtistEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val providerId = obj.optString("providerId", "").trim()
                    val externalId = obj.optString("externalId", "").trim()
                    val name = obj.optString("name", "").trim()
                    if (providerId.isEmpty() || externalId.isEmpty() || name.isEmpty()) continue
                    val artwork = if (obj.isNull("artworkUrl")) null else obj.optString("artworkUrl", "").trim().takeIf { it.isNotEmpty() && it != "null" }
                    add(
                        FollowedArtistEntry(
                            providerId = providerId,
                            externalId = externalId,
                            name = name,
                            artworkUrl = artwork,
                            followedAtMs = obj.optLong("followedAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    // ---- Audio Effects Pro & Per-Track Fade Persistence ----

    suspend fun getAudioEffectsPersistenceStateOnce(): AudioEffectsPersistenceState {
        val prefs = context.dataStore.data.first()
        val reverbPreset = ReverbPreset.fromStorageKey(prefs[Keys.REVERB_PRESET])
        val reverbMode = ReverbMode.fromStorageKey(prefs[Keys.REVERB_MODE])
        val slowedPitchMode = SlowedPitchMode.fromStorageKey(prefs[Keys.SLOWED_PITCH_MODE])
        val spatialPreset = SpatialPreset.fromStorageKey(prefs[Keys.SPATIAL_PRESET])
        val reverb = ReverbConfig(
            enabled = prefs[Keys.REVERB_ENABLED] ?: false,
            mode = reverbMode,
            preset = reverbPreset,
            intensity = prefs[Keys.REVERB_INTENSITY] ?: reverbPreset.defaultIntensity,
            roomSize = prefs[Keys.REVERB_ROOM_SIZE] ?: reverbPreset.defaultRoomSize,
            decayTimeSec = prefs[Keys.REVERB_DECAY_SEC] ?: reverbPreset.defaultDecaySec,
            wetDryMix = prefs[Keys.REVERB_WET_DRY] ?: reverbPreset.defaultWetMix,
            slowedSpeed = prefs[Keys.SLOWED_SPEED] ?: ReverbConfig.DEFAULT_SLOWED_SPEED,
            slowedPitchMode = slowedPitchMode,
            slowedReverbIntensity = prefs[Keys.SLOWED_INTENSITY] ?: ReverbConfig.DEFAULT_SLOWED_INTENSITY,
            slowedDecaySec = prefs[Keys.SLOWED_DECAY_SEC] ?: ReverbConfig.DEFAULT_SLOWED_DECAY_SEC,
            slowedWetDryMix = prefs[Keys.SLOWED_WET_DRY] ?: ReverbConfig.DEFAULT_SLOWED_WET_DRY,
            stadiumRoomSize = prefs[Keys.STADIUM_ROOM_SIZE] ?: ReverbConfig.DEFAULT_STADIUM_ROOM_SIZE,
            stadiumDecaySec = prefs[Keys.STADIUM_DECAY_SEC] ?: ReverbConfig.DEFAULT_STADIUM_DECAY_SEC,
            stadiumWetDryMix = prefs[Keys.STADIUM_WET_DRY] ?: ReverbConfig.DEFAULT_STADIUM_WET_DRY,
            stadiumIntensity = prefs[Keys.STADIUM_INTENSITY] ?: ReverbConfig.DEFAULT_STADIUM_INTENSITY
        ).normalized()
        val spatial = SpatialConfig(
            enabled = prefs[Keys.SPATIAL_ENABLED] ?: false,
            preset = spatialPreset,
            stereoWidening3D = prefs[Keys.SPATIAL_WIDENING_3D] ?: spatialPreset.stereoWidening3D,
            virtualSurround = prefs[Keys.SPATIAL_VIRTUAL_SURROUND] ?: spatialPreset.virtualSurround,
            stereoWidth = prefs[Keys.SPATIAL_WIDTH] ?: spatialPreset.stereoWidth,
            depth = prefs[Keys.SPATIAL_DEPTH] ?: spatialPreset.depth,
            balance = prefs[Keys.SPATIAL_BALANCE] ?: 0f,
            spatialIntensity = prefs[Keys.SPATIAL_INTENSITY] ?: spatialPreset.spatialIntensity
        ).normalized()
        val globalFade = TrackFadeConfig(
            fadeInEnabled = prefs[Keys.FADE_GLOBAL_IN_ENABLED] ?: false,
            fadeInSeconds = prefs[Keys.FADE_GLOBAL_IN_SEC] ?: TrackFadeConfig.DEFAULT_FADE_IN_SECONDS,
            fadeOutEnabled = prefs[Keys.FADE_GLOBAL_OUT_ENABLED] ?: false,
            fadeOutSeconds = prefs[Keys.FADE_GLOBAL_OUT_SEC] ?: TrackFadeConfig.DEFAULT_FADE_OUT_SECONDS
        ).normalized()
        val overrides = decodeTrackFadeOverrides(prefs[Keys.FADE_TRACK_OVERRIDES_JSON])
        val premiumUnlocked = prefs[Keys.NOVA_PREMIUM_PREVIEW_UNLOCKED] ?: false
        return AudioEffectsPersistenceState(
            reverb = reverb,
            spatial = spatial,
            globalFade = globalFade,
            trackFadeOverrides = overrides,
            premiumPreviewUnlocked = premiumUnlocked
        )
    }

    suspend fun saveReverbConfig(config: ReverbConfig) {
        val c = config.normalized()
        context.dataStore.edit { prefs ->
            prefs[Keys.REVERB_ENABLED] = c.enabled
            prefs[Keys.REVERB_MODE] = c.mode.name
            prefs[Keys.REVERB_PRESET] = c.preset.name
            prefs[Keys.REVERB_INTENSITY] = c.intensity
            prefs[Keys.REVERB_ROOM_SIZE] = c.roomSize
            prefs[Keys.REVERB_DECAY_SEC] = c.decayTimeSec
            prefs[Keys.REVERB_WET_DRY] = c.wetDryMix
            prefs[Keys.SLOWED_SPEED] = c.slowedSpeed
            prefs[Keys.SLOWED_PITCH_MODE] = c.slowedPitchMode.name
            prefs[Keys.SLOWED_INTENSITY] = c.slowedReverbIntensity
            prefs[Keys.SLOWED_DECAY_SEC] = c.slowedDecaySec
            prefs[Keys.SLOWED_WET_DRY] = c.slowedWetDryMix
            prefs[Keys.STADIUM_ROOM_SIZE] = c.stadiumRoomSize
            prefs[Keys.STADIUM_DECAY_SEC] = c.stadiumDecaySec
            prefs[Keys.STADIUM_WET_DRY] = c.stadiumWetDryMix
            prefs[Keys.STADIUM_INTENSITY] = c.stadiumIntensity
        }
    }

    suspend fun saveSpatialConfig(config: SpatialConfig) {
        val c = config.normalized()
        context.dataStore.edit { prefs ->
            prefs[Keys.SPATIAL_ENABLED] = c.enabled
            prefs[Keys.SPATIAL_PRESET] = c.preset.name
            prefs[Keys.SPATIAL_WIDENING_3D] = c.stereoWidening3D
            prefs[Keys.SPATIAL_VIRTUAL_SURROUND] = c.virtualSurround
            prefs[Keys.SPATIAL_WIDTH] = c.stereoWidth
            prefs[Keys.SPATIAL_DEPTH] = c.depth
            prefs[Keys.SPATIAL_BALANCE] = c.balance
            prefs[Keys.SPATIAL_INTENSITY] = c.spatialIntensity
        }
    }

    suspend fun saveGlobalFadeConfig(config: TrackFadeConfig) {
        val c = config.normalized()
        context.dataStore.edit { prefs ->
            prefs[Keys.FADE_GLOBAL_IN_ENABLED] = c.fadeInEnabled
            prefs[Keys.FADE_GLOBAL_IN_SEC] = c.fadeInSeconds
            prefs[Keys.FADE_GLOBAL_OUT_ENABLED] = c.fadeOutEnabled
            prefs[Keys.FADE_GLOBAL_OUT_SEC] = c.fadeOutSeconds
        }
    }

    suspend fun saveTrackFadeOverrides(overrides: Map<Long, TrackFadeConfig>) {
        context.dataStore.edit { prefs ->
            prefs[Keys.FADE_TRACK_OVERRIDES_JSON] = encodeTrackFadeOverrides(overrides)
        }
    }

    suspend fun saveNovaPremiumPreviewUnlocked(unlocked: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.NOVA_PREMIUM_PREVIEW_UNLOCKED] = unlocked
        }
    }

    private fun encodeTrackFadeOverrides(overrides: Map<Long, TrackFadeConfig>): String {
        val root = JSONObject()
        overrides.forEach { (songId, cfg) ->
            val c = cfg.normalized()
            root.put(
                songId.toString(),
                JSONObject().apply {
                    put("inOn", c.fadeInEnabled)
                    put("inSec", c.fadeInSeconds.toDouble())
                    put("outOn", c.fadeOutEnabled)
                    put("outSec", c.fadeOutSeconds.toDouble())
                }
            )
        }
        return root.toString()
    }

    private fun decodeTrackFadeOverrides(raw: String?): Map<Long, TrackFadeConfig> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val result = mutableMapOf<Long, TrackFadeConfig>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val songId = k.toLongOrNull() ?: continue
                val obj = root.optJSONObject(k) ?: continue
                result[songId] = TrackFadeConfig(
                    fadeInEnabled = obj.optBoolean("inOn", false),
                    fadeInSeconds = obj.optDouble("inSec", TrackFadeConfig.DEFAULT_FADE_IN_SECONDS.toDouble()).toFloat(),
                    fadeOutEnabled = obj.optBoolean("outOn", false),
                    fadeOutSeconds = obj.optDouble("outSec", TrackFadeConfig.DEFAULT_FADE_OUT_SECONDS.toDouble()).toFloat()
                ).normalized()
            }
            result.toMap()
        }.getOrDefault(emptyMap())
    }

    companion object {
        /** Non-YouTube providers are optional and disabled by default so only YouTube Data API v3 is active. */
        val DEFAULT_DISABLED_DISCOVER_PROVIDERS: Set<String> = setOf(
            "audius",
            "jamendo",
            "soundcloud",
            "audiomack",
            "spotify",
            "nova_backend"
        )
    }
}
