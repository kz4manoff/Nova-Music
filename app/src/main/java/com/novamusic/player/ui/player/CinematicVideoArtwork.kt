package com.novamusic.player.ui.player

import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.novamusic.player.R
import com.novamusic.player.audio.VideoArtworkStore
import com.novamusic.player.ui.components.LiquidGlassArtwork
import com.novamusic.player.ui.components.LocalReducedMotion
import com.novamusic.player.ui.theme.NovaMonoTelemetry

/**
 * Renders optional per-track cinematic looping video artwork inside the Now Playing artwork frame.
 *
 * Uses a single reusable, muted Media3 ExoPlayer with audio focus disabled so it never interrupts
 * primary music playback. Always displays static [LiquidGlassArtwork] underneath for instant
 * fallback, smooth crossfade, reduced-motion compliance, loading indicator, and error recovery.
 */
@OptIn(UnstableApi::class)
@Composable
fun CinematicVideoArtwork(
    trackKey: String,
    artworkUri: Uri,
    videoArtworkUrl: String?,
    contentDescription: String,
    isPlaying: Boolean,
    shape: Shape,
    shadowElevation: Dp,
    glowTint: Color,
    highRes: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val reducedMotion = LocalReducedMotion.current

    val storeVersion by VideoArtworkStore.version.collectAsStateWithLifecycle()
    val storedUrl = remember(trackKey, storeVersion) {
        VideoArtworkStore.getUrlForTrack(context, trackKey)
    }
    val resolvedUrl = remember(videoArtworkUrl, storedUrl, reducedMotion) {
        if (reducedMotion) null else VideoArtworkStore.resolveValidUrl(videoArtworkUrl, storedUrl)
    }

    var isVideoReady by remember(resolvedUrl) { mutableStateOf(false) }
    var isVideoLoading by remember(resolvedUrl) { mutableStateOf(resolvedUrl != null) }
    var hasVideoError by remember(resolvedUrl) { mutableStateOf(false) }

    val showVideo = resolvedUrl != null && !hasVideoError
    val videoAlpha by animateFloatAsState(
        targetValue = if (showVideo && isVideoReady) 1f else 0f,
        animationSpec = tween(durationMillis = 480),
        label = "cinematic_video_alpha"
    )

    // Single reusable muted ExoPlayer (audio focus explicitly disabled)
    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context)
            .setHandleAudioBecomingNoisy(false)
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    /* handleAudioFocus = */ false
                )
            }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                isVideoReady = true
                isVideoLoading = false
                hasVideoError = false
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> isVideoLoading = true
                    Player.STATE_READY -> isVideoLoading = false
                    Player.STATE_ENDED -> {
                        if (isPlaying && showVideo && !hasVideoError) {
                            exoPlayer.seekTo(0L)
                            exoPlayer.playWhenReady = true
                        }
                    }
                    else -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                hasVideoError = true
                isVideoReady = false
                isVideoLoading = false
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            runCatching {
                exoPlayer.stop()
                exoPlayer.clearMediaItems()
            }
            exoPlayer.release()
        }
    }

    LaunchedEffect(resolvedUrl) {
        if (resolvedUrl == null) {
            isVideoReady = false
            isVideoLoading = false
            hasVideoError = false
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
        } else {
            isVideoReady = false
            isVideoLoading = true
            hasVideoError = false
            exoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(resolvedUrl)))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = isPlaying
        }
    }

    LaunchedEffect(isPlaying, showVideo) {
        if (showVideo) {
            exoPlayer.playWhenReady = isPlaying
        } else {
            exoPlayer.pause()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer, isPlaying, showVideo) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_PAUSE -> exoPlayer.pause()
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                    if (showVideo && isPlaying && !hasVideoError) {
                        exoPlayer.playWhenReady = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Box(
        modifier = modifier
            .shadow(shadowElevation, shape, ambientColor = glowTint, spotColor = glowTint)
            .clip(shape),
        contentAlignment = Alignment.Center
    ) {
        // Static high-res artwork always sits beneath as the seamless fallback & transition frame
        LiquidGlassArtwork(
            artworkUri = artworkUri,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            shape = shape,
            shadowElevation = 0.dp,
            glowTint = glowTint,
            highRes = highRes
        )

        if (showVideo) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(videoAlpha),
                factory = { ctx ->
                    val view = LayoutInflater.from(ctx)
                        .inflate(R.layout.player_view_texture, null, false) as PlayerView
                    view.apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        player = exoPlayer
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) {
                        view.player = exoPlayer
                    }
                },
                onRelease = { view ->
                    view.player = null
                }
            )

            if (isVideoLoading && !isVideoReady) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(6.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.6.dp,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                }
            }
        } else if (hasVideoError) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Motion art unavailable • Static fallback",
                    style = NovaMonoTelemetry.copy(fontSize = 9.sp),
                    color = Color.White.copy(alpha = 0.82f)
                )
            }
        }
    }
}
