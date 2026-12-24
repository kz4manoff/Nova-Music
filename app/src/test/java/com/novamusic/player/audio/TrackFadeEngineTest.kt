package com.novamusic.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackFadeEngineTest {

    @Test
    fun smoothCurve_hasCorrectBoundaryAndMidpoint() {
        assertEquals(0f, TrackFadeEngine.smoothCurve(0f), 1e-4f)
        assertEquals(0.5f, TrackFadeEngine.smoothCurve(0.5f), 1e-4f)
        assertEquals(1f, TrackFadeEngine.smoothCurve(1f), 1e-4f)
        assertEquals(0f, TrackFadeEngine.smoothCurve(-0.5f), 1e-4f)
        assertEquals(1f, TrackFadeEngine.smoothCurve(1.5f), 1e-4f)
    }

    @Test
    fun computeEffectiveFadeMs_capsOnShortTracks() {
        val capped = TrackFadeEngine.computeEffectiveFadeMs(
            enabled = true,
            requestedSeconds = 10f,
            trackDurationMs = 10_000L
        )
        assertEquals(4_000L, capped)
    }

    @Test
    fun computeTrackFadeGain_yieldsDuringCrossfade() {
        val cfg = TrackFadeConfig(
            fadeInEnabled = true,
            fadeInSeconds = 4f,
            fadeOutEnabled = true,
            fadeOutSeconds = 4f
        )
        val gain = TrackFadeEngine.computeTrackFadeGain(
            config = cfg,
            positionMs = 100L,
            durationMs = 180_000L,
            allowFadeInForCurrentStart = true,
            isCrossfadeActive = true
        )
        assertEquals(1f, gain, 1e-4f)
    }

    @Test
    fun computeTrackFadeGain_skipsFadeInWhenResumingMidTrack() {
        val cfg = TrackFadeConfig(fadeInEnabled = true, fadeInSeconds = 5f)
        val gain = TrackFadeEngine.computeTrackFadeGain(
            config = cfg,
            positionMs = 1_000L,
            durationMs = 180_000L,
            allowFadeInForCurrentStart = false,
            isCrossfadeActive = false
        )
        assertEquals(1f, gain, 1e-4f)
    }

    @Test
    fun computeTrackFadeGain_fadesOutOnlyNearTrackEnd() {
        val cfg = TrackFadeConfig(fadeOutEnabled = true, fadeOutSeconds = 4f)
        val midGain = TrackFadeEngine.computeTrackFadeGain(
            config = cfg,
            positionMs = 90_000L,
            durationMs = 180_000L,
            allowFadeInForCurrentStart = false,
            isCrossfadeActive = false
        )
        val endGain = TrackFadeEngine.computeTrackFadeGain(
            config = cfg,
            positionMs = 178_000L,
            durationMs = 180_000L,
            allowFadeInForCurrentStart = false,
            isCrossfadeActive = false
        )
        assertEquals(1f, midGain, 1e-4f)
        assertEquals(0.5f, endGain, 1e-2f)
    }

    @Test
    fun previewController_rampsDownAndBackToFull() {
        val controller = TrackFadeEngine.FadePreviewController()
        controller.start(fadeOutSeconds = 2f, fadeInSeconds = 2f)
        assertTrue(controller.active)
        var last = 1f
        repeat(40) {
            last = controller.advance(100L)
        }
        assertFalse(controller.active)
        assertEquals(1f, last, 1e-4f)
    }

    @Test
    fun configNormalization_clampsRangesSafely() {
        val r = ReverbConfig(intensity = 2f, roomSize = -1f, decayTimeSec = 99f, wetDryMix = 2f).normalized()
        assertEquals(1f, r.intensity, 1e-4f)
        assertEquals(0.05f, r.roomSize, 1e-4f)
        assertEquals(ReverbConfig.MAX_DECAY_SEC, r.decayTimeSec, 1e-4f)
        assertEquals(1f, r.wetDryMix, 1e-4f)

        val s = SpatialConfig(stereoWidth = 5f, depth = -2f, balance = 0.01f, spatialIntensity = 3f).normalized()
        assertEquals(SpatialConfig.MAX_WIDTH, s.stereoWidth, 1e-4f)
        assertEquals(0f, s.depth, 1e-4f)
        assertEquals(0f, s.balance, 1e-4f)
        assertEquals(1f, s.spatialIntensity, 1e-4f)
    }
}
