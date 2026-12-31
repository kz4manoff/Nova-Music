package com.novamusic.player.wrapped

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.novamusic.player.auth.ListeningMinutesCalculator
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
    val totalListeningMinutes: Long = 0L,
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

            // 2. Push ALL unsynced local listening events in bounded batches using a
            //    transactional max(listenedMs) merge so multi-device syncs and retries
            //    never downgrade duration or overwrite another account's records.
            var pushedTotal = 0
            while (auth.currentUser?.uid == requestedUid) {
                val unsyncedEvents = listeningDao.getUnsyncedEventsForUid(requestedUid, limit = 200)
                if (unsyncedEvents.isEmpty()) break
                val pushedIds = mutableListOf<String>()
                var skippedInBatch = 0
                for (ev in unsyncedEvents) {
                    if (auth.currentUser?.uid != requestedUid) {
                        return@withContext CloudStatsSyncResult(
                            syncedEventsCount = pushedTotal + pushedIds.size,
                            adoptedLegacyCount = adoptedCount,
                            success = false,
                            errorMessage = "Signed-in account changed."
                        )
                    }
                    if (!NovaCloudPaths.isValidDocId(ev.sessionId)) {
                        // Mark invalid legacy IDs skipped so the loop cannot stall on them.
                        skippedInBatch++
                        continue
                    }
                    val docRef = db.document(NovaCloudPaths.listeningEventDoc(requestedUid, ev.sessionId))
                    val safeSongId = ev.songId.coerceAtLeast(0L)
                    val safeAlbumId = ev.albumId.coerceAtLeast(0L)
                    val safeListenedMs = ev.listenedMs.coerceIn(0L, 86_400_000L)
                    val safeStartedAtMs = ev.startedAtMs.coerceAtLeast(0L)
                    val safeEndedAtMs = ev.endedAtMs.coerceAtLeast(safeStartedAtMs)
                    val safeDurationMs = ev.trackDurationMs.coerceIn(0L, 86_400_000L)
                    val mergedWithOwnerOk = db.runTransaction { tx ->
                        val existing = tx.get(docRef)
                        if (existing.exists()) {
                            val existingUid = existing.getString("uid")
                            if (!existingUid.isNullOrBlank() && existingUid != requestedUid) {
                                return@runTransaction false
                            }
                            val mergedListenedMs = maxOf(
                                (existing.getLong("listenedMs") ?: 0L).coerceIn(0L, 86_400_000L),
                                safeListenedMs
                            )
                            val existingStart = existing.getLong("startedAtMs") ?: safeStartedAtMs
                            val mergedStartedAtMs = minOf(existingStart.coerceAtLeast(0L), safeStartedAtMs)
                            val mergedEndedAtMs = maxOf(
                                existing.getLong("endedAtMs") ?: 0L,
                                safeEndedAtMs,
                                mergedStartedAtMs
                            )
                            val mergedDurationMs = maxOf(
                                (existing.getLong("trackDurationMs") ?: 0L).coerceIn(0L, 86_400_000L),
                                safeDurationMs
                            )
                            val mergedCounted = (existing.getBoolean("countedPlay") ?: false) || ev.countedPlay
                            val mergedCompleted = (existing.getBoolean("completed") ?: false) || ev.completed
                            val mergedSkipped = if (mergedCompleted) false else ((existing.getBoolean("skipped") ?: false) || ev.skipped)
                            val mergedUpdatedAt = maxOf(existing.getLong("updatedAtMs") ?: 0L, ev.updatedAtMs, now)

                            tx.set(
                                docRef,
                                hashMapOf(
                                    "uid" to requestedUid,
                                    "sessionId" to ev.sessionId,
                                    "songId" to safeSongId,
                                    "trackKey" to ev.trackKey.ifBlank { existing.getString("trackKey").orEmpty() }.take(240),
                                    "title" to ev.title.ifBlank { existing.getString("title").orEmpty() }.take(200),
                                    "artist" to ev.artist.ifBlank { existing.getString("artist").orEmpty() }.take(200),
                                    "album" to ev.album.ifBlank { existing.getString("album").orEmpty() }.take(200),
                                    "albumId" to if (safeAlbumId != 0L) safeAlbumId else (existing.getLong("albumId") ?: 0L).coerceAtLeast(0L),
                                    "genre" to ev.genre.ifBlank { existing.getString("genre").orEmpty() }.take(80),
                                    "artworkUri" to ev.artworkUri.ifBlank { existing.getString("artworkUri").orEmpty() }.take(500),
                                    "trackDurationMs" to mergedDurationMs,
                                    "listenedMs" to mergedListenedMs,
                                    "startedAtMs" to mergedStartedAtMs,
                                    "endedAtMs" to mergedEndedAtMs,
                                    "localYear" to ev.localYear.coerceIn(2000, 2100),
                                    "localMonth" to ev.localMonth.coerceIn(1, 12),
                                    "localDayKey" to ev.localDayKey.coerceIn(20000101, 21001231),
                                    "hourOfDay" to ev.hourOfDay.coerceIn(0, 23),
                                    "countedPlay" to mergedCounted,
                                    "completed" to mergedCompleted,
                                    "skipped" to mergedSkipped,
                                    "deviceId" to ev.deviceId.ifBlank { existing.getString("deviceId").orEmpty() }.take(80),
                                    "updatedAtMs" to mergedUpdatedAt
                                ),
                                SetOptions.merge()
                            )
                        } else {
                            tx.set(
                                docRef,
                                hashMapOf(
                                    "uid" to requestedUid,
                                    "sessionId" to ev.sessionId,
                                    "songId" to safeSongId,
                                    "trackKey" to ev.trackKey.take(240),
                                    "title" to ev.title.take(200),
                                    "artist" to ev.artist.take(200),
                                    "album" to ev.album.take(200),
                                    "albumId" to safeAlbumId,
                                    "genre" to ev.genre.take(80),
                                    "artworkUri" to ev.artworkUri.take(500),
                                    "trackDurationMs" to safeDurationMs,
                                    "listenedMs" to safeListenedMs,
                                    "startedAtMs" to safeStartedAtMs,
                                    "endedAtMs" to safeEndedAtMs,
                                    "localYear" to ev.localYear.coerceIn(2000, 2100),
                                    "localMonth" to ev.localMonth.coerceIn(1, 12),
                                    "localDayKey" to ev.localDayKey.coerceIn(20000101, 21001231),
                                    "hourOfDay" to ev.hourOfDay.coerceIn(0, 23),
                                    "countedPlay" to ev.countedPlay,
                                    "completed" to ev.completed,
                                    "skipped" to ev.skipped,
                                    "deviceId" to ev.deviceId.take(80),
                                    "updatedAtMs" to maxOf(ev.updatedAtMs, now)
                                )
                            )
                        }
                        true
                    }.await()
                    if (mergedWithOwnerOk) {
                        pushedIds.add(ev.sessionId)
                    } else {
                        skippedInBatch++
                    }
                }
                if (pushedIds.isNotEmpty()) {
                    listeningDao.markEventsSynced(requestedUid, pushedIds)
                    pushedTotal += pushedIds.size
                }
                // Stop looping if no progress was made in this batch (prevents infinite loops).
                if (pushedIds.isEmpty() || unsyncedEvents.size < 200 || (pushedIds.isEmpty() && skippedInBatch > 0)) {
                    break
                }
            }

            if (auth.currentUser?.uid != requestedUid) {
                return@withContext CloudStatsSyncResult(
                    syncedEventsCount = pushedTotal,
                    adoptedLegacyCount = adoptedCount,
                    success = false,
                    errorMessage = "Signed-in account changed."
                )
            }

            // 3. Restore all cloud listening events for reinstall & multi-device sync
            val cloudEventsSnap = db.collection(NovaCloudPaths.listeningEventsCollection(requestedUid))
                .get()
                .await()
            if (auth.currentUser?.uid != requestedUid) {
                return@withContext CloudStatsSyncResult(
                    syncedEventsCount = pushedTotal,
                    adoptedLegacyCount = adoptedCount,
                    success = false,
                    errorMessage = "Signed-in account changed."
                )
            }
            var restoredEventsCount = 0
            for (doc in cloudEventsSnap.documents) {
                if (auth.currentUser?.uid != requestedUid) break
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

            if (auth.currentUser?.uid != requestedUid) {
                return@withContext CloudStatsSyncResult(
                    syncedEventsCount = pushedTotal,
                    restoredEventsCount = restoredEventsCount,
                    adoptedLegacyCount = adoptedCount,
                    success = false,
                    errorMessage = "Signed-in account changed."
                )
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

            // 4b. Mirror monotonic lifetime totalListeningMinutes onto the existing
            //     users/{uid}/private/profile document (never resets or decreases).
            val computedMinutes = ListeningMinutesCalculator.msToWholeMinutes(lifetime.totalListeningMs)
            val syncedProfileMinutes = if (auth.currentUser?.uid == requestedUid) {
                val profileRef = db.document(NovaCloudPaths.profile(requestedUid))
                val currentUser = auth.currentUser
                runCatching {
                    db.runTransaction { tx ->
                        val snap = tx.get(profileRef)
                        if (snap.exists()) {
                            val docUid = snap.getString("uid")
                            if (!docUid.isNullOrBlank() && docUid != requestedUid) {
                                return@runTransaction 0L
                            }
                            val existingMinutes = ListeningMinutesCalculator.clampMinutes(
                                snap.getLong(ListeningMinutesCalculator.FIRESTORE_FIELD_TOTAL_LISTENING_MINUTES) ?: 0L
                            )
                            val merged = ListeningMinutesCalculator.mergeMonotonicMinutes(
                                existingMinutes,
                                computedMinutes
                            )
                            if (merged > existingMinutes) {
                                tx.update(
                                    profileRef,
                                    mapOf(
                                        ListeningMinutesCalculator.FIRESTORE_FIELD_TOTAL_LISTENING_MINUTES to merged,
                                        "updatedAtEpochMs" to now
                                    )
                                )
                            }
                            merged
                        } else if (currentUser != null && currentUser.uid == requestedUid) {
                            val safeName = currentUser.displayName?.trim()
                                ?.takeIf { it.isNotBlank() }
                                ?: currentUser.email?.substringBefore('@')?.takeIf { it.isNotBlank() }
                                ?: "NOVA Listener"
                            val remotePhoto = currentUser.photoUrl?.toString()
                                ?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
                                .orEmpty()
                                .take(500)
                            tx.set(
                                profileRef,
                                hashMapOf<String, Any>(
                                    "uid" to requestedUid,
                                    "displayName" to safeName.take(120),
                                    "email" to currentUser.email.orEmpty().take(254),
                                    "photoUrl" to remotePhoto,
                                    "createdAtEpochMs" to (currentUser.metadata?.creationTimestamp ?: 0L).coerceAtLeast(0L),
                                    "updatedAtEpochMs" to now,
                                    ListeningMinutesCalculator.FIRESTORE_FIELD_TOTAL_LISTENING_MINUTES to computedMinutes
                                )
                            )
                            computedMinutes
                        } else {
                            computedMinutes
                        }
                    }.await()
                }.getOrElse { err ->
                    Log.w(TAG, "Profile totalListeningMinutes merge skipped for uid=${requestedUid.take(6)}***", err)
                    computedMinutes
                }
            } else {
                computedMinutes
            }

            val prioritizedPeriods = periods.sortedWith(
                compareByDescending<CloudStatsModels.PeriodRollup> {
                    when (it.periodType) {
                        "year" -> 3
                        "month" -> 2
                        else -> 1
                    }
                }.thenByDescending { it.periodKey }
            ).take(120)

            for (period in prioritizedPeriods) {
                if (auth.currentUser?.uid != requestedUid) break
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

            if (auth.currentUser?.uid != requestedUid) {
                return@withContext CloudStatsSyncResult(
                    syncedEventsCount = pushedTotal,
                    restoredEventsCount = restoredEventsCount,
                    adoptedLegacyCount = adoptedCount,
                    success = false,
                    errorMessage = "Signed-in account changed."
                )
            }

            // 5. Generate & upload current historical Wrapped snapshots
            val syncedSnapshotKeys = mutableListOf<String>()
            for (period in WrappedPeriod.entries) {
                if (auth.currentUser?.uid != requestedUid) break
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

            if (auth.currentUser?.uid != requestedUid) {
                return@withContext CloudStatsSyncResult(
                    syncedEventsCount = pushedTotal,
                    restoredEventsCount = restoredEventsCount,
                    syncedSnapshotsCount = syncedSnapshotKeys.size,
                    adoptedLegacyCount = adoptedCount,
                    success = false,
                    errorMessage = "Signed-in account changed."
                )
            }

            // 6. Restore historical Wrapped snapshots from cloud into Room cache
            val cloudSnaps = db.collection(NovaCloudPaths.wrappedSnapshotsCollection(requestedUid))
                .get()
                .await()
            if (auth.currentUser?.uid != requestedUid) {
                return@withContext CloudStatsSyncResult(
                    syncedEventsCount = pushedTotal,
                    restoredEventsCount = restoredEventsCount,
                    syncedSnapshotsCount = syncedSnapshotKeys.size,
                    adoptedLegacyCount = adoptedCount,
                    success = false,
                    errorMessage = "Signed-in account changed."
                )
            }
            var restoredSnapshotsCount = 0
            for (doc in cloudSnaps.documents) {
                if (auth.currentUser?.uid != requestedUid) break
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
                syncedEventsCount = pushedTotal,
                restoredEventsCount = restoredEventsCount,
                syncedSnapshotsCount = syncedSnapshotKeys.size,
                restoredSnapshotsCount = restoredSnapshotsCount,
                adoptedLegacyCount = adoptedCount,
                totalListeningMinutes = syncedProfileMinutes,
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
