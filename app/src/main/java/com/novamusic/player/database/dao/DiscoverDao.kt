package com.novamusic.player.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.novamusic.player.database.entities.DiscoverDownloadEntity
import com.novamusic.player.database.entities.DiscoverTrackCacheEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DiscoverDao {
    @Query("SELECT * FROM discover_downloads ORDER BY downloadedAtMs DESC")
    fun observeDownloads(): Flow<List<DiscoverDownloadEntity>>

    @Query("SELECT * FROM discover_downloads WHERE songId = :songId LIMIT 1")
    suspend fun getDownload(songId: Long): DiscoverDownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownload(entity: DiscoverDownloadEntity)

    @Query("DELETE FROM discover_downloads WHERE songId = :songId")
    suspend fun deleteDownload(songId: Long)

    @Query("SELECT * FROM discover_track_cache ORDER BY cachedAtMs DESC")
    fun observeCachedTracks(): Flow<List<DiscoverTrackCacheEntity>>

    @Query("SELECT * FROM discover_track_cache WHERE songId = :songId LIMIT 1")
    suspend fun getCachedTrack(songId: Long): DiscoverTrackCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedTracks(entities: List<DiscoverTrackCacheEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedTrack(entity: DiscoverTrackCacheEntity)

    @Query("DELETE FROM discover_track_cache WHERE songId = :songId")
    suspend fun deleteCachedTrack(songId: Long)

    @Query("DELETE FROM discover_track_cache WHERE cachedAtMs < :olderThanMs")
    suspend fun pruneOldCache(olderThanMs: Long)
}
