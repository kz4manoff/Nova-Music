package com.novamusic.player.ui.discover

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.LibraryAddCheck
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.novamusic.player.data.discover.DiscoverAlbum
import com.novamusic.player.data.discover.DiscoverArtist
import com.novamusic.player.data.discover.DiscoverCategory
import com.novamusic.player.data.discover.DiscoverDownloadItem
import com.novamusic.player.data.discover.DiscoverDownloadStatus
import com.novamusic.player.data.discover.DiscoverJsonHelper
import com.novamusic.player.data.discover.DiscoverPlaylist
import com.novamusic.player.data.discover.DiscoverTrack
import com.novamusic.player.data.discover.DiscoverUrlValidator
import com.novamusic.player.data.discover.MoroccanRapSuggestions
import com.novamusic.player.ui.components.DeleteTrackConfirmDialog
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassCard
import com.novamusic.player.ui.components.LiquidGlassSheet
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LocalHapticEnabled
import com.novamusic.player.ui.components.NovaSheetActionRow
import com.novamusic.player.ui.components.NovaSheetDivider
import com.novamusic.player.ui.components.NovaSheetGroupCard
import com.novamusic.player.ui.components.NovaSheetSectionLabel
import com.novamusic.player.ui.components.SimpleTrackInfoDialog
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.utils.FormatUtils
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

fun openSafeExternalUrl(context: android.content.Context, rawUrl: String?) {
    val safe = rawUrl?.trim().takeIf { DiscoverUrlValidator.isSafeHttpsUrl(it) } ?: run {
        Toast.makeText(context, "Source link unavailable", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, "No app found to open link", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun DiscoverSourceBadge(
    providerId: String,
    modifier: Modifier = Modifier
) {
    val normalized = providerId.lowercase().trim()
    val tint = when (normalized) {
        "youtube" -> Color(0xFFFF3B5C)
        "audius" -> Color(0xFFB388FF)
        "jamendo" -> Color(0xFF4ADE80)
        "soundcloud" -> Color(0xFFFF7A33)
        "audiomack" -> Color(0xFFFFB020)
        "spotify" -> Color(0xFF1DB954)
        else -> MaterialTheme.colorScheme.primary
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tint.copy(alpha = 0.14f))
            .border(0.6.dp, tint.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = DiscoverJsonHelper.providerDisplayLabel(normalized),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            ),
            color = tint,
            maxLines = 1
        )
    }
}

@Composable
fun DiscoverBrowseCategoryGrid(
    selectedCategory: DiscoverCategory,
    onSelectCategory: (DiscoverCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    val novaColors = LocalNovaColors.current
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(DiscoverCategory.browseShelfCategories, key = { "browse_${it.name}" }) { category ->
            val selected = category == selectedCategory
            val cardTint = when (category) {
                DiscoverCategory.MOROCCAN_RAP -> Color(0xFFE11D48)
                DiscoverCategory.HIP_HOP -> Color(0xFF7C3AED)
                DiscoverCategory.RAP -> Color(0xFFEA580C)
                DiscoverCategory.TRENDING -> Color(0xFF0284C7)
                DiscoverCategory.NEW_RELEASES -> Color(0xFF059669)
                DiscoverCategory.UNDERGROUND -> Color(0xFF64748B)
                else -> Color(0xFF2563EB)
            }
            val icon = when (category) {
                DiscoverCategory.MOROCCAN_RAP -> Icons.Rounded.GraphicEq
                DiscoverCategory.HIP_HOP -> Icons.Rounded.Headphones
                DiscoverCategory.RAP -> Icons.Rounded.MusicNote
                DiscoverCategory.TRENDING -> Icons.Rounded.TrendingUp
                DiscoverCategory.NEW_RELEASES -> Icons.Rounded.NewReleases
                DiscoverCategory.UNDERGROUND -> Icons.Rounded.Album
                else -> Icons.Rounded.Public
            }
            Box(
                modifier = Modifier
                    .width(136.dp)
                    .height(74.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.linearGradient(
                            colors = if (selected) {
                                listOf(accent.copy(alpha = 0.92f), cardTint.copy(alpha = 0.85f))
                            } else {
                                listOf(
                                    cardTint.copy(alpha = if (novaColors.isLight) 0.18f else 0.28f),
                                    if (novaColors.isLight) Color.White.copy(alpha = 0.78f) else Color(0xFF14151A)
                                )
                            }
                        )
                    )
                    .border(
                        width = if (selected) 1.dp else 0.75.dp,
                        color = if (selected) Color.White.copy(alpha = 0.55f) else cardTint.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(18.dp)
                    )
                    .clickable { onSelectCategory(category) }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) Color.White.copy(alpha = 0.95f) else cardTint,
                    modifier = Modifier
                        .size(20.dp)
                        .align(Alignment.TopEnd)
                )
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    ),
                    color = if (selected) Color.White else MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart)
                )
            }
        }
    }
}

@Composable
fun DiscoverMoroccanSuggestionChips(
    onSelectArtist: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(MoroccanRapSuggestions.artistNames, key = { "sug_$it" }) { artistName ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        if (novaColors.isLight) Color.White.copy(alpha = 0.78f)
                        else Color.White.copy(alpha = 0.07f)
                    )
                    .border(0.75.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
                    .clickable { onSelectArtist(artistName) }
                    .padding(horizontal = 13.dp, vertical = 7.dp)
            ) {
                Text(
                    text = artistName,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun DiscoverTrackSkeletonRow(modifier: Modifier = Modifier) {
    val blockColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.08f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(blockColor)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.68f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(blockColor)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.42f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(blockColor.copy(alpha = 0.05f))
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(blockColor.copy(alpha = 0.06f))
        )
    }
}

@Composable
fun DiscoverCardSkeletonRow(modifier: Modifier = Modifier) {
    val blockColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.08f)
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(3) {
            Box(
                modifier = Modifier
                    .width(260.dp)
                    .height(152.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(blockColor)
            )
        }
    }
}

@Composable
fun DiscoverArtwork(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(14.dp),
    fallbackIcon: ImageVector = Icons.Rounded.MusicNote
) {
    val novaColors = LocalNovaColors.current
    val fallbackBg = if (novaColors.isLight) Color(0xFFEAECEF) else Color(0xFF1A1B20)
    val iconTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    val context = LocalContext.current

    Box(
        modifier = modifier
            .clip(shape)
            .background(fallbackBg),
        contentAlignment = Alignment.Center
    ) {
        if (!url.isNullOrBlank()) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(url)
                    .crossfade(true)
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = {
                    Icon(
                        imageVector = fallbackIcon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp)
                    )
                },
                error = {
                    Icon(
                        imageVector = fallbackIcon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp)
                    )
                }
            )
        } else {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
fun DiscoverSectionHeader(
    title: String,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
fun DiscoverCategoryChips(
    selectedCategory: DiscoverCategory,
    onSelectCategory: (DiscoverCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(DiscoverCategory.entries, key = { it.name }) { category ->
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
fun DiscoverHeroBanner(
    track: DiscoverTrack,
    downloadItem: DiscoverDownloadItem?,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onOpenArtist: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    LiquidGlassCard(
        modifier = Modifier
            .width(304.dp)
            .height(178.dp),
        shape = RoundedCornerShape(24.dp),
        onClick = onPlay
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            DiscoverArtwork(
                url = track.artworkUrl,
                contentDescription = track.title,
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(24.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.14f),
                                Color.Black.copy(alpha = 0.56f),
                                Color.Black.copy(alpha = 0.88f)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = buildString {
                            append("FEATURED")
                            track.licenseLabel?.let { append(" • $it") }
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.9.sp
                        ),
                        color = Color.White.copy(alpha = 0.92f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                    if (downloadItem?.isAvailableOffline == true) {
                        Icon(
                            imageVector = Icons.Rounded.CloudDone,
                            contentDescription = "Available offline",
                            tint = Color(0xFF4ADE80),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Column {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(onClick = onOpenArtist)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(accent)
                                .clickable(onClick = onPlay)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Play",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Play",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                        }
                        if (track.canDownload && downloadItem?.isAvailableOffline != true) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Color.White.copy(alpha = 0.22f))
                                    .clickable(onClick = onDownload)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "Download",
                                    tint = Color.White,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Save",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DiscoverTrackRow(
    track: DiscoverTrack,
    isFavorite: Boolean,
    downloadItem: DiscoverDownloadItem?,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenArtist: () -> Unit,
    onOpenAlbum: (() -> Unit)? = null,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onRetryDownload: () -> Unit,
    onDeleteDownload: () -> Unit,
    onAddToLibrary: (() -> Unit)? = null,
    onDeleteTrack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val hapticEnabled = LocalHapticEnabled.current
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val isOffline = downloadItem?.isAvailableOffline == true
    val isDownloading = downloadItem?.status == DiscoverDownloadStatus.DOWNLOADING
    val isFailed = downloadItem?.status == DiscoverDownloadStatus.FAILED
    val originalSourceUrl = remember(track.sourceUrl, track.licenseUrl) { track.resolveOriginalSourceUrl() }
    val isMetadataOnly = !track.canStream && !isOffline

    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (isMetadataOnly && originalSourceUrl != null) {
                        openSafeExternalUrl(context, originalSourceUrl)
                    } else {
                        onPlay()
                    }
                },
                onLongClick = {
                    if (hapticEnabled) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    showOptionsSheet = true
                }
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DiscoverArtwork(
            url = track.artworkUrl,
            contentDescription = track.title,
            modifier = Modifier.size(52.dp),
            shape = RoundedCornerShape(12.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                DiscoverSourceBadge(providerId = track.providerId)
                if (isOffline) {
                    Icon(
                        imageVector = Icons.Rounded.CloudDone,
                        contentDescription = "Offline",
                        tint = Color(0xFF4ADE80),
                        modifier = Modifier.size(12.dp)
                    )
                } else if (track.canStream) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = "Online stream",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(11.dp)
                    )
                }
                Text(
                    text = buildString {
                        append(track.artist)
                        if (track.durationMs > 0L) {
                            append(" • ")
                            append(FormatUtils.formatDuration(track.durationMs))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
        }

        when {
            isDownloading -> {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clickable(onClick = onCancelDownload),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        progress = { (downloadItem?.progress ?: 0f).coerceIn(0.05f, 1f) },
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.2.dp,
                        color = accent
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel download",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
            isOffline -> {
                IconButton(onClick = onPlay, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play offline",
                        tint = Color(0xFF4ADE80),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            isFailed && track.canDownload -> {
                IconButton(onClick = onRetryDownload, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Retry download",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            track.canDownload -> {
                IconButton(onClick = onDownload, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "Download track",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            isMetadataOnly -> {
                IconButton(
                    onClick = { openSafeExternalUrl(context, originalSourceUrl) },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInNew,
                        contentDescription = "Open original source",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
            else -> {
                IconButton(onClick = onPlay, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Stream track",
                        tint = accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }

    if (showOptionsSheet) {
        DiscoverTrackOptionsBottomSheet(
            track = track,
            isFavorite = isFavorite,
            isOffline = isOffline,
            isMetadataOnly = isMetadataOnly,
            originalSourceUrl = originalSourceUrl,
            onDismiss = { showOptionsSheet = false },
            onPlay = onPlay,
            onPlayNext = onPlayNext,
            onAddToQueue = onAddToQueue,
            onAddToLibrary = {
                if (isFavorite) onToggleFavorite()
                else (onAddToLibrary ?: onToggleFavorite)()
            },
            onAddToPlaylist = onAddToPlaylist,
            onOpenArtist = onOpenArtist,
            onOpenAlbum = if (onOpenAlbum != null && (track.albumId.isNotBlank() || !track.album.equals("Single", ignoreCase = true))) onOpenAlbum else null,
            onOpenOriginalSource = originalSourceUrl?.let { url -> { openSafeExternalUrl(context, url) } },
            onDownload = if (track.canDownload && !isOffline) onDownload else null,
            onViewInfo = { showInfoDialog = true },
            onShare = {
                runCatching {
                    val shareText = buildString {
                        append("${track.title} — ${track.artist}")
                        if (originalSourceUrl != null) append("\n$originalSourceUrl")
                    }
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, track.title)
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share Track"))
                }
            },
            onDeleteTrack = { showDeleteConfirm = true }
        )
    }

    if (showInfoDialog) {
        val providerLabel = DiscoverJsonHelper.providerDisplayLabel(track.providerId)
        SimpleTrackInfoDialog(
            title = "Track Information",
            rows = buildList {
                add("Title" to track.title)
                add("Artist" to track.artist)
                if (track.album.isNotBlank()) add("Album" to track.album)
                add("Provider" to providerLabel)
                if (track.genre.isNotBlank()) add("Genre" to track.genre)
                if (track.durationMs > 0L) add("Duration" to FormatUtils.formatDuration(track.durationMs))
                if (!track.releaseDate.isNullOrBlank()) add("Release Date" to track.releaseDate)
                if (!track.licenseLabel.isNullOrBlank()) add("License" to track.licenseLabel)
                add("Offline Status" to if (isOffline) "Saved Offline" else if (track.canDownload) "Download Available" else "Online Only")
                if (originalSourceUrl != null) add("Source URL" to originalSourceUrl)
            },
            onDismiss = { showInfoDialog = false }
        )
    }

    if (showDeleteConfirm) {
        val providerLabel = DiscoverJsonHelper.providerDisplayLabel(track.providerId)
        val (dialogTitle, dialogMessage, confirmLabel) = if (isOffline) {
            Triple(
                "Remove Offline Copy?",
                "Delete the offline copy of \"${track.title}\" from this device and remove it from your NOVA MUSIC library, favorites, and playlists?",
                "Remove Offline Copy"
            )
        } else {
            Triple(
                "Remove from Library?",
                "Remove \"${track.title}\" from your NOVA MUSIC favorites, playlists, and listening history? This does not delete it from $providerLabel.",
                "Remove"
            )
        }
        DeleteTrackConfirmDialog(
            title = dialogTitle,
            message = dialogMessage,
            confirmLabel = confirmLabel,
            onConfirm = {
                if (onDeleteTrack != null) {
                    onDeleteTrack()
                } else if (isOffline) {
                    onDeleteDownload()
                } else if (isFavorite) {
                    onToggleFavorite()
                }
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverTrackOptionsBottomSheet(
    track: DiscoverTrack,
    isFavorite: Boolean,
    isOffline: Boolean,
    isMetadataOnly: Boolean,
    originalSourceUrl: String?,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToLibrary: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenArtist: () -> Unit,
    onOpenAlbum: (() -> Unit)?,
    onOpenOriginalSource: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onViewInfo: () -> Unit,
    onShare: () -> Unit,
    onDeleteTrack: () -> Unit
) {
    val providerLabel = DiscoverJsonHelper.providerDisplayLabel(track.providerId)
    LiquidGlassSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DiscoverArtwork(
                    url = track.artworkUrl,
                    contentDescription = track.title,
                    modifier = Modifier.size(56.dp),
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DiscoverSourceBadge(providerId = track.providerId)
                        Text(
                            text = track.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            NovaSheetSectionLabel("Queue & Library")
            NovaSheetGroupCard {
                if (!isMetadataOnly) {
                    NovaSheetActionRow(
                        icon = Icons.Rounded.PlayArrow,
                        title = "Play",
                        subtitle = if (isOffline) "Play offline copy" else "Stream from $providerLabel",
                        highlighted = true,
                        onClick = {
                            onDismiss()
                            onPlay()
                        }
                    )
                    NovaSheetDivider()
                    NovaSheetActionRow(
                        icon = Icons.Rounded.QueueMusic,
                        title = "Play Next",
                        subtitle = "Insert right after the current track",
                        onClick = {
                            onDismiss()
                            onPlayNext()
                        }
                    )
                    NovaSheetDivider()
                    NovaSheetActionRow(
                        icon = Icons.Rounded.PlaylistAdd,
                        title = "Add to Queue",
                        subtitle = "Append to the end of your queue",
                        onClick = {
                            onDismiss()
                            onAddToQueue()
                        }
                    )
                    NovaSheetDivider()
                }
                NovaSheetActionRow(
                    icon = if (isFavorite) Icons.Rounded.LibraryAddCheck else Icons.Rounded.LibraryAdd,
                    title = if (isFavorite) "In Library" else "Add to Library",
                    subtitle = if (isFavorite) "Tap to remove from favorites" else "Save track to your NOVA library",
                    trailingBadge = if (isFavorite) "Saved" else null,
                    highlighted = isFavorite,
                    onClick = {
                        onDismiss()
                        onAddToLibrary()
                    }
                )
                NovaSheetDivider()
                NovaSheetActionRow(
                    icon = Icons.Rounded.PlaylistAdd,
                    title = "Add to Playlist",
                    subtitle = "Save to one of your NOVA playlists",
                    onClick = {
                        onDismiss()
                        onAddToPlaylist()
                    }
                )
                if (onDownload != null) {
                    NovaSheetDivider()
                    NovaSheetActionRow(
                        icon = Icons.Rounded.Download,
                        title = "Download for Offline",
                        subtitle = "Permitted download from $providerLabel",
                        onClick = {
                            onDismiss()
                            onDownload()
                        }
                    )
                }
            }

            NovaSheetSectionLabel("Track & Info")
            NovaSheetGroupCard {
                NovaSheetActionRow(
                    icon = Icons.Rounded.Person,
                    title = "View Artist",
                    subtitle = track.artist,
                    onClick = {
                        onDismiss()
                        onOpenArtist()
                    }
                )
                if (onOpenAlbum != null) {
                    NovaSheetDivider()
                    NovaSheetActionRow(
                        icon = Icons.Rounded.Album,
                        title = "View Album",
                        subtitle = track.album,
                        onClick = {
                            onDismiss()
                            onOpenAlbum()
                        }
                    )
                }
                if (onOpenOriginalSource != null && originalSourceUrl != null) {
                    NovaSheetDivider()
                    NovaSheetActionRow(
                        icon = Icons.Rounded.OpenInNew,
                        title = "Open Original Source",
                        subtitle = "View on $providerLabel",
                        onClick = {
                            onDismiss()
                            onOpenOriginalSource()
                        }
                    )
                }
                NovaSheetDivider()
                NovaSheetActionRow(
                    icon = Icons.Rounded.Info,
                    title = "Track Information",
                    subtitle = "Provider, genre, license & source details",
                    onClick = {
                        onDismiss()
                        onViewInfo()
                    }
                )
                NovaSheetDivider()
                NovaSheetActionRow(
                    icon = Icons.Rounded.Share,
                    title = "Share Track",
                    subtitle = "Share track title and source link",
                    onClick = {
                        onDismiss()
                        onShare()
                    }
                )
            }

            NovaSheetSectionLabel("Manage")
            NovaSheetGroupCard {
                NovaSheetActionRow(
                    icon = Icons.Rounded.DeleteOutline,
                    title = if (isOffline) "Remove Offline Copy" else "Delete Track",
                    subtitle = if (isOffline) {
                        "Delete offline file and clean library references"
                    } else {
                        "Remove from NOVA library (not deleted from $providerLabel)"
                    },
                    destructive = true,
                    onClick = {
                        onDismiss()
                        onDeleteTrack()
                    }
                )
            }
        }
    }
}

@Composable
fun DiscoverAlbumCard(
    album: DiscoverAlbum,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(142.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(4.dp)
    ) {
        DiscoverArtwork(
            url = album.artworkUrl,
            contentDescription = album.title,
            modifier = Modifier.size(134.dp),
            shape = RoundedCornerShape(16.dp),
            fallbackIcon = Icons.Rounded.Album
        )
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = album.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = album.artist,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun DiscoverPlaylistCard(
    playlist: DiscoverPlaylist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(142.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(4.dp)
    ) {
        DiscoverArtwork(
            url = playlist.artworkUrl,
            contentDescription = playlist.title,
            modifier = Modifier.size(134.dp),
            shape = RoundedCornerShape(16.dp),
            fallbackIcon = Icons.Rounded.QueueMusic
        )
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = playlist.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = playlist.ownerName,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun DiscoverArtistCard(
    artist: DiscoverArtist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(104.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        DiscoverArtwork(
            url = artist.artworkUrl,
            contentDescription = artist.name,
            modifier = Modifier.size(88.dp),
            shape = CircleShape,
            fallbackIcon = Icons.Rounded.Person
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = artist.name,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (artist.isVerified) {
                Spacer(modifier = Modifier.width(3.dp))
                Icon(
                    imageVector = Icons.Rounded.Verified,
                    contentDescription = "Verified",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        if (artist.trackCount > 0) {
            Text(
                text = "${artist.trackCount} tracks",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
fun DiscoverStateMessageCard(
    icon: ImageVector,
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(22.dp),
        contentPadding = PaddingValues(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(34.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(14.dp))
                LiquidGlassButton(
                    onClick = onAction,
                    highlighted = true,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
fun DiscoverOfflineBanner(
    downloadedCount: Int,
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier
) {
    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        onClick = onOpenDownloads
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = if (downloadedCount > 0) {
                    "Offline mode • $downloadedCount saved tracks ready"
                } else {
                    "Connect to the internet to browse online music"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
