package com.novamusic.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossfadeControllerTest {

    @Test
    fun multipleConsecutiveTransitionsProgressCleanlyAcrossQueue() {
        val controller = CrossfadeController()
        val pairs = listOf(
            Triple("trackA", "trackB", 1),
            Triple("trackB", "trackC", 2),
            Triple("trackC", "trackD", 3)
        )
        var nowMs = 10_000L
        var lastGen = 0L

        for ((outgoing, incoming, index) in pairs) {
            val gen = controller.requestPrepare(
                outgoingMediaId = outgoing,
                incomingMediaId = incoming,
                incomingQueueIndex = index,
                isRemoteIncoming = index % 2 == 0
            )
            assertNotNull("Expected new generation for $outgoing -> $incoming", gen)
            assertTrue(gen!! > lastGen)
            lastGen = gen
            assertEquals(CrossfadeState.PREPARING, controller.state)

            assertTrue(controller.markPrepared(gen, decodedIncomingDurationMs = 180_000L))
            assertEquals(CrossfadeState.READY, controller.state)

            val started = controller.startCrossfade(
                generation = gen,
                effectiveDurationMs = 5_000L,
                isManualTrigger = false,
                nowRealtimeMs = nowMs
            )
            assertNotNull(started)
            assertEquals(CrossfadeState.CROSSFADING, controller.state)
            assertTrue(controller.consumeIncomingStart(gen))
            assertFalse(controller.consumeIncomingStart(gen))

            val midTick = controller.tick(
                generation = gen,
                nowRealtimeMs = nowMs + 2_500L,
                outgoingIsPlaying = true,
                incomingIsBuffering = false,
                outgoingEnded = false,
                masterVolume = 1f
            )
            assertNotNull(midTick)
            assertEquals(0.5f, midTick!!.progress, 1e-4f)
            assertFalse(midTick.shouldComplete)

            val endTick = controller.tick(
                generation = gen,
                nowRealtimeMs = nowMs + 5_000L,
                outgoingIsPlaying = true,
                incomingIsBuffering = false,
                outgoingEnded = false,
                masterVolume = 1f
            )
            assertNotNull(endTick)
            assertEquals(1f, endTick!!.progress, 1e-4f)
            assertTrue(endTick.shouldComplete)

            val claimed = controller.beginComplete(gen)
            assertNotNull(claimed)
            assertEquals(CrossfadeState.COMPLETING, controller.state)
            assertNull("Second completion claim must be rejected", controller.beginComplete(gen))

            controller.finishComplete(gen)
            assertEquals(CrossfadeState.IDLE, controller.state)
            assertNull(controller.session)
            assertFalse(controller.isActiveOverlap)
            nowMs += 60_000L
        }
    }

    @Test
    fun incomingStartsExactlyOnceAndNeverRestartsAfterResumeOrCompletion() {
        val controller = CrossfadeController()
        val gen = controller.requestPrepare("1", "2", 1, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(gen, 200_000L))
        assertNotNull(controller.startCrossfade(gen, 4_000L, isManualTrigger = false, nowRealtimeMs = 1_000L))

        // First start succeeds
        assertTrue(controller.consumeIncomingStart(gen))
        // Repeated attempts are rejected
        assertFalse(controller.consumeIncomingStart(gen))

        // Pause and resume must NOT re-arm incoming start latch
        controller.pause(nowRealtimeMs = 2_000L)
        assertFalse(controller.consumeIncomingStart(gen))
        assertNotNull(controller.resume(nowRealtimeMs = 5_000L))
        assertFalse(controller.consumeIncomingStart(gen))

        // Outgoing early completion also must NOT re-arm start latch
        val done = controller.tick(
            generation = gen,
            nowRealtimeMs = 6_000L,
            outgoingIsPlaying = true,
            incomingIsBuffering = false,
            outgoingEnded = true,
            masterVolume = 1f
        )
        assertTrue(done!!.shouldComplete)
        assertFalse(controller.consumeIncomingStart(gen))
    }

    @Test
    fun pauseAndResumeFreezeMonotonicClockWithoutDrift() {
        val controller = CrossfadeController()
        val gen = controller.requestPrepare("a", "b", 1, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(gen, 120_000L))
        assertNotNull(controller.startCrossfade(gen, 4_000L, isManualTrigger = false, nowRealtimeMs = 1_000L))

        // Advance 1s -> 25%
        val t1 = controller.tick(gen, 2_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.25f, t1.progress, 1e-4f)

        // Pause for 10s (real time advances 2_000 -> 12_000)
        controller.pause(2_000L)
        assertEquals(CrossfadeState.PAUSED, controller.state)
        val tPaused = controller.tick(gen, 7_000L, outgoingIsPlaying = false, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.25f, tPaused.progress, 1e-4f)
        assertFalse(tPaused.shouldComplete)
        assertFalse(tPaused.isWaitingForBuffer)

        // Resume at 12_000 -> progress must remain 25%
        val resumed = controller.resume(12_000L)
        assertNotNull(resumed)
        assertEquals(CrossfadeState.CROSSFADING, controller.state)
        val tResumed = controller.tick(gen, 12_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.25f, tResumed.progress, 1e-4f)

        // Advance another 3s (total active time = 4s) -> 100%
        val tEnd = controller.tick(gen, 15_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(1f, tEnd.progress, 1e-4f)
        assertTrue(tEnd.shouldComplete)
    }

    @Test
    fun bufferingStallHoldsCrossfadeProgressUntilRecovered() {
        val controller = CrossfadeController()
        val gen = controller.requestPrepare("local1", "remote2", 1, isRemoteIncoming = true)!!
        assertTrue(controller.markPrepared(gen, 180_000L))
        assertNotNull(controller.startCrossfade(gen, 5_000L, isManualTrigger = false, nowRealtimeMs = 10_000L))

        val t1 = controller.tick(gen, 12_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.4f, t1.progress, 1e-4f)
        assertFalse(t1.isWaitingForBuffer)

        // Incoming stalls in STATE_BUFFERING for 4 seconds
        val stall1 = controller.tick(gen, 12_500L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertTrue(stall1.isWaitingForBuffer)
        assertEquals(CrossfadeState.PAUSED, stall1.state)
        assertEquals(0.4f, stall1.progress, 1e-4f)

        val stall2 = controller.tick(gen, 16_000L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertTrue(stall2.isWaitingForBuffer)
        assertEquals(0.4f, stall2.progress, 1e-4f)
        assertFalse(stall2.shouldComplete)

        // Buffer recovers at 16_500ms -> clock resumes cleanly from 40%
        val recover = controller.tick(gen, 16_500L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertFalse(recover.isWaitingForBuffer)
        assertEquals(CrossfadeState.CROSSFADING, recover.state)
        assertEquals(0.4f, recover.progress, 1e-4f)

        // 3s after recovery -> completes cleanly
        val done = controller.tick(gen, 19_500L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(1f, done.progress, 1e-4f)
        assertTrue(done.shouldComplete)
    }

    @Test
    fun repeatedBufferingStallsAndInitialStallResumeWithoutJumpingOrOvershooting() {
        val controller = CrossfadeController()
        val gen = controller.requestPrepare("local1", "remote2", 1, isRemoteIncoming = true)!!
        assertTrue(controller.markPrepared(gen, 180_000L))
        assertNotNull(controller.startCrossfade(gen, 5_000L, isManualTrigger = false, nowRealtimeMs = 10_000L))

        // Stall 0: immediately after start, before any active tick
        val initialStall = controller.tick(gen, 10_400L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertTrue(initialStall.isWaitingForBuffer)
        assertEquals(0f, initialStall.progress, 1e-4f)
        val recover0 = controller.tick(gen, 13_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(CrossfadeState.CROSSFADING, recover0.state)
        assertEquals(0f, recover0.progress, 1e-4f)

        // Advance 2s -> 40%
        val mid1 = controller.tick(gen, 15_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.4f, mid1.progress, 1e-4f)

        // Stall 1 detected 300ms after last active tick -> must still resume at 40%
        val stall1 = controller.tick(gen, 15_300L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.4f, stall1.progress, 1e-4f)
        val recover1 = controller.tick(gen, 19_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.4f, recover1.progress, 1e-4f)

        // Advance 1s -> 60%
        val mid2 = controller.tick(gen, 20_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.6f, mid2.progress, 1e-4f)

        // User pause overlaps with buffering stall -> stays PAUSED and resumes at 60%
        controller.tick(gen, 20_250L, outgoingIsPlaying = false, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)
        val combinedStall = controller.tick(gen, 22_000L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertTrue(combinedStall.isWaitingForBuffer)
        assertEquals(0.6f, combinedStall.progress, 1e-4f)
        val recover2 = controller.tick(gen, 24_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(CrossfadeState.CROSSFADING, recover2.state)
        assertEquals(0.6f, recover2.progress, 1e-4f)

        // 1.9s after recovery -> still not complete (98%)
        val almostDone = controller.tick(gen, 25_900L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.98f, almostDone.progress, 1e-4f)
        assertFalse(almostDone.shouldComplete)

        // 2.0s after recovery -> completes cleanly at 100%
        val done = controller.tick(gen, 26_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(1f, done.progress, 1e-4f)
        assertTrue(done.shouldComplete)
    }

    @Test
    fun unclampedMonotonicClockPreventsScreenOffDrift() {
        val controller = CrossfadeController()
        val gen = controller.requestPrepare("a", "b", 1, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(gen, 180_000L))
        assertNotNull(controller.startCrossfade(gen, 4_000L, isManualTrigger = false, nowRealtimeMs = 1_000L))

        // Simulate CPU throttling / Doze skipping 2_800ms in a single coroutine wake-up
        val jumped = controller.tick(gen, 3_800L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.7f, jumped.progress, 1e-4f)
        assertFalse(jumped.shouldComplete)

        // Next wake-up 1_500ms later completes immediately without lagging behind audio
        val complete = controller.tick(gen, 5_300L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(1f, complete.progress, 1e-4f)
        assertTrue(complete.shouldComplete)
    }

    @Test
    fun outgoingEndedEarlyTriggersImmediatePromotionWithFullIncomingGain() {
        val controller = CrossfadeController()
        val gen = controller.requestPrepare("vbr_a", "track_b", 1, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(gen, 240_000L))
        assertNotNull(controller.startCrossfade(gen, 5_000L, isManualTrigger = false, nowRealtimeMs = 0L))
        assertTrue(controller.consumeIncomingStart(gen))

        val mid = controller.tick(gen, 2_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 0.84f)!!
        assertEquals(0.4f, mid.progress, 1e-4f)

        // Outgoing hits EOF early (e.g., Smart Silence trimmed tail or VBR duration estimate off)
        val earlyEnd = controller.tick(gen, 2_200L, outgoingIsPlaying = false, incomingIsBuffering = false, outgoingEnded = true, masterVolume = 0.84f)!!
        assertTrue(earlyEnd.shouldComplete)
        assertEquals(1f, earlyEnd.progress, 1e-4f)
        assertEquals(0f, earlyEnd.gains.outgoing, 1e-4f)
        assertEquals(0.84f, earlyEnd.gains.incoming, 1e-4f)
    }

    @Test
    fun prepareFailureIsMemoizedToPreventRetryLoopsAndClearedOnNewPair() {
        val controller = CrossfadeController()
        val gen1 = controller.requestPrepare("a", "corrupt", 1, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepareFailed(gen1))
        assertEquals(CrossfadeState.FAILED, controller.state)
        assertTrue(controller.isFailedFor("a", "corrupt", 1))

        // Retrying the exact same failing pair is blocked
        assertNull(controller.requestPrepare("a", "corrupt", 1, isRemoteIncoming = false))

        // Moving to a new target clears failure automatically
        controller.clearFailureIfDifferent("a", "healthy", 2)
        assertEquals(CrossfadeState.IDLE, controller.state)
        assertFalse(controller.isFailedFor("a", "corrupt", 1))

        val gen2 = controller.requestPrepare("a", "healthy", 2, isRemoteIncoming = false)
        assertNotNull(gen2)
        assertTrue(gen2!! > gen1)
        assertEquals(CrossfadeState.PREPARING, controller.state)
    }

    @Test
    fun manualSkipAndCancelInvalidateStaleGenerations() {
        val controller = CrossfadeController()
        val gen1 = controller.requestPrepare("1", "2", 1, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(gen1, 180_000L))
        assertNotNull(controller.startCrossfade(gen1, 5_000L, isManualTrigger = false, nowRealtimeMs = 0L))

        // User skips manually -> cancels active transition and advances generation
        controller.cancel(clearFailure = true)
        assertEquals(CrossfadeState.IDLE, controller.state)
        assertFalse(controller.isActiveOverlap)
        assertTrue(controller.currentGeneration > gen1)

        // All callbacks referencing the stale generation become safe no-ops
        assertFalse(controller.markPrepared(gen1, 180_000L))
        assertFalse(controller.markPrepareFailed(gen1))
        assertNull(controller.startCrossfade(gen1, 5_000L, isManualTrigger = false, nowRealtimeMs = 1_000L))
        assertFalse(controller.consumeIncomingStart(gen1))
        assertNull(controller.tick(gen1, 2_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f))
        assertNull(controller.beginComplete(gen1))
    }

    @Test
    fun queueChangesRemapOrCancelStandbyAndProtectActiveFade() {
        val controller = CrossfadeController()
        val gen1 = controller.requestPrepare("A", "B", 1, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(gen1, 180_000L))

        // User inserts track X before B -> B shifts from index 1 to index 2
        val remap = controller.onQueueChanged(listOf("A", "X", "B", "C"), preferredNextIndex = 1)
        assertEquals(CrossfadeQueueAction.UpdateIncomingIndex(2), remap)
        assertEquals(2, controller.session!!.incomingQueueIndex)

        // User removes B while standby is only prepared (not overlapping yet) -> cancel standby
        val cancelAction = controller.onQueueChanged(listOf("A", "X", "C"), preferredNextIndex = 1)
        assertEquals(CrossfadeQueueAction.CancelStandby, cancelAction)

        // Now start an active fade into C, then remove C mid-fade -> signal IncomingRemovedDuringActiveFade
        controller.cancel(clearFailure = true)
        val gen2 = controller.requestPrepare("A", "C", 2, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(gen2, 180_000L))
        assertNotNull(controller.startCrossfade(gen2, 4_000L, isManualTrigger = false, nowRealtimeMs = 0L))

        val midFadeRemoved = controller.onQueueChanged(listOf("A", "X", "D"), preferredNextIndex = 1)
        assertEquals(CrossfadeQueueAction.IncomingRemovedDuringActiveFade, midFadeRemoved)
        assertTrue(controller.isActiveOverlap)
    }

    @Test
    fun differentTrackDurationsIncludingUnknownDurationResolvedAtPrepareTime() {
        val controller = CrossfadeController()
        // Long -> Short (unknown 0ms metadata resolved to real 6_000ms decoded duration)
        val gen = controller.requestPrepare("long", "short", 1, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(gen, decodedIncomingDurationMs = 6_000L))
        assertEquals(6_000L, controller.session!!.incomingDurationMs)

        val effective = TrackTransitionEngine.computeEffectiveCrossfadeMs(
            enabled = true,
            requestedSeconds = 12,
            currentDurationMs = 240_000L,
            nextDurationMs = controller.session!!.incomingDurationMs
        )
        assertEquals(2_100L, effective) // 35% of 6_000ms
        assertNotNull(controller.startCrossfade(gen, effective, isManualTrigger = false, nowRealtimeMs = 0L))

        // Ultra-short decoded duration (< 4s) produces 0ms -> startCrossfade rejects sub-minimum
        controller.cancel(clearFailure = true)
        val genTiny = controller.requestPrepare("long", "jingle", 2, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(genTiny, decodedIncomingDurationMs = 2_500L))
        val tinyEffective = TrackTransitionEngine.computeEffectiveCrossfadeMs(
            enabled = true,
            requestedSeconds = 5,
            currentDurationMs = 240_000L,
            nextDurationMs = controller.session!!.incomingDurationMs
        )
        assertEquals(0L, tinyEffective)
        assertNull(controller.startCrossfade(genTiny, tinyEffective, isManualTrigger = false, nowRealtimeMs = 0L))
    }

    @Test
    fun disabledCrossfadeBlocksPrepareWindowAndEffectiveDuration() {
        val effective = TrackTransitionEngine.computeEffectiveCrossfadeMs(
            enabled = false,
            requestedSeconds = 8,
            currentDurationMs = 200_000L,
            nextDurationMs = 200_000L
        )
        assertEquals(0L, effective)
        assertFalse(
            TrackTransitionEngine.shouldPreBufferNext(
                enabled = false,
                effectiveCrossfadeMs = 8_000L,
                remainingMs = 5_000L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isAlreadyPreparingOrActive = false
            )
        )
        assertFalse(
            TrackTransitionEngine.shouldStartCrossfade(
                enabled = false,
                effectiveCrossfadeMs = 8_000L,
                remainingMs = 5_000L,
                hasNextTrack = true,
                isRepeatOne = false,
                stopAfterCurrentTrack = false,
                isPlaying = true,
                isTransitionActive = false
            )
        )
    }

    @Test
    fun redundantPrepareIsIgnoredWhileActiveOverlapOrSamePreparedTarget() {
        val controller = CrossfadeController()
        val gen = controller.requestPrepare("1", "2", 1, isRemoteIncoming = false)!!
        // Same target while PREPARING returns null
        assertNull(controller.requestPrepare("1", "2", 1, isRemoteIncoming = false))
        assertTrue(controller.markPrepared(gen, 180_000L))
        // Same target while READY returns null
        assertNull(controller.requestPrepare("1", "2", 1, isRemoteIncoming = false))

        assertNotNull(controller.startCrossfade(gen, 5_000L, isManualTrigger = false, nowRealtimeMs = 0L))
        // Different target cannot interrupt an active overlap unless forceReplace = true
        assertNull(controller.requestPrepare("1", "3", 2, isRemoteIncoming = false))
        val forced = controller.requestPrepare("1", "3", 2, isRemoteIncoming = false, forceReplace = true)
        assertNotNull(forced)
        assertTrue(forced!! > gen)
    }

    @Test
    fun bufferStallElapsedTracksContinuousStallAndResetsOnRecoveryAndUserPause() {
        val controller = CrossfadeController()
        val gen = controller.requestPrepare("a", "remote_b", 1, isRemoteIncoming = true)!!
        assertTrue(controller.markPrepared(gen, 180_000L))
        assertNotNull(controller.startCrossfade(gen, 5_000L, isManualTrigger = false, nowRealtimeMs = 10_000L))

        val s0 = controller.tick(gen, 11_000L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertTrue(s0.isWaitingForBuffer)
        assertEquals(0L, s0.bufferStallElapsedMs)

        val s1 = controller.tick(gen, 14_500L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertTrue(s1.isWaitingForBuffer)
        assertEquals(3_500L, s1.bufferStallElapsedMs)

        val s2 = controller.tick(gen, 19_200L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertTrue(s2.isWaitingForBuffer)
        assertEquals(8_200L, s2.bufferStallElapsedMs)

        // Recovery clears continuous stall counter back to zero.
        val recovered = controller.tick(gen, 19_500L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertFalse(recovered.isWaitingForBuffer)
        assertEquals(0L, recovered.bufferStallElapsedMs)

        // New stall followed by explicit user pause clears stall counter too.
        val newStall = controller.tick(gen, 20_000L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertTrue(newStall.isWaitingForBuffer)
        val newStall2 = controller.tick(gen, 22_000L, outgoingIsPlaying = true, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(2_000L, newStall2.bufferStallElapsedMs)

        controller.pause(22_100L)
        val pausedTick = controller.tick(gen, 25_000L, outgoingIsPlaying = false, incomingIsBuffering = true, outgoingEnded = false, masterVolume = 1f)!!
        assertFalse(pausedTick.isWaitingForBuffer)
        assertEquals(0L, pausedTick.bufferStallElapsedMs)

        val resumed = controller.resume(25_500L)!!
        assertEquals(0L, resumed.bufferStallStartedRealtimeMs)
    }

    @Test
    fun equalPowerGainCurvePreservesConstantPowerAndClampsMasterVolume() {
        val master = 0.84f
        val samples = listOf(0f, 0.1f, 0.25f, 0.5f, 0.75f, 0.9f, 1f)
        for (p in samples) {
            val g = TrackTransitionEngine.computeEqualPowerGains(p, master)
            val powerSum = g.outgoing * g.outgoing + g.incoming * g.incoming
            assertEquals(master * master, powerSum, 1e-3f)
            assertTrue(g.outgoing in 0f..master)
            assertTrue(g.incoming in 0f..master)
        }
        val start = TrackTransitionEngine.computeEqualPowerGains(0f, master)
        assertEquals(master, start.outgoing, 1e-4f)
        assertEquals(0f, start.incoming, 1e-4f)

        val end = TrackTransitionEngine.computeEqualPowerGains(1f, master)
        assertEquals(0f, end.outgoing, 1e-4f)
        assertEquals(master, end.incoming, 1e-4f)
    }

    @Test
    fun rapidPrepareCancelCyclesLeaveNoStaleGenerationActive() {
        val controller = CrossfadeController()
        val staleGens = mutableListOf<Long>()
        for (i in 1..6) {
            val g = controller.requestPrepare("track_$i", "track_${i + 1}", i, isRemoteIncoming = i % 2 == 0, forceReplace = true)
            assertNotNull(g)
            staleGens.add(g!!)
            if (i < 6) {
                controller.cancel(clearFailure = true)
            }
        }
        val activeGen = staleGens.removeAt(staleGens.lastIndex)
        for (stale in staleGens) {
            assertFalse(controller.markPrepared(stale, 180_000L))
            assertFalse(controller.markPrepareFailed(stale))
            assertNull(controller.startCrossfade(stale, 5_000L, isManualTrigger = true, nowRealtimeMs = 0L))
            assertFalse(controller.consumeIncomingStart(stale))
            assertNull(controller.beginComplete(stale))
        }
        assertTrue(controller.markPrepared(activeGen, 180_000L))
        assertNotNull(controller.startCrossfade(activeGen, 4_000L, isManualTrigger = true, nowRealtimeMs = 1_000L))
        assertTrue(controller.consumeIncomingStart(activeGen))
        assertFalse(controller.consumeIncomingStart(activeGen))
    }

    @Test
    fun outgoingEndOfMediaItemPromotesOnceWithoutPausingIncoming() {
        val controller = CrossfadeController()
        val gen = controller.requestPrepare("out", "in", 1, isRemoteIncoming = false)!!
        assertTrue(controller.markPrepared(gen, 210_000L))
        assertNotNull(controller.startCrossfade(gen, 5_000L, isManualTrigger = false, nowRealtimeMs = 5_000L))
        assertTrue(controller.consumeIncomingStart(gen))

        // Advance partway through crossfade
        val mid = controller.tick(gen, 7_000L, outgoingIsPlaying = true, incomingIsBuffering = false, outgoingEnded = false, masterVolume = 1f)!!
        assertEquals(0.4f, mid.progress, 1e-4f)
        assertFalse(mid.shouldComplete)

        // Outgoing hits END_OF_MEDIA_ITEM: playWhenReady=false, isPlaying=false, outgoingEnded=true
        val promoteTick = controller.tick(gen, 7_050L, outgoingIsPlaying = false, incomingIsBuffering = false, outgoingEnded = true, masterVolume = 1f)!!
        assertTrue(promoteTick.shouldComplete)
        assertEquals(1f, promoteTick.progress, 1e-4f)
        assertEquals(CrossfadeState.CROSSFADING, promoteTick.state)

        // Only a single promotion claim is allowed
        val claimed = controller.beginComplete(gen)
        assertNotNull(claimed)
        assertEquals(CrossfadeSession.PauseReason.NONE, claimed!!.pauseReason)
        assertNull(controller.beginComplete(gen))
        controller.finishComplete(gen)
        assertEquals(CrossfadeState.IDLE, controller.state)
    }
}
