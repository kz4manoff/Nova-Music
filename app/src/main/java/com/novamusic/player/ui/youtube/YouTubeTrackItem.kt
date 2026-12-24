package com.novamusic.player.ui.youtube

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.LibraryAddCheck
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novamusic.player.data.youtube.YouTubeVideoItem
import com.novamusic.player.ui.components.DeleteTrackConfirmDialog
import com.novamusic.player.ui.components.LiquidGlassCard
import com.novamusic.player.ui.components.LiquidGlassSheet
import com.novamusic.player.ui.components.LocalHapticEnabled
import com.novamusic.player.ui.components.NovaSheetActionRow
import com.novamusic.player.ui.components.NovaSheetDivider
import com.novamusic.player.ui.components.NovaSheetGroupCard
import com.novamusic.player.ui.components.NovaSheetSectionLabel
import com.novamusic.player.ui.components.SimpleTrackInfoDialog
import com.novamusic.player.ui.discover.DiscoverArtwork
import com.novamusic.player.ui.theme.LocalNovaColors

@Composable
fun YouTubeSourceBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFFFF0033).copy(alpha = 0.18f))
            .border(0.75.dp, Color(0xFFFF0033).copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = "YOUTUBE",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.7.sp
            ),
            color = Color(0xFFFF3B5C),
            maxLines = 1
        )
    }
}

/**
 * Distinct YouTube music video row clearly marked as an online YouTube source (never a local MP3).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun YouTubeTrackItem(
    item: YouTubeVideoItem,
    isFavorite: Boolean,
    onPlay: () -> Unit,
    onPlayNextInQueue: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onToggleFavorite: () -> Unit,
    onViewChannelSearch: (() -> Unit)? = null,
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

    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onPlay,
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
        Box(
            modifier = Modifier
                .width(88.dp)
                .height(54.dp)
                .clip(RoundedCornerShape(12.dp))
        ) {
            DiscoverArtwork(
                url = item.thumbnailUrl,
                contentDescription = item.title,
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(12.dp)
            )
            if (item.durationFormatted.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color.Black.copy(alpha = 0.8f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = item.durationFormatted,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                YouTubeSourceBadge()
                Text(
                    text = listOfNotNull(
                        item.channelTitle.takeIf { it.isNotBlank() },
                        item.viewCountLabel.takeIf { it.isNotBlank() },
                        item.publishedDateLabel.takeIf { it.isNotBlank() }
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
        }

        IconButton(onClick = onPlay, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Play on YouTube player",
                tint = Color(0xFFFF3B5C),
                modifier = Modifier.size(22.dp)
            )
        }
    }

    if (showOptionsSheet) {
        YouTubeTrackOptionsBottomSheet(
            item = item,
            isFavorite = isFavorite,
            onDismiss = { showOptionsSheet = false },
            onPlay = onPlay,
            onPlayNextInQueue = onPlayNextInQueue,
            onAddToQueue = onAddToQueue,
            onAddToLibrary = {
                if (isFavorite) onToggleFavorite()
                else (onAddToLibrary ?: onToggleFavorite)()
            },
            onAddToPlaylist = onAddToPlaylist,
            onViewChannelSearch = if (onViewChannelSearch != null && item.channelTitle.isNotBlank()) onViewChannelSearch else null,
            onOpenOriginalSource = { openYouTubeExternally(context, item.videoId) },
            onCopyLink = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("YouTube link", item.watchUrl))
                Toast.makeText(context, "Copied YouTube link", Toast.LENGTH_SHORT).show()
            },
            onViewInfo = { showInfoDialog = true },
            onShare = {
                runCatching {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, item.title)
                        putExtra(Intent.EXTRA_TEXT, "${item.title} — ${item.watchUrl}")
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share YouTube video"))
                }
            },
            onDeleteTrack = { showDeleteConfirm = true }
        )
    }

    if (showInfoDialog) {
        SimpleTrackInfoDialog(
            title = "Track Information",
            rows = buildList {
                add("Title" to item.title)
                if (item.channelTitle.isNotBlank()) add("Channel" to item.channelTitle)
                add("Video ID" to item.videoId)
                if (item.durationFormatted.isNotBlank()) add("Duration" to item.durationFormatted)
                if (item.viewCountLabel.isNotBlank()) add("Views" to item.viewCountLabel)
                if (item.publishedDateLabel.isNotBlank()) add("Published" to item.publishedDateLabel)
                add("Source" to "YouTube Data API v3")
                add("Watch URL" to item.watchUrl)
            },
            onDismiss = { showInfoDialog = false }
        )
    }

    if (showDeleteConfirm) {
        DeleteTrackConfirmDialog(
            title = "Remove from Library?",
            message = "Remove \"${item.title}\" from your NOVA MUSIC favorites, playlists, and listening history? This does not delete the video from YouTube.",
            confirmLabel = "Remove",
            onConfirm = {
                if (onDeleteTrack != null) {
                    onDeleteTrack()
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
private fun YouTubeTrackOptionsBottomSheet(
    item: YouTubeVideoItem,
    isFavorite: Boolean,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onPlayNextInQueue: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToLibrary: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onViewChannelSearch: (() -> Unit)?,
    onOpenOriginalSource: () -> Unit,
    onCopyLink: () -> Unit,
    onViewInfo: () -> Unit,
    onShare: () -> Unit,
    onDeleteTrack: () -> Unit
) {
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
                    url = item.thumbnailUrl,
                    contentDescription = item.title,
                    modifier = Modifier
                        .width(74.dp)
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        YouTubeSourceBadge()
                        Text(
                            text = item.channelTitle,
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
                NovaSheetActionRow(
                    icon = Icons.Rounded.PlayArrow,
                    title = "Play with YouTube Player",
                    subtitle = "Official embedded YouTube player",
                    highlighted = true,
                    onClick = {
                        onDismiss()
                        onPlay()
                    }
                )
                NovaSheetDivider()
                NovaSheetActionRow(
                    icon = Icons.Rounded.QueueMusic,
                    title = "Play Next (YouTube Queue)",
                    subtitle = "Insert next in your YouTube queue",
                    onClick = {
                        onDismiss()
                        onPlayNextInQueue()
                    }
                )
                NovaSheetDivider()
                NovaSheetActionRow(
                    icon = Icons.Rounded.PlaylistAdd,
                    title = "Add to YouTube Queue",
                    subtitle = "Append to your YouTube queue",
                    onClick = {
                        onDismiss()
                        onAddToQueue()
                    }
                )
                NovaSheetDivider()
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
                    title = "Add to NOVA Playlist",
                    subtitle = "Save reference into a playlist",
                    onClick = {
                        onDismiss()
                        onAddToPlaylist()
                    }
                )
            }

            NovaSheetSectionLabel("Track & Info")
            NovaSheetGroupCard {
                if (onViewChannelSearch != null) {
                    NovaSheetActionRow(
                        icon = Icons.Rounded.Person,
                        title = "View Artist",
                        subtitle = item.channelTitle,
                        onClick = {
                            onDismiss()
                            onViewChannelSearch()
                        }
                    )
                    NovaSheetDivider()
                }
                NovaSheetActionRow(
                    icon = Icons.Rounded.OpenInNew,
                    title = "Open Original Source",
                    subtitle = "Open in YouTube app or browser",
                    onClick = {
                        onDismiss()
                        onOpenOriginalSource()
                    }
                )
                NovaSheetDivider()
                NovaSheetActionRow(
                    icon = Icons.Rounded.ContentCopy,
                    title = "Copy YouTube Link",
                    subtitle = item.watchUrl,
                    onClick = {
                        onDismiss()
                        onCopyLink()
                    }
                )
                NovaSheetDivider()
                NovaSheetActionRow(
                    icon = Icons.Rounded.Info,
                    title = "Track Information",
                    subtitle = "Channel, video ID, views & release date",
                    onClick = {
                        onDismiss()
                        onViewInfo()
                    }
                )
                NovaSheetDivider()
                NovaSheetActionRow(
                    icon = Icons.Rounded.Share,
                    title = "Share Track",
                    subtitle = "Share title and YouTube link",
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
                    title = "Delete Track",
                    subtitle = "Remove from NOVA library (not deleted from YouTube)",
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

/**
 * Horizontal YouTube video card used in Discover carousels (Trending, Moroccan Rap, New Music, International).
 */
@Composable
fun YouTubeVideoCard(
    item: YouTubeVideoItem,
    onPlay: () -> Unit,
    isFavorite: Boolean = false,
    onPlayNextInQueue: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onToggleFavorite: (() -> Unit)? = null,
    onViewChannelSearch: (() -> Unit)? = null,
    onAddToLibrary: (() -> Unit)? = null,
    onDeleteTrack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val novaColors = LocalNovaColors.current
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val hasLongPressMenu = onPlayNextInQueue != null || onAddToQueue != null || onAddToPlaylist != null || onToggleFavorite != null || onDeleteTrack != null

    LiquidGlassCard(
        modifier = modifier
            .width(220.dp),
        shape = RoundedCornerShape(18.dp),
        onClick = onPlay,
        onLongClick = if (hasLongPressMenu) ({ showOptionsSheet = true }) else null
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp)
            ) {
                DiscoverArtwork(
                    url = item.thumbnailUrl,
                    contentDescription = item.title,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))
                            )
                        )
                )
                YouTubeSourceBadge(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                )
                if (item.durationFormatted.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.82f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = item.durationFormatted,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = Color.White
                        )
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (novaColors.isLight) Color.White.copy(alpha = 0.6f)
                        else Color.White.copy(alpha = 0.03f)
                    )
                    .padding(10.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.channelTitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    if (showOptionsSheet) {
        YouTubeTrackOptionsBottomSheet(
            item = item,
            isFavorite = isFavorite,
            onDismiss = { showOptionsSheet = false },
            onPlay = onPlay,
            onPlayNextInQueue = { onPlayNextInQueue?.invoke() },
            onAddToQueue = { onAddToQueue?.invoke() },
            onAddToLibrary = {
                if (isFavorite) onToggleFavorite?.invoke()
                else (onAddToLibrary ?: onToggleFavorite)?.invoke()
            },
            onAddToPlaylist = { onAddToPlaylist?.invoke() },
            onViewChannelSearch = if (onViewChannelSearch != null && item.channelTitle.isNotBlank()) onViewChannelSearch else null,
            onOpenOriginalSource = { openYouTubeExternally(context, item.videoId) },
            onCopyLink = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("YouTube link", item.watchUrl))
                Toast.makeText(context, "Copied YouTube link", Toast.LENGTH_SHORT).show()
            },
            onViewInfo = { showInfoDialog = true },
            onShare = {
                runCatching {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, item.title)
                        putExtra(Intent.EXTRA_TEXT, "${item.title} — ${item.watchUrl}")
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share YouTube video"))
                }
            },
            onDeleteTrack = { showDeleteConfirm = true }
        )
    }

    if (showInfoDialog) {
        SimpleTrackInfoDialog(
            title = "Track Information",
            rows = buildList {
                add("Title" to item.title)
                if (item.channelTitle.isNotBlank()) add("Channel" to item.channelTitle)
                add("Video ID" to item.videoId)
                if (item.durationFormatted.isNotBlank()) add("Duration" to item.durationFormatted)
                if (item.viewCountLabel.isNotBlank()) add("Views" to item.viewCountLabel)
                if (item.publishedDateLabel.isNotBlank()) add("Published" to item.publishedDateLabel)
                add("Source" to "YouTube Data API v3")
                add("Watch URL" to item.watchUrl)
            },
            onDismiss = { showInfoDialog = false }
        )
    }

    if (showDeleteConfirm) {
        DeleteTrackConfirmDialog(
            title = "Remove from Library?",
            message = "Remove \"${item.title}\" from your NOVA MUSIC favorites, playlists, and listening history? This does not delete the video from YouTube.",
            confirmLabel = "Remove",
            onConfirm = {
                if (onDeleteTrack != null) {
                    onDeleteTrack()
                } else if (isFavorite) {
                    onToggleFavorite?.invoke()
                }
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }
}
