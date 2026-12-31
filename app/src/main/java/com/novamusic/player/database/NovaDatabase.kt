package com.novamusic.player.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.novamusic.player.database.dao.DiscoverDao
import com.novamusic.player.database.dao.EqualizerPresetDao
import com.novamusic.player.database.dao.FavoriteDao
import com.novamusic.player.database.dao.FolderDao
import com.novamusic.player.database.dao.HistoryDao
import com.novamusic.player.database.dao.ListeningDao
import com.novamusic.player.database.dao.LyricsDao
import com.novamusic.player.database.dao.PlaylistDao
import com.novamusic.player.database.dao.WrappedSnapshotDao
import com.novamusic.player.database.entities.CustomPresetEntity
import com.novamusic.player.database.entities.DiscoverDownloadEntity
import com.novamusic.player.database.entities.DiscoverTrackCacheEntity
import com.novamusic.player.database.entities.FavoriteFolderEntity
import com.novamusic.player.database.entities.FavoriteSongEntity
import com.novamusic.player.database.entities.ListeningEventEntity
import com.novamusic.player.database.entities.PlaybackHistoryEntity
import com.novamusic.player.database.entities.PlaylistEntity
import com.novamusic.player.database.entities.PlaylistSongCrossRef
import com.novamusic.player.database.entities.TrackLyricsEntity
import com.novamusic.player.database.entities.WrappedSnapshotEntity

@Database(
    entities = [
        FavoriteSongEntity::class,
        PlaybackHistoryEntity::class,
        PlaylistEntity::class,
        PlaylistSongCrossRef::class,
        FavoriteFolderEntity::class,
        CustomPresetEntity::class,
        TrackLyricsEntity::class,
        ListeningEventEntity::class,
        DiscoverDownloadEntity::class,
        DiscoverTrackCacheEntity::class,
        WrappedSnapshotEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class NovaDatabase : RoomDatabase() {
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun folderDao(): FolderDao
    abstract fun equalizerPresetDao(): EqualizerPresetDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun listeningDao(): ListeningDao
    abstract fun wrappedSnapshotDao(): WrappedSnapshotDao
    abstract fun discoverDao(): DiscoverDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `listening_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `sessionId` TEXT NOT NULL,
                        `songId` INTEGER NOT NULL,
                        `trackKey` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `album` TEXT NOT NULL,
                        `albumId` INTEGER NOT NULL,
                        `genre` TEXT NOT NULL,
                        `artworkUri` TEXT NOT NULL,
                        `trackDurationMs` INTEGER NOT NULL,
                        `listenedMs` INTEGER NOT NULL,
                        `startedAtMs` INTEGER NOT NULL,
                        `endedAtMs` INTEGER NOT NULL,
                        `localYear` INTEGER NOT NULL,
                        `localMonth` INTEGER NOT NULL,
                        `localDayKey` INTEGER NOT NULL,
                        `hourOfDay` INTEGER NOT NULL,
                        `countedPlay` INTEGER NOT NULL,
                        `completed` INTEGER NOT NULL,
                        `skipped` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_listening_events_sessionId` ON `listening_events` (`sessionId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_listening_events_startedAtMs` ON `listening_events` (`startedAtMs`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_listening_events_localYear_localMonth` ON `listening_events` (`localYear`, `localMonth`)"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `discover_downloads` (
                        `songId` INTEGER NOT NULL,
                        `externalId` TEXT NOT NULL,
                        `providerId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `album` TEXT NOT NULL,
                        `genre` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `artworkUrl` TEXT,
                        `streamUrl` TEXT,
                        `downloadUrl` TEXT,
                        `licenseLabel` TEXT,
                        `licenseUrl` TEXT,
                        `localFilePath` TEXT NOT NULL,
                        `fileSizeBytes` INTEGER NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `downloadedAtMs` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `errorMessage` TEXT,
                        PRIMARY KEY(`songId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `discover_track_cache` (
                        `songId` INTEGER NOT NULL,
                        `externalId` TEXT NOT NULL,
                        `providerId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `artistId` TEXT NOT NULL,
                        `album` TEXT NOT NULL,
                        `albumId` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `genre` TEXT NOT NULL,
                        `artworkUrl` TEXT,
                        `streamUrl` TEXT,
                        `downloadUrl` TEXT,
                        `isDownloadAllowed` INTEGER NOT NULL,
                        `licenseLabel` TEXT,
                        `licenseUrl` TEXT,
                        `releaseDate` TEXT,
                        `playCount` INTEGER NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `fileExtension` TEXT NOT NULL,
                        `cachedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`songId`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `listening_events` ADD COLUMN `ownerUid` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `listening_events` ADD COLUMN `syncedToCloud` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `listening_events` ADD COLUMN `deviceId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `listening_events` ADD COLUMN `updatedAtMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_listening_events_ownerUid` ON `listening_events` (`ownerUid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_listening_events_syncedToCloud` ON `listening_events` (`syncedToCloud`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `wrapped_snapshots` (
                        `snapshotKey` TEXT NOT NULL,
                        `ownerUid` TEXT NOT NULL DEFAULT '',
                        `period` TEXT NOT NULL,
                        `periodKey` TEXT NOT NULL,
                        `startMs` INTEGER NOT NULL,
                        `endMs` INTEGER NOT NULL,
                        `totalListeningMs` INTEGER NOT NULL,
                        `totalPlays` INTEGER NOT NULL,
                        `statsJson` TEXT NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        `syncedToCloud` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`snapshotKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_wrapped_snapshots_ownerUid` ON `wrapped_snapshots` (`ownerUid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_wrapped_snapshots_period_periodKey` ON `wrapped_snapshots` (`period`, `periodKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_wrapped_snapshots_syncedToCloud` ON `wrapped_snapshots` (`syncedToCloud`)")
            }
        }

        @Volatile
        private var INSTANCE: NovaDatabase? = null

        fun getInstance(context: Context): NovaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NovaDatabase::class.java,
                    "nova_music.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
