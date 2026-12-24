package com.novamusic.player.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min

/**
 * Pure JVM-testable engine driving independent, smooth per-track **Fade In** and **Fade Out**
 * gain curves inside `MusicService` without touching system/manual volume controls or
 * conflicting with `TrackTransitionEngine` dual-deck crossfade, pause/resume, seek, or skips.
 */
object TrackFadeEngine {

    const val TICK_INTERVAL_MS: Long = 33L
    private const val MAX_FADE_FRACTION_OF_TRACK: Float = 0.40f
    private const val PREVIEW_MIN_MS: Long = 900L
    private const val PREVIEW_MAX_MS: Long = 3_000L

    /**
     * Smooth S-curve (raised cosine) mapping progress `0f..1f` to gain `0f..1f`
     * with zero abrupt jumps at start or end.
     */
    fun smoothCurve(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return (0.5f - 0.5f * cos(p * PI).toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Caps fade duration so short tracks never experience overlapping Fade In and Fade Out windows.
     */
    fun computeEffectiveFadeMs(
        enabled: Boolean,
        requestedSeconds: Float,
        trackDurationMs: Long
    ): Long {
        if (!enabled || requestedSeconds <= 0f) return 0L
        val requestedMs = (requestedSeconds.coerceIn(0f, TrackFadeConfig.MAX_FADE_SECONDS) * 1000f).toLong()
        if (trackDurationMs <= 0L) return requestedMs
        val capMs = (trackDurationMs * MAX_FADE_FRACTION_OF_TRACK).toLong().coerceAtLeast(0L)
        return min(requestedMs, capMs)
    }

    /**
     * Evaluates the instantaneous track fade gain multiplier (`0f..1f`) at [positionMs].
     *
     * Rules enforced:
     * - Returns `1f` immediately when [isCrossfadeActive] is true so dual-deck crossfade owns volume.
     * - Fade In runs only when [allowFadeInForCurrentStart] is true (fresh track start/auto/repeat/restart),
     *   never when resuming mid-track from pause.
     * - Fade Out runs only when approaching natural end (`remainingMs <= fadeOutMs`), never on manual skip.
     * - Seeking earlier out of the fade-out window restores `1f` seamlessly.
     */
    fun computeTrackFadeGain(
        config: TrackFadeConfig,
        positionMs: Long,
        durationMs: Long,
        allowFadeInForCurrentStart: Boolean,
        isCrossfadeActive: Boolean
    ): Float {
        if (isCrossfadeActive) return 1f
        val pos = positionMs.coerceAtLeast(0L)
        val fadeInMs = if (allowFadeInForCurrentStart) {
            computeEffectiveFadeMs(config.fadeInEnabled, config.fadeInSeconds, durationMs)
        } else 0L
        val fadeOutMs = computeEffectiveFadeMs(config.fadeOutEnabled, config.fadeOutSeconds, durationMs)

        var gain = 1f
        if (fadeInMs > 0L && pos < fadeInMs) {
            gain = min(gain, smoothCurve(pos.toFloat() / fadeInMs.toFloat()))
        }
        if (fadeOutMs > 0L && durationMs > 0L) {
            val remainingMs = (durationMs - pos).coerceAtLeast(0L)
            if (remainingMs < fadeOutMs) {
                gain = min(gain, smoothCurve(remainingMs.toFloat() / fadeOutMs.toFloat()))
            }
        }
        return gain.coerceIn(0f, 1f)
    }

    /**
     * Stateful non-destructive Fade Out → Fade In preview envelope so the user can audition
     * their fade curve on the currently playing track without skipping or modifying the queue.
     */
    class FadePreviewController {
        @Volatile
        private var isRunning: Boolean = false
        private var elapsedMs: Long = 0L
        private var outDurationMs: Long = 0L
        private var holdSilenceMs: Long = 180L
        private var inDurationMs: Long = 0L

        val active: Boolean
            get() = isRunning

        fun start(fadeOutSeconds: Float, fadeInSeconds: Float) {
            outDurationMs = ((fadeOutSeconds.coerceAtLeast(0.8f)) * 450f)
                .toLong()
                .coerceIn(PREVIEW_MIN_MS, PREVIEW_MAX_MS)
            inDurationMs = ((fadeInSeconds.coerceAtLeast(0.8f)) * 450f)
                .toLong()
                .coerceIn(PREVIEW_MIN_MS, PREVIEW_MAX_MS)
            elapsedMs = 0L
            isRunning = true
        }

        fun cancel() {
            isRunning = false
            elapsedMs = 0L
        }

        /**
         * Advances the preview by [deltaMs] and returns the smooth volume multiplier (`0f..1f`).
         * Automatically finishes cleanly at `1f`.
         */
        fun advance(deltaMs: Long): Float {
            if (!isRunning) return 1f
            elapsedMs += deltaMs.coerceIn(0L, 120L)
            val totalOut = outDurationMs
            val totalHold = totalOut + holdSilenceMs
            val totalAll = totalHold + inDurationMs

            return when {
                elapsedMs < totalOut -> {
                    val p = 1f - (elapsedMs.toFloat() / totalOut.toFloat()).coerceIn(0f, 1f)
                    smoothCurve(p)
                }
                elapsedMs < totalHold -> 0f
                elapsedMs < totalAll -> {
                    val p = ((elapsedMs - totalHold).toFloat() / inDurationMs.toFloat()).coerceIn(0f, 1f)
                    smoothCurve(p)
                }
                else -> {
                    isRunning = false
                    1f
                }
            }
        }
    }
}
