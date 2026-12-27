package com.novamusic.player.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Pair of acoustic gain multipliers applied to the outgoing and incoming tracks
 * simultaneously during an overlapping equal-power crossfade.
 */
data class CrossfadeGains(
    val outgoing: Float,
    val incoming: Float
)

/**
 * Preset durations for Smart Crossfade inside Studio Pro settings.
 */
enum class CrossfadePreset(
    val label: String,
    val seconds: Int,
    val description: String
) {
    SHORT(label = "Short", seconds = 3, description = "Crisp, energetic mix"),
    BALANCED(label = "Balanced", seconds = 5, description = "Natural everyday blend"),
    SMOOTH(label = "Smooth", seconds = 8, description = "Flowing ambient overlap"),
    LONG(label = "Long", seconds = 12, description = "Extended DJ-style blend");

    companion object {
        fun fromSeconds(seconds: Int): CrossfadePreset? =
            entries.firstOrNull { it.seconds == seconds }
    }
}

/**
 * Explicit volume automation ownership guaranteeing Smart Crossfade,
 * Per-Track Fade In/Out, and previews never fight over player volume.
 */
enum class VolumeTransitionOwner {
    MANUAL,
    TRACK_FADE,
    SMART_CROSSFADE,
    FADE_PREVIEW
}

/**
 * Pure, JVM-testable math and state policy engine for smooth track-to-track
 * equal-power Smart Crossfade transitions.
 */
object TrackTransitionEngine {

    const val MIN_CROSSFADE_SECONDS: Int = 1
    const val MAX_CROSSFADE_SECONDS: Int = 12
    const val DEFAULT_CROSSFADE_SECONDS: Int = 5

    /** Preset crossfade durations (seconds) matching Short, Balanced, Smooth, Long. */
    val SUPPORTED_CROSSFADE_SECONDS: List<Int> = listOf(3, 5, 8, 12)

    const val MIN_TRACK_DURATION_FOR_CROSSFADE_MS: Long = 4_000L
    const val MIN_EFFECTIVE_CROSSFADE_MS: Long = 600L
    const val MAX_TRACK_FRACTION: Double = 0.35
    const val PREBUFFER_LEAD_MS: Long = 1_800L
    const val REMOTE_PREBUFFER_LEAD_MS: Long = 6_000L
    const val TICK_INTERVAL_MS: Long = 33L
    const val PREVIEW_MAX_CROSSFADE_MS: Long = 4_000L

    /** Clamps any requested crossfade duration cleanly to the supported 1–12 second range. */
    fun clampCrossfadeSeconds(rawSeconds: Int): Int {
        if (rawSeconds <= 0) return DEFAULT_CROSSFADE_SECONDS
        return rawSeconds.coerceIn(MIN_CROSSFADE_SECONDS, MAX_CROSSFADE_SECONDS)
    }

    /** Snaps any integer crossfade setting cleanly to the nearest preset duration (3, 5, 8, 12s). */
    fun snapCrossfadeSeconds(rawSeconds: Int): Int {
        if (rawSeconds <= 0) return DEFAULT_CROSSFADE_SECONDS
        return SUPPORTED_CROSSFADE_SECONDS.minByOrNull { abs(it - rawSeconds) }
            ?: DEFAULT_CROSSFADE_SECONDS
    }

    /**
     * Resolves single authoritative owner for ExoPlayer volume automation.
     */
    fun resolveTransitionOwner(
        isCrossfadeActive: Boolean,
        isFadePreviewActive: Boolean,
        hasActiveTrackFade: Boolean
    ): VolumeTransitionOwner = when {
        isCrossfadeActive -> VolumeTransitionOwner.SMART_CROSSFADE
        isFadePreviewActive -> VolumeTransitionOwner.FADE_PREVIEW
        hasActiveTrackFade -> VolumeTransitionOwner.TRACK_FADE
        else -> VolumeTransitionOwner.MANUAL
    }

    /**
     * Prevents unwanted crossfades when transitioning from a track back into the same track
     * (e.g., Repeat One or duplicate adjacent media ID) unless explicitly allowed.
     */
    fun shouldSkipCrossfadeForSameTrack(
        outgoingMediaId: String?,
        incomingMediaId: String?,
        allowSameTrackCrossfade: Boolean = false
    ): Boolean {
        if (allowSameTrackCrossfade) return false
        if (outgoingMediaId.isNullOrBlank() || incomingMediaId.isNullOrBlank()) return false
        return outgoingMediaId == incomingMediaId
    }

    /**
     * Computes a safe effective overlap duration for an automatic transition between
     * [currentDurationMs] and [nextDurationMs], scaling down for short tracks and
     * skipping ultra-short clips so track bodies remain intact.
     *
     * Returns `0L` when crossfade should be skipped.
     */
    fun computeEffectiveCrossfadeMs(
        enabled: Boolean,
        requestedSeconds: Int,
        currentDurationMs: Long,
        nextDurationMs: Long
    ): Long {
        if (!enabled || requestedSeconds <= 0) return 0L
        if (currentDurationMs < MIN_TRACK_DURATION_FOR_CROSSFADE_MS) return 0L

        val requestedMs = requestedSeconds.coerceIn(MIN_CROSSFADE_SECONDS, MAX_CROSSFADE_SECONDS) * 1000L
        val currentCapMs = (currentDurationMs.toDouble() * MAX_TRACK_FRACTION).toLong()
        var effectiveMs = min(requestedMs, currentCapMs)

        if (nextDurationMs > 0L) {
            if (nextDurationMs < MIN_TRACK_DURATION_FOR_CROSSFADE_MS) return 0L
            val nextCapMs = (nextDurationMs.toDouble() * MAX_TRACK_FRACTION).toLong()
            effectiveMs = min(effectiveMs, nextCapMs)
        }

        return if (effectiveMs >= MIN_EFFECTIVE_CROSSFADE_MS) effectiveMs else 0L
    }

    /**
     * Computes safe overlap duration for a **manual Next** press or live preview,
     * clamping against remaining outgoing playback time so the blend finishes smoothly
     * without hanging past EOF.
     */
    fun computeEffectiveManualCrossfadeMs(
        enabled: Boolean,
        requestedSeconds: Int,
        currentDurationMs: Long,
        nextDurationMs: Long,
        remainingMs: Long,
        maxCapMs: Long = Long.MAX_VALUE
    ): Long {
        val baseMs = computeEffectiveCrossfadeMs(
            enabled = enabled,
            requestedSeconds = requestedSeconds,
            currentDurationMs = currentDurationMs,
            nextDurationMs = nextDurationMs
        )
        if (baseMs <= 0L) return 0L
        val boundedRemaining = if (remainingMs > 0L) remainingMs else baseMs
        val effectiveMs = min(min(baseMs, boundedRemaining), maxCapMs)
        return if (effectiveMs >= MIN_EFFECTIVE_CROSSFADE_MS) effectiveMs else 0L
    }

    /**
     * Equal-power crossfade gain curve (`cos` / `sin` quarter-wave).
     *
     * Unlike a linear fade (`1-t` / `t`) which dips by ~3 dB in the center, equal-power
     * keeps perceived loudness steady throughout the entire transition (`out² + in² ≈ 1`).
     */
    fun computeEqualPowerGains(progress: Float, masterVolume: Float = 1.0f): CrossfadeGains {
        val p = progress.coerceIn(0f, 1f)
        val master = masterVolume.coerceIn(0f, 1f)
        val angle = p.toDouble() * (PI / 2.0)
        val outGain = (cos(angle) * master).toFloat().coerceIn(0f, 1f)
        val inGain = (sin(angle) * master).toFloat().coerceIn(0f, 1f)
        return CrossfadeGains(outgoing = outGain, incoming = inGain)
    }

    /**
     * Determines whether an upcoming automatic track transition should pre-buffer right now.
     */
    fun shouldPreBufferNext(
        enabled: Boolean,
        effectiveCrossfadeMs: Long,
        remainingMs: Long,
        hasNextTrack: Boolean,
        isRepeatOne: Boolean,
        stopAfterCurrentTrack: Boolean,
        isPlaying: Boolean,
        isAlreadyPreparingOrActive: Boolean,
        isSameTrack: Boolean = false,
        prebufferLeadMs: Long = PREBUFFER_LEAD_MS
    ): Boolean {
        if (!enabled || effectiveCrossfadeMs <= 0L) return false
        if (!hasNextTrack || isRepeatOne || stopAfterCurrentTrack || isSameTrack) return false
        if (!isPlaying || isAlreadyPreparingOrActive) return false
        val safeLeadMs = prebufferLeadMs.coerceAtLeast(0L)
        return remainingMs in 1L..(effectiveCrossfadeMs + safeLeadMs)
    }

    /**
     * Determines whether an active automatic overlap should begin at the current playback position.
     */
    fun shouldStartCrossfade(
        enabled: Boolean,
        effectiveCrossfadeMs: Long,
        remainingMs: Long,
        hasNextTrack: Boolean,
        isRepeatOne: Boolean,
        stopAfterCurrentTrack: Boolean,
        isPlaying: Boolean,
        isTransitionActive: Boolean,
        isSameTrack: Boolean = false
    ): Boolean {
        if (!enabled || effectiveCrossfadeMs <= 0L) return false
        if (!hasNextTrack || isRepeatOne || stopAfterCurrentTrack || isSameTrack) return false
        if (!isPlaying || isTransitionActive) return false
        return remainingMs in 1L..effectiveCrossfadeMs
    }

    /**
     * Determines whether pressing Next manually should initiate an overlapping dual-deck crossfade
     * instead of an instant jump.
     */
    fun shouldApplyManualNextCrossfade(
        enabled: Boolean,
        requestedSeconds: Int,
        hasNextPlayableTrack: Boolean,
        isRepeatOne: Boolean,
        stopAfterCurrentTrack: Boolean,
        isPlaying: Boolean,
        isRemoteStream: Boolean,
        isSameTrack: Boolean,
        effectiveCrossfadeMs: Long
    ): Boolean {
        if (!enabled || requestedSeconds <= 0 || effectiveCrossfadeMs < MIN_EFFECTIVE_CROSSFADE_MS) return false
        if (!hasNextPlayableTrack || isRepeatOne || stopAfterCurrentTrack) return false
        if (!isPlaying || isRemoteStream || isSameTrack) return false
        return true
    }

    /**
     * Lightweight, clock-driven state tracker for an in-progress crossfade transition.
     * Respects pause/resume cleanly without drift and tags manual triggers + generation IDs
     * so rapid track switching never collides.
     */
    class ActiveTransitionTracker(
        val effectiveDurationMs: Long,
        val outgoingMediaId: String,
        val incomingMediaId: String,
        val incomingQueueIndex: Int,
        val isManualTrigger: Boolean = false,
        val triggerId: Long = 0L
    ) {
        var elapsedMs: Long = 0L
            private set
        var isPaused: Boolean = false
            private set
        var isCancelled: Boolean = false
            private set
        var isCompleted: Boolean = false
            private set

        val progress: Float
            get() = if (effectiveDurationMs <= 0L) 1f
            else (elapsedMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)

        fun advance(deltaMs: Long): Float {
            if (isPaused || isCancelled || isCompleted) return progress
            elapsedMs = (elapsedMs + deltaMs.coerceAtLeast(0L)).coerceAtMost(effectiveDurationMs)
            if (elapsedMs >= effectiveDurationMs) {
                isCompleted = true
            }
            return progress
        }

        fun pause() {
            if (!isCancelled && !isCompleted) {
                isPaused = true
            }
        }

        fun resume() {
            if (!isCancelled && !isCompleted) {
                isPaused = false
            }
        }

        fun cancel() {
            isCancelled = true
        }
    }
}
