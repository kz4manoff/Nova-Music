package com.novamusic.player.wrapped

import com.novamusic.player.database.dao.ListeningDao
import com.novamusic.player.database.dao.WrappedSnapshotDao
import com.novamusic.player.database.entities.ListeningEventEntity
import com.novamusic.player.database.entities.WrappedSnapshotEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Cloud-backed, offline-cached repository for permanent per-UID listening statistics,
 * chronological listening history, and historical Wrapped snapshots.
 *
 * Keeps existing Room rows non-destructively, isolates queries by active Firebase UID,
 * and falls back to cached Wrapped snapshots when raw events are still syncing after reinstall.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WrappedRepository(
    private val listeningDao: ListeningDao,
    private val wrappedSnapshotDao: WrappedSnapshotDao? = null,
    private val cloudSyncManager: ListeningStatsCloudSyncManager? = null,
    private val onEventPersistedOffline: (() -> Unit)? = null
) {
    private val _activeUid = MutableStateFlow("")
    val activeUid: StateFlow<String> = _activeUid.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _lastSyncResult = MutableStateFlow<CloudStatsSyncResult?>(null)
    val lastSyncResult: StateFlow<CloudStatsSyncResult?> = _lastSyncResult.asStateFlow()

    fun setActiveUid(uid: String?) {
        _activeUid.value = uid?.trim().orEmpty()
    }

    suspend fun persistListeningSession(event: ListeningEventEntity) {
        withContext(Dispatchers.IO) {
            val uid = event.ownerUid.ifBlank { _activeUid.value }
            listeningDao.upsertSessionEvent(
                event.copy(
                    ownerUid = uid,
                    syncedToCloud = false,
                    updatedAtMs = maxOf(event.updatedAtMs, System.currentTimeMillis())
                )
            )
            if (uid.isNotBlank()) {
                onEventPersistedOffline?.invoke()
            }
        }
    }

    suspend fun syncAndRestoreForUid(uid: String): CloudStatsSyncResult {
        val manager = cloudSyncManager
            ?: return CloudStatsSyncResult(success = false, errorMessage = "Cloud sync manager unavailable.")
        if (uid.isBlank()) {
            return CloudStatsSyncResult(success = false, errorMessage = "No authenticated account.")
        }
        _isSyncing.value = true
        return try {
            val result = manager.syncAndRestore(uid)
            _lastSyncResult.value = result
            result
        } finally {
            _isSyncing.value = false
        }
    }

    fun observeWrappedSummary(period: WrappedPeriod): Flow<WrappedSummaryStats> {
        val range = WrappedAnalyticsEngine.buildPeriodRange(period)
        return _activeUid.flatMapLatest { uid ->
            val eventsFlow = listeningDao.observeEventsBetweenForUid(uid, range.startMs, range.endMs)
            val snapshotsFlow = if (wrappedSnapshotDao != null && uid.isNotBlank()) {
                wrappedSnapshotDao.observeSnapshotsForUid(uid)
            } else {
                flowOf(emptyList())
            }
            combine(eventsFlow, snapshotsFlow) { events, snapshots ->
                val computed = WrappedAnalyticsEngine.aggregate(events = events, range = range)
                if (computed.hasData) {
                    computed
                } else {
                    // Fall back to restored cloud snapshot for this period when offline or post-reinstall.
                    val matchingSnap = snapshots.firstOrNull { it.period == period.name }
                    matchingSnap?.let { CloudStatsModels.deserializeWrappedSummary(it) } ?: computed
                }
            }
        }.flowOn(Dispatchers.Default)
    }

    fun observeRecentHistory(limit: Int = 500): Flow<List<ListeningEventEntity>> =
        _activeUid.flatMapLatest { uid ->
            listeningDao.observeRecentEventsForUid(uid, limit)
        }.flowOn(Dispatchers.IO)

    fun observeHistoricalSnapshots(): Flow<List<WrappedSnapshotEntity>> =
        _activeUid.flatMapLatest { uid ->
            if (wrappedSnapshotDao != null && uid.isNotBlank()) {
                wrappedSnapshotDao.observeSnapshotsForUid(uid)
            } else {
                flowOf(emptyList())
            }
        }.flowOn(Dispatchers.IO)

    suspend fun getWrappedSummary(period: WrappedPeriod): WrappedSummaryStats {
        val range = WrappedAnalyticsEngine.buildPeriodRange(period)
        val uid = _activeUid.value
        val events = withContext(Dispatchers.IO) {
            listeningDao.getEventsBetweenForUid(uid, range.startMs, range.endMs)
        }
        return withContext(Dispatchers.Default) {
            val computed = WrappedAnalyticsEngine.aggregate(events = events, range = range)
            if (computed.hasData || wrappedSnapshotDao == null || uid.isBlank()) {
                computed
            } else {
                val periodKey = CloudStatsModels.buildPeriodKeyFor(period)
                val snapKey = CloudStatsModels.buildSnapshotKey(period, periodKey)
                wrappedSnapshotDao.getSnapshotByKey(uid, snapKey)
                    ?.let { CloudStatsModels.deserializeWrappedSummary(it) }
                    ?: computed
            }
        }
    }

    suspend fun getTotalEventCount(): Int = withContext(Dispatchers.IO) {
        listeningDao.getTotalEventCountForUid(_activeUid.value)
    }

    suspend fun deleteHistoryEvent(sessionId: String) {
        withContext(Dispatchers.IO) {
            listeningDao.deleteEventForUid(_activeUid.value, sessionId)
        }
    }

    suspend fun clearAllListeningStats() {
        withContext(Dispatchers.IO) {
            listeningDao.clearAllListeningEventsForUid(_activeUid.value)
        }
    }
}
