package com.novamusic.player.data.youtube

import java.text.Normalizer
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * Planned multi-query execution graph for a single YouTube Discover search request.
 */
data class YouTubeSearchPlan(
    val normalizedBaseQuery: String,
    val rawQuery: String,
    val relevanceQueries: List<String>,
    val newReleasesQuery: String?
)

/**
 * Pure JVM-testable search query planner, relevance/spam filter, deduplicator,
 * and ranking engine for NOVA MUSIC's YouTube Discover search.
 *
 * Designed specifically for music discovery (including Moroccan rap artists such as
 * Draganov, ElGrandeToto, Stormy, Dizzy DROS, 7liwa, Tagne, Inkonnu, and L7or)
 * without blindly hiding relevant popular older tracks.
 */
object YouTubeSearchEngine {

    private const val MUSIC_CATEGORY_ID = "10"
    private const val MIN_MUSIC_DURATION_MS = 45_000L
    private const val MAX_SINGLE_TRACK_DURATION_MS = 25 * 60_000L

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val ARTIST_TRACK_SEPARATOR_REGEX = Regex("\\s+(?:[-–—:|])\\s+")
    private val BRACKETED_SEGMENT_REGEX = Regex("[\\(\\[\\{]([^\\)\\]\\}]*)[\\)\\]\\}]")
    private val PIPE_SUFFIX_REGEX = Regex("\\s*\\|.*$")
    private val CHANNEL_NOISE_SUFFIX_REGEX = Regex(
        "\\s*(?:-\\s*topic|official\\s*channel|official|officiel|vevo|music\\s*official|channel)\\s*$",
        RegexOption.IGNORE_CASE
    )
    private val ISO_DATE_REGEX = Regex(
        "^(\\d{4})(?:-(\\d{2})(?:-(\\d{2})(?:[T ](\\d{2}):(\\d{2})(?::(\\d{2}))?(?:\\.\\d+)?(Z|[+-]\\d{2}:?\\d{2})?)?)?)?$"
    )

    private val STOP_WORDS = setOf(
        "the", "a", "an", "of", "in", "on", "at", "to", "for", "and", "or",
        "de", "du", "la", "le", "les", "et", "en", "el", "al",
        "music", "song", "songs", "track", "tracks", "video", "audio",
        "official", "officiel", "clip", "latest", "releases", "release", "new"
    )

    private val VERSION_KEEP_MARKERS = listOf(
        "remix", "live", "acoustic", "acoustique", "instrumental",
        "slowed", "sped up", "speed up", "nightcore", "freestyle",
        "extended", "radio edit", "session", "unplugged", "cover",
        "part 2", "pt 2", "vol 2", "ii", "iii", "remaster", "remastered",
        "demo", "vip", "edit", "mashup", "medley", "acapella"
    )

    private val DEDUPE_NOISE_PHRASES = listOf(
        "official music video", "official lyric video", "official lyrics video",
        "official audio", "official video", "official visualizer", "official mv",
        "official clip", "clip officiel", "video officiel", "audio officiel",
        "visualizer officiel", "music video", "lyric video", "lyrics video",
        "hd 4k", "4k", "1080p", "hq", "hd", "mv", "lyrics", "lyric", "paroles",
        "explicit", "clean", "full song", "full audio", "out now", "exclusive",
        "exclusivite", "exclusivité", "new release", "latest release", "audio",
        "video", "officiel", "official", "clip"
    )

    private val IRRELEVANT_TITLE_PATTERNS = listOf(
        "tutorial" to Regex("\\btutorials?\\b|\\btuto\\b", RegexOption.IGNORE_CASE),
        "how to" to Regex("\\bhow\\s+to\\b|\\bcomment\\s+(?:faire|jouer|mixer)\\b", RegexOption.IGNORE_CASE),
        "lesson" to Regex("\\blesson(?:s)?\\b|\\bcours\\s+de\\b|\\bguitar\\s+lesson\\b|\\bpiano\\s+lesson\\b", RegexOption.IGNORE_CASE),
        "fl studio" to Regex("\\bfl\\s*studio\\b|\\bableton\\b|\\blogic\\s*pro\\b|\\bbeat\\s*breakdown\\b|\\bmaking\\s+a\\s+beat\\b", RegexOption.IGNORE_CASE),
        "reaction" to Regex("\\breact(?:s|ing|ion|ions)?\\b|\\bfirst\\s+time\\s+(?:hearing|listening|watching)\\b", RegexOption.IGNORE_CASE),
        "interview" to Regex("\\binterviews?\\b|\\bitw\\b|\\bentrevue\\b|\\bpress\\s+conference\\b", RegexOption.IGNORE_CASE),
        "podcast" to Regex("\\bpodcasts?\\b|\\btalk\\s*show\\b|\\bradio\\s*show\\b|\\bemission\\b|\\bémission\\b", RegexOption.IGNORE_CASE),
        "qa" to Regex("\\bq\\s*&\\s*a\\b|\\bask\\s+me\\s+anything\\b", RegexOption.IGNORE_CASE),
        "review" to Regex("\\balbum\\s+review\\b|\\bsong\\s+review\\b|\\btrack\\s+review\\b|\\bexplained\\b|\\bbreakdown\\b|\\banalysis\\b", RegexOption.IGNORE_CASE),
        "vlog" to Regex("\\bvlogs?\\b|\\bdaily\\s+vlog\\b|\\bday\\s+in\\s+the\\s+life\\b", RegexOption.IGNORE_CASE),
        "documentary" to Regex("\\bdocumentary\\b|\\bdocumentaire\\b|\\bbiography\\b|\\bstory\\s+of\\b", RegexOption.IGNORE_CASE),
        "bts" to Regex("\\bbehind\\s+the\\s+scenes\\b|\\bmaking\\s+of\\b|\\bbts\\s+clip\\b", RegexOption.IGNORE_CASE),
        "news" to Regex("\\bbreaking\\s+news\\b|\\bnews\\b|\\breportage\\b|\\bgossip\\b|\\bdrama\\b|\\bbeef\\b|\\bclash\\s+explained\\b|\\bactualit[eé]s?\\b", RegexOption.IGNORE_CASE),
        "gaming" to Regex("\\bgameplay\\b|\\bwalkthrough\\b|\\bplaythrough\\b|\\bfortnite\\b|\\bminecraft\\b|\\bgta\\s*5\\b", RegexOption.IGNORE_CASE),
        "unboxing" to Regex("\\bunboxing\\b|\\bproduct\\s+review\\b", RegexOption.IGNORE_CASE),
        "prank" to Regex("\\bpranks?\\b|\\bchallenge\\b|\\bfunny\\s+moments\\b|\\bbest\\s+moments\\b|\\bcompilation\\s+funny\\b", RegexOption.IGNORE_CASE),
        "shorts" to Regex("\\bshorts\\s+compilation\\b|\\btiktok\\s+compilation\\b|\\bwhatsapp\\s+status\\b|\\bstatus\\s+whatsapp\\b", RegexOption.IGNORE_CASE),
        "trailer" to Regex("\\bmovie\\s+trailer\\b|\\bofficial\\s+trailer\\b|\\bteaser\\b|\\bpromo\\s+video\\b", RegexOption.IGNORE_CASE),
        "ringtone" to Regex("\\bringtone\\b|\\bsonnerie\\b", RegexOption.IGNORE_CASE),
        "karaoke" to Regex("\\bkaraoke\\b|\\bkaraoké\\b", RegexOption.IGNORE_CASE),
        "channel" to Regex("\\bwelcome\\s+to\\s+(?:my|the)\\s+channel\\b|\\bofficial\\s+channel\\s*$|\\bsubscribe\\s+to\\b", RegexOption.IGNORE_CASE)
    )

    private val IRRELEVANT_CHANNEL_PATTERNS = listOf(
        "reaction" to Regex("\\breactions?\\b|\\breacts\\b", RegexOption.IGNORE_CASE),
        "interview" to Regex("\\binterviews?\\b", RegexOption.IGNORE_CASE),
        "podcast" to Regex("\\bpodcasts?\\b", RegexOption.IGNORE_CASE),
        "tutorial" to Regex("\\btutorials?\\b", RegexOption.IGNORE_CASE),
        "news" to Regex("\\b(?:rap|music|hip\\s*hop|morocco|maroc)?\\s*news\\b|\\bgossip\\b|\\bdrama\\b|\\bmedia\\s+news\\b", RegexOption.IGNORE_CASE),
        "gaming" to Regex("\\bgaming\\b|\\bgamer\\b", RegexOption.IGNORE_CASE),
        "vlog" to Regex("\\bvlogs?\\b", RegexOption.IGNORE_CASE)
    )

    private val IRRELEVANT_DESCRIPTION_REGEX = Regex(
        "\\b(?:in\\s+this\\s+(?:tutorial|interview|podcast|video\\s+i\\s+react)|subscribe\\s+for\\s+more\\s+reactions|full\\s+interview\\s+with|official\\s+podcast\\s+episode)\\b",
        RegexOption.IGNORE_CASE
    )

    private val STRONG_MUSIC_CUE_REGEX = Regex(
        "\\b(?:official\\s+music\\s+video|official\\s+audio|official\\s+video|clip\\s+officiel|audio\\s+officiel|vid[eé]o\\s+officiel|official\\s+visualizer|official\\s+lyric(?:s)?\\s+video|auto-generated\\s+by\\s+youtube)\\b",
        RegexOption.IGNORE_CASE
    )

    private val RELEASE_CUE_REGEX = Regex(
        "\\b(?:single|album|ep|extrait|mixtape|prod\\.?|produced\\s+by|feat\\.?|ft\\.?|featuring|officiel|official)\\b",
        RegexOption.IGNORE_CASE
    )

    private val DERIVATIVE_PENALTY_REGEX = Regex(
        "\\b(?:cover|slowed|reverb|sped\\s+up|speed\\s+up|nightcore|fan\\s*-?made|8d\\s+audio|bass\\s+boosted|tribute|parody)\\b",
        RegexOption.IGNORE_CASE
    )

    private val LONG_FORM_QUERY_MARKERS = listOf(
        "mix", "album", "full album", "playlist", "set", "concert",
        "live", "compilation", "dj", "mixtape", "session", "nonstop"
    )

    private val SHORT_CLIP_QUERY_MARKERS = listOf(
        "teaser", "snippet", "short", "shorts", "intro", "interlude", "skit", "outro", "extrait"
    )

    /**
     * Canonical normalized names and spacing/transliteration aliases for Moroccan artists.
     * Ensures digit-bearing names like "7liwa" and "L7or" and spacing variants like
     * "El Grande Toto" / "ElGrandeToto" match accurately.
     */
    private val ARTIST_ALIAS_GROUPS: List<Set<String>> = listOf(
        setOf("draganov", "draga nov"),
        setOf("elgrandetoto", "el grande toto", "grande toto", "toto"),
        setOf("stormy"),
        setOf("dizzy dros", "dizzydros", "dros"),
        setOf("7liwa", "hliwa"),
        setOf("tagne"),
        setOf("inkonnu", "inkonu", "inkonn"),
        setOf("l7or", "lhor", "el7or", "el 7or"),
        setOf("don bigg", "donbigg", "bigg")
    )

    private val ALIAS_LOOKUP: Map<String, Set<String>> = buildMap {
        ARTIST_ALIAS_GROUPS.forEach { group ->
            group.forEach { alias ->
                put(alias, group)
            }
        }
    }

    /** Lowercases, strips diacritics, replaces punctuation with spaces, preserving letters AND digits. */
    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val decomposed = Normalizer.normalize(trimmed, Normalizer.Form.NFD)
        return decomposed
            .replace(DIACRITICS_REGEX, "")
            .lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    fun tokenize(raw: String): List<String> =
        normalize(raw).split(" ").filter { it.isNotBlank() }

    /** Builds a normalized query plan containing the 4 relevance variants + a separate date-sorted New Releases query. */
    fun buildSearchPlan(
        rawQuery: String,
        category: YouTubeCategory = YouTubeCategory.ALL
    ): YouTubeSearchPlan {
        val trimmed = rawQuery.trim()
        val normBase = normalize(trimmed)

        if (trimmed.isEmpty()) {
            if (category == YouTubeCategory.ALL) {
                return YouTubeSearchPlan(
                    normalizedBaseQuery = "",
                    rawQuery = "",
                    relevanceQueries = emptyList(),
                    newReleasesQuery = null
                )
            }
            val catQuery = category.searchQuery.trim()
            return YouTubeSearchPlan(
                normalizedBaseQuery = normalize(catQuery),
                rawQuery = "",
                relevanceQueries = listOf(catQuery),
                newReleasesQuery = catQuery
            )
        }

        val categorySuffix = when {
            category == YouTubeCategory.ALL || category == YouTubeCategory.TRENDING -> ""
            category == YouTubeCategory.MOROCCAN_RAP -> "rap marocain"
            category == YouTubeCategory.NEW_MUSIC -> "new music"
            category == YouTubeCategory.HIP_HOP -> "hip hop"
            category == YouTubeCategory.POP -> "pop"
            category == YouTubeCategory.RNB -> "rnb"
            category == YouTubeCategory.ELECTRONIC -> "electronic"
            category == YouTubeCategory.AFRO -> "afrobeats"
            category == YouTubeCategory.INTERNATIONAL -> "international"
            else -> ""
        }

        val effectiveBase = if (categorySuffix.isNotEmpty() && !normBase.contains(categorySuffix)) {
            "$trimmed $categorySuffix"
        } else {
            trimmed
        }
        val normEffective = normalize(effectiveBase)

        val variants = LinkedHashSet<String>()
        // 1. Exact artist / track query (always kept clean without extra suffix so exact channel/track hits come first)
        variants.add(trimmed)
        // 2. Artist + music
        if (!normEffective.contains("music")) {
            variants.add("$effectiveBase music")
        } else if (effectiveBase != trimmed) {
            variants.add(effectiveBase)
        }
        // 3. Artist + official audio
        if (!normEffective.contains("official audio") && !normEffective.contains("audio officiel")) {
            variants.add("$trimmed official audio")
        }
        // 4. Artist + latest releases
        if (!normEffective.contains("latest release") && !normEffective.contains("latest releases")) {
            variants.add("$trimmed latest releases")
        }

        val newReleasesQuery = if (categorySuffix.isNotEmpty()) effectiveBase else trimmed

        return YouTubeSearchPlan(
            normalizedBaseQuery = normBase,
            rawQuery = trimmed,
            relevanceQueries = variants.toList(),
            newReleasesQuery = newReleasesQuery
        )
    }

    /** Returns true when [item] is a valid music video relevant to [rawQuery] (rejects channels, tutorials, interviews, spam). */
    fun isRelevantMusicVideo(
        item: YouTubeVideoItem,
        rawQuery: String = ""
    ): Boolean {
        if (!YouTubeUrlBuilder.isValidVideoId(item.videoId)) return false
        if (item.kind.isNotBlank() && !item.kind.equals("youtube#video", ignoreCase = true)) return false

        val cleanTitle = item.title.trim()
        if (cleanTitle.isEmpty()) return false
        if (cleanTitle.equals("Untitled Video", ignoreCase = true) && item.channelTitle.isBlank()) return false

        val normQuery = normalize(rawQuery)
        val allowLive = normQuery.contains("live") || normQuery.contains("concert") || normQuery.contains("radio")
        val broadcast = item.liveBroadcastContent.trim().lowercase()
        if (broadcast == "upcoming") return false
        if (broadcast == "live" && !allowLive) return false

        val hasStrongMusicCue = STRONG_MUSIC_CUE_REGEX.containsMatchIn(item.title) ||
            STRONG_MUSIC_CUE_REGEX.containsMatchIn(item.description) ||
            isTopicChannel(item.channelTitle) ||
            item.channelTitle.contains("VEVO", ignoreCase = true)

        // Explicit non-music category from videos.list enrichment
        if (item.categoryId.isNotBlank() && item.categoryId != MUSIC_CATEGORY_ID) {
            if (!hasStrongMusicCue) return false
        }

        // Filter irrelevant title keywords unless user explicitly searched for them
        for ((keyword, regex) in IRRELEVANT_TITLE_PATTERNS) {
            if (!queryExplicitlyRequests(normQuery, keyword) && regex.containsMatchIn(cleanTitle)) {
                return false
            }
        }

        // Filter generic non-music channel names unless user explicitly searched for them
        val cleanChannel = item.channelTitle.trim()
        for ((keyword, regex) in IRRELEVANT_CHANNEL_PATTERNS) {
            if (!queryExplicitlyRequests(normQuery, keyword) && regex.containsMatchIn(cleanChannel)) {
                return false
            }
        }

        // Catch unmistakable non-music description intros
        if (normQuery.isNotEmpty() && !queryExplicitlyRequests(normQuery, "interview") &&
            !queryExplicitlyRequests(normQuery, "reaction") &&
            !queryExplicitlyRequests(normQuery, "tutorial") &&
            !queryExplicitlyRequests(normQuery, "podcast") &&
            IRRELEVANT_DESCRIPTION_REGEX.containsMatchIn(item.description)
        ) {
            return false
        }

        // Duration bounds (skip check when durationMs == 0L so un-enriched items aren't dropped)
        if (item.durationMs > 0L) {
            val allowShort = SHORT_CLIP_QUERY_MARKERS.any { normQuery.contains(it) }
            val allowLong = LONG_FORM_QUERY_MARKERS.any { normQuery.contains(it) }
            if (!allowShort && item.durationMs < MIN_MUSIC_DURATION_MS) return false
            if (!allowLong && item.durationMs > MAX_SINGLE_TRACK_DURATION_MS) return false
        }

        // When user typed a specific query, require meaningful overlap with title, channel, or description.
        if (normQuery.isNotEmpty()) {
            val matchesQuery = matchesQuerySignificantly(item, normQuery)
            if (!matchesQuery) return false
        }

        return true
    }

    /** Deduplicates by videoId (merging matchedQueries & richest metadata) and collapses duplicate re-uploads. */
    fun deduplicateTracks(items: List<YouTubeVideoItem>): List<YouTubeVideoItem> {
        if (items.size <= 1) return items

        // Step 1: exact videoId merge
        val byId = LinkedHashMap<String, YouTubeVideoItem>(items.size)
        for (item in items) {
            if (!YouTubeUrlBuilder.isValidVideoId(item.videoId)) continue
            val existing = byId[item.videoId]
            if (existing == null) {
                byId[item.videoId] = item
            } else {
                byId[item.videoId] = mergeSameVideo(existing, item)
            }
        }

        // Step 2: near-duplicate collapse keeping the best candidate for the same song + artist + version
        val byCanonicalKey = LinkedHashMap<String, YouTubeVideoItem>(byId.size)
        for (item in byId.values) {
            val key = canonicalDedupeKey(item)
            if (key.isEmpty()) {
                byCanonicalKey["__id:${item.videoId}"] = item
                continue
            }
            val existing = byCanonicalKey[key]
            if (existing == null) {
                byCanonicalKey[key] = item
            } else {
                // Only collapse if durations are missing OR close enough to be the same recording (<= 15s diff)
                val durationsCompatible = existing.durationMs == 0L || item.durationMs == 0L ||
                    kotlin.math.abs(existing.durationMs - item.durationMs) <= 15_000L
                if (durationsCompatible) {
                    byCanonicalKey[key] = pickPreferredDuplicate(existing, item)
                } else {
                    byCanonicalKey["__id:${item.videoId}"] = item
                }
            }
        }
        return byCanonicalKey.values.toList()
    }

    /**
     * Scores a single video against [rawQuery] using exact artist/channel match,
     * title match, official music cues, YouTube relevance rank, popularity retention
     * (so popular older tracks stay visible), and publication recency.
     */
    fun scoreItem(
        item: YouTubeVideoItem,
        rawQuery: String,
        bestRelevanceRank: Int? = null,
        queryHitCount: Int = 1,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Double {
        val normQuery = normalize(rawQuery)
        val normTitle = normalize(item.title)
        val normCoreTitle = normalize(stripTitleNoise(item.title))
        val normChannel = normalize(stripChannelNoise(item.channelTitle))
        val normDesc = normalize(item.description.take(300))

        var score = 0.0

        if (normQuery.isNotEmpty()) {
            val queryParts = splitArtistAndTrack(rawQuery)
            val queryAliases = expandAliases(normQuery)
            val queryTokens = queryTokensForMatching(normQuery)

            // 1. Artist / Channel matching
            val channelMatch = when {
                normChannel.isNotEmpty() && queryAliases.any { normChannel == it } -> 90.0
                normChannel.isNotEmpty() && queryAliases.any { compactEquals(normChannel, it) } -> 88.0
                normChannel.isNotEmpty() && queryAliases.any { normChannel.startsWith("$it ") || normChannel.startsWith(it) } -> 68.0
                normChannel.isNotEmpty() && queryAliases.any { containsWordOrCompact(normChannel, it) } -> 56.0
                else -> 0.0
            }

            // 2. Title matching (exact title, artist - track split, prefix, token coverage)
            val titleMatch = when {
                normCoreTitle == normQuery || normTitle == normQuery -> 92.0
                queryParts != null -> {
                    val (artistPart, trackPart) = queryParts
                    val artistAliases = expandAliases(artistPart)
                    val artistInChannel = artistAliases.any { containsWordOrCompact(normChannel, it) }
                    val artistInTitle = artistAliases.any { containsWordOrCompact(normTitle, it) }
                    val trackInTitle = normCoreTitle == trackPart || containsWordOrCompact(normCoreTitle, trackPart) ||
                        tokenCoverage(normCoreTitle, queryTokensForMatching(trackPart)) >= 0.99
                    val bothMatched = (artistInChannel || artistInTitle) && trackInTitle
                    when {
                        bothMatched && normCoreTitle.contains(trackPart) -> 125.0
                        bothMatched -> 108.0
                        trackInTitle -> 68.0
                        artistInChannel || artistInTitle -> 50.0
                        else -> 0.0
                    }
                }
                queryAliases.any { normCoreTitle == it || normTitle == it } -> 88.0
                queryAliases.any { normTitle.startsWith("$it ") || normCoreTitle.startsWith("$it ") } -> 72.0
                queryAliases.any { containsWordOrCompact(normTitle, it) } -> 58.0
                else -> {
                    val coverage = tokenCoverage("$normTitle $normChannel", queryTokens)
                    if (coverage >= 0.99) 52.0 else coverage * 36.0
                }
            }

            // Extra bonus when exact artist is in both channel AND title (official upload of own track)
            val dualIdentityBonus = if (
                queryAliases.any { containsWordOrCompact(normChannel, it) } &&
                queryAliases.any { containsWordOrCompact(normTitle, it) }
            ) 16.0 else 0.0

            // Fallback description hit bonus (weak)
            val descBonus = if (
                channelMatch == 0.0 && titleMatch == 0.0 &&
                queryAliases.any { containsWordOrCompact(normDesc, it) }
            ) 12.0 else 0.0

            score += max(channelMatch, titleMatch) +
                min(channelMatch, titleMatch) * 0.35 +
                dualIdentityBonus +
                descBonus
        }

        // 3. Official music release cues
        score += officialMusicSignalScore(item, normQuery)

        // 4. YouTube API relevance position
        if (bestRelevanceRank != null && bestRelevanceRank >= 0) {
            score += max(0.0, 32.0 - bestRelevanceRank * 2.0)
        }

        // 5. Consensus bonus across multiple search queries
        if (queryHitCount > 1) {
            score += (queryHitCount - 1).coerceAtMost(3) * 6.0
        }

        // 6. Popularity retention boost (keeps iconic older tracks ranked strongly)
        if (item.viewCount > 0L) {
            score += (log10((item.viewCount + 1).toDouble()) * 3.8).coerceAtMost(28.0)
        }

        // 7. Publication date recency boost (gentle so old classics aren't wiped out)
        val publishedMs = parsePublishedAtMillis(item.publishedAt)
        if (publishedMs != null && nowEpochMs > 0L) {
            val ageDays = ((nowEpochMs - publishedMs).coerceAtLeast(0L)) / DAY_MS
            score += when {
                ageDays <= 30L -> 22.0
                ageDays <= 90L -> 16.0
                ageDays <= 180L -> 12.0
                ageDays <= 365L -> 8.0
                ageDays <= 730L -> 5.0
                ageDays <= 1825L -> 3.0
                else -> 1.0
            }
        }

        return score
    }

    /**
     * Filters irrelevant/channel-only results, deduplicates across queries,
     * scores each track, and returns a ranked list honoring [order].
     */
    fun rankResults(
        items: List<YouTubeVideoItem>,
        rawQuery: String,
        bestRankByVideoId: Map<String, Int> = emptyMap(),
        order: YouTubeSearchOrder = YouTubeSearchOrder.RELEVANCE,
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<YouTubeVideoItem> {
        val filtered = items.filter { isRelevantMusicVideo(it, rawQuery) }
        // Merge exact videoId occurrences first so queryHitCount reflects cross-query consensus.
        val mergedById = LinkedHashMap<String, YouTubeVideoItem>(filtered.size)
        for (item in filtered) {
            val prev = mergedById[item.videoId]
            mergedById[item.videoId] = if (prev == null) item else mergeSameVideo(prev, item)
        }
        val scoredFirstPass = mergedById.values.map { item ->
            val rank = bestRankByVideoId[item.videoId]
            val hits = item.matchedQueries.size.coerceAtLeast(1)
            val s = scoreItem(
                item = item,
                rawQuery = rawQuery,
                bestRelevanceRank = rank,
                queryHitCount = hits,
                nowEpochMs = nowEpochMs
            )
            item.copy(relevanceScore = s)
        }

        val deduped = deduplicateTracks(scoredFirstPass)

        return when (order) {
            YouTubeSearchOrder.RELEVANCE -> deduped.sortedWith(
                compareByDescending<YouTubeVideoItem> { it.relevanceScore }
                    .thenByDescending { it.viewCount }
                    .thenByDescending { parsePublishedAtMillis(it.publishedAt) ?: 0L }
            )
            YouTubeSearchOrder.DATE -> deduped.sortedWith(
                compareByDescending<YouTubeVideoItem> { parsePublishedAtMillis(it.publishedAt) ?: 0L }
                    .thenByDescending { it.relevanceScore }
                    .thenByDescending { it.viewCount }
            )
            YouTubeSearchOrder.VIEW_COUNT -> deduped.sortedWith(
                compareByDescending<YouTubeVideoItem> { it.viewCount }
                    .thenByDescending { it.relevanceScore }
                    .thenByDescending { parsePublishedAtMillis(it.publishedAt) ?: 0L }
            )
        }
    }

    /**
     * Filters and sorts the dedicated **New Releases** section (fetched with YouTube API `order=date`).
     * Ensures irrelevant uploads never appear as new releases and sorts strictly newest-first.
     */
    fun rankNewReleases(
        items: List<YouTubeVideoItem>,
        rawQuery: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<YouTubeVideoItem> {
        val normQuery = normalize(rawQuery)
        val filtered = items.filter { item ->
            if (!isRelevantMusicVideo(item, rawQuery)) return@filter false
            if (normQuery.isNotEmpty()) {
                // New releases must clearly relate to the queried artist/track in title or channel
                val aliases = expandAliases(normQuery)
                val normTitle = normalize(item.title)
                val normChannel = normalize(stripChannelNoise(item.channelTitle))
                val tokens = queryTokensForMatching(normQuery)
                val artistHit = aliases.any {
                    containsWordOrCompact(normTitle, it) || containsWordOrCompact(normChannel, it)
                }
                val tokenHit = tokenCoverage("$normTitle $normChannel", tokens) >= 0.6
                artistHit || tokenHit
            } else {
                true
            }
        }
        val scored = filtered.map { item ->
            item.copy(
                relevanceScore = scoreItem(
                    item = item,
                    rawQuery = rawQuery,
                    bestRelevanceRank = null,
                    queryHitCount = item.matchedQueries.size.coerceAtLeast(1),
                    nowEpochMs = nowEpochMs
                )
            )
        }
        return deduplicateTracks(scored).sortedWith(
            compareByDescending<YouTubeVideoItem> { parsePublishedAtMillis(it.publishedAt) ?: 0L }
                .thenByDescending { it.relevanceScore }
                .thenByDescending { it.viewCount }
        )
    }

    /** Merges paginated incoming results with [existing], filtering noise and preventing duplicates. */
    fun mergePaginatedResults(
        existing: List<YouTubeVideoItem>,
        incoming: List<YouTubeVideoItem>,
        rawQuery: String,
        order: YouTubeSearchOrder = YouTubeSearchOrder.RELEVANCE,
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<YouTubeVideoItem> {
        val filteredIncoming = incoming
            .filter { isRelevantMusicVideo(it, rawQuery) }
            .map { item ->
                if (item.relevanceScore > 0.0) item
                else item.copy(
                    relevanceScore = scoreItem(
                        item = item,
                        rawQuery = rawQuery,
                        bestRelevanceRank = null,
                        queryHitCount = item.matchedQueries.size.coerceAtLeast(1),
                        nowEpochMs = nowEpochMs
                    )
                )
            }

        val combined = deduplicateTracks(existing + filteredIncoming)
        return when (order) {
            YouTubeSearchOrder.RELEVANCE -> combined.sortedWith(
                compareByDescending<YouTubeVideoItem> { it.relevanceScore }
                    .thenByDescending { it.viewCount }
                    .thenByDescending { parsePublishedAtMillis(it.publishedAt) ?: 0L }
            )
            YouTubeSearchOrder.DATE -> combined.sortedWith(
                compareByDescending<YouTubeVideoItem> { parsePublishedAtMillis(it.publishedAt) ?: 0L }
                    .thenByDescending { it.relevanceScore }
                    .thenByDescending { it.viewCount }
            )
            YouTubeSearchOrder.VIEW_COUNT -> combined.sortedWith(
                compareByDescending<YouTubeVideoItem> { it.viewCount }
                    .thenByDescending { it.relevanceScore }
                    .thenByDescending { parsePublishedAtMillis(it.publishedAt) ?: 0L }
            )
        }
    }

    /** Pure, API-level independent UTC ISO-8601 timestamp parser returning epoch millis or null. */
    fun parsePublishedAtMillis(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = ISO_DATE_REGEX.matchEntire(text) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: 1
        val day = match.groupValues[3].toIntOrNull() ?: 1
        val hour = match.groupValues[4].toIntOrNull() ?: 0
        val minute = match.groupValues[5].toIntOrNull() ?: 0
        val second = match.groupValues[6].toIntOrNull() ?: 0
        val tz = match.groupValues[7]

        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) {
            return null
        }

        val epochDays = daysSinceEpoch(year, month, day)
        var totalSeconds = epochDays * 86_400L + hour * 3_600L + minute * 60L + second

        if (tz.isNotEmpty() && tz != "Z") {
            val sign = if (tz.startsWith("-")) -1 else 1
            val cleanTz = tz.substring(1).replace(":", "")
            val tzHours = cleanTz.take(2).toIntOrNull() ?: 0
            val tzMins = cleanTz.drop(2).take(2).toIntOrNull() ?: 0
            val offsetSec = sign * (tzHours * 3_600L + tzMins * 60L)
            totalSeconds -= offsetSec
        }
        return totalSeconds * 1_000L
    }

    internal fun canonicalDedupeKey(item: YouTubeVideoItem): String {
        val versionTags = VERSION_KEEP_MARKERS.filter { marker ->
            Regex("\\b${Regex.escape(marker)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(item.title)
        }.sorted().joinToString(",")

        val stripped = stripTitleNoise(item.title)
        val normStripped = normalize(stripped)
        if (normStripped.isBlank()) return ""

        // Extract primary artist from "Artist - Song" title if present, else fall back to channel name
        val titleParts = item.title.split(ARTIST_TRACK_SEPARATOR_REGEX, limit = 2)
        val coreSongAndArtist = if (titleParts.size == 2 && titleParts[0].length <= 40) {
            val a = normalize(stripChannelNoise(titleParts[0]))
            val t = normalize(stripTitleNoise(titleParts[1]))
            if (a.isNotBlank() && t.isNotBlank()) "$a|$t" else "${normalize(stripChannelNoise(item.channelTitle))}|$normStripped"
        } else {
            "${normalize(stripChannelNoise(item.channelTitle))}|$normStripped"
        }
        return if (versionTags.isNotEmpty()) "$coreSongAndArtist|$versionTags" else coreSongAndArtist
    }

    private fun stripTitleNoise(rawTitle: String): String {
        var working = rawTitle.replace(PIPE_SUFFIX_REGEX, " ")
        working = BRACKETED_SEGMENT_REGEX.replace(working) { match ->
            val inner = match.groupValues[1]
            val keep = VERSION_KEEP_MARKERS.any { marker ->
                inner.contains(marker, ignoreCase = true)
            }
            if (keep) " $inner " else " "
        }
        for (phrase in DEDUPE_NOISE_PHRASES) {
            working = working.replace(
                Regex("\\b${Regex.escape(phrase)}\\b", RegexOption.IGNORE_CASE),
                " "
            )
        }
        return working.replace(MULTI_SPACE_REGEX, " ").trim()
    }

    private fun stripChannelNoise(rawChannel: String): String =
        rawChannel.replace(CHANNEL_NOISE_SUFFIX_REGEX, "").trim()

    internal fun isTopicChannel(channelTitle: String): Boolean =
        channelTitle.trim().endsWith("- Topic", ignoreCase = true)

    private fun officialMusicSignalScore(item: YouTubeVideoItem, normQuery: String): Double {
        var bonus = 0.0
        val title = item.title
        val desc = item.description
        val channel = item.channelTitle

        when {
            Regex("\\b(?:official\\s+music\\s+video|clip\\s+officiel|vid[eé]o\\s+officiel)\\b", RegexOption.IGNORE_CASE).containsMatchIn(title) -> bonus += 28.0
            Regex("\\b(?:official\\s+audio|audio\\s+officiel)\\b", RegexOption.IGNORE_CASE).containsMatchIn(title) -> bonus += 24.0
            Regex("\\bofficial\\s+(?:video|visualizer|lyric(?:s)?\\s+video)\\b", RegexOption.IGNORE_CASE).containsMatchIn(title) -> bonus += 20.0
            Regex("\\b(?:official|officiel)\\b", RegexOption.IGNORE_CASE).containsMatchIn(title) -> bonus += 14.0
        }

        if (isTopicChannel(channel)) bonus += 22.0
        if (channel.contains("VEVO", ignoreCase = true)) bonus += 20.0
        if (desc.contains("Auto-generated by YouTube", ignoreCase = true)) bonus += 16.0
        if (RELEASE_CUE_REGEX.containsMatchIn(title)) bonus += 6.0
        if (item.categoryId == MUSIC_CATEGORY_ID) bonus += 10.0

        val queryAsksDerivative = DERIVATIVE_PENALTY_REGEX.containsMatchIn(normQuery)
        if (!queryAsksDerivative && DERIVATIVE_PENALTY_REGEX.containsMatchIn(title)) {
            bonus -= 18.0
        }
        if (!normQuery.contains("lyric") && Regex("\\blyrics?\\b", RegexOption.IGNORE_CASE).containsMatchIn(title) &&
            !Regex("\\bofficial\\b", RegexOption.IGNORE_CASE).containsMatchIn(title)
        ) {
            bonus -= 4.0
        }
        return bonus
    }

    private fun queryExplicitlyRequests(normQuery: String, keyword: String): Boolean {
        if (normQuery.isEmpty()) return false
        return normQuery.contains(keyword)
    }

    private fun matchesQuerySignificantly(item: YouTubeVideoItem, normQuery: String): Boolean {
        val normTitle = normalize(item.title)
        val normChannel = normalize(stripChannelNoise(item.channelTitle))
        val normDesc = normalize(item.description.take(280))
        val haystack = "$normTitle $normChannel $normDesc"

        val aliases = expandAliases(normQuery)
        if (aliases.any { containsWordOrCompact(haystack, it) }) return true

        val tokens = queryTokensForMatching(normQuery)
        if (tokens.isEmpty()) return true

        val titleChannel = "$normTitle $normChannel"
        val coverageTitleChannel = tokenCoverage(titleChannel, tokens)
        if (tokens.size == 1) {
            val single = tokens[0]
            return containsWordOrCompact(titleChannel, single) ||
                (single.length >= 4 && containsWordOrCompact(normDesc, single))
        }
        if (coverageTitleChannel >= 0.5) return true
        return tokenCoverage(haystack, tokens) >= 0.75
    }

    private fun expandAliases(normQuery: String): Set<String> {
        val direct = ALIAS_LOOKUP[normQuery]
        if (direct != null) return direct
        val compact = normQuery.replace(" ", "")
        val compactMatch = ALIAS_LOOKUP[compact]
        if (compactMatch != null) return compactMatch
        return setOf(normQuery)
    }

    private fun queryTokensForMatching(normQuery: String): List<String> {
        val all = normQuery.split(" ").filter { it.isNotBlank() }
        val filtered = all.filterNot { it in STOP_WORDS }
        return if (filtered.isNotEmpty()) filtered else all
    }

    private fun tokenCoverage(haystackNorm: String, tokens: List<String>): Double {
        if (tokens.isEmpty()) return 0.0
        var matched = 0
        for (token in tokens) {
            val aliases = expandAliases(token)
            if (aliases.any { containsWordOrCompact(haystackNorm, it) }) {
                matched++
            }
        }
        return matched.toDouble() / tokens.size.toDouble()
    }

    private fun containsWordOrCompact(haystackNorm: String, needleNorm: String): Boolean {
        if (haystackNorm.isEmpty() || needleNorm.isEmpty()) return false
        if (haystackNorm == needleNorm) return true
        if (Regex("\\b${Regex.escape(needleNorm)}\\b").containsMatchIn(haystackNorm)) return true
        // Compact match handles "El Grande Toto" vs "ElGrandeToto"
        val needleCompact = needleNorm.replace(" ", "")
        if (needleCompact.length >= 4) {
            val haystackCompact = haystackNorm.replace(" ", "")
            if (haystackCompact.contains(needleCompact)) return true
        }
        return false
    }

    private fun compactEquals(aNorm: String, bNorm: String): Boolean {
        val a = aNorm.replace(" ", "")
        val b = bNorm.replace(" ", "")
        return a.isNotEmpty() && a == b
    }

    private fun splitArtistAndTrack(rawQuery: String): Pair<String, String>? {
        val parts = rawQuery.trim().split(ARTIST_TRACK_SEPARATOR_REGEX, limit = 2)
        if (parts.size != 2) return null
        val artist = normalize(parts[0])
        val track = normalize(parts[1])
        if (artist.isBlank() || track.isBlank()) return null
        return artist to track
    }

    private fun mergeSameVideo(a: YouTubeVideoItem, b: YouTubeVideoItem): YouTubeVideoItem {
        val mergedQueries = (a.matchedQueries + b.matchedQueries).distinct()
        return a.copy(
            title = if (a.title.isNotBlank() && a.title != "Untitled Video") a.title else b.title,
            channelTitle = if (a.channelTitle.isNotBlank() && a.channelTitle != "YouTube") a.channelTitle else b.channelTitle,
            channelId = a.channelId.ifBlank { b.channelId },
            thumbnailUrl = a.thumbnailUrl ?: b.thumbnailUrl,
            publishedAt = a.publishedAt ?: b.publishedAt,
            durationMs = max(a.durationMs, b.durationMs),
            viewCount = max(a.viewCount, b.viewCount),
            description = if (a.description.length >= b.description.length) a.description else b.description,
            categoryId = a.categoryId.ifBlank { b.categoryId },
            kind = a.kind.ifBlank { b.kind },
            liveBroadcastContent = if (a.liveBroadcastContent != "none") a.liveBroadcastContent else b.liveBroadcastContent,
            matchedQueries = mergedQueries,
            relevanceScore = max(a.relevanceScore, b.relevanceScore)
        )
    }

    private fun pickPreferredDuplicate(a: YouTubeVideoItem, b: YouTubeVideoItem): YouTubeVideoItem {
        val mergedQueries = (a.matchedQueries + b.matchedQueries).distinct()
        val winner = when {
            kotlin.math.abs(a.relevanceScore - b.relevanceScore) > 3.0 ->
                if (a.relevanceScore > b.relevanceScore) a else b
            isTopicChannel(a.channelTitle) != isTopicChannel(b.channelTitle) ->
                if (isTopicChannel(a.channelTitle)) a else b
            a.viewCount != b.viewCount ->
                if (a.viewCount > b.viewCount) a else b
            else -> a
        }
        val loser = if (winner === a) b else a
        return winner.copy(
            durationMs = winner.durationMs.takeIf { it > 0L } ?: loser.durationMs,
            viewCount = max(winner.viewCount, loser.viewCount),
            thumbnailUrl = winner.thumbnailUrl ?: loser.thumbnailUrl,
            categoryId = winner.categoryId.ifBlank { loser.categoryId },
            matchedQueries = mergedQueries,
            relevanceScore = max(winner.relevanceScore, loser.relevanceScore)
        )
    }

    /** Howard Hinnant's civil-from-days inverse: days since 1970-01-01. */
    private fun daysSinceEpoch(year: Int, month: Int, day: Int): Long {
        val y = year.toLong() - if (month <= 2) 1L else 0L
        val era = (if (y >= 0L) y else y - 399L) / 400L
        val yoe = y - era * 400L
        val m = month.toLong()
        val doy = (153L * (m + if (m > 2L) -3L else 9L) + 2L) / 5L + day.toLong() - 1L
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        return era * 146_097L + doe - 719_468L
    }
}
