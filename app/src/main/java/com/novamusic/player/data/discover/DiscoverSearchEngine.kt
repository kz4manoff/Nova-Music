package com.novamusic.player.data.discover

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM-testable ranking, fuzzy normalization, deduplication, Top Result selection,
 * and release classification engine for NOVA MUSIC's online Discover search.
 */
object DiscoverSearchEngine {

    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val ARABIC_TASHKEEL_REGEX = Regex("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640]+")
    private val NON_ALNUM_UNICODE_REGEX = Regex("[^\\p{L}\\p{N}\\s]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val COLLAB_HINT_REGEX = Regex("\\b(feat\\.?|ft\\.?|featuring|prod\\.?|with)\\b", RegexOption.IGNORE_CASE)

    /**
     * Equivalence groups for common Moroccan rap Latin/French/Arabizi/Arabic spelling variants.
     * Used strictly for search matching/ranking — never as a fake catalog.
     */
    private val ALIAS_GROUPS: List<Set<String>> = listOf(
        setOf("draganov", "dragnov", "دراجانوف", "دراغانوف"),
        setOf("elgrandetoto", "el grande toto", "grande toto", "toto", "طوطو", "الكراندي طوطو"),
        setOf("stormy", "ستورمي"),
        setOf("dizzydros", "dizzy dros", "dros", "ديزي دروس"),
        setOf("7liwa", "hliwa", "حليوة"),
        setOf("tagne", "طاني"),
        setOf("inkonnu", "inconnu", "انكونو"),
        setOf("l7or", "lhor", "elhor", "الحر"),
        setOf("donbigg", "don bigg", "bigg", "دون بيغ", "البيغ")
    )

    /** Lowercases, strips Latin/Arabic diacritics, unifies Arabic letter forms, and preserves Unicode letters/digits. */
    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val decomposed = Normalizer.normalize(trimmed, Normalizer.Form.NFD)
        return decomposed
            .replace(DIACRITICS_REGEX, "")
            .replace(ARABIC_TASHKEEL_REGEX, "")
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ٱ', 'ا')
            .replace('ى', 'ي')
            .replace('ة', 'ه')
            .lowercase()
            .replace(NON_ALNUM_UNICODE_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    /** Returns normalized alias variants (including the input itself) for Moroccan rap cross-script matching. */
    fun expandAliases(raw: String): Set<String> {
        val norm = normalize(raw)
        if (norm.isEmpty()) return emptySet()
        val compact = norm.replace(" ", "")
        val results = linkedSetOf(norm)
        for (group in ALIAS_GROUPS) {
            val normalizedGroup = group.map { normalize(it) }
            if (normalizedGroup.any { it == norm || it.replace(" ", "") == compact }) {
                results.addAll(normalizedGroup)
            }
        }
        return results
    }

    /** Normalized Levenshtein similarity in [0.0, 1.0]. Fast-paths exact & empty cases. */
    fun similarity(aRaw: String, bRaw: String): Double {
        val a = normalize(aRaw)
        val b = normalize(bRaw)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val maxLen = max(a.length, b.length)
        if (maxLen > 48) {
            return if (a.contains(b) || b.contains(a)) 0.72 else 0.0
        }
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return (1.0 - prev[b.length].toDouble() / maxLen.toDouble()).coerceIn(0.0, 1.0)
    }

    /**
     * Computes a relevance score for a candidate string against the user's query,
     * supporting partial names, prefix hits, token hits, Arabic/French/Latin variants, and light spelling typos.
     */
    fun scoreTextMatch(candidate: String, query: String): Double {
        val c = normalize(candidate)
        val q = normalize(query)
        if (c.isEmpty() || q.isEmpty()) return 0.0
        if (c == q) return 100.0
        val aliases = expandAliases(q)
        if (aliases.any { it == c }) return 98.0
        if (aliases.any { it.length >= 3 && c.contains(it) }) return 90.0
        if (c.startsWith(q)) return 88.0 + (q.length.toDouble() / c.length.toDouble()) * 6.0

        val cCompact = c.replace(" ", "")
        val qCompact = q.replace(" ", "")
        if (cCompact == qCompact) return 96.0
        if (qCompact.length >= 4 && cCompact.contains(qCompact)) return 84.0

        val cTokens = c.split(" ").filter { it.isNotBlank() }
        val qTokens = q.split(" ").filter { it.isNotBlank() }

        if (cTokens.any { it.startsWith(q) }) return 80.0
        if (c.contains(q)) return 70.0

        var tokenBestSum = 0.0
        for (qt in qTokens) {
            var best = 0.0
            for (ct in cTokens) {
                val score = when {
                    ct == qt -> 1.0
                    ct.startsWith(qt) -> 0.90
                    qt.length >= 3 && ct.contains(qt) -> 0.78
                    else -> {
                        val sim = similarity(ct, qt)
                        if (sim >= 0.72) sim * 0.85 else 0.0
                    }
                }
                if (score > best) best = score
            }
            tokenBestSum += best
        }
        return if (qTokens.isNotEmpty()) (tokenBestSum / qTokens.size) * 65.0 else 0.0
    }

    fun deduplicateTracks(tracks: List<DiscoverTrack>): List<DiscoverTrack> {
        val seenIds = HashSet<String>(tracks.size)
        val seenFingerprints = HashSet<String>(tracks.size)
        val result = ArrayList<DiscoverTrack>(tracks.size)
        for (track in tracks) {
            val idKey = "${track.providerId.lowercase()}:${track.externalId.trim()}"
            if (!seenIds.add(idKey)) continue
            val durationBucket = if (track.durationMs > 0L) (track.durationMs / 3_000L) else -1L
            val fp = "${normalize(track.title)}|${normalize(track.artist)}|$durationBucket"
            if (fp.startsWith("|") || seenFingerprints.add(fp)) {
                result.add(track)
            }
        }
        return result
    }

    fun deduplicateAlbums(albums: List<DiscoverAlbum>): List<DiscoverAlbum> {
        val seen = HashSet<String>(albums.size)
        return albums.filter { album ->
            val key = "${album.providerId.lowercase()}:${album.externalId.trim()}"
            seen.add(key)
        }
    }

    fun deduplicateArtists(artists: List<DiscoverArtist>): List<DiscoverArtist> {
        val seen = HashSet<String>(artists.size)
        return artists.filter { artist ->
            val key = "${artist.providerId.lowercase()}:${artist.externalId.trim()}"
            seen.add(key)
        }
    }

    fun deduplicatePlaylists(playlists: List<DiscoverPlaylist>): List<DiscoverPlaylist> {
        val seen = HashSet<String>(playlists.size)
        return playlists.filter { pl ->
            val key = "${pl.providerId.lowercase()}:${pl.externalId.trim()}"
            seen.add(key)
        }
    }

    /** Detects whether a track represents a collaboration / featured appearance for [artistName]. */
    fun isCollaboration(track: DiscoverTrack, artistName: String): Boolean {
        val target = normalize(artistName)
        if (target.isEmpty()) return false
        val primary = normalize(track.artist)
        val title = normalize(track.title)

        val titleHasFeat = COLLAB_HINT_REGEX.containsMatchIn(track.title)
        val artistHasCollabJoin = COLLAB_HINT_REGEX.containsMatchIn(track.artist) ||
            track.artist.contains(" x ", ignoreCase = true) ||
            track.artist.contains(" & ") ||
            track.artist.contains(",")

        if (titleHasFeat || artistHasCollabJoin) return true
        // Track credited to someone else while mentioning this artist in the title.
        if (primary.isNotEmpty() && primary != target && !primary.contains(target) && title.contains(target)) {
            return true
        }
        return false
    }

    /** Separates full Albums/EPs from standalone Singles using track counts & album metadata. */
    fun partitionReleases(
        tracks: List<DiscoverTrack>,
        providerAlbums: List<DiscoverAlbum>
    ): Pair<List<DiscoverAlbum>, List<DiscoverTrack>> {
        val albums = deduplicateAlbums(providerAlbums)
            .sortedByDescending { it.releaseDate.orEmpty() }
        val albumTitles = albums.map { normalize(it.title) }.filter { it.isNotBlank() }.toSet()
        val singles = deduplicateTracks(tracks).filter { track ->
            val alb = normalize(track.album)
            alb.isBlank() || alb == "single" || alb == normalize(track.genre) || alb !in albumTitles
        }
        return albums to singles
    }

    /** Ranks matching songs by query relevance (title + artist + album + genre) and popularity. */
    fun rankTracks(tracks: List<DiscoverTrack>, query: String): List<DiscoverTrack> {
        val unique = deduplicateTracks(tracks)
        if (query.isBlank()) return unique
        return unique.sortedByDescending { track ->
            val titleScore = scoreTextMatch(track.title, query) * 1.15
            val artistScore = scoreTextMatch(track.artist, query) * 1.05
            val albumScore = scoreTextMatch(track.album, query) * 0.65
            val genreScore = scoreTextMatch(track.genre, query) * 0.45
            val best = maxOf(titleScore, artistScore, albumScore, genreScore)
            val popularityBonus = (track.playCount.coerceAtMost(500_000L).toDouble() / 500_000.0) * 8.0
            best + popularityBonus
        }
    }

    fun rankArtists(artists: List<DiscoverArtist>, query: String): List<DiscoverArtist> {
        val unique = deduplicateArtists(artists)
        if (query.isBlank()) return unique
        return unique.sortedByDescending { artist ->
            val nameScore = scoreTextMatch(artist.name, query) * 1.25
            val handleScore = scoreTextMatch(artist.handle.orEmpty(), query) * 0.90
            val followerBonus = (artist.followerCount.coerceAtMost(250_000L).toDouble() / 250_000.0) * 10.0
            max(nameScore, handleScore) + followerBonus
        }
    }

    /** Selects the single best Top Result entity across Artists, Songs, Albums, and Playlists. */
    fun selectTopResult(
        query: String,
        artists: List<DiscoverArtist>,
        songs: List<DiscoverTrack>,
        albums: List<DiscoverAlbum>,
        playlists: List<DiscoverPlaylist>
    ): DiscoverTopResult? {
        if (query.isBlank()) {
            return songs.firstOrNull()?.let { DiscoverTopResult.TrackResult(it) }
                ?: artists.firstOrNull()?.let { DiscoverTopResult.ArtistResult(it) }
        }
        val bestArtist = artists.firstOrNull()
        val bestSong = songs.firstOrNull()
        val bestAlbum = albums.firstOrNull()
        val bestPlaylist = playlists.firstOrNull()

        val artistScore = bestArtist?.let {
            max(scoreTextMatch(it.name, query), scoreTextMatch(it.handle.orEmpty(), query)) + 6.0
        } ?: -1.0
        val songScore = bestSong?.let {
            max(scoreTextMatch(it.title, query), scoreTextMatch(it.artist, query) * 0.88)
        } ?: -1.0
        val albumScore = bestAlbum?.let {
            max(scoreTextMatch(it.title, query), scoreTextMatch(it.artist, query) * 0.82)
        } ?: -1.0
        val playlistScore = bestPlaylist?.let {
            scoreTextMatch(it.title, query) * 0.9
        } ?: -1.0

        val highest = maxOf(artistScore, songScore, albumScore, playlistScore)
        if (highest <= 0.0) {
            return bestSong?.let { DiscoverTopResult.TrackResult(it) }
                ?: bestArtist?.let { DiscoverTopResult.ArtistResult(it) }
                ?: bestAlbum?.let { DiscoverTopResult.AlbumResult(it) }
                ?: bestPlaylist?.let { DiscoverTopResult.PlaylistResult(it) }
        }
        return when {
            artistScore == highest && bestArtist != null -> DiscoverTopResult.ArtistResult(bestArtist)
            songScore == highest && bestSong != null -> DiscoverTopResult.TrackResult(bestSong)
            albumScore == highest && bestAlbum != null -> DiscoverTopResult.AlbumResult(bestAlbum)
            bestPlaylist != null -> DiscoverTopResult.PlaylistResult(bestPlaylist)
            else -> null
        }
    }

    /** Personalizes candidate recommendations using top genres & artists from real history. */
    fun rankRecommendations(
        candidates: List<DiscoverTrack>,
        preferredGenres: List<String>,
        preferredArtists: List<String>
    ): List<DiscoverTrack> {
        val normGenres = preferredGenres.map { normalize(it) }.filter { it.isNotBlank() }.toSet()
        val normArtists = preferredArtists.map { normalize(it) }.filter { it.isNotBlank() }.toSet()
        return deduplicateTracks(candidates).sortedByDescending { track ->
            val g = normalize(track.genre)
            val a = normalize(track.artist)
            var score = 0.0
            if (normArtists.any { a == it || a.contains(it) || it.contains(a) }) score += 45.0
            if (normGenres.any { g == it || g.contains(it) || it.contains(g) }) score += 30.0
            score += (track.playCount.coerceAtMost(200_000L).toDouble() / 200_000.0) * 10.0
            score
        }
    }

    /** Merges paginated tracks preserving order and eliminating duplicates across pages. */
    fun mergePaginatedTracks(
        existing: List<DiscoverTrack>,
        incoming: List<DiscoverTrack>
    ): List<DiscoverTrack> = deduplicateTracks(existing + incoming)

    /** Checks whether a fuzzy search matches close to a target artist name for related-artist grouping. */
    fun filterRelatedArtists(
        candidates: List<DiscoverArtist>,
        targetArtistId: String,
        targetArtistName: String,
        limit: Int = 12
    ): List<DiscoverArtist> {
        val targetNorm = normalize(targetArtistName)
        return deduplicateArtists(candidates)
            .filter { it.externalId != targetArtistId && normalize(it.name) != targetNorm }
            .sortedByDescending { abs(it.followerCount) }
            .take(limit)
    }
}
