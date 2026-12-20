package com.novamusic.player.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.novamusic.player.data.discover.DiscoverDownloadItem
import com.novamusic.player.data.discover.DiscoverDownloadStatus
import com.novamusic.player.data.discover.DiscoverTrack

@Entity(tableName = "discover_downloads")
data class DiscoverDownloadEntity(
    @PrimaryKey val songId: Long,
    val externalId: String,
    val providerId: String,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val streamUrl: String?,
    val downloadUrl: String?,
    val licenseLabel: String?,
    val licenseUrl: String?,
    val localFilePath: String,
    val fileSizeBytes: Long,
    val mimeType: String,
    val downloadedAtMs: Long,
    val status: String,
    val errorMessage: String? = null
) {
    fun toModel(): DiscoverDownloadItem {
        val parsedStatus = runCatching { DiscoverDownloadStatus.valueOf(status) }
            .getOrDefault(DiscoverDownloadStatus.FAILED)
        return DiscoverDownloadItem(
            songId = songId,
            externalId = externalId,
            providerId = providerId,
            title = title,
            artist = artist,
            album = album,
            genre = genre,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
            streamUrl = streamUrl,
            downloadUrl = downloadUrl,
            licenseLabel = licenseLabel,
            licenseUrl = licenseUrl,
            localFilePath = localFilePath,
            fileSizeBytes = fileSizeBytes,
            mimeType = mimeType,
            downloadedAtMs = downloadedAtMs,
            status = parsedStatus,
            progress = if (parsedStatus == DiscoverDownloadStatus.COMPLETED) 1f else 0f,
            errorMessage = errorMessage
        )
    }
}

/**
 * Lightweight metadata cache so online tracks added to Favorites or Playlists
 * stay resolvable across app restarts without storing unauthorized audio.
 */
@Entity(tableName = "discover_track_cache")
data class DiscoverTrackCacheEntity(
    @PrimaryKey val songId: Long,
    val externalId: String,
    val providerId: String,
    val title: String,
    val artist: String,
    val artistId: String,
    val album: String,
    val albumId: String,
    val durationMs: Long,
    val genre: String,
    val artworkUrl: String?,
    val streamUrl: String?,
    val downloadUrl: String?,
    val isDownloadAllowed: Boolean,
    val licenseLabel: String?,
    val licenseUrl: String?,
    val releaseDate: String?,
    val playCount: Long,
    val mimeType: String,
    val fileExtension: String,
    val cachedAtMs: Long
) {
    fun toTrack(): DiscoverTrack = DiscoverTrack(
        externalId = externalId,
        providerId = providerId,
        title = title,
        artist = artist,
        artistId = artistId,
        album = album,
        albumId = albumId,
        durationMs = durationMs,
        genre = genre,
        artworkUrl = artworkUrl,
        streamUrl = streamUrl,
        downloadUrl = downloadUrl,
        isDownloadAllowed = isDownloadAllowed,
        licenseLabel = licenseLabel,
        licenseUrl = licenseUrl,
        releaseDate = releaseDate,
        playCount = playCount,
        mimeType = mimeType,
        fileExtension = fileExtension
    )

    companion object {
        fun fromTrack(track: DiscoverTrack, nowMs: Long = System.currentTimeMillis()): DiscoverTrackCacheEntity =
            DiscoverTrackCacheEntity(
                songId = track.stableSongId,
                externalId = track.externalId,
                providerId = track.providerId,
                title = track.title,
                artist = track.artist,
                artistId = track.artistId,
                album = track.album,
                albumId = track.albumId,
                durationMs = track.durationMs,
                genre = track.genre,
                artworkUrl = track.artworkUrl,
                streamUrl = track.streamUrl,
                downloadUrl = track.downloadUrl,
                isDownloadAllowed = track.isDownloadAllowed,
                licenseLabel = track.licenseLabel,
                licenseUrl = track.licenseUrl,
                releaseDate = track.releaseDate,
                playCount = track.playCount,
                mimeType = track.mimeType,
                fileExtension = track.fileExtension,
                cachedAtMs = nowMs
            )
    }
}
