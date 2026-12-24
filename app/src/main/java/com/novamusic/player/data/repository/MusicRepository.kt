package com.novamusic.player.data.repository

import android.net.Uri
import android.os.Build
import com.novamusic.player.data.model.Album
import com.novamusic.player.data.model.Artist
import com.novamusic.player.data.model.AudioFileInfo
import com.novamusic.player.data.model.Genre
import com.novamusic.player.data.model.MusicFolder
import com.novamusic.player.data.model.PlaylistWithSongs
import com.novamusic.player.data.model.Song
import com.novamusic.player.data.model.SortDirection
import com.novamusic.player.data.model.SortOrder
import com.novamusic.player.data.preferences.PreferencesRepository
import com.novamusic.player.data.scanner.MusicScanner
import com.novamusic.player.data.scanner.TrackDeleteResult
import com.novamusic.player.database.NovaDatabase
import java.io.File
import com.novamusic.player.database.entities.CustomPresetEntity
import com.novamusic.player.database.entities.FavoriteFolderEntity
import com.novamusic.player.database.entities.FavoriteSongEntity
import com.novamusic.player.database.entities.PlaylistEntity
import com.novamusic.player.database.entities.PlaylistSongCrossRef
import com.novamusic.player.database.entities.TrackLyricsEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MusicRepository(
    private val scanner: MusicScanner,
    private val database: NovaDatabase,
    private val preferences: PreferencesRepository
) {
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val favoriteDao = database.favoriteDao()
    private val historyDao = database.historyDao()
    private val playlistDao = database.playlistDao()
    private val folderDao = database.folderDao()
    private val presetDao = database.equalizerPresetDao()
    private val lyricsDao = database.lyricsDao()
    private val discoverDao = database.discoverDao()

    private val _rawSongs = MutableStateFlow<List<Song>>(emptyList())
    private val _allSongs = MutableStateFlow<List<Song>>(emptyList())
    val allSongs: StateFlow<List<Song>> = _allSongs.asStateFlow()

    private val _onlineSongs = MutableStateFlow<List<Song>>(emptyList())

    fun setOnlineSongs(songs: List<Song>) {
        _onlineSongs.value = songs
    }

    private val _genres = MutableStateFlow<List<Genre>>(emptyList())
    val genres: StateFlow<List<Genre>> = _genres.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    init {
        repoScope.launch {
            combine(
                _rawSongs,
                preferences.appSettings.map { it.excludedFolders }.distinctUntilChanged()
            ) { rawSongs, excluded ->
                if (excluded.isEmpty()) rawSongs
                else rawSongs.filterNot { it.folderPath in excluded }
            }.collect { filtered ->
                _allSongs.value = filtered
                if (filtered.isNotEmpty() || _rawSongs.value.isNotEmpty()) {
                    _genres.value = filtered
                        .groupBy { it.genre }
                        .entries
                        .mapIndexed { idx, (name, genreSongs) ->
                            Genre(id = idx.toLong() + 1L, name = name, songCount = genreSongs.size)
                        }
                        .sortedBy { it.name.lowercase() }
                }
            }
        }
    }

    val availableFolders: Flow<List<MusicFolder>> = _rawSongs.map { songs ->
        songs.groupBy { it.folderPath }
            .values
            .map { folderSongs ->
                val first = folderSongs.first()
                MusicFolder(
                    path = first.folderPath,
                    name = first.folderName,
                    songCount = folderSongs.size,
                    isFavorite = false
                )
            }
            .sortedBy { it.name.lowercase() }
    }

    val totalLibraryBytes: Flow<Long> = _allSongs.map { songs ->
        songs.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    }

    val favoriteSongIds: Flow<Set<Long>> = favoriteDao.observeFavoriteSongIds().map { it.toSet() }

    val favoriteSongs: Flow<List<Song>> = combine(
        _allSongs,
        _onlineSongs,
        favoriteDao.observeFavoriteSongIds()
    ) { songs, online, ids ->
        val byId = HashMap<Long, Song>(songs.size + online.size)
        online.forEach { byId[it.id] = it }
        songs.forEach { byId[it.id] = it }
        ids.mapNotNull { byId[it] }
    }

    val recentlyPlayedSongs: Flow<List<Song>> = combine(_allSongs, historyDao.observeRecentlyPlayed(30)) { songs, history ->
        val byId = songs.associateBy { it.id }
        history.mapNotNull { byId[it.songId] }
    }

    val mostPlayedSongs: Flow<List<Song>> = combine(_allSongs, historyDao.observeMostPlayed(30)) { songs, history ->
        val byId = songs.associateBy { it.id }
        history.mapNotNull { byId[it.songId] }
    }

    val recentlyAddedSongs: Flow<List<Song>> = _allSongs.map { songs ->
        songs.sortedByDescending { it.dateAddedSec }.take(30)
    }

    val albums: Flow<List<Album>> = _allSongs.map { songs ->
        songs.groupBy { it.albumId }
            .values
            .map { albumSongs ->
                val first = albumSongs.first()
                Album(
                    id = first.albumId,
                    name = first.album,
                    artist = first.artist,
                    artworkUri = first.artworkUri,
                    songCount = albumSongs.size,
                    year = albumSongs.maxOfOrNull { it.year } ?: 0
                )
            }
            .sortedBy { it.name.lowercase() }
    }

    val artists: Flow<List<Artist>> = _allSongs.map { songs ->
        songs.groupBy { it.artist }
            .values
            .map { artistSongs ->
                val first = artistSongs.first()
                Artist(
                    id = first.artistId,
                    name = first.artist,
                    albumCount = artistSongs.distinctBy { it.albumId }.size,
                    songCount = artistSongs.size,
                    artworkUri = first.artworkUri
                )
            }
            .sortedBy { it.name.lowercase() }
    }

    val folders: Flow<List<MusicFolder>> = combine(_allSongs, folderDao.observeFavoriteFolderPaths()) { songs, favPaths ->
        val favSet = favPaths.toSet()
        songs.groupBy { it.folderPath }
            .values
            .map { folderSongs ->
                val first = folderSongs.first()
                MusicFolder(
                    path = first.folderPath,
                    name = first.folderName,
                    songCount = folderSongs.size,
                    isFavorite = first.folderPath in favSet
                )
            }
            .sortedWith(compareByDescending<MusicFolder> { it.isFavorite }.thenBy { it.name.lowercase() })
    }

    val playlistsWithSongs: Flow<List<PlaylistWithSongs>> = combine(
        playlistDao.observePlaylists(),
        playlistDao.observeAllPlaylistSongs(),
        _allSongs,
        _onlineSongs
    ) { playlists, refs, songs, online ->
        val songMap = HashMap<Long, Song>(songs.size + online.size)
        online.forEach { songMap[it.id] = it }
        songs.forEach { songMap[it.id] = it }
        val refsByPlaylist = refs.groupBy { it.playlistId }
        playlists.map { playlist ->
            val orderedSongs = refsByPlaylist[playlist.id]
                .orEmpty()
                .sortedBy { it.position }
                .mapNotNull { songMap[it.songId] }
            PlaylistWithSongs(
                id = playlist.id,
                name = playlist.name,
                createdAt = playlist.createdAt,
                songs = orderedSongs
            )
        }
    }

    val customEqualizerPresets: Flow<List<CustomPresetEntity>> = presetDao.observeCustomPresets()

    suspend fun refreshLibrary() {
        if (_isScanning.value) return
        _isScanning.value = true
        try {
            val settings = preferences.appSettings.first()
            val (songs, genreList) = scanner.scanDeviceMusic(minDurationSec = settings.minTrackDurationSec)
            _rawSongs.value = songs
            val filtered = if (settings.excludedFolders.isEmpty()) {
                songs
            } else {
                songs.filterNot { it.folderPath in settings.excludedFolders }
            }
            _allSongs.value = filtered
            _genres.value = if (settings.excludedFolders.isEmpty()) {
                genreList
            } else {
                filtered
                    .groupBy { it.genre }
                    .entries
                    .mapIndexed { idx, (name, genreSongs) ->
                        Genre(id = idx.toLong() + 1L, name = name, songCount = genreSongs.size)
                    }
                    .sortedBy { it.name.lowercase() }
            }
            preferences.setLastScanTimestampMs(System.currentTimeMillis())
        } finally {
            _isScanning.value = false
        }
    }

    fun sortSongs(songs: List<Song>, order: SortOrder, direction: SortDirection): List<Song> {
        val comparator: Comparator<Song> = when (order) {
            SortOrder.NAME -> compareBy { it.title.lowercase() }
            SortOrder.ARTIST -> compareBy<Song> { it.artist.lowercase() }.thenBy { it.title.lowercase() }
            SortOrder.ALBUM -> compareBy<Song> { it.album.lowercase() }.thenBy { it.trackNumber }
            SortOrder.DURATION -> compareBy { it.durationMs }
            SortOrder.DATE_ADDED -> compareBy { it.dateAddedSec }
        }
        return if (direction == SortDirection.ASCENDING) {
            songs.sortedWith(comparator)
        } else {
            songs.sortedWith(comparator.reversed())
        }
    }

    suspend fun toggleFavorite(songId: Long) {
        if (favoriteDao.isFavorite(songId)) {
            favoriteDao.removeFavorite(songId)
        } else {
            favoriteDao.addFavorite(FavoriteSongEntity(songId = songId))
        }
    }

    suspend fun recordSongPlayed(songId: Long) {
        if (songId > 0L) {
            historyDao.recordPlay(songId)
        }
    }

    suspend fun getPlaybackHistoryMap(): Map<Long, com.novamusic.player.database.entities.PlaybackHistoryEntity> {
        return historyDao.getAllHistory().associateBy { it.songId }
    }

    suspend fun getFavoriteSongIdSet(): Set<Long> {
        return favoriteSongIds.first()
    }

    suspend fun clearPlaybackHistory() {
        historyDao.clearHistory()
    }

    suspend fun toggleFavoriteFolder(folderPath: String, folderName: String, currentlyFavorite: Boolean) {
        if (currentlyFavorite) {
            folderDao.removeFavoriteFolder(folderPath)
        } else {
            folderDao.addFavoriteFolder(FavoriteFolderEntity(folderPath = folderPath, folderName = folderName))
        }
    }

    suspend fun createPlaylist(name: String): Long {
        return playlistDao.insertPlaylist(PlaylistEntity(name = name.trim()))
    }

    suspend fun renamePlaylist(playlistId: Long, newName: String) {
        playlistDao.renamePlaylist(playlistId, newName.trim())
    }

    suspend fun deletePlaylist(playlistId: Long) {
        playlistDao.deletePlaylist(playlistId)
    }

    suspend fun addSongToPlaylist(playlistId: Long, songId: Long) {
        val maxPos = playlistDao.getMaxPosition(playlistId)
        playlistDao.insertPlaylistSong(
            PlaylistSongCrossRef(
                playlistId = playlistId,
                songId = songId,
                position = maxPos + 1
            )
        )
    }

    suspend fun removeSongFromPlaylist(playlistId: Long, songId: Long) {
        playlistDao.removeSongFromPlaylist(playlistId, songId)
    }

    suspend fun reorderPlaylistSongs(playlistId: Long, orderedSongIds: List<Long>) {
        playlistDao.reorderPlaylist(playlistId, orderedSongIds)
    }

    suspend fun saveCustomPreset(
        name: String,
        bandLevelsMillibels: List<Int>,
        bassBoost: Int,
        virtualizer: Int,
        loudness: Int,
        preampDb: Float
    ) {
        presetDao.insertPreset(
            CustomPresetEntity(
                name = name.trim(),
                bandLevelsCsv = bandLevelsMillibels.joinToString(","),
                bassBoost = bassBoost,
                virtualizer = virtualizer,
                loudness = loudness,
                preampDb = preampDb
            )
        )
    }

    suspend fun deleteCustomPreset(presetId: Long) {
        presetDao.deletePreset(presetId)
    }

    fun observeManualLyrics(songId: Long): Flow<TrackLyricsEntity?> = lyricsDao.observeLyricsForSong(songId)

    suspend fun getManualLyrics(songId: Long): String? = lyricsDao.getLyricsForSong(songId)?.rawLyrics

    suspend fun saveManualLyrics(songId: Long, rawLyrics: String) {
        if (rawLyrics.isBlank()) {
            lyricsDao.deleteLyrics(songId)
        } else {
            lyricsDao.saveLyrics(TrackLyricsEntity(songId = songId, rawLyrics = rawLyrics))
        }
    }

    suspend fun addOnlineTrackToLibrary(songId: Long) {
        favoriteDao.addFavorite(FavoriteSongEntity(songId = songId))
    }

    suspend fun cleanupDeletedSongMetadata(songId: Long, removeOfflineFile: Boolean = false) {
        favoriteDao.removeFavorite(songId)
        playlistDao.removeSongFromAllPlaylists(songId)
        historyDao.deleteHistoryForSong(songId)
        lyricsDao.deleteLyrics(songId)
        if (removeOfflineFile) {
            val dl = discoverDao.getDownload(songId)
            if (dl != null && dl.localFilePath.isNotBlank()) {
                runCatching { File(dl.localFilePath).delete() }
                runCatching { File("${dl.localFilePath}.part").delete() }
            }
            discoverDao.deleteDownload(songId)
            discoverDao.deleteCachedTrack(songId)
        }
        _rawSongs.value = _rawSongs.value.filterNot { it.id == songId }
        _allSongs.value = _allSongs.value.filterNot { it.id == songId }
        _onlineSongs.value = _onlineSongs.value.filterNot { it.id == songId }
    }

    suspend fun deleteTrack(song: Song): TrackDeleteResult {
        return if (song.isOnline) {
            cleanupDeletedSongMetadata(song.id, removeOfflineFile = true)
            TrackDeleteResult.Deleted
        } else {
            val result = scanner.deleteLocalTrack(song)
            if (result is TrackDeleteResult.Deleted) {
                cleanupDeletedSongMetadata(song.id, removeOfflineFile = false)
                refreshLibrary()
            }
            result
        }
    }

    suspend fun completeDeleteAfterPermission(song: Song): TrackDeleteResult {
        if (!song.isOnline && Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            val retryResult = scanner.deleteLocalTrack(song)
            if (retryResult !is TrackDeleteResult.Deleted) {
                return retryResult
            }
        }
        cleanupDeletedSongMetadata(song.id, removeOfflineFile = false)
        refreshLibrary()
        return TrackDeleteResult.Deleted
    }

    suspend fun getAudioFileInfo(song: Song): AudioFileInfo = scanner.getAudioFileInfo(song)

    suspend fun resolveSafUriToSong(uri: Uri): Song? = scanner.resolveSafUriToSong(uri)

    suspend fun scanSafTree(treeUri: Uri): List<Song> = scanner.scanSafTree(treeUri)
}
