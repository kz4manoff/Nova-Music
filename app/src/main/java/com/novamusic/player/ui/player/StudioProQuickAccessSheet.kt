package com.novamusic.player.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.audio.ReverbMode
import com.novamusic.player.audio.ReverbPreset
import com.novamusic.player.audio.SlowedPitchMode
import com.novamusic.player.audio.SmartSilenceConfig
import com.novamusic.player.audio.SpatialPreset
import com.novamusic.player.audio.TrackFadeConfig
import com.novamusic.player.audio.TrackTransitionEngine
import com.novamusic.player.data.model.PlaybackMode
import com.novamusic.player.data.model.RepeatModeOption
import com.novamusic.player.data.model.SmartSilenceScope
import com.novamusic.player.data.model.SmartSilenceSensitivity
import com.novamusic.player.data.youtube.isYouTubeTrack
import com.novamusic.player.premium.PremiumAccessState
import com.novamusic.player.ui.components.LiquidGlassSheet
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LocalReducedMotion
import com.novamusic.player.ui.components.rememberNovaHaptic
import com.novamusic.player.ui.effects.AudioEffectsViewModel
import com.novamusic.player.ui.equalizer.EqualizerViewModel
import com.novamusic.player.ui.premium.FounderGoldGlow
import com.novamusic.player.ui.premium.FounderGoldPrimary
import com.novamusic.player.ui.settings.SettingsViewModel
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.ui.theme.NovaRedGlow
import com.novamusic.player.ui.theme.NovaRedPrimary
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dedicated NOVA Studio PRO Quick Access control panel launched directly from Now Playing.
 *
 * Connects exclusively to live ViewModel, Media3 DSP, and DataStore state.
 * Every locked feature is guarded by the backend-verified [PremiumAccessState];
 * Free users can inspect all features and tap any locked control to open the upgrade screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioProQuickAccessSheet(
    playerViewModel: PlayerViewModel,
    audioEffectsViewModel: AudioEffectsViewModel,
    equalizerViewModel: EqualizerViewModel,
    settingsViewModel: SettingsViewModel,
    onOpenStudioPro: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenAudioEffects: () -> Unit,
    onDismiss: () -> Unit
) {
    val playerState by playerViewModel.playerState.collectAsStateWithLifecycle()
    val effectsState by audioEffectsViewModel.effectsState.collectAsStateWithLifecycle()
    val accessState by audioEffectsViewModel.accessState.collectAsStateWithLifecycle()
    val eqState by equalizerViewModel.eqState.collectAsStateWithLifecycle()
    val customPresets by equalizerViewModel.customPresets.collectAsStateWithLifecycle()
    val appSettings by settingsViewModel.appSettings.collectAsStateWithLifecycle()

    val isProActive = accessState.isProActive
    val isFounder = accessState.isFounderPro
    val accent = if (isFounder) FounderGoldPrimary else NovaRedPrimary
    val accentGlow = if (isFounder) FounderGoldGlow else NovaRedGlow
    val reducedMotion = LocalReducedMotion.current
    val performHaptic = rememberNovaHaptic()

    val currentSong = playerState.currentSong
    val currentSongId = currentSong?.id ?: -1L
    val isLocalTrack = currentSong != null && !currentSong.isYouTubeTrack
    val hasTrackFadeOverride = currentSongId > 0L && effectsState.trackFadeOverrides.containsKey(currentSongId)
    val trackOverrideConfig = effectsState.trackFadeOverrides[currentSongId] ?: effectsState.globalFade

    val isSmartShuffle = playerState.playbackMode == PlaybackMode.SMART_SHUFFLE
    val activeProCount = remember(effectsState, appSettings, isSmartShuffle, isProActive) {
        if (!isProActive) 0
        else {
            var count = 0
            if (effectsState.reverb.enabled) count++
            if (effectsState.spatial.enabled) count++
            if (isSmartShuffle) count++
            if (appSettings.smoothTransitionsEnabled) count++
            if (appSettings.gaplessPlayback) count++
            if (appSettings.smartSilenceEnabled) count++
            if (hasTrackFadeOverride) count++
            count
        }
    }

    var reverbExpanded by rememberSaveable { mutableStateOf(effectsState.reverb.enabled && isProActive) }
    var spatialExpanded by rememberSaveable { mutableStateOf(effectsState.spatial.enabled && isProActive) }
    var eqExpanded by rememberSaveable { mutableStateOf(false) }
    var silenceExpanded by rememberSaveable { mutableStateOf(false) }
    var trackFadeExpanded by rememberSaveable { mutableStateOf(false) }

    val handleLockedTap: () -> Unit = {
        performHaptic()
        onOpenStudioPro()
    }

    LiquidGlassSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
        ) {
            // Sheet Header
            QuickPanelHeader(
                isProActive = isProActive,
                isFounder = isFounder,
                sourceLabel = accessState.sourceDisplayLabel,
                activeCount = activeProCount,
                accent = accent,
                accentGlow = accentGlow,
                reducedMotion = reducedMotion,
                onClose = {
                    performHaptic()
                    onDismiss()
                }
            )

            // Scrollable control categories
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Free-user upgrade callout
                if (!isProActive) {
                    item(key = "upgrade_banner") {
                        UpgradeBannerCard(
                            onUpgrade = handleLockedTap
                        )
                    }
                }

                // =========================================================================
                // 1. AUDIO EFFECTS
                // =========================================================================
                item(key = "section_audio_effects") {
                    PanelSectionHeader(
                        icon = Icons.Rounded.AutoFixHigh,
                        title = "AUDIO EFFECTS",
                        accent = accent
                    )
                }

                // Reverb Pro
                item(key = "card_reverb") {
                    val reverb = effectsState.reverb
                    val reverbOn = isProActive && reverb.enabled
                    val subtitle = when {
                        !isProActive -> "Studio acoustics • Slowed+Reverb • Stadium"
                        !reverb.enabled -> "Off • ${reverb.mode.label}"
                        reverb.mode == ReverbMode.SLOWED_REVERB ->
                            "${(reverb.slowedSpeed * 100f).roundToInt()}% speed • ${(reverb.activeIntensity * 100f).roundToInt()}% intensity"
                        reverb.mode == ReverbMode.STADIUM_REVERB ->
                            "Stadium • ${formatSec(reverb.stadiumDecaySec)} decay"
                        else -> "${reverb.preset.label} • ${(reverb.intensity * 100f).roundToInt()}% intensity"
                    }
                    ExpandableControlCard(
                        icon = Icons.Rounded.BlurOn,
                        title = "Reverb",
                        subtitle = subtitle,
                        checked = reverbOn,
                        locked = !isProActive,
                        expanded = reverbExpanded,
                        accent = accent,
                        onToggle = { enabled ->
                            performHaptic()
                            if (!isProActive) {
                                handleLockedTap()
                            } else {
                                if (!audioEffectsViewModel.setReverbEnabled(enabled)) {
                                    handleLockedTap()
                                } else if (enabled) {
                                    reverbExpanded = true
                                }
                            }
                        },
                        onExpandClick = { reverbExpanded = !reverbExpanded }
                    ) {
                        if (!isLocalTrack && currentSong != null) {
                            InlineInfoNote("Live DSP applies to local library tracks.")
                        }

                        // Reverb Mode Switcher
                        Text(
                            text = "MODE",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReverbMode.entries.forEach { mode ->
                                PanelChoiceChip(
                                    label = when (mode) {
                                        ReverbMode.NORMAL_REVERB -> "Normal"
                                        ReverbMode.SLOWED_REVERB -> "Slowed + Reverb"
                                        ReverbMode.STADIUM_REVERB -> "Stadium"
                                    },
                                    selected = reverb.mode == mode,
                                    accent = accent,
                                    onClick = {
                                        performHaptic()
                                        if (!isProActive || !audioEffectsViewModel.selectReverbMode(mode)) {
                                            handleLockedTap()
                                        }
                                    }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        when (reverb.mode) {
                            ReverbMode.NORMAL_REVERB -> {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ReverbPreset.entries.forEach { preset ->
                                        PanelChoiceChip(
                                            label = preset.label,
                                            selected = reverb.preset == preset,
                                            accent = accent,
                                            onClick = {
                                                performHaptic()
                                                if (!isProActive || !audioEffectsViewModel.selectReverbPreset(preset)) {
                                                    handleLockedTap()
                                                }
                                            }
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                PanelSlider(
                                    label = "Intensity",
                                    valueText = "${(reverb.intensity * 100f).roundToInt()}%",
                                    value = reverb.intensity,
                                    valueRange = 0f..1f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setReverbIntensity(it)) handleLockedTap()
                                    }
                                )
                                PanelSlider(
                                    label = "Room Size",
                                    valueText = "${(reverb.roomSize * 100f).roundToInt()}%",
                                    value = reverb.roomSize,
                                    valueRange = 0.05f..1f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setReverbRoomSize(it)) handleLockedTap()
                                    }
                                )
                                PanelSlider(
                                    label = "Decay Time",
                                    valueText = formatSec(reverb.decayTimeSec),
                                    value = reverb.decayTimeSec,
                                    valueRange = 0.2f..8.0f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setReverbDecayTime(it)) handleLockedTap()
                                    }
                                )
                                PanelSlider(
                                    label = "Wet / Dry Mix",
                                    valueText = "${(reverb.wetDryMix * 100f).roundToInt()}%",
                                    value = reverb.wetDryMix,
                                    valueRange = 0f..1f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setReverbWetDryMix(it)) handleLockedTap()
                                    }
                                )
                            }

                            ReverbMode.SLOWED_REVERB -> {
                                PanelSlider(
                                    label = "Playback Speed",
                                    valueText = "${(reverb.slowedSpeed * 100f).roundToInt()}%",
                                    value = reverb.slowedSpeed,
                                    valueRange = 0.65f..1.00f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setSlowedSpeed(it)) handleLockedTap()
                                    }
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SlowedPitchMode.entries.forEach { pitchMode ->
                                        PanelChoiceChip(
                                            label = if (pitchMode == SlowedPitchMode.NATURAL) "Natural Pitch" else "Keep Key",
                                            selected = reverb.slowedPitchMode == pitchMode,
                                            accent = accent,
                                            onClick = {
                                                performHaptic()
                                                if (!isProActive || !audioEffectsViewModel.setSlowedPitchMode(pitchMode)) {
                                                    handleLockedTap()
                                                }
                                            }
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                PanelSlider(
                                    label = "Reverb Intensity",
                                    valueText = "${(reverb.slowedReverbIntensity * 100f).roundToInt()}%",
                                    value = reverb.slowedReverbIntensity,
                                    valueRange = 0f..1f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setSlowedReverbIntensity(it)) handleLockedTap()
                                    }
                                )
                                PanelSlider(
                                    label = "Decay Time",
                                    valueText = formatSec(reverb.slowedDecaySec),
                                    value = reverb.slowedDecaySec,
                                    valueRange = 0.2f..9.0f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setSlowedDecayTime(it)) handleLockedTap()
                                    }
                                )
                                PanelSlider(
                                    label = "Wet / Dry Mix",
                                    valueText = "${(reverb.slowedWetDryMix * 100f).roundToInt()}%",
                                    value = reverb.slowedWetDryMix,
                                    valueRange = 0f..1f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setSlowedWetDryMix(it)) handleLockedTap()
                                    }
                                )
                            }

                            ReverbMode.STADIUM_REVERB -> {
                                PanelSlider(
                                    label = "Arena Size",
                                    valueText = "${(reverb.stadiumRoomSize * 100f).roundToInt()}%",
                                    value = reverb.stadiumRoomSize,
                                    valueRange = 0.35f..1f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setStadiumRoomSize(it)) handleLockedTap()
                                    }
                                )
                                PanelSlider(
                                    label = "Decay Time",
                                    valueText = formatSec(reverb.stadiumDecaySec),
                                    value = reverb.stadiumDecaySec,
                                    valueRange = 1.5f..10.0f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setStadiumDecayTime(it)) handleLockedTap()
                                    }
                                )
                                PanelSlider(
                                    label = "Intensity",
                                    valueText = "${(reverb.stadiumIntensity * 100f).roundToInt()}%",
                                    value = reverb.stadiumIntensity,
                                    valueRange = 0f..1f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setStadiumIntensity(it)) handleLockedTap()
                                    }
                                )
                                PanelSlider(
                                    label = "Wet / Dry Mix",
                                    valueText = "${(reverb.stadiumWetDryMix * 100f).roundToInt()}%",
                                    value = reverb.stadiumWetDryMix,
                                    valueRange = 0f..1f,
                                    accent = accent,
                                    enabled = isProActive,
                                    onValueChange = {
                                        if (!isProActive || !audioEffectsViewModel.setStadiumWetDryMix(it)) handleLockedTap()
                                    }
                                )
                            }
                        }
                    }
                }

                // Spatial Audio Pro
                item(key = "card_spatial") {
                    val spatial = effectsState.spatial
                    val spatialOn = isProActive && spatial.enabled
                    val subtitle = when {
                        !isProActive -> "3D widening • Virtual surround soundstage"
                        !spatial.enabled -> "Off • ${spatial.preset.label}"
                        else -> "${spatial.preset.label} • ${(spatial.stereoWidth * 100f).roundToInt()}% width"
                    }
                    ExpandableControlCard(
                        icon = Icons.Rounded.SurroundSound,
                        title = "Spatial Audio Effects",
                        subtitle = subtitle,
                        checked = spatialOn,
                        locked = !isProActive,
                        expanded = spatialExpanded,
                        accent = accent,
                        onToggle = { enabled ->
                            performHaptic()
                            if (!isProActive) {
                                handleLockedTap()
                            } else {
                                if (!audioEffectsViewModel.setSpatialEnabled(enabled)) {
                                    handleLockedTap()
                                } else if (enabled) {
                                    spatialExpanded = true
                                }
                            }
                        },
                        onExpandClick = { spatialExpanded = !spatialExpanded }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SpatialPreset.entries.forEach { preset ->
                                PanelChoiceChip(
                                    label = preset.label,
                                    selected = spatial.preset == preset,
                                    accent = accent,
                                    onClick = {
                                        performHaptic()
                                        if (!isProActive || !audioEffectsViewModel.selectSpatialPreset(preset)) {
                                            handleLockedTap()
                                        }
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        InlineSwitchRow(
                            label = "3D Stereo Widening",
                            checked = isProActive && spatial.stereoWidening3D,
                            accent = accent,
                            onCheckedChange = {
                                performHaptic()
                                if (!isProActive || !audioEffectsViewModel.setStereoWidening3D(it)) handleLockedTap()
                            }
                        )
                        InlineSwitchRow(
                            label = "Virtual Surround",
                            checked = isProActive && spatial.virtualSurround,
                            accent = accent,
                            onCheckedChange = {
                                performHaptic()
                                if (!isProActive || !audioEffectsViewModel.setVirtualSurround(it)) handleLockedTap()
                            }
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        PanelSlider(
                            label = "Spatial Intensity",
                            valueText = "${(spatial.spatialIntensity * 100f).roundToInt()}%",
                            value = spatial.spatialIntensity,
                            valueRange = 0f..1f,
                            accent = accent,
                            enabled = isProActive,
                            onValueChange = {
                                if (!isProActive || !audioEffectsViewModel.setSpatialIntensity(it)) handleLockedTap()
                            }
                        )
                        PanelSlider(
                            label = "Stereo Width",
                            valueText = "${(spatial.stereoWidth * 100f).roundToInt()}%",
                            value = spatial.stereoWidth,
                            valueRange = 0f..2.0f,
                            accent = accent,
                            enabled = isProActive,
                            onValueChange = {
                                if (!isProActive || !audioEffectsViewModel.setStereoWidth(it)) handleLockedTap()
                            }
                        )
                        PanelSlider(
                            label = "Stage Depth",
                            valueText = "${(spatial.depth * 100f).roundToInt()}%",
                            value = spatial.depth,
                            valueRange = 0f..1f,
                            accent = accent,
                            enabled = isProActive,
                            onValueChange = {
                                if (!isProActive || !audioEffectsViewModel.setSpatialDepth(it)) handleLockedTap()
                            }
                        )
                        PanelSlider(
                            label = "L / R Balance",
                            valueText = when {
                                abs(spatial.balance) < 0.02f -> "Center"
                                spatial.balance < 0f -> "L ${(abs(spatial.balance) * 100f).roundToInt()}%"
                                else -> "R ${(spatial.balance * 100f).roundToInt()}%"
                            },
                            value = spatial.balance,
                            valueRange = -1f..1f,
                            accent = accent,
                            enabled = isProActive,
                            onValueChange = {
                                if (!isProActive || !audioEffectsViewModel.setSpatialBalance(it)) handleLockedTap()
                            }
                        )
                    }
                }

                // Full Advanced Audio Effects Studio link
                item(key = "card_advanced_fx_studio") {
                    PanelActionRowCard(
                        icon = Icons.Rounded.Waves,
                        title = "Advanced Audio Effects",
                        subtitle = if (effectsState.hasActiveProcessor && isProActive) {
                            "${effectsState.activeEffectCount} DSP stage(s) • Open full Audio Effects Studio"
                        } else {
                            "Real-time PCM chain, live meters & soft limiter"
                        },
                        locked = !isProActive,
                        accent = accent,
                        onClick = {
                            performHaptic()
                            if (isProActive) onOpenAudioEffects() else handleLockedTap()
                        }
                    )
                }

                // =========================================================================
                // 2. EQUALIZER
                // =========================================================================
                item(key = "section_equalizer") {
                    PanelSectionHeader(
                        icon = Icons.Rounded.Equalizer,
                        title = "EQUALIZER",
                        accent = accent
                    )
                }

                item(key = "card_equalizer") {
                    val eqSubtitle = when {
                        !eqState.isSupported -> eqState.engineDescription
                        !eqState.isEnabled -> "Off • ${eqState.activePresetName}"
                        else -> "${eqState.activePresetName} • ${eqState.bands.size}-band DSP"
                    }
                    ExpandableControlCard(
                        icon = Icons.Rounded.GraphicEq,
                        title = "Advanced Equalizer",
                        subtitle = eqSubtitle,
                        checked = eqState.isEnabled,
                        locked = false, // Master EQ + Built-in presets are always free
                        expanded = eqExpanded,
                        accent = accent,
                        onToggle = { enabled ->
                            performHaptic()
                            equalizerViewModel.setEnabled(enabled)
                            if (enabled) eqExpanded = true
                        },
                        onExpandClick = { eqExpanded = !eqExpanded }
                    ) {
                        if (!eqState.isSupported) {
                            InlineInfoNote("Hardware equalizer is unavailable on this device or audio session.")
                        } else {
                            Text(
                                text = "PRESETS",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                equalizerViewModel.builtInPresetNames.forEach { presetName ->
                                    PanelChoiceChip(
                                        label = presetName,
                                        selected = eqState.activePresetName == presetName,
                                        accent = accent,
                                        onClick = {
                                            performHaptic()
                                            equalizerViewModel.applyBuiltInPreset(presetName)
                                        }
                                    )
                                }
                            }

                            if (customPresets.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "CUSTOM PRESETS",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (!isProActive) ProMiniBadge(accent = accent)
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    customPresets.forEach { preset ->
                                        PanelChoiceChip(
                                            label = preset.name,
                                            selected = isProActive && eqState.activePresetName == preset.name,
                                            locked = !isProActive,
                                            accent = accent,
                                            onClick = {
                                                performHaptic()
                                                if (!isProActive || !equalizerViewModel.applyCustomPreset(preset)) {
                                                    handleLockedTap()
                                                }
                                            }
                                        )
                                    }
                                }
                            }

                            // Compact live frequency band sliders
                            if (eqState.bands.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "BAND ADJUSTMENTS",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "Reset",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = accent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                performHaptic()
                                                equalizerViewModel.resetEqualizer()
                                            }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                eqState.bands.forEach { band ->
                                    val dbValue = band.levelMillibels / 100f
                                    PanelSlider(
                                        label = band.label,
                                        valueText = String.format(Locale.US, "%+.1f dB", dbValue),
                                        value = band.levelMillibels.toFloat(),
                                        valueRange = eqState.minLevelMillibels.toFloat()..eqState.maxLevelMillibels.toFloat(),
                                        accent = accent,
                                        enabled = eqState.isEnabled,
                                        onValueChange = {
                                            equalizerViewModel.setBandLevel(band.index, it.roundToInt())
                                        }
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                            Spacer(modifier = Modifier.height(10.dp))

                            // PRO Advanced DSP Sliders
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "STUDIO PRO DSP",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!isProActive) ProMiniBadge(accent = accent)
                            }
                            Spacer(modifier = Modifier.height(6.dp))

                            if (eqState.bassBoostSupported) {
                                PanelSlider(
                                    label = "Bass Boost",
                                    valueText = "${(eqState.bassBoostStrength / 10f).roundToInt()}%",
                                    value = eqState.bassBoostStrength.toFloat(),
                                    valueRange = 0f..1000f,
                                    accent = accent,
                                    enabled = isProActive,
                                    locked = !isProActive,
                                    onLockedTap = handleLockedTap,
                                    onValueChange = {
                                        if (!isProActive || !equalizerViewModel.setBassBoost(it.roundToInt())) handleLockedTap()
                                    }
                                )
                            } else {
                                InlineInfoNote("Bass Boost is not supported by this audio output device.")
                            }

                            if (eqState.virtualizerSupported) {
                                PanelSlider(
                                    label = "Virtualizer",
                                    valueText = "${(eqState.virtualizerStrength / 10f).roundToInt()}%",
                                    value = eqState.virtualizerStrength.toFloat(),
                                    valueRange = 0f..1000f,
                                    accent = accent,
                                    enabled = isProActive,
                                    locked = !isProActive,
                                    onLockedTap = handleLockedTap,
                                    onValueChange = {
                                        if (!isProActive || !equalizerViewModel.setVirtualizer(it.roundToInt())) handleLockedTap()
                                    }
                                )
                            } else {
                                InlineInfoNote("Virtualizer is not supported by this audio output device.")
                            }

                            if (eqState.loudnessSupported) {
                                PanelSlider(
                                    label = "Loudness Enhancer",
                                    valueText = String.format(Locale.US, "+%.1f dB", eqState.loudnessGainMillibels / 100f),
                                    value = eqState.loudnessGainMillibels.toFloat(),
                                    valueRange = 0f..1500f,
                                    accent = accent,
                                    enabled = isProActive,
                                    locked = !isProActive,
                                    onLockedTap = handleLockedTap,
                                    onValueChange = {
                                        if (!isProActive || !equalizerViewModel.setLoudnessGain(it.roundToInt())) handleLockedTap()
                                    }
                                )
                            }

                            if (eqState.preampSupported) {
                                PanelSlider(
                                    label = "Preamp Gain",
                                    valueText = String.format(Locale.US, "%+.1f dB", eqState.preampGainDb),
                                    value = eqState.preampGainDb,
                                    valueRange = -12f..12f,
                                    accent = accent,
                                    enabled = isProActive,
                                    locked = !isProActive,
                                    onLockedTap = handleLockedTap,
                                    onValueChange = {
                                        if (!isProActive || !equalizerViewModel.setPreampGain(it)) handleLockedTap()
                                    }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        PanelInlineButton(
                            icon = Icons.Rounded.Tune,
                            label = "Open Full Equalizer",
                            accent = accent,
                            onClick = {
                                performHaptic()
                                onOpenEqualizer()
                            }
                        )
                    }
                }

                // =========================================================================
                // 3. SMART PLAYBACK
                // =========================================================================
                item(key = "section_smart_playback") {
                    PanelSectionHeader(
                        icon = Icons.Rounded.Headphones,
                        title = "SMART PLAYBACK",
                        accent = accent
                    )
                }

                // Smart Shuffle
                item(key = "card_smart_shuffle") {
                    ToggleControlCard(
                        icon = Icons.Rounded.Shuffle,
                        title = "Smart Shuffle",
                        subtitle = when {
                            !isProActive -> "Artist-balanced intelligent queue order"
                            isSmartShuffle -> "Active • Minimizing back-to-back artists"
                            else -> "Off • Current mode: ${playerState.playbackMode.label}"
                        },
                        checked = isProActive && isSmartShuffle,
                        locked = !isProActive,
                        accent = accent,
                        onToggle = { enabled ->
                            performHaptic()
                            if (!isProActive) {
                                handleLockedTap()
                            } else {
                                playerViewModel.setPlaybackMode(
                                    if (enabled) PlaybackMode.SMART_SHUFFLE else PlaybackMode.NORMAL
                                )
                            }
                        }
                    )
                }

                // Smart Crossfade
                item(key = "card_smart_crossfade") {
                    val crossfadeOn = isProActive && appSettings.smoothTransitionsEnabled
                    val hasNextTrack = playerState.queue.size > 1 && (
                        playerState.currentQueueIndex in 0 until playerState.queue.lastIndex ||
                            playerState.repeatMode == RepeatModeOption.ALL
                        )
                    val canPreviewCrossfade = crossfadeOn &&
                        isLocalTrack &&
                        playerState.repeatMode != RepeatModeOption.ONE &&
                        hasNextTrack

                    LiquidGlassSurface(
                        shape = RoundedCornerShape(20.dp),
                        highlighted = crossfadeOn,
                        elevation = 0.dp,
                        glassOpacity = if (crossfadeOn) 0.96f else 0.78f
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconTile(icon = Icons.Rounded.CompareArrows, active = crossfadeOn, accent = accent)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "Smart Crossfade",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!isProActive) ProMiniBadge(accent = accent)
                                    }
                                    Text(
                                        text = when {
                                            !isProActive -> "Dual-deck equal-power overlap (1–12s)"
                                            crossfadeOn -> "${appSettings.crossfadeSeconds}s overlap active"
                                            else -> "Off • ${appSettings.crossfadeSeconds}s configured"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                ControlSwitch(
                                    checked = crossfadeOn,
                                    locked = !isProActive,
                                    accent = accent,
                                    onCheckedChange = { enabled ->
                                        performHaptic()
                                        if (!isProActive || !audioEffectsViewModel.setSmartCrossfadeEnabled(enabled)) {
                                            handleLockedTap()
                                        }
                                    }
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            PanelSlider(
                                label = "Overlap Duration",
                                valueText = "${appSettings.crossfadeSeconds}s",
                                value = appSettings.crossfadeSeconds.toFloat(),
                                valueRange = TrackTransitionEngine.MIN_CROSSFADE_SECONDS.toFloat()..
                                    TrackTransitionEngine.MAX_CROSSFADE_SECONDS.toFloat(),
                                steps = TrackTransitionEngine.MAX_CROSSFADE_SECONDS - TrackTransitionEngine.MIN_CROSSFADE_SECONDS - 1,
                                accent = accent,
                                enabled = isProActive,
                                locked = !isProActive,
                                onLockedTap = handleLockedTap,
                                onValueChange = {
                                    if (!isProActive || !audioEffectsViewModel.setSmartCrossfadeSeconds(it.roundToInt())) {
                                        handleLockedTap()
                                    }
                                }
                            )

                            if (isProActive && crossfadeOn && playerState.repeatMode == RepeatModeOption.ONE) {
                                InlineInfoNote("Turn off Repeat One for crossfade between tracks.")
                            } else if (canPreviewCrossfade) {
                                Spacer(modifier = Modifier.height(6.dp))
                                PanelInlineButton(
                                    icon = Icons.Rounded.PlayArrow,
                                    label = "Preview Crossfade",
                                    accent = accent,
                                    onClick = {
                                        performHaptic()
                                        audioEffectsViewModel.previewSmartCrossfade()
                                    }
                                )
                            }
                        }
                    }
                }

                // Gapless Playback
                item(key = "card_gapless") {
                    ToggleControlCard(
                        icon = Icons.Rounded.Waves,
                        title = "Gapless Playback",
                        subtitle = if (!isProActive) {
                            "Zero-gap album & live concert transitions"
                        } else if (appSettings.gaplessPlayback) {
                            "Active • Seamless track boundaries"
                        } else {
                            "Off"
                        },
                        checked = isProActive && appSettings.gaplessPlayback,
                        locked = !isProActive,
                        accent = accent,
                        onToggle = { enabled ->
                            performHaptic()
                            if (!isProActive || !settingsViewModel.setGaplessPlayback(enabled)) {
                                handleLockedTap()
                            }
                        }
                    )
                }

                // Smart Silence Skip
                item(key = "card_smart_silence") {
                    val silenceOn = isProActive && appSettings.smartSilenceEnabled
                    ExpandableControlCard(
                        icon = Icons.Rounded.FastForward,
                        title = "Smart Silence Skip",
                        subtitle = if (!isProActive) {
                            "Auto-trim dead air & long silent pauses"
                        } else if (silenceOn) {
                            "${appSettings.smartSilenceSensitivity.label} • ${formatMsAsSec(appSettings.smartSilenceMinDurationMs)} min"
                        } else {
                            "Off"
                        },
                        checked = silenceOn,
                        locked = !isProActive,
                        expanded = silenceExpanded,
                        accent = accent,
                        onToggle = { enabled ->
                            performHaptic()
                            if (!isProActive || !settingsViewModel.setSmartSilenceEnabled(enabled)) {
                                handleLockedTap()
                            } else if (enabled) {
                                silenceExpanded = true
                            }
                        },
                        onExpandClick = { silenceExpanded = !silenceExpanded }
                    ) {
                        Text(
                            text = "SENSITIVITY",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SmartSilenceSensitivity.entries.forEach { sens ->
                                PanelChoiceChip(
                                    label = sens.label,
                                    selected = appSettings.smartSilenceSensitivity == sens,
                                    accent = accent,
                                    onClick = {
                                        performHaptic()
                                        if (!isProActive || !settingsViewModel.setSmartSilenceSensitivity(sens)) {
                                            handleLockedTap()
                                        }
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        PanelSlider(
                            label = "Min Silence Duration",
                            valueText = formatMsAsSec(appSettings.smartSilenceMinDurationMs),
                            value = appSettings.smartSilenceMinDurationMs / 1000f,
                            valueRange = (SmartSilenceConfig.MIN_ALLOWED_SILENCE_MS / 1000f)..
                                (SmartSilenceConfig.MAX_ALLOWED_SILENCE_MS / 1000f),
                            accent = accent,
                            enabled = isProActive,
                            onValueChange = { sec ->
                                val ms = (sec * 1000f).roundToInt().coerceIn(
                                    SmartSilenceConfig.MIN_ALLOWED_SILENCE_MS,
                                    SmartSilenceConfig.MAX_ALLOWED_SILENCE_MS
                                )
                                if (!isProActive || !settingsViewModel.setSmartSilenceMinDurationMs(ms)) {
                                    handleLockedTap()
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "SCOPE",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SmartSilenceScope.entries.forEach { scope ->
                                PanelChoiceChip(
                                    label = scope.label,
                                    selected = appSettings.smartSilenceScope == scope,
                                    accent = accent,
                                    onClick = {
                                        performHaptic()
                                        if (!isProActive || !settingsViewModel.setSmartSilenceScope(scope)) {
                                            handleLockedTap()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                // =========================================================================
                // 4. AUDIO TRANSITIONS
                // =========================================================================
                item(key = "section_transitions") {
                    PanelSectionHeader(
                        icon = Icons.Rounded.CompareArrows,
                        title = "AUDIO TRANSITIONS",
                        accent = accent
                    )
                }

                // Global Fade In & Fade Out (Always Free)
                item(key = "card_global_fade") {
                    val globalFade = effectsState.globalFade
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(20.dp),
                        highlighted = globalFade.hasAnyFadeEnabled,
                        elevation = 0.dp,
                        glassOpacity = if (globalFade.hasAnyFadeEnabled) 0.94f else 0.78f
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Fade In & Fade Out",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White
                                )
                                Text(
                                    text = "Global",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))

                            // Fade In
                            InlineSwitchRow(
                                label = "Fade In",
                                checked = globalFade.fadeInEnabled,
                                accent = accent,
                                onCheckedChange = { enabled ->
                                    performHaptic()
                                    audioEffectsViewModel.setGlobalFadeConfig(
                                        globalFade.copy(fadeInEnabled = enabled)
                                    )
                                }
                            )
                            AnimatedVisibility(visible = globalFade.fadeInEnabled) {
                                PanelSlider(
                                    label = "Fade In Duration",
                                    valueText = formatSec(globalFade.fadeInSeconds),
                                    value = globalFade.fadeInSeconds,
                                    valueRange = TrackFadeConfig.MIN_FADE_SECONDS..TrackFadeConfig.MAX_FADE_SECONDS,
                                    accent = accent,
                                    enabled = true,
                                    onValueChange = {
                                        audioEffectsViewModel.setGlobalFadeConfig(
                                            globalFade.copy(fadeInSeconds = it)
                                        )
                                    }
                                )
                            }

                            Spacer(modifier = Modifier.height(4.dp))

                            // Fade Out
                            InlineSwitchRow(
                                label = "Fade Out",
                                checked = globalFade.fadeOutEnabled,
                                accent = accent,
                                onCheckedChange = { enabled ->
                                    performHaptic()
                                    audioEffectsViewModel.setGlobalFadeConfig(
                                        globalFade.copy(fadeOutEnabled = enabled)
                                    )
                                }
                            )
                            AnimatedVisibility(visible = globalFade.fadeOutEnabled) {
                                PanelSlider(
                                    label = "Fade Out Duration",
                                    valueText = formatSec(globalFade.fadeOutSeconds),
                                    value = globalFade.fadeOutSeconds,
                                    valueRange = TrackFadeConfig.MIN_FADE_SECONDS..TrackFadeConfig.MAX_FADE_SECONDS,
                                    accent = accent,
                                    enabled = true,
                                    onValueChange = {
                                        audioEffectsViewModel.setGlobalFadeConfig(
                                            globalFade.copy(fadeOutSeconds = it)
                                        )
                                    }
                                )
                            }

                            if (globalFade.hasAnyFadeEnabled && isLocalTrack) {
                                Spacer(modifier = Modifier.height(6.dp))
                                PanelInlineButton(
                                    icon = Icons.Rounded.PlayArrow,
                                    label = "Preview Fade",
                                    accent = accent,
                                    onClick = {
                                        performHaptic()
                                        audioEffectsViewModel.previewFade(globalFade)
                                    }
                                )
                            }
                        }
                    }
                }

                // Per-Track Advanced Fade Override (PRO: ADVANCED_FADE)
                item(key = "card_track_fade_override") {
                    ExpandableControlCard(
                        icon = Icons.Rounded.AutoAwesome,
                        title = "Advanced Per-Track Fade",
                        subtitle = when {
                            !isProActive -> "Custom Fade In / Out per individual song"
                            currentSong == null -> "Play a track to customize its fade"
                            hasTrackFadeOverride -> "Custom override active for \"${currentSong.title}\""
                            else -> "Using global defaults for this track"
                        },
                        checked = isProActive && hasTrackFadeOverride,
                        locked = !isProActive,
                        expanded = trackFadeExpanded,
                        accent = accent,
                        onToggle = { enabled ->
                            performHaptic()
                            if (!isProActive) {
                                handleLockedTap()
                            } else if (currentSongId > 0L) {
                                if (enabled) {
                                    audioEffectsViewModel.setTrackFadeOverride(
                                        currentSongId,
                                        effectsState.globalFade.copy(
                                            fadeInEnabled = true,
                                            fadeOutEnabled = true
                                        )
                                    )
                                    trackFadeExpanded = true
                                } else {
                                    audioEffectsViewModel.clearTrackFadeOverride(currentSongId)
                                }
                            }
                        },
                        onExpandClick = { trackFadeExpanded = !trackFadeExpanded }
                    ) {
                        if (currentSong == null || currentSongId <= 0L) {
                            InlineInfoNote("Start playing a track to save a custom per-track fade.")
                        } else {
                            InlineSwitchRow(
                                label = "Track Fade In",
                                checked = isProActive && trackOverrideConfig.fadeInEnabled,
                                accent = accent,
                                onCheckedChange = { enabled ->
                                    if (!isProActive || !audioEffectsViewModel.setTrackFadeOverride(
                                            currentSongId,
                                            trackOverrideConfig.copy(fadeInEnabled = enabled)
                                        )
                                    ) handleLockedTap()
                                }
                            )
                            PanelSlider(
                                label = "In Duration",
                                valueText = formatSec(trackOverrideConfig.fadeInSeconds),
                                value = trackOverrideConfig.fadeInSeconds,
                                valueRange = TrackFadeConfig.MIN_FADE_SECONDS..TrackFadeConfig.MAX_FADE_SECONDS,
                                accent = accent,
                                enabled = isProActive && trackOverrideConfig.fadeInEnabled,
                                onValueChange = {
                                    if (!isProActive || !audioEffectsViewModel.setTrackFadeOverride(
                                            currentSongId,
                                            trackOverrideConfig.copy(fadeInSeconds = it, fadeInEnabled = true)
                                        )
                                    ) handleLockedTap()
                                }
                            )
                            InlineSwitchRow(
                                label = "Track Fade Out",
                                checked = isProActive && trackOverrideConfig.fadeOutEnabled,
                                accent = accent,
                                onCheckedChange = { enabled ->
                                    if (!isProActive || !audioEffectsViewModel.setTrackFadeOverride(
                                            currentSongId,
                                            trackOverrideConfig.copy(fadeOutEnabled = enabled)
                                        )
                                    ) handleLockedTap()
                                }
                            )
                            PanelSlider(
                                label = "Out Duration",
                                valueText = formatSec(trackOverrideConfig.fadeOutSeconds),
                                value = trackOverrideConfig.fadeOutSeconds,
                                valueRange = TrackFadeConfig.MIN_FADE_SECONDS..TrackFadeConfig.MAX_FADE_SECONDS,
                                accent = accent,
                                enabled = isProActive && trackOverrideConfig.fadeOutEnabled,
                                onValueChange = {
                                    if (!isProActive || !audioEffectsViewModel.setTrackFadeOverride(
                                            currentSongId,
                                            trackOverrideConfig.copy(fadeOutSeconds = it, fadeOutEnabled = true)
                                        )
                                    ) handleLockedTap()
                                }
                            )
                            if (hasTrackFadeOverride && isProActive) {
                                Spacer(modifier = Modifier.height(6.dp))
                                PanelInlineButton(
                                    icon = Icons.Rounded.Close,
                                    label = "Clear Track Override",
                                    accent = accent,
                                    onClick = {
                                        performHaptic()
                                        audioEffectsViewModel.clearTrackFadeOverride(currentSongId)
                                    }
                                )
                            }
                        }
                    }
                }

                // Crossfade coordination status note (avoids duplicate conflicting slider)
                item(key = "card_crossfade_sync_note") {
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(16.dp),
                        elevation = 0.dp,
                        glassOpacity = 0.62f
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Crossfade Sync",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White
                                )
                                Text(
                                    text = if (isProActive && appSettings.smoothTransitionsEnabled) {
                                        "Synced with Smart Crossfade (${appSettings.crossfadeSeconds}s equal-power)"
                                    } else {
                                        "Adjusted via Smart Crossfade above"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = if (isProActive && appSettings.smoothTransitionsEnabled) {
                                    "${appSettings.crossfadeSeconds}s"
                                } else {
                                    "OFF"
                                },
                                style = NovaMonoTelemetry.copy(fontWeight = FontWeight.Bold),
                                color = if (isProActive && appSettings.smoothTransitionsEnabled) accent else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPanelHeader(
    isProActive: Boolean,
    isFounder: Boolean,
    sourceLabel: String,
    activeCount: Int,
    accent: Color,
    accentGlow: Color,
    reducedMotion: Boolean,
    onClose: () -> Unit
) {
    val glowAlpha by if (reducedMotion) {
        remember { mutableStateOf(0.45f) }
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "pro_panel_header_glow")
        infiniteTransition.animateFloat(
            initialValue = 0.30f,
            targetValue = 0.72f,
            animationSpec = infiniteRepeatable(
                animation = tween(1900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "header_glow_alpha"
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            accent.copy(alpha = 0.28f),
                            accentGlow.copy(alpha = 0.14f)
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    color = accentGlow.copy(alpha = glowAlpha),
                    shape = RoundedCornerShape(14.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isFounder) Icons.Rounded.WorkspacePremium else Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = if (isFounder) FounderGoldGlow else Color.White,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "NOVA STUDIO PRO",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.6.sp
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (isProActive) accent.copy(alpha = 0.22f)
                            else Color.White.copy(alpha = 0.08f)
                        )
                        .border(
                            width = 0.75.dp,
                            color = if (isProActive) accentGlow.copy(alpha = 0.65f)
                            else Color.White.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(50)
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = when {
                            isFounder -> "FOUNDER"
                            isProActive -> "ACTIVE"
                            else -> "FREE"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = if (isFounder) FounderGoldGlow else Color.White
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = when {
                    isProActive && activeCount > 0 -> "$activeCount PRO features active • $sourceLabel"
                    isProActive -> sourceLabel
                    else -> "Preview all Studio PRO controls • Tap locked items to upgrade"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f))
                .border(0.75.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close Studio PRO Panel",
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
}

@Composable
private fun UpgradeBannerCard(onUpgrade: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        NovaRedPrimary.copy(alpha = 0.24f),
                        Color(0xFF1F0A0F)
                    )
                )
            )
            .border(
                width = 1.dp,
                color = NovaRedGlow.copy(alpha = 0.48f),
                shape = RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onUpgrade)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = NovaRedGlow,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Unlock NOVA Studio PRO",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
                Text(
                    text = "Reverb, Spatial Audio, Smart Crossfade, Silence Skip & more",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 2
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "Upgrade",
                tint = Color.White
            )
        }
    }
}

@Composable
private fun PanelSectionHeader(
    icon: ImageVector,
    title: String,
    accent: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.25.sp
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ExpandableControlCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    locked: Boolean,
    expanded: Boolean,
    accent: Color,
    onToggle: (Boolean) -> Unit,
    onExpandClick: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val reducedMotion = LocalReducedMotion.current
    LiquidGlassSurface(
        shape = RoundedCornerShape(20.dp),
        highlighted = checked,
        elevation = 0.dp,
        glassOpacity = if (checked) 0.96f else 0.78f
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpandClick)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconTile(icon = icon, active = checked, accent = accent)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (locked) ProMiniBadge(accent = accent)
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .size(20.dp)
                )
                ControlSwitch(
                    checked = checked,
                    locked = locked,
                    accent = accent,
                    onCheckedChange = onToggle
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = if (reducedMotion) fadeIn(snap()) else expandVertically(tween(200)) + fadeIn(tween(180)),
                exit = if (reducedMotion) fadeOut(snap()) else shrinkVertically(tween(180)) + fadeOut(tween(120))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                ) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    Spacer(modifier = Modifier.height(10.dp))
                    content()
                }
            }
        }
    }
}

@Composable
private fun ToggleControlCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    locked: Boolean,
    accent: Color,
    onToggle: (Boolean) -> Unit
) {
    LiquidGlassSurface(
        shape = RoundedCornerShape(20.dp),
        highlighted = checked,
        elevation = 0.dp,
        glassOpacity = if (checked) 0.96f else 0.78f,
        onClick = { onToggle(!checked) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconTile(icon = icon, active = checked, accent = accent)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (locked) ProMiniBadge(accent = accent)
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            ControlSwitch(
                checked = checked,
                locked = locked,
                accent = accent,
                onCheckedChange = onToggle
            )
        }
    }
}

@Composable
private fun PanelActionRowCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    locked: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    LiquidGlassSurface(
        shape = RoundedCornerShape(20.dp),
        elevation = 0.dp,
        glassOpacity = 0.78f,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconTile(icon = icon, active = false, accent = accent)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (locked) ProMiniBadge(accent = accent)
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = if (locked) Icons.Rounded.Lock else Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = if (locked) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun IconTile(
    icon: ImageVector,
    active: Boolean,
    accent: Color
) {
    val reducedMotion = LocalReducedMotion.current
    val bgColor by animateColorAsState(
        targetValue = if (active) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f),
        animationSpec = if (reducedMotion) snap() else tween(180),
        label = "icon_tile_bg"
    )
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) accent else Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun ControlSwitch(
    checked: Boolean,
    locked: Boolean,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    if (locked) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.06f))
                .border(0.75.dp, accent.copy(alpha = 0.45f), CircleShape)
                .clickable { onCheckedChange(true) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = "Locked — Upgrade to Studio PRO",
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
        }
    } else {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accent,
                uncheckedThumbColor = Color.White.copy(alpha = 0.82f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.18f)
            )
        )
    }
}

@Composable
private fun ProMiniBadge(accent: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.18f))
            .border(BorderStroke(0.6.dp, accent.copy(alpha = 0.55f)), RoundedCornerShape(50))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(9.dp)
        )
        Text(
            text = "PRO",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 8.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.6.sp
            ),
            color = Color.White
        )
    }
}

@Composable
private fun PanelChoiceChip(
    label: String,
    selected: Boolean,
    accent: Color,
    locked: Boolean = false,
    onClick: () -> Unit
) {
    val bgColor = if (selected) accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f)
    val borderColor = if (selected) accent.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.12f)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .border(0.8.dp, borderColor, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (locked) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(11.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun InlineSwitchRow(
    label: String,
    checked: Boolean,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = Color.White
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accent,
                uncheckedThumbColor = Color.White.copy(alpha = 0.80f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.18f)
            )
        )
    }
}

@Composable
private fun PanelSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accent: Color,
    enabled: Boolean,
    steps: Int = 0,
    locked: Boolean = false,
    onLockedTap: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit
) {
    val safeValue = value.coerceIn(valueRange.start, valueRange.endInclusive)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (locked && onLockedTap != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onLockedTap
                    )
                } else {
                    Modifier
                }
            )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = if (enabled) Color.White.copy(alpha = 0.88f) else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = valueText,
                style = NovaMonoTelemetry.copy(fontSize = 11.5.sp),
                color = if (enabled) accent else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            Slider(
                value = safeValue,
                onValueChange = { next ->
                    if (!locked) onValueChange(next)
                },
                valueRange = valueRange,
                steps = steps,
                enabled = enabled && !locked,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = accent,
                    inactiveTrackColor = Color.White.copy(alpha = 0.12f),
                    disabledThumbColor = Color.White.copy(alpha = 0.35f),
                    disabledActiveTrackColor = Color.White.copy(alpha = 0.18f),
                    disabledInactiveTrackColor = Color.White.copy(alpha = 0.08f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
            )
            if (locked && onLockedTap != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onLockedTap
                        )
                )
            }
        }
    }
}

@Composable
private fun PanelInlineButton(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.16f))
            .border(0.8.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White
        )
    }
}

@Composable
private fun InlineInfoNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    )
}

private fun formatSec(seconds: Float): String =
    String.format(Locale.US, "%.1fs", seconds)

private fun formatMsAsSec(ms: Int): String =
    String.format(Locale.US, "%.1fs", ms / 1000f)
