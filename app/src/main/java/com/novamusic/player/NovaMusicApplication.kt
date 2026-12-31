package com.novamusic.player

import android.app.Application
import android.content.Context
import android.util.Log
import com.novamusic.player.audio.AudioEffectsManager
import com.novamusic.player.audio.AudioOutputManager
import com.novamusic.player.audio.AudioPlayerManager
import com.novamusic.player.audio.EqualizerManager
import com.novamusic.player.audio.LicensedAudioSourceResolver
import com.novamusic.player.audio.OnlineAudioSourceResolver
import com.novamusic.player.auth.EntitlementRepository
import com.novamusic.player.auth.NovaAuthManager
import com.novamusic.player.auth.NovaCloudSyncRepository
import com.novamusic.player.auth.RewardsRepository
import com.novamusic.player.billing.PlayBillingManager
import com.novamusic.player.premium.PremiumFeatureManager
import com.novamusic.player.data.discover.AndroidDiscoverHttpClient
import com.novamusic.player.data.discover.DiscoverDownloadManager
import com.novamusic.player.data.discover.DiscoverHttpClient
import com.novamusic.player.data.discover.DiscoverMusicProvider
import com.novamusic.player.data.discover.DiscoverProviderConfig
import com.novamusic.player.data.discover.DiscoverProviderFactory
import com.novamusic.player.data.discover.DiscoverProviderRegistry
import com.novamusic.player.data.discover.DiscoverRepository
import com.novamusic.player.data.model.SmartSilenceScope
import com.novamusic.player.data.preferences.PreferencesRepository
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.data.scanner.MusicScanner
import com.novamusic.player.data.youtube.YouTubeApiService
import com.novamusic.player.data.youtube.YouTubeConfig
import com.novamusic.player.data.youtube.YouTubeRepository
import com.novamusic.player.data.youtube.toYouTubeVideoItemOrNull
import com.novamusic.player.database.NovaDatabase
import com.novamusic.player.push.NovaBroadcastNotificationHelper
import com.novamusic.player.update.AndroidUpdateNotifier
import com.novamusic.player.update.FcmUpdatePushManager
import com.novamusic.player.update.UpdateManager
import com.novamusic.player.widget.NovaWidgetCoordinator
import com.novamusic.player.wrapped.ListeningStatsCloudSyncManager
import com.novamusic.player.wrapped.ListeningStatsSyncWorker
import com.novamusic.player.wrapped.ListeningTracker
import com.novamusic.player.wrapped.WrappedRepository
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val database: NovaDatabase = NovaDatabase.getInstance(appContext)
    val preferencesRepository: PreferencesRepository = PreferencesRepository(appContext)
    val musicScanner: MusicScanner = MusicScanner(appContext)
    val musicRepository: MusicRepository = MusicRepository(
        scanner = musicScanner,
        database = database,
        preferences = preferencesRepository
    )
    private val statsDeviceId: String = "${Build.MANUFACTURER}-${Build.MODEL}".take(64)
    val listeningStatsCloudSyncManager: ListeningStatsCloudSyncManager = ListeningStatsCloudSyncManager(
        context = appContext,
        listeningDao = database.listeningDao(),
        wrappedSnapshotDao = database.wrappedSnapshotDao()
    )
    val wrappedRepository: WrappedRepository = WrappedRepository(
        listeningDao = database.listeningDao(),
        wrappedSnapshotDao = database.wrappedSnapshotDao(),
        cloudSyncManager = listeningStatsCloudSyncManager,
        onEventPersistedOffline = { ListeningStatsSyncWorker.enqueueImmediate(appContext) }
    )
    val equalizerManager: EqualizerManager = EqualizerManager(preferencesRepository)
    val audioEffectsManager: AudioEffectsManager = AudioEffectsManager(preferencesRepository)
    val entitlementRepository: EntitlementRepository = EntitlementRepository(appContext)
    val rewardsRepository: RewardsRepository = RewardsRepository(appContext)
    val cloudSyncRepository: NovaCloudSyncRepository = NovaCloudSyncRepository(
        context = appContext,
        database = database,
        musicRepository = musicRepository,
        preferencesRepository = preferencesRepository,
        equalizerManager = equalizerManager,
        audioEffectsManager = audioEffectsManager,
        listeningStatsSyncManager = listeningStatsCloudSyncManager
    )
    val authManager: NovaAuthManager = NovaAuthManager(
        context = appContext,
        entitlementRepository = entitlementRepository,
        cloudSyncRepository = cloudSyncRepository,
        rewardsRepository = rewardsRepository,
        onAuthUidChanged = { nextUid ->
            wrappedRepository.setActiveUid(nextUid)
            if (!nextUid.isNullOrBlank()) {
                ListeningStatsSyncWorker.enqueueImmediate(appContext)
            }
        }
    )
    val listeningTracker: ListeningTracker = ListeningTracker(
        persistCallback = { event -> wrappedRepository.persistListeningSession(event) },
        ownerUidProvider = { authManager.currentUid.orEmpty() },
        deviceId = statsDeviceId
    )
    val premiumFeatureManager: PremiumFeatureManager = PremiumFeatureManager(
        currentUidProvider = { authManager.currentUid }
    )
    val playBillingManager: PlayBillingManager = PlayBillingManager(
        context = appContext,
        entitlementRepository = entitlementRepository,
        currentUidProvider = { authManager.currentUid }
    )
    val audioOutputManager: AudioOutputManager = AudioOutputManager(appContext)
    val widgetCoordinator: NovaWidgetCoordinator = NovaWidgetCoordinator(
        context = appContext,
        preferencesRepository = preferencesRepository,
        musicRepository = musicRepository
    )
    val audioPlayerManager: AudioPlayerManager = AudioPlayerManager(
        context = appContext,
        repository = musicRepository,
        preferences = preferencesRepository
    ).apply {
        bindWidgetCoordinator(widgetCoordinator)
    }
    val updateManager: UpdateManager = UpdateManager(
        context = appContext,
        preferences = preferencesRepository
    )
    val fcmUpdatePushManager: FcmUpdatePushManager = FcmUpdatePushManager(
        context = appContext,
        preferencesRepository = preferencesRepository
    )
    val discoverHttpClient: DiscoverHttpClient = AndroidDiscoverHttpClient(appContext)
    val discoverProviderConfig: DiscoverProviderConfig = DiscoverProviderConfig(
        preferredProvider = BuildConfig.DISCOVER_PROVIDER,
        backendBaseUrl = BuildConfig.DISCOVER_BACKEND_URL,
        jamendoClientId = BuildConfig.JAMENDO_CLIENT_ID,
        audiusApiHost = BuildConfig.AUDIUS_API_HOST,
        audiusApiKey = BuildConfig.AUDIUS_API_KEY,
        soundCloudClientId = BuildConfig.SOUNDCLOUD_CLIENT_ID,
        audiomackConsumerKey = BuildConfig.AUDIOMACK_CONSUMER_KEY,
        spotifyClientId = BuildConfig.SPOTIFY_CLIENT_ID
    )
    val discoverMusicProvider: DiscoverMusicProvider = DiscoverProviderFactory.create(
        config = discoverProviderConfig,
        httpClient = discoverHttpClient
    )
    val youTubeApiService: YouTubeApiService = YouTubeApiService(
        httpClient = discoverHttpClient,
        configProvider = {
            YouTubeConfig(
                apiKey = BuildConfig.YOUTUBE_API_KEY,
                regionCode = BuildConfig.YOUTUBE_REGION_CODE,
                androidPackageName = appContext.packageName,
                androidCertSha1 = readSigningCertSha1Hex(appContext)
            )
        }
    )
    val discoverProviderRegistry: DiscoverProviderRegistry = DiscoverProviderRegistry(
        primaryProvider = discoverMusicProvider,
        config = discoverProviderConfig,
        httpClient = discoverHttpClient,
        isYouTubeConfigured = { youTubeApiService.isConfigured }
    )
    val discoverDownloadManager: DiscoverDownloadManager = DiscoverDownloadManager(
        context = appContext,
        discoverDao = database.discoverDao(),
        httpClient = discoverHttpClient
    )
    val discoverRepository: DiscoverRepository = DiscoverRepository(
        provider = discoverMusicProvider,
        downloadManager = discoverDownloadManager,
        discoverDao = database.discoverDao(),
        musicRepository = musicRepository,
        providerRegistry = discoverProviderRegistry
    )
    val youTubeRepository: YouTubeRepository = YouTubeRepository(
        apiService = youTubeApiService,
        discoverDao = database.discoverDao(),
        cacheDir = File(appContext.cacheDir, "youtube_cache")
    )

    val audioSourceResolver: OnlineAudioSourceResolver = LicensedAudioSourceResolver(
        providerRegistry = discoverProviderRegistry
    )

    init {
        premiumFeatureManager.bind(
            entitlementFlow = entitlementRepository.entitlement
        )
        audioEffectsManager.bindVerifiedEntitlement(
            entitlementFlow = entitlementRepository.entitlement,
            currentUidProvider = { authManager.currentUid }
        )
        equalizerManager.bindPremiumFeatureManager(premiumFeatureManager)
        audioPlayerManager.bindPremiumFeatureManager(premiumFeatureManager)
        audioPlayerManager.bindAudioSourceResolver(audioSourceResolver)
        audioPlayerManager.bindYouTubeHandlers(
            onPlay = { song, queue ->
                youTubeRepository.requestPlaybackFromSong(song, queue)
            },
            onQueue = { song, playNext ->
                val item = song.toYouTubeVideoItemOrNull() ?: return@bindYouTubeHandlers
                if (playNext) {
                    youTubeRepository.playNextInYouTubeQueue(item)
                } else {
                    youTubeRepository.addToYouTubeQueue(item)
                }
            }
        )
        audioPlayerManager.bindYouTubeItemsHandler { items, startIndex ->
            youTubeRepository.requestPlayback(items, startIndex)
        }
    }

    private fun readSigningCertSha1Hex(ctx: Context): String? = runCatching {
        val pm = ctx.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signingInfo = info.signingInfo ?: return null
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES).signatures
        }
        val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return null
        val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
        digest.joinToString("") { "%02X".format(it) }
    }.getOrNull()
}

class NovaMusicApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        AndroidUpdateNotifier.ensureNotificationChannel(this)
        NovaBroadcastNotificationHelper.ensureNotificationChannel(this)
        container = AppContainer(this)
        container.audioOutputManager.start()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            container.discoverRepository.knownOnlineSongs.collect { onlineSongs ->
                container.musicRepository.setOnlineSongs(onlineSongs)
            }
        }
        if (!hasAppliedSessionSilenceReset) {
            hasAppliedSessionSilenceReset = true
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                val settings = container.preferencesRepository.appSettings.first()
                if (settings.smartSilenceEnabled && settings.smartSilenceScope == SmartSilenceScope.WHEN_ENABLED) {
                    container.preferencesRepository.setSmartSilenceEnabled(false)
                }
            }
        }
        Log.i("NovaMusicApp", "Application started; triggering automatic FCM & stats sync.")
        container.fcmUpdatePushManager.ensureRegisteredAsync()
        ListeningStatsSyncWorker.schedulePeriodic(this)
    }

    companion object {
        @Volatile
        private var hasAppliedSessionSilenceReset: Boolean = false
    }
}
