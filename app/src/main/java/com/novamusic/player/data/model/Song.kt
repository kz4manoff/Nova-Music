package com.novamusic.player.data.model

import android.net.Uri
import androidx.compose.runtime.Immutable

@Immutable
data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val artistId: Long,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val uri: Uri,
    val artworkUri: Uri,
    val path: String,
    val folderPath: String,
    val folderName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val trackNumber: Int,
    val year: Int,
    val genre: String = "Unknown",
    val isOnline: Boolean = false,
    val sourceProvider: String? = null,
    val externalId: String? = null,
    val isDownloadAllowed: Boolean = false,
    val downloadUrl: String? = null,
    val licenseLabel: String? = null,
    val licenseUrl: String? = null,
    val localCachePath: String? = null,
    val isDownloaded: Boolean = false,
    val videoArtworkUrl: String? = null,
    val isrc: String? = null
) {
    val fileExtension: String
        get() = path.substringAfterLast('.', missingDelimiterValue = "")
            .ifBlank { mimeType.substringAfterLast('/') }
            .uppercase()
}

@Immutable
data class Album(
    val id: Long,
    val name: String,
    val artist: String,
    val artworkUri: Uri,
    val songCount: Int,
    val year: Int
)

@Immutable
data class Artist(
    val id: Long,
    val name: String,
    val albumCount: Int,
    val songCount: Int,
    val artworkUri: Uri?
)

@Immutable
data class Genre(
    val id: Long,
    val name: String,
    val songCount: Int
)

@Immutable
data class MusicFolder(
    val path: String,
    val name: String,
    val songCount: Int,
    val isFavorite: Boolean = false
)

@Immutable
data class AudioFileInfo(
    val fileName: String,
    val filePath: String,
    val format: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val bitrateKbps: Int?,
    val sampleRateHz: Int?,
    val dateAddedSec: Long
)

@Immutable
data class PlaylistWithSongs(
    val id: Long,
    val name: String,
    val createdAt: Long,
    val songs: List<Song>
)

@Immutable
data class LyricsWord(
    val timestampMs: Long,
    val endTimestampMs: Long? = null,
    val text: String,
    val isEstimated: Boolean = false
)

enum class LyricsSyncPrecision {
    NONE,
    LINE,
    WORD_ESTIMATED,
    WORD_EXACT
}

@Immutable
data class LyricsLine(
    val timestampMs: Long?,
    val text: String,
    val words: List<LyricsWord> = emptyList(),
    val endTimestampMs: Long? = null
)

@Immutable
data class LyricsResult(
    val lines: List<LyricsLine>,
    val isSynchronized: Boolean,
    val source: LyricsSource,
    val syncPrecision: LyricsSyncPrecision = if (isSynchronized) LyricsSyncPrecision.LINE else LyricsSyncPrecision.NONE
)

enum class LyricsSource {
    NONE,
    LRC_FILE,
    EMBEDDED,
    MANUAL
}

enum class SortOrder(val label: String) {
    NAME("Name"),
    ARTIST("Artist"),
    ALBUM("Album"),
    DURATION("Duration"),
    DATE_ADDED("Date Added")
}

enum class SortDirection {
    ASCENDING,
    DESCENDING
}

enum class ArtworkStyle(val label: String) {
    ROUNDED_CARD("Rounded Card"),
    ROTATING_VINYL("Rotating Vinyl"),
    IMMERSIVE_GLOW("Immersive Glow"),
    EDITORIAL_SQUARE("Studio Frame")
}

enum class ThemeMode(val label: String) {
    AMOLED("AMOLED"),
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System")
}

enum class PlayerAnimationStyle(val label: String, val description: String) {
    FLUID("Fluid Spring", "Physics-driven overshoot and morphing transitions"),
    BALANCED("Balanced", "Crisp iOS-style easing with subtle bounce"),
    MINIMAL("Minimal", "Fast fades with reduced spatial travel")
}

enum class NavBarAppearance(val label: String, val description: String) {
    FLOATING_GLASS("Floating Glass", "Full pill dock with icons and labels"),
    COMPACT("Compact Dock", "Slimmer floating glass bar with labels"),
    MINIMAL_PILL("Minimal Pill", "Icon-only floating glass capsule")
}

enum class AudioQualityMode(val label: String, val description: String) {
    LOSSLESS_DIRECT("Bit-Perfect Direct", "Direct PCM path with audio offload when idle"),
    HIGH_RES("High-Res Studio", "Full precision DSP pipeline for EQ and spatial audio"),
    BALANCED("Battery Balanced", "Standard decoding optimized for endurance")
}

enum class AudioFocusBehavior(val label: String, val description: String) {
    PAUSE_ON_LOSS("Pause & Resume", "Pause on calls/navigation and auto-duck alerts"),
    DUCK("Lower Volume", "Duck volume during short notifications"),
    IGNORE_TRANSIENT("Keep Playing", "Continue playback uninterrupted over transient alerts")
}

enum class SmartSilenceSensitivity(
    val label: String,
    val description: String,
    val enterRmsDb: Float,
    val exitRmsDb: Float,
    val enterPeakDb: Float,
    val tailPaddingMs: Int,
    val preRollSafetyMs: Int
) {
    LOW(
        label = "Low",
        description = "Ultra-conservative • Protects delicate quiet passages (-58 dBFS)",
        enterRmsDb = -58f,
        exitRmsDb = -52f,
        enterPeakDb = -46f,
        tailPaddingMs = 300,
        preRollSafetyMs = 260
    ),
    MEDIUM(
        label = "Medium",
        description = "Balanced music-safe detection with hysteresis (-50 dBFS)",
        enterRmsDb = -50f,
        exitRmsDb = -44f,
        enterPeakDb = -38f,
        tailPaddingMs = 240,
        preRollSafetyMs = 220
    ),
    HIGH(
        label = "High",
        description = "Faster skipping for long dead air & live intros (-44 dBFS)",
        enterRmsDb = -44f,
        exitRmsDb = -38f,
        enterPeakDb = -32f,
        tailPaddingMs = 180,
        preRollSafetyMs = 180
    );

    companion object {
        fun fromStorageKey(raw: String?): SmartSilenceSensitivity =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

enum class SmartSilenceScope(val label: String, val description: String) {
    ALL_TRACKS("All Tracks", "Keep active across all tracks and remember on launch"),
    WHEN_ENABLED("When Enabled", "Active only for this listening session until restarted");

    companion object {
        fun fromStorageKey(raw: String?): SmartSilenceScope =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: ALL_TRACKS
    }
}

enum class RescanInterval(val label: String) {
    ON_START("On App Launch"),
    DAILY("Once Daily"),
    MANUAL("Manual Only")
}

enum class NotificationAppearance(val label: String, val description: String) {
    ARTWORK_GLOW("Rich Artwork", "Large artwork badge with Prev, Play/Pause, Next"),
    MEDIA_CARD("Standard Card", "Clean system media card with transport actions"),
    COMPACT("Compact", "Minimal Play/Pause & Next controls only")
}

enum class AccentColorOption(val label: String, val hex: Long) {
    CRIMSON_PULSE("Vibrant Red", 0xFFFF1744),
    DEEP_CRIMSON("Deep Red", 0xFFD50032),
    SCARLET_EMBER("Scarlet", 0xFFFF2E3B),
    RUBY_CORE("Ruby Red", 0xFFE50914),
    VELVET_BLOOD("Dark Crimson", 0xFFB71C1C),
    FLARE_RED("Crimson Glow", 0xFFFF4569);

    companion object {
        fun fromStorageKey(raw: String?): AccentColorOption = when (raw?.trim()?.uppercase()) {
            null, "", "NOVA_PINK", "CRIMSON_PULSE" -> CRIMSON_PULSE
            "DEEP_CRIMSON", "VIOLET_AURA" -> DEEP_CRIMSON
            "SCARLET_EMBER", "ELECTRIC_ORANGE" -> SCARLET_EMBER
            "RUBY_CORE", "CYAN_NEON" -> RUBY_CORE
            "VELVET_BLOOD", "EMERALD_MINT" -> VELVET_BLOOD
            "FLARE_RED" -> FLARE_RED
            else -> runCatching { valueOf(raw.trim().uppercase()) }.getOrDefault(CRIMSON_PULSE)
        }
    }
}

enum class RepeatModeOption {
    OFF,
    ALL,
    ONE
}

enum class PlaybackMode(
    val label: String,
    val shortLabel: String
) {
    NORMAL("Normal", "Repeat Off"),
    SHUFFLE("Shuffle", "Shuffle"),
    REPEAT_ALL("Repeat All", "Repeat All"),
    REPEAT_ONE("Repeat One", "Repeat 1"),
    SMART_SHUFFLE("Smart Shuffle", "Smart");

    fun next(): PlaybackMode = when (this) {
        NORMAL -> SHUFFLE
        SHUFFLE -> REPEAT_ALL
        REPEAT_ALL -> REPEAT_ONE
        REPEAT_ONE -> SMART_SHUFFLE
        SMART_SHUFFLE -> NORMAL
    }

    val isActiveMode: Boolean
        get() = this != NORMAL

    companion object {
        fun fromLegacy(shuffleEnabled: Boolean, repeatMode: RepeatModeOption): PlaybackMode = when (repeatMode) {
            RepeatModeOption.ONE -> REPEAT_ONE
            RepeatModeOption.ALL -> REPEAT_ALL
            RepeatModeOption.OFF -> if (shuffleEnabled) SHUFFLE else NORMAL
        }

        fun fromStorageKey(raw: String?): PlaybackMode? = when (raw?.trim()?.uppercase()) {
            null, "" -> null
            "SEQUENTIAL", "NORMAL", "REPEAT_OFF" -> NORMAL
            else -> runCatching { valueOf(raw.trim().uppercase()) }.getOrNull()
        }
    }
}

@Immutable
data class EqualizerBandInfo(
    val index: Int,
    val centerFreqHz: Int,
    val label: String,
    val levelMillibels: Int
)

@Immutable
data class EqualizerState(
    val isEnabled: Boolean = false,
    val isSupported: Boolean = false,
    val isTenBandEngine: Boolean = false,
    val engineDescription: String = "Checking audio hardware...",
    val minLevelMillibels: Int = -1500,
    val maxLevelMillibels: Int = 1500,
    val bands: List<EqualizerBandInfo> = emptyList(),
    val activePresetName: String = "Normal",
    val bassBoostSupported: Boolean = false,
    val bassBoostStrength: Int = 0, // 0..1000
    val virtualizerSupported: Boolean = false,
    val virtualizerStrength: Int = 0, // 0..1000
    val loudnessSupported: Boolean = false,
    val loudnessGainMillibels: Int = 0, // 0..1500
    val preampSupported: Boolean = false,
    val preampGainDb: Float = 0f, // -12f..+12f
    val audioSessionId: Int = 0
)

@Immutable
data class SleepTimerState(
    val isActive: Boolean = false,
    val remainingMs: Long = 0L,
    val stopAfterCurrentTrack: Boolean = false
)

@Immutable
data class PlayerUiState(
    val currentSong: Song? = null,
    val queue: List<Song> = emptyList(),
    val currentQueueIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackMode: PlaybackMode = PlaybackMode.NORMAL,
    val sleepTimer: SleepTimerState = SleepTimerState(),
    val playbackError: String? = null,
    val isResolvingStream: Boolean = false,
    val isReconnecting: Boolean = false,
    val streamProviderLabel: String? = null,
    val streamUnavailableReason: String? = null,
    val missingStreamCredentials: List<String> = emptyList(),
    val externalWatchUrl: String? = null
) {
    val shuffleEnabled: Boolean
        get() = playbackMode == PlaybackMode.SHUFFLE || playbackMode == PlaybackMode.SMART_SHUFFLE

    val repeatMode: RepeatModeOption
        get() = when (playbackMode) {
            PlaybackMode.REPEAT_ALL -> RepeatModeOption.ALL
            PlaybackMode.REPEAT_ONE -> RepeatModeOption.ONE
            else -> RepeatModeOption.OFF
        }
}
