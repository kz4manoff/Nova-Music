package com.novamusic.player.audio

import com.novamusic.player.data.model.SmartSilenceScope
import com.novamusic.player.data.model.SmartSilenceSensitivity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SmartSilenceAnalyzerTest {

    private val sampleRate = 48_000
    private val channels = 2

    private fun generateSilence(durationMs: Int): FloatArray {
        val frames = (sampleRate * durationMs) / 1000
        return FloatArray(frames * channels)
    }

    private fun generateTone(durationMs: Int, amplitude: Float, freqHz: Double = 440.0): FloatArray {
        val frames = (sampleRate * durationMs) / 1000
        val out = FloatArray(frames * channels)
        for (f in 0 until frames) {
            val sample = (sin(2.0 * PI * freqHz * f / sampleRate) * amplitude).toFloat()
            val base = f * channels
            for (ch in 0 until channels) {
                out[base + ch] = sample
            }
        }
        return out
    }

    private fun concat(vararg arrays: FloatArray): FloatArray {
        val total = arrays.sumOf { it.size }
        val result = FloatArray(total)
        var offset = 0
        for (arr in arrays) {
            System.arraycopy(arr, 0, result, offset, arr.size)
            offset += arr.size
        }
        return result
    }

    private fun runDetector(
        detector: SmartSilenceDetector,
        input: FloatArray,
        chunkSamples: Int = 2048
    ): FloatArray {
        val output = ArrayList<Float>(input.size)
        var cursor = 0
        while (cursor < input.size) {
            val count = minOf(chunkSamples, input.size - cursor)
            detector.processSamples(input, cursor, count) { buf, off, len ->
                for (i in off until (off + len)) {
                    output.add(buf[i])
                }
            }
            cursor += count
        }
        detector.flushEndOfStream { buf, off, len ->
            for (i in off until (off + len)) {
                output.add(buf[i])
            }
        }
        return output.toFloatArray()
    }

    @Test
    fun disabledDetectorPassesSamplesThroughUnchanged() {
        val detector = SmartSilenceDetector(
            sampleRateHz = sampleRate,
            channelCount = channels,
            initialConfig = SmartSilenceConfig(enabled = false)
        )
        val input = concat(generateSilence(3_000), generateTone(500, 0.4f), generateSilence(3_000))
        val output = runDetector(detector, input)

        assertEquals(0L, detector.skippedFrames)
        assertEquals(0, detector.detectedSkipSegments)
        assertArrayEquals(input, output, 0.0f)
    }

    @Test
    fun leadingSilenceIsTrimmedWhilePreservingPreRollMargin() {
        val config = SmartSilenceConfig(
            enabled = true,
            sensitivity = SmartSilenceSensitivity.MEDIUM,
            minSilenceDurationMs = 2_000,
            scope = SmartSilenceScope.ALL_TRACKS
        )
        val detector = SmartSilenceDetector(sampleRate, channels, config)
        val leadingSilence = generateSilence(3_000)
        val tone = generateTone(1_000, 0.5f)
        val input = concat(leadingSilence, tone)

        val output = runDetector(detector, input)
        val expectedPreRollFrames = (sampleRate * SmartSilenceSensitivity.MEDIUM.preRollSafetyMs) / 1000
        val expectedTotalFrames = (tone.size / channels) + expectedPreRollFrames

        assertEquals(1, detector.detectedSkipSegments)
        assertTrue("Expected significant leading silence skipped, got ${detector.skippedDurationMs}ms", detector.skippedDurationMs in 2_600L..2_900L)
        assertEquals(expectedTotalFrames, output.size / channels)
        // Verify music body ends at full expected amplitude (not muted or clipped).
        val tailMax = output.takeLast(sampleRate * channels / 2).maxOf { abs(it) }
        assertTrue("Expected full tone amplitude preserved, got $tailMax", tailMax > 0.48f)
    }

    @Test
    fun trailingSilenceIsTrimmedWhilePreservingTailPadding() {
        val config = SmartSilenceConfig(
            enabled = true,
            sensitivity = SmartSilenceSensitivity.MEDIUM,
            minSilenceDurationMs = 2_000
        )
        val detector = SmartSilenceDetector(sampleRate, channels, config)
        val tone = generateTone(1_000, 0.5f)
        val trailingSilence = generateSilence(4_500)
        val input = concat(tone, trailingSilence)

        val output = runDetector(detector, input)

        assertEquals(1, detector.detectedSkipSegments)
        assertTrue("Expected trailing dead air skipped, got ${detector.skippedDurationMs}ms", detector.skippedDurationMs > 2_000L)
        assertTrue("Output should still contain full tone plus tail margin", output.size > tone.size)
        assertTrue("Output should be substantially shorter than raw input", output.size < input.size)
    }

    @Test
    fun longMiddleSilenceIsSkippedAndResumesCleanly() {
        val config = SmartSilenceConfig(
            enabled = true,
            sensitivity = SmartSilenceSensitivity.MEDIUM,
            minSilenceDurationMs = 2_000
        )
        val detector = SmartSilenceDetector(sampleRate, channels, config)
        val intro = generateTone(1_000, 0.5f, freqHz = 330.0)
        val deadAir = generateSilence(4_500)
        val outro = generateTone(1_000, 0.5f, freqHz = 660.0)
        val input = concat(intro, deadAir, outro)

        val output = runDetector(detector, input)

        assertEquals(1, detector.detectedSkipSegments)
        assertTrue("Expected middle dead air skipped, got ${detector.skippedDurationMs}ms", detector.skippedDurationMs in 2_100L..2_600L)
        assertTrue(output.size < input.size)
        // Both intro start and outro end should retain full energy.
        val introPeak = output.take(sampleRate * channels / 2).maxOf { abs(it) }
        val outroPeak = output.takeLast(sampleRate * channels / 2).maxOf { abs(it) }
        assertTrue(introPeak > 0.48f)
        assertTrue(outroPeak > 0.48f)
    }

    @Test
    fun shortIntentionalMusicalPauseIsPreservedCompletely() {
        val config = SmartSilenceConfig(
            enabled = true,
            sensitivity = SmartSilenceSensitivity.MEDIUM,
            minSilenceDurationMs = 2_000
        )
        val detector = SmartSilenceDetector(sampleRate, channels, config)
        val partA = generateTone(800, 0.45f)
        val musicalPause = generateSilence(1_200)
        val partB = generateTone(800, 0.45f)
        val input = concat(partA, musicalPause, partB)

        val output = runDetector(detector, input)

        assertEquals(0L, detector.skippedFrames)
        assertEquals(0, detector.detectedSkipSegments)
        assertEquals(input.size, output.size)
        assertArrayEquals(input, output, 1e-6f)
    }

    @Test
    fun quietMusicalPassageIsNotMistakenForSilence() {
        val config = SmartSilenceConfig(
            enabled = true,
            sensitivity = SmartSilenceSensitivity.MEDIUM,
            minSilenceDurationMs = 1_000
        )
        val detector = SmartSilenceDetector(sampleRate, channels, config)
        // ~-42 dBFS peak / -45 dBFS RMS soft acoustic/vocal passage: above MEDIUM enter RMS (-50 dBFS).
        val quietMusic = generateTone(3_500, amplitude = 0.008f, freqHz = 261.63)

        val output = runDetector(detector, quietMusic)

        assertEquals(0L, detector.skippedFrames)
        assertEquals(0, detector.detectedSkipSegments)
        assertEquals(quietMusic.size, output.size)
    }

    @Test
    fun adaptiveQuietTrackOffsetLowersEnterThresholdForSoftTracks() {
        val config = SmartSilenceConfig(
            enabled = true,
            sensitivity = SmartSilenceSensitivity.MEDIUM,
            minSilenceDurationMs = 2_000
        )
        val detector = SmartSilenceDetector(sampleRate, channels, config)
        // Feed 1.2s (~60 windows) of a quiet ambient track around -36 dBFS RMS.
        val quietTrack = generateTone(1_200, amplitude = 0.022f)
        runDetector(detector, quietTrack)

        val probeWindow = generateTone(20, amplitude = 0.004f)
        val metrics = detector.measureWindow(probeWindow, detector.windowFrames, config)
        assertTrue(
            "Expected quiet track offset to lower effectiveEnterRmsDb below ${SmartSilenceSensitivity.MEDIUM.enterRmsDb}, got ${metrics.effectiveEnterRmsDb}",
            metrics.effectiveEnterRmsDb < SmartSilenceSensitivity.MEDIUM.enterRmsDb
        )
        assertFalse(metrics.effectiveExitRmsDb <= metrics.effectiveEnterRmsDb)
    }

    @Test
    fun sensitivityLevelsAreMonotonicallyOrdered() {
        val low = SmartSilenceSensitivity.LOW
        val med = SmartSilenceSensitivity.MEDIUM
        val high = SmartSilenceSensitivity.HIGH

        assertTrue(low.enterRmsDb < med.enterRmsDb && med.enterRmsDb < high.enterRmsDb)
        assertTrue(low.exitRmsDb < med.exitRmsDb && med.exitRmsDb < high.exitRmsDb)
        assertTrue(low.enterPeakDb < med.enterPeakDb && med.enterPeakDb < high.enterPeakDb)
        assertTrue(low.preRollSafetyMs > med.preRollSafetyMs && med.preRollSafetyMs > high.preRollSafetyMs)
        assertTrue(low.tailPaddingMs > med.tailPaddingMs && med.tailPaddingMs > high.tailPaddingMs)
    }

    @Test
    fun resetTransientPreservesSkippedCountWhileResetAllClearsIt() {
        val config = SmartSilenceConfig(enabled = true, minSilenceDurationMs = 1_500)
        val detector = SmartSilenceDetector(sampleRate, channels, config)
        val input = concat(generateSilence(2_500), generateTone(500, 0.5f))
        runDetector(detector, input)

        val skippedBefore = detector.skippedFrames
        assertTrue(skippedBefore > 0L)

        detector.resetTransientState()
        assertEquals(SmartSilenceDetector.State.LEADING_CHECK, detector.state)
        assertEquals(skippedBefore, detector.skippedFrames)

        detector.resetAll()
        assertEquals(0L, detector.skippedFrames)
        assertEquals(0, detector.detectedSkipSegments)
    }

    @Test
    fun pcm16ConversionClampsAndRoundTripsAccurately() {
        assertEquals(0.toShort(), SmartSilenceDetector.normalizedFloatToPcm16(0f))
        assertEquals(Short.MAX_VALUE, SmartSilenceDetector.normalizedFloatToPcm16(1.5f))
        assertEquals((-32767).toShort(), SmartSilenceDetector.normalizedFloatToPcm16(-1.5f))
        assertEquals(0f, SmartSilenceDetector.pcm16ToNormalizedFloat(0), 1e-6f)
        assertEquals(-1f, SmartSilenceDetector.pcm16ToNormalizedFloat(Short.MIN_VALUE), 1e-5f)

        val original = 0.5f
        val encoded = SmartSilenceDetector.normalizedFloatToPcm16(original)
        val decoded = SmartSilenceDetector.pcm16ToNormalizedFloat(encoded)
        assertEquals(original, decoded, 0.0005f)
    }
}
