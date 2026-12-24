package com.novamusic.player.ui.youtube

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novamusic.player.audio.AudioPlayerManager
import com.novamusic.player.data.model.PlaylistWithSongs
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.data.youtube.YouTubeCategory
import com.novamusic.player.data.youtube.YouTubeException
import com.novamusic.player.data.youtube.YouTubeFeed
import com.novamusic.player.data.youtube.YouTubePlaybackRequest
import com.novamusic.player.data.youtube.YouTubeQueryPageCursor
import com.novamusic.player.data.youtube.YouTubeRepository
import com.novamusic.player.data.youtube.YouTubeSearchEngine
import com.novamusic.player.data.youtube.YouTubeSearchOrder
import com.novamusic.player.data.youtube.YouTubeVideoItem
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
data class YouTubeUiState(
    val isConfigured: Boolean = false,
    val feed: YouTubeFeed? = null,
    val isLoadingFeed: Boolean = false,
    val feedError: String? = null,
    val isSearchScreenOpen: Boolean = false,
    val searchQuery: String = "",
    val selectedCategory: YouTubeCategory = YouTubeCategory.ALL,
    val searchOrder: YouTubeSearchOrder = YouTubeSearchOrder.RELEVANCE,
    val searchResults: List<YouTubeVideoItem> = emptyList(),
    val newReleases: List<YouTubeVideoItem> = emptyList(),
    val pageCursors: List<YouTubeQueryPageCursor> = emptyList(),
    val newReleasesNextPageToken: String? = null,
    val nextPageToken: String? = null,
    val isSearching: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isLoadingMoreNewReleases: Boolean = false,
    val searchError: String? = null,
    val searchWarning: String? = null,
    val searchFromCache: Boolean = false,
    val recentSearches: List<String> = emptyList(),
    val hasSearchedOnce: Boolean = false,
    val itemPendingPlaylist: YouTubeVideoItem? = null,
    val statusMessage: String? = null
) {
    val hasMoreResults: Boolean
        get() = pageCursors.isNotEmpty() || !nextPageToken.isNullOrBlank()
}

class YouTubeViewModel(
    private val youTubeRepository: YouTubeRepository,
    private val musicRepository: MusicRepository,
    private val playerManager: AudioPlayerManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        YouTubeUiState(isConfigured = youTubeRepository.isConfigured)
    )
    val uiState: StateFlow<YouTubeUiState> = _uiState.asStateFlow()

    val playbackRequest: StateFlow<YouTubePlaybackRequest?> = youTubeRepository.playbackRequest

    val favoriteIds: StateFlow<Set<Long>> = musicRepository.favoriteSongIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val playlists: StateFlow<List<PlaylistWithSongs>> = musicRepository.playlistsWithSongs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var searchJob: Job? = null
    private var lastExecutedKey: String? = null

    init {
        if (youTubeRepository.isConfigured) {
            loadDiscoverFeed(forceRefresh = false)
        }
    }

    fun loadDiscoverFeed(forceRefresh: Boolean = false) {
        if (!youTubeRepository.isConfigured) {
            _uiState.update {
                it.copy(
                    isConfigured = false,
                    isLoadingFeed = false,
                    feedError = YouTubeException.MissingApiKey().message
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isConfigured = true, isLoadingFeed = true, feedError = null) }
            youTubeRepository.loadDiscoverFeed(forceRefresh = forceRefresh)
                .onSuccess { feed ->
                    _uiState.update {
                        it.copy(
                            feed = feed,
                            isLoadingFeed = false,
                            feedError = null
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

    fun openSearchScreen(initialQuery: String = "", category: YouTubeCategory? = null) {
        _uiState.update { state ->
            state.copy(
                isSearchScreenOpen = true,
                selectedCategory = category ?: state.selectedCategory,
                searchQuery = if (initialQuery.isNotBlank()) initialQuery else state.searchQuery
            )
        }
        if (initialQuery.isNotBlank()) {
            onSearchQueryChanged(initialQuery, immediate = true)
        } else if (category != null && category != YouTubeCategory.ALL) {
            executeSearch(
                query = "",
                category = category,
                order = _uiState.value.searchOrder,
                debounceMs = 0L,
                forceRefresh = false
            )
        }
    }

    fun closeSearchScreen() {
        _uiState.update { it.copy(isSearchScreenOpen = false) }
    }

    fun onSearchQueryChanged(query: String, immediate: Boolean = false) {
        _uiState.update { it.copy(searchQuery = query) }
        val trimmed = query.trim()
        if (trimmed.isEmpty() && _uiState.value.selectedCategory == YouTubeCategory.ALL) {
            searchJob?.cancel()
            lastExecutedKey = null
            _uiState.update {
                it.copy(
                    searchResults = emptyList(),
                    newReleases = emptyList(),
                    pageCursors = emptyList(),
                    newReleasesNextPageToken = null,
                    nextPageToken = null,
                    isSearching = false,
                    searchError = null,
                    searchWarning = null,
                    hasSearchedOnce = false
                )
            }
            return
        }
        executeSearch(
            query = trimmed,
            category = _uiState.value.selectedCategory,
            order = _uiState.value.searchOrder,
            debounceMs = if (immediate) 0L else SEARCH_DEBOUNCE_MS,
            forceRefresh = false
        )
    }

    fun selectCategory(category: YouTubeCategory) {
        _uiState.update { it.copy(selectedCategory = category, isSearchScreenOpen = true) }
        val q = _uiState.value.searchQuery.trim()
        if (q.isEmpty() && category == YouTubeCategory.ALL) {
            lastExecutedKey = null
            _uiState.update {
                it.copy(
                    searchResults = emptyList(),
                    newReleases = emptyList(),
                    pageCursors = emptyList(),
                    newReleasesNextPageToken = null,
                    nextPageToken = null,
                    searchError = null,
                    searchWarning = null,
                    hasSearchedOnce = false
                )
            }
            return
        }
        executeSearch(
            query = q,
            category = category,
            order = _uiState.value.searchOrder,
            debounceMs = 0L,
            forceRefresh = false
        )
    }

    fun selectSearchOrder(order: YouTubeSearchOrder) {
        if (_uiState.value.searchOrder == order) return
        _uiState.update { it.copy(searchOrder = order) }
        val state = _uiState.value
        if (state.searchQuery.isNotBlank() || state.selectedCategory != YouTubeCategory.ALL) {
            executeSearch(
                query = state.searchQuery.trim(),
                category = state.selectedCategory,
                order = order,
                debounceMs = 0L,
                forceRefresh = false
            )
        }
    }

    fun searchArtistSuggestion(artistName: String) {
        val clean = artistName.trim()
        if (clean.isEmpty()) return
        _uiState.update {
            it.copy(
                isSearchScreenOpen = true,
                searchQuery = clean,
                selectedCategory = YouTubeCategory.ALL
            )
        }
        executeSearch(
            query = clean,
            category = YouTubeCategory.ALL,
            order = _uiState.value.searchOrder,
            debounceMs = 0L,
            forceRefresh = false
        )
    }

    fun submitSearch(forceRefresh: Boolean = false) {
        val state = _uiState.value
        val q = state.searchQuery.trim()
        if (q.isEmpty() && state.selectedCategory == YouTubeCategory.ALL) return
        executeSearch(
            query = q,
            category = state.selectedCategory,
            order = state.searchOrder,
            debounceMs = 0L,
            forceRefresh = forceRefresh
        )
    }

    fun clearSearch() {
        searchJob?.cancel()
        lastExecutedKey = null
        _uiState.update {
            it.copy(
                searchQuery = "",
                searchResults = emptyList(),
                newReleases = emptyList(),
                pageCursors = emptyList(),
                newReleasesNextPageToken = null,
                nextPageToken = null,
                isSearching = false,
                searchError = null,
                searchWarning = null,
                searchFromCache = false,
                hasSearchedOnce = false
            )
        }
    }

    private fun executeSearch(
        query: String,
        category: YouTubeCategory,
        order: YouTubeSearchOrder,
        debounceMs: Long,
        forceRefresh: Boolean
    ) {
        if (!youTubeRepository.isConfigured) {
            _uiState.update {
                it.copy(
                    isConfigured = false,
                    isSearching = false,
                    searchError = YouTubeException.MissingApiKey().message
                )
            }
            return
        }
        val key = "${query.lowercase()}|${category.name}|${order.name}"
        if (!forceRefresh && key == lastExecutedKey && _uiState.value.searchResults.isNotEmpty() && _uiState.value.searchError == null) {
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            _uiState.update {
                it.copy(
                    isSearching = true,
                    searchError = null,
                    searchWarning = null,
                    hasSearchedOnce = true
                )
            }
            youTubeRepository.searchWithRanking(
                query = query,
                category = category,
                order = order,
                forceRefresh = forceRefresh
            ).onSuccess { smartResult ->
                lastExecutedKey = key
                _uiState.update { state ->
                    val updatedRecent = if (query.length >= 2) {
                        (listOf(query) + state.recentSearches.filterNot { it.equals(query, true) }).take(8)
                    } else {
                        state.recentSearches
                    }
                    state.copy(
                        searchResults = smartResult.results,
                        newReleases = smartResult.newReleases,
                        pageCursors = smartResult.pageCursors,
                        newReleasesNextPageToken = smartResult.newReleasesNextPageToken,
                        nextPageToken = smartResult.pageCursors.firstOrNull()?.nextPageToken,
                        searchFromCache = smartResult.fromCache,
                        searchWarning = smartResult.partialWarning,
                        isSearching = false,
                        searchError = null,
                        recentSearches = updatedRecent
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        searchError = friendlyErrorMessage(err)
                    )
                }
            }
        }
    }

    fun loadMoreSearchResults() {
        val state = _uiState.value
        val cursors = state.pageCursors
        val legacyToken = state.nextPageToken
        if ((cursors.isEmpty() && legacyToken.isNullOrBlank()) || state.isLoadingMore || state.isSearching) return

        val query = state.searchQuery.trim()
        val order = state.searchOrder
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true, searchError = null) }
            if (cursors.isNotEmpty()) {
                youTubeRepository.loadMoreSearchPages(
                    rawQuery = query,
                    cursors = cursors,
                    order = order
                ).onSuccess { pageResult ->
                    _uiState.update { current ->
                        val merged = YouTubeSearchEngine.mergePaginatedResults(
                            existing = current.searchResults,
                            incoming = pageResult.results,
                            rawQuery = query,
                            order = order
                        )
                        current.copy(
                            searchResults = merged,
                            pageCursors = pageResult.pageCursors,
                            nextPageToken = pageResult.pageCursors.firstOrNull()?.nextPageToken,
                            searchFromCache = pageResult.fromCache,
                            isLoadingMore = false
                        )
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingMore = false,
                            statusMessage = friendlyErrorMessage(err)
                        )
                    }
                }
            } else if (!legacyToken.isNullOrBlank()) {
                youTubeRepository.search(
                    query = query,
                    category = state.selectedCategory,
                    order = order,
                    pageToken = legacyToken
                ).onSuccess { page ->
                    _uiState.update { current ->
                        val merged = YouTubeSearchEngine.mergePaginatedResults(
                            existing = current.searchResults,
                            incoming = page.items,
                            rawQuery = query,
                            order = order
                        )
                        current.copy(
                            searchResults = merged,
                            nextPageToken = page.nextPageToken,
                            searchFromCache = page.fromCache,
                            isLoadingMore = false
                        )
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingMore = false,
                            statusMessage = friendlyErrorMessage(err)
                        )
                    }
                }
            }
        }
    }

    fun loadMoreNewReleases() {
        val state = _uiState.value
        val token = state.newReleasesNextPageToken ?: return
        if (state.isLoadingMoreNewReleases || state.isSearching) return
        val query = state.searchQuery.trim()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreNewReleases = true) }
            youTubeRepository.loadMoreNewReleases(
                rawQuery = query,
                category = state.selectedCategory,
                pageToken = token
            ).onSuccess { page ->
                _uiState.update { current ->
                    val merged = YouTubeSearchEngine.rankNewReleases(
                        items = current.newReleases + page.items,
                        rawQuery = query
                    )
                    current.copy(
                        newReleases = merged,
                        newReleasesNextPageToken = page.nextPageToken?.takeIf { it.isNotBlank() },
                        isLoadingMoreNewReleases = false
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingMoreNewReleases = false,
                        statusMessage = friendlyErrorMessage(err)
                    )
                }
            }
        }
    }

    fun playVideo(item: YouTubeVideoItem, queue: List<YouTubeVideoItem> = listOf(item)) {
        // Cancel any pending direct-audio resolution and pause ExoPlayer so two sources never overlap.
        playerManager.clearTransientStreamState()
        playerManager.pausePlayback()
        val effective = if (queue.any { it.videoId == item.videoId }) queue else listOf(item) + queue
        val idx = effective.indexOfFirst { it.videoId == item.videoId }.coerceAtLeast(0)
        youTubeRepository.requestPlayback(effective, idx)
    }

    fun playNextInQueue(item: YouTubeVideoItem) {
        playerManager.pausePlayback()
        youTubeRepository.playNextInYouTubeQueue(item)
        showStatus("Added next in YouTube queue")
    }

    fun addToQueue(item: YouTubeVideoItem) {
        playerManager.pausePlayback()
        youTubeRepository.addToYouTubeQueue(item)
        showStatus("Added to YouTube queue")
    }

    fun playPreviousQueued() = youTubeRepository.playPreviousQueuedVideo()
    fun playNextQueued() = youTubeRepository.playNextQueuedVideo()
    fun jumpToQueueIndex(index: Int) = youTubeRepository.jumpToQueueIndex(index)
    fun dismissPlayer() = youTubeRepository.dismissPlayer()

    fun toggleFavorite(item: YouTubeVideoItem) {
        viewModelScope.launch {
            youTubeRepository.cacheForPlaylist(item)
            musicRepository.toggleFavorite(item.stableSongId)
        }
    }

    fun addToLibrary(item: YouTubeVideoItem) {
        viewModelScope.launch {
            youTubeRepository.cacheForPlaylist(item)
            musicRepository.addOnlineTrackToLibrary(item.stableSongId)
            showStatus("Added to NOVA library")
        }
    }

    fun removeFromLibrary(item: YouTubeVideoItem) {
        viewModelScope.launch {
            musicRepository.cleanupDeletedSongMetadata(item.stableSongId, removeOfflineFile = false)
            showStatus("Removed from NOVA library (not deleted from YouTube)")
        }
    }

    fun requestAddToPlaylist(item: YouTubeVideoItem) {
        _uiState.update { it.copy(itemPendingPlaylist = item) }
    }

    fun dismissPlaylistDialog() {
        _uiState.update { it.copy(itemPendingPlaylist = null) }
    }

    fun addPendingToPlaylist(playlistId: Long) {
        val item = _uiState.value.itemPendingPlaylist ?: return
        viewModelScope.launch {
            youTubeRepository.cacheForPlaylist(item)
            musicRepository.addSongToPlaylist(playlistId, item.stableSongId)
            _uiState.update { it.copy(itemPendingPlaylist = null) }
            showStatus("Saved to NOVA playlist")
        }
    }

    fun createPlaylistAndAddPending(name: String) {
        val trimmed = name.trim()
        val item = _uiState.value.itemPendingPlaylist ?: return
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            youTubeRepository.cacheForPlaylist(item)
            val id = musicRepository.createPlaylist(trimmed)
            musicRepository.addSongToPlaylist(id, item.stableSongId)
            _uiState.update { it.copy(itemPendingPlaylist = null) }
            showStatus("Created \"$trimmed\"")
        }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun showStatus(msg: String) {
        _uiState.update { it.copy(statusMessage = msg) }
    }

    private fun friendlyErrorMessage(throwable: Throwable): String = when (throwable) {
        is YouTubeException.MissingApiKey -> throwable.message ?: "YouTube API key not configured."
        is YouTubeException.QuotaExceeded -> throwable.message ?: "YouTube API quota exceeded."
        is YouTubeException.InvalidApiKey -> throwable.message ?: "Invalid or restricted YouTube API key."
        is YouTubeException.AccessNotConfigured -> throwable.message ?: "YouTube Data API v3 is not enabled."
        is YouTubeException.BadRequest -> throwable.message ?: "Invalid YouTube API request (HTTP 400)."
        is YouTubeException.Unauthorized -> throwable.message ?: "Unauthorized YouTube API request (HTTP 401)."
        is YouTubeException.Forbidden -> throwable.message ?: "YouTube API access forbidden (HTTP 403)."
        is YouTubeException.NetworkError -> throwable.message ?: "Network error contacting YouTube."
        is YouTubeException.ApiError -> throwable.message ?: "YouTube API error (HTTP ${throwable.httpCode})."
        else -> throwable.message?.takeIf { it.isNotBlank() } ?: "Unable to reach YouTube right now."
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 500L
    }
}
