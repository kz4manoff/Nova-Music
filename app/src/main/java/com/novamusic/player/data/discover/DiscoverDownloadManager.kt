package com.novamusic.player.data.discover

import android.content.Context
import com.novamusic.player.database.dao.DiscoverDao
import com.novamusic.player.database.entities.DiscoverDownloadEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages strictly permission-respecting offline downloads for Discover tracks.
 *
 * - Never downloads from streaming endpoints; requires `track.canDownload == true`
 *   (provider explicitly marked download permitted + safe HTTPS download URL).
 * - Stores files under app-managed internal storage (`filesDir/discover_downloads/{providerId}/...`),
 *   so zero broad storage permissions are needed and playback works fully offline.
 * - Uses atomic `.part` file download via [DiscoverHttpClient.downloadFile].
 */
class DiscoverDownloadManager(
    context: Context,
    private val discoverDao: DiscoverDao,
    private val httpClient: DiscoverHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rootDir = File(context.filesDir, "discover_downloads").apply { mkdirs() }
    private val activeJobs = ConcurrentHashMap<Long, Job>()

    private val _progressMap = MutableStateFlow<Map<Long, Float>>(emptyMap())
    val progressMap: StateFlow<Map<Long, Float>> = _progressMap.asStateFlow()

    val downloads: Flow<List<DiscoverDownloadItem>> = combine(
        discoverDao.observeDownloads(),
        _progressMap
    ) { entities, progress ->
        entities.map { entity ->
            val model = entity.toModel()
            val liveProgress = progress[model.songId]
            if (liveProgress != null && model.status == DiscoverDownloadStatus.DOWNLOADING) {
                model.copy(progress = liveProgress)
            } else {
                model
            }
        }
    }

    /** Returns the existing local file path if already downloaded and present on disk. */
    suspend fun getLocalFilePath(songId: Long): String? {
        val entity = discoverDao.getDownload(songId) ?: return null
        if (entity.status != DiscoverDownloadStatus.COMPLETED.name) return null
        val file = File(entity.localFilePath)
        return if (file.exists() && file.length() > 0L) file.absolutePath else null
    }

    /** Starts an authorized offline download or skips if already downloaded/active. */
    suspend fun startDownload(track: DiscoverTrack): Result<Unit> {
        if (!track.canDownload) {
            return Result.failure(DiscoverException.DownloadNotPermitted())
        }
        val downloadUrl = track.downloadUrl
            ?: return Result.failure(DiscoverException.DownloadNotPermitted())

        val songId = track.stableSongId
        val existing = discoverDao.getDownload(songId)
        if (existing != null && existing.status == DiscoverDownloadStatus.COMPLETED.name) {
            val existingFile = File(existing.localFilePath)
            if (existingFile.exists() && existingFile.length() > 0L) {
                return Result.success(Unit)
            }
        }
        if (activeJobs[songId]?.isActive == true) {
            return Result.success(Unit)
        }

        val providerDir = File(rootDir, DiscoverUrlValidator.sanitizeFileSegment(track.providerId, "provider")).apply {
            mkdirs()
        }
        val ext = DiscoverUrlValidator.inferAudioExtension(track.mimeType, downloadUrl)
        val safeTrackName = DiscoverUrlValidator.sanitizeFileSegment(track.externalId, songId.toString())
        val destFile = File(providerDir, "$safeTrackName.$ext")

        discoverDao.upsertDownload(
            DiscoverDownloadEntity(
                songId = songId,
                externalId = track.externalId,
                providerId = track.providerId,
                title = track.title,
                artist = track.artist,
                album = track.album,
                genre = track.genre,
                durationMs = track.durationMs,
                artworkUrl = track.artworkUrl,
                streamUrl = track.streamUrl,
                downloadUrl = downloadUrl,
                licenseLabel = track.licenseLabel,
                licenseUrl = track.licenseUrl,
                localFilePath = destFile.absolutePath,
                fileSizeBytes = 0L,
                mimeType = track.mimeType,
                downloadedAtMs = System.currentTimeMillis(),
                status = DiscoverDownloadStatus.DOWNLOADING.name,
                errorMessage = null
            )
        )
        _progressMap.update { it + (songId to 0f) }

        val job = scope.launch {
            try {
                val info = httpClient.downloadFile(
                    url = downloadUrl,
                    destinationFile = destFile,
                    onProgress = { bytes, total ->
                        val fraction = if (total > 0L) (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        _progressMap.update { it + (songId to fraction) }
                    }
                )
                discoverDao.upsertDownload(
                    DiscoverDownloadEntity(
                        songId = songId,
                        externalId = track.externalId,
                        providerId = track.providerId,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        genre = track.genre,
                        durationMs = track.durationMs,
                        artworkUrl = track.artworkUrl,
                        streamUrl = track.streamUrl,
                        downloadUrl = downloadUrl,
                        licenseLabel = track.licenseLabel,
                        licenseUrl = track.licenseUrl,
                        localFilePath = info.file.absolutePath,
                        fileSizeBytes = info.sizeBytes,
                        mimeType = info.mimeType ?: track.mimeType,
                        downloadedAtMs = System.currentTimeMillis(),
                        status = DiscoverDownloadStatus.COMPLETED.name,
                        errorMessage = null
                    )
                )
            } catch (_: CancellationException) {
                runCatching { destFile.delete() }
                runCatching { File(destFile.parentFile, "${destFile.name}.part").delete() }
                discoverDao.upsertDownload(
                    DiscoverDownloadEntity(
                        songId = songId,
                        externalId = track.externalId,
                        providerId = track.providerId,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        genre = track.genre,
                        durationMs = track.durationMs,
                        artworkUrl = track.artworkUrl,
                        streamUrl = track.streamUrl,
                        downloadUrl = downloadUrl,
                        licenseLabel = track.licenseLabel,
                        licenseUrl = track.licenseUrl,
                        localFilePath = destFile.absolutePath,
                        fileSizeBytes = 0L,
                        mimeType = track.mimeType,
                        downloadedAtMs = System.currentTimeMillis(),
                        status = DiscoverDownloadStatus.CANCELLED.name,
                        errorMessage = "Download cancelled"
                    )
                )
            } catch (t: Throwable) {
                runCatching { destFile.delete() }
                runCatching { File(destFile.parentFile, "${destFile.name}.part").delete() }
                discoverDao.upsertDownload(
                    DiscoverDownloadEntity(
                        songId = songId,
                        externalId = track.externalId,
                        providerId = track.providerId,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        genre = track.genre,
                        durationMs = track.durationMs,
                        artworkUrl = track.artworkUrl,
                        streamUrl = track.streamUrl,
                        downloadUrl = downloadUrl,
                        licenseLabel = track.licenseLabel,
                        licenseUrl = track.licenseUrl,
                        localFilePath = destFile.absolutePath,
                        fileSizeBytes = 0L,
                        mimeType = track.mimeType,
                        downloadedAtMs = System.currentTimeMillis(),
                        status = DiscoverDownloadStatus.FAILED.name,
                        errorMessage = t.message ?: "Download failed"
                    )
                )
            } finally {
                activeJobs.remove(songId)
                _progressMap.update { it - songId }
            }
        }
        activeJobs[songId] = job
        return Result.success(Unit)
    }

    fun cancelDownload(songId: Long) {
        activeJobs.remove(songId)?.cancel()
    }

    suspend fun retryDownload(item: DiscoverDownloadItem): Result<Unit> {
        return startDownload(item.toTrack())
    }

    suspend fun deleteDownload(songId: Long) {
        cancelDownload(songId)
        val existing = discoverDao.getDownload(songId)
        if (existing != null && existing.localFilePath.isNotBlank()) {
            runCatching { File(existing.localFilePath).delete() }
            runCatching { File("${existing.localFilePath}.part").delete() }
        }
        discoverDao.deleteDownload(songId)
    }

    suspend fun totalDownloadedBytes(): Long {
        return runCatching {
            rootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }
}
