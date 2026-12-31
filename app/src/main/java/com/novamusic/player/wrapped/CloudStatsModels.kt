package com.novamusic.player.wrapped

import com.novamusic.player.database.entities.ListeningEventEntity
import com.novamusic.player.database.entities.WrappedSnapshotEntity
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Pure, JVM-testable helpers for cloud listening statistics aggregation, deduplication,
 * period key generation, and historical Wrapped snapshot serialization.
 */
object CloudStatsModels {

    private val INVALID_GENRE_TOKENS = setOf(
        "", "unknown", "<unknown>", "unknown genre", "none", "null", "n/a", "other", "misc"
    )
    private val INVALID_ARTIST_TOKENS = setOf("", "unknown", "<unknown>", "unknown artist")
    private val INVALID_ALBUM_TOKENS = setOf("", "unknown", "<unknown>", "unknown album")

    data class PeriodRollup(
        val periodKey: String,
        val periodType: String, // "day" | "month" | "year"
        val totalListeningMs: Long,
        val totalPlays: Int,
        val totalSessions: Int,
        val completedPlays: Int,
        val skippedCount: Int,
        val uniqueTracks: Int,
        val uniqueArtists: Int
    )

    data class LifetimeRollup(
        val totalListeningMs: Long,
        val totalPlays: Int,
        val totalSessions: Int,
        val completedPlays: Int,
        val skippedCount: Int,
        val uniqueTracks: Int,
        val uniqueArtists: Int,
        val activeDaysCount: Int,
        val topTracksJson: String,
        val topArtistsJson: String,
        val topAlbumsJson: String,
        val topGenresJson: String,
        val hourlyMsJson: String
    )

    fun buildPeriodKeyFor(period: WrappedPeriod, nowMs: Long = System.currentTimeMillis(), zoneId: ZoneId = ZoneId.systemDefault()): String {
        val date = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        return when (period) {
            WrappedPeriod.THIS_MONTH -> date.format(DateTimeFormatter.ofPattern("yyyy-MM"))
            WrappedPeriod.LAST_MONTH -> date.minusMonths(1).format(DateTimeFormatter.ofPattern("yyyy-MM"))
            WrappedPeriod.THIS_YEAR -> date.year.toString()
            WrappedPeriod.PREVIOUS_YEAR -> (date.year - 1).toString()
            WrappedPeriod.ALL_TIME -> "lifetime"
        }
    }

    fun buildSnapshotKey(period: WrappedPeriod, periodKey: String): String =
        "${period.name}_$periodKey".replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128)

    fun mergeEvents(existing: ListeningEventEntity?, incoming: ListeningEventEntity): ListeningEventEntity {
        if (existing == null) return incoming
        // Strict account isolation: never overwrite one UID's session record with another UID.
        val preservedOwner = when {
            existing.ownerUid.isNotBlank() && incoming.ownerUid.isNotBlank() && existing.ownerUid != incoming.ownerUid ->
                existing.ownerUid
            incoming.ownerUid.isNotBlank() -> incoming.ownerUid
            else -> existing.ownerUid
        }
        val completed = existing.completed || incoming.completed
        return incoming.copy(
            id = existing.id,
            listenedMs = maxOf(existing.listenedMs, incoming.listenedMs),
            startedAtMs = minOf(existing.startedAtMs, incoming.startedAtMs),
            endedAtMs = maxOf(existing.endedAtMs, incoming.endedAtMs),
            trackDurationMs = maxOf(existing.trackDurationMs, incoming.trackDurationMs),
            countedPlay = existing.countedPlay || incoming.countedPlay,
            completed = completed,
            skipped = if (completed) false else (existing.skipped || incoming.skipped),
            ownerUid = preservedOwner,
            syncedToCloud = existing.syncedToCloud || incoming.syncedToCloud,
            deviceId = incoming.deviceId.ifBlank { existing.deviceId },
            updatedAtMs = maxOf(existing.updatedAtMs, incoming.updatedAtMs)
        )
    }

    fun deduplicateBySession(events: List<ListeningEventEntity>): List<ListeningEventEntity> {
        val bySession = LinkedHashMap<String, ListeningEventEntity>()
        for (ev in events) {
            bySession[ev.sessionId] = mergeEvents(bySession[ev.sessionId], ev)
        }
        return bySession.values.toList()
    }

    fun computeRollups(rawEvents: List<ListeningEventEntity>, maxTopItems: Int = 25): Pair<LifetimeRollup, List<PeriodRollup>> {
        val events = deduplicateBySession(rawEvents)
        var totalMs = 0L
        var totalPlays = 0
        var completed = 0
        var skipped = 0
        val tracks = HashSet<String>()
        val artists = HashSet<String>()
        val days = HashSet<Int>()

        data class Bucket(val key: String, val label: String, val subtitle: String, var artwork: String, var ms: Long, var plays: Int)
        val trackMap = HashMap<String, Bucket>()
        val artistMap = HashMap<String, Bucket>()
        val albumMap = HashMap<String, Bucket>()
        val genreMap = HashMap<String, Bucket>()
        val hourly = LongArray(24)

        class MutablePeriod(val type: String) {
            var ms = 0L
            var plays = 0
            var sessions = 0
            var comp = 0
            var skip = 0
            val pTracks = HashSet<String>()
            val pArtists = HashSet<String>()
        }
        val periodMap = HashMap<String, MutablePeriod>()

        fun touchPeriod(key: String, type: String, ev: ListeningEventEntity) {
            val p = periodMap.getOrPut(key) { MutablePeriod(type) }
            p.ms += ev.listenedMs
            p.sessions += 1
            if (ev.countedPlay) p.plays += 1
            if (ev.completed) p.comp += 1
            if (ev.skipped) p.skip += 1
            p.pTracks.add(ev.trackKey)
            val aNorm = ev.artist.trim().lowercase()
            if (aNorm !in INVALID_ARTIST_TOKENS) p.pArtists.add(aNorm)
        }

        for (ev in events) {
            totalMs += ev.listenedMs
            if (ev.countedPlay) totalPlays += 1
            if (ev.completed) completed += 1
            if (ev.skipped) skipped += 1
            tracks.add(ev.trackKey)
            days.add(ev.localDayKey)
            if (ev.hourOfDay in 0..23) hourly[ev.hourOfDay] += ev.listenedMs

            val tb = trackMap.getOrPut(ev.trackKey) { Bucket(ev.trackKey, ev.title, ev.artist, ev.artworkUri, 0L, 0) }
            tb.ms += ev.listenedMs
            if (ev.countedPlay) tb.plays += 1
            if (tb.artwork.isBlank() && ev.artworkUri.isNotBlank()) tb.artwork = ev.artworkUri

            val aNorm = ev.artist.trim().lowercase()
            if (aNorm !in INVALID_ARTIST_TOKENS) {
                artists.add(aNorm)
                val ab = artistMap.getOrPut(aNorm) { Bucket(aNorm, ev.artist, "", ev.artworkUri, 0L, 0) }
                ab.ms += ev.listenedMs
                if (ev.countedPlay) ab.plays += 1
                if (ab.artwork.isBlank() && ev.artworkUri.isNotBlank()) ab.artwork = ev.artworkUri
            }

            val albNorm = ev.album.trim().lowercase()
            if (albNorm !in INVALID_ALBUM_TOKENS) {
                val albKey = "$albNorm|$aNorm"
                val alb = albumMap.getOrPut(albKey) { Bucket(albKey, ev.album, ev.artist, ev.artworkUri, 0L, 0) }
                alb.ms += ev.listenedMs
                if (ev.countedPlay) alb.plays += 1
                if (alb.artwork.isBlank() && ev.artworkUri.isNotBlank()) alb.artwork = ev.artworkUri
            }

            val gNorm = ev.genre.trim().lowercase()
            if (gNorm !in INVALID_GENRE_TOKENS) {
                val gb = genreMap.getOrPut(gNorm) { Bucket(gNorm, ev.genre.trim(), "", "", 0L, 0) }
                gb.ms += ev.listenedMs
                if (ev.countedPlay) gb.plays += 1
            }

            val monthStr = ev.localMonth.toString().padStart(2, '0')
            touchPeriod("day_${ev.localDayKey}", "day", ev)
            touchPeriod("month_${ev.localYear}-$monthStr", "month", ev)
            touchPeriod("year_${ev.localYear}", "year", ev)
        }

        fun toJsonArray(map: Map<String, Bucket>): String {
            val arr = JSONArray()
            map.values
                .sortedWith(compareByDescending<Bucket> { it.ms }.thenByDescending { it.plays })
                .take(maxTopItems)
                .forEach { b ->
                    arr.put(
                        JSONObject()
                            .put("key", b.key)
                            .put("label", b.label)
                            .put("subtitle", b.subtitle)
                            .put("artworkUri", b.artwork)
                            .put("listenedMs", b.ms)
                            .put("playCount", b.plays)
                    )
                }
            return arr.toString()
        }

        val hourlyObj = JSONObject()
        for (h in 0..23) {
            if (hourly[h] > 0L) hourlyObj.put(h.toString(), hourly[h])
        }

        val lifetime = LifetimeRollup(
            totalListeningMs = totalMs,
            totalPlays = totalPlays,
            totalSessions = events.size,
            completedPlays = completed,
            skippedCount = skipped,
            uniqueTracks = tracks.size,
            uniqueArtists = artists.size,
            activeDaysCount = days.size,
            topTracksJson = toJsonArray(trackMap),
            topArtistsJson = toJsonArray(artistMap),
            topAlbumsJson = toJsonArray(albumMap),
            topGenresJson = toJsonArray(genreMap),
            hourlyMsJson = hourlyObj.toString()
        )

        val periods = periodMap.entries.map { (k, p) ->
            PeriodRollup(
                periodKey = k,
                periodType = p.type,
                totalListeningMs = p.ms,
                totalPlays = p.plays,
                totalSessions = p.sessions,
                completedPlays = p.comp,
                skippedCount = p.skip,
                uniqueTracks = p.pTracks.size,
                uniqueArtists = p.pArtists.size
            )
        }

        return lifetime to periods
    }

    fun serializeWrappedSummary(stats: WrappedSummaryStats): String {
        val obj = JSONObject()
            .put("period", stats.periodRange.period.name)
            .put("startMs", stats.periodRange.startMs)
            .put("endMs", stats.periodRange.endMs)
            .put("displayTitle", stats.periodRange.displayTitle)
            .put("subtitle", stats.periodRange.subtitle)
            .put("hasData", stats.hasData)
            .put("totalListeningMs", stats.totalListeningMs)
            .put("totalPlays", stats.totalPlays)
            .put("totalSessions", stats.totalSessions)
            .put("uniqueTracks", stats.uniqueTracks)
            .put("uniqueArtists", stats.uniqueArtists)
            .put("completedPlays", stats.completedPlays)
            .put("skippedCount", stats.skippedCount)
            .put("activeDaysCount", stats.activeDaysCount)
            .put("longestStreakDays", stats.longestStreakDays)
            .put("peakHour", stats.peakHour)
            .put("peakWindowLabel", stats.peakWindowLabel)
            .put("mostActiveDayLabel", stats.mostActiveDayLabel)
            .put("primaryArtworkUri", stats.primaryArtworkUri)
            .put("hasReliableGenres", stats.hasReliableGenres)

        stats.topArtist?.let {
            obj.put(
                "topArtist",
                JSONObject()
                    .put("name", it.name)
                    .put("artworkUri", it.artworkUri)
                    .put("totalListeningMs", it.totalListeningMs)
                    .put("playCount", it.playCount)
                    .put("uniqueTracksCount", it.uniqueTracksCount)
                    .put("sharePercent", it.sharePercent)
                    .put("rank", it.rank)
            )
        }

        val artistsArr = JSONArray()
        stats.topArtists.take(5).forEach {
            artistsArr.put(
                JSONObject()
                    .put("rank", it.rank)
                    .put("name", it.name)
                    .put("artworkUri", it.artworkUri)
                    .put("totalListeningMs", it.totalListeningMs)
                    .put("playCount", it.playCount)
                    .put("uniqueTracksCount", it.uniqueTracksCount)
                    .put("sharePercent", it.sharePercent)
            )
        }
        obj.put("topArtists", artistsArr)

        stats.personality?.let { p ->
            val hlArr = JSONArray()
            p.highlights.take(4).forEach { hlArr.put(it) }
            obj.put(
                "personality",
                JSONObject()
                    .put("archetypeTitle", p.archetypeTitle)
                    .put("badgeLabel", p.badgeLabel)
                    .put("description", p.description)
                    .put("highlights", hlArr)
            )
        }

        val hourlyArr = JSONArray()
        stats.hourlyActivity.forEach {
            hourlyArr.put(
                JSONObject()
                    .put("h", it.hourOfDay)
                    .put("ms", it.totalListeningMs)
                    .put("p", it.playCount)
            )
        }
        obj.put("hourlyActivity", hourlyArr)

        val songsArr = JSONArray()
        stats.topSongs.forEach {
            songsArr.put(
                JSONObject()
                    .put("rank", it.rank)
                    .put("songId", it.songId)
                    .put("trackKey", it.trackKey)
                    .put("title", it.title)
                    .put("artist", it.artist)
                    .put("album", it.album)
                    .put("artworkUri", it.artworkUri)
                    .put("playCount", it.playCount)
                    .put("totalListeningMs", it.totalListeningMs)
            )
        }
        obj.put("topSongs", songsArr)

        val albumsArr = JSONArray()
        stats.topAlbums.forEach {
            albumsArr.put(
                JSONObject()
                    .put("rank", it.rank)
                    .put("albumId", it.albumId)
                    .put("name", it.name)
                    .put("artist", it.artist)
                    .put("artworkUri", it.artworkUri)
                    .put("playCount", it.playCount)
                    .put("totalListeningMs", it.totalListeningMs)
            )
        }
        obj.put("topAlbums", albumsArr)

        val genresArr = JSONArray()
        stats.topGenres.forEach {
            genresArr.put(
                JSONObject()
                    .put("name", it.name)
                    .put("percent", it.percent)
                    .put("totalListeningMs", it.totalListeningMs)
                    .put("playCount", it.playCount)
            )
        }
        obj.put("topGenres", genresArr)

        val monthsArr = JSONArray()
        stats.monthlyActivity.forEach {
            monthsArr.put(
                JSONObject()
                    .put("monthKey", it.monthKey)
                    .put("label", it.label)
                    .put("shortLabel", it.shortLabel)
                    .put("totalListeningMs", it.totalListeningMs)
                    .put("playCount", it.playCount)
            )
        }
        obj.put("monthlyActivity", monthsArr)

        return obj.toString()
    }

    fun deserializeWrappedSummary(snapshot: WrappedSnapshotEntity): WrappedSummaryStats? {
        return runCatching {
            val obj = JSONObject(snapshot.statsJson)
            val period = runCatching { WrappedPeriod.valueOf(obj.optString("period", snapshot.period)) }
                .getOrDefault(WrappedPeriod.ALL_TIME)
            val range = WrappedPeriodRange(
                period = period,
                startMs = obj.optLong("startMs", snapshot.startMs),
                endMs = obj.optLong("endMs", snapshot.endMs),
                displayTitle = obj.optString("displayTitle", period.shortLabel),
                subtitle = obj.optString("subtitle", snapshot.periodKey)
            )
            val topArtistObj = obj.optJSONObject("topArtist")
            val topArtist = topArtistObj?.let {
                WrappedTopArtist(
                    name = it.optString("name"),
                    artworkUri = it.optString("artworkUri"),
                    totalListeningMs = it.optLong("totalListeningMs"),
                    playCount = it.optInt("playCount"),
                    uniqueTracksCount = it.optInt("uniqueTracksCount"),
                    sharePercent = it.optInt("sharePercent"),
                    rank = it.optInt("rank", 1)
                )
            }
            val topArtistsList = mutableListOf<WrappedTopArtist>()
            val artistsArr = obj.optJSONArray("topArtists")
            if (artistsArr != null) {
                for (i in 0 until artistsArr.length()) {
                    val a = artistsArr.optJSONObject(i) ?: continue
                    topArtistsList.add(
                        WrappedTopArtist(
                            name = a.optString("name"),
                            artworkUri = a.optString("artworkUri"),
                            totalListeningMs = a.optLong("totalListeningMs"),
                            playCount = a.optInt("playCount"),
                            uniqueTracksCount = a.optInt("uniqueTracksCount"),
                            sharePercent = a.optInt("sharePercent"),
                            rank = a.optInt("rank", i + 1)
                        )
                    )
                }
            }
            val resolvedTopArtists = if (topArtistsList.isNotEmpty()) {
                topArtistsList
            } else {
                listOfNotNull(topArtist)
            }
            val personalityObj = obj.optJSONObject("personality")
            val personality = personalityObj?.let { p ->
                val hlArr = p.optJSONArray("highlights")
                val hl = mutableListOf<String>()
                if (hlArr != null) {
                    for (i in 0 until hlArr.length()) {
                        hlArr.optString(i).takeIf { it.isNotBlank() }?.let(hl::add)
                    }
                }
                val title = p.optString("archetypeTitle")
                if (title.isNotBlank()) {
                    WrappedPersonality(
                        archetypeTitle = title,
                        badgeLabel = p.optString("badgeLabel"),
                        description = p.optString("description"),
                        highlights = hl
                    )
                } else null
            }
            val hourly = mutableListOf<WrappedHourStat>()
            val hourlyArr = obj.optJSONArray("hourlyActivity")
            if (hourlyArr != null) {
                for (i in 0 until hourlyArr.length()) {
                    val hObj = hourlyArr.optJSONObject(i) ?: continue
                    hourly.add(
                        WrappedHourStat(
                            hourOfDay = hObj.optInt("h", i),
                            totalListeningMs = hObj.optLong("ms"),
                            playCount = hObj.optInt("p")
                        )
                    )
                }
            }
            val songs = mutableListOf<WrappedTopSong>()
            val songsArr = obj.optJSONArray("topSongs")
            if (songsArr != null) {
                for (i in 0 until songsArr.length()) {
                    val s = songsArr.optJSONObject(i) ?: continue
                    songs.add(
                        WrappedTopSong(
                            rank = s.optInt("rank", i + 1),
                            songId = s.optLong("songId"),
                            trackKey = s.optString("trackKey"),
                            title = s.optString("title"),
                            artist = s.optString("artist"),
                            album = s.optString("album"),
                            artworkUri = s.optString("artworkUri"),
                            playCount = s.optInt("playCount"),
                            totalListeningMs = s.optLong("totalListeningMs")
                        )
                    )
                }
            }
            val albums = mutableListOf<WrappedTopAlbum>()
            val albumsArr = obj.optJSONArray("topAlbums")
            if (albumsArr != null) {
                for (i in 0 until albumsArr.length()) {
                    val a = albumsArr.optJSONObject(i) ?: continue
                    albums.add(
                        WrappedTopAlbum(
                            rank = a.optInt("rank", i + 1),
                            albumId = a.optLong("albumId"),
                            name = a.optString("name"),
                            artist = a.optString("artist"),
                            artworkUri = a.optString("artworkUri"),
                            playCount = a.optInt("playCount"),
                            totalListeningMs = a.optLong("totalListeningMs")
                        )
                    )
                }
            }
            val genres = mutableListOf<WrappedGenreStat>()
            val genresArr = obj.optJSONArray("topGenres")
            if (genresArr != null) {
                for (i in 0 until genresArr.length()) {
                    val g = genresArr.optJSONObject(i) ?: continue
                    genres.add(
                        WrappedGenreStat(
                            name = g.optString("name"),
                            percent = g.optInt("percent"),
                            totalListeningMs = g.optLong("totalListeningMs"),
                            playCount = g.optInt("playCount")
                        )
                    )
                }
            }
            val months = mutableListOf<WrappedMonthStat>()
            val monthsArr = obj.optJSONArray("monthlyActivity")
            if (monthsArr != null) {
                for (i in 0 until monthsArr.length()) {
                    val m = monthsArr.optJSONObject(i) ?: continue
                    months.add(
                        WrappedMonthStat(
                            monthKey = m.optString("monthKey"),
                            label = m.optString("label"),
                            shortLabel = m.optString("shortLabel"),
                            totalListeningMs = m.optLong("totalListeningMs"),
                            playCount = m.optInt("playCount")
                        )
                    )
                }
            }
            WrappedSummaryStats(
                periodRange = range,
                hasData = obj.optBoolean("hasData", snapshot.totalListeningMs > 0L),
                totalListeningMs = obj.optLong("totalListeningMs", snapshot.totalListeningMs),
                totalPlays = obj.optInt("totalPlays", snapshot.totalPlays),
                totalSessions = obj.optInt("totalSessions"),
                uniqueTracks = obj.optInt("uniqueTracks"),
                uniqueArtists = obj.optInt("uniqueArtists"),
                completedPlays = obj.optInt("completedPlays"),
                skippedCount = obj.optInt("skippedCount"),
                activeDaysCount = obj.optInt("activeDaysCount"),
                longestStreakDays = obj.optInt("longestStreakDays"),
                topArtist = topArtist ?: resolvedTopArtists.firstOrNull(),
                topArtists = resolvedTopArtists,
                topSongs = songs,
                topAlbums = albums,
                hasReliableGenres = obj.optBoolean("hasReliableGenres"),
                topGenres = genres,
                hourlyActivity = hourly,
                monthlyActivity = months,
                peakHour = obj.optInt("peakHour"),
                peakWindowLabel = obj.optString("peakWindowLabel"),
                mostActiveDayLabel = obj.optString("mostActiveDayLabel"),
                personality = personality,
                primaryArtworkUri = obj.optString("primaryArtworkUri")
            )
        }.getOrNull()
    }
}
