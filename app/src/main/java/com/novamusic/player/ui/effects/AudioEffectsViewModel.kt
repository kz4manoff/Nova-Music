package com.novamusic.player.ui.effects

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novamusic.player.audio.AudioEffectsManager
import com.novamusic.player.audio.AudioEffectsState
import com.novamusic.player.audio.AudioLevelsSnapshot
import com.novamusic.player.audio.AudioPlayerManager
import com.novamusic.player.audio.ReverbMode
import com.novamusic.player.audio.ReverbPreset
import com.novamusic.player.audio.SlowedPitchMode
import com.novamusic.player.audio.SpatialPreset
import com.novamusic.player.audio.TrackFadeConfig
import com.novamusic.player.audio.TrackTransitionEngine
import com.novamusic.player.auth.AuthUiState
import com.novamusic.player.auth.NovaAuthManager
import com.novamusic.player.data.model.PlayerUiState
import com.novamusic.player.data.preferences.AppSettings
import com.novamusic.player.data.preferences.PreferencesRepository
import com.novamusic.player.premium.PremiumAccessState
import com.novamusic.player.premium.PremiumFeature
import com.novamusic.player.premium.PremiumFeatureManager
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AudioEffectsViewModel(
    private val audioEffectsManager: AudioEffectsManager,
    private val audioPlayerManager: AudioPlayerManager,
    private val preferencesRepository: PreferencesRepository,
    private val authManager: NovaAuthManager,
    private val premiumFeatureManager: PremiumFeatureManager
) : ViewModel() {

    val effectsState: StateFlow<AudioEffectsState> = audioEffectsManager.state
    val accessState: StateFlow<PremiumAccessState> = premiumFeatureManager.accessState
    val playerState: StateFlow<PlayerUiState> = audioPlayerManager.playerState
    val authState: StateFlow<AuthUiState> = authManager.uiState
    val appSettings: StateFlow<AppSettings> = preferencesRepository.appSettings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = AppSettings()
        )

    fun readLiveLevels(): AudioLevelsSnapshot = audioEffectsManager.readLiveLevels()

    // Reverb Pro (mutually exclusive Normal / Slowed + Reverb / Stadium modes)
    fun setReverbEnabled(enabled: Boolean): Boolean = audioEffectsManager.setReverbEnabled(enabled)
    fun selectReverbMode(mode: ReverbMode): Boolean = audioEffectsManager.selectReverbMode(mode)
    fun selectReverbPreset(preset: ReverbPreset): Boolean = audioEffectsManager.selectReverbPreset(preset)
    fun setReverbIntensity(intensity: Float): Boolean = audioEffectsManager.setReverbIntensity(intensity)
    fun setReverbRoomSize(roomSize: Float): Boolean = audioEffectsManager.setReverbRoomSize(roomSize)
    fun setReverbDecayTime(decayTimeSec: Float): Boolean = audioEffectsManager.setReverbDecayTime(decayTimeSec)
    fun setReverbWetDryMix(wetDryMix: Float): Boolean = audioEffectsManager.setReverbWetDryMix(wetDryMix)
    fun setSlowedSpeed(speed: Float): Boolean = audioEffectsManager.setSlowedSpeed(speed)
    fun setSlowedPitchMode(mode: SlowedPitchMode): Boolean = audioEffectsManager.setSlowedPitchMode(mode)
    fun setSlowedReverbIntensity(intensity: Float): Boolean = audioEffectsManager.setSlowedReverbIntensity(intensity)
    fun setSlowedDecayTime(decaySec: Float): Boolean = audioEffectsManager.setSlowedDecayTime(decaySec)
    fun setSlowedWetDryMix(wetDryMix: Float): Boolean = audioEffectsManager.setSlowedWetDryMix(wetDryMix)
    fun setStadiumRoomSize(roomSize: Float): Boolean = audioEffectsManager.setStadiumRoomSize(roomSize)
    fun setStadiumDecayTime(decaySec: Float): Boolean = audioEffectsManager.setStadiumDecayTime(decaySec)
    fun setStadiumWetDryMix(wetDryMix: Float): Boolean = audioEffectsManager.setStadiumWetDryMix(wetDryMix)
    fun setStadiumIntensity(intensity: Float): Boolean = audioEffectsManager.setStadiumIntensity(intensity)

    // Spatial Audio Pro
    fun setSpatialEnabled(enabled: Boolean): Boolean = audioEffectsManager.setSpatialEnabled(enabled)
    fun selectSpatialPreset(preset: SpatialPreset): Boolean = audioEffectsManager.selectSpatialPreset(preset)
    fun setStereoWidening3D(enabled: Boolean): Boolean = audioEffectsManager.setStereoWidening3D(enabled)
    fun setVirtualSurround(enabled: Boolean): Boolean = audioEffectsManager.setVirtualSurround(enabled)
    fun setStereoWidth(width: Float): Boolean = audioEffectsManager.setStereoWidth(width)
    fun setSpatialDepth(depth: Float): Boolean = audioEffectsManager.setSpatialDepth(depth)
    fun setSpatialBalance(balance: Float): Boolean = audioEffectsManager.setSpatialBalance(balance)
    fun setSpatialIntensity(intensity: Float): Boolean = audioEffectsManager.setSpatialIntensity(intensity)

    // Fade In / Fade Out
    fun setGlobalFadeConfig(config: TrackFadeConfig) = audioEffectsManager.setGlobalFadeConfig(config)
    fun setTrackFadeOverride(songId: Long, config: TrackFadeConfig): Boolean =
        audioEffectsManager.setTrackFadeOverride(songId, config)
    fun clearTrackFadeOverride(songId: Long) = audioEffectsManager.clearTrackFadeOverride(songId)

    fun previewFade(config: TrackFadeConfig) {
        val inSec = if (config.fadeInEnabled) config.fadeInSeconds.coerceAtLeast(1.0f) else 2.0f
        val outSec = if (config.fadeOutEnabled) config.fadeOutSeconds.coerceAtLeast(1.0f) else 2.5f
        audioPlayerManager.previewTrackFade(fadeInSeconds = inSec, fadeOutSeconds = outSec)
    }

    // Smart Crossfade (Studio PRO — persisted via shared PreferencesRepository keys)
    fun setSmartCrossfadeEnabled(enabled: Boolean): Boolean {
        if (enabled && !premiumFeatureManager.requireAccess(PremiumFeature.SMART_CROSSFADE)) {
            return false
        }
        viewModelScope.launch {
            preferencesRepository.setSmoothTransitionsEnabled(enabled)
        }
        return true
    }

    fun setSmartCrossfadeSeconds(seconds: Int): Boolean {
        if (!premiumFeatureManager.requireAccess(PremiumFeature.SMART_CROSSFADE)) {
            return false
        }
        viewModelScope.launch {
            val clamped = TrackTransitionEngine.clampCrossfadeSeconds(seconds)
            preferencesRepository.setCrossfadeSeconds(clamped)
        }
        return true
    }

    fun previewSmartCrossfade(): Boolean {
        return audioPlayerManager.previewSmartCrossfade()
    }

    // Server-verified entitlement refresh (never grants Premium locally)
    fun restorePurchases() {
        viewModelScope.launch {
            authManager.restorePurchases()
        }
    }

    fun resetAllEffects() = audioEffectsManager.resetAllEffects()
}
