package com.novamusic.player.ui.effects

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.audio.AudioEffectsState
import com.novamusic.player.audio.AudioLevelsSnapshot
import com.novamusic.player.audio.CrossfadePreset
import com.novamusic.player.audio.ReverbConfig
import com.novamusic.player.audio.ReverbMode
import com.novamusic.player.audio.ReverbPreset
import com.novamusic.player.audio.SlowedPitchMode
import com.novamusic.player.audio.SpatialPreset
import com.novamusic.player.audio.TrackFadeConfig
import com.novamusic.player.audio.TrackFadeEngine
import com.novamusic.player.audio.TrackTransitionEngine
import com.novamusic.player.data.model.RepeatModeOption
import com.novamusic.player.data.youtube.isYouTubeTrack
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LiquidGlassTopBar
import com.novamusic.player.ui.components.LocalReducedMotion
import com.novamusic.player.ui.components.rememberNovaHaptic
import com.novamusic.player.ui.premium.StudioProStatusBanner
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.ui.theme.NovaRedGlow
import com.novamusic.player.ui.theme.NovaRedPrimary
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun AudioEffectsScreen(
    viewModel: AudioEffectsViewModel,
    onBack: () -> Unit,
    bottomContentPadding: Dp,
    onOpenAccount: () -> Unit = {},
    onOpenStudioPro: () -> Unit = {}
) {
    val fxState by viewModel.effectsState.collectAsStateWithLifecycle()
    val accessState by viewModel.accessState.collectAsStateWithLifecycle()
    val isProUnlocked = accessState.isProActive
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle()
    val reducedMotion = LocalReducedMotion.current
    val performHaptic = rememberNovaHaptic()

    var showPremiumDialog by remember { mutableStateOf(false) }
    var liveLevels by remember { mutableStateOf(AudioLevelsSnapshot()) }
    var visualizerPhase by remember { mutableFloatStateOf(0f) }

    // Poll lock-free real-time audio levels from NovaAudioEffectsProcessor while screen is open.
    LaunchedEffect(Unit) {
        while (true) {
            val sampled = viewModel.readLiveLevels()
            liveLevels = sampled
            if (!reducedMotion && (playerState.isPlaying || sampled.peak > 0.01f)) {
                visualizerPhase = (visualizerPhase + 0.14f) % (PI.toFloat() * 2f)
            }
            delay(if (reducedMotion) 180L else 55L)
        }
    }

    val currentSong = playerState.currentSong
    val currentSongId = currentSong?.id ?: -1L
    val hasTrackOverride = currentSongId > 0L && fxState.trackFadeOverrides.containsKey(currentSongId)
    val activeTrackFade = if (hasTrackOverride && fxState.isPremiumUnlocked) {
        fxState.trackFadeOverrides[currentSongId] ?: fxState.globalFade
    } else {
        fxState.globalFade
    }

    val navBarInsetBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val resolvedBottomPadding = maxOf(bottomContentPadding, navBarInsetBottom) + 32.dp

    val requirePremium: (Boolean) -> Unit = { allowed ->
        if (!allowed) {
            performHaptic()
            onOpenStudioPro()
        }
    }

    val subtitleText = when {
        fxState.activeEffectCount > 0 ->
            "${fxState.activeEffectCount} active • Real-time PCM DSP"
        accessState.isFounderPro ->
            "FOUNDER PRO active • Direct signal"
        fxState.isPremiumUnlocked ->
            "Studio PRO active • Direct signal"
        else ->
            "Real-time Audio Effects Studio"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = resolvedBottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "fx_topbar") {
            LiquidGlassTopBar(
                title = "Audio Effects Pro",
                subtitle = subtitleText,
                leadingAction = {
                    LiquidGlassIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        size = 40.dp,
                        iconSize = 20.dp,
                        onClick = onBack
                    )
                },
                trailingActions = {
                    LiquidGlassIconButton(
                        icon = Icons.Rounded.RestartAlt,
                        contentDescription = "Reset All Effects",
                        size = 40.dp,
                        iconSize = 20.dp,
                        onClick = {
                            performHaptic()
                            viewModel.resetAllEffects()
                        }
                    )
                }
            )
        }

        // Live Audio Visualizer & Active Effects Summary
        item(key = "fx_visualizer") {
            LiveAudioVisualizerCard(
                fxState = fxState,
                levels = liveLevels,
                isPlaying = playerState.isPlaying,
                phase = visualizerPhase,
                currentTrackTitle = currentSong?.title,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Studio PRO Status / Upgrade Banner
        item(key = "fx_premium_banner") {
            StudioProStatusBanner(
                tier = accessState.tier,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                onClick = {
                    performHaptic()
                    onOpenStudioPro()
                }
            )
        }

        // REVERB PRO (Normal / Slowed + Reverb / Stadium — mutually exclusive)
        item(key = "fx_reverb_pro") {
            ReverbProCard(
                fxState = fxState,
                locked = !fxState.isPremiumUnlocked,
                onToggleEnabled = { checked ->
                    performHaptic()
                    requirePremium(viewModel.setReverbEnabled(checked))
                },
                onSelectMode = { mode ->
                    performHaptic()
                    requirePremium(viewModel.selectReverbMode(mode))
                },
                onSelectPreset = { preset ->
                    performHaptic()
                    requirePremium(viewModel.selectReverbPreset(preset))
                },
                onIntensityChange = { requirePremium(viewModel.setReverbIntensity(it)) },
                onRoomSizeChange = { requirePremium(viewModel.setReverbRoomSize(it)) },
                onDecayChange = { requirePremium(viewModel.setReverbDecayTime(it)) },
                onWetDryChange = { requirePremium(viewModel.setReverbWetDryMix(it)) },
                onSlowedSpeedChange = { requirePremium(viewModel.setSlowedSpeed(it)) },
                onSlowedPitchModeChange = { mode ->
                    performHaptic()
                    requirePremium(viewModel.setSlowedPitchMode(mode))
                },
                onSlowedIntensityChange = { requirePremium(viewModel.setSlowedReverbIntensity(it)) },
                onSlowedDecayChange = { requirePremium(viewModel.setSlowedDecayTime(it)) },
                onSlowedWetDryChange = { requirePremium(viewModel.setSlowedWetDryMix(it)) },
                onStadiumRoomSizeChange = { requirePremium(viewModel.setStadiumRoomSize(it)) },
                onStadiumDecayChange = { requirePremium(viewModel.setStadiumDecayTime(it)) },
                onStadiumWetDryChange = { requirePremium(viewModel.setStadiumWetDryMix(it)) },
                onStadiumIntensityChange = { requirePremium(viewModel.setStadiumIntensity(it)) },
                onLockedTap = {
                    performHaptic()
                    onOpenStudioPro()
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // SPATIAL AUDIO PRO
        item(key = "fx_spatial_pro") {
            SpatialAudioProCard(
                fxState = fxState,
                locked = !fxState.isPremiumUnlocked,
                onToggleEnabled = { checked ->
                    performHaptic()
                    requirePremium(viewModel.setSpatialEnabled(checked))
                },
                onSelectPreset = { preset ->
                    performHaptic()
                    requirePremium(viewModel.selectSpatialPreset(preset))
                },
                onToggle3DWidening = { checked ->
                    performHaptic()
                    requirePremium(viewModel.setStereoWidening3D(checked))
                },
                onToggleVirtualSurround = { checked ->
                    performHaptic()
                    requirePremium(viewModel.setVirtualSurround(checked))
                },
                onWidthChange = { requirePremium(viewModel.setStereoWidth(it)) },
                onDepthChange = { requirePremium(viewModel.setSpatialDepth(it)) },
                onBalanceChange = { requirePremium(viewModel.setSpatialBalance(it)) },
                onCenterBalance = {
                    performHaptic()
                    requirePremium(viewModel.setSpatialBalance(0f))
                },
                onIntensityChange = { requirePremium(viewModel.setSpatialIntensity(it)) },
                onLockedTap = {
                    performHaptic()
                    onOpenStudioPro()
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // SMART CROSSFADE — DUAL-DECK EQUAL-POWER TRANSITIONS
        item(key = "fx_smart_crossfade") {
            val hasNextQueueTrackForPreview = playerState.queue.size > 1 && (
                playerState.currentQueueIndex in 0 until playerState.queue.lastIndex ||
                    playerState.repeatMode == RepeatModeOption.ALL
                )
            val canPreviewSmartCrossfade = appSettings.smoothTransitionsEnabled &&
                currentSong != null &&
                !currentSong.isYouTubeTrack &&
                playerState.repeatMode != RepeatModeOption.ONE &&
                hasNextQueueTrackForPreview
            val crossfadePreviewHint = when {
                !appSettings.smoothTransitionsEnabled ->
                    "Enable Smart Crossfade to blend overlapping tracks"
                currentSong == null ->
                    "Play a local track to preview live crossfade"
                currentSong.isYouTubeTrack ->
                    "Live dual-deck overlap works with local library tracks"
                playerState.repeatMode == RepeatModeOption.ONE ->
                    "Turn off Repeat One to crossfade into the next track"
                !hasNextQueueTrackForPreview ->
                    "Add another local track in queue to preview live overlap"
                else -> null
            }

            SmartCrossfadeCard(
                enabled = appSettings.smoothTransitionsEnabled && isProUnlocked,
                locked = !isProUnlocked,
                crossfadeSeconds = appSettings.crossfadeSeconds,
                isPlaying = playerState.isPlaying,
                visualizerPhase = visualizerPhase,
                canPreview = canPreviewSmartCrossfade && isProUnlocked,
                previewHint = if (!isProUnlocked) {
                    "Upgrade to Studio PRO to unlock overlapping dual-deck crossfade"
                } else {
                    crossfadePreviewHint
                },
                onToggleEnabled = { checked ->
                    performHaptic()
                    requirePremium(viewModel.setSmartCrossfadeEnabled(checked))
                },
                onSelectDuration = { seconds ->
                    requirePremium(viewModel.setSmartCrossfadeSeconds(seconds))
                },
                onPresetClick = { seconds ->
                    performHaptic()
                    requirePremium(viewModel.setSmartCrossfadeSeconds(seconds))
                },
                onPreviewClick = {
                    performHaptic()
                    requirePremium(viewModel.previewSmartCrossfade())
                },
                onLockedTap = {
                    performHaptic()
                    onOpenStudioPro()
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // FADE IN / FADE OUT — GLOBAL DEFAULTS (FREE)
        item(key = "fx_fade_global") {
            GlobalFadeDefaultsCard(
                config = fxState.globalFade,
                canPreview = playerState.currentSong != null && !playerState.currentSong!!.isYouTubeTrack,
                onConfigChange = { next -> viewModel.setGlobalFadeConfig(next) },
                onPreviewClick = {
                    performHaptic()
                    viewModel.previewFade(fxState.globalFade)
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // FADE IN / FADE OUT — PER-TRACK CUSTOMIZATION (PREMIUM)
        item(key = "fx_fade_track") {
            PerTrackFadeCard(
                songTitle = currentSong?.title,
                songArtist = currentSong?.artist,
                isYouTubeTrack = currentSong?.isYouTubeTrack == true,
                hasCustomOverride = hasTrackOverride,
                config = activeTrackFade,
                locked = !fxState.isPremiumUnlocked,
                canEdit = currentSongId > 0L && currentSong?.isYouTubeTrack != true,
                onConfigChange = { next ->
                    if (currentSongId > 0L) {
                        requirePremium(viewModel.setTrackFadeOverride(currentSongId, next))
                    }
                },
                onResetToGlobal = {
                    performHaptic()
                    if (currentSongId > 0L) {
                        viewModel.clearTrackFadeOverride(currentSongId)
                    }
                },
                onPreviewClick = {
                    performHaptic()
                    viewModel.previewFade(activeTrackFade)
                },
                onLockedTap = {
                    performHaptic()
                    onOpenStudioPro()
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Signal Pipeline Note
        item(key = "fx_pipeline_note") {
            Text(
                text = "Runs directly inside ExoPlayer's audio pipeline with soft-knee clipping protection. " +
                    "Works with local tracks, wired & Bluetooth headphones, background playback, Equalizer, and Smart Silence. " +
                    "Fade curves automatically yield to Crossfade and never override manual volume or skip controls.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp)
            )
        }
    }

    if (showPremiumDialog) {
        NovaPremiumEffectsDialog(
            isSignedIn = authState.isSignedIn,
            accountEmail = authState.userProfile?.email,
            isPremiumUnlocked = fxState.isPremiumUnlocked && authState.isPremiumActive,
            isRestoring = authState.isRestoringPurchases,
            onOpenAccount = {
                performHaptic()
                showPremiumDialog = false
                onOpenAccount()
            },
            onRestorePurchases = {
                performHaptic()
                viewModel.restorePurchases()
            },
            onDismiss = { showPremiumDialog = false }
        )
    }
}

@Composable
private fun LiveAudioVisualizerCard(
    fxState: AudioEffectsState,
    levels: AudioLevelsSnapshot,
    isPlaying: Boolean,
    phase: Float,
    currentTrackTitle: String?,
    modifier: Modifier = Modifier
) {
    val subtleOnSurface = MaterialTheme.colorScheme.onSurfaceVariant
    val activeLabels = fxState.activeEffectLabels
    val anyActive = fxState.isAnyDspActive

    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        highlighted = anyActive,
        accentTint = if (anyActive) NovaRedPrimary else null,
        elevation = if (anyActive) 16.dp else 10.dp,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (anyActive && isPlaying) NovaRedPrimary else if (isPlaying) Color(0xFF4ADE80) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f))
                    )
                    Text(
                        text = when {
                            anyActive && isPlaying -> "LIVE DSP ACTIVE"
                            isPlaying -> "DIRECT SIGNAL"
                            else -> "ENGINE STANDBY"
                        },
                        style = NovaMonoTelemetry.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        color = if (anyActive && isPlaying) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!currentTrackTitle.isNullOrBlank()) {
                    Text(
                        text = currentTrackTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                }
            }

            // Real-time stereo RMS bar visualizer
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(62.dp)
            ) {
                val barCount = 32
                val gap = 4.dp.toPx()
                val totalGap = gap * (barCount - 1)
                val barWidth = ((size.width - totalGap) / barCount).coerceAtLeast(3f)
                val midY = size.height / 2f
                val maxHalfHeight = size.height * 0.44f
                val baseEnergy = if (isPlaying) 0.14f else 0.05f

                for (i in 0 until barCount) {
                    val normPos = i.toFloat() / (barCount - 1).coerceAtLeast(1)
                    val isLeft = normPos < 0.5f
                    val rms = if (isLeft) levels.leftRms else levels.rightRms
                    val energy = (rms * 1.65f + levels.peak * 0.35f).coerceIn(0f, 1f)
                    val envelope = 0.55f + 0.45f * sin((normPos * PI).toFloat())
                    val motion = if (isPlaying) {
                        0.68f + 0.32f * sin(phase * 1.6f + i * 0.55f)
                    } else 0.45f
                    val amplitude = (baseEnergy + energy * envelope * motion).coerceIn(0.06f, 1f)
                    val halfH = maxHalfHeight * amplitude
                    val x = i * (barWidth + gap)
                    val color = if (anyActive) {
                        androidx.compose.ui.graphics.lerp(
                            NovaRedPrimary.copy(alpha = 0.55f),
                            Color(0xFFFF8591),
                            amplitude
                        )
                    } else {
                        subtleOnSurface.copy(alpha = 0.35f + amplitude * 0.45f)
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, midY - halfH),
                        size = Size(barWidth, halfH * 2f),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    )
                }
            }

            // L / R Level Readout & Active Effects Summary
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "L %2d%%  •  R %2d%%",
                        (levels.leftRms * 100f).roundToInt().coerceIn(0, 100),
                        (levels.rightRms * 100f).roundToInt().coerceIn(0, 100)
                    ),
                    style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AnimatedContent(
                    targetState = if (activeLabels.isEmpty()) "No Pro effects active" else activeLabels.joinToString(" • "),
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                    label = "active_fx_summary"
                ) { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (activeLabels.isNotEmpty()) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = if (activeLabels.isNotEmpty()) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun PremiumStatusBanner(
    isPremium: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        highlighted = !isPremium,
        accentTint = NovaRedPrimary,
        elevation = if (isPremium) 6.dp else 12.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                NovaRedPrimary.copy(alpha = if (isPremium) 0.25f else 0.90f),
                                NovaRedGlow.copy(alpha = if (isPremium) 0.14f else 0.65f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isPremium) "NOVA Premium Preview Active" else "Unlock NOVA Premium Audio",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isPremium) {
                        "Reverb Pro, Spatial Audio Pro & per-track fades unlocked"
                    } else {
                        "Reverb Pro • Spatial Audio Pro • Per-track Fade In / Out"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (isPremium) "Manage" else "Unlock",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = if (isPremium) MaterialTheme.colorScheme.onSurfaceVariant else NovaRedGlow
            )
        }
    }
}

@Composable
private fun ReverbProCard(
    fxState: AudioEffectsState,
    locked: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectMode: (ReverbMode) -> Unit,
    onSelectPreset: (ReverbPreset) -> Unit,
    onIntensityChange: (Float) -> Unit,
    onRoomSizeChange: (Float) -> Unit,
    onDecayChange: (Float) -> Unit,
    onWetDryChange: (Float) -> Unit,
    onSlowedSpeedChange: (Float) -> Unit,
    onSlowedPitchModeChange: (SlowedPitchMode) -> Unit,
    onSlowedIntensityChange: (Float) -> Unit,
    onSlowedDecayChange: (Float) -> Unit,
    onSlowedWetDryChange: (Float) -> Unit,
    onStadiumRoomSizeChange: (Float) -> Unit,
    onStadiumDecayChange: (Float) -> Unit,
    onStadiumWetDryChange: (Float) -> Unit,
    onStadiumIntensityChange: (Float) -> Unit,
    onLockedTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cfg = fxState.reverb
    val active = cfg.enabled && !locked
    val headerSubtitle = when (cfg.mode) {
        ReverbMode.NORMAL_REVERB -> cfg.preset.description
        ReverbMode.SLOWED_REVERB -> cfg.mode.description
        ReverbMode.STADIUM_REVERB -> cfg.mode.description
    }

    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        highlighted = active,
        accentTint = if (active) NovaRedPrimary else null,
        elevation = if (active) 14.dp else 9.dp,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            EffectSectionHeader(
                icon = Icons.Rounded.Waves,
                title = "Reverb Studio",
                subtitle = headerSubtitle,
                isPremiumBadge = locked,
                checked = active,
                onCheckedChange = { onToggleEnabled(it) },
                onLockedTap = onLockedTap
            )

            // Mutually exclusive Reverb Mode selector (only one engine runs at a time).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReverbMode.entries.forEach { mode ->
                    val modeBadge = when (mode) {
                        ReverbMode.NORMAL_REVERB -> "Studio"
                        ReverbMode.SLOWED_REVERB -> String.format(Locale.US, "%.2f×", cfg.slowedSpeed)
                        ReverbMode.STADIUM_REVERB -> String.format(Locale.US, "%.1fs", cfg.stadiumDecaySec)
                    }
                    EffectPresetCard(
                        title = mode.label,
                        subtitle = modeBadge,
                        selected = cfg.mode == mode && !locked,
                        locked = locked,
                        onClick = { onSelectMode(mode) }
                    )
                }
            }

            when (cfg.mode) {
                ReverbMode.NORMAL_REVERB -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ReverbPreset.entries.forEach { preset ->
                            val selected = cfg.preset == preset
                            EffectPresetCard(
                                title = preset.label,
                                subtitle = String.format(Locale.US, "%.1fs", preset.defaultDecaySec),
                                selected = selected && !locked,
                                locked = locked,
                                onClick = { onSelectPreset(preset) }
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        EffectSliderRow(
                            label = "Reverb Intensity",
                            valueText = "${(cfg.intensity * 100f).roundToInt()}%",
                            value = cfg.intensity,
                            valueRange = 0f..1f,
                            enabled = active,
                            locked = locked,
                            onValueChange = onIntensityChange,
                            onLockedTap = onLockedTap
                        )
                        EffectSliderRow(
                            label = "Room Size",
                            valueText = "${(cfg.roomSize * 100f).roundToInt()}%",
                            value = cfg.roomSize,
                            valueRange = 0.05f..1f,
                            enabled = active,
                            locked = locked,
                            onValueChange = onRoomSizeChange,
                            onLockedTap = onLockedTap
                        )
                        EffectSliderRow(
                            label = "Decay Time",
                            valueText = String.format(Locale.US, "%.1f s", cfg.decayTimeSec),
                            value = cfg.decayTimeSec,
                            valueRange = ReverbConfig.MIN_DECAY_SEC..ReverbConfig.MAX_DECAY_SEC,
                            enabled = active,
                            locked = locked,
                            onValueChange = onDecayChange,
                            onLockedTap = onLockedTap
                        )
                        EffectSliderRow(
                            label = "Wet / Dry Mix",
                            valueText = "${(cfg.wetDryMix * 100f).roundToInt()}%",
                            value = cfg.wetDryMix,
                            valueRange = 0f..1f,
                            enabled = active,
                            locked = locked,
                            onValueChange = onWetDryChange,
                            onLockedTap = onLockedTap
                        )
                    }
                }

                ReverbMode.SLOWED_REVERB -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SlowedPitchMode.entries.forEach { pitchMode ->
                            val subtitle = when (pitchMode) {
                                SlowedPitchMode.NATURAL -> "Tape pitch"
                                SlowedPitchMode.PRESERVE_PITCH -> "Same key"
                            }
                            EffectPresetCard(
                                title = pitchMode.label,
                                subtitle = subtitle,
                                selected = cfg.slowedPitchMode == pitchMode && !locked,
                                locked = locked,
                                onClick = { onSlowedPitchModeChange(pitchMode) }
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        EffectSliderRow(
                            label = "Playback Speed",
                            valueText = String.format(Locale.US, "%.2f×", cfg.slowedSpeed),
                            value = cfg.slowedSpeed,
                            valueRange = ReverbConfig.MIN_SLOWED_SPEED..ReverbConfig.MAX_SLOWED_SPEED,
                            enabled = active,
                            locked = locked,
                            onValueChange = onSlowedSpeedChange,
                            onLockedTap = onLockedTap
                        )
                        EffectSliderRow(
                            label = "Reverb Intensity",
                            valueText = "${(cfg.slowedReverbIntensity * 100f).roundToInt()}%",
                            value = cfg.slowedReverbIntensity,
                            valueRange = 0f..1f,
                            enabled = active,
                            locked = locked,
                            onValueChange = onSlowedIntensityChange,
                            onLockedTap = onLockedTap
                        )
                        EffectSliderRow(
                            label = "Decay Time",
                            valueText = String.format(Locale.US, "%.1f s", cfg.slowedDecaySec),
                            value = cfg.slowedDecaySec,
                            valueRange = ReverbConfig.MIN_DECAY_SEC..ReverbConfig.MAX_SLOWED_DECAY_SEC,
                            enabled = active,
                            locked = locked,
                            onValueChange = onSlowedDecayChange,
                            onLockedTap = onLockedTap
                        )
                        EffectSliderRow(
                            label = "Wet / Dry Mix",
                            valueText = "${(cfg.slowedWetDryMix * 100f).roundToInt()}%",
                            value = cfg.slowedWetDryMix,
                            valueRange = 0f..1f,
                            enabled = active,
                            locked = locked,
                            onValueChange = onSlowedWetDryChange,
                            onLockedTap = onLockedTap
                        )
                    }

                    Text(
                        text = "Applies in real time without modifying your original audio file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    )
                }

                ReverbMode.STADIUM_REVERB -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        EffectSliderRow(
                            label = "Stadium Size",
                            valueText = "${(cfg.stadiumRoomSize * 100f).roundToInt()}%",
                            value = cfg.stadiumRoomSize,
                            valueRange = 0.35f..1f,
                            enabled = active,
                            locked = locked,
                            onValueChange = onStadiumRoomSizeChange,
                            onLockedTap = onLockedTap
                        )
                        EffectSliderRow(
                            label = "Decay Time",
                            valueText = String.format(Locale.US, "%.1f s", cfg.stadiumDecaySec),
                            value = cfg.stadiumDecaySec,
                            valueRange = ReverbConfig.MIN_STADIUM_DECAY_SEC..ReverbConfig.MAX_STADIUM_DECAY_SEC,
                            enabled = active,
                            locked = locked,
                            onValueChange = onStadiumDecayChange,
                            onLockedTap = onLockedTap
                        )
                        EffectSliderRow(
                            label = "Wet / Dry Mix",
                            valueText = "${(cfg.stadiumWetDryMix * 100f).roundToInt()}%",
                            value = cfg.stadiumWetDryMix,
                            valueRange = 0f..1f,
                            enabled = active,
                            locked = locked,
                            onValueChange = onStadiumWetDryChange,
                            onLockedTap = onLockedTap
                        )
                        EffectSliderRow(
                            label = "Stadium Intensity",
                            valueText = "${(cfg.stadiumIntensity * 100f).roundToInt()}%",
                            value = cfg.stadiumIntensity,
                            valueRange = 0f..1f,
                            enabled = active,
                            locked = locked,
                            onValueChange = onStadiumIntensityChange,
                            onLockedTap = onLockedTap
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpatialAudioProCard(
    fxState: AudioEffectsState,
    locked: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (SpatialPreset) -> Unit,
    onToggle3DWidening: (Boolean) -> Unit,
    onToggleVirtualSurround: (Boolean) -> Unit,
    onWidthChange: (Float) -> Unit,
    onDepthChange: (Float) -> Unit,
    onBalanceChange: (Float) -> Unit,
    onCenterBalance: () -> Unit,
    onIntensityChange: (Float) -> Unit,
    onLockedTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cfg = fxState.spatial
    val active = cfg.enabled && !locked

    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        highlighted = active,
        accentTint = if (active) NovaRedPrimary else null,
        elevation = if (active) 14.dp else 9.dp,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            EffectSectionHeader(
                icon = Icons.Rounded.SurroundSound,
                title = "Spatial Audio Pro",
                subtitle = cfg.preset.description,
                isPremiumBadge = locked,
                checked = active,
                onCheckedChange = { onToggleEnabled(it) },
                onLockedTap = onLockedTap
            )

            // Spatial Presets
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    SpatialPreset.HEADPHONES,
                    SpatialPreset.WIDE_STAGE,
                    SpatialPreset.SURROUND
                ).forEach { preset ->
                    EffectPresetCard(
                        title = preset.label,
                        subtitle = "${(preset.stereoWidth * 100f).roundToInt()}%",
                        selected = cfg.preset == preset && !locked,
                        locked = locked,
                        onClick = { onSelectPreset(preset) }
                    )
                }
            }

            // Feature Switches (3D Stereo Widening & Virtual Surround)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CompactToggleTile(
                    icon = Icons.Rounded.GraphicEq,
                    label = "3D Widening",
                    checked = cfg.stereoWidening3D && !locked,
                    locked = locked,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (locked) onLockedTap() else onToggle3DWidening(!cfg.stereoWidening3D)
                    }
                )
                CompactToggleTile(
                    icon = Icons.Rounded.Headphones,
                    label = "Virtual Surround",
                    checked = cfg.virtualSurround && !locked,
                    locked = locked,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (locked) onLockedTap() else onToggleVirtualSurround(!cfg.virtualSurround)
                    }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EffectSliderRow(
                    label = "Stereo Width",
                    valueText = "${(cfg.stereoWidth * 100f).roundToInt()}%",
                    value = cfg.stereoWidth,
                    valueRange = 0f..2.0f,
                    enabled = active,
                    locked = locked,
                    onValueChange = onWidthChange,
                    onLockedTap = onLockedTap
                )
                EffectSliderRow(
                    label = "Depth",
                    valueText = "${(cfg.depth * 100f).roundToInt()}%",
                    value = cfg.depth,
                    valueRange = 0f..1f,
                    enabled = active,
                    locked = locked,
                    onValueChange = onDepthChange,
                    onLockedTap = onLockedTap
                )
                val balanceLabel = when {
                    abs(cfg.balance) < 0.02f -> "Center"
                    cfg.balance < 0f -> "${(-cfg.balance * 100f).roundToInt()}% L"
                    else -> "${(cfg.balance * 100f).roundToInt()}% R"
                }
                EffectSliderRow(
                    label = "L / R Balance",
                    valueText = balanceLabel,
                    value = cfg.balance,
                    valueRange = -1f..1f,
                    enabled = active,
                    locked = locked,
                    onValueChange = onBalanceChange,
                    onLabelActionClick = if (abs(cfg.balance) >= 0.02f && !locked) onCenterBalance else null,
                    onLockedTap = onLockedTap
                )
                EffectSliderRow(
                    label = "Spatial Intensity",
                    valueText = "${(cfg.spatialIntensity * 100f).roundToInt()}%",
                    value = cfg.spatialIntensity,
                    valueRange = 0f..1f,
                    enabled = active,
                    locked = locked,
                    onValueChange = onIntensityChange,
                    onLockedTap = onLockedTap
                )
            }
        }
    }
}

@Composable
private fun SmartCrossfadeCard(
    enabled: Boolean,
    locked: Boolean,
    crossfadeSeconds: Int,
    isPlaying: Boolean,
    visualizerPhase: Float,
    canPreview: Boolean,
    previewHint: String?,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectDuration: (Int) -> Unit,
    onPresetClick: (Int) -> Unit,
    onPreviewClick: () -> Unit,
    onLockedTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val novaColors = LocalNovaColors.current
    val reducedMotion = LocalReducedMotion.current
    val clampedSaved = TrackTransitionEngine.clampCrossfadeSeconds(crossfadeSeconds)
    var sliderValue by remember(clampedSaved) { mutableFloatStateOf(clampedSaved.toFloat()) }
    val displaySeconds = sliderValue.roundToInt().coerceIn(
        TrackTransitionEngine.MIN_CROSSFADE_SECONDS,
        TrackTransitionEngine.MAX_CROSSFADE_SECONDS
    )
    val activePreset = CrossfadePreset.fromSeconds(displaySeconds)

    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        highlighted = enabled && !locked,
        accentTint = if (enabled && !locked) NovaRedPrimary else null,
        elevation = 10.dp,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EffectSectionHeader(
                icon = Icons.Rounded.SwapHoriz,
                title = "Smart Crossfade",
                subtitle = if (enabled && !locked) {
                    "${displaySeconds}s equal-power overlap • Auto & Next"
                } else {
                    "Genuine dual-deck overlapping transitions"
                },
                isPremiumBadge = locked,
                checked = enabled && !locked,
                onCheckedChange = onToggleEnabled,
                onLockedTap = onLockedTap
            )

            CrossfadeCurvePreviewCanvas(
                enabled = enabled && !locked,
                seconds = displaySeconds,
                isPlaying = isPlaying,
                visualizerPhase = visualizerPhase,
                reducedMotion = reducedMotion
            )

            AnimatedVisibility(
                visible = enabled && !locked,
                enter = if (reducedMotion) fadeIn(snap()) else fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = if (reducedMotion) fadeOut(snap()) else fadeOut(tween(140)) + shrinkVertically(tween(180))
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Presets: Short (3s), Balanced (5s), Smooth (8s), Long (12s)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CrossfadePreset.entries.forEach { preset ->
                            EffectPresetCard(
                                title = preset.label,
                                subtitle = "${preset.seconds}s",
                                selected = activePreset == preset,
                                locked = locked,
                                onClick = {
                                    sliderValue = preset.seconds.toFloat()
                                    onPresetClick(preset.seconds)
                                }
                            )
                        }
                    }

                    // Duration slider: exact 1–12 seconds
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Overlap Duration",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${displaySeconds} s",
                                style = NovaMonoTelemetry.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                                color = NovaRedGlow
                            )
                        }
                        Slider(
                            value = sliderValue,
                            onValueChange = { raw ->
                                sliderValue = raw.coerceIn(
                                    TrackTransitionEngine.MIN_CROSSFADE_SECONDS.toFloat(),
                                    TrackTransitionEngine.MAX_CROSSFADE_SECONDS.toFloat()
                                )
                            },
                            onValueChangeFinished = {
                                onSelectDuration(displaySeconds)
                            },
                            valueRange = TrackTransitionEngine.MIN_CROSSFADE_SECONDS.toFloat()..
                                TrackTransitionEngine.MAX_CROSSFADE_SECONDS.toFloat(),
                            steps = TrackTransitionEngine.MAX_CROSSFADE_SECONDS -
                                TrackTransitionEngine.MIN_CROSSFADE_SECONDS - 1,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = NovaRedPrimary,
                                inactiveTrackColor = novaColors.recessedSurface
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${TrackTransitionEngine.MIN_CROSSFADE_SECONDS}s",
                                style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = activePreset?.description ?: "Custom overlap",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${TrackTransitionEngine.MAX_CROSSFADE_SECONDS}s",
                                style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    LiquidGlassButton(
                        onClick = onPreviewClick,
                        enabled = canPreview,
                        highlighted = canPreview,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 11.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = if (canPreview) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (canPreview) "Preview Crossfade" else "Preview Unavailable",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = if (canPreview) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (previewHint != null) {
                        Text(
                            text = previewHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Text(
                        text = "Dual-deck equal-power blend overrides Fade In / Fade Out during overlap so volume automation never conflicts. " +
                            "Automatically skips ultra-short tracks, Repeat One, same-track replays, and remote streams.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    )
                }
            }

            if (!enabled && previewHint != null) {
                Text(
                    text = previewHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CrossfadeCurvePreviewCanvas(
    enabled: Boolean,
    seconds: Int,
    isPlaying: Boolean,
    visualizerPhase: Float,
    reducedMotion: Boolean
) {
    val subtleOnSurface = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(66.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.24f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        val w = size.width
        val h = size.height
        val plotTop = 5f
        val plotBottom = h - 5f
        val plotHeight = (plotBottom - plotTop).coerceAtLeast(1f)

        // Baseline and midpoint
        drawLine(
            color = subtleOnSurface.copy(alpha = 0.2f),
            start = Offset(0f, plotBottom),
            end = Offset(w, plotBottom),
            strokeWidth = 1.4f
        )

        val overlapFraction = (0.28f + ((seconds - 1f) / 11f) * 0.44f).coerceIn(0.28f, 0.72f)
        val overlapStart = (1f - overlapFraction) * 0.5f
        val overlapEnd = overlapStart + overlapFraction

        // Subtle overlap zone highlight
        drawRoundRect(
            color = (if (enabled) NovaRedPrimary else subtleOnSurface).copy(alpha = if (enabled) 0.14f else 0.06f),
            topLeft = Offset(overlapStart * w, plotTop),
            size = Size(overlapFraction * w, plotHeight),
            cornerRadius = CornerRadius(6f, 6f)
        )

        val outPath = Path()
        val inPath = Path()
        val steps = 64
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val p = ((t - overlapStart) / overlapFraction).coerceIn(0f, 1f)
            val angle = p.toDouble() * (PI / 2.0)
            val outGain = when {
                t <= overlapStart -> 1f
                t >= overlapEnd -> 0f
                else -> cos(angle).toFloat()
            }
            val inGain = when {
                t <= overlapStart -> 0f
                t >= overlapEnd -> 1f
                else -> sin(angle).toFloat()
            }
            val x = t * w
            val outY = plotBottom - outGain * plotHeight
            val inY = plotBottom - inGain * plotHeight
            if (i == 0) {
                outPath.moveTo(x, outY)
                inPath.moveTo(x, inY)
            } else {
                outPath.lineTo(x, outY)
                inPath.lineTo(x, inY)
            }
        }

        val outgoingColor = if (enabled) subtleOnSurface.copy(alpha = 0.85f) else subtleOnSurface.copy(alpha = 0.4f)
        drawPath(
            path = outPath,
            color = outgoingColor,
            style = Stroke(width = 2.8f, cap = StrokeCap.Round)
        )
        drawPath(
            path = inPath,
            brush = Brush.horizontalGradient(
                if (enabled) listOf(NovaRedGlow, NovaRedPrimary, Color(0xFFFF8591))
                else listOf(subtleOnSurface.copy(alpha = 0.35f), subtleOnSurface.copy(alpha = 0.55f))
            ),
            style = Stroke(width = 3.4f, cap = StrokeCap.Round)
        )

        // Subtle live playhead sweep across the overlap zone while playing
        if (enabled && isPlaying && !reducedMotion) {
            val sweep = ((sin(visualizerPhase.toDouble() * 0.65) + 1.0) * 0.5).toFloat()
            val markerX = (overlapStart + sweep * overlapFraction) * w
            val markerAngle = sweep.toDouble() * (PI / 2.0)
            val outMarkerY = plotBottom - cos(markerAngle).toFloat() * plotHeight
            val inMarkerY = plotBottom - sin(markerAngle).toFloat() * plotHeight

            drawLine(
                color = Color.White.copy(alpha = 0.2f),
                start = Offset(markerX, plotTop),
                end = Offset(markerX, plotBottom),
                strokeWidth = 1.4f
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = 4.2f,
                center = Offset(markerX, outMarkerY)
            )
            drawCircle(
                color = NovaRedGlow,
                radius = 4.8f,
                center = Offset(markerX, inMarkerY)
            )
        }
    }
}

@Composable
private fun GlobalFadeDefaultsCard(
    config: TrackFadeConfig,
    canPreview: Boolean,
    onConfigChange: (TrackFadeConfig) -> Unit,
    onPreviewClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        highlighted = config.hasAnyFadeEnabled,
        accentTint = if (config.hasAnyFadeEnabled) NovaRedPrimary else null,
        elevation = 10.dp,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = if (config.hasAnyFadeEnabled) NovaRedPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "Global Fade Defaults",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Free • Default fade envelope for all tracks",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            FadeCurvePreviewCanvas(config = config)

            FadeToggleAndSlider(
                label = "Fade In",
                enabled = config.fadeInEnabled,
                seconds = config.fadeInSeconds,
                locked = false,
                onEnabledChange = { onConfigChange(config.copy(fadeInEnabled = it)) },
                onSecondsChange = { onConfigChange(config.copy(fadeInSeconds = it)) },
                onLockedTap = {}
            )

            FadeToggleAndSlider(
                label = "Fade Out",
                enabled = config.fadeOutEnabled,
                seconds = config.fadeOutSeconds,
                locked = false,
                onEnabledChange = { onConfigChange(config.copy(fadeOutEnabled = it)) },
                onSecondsChange = { onConfigChange(config.copy(fadeOutSeconds = it)) },
                onLockedTap = {}
            )

            LiquidGlassButton(
                onClick = onPreviewClick,
                enabled = canPreview,
                highlighted = canPreview && config.hasAnyFadeEnabled,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 11.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (canPreview && config.hasAnyFadeEnabled) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (canPreview) "Preview Fade Curve" else "Play a local track to preview",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = if (canPreview && config.hasAnyFadeEnabled) Color.White else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun PerTrackFadeCard(
    songTitle: String?,
    songArtist: String?,
    isYouTubeTrack: Boolean,
    hasCustomOverride: Boolean,
    config: TrackFadeConfig,
    locked: Boolean,
    canEdit: Boolean,
    onConfigChange: (TrackFadeConfig) -> Unit,
    onResetToGlobal: () -> Unit,
    onPreviewClick: () -> Unit,
    onLockedTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        highlighted = hasCustomOverride && !locked,
        accentTint = if (hasCustomOverride && !locked) NovaRedPrimary else null,
        elevation = 10.dp,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = if (hasCustomOverride && !locked) NovaRedPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Current Track Fade",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (locked) {
                                ProLockChip(onClick = onLockedTap)
                            }
                        }
                        Text(
                            text = when {
                                songTitle.isNullOrBlank() -> "Start playing a track to customize individually"
                                isYouTubeTrack -> "Per-track volume fades apply to ExoPlayer audio tracks"
                                else -> "$songTitle • ${songArtist.orEmpty()}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (hasCustomOverride && !locked) {
                    Text(
                        text = "Use Global",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = NovaRedGlow,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onResetToGlobal)
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }

            if (canEdit) {
                Text(
                    text = if (hasCustomOverride && !locked) "Using custom saved fade for this track" else "Inheriting global defaults",
                    style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                    color = if (hasCustomOverride && !locked) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant
                )

                FadeToggleAndSlider(
                    label = "Track Fade In",
                    enabled = config.fadeInEnabled,
                    seconds = config.fadeInSeconds,
                    locked = locked,
                    onEnabledChange = { onConfigChange(config.copy(fadeInEnabled = it)) },
                    onSecondsChange = { onConfigChange(config.copy(fadeInSeconds = it)) },
                    onLockedTap = onLockedTap
                )

                FadeToggleAndSlider(
                    label = "Track Fade Out",
                    enabled = config.fadeOutEnabled,
                    seconds = config.fadeOutSeconds,
                    locked = locked,
                    onEnabledChange = { onConfigChange(config.copy(fadeOutEnabled = it)) },
                    onSecondsChange = { onConfigChange(config.copy(fadeOutSeconds = it)) },
                    onLockedTap = onLockedTap
                )

                if (!locked) {
                    LiquidGlassButton(
                        onClick = onPreviewClick,
                        highlighted = config.hasAnyFadeEnabled,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 10.dp)
                    ) {
                        Text(
                            text = "Preview This Track's Fade",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (config.hasAnyFadeEnabled) Color.White else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FadeCurvePreviewCanvas(config: TrackFadeConfig) {
    val subtleOnSurface = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.24f))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        val w = size.width
        val h = size.height
        val inFrac = if (config.fadeInEnabled) (config.fadeInSeconds / 10f) * 0.34f else 0f
        val outFrac = if (config.fadeOutEnabled) (config.fadeOutSeconds / 10f) * 0.34f else 0f

        val path = Path()
        val steps = 64
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val gain = when {
                inFrac > 0f && t < inFrac -> TrackFadeEngine.smoothCurve(t / inFrac)
                outFrac > 0f && t > 1f - outFrac -> TrackFadeEngine.smoothCurve((1f - t) / outFrac)
                else -> 1f
            }
            val x = t * w
            val y = h - gain * (h - 6f) - 3f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        // Baseline
        drawLine(
            color = subtleOnSurface.copy(alpha = 0.2f),
            start = Offset(0f, h - 3f),
            end = Offset(w, h - 3f),
            strokeWidth = 1.5f
        )

        drawPath(
            path = path,
            brush = Brush.horizontalGradient(
                listOf(NovaRedGlow, NovaRedPrimary, Color(0xFFFF8591))
            ),
            style = Stroke(width = 3.2f, cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun FadeToggleAndSlider(
    label: String,
    enabled: Boolean,
    seconds: Float,
    locked: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onSecondsChange: (Float) -> Unit,
    onLockedTap: () -> Unit
) {
    val novaColors = LocalNovaColors.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (enabled && !locked) String.format(Locale.US, "%.1f s", seconds) else "Off",
                    style = NovaMonoTelemetry.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    color = if (enabled && !locked) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Switch(
                    checked = enabled && !locked,
                    onCheckedChange = { if (locked) onLockedTap() else onEnabledChange(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = NovaRedPrimary,
                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        uncheckedTrackColor = novaColors.recessedSurface
                    )
                )
            }
        }
        Slider(
            value = seconds.coerceIn(0f, 10f),
            onValueChange = { if (locked) onLockedTap() else onSecondsChange(it) },
            valueRange = 0f..10f,
            steps = 19,
            enabled = enabled && !locked,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = NovaRedPrimary,
                inactiveTrackColor = novaColors.recessedSurface,
                disabledActiveTrackColor = NovaRedPrimary.copy(alpha = 0.25f)
            )
        )
    }
}

@Composable
private fun EffectSectionHeader(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isPremiumBadge: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onLockedTap: () -> Unit
) {
    val novaColors = LocalNovaColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(
                    if (checked) NovaRedPrimary.copy(alpha = 0.24f)
                    else Color.White.copy(alpha = 0.07f)
                )
                .border(
                    width = 0.8.dp,
                    color = if (checked) NovaRedPrimary.copy(alpha = 0.55f)
                    else Color.White.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(13.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(21.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (isPremiumBadge) {
                    ProLockChip(onClick = onLockedTap)
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = { next ->
                if (isPremiumBadge) onLockedTap() else onCheckedChange(next)
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = NovaRedPrimary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = novaColors.recessedSurface
            )
        )
    }
}

@Composable
private fun EffectPresetCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    locked: Boolean,
    onClick: () -> Unit
) {
    val reducedMotion = LocalReducedMotion.current
    val bgColor by animateColorAsState(
        targetValue = if (selected) NovaRedPrimary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.06f),
        animationSpec = if (reducedMotion) snap() else tween(180, easing = FastOutSlowInEasing),
        label = "preset_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) NovaRedPrimary.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.12f),
        animationSpec = if (reducedMotion) snap() else tween(180, easing = FastOutSlowInEasing),
        label = "preset_border"
    )
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bgColor)
            .border(0.9.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
            )
            if (locked) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = "Premium",
                    tint = NovaRedGlow.copy(alpha = 0.8f),
                    modifier = Modifier.size(12.dp)
                )
            }
        }
        Text(
            text = subtitle,
            style = NovaMonoTelemetry.copy(fontSize = 10.sp),
            color = if (selected) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CompactToggleTile(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    locked: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (checked) NovaRedPrimary.copy(alpha = 0.22f)
                else Color.White.copy(alpha = 0.055f)
            )
            .border(
                width = 0.85.dp,
                color = if (checked) NovaRedPrimary.copy(alpha = 0.62f)
                else Color.White.copy(alpha = 0.12f),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (locked) Icons.Rounded.Lock else icon,
            contentDescription = null,
            tint = if (checked) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(17.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium
            ),
            color = if (checked) Color.White else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EffectSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    locked: Boolean,
    onValueChange: (Float) -> Unit,
    onLabelActionClick: (() -> Unit)? = null,
    onLockedTap: () -> Unit
) {
    val novaColors = LocalNovaColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = valueText,
                style = NovaMonoTelemetry.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (enabled) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (onLabelActionClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onLabelActionClick)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                } else Modifier
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { next ->
                if (locked) onLockedTap() else onValueChange(next)
            },
            valueRange = valueRange,
            enabled = enabled && !locked,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = NovaRedPrimary,
                inactiveTrackColor = novaColors.recessedSurface,
                disabledActiveTrackColor = NovaRedPrimary.copy(alpha = 0.24f)
            )
        )
    }
}

@Composable
private fun ProLockChip(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(NovaRedPrimary.copy(alpha = 0.20f))
            .border(0.7.dp, NovaRedPrimary.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = "NOVA Premium",
            tint = NovaRedGlow,
            modifier = Modifier.size(10.dp)
        )
        Text(
            text = "PRO",
            style = NovaMonoTelemetry.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
            color = NovaRedGlow
        )
    }
}

@Composable
private fun NovaPremiumEffectsDialog(
    isSignedIn: Boolean,
    accountEmail: String?,
    isPremiumUnlocked: Boolean,
    isRestoring: Boolean,
    onOpenAccount: () -> Unit,
    onRestorePurchases: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
        ) {
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                highlighted = true,
                accentTint = NovaRedPrimary,
                elevation = 20.dp,
                contentPadding = PaddingValues(22.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    Brush.linearGradient(listOf(NovaRedPrimary, NovaRedGlow))
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "NOVA Studio Pro",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = when {
                                    isPremiumUnlocked -> "Active • Verified for your Google account"
                                    isSignedIn -> "Free plan • ${accountEmail.orEmpty()}"
                                    else -> "Sign in with Google to access Premium"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PremiumBenefitRow(Icons.Rounded.Waves, "Reverb Pro", "Room, Hall, Studio, Cathedral & Plate with full controls")
                        PremiumBenefitRow(Icons.Rounded.SurroundSound, "Spatial Audio Pro", "0–200% stereo width, virtual surround, depth & L/R balance")
                        PremiumBenefitRow(Icons.Rounded.MusicNote, "Per-Track Fade Studio", "Save independent Fade In & Fade Out durations for every track")
                    }

                    Text(
                        text = if (isSignedIn) {
                            "NOVA Studio Pro entitlements are verified securely on the server by your Firebase UID and automatically restore on any device where you sign in with Google."
                        } else {
                            "Premium subscriptions are tied to your Google account (never stored only on this device). Sign in with Google to check or restore your subscription."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LiquidGlassButton(
                            onClick = if (isSignedIn && !isPremiumUnlocked) onRestorePurchases else onDismiss,
                            enabled = !isRestoring,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Text(
                                text = when {
                                    isRestoring -> "Verifying…"
                                    isSignedIn && !isPremiumUnlocked -> "Restore"
                                    else -> "Close"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        LiquidGlassButton(
                            onClick = onOpenAccount,
                            highlighted = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1.4f),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Text(
                                text = when {
                                    !isSignedIn -> "Continue with Google"
                                    isPremiumUnlocked -> "Manage Account"
                                    else -> "Manage Subscription"
                                },
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PremiumBenefitRow(
    icon: ImageVector,
    title: String,
    description: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = NovaRedGlow,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
