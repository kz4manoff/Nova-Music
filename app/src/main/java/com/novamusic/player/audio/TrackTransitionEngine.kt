package com.novamusic.player.audio

import kotlin.math.PI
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
 * Pure, JVM-testable math and state policy engine for smooth track-to-track
 * equal-power crossfade transitions.
 */
object TrackTransitionEngine {

    /** User-selectable crossfade durations (seconds) exposed in Settings > Playback. */
    val SUPPORTED_CROSSFADE_SECONDS: List<Int> = listOf(2, 4, 6, 8, 10)

    const val DEFAULT_CROSSFADE_SECONDS: Int = 4
    const val MIN_TRACK_DURATION_FOR_CROSSFADE_MS: Long = 4_000L
    const val MIN_EFFECTIVE_CROSSFADE_MS: Long = 600L
    const val MAX_TRACK_FRACTION: Double = 0.35
    const val PREBUFFER_LEAD_MS: Long = 1_600L
    const val TICK_INTERVAL_MS: Long = 33L

    /** Snaps any legacy integer crossfade setting cleanly to the nearest supported duration. */
    fun snapCrossfadeSeconds(rawSeconds: Int): Int {
        if (rawSeconds <= 0) return DEFAULT_CROSSFADE_SECONDS
        return SUPPORTED_CROSSFADE_SECONDS.minByOrNull { kotlin.math.abs(it - rawSeconds) }
            ?: DEFAULT_CROSSFADE_SECONDS
    }

    /**
     * Computes a safe effective overlap duration for the transition between [currentDurationMs]
     * and [nextDurationMs], preventing cuts or overlapping past a short track's body.
     *
     * Returns `0L` when crossfade should be skipped (disabled, zero duration, or ultra-short track).
     */
    fun computeEffectiveCrossfadeMs(
        enabled: Boolean,
        requestedSeconds: Int,
        currentDurationMs: Long,
        nextDurationMs: Long
    ): Long {
        if (!enabled || requestedSeconds <= 0) return 0L
        if (currentDurationMs < MIN_TRACK_DURATION_FOR_CROSSFADE_MS) return 0L

        val requestedMs = requestedSeconds.coerceIn(1, 10) * 1000L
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
     * Determines whether an upcoming track transition should pre-buffer right now.
     */
    fun shouldPreBufferNext(
        enabled: Boolean,
        effectiveCrossfadeMs: Long,
        remainingMs: Long,
        hasNextTrack: Boolean,
        isRepeatOne: Boolean,
        stopAfterCurrentTrack: Boolean,
        isPlaying: Boolean,
        isAlreadyPreparingOrActive: Boolean
    ): Boolean {
        if (!enabled || effectiveCrossfadeMs <= 0L) return false
        if (!hasNextTrack || isRepeatOne || stopAfterCurrentTrack) return false
        if (!isPlaying || isAlreadyPreparingOrActive) return false
        return remainingMs in 1L..(effectiveCrossfadeMs + PREBUFFER_LEAD_MS)
    }

    /**
     * Determines whether an active overlap should begin at the current playback position.
     */
    fun shouldStartCrossfade(
        enabled: Boolean,
        effectiveCrossfadeMs: Long,
        remainingMs: Long,
        hasNextTrack: Boolean,
        isRepeatOne: Boolean,
        stopAfterCurrentTrack: Boolean,
        isPlaying: Boolean,
        isTransitionActive: Boolean
    ): Boolean {
        if (!enabled || effectiveCrossfadeMs <= 0L) return false
        if (!hasNextTrack || isRepeatOne || stopAfterCurrentTrack) return false
        if (!isPlaying || isTransitionActive) return false
        return remainingMs in 1L..effectiveCrossfadeMs
    }

    /**
     * Lightweight, clock-driven state tracker for an in-progress crossfade transition.
     * Respects pause/resume cleanly without drift.
     */
    class ActiveTransitionTracker(
        val effectiveDurationMs: Long,
        val outgoingMediaId: String,
        val incomingMediaId: String,
        val incomingQueueIndex: Int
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
