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
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Real-time pure-Kotlin PCM [BaseAudioProcessor] powering NOVA MUSIC's unified Studio PRO DSP chain:
 *
 * Processing order:
 * 1. Input NaN/Inf sanitization
 * 2. **Spatial Audio Pro** (vocal-preserving Mid/Side width, HRTF-inspired binaural ITD micro-delay,
 *    ILD head-shadow low-pass crossfeed, subtle pinna high-shelf coloration, and Haas virtual surround)
 * 3. **Single Active Reverb Engine** (mutually exclusive — never stacked):
 *    - `NORMAL_REVERB`: 4 parallel damped combs + 2 series all-pass diffusers, pre-delay, send HPF/LPF
 *    - `SLOWED_REVERB`: warm atmospheric 4-comb tank paired downstream with Sonic `PlaybackParameters`
 *    - `STADIUM_REVERB`: 6 longer mutually prime combs + 2 wider all-pass diffusers, long pre-delay,
 *      wide arena early reflections, tighter low-cut HPF for controlled bass
 * 4. Smooth parameter slewing across modes/sliders (click-free switching)
 * 5. Equal-power L/R balance + soft-knee `tanh` ceiling limiter
 *
 * Design guarantees:
 * - Zero heap allocations inside `queueInput()`.
 * - Sample-rate scaled delay lines & filters (`8_000..192_000 Hz`).
 * - Safe mono handling (no phase cancellation on mono tracks).
 * - Works on local files & ExoPlayer HTTP streams, wired/Bluetooth/speaker, background & lock-screen.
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

    // --- Spatial Audio Pro (HRTF-inspired ITD + ILD + Pinna + Haas Surround) ---
    private var haasDelayL = FloatArray(1)
    private var haasDelayR = FloatArray(1)
    private var haasWriteIdx = 0
    private var haasMaxSamples = 1

    // Contralateral binaural head-shadow low-pass & pinna high-shelf states.
    private var ildStateL = 0f
    private var ildStateR = 0f
    private var pinnaLpL = 0f
    private var pinnaLpR = 0f
    private var surroundLpL = 0f
    private var surroundLpR = 0f

    // --- Reverb Send Conditioning (Pre-delay + High-Pass Damping + Low-Pass Smoothness) ---
    private var preDelayL = FloatArray(1)
    private var preDelayR = FloatArray(1)
    private var preDelayWriteIdx = 0
    private var preDelayMaxSamples = 1

    private var revHpfLpL = 0f
    private var revHpfLpR = 0f
    private var revSendLpL = 0f
    private var revSendLpR = 0f

    // --- Normal & Slowed+Reverb Engine (4 parallel damped combs + 2 series all-pass per channel) ---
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

    private var apL0 = FloatArray(1)
    private var apL1 = FloatArray(1)
    private var apR0 = FloatArray(1)
    private var apR1 = FloatArray(1)
    private var apIdxL = IntArray(2)
    private var apIdxR = IntArray(2)

    // --- Stadium Reverb Engine (6 longer mutually prime combs + 2 wider all-pass per channel) ---
    private var stCombL0 = FloatArray(1)
    private var stCombL1 = FloatArray(1)
    private var stCombL2 = FloatArray(1)
    private var stCombL3 = FloatArray(1)
    private var stCombL4 = FloatArray(1)
    private var stCombL5 = FloatArray(1)
    private var stCombR0 = FloatArray(1)
    private var stCombR1 = FloatArray(1)
    private var stCombR2 = FloatArray(1)
    private var stCombR3 = FloatArray(1)
    private var stCombR4 = FloatArray(1)
    private var stCombR5 = FloatArray(1)
    private var stCombIdxL = IntArray(6)
    private var stCombIdxR = IntArray(6)
    private var stCombStateL = FloatArray(6)
    private var stCombStateR = FloatArray(6)

    private var stApL0 = FloatArray(1)
    private var stApL1 = FloatArray(1)
    private var stApR0 = FloatArray(1)
    private var stApR1 = FloatArray(1)
    private var stApIdxL = IntArray(2)
    private var stApIdxR = IntArray(2)

    // --- Smoothed live parameters (eliminates zipper noise & mode-switch clicks) ---
    private var smoothNormWet = 0f
    private var smoothStadWet = 0f
    private var smoothReverbFeedback = 0.72f
    private var smoothReverbDamp = 0.42f
    private var smoothStadFeedback = 0.84f
    private var smoothStadDamp = 0.34f
    private var smoothPreDelaySamples = 600f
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
        // ~12 ms exponential smoothing constant for click-free slider & mode transitions.
        smoothCoeff = (1f - exp((-1.0 / (0.012 * sampleRateHz)).toFloat())).coerceIn(0.0004f, 0.05f)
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
        val rCfg = snap.reverb
        val sCfg = snap.spatial
        val activeMode = rCfg.mode
        val activeIntensity = rCfg.activeIntensity
        val activeWetDry = rCfg.activeWetDryMix

        val reverbActive = snap.effectsLicensed && rCfg.enabled &&
            activeIntensity > 0.001f && activeWetDry > 0.001f
        val spatialActive = snap.effectsLicensed && sCfg.enabled && (
            sCfg.spatialIntensity > 0.001f || abs(sCfg.balance) > 0.01f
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

        // Fast low-CPU passthrough when effects are off and any reverb tail has finished draining.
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
                    val l = sanitize(inputBuffer.getFloat(base))
                    val r = if (channelCount >= 2) sanitize(inputBuffer.getFloat(base + 4)) else l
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
            val tailSec = if (reverbActive) {
                (rCfg.activeDecaySec * 0.45f).coerceIn(0.6f, 2.2f)
            } else {
                0.6f
            }
            wetTailFramesRemaining = (sampleRateHz * tailSec).toInt()
        } else if (wasAnyDspActive) {
            wasAnyDspActive = false
        }

        // --- Mutually exclusive reverb targets (only one mode gets non-zero target wet gain) ---
        val combinedWet = if (reverbActive) (activeWetDry * activeIntensity).coerceIn(0f, 0.88f) else 0f
        val targetNormWet = if (reverbActive && activeMode != ReverbMode.STADIUM_REVERB) combinedWet else 0f
        val targetStadWet = if (reverbActive && activeMode == ReverbMode.STADIUM_REVERB) combinedWet else 0f

        val isSlowed = activeMode == ReverbMode.SLOWED_REVERB
        val isStadium = activeMode == ReverbMode.STADIUM_REVERB

        // Normal / Slowed+Reverb feedback & damping (bounded strictly below instability ceiling 0.96).
        val normMaxDecay = if (isSlowed) ReverbConfig.MAX_SLOWED_DECAY_SEC else ReverbConfig.MAX_DECAY_SEC
        val normDecayNorm = ((rCfg.activeDecaySec - ReverbConfig.MIN_DECAY_SEC) /
            (normMaxDecay - ReverbConfig.MIN_DECAY_SEC)).coerceIn(0f, 1f)
        val normBaseDamp = if (isSlowed) 0.50f else rCfg.preset.defaultDamping
        val targetFeedback = if (isSlowed) {
            (0.60f + rCfg.activeRoomSize * 0.22f + normDecayNorm * 0.13f).coerceIn(0.55f, 0.945f)
        } else {
            (0.50f + rCfg.activeRoomSize * 0.25f + normDecayNorm * 0.16f).coerceIn(0.45f, 0.935f)
        }
        val targetDamp = (normBaseDamp * (1.12f - normDecayNorm * 0.42f)).coerceIn(0.18f, 0.78f)

        // Stadium Reverb feedback & damping (larger tank => slightly lower per-loop gain for clean tail).
        val stDecayNorm = ((rCfg.stadiumDecaySec - ReverbConfig.MIN_STADIUM_DECAY_SEC) /
            (ReverbConfig.MAX_STADIUM_DECAY_SEC - ReverbConfig.MIN_STADIUM_DECAY_SEC)).coerceIn(0f, 1f)
        val targetStadFeedback = (0.66f + rCfg.stadiumRoomSize * 0.17f + stDecayNorm * 0.115f).coerceIn(0.62f, 0.945f)
        val targetStadDamp = (0.38f - stDecayNorm * 0.10f).coerceIn(0.22f, 0.48f)

        // Reverb send filter coefficients:
        // - High-pass damping cuts muddy sub-bass buildup before comb tanks.
        // - Low-pass softens harsh hi-hats/sibilance for silky studio acoustics.
        val hpfCutoffHz = when (activeMode) {
            ReverbMode.NORMAL_REVERB -> 190.0
            ReverbMode.SLOWED_REVERB -> 165.0
            ReverbMode.STADIUM_REVERB -> 235.0
        }
        val lpfCutoffHz = when (activeMode) {
            ReverbMode.NORMAL_REVERB -> 7_600.0
            ReverbMode.SLOWED_REVERB -> 5_400.0
            ReverbMode.STADIUM_REVERB -> 6_800.0
        }
        val revHpfCoeff = onePoleCoeff(hpfCutoffHz, sampleRateHz)
        val revLpfCoeff = onePoleCoeff(lpfCutoffHz, sampleRateHz)

        val targetPreDelayMs = when (activeMode) {
            ReverbMode.NORMAL_REVERB -> 10f + rCfg.roomSize * 12f
            ReverbMode.SLOWED_REVERB -> 26f + rCfg.slowedReverbIntensity * 14f
            ReverbMode.STADIUM_REVERB -> 44f + rCfg.stadiumRoomSize * 24f
        }
        val targetPreDelaySamples = (targetPreDelayMs * 0.001f * sampleRateHz)
            .coerceIn(1f, max(1, preDelayMaxSamples - 2).toFloat())

        // --- Spatial Audio Pro coefficients ---
        val targetSpatialMix = if (spatialActive) sCfg.spatialIntensity.coerceIn(0f, 1f) else 0f
        val effectiveWidth = if (spatialActive && sCfg.stereoWidening3D) {
            1f + (sCfg.stereoWidth - 1f) * targetSpatialMix
        } else 1f
        val targetDepth = if (spatialActive) (sCfg.depth * targetSpatialMix).coerceIn(0f, 1f) else 0f
        val virtualSurroundOn = spatialActive && sCfg.virtualSurround
        val isHeadphonePreset = spatialActive && sCfg.preset == SpatialPreset.HEADPHONES

        // Binaural ITD (Interaural Time Difference): 0.24..0.62 ms (~0.6ms max human ear spacing).
        val itdDelaySamples = ((0.00024f + targetDepth * 0.00038f) * sampleRateHz).toInt()
            .coerceIn(1, max(1, haasMaxSamples - 2))
        // ILD head-shadow low-pass (~3.2 kHz far ear shadow) & pinna shelf (~5.2 kHz).
        val ildCoeff = onePoleCoeff(2_900.0 + (1.0 - targetDepth) * 1_400.0, sampleRateHz)
        val pinnaCoeff = onePoleCoeff(5_200.0, sampleRateHz)
        val surroundLpCoeff = onePoleCoeff(4_200.0, sampleRateHz)

        val haasDelaySamplesL = ((0.0095f + targetDepth * 0.0110f) * sampleRateHz).toInt()
            .coerceIn(1, max(1, haasMaxSamples - 2))
        val haasDelaySamplesR = ((0.0135f + targetDepth * 0.0145f) * sampleRateHz).toInt()
            .coerceIn(1, max(1, haasMaxSamples - 2))

        // Equal-power left/right balance (-1 left .. 0 center .. +1 right).
        val bal = if (spatialActive) sCfg.balance.coerceIn(-1f, 1f) else 0f
        val panAngle = (bal + 1f) * (PI.toFloat() * 0.25f)
        val targetGainL = (cos(panAngle) * 1.4142135f).coerceIn(0f, 1.0f)
        val targetGainR = (sin(panAngle) * 1.4142135f).coerceIn(0f, 1.0f)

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
                inL = sanitize(inputBuffer.getFloat())
                inR = if (chCount >= 2) sanitize(inputBuffer.getFloat()) else inL
                for (c in 0 until extraChannels) {
                    frameScratch[c] = sanitize(inputBuffer.getFloat())
                }
            }

            // Smooth parameters per sample for click-free slider & mode updates.
            smoothNormWet += (targetNormWet - smoothNormWet) * sc
            smoothStadWet += (targetStadWet - smoothStadWet) * sc
            smoothReverbFeedback += (targetFeedback - smoothReverbFeedback) * sc
            smoothReverbDamp += (targetDamp - smoothReverbDamp) * sc
            smoothStadFeedback += (targetStadFeedback - smoothStadFeedback) * sc
            smoothStadDamp += (targetStadDamp - smoothStadDamp) * sc
            smoothPreDelaySamples += (targetPreDelaySamples - smoothPreDelaySamples) * sc
            smoothWidth += (effectiveWidth - smoothWidth) * sc
            smoothDepth += (targetDepth - smoothDepth) * sc
            smoothSpatialMix += (targetSpatialMix - smoothSpatialMix) * sc
            smoothGainL += (targetGainL - smoothGainL) * sc
            smoothGainR += (targetGainR - smoothGainR) * sc

            // --- 1. Spatial Audio Pro (Vocal-Preserving M/S + HRTF ITD/ILD + Pinna + Haas) ---
            var procL = inL
            var procR = inR

            if (smoothSpatialMix > 0.001f || abs(smoothWidth - 1f) > 0.002f) {
                val mid = 0.5f * (procL + procR)
                val rawSide = 0.5f * (procL - procR)
                val scaledSide = rawSide * smoothWidth

                // Slight vocal-preserving compensation keeps center energy steady while widening sides.
                val midComp = if (smoothWidth > 1f) 1f / (1f + (smoothWidth - 1f) * 0.08f) else 1f
                var wL = mid * midComp + scaledSide
                var wR = mid * midComp - scaledSide

                // Store into shared micro-delay ring buffer for ITD binaural & Haas surround taps.
                haasDelayL[haasWriteIdx] = sanitize(wL)
                haasDelayR[haasWriteIdx] = sanitize(wR)

                // Binaural ITD + ILD head-shadow crossfeed (active for Headphones or when depth > 0).
                val binauralGain = if (isHeadphonePreset) {
                    (0.16f + smoothDepth * 0.14f) * smoothSpatialMix
                } else {
                    smoothDepth * 0.14f * smoothSpatialMix
                }
                if (binauralGain > 0.002f) {
                    var itdIdx = haasWriteIdx - itdDelaySamples
                    if (itdIdx < 0) itdIdx += haasMaxSamples
                    val contraL = haasDelayR[itdIdx]
                    val contraR = haasDelayL[itdIdx]

                    // One-pole head-shadow low-pass models acoustic attenuation around the head.
                    ildStateL += (contraL - ildStateL) * ildCoeff
                    ildStateR += (contraR - ildStateR) * ildCoeff

                    // Only blend subtle out-of-head binaural cues; attenuate gently when input is pure mono
                    // so vocals stay focused and free of comb-filter hollowness.
                    val stereoEnergy = abs(rawSide)
                    val monoSafeFactor = if (stereoEnergy < 0.0005f) 0.35f else 1f
                    val bg = binauralGain * monoSafeFactor
                    wL = wL * (1f - bg * 0.30f) + ildStateL * bg
                    wR = wR * (1f - bg * 0.30f) + ildStateR * bg
                }

                // Subtle pinna high-shelf coloration on stereo side signal for externalized air/depth.
                if (virtualSurroundOn || smoothDepth > 0.05f) {
                    pinnaLpL += (wL - pinnaLpL) * pinnaCoeff
                    pinnaLpR += (wR - pinnaLpR) * pinnaCoeff
                    val hiL = wL - pinnaLpL
                    val hiR = wR - pinnaLpR
                    val hiDiff = 0.5f * (hiL - hiR)
                    val pinnaAmt = (0.08f + smoothDepth * 0.10f) * smoothSpatialMix
                    wL += hiDiff * pinnaAmt
                    wR -= hiDiff * pinnaAmt
                }

                // Haas virtual surround rear-field reflections (head-shadow smoothed to avoid metallic ring).
                if (virtualSurroundOn || smoothDepth > 0.01f) {
                    var readIdxL = haasWriteIdx - haasDelaySamplesL
                    if (readIdxL < 0) readIdxL += haasMaxSamples
                    var readIdxR = haasWriteIdx - haasDelaySamplesR
                    if (readIdxR < 0) readIdxR += haasMaxSamples

                    val delayedL = haasDelayL[readIdxL]
                    val delayedR = haasDelayR[readIdxR]
                    surroundLpL += (delayedR * 0.68f - delayedL * 0.32f - surroundLpL) * surroundLpCoeff
                    surroundLpR += (delayedL * 0.68f - delayedR * 0.32f - surroundLpR) * surroundLpCoeff

                    val surroundAmt = (if (virtualSurroundOn) 0.15f + smoothDepth * 0.16f else smoothDepth * 0.10f) *
                        smoothSpatialMix
                    wL += surroundLpL * surroundAmt
                    wR += surroundLpR * surroundAmt
                }

                haasWriteIdx++
                if (haasWriteIdx >= haasMaxSamples) haasWriteIdx = 0

                procL = sanitize(wL)
                procR = sanitize(wR)
            }

            // --- 2. Single Active Reverb Engine (Mutually Exclusive — Never Stacked) ---
            val runNormalTank = smoothNormWet > 0.0005f
            val runStadiumTank = smoothStadWet > 0.0005f
            if (runNormalTank || runStadiumTank || wetTailFramesRemaining > 0) {
                // High-pass damping removes muddy sub-bass before entering the reverb tank.
                revHpfLpL += (procL - revHpfLpL) * revHpfCoeff
                revHpfLpR += (procR - revHpfLpR) * revHpfCoeff
                val hpL = procL - revHpfLpL
                val hpR = procR - revHpfLpR

                // Gentle low-pass removes harsh upper-end fizz/sibilance inside reflections.
                revSendLpL += (hpL - revSendLpL) * revLpfCoeff
                revSendLpR += (hpR - revSendLpR) * revLpfCoeff

                // Pre-delay separates dry vocal transients from the reverb bloom for clarity.
                preDelayL[preDelayWriteIdx] = sanitize(revSendLpL)
                preDelayR[preDelayWriteIdx] = sanitize(revSendLpR)
                val pdSamples = smoothPreDelaySamples.toInt().coerceIn(1, max(1, preDelayMaxSamples - 2))
                var pdReadIdx = preDelayWriteIdx - pdSamples
                if (pdReadIdx < 0) pdReadIdx += preDelayMaxSamples
                val sendL = preDelayL[pdReadIdx]
                val sendR = preDelayR[pdReadIdx]
                preDelayWriteIdx++
                if (preDelayWriteIdx >= preDelayMaxSamples) preDelayWriteIdx = 0

                val monoSend = (sendL + sendR) * 0.5f * 0.30f
                var outWetL = 0f
                var outWetR = 0f

                if (runNormalTank || (!anyRequested && wetTailFramesRemaining > 0)) {
                    val fb = smoothReverbFeedback
                    val damp = smoothReverbDamp
                    val dampInv = 1f - damp
                    val excL = monoSend + sendL * 0.14f
                    val excR = monoSend + sendR * 0.14f

                    val cL =
                        processComb(combL0, combIdxL, combStateL, 0, excL, fb, damp, dampInv) +
                        processComb(combL1, combIdxL, combStateL, 1, excL, fb, damp, dampInv) +
                        processComb(combL2, combIdxL, combStateL, 2, excL, fb, damp, dampInv) +
                        processComb(combL3, combIdxL, combStateL, 3, excL, fb, damp, dampInv)

                    val cR =
                        processComb(combR0, combIdxR, combStateR, 0, excR, fb, damp, dampInv) +
                        processComb(combR1, combIdxR, combStateR, 1, excR, fb, damp, dampInv) +
                        processComb(combR2, combIdxR, combStateR, 2, excR, fb, damp, dampInv) +
                        processComb(combR3, combIdxR, combStateR, 3, excR, fb, damp, dampInv)

                    var wetL = processAllPass(apL0, apIdxL, 0, cL * 0.28f, 0.5f)
                    wetL = processAllPass(apL1, apIdxL, 1, wetL, 0.5f)

                    var wetR = processAllPass(apR0, apIdxR, 0, cR * 0.28f, 0.5f)
                    wetR = processAllPass(apR1, apIdxR, 1, wetR, 0.5f)

                    val wGain = smoothNormWet * 1.12f
                    outWetL += wetL * wGain
                    outWetR += wetR * wGain
                }

                if (runStadiumTank || (!anyRequested && wetTailFramesRemaining > 0)) {
                    val sfb = smoothStadFeedback
                    val sdamp = smoothStadDamp
                    val sdampInv = 1f - sdamp
                    // Wide stereo arena excitation with subtle opposite-channel early reflection cross-feed.
                    val sExcL = monoSend * 0.85f + sendL * 0.16f + sendR * 0.08f
                    val sExcR = monoSend * 0.85f + sendR * 0.16f + sendL * 0.08f

                    val scL =
                        processComb(stCombL0, stCombIdxL, stCombStateL, 0, sExcL, sfb, sdamp, sdampInv) +
                        processComb(stCombL1, stCombIdxL, stCombStateL, 1, sExcL, sfb, sdamp, sdampInv) +
                        processComb(stCombL2, stCombIdxL, stCombStateL, 2, sExcL, sfb, sdamp, sdampInv) +
                        processComb(stCombL3, stCombIdxL, stCombStateL, 3, sExcL, sfb, sdamp, sdampInv) +
                        processComb(stCombL4, stCombIdxL, stCombStateL, 4, sExcL, sfb, sdamp, sdampInv) +
                        processComb(stCombL5, stCombIdxL, stCombStateL, 5, sExcL, sfb, sdamp, sdampInv)

                    val scR =
                        processComb(stCombR0, stCombIdxR, stCombStateR, 0, sExcR, sfb, sdamp, sdampInv) +
                        processComb(stCombR1, stCombIdxR, stCombStateR, 1, sExcR, sfb, sdamp, sdampInv) +
                        processComb(stCombR2, stCombIdxR, stCombStateR, 2, sExcR, sfb, sdamp, sdampInv) +
                        processComb(stCombR3, stCombIdxR, stCombStateR, 3, sExcR, sfb, sdamp, sdampInv) +
                        processComb(stCombR4, stCombIdxR, stCombStateR, 4, sExcR, sfb, sdamp, sdampInv) +
                        processComb(stCombR5, stCombIdxR, stCombStateR, 5, sExcR, sfb, sdamp, sdampInv)

                    var swL = processAllPass(stApL0, stApIdxL, 0, scL * 0.21f, 0.56f)
                    swL = processAllPass(stApL1, stApIdxL, 1, swL, 0.50f)

                    var swR = processAllPass(stApR0, stApIdxR, 0, scR * 0.21f, 0.56f)
                    swR = processAllPass(stApR1, stApIdxR, 1, swR, 0.50f)

                    // Extra wide stereo ambience blend for unmistakable stadium scale.
                    val wideMid = 0.5f * (swL + swR)
                    val wideSide = 0.5f * (swL - swR) * 1.24f
                    val stadGain = smoothStadWet * 1.18f
                    outWetL += (wideMid + wideSide) * stadGain
                    outWetR += (wideMid - wideSide) * stadGain
                }

                val totalWet = (smoothNormWet + smoothStadWet).coerceIn(0f, 0.92f)
                val dryGain = 1f - totalWet * 0.34f
                procL = sanitize(procL * dryGain + outWetL)
                procR = sanitize(procR * dryGain + outWetR)
            }

            // --- 3. Left / Right Balance & Soft-Knee Clipping Protection Limiter ---
            val outL = softLimit(sanitize(procL * smoothGainL))
            val outR = softLimit(sanitize(procR * smoothGainR))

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
        val output = sanitize(buffer[idx])
        val filtered = sanitize(output * dampInv + filterStates[slot] * damp)
        filterStates[slot] = filtered
        buffer[idx] = sanitize(input + filtered * feedback)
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
        val delayed = sanitize(buffer[idx])
        val output = sanitize(-input + delayed)
        buffer[idx] = sanitize(input + delayed * gain)
        var nextIdx = idx + 1
        if (nextIdx >= buffer.size) nextIdx = 0
        indices[slot] = nextIdx
        return output
    }

    private fun onePoleCoeff(cutoffHz: Double, sampleRate: Int): Float {
        val clamped = cutoffHz.coerceIn(20.0, sampleRate * 0.45)
        return (1.0 - exp(-2.0 * PI * clamped / sampleRate)).toFloat().coerceIn(0.0005f, 0.99f)
    }

    private fun sanitize(value: Float): Float = if (value.isFinite()) value else 0f

    private fun softLimit(sample: Float): Float {
        val s = sanitize(sample)
        val a = abs(s)
        if (a <= 0.88f) return s
        // Smooth tanh ceiling above 0.88 eliminates harsh digital clipping.
        val excess = (a - 0.88f) / 0.12f
        val compressed = 0.88f + 0.115f * tanh(excess.toDouble()).toFloat()
        return if (s < 0f) -compressed else compressed
    }

    private fun floatToPcm16(sample: Float): Short {
        val clamped = sanitize(sample).coerceIn(-1f, 1f)
        return (clamped * 32767f).toInt().toShort()
    }

    private fun updateMeters(sumSqL: Float, sumSqR: Float, peak: Float, count: Int, active: Boolean) {
        if (count <= 0) return
        val rmsL = sqrt(sanitize(sumSqL / count).coerceAtLeast(0f)).coerceIn(0f, 1f)
        val rmsR = sqrt(sanitize(sumSqR / count).coerceAtLeast(0f)).coerceIn(0f, 1f)
        val safePeak = sanitize(peak).coerceIn(0f, 1f)
        // Exponential smoothing for silky UI visualizer motion.
        meterLeftRms = if (rmsL > meterLeftRms) rmsL else meterLeftRms * 0.72f + rmsL * 0.28f
        meterRightRms = if (rmsR > meterRightRms) rmsR else meterRightRms * 0.72f + rmsR * 0.28f
        meterPeak = if (safePeak > meterPeak) safePeak else meterPeak * 0.78f + safePeak * 0.22f
        meterActive = active
    }

    private fun allocateDelayLines(sampleRate: Int) {
        val scale = sampleRate / 44_100.0
        val stereoSpread = 23

        // Normal & Slowed+Reverb tank (Freeverb-inspired mutually prime lengths).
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

        // Stadium Reverb tank (~1.65x larger mutually prime combs + wider stereo spread).
        val stadiumSpread = 53
        stCombL0 = FloatArray(max(96, (1787 * scale).toInt()))
        stCombL1 = FloatArray(max(96, (1979 * scale).toInt()))
        stCombL2 = FloatArray(max(96, (2179 * scale).toInt()))
        stCombL3 = FloatArray(max(96, (2381 * scale).toInt()))
        stCombL4 = FloatArray(max(96, (2591 * scale).toInt()))
        stCombL5 = FloatArray(max(96, (2797 * scale).toInt()))

        stCombR0 = FloatArray(max(96, ((1787 + stadiumSpread) * scale).toInt()))
        stCombR1 = FloatArray(max(96, ((1979 + stadiumSpread) * scale).toInt()))
        stCombR2 = FloatArray(max(96, ((2179 + stadiumSpread) * scale).toInt()))
        stCombR3 = FloatArray(max(96, ((2381 + stadiumSpread) * scale).toInt()))
        stCombR4 = FloatArray(max(96, ((2591 + stadiumSpread) * scale).toInt()))
        stCombR5 = FloatArray(max(96, ((2797 + stadiumSpread) * scale).toInt()))

        stApL0 = FloatArray(max(48, (773 * scale).toInt()))
        stApL1 = FloatArray(max(48, (613 * scale).toInt()))
        stApR0 = FloatArray(max(48, ((773 + stadiumSpread) * scale).toInt()))
        stApR1 = FloatArray(max(48, ((613 + stadiumSpread) * scale).toInt()))

        // Pre-delay buffer (~90 ms max covers Normal, Slowed, and Stadium modes comfortably).
        preDelayMaxSamples = max(64, (0.090 * sampleRate).toInt())
        preDelayL = FloatArray(preDelayMaxSamples)
        preDelayR = FloatArray(preDelayMaxSamples)

        // Spatial ITD + Haas micro-delay buffer (~42 ms max).
        haasMaxSamples = max(64, (0.042 * sampleRate).toInt())
        haasDelayL = FloatArray(haasMaxSamples)
        haasDelayR = FloatArray(haasMaxSamples)
    }

    private fun resetInternalStates() {
        combL0.fill(0f); combL1.fill(0f); combL2.fill(0f); combL3.fill(0f)
        combR0.fill(0f); combR1.fill(0f); combR2.fill(0f); combR3.fill(0f)
        apL0.fill(0f); apL1.fill(0f); apR0.fill(0f); apR1.fill(0f)
        combIdxL.fill(0); combIdxR.fill(0)
        combStateL.fill(0f); combStateR.fill(0f)
        apIdxL.fill(0); apIdxR.fill(0)

        stCombL0.fill(0f); stCombL1.fill(0f); stCombL2.fill(0f)
        stCombL3.fill(0f); stCombL4.fill(0f); stCombL5.fill(0f)
        stCombR0.fill(0f); stCombR1.fill(0f); stCombR2.fill(0f)
        stCombR3.fill(0f); stCombR4.fill(0f); stCombR5.fill(0f)
        stApL0.fill(0f); stApL1.fill(0f); stApR0.fill(0f); stApR1.fill(0f)
        stCombIdxL.fill(0); stCombIdxR.fill(0)
        stCombStateL.fill(0f); stCombStateR.fill(0f)
        stApIdxL.fill(0); stApIdxR.fill(0)

        preDelayL.fill(0f); preDelayR.fill(0f)
        preDelayWriteIdx = 0
        revHpfLpL = 0f; revHpfLpR = 0f
        revSendLpL = 0f; revSendLpR = 0f

        haasDelayL.fill(0f); haasDelayR.fill(0f)
        haasWriteIdx = 0
        ildStateL = 0f; ildStateR = 0f
        pinnaLpL = 0f; pinnaLpR = 0f
        surroundLpL = 0f; surroundLpR = 0f

        smoothNormWet = 0f
        smoothStadWet = 0f
        wetTailFramesRemaining = 0
    }
}
