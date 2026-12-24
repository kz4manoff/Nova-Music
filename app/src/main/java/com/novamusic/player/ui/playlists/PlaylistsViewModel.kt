package com.novamusic.player.ui.playlists

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novamusic.player.audio.AudioPlayerManager
import com.novamusic.player.data.model.AudioFileInfo
import com.novamusic.player.data.model.PlayerUiState
import com.novamusic.player.data.model.PlaylistWithSongs
import com.novamusic.player.data.model.Song
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.data.scanner.TrackDeleteResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PlaylistsViewModel(
    private val repository: MusicRepository,
    private val playerManager: AudioPlayerManager
) : ViewModel() {

    val playlists: StateFlow<List<PlaylistWithSongs>> = repository.playlistsWithSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allSongs: StateFlow<List<Song>> = repository.allSongs

    val favoriteSongs: StateFlow<List<Song>> = repository.favoriteSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favoriteIds: StateFlow<Set<Long>> = repository.favoriteSongIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val playerState: StateFlow<PlayerUiState> = playerManager.playerState

    private val _selectedTrackInfo = MutableStateFlow<Pair<Song, AudioFileInfo>?>(null)
    val selectedTrackInfo: StateFlow<Pair<Song, AudioFileInfo>?> = _selectedTrackInfo.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun createPlaylist(name: String) {
        viewModelScope.launch { repository.createPlaylist(name) }
    }

    fun renamePlaylist(playlistId: Long, newName: String) {
        viewModelScope.launch { repository.renamePlaylist(playlistId, newName) }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch { repository.deletePlaylist(playlistId) }
    }

    fun addSongToPlaylist(playlistId: Long, songId: Long) {
        viewModelScope.launch { repository.addSongToPlaylist(playlistId, songId) }
    }

    fun removeSongFromPlaylist(playlistId: Long, songId: Long) {
        viewModelScope.launch { repository.removeSongFromPlaylist(playlistId, songId) }
    }

    fun moveSongInPlaylist(playlist: PlaylistWithSongs, fromIdx: Int, toIdx: Int) {
        if (fromIdx !in playlist.songs.indices || toIdx !in playlist.songs.indices || fromIdx == toIdx) return
        val mutable = playlist.songs.map { it.id }.toMutableList()
        val moved = mutable.removeAt(fromIdx)
        mutable.add(toIdx, moved)
        viewModelScope.launch {
            repository.reorderPlaylistSongs(playlist.id, mutable)
        }
    }

    fun playPlaylist(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (songs.isNotEmpty()) {
            playerManager.playQueue(songs, startIndex, shuffle)
        }
    }

    fun playNext(song: Song) {
        playerManager.playNext(song)
        _statusMessage.value = "Playing next: ${song.title}"
    }

    fun addToQueue(song: Song) {
        playerManager.addToQueue(song)
        _statusMessage.value = "Added \"${song.title}\" to queue"
    }

    fun createPlaylistAndAddSong(name: String, songId: Long) {
        viewModelScope.launch {
            val id = repository.createPlaylist(name)
            repository.addSongToPlaylist(id, songId)
            _statusMessage.value = "Created \"$name\""
        }
    }

    fun addToLibrary(song: Song) {
        viewModelScope.launch {
            if (song.isOnline) {
                repository.addOnlineTrackToLibrary(song.id)
                _statusMessage.value = "Added \"${song.title}\" to Library"
            } else {
                _statusMessage.value = "Already in your device library"
            }
        }
    }

    fun loadTrackInfo(song: Song) {
        viewModelScope.launch {
            val info = repository.getAudioFileInfo(song)
            _selectedTrackInfo.value = song to info
        }
    }

    fun clearTrackInfo() {
        _selectedTrackInfo.value = null
    }

    fun deleteTrack(song: Song, onPermissionRequired: (IntentSender) -> Unit) {
        viewModelScope.launch {
            when (val result = repository.deleteTrack(song)) {
                is TrackDeleteResult.Deleted -> {
                    playerManager.removeSongFromQueueById(song.id)
                    _statusMessage.value = if (song.isOnline) {
                        "Removed \"${song.title}\" from Library"
                    } else {
                        "Deleted \"${song.title}\""
                    }
                }
                is TrackDeleteResult.RequiresPermission -> onPermissionRequired(result.intentSender)
                is TrackDeleteResult.Failed -> _statusMessage.value = result.reason
            }
        }
    }

    fun completeDeleteAfterPermission(song: Song) {
        viewModelScope.launch {
            when (val result = repository.completeDeleteAfterPermission(song)) {
                is TrackDeleteResult.Deleted -> {
                    playerManager.removeSongFromQueueById(song.id)
                    _statusMessage.value = "Deleted \"${song.title}\""
                }
                is TrackDeleteResult.Failed -> _statusMessage.value = result.reason
                is TrackDeleteResult.RequiresPermission -> _statusMessage.value = "Permission required to delete track."
            }
        }
    }

    fun notifyDeleteDenied() {
        _statusMessage.value = "Delete cancelled — permission not granted."
    }

    fun consumeStatusMessage() {
        _statusMessage.value = null
    }

    fun toggleFavorite(songId: Long) {
        viewModelScope.launch { repository.toggleFavorite(songId) }
    }
}
