package com.novamusic.player.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.novamusic.player.database.entities.CustomPresetEntity
import com.novamusic.player.database.entities.FavoriteFolderEntity
import com.novamusic.player.database.entities.FavoriteSongEntity
import com.novamusic.player.database.entities.ListeningEventEntity
import com.novamusic.player.database.entities.PlaybackHistoryEntity
import com.novamusic.player.database.entities.PlaylistEntity
import com.novamusic.player.database.entities.PlaylistSongCrossRef
import com.novamusic.player.database.entities.TrackLyricsEntity
import com.novamusic.player.database.entities.WrappedSnapshotEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteDao {
    @Query("SELECT songId FROM favorite_songs ORDER BY addedAt DESC")
    fun observeFavoriteSongIds(): Flow<List<Long>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_songs WHERE songId = :songId)")
    suspend fun isFavorite(songId: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFavorite(entity: FavoriteSongEntity)

    @Query("DELETE FROM favorite_songs WHERE songId = :songId")
    suspend fun removeFavorite(songId: Long)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM playback_history ORDER BY lastPlayedAt DESC LIMIT :limit")
    fun observeRecentlyPlayed(limit: Int = 40): Flow<List<PlaybackHistoryEntity>>

    @Query("SELECT * FROM playback_history ORDER BY playCount DESC, lastPlayedAt DESC LIMIT :limit")
    fun observeMostPlayed(limit: Int = 40): Flow<List<PlaybackHistoryEntity>>

    @Query("SELECT * FROM playback_history WHERE songId = :songId LIMIT 1")
    suspend fun getHistoryForSong(songId: Long): PlaybackHistoryEntity?

    @Query("SELECT * FROM playback_history")
    suspend fun getAllHistory(): List<PlaybackHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(entity: PlaybackHistoryEntity)

    @Transaction
    suspend fun recordPlay(songId: Long) {
        val existing = getHistoryForSong(songId)
        val updated = if (existing != null) {
            existing.copy(
                lastPlayedAt = System.currentTimeMillis(),
                playCount = existing.playCount + 1
            )
        } else {
            PlaybackHistoryEntity(
                songId = songId,
                lastPlayedAt = System.currentTimeMillis(),
                playCount = 1
            )
        }
        upsertHistory(updated)
    }

    @Query("DELETE FROM playback_history WHERE songId = :songId")
    suspend fun deleteHistoryForSong(songId: Long)

    @Query("DELETE FROM playback_history")
    suspend fun clearHistory()
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY position ASC")
    fun observePlaylistSongs(playlistId: Long): Flow<List<PlaylistSongCrossRef>>

    @Query("SELECT * FROM playlist_songs ORDER BY position ASC")
    fun observeAllPlaylistSongs(): Flow<List<PlaylistSongCrossRef>>

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun getMaxPosition(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :newName WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: Long, newName: String)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlaylistSong(crossRef: PlaylistSongCrossRef)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun removeSongFromPlaylist(playlistId: Long, songId: Long)

    @Query("DELETE FROM playlist_songs WHERE songId = :songId")
    suspend fun removeSongFromAllPlaylists(songId: Long)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun clearPlaylistSongs(playlistId: Long)

    @Query("UPDATE playlist_songs SET position = :position WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun updateSongPosition(playlistId: Long, songId: Long, position: Int)

    @Transaction
    suspend fun reorderPlaylist(playlistId: Long, orderedSongIds: List<Long>) {
        orderedSongIds.forEachIndexed { index, songId ->
            updateSongPosition(playlistId, songId, index)
        }
    }
}

@Dao
interface FolderDao {
    @Query("SELECT folderPath FROM favorite_folders ORDER BY addedAt DESC")
    fun observeFavoriteFolderPaths(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFavoriteFolder(entity: FavoriteFolderEntity)

    @Query("DELETE FROM favorite_folders WHERE folderPath = :folderPath")
    suspend fun removeFavoriteFolder(folderPath: String)
}

@Dao
interface EqualizerPresetDao {
    @Query("SELECT * FROM custom_eq_presets ORDER BY createdAt DESC")
    fun observeCustomPresets(): Flow<List<CustomPresetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPreset(preset: CustomPresetEntity): Long

    @Query("DELETE FROM custom_eq_presets WHERE id = :presetId")
    suspend fun deletePreset(presetId: Long)
}

@Dao
interface LyricsDao {
    @Query("SELECT * FROM track_lyrics WHERE songId = :songId LIMIT 1")
    fun observeLyricsForSong(songId: Long): Flow<TrackLyricsEntity?>

    @Query("SELECT * FROM track_lyrics WHERE songId = :songId LIMIT 1")
    suspend fun getLyricsForSong(songId: Long): TrackLyricsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveLyrics(entity: TrackLyricsEntity)

    @Query("DELETE FROM track_lyrics WHERE songId = :songId")
    suspend fun deleteLyrics(songId: Long)
}

@Dao
interface ListeningDao {
    @Query("SELECT * FROM listening_events WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getBySessionId(sessionId: String): ListeningEventEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrReplace(entity: ListeningEventEntity): Long

    @Transaction
    suspend fun upsertSessionEvent(entity: ListeningEventEntity) {
        val existing = getBySessionId(entity.sessionId)
        val merged = if (existing != null) {
            // Never overwrite one authenticated user's session record with another UID.
            val preservedOwner = when {
                existing.ownerUid.isNotBlank() && entity.ownerUid.isNotBlank() && existing.ownerUid != entity.ownerUid ->
                    existing.ownerUid
                entity.ownerUid.isNotBlank() -> entity.ownerUid
                else -> existing.ownerUid
            }
            val nextListenedMs = maxOf(existing.listenedMs, entity.listenedMs)
            val nextEndedAtMs = maxOf(existing.endedAtMs, entity.endedAtMs)
            val nextCounted = existing.countedPlay || entity.countedPlay
            val nextCompleted = existing.completed || entity.completed
            val changed = nextListenedMs != existing.listenedMs ||
                nextCounted != existing.countedPlay ||
                nextCompleted != existing.completed ||
                preservedOwner != existing.ownerUid
            entity.copy(
                id = existing.id,
                listenedMs = nextListenedMs,
                startedAtMs = minOf(existing.startedAtMs, entity.startedAtMs),
                endedAtMs = nextEndedAtMs,
                countedPlay = nextCounted,
                completed = nextCompleted,
                skipped = if (nextCompleted) false else (existing.skipped || entity.skipped),
                ownerUid = preservedOwner,
                syncedToCloud = if (entity.syncedToCloud) true else if (changed) false else existing.syncedToCloud,
                deviceId = entity.deviceId.ifBlank { existing.deviceId },
                updatedAtMs = maxOf(existing.updatedAtMs, entity.updatedAtMs)
            )
        } else {
            entity
        }
        insertOrReplace(merged)
    }

    @Query("SELECT * FROM listening_events WHERE startedAtMs >= :startMs AND startedAtMs <= :endMs ORDER BY startedAtMs DESC")
    fun observeEventsBetween(startMs: Long, endMs: Long): Flow<List<ListeningEventEntity>>

    @Query("SELECT * FROM listening_events WHERE ownerUid = :ownerUid AND startedAtMs >= :startMs AND startedAtMs <= :endMs ORDER BY startedAtMs DESC")
    fun observeEventsBetweenForUid(ownerUid: String, startMs: Long, endMs: Long): Flow<List<ListeningEventEntity>>

    @Query("SELECT * FROM listening_events WHERE startedAtMs >= :startMs AND startedAtMs <= :endMs ORDER BY startedAtMs DESC")
    suspend fun getEventsBetween(startMs: Long, endMs: Long): List<ListeningEventEntity>

    @Query("SELECT * FROM listening_events WHERE ownerUid = :ownerUid AND startedAtMs >= :startMs AND startedAtMs <= :endMs ORDER BY startedAtMs DESC")
    suspend fun getEventsBetweenForUid(ownerUid: String, startMs: Long, endMs: Long): List<ListeningEventEntity>

    @Query("SELECT * FROM listening_events WHERE ownerUid = :ownerUid ORDER BY startedAtMs DESC LIMIT :limit")
    fun observeRecentEventsForUid(ownerUid: String, limit: Int = 500): Flow<List<ListeningEventEntity>>

    @Query("SELECT * FROM listening_events WHERE ownerUid = :ownerUid AND syncedToCloud = 0 ORDER BY startedAtMs ASC LIMIT :limit")
    suspend fun getUnsyncedEventsForUid(ownerUid: String, limit: Int = 200): List<ListeningEventEntity>

    @Query("UPDATE listening_events SET syncedToCloud = 1 WHERE sessionId IN (:sessionIds) AND ownerUid = :ownerUid")
    suspend fun markEventsSynced(ownerUid: String, sessionIds: List<String>)

    @Query("UPDATE listening_events SET ownerUid = :ownerUid, syncedToCloud = 0 WHERE ownerUid = ''")
    suspend fun adoptLegacyUnownedEvents(ownerUid: String): Int

    @Query("SELECT MIN(startedAtMs) FROM listening_events")
    suspend fun getEarliestTimestampMs(): Long?

    @Query("SELECT COUNT(*) FROM listening_events")
    suspend fun getTotalEventCount(): Int

    @Query("SELECT COUNT(*) FROM listening_events WHERE ownerUid = :ownerUid")
    suspend fun getTotalEventCountForUid(ownerUid: String): Int

    @Query("DELETE FROM listening_events WHERE sessionId = :sessionId AND ownerUid = :ownerUid")
    suspend fun deleteEventForUid(ownerUid: String, sessionId: String)

    @Query("DELETE FROM listening_events WHERE ownerUid = :ownerUid")
    suspend fun clearAllListeningEventsForUid(ownerUid: String)

    @Query("DELETE FROM listening_events")
    suspend fun clearAllListeningEvents()
}

@Dao
interface WrappedSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSnapshot(snapshot: WrappedSnapshotEntity)

    @Query("SELECT * FROM wrapped_snapshots WHERE ownerUid = :ownerUid ORDER BY updatedAtMs DESC")
    fun observeSnapshotsForUid(ownerUid: String): Flow<List<WrappedSnapshotEntity>>

    @Query("SELECT * FROM wrapped_snapshots WHERE ownerUid = :ownerUid ORDER BY updatedAtMs DESC")
    suspend fun getSnapshotsForUid(ownerUid: String): List<WrappedSnapshotEntity>

    @Query("SELECT * FROM wrapped_snapshots WHERE ownerUid = :ownerUid AND syncedToCloud = 0 ORDER BY updatedAtMs ASC LIMIT :limit")
    suspend fun getUnsyncedSnapshotsForUid(ownerUid: String, limit: Int = 50): List<WrappedSnapshotEntity>

    @Query("UPDATE wrapped_snapshots SET syncedToCloud = 1 WHERE snapshotKey IN (:keys) AND ownerUid = :ownerUid")
    suspend fun markSnapshotsSynced(ownerUid: String, keys: List<String>)

    @Query("SELECT * FROM wrapped_snapshots WHERE snapshotKey = :snapshotKey AND ownerUid = :ownerUid LIMIT 1")
    suspend fun getSnapshotByKey(ownerUid: String, snapshotKey: String): WrappedSnapshotEntity?
}
