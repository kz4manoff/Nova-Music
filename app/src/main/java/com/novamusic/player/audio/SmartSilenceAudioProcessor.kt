package com.novamusic.player.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import kotlin.math.min

/**
 * Media3 [BaseAudioProcessor] wrapping [SmartSilenceDetector] for non-destructive,
 * real-time silence skipping directly inside ExoPlayer's [DefaultAudioSink].
 *
 * - Supports `ENCODING_PCM_16BIT` and `ENCODING_PCM_FLOAT` with exact format preservation.
 * - Bypasses compressed passthrough streams (`AC3`, `DTS`, etc.) safely.
 * - Runs a near-zero-cost passthrough copy when disabled so toggling ON/OFF takes effect
 *   instantly mid-track without tearing down the audio session or Equalizer.
 * - Reports exact skipped frame counts via [getSkippedFrames] so [DefaultAudioSink] keeps
 *   ExoPlayer playback position and seekbar aligned accurately.
 */
@OptIn(UnstableApi::class)
class SmartSilenceAudioProcessor(
    initialConfig: SmartSilenceConfig = SmartSilenceConfig()
) : BaseAudioProcessor() {

    @Volatile
    private var config: SmartSilenceConfig = initialConfig

    @Volatile
    private var detector: SmartSilenceDetector? = null

    private var encoding: Int = C.ENCODING_INVALID
    private var bytesPerSample: Int = 2
    private var inputFloatScratch = FloatArray(2048)
    private var pendingEmitBuffer = FloatArray(4096)
    private var pendingEmitSamples = 0

    fun updateConfig(newConfig: SmartSilenceConfig) {
        config = newConfig
        detector?.updateConfig(newConfig)
    }

    fun isEnabled(): Boolean = config.enabled

    fun getSkippedFrames(): Long = detector?.skippedFrames ?: 0L

    fun getSkippedDurationMs(): Long = detector?.skippedDurationMs ?: 0L

    fun getDetectedSkipSegments(): Int = detector?.detectedSkipSegments ?: 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            encoding = C.ENCODING_INVALID
            detector = null
            return AudioProcessor.AudioFormat.NOT_SET
        }
        encoding = enc
        bytesPerSample = if (enc == C.ENCODING_PCM_FLOAT) 4 else 2
        detector = SmartSilenceDetector(
            sampleRateHz = inputAudioFormat.sampleRate,
            channelCount = inputAudioFormat.channelCount,
            initialConfig = config
        )
        pendingEmitSamples = 0
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remainingBytes = inputBuffer.remaining()
        if (remainingBytes == 0) return

        val activeDetector = detector
        if (activeDetector == null || !config.enabled || encoding == C.ENCODING_INVALID) {
            val out = replaceOutputBuffer(remainingBytes)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val sampleCount = remainingBytes / bytesPerSample
        if (sampleCount <= 0) return

        ensureInputScratch(sampleCount)
        if (encoding == C.ENCODING_PCM_16BIT) {
            for (i in 0 until sampleCount) {
                inputFloatScratch[i] = SmartSilenceDetector.pcm16ToNormalizedFloat(inputBuffer.short)
            }
        } else {
            for (i in 0 until sampleCount) {
                inputFloatScratch[i] = inputBuffer.float
            }
        }

        // Handle any trailing odd byte safely if stream wasn't sample-aligned.
        if (inputBuffer.hasRemaining()) {
            inputBuffer.position(inputBuffer.limit())
        }

        pendingEmitSamples = 0
        activeDetector.processSamples(inputFloatScratch, 0, sampleCount) { buf, off, count ->
            appendPendingOutput(buf, off, count)
        }
        flushPendingOutput()
    }

    override fun onQueueEndOfStream() {
        val activeDetector = detector ?: return
        if (!config.enabled || encoding == C.ENCODING_INVALID) return
        pendingEmitSamples = 0
        activeDetector.flushEndOfStream { buf, off, count ->
            appendPendingOutput(buf, off, count)
        }
        flushPendingOutput()
    }

    override fun onFlush() {
        pendingEmitSamples = 0
        detector?.resetTransientState()
    }

    override fun onReset() {
        pendingEmitSamples = 0
        detector?.resetAll()
        detector = null
        encoding = C.ENCODING_INVALID
    }

    private fun appendPendingOutput(buffer: FloatArray, offset: Int, count: Int) {
        if (count <= 0) return
        val needed = pendingEmitSamples + count
        if (pendingEmitBuffer.size < needed) {
            val nextSize = maxOf(needed, pendingEmitBuffer.size * 2)
            val expanded = FloatArray(nextSize)
            System.arraycopy(pendingEmitBuffer, 0, expanded, 0, pendingEmitSamples)
            pendingEmitBuffer = expanded
        }
        System.arraycopy(buffer, offset, pendingEmitBuffer, pendingEmitSamples, count)
        pendingEmitSamples = needed
    }

    private fun flushPendingOutput() {
        if (pendingEmitSamples <= 0) return
        val out = replaceOutputBuffer(pendingEmitSamples * bytesPerSample)
        if (encoding == C.ENCODING_PCM_16BIT) {
            for (i in 0 until pendingEmitSamples) {
                out.putShort(SmartSilenceDetector.normalizedFloatToPcm16(pendingEmitBuffer[i]))
            }
        } else {
            for (i in 0 until pendingEmitSamples) {
                out.putFloat(pendingEmitBuffer[i])
            }
        }
        out.flip()
        pendingEmitSamples = 0
    }

    private fun ensureInputScratch(sampleCount: Int) {
        if (inputFloatScratch.size < sampleCount) {
            val nextSize = maxOf(sampleCount, min(inputFloatScratch.size * 2, sampleCount + 4096))
            inputFloatScratch = FloatArray(nextSize)
        }
    }
}

/**
 * Custom [DefaultAudioSink.AudioProcessorChain] routing PCM audio through
 * [SmartSilenceAudioProcessor] first and [SonicAudioProcessor] second so speed/pitch
 * handling remains intact while [DefaultAudioSink] tracks skipped silence frames accurately.
 */
@OptIn(UnstableApi::class)
class SmartSilenceAudioProcessorChain(
    val smartSilenceProcessor: SmartSilenceAudioProcessor,
    val audioEffectsProcessor: NovaAudioEffectsProcessor? = null,
    private val sonicProcessor: SonicAudioProcessor = SonicAudioProcessor()
) : DefaultAudioSink.AudioProcessorChain {

    private val processors: Array<AudioProcessor> = if (audioEffectsProcessor != null) {
        arrayOf(smartSilenceProcessor, audioEffectsProcessor, sonicProcessor)
    } else {
        arrayOf(smartSilenceProcessor, sonicProcessor)
    }

    override fun getAudioProcessors(): Array<AudioProcessor> = processors

    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        sonicProcessor.setSpeed(playbackParameters.speed)
        sonicProcessor.setPitch(playbackParameters.pitch)
        return playbackParameters
    }

    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
        // Smart Silence Removal is controlled strictly via NOVA MUSIC's SmartSilenceConfig
        // so ExoPlayer's legacy skip-silence flag can never trigger conflicting double-skipping.
        return smartSilenceProcessor.isEnabled()
    }

    override fun getMediaDuration(playoutDuration: Long): Long =
        sonicProcessor.getMediaDuration(playoutDuration)

    override fun getSkippedOutputFrameCount(): Long =
        smartSilenceProcessor.getSkippedFrames()
}
