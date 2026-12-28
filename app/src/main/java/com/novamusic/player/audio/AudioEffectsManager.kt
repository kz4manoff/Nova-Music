package com.novamusic.player.audio

import com.novamusic.player.auth.EntitlementVerifier
import com.novamusic.player.auth.SubscriptionEntitlement
import com.novamusic.player.data.preferences.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Central manager owning NOVA MUSIC's real-time Audio Effects state (Reverb Pro, Spatial Audio Pro,
 * Global & Per-Track Fade In/Out), honest Premium entitlement state, DataStore persistence,
 * and active [NovaAudioEffectsProcessor] instances (primary + standby decks).
 */
class AudioEffectsManager(
    private val preferencesRepository: PreferencesRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processors = CopyOnWriteArrayList<NovaAudioEffectsProcessor>()

    @Volatile
    private var primaryProcessor: NovaAudioEffectsProcessor? = null

    private val _state = MutableStateFlow(AudioEffectsState())
    val state: StateFlow<AudioEffectsState> = _state.asStateFlow()

    private var entitlementObserverJob: Job? = null

    init {
        scope.launch {
            val saved = runCatching { preferencesRepository.getAudioEffectsPersistenceStateOnce() }.getOrNull()
            if (saved != null) {
                // SECURITY: Never hydrate isPremiumUnlocked from local DataStore preferences.
                // Entitlement comes strictly from server-verified Firebase UID records.
                val hydrated = _state.value.copy(
                    reverb = saved.reverb.normalized(),
                    spatial = saved.spatial.normalized(),
                    globalFade = saved.globalFade.normalized(),
                    trackFadeOverrides = saved.trackFadeOverrides,
                    isPremiumUnlocked = _state.value.isPremiumUnlocked
                )
                _state.value = hydrated
                pushSettingsToProcessors(hydrated)
            }
        }
    }

    fun registerProcessor(processor: NovaAudioEffectsProcessor, isPrimary: Boolean) {
        if (!processors.contains(processor)) {
            processors.add(processor)
        }
        if (isPrimary) {
            primaryProcessor = processor
        }
        val s = _state.value
        processor.updateSettings(
            reverb = s.reverb,
            spatial = s.spatial,
            effectsLicensed = s.isPremiumUnlocked
        )
        _state.value = s.copy(hasActiveProcessor = processors.isNotEmpty())
    }

    fun markPrimaryProcessor(processor: NovaAudioEffectsProcessor) {
        if (!processors.contains(processor)) {
            processors.add(processor)
        }
        primaryProcessor = processor
        val s = _state.value
        processor.updateSettings(
            reverb = s.reverb,
            spatial = s.spatial,
            effectsLicensed = s.isPremiumUnlocked
        )
        _state.value = s.copy(hasActiveProcessor = true)
    }

    fun unregisterProcessor(processor: NovaAudioEffectsProcessor) {
        processors.remove(processor)
        if (primaryProcessor === processor) {
            primaryProcessor = processors.firstOrNull()
        }
        _state.value = _state.value.copy(hasActiveProcessor = processors.isNotEmpty())
    }

    fun readLiveLevels(): AudioLevelsSnapshot {
        val active = primaryProcessor ?: processors.firstOrNull() ?: return AudioLevelsSnapshot()
        return active.getLiveLevels()
    }

    // ---------------- Reverb Pro ----------------

    fun setReverbEnabled(enabled: Boolean): Boolean {
        if (enabled && !_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(enabled = enabled))
        return true
    }

    fun selectReverbMode(mode: ReverbMode): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        // Mutually exclusive switch: keeps each mode's saved slider tuning while enabling only this mode.
        updateReverb(_state.value.reverb.copy(mode = mode, enabled = true))
        return true
    }

    fun selectReverbPreset(preset: ReverbPreset): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(
            _state.value.reverb.copy(
                enabled = true,
                mode = ReverbMode.NORMAL_REVERB,
                preset = preset,
                intensity = preset.defaultIntensity,
                roomSize = preset.defaultRoomSize,
                decayTimeSec = preset.defaultDecaySec,
                wetDryMix = preset.defaultWetMix
            )
        )
        return true
    }

    fun setReverbIntensity(intensity: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(intensity = intensity))
        return true
    }

    fun setReverbRoomSize(roomSize: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(roomSize = roomSize))
        return true
    }

    fun setReverbDecayTime(decayTimeSec: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(decayTimeSec = decayTimeSec))
        return true
    }

    fun setReverbWetDryMix(wetDryMix: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(wetDryMix = wetDryMix))
        return true
    }

    // Slowed + Reverb
    fun setSlowedSpeed(speed: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(slowedSpeed = speed))
        return true
    }

    fun setSlowedPitchMode(mode: SlowedPitchMode): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(slowedPitchMode = mode))
        return true
    }

    fun setSlowedReverbIntensity(intensity: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(slowedReverbIntensity = intensity))
        return true
    }

    fun setSlowedDecayTime(decaySec: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(slowedDecaySec = decaySec))
        return true
    }

    fun setSlowedWetDryMix(wetDryMix: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(slowedWetDryMix = wetDryMix))
        return true
    }

    // Stadium Reverb
    fun setStadiumRoomSize(roomSize: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(stadiumRoomSize = roomSize))
        return true
    }

    fun setStadiumDecayTime(decaySec: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(stadiumDecaySec = decaySec))
        return true
    }

    fun setStadiumWetDryMix(wetDryMix: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(stadiumWetDryMix = wetDryMix))
        return true
    }

    fun setStadiumIntensity(intensity: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateReverb(_state.value.reverb.copy(stadiumIntensity = intensity))
        return true
    }

    private fun updateReverb(config: ReverbConfig) {
        val normalized = config.normalized()
        val updated = _state.value.copy(reverb = normalized)
        _state.value = updated
        pushSettingsToProcessors(updated)
        scope.launch { preferencesRepository.saveReverbConfig(normalized) }
    }

    // ---------------- Spatial Audio Pro ----------------

    fun setSpatialEnabled(enabled: Boolean): Boolean {
        if (enabled && !_state.value.isPremiumUnlocked) return false
        updateSpatial(_state.value.spatial.copy(enabled = enabled))
        return true
    }

    fun selectSpatialPreset(preset: SpatialPreset): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateSpatial(SpatialConfig.fromPreset(preset, enabled = true))
        return true
    }

    fun setStereoWidening3D(enabled: Boolean): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateSpatial(_state.value.spatial.copy(stereoWidening3D = enabled, preset = SpatialPreset.CUSTOM))
        return true
    }

    fun setVirtualSurround(enabled: Boolean): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateSpatial(_state.value.spatial.copy(virtualSurround = enabled, preset = SpatialPreset.CUSTOM))
        return true
    }

    fun setStereoWidth(width: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateSpatial(_state.value.spatial.copy(stereoWidth = width, preset = SpatialPreset.CUSTOM))
        return true
    }

    fun setSpatialDepth(depth: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateSpatial(_state.value.spatial.copy(depth = depth, preset = SpatialPreset.CUSTOM))
        return true
    }

    fun setSpatialBalance(balance: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateSpatial(_state.value.spatial.copy(balance = balance))
        return true
    }

    fun setSpatialIntensity(intensity: Float): Boolean {
        if (!_state.value.isPremiumUnlocked) return false
        updateSpatial(_state.value.spatial.copy(spatialIntensity = intensity))
        return true
    }

    private fun updateSpatial(config: SpatialConfig) {
        val normalized = config.normalized()
        val updated = _state.value.copy(spatial = normalized)
        _state.value = updated
        pushSettingsToProcessors(updated)
        scope.launch { preferencesRepository.saveSpatialConfig(normalized) }
    }

    // ---------------- Fade In / Fade Out (Global = Free, Per-Track = Premium) ----------------

    fun setGlobalFadeConfig(config: TrackFadeConfig) {
        val normalized = config.normalized()
        val updated = _state.value.copy(globalFade = normalized)
        _state.value = updated
        scope.launch { preferencesRepository.saveGlobalFadeConfig(normalized) }
    }

    fun setTrackFadeOverride(songId: Long, config: TrackFadeConfig): Boolean {
        if (songId <= 0L) return false
        if (!_state.value.isPremiumUnlocked) return false
        val normalized = config.normalized()
        val nextMap = _state.value.trackFadeOverrides.toMutableMap().apply {
            put(songId, normalized)
        }
        _state.value = _state.value.copy(trackFadeOverrides = nextMap)
        scope.launch { preferencesRepository.saveTrackFadeOverrides(nextMap) }
        return true
    }

    fun clearTrackFadeOverride(songId: Long) {
        if (songId <= 0L) return
        if (!_state.value.trackFadeOverrides.containsKey(songId)) return
        val nextMap = _state.value.trackFadeOverrides.toMutableMap().apply {
            remove(songId)
        }
        _state.value = _state.value.copy(trackFadeOverrides = nextMap)
        scope.launch { preferencesRepository.saveTrackFadeOverrides(nextMap) }
    }

    /**
     * Resolves the effective fade configuration for [songId]:
     * Premium users get per-track overrides when configured; otherwise falls back to global defaults.
     */
    fun resolveFadeForTrack(songId: Long?): TrackFadeConfig {
        val s = _state.value
        if (s.isPremiumUnlocked && songId != null && songId > 0L) {
            s.trackFadeOverrides[songId]?.let { return it }
        }
        return s.globalFade
    }

    fun hasTrackOverride(songId: Long?): Boolean {
        if (songId == null || songId <= 0L) return false
        return _state.value.trackFadeOverrides.containsKey(songId)
    }

    // ---------------- Server-Verified Premium Entitlement (Firebase UID-bound) ----------------

    /**
     * Binds Studio Pro entitlement unlocking strictly to verified server-side state
     * associated with the currently authenticated Firebase UID.
     * Local DataStore or client flags can never grant Premium access.
     */
    fun bindVerifiedEntitlement(
        entitlementFlow: StateFlow<SubscriptionEntitlement>,
        currentUidProvider: () -> String?
    ) {
        entitlementObserverJob?.cancel()
        entitlementObserverJob = scope.launch {
            entitlementFlow.collect { entitlement ->
                val activeUid = currentUidProvider()
                val verifiedPremium = EntitlementVerifier.verifyForUser(
                    signedInUid = activeUid,
                    entitlement = entitlement,
                    nowEpochMs = System.currentTimeMillis()
                )
                if (_state.value.isPremiumUnlocked != verifiedPremium) {
                    val updated = _state.value.copy(isPremiumUnlocked = verifiedPremium)
                    _state.value = updated
                    pushSettingsToProcessors(updated)
                }
            }
        }
    }

    /**
     * Immediately locks Studio Pro DSP features (e.g. on sign-out or account switch).
     */
    fun revokeSessionEntitlement() {
        if (_state.value.isPremiumUnlocked) {
            val updated = _state.value.copy(isPremiumUnlocked = false)
            _state.value = updated
            pushSettingsToProcessors(updated)
        }
    }

    fun resetAllEffects() {
        val defaultReverb = ReverbConfig(enabled = false)
        val defaultSpatial = SpatialConfig(enabled = false)
        val defaultFade = TrackFadeConfig()
        val updated = _state.value.copy(
            reverb = defaultReverb,
            spatial = defaultSpatial,
            globalFade = defaultFade
        )
        _state.value = updated
        pushSettingsToProcessors(updated)
        scope.launch {
            preferencesRepository.saveReverbConfig(defaultReverb)
            preferencesRepository.saveSpatialConfig(defaultSpatial)
            preferencesRepository.saveGlobalFadeConfig(defaultFade)
        }
    }

    private fun pushSettingsToProcessors(state: AudioEffectsState) {
        for (proc in processors) {
            proc.updateSettings(
                reverb = state.reverb,
                spatial = state.spatial,
                effectsLicensed = state.isPremiumUnlocked
            )
        }
    }

    suspend fun awaitInitialLoad(): AudioEffectsState {
        val saved = preferencesRepository.getAudioEffectsPersistenceStateOnce()
        val hydrated = _state.value.copy(
            reverb = saved.reverb.normalized(),
            spatial = saved.spatial.normalized(),
            globalFade = saved.globalFade.normalized(),
            trackFadeOverrides = saved.trackFadeOverrides,
            isPremiumUnlocked = _state.value.isPremiumUnlocked
        )
        _state.value = hydrated
        pushSettingsToProcessors(hydrated)
        return hydrated
    }
}
