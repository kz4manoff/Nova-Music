package com.novamusic.player.service

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.novamusic.player.AppContainer
import com.novamusic.player.BuildConfig
import com.novamusic.player.MainActivity
import com.novamusic.player.NovaMusicApplication
import com.novamusic.player.R
import com.novamusic.player.audio.CrossfadeController
import com.novamusic.player.audio.CrossfadeQueueAction
import com.novamusic.player.audio.CrossfadeSession
import com.novamusic.player.audio.CrossfadeState
import com.novamusic.player.audio.NextCommandDecision
import com.novamusic.player.audio.NextCommandRouter
import com.novamusic.player.audio.NextCommandSource
import com.novamusic.player.audio.NovaAudioEffectsProcessor
import com.novamusic.player.audio.PlaybackSourcePolicy
import com.novamusic.player.audio.SmartShuffleEngine
import com.novamusic.player.audio.SmartSilenceAudioProcessor
import com.novamusic.player.audio.SmartSilenceAudioProcessorChain
import com.novamusic.player.audio.SmartSilenceConfig
import com.novamusic.player.audio.StreamingRetryPolicy
import com.novamusic.player.audio.TrackFadeEngine
import com.novamusic.player.audio.TrackTransitionEngine
import com.novamusic.player.audio.WakeLockKind
import com.novamusic.player.data.model.AudioFocusBehavior
import com.novamusic.player.data.model.AudioOutputType
import com.novamusic.player.data.model.AudioQualityMode
import com.novamusic.player.data.model.NotificationAppearance
import com.novamusic.player.data.model.PlaybackMode
import com.novamusic.player.data.model.Song
import com.novamusic.player.data.preferences.AppSettings
import com.novamusic.player.premium.PremiumFeature
import com.novamusic.player.data.youtube.isYouTubeTrack
import com.novamusic.player.wrapped.TrackedTrackSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
class MusicService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSession? = null
    private lateinit var exoPlayer: ExoPlayer
    private lateinit var primarySilenceProcessor: SmartSilenceAudioProcessor
    private lateinit var primaryEffectsProcessor: NovaAudioEffectsProcessor
    private lateinit var sharedAudioAttributes: AudioAttributes
    private lateinit var activePlayerListener: Player.Listener

    // Lazy secondary Media3 ExoPlayer deck owned by the centralized CrossfadeController.
    private var standbyPlayer: ExoPlayer? = null
    private var standbySilenceProcessor: SmartSilenceAudioProcessor? = null
    private var standbyEffectsProcessor: NovaAudioEffectsProcessor? = null
    private var standbyListener: Player.Listener? = null
    private val crossfadeController = CrossfadeController()
    private val nextCommandRouter = NextCommandRouter()
    private var savedPauseAtEndOfMediaItems: Boolean? = null
    private var transitionMonitorJob: Job? = null
    private var crossfadeAnimJob: Job? = null
    private var pendingManualCrossfadeJob: Job? = null
    private var postPromoteRampJob: Job? = null
    private var isPromotingDeck = false
    private var outgoingEndedByEndOfMediaItem = false
    private val incomingBufferStallTimeoutMs = 8_000L

    // Per-track smooth Fade In / Fade Out state (coordinated with TrackTransitionEngine).
    private var fadeMonitorJob: Job? = null
    private var allowFadeInForCurrentTrack: Boolean = true
    private val fadePreviewController = TrackFadeEngine.FadePreviewController()

    @Volatile
    private var currentSettings: AppSettings = AppSettings()

    @Volatile
    private var currentPlaybackMode: PlaybackMode = PlaybackMode.NORMAL

    private var lastAppliedHandleFocus: Boolean? = null
    private var lastAppliedWakeMode: Int? = null

    private var hasUserChangedMode = false
    private var isApplyingModeTransition = false
    private var modeTransitionJob: Job? = null
    private var widgetTickerJob: Job? = null
    private var smartOriginalQueueIds: List<Long> = emptyList()
    private val recentSessionSongIds = ArrayDeque<Long>()

    // Network interruption recovery state for licensed online HTTPS streams.
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallbackRegistered = false
    private var streamRetryJob: Job? = null
    private var streamRetryAttempts = 0
    private var pendingNetworkReconnect = false
    private var pendingReconnectPositionMs = 0L

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            serviceScope.launch { attemptNetworkReconnectIfNeeded() }
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val validated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            if (validated) {
                serviceScope.launch { attemptNetworkReconnectIfNeeded() }
            }
        }
    }

    private val cyclePlaybackModeCommand =
        SessionCommand(PlaybackSessionContract.ACTION_CYCLE_PLAYBACK_MODE, Bundle.EMPTY)
    private val setPlaybackModeCommand =
        SessionCommand(PlaybackSessionContract.ACTION_SET_PLAYBACK_MODE, Bundle.EMPTY)
    private val widgetPlayPauseCommand =
        SessionCommand(PlaybackSessionContract.ACTION_WIDGET_PLAY_PAUSE, Bundle.EMPTY)
    private val widgetNextCommand =
        SessionCommand(PlaybackSessionContract.ACTION_WIDGET_NEXT, Bundle.EMPTY)
    private val widgetPreviousCommand =
        SessionCommand(PlaybackSessionContract.ACTION_WIDGET_PREVIOUS, Bundle.EMPTY)
    private val previewFadeCommand =
        SessionCommand(PlaybackSessionContract.ACTION_PREVIEW_FADE, Bundle.EMPTY)
    private val smartCrossfadeNextCommand =
        SessionCommand(PlaybackSessionContract.ACTION_SMART_CROSSFADE_NEXT, Bundle.EMPTY)
    private val previewCrossfadeCommand =
        SessionCommand(PlaybackSessionContract.ACTION_PREVIEW_CROSSFADE, Bundle.EMPTY)

    private val audioBecomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            val container = (application as? NovaMusicApplication)?.container
            container?.audioOutputManager?.onAudioBecomingNoisy()
            if (currentSettings.pauseOnHeadphonesDisconnect &&
                ::exoPlayer.isInitialized &&
                exoPlayer.playWhenReady
            ) {
                exoPlayer.pause()
            }
        }
    }
    private var noisyReceiverRegistered = false

    override fun onCreate() {
        super.onCreate()
        val container = (application as NovaMusicApplication).container

        sharedAudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val initialDeck = createConfiguredPlayer(
            container = container,
            handleAudioFocus = true,
            preferredAudioSessionId = C.AUDIO_SESSION_ID_UNSET,
            isStandbyDeck = false
        )
        exoPlayer = initialDeck.player
        primarySilenceProcessor = initialDeck.silenceProcessor
        primaryEffectsProcessor = initialDeck.effectsProcessor

        ContextCompat.registerReceiver(
            this,
            audioBecomingNoisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_EXPORTED
        )
        noisyReceiverRegistered = true
        registerNetworkCallback()

        activePlayerListener = createPrimaryPlayerListener(container)
        exoPlayer.addListener(activePlayerListener)

        if (exoPlayer.audioSessionId != C.AUDIO_SESSION_ID_UNSET && exoPlayer.audioSessionId > 0) {
            container.equalizerManager.attachToSession(exoPlayer.audioSessionId)
        }

        container.audioOutputManager.start()
        serviceScope.launch {
            container.audioOutputManager.preferredAudioDeviceInfo.collectLatest { preferredDevice ->
                exoPlayer.setPreferredAudioDevice(preferredDevice)
                standbyPlayer?.setPreferredAudioDevice(preferredDevice)
            }
        }
        serviceScope.launch {
            container.audioOutputManager.externalDeviceConnectedEvents.collect { device ->
                val isHeadphoneDevice = device.type == AudioOutputType.WIRED_HEADPHONES ||
                    device.type == AudioOutputType.BLUETOOTH_HEADPHONES ||
                    device.type == AudioOutputType.USB_AUDIO
                if (isHeadphoneDevice &&
                    currentSettings.resumeOnHeadphonesConnect &&
                    ::exoPlayer.isInitialized &&
                    !isPromotingDeck &&
                    exoPlayer.mediaItemCount > 0 &&
                    exoPlayer.playbackState != Player.STATE_ENDED &&
                    !exoPlayer.isPlaying
                ) {
                    if (exoPlayer.playbackState == Player.STATE_IDLE) {
                        exoPlayer.prepare()
                    }
                    exoPlayer.play()
                }
            }
        }

        serviceScope.launch {
            container.preferencesRepository.appSettings.collectLatest { settings ->
                currentSettings = settings
                val silenceConfig = buildSilenceConfig(settings)
                primarySilenceProcessor.updateConfig(silenceConfig)
                standbySilenceProcessor?.updateConfig(silenceConfig)

                val gaplessAllowed = container.premiumFeatureManager.effectiveGaplessEnabled(settings)
                if (crossfadeController.isActiveOverlap) {
                    savedPauseAtEndOfMediaItems = !gaplessAllowed
                    exoPlayer.pauseAtEndOfMediaItems = true
                } else {
                    exoPlayer.pauseAtEndOfMediaItems = !gaplessAllowed
                }
                val handleFocus = settings.audioFocusBehavior != AudioFocusBehavior.IGNORE_TRANSIENT
                if (lastAppliedHandleFocus != handleFocus) {
                    exoPlayer.setAudioAttributes(sharedAudioAttributes, handleFocus)
                    lastAppliedHandleFocus = handleFocus
                }
                val desiredWakeMode = effectiveWakeMode(exoPlayer.currentMediaItem)
                if (lastAppliedWakeMode != desiredWakeMode) {
                    exoPlayer.setWakeMode(desiredWakeMode)
                    lastAppliedWakeMode = desiredWakeMode
                }

                val crossfadeAllowed = container.premiumFeatureManager.effectiveSmartCrossfadeEnabled(settings)
                if (!crossfadeAllowed) {
                    // Never abruptly cut off an already-playing incoming track when the user toggles
                    // Smart Crossfade OFF in settings mid-transition; cancel standby prep immediately,
                    // and stop scheduling new crossfades after any active overlap completes.
                    if (crossfadeController.isActiveOverlap) {
                        stopTransitionMonitor()
                    } else {
                        cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
                        stopTransitionMonitor()
                    }
                } else {
                    crossfadeController.clearFailure()
                    if (!crossfadeController.isActiveOverlap) {
                        applyCurrentFadeGain(container)
                    }
                    if (exoPlayer.isPlaying) {
                        startTransitionMonitor(container)
                    }
                }
            }
        }

        // React immediately when Studio PRO / Founder PRO entitlement changes (restore or expiration)
        // without interrupting active audio playback or deleting saved preferences.
        serviceScope.launch {
            container.premiumFeatureManager.accessState.collectLatest {
                val settings = currentSettings
                val silenceConfig = buildSilenceConfig(settings)
                primarySilenceProcessor.updateConfig(silenceConfig)
                standbySilenceProcessor?.updateConfig(silenceConfig)

                val gaplessAllowed = container.premiumFeatureManager.effectiveGaplessEnabled(settings)
                if (::exoPlayer.isInitialized) {
                    if (crossfadeController.isActiveOverlap) {
                        savedPauseAtEndOfMediaItems = !gaplessAllowed
                    } else {
                        exoPlayer.pauseAtEndOfMediaItems = !gaplessAllowed
                    }
                }

                if (!container.premiumFeatureManager.effectiveSmartCrossfadeEnabled(settings)) {
                    cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = false)
                    stopTransitionMonitor()
                } else if (::exoPlayer.isInitialized && exoPlayer.isPlaying) {
                    startTransitionMonitor(container)
                }

                if (currentPlaybackMode == PlaybackMode.SMART_SHUFFLE &&
                    !container.premiumFeatureManager.canUse(PremiumFeature.SMART_SHUFFLE)
                ) {
                    currentPlaybackMode = PlaybackMode.SHUFFLE
                    applyExoPlayerFlags(PlaybackMode.SHUFFLE)
                    publishPlaybackModeToSession(PlaybackMode.SHUFFLE)
                }

                applyPlaybackParametersFromEffects(container)
            }
        }

        serviceScope.launch {
            container.audioEffectsManager.state.collectLatest {
                applyPlaybackParametersFromEffects(container)
                if (::exoPlayer.isInitialized && !crossfadeController.isActiveOverlap && !fadePreviewController.active && postPromoteRampJob?.isActive != true) {
                    applyCurrentFadeGain(container)
                    if (exoPlayer.isPlaying) {
                        startFadeMonitor(container)
                    }
                }
            }
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_PLAYER, true)
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sessionCallback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                val availableSessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon()
                    .add(cyclePlaybackModeCommand)
                    .add(setPlaybackModeCommand)
                    .add(widgetPlayPauseCommand)
                    .add(widgetNextCommand)
                    .add(widgetPreviousCommand)
                    .add(previewFadeCommand)
                    .add(smartCrossfadeNextCommand)
                    .add(previewCrossfadeCommand)
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(availableSessionCommands)
                    .build()
            }

            override fun onMediaButtonEvent(
                session: MediaSession,
                controllerInfo: MediaSession.ControllerInfo,
                mediaButtonEvent: Intent
            ): Boolean {
                val keyEvent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    mediaButtonEvent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    mediaButtonEvent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                }
                if (keyEvent?.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                    if (keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                        handleCentralizedNextCommand(
                            container = container,
                            source = NextCommandSource.BLUETOOTH_MEDIA_BUTTON
                        )
                    }
                    // Consume both ACTION_DOWN and ACTION_UP so Media3 does not bypass Smart Crossfade
                    // with a raw seekToNextMediaItem() call after Bluetooth AVRCP presses.
                    return true
                }
                if (keyEvent?.keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                    if (keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                        handleCentralizedPreviousCommand(container)
                    }
                    return true
                }
                return super.onMediaButtonEvent(session, controllerInfo, mediaButtonEvent)
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                when (customCommand.customAction) {
                    PlaybackSessionContract.ACTION_CYCLE_PLAYBACK_MODE -> {
                        hasUserChangedMode = true
                        applyPlaybackMode(
                            container = container,
                            targetMode = currentPlaybackMode.next(),
                            restoreOnly = false
                        )
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }

                    PlaybackSessionContract.ACTION_SET_PLAYBACK_MODE -> {
                        hasUserChangedMode = true
                        val modeName = args.getString(PlaybackSessionContract.EXTRA_PLAYBACK_MODE)
                        val targetMode = PlaybackMode.fromStorageKey(modeName) ?: currentPlaybackMode
                        val restoreOnly = args.getBoolean(PlaybackSessionContract.EXTRA_RESTORE_ONLY, false)
                        val overrideOriginals = args.getLongArray(PlaybackSessionContract.EXTRA_ORIGINAL_QUEUE_IDS)
                            ?.toList()
                        applyPlaybackMode(
                            container = container,
                            targetMode = targetMode,
                            restoreOnly = restoreOnly,
                            overrideOriginalQueueIds = overrideOriginals
                        )
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }

                    PlaybackSessionContract.ACTION_WIDGET_PLAY_PAUSE,
                    PlaybackSessionContract.ACTION_WIDGET_NEXT,
                    PlaybackSessionContract.ACTION_WIDGET_PREVIOUS -> {
                        return handleWidgetTransportCommand(
                            action = customCommand.customAction,
                            container = container
                        )
                    }

                    PlaybackSessionContract.ACTION_PREVIEW_FADE -> {
                        if (::exoPlayer.isInitialized && exoPlayer.mediaItemCount > 0 && !crossfadeController.isActiveOverlap) {
                            val inSec = args.getFloat(PlaybackSessionContract.EXTRA_FADE_PREVIEW_IN_SEC, 2.0f)
                            val outSec = args.getFloat(PlaybackSessionContract.EXTRA_FADE_PREVIEW_OUT_SEC, 2.5f)
                            fadePreviewController.start(fadeOutSeconds = outSec, fadeInSeconds = inSec)
                            if (!exoPlayer.isPlaying && exoPlayer.playbackState != Player.STATE_ENDED) {
                                if (exoPlayer.playbackState == Player.STATE_IDLE) {
                                    exoPlayer.prepare()
                                }
                                exoPlayer.play()
                            }
                            startFadeMonitor(container)
                        }
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }

                    PlaybackSessionContract.ACTION_SMART_CROSSFADE_NEXT -> {
                        handleCentralizedNextCommand(
                            container = container,
                            source = NextCommandSource.IN_APP
                        )
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }

                    PlaybackSessionContract.ACTION_PREVIEW_CROSSFADE -> {
                        triggerSmartCrossfadeNext(container = container, isPreview = true)
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                }
                return super.onCustomCommand(session, controller, customCommand, args)
            }

            override fun onPlaybackResumption(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo
            ): ListenableFuture<MediaItemsWithStartPosition> {
                val future = SettableFuture.create<MediaItemsWithStartPosition>()
                serviceScope.launch {
                    try {
                        if (container.musicRepository.allSongs.value.isEmpty()) {
                            container.musicRepository.refreshLibrary()
                        }
                        val allSongs = container.musicRepository.allSongs.value
                        val byId = allSongs.associateBy { it.id }
                        val saved = container.preferencesRepository.getPlaybackPersistenceState()
                        val queueSongs = saved.queueSongIds.mapNotNull { byId[it] }
                            .ifEmpty { listOfNotNull(byId[saved.lastSongId]) }
                            .filter { PlaybackSourcePolicy.supportsTrueBackgroundPlayback(it.isYouTubeTrack, it.uri.scheme) }

                        if (queueSongs.isEmpty()) {
                            future.setException(IllegalStateException("No saved playback queue"))
                            return@launch
                        }

                        container.audioPlayerManager.registerSongs(queueSongs)
                        val startIdx = queueSongs.indexOfFirst { it.id == saved.lastSongId }.coerceAtLeast(0)
                        val includeArt = currentSettings.showNotificationArtwork
                        val mediaItems = queueSongs.map { song ->
                            val metaBuilder = MediaMetadata.Builder()
                                .setTitle(song.title)
                                .setArtist(song.artist)
                                .setAlbumTitle(song.album)
                                .setIsPlayable(true)
                                .setIsBrowsable(false)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                            if (includeArt) {
                                metaBuilder.setArtworkUri(song.artworkUri)
                            }
                            MediaItem.Builder()
                                .setMediaId(song.id.toString())
                                .setUri(song.uri)
                                .setMediaMetadata(metaBuilder.build())
                                .build()
                        }

                        applyPlaybackMode(
                            container = container,
                            targetMode = saved.playbackMode,
                            restoreOnly = true,
                            overrideOriginalQueueIds = saved.originalQueueSongIds
                        )

                        future.set(
                            MediaItemsWithStartPosition(
                                mediaItems,
                                startIdx,
                                saved.lastPositionMs.coerceAtLeast(0L)
                            )
                        )
                    } catch (t: Throwable) {
                        future.setException(t)
                    }
                }
                return future
            }
        }

        mediaSession = MediaSession.Builder(this, wrapPlayerForMediaSession(exoPlayer, container))
            .setSessionActivity(sessionActivityPendingIntent)
            .setCallback(sessionCallback)
            .build()

        publishPlaybackModeToSession(currentPlaybackMode)

        serviceScope.launch {
            val saved = container.preferencesRepository.getPlaybackPersistenceState()
            if (!hasUserChangedMode && exoPlayer.mediaItemCount == 0) {
                applyPlaybackMode(
                    container = container,
                    targetMode = saved.playbackMode,
                    restoreOnly = true,
                    overrideOriginalQueueIds = saved.originalQueueSongIds
                )
            }
        }

        val defaultProvider = DefaultMediaNotificationProvider.Builder(this)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_nova_notification)
            }

        val customProvider = object : MediaNotification.Provider {
            override fun createNotification(
                mediaSession: MediaSession,
                customLayout: ImmutableList<CommandButton>,
                actionFactory: MediaNotification.ActionFactory,
                onNotificationChangedCallback: MediaNotification.Provider.Callback
            ): MediaNotification {
                val base = defaultProvider.createNotification(
                    mediaSession,
                    customLayout,
                    actionFactory,
                    onNotificationChangedCallback
                )
                val s = currentSettings
                val notification = base.notification
                notification.visibility = if (s.notificationsEnabled && s.lockScreenControls) {
                    Notification.VISIBILITY_PUBLIC
                } else {
                    Notification.VISIBILITY_SECRET
                }
                if (!s.notificationsEnabled || s.notificationAppearance == NotificationAppearance.COMPACT) {
                    notification.priority = Notification.PRIORITY_MIN
                }
                return base
            }

            override fun handleCustomCommand(
                session: MediaSession,
                action: String,
                extras: Bundle
            ): Boolean = defaultProvider.handleCustomCommand(session, action, extras)
        }
        setMediaNotificationProvider(customProvider)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val container = (application as NovaMusicApplication).container
        persistCurrentPosition(container)
        container.listeningTracker.checkpointNow()
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        val container = (application as NovaMusicApplication).container
        persistCurrentPosition(container)
        container.listeningTracker.onServiceDestroyed()
        publishWidgetSnapshotFromService(
            container = container,
            forceIsPlaying = false,
            forceFullUpdate = true
        )
        stopWidgetTicker()
        stopTransitionMonitor()
        stopFadeMonitor()
        postPromoteRampJob?.cancel()
        postPromoteRampJob = null
        cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = false)
        if (::primaryEffectsProcessor.isInitialized) {
            container.audioEffectsManager.unregisterProcessor(primaryEffectsProcessor)
        }
        if (noisyReceiverRegistered) {
            runCatching { unregisterReceiver(audioBecomingNoisyReceiver) }
            noisyReceiverRegistered = false
        }
        unregisterNetworkCallback()
        streamRetryJob?.cancel()
        modeTransitionJob?.cancel()
        serviceScope.cancel()
        container.equalizerManager.releaseEffects()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    // -------------------------------------------------------------------------
    // Media3 Player Factory, Smart Silence Config & Real Dual-Deck Crossfade
    // -------------------------------------------------------------------------

    private fun masterVolume(): Float = if (currentSettings.replayGainEnabled) 0.84f else 1.0f

    private fun effectiveWakeMode(mediaItem: MediaItem?): Int =
        when (PlaybackSourcePolicy.recommendedWakeLockForScheme(mediaItem?.localConfiguration?.uri?.scheme)) {
            WakeLockKind.NETWORK -> C.WAKE_MODE_NETWORK
            WakeLockKind.LOCAL -> C.WAKE_MODE_LOCAL
        }

    private fun wakeModeFor(quality: AudioQualityMode): Int = when (quality) {
        AudioQualityMode.LOSSLESS_DIRECT -> C.WAKE_MODE_LOCAL
        AudioQualityMode.HIGH_RES -> C.WAKE_MODE_LOCAL
        AudioQualityMode.BALANCED -> C.WAKE_MODE_LOCAL
    }

    private fun buildSilenceConfig(settings: AppSettings = currentSettings): SmartSilenceConfig {
        val silenceAllowed = (application as? NovaMusicApplication)
            ?.container
            ?.premiumFeatureManager
            ?.effectiveSmartSilenceEnabled(settings)
            ?: false
        return SmartSilenceConfig(
            enabled = silenceAllowed,
            sensitivity = settings.smartSilenceSensitivity,
            minSilenceDurationMs = settings.smartSilenceMinDurationMs,
            scope = settings.smartSilenceScope
        )
    }

    private data class ConfiguredDeck(
        val player: ExoPlayer,
        val silenceProcessor: SmartSilenceAudioProcessor,
        val effectsProcessor: NovaAudioEffectsProcessor
    )

    private fun createConfiguredPlayer(
        container: AppContainer,
        handleAudioFocus: Boolean,
        preferredAudioSessionId: Int,
        isStandbyDeck: Boolean
    ): ConfiguredDeck {
        val silenceProcessor = SmartSilenceAudioProcessor(buildSilenceConfig())
        val fxState = container.audioEffectsManager.state.value
        val effectsProcessor = NovaAudioEffectsProcessor(
            initialReverb = fxState.reverb,
            initialSpatial = fxState.spatial,
            initialEnabled = fxState.isPremiumUnlocked
        )
        container.audioEffectsManager.registerProcessor(effectsProcessor, isPrimary = !isStandbyDeck)
        val processorChain = SmartSilenceAudioProcessorChain(
            smartSilenceProcessor = silenceProcessor,
            audioEffectsProcessor = effectsProcessor
        )

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessorChain(processorChain)
                    .build()
            }
        }

        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("NOVA-MUSIC-Android/${BuildConfig.VERSION_NAME} (Media3)")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(DefaultDataSource.Factory(this, httpDataSourceFactory))

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(sharedAudioAttributes, handleAudioFocus)
            .setHandleAudioBecomingNoisy(false)
            .setWakeMode(wakeModeFor(currentSettings.audioQuality))
            .build()

        player.skipSilenceEnabled = false
        val gaplessAllowed = container.premiumFeatureManager.effectiveGaplessEnabled(currentSettings)
        player.pauseAtEndOfMediaItems = if (isStandbyDeck) false else !gaplessAllowed
        player.volume = if (isStandbyDeck) 0f else masterVolume()

        if (preferredAudioSessionId != C.AUDIO_SESSION_ID_UNSET && preferredAudioSessionId > 0) {
            runCatching { player.setAudioSessionId(preferredAudioSessionId) }
        }
        applyPlaybackParametersToPlayer(player, container)
        return ConfiguredDeck(player, silenceProcessor, effectsProcessor)
    }

    private fun resolveCurrentTrackFadeConfig(container: AppContainer) =
        container.audioEffectsManager.resolveFadeForTrack(exoPlayer.currentMediaItem?.mediaId?.toLongOrNull())

    private fun applyCurrentFadeGain(container: AppContainer) {
        if (!::exoPlayer.isInitialized || crossfadeController.isActiveOverlap || fadePreviewController.active || postPromoteRampJob?.isActive == true) return
        val fadeConfig = resolveCurrentTrackFadeConfig(container)
        val durationMs = exoPlayer.duration.takeIf { it > 0L }
            ?: exoPlayer.currentMediaItem?.let { resolveSongForMediaItem(container, it).durationMs }
            ?: 0L
        val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        val gain = TrackFadeEngine.computeTrackFadeGain(
            config = fadeConfig,
            positionMs = posMs,
            durationMs = durationMs,
            allowFadeInForCurrentStart = allowFadeInForCurrentTrack,
            isCrossfadeActive = false
        )
        exoPlayer.volume = (masterVolume() * gain).coerceIn(0f, 1f)
    }

    private fun startFadeMonitor(container: AppContainer) {
        if (fadeMonitorJob?.isActive == true) return
        fadeMonitorJob = serviceScope.launch {
            var lastTickMs = SystemClock.elapsedRealtime()
            while (isActive && ::exoPlayer.isInitialized) {
                val nowMs = SystemClock.elapsedRealtime()
                val deltaMs = (nowMs - lastTickMs).coerceIn(0L, 120L)
                lastTickMs = nowMs

                if (!exoPlayer.isPlaying) {
                    if (!fadePreviewController.active) {
                        break
                    }
                    delay(TrackFadeEngine.TICK_INTERVAL_MS)
                    continue
                }

                // Dual-deck crossfade and post-promote smooth ramp take full ownership of volume.
                if (crossfadeController.isActiveOverlap || postPromoteRampJob?.isActive == true) {
                    if (crossfadeController.isActiveOverlap) {
                        fadePreviewController.cancel()
                    }
                    delay(TrackFadeEngine.TICK_INTERVAL_MS)
                    continue
                }

                if (fadePreviewController.active) {
                    val previewGain = fadePreviewController.advance(deltaMs)
                    exoPlayer.volume = (masterVolume() * previewGain).coerceIn(0f, 1f)
                    delay(TrackFadeEngine.TICK_INTERVAL_MS)
                    continue
                }

                val fadeConfig = resolveCurrentTrackFadeConfig(container)
                if (!fadeConfig.hasAnyFadeEnabled) {
                    exoPlayer.volume = masterVolume()
                    break
                }

                val durationMs = exoPlayer.duration.takeIf { it > 0L }
                    ?: exoPlayer.currentMediaItem?.let { resolveSongForMediaItem(container, it).durationMs }
                    ?: 0L
                val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                val effectiveInMs = TrackFadeEngine.computeEffectiveFadeMs(
                    fadeConfig.fadeInEnabled, fadeConfig.fadeInSeconds, durationMs
                )
                if (allowFadeInForCurrentTrack && effectiveInMs > 0L && posMs >= effectiveInMs) {
                    allowFadeInForCurrentTrack = false
                }
                val gain = TrackFadeEngine.computeTrackFadeGain(
                    config = fadeConfig,
                    positionMs = posMs,
                    durationMs = durationMs,
                    allowFadeInForCurrentStart = allowFadeInForCurrentTrack,
                    isCrossfadeActive = false
                )
                exoPlayer.volume = (masterVolume() * gain).coerceIn(0f, 1f)

                val remainingMs = if (durationMs > 0L) (durationMs - posMs).coerceAtLeast(0L) else Long.MAX_VALUE
                val effectiveOutMs = TrackFadeEngine.computeEffectiveFadeMs(
                    fadeConfig.fadeOutEnabled, fadeConfig.fadeOutSeconds, durationMs
                )
                val nearEdge = (allowFadeInForCurrentTrack && posMs < effectiveInMs + 250L) ||
                    (effectiveOutMs > 0L && remainingMs < effectiveOutMs + 600L)
                delay(if (nearEdge) TrackFadeEngine.TICK_INTERVAL_MS else 180L)
            }
        }
    }

    private fun stopFadeMonitor() {
        fadeMonitorJob?.cancel()
        fadeMonitorJob = null
    }

    private fun lockPauseAtEndOfMediaItems() {
        if (!::exoPlayer.isInitialized) return
        if (savedPauseAtEndOfMediaItems == null) {
            savedPauseAtEndOfMediaItems = exoPlayer.pauseAtEndOfMediaItems
        }
        exoPlayer.pauseAtEndOfMediaItems = true
    }

    private fun restorePauseAtEndOfMediaItems() {
        val restored = savedPauseAtEndOfMediaItems
        savedPauseAtEndOfMediaItems = null
        if (::exoPlayer.isInitialized) {
            val gaplessAllowed = (application as? NovaMusicApplication)
                ?.container
                ?.premiumFeatureManager
                ?.effectiveGaplessEnabled(currentSettings)
                ?: false
            exoPlayer.pauseAtEndOfMediaItems = restored ?: !gaplessAllowed
        }
    }

    private fun startTransitionMonitor(container: AppContainer) {
        if (!container.premiumFeatureManager.effectiveSmartCrossfadeEnabled(currentSettings)) {
            stopTransitionMonitor()
            return
        }
        if (transitionMonitorJob?.isActive == true) return
        transitionMonitorJob = serviceScope.launch {
            while (isActive && ::exoPlayer.isInitialized) {
                val settings = currentSettings
                if (!container.premiumFeatureManager.effectiveSmartCrossfadeEnabled(settings)) {
                    if (!crossfadeController.isActiveOverlap) {
                        cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = false)
                    }
                    break
                }
                if (!exoPlayer.isPlaying || crossfadeController.isActiveOverlap || isPromotingDeck) {
                    delay(250L)
                    continue
                }

                val currentDurationMs = exoPlayer.duration.takeIf { it > 0L }
                    ?: exoPlayer.currentMediaItem?.let { resolveSongForMediaItem(container, it).durationMs }
                    ?: 0L
                val positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                val remainingMs = if (currentDurationMs > 0L) {
                    (currentDurationMs - positionMs).coerceAtLeast(0L)
                } else {
                    0L
                }
                val nextIndex = exoPlayer.nextMediaItemIndex
                val hasNext = nextIndex != C.INDEX_UNSET && nextIndex in 0 until exoPlayer.mediaItemCount
                val isRepeatOne = exoPlayer.repeatMode == Player.REPEAT_MODE_ONE
                val stopAfterCurrent = container.audioPlayerManager.isStopAfterCurrentTrackActive()

                val nextItem = if (hasNext) exoPlayer.getMediaItemAt(nextIndex) else null
                val currentItem = exoPlayer.currentMediaItem
                val outgoingId = currentItem?.mediaId.orEmpty()
                val incomingId = nextItem?.mediaId.orEmpty()

                if (nextItem != null) {
                    crossfadeController.clearFailureIfDifferent(outgoingId, incomingId, nextIndex)
                }

                val isRemoteNext = isRemoteStream(nextItem)
                val prebufferLeadMs = if (isRemoteNext) {
                    TrackTransitionEngine.REMOTE_PREBUFFER_LEAD_MS
                } else {
                    TrackTransitionEngine.PREBUFFER_LEAD_MS
                }

                // Prefer real decoded duration from standby deck once prepared.
                val standbyDurationMs = standbyPlayer
                    ?.takeIf { crossfadeController.isPreparedFor(incomingId, nextIndex) && it.duration > 0L }
                    ?.duration
                    ?: 0L
                val nextDurationMs = standbyDurationMs.takeIf { it > 0L }
                    ?: nextItem?.let { resolveSongForMediaItem(container, it).durationMs }
                    ?: 0L

                val isSameTrack = TrackTransitionEngine.shouldSkipCrossfadeForSameTrack(
                    outgoingMediaId = currentItem?.mediaId,
                    incomingMediaId = nextItem?.mediaId
                )
                val effectiveCrossfadeMs = TrackTransitionEngine.computeEffectiveCrossfadeMs(
                    enabled = settings.smoothTransitionsEnabled,
                    requestedSeconds = settings.crossfadeSeconds,
                    currentDurationMs = currentDurationMs,
                    nextDurationMs = nextDurationMs
                )

                val alreadyPreparingOrReady = nextItem != null &&
                    standbyPlayer != null &&
                    crossfadeController.isPreparedFor(incomingId, nextIndex)

                val failedForPair = nextItem != null &&
                    crossfadeController.isFailedFor(outgoingId, incomingId, nextIndex)

                val shouldPreBuffer = !failedForPair && TrackTransitionEngine.shouldPreBufferNext(
                    enabled = settings.smoothTransitionsEnabled,
                    effectiveCrossfadeMs = effectiveCrossfadeMs,
                    remainingMs = remainingMs,
                    hasNextTrack = hasNext,
                    isRepeatOne = isRepeatOne,
                    stopAfterCurrentTrack = stopAfterCurrent,
                    isPlaying = exoPlayer.isPlaying,
                    isAlreadyPreparingOrActive = alreadyPreparingOrReady,
                    isSameTrack = isSameTrack,
                    prebufferLeadMs = prebufferLeadMs
                )
                if (shouldPreBuffer && nextItem != null) {
                    prepareStandbyDeck(
                        container = container,
                        outgoingMediaId = outgoingId,
                        nextItem = nextItem,
                        nextIndex = nextIndex,
                        isRemoteIncoming = isRemoteNext
                    )
                }

                val shouldStart = !failedForPair && TrackTransitionEngine.shouldStartCrossfade(
                    enabled = settings.smoothTransitionsEnabled,
                    effectiveCrossfadeMs = effectiveCrossfadeMs,
                    remainingMs = remainingMs,
                    hasNextTrack = hasNext,
                    isRepeatOne = isRepeatOne,
                    stopAfterCurrentTrack = stopAfterCurrent,
                    isPlaying = exoPlayer.isPlaying,
                    isTransitionActive = crossfadeController.isActiveOverlap || pendingManualCrossfadeJob?.isActive == true,
                    isSameTrack = isSameTrack
                )
                if (shouldStart && nextItem != null) {
                    if (!alreadyPreparingOrReady) {
                        prepareStandbyDeck(
                            container = container,
                            outgoingMediaId = outgoingId,
                            nextItem = nextItem,
                            nextIndex = nextIndex,
                            isRemoteIncoming = isRemoteNext
                        )
                    }
                    val readyDeck = standbyPlayer
                    val preparedSession = crossfadeController.session
                    if (readyDeck != null &&
                        preparedSession != null &&
                        crossfadeController.isPreparedFor(incomingId, nextIndex) &&
                        readyDeck.playbackState == Player.STATE_READY
                    ) {
                        val decodedIncomingDuration = readyDeck.duration.takeIf { it > 0L } ?: nextDurationMs
                        if (crossfadeController.state == CrossfadeState.PREPARING) {
                            crossfadeController.markPrepared(preparedSession.generation, decodedIncomingDuration)
                        }
                        val refreshedEffectiveMs = TrackTransitionEngine.computeEffectiveCrossfadeMs(
                            enabled = settings.smoothTransitionsEnabled,
                            requestedSeconds = settings.crossfadeSeconds,
                            currentDurationMs = currentDurationMs,
                            nextDurationMs = decodedIncomingDuration
                        )
                        val clampedDurationMs = minOf(refreshedEffectiveMs, remainingMs)
                        if (clampedDurationMs >= TrackTransitionEngine.MIN_EFFECTIVE_CROSSFADE_MS) {
                            beginEqualPowerCrossfade(
                                container = container,
                                generation = preparedSession.generation,
                                effectiveDurationMs = clampedDurationMs,
                                isManualTrigger = false
                            )
                        } else {
                            // Real decoded incoming duration is too short for a safe crossfade;
                            // memoize so we do not repeatedly prepare/release the standby deck.
                            crossfadeController.markPrepareFailed(preparedSession.generation)
                            releaseStandbyPlayerOnly()
                        }
                    }
                }

                val wakeDelayMs = when {
                    effectiveCrossfadeMs <= 0L || currentDurationMs <= 0L -> 450L
                    remainingMs > effectiveCrossfadeMs + prebufferLeadMs + 5_000L -> 400L
                    else -> 100L
                }
                delay(wakeDelayMs)
            }
        }
    }

    private fun stopTransitionMonitor() {
        transitionMonitorJob?.cancel()
        transitionMonitorJob = null
    }

    private fun isRemoteStream(item: MediaItem?): Boolean {
        val scheme = item?.localConfiguration?.uri?.scheme?.lowercase() ?: return false
        return scheme == "http" || scheme == "https"
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            cm.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun unregisterNetworkCallback() {
        val cm = connectivityManager ?: return
        if (networkCallbackRegistered) {
            runCatching { cm.unregisterNetworkCallback(networkCallback) }
            networkCallbackRegistered = false
        }
    }

    private fun isValidatedNetworkAvailable(): Boolean {
        val cm = connectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun attemptNetworkReconnectIfNeeded() {
        if (!pendingNetworkReconnect || !::exoPlayer.isInitialized) return
        if (!exoPlayer.playWhenReady || !isRemoteStream(exoPlayer.currentMediaItem)) return
        if (exoPlayer.isPlaying || exoPlayer.playbackState == Player.STATE_BUFFERING) return
        Log.i("NovaMusicService", "Validated network restored; resuming stream at ${pendingReconnectPositionMs}ms")
        streamRetryJob?.cancel()
        streamRetryAttempts = 0
        pendingNetworkReconnect = false
        exoPlayer.seekTo(pendingReconnectPositionMs.coerceAtLeast(0L))
        exoPlayer.prepare()
        exoPlayer.play()
    }

    private fun prepareStandbyDeck(
        container: AppContainer,
        outgoingMediaId: String,
        nextItem: MediaItem,
        nextIndex: Int,
        isRemoteIncoming: Boolean,
        forceReplace: Boolean = false
    ): Long? {
        if (!forceReplace &&
            standbyPlayer != null &&
            crossfadeController.isPreparedFor(nextItem.mediaId, nextIndex)
        ) {
            return crossfadeController.session?.generation
        }

        val gen = crossfadeController.requestPrepare(
            outgoingMediaId = outgoingMediaId,
            incomingMediaId = nextItem.mediaId,
            incomingQueueIndex = nextIndex,
            isRemoteIncoming = isRemoteIncoming,
            forceReplace = forceReplace
        ) ?: return null

        releaseStandbyPlayerOnly()

        // Always give the standby deck its own independent audio session ID so simultaneous
        // playback across different sample rates/formats/codecs never collides in AudioFlinger.
        // EqualizerManager re-attaches cleanly to the promoted deck's session on promotion.
        val standbyDeck = createConfiguredPlayer(
            container = container,
            handleAudioFocus = false,
            preferredAudioSessionId = C.AUDIO_SESSION_ID_UNSET,
            isStandbyDeck = true
        )
        val deck = standbyDeck.player
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (isPromotingDeck || deck !== standbyPlayer || crossfadeController.session?.generation != gen) return
                when (playbackState) {
                    Player.STATE_READY -> {
                        val decodedDuration = deck.duration.takeIf { it > 0L } ?: 0L
                        crossfadeController.markPrepared(gen, decodedDuration)
                    }
                    Player.STATE_ENDED -> {
                        // Incoming track ended unexpectedly (e.g., ultra-short/empty media).
                        if (!crossfadeController.isActiveOverlap) {
                            crossfadeController.markPrepareFailed(gen)
                            releaseStandbyPlayerOnly()
                        } else if (isOutgoingEffectivelyEnded()) {
                            val activeSession = crossfadeController.session
                            if (activeSession != null) {
                                promoteStandbyToPrimary(container, activeSession)
                            }
                        } else {
                            Log.w(
                                "NovaMusicService",
                                "Standby incoming track ended early during active overlap; restoring primary playback."
                            )
                            crossfadeController.markPrepareFailed(gen)
                            cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = false)
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (isPromotingDeck || deck !== standbyPlayer || crossfadeController.session?.generation != gen) return
                Log.w(
                    "NovaMusicService",
                    "Standby crossfade deck failed for mediaId=${nextItem.mediaId}: ${error.errorCodeName}(${error.errorCode})"
                )
                val wasActiveOverlap = crossfadeController.isActiveOverlap
                crossfadeController.markPrepareFailed(gen)
                pendingManualCrossfadeJob?.cancel()
                pendingManualCrossfadeJob = null
                crossfadeAnimJob?.cancel()
                crossfadeAnimJob = null
                releaseStandbyPlayerOnly()
                if (wasActiveOverlap) {
                    outgoingEndedByEndOfMediaItem = false
                    restorePauseAtEndOfMediaItems()
                    if (::exoPlayer.isInitialized) {
                        exoPlayer.volume = masterVolume()
                        if (!exoPlayer.isPlaying && exoPlayer.playbackState != Player.STATE_ENDED) {
                            exoPlayer.play()
                        }
                    }
                }
            }
        }
        deck.addListener(listener)
        deck.setPreferredAudioDevice(container.audioOutputManager.preferredAudioDeviceInfo.value)
        deck.setMediaItem(nextItem, 0L)
        deck.volume = 0f
        deck.playWhenReady = false
        deck.prepare()

        standbyPlayer = deck
        standbySilenceProcessor = standbyDeck.silenceProcessor
        standbyEffectsProcessor = standbyDeck.effectsProcessor
        standbyListener = listener
        return gen
    }

    private fun isSmartCrossfadeEligibleForNext(container: AppContainer): Boolean {
        if (!::exoPlayer.isInitialized) return false
        if (crossfadeController.isActiveOverlap) return true
        return exoPlayer.isPlaying &&
            container.premiumFeatureManager.effectiveSmartCrossfadeEnabled(currentSettings) &&
            exoPlayer.hasNextMediaItem() &&
            exoPlayer.repeatMode != Player.REPEAT_MODE_ONE &&
            !container.audioPlayerManager.isStopAfterCurrentTrackActive()
    }

    private fun handleCentralizedNextCommand(
        container: AppContainer,
        source: NextCommandSource
    ) {
        if (!::exoPlayer.isInitialized) return
        val decision = nextCommandRouter.route(
            source = source,
            nowElapsedMs = SystemClock.elapsedRealtime(),
            crossfadeEligible = isSmartCrossfadeEligibleForNext(container)
        )
        when (decision) {
            NextCommandDecision.IGNORE_DUPLICATE -> return
            NextCommandDecision.CROSSFADE -> {
                triggerSmartCrossfadeNext(container = container, isPreview = false)
            }
            NextCommandDecision.INSTANT_SKIP -> {
                performInstantNextFallback()
            }
        }
    }

    private fun handleCentralizedPreviousCommand(container: AppContainer) {
        if (!::exoPlayer.isInitialized) return
        // Cancel any prepared/active crossfade cleanly so Previous never leaves two decks running
        // and never triggers an unwanted crossfade backward.
        nextCommandRouter.reset()
        if (crossfadeController.hasLiveTransitionOrStandby || standbyPlayer != null) {
            cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
        }
        if (exoPlayer.currentPosition > 3_500L) {
            exoPlayer.seekTo(0L)
        } else if (exoPlayer.hasPreviousMediaItem()) {
            exoPlayer.seekToPreviousMediaItem()
        } else {
            exoPlayer.seekTo(0L)
        }
        publishWidgetSnapshotFromService(container, forceFullUpdate = true)
    }

    private fun wrapPlayerForMediaSession(
        delegate: ExoPlayer,
        container: AppContainer
    ): Player = object : ForwardingPlayer(delegate) {
        override fun seekToNext() {
            handleCentralizedNextCommand(
                container = container,
                source = NextCommandSource.NOTIFICATION_OR_SESSION
            )
        }

        override fun seekToNextMediaItem() {
            handleCentralizedNextCommand(
                container = container,
                source = NextCommandSource.NOTIFICATION_OR_SESSION
            )
        }

        override fun seekToPrevious() {
            handleCentralizedPreviousCommand(container)
        }

        override fun seekToPreviousMediaItem() {
            handleCentralizedPreviousCommand(container)
        }
    }

    private fun applyPlaybackParametersFromEffects(container: AppContainer) {
        if (::exoPlayer.isInitialized) {
            applyPlaybackParametersToPlayer(exoPlayer, container)
        }
        standbyPlayer?.let { standby ->
            applyPlaybackParametersToPlayer(standby, container)
        }
    }

    private fun applyPlaybackParametersToPlayer(
        player: ExoPlayer,
        container: AppContainer
    ) {
        val fxState = container.audioEffectsManager.state.value
        val speed = fxState.reverb.effectivePlaybackSpeed(fxState.isPremiumUnlocked)
        val pitch = fxState.reverb.effectivePlaybackPitch(fxState.isPremiumUnlocked)
        val current = player.playbackParameters
        if (kotlin.math.abs(current.speed - speed) > 0.001f ||
            kotlin.math.abs(current.pitch - pitch) > 0.001f
        ) {
            player.playbackParameters = PlaybackParameters(speed, pitch)
        }
    }

    private fun triggerSmartCrossfadeNext(
        container: AppContainer,
        isPreview: Boolean
    ) {
        if (!::exoPlayer.isInitialized) return
        // If an automatic crossfade is already live and the user taps Next, immediately promote
        // the already-playing incoming deck at its current live position so Track B NEVER restarts
        // from 0:00. Only cancel and jump for preview mode or double-tap on a manual crossfade.
        if (crossfadeController.isActiveOverlap) {
            val activeSession = crossfadeController.session
            if (!isPreview && activeSession != null && !activeSession.isManualTrigger && standbyPlayer != null) {
                promoteStandbyToPrimary(container, activeSession)
                return
            }
            cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
            if (!isPreview) {
                performInstantNextFallback()
            }
            return
        }
        if (pendingManualCrossfadeJob?.isActive == true) {
            cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
            if (!isPreview) {
                performInstantNextFallback()
            }
            return
        }

        val nextIndex = exoPlayer.nextMediaItemIndex
        val hasNext = nextIndex != C.INDEX_UNSET && nextIndex in 0 until exoPlayer.mediaItemCount
        if (!hasNext) {
            if (!isPreview) performInstantNextFallback()
            return
        }

        val currentItem = exoPlayer.currentMediaItem
        val nextItem = exoPlayer.getMediaItemAt(nextIndex)
        val outgoingId = currentItem?.mediaId.orEmpty()
        val isRepeatOne = exoPlayer.repeatMode == Player.REPEAT_MODE_ONE
        val stopAfterCurrent = container.audioPlayerManager.isStopAfterCurrentTrackActive()
        val isRemoteNext = isRemoteStream(nextItem)
        val isSameTrack = TrackTransitionEngine.shouldSkipCrossfadeForSameTrack(
            outgoingMediaId = currentItem?.mediaId,
            incomingMediaId = nextItem.mediaId
        )
        val currentDurationMs = exoPlayer.duration.takeIf { it > 0L }
            ?: currentItem?.let { resolveSongForMediaItem(container, it).durationMs }
            ?: 0L
        val nextDurationMs = standbyPlayer
            ?.takeIf { crossfadeController.isPreparedFor(nextItem.mediaId, nextIndex) && it.duration > 0L }
            ?.duration
            ?: resolveSongForMediaItem(container, nextItem).durationMs
        val remainingMs = if (currentDurationMs > 0L) {
            (currentDurationMs - exoPlayer.currentPosition.coerceAtLeast(0L)).coerceAtLeast(0L)
        } else {
            0L
        }
        val requestedSeconds = if (isPreview) {
            currentSettings.crossfadeSeconds.takeIf { it > 0 }
                ?: TrackTransitionEngine.DEFAULT_CROSSFADE_SECONDS
        } else {
            currentSettings.crossfadeSeconds
        }
        val crossfadeAllowed = container.premiumFeatureManager.canUse(PremiumFeature.SMART_CROSSFADE)
        if (!crossfadeAllowed) {
            if (!isPreview) performInstantNextFallback()
            return
        }
        val effectiveCrossfadeMs = TrackTransitionEngine.computeEffectiveManualCrossfadeMs(
            enabled = isPreview || currentSettings.smoothTransitionsEnabled,
            requestedSeconds = requestedSeconds,
            currentDurationMs = currentDurationMs,
            nextDurationMs = nextDurationMs,
            remainingMs = remainingMs,
            maxCapMs = if (isPreview) TrackTransitionEngine.PREVIEW_MAX_CROSSFADE_MS else Long.MAX_VALUE
        )
        // ExoPlayer-routed HTTPS direct streams are supported via standby pre-buffering with a
        // 5-second readiness wait, so pass isRemoteStream = false here while keeping
        // TrackTransitionEngine's pure policy contract intact.
        val eligible = TrackTransitionEngine.shouldApplyManualNextCrossfade(
            enabled = isPreview || currentSettings.smoothTransitionsEnabled,
            requestedSeconds = requestedSeconds,
            hasNextPlayableTrack = hasNext,
            isRepeatOne = isRepeatOne,
            stopAfterCurrentTrack = stopAfterCurrent,
            isPlaying = exoPlayer.isPlaying || isPreview,
            isRemoteStream = false,
            isSameTrack = isSameTrack,
            effectiveCrossfadeMs = effectiveCrossfadeMs
        )
        if (!eligible) {
            if (!isPreview) performInstantNextFallback()
            return
        }

        if (isPreview && !exoPlayer.isPlaying && exoPlayer.playbackState != Player.STATE_ENDED) {
            if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
            exoPlayer.play()
        }

        fadePreviewController.cancel()
        val gen = prepareStandbyDeck(
            container = container,
            outgoingMediaId = outgoingId,
            nextItem = nextItem,
            nextIndex = nextIndex,
            isRemoteIncoming = isRemoteNext,
            forceReplace = !crossfadeController.isPreparedFor(nextItem.mediaId, nextIndex)
        )
        if (gen == null) {
            if (!isPreview) performInstantNextFallback()
            return
        }

        val readyNow = standbyPlayer
        if (readyNow != null && readyNow.playbackState == Player.STATE_READY) {
            val decodedDuration = readyNow.duration.takeIf { it > 0L } ?: nextDurationMs
            crossfadeController.markPrepared(gen, decodedDuration)
            val refreshedMs = TrackTransitionEngine.computeEffectiveManualCrossfadeMs(
                enabled = isPreview || currentSettings.smoothTransitionsEnabled,
                requestedSeconds = requestedSeconds,
                currentDurationMs = currentDurationMs,
                nextDurationMs = decodedDuration,
                remainingMs = remainingMs,
                maxCapMs = if (isPreview) TrackTransitionEngine.PREVIEW_MAX_CROSSFADE_MS else Long.MAX_VALUE
            )
            if (refreshedMs >= TrackTransitionEngine.MIN_EFFECTIVE_CROSSFADE_MS) {
                beginEqualPowerCrossfade(
                    container = container,
                    generation = gen,
                    effectiveDurationMs = refreshedMs,
                    isManualTrigger = true
                )
            } else {
                crossfadeController.markPrepareFailed(gen)
                releaseStandbyPlayerOnly()
                if (!isPreview) performInstantNextFallback()
            }
            return
        }

        val waitLimitMs = if (isRemoteNext) 5_000L else 3_500L
        pendingManualCrossfadeJob?.cancel()
        pendingManualCrossfadeJob = serviceScope.launch {
            var waitedMs = 0L
            while (isActive && crossfadeController.session?.generation == gen && waitedMs < waitLimitMs) {
                val deck = standbyPlayer
                if (deck == null || !crossfadeController.isPreparedFor(nextItem.mediaId, nextIndex)) {
                    if (!isPreview) performInstantNextFallback()
                    return@launch
                }
                if (deck.playbackState == Player.STATE_READY) {
                    val decodedDuration = deck.duration.takeIf { it > 0L } ?: nextDurationMs
                    crossfadeController.markPrepared(gen, decodedDuration)
                    val latestCurrentDuration = exoPlayer.duration.takeIf { it > 0L } ?: currentDurationMs
                    val latestRemaining = if (latestCurrentDuration > 0L) {
                        (latestCurrentDuration - exoPlayer.currentPosition.coerceAtLeast(0L)).coerceAtLeast(0L)
                    } else {
                        remainingMs
                    }
                    val refreshedMs = TrackTransitionEngine.computeEffectiveManualCrossfadeMs(
                        enabled = isPreview || currentSettings.smoothTransitionsEnabled,
                        requestedSeconds = requestedSeconds,
                        currentDurationMs = latestCurrentDuration,
                        nextDurationMs = decodedDuration,
                        remainingMs = latestRemaining,
                        maxCapMs = if (isPreview) TrackTransitionEngine.PREVIEW_MAX_CROSSFADE_MS else Long.MAX_VALUE
                    )
                    if (exoPlayer.isPlaying && !isPromotingDeck && refreshedMs >= TrackTransitionEngine.MIN_EFFECTIVE_CROSSFADE_MS) {
                        beginEqualPowerCrossfade(
                            container = container,
                            generation = gen,
                            effectiveDurationMs = refreshedMs,
                            isManualTrigger = true
                        )
                    } else {
                        crossfadeController.cancel(clearFailure = false)
                        releaseStandbyPlayerOnly()
                        if (!isPreview) performInstantNextFallback()
                    }
                    return@launch
                }
                delay(40L)
                waitedMs += 40L
            }
            if (crossfadeController.session?.generation == gen) {
                crossfadeController.markPrepareFailed(gen)
                releaseStandbyPlayerOnly()
                if (!isPreview) performInstantNextFallback()
            }
        }
    }

    private fun performInstantNextFallback() {
        if (!::exoPlayer.isInitialized) return
        if (crossfadeController.hasLiveTransitionOrStandby || standbyPlayer != null) {
            cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
        }
        if (exoPlayer.hasNextMediaItem()) {
            exoPlayer.seekToNextMediaItem()
        } else if (exoPlayer.mediaItemCount > 0) {
            exoPlayer.seekToDefaultPosition(0)
        }
        if (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.playbackState == Player.STATE_ENDED) {
            exoPlayer.prepare()
        }
        exoPlayer.play()
    }

    private fun isOutgoingEffectivelyEnded(): Boolean {
        if (!::exoPlayer.isInitialized) return false
        if (outgoingEndedByEndOfMediaItem) return true
        if (exoPlayer.playbackState == Player.STATE_ENDED) return true
        val durationMs = exoPlayer.duration
        if (!exoPlayer.playWhenReady && durationMs > 0L) {
            val remainingMs = (durationMs - exoPlayer.currentPosition.coerceAtLeast(0L)).coerceAtLeast(0L)
            if (remainingMs <= 180L) return true
        }
        return false
    }

    private fun createPrimaryPlayerListener(container: AppContainer): Player.Listener {
        return object : Player.Listener {
            private var lastOutgoingPositionMs: Long = 0L

            private fun isStaleDeck(): Boolean {
                // activePlayerListener is always attached only to the current primary exoPlayer,
                // and detached before release; isPromotingDeck blocks mid-swap re-entrancy.
                return isPromotingDeck || !::exoPlayer.isInitialized
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (!isStaleDeck() && audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId > 0) {
                    container.equalizerManager.attachToSession(audioSessionId)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isStaleDeck()) return
                if (!isPlaying) {
                    if (crossfadeController.isActiveOverlap) {
                        val activeSession = crossfadeController.session
                        if (activeSession != null && standbyPlayer != null && isOutgoingEffectivelyEnded()) {
                            // CRITICAL FIX: Outgoing reached EOF while pauseAtEndOfMediaItems = true.
                            // Promote the already-playing incoming deck immediately instead of pausing it!
                            promoteStandbyToPrimary(container, activeSession)
                            return
                        }
                        if (exoPlayer.playWhenReady && exoPlayer.playbackState == Player.STATE_BUFFERING) {
                            // Outgoing is briefly buffering — do NOT pause the incoming track!
                            return
                        }
                        pauseActiveCrossfade()
                    }
                    persistCurrentPosition(container)
                    stopWidgetTicker()
                    stopFadeMonitor()
                } else {
                    outgoingEndedByEndOfMediaItem = false
                    streamRetryAttempts = 0
                    pendingNetworkReconnect = false
                    streamRetryJob?.cancel()
                    startWidgetTicker(container)
                    resumeActiveCrossfade(container)
                    startTransitionMonitor(container)
                    startFadeMonitor(container)
                    container.audioOutputManager.onPlaybackRouteCheck()
                }
                val currentSnapshot = exoPlayer.currentMediaItem?.let { item ->
                    buildTrackedSnapshot(container, item)
                }
                container.listeningTracker.onIsPlayingChanged(
                    isPlaying = isPlaying,
                    currentTrack = currentSnapshot,
                    currentPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                )
                publishWidgetSnapshotFromService(container, forceFullUpdate = true)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (isStaleDeck()) return
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && !playWhenReady) {
                    outgoingEndedByEndOfMediaItem = true
                    val activeSession = crossfadeController.session
                    if (crossfadeController.isActiveOverlap && activeSession != null && standbyPlayer != null) {
                        // CRITICAL FIX: pauseAtEndOfMediaItems fires PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
                        // while playbackState stays STATE_READY. Promote incoming seamlessly so audio never stops!
                        promoteStandbyToPrimary(container, activeSession)
                        return
                    }
                }
                if (!playWhenReady) {
                    if (crossfadeController.isActiveOverlap && isOutgoingEffectivelyEnded()) {
                        val activeSession = crossfadeController.session
                        if (activeSession != null && standbyPlayer != null) {
                            promoteStandbyToPrimary(container, activeSession)
                            return
                        }
                    }
                    pendingNetworkReconnect = false
                    streamRetryJob?.cancel()
                    pauseActiveCrossfade()
                } else if (crossfadeController.isActiveOverlap) {
                    resumeActiveCrossfade(container)
                }
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (isStaleDeck()) return
                if (crossfadeController.hasLiveTransitionOrStandby) {
                    val queueIds = (0 until exoPlayer.mediaItemCount).map {
                        exoPlayer.getMediaItemAt(it).mediaId
                    }
                    val preferredNext = exoPlayer.nextMediaItemIndex.takeIf {
                        it != C.INDEX_UNSET && it in queueIds.indices
                    }
                    when (crossfadeController.onQueueChanged(queueIds, preferredNext)) {
                        CrossfadeQueueAction.None,
                        is CrossfadeQueueAction.UpdateIncomingIndex,
                        CrossfadeQueueAction.IncomingRemovedDuringActiveFade -> {
                            // UpdateIncomingIndex is already applied inside CrossfadeController.
                            // IncomingRemovedDuringActiveFade lets the live blend finish cleanly
                            // while promoteStandbyToPrimary preserves remaining queued tracks.
                        }
                        CrossfadeQueueAction.CancelStandby -> {
                            cancelCrossfadeAndReleaseStandby(
                                restorePrimaryVolume = false,
                                clearFailure = true
                            )
                        }
                    }
                }
                if (exoPlayer.isPlaying && container.premiumFeatureManager.effectiveSmartCrossfadeEnabled(currentSettings)) {
                    startTransitionMonitor(container)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (isStaleDeck()) return
                outgoingEndedByEndOfMediaItem = false
                if (crossfadeController.isActiveOverlap) {
                    val activeSession = crossfadeController.session
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                        activeSession != null &&
                        standbyPlayer != null
                    ) {
                        // Outgoing auto-advanced despite pauseAtEndOfMediaItems lock (e.g., looper race).
                        // Promote the already-playing incoming standby deck at its live position so
                        // playback NEVER jumps back to 0:00.
                        promoteStandbyToPrimary(container, activeSession)
                        return
                    }
                    cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
                } else if (crossfadeController.hasLiveTransitionOrStandby || standbyPlayer != null) {
                    cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
                } else {
                    crossfadeController.clearFailure()
                }
                streamRetryAttempts = 0
                pendingNetworkReconnect = false
                streamRetryJob?.cancel()
                val songId = mediaItem?.mediaId?.toLongOrNull()
                if (songId != null && songId > 0L) {
                    recordRecentSessionSong(songId)
                }
                val nextWakeMode = effectiveWakeMode(mediaItem)
                if (lastAppliedWakeMode != nextWakeMode) {
                    exoPlayer.setWakeMode(nextWakeMode)
                    lastAppliedWakeMode = nextWakeMode
                }
                val newSnapshot = mediaItem?.let { buildTrackedSnapshot(container, it) }
                val autoOrRepeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                container.listeningTracker.onTrackChanged(
                    newTrack = newSnapshot,
                    isCurrentlyPlaying = exoPlayer.isPlaying,
                    wasAutoOrRepeatTransition = autoOrRepeat,
                    outgoingPositionMs = lastOutgoingPositionMs
                )
                lastOutgoingPositionMs = 0L
                fadePreviewController.cancel()
                allowFadeInForCurrentTrack = true
                applyCurrentFadeGain(container)
                if (exoPlayer.isPlaying) {
                    startFadeMonitor(container)
                    startTransitionMonitor(container)
                }
                publishWidgetSnapshotFromService(container, forceFullUpdate = true)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (isStaleDeck()) return
                when (playbackState) {
                    Player.STATE_READY -> {
                        if (exoPlayer.isPlaying) {
                            startTransitionMonitor(container)
                        }
                    }
                    Player.STATE_ENDED -> {
                        outgoingEndedByEndOfMediaItem = true
                        val activeSession = crossfadeController.session
                        if (crossfadeController.isActiveOverlap && activeSession != null && standbyPlayer != null) {
                            // Outgoing ended before fade reached 100% (e.g., Smart Silence trimmed tail
                            // or VBR duration mismatch). Promote incoming immediately at its live position.
                            promoteStandbyToPrimary(container, activeSession)
                            return
                        }
                        cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
                        container.listeningTracker.onPlaybackEnded(
                            durationMs = exoPlayer.duration.takeIf { it > 0L } ?: 0L
                        )
                    }
                }
                publishWidgetSnapshotFromService(container, forceFullUpdate = false)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (isStaleDeck()) return
                val currentItem = exoPlayer.currentMediaItem
                val currentUri = currentItem?.localConfiguration?.uri?.toString().orEmpty()
                val remote = isRemoteStream(currentItem)
                Log.e(
                    "NovaMusicService",
                    "ExoPlayer background playback error code=${error.errorCodeName}(${error.errorCode}) remote=$remote uri=$currentUri msg=${error.message}",
                    error
                )
                // If outgoing track fails during an active overlap, promote the healthy incoming deck!
                val activeSession = crossfadeController.session
                if (crossfadeController.isActiveOverlap && activeSession != null && standbyPlayer != null) {
                    promoteStandbyToPrimary(container, activeSession)
                    return
                }
                if (remote && exoPlayer.playWhenReady && StreamingRetryPolicy.isRecoverableIoError(error.errorCode)) {
                    val resumePos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    pendingReconnectPositionMs = resumePos
                    if (streamRetryAttempts < StreamingRetryPolicy.MAX_AUTO_RETRIES) {
                        streamRetryAttempts++
                        val delayMs = StreamingRetryPolicy.retryDelayMs(streamRetryAttempts)
                        pendingNetworkReconnect = true
                        streamRetryJob?.cancel()
                        streamRetryJob = serviceScope.launch {
                            delay(delayMs)
                            if (::exoPlayer.isInitialized && exoPlayer.playWhenReady && isRemoteStream(exoPlayer.currentMediaItem)) {
                                if (!isValidatedNetworkAvailable()) {
                                    Log.i("NovaMusicService", "Network offline; awaiting NetworkCallback to resume stream.")
                                    return@launch
                                }
                                Log.i("NovaMusicService", "Retrying interrupted stream (attempt $streamRetryAttempts/${StreamingRetryPolicy.MAX_AUTO_RETRIES}) at ${pendingReconnectPositionMs}ms")
                                exoPlayer.seekTo(pendingReconnectPositionMs)
                                exoPlayer.prepare()
                                exoPlayer.play()
                            }
                        }
                        return
                    } else {
                        pendingNetworkReconnect = true
                    }
                }
                publishWidgetSnapshotFromService(container, forceIsPlaying = false, forceFullUpdate = true)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (isStaleDeck()) return
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    outgoingEndedByEndOfMediaItem = false
                    postPromoteRampJob?.cancel()
                    postPromoteRampJob = null
                    // Any user seek, Next, Previous, or queue jump cleanly cancels active crossfade.
                    if (crossfadeController.hasLiveTransitionOrStandby || standbyPlayer != null) {
                        cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
                    }
                } else if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    val activeSession = crossfadeController.session
                    if (crossfadeController.isActiveOverlap && activeSession != null && standbyPlayer != null) {
                        promoteStandbyToPrimary(container, activeSession)
                        return
                    }
                }
                if (oldPosition.mediaItemIndex != newPosition.mediaItemIndex) {
                    lastOutgoingPositionMs = oldPosition.positionMs.coerceAtLeast(0L)
                    fadePreviewController.cancel()
                    allowFadeInForCurrentTrack = true
                    applyCurrentFadeGain(container)
                } else if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    fadePreviewController.cancel()
                    allowFadeInForCurrentTrack = newPosition.positionMs <= 120L
                    applyCurrentFadeGain(container)
                    container.listeningTracker.onSeekDiscontinuity(
                        newPositionMs = newPosition.positionMs.coerceAtLeast(0L)
                    )
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (isStaleDeck()) return
                if (!isApplyingModeTransition) {
                    // Only cancel standby prep (not an already-playing overlap, whose queue snapshot
                    // updates cleanly when promoted).
                    if (!crossfadeController.isActiveOverlap) {
                        cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
                    }
                    val derived = deriveExternalPlaybackMode(
                        shuffleEnabled = shuffleModeEnabled,
                        repeatMode = exoPlayer.repeatMode
                    )
                    if (derived != currentPlaybackMode) {
                        hasUserChangedMode = true
                        currentPlaybackMode = derived
                        if (derived != PlaybackMode.SMART_SHUFFLE) {
                            smartOriginalQueueIds = emptyList()
                        }
                        publishPlaybackModeToSession(derived)
                        persistModeOnly(container)
                    }
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                if (isStaleDeck()) return
                if (!isApplyingModeTransition) {
                    if (!crossfadeController.isActiveOverlap) {
                        cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = true)
                    }
                    val derived = deriveExternalPlaybackMode(
                        shuffleEnabled = exoPlayer.shuffleModeEnabled,
                        repeatMode = repeatMode
                    )
                    if (derived != currentPlaybackMode) {
                        hasUserChangedMode = true
                        currentPlaybackMode = derived
                        if (derived != PlaybackMode.SMART_SHUFFLE) {
                            smartOriginalQueueIds = emptyList()
                        }
                        publishPlaybackModeToSession(derived)
                        persistModeOnly(container)
                    }
                }
            }
        }
    }

    private fun beginEqualPowerCrossfade(
        container: AppContainer,
        generation: Long,
        effectiveDurationMs: Long,
        isManualTrigger: Boolean = false
    ) {
        val incoming = standbyPlayer ?: return
        val startedSession = crossfadeController.startCrossfade(
            generation = generation,
            effectiveDurationMs = effectiveDurationMs,
            isManualTrigger = isManualTrigger,
            nowRealtimeMs = SystemClock.elapsedRealtime()
        ) ?: return

        // Smart Crossfade takes exclusive ownership over volume (never fights Track Fade or Preview).
        outgoingEndedByEndOfMediaItem = false
        fadePreviewController.cancel()
        stopFadeMonitor()
        postPromoteRampJob?.cancel()
        postPromoteRampJob = null
        crossfadeAnimJob?.cancel()
        pendingManualCrossfadeJob?.cancel()
        pendingManualCrossfadeJob = null

        // Lock pauseAtEndOfMediaItems while overlapping so outgoing EOF can never silently
        // auto-advance and restart the incoming track from 0:00.
        lockPauseAtEndOfMediaItems()

        val initialGains = TrackTransitionEngine.computeEqualPowerGains(0f, masterVolume())
        exoPlayer.volume = initialGains.outgoing
        incoming.volume = initialGains.incoming

        // Guarantee incoming starts playing from position 0 EXACTLY ONCE per transition generation.
        if (crossfadeController.consumeIncomingStart(startedSession.generation)) {
            incoming.playWhenReady = true
            incoming.play()
        }

        runCrossfadeLoop(container, startedSession.generation)
    }

    private fun runCrossfadeLoop(
        container: AppContainer,
        generation: Long
    ) {
        crossfadeAnimJob?.cancel()
        crossfadeAnimJob = serviceScope.launch {
            while (isActive && crossfadeController.session?.generation == generation && crossfadeController.isActiveOverlap) {
                val incoming = standbyPlayer
                if (incoming == null) {
                    cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = false)
                    return@launch
                }
                val outgoingEnded = isOutgoingEffectivelyEnded()
                val outgoingPlayingOrBuffering = exoPlayer.isPlaying ||
                    (exoPlayer.playWhenReady && exoPlayer.playbackState == Player.STATE_BUFFERING)
                val tickResult = crossfadeController.tick(
                    generation = generation,
                    nowRealtimeMs = SystemClock.elapsedRealtime(),
                    outgoingIsPlaying = outgoingPlayingOrBuffering,
                    incomingIsBuffering = incoming.playbackState == Player.STATE_BUFFERING,
                    outgoingEnded = outgoingEnded,
                    masterVolume = masterVolume()
                ) ?: return@launch

                // Safety net: if an online incoming stream stalls in BUFFERING too long,
                // cancel gracefully and restore primary audio so playback never hangs in silence.
                if (tickResult.isWaitingForBuffer && tickResult.bufferStallElapsedMs >= incomingBufferStallTimeoutMs) {
                    Log.w(
                        "NovaMusicService",
                        "Incoming crossfade stream stalled for ${tickResult.bufferStallElapsedMs}ms; falling back safely."
                    )
                    crossfadeController.markPrepareFailed(generation)
                    cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = false)
                    if (::exoPlayer.isInitialized && !exoPlayer.isPlaying && exoPlayer.playbackState != Player.STATE_ENDED) {
                        exoPlayer.play()
                    }
                    return@launch
                }

                exoPlayer.volume = tickResult.gains.outgoing
                incoming.volume = tickResult.gains.incoming

                if (tickResult.shouldComplete) {
                    val activeSession = crossfadeController.session ?: return@launch
                    promoteStandbyToPrimary(container, activeSession)
                    return@launch
                }
                delay(TrackTransitionEngine.TICK_INTERVAL_MS)
            }
        }
    }

    private fun pauseActiveCrossfade() {
        if (!crossfadeController.isActiveOverlap) return
        if (isOutgoingEffectivelyEnded()) return
        crossfadeController.pause(SystemClock.elapsedRealtime())
        standbyPlayer?.pause()
    }

    private fun resumeActiveCrossfade(container: AppContainer) {
        if (crossfadeController.session == null) return
        if (crossfadeController.state != CrossfadeState.PAUSED) return
        val incoming = standbyPlayer ?: run {
            cancelCrossfadeAndReleaseStandby(restorePrimaryVolume = true, clearFailure = false)
            return
        }
        val resumed = crossfadeController.resume(SystemClock.elapsedRealtime()) ?: return
        // Never restart incoming from 0 on resume — play() continues from its paused position.
        incoming.playWhenReady = true
        incoming.play()
        if (crossfadeAnimJob?.isActive != true) {
            runCrossfadeLoop(container, resumed.generation)
        }
    }

    private fun cancelCrossfadeAndReleaseStandby(
        restorePrimaryVolume: Boolean,
        clearFailure: Boolean = false
    ) {
        outgoingEndedByEndOfMediaItem = false
        crossfadeController.cancel(clearFailure = clearFailure)
        pendingManualCrossfadeJob?.cancel()
        pendingManualCrossfadeJob = null
        crossfadeAnimJob?.cancel()
        crossfadeAnimJob = null
        postPromoteRampJob?.cancel()
        postPromoteRampJob = null
        releaseStandbyPlayerOnly()
        restorePauseAtEndOfMediaItems()
        if (restorePrimaryVolume && ::exoPlayer.isInitialized) {
            exoPlayer.volume = masterVolume()
        }
    }

    private fun releaseStandbyPlayerOnly() {
        val deck = standbyPlayer
        val listener = standbyListener
        val fxProc = standbyEffectsProcessor
        standbyPlayer = null
        standbySilenceProcessor = null
        standbyEffectsProcessor = null
        standbyListener = null
        if (fxProc != null) {
            (application as? NovaMusicApplication)?.container?.audioEffectsManager?.unregisterProcessor(fxProc)
        }
        if (deck != null) {
            if (listener != null) {
                runCatching { deck.removeListener(listener) }
            }
            runCatching {
                deck.volume = 0f
                deck.stop()
                deck.release()
            }
        }
    }

    /**
     * Atomically promotes the active incoming Media3 [ExoPlayer] deck into the [MediaSession]
     * while transferring the remaining queue around index 0 without interrupting or restarting
     * playback.
     */
    private fun promoteStandbyToPrimary(
        container: AppContainer,
        sessionSnapshot: CrossfadeSession
    ) {
        val claimed = crossfadeController.beginComplete(sessionSnapshot.generation) ?: return
        val incoming = standbyPlayer ?: run {
            crossfadeController.finishComplete(claimed.generation)
            restorePauseAtEndOfMediaItems()
            return
        }
        val incomingProcessor = standbySilenceProcessor ?: run {
            crossfadeController.finishComplete(claimed.generation)
            restorePauseAtEndOfMediaItems()
            return
        }
        val incomingEffectsProcessor = standbyEffectsProcessor ?: run {
            crossfadeController.finishComplete(claimed.generation)
            restorePauseAtEndOfMediaItems()
            return
        }
        val incomingListenerToRemove = standbyListener
        val oldPlayer = exoPlayer
        val oldEffectsProcessor = primaryEffectsProcessor

        isPromotingDeck = true
        try {
            val wasEndedAtEndOfMediaItem = outgoingEndedByEndOfMediaItem
            outgoingEndedByEndOfMediaItem = false
            val shouldKeepPlaying = claimed.pauseReason != CrossfadeSession.PauseReason.USER_PAUSED ||
                wasEndedAtEndOfMediaItem ||
                incoming.playWhenReady ||
                oldPlayer.playWhenReady
            val promotedProgress = claimed.lastProgress
            val currentIncomingVol = incoming.volume.coerceIn(0f, masterVolume())
            val outgoingPositionMs = oldPlayer.currentPosition.coerceAtLeast(0L)
            val oldCurrentIndex = oldPlayer.currentMediaItemIndex
            val prevShuffle = oldPlayer.shuffleModeEnabled
            val prevRepeat = oldPlayer.repeatMode
            val prevAudioSession = oldPlayer.audioSessionId
            val itemCount = oldPlayer.mediaItemCount
            val queueSnapshot = (0 until itemCount).map { oldPlayer.getMediaItemAt(it) }
            val resolvedTargetIndex = claimed.incomingQueueIndex.takeIf {
                it in queueSnapshot.indices && queueSnapshot[it].mediaId == claimed.incomingMediaId
            } ?: queueSnapshot.indexOfFirst { it.mediaId == claimed.incomingMediaId }

            val beforeItems: List<MediaItem>
            val afterItems: List<MediaItem>
            if (resolvedTargetIndex >= 0) {
                beforeItems = if (resolvedTargetIndex > 0) queueSnapshot.take(resolvedTargetIndex) else emptyList()
                afterItems = if (resolvedTargetIndex + 1 < queueSnapshot.size) {
                    queueSnapshot.drop(resolvedTargetIndex + 1)
                } else {
                    emptyList()
                }
            } else {
                // Incoming was removed from queue mid-fade; keep remaining queued tracks intact
                // so the queue is never collapsed to a single track.
                beforeItems = emptyList()
                afterItems = queueSnapshot.filterIndexed { idx, _ -> idx != oldCurrentIndex }
            }

            // Clear standby pointers and coroutine jobs before swapping session ownership.
            crossfadeAnimJob?.cancel()
            crossfadeAnimJob = null
            pendingManualCrossfadeJob?.cancel()
            pendingManualCrossfadeJob = null
            postPromoteRampJob?.cancel()
            postPromoteRampJob = null
            standbyPlayer = null
            standbySilenceProcessor = null
            standbyEffectsProcessor = null
            standbyListener = null

            if (incomingListenerToRemove != null) {
                runCatching { incoming.removeListener(incomingListenerToRemove) }
            }
            runCatching { oldPlayer.removeListener(activePlayerListener) }

            // Release outgoing audio focus and silence outgoing deck BEFORE incoming requests
            // audio focus to avoid dual-focus glitches across OEM audio stacks.
            runCatching {
                oldPlayer.volume = 0f
                oldPlayer.pause()
                oldPlayer.setAudioAttributes(sharedAudioAttributes, false)
            }

            // Configure promoted deck to assume full primary ownership without touching its
            // playback position (NEVER call seekTo(0) or prepare() here).
            val gaplessAllowed = container.premiumFeatureManager.effectiveGaplessEnabled(currentSettings)
            val targetPauseAtEnd = savedPauseAtEndOfMediaItems ?: !gaplessAllowed
            savedPauseAtEndOfMediaItems = null
            val handleFocus = currentSettings.audioFocusBehavior != AudioFocusBehavior.IGNORE_TRANSIENT
            val targetWakeMode = effectiveWakeMode(incoming.currentMediaItem)
            incoming.setAudioAttributes(sharedAudioAttributes, handleFocus)
            incoming.setWakeMode(targetWakeMode)
            lastAppliedHandleFocus = handleFocus
            lastAppliedWakeMode = targetWakeMode
            incoming.pauseAtEndOfMediaItems = targetPauseAtEnd

            val targetVol = masterVolume()
            val needsSmoothRamp = shouldKeepPlaying && promotedProgress < 0.94f && currentIncomingVol < targetVol - 0.04f
            incoming.volume = if (needsSmoothRamp) currentIncomingVol else targetVol

            incoming.setPreferredAudioDevice(container.audioOutputManager.preferredAudioDeviceInfo.value)

            isApplyingModeTransition = true
            try {
                incoming.shuffleModeEnabled = prevShuffle
                incoming.repeatMode = prevRepeat
            } finally {
                isApplyingModeTransition = false
            }

            // Restore the queue around the live playing item at index 0 with zero audio glitch.
            if (incoming.mediaItemCount >= 1) {
                runCatching {
                    if (beforeItems.isNotEmpty()) {
                        incoming.addMediaItems(0, beforeItems)
                    }
                    if (afterItems.isNotEmpty()) {
                        incoming.addMediaItems(beforeItems.size + 1, afterItems)
                    }
                }
            }

            // Ensure incoming deck continues playing seamlessly after focus transfer — NEVER paused!
            if (shouldKeepPlaying) {
                incoming.playWhenReady = true
                incoming.play()
            }

            incoming.addListener(activePlayerListener)
            exoPlayer = incoming
            primarySilenceProcessor = incomingProcessor
            primaryEffectsProcessor = incomingEffectsProcessor
            container.audioEffectsManager.markPrimaryProcessor(incomingEffectsProcessor)
            container.audioEffectsManager.unregisterProcessor(oldEffectsProcessor)

            // Keep Slowed+Reverb PlaybackParameters matched on the promoted deck.
            applyPlaybackParametersToPlayer(incoming, container)

            // Atomic MediaSession swap keeps notifications, lock screen, widgets & UI connected,
            // wrapped so Bluetooth/notification Next & Previous stay routed centrally.
            mediaSession?.setPlayer(wrapPlayerForMediaSession(incoming, container))

            // Release old outgoing deck safely now that session ownership has transferred.
            runCatching {
                oldPlayer.stop()
                oldPlayer.release()
            }

            // Attach EQ to the promoted deck's independent audio session ID.
            val newSessionId = incoming.audioSessionId
            if (newSessionId != C.AUDIO_SESSION_ID_UNSET && newSessionId > 0 && newSessionId != prevAudioSession) {
                container.equalizerManager.attachToSession(newSessionId)
            }

            // Smooth quick ramp if outgoing ended before crossfade reached 100%, avoiding a sudden volume jump.
            if (needsSmoothRamp) {
                startPostPromoteVolumeRamp(incoming, currentIncomingVol, targetVol)
            }

            // Incoming track already faded in via Smart Crossfade — prevent double Fade In dip.
            allowFadeInForCurrentTrack = false
            val newItem = incoming.currentMediaItem
            val songId = newItem?.mediaId?.toLongOrNull()
            if (songId != null && songId > 0L) {
                recordRecentSessionSong(songId)
            }
            val newSnapshot = newItem?.let { buildTrackedSnapshot(container, it) }
            container.listeningTracker.onTrackChanged(
                newTrack = newSnapshot,
                isCurrentlyPlaying = incoming.isPlaying || shouldKeepPlaying,
                wasAutoOrRepeatTransition = !claimed.isManualTrigger,
                outgoingPositionMs = outgoingPositionMs
            )
            publishWidgetSnapshotFromService(container, forceFullUpdate = true)
            persistCurrentPosition(container)
        } finally {
            crossfadeController.finishComplete(claimed.generation)
            isPromotingDeck = false
        }
        startTransitionMonitor(container)
        // Restart per-track Fade Out monitor for the promoted track (Fade In stays suppressed).
        if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
            startFadeMonitor(container)
        }
    }

    private fun startPostPromoteVolumeRamp(
        player: ExoPlayer,
        startVolume: Float,
        targetVolume: Float,
        durationMs: Long = 160L
    ) {
        postPromoteRampJob?.cancel()
        postPromoteRampJob = serviceScope.launch {
            val startAt = SystemClock.elapsedRealtime()
            while (isActive && ::exoPlayer.isInitialized && exoPlayer === player && !crossfadeController.isActiveOverlap) {
                val elapsed = (SystemClock.elapsedRealtime() - startAt).coerceAtLeast(0L)
                val t = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                val eased = t * t * (3f - 2f * t)
                player.volume = (startVolume + (targetVolume - startVolume) * eased).coerceIn(0f, 1f)
                if (t >= 1f) break
                delay(16L)
            }
        }
    }

    private fun applyPlaybackMode(
        container: AppContainer,
        targetMode: PlaybackMode,
        restoreOnly: Boolean,
        overrideOriginalQueueIds: List<Long>? = null
    ) {
        if (!::exoPlayer.isInitialized) return
        val previousMode = currentPlaybackMode
        modeTransitionJob?.cancel()

        if (overrideOriginalQueueIds != null) {
            smartOriginalQueueIds = overrideOriginalQueueIds
        }

        val effectiveTargetMode = container.premiumFeatureManager.effectivePlaybackMode(targetMode)
        if (restoreOnly) {
            currentPlaybackMode = effectiveTargetMode
            applyExoPlayerFlags(effectiveTargetMode)
            if (effectiveTargetMode != PlaybackMode.SMART_SHUFFLE) {
                smartOriginalQueueIds = emptyList()
            }
            publishPlaybackModeToSession(effectiveTargetMode)
            persistModeOnly(container)
            return
        }

        if (effectiveTargetMode == PlaybackMode.SMART_SHUFFLE) {
            // Update session indicator immediately so taps feel instantaneous.
            currentPlaybackMode = PlaybackMode.SMART_SHUFFLE
            applyExoPlayerFlags(PlaybackMode.SMART_SHUFFLE)
            publishPlaybackModeToSession(PlaybackMode.SMART_SHUFFLE)

            modeTransitionJob = serviceScope.launch {
                val (historyMap, favoriteIds) = withContext(Dispatchers.IO) {
                    val h = runCatching { container.musicRepository.getPlaybackHistoryMap() }.getOrDefault(emptyMap())
                    val f = runCatching { container.musicRepository.getFavoriteSongIdSet() }.getOrDefault(emptySet())
                    h to f
                }

                val itemCount = exoPlayer.mediaItemCount
                if (itemCount > 1) {
                    val itemsSnapshot = (0 until itemCount).map { exoPlayer.getMediaItemAt(it) }
                    val songsSnapshot = itemsSnapshot.map { resolveSongForMediaItem(container, it) }
                    val currentIdx = exoPlayer.currentMediaItemIndex.coerceIn(0, itemsSnapshot.lastIndex)

                    if (smartOriginalQueueIds.isEmpty()) {
                        smartOriginalQueueIds = songsSnapshot.map { it.id }
                    }

                    val orderedIndices = SmartShuffleEngine.buildSmartOrderIndices(
                        currentIndex = currentIdx,
                        queue = songsSnapshot,
                        historyMap = historyMap,
                        favoriteIds = favoriteIds,
                        recentSessionSongIds = recentSessionSongIds.toList()
                    )

                    if (orderedIndices.size == itemsSnapshot.size) {
                        reorderAroundAnchorZero(
                            currentIdx = currentIdx,
                            orderedIndices = orderedIndices,
                            itemsSnapshot = itemsSnapshot
                        )
                    }
                } else if (itemCount == 1 && smartOriginalQueueIds.isEmpty()) {
                    exoPlayer.getMediaItemAt(0).mediaId.toLongOrNull()?.let { singleId ->
                        smartOriginalQueueIds = listOf(singleId)
                    }
                }

                persistCurrentPosition(container)
            }
            return
        }

        // Transitioning out of SMART_SHUFFLE (e.g., SMART_SHUFFLE -> NORMAL) or between standard modes.
        if (previousMode == PlaybackMode.SMART_SHUFFLE && smartOriginalQueueIds.isNotEmpty() && exoPlayer.mediaItemCount > 1) {
            val itemCount = exoPlayer.mediaItemCount
            val itemsSnapshot = (0 until itemCount).map { exoPlayer.getMediaItemAt(it) }
            val currentIds = itemsSnapshot.map { it.mediaId.toLongOrNull() ?: -1L }
            val currentIdx = exoPlayer.currentMediaItemIndex.coerceIn(0, itemsSnapshot.lastIndex)
            val (restoredIndices, newAnchorPos) = SmartShuffleEngine.restoreSequentialOrderIndices(
                currentIndex = currentIdx,
                currentQueueIds = currentIds,
                originalOrderIds = smartOriginalQueueIds
            )
            if (restoredIndices.size == itemsSnapshot.size) {
                restoreOrderKeepingAnchorUninterrupted(
                    currentIdx = currentIdx,
                    restoredIndices = restoredIndices,
                    newAnchorPos = newAnchorPos,
                    itemsSnapshot = itemsSnapshot
                )
            }
        }

        smartOriginalQueueIds = emptyList()
        currentPlaybackMode = targetMode
        applyExoPlayerFlags(targetMode)
        publishPlaybackModeToSession(targetMode)
        persistCurrentPosition(container)
    }

    /**
     * Reorders [exoPlayer] to match [orderedIndices] (whose element 0 is [currentIdx]) without
     * reloading or interrupting the currently playing MediaItem.
     */
    private fun reorderAroundAnchorZero(
        currentIdx: Int,
        orderedIndices: List<Int>,
        itemsSnapshot: List<MediaItem>
    ) {
        if (currentIdx > 0) {
            exoPlayer.moveMediaItem(currentIdx, 0)
        }
        val currentCount = exoPlayer.mediaItemCount
        if (currentCount > 1) {
            exoPlayer.removeMediaItems(1, currentCount)
        }
        val upcoming = orderedIndices.drop(1).map { itemsSnapshot[it] }
        if (upcoming.isNotEmpty()) {
            exoPlayer.addMediaItems(1, upcoming)
        }
    }

    /**
     * Restores sequential order around the currently playing item at [currentIdx] so the live
     * track continues playing smoothly at [newAnchorPos] with zero audio glitch or restart.
     */
    private fun restoreOrderKeepingAnchorUninterrupted(
        currentIdx: Int,
        restoredIndices: List<Int>,
        newAnchorPos: Int,
        itemsSnapshot: List<MediaItem>
    ) {
        val count = exoPlayer.mediaItemCount
        if (currentIdx + 1 < count) {
            exoPlayer.removeMediaItems(currentIdx + 1, count)
        }
        if (currentIdx > 0) {
            exoPlayer.removeMediaItems(0, currentIdx)
        }
        // Only the anchor item remains at index 0.
        val beforeItems = restoredIndices.take(newAnchorPos).map { itemsSnapshot[it] }
        if (beforeItems.isNotEmpty()) {
            exoPlayer.addMediaItems(0, beforeItems)
        }
        val afterItems = restoredIndices.drop(newAnchorPos + 1).map { itemsSnapshot[it] }
        if (afterItems.isNotEmpty()) {
            exoPlayer.addMediaItems(beforeItems.size + 1, afterItems)
        }
    }

    private fun applyExoPlayerFlags(mode: PlaybackMode) {
        isApplyingModeTransition = true
        try {
            when (mode) {
                PlaybackMode.NORMAL -> {
                    exoPlayer.shuffleModeEnabled = false
                    exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                }

                PlaybackMode.SHUFFLE -> {
                    exoPlayer.shuffleModeEnabled = true
                    exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                }

                PlaybackMode.REPEAT_ALL -> {
                    exoPlayer.shuffleModeEnabled = false
                    exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
                }

                PlaybackMode.REPEAT_ONE -> {
                    exoPlayer.shuffleModeEnabled = false
                    exoPlayer.repeatMode = Player.REPEAT_MODE_ONE
                }

                PlaybackMode.SMART_SHUFFLE -> {
                    exoPlayer.shuffleModeEnabled = false
                    exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                }
            }
        } finally {
            isApplyingModeTransition = false
        }
    }

    private fun publishPlaybackModeToSession(mode: PlaybackMode) {
        val session = mediaSession ?: return
        session.setSessionExtras(
            bundleOf(PlaybackSessionContract.EXTRA_PLAYBACK_MODE to mode.name)
        )
        session.setCustomLayout(ImmutableList.of(buildPlaybackModeCommandButton(mode)))
    }

    private fun buildPlaybackModeCommandButton(mode: PlaybackMode): CommandButton {
        val (iconRes, label) = when (mode) {
            PlaybackMode.NORMAL -> R.drawable.ic_mode_normal to "Normal"
            PlaybackMode.SHUFFLE -> R.drawable.ic_mode_shuffle to "Shuffle"
            PlaybackMode.REPEAT_ALL -> R.drawable.ic_mode_repeat_all to "Repeat All"
            PlaybackMode.REPEAT_ONE -> R.drawable.ic_mode_repeat_one to "Repeat One"
            PlaybackMode.SMART_SHUFFLE -> R.drawable.ic_mode_smart_shuffle to "Smart Shuffle"
        }
        return CommandButton.Builder()
            .setSessionCommand(cyclePlaybackModeCommand)
            .setIconResId(iconRes)
            .setDisplayName(label)
            .setEnabled(true)
            .build()
    }

    private fun deriveExternalPlaybackMode(shuffleEnabled: Boolean, repeatMode: Int): PlaybackMode {
        return when (repeatMode) {
            Player.REPEAT_MODE_ONE -> PlaybackMode.REPEAT_ONE
            Player.REPEAT_MODE_ALL -> PlaybackMode.REPEAT_ALL
            else -> if (shuffleEnabled) PlaybackMode.SHUFFLE else PlaybackMode.NORMAL
        }
    }

    private fun recordRecentSessionSong(songId: Long) {
        if (recentSessionSongIds.lastOrNull() == songId) return
        recentSessionSongIds.addLast(songId)
        while (recentSessionSongIds.size > 25) {
            recentSessionSongIds.removeFirst()
        }
    }

    private fun resolveSongForMediaItem(container: AppContainer, mediaItem: MediaItem): Song {
        container.audioPlayerManager.findSong(mediaItem.mediaId)?.let { return it }
        val longId = mediaItem.mediaId.toLongOrNull() ?: -1L
        if (longId > 0L) {
            container.musicRepository.allSongs.value.firstOrNull { it.id == longId }?.let { return it }
        }
        val meta = mediaItem.mediaMetadata
        return Song(
            id = longId,
            title = meta.title?.toString().orEmpty().ifBlank { "Unknown Track" },
            artist = meta.artist?.toString().orEmpty().ifBlank { "Unknown Artist" },
            artistId = -1L,
            album = meta.albumTitle?.toString().orEmpty().ifBlank { "Unknown Album" },
            albumId = -1L,
            durationMs = 0L,
            uri = mediaItem.localConfiguration?.uri ?: Uri.EMPTY,
            artworkUri = meta.artworkUri ?: Uri.EMPTY,
            path = "",
            folderPath = "",
            folderName = "",
            mimeType = "",
            sizeBytes = 0L,
            dateAddedSec = 0L,
            trackNumber = 0,
            year = 0,
            genre = meta.genre?.toString().orEmpty().ifBlank { "Unknown" }
        )
    }

    private fun buildTrackedSnapshot(
        container: AppContainer,
        mediaItem: MediaItem
    ): TrackedTrackSnapshot {
        val resolved = resolveSongForMediaItem(container, mediaItem)
        val snapshot = TrackedTrackSnapshot.fromSong(resolved)
        val fallbackDuration = exoPlayer.duration.takeIf { it > 0L } ?: snapshot.durationMs
        return if (fallbackDuration != snapshot.durationMs) {
            snapshot.copy(durationMs = fallbackDuration)
        } else {
            snapshot
        }
    }

    private fun persistModeOnly(container: AppContainer) {
        val mode = currentPlaybackMode
        val originals = smartOriginalQueueIds
        serviceScope.launch {
            container.preferencesRepository.savePlaybackMode(
                playbackMode = mode,
                originalQueueIds = originals
            )
        }
    }

    private fun persistCurrentPosition(container: AppContainer) {
        if (!::exoPlayer.isInitialized) return
        val songId = exoPlayer.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val queueIds = (0 until exoPlayer.mediaItemCount).mapNotNull {
            exoPlayer.getMediaItemAt(it).mediaId.toLongOrNull()
        }
        val mode = currentPlaybackMode
        val originals = smartOriginalQueueIds
        serviceScope.launch {
            container.preferencesRepository.savePlaybackState(
                songId = songId,
                positionMs = pos,
                queueIds = queueIds,
                playbackMode = mode,
                originalQueueIds = originals
            )
        }
    }

    private fun handleWidgetTransportCommand(
        action: String,
        container: AppContainer
    ): ListenableFuture<SessionResult> {
        if (!::exoPlayer.isInitialized) {
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_UNKNOWN))
        }
        if (exoPlayer.mediaItemCount > 0) {
            executeWidgetActionOnPlayer(action, container)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        val future = SettableFuture.create<SessionResult>()
        serviceScope.launch {
            try {
                val restored = restoreQueueFromPersistenceOrLibrary(container)
                if (restored && exoPlayer.mediaItemCount > 0) {
                    executeWidgetActionOnPlayer(action, container)
                } else {
                    publishWidgetSnapshotFromService(container, forceFullUpdate = true)
                }
                future.set(SessionResult(SessionResult.RESULT_SUCCESS))
            } catch (_: Throwable) {
                future.set(SessionResult(SessionResult.RESULT_ERROR_UNKNOWN))
            }
        }
        return future
    }

    private suspend fun restoreQueueFromPersistenceOrLibrary(container: AppContainer): Boolean {
        if (container.musicRepository.allSongs.value.isEmpty()) {
            runCatching { container.musicRepository.refreshLibrary() }
        }
        val allSongs = container.musicRepository.allSongs.value
        if (allSongs.isEmpty()) return false

        val byId = allSongs.associateBy { it.id }
        val saved = container.preferencesRepository.getPlaybackPersistenceState()
        val queueSongs = saved.queueSongIds.mapNotNull { byId[it] }
            .ifEmpty { listOfNotNull(byId[saved.lastSongId]) }
            .ifEmpty { allSongs.take(100) }
            .filter { PlaybackSourcePolicy.supportsTrueBackgroundPlayback(it.isYouTubeTrack, it.uri.scheme) }

        if (queueSongs.isEmpty()) return false

        container.audioPlayerManager.registerSongs(queueSongs)
        val startIdx = queueSongs.indexOfFirst { it.id == saved.lastSongId }.coerceAtLeast(0)
        val startPos = if (queueSongs.getOrNull(startIdx)?.id == saved.lastSongId) {
            saved.lastPositionMs.coerceAtLeast(0L)
        } else {
            0L
        }
        val includeArt = currentSettings.showNotificationArtwork
        val mediaItems = queueSongs.map { song ->
            val metaBuilder = MediaMetadata.Builder()
                .setTitle(song.title)
                .setArtist(song.artist)
                .setAlbumTitle(song.album)
                .setAlbumArtist(song.artist)
                .setGenre(song.genre)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            if (includeArt) {
                metaBuilder.setArtworkUri(song.artworkUri)
            }
            MediaItem.Builder()
                .setMediaId(song.id.toString())
                .setUri(song.uri)
                .setMediaMetadata(metaBuilder.build())
                .build()
        }

        exoPlayer.setMediaItems(mediaItems, startIdx, startPos)
        applyPlaybackMode(
            container = container,
            targetMode = saved.playbackMode,
            restoreOnly = true,
            overrideOriginalQueueIds = saved.originalQueueSongIds
        )
        exoPlayer.prepare()
        return true
    }

    private fun executeWidgetActionOnPlayer(action: String, container: AppContainer) {
        when (action) {
            PlaybackSessionContract.ACTION_WIDGET_PLAY_PAUSE -> {
                if (exoPlayer.isPlaying) {
                    exoPlayer.pause()
                } else {
                    when (exoPlayer.playbackState) {
                        Player.STATE_IDLE -> if (exoPlayer.mediaItemCount > 0) exoPlayer.prepare()
                        Player.STATE_ENDED -> {
                            if (exoPlayer.mediaItemCount > 0) {
                                exoPlayer.seekToDefaultPosition(0)
                            }
                        }
                    }
                    exoPlayer.play()
                }
            }

            PlaybackSessionContract.ACTION_WIDGET_NEXT -> {
                handleCentralizedNextCommand(
                    container = container,
                    source = NextCommandSource.WIDGET
                )
            }

            PlaybackSessionContract.ACTION_WIDGET_PREVIOUS -> {
                handleCentralizedPreviousCommand(container)
            }
        }
        publishWidgetSnapshotFromService(container, forceFullUpdate = true)
    }

    private fun startWidgetTicker(container: AppContainer) {
        widgetTickerJob?.cancel()
        if (!container.widgetCoordinator.hasActiveWidgets()) return
        widgetTickerJob = serviceScope.launch {
            while (isActive && ::exoPlayer.isInitialized && exoPlayer.isPlaying) {
                if (!container.widgetCoordinator.hasActiveWidgets()) break
                val duration = exoPlayer.duration.takeIf { it > 0L }
                    ?: exoPlayer.currentMediaItem?.let { resolveSongForMediaItem(container, it).durationMs }
                    ?: 0L
                container.widgetCoordinator.onProgressTick(
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                    durationMs = duration
                )
                delay(1000L)
            }
        }
    }

    private fun stopWidgetTicker() {
        widgetTickerJob?.cancel()
        widgetTickerJob = null
    }

    private fun publishWidgetSnapshotFromService(
        container: AppContainer,
        forceIsPlaying: Boolean? = null,
        forceFullUpdate: Boolean = false
    ) {
        if (!::exoPlayer.isInitialized || !container.widgetCoordinator.hasActiveWidgets()) return
        val currentItem = exoPlayer.currentMediaItem
        val song = currentItem?.let { resolveSongForMediaItem(container, it) }
        val duration = exoPlayer.duration.takeIf { it > 0L } ?: song?.durationMs ?: 0L
        container.widgetCoordinator.onServicePlaybackSnapshot(
            songId = song?.id ?: -1L,
            title = song?.title,
            artist = song?.artist,
            album = song?.album,
            artworkUri = song?.artworkUri,
            isPlaying = forceIsPlaying ?: exoPlayer.isPlaying,
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
            durationMs = duration,
            forceFullUpdate = forceFullUpdate
        )
    }
}
