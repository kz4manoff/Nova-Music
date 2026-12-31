package com.novamusic.player.ui.player

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.audio.VideoArtworkStore
import com.novamusic.player.data.model.ArtworkStyle
import com.novamusic.player.data.model.AudioFileInfo
import com.novamusic.player.data.model.AudioOutputDevice
import com.novamusic.player.data.model.PlayerUiState
import com.novamusic.player.data.model.Song
import com.novamusic.player.data.youtube.MusicVideoBackgroundState
import com.novamusic.player.data.youtube.isYouTubeTrack
import com.novamusic.player.ui.components.AddToPlaylistDialog
import com.novamusic.player.ui.components.AnimatedEqualizerBars
import com.novamusic.player.ui.components.AudioOutputSwitcherSheet
import com.novamusic.player.ui.components.AudioOutputTriggerPill
import com.novamusic.player.ui.components.DefaultNovaGestureConfig
import com.novamusic.player.ui.components.LiquidGlassArtwork
import com.novamusic.player.ui.components.LiquidGlassBackdrop
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassPlayerControls
import com.novamusic.player.ui.components.LiquidGlassSeekBar
import com.novamusic.player.ui.components.LiquidGlassSheet
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LocalBlurIntensity
import com.novamusic.player.ui.components.LocalReducedMotion
import com.novamusic.player.ui.components.SleepTimerDialog
import com.novamusic.player.ui.components.SwipeDirection
import com.novamusic.player.ui.components.TrackInfoDialog
import com.novamusic.player.ui.components.novaDirectionalDrag
import com.novamusic.player.ui.components.rememberNovaHaptic
import com.novamusic.player.ui.components.resolveHorizontalTrackAction
import com.novamusic.player.ui.components.shouldTriggerVerticalDismiss
import com.novamusic.player.ui.premium.FounderGoldGlow
import com.novamusic.player.ui.premium.FounderGoldPrimary
import com.novamusic.player.ui.theme.LocalArtworkPalette
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.ui.theme.NovaRedGlow
import com.novamusic.player.ui.theme.NovaRedPrimary
import com.novamusic.player.utils.FormatUtils
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun NowPlayingScreen(
    viewModel: PlayerViewModel,
    onCollapse: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenLyrics: (Song) -> Unit,
    onOpenAlbum: ((Long) -> Unit)? = null,
    onOpenArtist: ((String) -> Unit)? = null,
    onCollapseProgress: (Float) -> Unit = {},
    isProActive: Boolean = false,
    isFounderPro: Boolean = false,
    activeProEffectsCount: Int = 0,
    onOpenStudioProQuickPanel: (() -> Unit)? = null
) {
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val artworkStyle by viewModel.artworkStyle.collectAsStateWithLifecycle()
    val highResArtwork by viewModel.highResArtwork.collectAsStateWithLifecycle()
    val currentAudioInfo by viewModel.currentAudioInfo.collectAsStateWithLifecycle()
    val trackInfoDialog by viewModel.trackInfoDialog.collectAsStateWithLifecycle()
    val isEqEnabled by viewModel.isEqualizerEnabled.collectAsStateWithLifecycle()
    val audioRoutingState by viewModel.audioRoutingState.collectAsStateWithLifecycle()
    val autoMusicVideoBackground by viewModel.autoMusicVideoBackground.collectAsStateWithLifecycle()
    val officialVideoState by viewModel.officialVideoBackgroundState.collectAsStateWithLifecycle()

    var showQueueSheet by remember { mutableStateOf(false) }
    var showOutputSheet by remember { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var showOptionsMenu by remember { mutableStateOf(false) }
    var showVideoDialog by remember { mutableStateOf(false) }
    var verticalDragOffset by remember { mutableFloatStateOf(0f) }
    var artworkSwipeDirection by remember { mutableStateOf(SwipeDirection.NONE) }

    val song = playerState.currentSong
    val palette = LocalArtworkPalette.current
    val accent = MaterialTheme.colorScheme.primary
    val novaColors = LocalNovaColors.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val screenWidth = LocalConfiguration.current.screenWidthDp
    val isLandscapeOrTablet = screenWidth >= 640
    val reducedMotion = LocalReducedMotion.current
    val density = LocalDensity.current
    val performHaptic = rememberNovaHaptic()
    val gestureConfig = DefaultNovaGestureConfig

    val maxCollapseDragPx = with(density) { 420.dp.toPx() }
    val collapseDistanceThresholdPx = with(density) { gestureConfig.verticalDismissDistanceDp.toPx() }
    val collapseVelocityThresholdPx = with(density) { gestureConfig.verticalDismissVelocityDpPerSec.dp.toPx() }

    val animatedCollapseOffset by animateFloatAsState(
        targetValue = verticalDragOffset,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium),
        label = "collapse_drag"
    )
    val collapseFraction = (animatedCollapseOffset / maxCollapseDragPx).coerceIn(0f, 1f)
    val dragScale = if (reducedMotion) 1f else 1f - collapseFraction * 0.068f
    val dragAlpha = (1f - collapseFraction * 0.14f).coerceIn(0.84f, 1f)
    val dragCorners = (collapseFraction * 30f).dp

    LaunchedEffect(collapseFraction) {
        onCollapseProgress(collapseFraction)
    }
    DisposableEffect(Unit) {
        onDispose { onCollapseProgress(0f) }
    }

    val triggerNextTrack: () -> Unit = {
        artworkSwipeDirection = SwipeDirection.NEXT
        viewModel.skipToNext()
    }
    val triggerPreviousTrack: () -> Unit = {
        artworkSwipeDirection = SwipeDirection.PREVIOUS
        viewModel.skipToPrevious()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = animatedCollapseOffset
                scaleX = dragScale
                scaleY = dragScale
                alpha = dragAlpha
            }
            .clip(RoundedCornerShape(topStart = dragCorners, topEnd = dragCorners))
            .novaDirectionalDrag(
                key = "now_playing_dismiss",
                enableVertical = true,
                enableHorizontal = false,
                edgeExclusionDp = gestureConfig.edgeExclusionDp,
                directionLockRatio = gestureConfig.directionLockRatio,
                onVerticalDrag = { deltaY ->
                    val resistance = if (verticalDragOffset < 0f) 0.25f else 1f
                    verticalDragOffset = (verticalDragOffset + deltaY * resistance).coerceIn(0f, maxCollapseDragPx)
                },
                onVerticalEnd = { velocityY ->
                    if (shouldTriggerVerticalDismiss(
                            offsetYPx = verticalDragOffset,
                            velocityYPx = velocityY,
                            distanceThresholdPx = collapseDistanceThresholdPx,
                            velocityThresholdPx = collapseVelocityThresholdPx
                        )
                    ) {
                        performHaptic()
                        verticalDragOffset = 0f
                        onCollapseProgress(0f)
                        onCollapse()
                    } else {
                        verticalDragOffset = 0f
                    }
                },
                onVerticalCancel = { verticalDragOffset = 0f }
            )
    ) {
        // Full-bleed deeply blurred album artwork + extracted color ambient light scatter
        val blurScale = LocalBlurIntensity.current
        LiquidGlassBackdrop(
            artworkUri = song?.artworkUri,
            isPlaying = playerState.isPlaying,
            intensity = (1.32f * blurScale).coerceIn(0.30f, 1.85f)
        )

        // Automatic Official Music Video background (YouTube IFrame API, muted, Crop/Cover).
        // Renders behind all controls and falls back transparently to album cover on no match/error.
        val activeOfficialVideoMatch = (officialVideoState as? MusicVideoBackgroundState.Matched)?.match
        if (autoMusicVideoBackground && !reducedMotion && song != null && activeOfficialVideoMatch != null) {
            key(song.id, activeOfficialVideoMatch.videoId) {
                YouTubeBackgroundPlayer(
                    videoId = activeOfficialVideoMatch.videoId,
                    isPlaying = playerState.isPlaying,
                    onEmbedError = { failedVideoId, code ->
                        viewModel.onOfficialVideoEmbedFailed(song, failedVideoId, code)
                    }
                )
            }
            val scrimColor = if (novaColors.isLight) Color(0xFFF6F6F8) else Color(0xFF050507)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to scrimColor.copy(alpha = if (novaColors.isLight) 0.72f else 0.62f),
                            0.32f to scrimColor.copy(alpha = if (novaColors.isLight) 0.48f else 0.34f),
                            0.62f to scrimColor.copy(alpha = if (novaColors.isLight) 0.58f else 0.44f),
                            1.0f to scrimColor.copy(alpha = if (novaColors.isLight) 0.88f else 0.82f)
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 10.dp)
        ) {
            // Subtle iOS Grabber Pill (tap/pull-down collapse visual anchor)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            if (novaColors.isLight) Color.Black.copy(alpha = 0.22f)
                            else Color.White.copy(alpha = 0.36f)
                        )
                )
            }

            // TOP: Floating Glass Back Button, Centered Playing From Label, Floating Glass Menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                LiquidGlassIconButton(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Minimize",
                    size = 40.dp,
                    iconSize = 24.dp,
                    onClick = onCollapse
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "PLAYING FROM",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.1.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    AnimatedContent(
                        targetState = when {
                            playerState.streamProviderLabel != null -> "Discover • ${playerState.streamProviderLabel}"
                            playerState.isResolvingStream -> "Resolving Audio"
                            playerState.streamUnavailableReason != null -> "Discover"
                            else -> song?.album?.takeIf { it.isNotBlank() }
                                ?: if (song?.isOnline == true && !song.isDownloaded) "Licensed Stream" else "Offline Library"
                        },
                        transitionSpec = {
                            if (reducedMotion) fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                            else fadeIn(tween(240)) togetherWith fadeOut(tween(160))
                        },
                        label = "np_album_header"
                    ) { albumLabel ->
                        Text(
                            text = albumLabel,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onOpenStudioProQuickPanel != null) {
                        NovaProQuickAccessButton(
                            isProActive = isProActive,
                            isFounderPro = isFounderPro,
                            hasActiveEffects = activeProEffectsCount > 0,
                            reducedMotion = reducedMotion,
                            onClick = {
                                performHaptic()
                                onOpenStudioProQuickPanel()
                            }
                        )
                    }
                    LiquidGlassIconButton(
                        icon = Icons.Rounded.MoreVert,
                        contentDescription = "Player Options",
                        active = showOptionsMenu,
                        size = 40.dp,
                        iconSize = 20.dp,
                        onClick = { showOptionsMenu = true }
                    )
                }
            }

            if (song == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(30.dp),
                        contentPadding = PaddingValues(30.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Rounded.QueueMusic,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "Select a track to play",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            } else if (isLandscapeOrTablet) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(32.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        SwipeableArtworkStage(
                            song = song,
                            isPlaying = playerState.isPlaying,
                            artworkStyle = artworkStyle,
                            highRes = highResArtwork,
                            transitionDirection = artworkSwipeDirection,
                            onSwipeNext = triggerNextTrack,
                            onSwipePrevious = triggerPreviousTrack,
                            modifier = Modifier
                                .fillMaxHeight(0.86f)
                                .aspectRatio(1f)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Center
                    ) {
                        AppleMusicPlayerControlsBlock(
                            song = song,
                            audioInfo = currentAudioInfo,
                            playerState = playerState,
                            activeOutputDevice = audioRoutingState.activeDevice,
                            isFavorite = song.id in favoriteIds,
                            isEqEnabled = isEqEnabled,
                            onToggleFavorite = { viewModel.toggleFavorite(song.id) },
                            onSeek = viewModel::seekTo,
                            onCyclePlaybackMode = viewModel::cyclePlaybackMode,
                            onToggleShuffle = viewModel::toggleShuffle,
                            onCycleRepeat = viewModel::cycleRepeat,
                            onPrevious = triggerPreviousTrack,
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onNext = triggerNextTrack,
                            onOpenQueue = { showQueueSheet = true },
                            onOpenLyrics = { onOpenLyrics(song) },
                            onOpenEqualizer = onOpenEqualizer,
                            onOpenAudioOutput = { showOutputSheet = true },
                            onRetryStream = viewModel::retryCurrentStream,
                            onOpenExternalWatch = { url -> viewModel.openExternalWatchUrl(context, url) }
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // CENTER: Large Floating Album Artwork with Dynamic Colored Shadow
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        SwipeableArtworkStage(
                            song = song,
                            isPlaying = playerState.isPlaying,
                            artworkStyle = artworkStyle,
                            highRes = highResArtwork,
                            transitionDirection = artworkSwipeDirection,
                            onSwipeNext = triggerNextTrack,
                            onSwipePrevious = triggerPreviousTrack,
                            modifier = Modifier
                                .widthIn(max = 368.dp)
                                .fillMaxWidth(0.95f)
                                .aspectRatio(1f)
                        )
                    }

                    // BELOW ARTWORK + PLAYBACK + BOTTOM ACTIONS
                    AppleMusicPlayerControlsBlock(
                        song = song,
                        audioInfo = currentAudioInfo,
                        playerState = playerState,
                        activeOutputDevice = audioRoutingState.activeDevice,
                        isFavorite = song.id in favoriteIds,
                        isEqEnabled = isEqEnabled,
                        onToggleFavorite = { viewModel.toggleFavorite(song.id) },
                        onSeek = viewModel::seekTo,
                        onCyclePlaybackMode = viewModel::cyclePlaybackMode,
                        onToggleShuffle = viewModel::toggleShuffle,
                        onCycleRepeat = viewModel::cycleRepeat,
                        onPrevious = triggerPreviousTrack,
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onNext = triggerNextTrack,
                        onOpenQueue = { showQueueSheet = true },
                        onOpenLyrics = { onOpenLyrics(song) },
                        onOpenEqualizer = onOpenEqualizer,
                        onOpenAudioOutput = { showOutputSheet = true },
                        onRetryStream = viewModel::retryCurrentStream,
                        onOpenExternalWatch = { url -> viewModel.openExternalWatchUrl(context, url) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }

    if (showQueueSheet) {
        QueueBottomSheet(
            queue = playerState.queue,
            currentIndex = playerState.currentQueueIndex,
            isPlaying = playerState.isPlaying,
            onDismiss = { showQueueSheet = false },
            onJumpToIndex = viewModel::jumpToQueueIndex,
            onRemoveAt = viewModel::removeFromQueue,
            onMove = viewModel::moveQueueItem
        )
    }

    if (showSleepDialog) {
        SleepTimerDialog(
            sleepTimerState = playerState.sleepTimer,
            onStartTimer = viewModel::startSleepTimer,
            onStopAfterCurrent = viewModel::setStopAfterCurrentTrack,
            onCancelTimer = viewModel::cancelSleepTimer,
            onDismiss = { showSleepDialog = false }
        )
    }

    if (showPlaylistDialog && song != null) {
        AddToPlaylistDialog(
            playlists = playlists,
            onSelectPlaylist = { pid -> viewModel.addSongToPlaylist(pid, song.id) },
            onCreatePlaylist = { name -> viewModel.createPlaylistAndAddSong(name, song.id) },
            onDismiss = { showPlaylistDialog = false }
        )
    }

    if (trackInfoDialog != null && song != null) {
        TrackInfoDialog(
            song = song,
            fileInfo = trackInfoDialog,
            onDismiss = viewModel::clearTrackInfoDialog
        )
    }

    if (showOptionsMenu) {
        val currentTrackKey = song?.let { VideoArtworkStore.buildTrackKey(it.id, it.externalId) }
        val videoStoreVersion by VideoArtworkStore.version.collectAsStateWithLifecycle()
        val hasCustomVideoBg = remember(currentTrackKey, song?.videoArtworkUrl, videoStoreVersion) {
            val stored = currentTrackKey?.let { VideoArtworkStore.getUrlForTrack(context, it) }
            VideoArtworkStore.resolveValidUrl(song?.videoArtworkUrl, stored) != null
        }
        val hasAutoVideoBg = autoMusicVideoBackground && officialVideoState is MusicVideoBackgroundState.Matched
        val hasVideoBg = hasCustomVideoBg || hasAutoVideoBg
        PlayerOptionsBottomSheet(
            song = song,
            audioInfo = currentAudioInfo,
            isFavorite = song != null && song.id in favoriteIds,
            queueCount = playerState.queue.size,
            isEqEnabled = isEqEnabled,
            activeOutputDevice = audioRoutingState.activeDevice,
            sleepTimerState = playerState.sleepTimer,
            artworkStyle = artworkStyle,
            highResArtwork = highResArtwork,
            hasVideoBackground = hasVideoBg,
            onDismiss = { showOptionsMenu = false },
            onToggleFavorite = { song?.let { viewModel.toggleFavorite(it.id) } },
            onPlayNext = { song?.let(viewModel::playNext) },
            onAddToQueue = { song?.let(viewModel::addToQueue) },
            onOpenQueue = { showQueueSheet = true },
            onAddToPlaylist = { showPlaylistDialog = true },
            onOpenLyrics = { song?.let(onOpenLyrics) },
            onOpenAlbum = onOpenAlbum,
            onOpenArtist = onOpenArtist,
            onViewTrackDetails = { song?.let(viewModel::openTrackInfoDialog) },
            onShare = { song?.let { viewModel.shareSong(context, it) } },
            onOpenAudioOutput = { showOutputSheet = true },
            onOpenEqualizer = onOpenEqualizer,
            onOpenSleepTimer = { showSleepDialog = true },
            onSelectArtworkStyle = viewModel::setArtworkStyle,
            onOpenVideoBackground = { showVideoDialog = true }
        )
    }

    if (showVideoDialog && song != null) {
        VideoBackgroundDialog(
            song = song,
            autoMusicVideoEnabled = autoMusicVideoBackground,
            officialVideoState = officialVideoState,
            onToggleAutoMusicVideo = viewModel::setAutoMusicVideoBackground,
            onDismiss = { showVideoDialog = false }
        )
    }

    if (showOutputSheet) {
        AudioOutputSwitcherSheet(
            routingState = audioRoutingState,
            isPlaying = playerState.isPlaying,
            onSelectDevice = viewModel::selectAudioOutput,
            onRefreshPermissions = viewModel::refreshAudioDevices,
            onOpenSystemOutput = { viewModel.openSystemSoundOutputPanel(context) },
            onOpenBluetoothSettings = { viewModel.openBluetoothSettings(context) },
            onDismiss = { showOutputSheet = false }
        )
    }
}

@Composable
private fun SwipeableArtworkStage(
    song: Song,
    isPlaying: Boolean,
    artworkStyle: ArtworkStyle,
    highRes: Boolean,
    transitionDirection: SwipeDirection,
    onSwipeNext: () -> Unit,
    onSwipePrevious: () -> Unit,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotion.current
    val density = LocalDensity.current
    val performHaptic = rememberNovaHaptic()
    val gestureConfig = DefaultNovaGestureConfig

    val swipeDistanceThresholdPx = with(density) { gestureConfig.horizontalSwipeDistanceDp.toPx() }
    val swipeVelocityThresholdPx = with(density) { gestureConfig.horizontalSwipeVelocityDpPerSec.dp.toPx() }
    val maxDragPx = swipeDistanceThresholdPx * 2.1f

    var dragOffsetX by remember(song.id) { mutableFloatStateOf(0f) }
    val animatedOffset by animateFloatAsState(
        targetValue = dragOffsetX,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMedium),
        label = "artwork_drag"
    )
    val playStateScale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.91f,
        animationSpec = if (reducedMotion) snap() else spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "artwork_play_scale"
    )
    val dragProgress = (abs(animatedOffset) / maxDragPx).coerceIn(0f, 1f)
    val gestureScale = if (reducedMotion) 1f else 1f - dragProgress * 0.04f
    val gestureTiltY = if (reducedMotion) 0f else (animatedOffset / maxDragPx).coerceIn(-1f, 1f) * 6.5f

    Box(
        modifier = modifier
            .graphicsLayer {
                translationX = animatedOffset
                rotationY = gestureTiltY
                scaleX = playStateScale * gestureScale
                scaleY = playStateScale * gestureScale
                cameraDistance = 14f * density.density
            }
            .novaDirectionalDrag(
                key = song.id,
                enableHorizontal = true,
                enableVertical = false,
                edgeExclusionDp = gestureConfig.edgeExclusionDp,
                directionLockRatio = gestureConfig.directionLockRatio,
                onHorizontalDrag = { deltaX ->
                    dragOffsetX = (dragOffsetX + deltaX * 0.78f).coerceIn(-maxDragPx, maxDragPx)
                },
                onHorizontalEnd = { velocityX ->
                    when (resolveHorizontalTrackAction(dragOffsetX, velocityX, swipeDistanceThresholdPx, swipeVelocityThresholdPx)) {
                        SwipeDirection.NEXT -> {
                            performHaptic()
                            onSwipeNext()
                        }
                        SwipeDirection.PREVIOUS -> {
                            performHaptic()
                            onSwipePrevious()
                        }
                        SwipeDirection.NONE -> Unit
                    }
                    dragOffsetX = 0f
                },
                onHorizontalCancel = { dragOffsetX = 0f }
            ),
        contentAlignment = Alignment.Center
    ) {
        ArtworkShowcase(
            song = song,
            isPlaying = isPlaying,
            artworkStyle = artworkStyle,
            highRes = highRes,
            transitionDirection = transitionDirection,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun ArtworkShowcase(
    song: Song,
    isPlaying: Boolean,
    artworkStyle: ArtworkStyle,
    highRes: Boolean,
    transitionDirection: SwipeDirection,
    modifier: Modifier = Modifier
) {
    val rotation = remember { Animatable(0f) }
    val palette = LocalArtworkPalette.current
    val novaColors = LocalNovaColors.current
    val reducedMotion = LocalReducedMotion.current

    LaunchedEffect(isPlaying, artworkStyle) {
        if (isPlaying && artworkStyle == ArtworkStyle.ROTATING_VINYL) {
            while (true) {
                val target = rotation.value + 360f
                rotation.animateTo(
                    targetValue = target,
                    animationSpec = tween(durationMillis = 12_000, easing = LinearEasing)
                )
            }
        }
    }

    val auraTransition = rememberInfiniteTransition(label = "artwork_aura")
    val auraPulse by auraTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "aura_pulse"
    )

    AnimatedContent(
        targetState = song.id,
        transitionSpec = {
            if (reducedMotion) {
                fadeIn(tween(90)) togetherWith fadeOut(tween(90))
            } else {
                when (transitionDirection) {
                    SwipeDirection.NEXT -> {
                        (fadeIn(tween(300, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(
                                animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
                                initialOffsetX = { (it * 0.36f).roundToInt() }
                            ) +
                            scaleIn(initialScale = 0.92f, animationSpec = tween(300))) togetherWith
                            (fadeOut(tween(200)) +
                                slideOutHorizontally(
                                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                                    targetOffsetX = { -(it * 0.28f).roundToInt() }
                                ) +
                                scaleOut(targetScale = 0.90f, animationSpec = tween(220)))
                    }
                    SwipeDirection.PREVIOUS -> {
                        (fadeIn(tween(300, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(
                                animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
                                initialOffsetX = { -(it * 0.36f).roundToInt() }
                            ) +
                            scaleIn(initialScale = 0.92f, animationSpec = tween(300))) togetherWith
                            (fadeOut(tween(200)) +
                                slideOutHorizontally(
                                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                                    targetOffsetX = { (it * 0.28f).roundToInt() }
                                ) +
                                scaleOut(targetScale = 0.90f, animationSpec = tween(220)))
                    }
                    SwipeDirection.NONE -> {
                        (fadeIn(tween(340)) + scaleIn(
                            initialScale = 0.91f,
                            animationSpec = spring(dampingRatio = 0.80f, stiffness = Spring.StiffnessMediumLow)
                        )) togetherWith (fadeOut(tween(210)) + scaleOut(targetScale = 0.94f, animationSpec = tween(210)))
                    }
                }
            }
        },
        label = "artwork_transition"
    ) { _ ->
        when (artworkStyle) {
            ArtworkStyle.ROUNDED_CARD -> {
                CinematicVideoArtwork(
                    trackKey = VideoArtworkStore.buildTrackKey(song.id, song.externalId),
                    artworkUri = song.artworkUri,
                    videoArtworkUrl = song.videoArtworkUrl,
                    contentDescription = song.album,
                    isPlaying = isPlaying,
                    shape = RoundedCornerShape(30.dp),
                    shadowElevation = if (isPlaying) 36.dp else 18.dp,
                    glowTint = palette.glow,
                    highRes = highRes,
                    modifier = modifier
                )
            }

            ArtworkStyle.ROTATING_VINYL -> {
                Box(
                    modifier = modifier,
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        palette.glow.copy(alpha = if (isPlaying) 0.28f else 0.10f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize(0.95f)
                            .rotate(rotation.value)
                            .shadow(30.dp, CircleShape, ambientColor = palette.glow, spotColor = palette.primary)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color(0xFF1E1E1E),
                                        Color(0xFF080808),
                                        Color(0xFF151515),
                                        Color(0xFF040404)
                                    )
                                )
                            )
                            .border(
                                width = 1.2.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(novaColors.glassBorderTop, novaColors.glassBorderBottom)
                                ),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            listOf(0.47f, 0.43f, 0.39f, 0.35f).forEachIndexed { idx, factor ->
                                drawCircle(
                                    color = Color.White.copy(alpha = if (idx % 2 == 0) 0.08f else 0.03f),
                                    radius = size.minDimension * factor,
                                    center = center,
                                    style = Stroke(width = 1.dp.toPx())
                                )
                            }
                        }

                        LiquidGlassArtwork(
                            artworkUri = song.artworkUri,
                            contentDescription = song.album,
                            modifier = Modifier.fillMaxSize(0.62f),
                            shape = CircleShape,
                            shadowElevation = 12.dp,
                            highRes = highRes
                        )

                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF050505))
                                .border(2.2.dp, palette.glow, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.45f))
                            )
                        }
                    }
                }
            }

            ArtworkStyle.IMMERSIVE_GLOW -> {
                Box(
                    modifier = modifier,
                    contentAlignment = Alignment.Center
                ) {
                    if (isPlaying) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .scale(auraPulse)
                                .clip(RoundedCornerShape(36.dp))
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            palette.glow.copy(alpha = 0.42f),
                                            palette.secondary.copy(alpha = 0.16f),
                                            Color.Transparent
                                        )
                                    )
                                )
                        )
                    }
                    CinematicVideoArtwork(
                        trackKey = VideoArtworkStore.buildTrackKey(song.id, song.externalId),
                        artworkUri = song.artworkUri,
                        videoArtworkUrl = song.videoArtworkUrl,
                        contentDescription = song.album,
                        isPlaying = isPlaying,
                        shape = RoundedCornerShape(30.dp),
                        shadowElevation = 34.dp,
                        glowTint = palette.glow,
                        highRes = highRes,
                        modifier = Modifier.fillMaxSize(0.94f)
                    )
                }
            }

            ArtworkStyle.EDITORIAL_SQUARE -> {
                LiquidGlassSurface(
                    modifier = modifier,
                    shape = RoundedCornerShape(24.dp),
                    elevation = 24.dp,
                    contentPadding = PaddingValues(8.dp)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        CinematicVideoArtwork(
                            trackKey = VideoArtworkStore.buildTrackKey(song.id, song.externalId),
                            artworkUri = song.artworkUri,
                            videoArtworkUrl = song.videoArtworkUrl,
                            contentDescription = song.album,
                            isPlaying = isPlaying,
                            shape = RoundedCornerShape(18.dp),
                            shadowElevation = 14.dp,
                            glowTint = palette.glow,
                            highRes = highRes,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (song.fileExtension.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(10.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.Black.copy(alpha = 0.56f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = song.fileExtension,
                                    style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                                    color = palette.glow
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppleMusicPlayerControlsBlock(
    song: Song,
    audioInfo: AudioFileInfo?,
    playerState: PlayerUiState,
    activeOutputDevice: AudioOutputDevice?,
    isFavorite: Boolean,
    isEqEnabled: Boolean,
    onToggleFavorite: () -> Unit,
    onSeek: (Long) -> Unit,
    onCyclePlaybackMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenAudioOutput: () -> Unit,
    onRetryStream: () -> Unit = {},
    onOpenExternalWatch: (String) -> Unit = {}
) {
    val palette = LocalArtworkPalette.current
    val accent = MaterialTheme.colorScheme.primary
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableFloatStateOf(0f) }
    var showRemainingTime by remember { mutableStateOf(true) }

    val durationMs = playerState.durationMs.coerceAtLeast(1L)
    val displayPositionMs = if (isScrubbing) scrubPositionMs.toLong() else playerState.positionMs

    val favScale by animateFloatAsState(
        targetValue = if (isFavorite) 1.18f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
        label = "fav_scale"
    )

    val reducedMotion = LocalReducedMotion.current
    Column(modifier = Modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = playerState.streamUnavailableReason != null,
            enter = expandVertically() + fadeIn(tween(200)),
            exit = shrinkVertically() + fadeOut(tween(160))
        ) {
            playerState.streamUnavailableReason?.let { reason ->
                LiquidGlassSurface(
                    shape = RoundedCornerShape(16.dp),
                    highlighted = true,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (song.isYouTubeTrack) "Open in YouTube player" else "Audio stream unavailable",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!song.isYouTubeTrack && playerState.missingStreamCredentials.isNotEmpty()) {
                            Text(
                                text = "Optional direct-audio providers:\n" +
                                    playerState.missingStreamCredentials.take(3).joinToString("\n") { "• $it" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassButton(
                                onClick = onRetryStream,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = if (song.isYouTubeTrack) "Play on YouTube" else "Retry",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            }
                            playerState.externalWatchUrl?.let { watchUrl ->
                                LiquidGlassButton(
                                    onClick = { onOpenExternalWatch(watchUrl) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = "Open in YouTube",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = playerState.playbackError != null && playerState.streamUnavailableReason == null,
            enter = expandVertically() + fadeIn(tween(200)),
            exit = shrinkVertically() + fadeOut(tween(160))
        ) {
            playerState.playbackError?.let { errorMsg ->
                LiquidGlassSurface(
                    shape = RoundedCornerShape(14.dp),
                    accentTint = MaterialTheme.colorScheme.error,
                    highlighted = true,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (!playerState.isReconnecting) {
                            LiquidGlassButton(
                                onClick = onRetryStream,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "Retry",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            }
                        }
                    }
                }
            }
        }

        // BELOW ARTWORK: Crisp Unboxed Song Title, Artist Name, Subtle Hi-Res Tag & Glass Favorite Orb
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedContent(
                targetState = song,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                    } else {
                        (fadeIn(tween(280, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it / 5 }) togetherWith
                            (fadeOut(tween(180)) + slideOutVertically(tween(180)) { -it / 5 })
                    }
                },
                contentKey = { it.id },
                label = "np_track_meta",
                modifier = Modifier.weight(1f)
            ) { current ->
                Column {
                    Text(
                        text = current.title,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 23.sp
                        ),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee()
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = current.artist,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        val qualityBadge = buildString {
                            if (current.isOnline && current.isDownloaded) {
                                append("OFFLINE")
                            } else if (current.isOnline) {
                                append("STREAM")
                            }
                            val ext = current.fileExtension
                            if (ext.isNotBlank() && !current.isOnline) {
                                if (isNotEmpty()) append(" • ")
                                append(ext)
                            }
                            current.licenseLabel?.takeIf { current.isOnline && it.isNotBlank() }?.let { lic ->
                                if (isNotEmpty()) append(" • ")
                                append(lic)
                            }
                            audioInfo?.sampleRateHz?.let { sr ->
                                if (isNotEmpty() && !current.isOnline) append(" • ")
                                if (!current.isOnline) append(FormatUtils.formatSampleRate(sr))
                            }
                        }
                        if (playerState.isResolvingStream || playerState.isReconnecting || playerState.isBuffering) {
                            Spacer(modifier = Modifier.width(8.dp))
                            CircularProgressIndicator(
                                modifier = Modifier.size(11.dp),
                                strokeWidth = 1.6.dp,
                                color = palette.glow
                            )
                            if (playerState.isResolvingStream || playerState.isReconnecting) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (playerState.isReconnecting) "RECONNECTING" else "FINDING STREAM",
                                    style = NovaMonoTelemetry.copy(fontSize = 9.5.sp),
                                    color = palette.glow.copy(alpha = 0.9f),
                                    maxLines = 1
                                )
                            }
                        } else if (qualityBadge.isNotBlank()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = qualityBadge,
                                style = NovaMonoTelemetry.copy(fontSize = 9.5.sp),
                                color = palette.glow.copy(alpha = 0.9f),
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            LiquidGlassIconButton(
                icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "Favorite",
                active = isFavorite,
                size = 44.dp,
                iconSize = 22.dp,
                tint = if (isFavorite) accent else MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.scale(favScale),
                onClick = onToggleFavorite
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Scrubbing Timestamp Pill
        AnimatedVisibility(
            visible = isScrubbing,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(120))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                LiquidGlassSurface(
                    shape = RoundedCornerShape(12.dp),
                    highlighted = true,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = FormatUtils.formatDuration(displayPositionMs),
                        style = NovaMonoTelemetry.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
        }

        // PLAYBACK: Minimal Apple Music Liquid Glass Seek Bar
        LiquidGlassSeekBar(
            progress = (displayPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
            isScrubbing = isScrubbing,
            accentColor = palette.glow,
            onScrub = { fraction ->
                isScrubbing = true
                scrubPositionMs = fraction * durationMs.toFloat()
            },
            onScrubFinished = { fraction ->
                onSeek((fraction * durationMs.toFloat()).toLong())
                isScrubbing = false
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = FormatUtils.formatDuration(displayPositionMs),
                style = NovaMonoTelemetry,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
            val rightLabel = if (showRemainingTime) {
                "-${FormatUtils.formatDuration((playerState.durationMs - displayPositionMs).coerceAtLeast(0L))}"
            } else {
                FormatUtils.formatDuration(playerState.durationMs)
            }
            Text(
                text = rightLabel,
                style = NovaMonoTelemetry,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                modifier = Modifier.clickable { showRemainingTime = !showRemainingTime }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Floating Optical Liquid Glass Transport Controls
        LiquidGlassPlayerControls(
            isPlaying = playerState.isPlaying,
            playbackMode = playerState.playbackMode,
            onCyclePlaybackMode = onCyclePlaybackMode,
            onToggleShuffle = onToggleShuffle,
            onCycleRepeat = onCycleRepeat,
            onPrevious = onPrevious,
            onTogglePlayPause = onTogglePlayPause,
            onNext = onNext
        )

        Spacer(modifier = Modifier.height(22.dp))

        // BOTTOM: Floating Glass Lyrics, Smart Audio Output & Queue Controls (+ quick DSP pill)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LiquidGlassSurface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(22.dp),
                elevation = 10.dp,
                contentPadding = PaddingValues(vertical = 12.dp),
                onClick = onOpenLyrics
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = "Lyrics",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Lyrics",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1
                    )
                }
            }

            AudioOutputTriggerPill(
                activeDevice = activeOutputDevice,
                isPlaying = playerState.isPlaying,
                onClick = onOpenAudioOutput,
                modifier = Modifier.weight(1.25f)
            )

            AnimatedVisibility(
                visible = isEqEnabled,
                enter = fadeIn(tween(200)) + expandHorizontally(),
                exit = fadeOut(tween(160)) + shrinkHorizontally()
            ) {
                LiquidGlassIconButton(
                    icon = Icons.Rounded.Equalizer,
                    contentDescription = "Equalizer Active",
                    active = true,
                    showDotWhenActive = true,
                    size = 44.dp,
                    iconSize = 20.dp,
                    onClick = onOpenEqualizer
                )
            }

            LiquidGlassSurface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(22.dp),
                elevation = 10.dp,
                contentPadding = PaddingValues(vertical = 12.dp),
                onClick = onOpenQueue
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QueueMusic,
                        contentDescription = "Queue",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (playerState.queue.isNotEmpty()) "${playerState.queue.size}" else "Queue",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueBottomSheet(
    queue: List<Song>,
    currentIndex: Int,
    isPlaying: Boolean,
    onDismiss: () -> Unit,
    onJumpToIndex: (Int) -> Unit,
    onRemoveAt: (Int) -> Unit,
    onMove: (Int, Int) -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    LiquidGlassSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 26.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Playing Next",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "${queue.size} tracks in session",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(queue, key = { idx, s -> "${idx}_${s.id}" }) { index, track ->
                    val isActive = index == currentIndex
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(18.dp),
                        highlighted = isActive,
                        elevation = 0.dp,
                        glassOpacity = if (isActive) 1f else 0.72f,
                        onClick = { onJumpToIndex(index) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = String.format(Locale.US, "%02d", index + 1),
                                style = NovaMonoTelemetry,
                                color = if (isActive) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(26.dp)
                            )
                            Box(contentAlignment = Alignment.Center) {
                                LiquidGlassArtwork(
                                    artworkUri = track.artworkUri,
                                    contentDescription = track.album,
                                    modifier = Modifier.size(44.dp),
                                    shape = RoundedCornerShape(11.dp),
                                    shadowElevation = 0.dp
                                )
                                if (isActive) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(Color.Black.copy(alpha = 0.48f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AnimatedEqualizerBars(isPlaying = isPlaying, color = Color.White)
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (isActive) accent else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${track.artist} • ${FormatUtils.formatDuration(track.durationMs)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (index > 0) {
                                IconButton(onClick = { onMove(index, index - 1) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move Up", modifier = Modifier.size(17.dp))
                                }
                            }
                            if (index < queue.lastIndex) {
                                IconButton(onClick = { onMove(index, index + 1) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move Down", modifier = Modifier.size(17.dp))
                                }
                            }
                            IconButton(onClick = { onRemoveAt(index) }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Remove",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NovaProQuickAccessButton(
    isProActive: Boolean,
    isFounderPro: Boolean,
    hasActiveEffects: Boolean,
    reducedMotion: Boolean,
    onClick: () -> Unit
) {
    val accent = if (isFounderPro) FounderGoldPrimary else NovaRedPrimary
    val accentGlow = if (isFounderPro) FounderGoldGlow else NovaRedGlow

    val glowAlpha by if (reducedMotion) {
        remember { mutableStateOf(if (isProActive || hasActiveEffects) 0.62f else 0.36f) }
    } else {
        val transition = rememberInfiniteTransition(label = "np_pro_btn_glow")
        transition.animateFloat(
            initialValue = if (isProActive || hasActiveEffects) 0.36f else 0.22f,
            targetValue = if (isProActive || hasActiveEffects) 0.84f else 0.56f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1950, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "np_pro_btn_alpha"
        )
    }

    val shape = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .height(38.dp)
            .shadow(
                elevation = if (hasActiveEffects || isProActive) 10.dp else 4.dp,
                shape = shape,
                ambientColor = accentGlow.copy(alpha = glowAlpha * 0.55f),
                spotColor = accentGlow.copy(alpha = glowAlpha * 0.65f)
            )
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        if (isFounderPro) Color(0xCC2A1E08) else Color(0xCC1E0A0E),
                        Color(0xD9121212)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(
                    listOf(
                        accentGlow.copy(alpha = glowAlpha),
                        accent.copy(alpha = glowAlpha * 0.72f)
                    )
                ),
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = if (isFounderPro) Icons.Rounded.WorkspacePremium else Icons.Rounded.AutoAwesome,
            contentDescription = "Open NOVA Studio PRO Quick Panel",
            tint = if (isFounderPro) FounderGoldGlow else accentGlow,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = "PRO",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp
            ),
            color = Color.White,
            maxLines = 1
        )
        if (hasActiveEffects) {
            Box(
                modifier = Modifier
                    .size(5.5.dp)
                    .clip(CircleShape)
                    .background(if (isFounderPro) FounderGoldGlow else accentGlow)
            )
        }
    }
}

@Composable
private fun VideoBackgroundDialog(
    song: Song,
    autoMusicVideoEnabled: Boolean,
    officialVideoState: MusicVideoBackgroundState,
    onToggleAutoMusicVideo: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val novaColors = LocalNovaColors.current
    val trackKey = remember(song.id, song.externalId) {
        VideoArtworkStore.buildTrackKey(song.id, song.externalId)
    }
    val initialUrl = remember(trackKey) {
        VideoArtworkStore.getUrlForTrack(context, trackKey).orEmpty()
    }
    var urlInput by remember(trackKey) { mutableStateOf(initialUrl) }
    var errorMessage by remember(trackKey) { mutableStateOf<String?>(null) }

    val statusText = remember(autoMusicVideoEnabled, officialVideoState) {
        when {
            !autoMusicVideoEnabled -> "Off — showing album artwork background."
            officialVideoState is MusicVideoBackgroundState.Searching -> "Searching YouTube for official music video…"
            officialVideoState is MusicVideoBackgroundState.Matched -> {
                val match = officialVideoState.match
                val cacheTag = if (officialVideoState.fromCache) " • cached" else ""
                "Matched: ${match.title} (${match.channelTitle})$cacheTag"
            }
            officialVideoState is MusicVideoBackgroundState.NoMatch -> "No verified official music video found — using album cover."
            officialVideoState is MusicVideoBackgroundState.Unavailable -> officialVideoState.reason
            else -> "Waiting for track playback…"
        }
    }

    val pickVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val saved = VideoArtworkStore.setUrlForTrack(context, trackKey, uri.toString())
            if (saved) {
                onDismiss()
            } else {
                errorMessage = "Could not save that local video."
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = novaColors.elevatedSurface,
        title = {
            Text(
                text = "Video Background",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(novaColors.recessedSurface)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Automatic Official Music Video",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Switch(
                        checked = autoMusicVideoEnabled,
                        onCheckedChange = onToggleAutoMusicVideo
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(novaColors.borderSubtle)
                )
                Text(
                    text = "Custom Motion Artwork for \"${song.title}\": pick a local video file or paste a direct https:// link (.mp4, .webm, .m4v, .mov, .m3u8). Audio always plays uninterrupted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { pickVideoLauncher.launch(arrayOf("video/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Pick Local Video File")
                }
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        errorMessage = null
                    },
                    label = { Text("Direct Video URL (optional)") },
                    placeholder = { Text("https://.../loop.mp4") },
                    singleLine = true,
                    isError = errorMessage != null,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMessage != null) {
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (initialUrl.isNotBlank()) {
                    TextButton(
                        onClick = {
                            VideoArtworkStore.setUrlForTrack(context, trackKey, null)
                            onDismiss()
                        },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(
                            text = "Remove Current Video",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = urlInput.trim()
                    if (trimmed.isEmpty()) {
                        VideoArtworkStore.setUrlForTrack(context, trackKey, null)
                        onDismiss()
                    } else {
                        val reason = VideoArtworkStore.validateUrlError(trimmed)
                        if (reason != null) {
                            errorMessage = reason
                        } else {
                            VideoArtworkStore.setUrlForTrack(context, trackKey, trimmed)
                            onDismiss()
                        }
                    }
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
