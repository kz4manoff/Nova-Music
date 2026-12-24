package com.novamusic.player.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Real-time pure-Kotlin PCM [BaseAudioProcessor] powering NOVA MUSIC's
 * **Reverb Pro** (Schroeder/Freeverb stereo algorithmic reverb) and
 * **Spatial Audio Pro** (Mid/Side 0–200% stereo widening, Haas virtual surround/depth,
 * headphone crossfeed, and equal-power L/R balance).
 *
 * Design guarantees:
 * - Runs directly inside ExoPlayer's existing [androidx.media3.exoplayer.audio.DefaultAudioSink]
 *   pipeline (no second player, works on local files & ExoPlayer HTTP streams, wired/Bluetooth/speaker,
 *   background & lock-screen playback).
 * - Composes cleanly with `SmartSilenceAudioProcessor` (upstream), `SonicAudioProcessor` (downstream),
 *   and `EqualizerManager` (audio session hardware effects).
 * - Zero allocations in the hot `queueInput()` audio loop.
 * - Smooth parameter slewing to eliminate clicks/zipper noise during real-time slider drags.
 * - Soft-knee tanh ceiling limiter prevents digital clipping/distortion at extreme settings.
 * - Lock-free volatile RMS/peak metering feeds the Liquid Glass audio visualizer.
 */
@OptIn(UnstableApi::class)
class NovaAudioEffectsProcessor(
    initialReverb: ReverbConfig = ReverbConfig(),
    initialSpatial: SpatialConfig = SpatialConfig(),
    initialEnabled: Boolean = true
) : BaseAudioProcessor() {

    private data class DspSnapshot(
        val reverb: ReverbConfig,
        val spatial: SpatialConfig,
        val effectsLicensed: Boolean
    )

    @Volatile
    private var snapshot: DspSnapshot = DspSnapshot(
        reverb = initialReverb.normalized(),
        spatial = initialSpatial.normalized(),
        effectsLicensed = initialEnabled
    )

    @Volatile
    private var meterLeftRms: Float = 0f

    @Volatile
    private var meterRightRms: Float = 0f

    @Volatile
    private var meterPeak: Float = 0f

    @Volatile
    private var meterActive: Boolean = false

    private var encoding: Int = C.ENCODING_INVALID
    private var channelCount: Int = 2
    private var sampleRateHz: Int = 44_100
    private var bytesPerSample: Int = 2
    private var bytesPerFrame: Int = 4

    // Preallocated Schroeder / Freeverb comb filters (4 parallel per channel with stereo spread).
    private var combL0 = FloatArray(1)
    private var combL1 = FloatArray(1)
    private var combL2 = FloatArray(1)
    private var combL3 = FloatArray(1)
    private var combR0 = FloatArray(1)
    private var combR1 = FloatArray(1)
    private var combR2 = FloatArray(1)
    private var combR3 = FloatArray(1)
    private var combIdxL = IntArray(4)
    private var combIdxR = IntArray(4)
    private var combStateL = FloatArray(4)
    private var combStateR = FloatArray(4)

    // Preallocated series all-pass diffusers (2 per channel).
    private var apL0 = FloatArray(1)
    private var apL1 = FloatArray(1)
    private var apR0 = FloatArray(1)
    private var apR1 = FloatArray(1)
    private var apIdxL = IntArray(2)
    private var apIdxR = IntArray(2)

    // Preallocated Haas / virtual surround micro-delay ring buffers (~40 ms max).
    private var haasDelayL = FloatArray(1)
    private var haasDelayR = FloatArray(1)
    private var haasWriteIdx = 0
    private var haasMaxSamples = 1

    // Crossfeed low-pass state for natural headphone imaging.
    private var xfeedStateL = 0f
    private var xfeedStateR = 0f

    // Smoothed live parameters (eliminates zipper noise when sliders move in real time).
    private var smoothReverbWet = 0f
    private var smoothReverbFeedback = 0.72f
    private var smoothReverbDamp = 0.42f
    private var smoothWidth = 1f
    private var smoothDepth = 0f
    private var smoothSpatialMix = 0f
    private var smoothGainL = 1f
    private var smoothGainR = 1f
    private var smoothCoeff = 0.004f
    private var wasAnyDspActive = false
    private var wetTailFramesRemaining = 0

    // Preallocated reusable per-frame scratch arrays (zero hot-loop GC).
    private val frameScratch = FloatArray(8)

    fun updateSettings(
        reverb: ReverbConfig,
        spatial: SpatialConfig,
        effectsLicensed: Boolean
    ) {
        snapshot = DspSnapshot(
            reverb = reverb.normalized(),
            spatial = spatial.normalized(),
            effectsLicensed = effectsLicensed
        )
    }

    fun getLiveLevels(): AudioLevelsSnapshot = AudioLevelsSnapshot(
        leftRms = meterLeftRms,
        rightRms = meterRightRms,
        peak = meterPeak,
        isActive = meterActive
    )

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            encoding = C.ENCODING_INVALID
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val channels = inputAudioFormat.channelCount
        if (channels <= 0) {
            encoding = C.ENCODING_INVALID
            return AudioProcessor.AudioFormat.NOT_SET
        }
        encoding = enc
        channelCount = channels
        sampleRateHz = inputAudioFormat.sampleRate.coerceIn(8_000, 192_000)
        bytesPerSample = if (enc == C.ENCODING_PCM_FLOAT) 4 else 2
        bytesPerFrame = bytesPerSample * channelCount
        // ~12 ms smoothing constant for zipper-free real-time adjustments.
        smoothCoeff = (1f - exp((-1.0 / (0.012 * sampleRateHz)).toFloat())).coerceIn(0.0005f, 0.05f)
        allocateDelayLines(sampleRateHz)
        resetInternalStates()
        return inputAudioFormat
    }

    override fun onFlush() {
        resetInternalStates()
    }

    override fun onReset() {
        resetInternalStates()
        meterLeftRms = 0f
        meterRightRms = 0f
        meterPeak = 0f
        meterActive = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remainingBytes = inputBuffer.remaining()
        if (remainingBytes <= 0) return

        val snap = snapshot
        val reverbActive = snap.effectsLicensed && snap.reverb.enabled && snap.reverb.intensity > 0.001f && snap.reverb.wetDryMix > 0.001f
        val spatialActive = snap.effectsLicensed && snap.spatial.enabled && (
            snap.spatial.spatialIntensity > 0.001f || abs(snap.spatial.balance) > 0.01f
        )
        val anyRequested = reverbActive || spatialActive

        if (encoding == C.ENCODING_INVALID || bytesPerFrame <= 0) {
            val out = replaceOutputBuffer(remainingBytes)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val frameCount = remainingBytes / bytesPerFrame
        if (frameCount <= 0) return

        // Fast low-CPU passthrough when effects are off and any reverb tail has finished.
        if (!anyRequested && !wasAnyDspActive && wetTailFramesRemaining <= 0) {
            val out = replaceOutputBuffer(remainingBytes)
            val startPos = inputBuffer.position()
            var sumSqL = 0f
            var sumSqR = 0f
            var peak = 0f
            val step = max(1, frameCount / 96)
            var sampled = 0
            if (encoding == C.ENCODING_PCM_16BIT) {
                var f = 0
                while (f < frameCount) {
                    val base = startPos + f * bytesPerFrame
                    val l = inputBuffer.getShort(base) / 32768f
                    val r = if (channelCount >= 2) inputBuffer.getShort(base + 2) / 32768f else l
                    sumSqL += l * l
                    sumSqR += r * r
                    val p = max(abs(l), abs(r))
                    if (p > peak) peak = p
                    sampled++
                    f += step
                }
            } else {
                var f = 0
                while (f < frameCount) {
                    val base = startPos + f * bytesPerFrame
                    val l = inputBuffer.getFloat(base)
                    val r = if (channelCount >= 2) inputBuffer.getFloat(base + 4) else l
                    sumSqL += l * l
                    sumSqR += r * r
                    val p = max(abs(l), abs(r))
                    if (p > peak) peak = p
                    sampled++
                    f += step
                }
            }
            updateMeters(sumSqL, sumSqR, peak, sampled, active = false)
            out.put(inputBuffer)
            out.flip()
            return
        }

        if (anyRequested) {
            wasAnyDspActive = true
            wetTailFramesRemaining = (sampleRateHz * 0.25f).toInt()
        } else if (wasAnyDspActive) {
            wasAnyDspActive = false
        }

        // Compute target DSP coefficients for this buffer block.
        val rCfg = snap.reverb
        val sCfg = snap.spatial

        val targetReverbWet = if (reverbActive) {
            (rCfg.wetDryMix * rCfg.intensity).coerceIn(0f, 0.92f)
        } else 0f

        val presetDamp = rCfg.preset.defaultDamping
        // Map room size (0..1) and decay time (0.2..8s) into stable comb feedback gain (< 0.965).
        val decayNorm = ((rCfg.decayTimeSec - ReverbConfig.MIN_DECAY_SEC) /
            (ReverbConfig.MAX_DECAY_SEC - ReverbConfig.MIN_DECAY_SEC)).coerceIn(0f, 1f)
        val targetFeedback = (0.52f + rCfg.roomSize * 0.26f + decayNorm * 0.17f).coerceIn(0.45f, 0.955f)
        val targetDamp = (presetDamp * (1.15f - decayNorm * 0.45f)).coerceIn(0.12f, 0.80f)

        val targetSpatialMix = if (spatialActive) sCfg.spatialIntensity.coerceIn(0f, 1f) else 0f
        val effectiveWidth = if (spatialActive && sCfg.stereoWidening3D) {
            1f + (sCfg.stereoWidth - 1f) * targetSpatialMix
        } else 1f
        val targetDepth = if (spatialActive) (sCfg.depth * targetSpatialMix).coerceIn(0f, 1f) else 0f
        val virtualSurroundOn = spatialActive && sCfg.virtualSurround
        val isHeadphonePreset = spatialActive && sCfg.preset == SpatialPreset.HEADPHONES

        // Equal-power left/right balance (-1 left .. 0 center .. +1 right).
        val bal = if (spatialActive) sCfg.balance.coerceIn(-1f, 1f) else 0f
        val panAngle = (bal + 1f) * (PI.toFloat() * 0.25f) // 0..PI/2
        val targetGainL = (cos(panAngle) * 1.4142135f).coerceIn(0f, 1.0f)
        val targetGainR = (sin(panAngle) * 1.4142135f).coerceIn(0f, 1.0f)

        val haasDelaySamplesL = ((0.0085f + targetDepth * 0.0095f) * sampleRateHz).toInt()
            .coerceIn(1, max(1, haasMaxSamples - 2))
        val haasDelaySamplesR = ((0.0125f + targetDepth * 0.0135f) * sampleRateHz).toInt()
            .coerceIn(1, max(1, haasMaxSamples - 2))

        val out = replaceOutputBuffer(frameCount * bytesPerFrame)
        val sc = smoothCoeff
        val chCount = channelCount
        val extraChannels = max(0, chCount - 2)
        val isPcm16 = encoding == C.ENCODING_PCM_16BIT

        var sumSqL = 0f
        var sumSqR = 0f
        var peak = 0f

        for (frame in 0 until frameCount) {
            val inL: Float
            val inR: Float
            if (isPcm16) {
                inL = inputBuffer.getShort() / 32768f
                inR = if (chCount >= 2) inputBuffer.getShort() / 32768f else inL
                for (c in 0 until extraChannels) {
                    frameScratch[c] = inputBuffer.getShort() / 32768f
                }
            } else {
                inL = inputBuffer.getFloat()
                inR = if (chCount >= 2) inputBuffer.getFloat() else inL
                for (c in 0 until extraChannels) {
                    frameScratch[c] = inputBuffer.getFloat()
                }
            }

            // Smooth parameters per sample for click-free live slider updates.
            smoothReverbWet += (targetReverbWet - smoothReverbWet) * sc
            smoothReverbFeedback += (targetFeedback - smoothReverbFeedback) * sc
            smoothReverbDamp += (targetDamp - smoothReverbDamp) * sc
            smoothWidth += (effectiveWidth - smoothWidth) * sc
            smoothDepth += (targetDepth - smoothDepth) * sc
            smoothSpatialMix += (targetSpatialMix - smoothSpatialMix) * sc
            smoothGainL += (targetGainL - smoothGainL) * sc
            smoothGainR += (targetGainR - smoothGainR) * sc

            // --- 1. Spatial Audio Pro (Mid/Side + Haas Virtual Surround + Headphone Crossfeed) ---
            var procL = inL
            var procR = inR

            if (smoothSpatialMix > 0.001f || abs(smoothWidth - 1f) > 0.002f) {
                val mid = 0.5f * (procL + procR)
                val side = 0.5f * (procL - procR) * smoothWidth
                var wL = mid + side
                var wR = mid - side

                // Store into Haas ring buffer for virtual surround & depth reflections.
                haasDelayL[haasWriteIdx] = wL
                haasDelayR[haasWriteIdx] = wR

                if (virtualSurroundOn || smoothDepth > 0.01f) {
                    var readIdxL = haasWriteIdx - haasDelaySamplesL
                    if (readIdxL < 0) readIdxL += haasMaxSamples
                    var readIdxR = haasWriteIdx - haasDelaySamplesR
                    if (readIdxR < 0) readIdxR += haasMaxSamples

                    val delayedL = haasDelayL[readIdxL]
                    val delayedR = haasDelayR[readIdxR]
                    val surroundAmt = if (virtualSurroundOn) 0.16f + smoothDepth * 0.18f else smoothDepth * 0.12f

                    // Subtle out-of-phase cross-injection builds natural 3D rear-field spaciousness.
                    wL += (delayedR * 0.65f - delayedL * 0.35f) * surroundAmt * smoothSpatialMix
                    wR += (delayedL * 0.65f - delayedR * 0.35f) * surroundAmt * smoothSpatialMix
                }

                if (isHeadphonePreset) {
                    // Gentle low-passed binaural crossfeed eases hard-panned headphone fatigue.
                    val xf = 0.14f * smoothSpatialMix
                    xfeedStateL += (wR - xfeedStateL) * 0.12f
                    xfeedStateR += (wL - xfeedStateR) * 0.12f
                    wL = wL * (1f - xf * 0.35f) + xfeedStateL * xf
                    wR = wR * (1f - xf * 0.35f) + xfeedStateR * xf
                }

                haasWriteIdx++
                if (haasWriteIdx >= haasMaxSamples) haasWriteIdx = 0

                procL = wL
                procR = wR
            }

            // --- 2. Reverb Pro (Stereo Schroeder / Freeverb algorithmic reverb) ---
            if (smoothReverbWet > 0.0005f || wetTailFramesRemaining > 0) {
                val monoIn = (procL + procR) * 0.5f * 0.32f
                val fb = smoothReverbFeedback
                val damp = smoothReverbDamp
                val dampInv = 1f - damp

                val cL =
                    processComb(combL0, combIdxL, combStateL, 0, monoIn + procL * 0.10f, fb, damp, dampInv) +
                    processComb(combL1, combIdxL, combStateL, 1, monoIn + procL * 0.10f, fb, damp, dampInv) +
                    processComb(combL2, combIdxL, combStateL, 2, monoIn + procL * 0.10f, fb, damp, dampInv) +
                    processComb(combL3, combIdxL, combStateL, 3, monoIn + procL * 0.10f, fb, damp, dampInv)

                val cR =
                    processComb(combR0, combIdxR, combStateR, 0, monoIn + procR * 0.10f, fb, damp, dampInv) +
                    processComb(combR1, combIdxR, combStateR, 1, monoIn + procR * 0.10f, fb, damp, dampInv) +
                    processComb(combR2, combIdxR, combStateR, 2, monoIn + procR * 0.10f, fb, damp, dampInv) +
                    processComb(combR3, combIdxR, combStateR, 3, monoIn + procR * 0.10f, fb, damp, dampInv)

                var wetL = processAllPass(apL0, apIdxL, 0, cL * 0.34f, 0.5f)
                wetL = processAllPass(apL1, apIdxL, 1, wetL, 0.5f)

                var wetR = processAllPass(apR0, apIdxR, 0, cR * 0.34f, 0.5f)
                wetR = processAllPass(apR1, apIdxR, 1, wetR, 0.5f)

                val dryGain = 1f - smoothReverbWet * 0.38f
                val wetGain = smoothReverbWet * 1.15f
                procL = procL * dryGain + wetL * wetGain
                procR = procR * dryGain + wetR * wetGain
            }

            // --- 3. Left / Right Balance & Soft-Knee Clipping Protection Limiter ---
            val outL = softLimit(procL * smoothGainL)
            val outR = softLimit(procR * smoothGainR)

            sumSqL += outL * outL
            sumSqR += outR * outR
            val p = max(abs(outL), abs(outR))
            if (p > peak) peak = p

            if (isPcm16) {
                out.putShort(floatToPcm16(outL))
                if (chCount >= 2) {
                    out.putShort(floatToPcm16(outR))
                }
                for (c in 0 until extraChannels) {
                    out.putShort(floatToPcm16(frameScratch[c]))
                }
            } else {
                out.putFloat(outL)
                if (chCount >= 2) {
                    out.putFloat(outR)
                }
                for (c in 0 until extraChannels) {
                    out.putFloat(frameScratch[c])
                }
            }
        }

        if (!anyRequested && wetTailFramesRemaining > 0) {
            wetTailFramesRemaining = max(0, wetTailFramesRemaining - frameCount)
            if (wetTailFramesRemaining == 0) {
                resetInternalStates()
            }
        }

        updateMeters(sumSqL, sumSqR, peak, frameCount, active = anyRequested)
        out.flip()
    }

    private fun processComb(
        buffer: FloatArray,
        indices: IntArray,
        filterStates: FloatArray,
        slot: Int,
        input: Float,
        feedback: Float,
        damp: Float,
        dampInv: Float
    ): Float {
        val idx = indices[slot]
        val output = buffer[idx]
        val filtered = output * dampInv + filterStates[slot] * damp
        filterStates[slot] = filtered
        buffer[idx] = input + filtered * feedback
        var nextIdx = idx + 1
        if (nextIdx >= buffer.size) nextIdx = 0
        indices[slot] = nextIdx
        return output
    }

    private fun processAllPass(
        buffer: FloatArray,
        indices: IntArray,
        slot: Int,
        input: Float,
        gain: Float
    ): Float {
        val idx = indices[slot]
        val delayed = buffer[idx]
        val output = -input + delayed
        buffer[idx] = input + delayed * gain
        var nextIdx = idx + 1
        if (nextIdx >= buffer.size) nextIdx = 0
        indices[slot] = nextIdx
        return output
    }

    private fun softLimit(sample: Float): Float {
        val a = abs(sample)
        if (a <= 0.88f) return sample
        // Smooth tanh ceiling above 0.88 eliminates harsh digital clipping.
        val excess = (a - 0.88f) / 0.12f
        val compressed = 0.88f + 0.115f * tanh(excess.toDouble()).toFloat()
        return if (sample < 0f) -compressed else compressed
    }

    private fun floatToPcm16(sample: Float): Short {
        val clamped = sample.coerceIn(-1f, 1f)
        return (clamped * 32767f).toInt().toShort()
    }

    private fun updateMeters(sumSqL: Float, sumSqR: Float, peak: Float, count: Int, active: Boolean) {
        if (count <= 0) return
        val rmsL = sqrt((sumSqL / count).coerceAtLeast(0f)).coerceIn(0f, 1f)
        val rmsR = sqrt((sumSqR / count).coerceAtLeast(0f)).coerceIn(0f, 1f)
        // Exponential smoothing for silky UI visualizer motion.
        meterLeftRms = if (rmsL > meterLeftRms) rmsL else meterLeftRms * 0.72f + rmsL * 0.28f
        meterRightRms = if (rmsR > meterRightRms) rmsR else meterRightRms * 0.72f + rmsR * 0.28f
        meterPeak = if (peak > meterPeak) peak.coerceIn(0f, 1f) else meterPeak * 0.78f + peak.coerceIn(0f, 1f) * 0.22f
        meterActive = active
    }

    private fun allocateDelayLines(sampleRate: Int) {
        val scale = sampleRate / 44_100.0
        val stereoSpread = 23
        combL0 = FloatArray(max(64, (1116 * scale).toInt()))
        combL1 = FloatArray(max(64, (1188 * scale).toInt()))
        combL2 = FloatArray(max(64, (1277 * scale).toInt()))
        combL3 = FloatArray(max(64, (1356 * scale).toInt()))

        combR0 = FloatArray(max(64, ((1116 + stereoSpread) * scale).toInt()))
        combR1 = FloatArray(max(64, ((1188 + stereoSpread) * scale).toInt()))
        combR2 = FloatArray(max(64, ((1277 + stereoSpread) * scale).toInt()))
        combR3 = FloatArray(max(64, ((1356 + stereoSpread) * scale).toInt()))

        apL0 = FloatArray(max(32, (556 * scale).toInt()))
        apL1 = FloatArray(max(32, (441 * scale).toInt()))
        apR0 = FloatArray(max(32, ((556 + stereoSpread) * scale).toInt()))
        apR1 = FloatArray(max(32, ((441 + stereoSpread) * scale).toInt()))

        haasMaxSamples = max(64, (0.040 * sampleRate).toInt())
        haasDelayL = FloatArray(haasMaxSamples)
        haasDelayR = FloatArray(haasMaxSamples)
    }

    private fun resetInternalStates() {
        combL0.fill(0f); combL1.fill(0f); combL2.fill(0f); combL3.fill(0f)
        combR0.fill(0f); combR1.fill(0f); combR2.fill(0f); combR3.fill(0f)
        apL0.fill(0f); apL1.fill(0f); apR0.fill(0f); apR1.fill(0f)
        haasDelayL.fill(0f); haasDelayR.fill(0f)
        combIdxL.fill(0); combIdxR.fill(0)
        combStateL.fill(0f); combStateR.fill(0f)
        apIdxL.fill(0); apIdxR.fill(0)
        haasWriteIdx = 0
        xfeedStateL = 0f
        xfeedStateR = 0f
        wetTailFramesRemaining = 0
    }
}
