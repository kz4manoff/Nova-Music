package com.novamusic.player.ui.discover

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novamusic.player.audio.AudioPlayerManager
import com.novamusic.player.data.discover.DiscoverAlbum
import com.novamusic.player.data.discover.DiscoverArtist
import com.novamusic.player.data.discover.DiscoverArtistProfile
import com.novamusic.player.data.discover.DiscoverCategory
import com.novamusic.player.data.discover.DiscoverDownloadItem
import com.novamusic.player.data.discover.DiscoverDownloadStatus
import com.novamusic.player.data.discover.DiscoverException
import com.novamusic.player.data.discover.DiscoverFeed
import com.novamusic.player.data.discover.DiscoverPlaylist
import com.novamusic.player.data.discover.DiscoverProviderInfo
import com.novamusic.player.data.discover.DiscoverRepository
import com.novamusic.player.data.discover.DiscoverSearchEngine
import com.novamusic.player.data.discover.DiscoverSearchResults
import com.novamusic.player.data.discover.DiscoverSearchScope
import com.novamusic.player.data.discover.DiscoverTab
import com.novamusic.player.data.discover.DiscoverTrack
import com.novamusic.player.data.model.PlaylistWithSongs
import com.novamusic.player.data.repository.MusicRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class DiscoverCollectionDetail(
    val title: String,
    val subtitle: String,
    val artworkUrl: String?,
    val isPlaylist: Boolean,
    val tracks: List<DiscoverTrack> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

@Immutable
data class DiscoverUiState(
    val selectedTab: DiscoverTab = DiscoverTab.YOUTUBE,
    val providerInfo: DiscoverProviderInfo,
    val selectedCategory: DiscoverCategory = DiscoverCategory.ALL,
    val feed: DiscoverFeed? = null,
    val isLoadingFeed: Boolean = false,
    val feedError: String? = null,
    val categoryTracks: List<DiscoverTrack> = emptyList(),
    val categoryHasMore: Boolean = false,
    val categoryNextOffset: Int? = null,
    val isLoadingCategory: Boolean = false,
    val isLoadingMoreCategory: Boolean = false,
    val searchQuery: String = "",
    val searchScope: DiscoverSearchScope = DiscoverSearchScope.ALL,
    val searchResults: DiscoverSearchResults? = null,
    val isSearching: Boolean = false,
    val isLoadingMoreSearch: Boolean = false,
    val searchError: String? = null,
    val recentSearches: List<String> = emptyList(),
    val artistProfile: DiscoverArtistProfile? = null,
    val isLoadingArtistProfile: Boolean = false,
    val isLoadingMoreArtistTracks: Boolean = false,
    val artistProfileError: String? = null,
    val collectionDetail: DiscoverCollectionDetail? = null,
    val totalDownloadedBytes: Long = 0L,
    val statusMessage: String? = null,
    val trackPendingPlaylist: DiscoverTrack? = null
)

class DiscoverViewModel(
    private val discoverRepository: DiscoverRepository,
    private val musicRepository: MusicRepository,
    private val playerManager: AudioPlayerManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DiscoverUiState(providerInfo = discoverRepository.provider.info)
    )
    val uiState: StateFlow<DiscoverUiState> = _uiState.asStateFlow()

    val downloads: StateFlow<List<DiscoverDownloadItem>> = discoverRepository.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favoriteIds: StateFlow<Set<Long>> = musicRepository.favoriteSongIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val playlists: StateFlow<List<PlaylistWithSongs>> = musicRepository.playlistsWithSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var searchJob: Job? = null
    private var categoryJob: Job? = null
    private var artistJob: Job? = null

    init {
        loadFeed(forceRefresh = false)
        viewModelScope.launch {
            discoverRepository.downloads.collect { items ->
                val bytes = items
                    .filter { it.status == DiscoverDownloadStatus.COMPLETED }
                    .sumOf { it.fileSizeBytes.coerceAtLeast(0L) }
                _uiState.update { it.copy(totalDownloadedBytes = bytes) }
            }
        }
    }

    fun selectTab(tab: DiscoverTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == DiscoverTab.SEARCH && _uiState.value.searchResults == null && _uiState.value.searchQuery.isBlank()) {
            executeSearch(query = "", scope = _uiState.value.searchScope, category = _uiState.value.selectedCategory, debounceMs = 0L)
        }
    }

    fun openSearchFocused(initialQuery: String = "") {
        _uiState.update { it.copy(selectedTab = DiscoverTab.SEARCH) }
        if (initialQuery.isNotBlank()) {
            onSearchQueryChanged(initialQuery, immediate = true)
        } else if (_uiState.value.searchResults == null) {
            executeSearch(query = "", scope = _uiState.value.searchScope, category = _uiState.value.selectedCategory, debounceMs = 0L)
        }
    }

    fun loadFeed(forceRefresh: Boolean = false) {
        if (!discoverRepository.provider.info.isConfigured) {
            _uiState.update {
                it.copy(
                    isLoadingFeed = false,
                    feedError = discoverRepository.provider.info.setupInstructions
                        ?: "No online music provider is configured."
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingFeed = true, feedError = null) }
            discoverRepository.loadFeed(forceRefresh = forceRefresh)
                .onSuccess { feed ->
                    _uiState.update {
                        it.copy(
                            feed = feed,
                            isLoadingFeed = false,
                            feedError = null,
                            categoryTracks = if (it.selectedCategory == DiscoverCategory.ALL) feed.trendingTracks else it.categoryTracks
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingFeed = false,
                            feedError = friendlyErrorMessage(err)
                        )
                    }
                }
        }
    }

    fun selectCategory(category: DiscoverCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
        if (_uiState.value.selectedTab == DiscoverTab.SEARCH) {
            executeSearch(
                query = _uiState.value.searchQuery,
                scope = _uiState.value.searchScope,
                category = category,
                debounceMs = 0L
            )
            return
        }
        if (category == DiscoverCategory.ALL) {
            _uiState.update {
                it.copy(
                    categoryTracks = it.feed?.trendingTracks.orEmpty(),
                    categoryHasMore = false,
                    categoryNextOffset = null,
                    isLoadingCategory = false
                )
            }
            return
        }
        categoryJob?.cancel()
        categoryJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingCategory = true, feedError = null) }
            discoverRepository.loadTrendingByCategory(category = category, limit = 20, offset = 0)
                .onSuccess { page ->
                    _uiState.update {
                        it.copy(
                            categoryTracks = page.items,
                            categoryHasMore = page.hasMore,
                            categoryNextOffset = page.nextOffset,
                            isLoadingCategory = false
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingCategory = false,
                            statusMessage = friendlyErrorMessage(err)
                        )
                    }
                }
        }
    }

    fun loadMoreCategoryTracks() {
        val state = _uiState.value
        val nextOffset = state.categoryNextOffset ?: return
        if (!state.categoryHasMore || state.isLoadingMoreCategory || state.selectedCategory == DiscoverCategory.ALL) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreCategory = true) }
            discoverRepository.loadTrendingByCategory(state.selectedCategory, limit = 20, offset = nextOffset)
                .onSuccess { page ->
                    _uiState.update {
                        it.copy(
                            categoryTracks = DiscoverSearchEngine.mergePaginatedTracks(it.categoryTracks, page.items),
                            categoryHasMore = page.hasMore,
                            categoryNextOffset = page.nextOffset,
                            isLoadingMoreCategory = false
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingMoreCategory = false,
                            statusMessage = friendlyErrorMessage(err)
                        )
                    }
                }
        }
    }

    fun onSearchQueryChanged(query: String, immediate: Boolean = false) {
        _uiState.update { it.copy(searchQuery = query, selectedTab = DiscoverTab.SEARCH) }
        executeSearch(
            query = query,
            scope = _uiState.value.searchScope,
            category = _uiState.value.selectedCategory,
            debounceMs = if (immediate) 0L else 360L
        )
    }

    fun submitSearch() {
        val q = _uiState.value.searchQuery.trim()
        if (q.isNotEmpty()) {
            _uiState.update {
                val updatedRecent = (listOf(q) + it.recentSearches.filterNot { r -> r.equals(q, ignoreCase = true) }).take(8)
                it.copy(recentSearches = updatedRecent)
            }
        }
        executeSearch(
            query = q,
            scope = _uiState.value.searchScope,
            category = _uiState.value.selectedCategory,
            debounceMs = 0L
        )
    }

    fun selectSearchScope(scope: DiscoverSearchScope) {
        if (_uiState.value.searchScope == scope) return
        _uiState.update { it.copy(searchScope = scope) }
        executeSearch(
            query = _uiState.value.searchQuery,
            scope = scope,
            category = _uiState.value.selectedCategory,
            debounceMs = 0L
        )
    }

    fun clearSearch() {
        _uiState.update {
            it.copy(
                searchQuery = "",
                searchError = null,
                searchResults = null
            )
        }
        executeSearch(
            query = "",
            scope = _uiState.value.searchScope,
            category = _uiState.value.selectedCategory,
            debounceMs = 0L
        )
    }

    private fun executeSearch(
        query: String,
        scope: DiscoverSearchScope,
        category: DiscoverCategory,
        debounceMs: Long
    ) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            _uiState.update { it.copy(isSearching = true, searchError = null) }
            discoverRepository.search(query = query, scope = scope, category = category, limit = 25, offset = 0)
                .onSuccess { results ->
                    _uiState.update {
                        val trimmed = query.trim()
                        val updatedRecent = if (trimmed.length >= 2 && debounceMs == 0L) {
                            (listOf(trimmed) + it.recentSearches.filterNot { r -> r.equals(trimmed, true) }).take(8)
                        } else {
                            it.recentSearches
                        }
                        it.copy(
                            searchResults = results,
                            isSearching = false,
                            searchError = null,
                            recentSearches = updatedRecent
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isSearching = false,
                            searchError = friendlyErrorMessage(err)
                        )
                    }
                }
        }
    }

    fun loadMoreSearchSongs() {
        val current = _uiState.value.searchResults ?: return
        val nextOffset = current.songsNextOffset ?: return
        if (!current.songsHasMore || _uiState.value.isLoadingMoreSearch) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreSearch = true) }
            discoverRepository.search(
                query = _uiState.value.searchQuery,
                scope = DiscoverSearchScope.SONGS,
                category = _uiState.value.selectedCategory,
                limit = 25,
                offset = nextOffset
            ).onSuccess { page ->
                _uiState.update { state ->
                    val existing = state.searchResults ?: page
                    state.copy(
                        isLoadingMoreSearch = false,
                        searchResults = existing.copy(
                            songs = DiscoverSearchEngine.mergePaginatedTracks(existing.songs, page.songs),
                            collaborations = DiscoverSearchEngine.deduplicateTracks(existing.collaborations + page.collaborations),
                            songsHasMore = page.songsHasMore,
                            songsNextOffset = page.songsNextOffset
                        )
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isLoadingMoreSearch = false, statusMessage = friendlyErrorMessage(err))
                }
            }
        }
    }

    fun openArtistProfile(artist: DiscoverArtist) {
        artistJob?.cancel()
        _uiState.update {
            it.copy(
                artistProfile = DiscoverArtistProfile(artist = artist),
                isLoadingArtistProfile = true,
                artistProfileError = null
            )
        }
        artistJob = viewModelScope.launch {
            discoverRepository.loadArtistProfile(artist, trackLimit = 40, offset = 0)
                .onSuccess { profile ->
                    _uiState.update {
                        it.copy(
                            artistProfile = profile,
                            isLoadingArtistProfile = false,
                            artistProfileError = null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingArtistProfile = false,
                            artistProfileError = friendlyErrorMessage(err)
                        )
                    }
                }
        }
    }

    fun loadMoreArtistTracks() {
        val profile = _uiState.value.artistProfile ?: return
        val nextOffset = profile.nextTracksOffset ?: return
        if (!profile.hasMoreTracks || _uiState.value.isLoadingMoreArtistTracks) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreArtistTracks = true) }
            discoverRepository.loadArtistProfile(profile.artist, trackLimit = 40, offset = nextOffset)
                .onSuccess { nextPage ->
                    _uiState.update { state ->
                        val current = state.artistProfile ?: nextPage
                        val merged = DiscoverSearchEngine.mergePaginatedTracks(current.allTracks, nextPage.allTracks)
                        val (_, singles) = DiscoverSearchEngine.partitionReleases(merged, current.albumsAndEps)
                        state.copy(
                            isLoadingMoreArtistTracks = false,
                            artistProfile = current.copy(
                                popularTracks = merged.sortedByDescending { it.playCount }.take(10),
                                allTracks = merged,
                                singles = singles,
                                collaborations = DiscoverSearchEngine.deduplicateTracks(current.collaborations + nextPage.collaborations),
                                hasMoreTracks = nextPage.hasMoreTracks,
                                nextTracksOffset = nextPage.nextTracksOffset
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingMoreArtistTracks = false,
                            statusMessage = friendlyErrorMessage(err)
                        )
                    }
                }
        }
    }

    fun closeArtistProfile() {
        artistJob?.cancel()
        _uiState.update { it.copy(artistProfile = null, artistProfileError = null, isLoadingArtistProfile = false) }
    }

    fun openAlbum(album: DiscoverAlbum) {
        _uiState.update {
            it.copy(
                collectionDetail = DiscoverCollectionDetail(
                    title = album.title,
                    subtitle = album.artist,
                    artworkUrl = album.artworkUrl,
                    isPlaylist = false,
                    tracks = album.embeddedTracks,
                    isLoading = album.embeddedTracks.isEmpty()
                )
            )
        }
        viewModelScope.launch {
            discoverRepository.loadAlbumTracks(album)
                .onSuccess { tracks ->
                    _uiState.update {
                        it.copy(
                            collectionDetail = it.collectionDetail?.copy(
                                tracks = tracks,
                                isLoading = false,
                                errorMessage = null
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            collectionDetail = it.collectionDetail?.copy(
                                isLoading = false,
                                errorMessage = friendlyErrorMessage(err)
                            )
                        )
                    }
                }
        }
    }

    fun openPlaylist(playlist: DiscoverPlaylist) {
        _uiState.update {
            it.copy(
                collectionDetail = DiscoverCollectionDetail(
                    title = playlist.title,
                    subtitle = playlist.ownerName,
                    artworkUrl = playlist.artworkUrl,
                    isPlaylist = true,
                    tracks = playlist.embeddedTracks,
                    isLoading = playlist.embeddedTracks.isEmpty()
                )
            )
        }
        viewModelScope.launch {
            discoverRepository.loadPlaylistTracks(playlist)
                .onSuccess { tracks ->
                    _uiState.update {
                        it.copy(
                            collectionDetail = it.collectionDetail?.copy(
                                tracks = tracks,
                                isLoading = false,
                                errorMessage = null
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            collectionDetail = it.collectionDetail?.copy(
                                isLoading = false,
                                errorMessage = friendlyErrorMessage(err)
                            )
                        )
                    }
                }
        }
    }

    fun closeCollectionDetail() {
        _uiState.update { it.copy(collectionDetail = null) }
    }

    fun playTrack(track: DiscoverTrack, queue: List<DiscoverTrack> = listOf(track)) {
        viewModelScope.launch {
            val effectiveQueue = if (queue.any { it.stableSongId == track.stableSongId }) queue else listOf(track) + queue
            val songs = discoverRepository.resolvePlayableSongs(effectiveQueue)
            val targetSong = songs.firstOrNull { it.id == track.stableSongId } ?: songs.firstOrNull() ?: return@launch
            playerManager.playSong(targetSong, songs)
        }
    }

    fun playAll(tracks: List<DiscoverTrack>, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            val songs = discoverRepository.resolvePlayableSongs(tracks)
            val ordered = if (shuffle) songs.shuffled() else songs
            playerManager.playQueue(ordered, startIndex = 0, shuffle = shuffle)
        }
    }

    fun playDownloadedTrack(item: DiscoverDownloadItem, allDownloaded: List<DiscoverDownloadItem>) {
        val offlineList = allDownloaded.filter { it.isAvailableOffline }
        val songs = offlineList.map { it.toSong() }
        val target = item.toSong()
        if (songs.isEmpty()) return
        playerManager.playSong(target, songs)
    }

    fun playNext(track: DiscoverTrack) {
        viewModelScope.launch {
            val song = discoverRepository.resolvePlayableSong(track)
            playerManager.playNext(song)
            showStatus("Added to play next")
        }
    }

    fun addToQueue(track: DiscoverTrack) {
        viewModelScope.launch {
            val song = discoverRepository.resolvePlayableSong(track)
            playerManager.addToQueue(song)
            showStatus("Added to queue")
        }
    }

    fun toggleFavorite(track: DiscoverTrack) {
        viewModelScope.launch {
            discoverRepository.cacheTrack(track)
            musicRepository.toggleFavorite(track.stableSongId)
        }
    }

    fun requestAddToPlaylist(track: DiscoverTrack) {
        _uiState.update { it.copy(trackPendingPlaylist = track) }
    }

    fun dismissPlaylistDialog() {
        _uiState.update { it.copy(trackPendingPlaylist = null) }
    }

    fun addPendingTrackToPlaylist(playlistId: Long) {
        val track = _uiState.value.trackPendingPlaylist ?: return
        viewModelScope.launch {
            discoverRepository.cacheTrack(track)
            musicRepository.addSongToPlaylist(playlistId, track.stableSongId)
            _uiState.update { it.copy(trackPendingPlaylist = null) }
            showStatus("Saved to playlist")
        }
    }

    fun createPlaylistAndAddPending(name: String) {
        val trimmed = name.trim()
        val track = _uiState.value.trackPendingPlaylist ?: return
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            discoverRepository.cacheTrack(track)
            val id = musicRepository.createPlaylist(trimmed)
            musicRepository.addSongToPlaylist(id, track.stableSongId)
            _uiState.update { it.copy(trackPendingPlaylist = null) }
            showStatus("Created \"$trimmed\"")
        }
    }

    fun startDownload(track: DiscoverTrack) {
        viewModelScope.launch {
            discoverRepository.startDownload(track)
                .onSuccess { showStatus("Downloading \"${track.title}\"...") }
                .onFailure { err -> showStatus(friendlyErrorMessage(err)) }
        }
    }

    fun cancelDownload(songId: Long) {
        discoverRepository.cancelDownload(songId)
        showStatus("Download cancelled")
    }

    fun retryDownload(item: DiscoverDownloadItem) {
        viewModelScope.launch {
            discoverRepository.retryDownload(item)
                .onSuccess { showStatus("Retrying \"${item.title}\"...") }
                .onFailure { err -> showStatus(friendlyErrorMessage(err)) }
        }
    }

    fun deleteDownload(songId: Long) {
        viewModelScope.launch {
            discoverRepository.deleteDownload(songId)
            showStatus("Removed offline copy")
        }
    }

    fun openArtistByName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val existing = _uiState.value.feed?.popularArtists?.firstOrNull { it.name.equals(trimmed, true) }
            ?: _uiState.value.searchResults?.artists?.firstOrNull { it.name.equals(trimmed, true) }
        if (existing != null) {
            openArtistProfile(existing)
        } else {
            onSearchQueryChanged(trimmed, immediate = true)
        }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun showStatus(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    private fun friendlyErrorMessage(throwable: Throwable): String = when (throwable) {
        is DiscoverException.ProviderNotConfigured -> throwable.setupHint
        is DiscoverException.NoInternet -> throwable.message ?: "No internet connection."
        is DiscoverException.RateLimited -> throwable.message ?: "Too many requests. Please wait a moment."
        is DiscoverException.DownloadNotPermitted -> throwable.message ?: "Download is not permitted for this track."
        is DiscoverException.TrackUnavailable -> throwable.message ?: "Track is currently unavailable."
        is DiscoverException.ApiError -> throwable.message ?: "Music provider error (HTTP ${throwable.httpCode})."
        else -> throwable.message?.takeIf { it.isNotBlank() } ?: "Unable to load online music right now."
    }
}
