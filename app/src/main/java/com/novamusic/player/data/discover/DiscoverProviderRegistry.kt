package com.novamusic.player.data.discover

import java.util.concurrent.ConcurrentHashMap

/**
 * Modular registry holding all legitimate music providers supported by NOVA MUSIC Discover.
 *
 * - Each provider can be independently enabled or disabled by the user.
 * - Reports honest configuration / approval / metadata-only states without mock fallbacks.
 * - Records transient per-provider errors so one failing provider never crashes Discover.
 */
class DiscoverProviderRegistry(
    val primaryProvider: DiscoverMusicProvider,
    val config: DiscoverProviderConfig,
    private val httpClient: DiscoverHttpClient,
    private val isYouTubeConfigured: () -> Boolean = { false }
) {
    private val lastErrors = ConcurrentHashMap<String, String>()

    val audiusProvider: AudiusDiscoverProvider by lazy {
        if (primaryProvider is AudiusDiscoverProvider) primaryProvider
        else AudiusDiscoverProvider(
            httpClient = httpClient,
            apiHost = config.audiusApiHost,
            appName = config.appName,
            apiKey = config.audiusApiKey
        )
    }

    val jamendoProvider: JamendoDiscoverProvider by lazy {
        if (primaryProvider is JamendoDiscoverProvider) primaryProvider
        else JamendoDiscoverProvider(
            clientId = config.jamendoClientId,
            httpClient = httpClient
        )
    }

    val backendProxyProvider: BackendProxyDiscoverProvider? by lazy {
        if (primaryProvider is BackendProxyDiscoverProvider) primaryProvider
        else if (DiscoverUrlValidator.isSafeHttpsUrl(config.backendBaseUrl)) {
            BackendProxyDiscoverProvider(config.backendBaseUrl, httpClient)
        } else {
            null
        }
    }

    val soundCloudProvider: SoundCloudDiscoverProvider by lazy {
        SoundCloudDiscoverProvider(
            credential = config.soundCloudClientId,
            httpClient = httpClient
        )
    }

    val audiomackProvider: AudiomackDiscoverProvider by lazy {
        AudiomackDiscoverProvider(
            consumerKey = config.audiomackConsumerKey,
            httpClient = httpClient
        )
    }

    val spotifyProvider: SpotifyDiscoverProvider by lazy {
        SpotifyDiscoverProvider(
            accessToken = config.spotifyClientId,
            httpClient = httpClient
        )
    }

    fun recordError(providerId: String, message: String?) {
        val key = providerId.lowercase().trim()
        if (message.isNullOrBlank()) {
            lastErrors.remove(key)
        } else {
            lastErrors[key] = message
        }
    }

    fun clearError(providerId: String) {
        lastErrors.remove(providerId.lowercase().trim())
    }

    fun getLastError(providerId: String): String? = lastErrors[providerId.lowercase().trim()]

    fun findAudioProviderById(providerId: String): DiscoverMusicProvider? =
        when (providerId.lowercase().trim()) {
            AudiusDiscoverProvider.PROVIDER_ID -> audiusProvider
            JamendoDiscoverProvider.PROVIDER_ID -> jamendoProvider.takeIf { it.info.isConfigured }
            BackendProxyDiscoverProvider.PROVIDER_ID -> backendProxyProvider?.takeIf { it.info.isConfigured }
            SoundCloudDiscoverProvider.PROVIDER_ID -> soundCloudProvider.takeIf { it.info.isConfigured }
            AudiomackDiscoverProvider.PROVIDER_ID -> audiomackProvider.takeIf { it.info.isConfigured }
            SpotifyDiscoverProvider.PROVIDER_ID -> spotifyProvider.takeIf { it.info.isConfigured }
            else -> null
        }

    /** Returns every configured and user-enabled audio/metadata discovery provider. */
    fun activeSearchProviders(disabledProviderIds: Set<String>): List<DiscoverMusicProvider> {
        val disabled = disabledProviderIds.map { it.lowercase().trim() }.toSet()
        val ordered = mutableListOf<DiscoverMusicProvider>()
        val seen = HashSet<String>()

        fun addIfEligible(provider: DiscoverMusicProvider?) {
            if (provider == null) return
            val id = provider.info.id.lowercase()
            if (id == "unconfigured" || id.endsWith("_unconfigured")) return
            if (!provider.info.isConfigured || id in disabled) return
            if (seen.add(id)) ordered.add(provider)
        }

        addIfEligible(primaryProvider)
        addIfEligible(backendProxyProvider)
        addIfEligible(audiusProvider)
        addIfEligible(jamendoProvider)
        addIfEligible(soundCloudProvider)
        addIfEligible(audiomackProvider)
        addIfEligible(spotifyProvider)
        return ordered
    }

    /** Honest status snapshot for every supported Discover provider (shown in Sources sheet). */
    fun buildStatusList(disabledProviderIds: Set<String>): List<DiscoverProviderStatus> {
        val disabled = disabledProviderIds.map { it.lowercase().trim() }.toSet()
        val list = mutableListOf<DiscoverProviderStatus>()

        val backendConfigured = DiscoverUrlValidator.isSafeHttpsUrl(config.backendBaseUrl)
        if (backendConfigured) {
            list += statusFor(
                id = BackendProxyDiscoverProvider.PROVIDER_ID,
                displayName = "NOVA Backend Proxy",
                description = "Server-side HTTPS proxy for centralized provider keys & caching.",
                isConfigured = true,
                isEnabled = BackendProxyDiscoverProvider.PROVIDER_ID !in disabled,
                supportsAudioStreaming = true,
                supportsDownloads = true,
                setupInstructions = null
            )
        }

        list += statusFor(
            id = AudiusDiscoverProvider.PROVIDER_ID,
            displayName = "Audius",
            description = "Public artist-uploaded DRM-free music catalog (no API key required).",
            isConfigured = audiusProvider.info.isConfigured,
            isEnabled = AudiusDiscoverProvider.PROVIDER_ID !in disabled,
            supportsAudioStreaming = true,
            supportsDownloads = true,
            setupInstructions = null
        )

        val ytReady = isYouTubeConfigured()
        list += statusFor(
            id = "youtube",
            displayName = "YouTube",
            description = "Discovery & Moroccan rap music videos via official YouTube IFrame Player API.",
            isConfigured = ytReady,
            isEnabled = "youtube" !in disabled,
            supportsAudioStreaming = false,
            supportsDownloads = false,
            setupInstructions = if (!ytReady) "Configure YOUTUBE_API_KEY in env / local.properties to enable YouTube discovery." else null
        )

        list += statusFor(
            id = JamendoDiscoverProvider.PROVIDER_ID,
            displayName = "Jamendo",
            description = "Creative Commons & artist-authorized catalog with explicit download licenses.",
            isConfigured = jamendoProvider.info.isConfigured,
            isEnabled = JamendoDiscoverProvider.PROVIDER_ID !in disabled,
            supportsAudioStreaming = true,
            supportsDownloads = true,
            setupInstructions = jamendoProvider.info.setupInstructions
        )

        list += statusFor(
            id = SoundCloudDiscoverProvider.PROVIDER_ID,
            displayName = "SoundCloud",
            description = "Official SoundCloud API for permitted streams and artist tracks.",
            isConfigured = soundCloudProvider.info.isConfigured,
            isEnabled = SoundCloudDiscoverProvider.PROVIDER_ID !in disabled,
            supportsAudioStreaming = true,
            supportsDownloads = true,
            setupInstructions = soundCloudProvider.info.setupInstructions
        )

        list += statusFor(
            id = AudiomackDiscoverProvider.PROVIDER_ID,
            displayName = "Audiomack",
            description = "Optional partner API (requires official Audiomack API approval).",
            isConfigured = audiomackProvider.info.isConfigured,
            isEnabled = AudiomackDiscoverProvider.PROVIDER_ID !in disabled,
            supportsAudioStreaming = true,
            supportsDownloads = true,
            requiresApproval = true,
            setupInstructions = audiomackProvider.info.setupInstructions
        )

        list += statusFor(
            id = SpotifyDiscoverProvider.PROVIDER_ID,
            displayName = "Spotify",
            description = "Metadata-only catalog discovery (opens externally; never extracts audio).",
            isConfigured = spotifyProvider.info.isConfigured,
            isEnabled = SpotifyDiscoverProvider.PROVIDER_ID !in disabled,
            supportsAudioStreaming = false,
            supportsDownloads = false,
            metadataOnly = true,
            setupInstructions = spotifyProvider.info.setupInstructions
        )

        return list
    }

    private fun statusFor(
        id: String,
        displayName: String,
        description: String,
        isConfigured: Boolean,
        isEnabled: Boolean,
        supportsAudioStreaming: Boolean,
        supportsDownloads: Boolean,
        requiresApproval: Boolean = false,
        metadataOnly: Boolean = false,
        setupInstructions: String?
    ): DiscoverProviderStatus {
        val availability = when {
            !isEnabled -> DiscoverProviderAvailability.DISABLED
            !isConfigured && requiresApproval -> DiscoverProviderAvailability.APPROVAL_REQUIRED
            !isConfigured -> DiscoverProviderAvailability.NEEDS_CREDENTIALS
            metadataOnly -> DiscoverProviderAvailability.METADATA_ONLY
            else -> DiscoverProviderAvailability.READY
        }
        return DiscoverProviderStatus(
            id = id,
            displayName = displayName,
            description = description,
            availability = availability,
            isConfigured = isConfigured,
            isEnabled = isEnabled,
            supportsAudioStreaming = supportsAudioStreaming,
            supportsDownloads = supportsDownloads,
            requiresApproval = requiresApproval,
            setupInstructions = if (isEnabled) setupInstructions else null,
            lastError = getLastError(id)
        )
    }
}
