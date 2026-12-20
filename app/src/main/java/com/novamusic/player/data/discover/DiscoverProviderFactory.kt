package com.novamusic.player.data.discover

/**
 * Selects the active [DiscoverMusicProvider] based on environment/Gradle BuildConfig values
 * without embedding any private API keys inside the Android source code.
 */
object DiscoverProviderFactory {

    fun create(
        config: DiscoverProviderConfig,
        httpClient: DiscoverHttpClient
    ): DiscoverMusicProvider {
        val mode = config.preferredProvider.trim().lowercase().ifBlank { "auto" }
        return when (mode) {
            "none", "disabled" -> UnconfiguredDiscoverProvider()
            "backend" -> {
                if (DiscoverUrlValidator.isSafeHttpsUrl(config.backendBaseUrl)) {
                    BackendProxyDiscoverProvider(config.backendBaseUrl, httpClient)
                } else {
                    UnconfiguredDiscoverProvider(
                        DiscoverProviderInfo(
                            id = "unconfigured",
                            displayName = "Backend Proxy Missing",
                            attributionText = "Set NOVA_DISCOVER_BACKEND_URL to an HTTPS backend endpoint.",
                            requiresUserApiKey = true,
                            isConfigured = false,
                            setupInstructions = "Configure NOVA_DISCOVER_BACKEND_URL via Gradle property or environment variable."
                        )
                    )
                }
            }
            "jamendo" -> {
                if (config.jamendoClientId.isNotBlank()) {
                    JamendoDiscoverProvider(config.jamendoClientId, httpClient)
                } else {
                    UnconfiguredDiscoverProvider(
                        DiscoverProviderInfo(
                            id = "jamendo_unconfigured",
                            displayName = "Jamendo Not Configured",
                            attributionText = "Set NOVA_JAMENDO_CLIENT_ID to enable Jamendo v3.0 catalog.",
                            requiresUserApiKey = true,
                            isConfigured = false,
                            setupInstructions = "Get a free client_id at developer.jamendo.com and pass NOVA_JAMENDO_CLIENT_ID."
                        )
                    )
                }
            }
            "audius" -> {
                AudiusDiscoverProvider(
                    httpClient = httpClient,
                    apiHost = config.audiusApiHost,
                    appName = config.appName,
                    apiKey = config.audiusApiKey
                )
            }
            else -> {
                // Auto priority:
                // 1. Server-side HTTPS backend proxy (keeps all secrets off-device)
                // 2. Jamendo v3.0 if NOVA_JAMENDO_CLIENT_ID is supplied
                // 3. Official public Audius Open Music API v1 (no secret key required for public reads)
                when {
                    DiscoverUrlValidator.isSafeHttpsUrl(config.backendBaseUrl) ->
                        BackendProxyDiscoverProvider(config.backendBaseUrl, httpClient)
                    config.jamendoClientId.isNotBlank() ->
                        JamendoDiscoverProvider(config.jamendoClientId, httpClient)
                    DiscoverUrlValidator.isSafeHttpsUrl(config.audiusApiHost) ->
                        AudiusDiscoverProvider(
                            httpClient = httpClient,
                            apiHost = config.audiusApiHost,
                            appName = config.appName,
                            apiKey = config.audiusApiKey
                        )
                    else -> UnconfiguredDiscoverProvider()
                }
            }
        }
    }
}
