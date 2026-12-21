package com.novamusic.player.ui.discover

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.data.discover.DiscoverCategory
import com.novamusic.player.data.discover.DiscoverDownloadItem
import com.novamusic.player.data.discover.DiscoverDownloadStatus
import com.novamusic.player.data.discover.DiscoverTab
import com.novamusic.player.ui.components.AddToPlaylistDialog
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSearchBar
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LiquidGlassTopBar
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.ui.youtube.YouTubeDiscoverContent
import com.novamusic.player.ui.youtube.YouTubeSearchScreen
import com.novamusic.player.ui.youtube.YouTubeViewModel
import com.novamusic.player.utils.FormatUtils

@Composable
fun DiscoverScreen(
    viewModel: DiscoverViewModel,
    youTubeViewModel: YouTubeViewModel,
    onOpenSettings: () -> Unit,
    bottomContentPadding: Dp
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ytState by youTubeViewModel.uiState.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val downloadsById = remember(downloads) { downloads.associateBy { it.songId } }
    val completedCount = remember(downloads) { downloads.count { it.isAvailableOffline } }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.consumeStatusMessage()
        }
    }

    LaunchedEffect(ytState.statusMessage) {
        ytState.statusMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            youTubeViewModel.consumeStatusMessage()
        }
    }

    BackHandler(enabled = state.collectionDetail != null) {
        viewModel.closeCollectionDetail()
    }
    BackHandler(enabled = state.artistProfile != null && state.collectionDetail == null) {
        viewModel.closeArtistProfile()
    }
    BackHandler(enabled = ytState.isSearchScreenOpen && state.collectionDetail == null && state.artistProfile == null) {
        youTubeViewModel.closeSearchScreen()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            LiquidGlassTopBar(
                title = "Discover",
                subtitle = if (state.selectedTab == DiscoverTab.YOUTUBE) {
                    if (ytState.isConfigured) "YouTube Music Discovery" else "YouTube API setup needed"
                } else {
                    state.providerInfo.displayName
                },
                trailingActions = {
                    LiquidGlassIconButton(
                        icon = Icons.Rounded.Search,
                        contentDescription = "Search online music",
                        size = 40.dp,
                        onClick = {
                            if (state.selectedTab == DiscoverTab.YOUTUBE) {
                                youTubeViewModel.openSearchScreen()
                            } else {
                                viewModel.openSearchFocused()
                            }
                        }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    LiquidGlassIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "Refresh Discover",
                        size = 40.dp,
                        onClick = {
                            if (state.selectedTab == DiscoverTab.YOUTUBE) {
                                youTubeViewModel.loadDiscoverFeed(forceRefresh = true)
                            } else {
                                viewModel.loadFeed(forceRefresh = true)
                            }
                        }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    LiquidGlassIconButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        size = 40.dp,
                        onClick = onOpenSettings
                    )
                }
            )

            DiscoverTabSwitcher(
                selectedTab = state.selectedTab,
                downloadsBadgeCount = completedCount,
                onSelectTab = viewModel::selectTab,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )

            AnimatedContent(
                targetState = state.selectedTab,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "discover_tab_switch",
                modifier = Modifier.weight(1f)
            ) { tab ->
                when (tab) {
                    DiscoverTab.YOUTUBE -> YouTubeDiscoverContent(
                        state = ytState,
                        favoriteIds = favoriteIds,
                        bottomContentPadding = bottomContentPadding,
                        onOpenSearch = { youTubeViewModel.openSearchScreen() },
                        onSelectCategory = { youTubeViewModel.selectCategory(it) },
                        onSelectArtistSuggestion = { youTubeViewModel.searchArtistSuggestion(it) },
                        onRetryFeed = { youTubeViewModel.loadDiscoverFeed(forceRefresh = true) },
                        onPlayVideo = { item, queue -> youTubeViewModel.playVideo(item, queue) },
                        onPlayNext = { youTubeViewModel.playNextInQueue(it) },
                        onAddToQueue = { youTubeViewModel.addToQueue(it) },
                        onAddToPlaylist = { youTubeViewModel.requestAddToPlaylist(it) },
                        onToggleFavorite = { youTubeViewModel.toggleFavorite(it) }
                    )
                    DiscoverTab.EXPLORE -> DiscoverExploreContent(
                        state = state,
                        downloadsById = downloadsById,
                        completedDownloadsCount = completedCount,
                        favoriteIds = favoriteIds,
                        bottomContentPadding = bottomContentPadding,
                        onOpenSearch = { viewModel.openSearchFocused() },
                        onOpenDownloads = { viewModel.selectTab(DiscoverTab.DOWNLOADS) },
                        onSelectCategory = viewModel::selectCategory,
                        onLoadMoreCategory = viewModel::loadMoreCategoryTracks,
                        onRetryFeed = { viewModel.loadFeed(forceRefresh = true) },
                        onPlayTrack = viewModel::playTrack,
                        onPlayNext = viewModel::playNext,
                        onAddToQueue = viewModel::addToQueue,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onAddToPlaylist = viewModel::requestAddToPlaylist,
                        onOpenArtist = viewModel::openArtistProfile,
                        onOpenArtistByName = viewModel::openArtistByName,
                        onOpenAlbum = viewModel::openAlbum,
                        onDownload = viewModel::startDownload,
                        onCancelDownload = viewModel::cancelDownload,
                        onRetryDownload = viewModel::retryDownload,
                        onDeleteDownload = viewModel::deleteDownload
                    )
                    DiscoverTab.SEARCH -> DiscoverSearchContent(
                        state = state,
                        downloadsById = downloadsById,
                        favoriteIds = favoriteIds,
                        bottomContentPadding = bottomContentPadding,
                        onQueryChange = { viewModel.onSearchQueryChanged(it) },
                        onSelectScope = viewModel::selectSearchScope,
                        onSelectCategory = viewModel::selectCategory,
                        onRecentSearchClick = { viewModel.onSearchQueryChanged(it, immediate = true) },
                        onRetry = viewModel::submitSearch,
                        onLoadMoreSongs = viewModel::loadMoreSearchSongs,
                        onPlayTrack = viewModel::playTrack,
                        onPlayNext = viewModel::playNext,
                        onAddToQueue = viewModel::addToQueue,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onAddToPlaylist = viewModel::requestAddToPlaylist,
                        onOpenArtist = viewModel::openArtistProfile,
                        onOpenArtistByName = viewModel::openArtistByName,
                        onOpenAlbum = viewModel::openAlbum,
                        onOpenPlaylist = viewModel::openPlaylist,
                        onDownload = viewModel::startDownload,
                        onCancelDownload = viewModel::cancelDownload,
                        onRetryDownload = viewModel::retryDownload,
                        onDeleteDownload = viewModel::deleteDownload
                    )
                    DiscoverTab.DOWNLOADS -> DiscoverDownloadsContent(
                        downloads = downloads,
                        totalBytes = state.totalDownloadedBytes,
                        bottomContentPadding = bottomContentPadding,
                        onPlayDownload = { item -> viewModel.playDownloadedTrack(item, downloads) },
                        onCancelDownload = viewModel::cancelDownload,
                        onRetryDownload = viewModel::retryDownload,
                        onDeleteDownload = viewModel::deleteDownload,
                        onExploreOnline = { viewModel.selectTab(DiscoverTab.EXPLORE) }
                    )
                }
            }
        }

        // Artist Profile Overlay
        AnimatedVisibility(
            visible = state.artistProfile != null,
            enter = slideInVertically { it / 6 } + fadeIn(),
            exit = slideOutVertically { it / 6 } + fadeOut()
        ) {
            state.artistProfile?.let { profile ->
                DiscoverArtistProfileOverlay(
                    profile = profile,
                    isLoading = state.isLoadingArtistProfile,
                    isLoadingMore = state.isLoadingMoreArtistTracks,
                    errorMessage = state.artistProfileError,
                    downloadsById = downloadsById,
                    favoriteIds = favoriteIds,
                    bottomContentPadding = bottomContentPadding,
                    onBack = viewModel::closeArtistProfile,
                    onPlayAll = { viewModel.playAll(it, shuffle = false) },
                    onShuffleAll = { viewModel.playAll(it, shuffle = true) },
                    onPlayTrack = viewModel::playTrack,
                    onPlayNext = viewModel::playNext,
                    onAddToQueue = viewModel::addToQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddToPlaylist = viewModel::requestAddToPlaylist,
                    onOpenAlbum = viewModel::openAlbum,
                    onOpenRelatedArtist = viewModel::openArtistProfile,
                    onLoadMoreTracks = viewModel::loadMoreArtistTracks,
                    onDownload = viewModel::startDownload,
                    onCancelDownload = viewModel::cancelDownload,
                    onRetryDownload = viewModel::retryDownload,
                    onDeleteDownload = viewModel::deleteDownload
                )
            }
        }

        // Album / Playlist Detail Overlay
        AnimatedVisibility(
            visible = state.collectionDetail != null,
            enter = slideInVertically { it / 6 } + fadeIn(),
            exit = slideOutVertically { it / 6 } + fadeOut()
        ) {
            state.collectionDetail?.let { detail ->
                DiscoverCollectionOverlay(
                    detail = detail,
                    downloadsById = downloadsById,
                    favoriteIds = favoriteIds,
                    bottomContentPadding = bottomContentPadding,
                    onBack = viewModel::closeCollectionDetail,
                    onPlayAll = { viewModel.playAll(it, shuffle = false) },
                    onShuffleAll = { viewModel.playAll(it, shuffle = true) },
                    onPlayTrack = viewModel::playTrack,
                    onPlayNext = viewModel::playNext,
                    onAddToQueue = viewModel::addToQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddToPlaylist = viewModel::requestAddToPlaylist,
                    onOpenArtistByName = viewModel::openArtistByName,
                    onDownload = viewModel::startDownload,
                    onCancelDownload = viewModel::cancelDownload,
                    onRetryDownload = viewModel::retryDownload,
                    onDeleteDownload = viewModel::deleteDownload
                )
            }
        }
        // YouTube Search Overlay
        AnimatedVisibility(
            visible = ytState.isSearchScreenOpen,
            enter = slideInVertically { it / 8 } + fadeIn(),
            exit = slideOutVertically { it / 8 } + fadeOut()
        ) {
            YouTubeSearchScreen(
                state = ytState,
                favoriteIds = favoriteIds,
                bottomContentPadding = bottomContentPadding,
                onBack = youTubeViewModel::closeSearchScreen,
                onQueryChange = { youTubeViewModel.onSearchQueryChanged(it) },
                onSubmitSearch = { youTubeViewModel.submitSearch(forceRefresh = true) },
                onSelectCategory = { youTubeViewModel.selectCategory(it) },
                onSelectOrder = { youTubeViewModel.selectSearchOrder(it) },
                onSuggestionClick = { youTubeViewModel.searchArtistSuggestion(it) },
                onLoadMore = youTubeViewModel::loadMoreSearchResults,
                onRetry = { youTubeViewModel.submitSearch(forceRefresh = true) },
                onPlay = { item, queue -> youTubeViewModel.playVideo(item, queue) },
                onPlayNext = { youTubeViewModel.playNextInQueue(it) },
                onAddToQueue = { youTubeViewModel.addToQueue(it) },
                onAddToPlaylist = { youTubeViewModel.requestAddToPlaylist(it) },
                onToggleFavorite = { youTubeViewModel.toggleFavorite(it) },
                onLoadMoreNewReleases = youTubeViewModel::loadMoreNewReleases
            )
        }
    }

    if (state.trackPendingPlaylist != null) {
        AddToPlaylistDialog(
            playlists = playlists,
            onSelectPlaylist = viewModel::addPendingTrackToPlaylist,
            onCreatePlaylist = viewModel::createPlaylistAndAddPending,
            onDismiss = viewModel::dismissPlaylistDialog
        )
    }
}

@Composable
private fun DiscoverTabSwitcher(
    selectedTab: DiscoverTab,
    downloadsBadgeCount: Int,
    onSelectTab: (DiscoverTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (novaColors.isLight) Color.White.copy(alpha = 0.65f)
                else Color.White.copy(alpha = 0.06f)
            )
            .border(0.75.dp, novaColors.glassBorderTop, RoundedCornerShape(20.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        DiscoverTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            val label = if (tab == DiscoverTab.DOWNLOADS && downloadsBadgeCount > 0) {
                "Saved ($downloadsBadgeCount)"
            } else {
                tab.label
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (selected) accent else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (selected) Color.White else MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DiscoverExploreContent(
    state: DiscoverUiState,
    downloadsById: Map<Long, DiscoverDownloadItem>,
    completedDownloadsCount: Int,
    favoriteIds: Set<Long>,
    bottomContentPadding: Dp,
    onOpenSearch: () -> Unit,
    onOpenDownloads: () -> Unit,
    onSelectCategory: (DiscoverCategory) -> Unit,
    onLoadMoreCategory: () -> Unit,
    onRetryFeed: () -> Unit,
    onPlayTrack: (com.novamusic.player.data.discover.DiscoverTrack, List<com.novamusic.player.data.discover.DiscoverTrack>) -> Unit,
    onPlayNext: (com.novamusic.player.data.discover.DiscoverTrack) -> Unit,
    onAddToQueue: (com.novamusic.player.data.discover.DiscoverTrack) -> Unit,
    onToggleFavorite: (com.novamusic.player.data.discover.DiscoverTrack) -> Unit,
    onAddToPlaylist: (com.novamusic.player.data.discover.DiscoverTrack) -> Unit,
    onOpenArtist: (com.novamusic.player.data.discover.DiscoverArtist) -> Unit,
    onOpenArtistByName: (String) -> Unit,
    onOpenAlbum: (com.novamusic.player.data.discover.DiscoverAlbum) -> Unit,
    onDownload: (com.novamusic.player.data.discover.DiscoverTrack) -> Unit,
    onCancelDownload: (Long) -> Unit,
    onRetryDownload: (DiscoverDownloadItem) -> Unit,
    onDeleteDownload: (Long) -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    val feed = state.feed

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomContentPadding + 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "explore_search_launcher") {
            LiquidGlassSearchBar(
                query = "",
                onQueryChange = {},
                placeholder = "Search artists, tracks, albums, genres...",
                readOnlyOnClick = onOpenSearch,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        if (state.isLoadingFeed && feed == null) {
            item(key = "feed_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 64.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = accent)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Loading online music catalog...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else if (state.feedError != null && feed == null) {
            item(key = "feed_error") {
                DiscoverOfflineBanner(
                    downloadedCount = completedDownloadsCount,
                    onOpenDownloads = onOpenDownloads
                )
            }
            item(key = "feed_error_card") {
                DiscoverStateMessageCard(
                    icon = Icons.Rounded.Explore,
                    title = if (!state.providerInfo.isConfigured) "Provider setup required" else "Couldn't reach online catalog",
                    message = state.feedError,
                    actionLabel = if (state.providerInfo.isConfigured) "Retry" else null,
                    onAction = if (state.providerInfo.isConfigured) onRetryFeed else null
                )
            }
        } else if (feed != null) {
            // Featured Hero Banners
            if (feed.featured.isNotEmpty()) {
                item(key = "featured_header") {
                    DiscoverSectionHeader(title = "Featured Music", subtitle = "Curated online highlights")
                }
                item(key = "featured_row") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(feed.featured, key = { "feat_${it.providerId}_${it.externalId}" }) { track ->
                            DiscoverHeroBanner(
                                track = track,
                                downloadItem = downloadsById[track.stableSongId],
                                onPlay = { onPlayTrack(track, feed.featured) },
                                onDownload = { onDownload(track) },
                                onOpenArtist = { onOpenArtistByName(track.artist) }
                            )
                        }
                    }
                }
            }

            // Music Categories
            item(key = "categories_header") {
                DiscoverSectionHeader(title = "Music Categories")
            }
            item(key = "categories_row") {
                DiscoverCategoryChips(
                    selectedCategory = state.selectedCategory,
                    onSelectCategory = onSelectCategory
                )
            }

            // Trending Tracks (filtered by selected category)
            val trendingList = if (state.selectedCategory == DiscoverCategory.ALL) {
                feed.trendingTracks
            } else {
                state.categoryTracks
            }
            item(key = "trending_header") {
                DiscoverSectionHeader(
                    title = if (state.selectedCategory == DiscoverCategory.ALL) "Trending Tracks" else "${state.selectedCategory.label} Trending",
                    subtitle = "Stream online or save permitted tracks offline"
                )
            }
            if (state.isLoadingCategory && state.selectedCategory != DiscoverCategory.ALL) {
                item(key = "category_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator(color = accent, modifier = Modifier.size(26.dp)) }
                }
            } else {
                items(
                    items = trendingList.take(if (state.selectedCategory == DiscoverCategory.ALL) 10 else 40),
                    key = { "trend_${state.selectedCategory.name}_${it.providerId}_${it.externalId}" }
                ) { track ->
                    DiscoverTrackRow(
                        track = track,
                        isFavorite = track.stableSongId in favoriteIds,
                        downloadItem = downloadsById[track.stableSongId],
                        onPlay = { onPlayTrack(track, trendingList) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onOpenArtist = { onOpenArtistByName(track.artist) },
                        onDownload = { onDownload(track) },
                        onCancelDownload = { onCancelDownload(track.stableSongId) },
                        onRetryDownload = { downloadsById[track.stableSongId]?.let(onRetryDownload) },
                        onDeleteDownload = { onDeleteDownload(track.stableSongId) }
                    )
                }
                if (state.selectedCategory != DiscoverCategory.ALL && state.categoryHasMore) {
                    item(key = "category_load_more") {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            if (state.isLoadingMoreCategory) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), color = accent, strokeWidth = 2.dp)
                            } else {
                                LiquidGlassButton(onClick = onLoadMoreCategory) {
                                    Text("Load More", color = MaterialTheme.colorScheme.onBackground)
                                }
                            }
                        }
                    }
                }
            }

            // Popular Albums
            if (feed.popularAlbums.isNotEmpty()) {
                item(key = "albums_header") {
                    DiscoverSectionHeader(title = "Popular Albums")
                }
                item(key = "albums_row") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(feed.popularAlbums, key = { "pop_alb_${it.externalId}" }) { album ->
                            DiscoverAlbumCard(album = album, onClick = { onOpenAlbum(album) })
                        }
                    }
                }
            }

            // Popular Artists
            if (feed.popularArtists.isNotEmpty()) {
                item(key = "artists_header") {
                    DiscoverSectionHeader(title = "Popular Artists")
                }
                item(key = "artists_row") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(feed.popularArtists, key = { "pop_art_${it.externalId}" }) { artist ->
                            DiscoverArtistCard(artist = artist, onClick = { onOpenArtist(artist) })
                        }
                    }
                }
            }

            // New Releases
            if (feed.newReleases.isNotEmpty()) {
                item(key = "new_releases_header") {
                    DiscoverSectionHeader(title = "New Releases", subtitle = "Fresh drops from the catalog")
                }
                items(
                    items = feed.newReleases.take(8),
                    key = { "new_${it.providerId}_${it.externalId}" }
                ) { track ->
                    DiscoverTrackRow(
                        track = track,
                        isFavorite = track.stableSongId in favoriteIds,
                        downloadItem = downloadsById[track.stableSongId],
                        onPlay = { onPlayTrack(track, feed.newReleases) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onOpenArtist = { onOpenArtistByName(track.artist) },
                        onDownload = { onDownload(track) },
                        onCancelDownload = { onCancelDownload(track.stableSongId) },
                        onRetryDownload = { downloadsById[track.stableSongId]?.let(onRetryDownload) },
                        onDeleteDownload = { onDeleteDownload(track.stableSongId) }
                    )
                }
            }

            // Recommended For You
            item(key = "rec_header") {
                DiscoverSectionHeader(
                    title = "Recommended For You",
                    subtitle = feed.recommendationBasis ?: "Personalized as you listen & favorite tracks"
                )
            }
            if (feed.recommended.isNotEmpty()) {
                items(
                    items = feed.recommended.take(8),
                    key = { "rec_${it.providerId}_${it.externalId}" }
                ) { track ->
                    DiscoverTrackRow(
                        track = track,
                        isFavorite = track.stableSongId in favoriteIds,
                        downloadItem = downloadsById[track.stableSongId],
                        onPlay = { onPlayTrack(track, feed.recommended) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onOpenArtist = { onOpenArtistByName(track.artist) },
                        onDownload = { onDownload(track) },
                        onCancelDownload = { onCancelDownload(track.stableSongId) },
                        onRetryDownload = { downloadsById[track.stableSongId]?.let(onRetryDownload) },
                        onDeleteDownload = { onDeleteDownload(track.stableSongId) }
                    )
                }
            } else {
                item(key = "rec_empty") {
                    LiquidGlassSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Text(
                            text = "Play or favorite a few songs to unlock personalized online recommendations.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Attribution Footer
            item(key = "attribution_footer") {
                Text(
                    text = feed.providerInfo.attributionText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun DiscoverDownloadsContent(
    downloads: List<DiscoverDownloadItem>,
    totalBytes: Long,
    bottomContentPadding: Dp,
    onPlayDownload: (DiscoverDownloadItem) -> Unit,
    onCancelDownload: (Long) -> Unit,
    onRetryDownload: (DiscoverDownloadItem) -> Unit,
    onDeleteDownload: (Long) -> Unit,
    onExploreOnline: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomContentPadding + 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "dl_summary") {
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudDone,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Offline Downloads",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "${downloads.count { it.isAvailableOffline }} ready offline • ${FormatUtils.formatFileSize(totalBytes)} used",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (downloads.isEmpty()) {
            item(key = "dl_empty") {
                Spacer(modifier = Modifier.height(16.dp))
                DiscoverStateMessageCard(
                    icon = Icons.Rounded.Download,
                    title = "No offline downloads yet",
                    message = "Tracks explicitly marked downloadable by the artist or provider can be saved here for offline playback.",
                    actionLabel = "Browse Discover",
                    onAction = onExploreOnline
                )
            }
        } else {
            items(downloads, key = { "dl_${it.songId}" }) { item ->
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(12.dp),
                    onClick = if (item.isAvailableOffline) { { onPlayDownload(item) } } else null
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DiscoverArtwork(
                                url = item.artworkUrl,
                                contentDescription = item.title,
                                modifier = Modifier.size(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = buildString {
                                        append(item.artist)
                                        append(" • ")
                                        when (item.status) {
                                            DiscoverDownloadStatus.COMPLETED -> append("Offline (${FormatUtils.formatFileSize(item.fileSizeBytes)})")
                                            DiscoverDownloadStatus.DOWNLOADING -> append("Downloading ${(item.progress * 100).toInt()}%")
                                            DiscoverDownloadStatus.QUEUED -> append("Queued")
                                            DiscoverDownloadStatus.CANCELLED -> append("Cancelled")
                                            DiscoverDownloadStatus.FAILED -> append(item.errorMessage ?: "Failed")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (item.status == DiscoverDownloadStatus.FAILED) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            when (item.status) {
                                DiscoverDownloadStatus.DOWNLOADING -> IconButton(onClick = { onCancelDownload(item.songId) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                DiscoverDownloadStatus.FAILED, DiscoverDownloadStatus.CANCELLED -> {
                                    IconButton(onClick = { onRetryDownload(item) }) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = "Retry", tint = accent)
                                    }
                                    IconButton(onClick = { onDeleteDownload(item.songId) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                DiscoverDownloadStatus.COMPLETED -> {
                                    IconButton(onClick = { onPlayDownload(item) }) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play offline", tint = Color(0xFF4ADE80))
                                    }
                                    IconButton(onClick = { onDeleteDownload(item.songId) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                DiscoverDownloadStatus.QUEUED -> Unit
                            }
                        }
                        if (item.status == DiscoverDownloadStatus.DOWNLOADING) {
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { item.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = accent
                            )
                        }
                    }
                }
            }
        }
    }
}
