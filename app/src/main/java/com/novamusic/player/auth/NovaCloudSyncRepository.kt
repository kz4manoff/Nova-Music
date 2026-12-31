package com.novamusic.player.auth

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.novamusic.player.audio.AudioEffectsManager
import com.novamusic.player.audio.EqualizerManager
import com.novamusic.player.data.preferences.PreferencesRepository
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.database.NovaDatabase
import com.novamusic.player.wrapped.ListeningStatsCloudSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Private, per-UID Firestore cloud sync for:
 * - Favorite track IDs
 * - Playlists (metadata + ordered song IDs)
 * - Equalizer settings & custom presets
 * - Studio Pro audio preferences (NEVER entitlement flags)
 * - Listening history summaries
 *
 * Every path is strictly scoped to `users/{authenticatedUid}/private/...` and guarded
 * by both client UID checks and server-side Firestore Security Rules.
 */
class NovaCloudSyncRepository(
    context: Context,
    private val database: NovaDatabase,
    private val musicRepository: MusicRepository,
    private val preferencesRepository: PreferencesRepository,
    private val equalizerManager: EqualizerManager,
    private val audioEffectsManager: AudioEffectsManager,
    private val listeningStatsSyncManager: ListeningStatsCloudSyncManager? = null
) {
    private val appContext: Context = context.applicationContext

    private val _syncState = MutableStateFlow(CloudSyncState())
    val syncState: StateFlow<CloudSyncState> = _syncState.asStateFlow()

    fun resetState() {
        _syncState.value = CloudSyncState()
    }

    suspend fun syncAllToCloud(requestedUid: String): Boolean = withContext(Dispatchers.IO) {
        if (!NovaCloudPaths.isValidUid(requestedUid)) {
            _syncState.value = CloudSyncState(
                status = CloudSyncStatus.ERROR,
                errorMessage = "Invalid account identifier."
            )
            return@withContext false
        }

        val auth = safeFirebaseAuth()
        val db = safeFirestore()
        if (auth == null || db == null) {
            _syncState.value = CloudSyncState(
                status = CloudSyncStatus.ERROR,
                errorMessage = "Firestore is not yet configured for this build."
            )
            return@withContext false
        }

        if (auth.currentUser?.uid != requestedUid) {
            _syncState.value = CloudSyncState(
                status = CloudSyncStatus.ERROR,
                errorMessage = "Signed-in account changed. Please try syncing again."
            )
            return@withContext false
        }

        _syncState.value = _syncState.value.copy(
            status = CloudSyncStatus.SYNCING,
            errorMessage = null
        )

        val now = System.currentTimeMillis()
        val syncedSections = mutableListOf<String>()

        return@withContext try {
            // 1. Favorite tracks (strictly bounded)
            val favoriteIds = musicRepository.getFavoriteSongIdSet()
                .take(MAX_FAVORITE_IDS)
                .map { it.toString() }
            db.document(NovaCloudPaths.favorites(requestedUid)).set(
                hashMapOf(
                    "uid" to requestedUid,
                    "songIds" to favoriteIds,
                    "updatedAtEpochMs" to now
                ),
                SetOptions.merge()
            ).await()
            syncedSections.add("Favorites")

            // 2. Playlists (each playlist stored as its own private doc under playlists/items/{id})
            val playlists = musicRepository.playlistsWithSongs.first().take(MAX_PLAYLIST_DOCS)
            for (pl in playlists) {
                val docId = pl.id.toString()
                if (!NovaCloudPaths.isValidDocId(docId)) continue
                db.document(NovaCloudPaths.playlistDoc(requestedUid, docId)).set(
                    hashMapOf(
                        "uid" to requestedUid,
                        "playlistId" to docId,
                        "name" to pl.name.take(120),
                        "createdAtEpochMs" to pl.createdAt.coerceAtLeast(0L),
                        "songIds" to pl.songs.take(MAX_SONGS_PER_PLAYLIST).map { it.id.toString() },
                        "updatedAtEpochMs" to now
                    ),
                    SetOptions.merge()
                ).await()
            }
            syncedSections.add("Playlists")

            // 3. Equalizer settings & custom presets
            val eqState = equalizerManager.state.value
            val customPresets = database.equalizerPresetDao().observeCustomPresets().first()
                .take(MAX_CUSTOM_PRESETS)
                .map { it.name.take(80) }
            db.document(NovaCloudPaths.equalizer(requestedUid)).set(
                hashMapOf(
                    "uid" to requestedUid,
                    "enabled" to eqState.isEnabled,
                    "activePresetName" to eqState.activePresetName.take(80),
                    "bassBoostStrength" to eqState.bassBoostStrength.coerceIn(0, 1000),
                    "virtualizerStrength" to eqState.virtualizerStrength.coerceIn(0, 1000),
                    "loudnessGainMillibels" to eqState.loudnessGainMillibels.coerceIn(0, 1500),
                    "preampGainDb" to eqState.preampGainDb.coerceIn(-12f, 12f).toDouble(),
                    "customPresetNames" to customPresets,
                    "updatedAtEpochMs" to now
                ),
                SetOptions.merge()
            ).await()
            syncedSections.add("Equalizer")

            // 4. Studio Pro preferences (strictly excludes any entitlement / Premium flag!)
            val fx = audioEffectsManager.state.value
            val appSettings = preferencesRepository.appSettings.first()
            db.document(NovaCloudPaths.studioPro(requestedUid)).set(
                hashMapOf(
                    "uid" to requestedUid,
                    "reverbPreset" to fx.reverb.preset.name,
                    "reverbIntensity" to fx.reverb.intensity.toDouble(),
                    "reverbRoomSize" to fx.reverb.roomSize.toDouble(),
                    "reverbDecayTimeSec" to fx.reverb.decayTimeSec.toDouble(),
                    "reverbWetDryMix" to fx.reverb.wetDryMix.toDouble(),
                    "spatialPreset" to fx.spatial.preset.name,
                    "spatialWidth" to fx.spatial.stereoWidth.toDouble(),
                    "spatialDepth" to fx.spatial.depth.toDouble(),
                    "spatialBalance" to fx.spatial.balance.toDouble(),
                    "spatialIntensity" to fx.spatial.spatialIntensity.toDouble(),
                    "globalFadeInEnabled" to fx.globalFade.fadeInEnabled,
                    "globalFadeInSeconds" to fx.globalFade.fadeInSeconds.toDouble(),
                    "globalFadeOutEnabled" to fx.globalFade.fadeOutEnabled,
                    "globalFadeOutSeconds" to fx.globalFade.fadeOutSeconds.toDouble(),
                    "crossfadeEnabled" to appSettings.smoothTransitionsEnabled,
                    "crossfadeSeconds" to appSettings.crossfadeSeconds.coerceIn(1, 12),
                    "updatedAtEpochMs" to now
                ),
                SetOptions.merge()
            ).await()
            syncedSections.add("Studio Pro")

            // 5. Listening history summary (bounded)
            val historyEntries = database.historyDao().getAllHistory()
                .sortedByDescending { it.lastPlayedAt }
                .take(MAX_HISTORY_IDS)
            db.document(NovaCloudPaths.history(requestedUid)).set(
                hashMapOf(
                    "uid" to requestedUid,
                    "recentSongIds" to historyEntries.map { it.songId.toString() },
                    "totalTrackedCount" to historyEntries.size,
                    "updatedAtEpochMs" to now
                ),
                SetOptions.merge()
            ).await()
            syncedSections.add("History")

            // 6. Full permanent listening statistics, period rollups & Wrapped snapshots
            val statsResult = listeningStatsSyncManager?.syncAndRestore(requestedUid)
            if (statsResult?.success == true) {
                syncedSections.add("Listening Stats & Wrapped")
            }

            if (auth.currentUser?.uid != requestedUid) {
                resetState()
                return@withContext false
            }

            _syncState.value = CloudSyncState(
                status = CloudSyncStatus.SYNCED,
                lastSyncedEpochMs = now,
                syncedSections = syncedSections
            )
            true
        } catch (err: Exception) {
            Log.w(TAG, "Cloud sync failed for uid=${requestedUid.take(6)}***", err)
            _syncState.value = CloudSyncState(
                status = CloudSyncStatus.ERROR,
                lastSyncedEpochMs = _syncState.value.lastSyncedEpochMs,
                syncedSections = syncedSections,
                errorMessage = AuthErrorMapper.mapErrorMessage(err.javaClass.simpleName, err.message)
                    .takeIf { it == AuthErrorMapper.NETWORK_ERROR_MESSAGE }
                    ?: "Cloud sync unavailable. Make sure Firestore is enabled and rules are deployed."
            )
            false
        }
    }

    private fun safeFirebaseAuth(): FirebaseAuth? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) null else FirebaseAuth.getInstance()
    }.getOrNull()

    private fun safeFirestore(): FirebaseFirestore? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) null else FirebaseFirestore.getInstance()
    }.getOrNull()

    companion object {
        private const val TAG = "NovaCloudSync"
        const val MAX_FAVORITE_IDS = 500
        const val MAX_PLAYLIST_DOCS = 50
        const val MAX_SONGS_PER_PLAYLIST = 500
        const val MAX_CUSTOM_PRESETS = 50
        const val MAX_HISTORY_IDS = 200
    }
}
