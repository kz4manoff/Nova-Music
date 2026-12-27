package com.novamusic.player.audio

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.novamusic.player.data.discover.DiscoverIdMapper
import com.novamusic.player.data.model.PlaybackMode
import com.novamusic.player.data.model.PlayerUiState
import com.novamusic.player.data.model.SleepTimerState
import com.novamusic.player.data.model.Song
import com.novamusic.player.data.preferences.AppSettings
import com.novamusic.player.data.preferences.PreferencesRepository
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.data.youtube.YouTubeUrlBuilder
import com.novamusic.player.data.youtube.YouTubeVideoItem
import com.novamusic.player.data.youtube.isYouTubeTrack
import com.novamusic.player.premium.PremiumFeature
import com.novamusic.player.premium.PremiumFeatureManager
import com.novamusic.player.service.MusicService
import com.novamusic.player.service.PlaybackSessionContract
import com.novamusic.player.widget.NovaWidgetCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class AudioPlayerManager(
    private val context: Context,
    private val repository: MusicRepository,
    private val preferences: PreferencesRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _playerState = MutableStateFlow(PlayerUiState())
    val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

    private val songRegistry = ConcurrentHashMap<String, Song>()
    private val recentSessionSongIds = ArrayDeque<Long>()
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var positionJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var streamResolutionJob: Job? = null
    private var lastDiscoverQuery: TrackAudioQuery? = null
    private var lastRecordedSongId: Long = -1L
    private var hasRestoredSession = false
    private var pendingPlaybackAction: (() -> Unit)? = null
    private var consecutiveErrors = 0
    private var currentSettings: AppSettings = AppSettings()

    @Volatile
    private var widgetCoordinator: NovaWidgetCoordinator? = null

    @Volatile
    private var audioSourceResolver: OnlineAudioSourceResolver? = null

    @Volatile
    private var premiumFeatureManager: PremiumFeatureManager? = null

    @Volatile
    private var youTubePlaybackHandler: ((Song, List<Song>) -> Unit)? = null

    @Volatile
    private var youTubeItemsPlaybackHandler: ((List<YouTubeVideoItem>, Int) -> Unit)? = null

    @Volatile
    private var youTubeQueueHandler: ((Song, Boolean) -> Unit)? = null

    fun bindWidgetCoordinator(coordinator: NovaWidgetCoordinator) {
        widgetCoordinator = coordinator
    }

    fun bindAudioSourceResolver(resolver: OnlineAudioSourceResolver) {
        audioSourceResolver = resolver
    }

    fun bindPremiumFeatureManager(manager: PremiumFeatureManager) {
        premiumFeatureManager = manager
    }

    fun bindYouTubeHandlers(
        onPlay: (Song, List<Song>) -> Unit,
        onQueue: (Song, Boolean) -> Unit
    ) {
        youTubePlaybackHandler = onPlay
        youTubeQueueHandler = onQueue
    }

    fun bindYouTubeItemsHandler(handler: (List<YouTubeVideoItem>, Int) -> Unit) {
        youTubeItemsPlaybackHandler = handler
    }

    /**
     * Plays YouTube items exclusively through the official embedded YouTube IFrame Player API.
     * Pauses ExoPlayer and clears any stale direct-audio resolution state so sources never collide.
     */
    fun playYouTubeItems(items: List<YouTubeVideoItem>, startIndex: Int = 0) {
        val validItems = items.filter { YouTubeUrlBuilder.isValidVideoId(it.videoId) }
        if (validItems.isEmpty()) {
            _playerState.value = _playerState.value.copy(
                isResolvingStream = false,
                isBuffering = false,
                isReconnecting = false,
                streamUnavailableReason = null,
                missingStreamCredentials = emptyList(),
                playbackError = "This YouTube video cannot be played because its video ID is invalid."
            )
            return
        }
        clearTransientStreamState()
        pausePlayback()
        val target = items.getOrNull(startIndex.coerceIn(0, items.lastIndex))
        val safeIndex = target?.let { t ->
            validItems.indexOfFirst { it.videoId == t.videoId }.takeIf { it >= 0 }
        } ?: startIndex.coerceIn(0, validItems.lastIndex)
        val handler = youTubeItemsPlaybackHandler
        if (handler != null) {
            handler(validItems, safeIndex)
        } else {
            _playerState.value = _playerState.value.copy(
                playbackError = "Official YouTube player is not ready. Please try again."
            )
        }
    }

    /** Cancels in-flight stream resolution and clears stale error banners when switching sources. */
    fun clearTransientStreamState() {
        streamResolutionJob?.cancel()
        lastDiscoverQuery = null
        _playerState.value = _playerState.value.copy(
            isResolvingStream = false,
            isReconnecting = false,
            playbackError = null,
            streamUnavailableReason = null,
            missingStreamCredentials = emptyList(),
            externalWatchUrl = null
        )
    }

    /** Used by MusicService to skip crossfade when sleep timer will stop after current track. */
    fun isStopAfterCurrentTrackActive(): Boolean =
        _playerState.value.sleepTimer.stopAfterCurrentTrack

    init {
        scope.launch {
            var prevShowArtwork = currentSettings.showNotificationArtwork
            preferences.appSettings.collect { settings ->
                currentSettings = settings
                if (prevShowArtwork != settings.showNotificationArtwork) {
                    prevShowArtwork = settings.showNotificationArtwork
                    refreshMediaItemMetadataArtwork(settings.showNotificationArtwork)
                }
            }
        }
    }

    private fun refreshMediaItemMetadataArtwork(showArtwork: Boolean) {
        val controller = mediaController ?: return
        val count = controller.mediaItemCount
        for (i in 0 until count) {
            val item = controller.getMediaItemAt(i)
            val song = songRegistry[item.mediaId] ?: continue
            controller.replaceMediaItem(i, song.toMediaItem(showArtwork))
        }
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
            syncPlaybackModeFromExtras(extras)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            syncStateFromController()
            if (isPlaying) {
                consecutiveErrors = 0
                _playerState.value = _playerState.value.copy(
                    playbackError = null,
                    isReconnecting = false
                )
                startPositionTicker()
            } else {
                stopPositionTicker()
                persistPlaybackSnapshot()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val sleep = _playerState.value.sleepTimer
            if (sleep.stopAfterCurrentTrack && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                mediaController?.pause()
                _playerState.value = _playerState.value.copy(
                    sleepTimer = SleepTimerState()
                )
            }
            syncStateFromController()
            val songId = mediaItem?.mediaId?.toLongOrNull() ?: -1L
            if (songId > 0L) {
                recordRecentSessionSong(songId)
                if (songId != lastRecordedSongId) {
                    lastRecordedSongId = songId
                    scope.launch {
                        repository.recordSongPlayed(songId)
                    }
                }
            }
            persistPlaybackSnapshot()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                consecutiveErrors = 0
                _playerState.value = _playerState.value.copy(
                    playbackError = null,
                    isReconnecting = false
                )
            } else if (playbackState == Player.STATE_ENDED &&
                currentSettings.autoplayEnabled &&
                mediaController?.repeatMode == Player.REPEAT_MODE_OFF
            ) {
                val all = repository.allSongs.value
                val currentSong = _playerState.value.currentSong
                val mode = _playerState.value.playbackMode
                if (mode == PlaybackMode.SMART_SHUFFLE && all.isNotEmpty()) {
                    scope.launch {
                        val (historyMap, favoriteIds) = withContext(Dispatchers.IO) {
                            val h = runCatching { repository.getPlaybackHistoryMap() }.getOrDefault(emptyMap())
                            val f = runCatching { repository.getFavoriteSongIdSet() }.getOrDefault(emptySet())
                            h to f
                        }
                        val nextUp = SmartShuffleEngine.pickNextAutoplayTrack(
                            currentSong = currentSong,
                            librarySongs = all,
                            historyMap = historyMap,
                            favoriteIds = favoriteIds,
                            recentSessionSongIds = recentSessionSongIds.toList()
                        )
                        if (nextUp != null) {
                            addToQueue(nextUp)
                            mediaController?.seekToNextMediaItem()
                            mediaController?.prepare()
                            mediaController?.play()
                        }
                    }
                } else {
                    val currentId = currentSong?.id
                    val candidates = all.filter { it.id != currentId }
                    val nextUp = candidates.randomOrNull()
                    if (nextUp != null) {
                        addToQueue(nextUp)
                        mediaController?.seekToNextMediaItem()
                        mediaController?.prepare()
                        mediaController?.play()
                    }
                }
            }
            syncStateFromController()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            syncStateFromController()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            syncStateFromController()
            persistPlaybackSnapshot()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            syncStateFromController()
            persistPlaybackSnapshot()
        }

        override fun onPlayerError(error: PlaybackException) {
            val currentSong = _playerState.value.currentSong
            val isRemote = currentSong?.isOnline == true && currentSong.isDownloaded.not()
            val recoverableIo = isRemote && StreamingRetryPolicy.isRecoverableIoError(error.errorCode)
            val message = when {
                recoverableIo -> "Connection interrupted. Reconnecting automatically..."
                isRemote -> "Unable to stream track. Check your connection or tap Retry."
                else -> error.localizedMessage ?: "Unable to play this audio file"
            }
            _playerState.value = _playerState.value.copy(
                playbackError = message,
                isReconnecting = recoverableIo,
                isBuffering = recoverableIo
            )
            val controller = mediaController ?: return
            if (isRemote) {
                if (!recoverableIo) {
                    controller.pause()
                }
                syncStateFromController()
                return
            }
            consecutiveErrors++
            val itemCount = controller.mediaItemCount
            if (itemCount > 1 && controller.hasNextMediaItem() && consecutiveErrors < itemCount) {
                controller.seekToNextMediaItem()
                controller.prepare()
                controller.play()
            } else {
                controller.pause()
                syncStateFromController()
            }
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val sessionToken = SessionToken(context, ComponentName(context, MusicService::class.java))
        val future = MediaController.Builder(context, sessionToken)
            .setListener(controllerListener)
            .buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val controller = future.get()
                mediaController = controller
                controller.addListener(playerListener)
                syncPlaybackModeFromExtras(controller.sessionExtras)
                syncStateFromController()
                if (controller.isPlaying) {
                    startPositionTicker()
                }
                pendingPlaybackAction?.let { action ->
                    pendingPlaybackAction = null
                    action()
                }
                scope.launch {
                    val allSongs = repository.allSongs.value
                    if (allSongs.isNotEmpty()) {
                        restoreLastSessionIfNeeded(allSongs)
                    }
                }
            } catch (_: Throwable) {
                controllerFuture = null
                mediaController = null
            }
        }, MoreExecutors.directExecutor())
    }

    fun registerSongs(songs: List<Song>) {
        songs.forEach { songRegistry[it.id.toString()] = it }
        syncStateFromController()
    }

    fun findSong(mediaId: String): Song? = songRegistry[mediaId]

    suspend fun restoreLastSessionIfNeeded(allSongs: List<Song>) {
        registerSongs(allSongs)
        if (hasRestoredSession) return
        val controller = mediaController ?: return
        if (controller.mediaItemCount > 0) {
            hasRestoredSession = true
            return
        }

        val settings = preferences.appSettings.first()
        if (!settings.resumePlaybackOnStart) {
            hasRestoredSession = true
            return
        }

        val saved = preferences.getPlaybackPersistenceState()
        if (saved.lastSongId <= 0L && saved.queueSongIds.isEmpty()) {
            hasRestoredSession = true
            return
        }

        val byId = allSongs.associateBy { it.id }
        val queueSongs = saved.queueSongIds.mapNotNull { byId[it] }
            .ifEmpty { listOfNotNull(byId[saved.lastSongId]) }
            .filter { PlaybackSourcePolicy.supportsTrueBackgroundPlayback(it.isYouTubeTrack, it.uri.scheme) }

        if (queueSongs.isEmpty()) {
            hasRestoredSession = true
            return
        }

        val startIndex = queueSongs.indexOfFirst { it.id == saved.lastSongId }.coerceAtLeast(0)
        val items = queueSongs.map { it.toMediaItem(settings.showNotificationArtwork) }
        controller.setMediaItems(items, startIndex, saved.lastPositionMs.coerceAtLeast(0L))
        setPlaybackMode(
            mode = saved.playbackMode,
            restoreOnly = true,
            originalQueueIds = saved.originalQueueSongIds
        )
        controller.prepare()
        controller.playWhenReady = false
        hasRestoredSession = true
        syncStateFromController()
    }

    /**
     * Opens a discovered track directly inside the Spotify-style audio player and attempts
     * to resolve a legitimate, DRM-free direct HTTPS audio stream via [OnlineAudioSourceResolver].
     *
     * Never extracts YouTube audio, never invents MP3 URLs, and never fakes playback.
     */
    fun playDiscoverTrack(query: TrackAudioQuery) {
        if (PlaybackSourcePolicy.isYouTubeSource(query.sourceProviderId)) {
            if (!YouTubeUrlBuilder.isValidVideoId(query.externalId)) {
                clearTransientStreamState()
                _playerState.value = _playerState.value.copy(
                    playbackError = "This YouTube video cannot be played because its video ID is invalid."
                )
                return
            }
            val ytItem = YouTubeVideoItem(
                videoId = query.externalId.trim(),
                title = query.title.ifBlank { "YouTube Video" },
                channelTitle = query.artist.ifBlank { "YouTube" },
                thumbnailUrl = query.artworkUrl ?: YouTubeUrlBuilder.fallbackThumbnailUrl(query.externalId),
                durationMs = query.durationMs.coerceAtLeast(0L)
            )
            playYouTubeItems(listOf(ytItem), startIndex = 0)
            return
        }

        streamResolutionJob?.cancel()
        lastDiscoverQuery = query
        pausePlayback()

        val previewId = DiscoverIdMapper.stableTrackId(query.sourceProviderId, query.externalId)
        val parsed = AudioMatchScorer.parseQuery(query.title, query.artist)
        val previewSong = Song(
            id = previewId,
            title = parsed.cleanTitle.ifBlank { query.title.ifBlank { "Untitled Track" } },
            artist = parsed.cleanArtist.ifBlank { query.artist.ifBlank { "Unknown Artist" } },
            artistId = DiscoverIdMapper.stableTrackId("${query.sourceProviderId}_artist", parsed.cleanArtist),
            album = "Discover",
            albumId = DiscoverIdMapper.stableTrackId("${query.sourceProviderId}_album", "discover"),
            durationMs = query.durationMs.coerceAtLeast(0L),
            uri = Uri.EMPTY,
            artworkUri = query.artworkUrl?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) } ?: Uri.EMPTY,
            path = "",
            folderPath = "online://${query.sourceProviderId}",
            folderName = "Discover",
            mimeType = "audio/mpeg",
            sizeBytes = 0L,
            dateAddedSec = 0L,
            trackNumber = 0,
            year = 0,
            genre = "Music",
            isOnline = true,
            sourceProvider = query.sourceProviderId,
            externalId = query.externalId,
            isDownloadAllowed = false,
            isDownloaded = false
        )

        _playerState.value = _playerState.value.copy(
            currentSong = previewSong,
            queue = listOf(previewSong),
            currentQueueIndex = 0,
            isPlaying = false,
            isBuffering = true,
            isResolvingStream = true,
            isReconnecting = false,
            positionMs = 0L,
            durationMs = query.durationMs.coerceAtLeast(0L),
            playbackError = null,
            streamProviderLabel = null,
            streamUnavailableReason = null,
            missingStreamCredentials = emptyList(),
            externalWatchUrl = query.externalWatchUrl
        )

        val resolver = audioSourceResolver
        if (resolver == null) {
            _playerState.value = _playerState.value.copy(
                isResolvingStream = false,
                isBuffering = false,
                streamUnavailableReason = "No authorized direct-audio streaming provider is configured for this track.",
                missingStreamCredentials = emptyList(),
                externalWatchUrl = query.externalWatchUrl
            )
            return
        }

        streamResolutionJob = scope.launch {
            val result = withContext(Dispatchers.IO) { resolver.resolve(query) }
            when (result) {
                is AudioSourceResolution.PlayableStream -> {
                    val mergedSong = if (result.song.artworkUri == Uri.EMPTY && previewSong.artworkUri != Uri.EMPTY) {
                        result.song.copy(artworkUri = previewSong.artworkUri)
                    } else {
                        result.song
                    }
                    playSong(mergedSong, listOf(mergedSong))
                    _playerState.value = _playerState.value.copy(
                        isResolvingStream = false,
                        isReconnecting = false,
                        streamProviderLabel = result.providerDisplayName,
                        streamUnavailableReason = null,
                        missingStreamCredentials = emptyList(),
                        externalWatchUrl = null
                    )
                }
                is AudioSourceResolution.Unavailable -> {
                    _playerState.value = _playerState.value.copy(
                        isResolvingStream = false,
                        isBuffering = false,
                        isPlaying = false,
                        isReconnecting = false,
                        playbackError = null,
                        streamProviderLabel = null,
                        streamUnavailableReason = result.reason,
                        missingStreamCredentials = result.missingCredentials.map { req ->
                            if (req.requiresApproval) {
                                "${req.displayName} — ${req.envOrPropertyName} (API approval required)"
                            } else {
                                "${req.displayName} — ${req.envOrPropertyName}"
                            }
                        },
                        externalWatchUrl = result.externalWatchUrl
                    )
                }
            }
        }
    }

    fun retryCurrentStream() {
        val state = _playerState.value
        val discoverQuery = lastDiscoverQuery
        if (state.streamUnavailableReason != null && discoverQuery != null) {
            playDiscoverTrack(discoverQuery)
            return
        }
        val controller = mediaController ?: run {
            connect()
            return
        }
        if (controller.mediaItemCount > 0) {
            _playerState.value = _playerState.value.copy(
                playbackError = null,
                isReconnecting = false,
                isBuffering = true
            )
            controller.prepare()
            controller.play()
        }
    }

    fun playSong(song: Song, queue: List<Song> = listOf(song)) {
        val targetEngine = PlaybackSourcePolicy.routeTrack(
            sourceProvider = song.sourceProvider,
            uriScheme = song.uri.scheme,
            isDownloaded = song.isDownloaded
        )
        if (targetEngine == PlaybackEngine.YOUTUBE_EMBEDDED_FOREGROUND) {
            clearTransientStreamState()
            pausePlayback()
            val ytQueue = queue.filter { it.isYouTubeTrack }
            val handler = youTubePlaybackHandler
            if (handler != null) {
                handler(song, ytQueue)
            } else {
                _playerState.value = _playerState.value.copy(
                    playbackError = "Official YouTube player is not ready. Please try again."
                )
            }
            return
        }
        if (targetEngine != PlaybackEngine.EXOPLAYER_BACKGROUND) {
            clearTransientStreamState()
            _playerState.value = _playerState.value.copy(
                playbackError = "This audio source cannot be played directly in the audio player."
            )
            return
        }
        streamResolutionJob?.cancel()
        if (lastDiscoverQuery?.externalId != song.externalId) {
            lastDiscoverQuery = null
        }
        val safeQueue = queue.filter {
            PlaybackSourcePolicy.routeTrack(
                sourceProvider = it.sourceProvider,
                uriScheme = it.uri.scheme,
                isDownloaded = it.isDownloaded
            ) == PlaybackEngine.EXOPLAYER_BACKGROUND
        }
        val effectiveQueue = if (safeQueue.any { it.id == song.id }) safeQueue else listOf(song) + safeQueue
        registerSongs(effectiveQueue)
        val startIndex = effectiveQueue.indexOfFirst { it.id == song.id }.coerceAtLeast(0)

        val controller = mediaController
        if (controller == null) {
            pendingPlaybackAction = { playSong(song, effectiveQueue) }
            connect()
            return
        }

        val activeMode = _playerState.value.playbackMode
        val mediaItems = effectiveQueue.map { it.toMediaItem(currentSettings.showNotificationArtwork) }
        controller.setMediaItems(mediaItems, startIndex, 0L)
        controller.prepare()
        controller.play()
        recordRecentSessionSong(song.id)
        lastRecordedSongId = song.id
        _playerState.value = _playerState.value.copy(
            playbackError = null,
            isResolvingStream = false,
            isReconnecting = false,
            streamUnavailableReason = null,
            missingStreamCredentials = emptyList(),
            externalWatchUrl = null,
            streamProviderLabel = if (song.isOnline && !song.isDownloaded) {
                song.sourceProvider?.replaceFirstChar { it.uppercase() }
            } else {
                null
            }
        )
        scope.launch {
            repository.recordSongPlayed(song.id)
        }
        if (activeMode == PlaybackMode.SMART_SHUFFLE && effectiveQueue.size > 1) {
            setPlaybackMode(
                mode = PlaybackMode.SMART_SHUFFLE,
                restoreOnly = false,
                originalQueueIds = effectiveQueue.map { it.id }
            )
        }
        syncStateFromController()
        persistPlaybackSnapshot()
    }

    fun playQueue(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        val requestedSong = songs.getOrNull(startIndex.coerceIn(0, songs.lastIndex))
        if (requestedSong != null && requestedSong.isYouTubeTrack) {
            clearTransientStreamState()
            pausePlayback()
            youTubePlaybackHandler?.invoke(requestedSong, songs.filter { it.isYouTubeTrack })
            return
        }
        val exoSongs = songs.filter {
            PlaybackSourcePolicy.routeTrack(
                sourceProvider = it.sourceProvider,
                uriScheme = it.uri.scheme,
                isDownloaded = it.isDownloaded
            ) == PlaybackEngine.EXOPLAYER_BACKGROUND
        }
        if (exoSongs.isEmpty()) {
            val firstYt = songs.firstOrNull { it.isYouTubeTrack } ?: return
            clearTransientStreamState()
            pausePlayback()
            youTubePlaybackHandler?.invoke(firstYt, songs.filter { it.isYouTubeTrack })
            return
        }
        val safeTargetIndex = if (requestedSong != null) {
            exoSongs.indexOfFirst { it.id == requestedSong.id }.coerceAtLeast(0)
        } else {
            startIndex.coerceIn(0, exoSongs.lastIndex)
        }
        if (exoSongs.size < songs.size) {
            _playerState.value = _playerState.value.copy(
                playbackError = "YouTube items in this playlist are played in the YouTube player."
            )
        }
        registerSongs(exoSongs)
        val controller = mediaController ?: run {
            pendingPlaybackAction = { playQueue(exoSongs, safeTargetIndex, shuffle) }
            connect()
            return
        }
        controller.setMediaItems(exoSongs.map { it.toMediaItem(currentSettings.showNotificationArtwork) }, safeTargetIndex, 0L)
        controller.prepare()
        controller.play()
        val firstSong = exoSongs[safeTargetIndex]
        recordRecentSessionSong(firstSong.id)
        lastRecordedSongId = firstSong.id
        if (exoSongs.size == songs.size) {
            _playerState.value = _playerState.value.copy(playbackError = null)
        }
        scope.launch { repository.recordSongPlayed(firstSong.id) }

        if (shuffle) {
            setPlaybackMode(
                mode = PlaybackMode.SHUFFLE,
                restoreOnly = true,
                originalQueueIds = emptyList()
            )
        } else if (_playerState.value.playbackMode == PlaybackMode.SMART_SHUFFLE && exoSongs.size > 1) {
            setPlaybackMode(
                mode = PlaybackMode.SMART_SHUFFLE,
                restoreOnly = false,
                originalQueueIds = exoSongs.map { it.id }
            )
        }
        syncStateFromController()
        persistPlaybackSnapshot()
    }

    fun togglePlayPause() {
        val controller = mediaController ?: run {
            connect()
            return
        }
        if (controller.isPlaying) {
            controller.pause()
        } else {
            when (controller.playbackState) {
                Player.STATE_IDLE -> if (controller.mediaItemCount > 0) controller.prepare()
                Player.STATE_ENDED -> {
                    if (controller.mediaItemCount > 0) {
                        controller.seekToDefaultPosition(0)
                    }
                }
            }
            controller.play()
        }
    }

    fun pausePlayback() {
        val controller = mediaController ?: return
        if (controller.isPlaying) {
            controller.pause()
        }
    }

    fun seekTo(positionMs: Long) {
        val controller = mediaController ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        controller.seekTo(clamped)
        val updated = _playerState.value.copy(positionMs = clamped)
        _playerState.value = updated
        widgetCoordinator?.onProgressTick(updated.positionMs, updated.durationMs)
        persistPlaybackSnapshot()
    }

    fun skipToNext() {
        val controller = mediaController ?: return
        val crossfadeAllowed = premiumFeatureManager?.canUse(PremiumFeature.SMART_CROSSFADE) ?: false
        val canSmartCrossfade = crossfadeAllowed &&
            currentSettings.smoothTransitionsEnabled &&
            currentSettings.crossfadeSeconds > 0 &&
            controller.isPlaying &&
            controller.hasNextMediaItem() &&
            controller.repeatMode != Player.REPEAT_MODE_ONE &&
            !isStopAfterCurrentTrackActive()
        if (canSmartCrossfade) {
            controller.sendCustomCommand(
                SessionCommand(PlaybackSessionContract.ACTION_SMART_CROSSFADE_NEXT, Bundle.EMPTY),
                Bundle.EMPTY
            )
            return
        }
        if (controller.hasNextMediaItem()) {
            controller.seekToNextMediaItem()
        } else if (controller.mediaItemCount > 0) {
            controller.seekToDefaultPosition(0)
        }
        if (controller.playbackState == Player.STATE_ENDED || controller.playbackState == Player.STATE_IDLE) {
            controller.prepare()
            controller.play()
        }
    }

    fun skipToPrevious() {
        val controller = mediaController ?: return
        if (controller.currentPosition > 3_500L) {
            controller.seekTo(0L)
        } else if (controller.hasPreviousMediaItem()) {
            controller.seekToPreviousMediaItem()
        } else {
            controller.seekTo(0L)
        }
    }

    fun previewSmartCrossfade(): Boolean {
        val manager = premiumFeatureManager
        if (manager != null && !manager.requireAccess(PremiumFeature.SMART_CROSSFADE)) {
            return false
        }
        val controller = mediaController ?: return false
        controller.sendCustomCommand(
            SessionCommand(PlaybackSessionContract.ACTION_PREVIEW_CROSSFADE, Bundle.EMPTY),
            Bundle.EMPTY
        )
        return true
    }

    fun cyclePlaybackMode() {
        val controller = mediaController
        if (controller == null) {
            pendingPlaybackAction = { cyclePlaybackMode() }
            connect()
            return
        }
        val rawNext = _playerState.value.playbackMode.next()
        val nextMode = if (rawNext == PlaybackMode.SMART_SHUFFLE &&
            premiumFeatureManager?.canUse(PremiumFeature.SMART_SHUFFLE) != true
        ) {
            // Skip Smart Shuffle gracefully during cycling for Free accounts without blocking basic modes.
            rawNext.next()
        } else {
            rawNext
        }
        _playerState.value = _playerState.value.copy(playbackMode = nextMode)
        controller.sendCustomCommand(
            SessionCommand(PlaybackSessionContract.ACTION_SET_PLAYBACK_MODE, Bundle.EMPTY),
            bundleOf(
                PlaybackSessionContract.EXTRA_PLAYBACK_MODE to nextMode.name,
                PlaybackSessionContract.EXTRA_RESTORE_ONLY to false
            )
        )
    }

    fun toggleShuffle() {
        val target = PlaybackSourcePolicy.nextShuffleMode(_playerState.value.playbackMode)
        setPlaybackMode(mode = target, restoreOnly = false)
    }

    fun cycleRepeat() {
        val target = PlaybackSourcePolicy.nextRepeatMode(_playerState.value.playbackMode)
        setPlaybackMode(mode = target, restoreOnly = false)
    }

    fun setPlaybackMode(
        mode: PlaybackMode,
        restoreOnly: Boolean = false,
        originalQueueIds: List<Long>? = null
    ) {
        val effectiveMode = if (mode == PlaybackMode.SMART_SHUFFLE &&
            premiumFeatureManager?.canUse(PremiumFeature.SMART_SHUFFLE) != true
        ) {
            if (!restoreOnly) {
                premiumFeatureManager?.requireAccess(PremiumFeature.SMART_SHUFFLE)
            }
            PlaybackMode.SHUFFLE
        } else {
            mode
        }
        val controller = mediaController
        if (controller == null) {
            pendingPlaybackAction = { setPlaybackMode(effectiveMode, restoreOnly, originalQueueIds) }
            connect()
            return
        }
        _playerState.value = _playerState.value.copy(playbackMode = effectiveMode)
        val args = bundleOf(
            PlaybackSessionContract.EXTRA_PLAYBACK_MODE to effectiveMode.name,
            PlaybackSessionContract.EXTRA_RESTORE_ONLY to restoreOnly
        )
        if (originalQueueIds != null) {
            args.putLongArray(
                PlaybackSessionContract.EXTRA_ORIGINAL_QUEUE_IDS,
                originalQueueIds.toLongArray()
            )
        }
        controller.sendCustomCommand(
            SessionCommand(PlaybackSessionContract.ACTION_SET_PLAYBACK_MODE, Bundle.EMPTY),
            args
        )
    }

    fun previewTrackFade(fadeInSeconds: Float, fadeOutSeconds: Float) {
        val controller = mediaController ?: return
        val args = bundleOf(
            PlaybackSessionContract.EXTRA_FADE_PREVIEW_IN_SEC to fadeInSeconds,
            PlaybackSessionContract.EXTRA_FADE_PREVIEW_OUT_SEC to fadeOutSeconds
        )
        controller.sendCustomCommand(
            SessionCommand(PlaybackSessionContract.ACTION_PREVIEW_FADE, Bundle.EMPTY),
            args
        )
    }

    fun playNext(song: Song) {
        if (song.isYouTubeTrack) {
            youTubeQueueHandler?.invoke(song, true)
            return
        }
        registerSongs(listOf(song))
        val controller = mediaController ?: return
        if (controller.mediaItemCount == 0) {
            playSong(song)
            return
        }
        val insertIndex = (controller.currentMediaItemIndex + 1).coerceAtMost(controller.mediaItemCount)
        controller.addMediaItem(insertIndex, song.toMediaItem(currentSettings.showNotificationArtwork))
        syncStateFromController()
        persistPlaybackSnapshot()
    }

    fun addToQueue(song: Song) {
        if (song.isYouTubeTrack) {
            youTubeQueueHandler?.invoke(song, false)
            return
        }
        registerSongs(listOf(song))
        val controller = mediaController ?: return
        if (controller.mediaItemCount == 0) {
            playSong(song)
            return
        }
        controller.addMediaItem(song.toMediaItem(currentSettings.showNotificationArtwork))
        syncStateFromController()
        persistPlaybackSnapshot()
    }

    fun removeFromQueue(index: Int) {
        val controller = mediaController ?: return
        if (index in 0 until controller.mediaItemCount) {
            controller.removeMediaItem(index)
            syncStateFromController()
            persistPlaybackSnapshot()
        }
    }

    fun removeSongFromQueueById(songId: Long) {
        val controller = mediaController ?: return
        val idString = songId.toString()
        var removed = false
        for (i in controller.mediaItemCount - 1 downTo 0) {
            if (controller.getMediaItemAt(i).mediaId == idString) {
                controller.removeMediaItem(i)
                removed = true
            }
        }
        if (removed) {
            syncStateFromController()
            persistPlaybackSnapshot()
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val controller = mediaController ?: return
        val count = controller.mediaItemCount
        if (fromIndex in 0 until count && toIndex in 0 until count && fromIndex != toIndex) {
            controller.moveMediaItem(fromIndex, toIndex)
            syncStateFromController()
            persistPlaybackSnapshot()
        }
    }

    fun jumpToQueueIndex(index: Int) {
        val controller = mediaController ?: return
        if (index in 0 until controller.mediaItemCount) {
            controller.seekToDefaultPosition(index)
            controller.prepare()
            controller.play()
            syncStateFromController()
        }
    }

    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _playerState.value = _playerState.value.copy(sleepTimer = SleepTimerState())
            return
        }
        val totalMs = minutes * 60_000L
        _playerState.value = _playerState.value.copy(
            sleepTimer = SleepTimerState(isActive = true, remainingMs = totalMs, stopAfterCurrentTrack = false)
        )
        sleepTimerJob = scope.launch {
            var remaining = totalMs
            while (isActive && remaining > 0L) {
                delay(1000L)
                remaining = (remaining - 1000L).coerceAtLeast(0L)
                _playerState.value = _playerState.value.copy(
                    sleepTimer = SleepTimerState(isActive = true, remainingMs = remaining, stopAfterCurrentTrack = false)
                )
            }
            if (isActive) {
                mediaController?.pause()
                _playerState.value = _playerState.value.copy(sleepTimer = SleepTimerState())
            }
        }
    }

    fun setStopAfterCurrentTrack() {
        sleepTimerJob?.cancel()
        _playerState.value = _playerState.value.copy(
            sleepTimer = SleepTimerState(isActive = true, remainingMs = 0L, stopAfterCurrentTrack = true)
        )
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _playerState.value = _playerState.value.copy(sleepTimer = SleepTimerState())
    }

    private fun startPositionTicker() {
        positionJob?.cancel()
        positionJob = scope.launch {
            var persistCounter = 0
            while (isActive) {
                val controller = mediaController
                if (controller != null) {
                    val pos = controller.currentPosition.coerceAtLeast(0L)
                    val dur = controller.duration.takeIf { it > 0L }
                        ?: _playerState.value.currentSong?.durationMs
                        ?: 0L
                    val updated = _playerState.value.copy(
                        positionMs = pos,
                        durationMs = dur,
                        isPlaying = controller.isPlaying
                    )
                    _playerState.value = updated
                    widgetCoordinator?.onProgressTick(updated.positionMs, updated.durationMs)
                    persistCounter++
                    if (persistCounter >= 15) {
                        persistCounter = 0
                        persistPlaybackSnapshot()
                    }
                }
                delay(300L)
            }
        }
    }

    private fun stopPositionTicker() {
        positionJob?.cancel()
        positionJob = null
    }

    private fun syncPlaybackModeFromExtras(extras: Bundle) {
        val raw = extras.getString(PlaybackSessionContract.EXTRA_PLAYBACK_MODE) ?: return
        val parsed = PlaybackMode.fromStorageKey(raw) ?: return
        if (_playerState.value.playbackMode != parsed) {
            _playerState.value = _playerState.value.copy(playbackMode = parsed)
        }
    }

    private fun syncStateFromController() {
        val currentState = _playerState.value
        if (currentState.isResolvingStream || currentState.streamUnavailableReason != null) {
            return
        }
        val controller = mediaController ?: return
        val count = controller.mediaItemCount
        val queue = (0 until count).mapNotNull { idx ->
            val item = controller.getMediaItemAt(idx)
            songRegistry[item.mediaId]
        }
        val currentIdx = controller.currentMediaItemIndex
        val currentItem = controller.currentMediaItem
        val currentSong = currentItem?.let { songRegistry[it.mediaId] }

        val duration = controller.duration.takeIf { it > 0L }
            ?: currentSong?.durationMs
            ?: 0L

        val sessionMode = PlaybackMode.fromStorageKey(
            controller.sessionExtras.getString(PlaybackSessionContract.EXTRA_PLAYBACK_MODE)
        ) ?: currentState.playbackMode

        val updated = currentState.copy(
            currentSong = currentSong,
            queue = queue,
            currentQueueIndex = currentIdx,
            isPlaying = controller.isPlaying,
            isBuffering = controller.playbackState == Player.STATE_BUFFERING,
            positionMs = controller.currentPosition.coerceAtLeast(0L),
            durationMs = duration,
            playbackMode = sessionMode
        )
        _playerState.value = updated
        widgetCoordinator?.onPlaybackStateChanged(updated)
    }

    private fun recordRecentSessionSong(songId: Long) {
        if (songId <= 0L || recentSessionSongIds.lastOrNull() == songId) return
        recentSessionSongIds.addLast(songId)
        while (recentSessionSongIds.size > 25) {
            recentSessionSongIds.removeFirst()
        }
    }

    private fun persistPlaybackSnapshot() {
        val controller = mediaController ?: return
        val currentSongId = controller.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        if (currentSongId <= 0L) return
        val pos = controller.currentPosition.coerceAtLeast(0L)
        val queueIds = (0 until controller.mediaItemCount).mapNotNull {
            controller.getMediaItemAt(it).mediaId.toLongOrNull()?.takeIf { id -> id > 0L }
        }
        val mode = _playerState.value.playbackMode

        scope.launch {
            preferences.savePlaybackState(
                songId = currentSongId,
                positionMs = pos,
                queueIds = queueIds,
                playbackMode = mode,
                originalQueueIds = null
            )
        }
    }

    private fun Song.toMediaItem(showArtwork: Boolean = true): MediaItem {
        val metaBuilder = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setAlbumArtist(artist)
            .setGenre(genre)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        if (showArtwork) {
            metaBuilder.setArtworkUri(artworkUri)
        }
        return MediaItem.Builder()
            .setMediaId(id.toString())
            .setUri(uri)
            .setMediaMetadata(metaBuilder.build())
            .build()
    }
}
