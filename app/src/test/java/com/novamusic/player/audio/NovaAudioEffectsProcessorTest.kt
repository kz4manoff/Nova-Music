package com.novamusic.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class NovaAudioEffectsProcessorTest {

    private fun makeStereoFloatBuffer(left: FloatArray, right: FloatArray): ByteBuffer {
        val frames = left.size
        val buf = ByteBuffer.allocateDirect(frames * 8).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            buf.putFloat(left[i])
            buf.putFloat(right[i])
        }
        buf.flip()
        return buf
    }

    private fun readStereoFloatBuffer(buf: ByteBuffer): Pair<FloatArray, FloatArray> {
        val frames = buf.remaining() / 8
        val outL = FloatArray(frames)
        val outR = FloatArray(frames)
        for (i in 0 until frames) {
            outL[i] = buf.getFloat()
            outR[i] = buf.getFloat()
        }
        return outL to outR
    }

    private fun rms(samples: FloatArray, start: Int = 0, end: Int = samples.size): Float {
        var sum = 0.0
        val count = (end - start).coerceAtLeast(1)
        for (i in start until end) {
            sum += samples[i] * samples[i]
        }
        return sqrt(sum / count).toFloat()
    }

    @Test
    fun bypassReturnsExactSignalWhenEffectsDisabled() {
        val proc = NovaAudioEffectsProcessor(
            initialReverb = ReverbConfig(enabled = false),
            initialSpatial = SpatialConfig(enabled = false),
            initialEnabled = true
        )
        proc.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT))
        proc.flush()

        val n = 1024
        val inL = FloatArray(n) { i -> (sin(2.0 * PI * 440.0 * i / 44_100.0) * 0.4).toFloat() }
        val inR = FloatArray(n) { i -> (sin(2.0 * PI * 660.0 * i / 44_100.0) * 0.4).toFloat() }
        proc.queueInput(makeStereoFloatBuffer(inL, inR))
        val (outL, outR) = readStereoFloatBuffer(proc.output)

        assertEquals(n, outL.size)
        for (i in 0 until n) {
            assertEquals(inL[i], outL[i], 0.00001f)
            assertEquals(inR[i], outR[i], 0.00001f)
        }
    }

    @Test
    fun spatialAudioCreatesDistinctStereoWidthWithoutClippingOrNaN() {
        val proc = NovaAudioEffectsProcessor(
            initialReverb = ReverbConfig(enabled = false),
            initialSpatial = SpatialConfig.fromPreset(SpatialPreset.SURROUND, enabled = true),
            initialEnabled = true
        )
        proc.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        proc.flush()

        val n = 4096
        val inL = FloatArray(n) { i -> (sin(2.0 * PI * 440.0 * i / 48_000.0) * 0.55).toFloat() }
        val inR = FloatArray(n) { i -> (sin(2.0 * PI * 550.0 * i / 48_000.0) * 0.25).toFloat() }
        proc.queueInput(makeStereoFloatBuffer(inL, inR))
        val (outL, outR) = readStereoFloatBuffer(proc.output)

        var maxPeak = 0f
        var diffSum = 0.0
        for (i in 0 until n) {
            assertTrue(outL[i].isFinite() && outR[i].isFinite())
            maxPeak = maxOf(maxPeak, abs(outL[i]), abs(outR[i]))
            diffSum += abs(outL[i] - inL[i])
        }
        assertTrue("Output must stay below digital clip ceiling", maxPeak <= 1.0f)
        assertTrue("Spatial DSP must measurably transform stereo signal", diffSum / n > 0.01)
    }

    @Test
    fun stadiumReverbProducesLongerWiderTailThanNormalReverb() {
        fun renderImpulseTail(mode: ReverbMode): Pair<Float, Float> {
            val sr = 44_100
            val cfg = ReverbConfig(
                enabled = true,
                mode = mode,
                preset = ReverbPreset.ROOM,
                intensity = 0.85f,
                roomSize = 0.35f,
                decayTimeSec = 1.0f,
                wetDryMix = 0.65f,
                stadiumRoomSize = 0.96f,
                stadiumDecaySec = 7.0f,
                stadiumWetDryMix = 0.65f,
                stadiumIntensity = 0.85f
            )
            val proc = NovaAudioEffectsProcessor(cfg, SpatialConfig(enabled = false), initialEnabled = true)
            proc.configure(AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_FLOAT))
            proc.flush()

            val totalFrames = sr // 1.0 second
            val inL = FloatArray(totalFrames)
            val inR = FloatArray(totalFrames)
            inL[0] = 0.8f
            inR[0] = 0.6f
            proc.queueInput(makeStereoFloatBuffer(inL, inR))
            val (outL, outR) = readStereoFloatBuffer(proc.output)

            val tailRms = rms(outL, sr / 2, totalFrames)
            var widthEnergy = 0.0
            for (i in sr / 2 until totalFrames) {
                widthEnergy += abs(outL[i] - outR[i])
            }
            return tailRms to (widthEnergy / (sr / 2)).toFloat()
        }

        val (normalTail, _) = renderImpulseTail(ReverbMode.NORMAL_REVERB)
        val (stadiumTail, stadiumStereoDiff) = renderImpulseTail(ReverbMode.STADIUM_REVERB)
        assertTrue("Stadium reverb tail ($stadiumTail) must exceed normal room tail ($normalTail)", stadiumTail > normalTail)
        assertTrue("Stadium reverb must preserve wide stereo ambience", stadiumStereoDiff > 0.0001f)
    }

    @Test
    fun processorSanitizesNaNAndInfinityAcrossSampleRates() {
        val sampleRates = listOf(44_100, 48_000, 96_000)
        sampleRates.forEach { sr ->
            val proc = NovaAudioEffectsProcessor(
                initialReverb = ReverbConfig(enabled = true, mode = ReverbMode.SLOWED_REVERB),
                initialSpatial = SpatialConfig.fromPreset(SpatialPreset.HEADPHONES, enabled = true),
                initialEnabled = true
            )
            proc.configure(AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_FLOAT))
            proc.flush()

            val n = 2048
            val inL = FloatArray(n) { i ->
                when {
                    i == 10 -> Float.NaN
                    i == 20 -> Float.POSITIVE_INFINITY
                    i == 30 -> Float.NEGATIVE_INFINITY
                    else -> (sin(2.0 * PI * 220.0 * i / sr) * 0.9).toFloat()
                }
            }
            val inR = inL.copyOf()
            proc.queueInput(makeStereoFloatBuffer(inL, inR))
            val (outL, outR) = readStereoFloatBuffer(proc.output)

            for (i in 0 until n) {
                assertTrue("Sample rate $sr produced non-finite output", outL[i].isFinite() && outR[i].isFinite())
                assertTrue(abs(outL[i]) <= 1.0f && abs(outR[i]) <= 1.0f)
            }
        }
    }
}
