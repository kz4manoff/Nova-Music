package com.novamusic.player.data.youtube

import com.novamusic.player.data.model.Song
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min

/**
 * Pure JVM-testable matcher and query planner that resolves the exact **official music video**
 * for a playing track using YouTube Data API v3 metadata.
 *
 * Strict guarantees:
 * - Never returns covers, karaoke, reactions, tutorials, interviews, fan uploads, slowed/reverb,
 *   or unrelated songs that happen to share a title with a different artist.
 * - Rejects non-embeddable, non-public, upcoming, and live streams (unless the track itself is live).
 * - Prioritizes official artist channels, VEVO channels, and verified record-label channels.
 * - Returns `null` when confidence is insufficient so NOVA keeps the album cover background.
 */
object OfficialMusicVideoMatcher {

    private val ISRC_REGEX = Regex("^[A-Z]{2}[A-Z0-9]{3}\\d{2}\\d{5}$")
    private val GENERIC_ARTIST_TOKENS = setOf(
        "unknown", "unknown artist", "various artists", "various", "va", "youtube", "artist"
    )
    private val GENERIC_ALBUM_TOKENS = setOf(
        "unknown", "unknown album", "youtube", "single", "singles"
    )
    private val TITLE_FEAT_REGEX = Regex(
        "\\s*[\\(\\[]\\s*(?:feat\\.?|ft\\.?|featuring|with)\\s+[^\\)\\]]+[\\)\\]]|\\s+(?:feat\\.?|ft\\.?|featuring)\\s+.*$",
        RegexOption.IGNORE_CASE
    )
    private val TITLE_BRACKET_NOISE_REGEX = Regex(
        "\\s*[\\(\\[]\\s*(?:official\\s*(?:music\\s*)?(?:video|mv|audio|visualizer|lyric(?:s)?\\s*video|clip)|clip\\s*officiel|vid[eé]o\\s*officiel|audio\\s*officiel|4k|hd|hq|remastered(?:\\s+\\d{4})?|explicit|clean|prod\\.?[^\\)\\]]*)[\\)\\]]",
        RegexOption.IGNORE_CASE
    )
    private val MULTI_ARTIST_SPLIT_REGEX = Regex(
        "\\s*(?:,|&|/|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bx\\b|\\band\\b)\\s*",
        RegexOption.IGNORE_CASE
    )
    private val OFFICIAL_MV_CUE_REGEX = Regex(
        "\\b(?:official\\s+music\\s+video|official\\s+video|official\\s+mv|clip\\s+officiel|vid[eé]o\\s+officiel|music\\s+video)\\b",
        RegexOption.IGNORE_CASE
    )
    private val OFFICIAL_AUDIO_ONLY_REGEX = Regex(
        "\\b(?:official\\s+audio|official\\s+lyric(?:s)?\\s+video|lyric(?:s)?\\s+video|audio\\s+officiel|auto-generated\\s+by\\s+youtube)\\b",
        RegexOption.IGNORE_CASE
    )
    private val VISUALIZER_REGEX = Regex("\\b(?:official\\s+)?visualizer\\b", RegexOption.IGNORE_CASE)

    // Hard-rejected unless the track's own title explicitly contains the same marker
    private val CONDITIONAL_VARIANT_MARKERS = listOf(
        "remix" to Regex("\\bremix(?:es|ed)?\\b", RegexOption.IGNORE_CASE),
        "live" to Regex("\\blive\\b|\\bunplugged\\b|\\bconcert\\b", RegexOption.IGNORE_CASE),
        "acoustic" to Regex("\\bacoustic\\b|\\bacoustique\\b", RegexOption.IGNORE_CASE),
        "instrumental" to Regex("\\binstrumental\\b", RegexOption.IGNORE_CASE),
        "slowed" to Regex("\\bslowed\\b|\\breverb\\b", RegexOption.IGNORE_CASE),
        "sped up" to Regex("\\bsped\\s+up\\b|\\bspeed\\s+up\\b|\\bnightcore\\b", RegexOption.IGNORE_CASE),
        "demo" to Regex("\\bdemo\\b", RegexOption.IGNORE_CASE),
        "extended" to Regex("\\bextended\\b", RegexOption.IGNORE_CASE),
        "acapella" to Regex("\\ba\\s*capp?ella\\b", RegexOption.IGNORE_CASE)
    )

    // Always rejected for official music video backgrounds
    private val ALWAYS_REJECT_TITLE_REGEX = Regex(
        "\\b(?:cover|karaoke|karaok[eé]|tribute|parody|reaction|reacts|tutorial|how\\s+to|lesson|interview|podcast|review|explained|breakdown|behind\\s+the\\s+scenes|making\\s+of|teaser|snippet|trailer|8d\\s+audio|bass\\s+boosted|fan\\s*-?made|unofficial|amv|gmv|tik\\s*tok|whatsapp\\s+status|ringtone|hour\\s+loop|1\\s+hour|10\\s+hours|full\\s+album|playlist|compilation|mashup)\\b",
        RegexOption.IGNORE_CASE
    )

    private val VERIFIED_LABEL_TOKENS = listOf(
        "sony music", "universal music", "warner music", "warner records",
        "atlantic records", "republic records", "def jam", "interscope",
        "columbia records", "rca records", "capitol records", "capitol music",
        "island records", "epic records", "parlophone", "polydor",
        "spinnin' records", "spinnin records", "ultra music", "xl recordings",
        "4ad", "sub pop", "stones throw", "top dawg", "ovo sound", "cactus jack",
        "dreamville", "roc nation", "quality control", "because music", "rec. 118",
        "rec 118", "play two", "panenka music", "wati b", "virgin records",
        "arista records", "elektra", "motown", "geffen", "emi", "bmg", "vevo",
        "fueled by ramen", "dirty hit", "monstercat", "armada music", "revealed recordings",
        "stmpd rcrds", "ninja tune", "domino recording", "matador records",
        "empire", "alright", "rotana", "anghami", "mazzika", "free music"
    )

    private val STOP_WORDS = setOf(
        "the", "a", "an", "of", "in", "on", "at", "to", "for", "and", "or",
        "de", "du", "la", "le", "les", "et", "en", "el", "al", "feat", "ft", "with"
    )

    private const val MIN_CONFIDENCE_SCORE = 68.0
    private const val MAX_VIDEO_DURATION_OVERRUN_MS = 165_000L // allow ~2m45s cinematic intro/outro
    private const val MAX_VIDEO_DURATION_UNDERRUN_MS = 35_000L

    data class TrackLookupInput(
        val title: String,
        val artist: String,
        val album: String? = null,
        val isrc: String? = null,
        val durationMs: Long = 0L
    ) {
        val cleanIsrc: String?
            get() = isrc?.trim()?.uppercase()?.replace("-", "")?.takeIf { ISRC_REGEX.matches(it) }

        val hasUsableArtist: Boolean
            get() {
                val norm = YouTubeSearchEngine.normalize(artist)
                return norm.isNotBlank() && norm !in GENERIC_ARTIST_TOKENS
            }

        val hasUsableAlbum: Boolean
            get() {
                val norm = YouTubeSearchEngine.normalize(album.orEmpty())
                return norm.isNotBlank() && norm !in GENERIC_ALBUM_TOKENS
            }
    }

    fun buildCacheKey(input: TrackLookupInput): String {
        val normIsrc = input.cleanIsrc.orEmpty()
        if (normIsrc.isNotEmpty()) {
            return "isrc:$normIsrc"
        }
        val normArtist = YouTubeSearchEngine.normalize(primaryArtist(input.artist))
        val normTitle = YouTubeSearchEngine.normalize(cleanTrackTitle(input.title))
        val normAlbum = if (input.hasUsableAlbum) YouTubeSearchEngine.normalize(input.album.orEmpty()) else ""
        return "track:$normArtist|$normTitle|$normAlbum"
    }

    fun fromSong(song: Song): TrackLookupInput = TrackLookupInput(
        title = song.title,
        artist = song.artist,
        album = song.album,
        isrc = song.isrc,
        durationMs = song.durationMs
    )

    /**
     * Builds up to 3 prioritized, quota-conscious YouTube Data API v3 queries:
     * 1. Exact ISRC (when valid 12-char ISRC is present)
     * 2. Track title + Artist + "official music video"
     * 3. Track title + Artist + Album + "official music video" (fallback when album metadata exists)
     */
    fun buildLookupQueries(input: TrackLookupInput): List<Pair<String, Boolean>> {
        val cleanTitle = cleanTrackTitle(input.title)
        if (cleanTitle.isBlank()) return emptyList()
        if (!input.hasUsableArtist && input.cleanIsrc == null) return emptyList()

        val queries = mutableListOf<Pair<String, Boolean>>()
        val isrc = input.cleanIsrc
        if (isrc != null) {
            queries.add(isrc to true)
        }
        val artistPart = if (input.hasUsableArtist) primaryArtist(input.artist) else ""
        val primaryQuery = listOf(artistPart, cleanTitle, "official music video")
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (primaryQuery.isNotBlank()) {
            queries.add(primaryQuery to false)
        }
        if (input.hasUsableAlbum && artistPart.isNotBlank()) {
            val albumClean = input.album.orEmpty().trim()
            if (!YouTubeSearchEngine.normalize(albumClean).equals(YouTubeSearchEngine.normalize(cleanTitle), ignoreCase = true)) {
                queries.add("$artistPart $cleanTitle $albumClean official music video" to false)
            }
        }
        return queries.distinctBy { it.first.lowercase() }
    }

    fun verifyAndSelectBestMatch(
        input: TrackLookupInput,
        candidates: List<YouTubeVideoItem>,
        matchedByIsrcIds: Set<String> = emptySet()
    ): OfficialMusicVideoMatch? {
        if (candidates.isEmpty()) return null

        val cleanTitle = cleanTrackTitle(input.title)
        val normTitle = YouTubeSearchEngine.normalize(cleanTitle)
        if (normTitle.isBlank()) return null

        val artistCandidates = splitArtists(input.artist)
            .filter { it.isNotBlank() && YouTubeSearchEngine.normalize(it) !in GENERIC_ARTIST_TOKENS }
        val isrcLookup = input.cleanIsrc != null && matchedByIsrcIds.isNotEmpty()
        if (artistCandidates.isEmpty() && !isrcLookup) return null

        val titleTokens = significantTokens(normTitle)
        val normRawTitle = YouTubeSearchEngine.normalize(input.title)

        var bestMatch: OfficialMusicVideoMatch? = null

        for (item in candidates) {
            val viaIsrc = item.videoId in matchedByIsrcIds
            val scored = evaluateCandidate(
                input = input,
                cleanTitle = cleanTitle,
                normTitle = normTitle,
                normRawTitle = normRawTitle,
                titleTokens = titleTokens,
                artistCandidates = artistCandidates,
                item = item,
                matchedByIsrc = viaIsrc
            ) ?: continue

            if (bestMatch == null || scored.matchScore > bestMatch.matchScore) {
                bestMatch = scored
            }
        }

        return bestMatch?.takeIf { it.matchScore >= MIN_CONFIDENCE_SCORE }
    }

    private fun evaluateCandidate(
        input: TrackLookupInput,
        cleanTitle: String,
        normTitle: String,
        normRawTitle: String,
        titleTokens: Set<String>,
        artistCandidates: List<String>,
        item: YouTubeVideoItem,
        matchedByIsrc: Boolean
    ): OfficialMusicVideoMatch? {
        if (!YouTubeUrlBuilder.isValidVideoId(item.videoId)) return null
        if (item.kind.isNotBlank() && !item.kind.equals("youtube#video", ignoreCase = true)) return null
        if (item.embeddable == false) return null
        if (item.privacyStatus.isNotBlank() && !item.privacyStatus.equals("public", ignoreCase = true)) return null

        val broadcast = item.liveBroadcastContent.trim().lowercase()
        val trackWantsLive = Regex("\\blive\\b|\\bunplugged\\b|\\bconcert\\b", RegexOption.IGNORE_CASE).containsMatchIn(input.title)
        if (broadcast == "upcoming" || (broadcast == "live" && !trackWantsLive)) return null

        val rawVideoTitle = item.title.trim()
        if (rawVideoTitle.isEmpty()) return null

        // Always reject non-music/fan-made/cover/reaction/karaoke/lyric spam
        if (ALWAYS_REJECT_TITLE_REGEX.containsMatchIn(rawVideoTitle)) return null

        // Reject mismatched version variants (e.g., remix/live/acoustic/slowed when track isn't that variant)
        for ((_, regex) in CONDITIONAL_VARIANT_MARKERS) {
            val videoHasMarker = regex.containsMatchIn(rawVideoTitle)
            val trackHasMarker = regex.containsMatchIn(input.title)
            if (videoHasMarker && !trackHasMarker) return null
        }

        // Strict duration compatibility check (when both durations are known)
        if (input.durationMs > 0L && item.durationMs > 0L) {
            val diff = item.durationMs - input.durationMs
            if (diff < -MAX_VIDEO_DURATION_UNDERRUN_MS) return null
            if (diff > MAX_VIDEO_DURATION_OVERRUN_MS) return null
            if (item.durationMs > input.durationMs * 2.2 && diff > 90_000L) return null
        }

        val normVideoTitle = YouTubeSearchEngine.normalize(rawVideoTitle)
        val normStrippedVideoTitle = YouTubeSearchEngine.normalize(stripVideoTitleNoise(rawVideoTitle))
        val normChannel = YouTubeSearchEngine.normalize(item.channelTitle)
        val normChannelCore = YouTubeSearchEngine.normalize(stripChannelSuffix(item.channelTitle))
        val normDesc = YouTubeSearchEngine.normalize(item.description.take(400))

        // 1. Verify TRACK TITLE match strictly
        val titleScore = scoreTitleMatch(
            normTrackTitle = normTitle,
            normRawTrackTitle = normRawTitle,
            trackTitleTokens = titleTokens,
            normVideoTitle = normVideoTitle,
            normStrippedVideoTitle = normStrippedVideoTitle,
            artistCandidates = artistCandidates
        ) ?: return null

        // 2. Verify ARTIST match strictly (prevents different artists with the same song title!)
        val artistMatch = evaluateArtistMatch(
            artistCandidates = artistCandidates,
            normChannel = normChannel,
            normChannelCore = normChannelCore,
            normVideoTitle = normVideoTitle,
            normDesc = normDesc,
            rawChannel = item.channelTitle
        )

        if (!artistMatch.matched && !matchedByIsrc) {
            return null
        }

        // 3. Official channel / verified label detection
        val isVevo = item.channelTitle.contains("VEVO", ignoreCase = true)
        val isTopic = YouTubeSearchEngine.isTopicChannel(item.channelTitle)
        val isVerifiedLabel = isVerifiedLabelChannel(item.channelTitle)
        val isOfficialArtistChannel = artistMatch.inChannel &&
            (isVevo || isTopic || normChannelCore == YouTubeSearchEngine.normalize(primaryArtist(input.artist)) ||
                item.channelTitle.contains("Official", ignoreCase = true) ||
                item.channelTitle.contains("Officiel", ignoreCase = true))
        val isOfficialChannel = isOfficialArtistChannel || isVevo || isVerifiedLabel

        // 4. Reject pure non-music category unless official artist/label/VEVO channel
        if (item.categoryId.isNotBlank() && item.categoryId != "10" && !isOfficialChannel && !OFFICIAL_MV_CUE_REGEX.containsMatchIn(rawVideoTitle)) {
            return null
        }

        // 5. Compute weighted confidence score
        var score = titleScore + artistMatch.bonus

        if (matchedByIsrc) score += 45.0
        if (isOfficialArtistChannel) score += 32.0
        if (isVevo) score += 28.0
        if (isVerifiedLabel) score += 24.0
        if (isTopic) score -= 18.0 // Topic uploads are static album covers, not music videos

        val hasOfficialMvCue = OFFICIAL_MV_CUE_REGEX.containsMatchIn(rawVideoTitle)
        val hasAudioOnlyCue = OFFICIAL_AUDIO_ONLY_REGEX.containsMatchIn(rawVideoTitle)
        val hasVisualizerCue = VISUALIZER_REGEX.containsMatchIn(rawVideoTitle)

        when {
            hasOfficialMvCue -> score += 30.0
            hasVisualizerCue && !hasAudioOnlyCue -> score += 4.0
            hasAudioOnlyCue && !hasOfficialMvCue -> {
                // Static official audio/lyric videos are not music videos unless ISRC-verified & nothing else exists
                return null
            }
        }

        // Slight penalty if neither official video cue nor official artist/label channel
        if (!hasOfficialMvCue && !isOfficialChannel) {
            score -= 22.0
        }

        // Album confirmation bonus (weak positive signal)
        if (input.hasUsableAlbum) {
            val normAlbum = YouTubeSearchEngine.normalize(input.album.orEmpty())
            if (normAlbum.length >= 3 && (normDesc.contains(normAlbum) || normVideoTitle.contains(normAlbum))) {
                score += 6.0
            }
        }

        // Popularity tiebreaker (capped so popularity never overrides identity matching)
        if (item.viewCount > 0L) {
            score += min(12.0, log10(item.viewCount.toDouble() + 1.0) * 1.4)
        }

        // Reject low-confidence candidates cleanly so album cover stays
        if (score < MIN_CONFIDENCE_SCORE) return null

        return OfficialMusicVideoMatch(
            videoId = item.videoId,
            title = item.title,
            channelTitle = item.channelTitle,
            channelId = item.channelId,
            thumbnailUrl = item.thumbnailUrl,
            durationMs = item.durationMs,
            matchScore = score,
            isOfficialChannel = isOfficialChannel,
            isVerifiedLabel = isVerifiedLabel,
            matchedByIsrc = matchedByIsrc
        )
    }

    private data class ArtistMatchResult(
        val matched: Boolean,
        val inChannel: Boolean,
        val bonus: Double
    )

    private fun evaluateArtistMatch(
        artistCandidates: List<String>,
        normChannel: String,
        normChannelCore: String,
        normVideoTitle: String,
        normDesc: String,
        rawChannel: String
    ): ArtistMatchResult {
        if (artistCandidates.isEmpty()) return ArtistMatchResult(matched = false, inChannel = false, bonus = 0.0)

        var inChannel = false
        var inTitle = false
        var bonus = 0.0

        for (candidate in artistCandidates) {
            val normArtist = YouTubeSearchEngine.normalize(candidate)
            if (normArtist.isBlank()) continue
            val compactArtist = normArtist.replace(" ", "")
            val compactChannel = normChannelCore.replace(" ", "")

            // Exact or VEVO channel match (e.g. "TaylorSwiftVEVO" -> "taylorswiftvevo")
            val channelExact = normChannelCore == normArtist ||
                (compactArtist.length >= 3 && (compactChannel == compactArtist || compactChannel == "${compactArtist}vevo")) ||
                containsWordSequence(normChannel, normArtist)
            val titleExact = containsWordSequence(normVideoTitle, normArtist) ||
                (compactArtist.length >= 4 && normVideoTitle.replace(" ", "").contains(compactArtist))

            if (channelExact) {
                inChannel = true
                bonus = maxOf(bonus, 30.0)
            }
            if (titleExact) {
                inTitle = true
                bonus = maxOf(bonus, 24.0)
            }
            // Handle verified record label channel where artist appears in title or description
            if (!channelExact && !titleExact && isVerifiedLabelChannel(rawChannel) && containsWordSequence(normDesc, normArtist)) {
                inTitle = true
                bonus = maxOf(bonus, 16.0)
            }
        }

        if (inChannel && inTitle) {
            bonus += 10.0
        }
        return ArtistMatchResult(
            matched = inChannel || inTitle,
            inChannel = inChannel,
            bonus = bonus
        )
    }

    private fun scoreTitleMatch(
        normTrackTitle: String,
        normRawTrackTitle: String,
        trackTitleTokens: Set<String>,
        normVideoTitle: String,
        normStrippedVideoTitle: String,
        artistCandidates: List<String>
    ): Double? {
        if (normStrippedVideoTitle == normTrackTitle || normStrippedVideoTitle == normRawTrackTitle) {
            return 44.0
        }
        // Check exact track substring inside video title (common for "Artist - Track Title")
        if (containsWordSequence(normStrippedVideoTitle, normTrackTitle)) {
            // Guard against ultra-short single-word matches where extra unrelated words dominate
            val videoTokens = significantTokens(normStrippedVideoTitle).toMutableSet()
            artistCandidates.forEach { a -> videoTokens.removeAll(significantTokens(YouTubeSearchEngine.normalize(a))) }
            val extraTokenCount = (videoTokens - trackTitleTokens).size
            if (extraTokenCount <= 2 || trackTitleTokens.size >= 2) {
                return 38.0 - (extraTokenCount * 2.5).coerceAtLeast(0.0)
            }
            return null
        }

        // Token coverage match (all significant track words must appear)
        if (trackTitleTokens.isEmpty()) return null
        val videoTitleTokens = significantTokens(normVideoTitle)
        val matchedCount = trackTitleTokens.count { it in videoTitleTokens }
        val coverage = matchedCount.toDouble() / trackTitleTokens.size.toDouble()
        if (coverage < 0.99) {
            return null
        }
        return 30.0
    }

    private fun isVerifiedLabelChannel(channelTitle: String): Boolean {
        val lower = channelTitle.lowercase()
        return VERIFIED_LABEL_TOKENS.any { lower.contains(it) }
    }

    internal fun cleanTrackTitle(rawTitle: String): String {
        return rawTitle
            .replace(TITLE_BRACKET_NOISE_REGEX, " ")
            .replace(TITLE_FEAT_REGEX, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('-', '–', '—', '|', ':')
            .trim()
    }

    private fun stripVideoTitleNoise(rawTitle: String): String {
        return rawTitle
            .replace(TITLE_BRACKET_NOISE_REGEX, " ")
            .replace(TITLE_FEAT_REGEX, " ")
            .replace(Regex("\\b(?:official\\s+music\\s+video|official\\s+video|official\\s+mv|clip\\s+officiel|vid[eé]o\\s+officiel|music\\s+video|4k|hd|hq)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun stripChannelSuffix(rawChannel: String): String {
        return rawChannel
            .replace(Regex("\\s*(?:-\\s*topic|vevo|official\\s*(?:music\\s*)?channel|official|officiel|music\\s*official|channel)\\s*$", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    internal fun primaryArtist(rawArtist: String): String =
        splitArtists(rawArtist).firstOrNull().orEmpty().ifBlank { rawArtist.trim() }

    private fun splitArtists(rawArtist: String): List<String> =
        rawArtist.split(MULTI_ARTIST_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotBlank() }

    private fun significantTokens(normalized: String): Set<String> {
        val all = normalized.split(" ").filter { it.isNotBlank() }
        val filtered = all.filter { it !in STOP_WORDS }.toSet()
        return if (filtered.isNotEmpty()) filtered else all.toSet()
    }

    private fun containsWordSequence(haystack: String, needle: String): Boolean {
        if (haystack.isBlank() || needle.isBlank()) return false
        return " $haystack ".contains(" $needle ")
    }

    /** Sanity check used when displaying duration delta or matching telemetry. */
    fun isDurationCompatible(trackDurationMs: Long, videoDurationMs: Long): Boolean {
        if (trackDurationMs <= 0L || videoDurationMs <= 0L) return true
        val diff = videoDurationMs - trackDurationMs
        if (diff < -MAX_VIDEO_DURATION_UNDERRUN_MS) return false
        if (diff > MAX_VIDEO_DURATION_OVERRUN_MS) return false
        if (videoDurationMs > trackDurationMs * 2.2 && diff > 90_000L) return false
        return true
    }
}
