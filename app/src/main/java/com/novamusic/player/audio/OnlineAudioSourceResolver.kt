package com.novamusic.player.audio

import com.novamusic.player.data.discover.AudiomackDiscoverProvider
import com.novamusic.player.data.discover.AudiusDiscoverProvider
import com.novamusic.player.data.discover.BackendProxyDiscoverProvider
import com.novamusic.player.data.discover.DiscoverCategory
import com.novamusic.player.data.discover.DiscoverMusicProvider
import com.novamusic.player.data.discover.DiscoverProviderRegistry
import com.novamusic.player.data.discover.DiscoverSearchScope
import com.novamusic.player.data.discover.DiscoverTrack
import com.novamusic.player.data.discover.DiscoverUrlValidator
import com.novamusic.player.data.discover.JamendoDiscoverProvider
import com.novamusic.player.data.discover.SoundCloudDiscoverProvider
import com.novamusic.player.data.model.Song
import com.novamusic.player.data.youtube.YOUTUBE_PROVIDER_ID
import com.novamusic.player.data.youtube.YouTubeUrlBuilder
import com.novamusic.player.data.youtube.YouTubeVideoItem
import kotlinx.coroutines.CancellationException
import kotlin.math.abs

/**
 * Normalized metadata describing a discovered track whose audio needs to be resolved
 * from a licensed, direct-streaming provider.
 *
 * YouTube Data API v3 only returns metadata (title, channel, thumbnail, duration).
 * It never supplies direct audio stream URLs, and NOVA MUSIC never extracts YouTube audio.
 */
data class TrackAudioQuery(
    val title: String,
    val artist: String,
    val sourceProviderId: String,
    val externalId: String,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val externalWatchUrl: String? = null
) {
    companion object {
        fun fromYouTube(item: YouTubeVideoItem): TrackAudioQuery = TrackAudioQuery(
            title = item.title.trim(),
            artist = item.channelTitle.trim(),
            sourceProviderId = YOUTUBE_PROVIDER_ID,
            externalId = item.videoId.trim(),
            durationMs = item.durationMs.coerceAtLeast(0L),
            artworkUrl = item.thumbnailUrl?.takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) },
            externalWatchUrl = item.watchUrl.takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                ?: YouTubeUrlBuilder.watchUrl(item.videoId)
        )
    }
}

/**
 * Transparent status of each licensed streaming provider and the exact credential
 * or approval required to unlock it.
 */
data class ProviderCredentialRequirement(
    val providerId: String,
    val displayName: String,
    val envOrPropertyName: String,
    val isConfigured: Boolean,
    val requiresApproval: Boolean = false,
    val note: String
)

sealed interface AudioSourceResolution {
    data class PlayableStream(
        val track: DiscoverTrack,
        val song: Song,
        val providerId: String,
        val providerDisplayName: String,
        val licenseNote: String
    ) : AudioSourceResolution

    data class Unavailable(
        val query: TrackAudioQuery,
        val reason: String,
        val missingCredentials: List<ProviderCredentialRequirement>,
        val externalWatchUrl: String?
    ) : AudioSourceResolution
}

/**
 * Contract for resolving direct, licensed HTTPS audio streams for Media3 ExoPlayer.
 * Implementations MUST never extract YouTube audio, bypass DRM, or invent stream URLs.
 */
interface OnlineAudioSourceResolver {
    suspend fun resolve(query: TrackAudioQuery): AudioSourceResolution
    fun getProviderRequirements(): List<ProviderCredentialRequirement>
}

/**
 * Pure JVM-testable scoring logic ensuring NOVA MUSIC only streams a licensed track
 * when the title and artist genuinely match the requested discovery metadata.
 */
object AudioMatchScorer {

    data class ParsedTrackQuery(
        val cleanArtist: String,
        val cleanTitle: String,
        val rawCleanTitle: String
    )

    private val NOISE_BRACKET_REGEX = Regex(
        """[\(\[\{]\s*([^)\]}]*(official|video|audio|lyric|lyrics|visualizer|clip\s*officiel|clip|mv|hd|4k|8k|remaster|prod\.?|directed|hq|full\s*song|explicit|clean|version)[^)\]}]*)\s*[\)\]\}]""",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_NOISE_REGEX = Regex(
        """\b(official\s+(music\s+)?video|official\s+audio|clip\s+officiel|lyric\s+video|lyrics|visualizer|4k|hd|vevo|topic)\b""",
        RegexOption.IGNORE_CASE
    )
    private val FEAT_REGEX = Regex("""\b(ft\.?|feat\.?|featuring)\b.*$""", RegexOption.IGNORE_CASE)
    private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}\s]""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    private val STOP_WORDS = setOf(
        "the", "a", "an", "and", "of", "in", "on", "to", "for", "with", "my",
        "official", "video", "audio", "music", "clip", "officiel", "topic", "channel", "records"
    )

    fun parseQuery(rawTitle: String, rawArtist: String): ParsedTrackQuery {
        val stripped = stripNoise(rawTitle)
        val cleanedChannel = stripChannelSuffix(rawArtist)
        val dashParts = stripped.split(Regex("""\s*[-–—|]\s*"""), limit = 2)
        return if (dashParts.size == 2 && dashParts[0].isNotBlank() && dashParts[1].isNotBlank()) {
            ParsedTrackQuery(
                cleanArtist = stripNoise(dashParts[0]).ifBlank { cleanedChannel },
                cleanTitle = stripNoise(dashParts[1]).ifBlank { stripped },
                rawCleanTitle = stripped
            )
        } else {
            ParsedTrackQuery(
                cleanArtist = cleanedChannel,
                cleanTitle = stripped,
                rawCleanTitle = stripped
            )
        }
    }

    fun buildSearchTerms(query: TrackAudioQuery): List<String> {
        val parsed = parseQuery(query.title, query.artist)
        val primary = listOf(parsed.cleanArtist, parsed.cleanTitle)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        val titleOnly = parsed.cleanTitle.trim()
        val fallbackRaw = parsed.rawCleanTitle.trim()
        return listOf(primary, titleOnly, fallbackRaw)
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase() }
    }

    fun isPlayableHttpsStream(url: String?): Boolean {
        val trimmed = url?.trim().orEmpty()
        return trimmed.startsWith("https://", ignoreCase = true) && trimmed.length > 10
    }

    /**
     * Returns a normalized confidence score in `0.0..1.0`, or `0.0` if the candidate
     * lacks a safe HTTPS stream URL or fails minimum title similarity.
     */
    fun scoreCandidate(query: TrackAudioQuery, candidate: DiscoverTrack): Double {
        if (!isPlayableHttpsStream(candidate.streamUrl)) return 0.0
        if (candidate.providerId.equals(YOUTUBE_PROVIDER_ID, ignoreCase = true)) return 0.0
        if (candidate.providerId.equals("spotify", ignoreCase = true)) return 0.0

        val parsed = parseQuery(query.title, query.artist)
        val candidateTitle = stripNoise(candidate.title)
        val candidateArtist = stripChannelSuffix(candidate.artist)

        val titleTokens = tokenize(parsed.cleanTitle)
        val rawTitleTokens = tokenize(parsed.rawCleanTitle)
        val candidateTitleTokens = tokenize(candidateTitle)
        if (titleTokens.isEmpty() || candidateTitleTokens.isEmpty()) return 0.0

        val titleScore = maxOf(
            tokenOverlapScore(titleTokens, candidateTitleTokens),
            tokenOverlapScore(rawTitleTokens, tokenize(candidateTitle)) * 0.92
        )
        if (titleScore < MIN_TITLE_SCORE) return 0.0

        val queryArtistTokens = tokenize(parsed.cleanArtist)
        val channelTokens = tokenize(stripChannelSuffix(query.artist))
        val candidateArtistTokens = tokenize(candidateArtist)
        val artistScore = maxOf(
            tokenOverlapScore(queryArtistTokens, candidateArtistTokens),
            tokenOverlapScore(channelTokens, candidateArtistTokens),
            // Sometimes the uploader name contains the artist alongside label metadata
            tokenOverlapScore(queryArtistTokens, tokenize("$candidateArtist $candidateTitle")) * 0.78
        )

        // Duration sanity penalty when both tracks report a meaningful duration (>10s)
        var durationFactor = 1.0
        if (query.durationMs > 10_000L && candidate.durationMs > 10_000L) {
            val deltaRatio = abs(query.durationMs - candidate.durationMs).toDouble() /
                maxOf(query.durationMs, candidate.durationMs).toDouble()
            durationFactor = when {
                deltaRatio <= 0.15 -> 1.0
                deltaRatio <= 0.30 -> 0.92
                deltaRatio <= 0.45 -> 0.80
                else -> 0.50
            }
        }

        val combined = (titleScore * 0.62 + artistScore * 0.38) * durationFactor
        return combined.coerceIn(0.0, 1.0)
    }

    fun selectBestMatch(
        query: TrackAudioQuery,
        candidates: List<DiscoverTrack>
    ): DiscoverTrack? {
        var best: DiscoverTrack? = null
        var bestScore = 0.0
        for (candidate in candidates) {
            val score = scoreCandidate(query, candidate)
            if (score >= MIN_ACCEPT_SCORE && score > bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
    }

    private fun stripNoise(raw: String): String =
        raw.replace(NOISE_BRACKET_REGEX, " ")
            .replace(FEAT_REGEX, " ")
            .replace(TRAILING_NOISE_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()

    private fun stripChannelSuffix(raw: String): String =
        raw.replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*(VEVO|Official|Music|Records|Entertainment)$""", RegexOption.IGNORE_CASE), "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()

    private fun tokenize(raw: String): Set<String> =
        NON_ALNUM_REGEX.replace(raw.lowercase(), " ")
            .split(WHITESPACE_REGEX)
            .map { it.trim() }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .toSet()

    private fun tokenOverlapScore(queryTokens: Set<String>, candidateTokens: Set<String>): Double {
        if (queryTokens.isEmpty() || candidateTokens.isEmpty()) return 0.0
        val overlap = queryTokens.count { it in candidateTokens }
        if (overlap == 0) return 0.0
        val recall = overlap.toDouble() / queryTokens.size.toDouble()
        val precision = overlap.toDouble() / candidateTokens.size.toDouble()
        return (recall * 0.68 + precision * 0.32).coerceIn(0.0, 1.0)
    }

    const val MIN_TITLE_SCORE = 0.65
    const val MIN_ACCEPT_SCORE = 0.72
}

/**
 * Pure JVM-testable backoff policy for transient Media3 online streaming network errors.
 */
object StreamingRetryPolicy {
    const val MAX_AUTO_RETRIES = 3

    // Numeric constants match androidx.media3.common.PlaybackException IO codes
    // so this helper remains directly unit-testable on the JVM without Android stubs.
    private const val ERROR_CODE_IO_UNSPECIFIED = 2000
    private const val ERROR_CODE_IO_NETWORK_CONNECTION_FAILED = 2001
    private const val ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT = 2002

    fun isRecoverableIoError(errorCode: Int): Boolean =
        errorCode == ERROR_CODE_IO_UNSPECIFIED ||
            errorCode == ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            errorCode == ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT

    fun retryDelayMs(attempt: Int): Long = when {
        attempt <= 1 -> 1_500L
        attempt == 2 -> 3_000L
        else -> 6_000L
    }
}

/**
 * Production resolver backed by [DiscoverProviderRegistry].
 * Strictly queries configured, DRM-free / licensed streaming providers only.
 * Never extracts YouTube audio or fabricates placeholder URLs.
 */
class LicensedAudioSourceResolver(
    private val providerRegistry: DiscoverProviderRegistry,
    private val disabledProviderIdsProvider: () -> Set<String> = { emptySet() }
) : OnlineAudioSourceResolver {

    override fun getProviderRequirements(): List<ProviderCredentialRequirement> {
        val statuses = providerRegistry.buildStatusList(disabledProviderIdsProvider())
        return statuses
            .filter { it.id != YOUTUBE_PROVIDER_ID && it.id != "spotify" }
            .map { status ->
                val envName = when (status.id) {
                    BackendProxyDiscoverProvider.PROVIDER_ID -> "NOVA_DISCOVER_BACKEND_URL"
                    AudiusDiscoverProvider.PROVIDER_ID -> "None required (public DRM-free API)"
                    JamendoDiscoverProvider.PROVIDER_ID -> "NOVA_JAMENDO_CLIENT_ID"
                    SoundCloudDiscoverProvider.PROVIDER_ID -> "SOUNDCLOUD_CLIENT_ID"
                    AudiomackDiscoverProvider.PROVIDER_ID -> "AUDIOMACK_CONSUMER_KEY"
                    else -> status.id.uppercase()
                }
                ProviderCredentialRequirement(
                    providerId = status.id,
                    displayName = status.displayName,
                    envOrPropertyName = envName,
                    isConfigured = status.isConfigured,
                    requiresApproval = status.requiresApproval,
                    note = status.setupInstructions ?: status.description
                )
            }
    }

    override suspend fun resolve(query: TrackAudioQuery): AudioSourceResolution {
        if (PlaybackSourcePolicy.isYouTubeSource(query.sourceProviderId)) {
            return AudioSourceResolution.Unavailable(
                query = query,
                reason = "YouTube tracks play through the official YouTube player rather than the direct-audio resolver.",
                missingCredentials = emptyList(),
                externalWatchUrl = query.externalWatchUrl
            )
        }

        val requirements = getProviderRequirements()
        val missing = requirements.filterNot { it.isConfigured }
        val disabled = disabledProviderIdsProvider().map { it.lowercase().trim() }.toSet()

        val candidateProviders: List<DiscoverMusicProvider> = buildList {
            providerRegistry.backendProxyProvider?.takeIf {
                it.info.isConfigured && it.info.id !in disabled
            }?.let(this::add)
            providerRegistry.audiusProvider.takeIf {
                it.info.isConfigured && it.info.id !in disabled
            }?.let(this::add)
            providerRegistry.jamendoProvider.takeIf {
                it.info.isConfigured && it.info.id !in disabled
            }?.let(this::add)
            providerRegistry.soundCloudProvider.takeIf {
                it.info.isConfigured && it.info.id !in disabled
            }?.let(this::add)
            providerRegistry.audiomackProvider.takeIf {
                it.info.isConfigured && it.info.id !in disabled
            }?.let(this::add)
        }

        if (candidateProviders.isEmpty()) {
            return AudioSourceResolution.Unavailable(
                query = query,
                reason = "No authorized direct-audio streaming provider is currently enabled for this track.",
                missingCredentials = missing,
                externalWatchUrl = query.externalWatchUrl
            )
        }

        val searchTerms = AudioMatchScorer.buildSearchTerms(query)
        val providerErrors = mutableListOf<String>()

        for (provider in candidateProviders) {
            for (term in searchTerms) {
                try {
                    val page = provider.searchTracks(
                        query = term,
                        category = DiscoverCategory.ALL,
                        limit = 10,
                        offset = 0
                    )
                    val matched = AudioMatchScorer.selectBestMatch(query, page.items)
                    if (matched != null) {
                        providerRegistry.clearError(provider.info.id)
                        val enrichedTrack = matched.copy(
                            artworkUrl = matched.artworkUrl?.takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }
                                ?: query.artworkUrl
                        )
                        val song = enrichedTrack.toSong(localFilePath = null)
                        return AudioSourceResolution.PlayableStream(
                            track = enrichedTrack,
                            song = song,
                            providerId = provider.info.id,
                            providerDisplayName = provider.info.displayName,
                            licenseNote = matched.licenseLabel?.takeIf { it.isNotBlank() }
                                ?: provider.info.attributionText
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    val msg = "${provider.info.displayName}: ${t.message ?: "request failed"}"
                    providerErrors += msg
                    providerRegistry.recordError(provider.info.id, t.message)
                    break
                }
            }
        }

        val errorSuffix = if (providerErrors.isNotEmpty()) {
            " (Provider errors: ${providerErrors.joinToString("; ")})"
        } else {
            ""
        }
        return AudioSourceResolution.Unavailable(
            query = query,
            reason = "No matching authorized direct audio stream was found for \"${query.title}\".$errorSuffix",
            missingCredentials = missing,
            externalWatchUrl = query.externalWatchUrl
        )
    }
}
