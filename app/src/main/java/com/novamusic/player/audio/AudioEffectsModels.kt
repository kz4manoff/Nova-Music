package com.novamusic.player.audio

import kotlin.math.roundToInt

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
        defaultWetMix = 0.36f,
        defaultDamping = 0.42f,
        defaultIntensity = 0.68f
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
        defaultRoomSize = 0.90f,
        defaultDecaySec = 5.4f,
        defaultWetMix = 0.46f,
        defaultDamping = 0.32f,
        defaultIntensity = 0.80f
    ),
    PLATE(
        label = "Plate",
        description = "Classic shimmering studio plate density",
        defaultRoomSize = 0.58f,
        defaultDecaySec = 1.9f,
        defaultWetMix = 0.32f,
        defaultDamping = 0.24f,
        defaultIntensity = 0.65f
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
        spatialIntensity = 0.68f
    ),
    SURROUND(
        label = "Surround",
        description = "Immersive 3D ambient surround field",
        stereoWidening3D = true,
        virtualSurround = true,
        stereoWidth = 1.62f,
        depth = 0.68f,
        spatialIntensity = 0.80f
    ),
    HEADPHONES(
        label = "Headphones",
        description = "Natural out-of-head binaural headphone stage",
        stereoWidening3D = true,
        virtualSurround = true,
        stereoWidth = 1.32f,
        depth = 0.54f,
        spatialIntensity = 0.62f
    ),
    CUSTOM(
        label = "Custom",
        description = "Your fine-tuned spatial field settings",
        stereoWidening3D = true,
        virtualSurround = false,
        stereoWidth = 1.35f,
        depth = 0.40f,
        spatialIntensity = 0.60f
    );

    companion object {
        fun fromStorageKey(key: String?): SpatialPreset =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: HEADPHONES
    }
}

/**
 * Immutable configuration snapshot consumed lock-free by [NovaAudioEffectsProcessor].
 */
data class ReverbConfig(
    val enabled: Boolean = false,
    val preset: ReverbPreset = ReverbPreset.HALL,
    val intensity: Float = ReverbPreset.HALL.defaultIntensity, // 0f..1f (0-100%)
    val roomSize: Float = ReverbPreset.HALL.defaultRoomSize,   // 0f..1f
    val decayTimeSec: Float = ReverbPreset.HALL.defaultDecaySec, // 0.2f..8.0f
    val wetDryMix: Float = ReverbPreset.HALL.defaultWetMix     // 0f..1f (0% dry .. 100% wet)
) {
    fun normalized(): ReverbConfig = copy(
        intensity = intensity.coerceIn(0f, 1f),
        roomSize = roomSize.coerceIn(0.05f, 1f),
        decayTimeSec = decayTimeSec.coerceIn(MIN_DECAY_SEC, MAX_DECAY_SEC),
        wetDryMix = wetDryMix.coerceIn(0f, 1f)
    )

    companion object {
        const val MIN_DECAY_SEC = 0.2f
        const val MAX_DECAY_SEC = 8.0f

        fun fromPreset(preset: ReverbPreset, enabled: Boolean = true): ReverbConfig = ReverbConfig(
            enabled = enabled,
            preset = preset,
            intensity = preset.defaultIntensity,
            roomSize = preset.defaultRoomSize,
            decayTimeSec = preset.defaultDecaySec,
            wetDryMix = preset.defaultWetMix
        )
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
        stereoWidth = stereoWidth.coerceIn(MIN_WIDTH, MAX_WIDTH),
        depth = depth.coerceIn(0f, 1f),
        balance = if (kotlin.math.abs(balance) < 0.02f) 0f else balance.coerceIn(-1f, 1f),
        spatialIntensity = spatialIntensity.coerceIn(0f, 1f)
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
        fadeInSeconds = ((fadeInSeconds.coerceIn(MIN_FADE_SECONDS, MAX_FADE_SECONDS)) * 2f).roundToInt() / 2f,
        fadeOutSeconds = ((fadeOutSeconds.coerceIn(MIN_FADE_SECONDS, MAX_FADE_SECONDS)) * 2f).roundToInt() / 2f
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
            if (reverb.enabled && isPremiumUnlocked) add("${reverb.preset.label} Reverb")
            if (spatial.enabled && isPremiumUnlocked) add(
                if (spatial.virtualSurround) "Surround ${spatial.preset.label}" else "Spatial ${(spatial.stereoWidth * 100f).roundToInt()}%"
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
