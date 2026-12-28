package com.novamusic.player.audio

import kotlin.math.roundToInt

/**
 * Mutually exclusive reverb modes supported by NOVA MUSIC's unified DSP pipeline.
 * Only one reverb engine runs at any time so reverb tails never stack or muddy the mix.
 */
enum class ReverbMode(
    val label: String,
    val description: String
) {
    NORMAL_REVERB(
        label = "Normal Reverb",
        description = "Balanced studio acoustics with clean low-frequency damping"
    ),
    SLOWED_REVERB(
        label = "Slowed + Reverb",
        description = "Dreamy slowed tempo with lush atmospheric reverb"
    ),
    STADIUM_REVERB(
        label = "Stadium Reverb",
        description = "Massive arena reflections with wide stereo ambience"
    );

    companion object {
        fun fromStorageKey(key: String?): ReverbMode =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: NORMAL_REVERB
    }
}

/**
 * Pitch behavior when Slowed + Reverb playback slowdown is active.
 */
enum class SlowedPitchMode(
    val label: String,
    val description: String
) {
    NATURAL(
        label = "Natural Pitch Drop",
        description = "Classic slowed tape feel (speed and pitch lower together)"
    ),
    PRESERVE_PITCH(
        label = "Preserve Pitch",
        description = "Time-stretches tempo smoothly while keeping original key"
    );

    companion object {
        fun fromStorageKey(key: String?): SlowedPitchMode =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: NATURAL
    }
}

/**
 * Real-time algorithmic reverb presets tuned for musical clarity across headphones and speakers.
 */
enum class ReverbPreset(
    val label: String,
    val description: String,
    val defaultRoomSize: Float,
    val defaultDecaySec: Float,
    val defaultWetMix: Float,
    val defaultDamping: Float,
    val defaultIntensity: Float
) {
    ROOM(
        label = "Room",
        description = "Tight, intimate studio room reflections",
        defaultRoomSize = 0.34f,
        defaultDecaySec = 0.9f,
        defaultWetMix = 0.24f,
        defaultDamping = 0.56f,
        defaultIntensity = 0.50f
    ),
    HALL(
        label = "Hall",
        description = "Balanced concert hall warmth and air",
        defaultRoomSize = 0.68f,
        defaultDecaySec = 2.6f,
        defaultWetMix = 0.34f,
        defaultDamping = 0.44f,
        defaultIntensity = 0.66f
    ),
    STUDIO(
        label = "Studio",
        description = "Clean, controlled acoustic booth ambience",
        defaultRoomSize = 0.28f,
        defaultDecaySec = 0.65f,
        defaultWetMix = 0.19f,
        defaultDamping = 0.62f,
        defaultIntensity = 0.45f
    ),
    CATHEDRAL(
        label = "Cathedral",
        description = "Expansive sacred space with long silky tail",
        defaultRoomSize = 0.88f,
        defaultDecaySec = 5.2f,
        defaultWetMix = 0.42f,
        defaultDamping = 0.36f,
        defaultIntensity = 0.78f
    ),
    PLATE(
        label = "Plate",
        description = "Classic shimmering studio plate density",
        defaultRoomSize = 0.58f,
        defaultDecaySec = 1.9f,
        defaultWetMix = 0.30f,
        defaultDamping = 0.28f,
        defaultIntensity = 0.64f
    );

    companion object {
        fun fromStorageKey(key: String?): ReverbPreset =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: HALL
    }
}

/**
 * Spatial Audio Pro presets tuned for headphones and wide stereo soundstages.
 */
enum class SpatialPreset(
    val label: String,
    val description: String,
    val stereoWidening3D: Boolean,
    val virtualSurround: Boolean,
    val stereoWidth: Float,
    val depth: Float,
    val spatialIntensity: Float
) {
    WIDE_STAGE(
        label = "Wide Stage",
        description = "Opens instrument separation cleanly left to right",
        stereoWidening3D = true,
        virtualSurround = false,
        stereoWidth = 1.48f,
        depth = 0.38f,
        spatialIntensity = 0.70f
    ),
    SURROUND(
        label = "Surround",
        description = "Immersive 3D HRTF-inspired surround field",
        stereoWidening3D = true,
        virtualSurround = true,
        stereoWidth = 1.58f,
        depth = 0.70f,
        spatialIntensity = 0.82f
    ),
    HEADPHONES(
        label = "Headphones",
        description = "Natural out-of-head binaural headphone stage",
        stereoWidening3D = true,
        virtualSurround = true,
        stereoWidth = 1.32f,
        depth = 0.56f,
        spatialIntensity = 0.68f
    ),
    CUSTOM(
        label = "Custom",
        description = "Your fine-tuned spatial field settings",
        stereoWidening3D = true,
        virtualSurround = false,
        stereoWidth = 1.35f,
        depth = 0.42f,
        spatialIntensity = 0.62f
    );

    companion object {
        fun fromStorageKey(key: String?): SpatialPreset =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: HEADPHONES
    }
}

/**
 * Immutable configuration snapshot consumed lock-free by [NovaAudioEffectsProcessor] and ExoPlayer.
 * Supports mutually exclusive modes: [ReverbMode.NORMAL_REVERB], [ReverbMode.SLOWED_REVERB],
 * and [ReverbMode.STADIUM_REVERB].
 */
data class ReverbConfig(
    val enabled: Boolean = false,
    val mode: ReverbMode = ReverbMode.NORMAL_REVERB,
    val preset: ReverbPreset = ReverbPreset.HALL,
    val intensity: Float = ReverbPreset.HALL.defaultIntensity, // 0f..1f (0-100%)
    val roomSize: Float = ReverbPreset.HALL.defaultRoomSize,   // 0.05f..1f
    val decayTimeSec: Float = ReverbPreset.HALL.defaultDecaySec, // 0.2f..8.0f
    val wetDryMix: Float = ReverbPreset.HALL.defaultWetMix,    // 0f..1f (0% dry .. 100% wet)
    // Slowed + Reverb controls
    val slowedSpeed: Float = DEFAULT_SLOWED_SPEED,             // 0.60f..1.00f
    val slowedPitchMode: SlowedPitchMode = SlowedPitchMode.NATURAL,
    val slowedReverbIntensity: Float = DEFAULT_SLOWED_INTENSITY,
    val slowedDecaySec: Float = DEFAULT_SLOWED_DECAY_SEC,
    val slowedWetDryMix: Float = DEFAULT_SLOWED_WET_DRY,
    // Stadium Reverb controls
    val stadiumRoomSize: Float = DEFAULT_STADIUM_ROOM_SIZE,
    val stadiumDecaySec: Float = DEFAULT_STADIUM_DECAY_SEC,
    val stadiumWetDryMix: Float = DEFAULT_STADIUM_WET_DRY,
    val stadiumIntensity: Float = DEFAULT_STADIUM_INTENSITY
) {
    fun normalized(): ReverbConfig = copy(
        intensity = safeClamp(intensity, 0f, 1f, ReverbPreset.HALL.defaultIntensity),
        roomSize = safeClamp(roomSize, 0.05f, 1f, ReverbPreset.HALL.defaultRoomSize),
        decayTimeSec = safeClamp(decayTimeSec, MIN_DECAY_SEC, MAX_DECAY_SEC, ReverbPreset.HALL.defaultDecaySec),
        wetDryMix = safeClamp(wetDryMix, 0f, 1f, ReverbPreset.HALL.defaultWetMix),
        slowedSpeed = safeClamp(slowedSpeed, MIN_SLOWED_SPEED, MAX_SLOWED_SPEED, DEFAULT_SLOWED_SPEED),
        slowedReverbIntensity = safeClamp(slowedReverbIntensity, 0f, 1f, DEFAULT_SLOWED_INTENSITY),
        slowedDecaySec = safeClamp(slowedDecaySec, MIN_DECAY_SEC, MAX_SLOWED_DECAY_SEC, DEFAULT_SLOWED_DECAY_SEC),
        slowedWetDryMix = safeClamp(slowedWetDryMix, 0f, 1f, DEFAULT_SLOWED_WET_DRY),
        stadiumRoomSize = safeClamp(stadiumRoomSize, 0.35f, 1f, DEFAULT_STADIUM_ROOM_SIZE),
        stadiumDecaySec = safeClamp(stadiumDecaySec, MIN_STADIUM_DECAY_SEC, MAX_STADIUM_DECAY_SEC, DEFAULT_STADIUM_DECAY_SEC),
        stadiumWetDryMix = safeClamp(stadiumWetDryMix, 0f, 1f, DEFAULT_STADIUM_WET_DRY),
        stadiumIntensity = safeClamp(stadiumIntensity, 0f, 1f, DEFAULT_STADIUM_INTENSITY)
    )

    /** Effective ExoPlayer playback speed (1.0f unless Slowed + Reverb mode is active and licensed). */
    fun effectivePlaybackSpeed(effectsLicensed: Boolean): Float =
        if (effectsLicensed && enabled && mode == ReverbMode.SLOWED_REVERB) {
            safeClamp(slowedSpeed, MIN_SLOWED_SPEED, MAX_SLOWED_SPEED, DEFAULT_SLOWED_SPEED)
        } else {
            1.0f
        }

    /** Effective ExoPlayer pitch factor matching [slowedPitchMode]. */
    fun effectivePlaybackPitch(effectsLicensed: Boolean): Float {
        val speed = effectivePlaybackSpeed(effectsLicensed)
        if (speed >= 0.999f) return 1.0f
        return when (slowedPitchMode) {
            SlowedPitchMode.NATURAL -> speed
            SlowedPitchMode.PRESERVE_PITCH -> 1.0f
        }
    }

    /** Effective active reverb intensity for the selected [ReverbMode]. */
    val activeIntensity: Float
        get() = when (mode) {
            ReverbMode.NORMAL_REVERB -> intensity
            ReverbMode.SLOWED_REVERB -> slowedReverbIntensity
            ReverbMode.STADIUM_REVERB -> stadiumIntensity
        }

    /** Effective active wet/dry mix for the selected [ReverbMode]. */
    val activeWetDryMix: Float
        get() = when (mode) {
            ReverbMode.NORMAL_REVERB -> wetDryMix
            ReverbMode.SLOWED_REVERB -> slowedWetDryMix
            ReverbMode.STADIUM_REVERB -> stadiumWetDryMix
        }

    /** Effective active decay time (seconds) for the selected [ReverbMode]. */
    val activeDecaySec: Float
        get() = when (mode) {
            ReverbMode.NORMAL_REVERB -> decayTimeSec
            ReverbMode.SLOWED_REVERB -> slowedDecaySec
            ReverbMode.STADIUM_REVERB -> stadiumDecaySec
        }

    /** Effective active room size (0.05..1.0) for the selected [ReverbMode]. */
    val activeRoomSize: Float
        get() = when (mode) {
            ReverbMode.NORMAL_REVERB -> roomSize
            ReverbMode.SLOWED_REVERB -> 0.78f
            ReverbMode.STADIUM_REVERB -> stadiumRoomSize
        }

    companion object {
        const val MIN_DECAY_SEC = 0.2f
        const val MAX_DECAY_SEC = 8.0f

        const val MIN_SLOWED_SPEED = 0.65f
        const val MAX_SLOWED_SPEED = 1.00f
        const val DEFAULT_SLOWED_SPEED = 0.85f
        const val DEFAULT_SLOWED_INTENSITY = 0.76f
        const val DEFAULT_SLOWED_DECAY_SEC = 4.6f
        const val MAX_SLOWED_DECAY_SEC = 9.0f
        const val DEFAULT_SLOWED_WET_DRY = 0.42f

        const val MIN_STADIUM_DECAY_SEC = 1.5f
        const val MAX_STADIUM_DECAY_SEC = 10.0f
        const val DEFAULT_STADIUM_ROOM_SIZE = 0.94f
        const val DEFAULT_STADIUM_DECAY_SEC = 6.2f
        const val DEFAULT_STADIUM_WET_DRY = 0.46f
        const val DEFAULT_STADIUM_INTENSITY = 0.82f

        fun fromPreset(preset: ReverbPreset, enabled: Boolean = true): ReverbConfig = ReverbConfig(
            enabled = enabled,
            mode = ReverbMode.NORMAL_REVERB,
            preset = preset,
            intensity = preset.defaultIntensity,
            roomSize = preset.defaultRoomSize,
            decayTimeSec = preset.defaultDecaySec,
            wetDryMix = preset.defaultWetMix
        )

        private fun safeClamp(value: Float, minVal: Float, maxVal: Float, fallback: Float): Float {
            if (!value.isFinite()) return fallback
            return value.coerceIn(minVal, maxVal)
        }
    }
}

/**
 * Immutable configuration snapshot for real-time Spatial Audio Pro DSP.
 */
data class SpatialConfig(
    val enabled: Boolean = false,
    val preset: SpatialPreset = SpatialPreset.HEADPHONES,
    val stereoWidening3D: Boolean = true,
    val virtualSurround: Boolean = true,
    val stereoWidth: Float = SpatialPreset.HEADPHONES.stereoWidth, // 0f..2f (0%-200%)
    val depth: Float = SpatialPreset.HEADPHONES.depth,             // 0f..1f
    val balance: Float = 0f,                                       // -1f (Left) .. 0f (Center) .. +1f (Right)
    val spatialIntensity: Float = SpatialPreset.HEADPHONES.spatialIntensity // 0f..1f
) {
    fun normalized(): SpatialConfig = copy(
        stereoWidth = if (stereoWidth.isFinite()) stereoWidth.coerceIn(MIN_WIDTH, MAX_WIDTH) else 1f,
        depth = if (depth.isFinite()) depth.coerceIn(0f, 1f) else 0.5f,
        balance = when {
            !balance.isFinite() || kotlin.math.abs(balance) < 0.02f -> 0f
            else -> balance.coerceIn(-1f, 1f)
        },
        spatialIntensity = if (spatialIntensity.isFinite()) spatialIntensity.coerceIn(0f, 1f) else 0.65f
    )

    companion object {
        const val MIN_WIDTH = 0f
        const val MAX_WIDTH = 2.0f

        fun fromPreset(preset: SpatialPreset, enabled: Boolean = true): SpatialConfig = SpatialConfig(
            enabled = enabled,
            preset = preset,
            stereoWidening3D = preset.stereoWidening3D,
            virtualSurround = preset.virtualSurround,
            stereoWidth = preset.stereoWidth,
            depth = preset.depth,
            balance = 0f,
            spatialIntensity = preset.spatialIntensity
        )
    }
}

/**
 * Independent Fade In & Fade Out settings used both as global defaults and per-track overrides.
 */
data class TrackFadeConfig(
    val fadeInEnabled: Boolean = false,
    val fadeInSeconds: Float = DEFAULT_FADE_IN_SECONDS,
    val fadeOutEnabled: Boolean = false,
    val fadeOutSeconds: Float = DEFAULT_FADE_OUT_SECONDS
) {
    fun normalized(): TrackFadeConfig = copy(
        fadeInSeconds = ((if (fadeInSeconds.isFinite()) fadeInSeconds else DEFAULT_FADE_IN_SECONDS)
            .coerceIn(MIN_FADE_SECONDS, MAX_FADE_SECONDS) * 2f).roundToInt() / 2f,
        fadeOutSeconds = ((if (fadeOutSeconds.isFinite()) fadeOutSeconds else DEFAULT_FADE_OUT_SECONDS)
            .coerceIn(MIN_FADE_SECONDS, MAX_FADE_SECONDS) * 2f).roundToInt() / 2f
    )

    val hasAnyFadeEnabled: Boolean
        get() = (fadeInEnabled && fadeInSeconds > 0f) || (fadeOutEnabled && fadeOutSeconds > 0f)

    companion object {
        const val MIN_FADE_SECONDS = 0f
        const val MAX_FADE_SECONDS = 10f
        const val DEFAULT_FADE_IN_SECONDS = 2.0f
        const val DEFAULT_FADE_OUT_SECONDS = 3.0f
    }
}

/**
 * Persistence bundle saved to DataStore without requiring a Room database migration.
 */
data class AudioEffectsPersistenceState(
    val reverb: ReverbConfig = ReverbConfig(),
    val spatial: SpatialConfig = SpatialConfig(),
    val globalFade: TrackFadeConfig = TrackFadeConfig(),
    val trackFadeOverrides: Map<Long, TrackFadeConfig> = emptyMap(),
    val premiumPreviewUnlocked: Boolean = false
)

/**
 * Live RMS and peak audio envelope values sampled directly from [NovaAudioEffectsProcessor].
 */
data class AudioLevelsSnapshot(
    val leftRms: Float = 0f,
    val rightRms: Float = 0f,
    val peak: Float = 0f,
    val isActive: Boolean = false
)

/**
 * Complete UI-facing state for the NOVA Audio Effects Studio.
 */
data class AudioEffectsState(
    val reverb: ReverbConfig = ReverbConfig(),
    val spatial: SpatialConfig = SpatialConfig(),
    val globalFade: TrackFadeConfig = TrackFadeConfig(),
    val trackFadeOverrides: Map<Long, TrackFadeConfig> = emptyMap(),
    val isPremiumUnlocked: Boolean = false,
    val hasActiveProcessor: Boolean = false
) {
    val activeEffectLabels: List<String>
        get() = buildList {
            if (reverb.enabled && isPremiumUnlocked) {
                add(
                    when (reverb.mode) {
                        ReverbMode.NORMAL_REVERB -> "${reverb.preset.label} Reverb"
                        ReverbMode.SLOWED_REVERB -> "Slowed ${(reverb.slowedSpeed * 100f).roundToInt()}% + Reverb"
                        ReverbMode.STADIUM_REVERB -> "Stadium Reverb"
                    }
                )
            }
            if (spatial.enabled && isPremiumUnlocked) add(
                if (spatial.virtualSurround) "3D ${spatial.preset.label}" else "Spatial ${(spatial.stereoWidth * 100f).roundToInt()}%"
            )
            if (globalFade.hasAnyFadeEnabled) {
                add("Fade")
            }
        }

    val activeEffectCount: Int
        get() {
            var count = 0
            if (reverb.enabled && isPremiumUnlocked) count++
            if (spatial.enabled && isPremiumUnlocked) count++
            if (globalFade.hasAnyFadeEnabled) count++
            return count
        }

    val isAnyDspActive: Boolean
        get() = (reverb.enabled || spatial.enabled) && isPremiumUnlocked
}
