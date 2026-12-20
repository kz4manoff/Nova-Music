package com.novamusic.player.audio

import com.novamusic.player.data.model.SmartSilenceScope
import com.novamusic.player.data.model.SmartSilenceSensitivity
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Immutable configuration snapshot consumed by [SmartSilenceDetector] and
 * [SmartSilenceAudioProcessor]. Safe to swap atomically between threads.
 */
data class SmartSilenceConfig(
    val enabled: Boolean = false,
    val sensitivity: SmartSilenceSensitivity = SmartSilenceSensitivity.MEDIUM,
    val minSilenceDurationMs: Int = DEFAULT_MIN_SILENCE_MS,
    val scope: SmartSilenceScope = SmartSilenceScope.ALL_TRACKS
) {
    val clampedMinSilenceMs: Int
        get() = minSilenceDurationMs.coerceIn(MIN_ALLOWED_SILENCE_MS, MAX_ALLOWED_SILENCE_MS)

    companion object {
        const val MIN_ALLOWED_SILENCE_MS = 1000
        const val MAX_ALLOWED_SILENCE_MS = 5000
        const val DEFAULT_MIN_SILENCE_MS = 2000
    }
}

/**
 * Telemetry snapshot for a single 20 ms analysis window.
 */
data class SilenceFrameMetrics(
    val rmsDb: Float,
    val peakDb: Float,
    val effectiveEnterRmsDb: Float,
    val effectiveExitRmsDb: Float,
    val isSilent: Boolean
)

/**
 * Conservative streaming silence analyzer designed specifically for music.
 *
 * Unlike naive fixed-threshold sample droppers, this detector:
 * 1. Evaluates 20 ms windows using both RMS energy (dBFS) and peak amplitude (dBFS).
 * 2. Tracks an adaptive quiet-floor and dynamic program level so genuinely quiet
 *    acoustic, classical, or vocal tracks lower their effective threshold instead of
 *    having soft passages stripped out.
 * 3. Uses hysteresis (separate enter vs. exit thresholds) to preserve reverb tails,
 *    breaths, and decaying notes.
 * 4. Separately handles leading silence (start of track), middle long silence
 *    (only after exceeding [SmartSilenceConfig.clampedMinSilenceMs]), and trailing
 *    silence (end of track).
 * 5. Preserves configurable tail padding and circular pre-roll safety margins, joined
 *    with a short raised-cosine micro-fade to eliminate clicks and pops.
 * 6. Uses fixed-size primitive buffers allocated once per stream format — zero
 *    whole-file reads and zero per-frame allocations in steady state.
 */
class SmartSilenceDetector(
    private val sampleRateHz: Int,
    private val channelCount: Int,
    initialConfig: SmartSilenceConfig = SmartSilenceConfig()
) {
    enum class State {
        /** Beginning of stream before any musical signal has been heard. */
        LEADING_CHECK,
        /** Normal audio playback passing through untouched. */
        PROGRAM_AUDIO,
        /** Below enter-threshold, accumulating silence inside the tail padding window. */
        CONFIRMING_SILENCE,
        /** Confirmed silence: tail pad emitted, dropping dead air while keeping pre-roll. */
        SKIPPING_SILENCE
    }

    private val safeSampleRate = sampleRateHz.coerceAtLeast(8_000)
    private val safeChannels = channelCount.coerceAtLeast(1)

    /** Fixed 20 ms frame window keeps CPU and memory footprint tiny. */
    val windowFrames: Int = ((safeSampleRate * ANALYSIS_WINDOW_MS) / 1000).coerceAtLeast(64)
    private val windowSampleCount: Int = windowFrames * safeChannels

    private val windowBuffer = FloatArray(windowSampleCount)
    private var windowSamplesFilled: Int = 0

    // Pre-allocated ring buffer for pre-roll safety margin (sized for worst-case LOW sensitivity).
    private val maxPreRollFrames: Int =
        ((safeSampleRate * MAX_PRE_ROLL_MS) / 1000).coerceAtLeast(windowFrames)
    private val preRollRing = FloatArray(maxPreRollFrames * safeChannels)
    private var preRollWriteFrame: Int = 0
    private var preRollFilledFrames: Int = 0

    // Pre-allocated micro-fade duration (~16 ms) to eliminate clicks on silence skip resume.
    private val microFadeFrames: Int = ((safeSampleRate * MICRO_FADE_MS) / 1000).coerceAtLeast(32)
    private var pendingFadeInRemainingFrames: Int = 0

    @Volatile
    private var config: SmartSilenceConfig = initialConfig

    var state: State = State.LEADING_CHECK
        private set

    var skippedFrames: Long = 0L
        private set

    var detectedSkipSegments: Int = 0
        private set

    private var hasHeardProgramAudio: Boolean = false
    private var silenceAccumulatorFrames: Long = 0L
    private var tailPaddingEmittedFrames: Long = 0L
    private var currentSkipSectionDroppedFrames: Long = 0L

    // Adaptive level estimators (conservative defaults for music).
    private var runningProgramRmsDb: Float = -18f
    private var adaptiveFloorRmsDb: Float = -72f
    private var programWindowsSeen: Long = 0L

    // Reusable scratch buffer for emitted frames to avoid allocation during normal playback.
    private var outputScratch = FloatArray(windowSampleCount * 4)

    fun getConfig(): SmartSilenceConfig = config

    fun updateConfig(newConfig: SmartSilenceConfig) {
        val wasEnabled = config.enabled
        config = newConfig
        if (wasEnabled && !newConfig.enabled) {
            resetTransientState()
        }
    }

    /**
     * Resets stream-local state on seek, flush, or track transition without zeroing
     * cumulative [skippedFrames] (matching Media3 AudioSink position accounting).
     */
    fun resetTransientState() {
        windowSamplesFilled = 0
        preRollWriteFrame = 0
        preRollFilledFrames = 0
        pendingFadeInRemainingFrames = 0
        hasHeardProgramAudio = false
        silenceAccumulatorFrames = 0L
        tailPaddingEmittedFrames = 0L
        currentSkipSectionDroppedFrames = 0L
        state = State.LEADING_CHECK
        runningProgramRmsDb = -18f
        adaptiveFloorRmsDb = -72f
        programWindowsSeen = 0L
    }

    /** Full reset including cumulative skipped frame counters (called on AudioSink reset). */
    fun resetAll() {
        resetTransientState()
        skippedFrames = 0L
        detectedSkipSegments = 0
    }

    val skippedDurationMs: Long
        get() = (skippedFrames * 1000L) / safeSampleRate.toLong()

    /**
     * Processes an interleaved normalized PCM float array (`[-1f, 1f]`) and emits
     * kept samples through [emit] as `(buffer, offset, sampleCount)`.
     */
    fun processSamples(
        samples: FloatArray,
        offset: Int,
        sampleCount: Int,
        emit: (FloatArray, Int, Int) -> Unit
    ) {
        if (sampleCount <= 0) return
        val activeConfig = config
        if (!activeConfig.enabled) {
            if (windowSamplesFilled > 0) {
                emit(windowBuffer, 0, windowSamplesFilled)
                windowSamplesFilled = 0
            }
            emit(samples, offset, sampleCount)
            return
        }

        var cursor = offset
        val end = offset + sampleCount
        while (cursor < end) {
            val needed = windowSampleCount - windowSamplesFilled
            val toCopy = min(needed, end - cursor)
            System.arraycopy(samples, cursor, windowBuffer, windowSamplesFilled, toCopy)
            windowSamplesFilled += toCopy
            cursor += toCopy

            if (windowSamplesFilled == windowSampleCount) {
                analyzeAndHandleWindow(activeConfig, windowBuffer, windowFrames, emit)
                windowSamplesFilled = 0
            }
        }
    }

    /**
     * Flushes residual buffered audio at end of stream:
     * - If in [State.SKIPPING_SILENCE], trailing dead air is safely discarded (tail pad
     *   was already emitted when entering skip mode, preserving reverb decay!).
     * - Otherwise any remaining samples in the window / pre-roll buffer are emitted cleanly.
     */
    fun flushEndOfStream(emit: (FloatArray, Int, Int) -> Unit) {
        val activeConfig = config
        if (!activeConfig.enabled) {
            if (windowSamplesFilled > 0) {
                emit(windowBuffer, 0, windowSamplesFilled)
                windowSamplesFilled = 0
            }
            return
        }

        if (windowSamplesFilled > 0) {
            val partialFrames = windowSamplesFilled / safeChannels
            if (partialFrames > 0) {
                if (state == State.SKIPPING_SILENCE) {
                    val metrics = measureWindow(windowBuffer, partialFrames, activeConfig)
                    if (!metrics.isSilent) {
                        emitPreRoll(emit)
                        applyFadeInAndEmit(windowBuffer, partialFrames, emit)
                    } else {
                        skippedFrames += partialFrames.toLong()
                    }
                } else {
                    emit(windowBuffer, 0, partialFrames * safeChannels)
                }
            }
            windowSamplesFilled = 0
        }

        if (state == State.LEADING_CHECK && !hasHeardProgramAudio) {
            // Entire file was silence; drop buffered silent pre-roll frames cleanly.
            skippedFrames += preRollFilledFrames.toLong()
            preRollWriteFrame = 0
            preRollFilledFrames = 0
        } else if (state == State.SKIPPING_SILENCE) {
            // Intentional trailing dead-air trim: drop buffered silent pre-roll frames.
            skippedFrames += preRollFilledFrames.toLong()
            preRollWriteFrame = 0
            preRollFilledFrames = 0
        }
    }

    internal fun measureWindow(
        buffer: FloatArray,
        frameCount: Int,
        activeConfig: SmartSilenceConfig
    ): SilenceFrameMetrics {
        val totalSamples = frameCount * safeChannels
        var sumSq = 0.0
        var peak = 0f
        for (i in 0 until totalSamples) {
            val s = buffer[i]
            val a = abs(s)
            if (a > peak) peak = a
            sumSq += (s * s).toDouble()
        }
        val rms = if (totalSamples > 0) sqrt(sumSq / totalSamples).toFloat() else 0f
        val rmsDb = linearToDb(rms)
        val peakDb = linearToDb(peak)

        val sens = activeConfig.sensitivity
        // Conservative dynamic adjustment: if the track's running program level is unusually quiet
        // (e.g., solo piano or soft ambient track), shift the silence threshold lower so soft music
        // is never mistakenly removed.
        val quietTrackOffsetDb = if (programWindowsSeen >= 25L && runningProgramRmsDb < -24f) {
            ((runningProgramRmsDb + 24f) * 0.45f).coerceIn(-12f, 0f)
        } else {
            0f
        }

        // Also respect adaptive noise floor so we never cut above steady soft musical beds.
        val effectiveEnterRms = min(
            sens.enterRmsDb + quietTrackOffsetDb,
            adaptiveFloorRmsDb + 18f
        ).coerceIn(-76f, -36f)
        val effectiveExitRms = (effectiveEnterRms + HYSTERESIS_DB).coerceAtMost(-30f)
        val effectiveEnterPeak = (sens.enterPeakDb + quietTrackOffsetDb).coerceIn(-68f, -26f)

        val isSilent = when (state) {
            State.PROGRAM_AUDIO ->
                rmsDb < effectiveEnterRms && peakDb < effectiveEnterPeak
            State.LEADING_CHECK ->
                rmsDb < effectiveEnterRms && peakDb < effectiveEnterPeak
            State.CONFIRMING_SILENCE, State.SKIPPING_SILENCE ->
                rmsDb < effectiveExitRms && peakDb < (effectiveEnterPeak + HYSTERESIS_DB)
        }

        return SilenceFrameMetrics(
            rmsDb = rmsDb,
            peakDb = peakDb,
            effectiveEnterRmsDb = effectiveEnterRms,
            effectiveExitRmsDb = effectiveExitRms,
            isSilent = isSilent
        )
    }

    private fun analyzeAndHandleWindow(
        activeConfig: SmartSilenceConfig,
        buffer: FloatArray,
        frameCount: Int,
        emit: (FloatArray, Int, Int) -> Unit
    ) {
        val metrics = measureWindow(buffer, frameCount, activeConfig)
        val sens = activeConfig.sensitivity
        val preRollTargetFrames = ((safeSampleRate * sens.preRollSafetyMs) / 1000)
            .coerceIn(windowFrames, maxPreRollFrames)
        val tailPadTargetFrames = ((safeSampleRate * sens.tailPaddingMs) / 1000)
            .coerceAtLeast(windowFrames)
        val minSilenceFrames = ((safeSampleRate * activeConfig.clampedMinSilenceMs.toLong()) / 1000L)
            .coerceAtLeast(tailPadTargetFrames.toLong() + preRollTargetFrames.toLong())

        when (state) {
            State.LEADING_CHECK -> {
                if (metrics.isSilent) {
                    val dropped = pushPreRoll(buffer, frameCount, preRollTargetFrames)
                    skippedFrames += dropped.toLong()
                    currentSkipSectionDroppedFrames += dropped.toLong()
                    silenceAccumulatorFrames += frameCount.toLong()
                } else {
                    hasHeardProgramAudio = true
                    updateProgramStats(metrics.rmsDb)
                    val trimmedLeading = currentSkipSectionDroppedFrames > 0L
                    if (trimmedLeading) {
                        detectedSkipSegments++
                    }
                    // Emit preserved pre-roll safety margin so the first transient is never clipped.
                    pendingFadeInRemainingFrames = if (trimmedLeading) microFadeFrames else 0
                    if (trimmedLeading) {
                        emitPreRollWithFadeIn(emit)
                    } else {
                        emitPreRoll(emit)
                    }
                    applyFadeInAndEmit(buffer, frameCount, emit)
                    silenceAccumulatorFrames = 0L
                    tailPaddingEmittedFrames = 0L
                    currentSkipSectionDroppedFrames = 0L
                    state = State.PROGRAM_AUDIO
                }
            }

            State.PROGRAM_AUDIO -> {
                if (metrics.isSilent) {
                    state = State.CONFIRMING_SILENCE
                    silenceAccumulatorFrames = frameCount.toLong()
                    tailPaddingEmittedFrames = frameCount.toLong()
                    currentSkipSectionDroppedFrames = 0L
                    // Emit audio untouched during confirmation so short pauses & soft notes play cleanly.
                    emit(buffer, 0, frameCount * safeChannels)
                    updateFloorStats(metrics.rmsDb)
                } else {
                    updateProgramStats(metrics.rmsDb)
                    applyFadeInAndEmit(buffer, frameCount, emit)
                }
            }

            State.CONFIRMING_SILENCE -> {
                if (!metrics.isSilent) {
                    // Intentional musical pause shorter than minimum duration — zero audio lost or reordered!
                    updateProgramStats(metrics.rmsDb)
                    silenceAccumulatorFrames = 0L
                    tailPaddingEmittedFrames = 0L
                    state = State.PROGRAM_AUDIO
                    emit(buffer, 0, frameCount * safeChannels)
                } else {
                    updateFloorStats(metrics.rmsDb)
                    silenceAccumulatorFrames += frameCount.toLong()
                    if (silenceAccumulatorFrames >= minSilenceFrames &&
                        tailPaddingEmittedFrames >= tailPadTargetFrames.toLong()
                    ) {
                        // Confirmed long silence! Enter skipping mode and begin pre-roll ring for clean resume.
                        state = State.SKIPPING_SILENCE
                        detectedSkipSegments++
                        currentSkipSectionDroppedFrames = 0L
                        val dropped = pushPreRoll(buffer, frameCount, preRollTargetFrames)
                        skippedFrames += dropped.toLong()
                        currentSkipSectionDroppedFrames += dropped.toLong()
                    } else {
                        // Keep emitting chronologically until minimum silence duration is genuinely exceeded.
                        emit(buffer, 0, frameCount * safeChannels)
                        tailPaddingEmittedFrames += frameCount.toLong()
                    }
                }
            }

            State.SKIPPING_SILENCE -> {
                if (metrics.isSilent) {
                    val dropped = pushPreRoll(buffer, frameCount, preRollTargetFrames)
                    skippedFrames += dropped.toLong()
                    currentSkipSectionDroppedFrames += dropped.toLong()
                    silenceAccumulatorFrames += frameCount.toLong()
                } else {
                    // Real music/vocal resumed! Emit preserved pre-roll + smooth cosine micro fade-in.
                    updateProgramStats(metrics.rmsDb)
                    pendingFadeInRemainingFrames = microFadeFrames
                    emitPreRollWithFadeIn(emit)
                    applyFadeInAndEmit(buffer, frameCount, emit)
                    silenceAccumulatorFrames = 0L
                    tailPaddingEmittedFrames = 0L
                    currentSkipSectionDroppedFrames = 0L
                    state = State.PROGRAM_AUDIO
                }
            }
        }
    }

    private fun updateProgramStats(rmsDb: Float) {
        if (rmsDb <= -60f) return
        val alpha = if (programWindowsSeen < 25L) 0.12f else 0.015f
        runningProgramRmsDb = runningProgramRmsDb * (1f - alpha) + rmsDb * alpha
        programWindowsSeen++
    }

    private fun updateFloorStats(rmsDb: Float) {
        val clamped = rmsDb.coerceIn(-90f, -45f)
        adaptiveFloorRmsDb = adaptiveFloorRmsDb * 0.94f + clamped * 0.06f
    }

    private fun pushPreRoll(buffer: FloatArray, frameCount: Int, limitFrames: Int): Int {
        val cap = limitFrames.coerceIn(1, maxPreRollFrames)
        var dropped = 0
        for (f in 0 until frameCount) {
            if (preRollFilledFrames >= cap) {
                dropped++
            }
            val writeBase = preRollWriteFrame * safeChannels
            val srcBase = f * safeChannels
            for (ch in 0 until safeChannels) {
                preRollRing[writeBase + ch] = buffer[srcBase + ch]
            }
            preRollWriteFrame = (preRollWriteFrame + 1) % maxPreRollFrames
            if (preRollFilledFrames < cap) {
                preRollFilledFrames++
            }
        }
        return dropped
    }

    private fun emitPreRoll(emit: (FloatArray, Int, Int) -> Unit) {
        if (preRollFilledFrames <= 0) return
        val totalSamples = preRollFilledFrames * safeChannels
        ensureScratch(totalSamples)
        val startFrame = (preRollWriteFrame - preRollFilledFrames + maxPreRollFrames) % maxPreRollFrames
        var outIdx = 0
        for (f in 0 until preRollFilledFrames) {
            val readBase = ((startFrame + f) % maxPreRollFrames) * safeChannels
            for (ch in 0 until safeChannels) {
                outputScratch[outIdx++] = preRollRing[readBase + ch]
            }
        }
        preRollFilledFrames = 0
        preRollWriteFrame = 0
        emit(outputScratch, 0, totalSamples)
    }

    private fun emitPreRollWithFadeIn(emit: (FloatArray, Int, Int) -> Unit) {
        if (preRollFilledFrames <= 0) return
        val totalSamples = preRollFilledFrames * safeChannels
        ensureScratch(totalSamples)
        val startFrame = (preRollWriteFrame - preRollFilledFrames + maxPreRollFrames) % maxPreRollFrames
        var outIdx = 0
        for (f in 0 until preRollFilledFrames) {
            val readBase = ((startFrame + f) % maxPreRollFrames) * safeChannels
            val gain = nextFadeInGain()
            for (ch in 0 until safeChannels) {
                outputScratch[outIdx++] = preRollRing[readBase + ch] * gain
            }
        }
        preRollFilledFrames = 0
        preRollWriteFrame = 0
        emit(outputScratch, 0, totalSamples)
    }

    private fun applyFadeInAndEmit(
        buffer: FloatArray,
        frameCount: Int,
        emit: (FloatArray, Int, Int) -> Unit
    ) {
        val totalSamples = frameCount * safeChannels
        if (pendingFadeInRemainingFrames <= 0) {
            emit(buffer, 0, totalSamples)
            return
        }
        ensureScratch(totalSamples)
        var outIdx = 0
        for (f in 0 until frameCount) {
            val gain = nextFadeInGain()
            val srcBase = f * safeChannels
            for (ch in 0 until safeChannels) {
                outputScratch[outIdx++] = buffer[srcBase + ch] * gain
            }
        }
        emit(outputScratch, 0, totalSamples)
    }

    private fun nextFadeInGain(): Float {
        if (pendingFadeInRemainingFrames <= 0) return 1f
        val completed = (microFadeFrames - pendingFadeInRemainingFrames).coerceAtLeast(0)
        val progress = completed.toFloat() / microFadeFrames.toFloat()
        pendingFadeInRemainingFrames--
        // Raised-cosine ramp eliminates audible clicks/pops at transition boundaries.
        return (0.5 - 0.5 * cos(PI * progress)).toFloat().coerceIn(0f, 1f)
    }

    private fun ensureScratch(requiredSamples: Int) {
        if (outputScratch.size < requiredSamples) {
            outputScratch = FloatArray(requiredSamples)
        }
    }

    companion object {
        const val ANALYSIS_WINDOW_MS = 20
        const val MAX_PRE_ROLL_MS = 320
        const val MICRO_FADE_MS = 16
        const val HYSTERESIS_DB = 6f
        private const val FLOOR_LINEAR = 1e-5f

        fun linearToDb(amplitude: Float): Float {
            val safe = max(amplitude, FLOOR_LINEAR)
            return (20.0 * log10(safe.toDouble())).toFloat()
        }

        fun pcm16ToNormalizedFloat(sample: Short): Float =
            (sample.toFloat() / 32768f).coerceIn(-1f, 1f)

        fun normalizedFloatToPcm16(sample: Float): Short =
            (sample.coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }
}
