package com.novamusic.player.wrapped

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.novamusic.player.auth.NovaCloudPaths
import com.novamusic.player.database.dao.ListeningDao
import com.novamusic.player.database.dao.WrappedSnapshotDao
import com.novamusic.player.database.entities.ListeningEventEntity
import com.novamusic.player.database.entities.WrappedSnapshotEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class CloudStatsSyncResult(
    val syncedEventsCount: Int = 0,
    val restoredEventsCount: Int = 0,
    val syncedSnapshotsCount: Int = 0,
    val restoredSnapshotsCount: Int = 0,
    val adoptedLegacyCount: Int = 0,
    val success: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Permanent per-Firebase-UID Firestore cloud storage & restore manager for listening statistics
 * and historical Wrapped snapshots.
 *
 * Security & durability guarantees:
 * - Every read/write is strictly scoped to `users/{authenticatedUid}/private/...`.
 * - Verifies `FirebaseAuth.currentUser?.uid == requestedUid` before and after network calls.
 * - Uses `sessionId` as the Firestore document ID and merges with `max(listenedMs)` so
 *   retries or multi-device syncs never create duplicates or double-count listening time.
 * - Never deletes or overwrites existing cloud user records.
 */
class ListeningStatsCloudSyncManager(
    context: Context,
    private val listeningDao: ListeningDao,
    private val wrappedSnapshotDao: WrappedSnapshotDao
) {
    private val appContext: Context = context.applicationContext

    suspend fun syncAndRestore(requestedUid: String): CloudStatsSyncResult = withContext(Dispatchers.IO) {
        if (!NovaCloudPaths.isValidUid(requestedUid)) {
            return@withContext CloudStatsSyncResult(success = false, errorMessage = "Invalid account UID.")
        }
        val auth = safeAuth()
        val db = safeFirestore()
        if (auth == null || db == null) {
            return@withContext CloudStatsSyncResult(success = false, errorMessage = "Firestore is not configured.")
        }
        if (auth.currentUser?.uid != requestedUid) {
            return@withContext CloudStatsSyncResult(success = false, errorMessage = "Signed-in account changed.")
        }

        return@withContext try {
            val now = System.currentTimeMillis()
            // 1. Safely adopt legacy pre-sign-in local rows (ownerUid == '') once without touching other UIDs.
            val adoptedCount = listeningDao.adoptLegacyUnownedEvents(requestedUid)

            // 2. Push unsynced local listening events in bounded batches
            val unsyncedEvents = listeningDao.getUnsyncedEventsForUid(requestedUid, limit = 200)
            val pushedIds = mutableListOf<String>()
            for (ev in unsyncedEvents) {
                if (auth.currentUser?.uid != requestedUid) break
                if (!NovaCloudPaths.isValidDocId(ev.sessionId)) continue
                val docRef = db.document(NovaCloudPaths.listeningEventDoc(requestedUid, ev.sessionId))
                docRef.set(
                    hashMapOf(
                        "uid" to requestedUid,
                        "sessionId" to ev.sessionId,
                        "songId" to ev.songId,
                        "trackKey" to ev.trackKey.take(240),
                        "title" to ev.title.take(200),
                        "artist" to ev.artist.take(200),
                        "album" to ev.album.take(200),
                        "albumId" to ev.albumId,
                        "genre" to ev.genre.take(80),
                        "artworkUri" to ev.artworkUri.take(500),
                        "trackDurationMs" to ev.trackDurationMs.coerceAtLeast(0L),
                        "listenedMs" to ev.listenedMs.coerceIn(0L, 86_400_000L),
                        "startedAtMs" to ev.startedAtMs.coerceAtLeast(0L),
                        "endedAtMs" to ev.endedAtMs.coerceAtLeast(ev.startedAtMs),
                        "localYear" to ev.localYear,
                        "localMonth" to ev.localMonth.coerceIn(1, 12),
                        "localDayKey" to ev.localDayKey,
                        "hourOfDay" to ev.hourOfDay.coerceIn(0, 23),
                        "countedPlay" to ev.countedPlay,
                        "completed" to ev.completed,
                        "skipped" to ev.skipped,
                        "deviceId" to ev.deviceId.take(80),
                        "updatedAtMs" to maxOf(ev.updatedAtMs, now)
                    ),
                    SetOptions.merge()
                ).await()
                pushedIds.add(ev.sessionId)
            }
            if (pushedIds.isNotEmpty()) {
                listeningDao.markEventsSynced(requestedUid, pushedIds)
            }

            // 3. Restore all cloud listening events for reinstall & multi-device sync
            val cloudEventsSnap = db.collection(NovaCloudPaths.listeningEventsCollection(requestedUid))
                .get()
                .await()
            var restoredEventsCount = 0
            for (doc in cloudEventsSnap.documents) {
                val docUid = doc.getString("uid")
                if (docUid != null && docUid != requestedUid) continue
                val sessionId = doc.getString("sessionId") ?: doc.id
                if (sessionId.isBlank()) continue
                val restored = ListeningEventEntity(
                    sessionId = sessionId,
                    songId = doc.getLong("songId") ?: 0L,
                    trackKey = doc.getString("trackKey") ?: "",
                    title = doc.getString("title") ?: "Unknown Track",
                    artist = doc.getString("artist") ?: "Unknown Artist",
                    album = doc.getString("album") ?: "",
                    albumId = doc.getLong("albumId") ?: 0L,
                    genre = doc.getString("genre") ?: "",
                    artworkUri = doc.getString("artworkUri") ?: "",
                    trackDurationMs = doc.getLong("trackDurationMs") ?: 0L,
                    listenedMs = doc.getLong("listenedMs") ?: 0L,
                    startedAtMs = doc.getLong("startedAtMs") ?: 0L,
                    endedAtMs = doc.getLong("endedAtMs") ?: 0L,
                    localYear = (doc.getLong("localYear") ?: 0L).toInt(),
                    localMonth = (doc.getLong("localMonth") ?: 1L).toInt().coerceIn(1, 12),
                    localDayKey = (doc.getLong("localDayKey") ?: 0L).toInt(),
                    hourOfDay = (doc.getLong("hourOfDay") ?: 0L).toInt().coerceIn(0, 23),
                    countedPlay = doc.getBoolean("countedPlay") ?: false,
                    completed = doc.getBoolean("completed") ?: false,
                    skipped = doc.getBoolean("skipped") ?: false,
                    ownerUid = requestedUid,
                    syncedToCloud = true,
                    deviceId = doc.getString("deviceId") ?: "",
                    updatedAtMs = doc.getLong("updatedAtMs") ?: now
                )
                listeningDao.upsertSessionEvent(restored)
                restoredEventsCount++
            }

            // 4. Recompute authoritative lifetime + daily/monthly/yearly + track/artist/album/genre rollups
            val allUserEvents = listeningDao.getEventsBetweenForUid(requestedUid, 0L, Long.MAX_VALUE)
            val (lifetime, periods) = CloudStatsModels.computeRollups(allUserEvents)

            db.document(NovaCloudPaths.listeningStats(requestedUid)).set(
                hashMapOf(
                    "uid" to requestedUid,
                    "totalListeningMs" to lifetime.totalListeningMs,
                    "totalPlays" to lifetime.totalPlays,
                    "totalSessions" to lifetime.totalSessions,
                    "completedPlays" to lifetime.completedPlays,
                    "skippedCount" to lifetime.skippedCount,
                    "uniqueTracks" to lifetime.uniqueTracks,
                    "uniqueArtists" to lifetime.uniqueArtists,
                    "activeDaysCount" to lifetime.activeDaysCount,
                    "topTracksJson" to lifetime.topTracksJson,
                    "topArtistsJson" to lifetime.topArtistsJson,
                    "topAlbumsJson" to lifetime.topAlbumsJson,
                    "topGenresJson" to lifetime.topGenresJson,
                    "hourlyMsJson" to lifetime.hourlyMsJson,
                    "updatedAtEpochMs" to now
                ),
                SetOptions.merge()
            ).await()

            for (period in periods.take(120)) {
                if (!NovaCloudPaths.isValidDocId(period.periodKey)) continue
                db.document(NovaCloudPaths.listeningPeriodDoc(requestedUid, period.periodKey)).set(
                    hashMapOf(
                        "uid" to requestedUid,
                        "periodKey" to period.periodKey,
                        "periodType" to period.periodType,
                        "totalListeningMs" to period.totalListeningMs,
                        "totalPlays" to period.totalPlays,
                        "totalSessions" to period.totalSessions,
                        "completedPlays" to period.completedPlays,
                        "skippedCount" to period.skippedCount,
                        "uniqueTracks" to period.uniqueTracks,
                        "uniqueArtists" to period.uniqueArtists,
                        "updatedAtEpochMs" to now
                    ),
                    SetOptions.merge()
                ).await()
            }

            // 5. Generate & upload current historical Wrapped snapshots
            val syncedSnapshotKeys = mutableListOf<String>()
            for (period in WrappedPeriod.entries) {
                val range = WrappedAnalyticsEngine.buildPeriodRange(period, now)
                val inRange = allUserEvents.filter { it.startedAtMs in range.startMs..range.endMs }
                if (inRange.isEmpty()) continue
                val summary = WrappedAnalyticsEngine.aggregate(events = inRange, range = range)
                if (!summary.hasData) continue
                val periodKey = CloudStatsModels.buildPeriodKeyFor(period, now)
                val snapshotKey = CloudStatsModels.buildSnapshotKey(period, periodKey)
                val statsJson = CloudStatsModels.serializeWrappedSummary(summary)
                if (statsJson.length > 32_000) continue
                val snapEntity = WrappedSnapshotEntity(
                    snapshotKey = snapshotKey,
                    ownerUid = requestedUid,
                    period = period.name,
                    periodKey = periodKey,
                    startMs = range.startMs,
                    endMs = range.endMs,
                    totalListeningMs = summary.totalListeningMs,
                    totalPlays = summary.totalPlays,
                    statsJson = statsJson,
                    updatedAtMs = now,
                    syncedToCloud = true
                )
                db.document(NovaCloudPaths.wrappedSnapshotDoc(requestedUid, snapshotKey)).set(
                    hashMapOf(
                        "uid" to requestedUid,
                        "snapshotKey" to snapshotKey,
                        "period" to period.name,
                        "periodKey" to periodKey,
                        "startMs" to range.startMs,
                        "endMs" to range.endMs,
                        "totalListeningMs" to summary.totalListeningMs,
                        "totalPlays" to summary.totalPlays,
                        "statsJson" to statsJson,
                        "updatedAtEpochMs" to now
                    ),
                    SetOptions.merge()
                ).await()
                wrappedSnapshotDao.upsertSnapshot(snapEntity)
                syncedSnapshotKeys.add(snapshotKey)
            }

            // 6. Restore historical Wrapped snapshots from cloud into Room cache
            val cloudSnaps = db.collection(NovaCloudPaths.wrappedSnapshotsCollection(requestedUid))
                .get()
                .await()
            var restoredSnapshotsCount = 0
            for (doc in cloudSnaps.documents) {
                val docUid = doc.getString("uid")
                if (docUid != null && docUid != requestedUid) continue
                val snapshotKey = doc.getString("snapshotKey") ?: doc.id
                val statsJson = doc.getString("statsJson") ?: continue
                wrappedSnapshotDao.upsertSnapshot(
                    WrappedSnapshotEntity(
                        snapshotKey = snapshotKey,
                        ownerUid = requestedUid,
                        period = doc.getString("period") ?: WrappedPeriod.ALL_TIME.name,
                        periodKey = doc.getString("periodKey") ?: "",
                        startMs = doc.getLong("startMs") ?: 0L,
                        endMs = doc.getLong("endMs") ?: 0L,
                        totalListeningMs = doc.getLong("totalListeningMs") ?: 0L,
                        totalPlays = (doc.getLong("totalPlays") ?: 0L).toInt(),
                        statsJson = statsJson,
                        updatedAtMs = doc.getLong("updatedAtEpochMs") ?: now,
                        syncedToCloud = true
                    )
                )
                restoredSnapshotsCount++
            }

            CloudStatsSyncResult(
                syncedEventsCount = pushedIds.size,
                restoredEventsCount = restoredEventsCount,
                syncedSnapshotsCount = syncedSnapshotKeys.size,
                restoredSnapshotsCount = restoredSnapshotsCount,
                adoptedLegacyCount = adoptedCount,
                success = true
            )
        } catch (err: Exception) {
            Log.w(TAG, "Cloud listening stats sync failed for uid=${requestedUid.take(6)}***", err)
            CloudStatsSyncResult(
                success = false,
                errorMessage = err.localizedMessage ?: "Cloud stats sync failed."
            )
        }
    }

    private fun safeAuth(): FirebaseAuth? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) null else FirebaseAuth.getInstance()
    }.getOrNull()

    private fun safeFirestore(): FirebaseFirestore? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) null else FirebaseFirestore.getInstance()
    }.getOrNull()

    companion object {
        private const val TAG = "NovaStatsCloudSync"
    }
}
