package com.novamusic.player.ui.youtube

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MusicVideo
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.novamusic.player.data.youtube.YouTubeArtistSuggestions
import com.novamusic.player.data.youtube.YouTubeCategory
import com.novamusic.player.data.youtube.YouTubeSearchOrder
import com.novamusic.player.data.youtube.YouTubeVideoItem
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSearchBar
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.discover.DiscoverSectionHeader
import com.novamusic.player.ui.discover.DiscoverStateMessageCard
import com.novamusic.player.ui.theme.LocalNovaColors

@Composable
fun YouTubeSearchScreen(
    state: YouTubeUiState,
    favoriteIds: Set<Long>,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onSelectCategory: (YouTubeCategory) -> Unit,
    onSelectOrder: (YouTubeSearchOrder) -> Unit,
    onSuggestionClick: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onPlay: (YouTubeVideoItem, List<YouTubeVideoItem>) -> Unit,
    onPlayNext: (YouTubeVideoItem) -> Unit,
    onAddToQueue: (YouTubeVideoItem) -> Unit,
    onAddToPlaylist: (YouTubeVideoItem) -> Unit,
    onToggleFavorite: (YouTubeVideoItem) -> Unit,
    onLoadMoreNewReleases: () -> Unit = {},
    onAddToLibrary: ((YouTubeVideoItem) -> Unit)? = null,
    onDeleteTrack: ((YouTubeVideoItem) -> Unit)? = null,
    onViewChannelSearch: ((String) -> Unit)? = null
) {
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary

    BackHandler(onBack = onBack)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (novaColors.isLight) Color(0xFFF6F6F9)
                else Color(0xFF07070A)
            )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top search bar header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassIconButton(
                    icon = Icons.Rounded.ArrowBack,
                    contentDescription = "Back to Discover",
                    size = 40.dp,
                    onClick = onBack
                )
                Spacer(modifier = Modifier.width(10.dp))
                LiquidGlassSearchBar(
                    query = state.searchQuery,
                    onQueryChange = onQueryChange,
                    placeholder = "Search YouTube songs, artists, rap...",
                    modifier = Modifier.weight(1f)
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(top = 4.dp, bottom = bottomContentPadding + 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Categories
                item(key = "yt_search_categories") {
                    YouTubeCategoryChips(
                        selectedCategory = state.selectedCategory,
                        onSelectCategory = onSelectCategory
                    )
                }

                // Sort order pills (only when searching/filtering)
                if (state.hasSearchedOnce || state.searchQuery.isNotBlank() || state.selectedCategory != YouTubeCategory.ALL) {
                    item(key = "yt_search_orders") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            YouTubeSearchOrder.entries.forEach { order ->
                                val selected = order == state.searchOrder
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            if (selected) Color(0xFFFF0033).copy(alpha = 0.2f)
                                            else if (novaColors.isLight) Color.White.copy(alpha = 0.65f)
                                            else Color.White.copy(alpha = 0.06f)
                                        )
                                        .border(
                                            0.75.dp,
                                            if (selected) Color(0xFFFF3B5C).copy(alpha = 0.65f) else novaColors.glassBorderTop,
                                            RoundedCornerShape(14.dp)
                                        )
                                        .clickable { onSelectOrder(order) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = order.label,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = if (selected) Color(0xFFFF3B5C) else MaterialTheme.colorScheme.onBackground
                                    )
                                }
                            }
                            if (state.searchFromCache) {
                                Spacer(modifier = Modifier.weight(1f))
                                Text(
                                    text = "Cached",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Moroccan rap artist search suggestions (triggers real API search — never fabricated results)
                if (!state.hasSearchedOnce || state.searchQuery.isBlank()) {
                    item(key = "yt_artist_suggestions_header") {
                        DiscoverSectionHeader(
                            title = "Moroccan Rap Search Suggestions",
                            subtitle = "Tap an artist to search real YouTube music videos"
                        )
                    }
                    item(key = "yt_artist_suggestions_row") {
                        YouTubeArtistSuggestionChips(
                            artists = YouTubeArtistSuggestions.moroccanRapArtists,
                            onSelectArtist = onSuggestionClick
                        )
                    }

                    if (state.recentSearches.isNotEmpty()) {
                        item(key = "yt_recent_header") {
                            DiscoverSectionHeader(title = "Recent Searches")
                        }
                        items(state.recentSearches, key = { "yt_rec_$it" }) { recent ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSuggestionClick(recent) }
                                    .padding(horizontal = 20.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = recent,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            }
                        }
                    }
                }

                when {
                    !state.isConfigured -> {
                        item(key = "yt_search_missing_key") {
                            Spacer(modifier = Modifier.height(12.dp))
                            DiscoverStateMessageCard(
                                icon = Icons.Rounded.MusicVideo,
                                title = "YouTube API key required",
                                message = "Add YOUTUBE_API_KEY in local.properties (local builds) or GitHub Actions secrets (release builds) to search YouTube music videos."
                            )
                        }
                    }
                    state.isSearching -> {
                        items(6, key = { "yt_skel_$it" }) {
                            YouTubeTrackSkeletonRow()
                        }
                    }
                    state.searchError != null -> {
                        item(key = "yt_search_error") {
                            Spacer(modifier = Modifier.height(12.dp))
                            DiscoverStateMessageCard(
                                icon = Icons.Rounded.WifiOff,
                                title = "YouTube search unavailable",
                                message = state.searchError,
                                actionLabel = "Retry",
                                onAction = onRetry
                            )
                        }
                    }
                    state.hasSearchedOnce && state.searchResults.isEmpty() && state.newReleases.isEmpty() -> {
                        item(key = "yt_search_empty") {
                            Spacer(modifier = Modifier.height(12.dp))
                            DiscoverStateMessageCard(
                                icon = Icons.Rounded.Search,
                                title = "No matching YouTube videos",
                                message = "Try another artist, song title, or genre keyword."
                            )
                        }
                    }
                    state.searchResults.isNotEmpty() || state.newReleases.isNotEmpty() -> {
                        if (!state.searchWarning.isNullOrBlank()) {
                            item(key = "yt_search_warning") {
                                LiquidGlassSurface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = state.searchWarning,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        // Dedicated New Releases section (YouTube API order=date, filtered & deduplicated)
                        if (state.newReleases.isNotEmpty() && state.searchOrder != YouTubeSearchOrder.DATE) {
                            item(key = "yt_search_new_releases_header") {
                                DiscoverSectionHeader(
                                    title = "New Releases",
                                    subtitle = "Latest matching uploads sorted by release date",
                                    actionLabel = if (!state.newReleasesNextPageToken.isNullOrBlank() && !state.isLoadingMoreNewReleases) "More" else null,
                                    onAction = onLoadMoreNewReleases
                                )
                            }
                            item(key = "yt_search_new_releases_row") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    items(
                                        items = state.newReleases,
                                        key = { "yt_snr_${it.videoId}" }
                                    ) { item ->
                                        YouTubeVideoCard(
                                            item = item,
                                            isFavorite = item.stableSongId in favoriteIds,
                                            onPlay = { onPlay(item, state.newReleases) },
                                            onPlayNextInQueue = { onPlayNext(item) },
                                            onAddToQueue = { onAddToQueue(item) },
                                            onAddToPlaylist = { onAddToPlaylist(item) },
                                            onToggleFavorite = { onToggleFavorite(item) },
                                            onViewChannelSearch = onViewChannelSearch?.let { cb -> { cb(item.channelTitle) } },
                                            onAddToLibrary = onAddToLibrary?.let { cb -> { cb(item) } },
                                            onDeleteTrack = onDeleteTrack?.let { cb -> { cb(item) } }
                                        )
                                    }
                                    if (state.isLoadingMoreNewReleases) {
                                        item(key = "yt_snr_loading") {
                                            Box(
                                                modifier = Modifier
                                                    .width(64.dp)
                                                    .height(140.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircularProgressIndicator(
                                                    color = accent,
                                                    modifier = Modifier.size(22.dp),
                                                    strokeWidth = 2.dp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (state.searchResults.isNotEmpty()) {
                            item(key = "yt_search_top_results_header") {
                                DiscoverSectionHeader(
                                    title = when (state.searchOrder) {
                                        YouTubeSearchOrder.RELEVANCE -> "Top Results"
                                        YouTubeSearchOrder.DATE -> "Newest Matches"
                                        YouTubeSearchOrder.VIEW_COUNT -> "Most Viewed Matches"
                                    },
                                    subtitle = "Official music videos, audio & popular releases"
                                )
                            }
                            items(
                                items = state.searchResults,
                                key = { "yt_res_${it.videoId}" }
                            ) { item ->
                                YouTubeTrackItem(
                                    item = item,
                                    isFavorite = item.stableSongId in favoriteIds,
                                    onPlay = { onPlay(item, state.searchResults) },
                                    onPlayNextInQueue = { onPlayNext(item) },
                                    onAddToQueue = { onAddToQueue(item) },
                                    onAddToPlaylist = { onAddToPlaylist(item) },
                                    onToggleFavorite = { onToggleFavorite(item) },
                                    onViewChannelSearch = onViewChannelSearch?.let { cb -> { cb(item.channelTitle) } },
                                    onAddToLibrary = onAddToLibrary?.let { cb -> { cb(item) } },
                                    onDeleteTrack = onDeleteTrack?.let { cb -> { cb(item) } }
                                )
                            }

                            if (state.hasMoreResults) {
                                item(key = "yt_load_more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 12.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (state.isLoadingMore) {
                                            CircularProgressIndicator(
                                                color = accent,
                                                modifier = Modifier.size(24.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            LiquidGlassButton(
                                                onClick = onLoadMore,
                                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp)
                                            ) {
                                                Text(
                                                    text = "Load More Results",
                                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                    color = MaterialTheme.colorScheme.onBackground
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun YouTubeCategoryChips(
    selectedCategory: YouTubeCategory,
    onSelectCategory: (YouTubeCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(YouTubeCategory.entries, key = { it.name }) { category ->
            val selected = category == selectedCategory
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        if (selected) accent
                        else if (novaColors.isLight) Color.White.copy(alpha = 0.72f)
                        else Color.White.copy(alpha = 0.08f)
                    )
                    .border(
                        width = 0.75.dp,
                        color = if (selected) accent.copy(alpha = 0.8f) else novaColors.glassBorderTop,
                        shape = RoundedCornerShape(20.dp)
                    )
                    .clickable { onSelectCategory(category) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (selected) Color.White else MaterialTheme.colorScheme.onBackground,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun YouTubeArtistSuggestionChips(
    artists: List<String>,
    onSelectArtist: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val novaColors = LocalNovaColors.current
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(artists, key = { "yt_art_chip_$it" }) { artist ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        if (novaColors.isLight) Color.White.copy(alpha = 0.76f)
                        else Color.White.copy(alpha = 0.08f)
                    )
                    .border(0.75.dp, novaColors.glassBorderTop, RoundedCornerShape(20.dp))
                    .clickable { onSelectArtist(artist) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = Color(0xFFFF3B5C),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = artist,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun YouTubeTrackSkeletonRow(modifier: Modifier = Modifier) {
    val novaColors = LocalNovaColors.current
    val shimmer = if (novaColors.isLight) Color(0xFFE0E2E8) else Color.White.copy(alpha = 0.08f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(88.dp)
                .height(54.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(shimmer)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.78f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(shimmer)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.48f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(shimmer.copy(alpha = 0.65f))
            )
        }
    }
}

@Composable
fun YouTubeDiscoverContent(
    state: YouTubeUiState,
    favoriteIds: Set<Long>,
    bottomContentPadding: Dp,
    onOpenSearch: () -> Unit,
    onSelectCategory: (YouTubeCategory) -> Unit,
    onSelectArtistSuggestion: (String) -> Unit,
    onRetryFeed: () -> Unit,
    onPlayVideo: (YouTubeVideoItem, List<YouTubeVideoItem>) -> Unit,
    onPlayNext: (YouTubeVideoItem) -> Unit,
    onAddToQueue: (YouTubeVideoItem) -> Unit,
    onAddToPlaylist: (YouTubeVideoItem) -> Unit,
    onToggleFavorite: (YouTubeVideoItem) -> Unit,
    onAddToLibrary: ((YouTubeVideoItem) -> Unit)? = null,
    onDeleteTrack: ((YouTubeVideoItem) -> Unit)? = null,
    onViewChannelSearch: ((String) -> Unit)? = null
) {
    val feed = state.feed
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomContentPadding + 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Prominent Search Bar
        item(key = "yt_discover_search") {
            LiquidGlassSearchBar(
                query = "",
                onQueryChange = {},
                placeholder = "Search YouTube music, Draganov, ElGrandeToto...",
                readOnlyOnClick = onOpenSearch,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Music Categories
        item(key = "yt_discover_categories") {
            YouTubeCategoryChips(
                selectedCategory = state.selectedCategory,
                onSelectCategory = onSelectCategory
            )
        }

        // Moroccan Rap Artist Search Suggestions (always helpful even before loading feed)
        item(key = "yt_discover_moroccan_chips_header") {
            DiscoverSectionHeader(
                title = "Popular Moroccan Rap Artists",
                subtitle = "Tap any artist to search official YouTube releases"
            )
        }
        item(key = "yt_discover_moroccan_chips") {
            YouTubeArtistSuggestionChips(
                artists = YouTubeArtistSuggestions.moroccanRapArtists,
                onSelectArtist = onSelectArtistSuggestion
            )
        }

        when {
            !state.isConfigured -> {
                item(key = "yt_not_configured") {
                    DiscoverStateMessageCard(
                        icon = Icons.Rounded.MusicVideo,
                        title = "Configure YouTube Data API v3",
                        message = "Add YOUTUBE_API_KEY in local.properties (for local Android Studio builds) or as a GitHub Actions secret for release builds. Local music and Explore/Downloads remain available."
                    )
                }
            }
            state.isLoadingFeed && feed == null -> {
                items(5, key = { "yt_feed_skel_$it" }) {
                    YouTubeTrackSkeletonRow()
                }
            }
            state.feedError != null && feed == null -> {
                item(key = "yt_feed_error") {
                    DiscoverStateMessageCard(
                        icon = Icons.Rounded.WifiOff,
                        title = "Couldn't load YouTube Discover",
                        message = state.feedError,
                        actionLabel = "Retry",
                        onAction = onRetryFeed
                    )
                }
            }
            feed != null -> {
                if (!feed.partialWarning.isNullOrBlank()) {
                    item(key = "yt_partial_warning") {
                        LiquidGlassSurface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(12.dp)
                        ) {
                            Text(
                                text = feed.partialWarning,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Trending Music
                if (feed.trendingMusic.isNotEmpty()) {
                    item(key = "yt_trending_header") {
                        DiscoverSectionHeader(
                            title = "Trending Music",
                            subtitle = if (feed.fromCache) "Official YouTube Music • Cached" else "Official YouTube Music chart",
                            actionLabel = "See All",
                            onAction = { onSelectCategory(YouTubeCategory.TRENDING) }
                        )
                    }
                    item(key = "yt_trending_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(feed.trendingMusic, key = { "yt_tr_${it.videoId}" }) { item ->
                                YouTubeVideoCard(
                                    item = item,
                                    isFavorite = item.stableSongId in favoriteIds,
                                    onPlay = { onPlayVideo(item, feed.trendingMusic) },
                                    onPlayNextInQueue = { onPlayNext(item) },
                                    onAddToQueue = { onAddToQueue(item) },
                                    onAddToPlaylist = { onAddToPlaylist(item) },
                                    onToggleFavorite = { onToggleFavorite(item) },
                                    onViewChannelSearch = onViewChannelSearch?.let { cb -> { cb(item.channelTitle) } },
                                    onAddToLibrary = onAddToLibrary?.let { cb -> { cb(item) } },
                                    onDeleteTrack = onDeleteTrack?.let { cb -> { cb(item) } }
                                )
                            }
                        }
                    }
                }

                // Popular Moroccan Rap
                if (feed.moroccanRap.isNotEmpty()) {
                    item(key = "yt_marap_header") {
                        DiscoverSectionHeader(
                            title = "Popular Moroccan Rap",
                            subtitle = "Real YouTube music video results",
                            actionLabel = "Search More",
                            onAction = { onSelectCategory(YouTubeCategory.MOROCCAN_RAP) }
                        )
                    }
                    items(
                        items = feed.moroccanRap.take(6),
                        key = { "yt_mr_${it.videoId}" }
                    ) { item ->
                        YouTubeTrackItem(
                            item = item,
                            isFavorite = item.stableSongId in favoriteIds,
                            onPlay = { onPlayVideo(item, feed.moroccanRap) },
                            onPlayNextInQueue = { onPlayNext(item) },
                            onAddToQueue = { onAddToQueue(item) },
                            onAddToPlaylist = { onAddToPlaylist(item) },
                            onToggleFavorite = { onToggleFavorite(item) },
                            onViewChannelSearch = onViewChannelSearch?.let { cb -> { cb(item.channelTitle) } },
                            onAddToLibrary = onAddToLibrary?.let { cb -> { cb(item) } },
                            onDeleteTrack = onDeleteTrack?.let { cb -> { cb(item) } }
                        )
                    }
                }

                // New Music
                if (feed.newMusic.isNotEmpty()) {
                    item(key = "yt_new_header") {
                        DiscoverSectionHeader(
                            title = "New Music",
                            subtitle = "Fresh releases on YouTube",
                            actionLabel = "See All",
                            onAction = { onSelectCategory(YouTubeCategory.NEW_MUSIC) }
                        )
                    }
                    item(key = "yt_new_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(feed.newMusic, key = { "yt_nm_${it.videoId}" }) { item ->
                                YouTubeVideoCard(
                                    item = item,
                                    isFavorite = item.stableSongId in favoriteIds,
                                    onPlay = { onPlayVideo(item, feed.newMusic) },
                                    onPlayNextInQueue = { onPlayNext(item) },
                                    onAddToQueue = { onAddToQueue(item) },
                                    onAddToPlaylist = { onAddToPlaylist(item) },
                                    onToggleFavorite = { onToggleFavorite(item) },
                                    onViewChannelSearch = onViewChannelSearch?.let { cb -> { cb(item.channelTitle) } },
                                    onAddToLibrary = onAddToLibrary?.let { cb -> { cb(item) } },
                                    onDeleteTrack = onDeleteTrack?.let { cb -> { cb(item) } }
                                )
                            }
                        }
                    }
                }

                // Popular Moroccan Artists Videos
                if (feed.moroccanArtists.isNotEmpty()) {
                    item(key = "yt_ma_artists_header") {
                        DiscoverSectionHeader(
                            title = "Popular Moroccan Artists",
                            subtitle = "Top official videos from Moroccan rap stars"
                        )
                    }
                    items(
                        items = feed.moroccanArtists.take(6),
                        key = { "yt_ma_${it.videoId}" }
                    ) { item ->
                        YouTubeTrackItem(
                            item = item,
                            isFavorite = item.stableSongId in favoriteIds,
                            onPlay = { onPlayVideo(item, feed.moroccanArtists) },
                            onPlayNextInQueue = { onPlayNext(item) },
                            onAddToQueue = { onAddToQueue(item) },
                            onAddToPlaylist = { onAddToPlaylist(item) },
                            onToggleFavorite = { onToggleFavorite(item) },
                            onViewChannelSearch = onViewChannelSearch?.let { cb -> { cb(item.channelTitle) } },
                            onAddToLibrary = onAddToLibrary?.let { cb -> { cb(item) } },
                            onDeleteTrack = onDeleteTrack?.let { cb -> { cb(item) } }
                        )
                    }
                }

                // International Music
                if (feed.internationalMusic.isNotEmpty()) {
                    item(key = "yt_intl_header") {
                        DiscoverSectionHeader(
                            title = "International Music",
                            subtitle = "Global trending releases on YouTube",
                            actionLabel = "See All",
                            onAction = { onSelectCategory(YouTubeCategory.INTERNATIONAL) }
                        )
                    }
                    item(key = "yt_intl_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(feed.internationalMusic, key = { "yt_in_${it.videoId}" }) { item ->
                                YouTubeVideoCard(
                                    item = item,
                                    isFavorite = item.stableSongId in favoriteIds,
                                    onPlay = { onPlayVideo(item, feed.internationalMusic) },
                                    onPlayNextInQueue = { onPlayNext(item) },
                                    onAddToQueue = { onAddToQueue(item) },
                                    onAddToPlaylist = { onAddToPlaylist(item) },
                                    onToggleFavorite = { onToggleFavorite(item) },
                                    onViewChannelSearch = onViewChannelSearch?.let { cb -> { cb(item.channelTitle) } },
                                    onAddToLibrary = onAddToLibrary?.let { cb -> { cb(item) } },
                                    onDeleteTrack = onDeleteTrack?.let { cb -> { cb(item) } }
                                )
                            }
                        }
                    }
                }

                // Compliance footer
                item(key = "yt_attribution") {
                    Text(
                        text = "Powered by YouTube Data API v3. Videos play via the official YouTube IFrame Player API.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
