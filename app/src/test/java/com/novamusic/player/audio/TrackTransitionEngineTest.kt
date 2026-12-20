package com.novamusic.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackTransitionEngineTest {

    @Test
    fun supportedCrossfadeDurationsMatchSpec() {
        assertEquals(listOf(2, 4, 6, 8, 10), TrackTransitionEngine.SUPPORTED_CROSSFADE_SECONDS)
    }

    @Test
    fun snapCrossfadeSecondsMapsLegacyValuesCleanly() {
        assertEquals(4, TrackTransitionEngine.snapCrossfadeSeconds(0))
        assertEquals(2, TrackTransitionEngine.snapCrossfadeSeconds(1))
        assertEquals(2, TrackTransitionEngine.snapCrossfadeSeconds(2))
        assertEquals(2, TrackTransitionEngine.snapCrossfadeSeconds(3))
        assertEquals(4, TrackTransitionEngine.snapCrossfadeSeconds(4))
        assertEquals(6, TrackTransitionEngine.snapCrossfadeSeconds(6))
        assertEquals(8, TrackTransitionEngine.snapCrossfadeSeconds(8))
        assertEquals(10, TrackTransitionEngine.snapCrossfadeSeconds(10))
        assertEquals(10, TrackTransitionEngine.snapCrossfadeSeconds(15))
    }

    @Test
    fun computeEffectiveCrossfadeMsReturnsZeroWhenDisabledOrZeroSeconds() {
        assertEquals(
            0L,
            TrackTransitionEngine.computeEffectiveCrossfadeMs(
                enabled = false,
                requestedSeconds = 6,
                currentDurationMs = 180_000L,
                nextDurationMs = 200_000L
            )
        )
        assertEquals(
            0L,
            TrackTransitionEngine.computeEffectiveCrossfadeMs(
                enabled = true,
                requestedSeconds = 0,
                currentDurationMs = 180_000L,
                nextDurationMs = 200_000L
            )
        )
    }

    @Test
    fun computeEffectiveCrossfadeMsPreservesFullDurationOnNormalTracks() {
        for (seconds in TrackTransitionEngine.SUPPORTED_CROSSFADE_SECONDS) {
            assertEquals(
                seconds * 1_000L,
                TrackTransitionEngine.computeEffectiveCrossfadeMs(
                    enabled = true,
                    requestedSeconds = seconds,
                    currentDurationMs = 210_000L,
                    nextDurationMs = 195_000L
                )
            )
        }
    }

    @Test
    fun computeEffectiveCrossfadeMsScalesDownOrSkipsShortTracks() {
        // 8s track with 10s requested crossfade -> capped at 35% (2800ms)
        assertEquals(
            2_800L,
            TrackTransitionEngine.computeEffectiveCrossfadeMs(
                enabled = true,
                requestedSeconds = 10,
                currentDurationMs = 8_000L,
                nextDurationMs = 180_000L
            )
        )
        // Next track shorter than current -> capped by next track's 35%
        assertEquals(
            2_100L,
            TrackTransitionEngine.computeEffectiveCrossfadeMs(
                enabled = true,
                requestedSeconds = 8,
                currentDurationMs = 180_000L,
                nextDurationMs = 6_000L
            )
        )
        // Track shorter than 4s -> crossfade skipped
        assertEquals(
            0L,
            TrackTransitionEngine.computeEffectiveCrossfadeMs(
                enabled = true,
                requestedSeconds = 4,
                currentDurationMs = 3_500L,
                nextDurationMs = 180_000L
            )
        )
        // Next track shorter than 4s -> crossfade skipped
        assertEquals(
            0L,
            TrackTransitionEngine.computeEffectiveCrossfadeMs(
                enabled = true,
                requestedSeconds = 4,
                currentDurationMs = 180_000L,
                nextDurationMs = 2_000L
            )
        )
    }

    @Test
    fun equalPowerCurvePreservesConstantPowerAndRespectsMasterVolume() {
        val start = TrackTransitionEngine.computeEqualPowerGains(0f, masterVolume = 1f)
        assertEquals(1f, start.outgoing, 1e-4f)
        assertEquals(0f, start.incoming, 1e-4f)

        val end = TrackTransitionEngine.computeEqualPowerGains(1f, masterVolume = 1f)
        assertEquals(0f, end.outgoing, 1e-4f)
        assertEquals(1f, end.incoming, 1e-4f)

        val steps = listOf(0f, 0.2f, 0.35f, 0.5f, 0.7f, 0.85f, 1f)
        for (p in steps) {
            val g = TrackTransitionEngine.computeEqualPowerGains(p, masterVolume = 1f)
            val powerSum = g.outgoing * g.outgoing + g.incoming * g.incoming
            assertEquals("Expected constant equal power at progress=$p", 1f, powerSum, 1e-4f)
        }

        // ReplayGain master volume scaling (e.g., 0.75)
        val scaled = TrackTransitionEngine.computeEqualPowerGains(0.5f, masterVolume = 0.75f)
        val unscaled = TrackTransitionEngine.computeEqualPowerGains(0.5f, masterVolume = 1f)
        assertEquals(unscaled.outgoing * 0.75f, scaled.outgoing, 1e-4f)
        assertEquals(unscaled.incoming * 0.75f, scaled.incoming, 1e-4f)
    }

    @Test
    fun shouldPreBufferAndShouldStartEnforcePlaybackGuards() {
        // Ready inside prebuffer lead window (4000ms + 1600ms = 5600ms)
        assertTrue(
            TrackTransitionEngine.shouldPreBufferNext(
                enabled = true,
                effectiveCrossfadeMs = 4_000L,
                remainingMs = 5_200L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isAlreadyPreparingOrActive = false
            )
        )
        // Too early
        assertFalse(
            TrackTransitionEngine.shouldPreBufferNext(
                enabled = true,
                effectiveCrossfadeMs = 4_000L,
                remainingMs = 8_000L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isAlreadyPreparingOrActive = false
            )
        )
        // Repeat One blocks both pre-buffer and start
        assertFalse(
            TrackTransitionEngine.shouldStartCrossfade(
                enabled = true,
                effectiveCrossfadeMs = 4_000L,
                remainingMs = 2_000L,
                hasNextTrack = true,
                isRepeatOne = true,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isTransitionActive = false
            )
        )
        // Sleep timer stopAfterCurrentTrack blocks start
        assertFalse(
            TrackTransitionEngine.shouldStartCrossfade(
                enabled = true,
                effectiveCrossfadeMs = 4_000L,
                remainingMs = 2_000L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = true,
                isPlaying = true,
                isTransitionActive = false
            )
        )
        // No next track blocks start
        assertFalse(
            TrackTransitionEngine.shouldStartCrossfade(
                enabled = true,
                effectiveCrossfadeMs = 4_000L,
                remainingMs = 2_000L,
                hasNextTrack = false,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isTransitionActive = false
            )
        )
        // Paused or already active blocks start
        assertFalse(
            TrackTransitionEngine.shouldStartCrossfade(
                enabled = true,
                effectiveCrossfadeMs = 4_000L,
                remainingMs = 2_000L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = false,
                isTransitionActive = false
            )
        )
        assertTrue(
            TrackTransitionEngine.shouldStartCrossfade(
                enabled = true,
                effectiveCrossfadeMs = 4_000L,
                remainingMs = 3_900L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isTransitionActive = false
            )
        )
    }

    @Test
    fun activeTransitionTrackerHandlesAdvancePauseResumeAndCancel() {
        val tracker = TrackTransitionEngine.ActiveTransitionTracker(
            effectiveDurationMs = 4_000L,
            outgoingMediaId = "1",
            incomingMediaId = "2",
            incomingQueueIndex = 1
        )
        assertEquals(0f, tracker.progress, 1e-4f)
        assertEquals(0.25f, tracker.advance(1_000L), 1e-4f)

        tracker.pause()
        assertTrue(tracker.isPaused)
        assertEquals(0.25f, tracker.advance(2_000L), 1e-4f)

        tracker.resume()
        assertFalse(tracker.isPaused)
        assertEquals(0.75f, tracker.advance(2_000L), 1e-4f)
        assertFalse(tracker.isCompleted)

        assertEquals(1.0f, tracker.advance(2_000L), 1e-4f)
        assertTrue(tracker.isCompleted)

        val cancelledTracker = TrackTransitionEngine.ActiveTransitionTracker(
            effectiveDurationMs = 4_000L,
            outgoingMediaId = "2",
            incomingMediaId = "3",
            incomingQueueIndex = 2
        )
        cancelledTracker.advance(500L)
        cancelledTracker.cancel()
        assertTrue(cancelledTracker.isCancelled)
        assertEquals(500L, cancelledTracker.elapsedMs)
        cancelledTracker.advance(5_000L)
        assertEquals(500L, cancelledTracker.elapsedMs)
        assertFalse(cancelledTracker.isCompleted)
    }
}
