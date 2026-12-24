package com.novamusic.player.ui.discover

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novamusic.player.data.discover.DiscoverAlbum
import com.novamusic.player.data.discover.DiscoverArtist
import com.novamusic.player.data.discover.DiscoverArtistProfile
import com.novamusic.player.data.discover.DiscoverDownloadItem
import com.novamusic.player.data.discover.DiscoverPlaylist
import com.novamusic.player.data.discover.DiscoverProviderAvailability
import com.novamusic.player.data.discover.DiscoverProviderStatus
import com.novamusic.player.data.discover.DiscoverSearchScope
import com.novamusic.player.data.discover.DiscoverTopResult
import com.novamusic.player.data.discover.DiscoverTrack
import com.novamusic.player.data.discover.DiscoverUrlValidator
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassCard
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSearchBar
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.utils.FormatUtils

@Composable
fun DiscoverSearchContent(
    state: DiscoverUiState,
    downloadsById: Map<Long, DiscoverDownloadItem>,
    favoriteIds: Set<Long>,
    bottomContentPadding: Dp,
    onQueryChange: (String) -> Unit,
    onSelectScope: (DiscoverSearchScope) -> Unit,
    onSelectCategory: (com.novamusic.player.data.discover.DiscoverCategory) -> Unit,
    onRecentSearchClick: (String) -> Unit,
    onRemoveRecentSearch: (String) -> Unit = {},
    onClearRecentSearches: () -> Unit = {},
    onRetry: () -> Unit,
    onLoadMoreSongs: () -> Unit,
    onPlayTrack: (DiscoverTrack, List<DiscoverTrack>) -> Unit,
    onPlayNext: (DiscoverTrack) -> Unit,
    onAddToQueue: (DiscoverTrack) -> Unit,
    onToggleFavorite: (DiscoverTrack) -> Unit,
    onAddToPlaylist: (DiscoverTrack) -> Unit,
    onOpenArtist: (DiscoverArtist) -> Unit,
    onOpenArtistByName: (String) -> Unit,
    onOpenAlbum: (DiscoverAlbum) -> Unit,
    onOpenAlbumFromTrack: (DiscoverTrack) -> Unit = {},
    onOpenPlaylist: (DiscoverPlaylist) -> Unit,
    onDownload: (DiscoverTrack) -> Unit,
    onCancelDownload: (Long) -> Unit,
    onRetryDownload: (DiscoverDownloadItem) -> Unit,
    onDeleteDownload: (Long) -> Unit,
    onAddToLibrary: ((DiscoverTrack) -> Unit)? = null,
    onDeleteTrack: ((DiscoverTrack) -> Unit)? = null
) {
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary
    val results = state.searchResults

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomContentPadding + 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "search_bar") {
            LiquidGlassSearchBar(
                query = state.searchQuery,
                onQueryChange = onQueryChange,
                placeholder = "Search artists, songs, albums, genres...",
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        item(key = "search_scopes") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(DiscoverSearchScope.entries, key = { it.name }) { scope ->
                    val selected = scope == state.searchScope
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (selected) accent
                                else if (novaColors.isLight) Color.White.copy(alpha = 0.72f)
                                else Color.White.copy(alpha = 0.08f)
                            )
                            .border(
                                width = 0.75.dp,
                                color = if (selected) accent else novaColors.glassBorderTop,
                                shape = RoundedCornerShape(18.dp)
                            )
                            .clickable { onSelectScope(scope) }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = scope.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) Color.White else MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            }
        }

        item(key = "search_categories") {
            DiscoverCategoryChips(
                selectedCategory = state.selectedCategory,
                onSelectCategory = onSelectCategory
            )
        }

        if (state.searchQuery.isBlank() && state.recentSearches.isNotEmpty()) {
            item(key = "recent_searches") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    DiscoverSectionHeader(
                        title = "Recent Searches",
                        actionLabel = "Clear",
                        onAction = onClearRecentSearches
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(state.recentSearches, key = { "rec_q_$it" }) { term ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (novaColors.isLight) Color.White.copy(alpha = 0.65f)
                                        else Color.White.copy(alpha = 0.08f)
                                    )
                                    .clickable { onRecentSearchClick(term) }
                                    .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = term,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove recent search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .clickable { onRemoveRecentSearch(term) }
                                        .padding(2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (state.searchQuery.isBlank()) {
            item(key = "moroccan_rap_suggestions") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    DiscoverSectionHeader(
                        title = "Moroccan Rap Artists",
                        subtitle = "Tap to search live catalogs"
                    )
                    DiscoverMoroccanSuggestionChips(onSelectArtist = onRecentSearchClick)
                }
            }
        }

        // Always surface search error even if stale previous results are displayed.
        if (state.searchError != null && results != null) {
            item(key = "search_error_banner") {
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = state.searchError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onRetry)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        when {
            state.isSearching && results == null -> {
                items(6, key = { "search_skel_$it" }) {
                    DiscoverTrackSkeletonRow()
                }
            }
            state.searchError != null && results == null -> {
                item(key = "search_error") {
                    DiscoverStateMessageCard(
                        icon = Icons.Rounded.Search,
                        title = "Search unavailable",
                        message = state.searchError,
                        actionLabel = "Retry",
                        onAction = onRetry
                    )
                }
            }
            results != null && results.isEmpty && !state.isSearching -> {
                item(key = "search_empty") {
                    DiscoverStateMessageCard(
                        icon = Icons.Rounded.MusicNote,
                        title = "No matching music found",
                        message = if (state.searchQuery.isNotBlank()) {
                            "No results matched \"${state.searchQuery}\" on ${state.providerInfo.displayName}. Try a shorter name or another genre."
                        } else {
                            "Type an artist, song, album, or genre to explore the online catalog."
                        }
                    )
                }
            }
            results != null -> {
                // 1. Top Result
                if (state.searchScope == DiscoverSearchScope.ALL && results.topResult != null) {
                    item(key = "top_result_header") {
                        DiscoverSectionHeader(title = "Top Result")
                    }
                    item(key = "top_result_card") {
                        DiscoverTopResultCard(
                            topResult = results.topResult,
                            onOpenArtist = onOpenArtist,
                            onPlayTrack = { track -> onPlayTrack(track, results.songs.ifEmpty { listOf(track) }) },
                            onOpenAlbum = onOpenAlbum,
                            onOpenPlaylist = onOpenPlaylist
                        )
                    }
                }

                // 2. Artists Section
                val showArtists = (state.searchScope == DiscoverSearchScope.ALL || state.searchScope == DiscoverSearchScope.ARTISTS) &&
                    results.artists.isNotEmpty()
                if (showArtists) {
                    item(key = "artists_header") {
                        DiscoverSectionHeader(title = "Artists", subtitle = "${results.artists.size} matching")
                    }
                    item(key = "artists_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(results.artists, key = { "${it.providerId}:${it.externalId}" }) { artist ->
                                DiscoverArtistCard(artist = artist, onClick = { onOpenArtist(artist) })
                            }
                        }
                    }
                }

                // 3. Songs Section
                val showSongs = (state.searchScope == DiscoverSearchScope.ALL || state.searchScope == DiscoverSearchScope.SONGS) &&
                    results.songs.isNotEmpty()
                if (showSongs) {
                    item(key = "songs_header") {
                        DiscoverSectionHeader(title = "Songs", subtitle = "${results.songs.size} loaded")
                    }
                    items(
                        items = results.songs,
                        key = { "search_song_${it.providerId}_${it.externalId}" }
                    ) { track ->
                        DiscoverTrackRow(
                            track = track,
                            isFavorite = track.stableSongId in favoriteIds,
                            downloadItem = downloadsById[track.stableSongId],
                            onPlay = { onPlayTrack(track, results.songs) },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onOpenArtist = { onOpenArtistByName(track.artist) },
                            onOpenAlbum = { onOpenAlbumFromTrack(track) },
                            onDownload = { onDownload(track) },
                            onCancelDownload = { onCancelDownload(track.stableSongId) },
                            onRetryDownload = { downloadsById[track.stableSongId]?.let(onRetryDownload) },
                            onDeleteDownload = { onDeleteDownload(track.stableSongId) },
                            onAddToLibrary = onAddToLibrary?.let { cb -> { cb(track) } },
                            onDeleteTrack = onDeleteTrack?.let { cb -> { cb(track) } }
                        )
                    }
                    if (results.songsHasMore) {
                        item(key = "load_more_songs") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (state.isLoadingMoreSearch) {
                                    CircularProgressIndicator(modifier = Modifier.size(26.dp), color = accent, strokeWidth = 2.4.dp)
                                } else {
                                    LiquidGlassButton(
                                        onClick = onLoadMoreSongs,
                                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 9.dp)
                                    ) {
                                        Text(
                                            text = "Load More Songs",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Albums Section
                val showAlbums = (state.searchScope == DiscoverSearchScope.ALL || state.searchScope == DiscoverSearchScope.ALBUMS) &&
                    results.albums.isNotEmpty()
                if (showAlbums) {
                    item(key = "albums_header") {
                        DiscoverSectionHeader(title = "Albums & EPs")
                    }
                    item(key = "albums_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(results.albums, key = { "${it.providerId}:${it.externalId}" }) { album ->
                                DiscoverAlbumCard(album = album, onClick = { onOpenAlbum(album) })
                            }
                        }
                    }
                }

                // 5. Playlists Section
                val showPlaylists = (state.searchScope == DiscoverSearchScope.ALL || state.searchScope == DiscoverSearchScope.PLAYLISTS) &&
                    results.playlists.isNotEmpty()
                if (showPlaylists) {
                    item(key = "playlists_header") {
                        DiscoverSectionHeader(title = "Playlists")
                    }
                    item(key = "playlists_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(results.playlists, key = { "${it.providerId}:${it.externalId}" }) { pl ->
                                DiscoverPlaylistCard(playlist = pl, onClick = { onOpenPlaylist(pl) })
                            }
                        }
                    }
                }

                // 6. Featured & Collaborations
                if (state.searchScope == DiscoverSearchScope.ALL && results.collaborations.isNotEmpty()) {
                    item(key = "collabs_header") {
                        DiscoverSectionHeader(title = "Collaborations & Features")
                    }
                    items(
                        items = results.collaborations.take(8),
                        key = { "collab_${it.providerId}_${it.externalId}" }
                    ) { track ->
                        DiscoverTrackRow(
                            track = track,
                            isFavorite = track.stableSongId in favoriteIds,
                            downloadItem = downloadsById[track.stableSongId],
                            onPlay = { onPlayTrack(track, results.collaborations) },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onOpenArtist = { onOpenArtistByName(track.artist) },
                            onDownload = { onDownload(track) },
                            onCancelDownload = { onCancelDownload(track.stableSongId) },
                            onRetryDownload = { downloadsById[track.stableSongId]?.let(onRetryDownload) },
                            onDeleteDownload = { onDeleteDownload(track.stableSongId) },
                            onAddToLibrary = onAddToLibrary?.let { cb -> { cb(track) } },
                            onDeleteTrack = onDeleteTrack?.let { cb -> { cb(track) } }
                        )
                    }
                }

                // 7. Related Artists
                if (state.searchScope == DiscoverSearchScope.ALL && results.relatedArtists.isNotEmpty()) {
                    item(key = "related_artists_header") {
                        DiscoverSectionHeader(title = "Related Artists")
                    }
                    item(key = "related_artists_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(results.relatedArtists, key = { "rel_${it.providerId}:${it.externalId}" }) { artist ->
                                DiscoverArtistCard(artist = artist, onClick = { onOpenArtist(artist) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverTopResultCard(
    topResult: DiscoverTopResult,
    onOpenArtist: (DiscoverArtist) -> Unit,
    onPlayTrack: (DiscoverTrack) -> Unit,
    onOpenAlbum: (DiscoverAlbum) -> Unit,
    onOpenPlaylist: (DiscoverPlaylist) -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    val title: String
    val subtitle: String
    val badge: String
    val artworkUrl: String?
    val isCircle: Boolean
    val isVerified: Boolean
    val fallbackIcon = when (topResult) {
        is DiscoverTopResult.ArtistResult -> {
            title = topResult.artist.name
            subtitle = buildString {
                if (topResult.artist.trackCount > 0) append("${topResult.artist.trackCount} tracks")
                if (topResult.artist.followerCount > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("${FormatUtils.formatCompactCount(topResult.artist.followerCount)} followers")
                }
                if (isEmpty()) append(topResult.artist.handle ?: "Artist profile")
            }
            badge = "ARTIST"
            artworkUrl = topResult.artist.artworkUrl
            isCircle = true
            isVerified = topResult.artist.isVerified
            Icons.Rounded.Person
        }
        is DiscoverTopResult.TrackResult -> {
            title = topResult.track.title
            subtitle = "${topResult.track.artist} • ${FormatUtils.formatDuration(topResult.track.durationMs)}"
            badge = "SONG"
            artworkUrl = topResult.track.artworkUrl
            isCircle = false
            isVerified = false
            Icons.Rounded.MusicNote
        }
        is DiscoverTopResult.AlbumResult -> {
            title = topResult.album.title
            subtitle = topResult.album.artist
            badge = "ALBUM"
            artworkUrl = topResult.album.artworkUrl
            isCircle = false
            isVerified = false
            Icons.Rounded.Album
        }
        is DiscoverTopResult.PlaylistResult -> {
            title = topResult.playlist.title
            subtitle = topResult.playlist.ownerName
            badge = "PLAYLIST"
            artworkUrl = topResult.playlist.artworkUrl
            isCircle = false
            isVerified = false
            Icons.Rounded.QueueMusic
        }
    }

    val onClick: () -> Unit = {
        when (topResult) {
            is DiscoverTopResult.ArtistResult -> onOpenArtist(topResult.artist)
            is DiscoverTopResult.TrackResult -> onPlayTrack(topResult.track)
            is DiscoverTopResult.AlbumResult -> onOpenAlbum(topResult.album)
            is DiscoverTopResult.PlaylistResult -> onOpenPlaylist(topResult.playlist)
        }
    }

    LiquidGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(22.dp),
        contentPadding = PaddingValues(16.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DiscoverArtwork(
                url = artworkUrl,
                contentDescription = title,
                modifier = Modifier.size(72.dp),
                shape = if (isCircle) CircleShape else RoundedCornerShape(16.dp),
                fallbackIcon = fallbackIcon
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    ),
                    color = accent
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isVerified) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.Verified,
                            contentDescription = "Verified",
                            tint = accent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Open",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
fun DiscoverArtistProfileOverlay(
    profile: DiscoverArtistProfile,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    errorMessage: String?,
    downloadsById: Map<Long, DiscoverDownloadItem>,
    favoriteIds: Set<Long>,
    isFollowed: Boolean = false,
    onToggleFollow: () -> Unit = {},
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onPlayAll: (List<DiscoverTrack>) -> Unit,
    onShuffleAll: (List<DiscoverTrack>) -> Unit,
    onPlayTrack: (DiscoverTrack, List<DiscoverTrack>) -> Unit,
    onPlayNext: (DiscoverTrack) -> Unit,
    onAddToQueue: (DiscoverTrack) -> Unit,
    onToggleFavorite: (DiscoverTrack) -> Unit,
    onAddToPlaylist: (DiscoverTrack) -> Unit,
    onOpenAlbum: (DiscoverAlbum) -> Unit,
    onOpenRelatedArtist: (DiscoverArtist) -> Unit,
    onLoadMoreTracks: () -> Unit,
    onDownload: (DiscoverTrack) -> Unit,
    onCancelDownload: (Long) -> Unit,
    onRetryDownload: (DiscoverDownloadItem) -> Unit,
    onDeleteDownload: (Long) -> Unit,
    onAddToLibrary: ((DiscoverTrack) -> Unit)? = null,
    onDeleteTrack: ((DiscoverTrack) -> Unit)? = null
) {
    val context = LocalContext.current
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary
    val artist = profile.artist
    val safeSourceUrl = artist.sourceUrl?.trim()?.takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.background.copy(alpha = 0.96f),
                        MaterialTheme.colorScheme.background
                    )
                )
            )
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomContentPadding + 32.dp)
        ) {
            item(key = "artist_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiquidGlassIconButton(
                            icon = Icons.Rounded.ArrowBack,
                            contentDescription = "Back",
                            onClick = onBack,
                            size = 40.dp
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Artist Profile",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                        if (safeSourceUrl != null) {
                            LiquidGlassIconButton(
                                icon = Icons.Rounded.OpenInNew,
                                contentDescription = "Open artist source page",
                                onClick = { openSafeExternalUrl(context, safeSourceUrl) },
                                size = 38.dp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DiscoverArtwork(
                            url = artist.artworkUrl,
                            contentDescription = artist.name,
                            modifier = Modifier.size(96.dp),
                            shape = CircleShape,
                            fallbackIcon = Icons.Rounded.Person
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = artist.name,
                                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (artist.isVerified) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.Verified,
                                        contentDescription = "Verified",
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            artist.handle?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            DiscoverSourceBadge(providerId = artist.providerId)
                            artist.location?.let { loc ->
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.LocationOn,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = loc,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = buildString {
                                    if (artist.followerCount > 0) append("${FormatUtils.formatCompactCount(artist.followerCount)} followers")
                                    if (artist.trackCount > 0) {
                                        if (isNotEmpty()) append(" • ")
                                        append("${artist.trackCount} tracks")
                                    }
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    artist.bio?.takeIf { it.isNotBlank() }?.let { bio ->
                        Spacer(modifier = Modifier.height(12.dp))
                        LiquidGlassSurface(
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = bio,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LiquidGlassButton(
                            onClick = { onPlayAll(profile.allTracks) },
                            enabled = profile.allTracks.isNotEmpty(),
                            highlighted = true,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Play", color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                        LiquidGlassButton(
                            onClick = { onShuffleAll(profile.allTracks) },
                            enabled = profile.allTracks.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Rounded.Shuffle,
                                    contentDescription = null,
                                    tint = if (novaColors.isLight) Color.Black else Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    "Shuffle",
                                    color = MaterialTheme.colorScheme.onBackground,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                        LiquidGlassButton(
                            onClick = onToggleFollow,
                            highlighted = isFollowed,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isFollowed) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                Text(
                                    text = if (isFollowed) "Following" else "Follow",
                                    color = if (isFollowed) Color.White else MaterialTheme.colorScheme.onBackground,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            if (isLoading && profile.allTracks.isEmpty()) {
                item(key = "artist_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = accent)
                    }
                }
            } else if (errorMessage != null && profile.allTracks.isEmpty()) {
                item(key = "artist_error") {
                    DiscoverStateMessageCard(
                        icon = Icons.Rounded.Person,
                        title = "Unable to load artist",
                        message = errorMessage
                    )
                }
            } else {
                if (profile.popularTracks.isNotEmpty()) {
                    item(key = "popular_header") {
                        Spacer(modifier = Modifier.height(6.dp))
                        DiscoverSectionHeader(title = "Popular Tracks")
                    }
                    items(
                        items = profile.popularTracks,
                        key = { "pop_${it.providerId}_${it.externalId}" }
                    ) { track ->
                        DiscoverTrackRow(
                            track = track,
                            isFavorite = track.stableSongId in favoriteIds,
                            downloadItem = downloadsById[track.stableSongId],
                            onPlay = { onPlayTrack(track, profile.popularTracks) },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onOpenArtist = {},
                            onDownload = { onDownload(track) },
                            onCancelDownload = { onCancelDownload(track.stableSongId) },
                            onRetryDownload = { downloadsById[track.stableSongId]?.let(onRetryDownload) },
                            onDeleteDownload = { onDeleteDownload(track.stableSongId) },
                            onAddToLibrary = onAddToLibrary?.let { cb -> { cb(track) } },
                            onDeleteTrack = onDeleteTrack?.let { cb -> { cb(track) } }
                        )
                    }
                }

                if (profile.albumsAndEps.isNotEmpty()) {
                    item(key = "artist_albums_header") {
                        Spacer(modifier = Modifier.height(10.dp))
                        DiscoverSectionHeader(title = "Albums & EPs")
                    }
                    item(key = "artist_albums_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(profile.albumsAndEps, key = { "art_alb_${it.externalId}" }) { album ->
                                DiscoverAlbumCard(album = album, onClick = { onOpenAlbum(album) })
                            }
                        }
                    }
                }

                if (profile.singles.isNotEmpty()) {
                    item(key = "artist_singles_header") {
                        Spacer(modifier = Modifier.height(10.dp))
                        DiscoverSectionHeader(title = "Singles & Releases")
                    }
                    items(
                        items = profile.singles,
                        key = { "sin_${it.providerId}_${it.externalId}" }
                    ) { track ->
                        DiscoverTrackRow(
                            track = track,
                            isFavorite = track.stableSongId in favoriteIds,
                            downloadItem = downloadsById[track.stableSongId],
                            onPlay = { onPlayTrack(track, profile.singles) },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onOpenArtist = {},
                            onDownload = { onDownload(track) },
                            onCancelDownload = { onCancelDownload(track.stableSongId) },
                            onRetryDownload = { downloadsById[track.stableSongId]?.let(onRetryDownload) },
                            onDeleteDownload = { onDeleteDownload(track.stableSongId) },
                            onAddToLibrary = onAddToLibrary?.let { cb -> { cb(track) } },
                            onDeleteTrack = onDeleteTrack?.let { cb -> { cb(track) } }
                        )
                    }
                }

                if (profile.collaborations.isNotEmpty()) {
                    item(key = "artist_collabs_header") {
                        Spacer(modifier = Modifier.height(10.dp))
                        DiscoverSectionHeader(title = "Featured & Collaborations")
                    }
                    items(
                        items = profile.collaborations,
                        key = { "art_col_${it.providerId}_${it.externalId}" }
                    ) { track ->
                        DiscoverTrackRow(
                            track = track,
                            isFavorite = track.stableSongId in favoriteIds,
                            downloadItem = downloadsById[track.stableSongId],
                            onPlay = { onPlayTrack(track, profile.collaborations) },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onOpenArtist = {},
                            onDownload = { onDownload(track) },
                            onCancelDownload = { onCancelDownload(track.stableSongId) },
                            onRetryDownload = { downloadsById[track.stableSongId]?.let(onRetryDownload) },
                            onDeleteDownload = { onDeleteDownload(track.stableSongId) },
                            onAddToLibrary = onAddToLibrary?.let { cb -> { cb(track) } },
                            onDeleteTrack = onDeleteTrack?.let { cb -> { cb(track) } }
                        )
                    }
                }

                if (profile.hasMoreTracks) {
                    item(key = "artist_load_more") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isLoadingMore) {
                                CircularProgressIndicator(modifier = Modifier.size(26.dp), color = accent, strokeWidth = 2.4.dp)
                            } else {
                                LiquidGlassButton(onClick = onLoadMoreTracks) {
                                    Text(
                                        text = "Load More Releases",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                            }
                        }
                    }
                }

                if (profile.relatedArtists.isNotEmpty()) {
                    item(key = "artist_related_header") {
                        Spacer(modifier = Modifier.height(10.dp))
                        DiscoverSectionHeader(title = "Related Artists")
                    }
                    item(key = "artist_related_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(profile.relatedArtists, key = { "art_rel_${it.externalId}" }) { rel ->
                                DiscoverArtistCard(artist = rel, onClick = { onOpenRelatedArtist(rel) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DiscoverCollectionOverlay(
    detail: DiscoverCollectionDetail,
    downloadsById: Map<Long, DiscoverDownloadItem>,
    favoriteIds: Set<Long>,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onPlayAll: (List<DiscoverTrack>) -> Unit,
    onShuffleAll: (List<DiscoverTrack>) -> Unit,
    onPlayTrack: (DiscoverTrack, List<DiscoverTrack>) -> Unit,
    onPlayNext: (DiscoverTrack) -> Unit,
    onAddToQueue: (DiscoverTrack) -> Unit,
    onToggleFavorite: (DiscoverTrack) -> Unit,
    onAddToPlaylist: (DiscoverTrack) -> Unit,
    onOpenArtistByName: (String) -> Unit,
    onDownload: (DiscoverTrack) -> Unit,
    onCancelDownload: (Long) -> Unit,
    onRetryDownload: (DiscoverDownloadItem) -> Unit,
    onDeleteDownload: (Long) -> Unit,
    onAddToLibrary: ((DiscoverTrack) -> Unit)? = null,
    onDeleteTrack: ((DiscoverTrack) -> Unit)? = null
) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomContentPadding + 32.dp)
        ) {
            item(key = "col_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiquidGlassIconButton(
                            icon = Icons.Rounded.ArrowBack,
                            contentDescription = "Back",
                            onClick = onBack,
                            size = 40.dp
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = if (detail.isPlaylist) "Playlist" else "Album",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DiscoverArtwork(
                            url = detail.artworkUrl,
                            contentDescription = detail.title,
                            modifier = Modifier.size(96.dp),
                            shape = RoundedCornerShape(18.dp),
                            fallbackIcon = if (detail.isPlaylist) Icons.Rounded.QueueMusic else Icons.Rounded.Album
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = detail.title,
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = detail.subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${detail.tracks.size} tracks",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LiquidGlassButton(
                            onClick = { onPlayAll(detail.tracks) },
                            enabled = detail.tracks.isNotEmpty(),
                            highlighted = true,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Play All", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        LiquidGlassButton(
                            onClick = { onShuffleAll(detail.tracks) },
                            enabled = detail.tracks.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Shuffle", color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            when {
                detail.isLoading -> item(key = "col_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator(color = accent) }
                }
                detail.errorMessage != null && detail.tracks.isEmpty() -> item(key = "col_error") {
                    DiscoverStateMessageCard(
                        icon = Icons.Rounded.MusicNote,
                        title = "Unable to load tracks",
                        message = detail.errorMessage
                    )
                }
                else -> items(
                    items = detail.tracks,
                    key = { "col_trk_${it.providerId}_${it.externalId}" }
                ) { track ->
                    DiscoverTrackRow(
                        track = track,
                        isFavorite = track.stableSongId in favoriteIds,
                        downloadItem = downloadsById[track.stableSongId],
                        onPlay = { onPlayTrack(track, detail.tracks) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onOpenArtist = { onOpenArtistByName(track.artist) },
                        onDownload = { onDownload(track) },
                        onCancelDownload = { onCancelDownload(track.stableSongId) },
                        onRetryDownload = { downloadsById[track.stableSongId]?.let(onRetryDownload) },
                        onDeleteDownload = { onDeleteDownload(track.stableSongId) },
                        onAddToLibrary = onAddToLibrary?.let { cb -> { cb(track) } },
                        onDeleteTrack = onDeleteTrack?.let { cb -> { cb(track) } }
                    )
                }
            }
        }
    }
}

/**
 * Transparent Sources / Providers Manager overlay letting users inspect honest credential/approval
 * states and independently enable or disable each music source without crashing Discover.
 */
@Composable
fun DiscoverProvidersOverlay(
    statuses: List<DiscoverProviderStatus>,
    bottomContentPadding: Dp,
    onToggleProvider: (String, Boolean) -> Unit,
    onBack: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 12.dp, bottom = bottomContentPadding + 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "prov_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiquidGlassIconButton(
                            icon = Icons.Rounded.ArrowBack,
                            contentDescription = "Back",
                            onClick = onBack,
                            size = 40.dp
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Music Sources",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Enable or disable legal discovery providers independently",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            items(statuses, key = { "prov_${it.id}" }) { status ->
                val badgeText: String
                val badgeColor: Color
                when (status.availability) {
                    DiscoverProviderAvailability.READY -> {
                        badgeText = "READY"
                        badgeColor = Color(0xFF4ADE80)
                    }
                    DiscoverProviderAvailability.METADATA_ONLY -> {
                        badgeText = "METADATA ONLY"
                        badgeColor = Color(0xFF38BDF8)
                    }
                    DiscoverProviderAvailability.APPROVAL_REQUIRED -> {
                        badgeText = "APPROVAL REQUIRED"
                        badgeColor = Color(0xFFFBBF24)
                    }
                    DiscoverProviderAvailability.NEEDS_CREDENTIALS -> {
                        badgeText = "NEEDS CREDENTIALS"
                        badgeColor = Color(0xFFF59E0B)
                    }
                    DiscoverProviderAvailability.DISABLED -> {
                        badgeText = "DISABLED"
                        badgeColor = MaterialTheme.colorScheme.onSurfaceVariant
                    }
                }

                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = status.displayName,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(badgeColor.copy(alpha = 0.14f))
                                            .border(0.6.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                letterSpacing = 0.5.sp
                                            ),
                                            color = badgeColor
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = status.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = status.isEnabled,
                                onCheckedChange = { enabled -> onToggleProvider(status.id, enabled) },
                                colors = SwitchDefaults.colors(checkedTrackColor = accent)
                            )
                        }

                        if (!status.isConfigured && !status.setupInstructions.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = status.setupInstructions,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFBBF24)
                            )
                        }
                        if (!status.lastError.isNullOrBlank() && status.isEnabled) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Last issue: ${status.lastError}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

