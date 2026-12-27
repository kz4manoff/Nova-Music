package com.novamusic.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackTransitionEngineTest {

    @Test
    fun supportedPresetsAndBoundsMatchStudioProSpec() {
        assertEquals(1, TrackTransitionEngine.MIN_CROSSFADE_SECONDS)
        assertEquals(12, TrackTransitionEngine.MAX_CROSSFADE_SECONDS)
        assertEquals(5, TrackTransitionEngine.DEFAULT_CROSSFADE_SECONDS)
        assertEquals(listOf(3, 5, 8, 12), TrackTransitionEngine.SUPPORTED_CROSSFADE_SECONDS)

        assertEquals(CrossfadePreset.SHORT, CrossfadePreset.fromSeconds(3))
        assertEquals(CrossfadePreset.BALANCED, CrossfadePreset.fromSeconds(5))
        assertEquals(CrossfadePreset.SMOOTH, CrossfadePreset.fromSeconds(8))
        assertEquals(CrossfadePreset.LONG, CrossfadePreset.fromSeconds(12))
        assertNull(CrossfadePreset.fromSeconds(7))
        assertNull(CrossfadePreset.fromSeconds(1))
    }

    @Test
    fun clampCrossfadeSecondsPreservesExactRangeForPersistence() {
        assertEquals(TrackTransitionEngine.DEFAULT_CROSSFADE_SECONDS, TrackTransitionEngine.clampCrossfadeSeconds(0))
        assertEquals(TrackTransitionEngine.DEFAULT_CROSSFADE_SECONDS, TrackTransitionEngine.clampCrossfadeSeconds(-4))
        for (sec in 1..12) {
            assertEquals(sec, TrackTransitionEngine.clampCrossfadeSeconds(sec))
        }
        assertEquals(12, TrackTransitionEngine.clampCrossfadeSeconds(15))
        assertEquals(12, TrackTransitionEngine.clampCrossfadeSeconds(60))
    }

    @Test
    fun snapCrossfadeSecondsMapsLegacyValuesToPresetsCleanly() {
        assertEquals(5, TrackTransitionEngine.snapCrossfadeSeconds(0))
        assertEquals(3, TrackTransitionEngine.snapCrossfadeSeconds(1))
        assertEquals(3, TrackTransitionEngine.snapCrossfadeSeconds(2))
        assertEquals(3, TrackTransitionEngine.snapCrossfadeSeconds(3))
        assertEquals(3, TrackTransitionEngine.snapCrossfadeSeconds(4))
        assertEquals(5, TrackTransitionEngine.snapCrossfadeSeconds(5))
        assertEquals(5, TrackTransitionEngine.snapCrossfadeSeconds(6))
        assertEquals(8, TrackTransitionEngine.snapCrossfadeSeconds(7))
        assertEquals(8, TrackTransitionEngine.snapCrossfadeSeconds(8))
        assertEquals(8, TrackTransitionEngine.snapCrossfadeSeconds(9))
        assertEquals(8, TrackTransitionEngine.snapCrossfadeSeconds(10))
        assertEquals(12, TrackTransitionEngine.snapCrossfadeSeconds(11))
        assertEquals(12, TrackTransitionEngine.snapCrossfadeSeconds(12))
        assertEquals(12, TrackTransitionEngine.snapCrossfadeSeconds(20))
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
    fun computeEffectiveCrossfadeMsPreservesFullDurationAcrossOneToTwelveSeconds() {
        for (seconds in 1..12) {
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
        // 8s track with 12s requested crossfade -> capped at 35% (2800ms)
        assertEquals(
            2_800L,
            TrackTransitionEngine.computeEffectiveCrossfadeMs(
                enabled = true,
                requestedSeconds = 12,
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
                requestedSeconds = 5,
                currentDurationMs = 3_500L,
                nextDurationMs = 180_000L
            )
        )
        // Next track shorter than 4s -> crossfade skipped
        assertEquals(
            0L,
            TrackTransitionEngine.computeEffectiveCrossfadeMs(
                enabled = true,
                requestedSeconds = 5,
                currentDurationMs = 180_000L,
                nextDurationMs = 2_000L
            )
        )
    }

    @Test
    fun computeEffectiveManualCrossfadeMsClampsToRemainingTimeAndPreviewCap() {
        // Normal manual next respects configured duration
        assertEquals(
            8_000L,
            TrackTransitionEngine.computeEffectiveManualCrossfadeMs(
                enabled = true,
                requestedSeconds = 8,
                currentDurationMs = 200_000L,
                nextDurationMs = 210_000L,
                remainingMs = 90_000L
            )
        )
        // Manual next near EOF clamps cleanly to remaining outgoing audio
        assertEquals(
            2_200L,
            TrackTransitionEngine.computeEffectiveManualCrossfadeMs(
                enabled = true,
                requestedSeconds = 8,
                currentDurationMs = 200_000L,
                nextDurationMs = 210_000L,
                remainingMs = 2_200L
            )
        )
        // Under minimum overlap threshold -> skip for instant jump
        assertEquals(
            0L,
            TrackTransitionEngine.computeEffectiveManualCrossfadeMs(
                enabled = true,
                requestedSeconds = 5,
                currentDurationMs = 200_000L,
                nextDurationMs = 210_000L,
                remainingMs = 400L
            )
        )
        // Live preview caps long presets (e.g. 12s) at PREVIEW_MAX_CROSSFADE_MS (4s)
        assertEquals(
            TrackTransitionEngine.PREVIEW_MAX_CROSSFADE_MS,
            TrackTransitionEngine.computeEffectiveManualCrossfadeMs(
                enabled = true,
                requestedSeconds = 12,
                currentDurationMs = 200_000L,
                nextDurationMs = 210_000L,
                remainingMs = 120_000L,
                maxCapMs = TrackTransitionEngine.PREVIEW_MAX_CROSSFADE_MS
            )
        )
        // Live preview keeps short presets (e.g. 3s) exact instead of lengthening
        assertEquals(
            3_000L,
            TrackTransitionEngine.computeEffectiveManualCrossfadeMs(
                enabled = true,
                requestedSeconds = 3,
                currentDurationMs = 200_000L,
                nextDurationMs = 210_000L,
                remainingMs = 120_000L,
                maxCapMs = TrackTransitionEngine.PREVIEW_MAX_CROSSFADE_MS
            )
        )
    }

    @Test
    fun equalPowerCurveOverlapsSimultaneouslyAndPreservesConstantPower() {
        val start = TrackTransitionEngine.computeEqualPowerGains(0f, masterVolume = 1f)
        assertEquals(1f, start.outgoing, 1e-4f)
        assertEquals(0f, start.incoming, 1e-4f)

        val end = TrackTransitionEngine.computeEqualPowerGains(1f, masterVolume = 1f)
        assertEquals(0f, end.outgoing, 1e-4f)
        assertEquals(1f, end.incoming, 1e-4f)

        val interiorSteps = listOf(0.15f, 0.25f, 0.5f, 0.75f, 0.85f)
        for (p in interiorSteps) {
            val g = TrackTransitionEngine.computeEqualPowerGains(p, masterVolume = 1f)
            // Genuine simultaneous overlap inside (0, 1)
            assertTrue("Expected outgoing > 0 at progress=$p", g.outgoing > 0f)
            assertTrue("Expected incoming > 0 at progress=$p", g.incoming > 0f)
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
    fun shouldSkipCrossfadeForSameTrackGuardsDuplicateOrRepeatOne() {
        assertTrue(TrackTransitionEngine.shouldSkipCrossfadeForSameTrack("101", "101"))
        assertFalse(
            TrackTransitionEngine.shouldSkipCrossfadeForSameTrack(
                outgoingMediaId = "101",
                incomingMediaId = "101",
                allowSameTrackCrossfade = true
            )
        )
        assertFalse(TrackTransitionEngine.shouldSkipCrossfadeForSameTrack("101", "102"))
        assertFalse(TrackTransitionEngine.shouldSkipCrossfadeForSameTrack(null, "102"))
        assertFalse(TrackTransitionEngine.shouldSkipCrossfadeForSameTrack("101", ""))
    }

    @Test
    fun shouldPreBufferAndShouldStartEnforcePlaybackAndSameTrackGuards() {
        // Ready inside prebuffer lead window (5000ms + 1800ms = 6800ms)
        assertTrue(
            TrackTransitionEngine.shouldPreBufferNext(
                enabled = true,
                effectiveCrossfadeMs = 5_000L,
                remainingMs = 6_200L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isAlreadyPreparingOrActive = false
            )
        )
        // Too early for local lead window
        assertFalse(
            TrackTransitionEngine.shouldPreBufferNext(
                enabled = true,
                effectiveCrossfadeMs = 5_000L,
                remainingMs = 9_000L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isAlreadyPreparingOrActive = false
            )
        )
        // Within remote prebuffer lead window (5000ms + 6000ms = 11000ms)
        assertTrue(
            TrackTransitionEngine.shouldPreBufferNext(
                enabled = true,
                effectiveCrossfadeMs = 5_000L,
                remainingMs = 10_500L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isAlreadyPreparingOrActive = false,
                prebufferLeadMs = TrackTransitionEngine.REMOTE_PREBUFFER_LEAD_MS
            )
        )
        // Same track blocks both pre-buffer and start
        assertFalse(
            TrackTransitionEngine.shouldPreBufferNext(
                enabled = true,
                effectiveCrossfadeMs = 5_000L,
                remainingMs = 4_000L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isAlreadyPreparingOrActive = false,
                isSameTrack = true
            )
        )
        assertFalse(
            TrackTransitionEngine.shouldStartCrossfade(
                enabled = true,
                effectiveCrossfadeMs = 5_000L,
                remainingMs = 2_000L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isTransitionActive = false,
                isSameTrack = true
            )
        )
        // Repeat One blocks start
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
        // Paused blocks start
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
        // Valid auto transition (works with Shuffle & Repeat All when hasNextTrack is true)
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
    fun shouldApplyManualNextCrossfadeChecksAllEligibilityGuards() {
        assertTrue(
            TrackTransitionEngine.shouldApplyManualNextCrossfade(
                enabled = true,
                requestedSeconds = 5,
                hasNextPlayableTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isRemoteStream = false,
                isSameTrack = false,
                effectiveCrossfadeMs = 5_000L
            )
        )
        // Disabled
        assertFalse(
            TrackTransitionEngine.shouldApplyManualNextCrossfade(
                enabled = false,
                requestedSeconds = 5,
                hasNextPlayableTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isRemoteStream = false,
                isSameTrack = false,
                effectiveCrossfadeMs = 5_000L
            )
        )
        // No next track
        assertFalse(
            TrackTransitionEngine.shouldApplyManualNextCrossfade(
                enabled = true,
                requestedSeconds = 5,
                hasNextPlayableTrack = false,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isRemoteStream = false,
                isSameTrack = false,
                effectiveCrossfadeMs = 5_000L
            )
        )
        // Repeat One
        assertFalse(
            TrackTransitionEngine.shouldApplyManualNextCrossfade(
                enabled = true,
                requestedSeconds = 5,
                hasNextPlayableTrack = true,
                isRepeatOne = true,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isRemoteStream = false,
                isSameTrack = false,
                effectiveCrossfadeMs = 5_000L
            )
        )
        // Remote stream
        assertFalse(
            TrackTransitionEngine.shouldApplyManualNextCrossfade(
                enabled = true,
                requestedSeconds = 5,
                hasNextPlayableTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isRemoteStream = true,
                isSameTrack = false,
                effectiveCrossfadeMs = 5_000L
            )
        )
        // Same track
        assertFalse(
            TrackTransitionEngine.shouldApplyManualNextCrossfade(
                enabled = true,
                requestedSeconds = 5,
                hasNextPlayableTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isRemoteStream = false,
                isSameTrack = true,
                effectiveCrossfadeMs = 5_000L
            )
        )
        // Ultra-short effective duration
        assertFalse(
            TrackTransitionEngine.shouldApplyManualNextCrossfade(
                enabled = true,
                requestedSeconds = 5,
                hasNextPlayableTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isRemoteStream = false,
                isSameTrack = false,
                effectiveCrossfadeMs = 450L
            )
        )
        // Paused
        assertFalse(
            TrackTransitionEngine.shouldApplyManualNextCrossfade(
                enabled = true,
                requestedSeconds = 5,
                hasNextPlayableTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = false,
                isRemoteStream = false,
                isSameTrack = false,
                effectiveCrossfadeMs = 5_000L
            )
        )
        // Stop after current track sleep timer
        assertFalse(
            TrackTransitionEngine.shouldApplyManualNextCrossfade(
                enabled = true,
                requestedSeconds = 5,
                hasNextPlayableTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = true,
                isPlaying = true,
                isRemoteStream = false,
                isSameTrack = false,
                effectiveCrossfadeMs = 5_000L
            )
        )
    }

    @Test
    fun resolveTransitionOwnerEnforcesStrictVolumeExclusivity() {
        assertEquals(
            VolumeTransitionOwner.SMART_CROSSFADE,
            TrackTransitionEngine.resolveTransitionOwner(
                isCrossfadeActive = true,
                isFadePreviewActive = true,
                hasActiveTrackFade = true
            )
        )
        assertEquals(
            VolumeTransitionOwner.FADE_PREVIEW,
            TrackTransitionEngine.resolveTransitionOwner(
                isCrossfadeActive = false,
                isFadePreviewActive = true,
                hasActiveTrackFade = true
            )
        )
        assertEquals(
            VolumeTransitionOwner.TRACK_FADE,
            TrackTransitionEngine.resolveTransitionOwner(
                isCrossfadeActive = false,
                isFadePreviewActive = false,
                hasActiveTrackFade = true
            )
        )
        assertEquals(
            VolumeTransitionOwner.MANUAL,
            TrackTransitionEngine.resolveTransitionOwner(
                isCrossfadeActive = false,
                isFadePreviewActive = false,
                hasActiveTrackFade = false
            )
        )
    }

    @Test
    fun activeTransitionTrackerHandlesAdvancePauseResumeCancelAndTriggerMetadata() {
        val tracker = TrackTransitionEngine.ActiveTransitionTracker(
            effectiveDurationMs = 4_000L,
            outgoingMediaId = "1",
            incomingMediaId = "2",
            incomingQueueIndex = 1,
            isManualTrigger = true,
            triggerId = 7L
        )
        assertTrue(tracker.isManualTrigger)
        assertEquals(7L, tracker.triggerId)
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

        // Rapid track switching cancels older transition cleanly
        val cancelledTracker = TrackTransitionEngine.ActiveTransitionTracker(
            effectiveDurationMs = 4_000L,
            outgoingMediaId = "2",
            incomingMediaId = "3",
            incomingQueueIndex = 2,
            isManualTrigger = true,
            triggerId = 8L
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
