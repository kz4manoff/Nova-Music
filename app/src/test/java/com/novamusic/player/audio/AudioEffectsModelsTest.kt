package com.novamusic.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioEffectsModelsTest {

    @Test
    fun slowedReverbSpeedAndPitchRespectPitchModeAndLicenseGate() {
        val naturalCfg = ReverbConfig(
            enabled = true,
            mode = ReverbMode.SLOWED_REVERB,
            slowedSpeed = 0.82f,
            slowedPitchMode = SlowedPitchMode.NATURAL
        )
        // Licensed: natural slowed tape feel lowers speed and pitch together.
        assertEquals(0.82f, naturalCfg.effectivePlaybackSpeed(effectsLicensed = true), 0.0001f)
        assertEquals(0.82f, naturalCfg.effectivePlaybackPitch(effectsLicensed = true), 0.0001f)
        // Unlicensed: always returns neutral 1.0x playback.
        assertEquals(1.0f, naturalCfg.effectivePlaybackSpeed(effectsLicensed = false), 0.0001f)
        assertEquals(1.0f, naturalCfg.effectivePlaybackPitch(effectsLicensed = false), 0.0001f)

        val preservedCfg = naturalCfg.copy(slowedPitchMode = SlowedPitchMode.PRESERVE_PITCH)
        assertEquals(0.82f, preservedCfg.effectivePlaybackSpeed(effectsLicensed = true), 0.0001f)
        assertEquals(1.0f, preservedCfg.effectivePlaybackPitch(effectsLicensed = true), 0.0001f)
    }

    @Test
    fun normalAndStadiumModesAlwaysReturnUnityPlaybackSpeed() {
        val normal = ReverbConfig(enabled = true, mode = ReverbMode.NORMAL_REVERB, slowedSpeed = 0.72f)
        val stadium = ReverbConfig(enabled = true, mode = ReverbMode.STADIUM_REVERB, slowedSpeed = 0.72f)
        assertEquals(1.0f, normal.effectivePlaybackSpeed(true), 0.0001f)
        assertEquals(1.0f, normal.effectivePlaybackPitch(true), 0.0001f)
        assertEquals(1.0f, stadium.effectivePlaybackSpeed(true), 0.0001f)
        assertEquals(1.0f, stadium.effectivePlaybackPitch(true), 0.0001f)
    }

    @Test
    fun normalizedClampsOutOfRangeAndNonFiniteValuesSafely() {
        val broken = ReverbConfig(
            intensity = Float.NaN,
            roomSize = 5.0f,
            decayTimeSec = -2.0f,
            wetDryMix = Float.POSITIVE_INFINITY,
            slowedSpeed = 0.2f,
            slowedReverbIntensity = Float.NEGATIVE_INFINITY,
            slowedDecaySec = 99f,
            slowedWetDryMix = -1f,
            stadiumRoomSize = 0.1f,
            stadiumDecaySec = 50f,
            stadiumWetDryMix = 2.0f,
            stadiumIntensity = Float.NaN
        ).normalized()

        assertTrue(broken.intensity.isFinite() && broken.intensity in 0f..1f)
        assertEquals(1f, broken.roomSize, 0.0001f)
        assertEquals(ReverbConfig.MIN_DECAY_SEC, broken.decayTimeSec, 0.0001f)
        assertTrue(broken.wetDryMix.isFinite() && broken.wetDryMix in 0f..1f)
        assertEquals(ReverbConfig.MIN_SLOWED_SPEED, broken.slowedSpeed, 0.0001f)
        assertTrue(broken.slowedReverbIntensity.isFinite())
        assertEquals(ReverbConfig.MAX_SLOWED_DECAY_SEC, broken.slowedDecaySec, 0.0001f)
        assertEquals(0f, broken.slowedWetDryMix, 0.0001f)
        assertEquals(0.35f, broken.stadiumRoomSize, 0.0001f)
        assertEquals(ReverbConfig.MAX_STADIUM_DECAY_SEC, broken.stadiumDecaySec, 0.0001f)
        assertEquals(1f, broken.stadiumWetDryMix, 0.0001f)
        assertTrue(broken.stadiumIntensity.isFinite())
    }

    @Test
    fun activeAccessorsAndUiLabelsReflectMutuallyExclusiveMode() {
        val normalState = AudioEffectsState(
            reverb = ReverbConfig(enabled = true, mode = ReverbMode.NORMAL_REVERB, preset = ReverbPreset.PLATE),
            isPremiumUnlocked = true
        )
        assertEquals(listOf("Plate Reverb"), normalState.activeEffectLabels)

        val slowedState = AudioEffectsState(
            reverb = ReverbConfig(enabled = true, mode = ReverbMode.SLOWED_REVERB, slowedSpeed = 0.85f),
            isPremiumUnlocked = true
        )
        assertEquals(listOf("Slowed 85% + Reverb"), slowedState.activeEffectLabels)

        val stadiumState = AudioEffectsState(
            reverb = ReverbConfig(enabled = true, mode = ReverbMode.STADIUM_REVERB, stadiumDecaySec = 7.2f),
            isPremiumUnlocked = true
        )
        assertEquals(listOf("Stadium Reverb"), stadiumState.activeEffectLabels)
        assertEquals(7.2f, stadiumState.reverb.activeDecaySec, 0.0001f)

        val lockedState = stadiumState.copy(isPremiumUnlocked = false)
        assertFalse(lockedState.isAnyDspActive)
        assertEquals(emptyList<String>(), lockedState.activeEffectLabels)
    }

    @Test
    fun storageKeyParsersFallbackSafelyOnUnknownValues() {
        assertEquals(ReverbMode.SLOWED_REVERB, ReverbMode.fromStorageKey("SLOWED_REVERB"))
        assertEquals(ReverbMode.NORMAL_REVERB, ReverbMode.fromStorageKey("UNKNOWN"))
        assertEquals(SlowedPitchMode.PRESERVE_PITCH, SlowedPitchMode.fromStorageKey("PRESERVE_PITCH"))
        assertEquals(SlowedPitchMode.NATURAL, SlowedPitchMode.fromStorageKey(null))
    }
}
