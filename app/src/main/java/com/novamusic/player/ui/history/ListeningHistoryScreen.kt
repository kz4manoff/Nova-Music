package com.novamusic.player.ui.history

import android.net.Uri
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.audio.AudioPlayerManager
import com.novamusic.player.data.repository.MusicRepository
import com.novamusic.player.database.entities.ListeningEventEntity
import com.novamusic.player.ui.components.LiquidGlassArtwork
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LiquidGlassTopBar
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.wrapped.WrappedRepository
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ListeningHistoryScreen(
    wrappedRepository: WrappedRepository,
    musicRepository: MusicRepository,
    playerManager: AudioPlayerManager,
    onBack: () -> Unit,
    onOpenWrapped: () -> Unit,
    bottomContentPadding: Dp = 0.dp
) {
    val events by remember(wrappedRepository) { wrappedRepository.observeRecentHistory(limit = 500) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val isSyncing by wrappedRepository.isSyncing.collectAsStateWithLifecycle()
    val activeUid by wrappedRepository.activeUid.collectAsStateWithLifecycle()
    val librarySongs by musicRepository.allSongs.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val novaColors = LocalNovaColors.current
    val accent = MaterialTheme.colorScheme.primary

    var searchQuery by remember { mutableStateOf("") }
    var confirmClearAll by remember { mutableStateOf(false) }

    val filteredEvents = remember(events, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) events
        else events.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q)
        }
    }

    val totalMs = remember(events) { events.sumOf { it.listenedMs } }
    val dateFormatter = remember { SimpleDateFormat("MMM d • HH:mm", Locale.getDefault()) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            LiquidGlassTopBar(
                title = "Listening History",
                subtitle = "${events.size} sessions • ${formatHistoryDuration(totalMs)}",
                leadingAction = {
                    LiquidGlassIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        size = 40.dp,
                        iconSize = 20.dp,
                        onClick = onBack
                    )
                },
                trailingActions = {
                    LiquidGlassIconButton(
                        icon = if (isSyncing) Icons.Rounded.CloudSync else Icons.Rounded.CloudDone,
                        contentDescription = "Sync history from cloud",
                        size = 38.dp,
                        iconSize = 18.dp,
                        tint = if (activeUid.isNotBlank()) accent else Color.White.copy(alpha = 0.6f),
                        onClick = {
                            if (activeUid.isBlank()) {
                                scope.launch {
                                    snackbarHostState.showSnackbar("Sign in to sync and restore listening history.")
                                }
                            } else if (!isSyncing) {
                                scope.launch {
                                    val result = wrappedRepository.syncAndRestoreForUid(activeUid)
                                    val msg = if (result.success) {
                                        "Synced ${result.syncedEventsCount} & restored ${result.restoredEventsCount} sessions."
                                    } else {
                                        result.errorMessage ?: "Could not reach cloud sync."
                                    }
                                    snackbarHostState.showSnackbar(msg)
                                }
                            }
                        }
                    )
                    if (events.isNotEmpty()) {
                        LiquidGlassIconButton(
                            icon = Icons.Rounded.DeleteSweep,
                            contentDescription = "Clear history",
                            size = 38.dp,
                            iconSize = 18.dp,
                            onClick = { confirmClearAll = true }
                        )
                    }
                }
            )

            // Search bar + shortcut to NOVA Wrapped
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    placeholder = { Text("Search tracks, artists, or albums...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                LiquidGlassSurface(
                    shape = RoundedCornerShape(16.dp),
                    accentTint = accent,
                    highlighted = true,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    onClick = onOpenWrapped
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = "View NOVA Wrapped",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                                Text(
                                    text = "Open your storytelling stats & shareable posters",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.68f)
                                )
                            }
                        }
                        Text(
                            text = "Open",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = accent
                        )
                    }
                }
            }

            if (filteredEvents.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(26.dp),
                        contentPadding = PaddingValues(26.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.History,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = if (searchQuery.isBlank()) "No Listening History Yet" else "No Matching Sessions",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (searchQuery.isBlank()) {
                                    "Your real Media3 listening sessions appear here and sync automatically when signed in."
                                } else {
                                    "Try another track, artist, or album search term."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.68f)
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = bottomContentPadding + 28.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filteredEvents, key = { it.sessionId }) { event ->
                        HistorySessionRow(
                            event = event,
                            formattedDate = dateFormatter.format(Date(event.startedAtMs)),
                            accent = accent,
                            onPlay = {
                                val target = librarySongs.firstOrNull { it.id == event.songId }
                                if (target != null) {
                                    playerManager.playSong(target, librarySongs)
                                } else {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Track is not available in your local library.")
                                    }
                                }
                            },
                            onDelete = {
                                scope.launch {
                                    wrappedRepository.deleteHistoryEvent(event.sessionId)
                                    snackbarHostState.showSnackbar("Removed session from local history.")
                                }
                            }
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomContentPadding + 16.dp, start = 16.dp, end = 16.dp)
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            containerColor = novaColors.elevatedSurface,
            title = { Text("Clear Local Listening History?") },
            text = {
                Text("This clears listening sessions stored on this device for your current account.")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmClearAll = false
                        scope.launch {
                            wrappedRepository.clearAllListeningStats()
                            snackbarHostState.showSnackbar("Local listening history cleared.")
                        }
                    }
                ) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun HistorySessionRow(
    event: ListeningEventEntity,
    formattedDate: String,
    accent: Color,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
            .clickable(onClick = onPlay)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidGlassArtwork(
            artworkUri = event.artworkUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) },
            contentDescription = event.title,
            modifier = Modifier.size(50.dp),
            shape = RoundedCornerShape(12.dp),
            shadowElevation = 6.dp
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = event.title.ifBlank { "Untitled Track" },
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = event.artist.ifBlank { "Unknown Artist" },
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = buildString {
                    append(formattedDate)
                    append(" • ")
                    append(formatHistoryDuration(event.listenedMs))
                    if (event.completed) append(" • Completed")
                    if (event.syncedToCloud) append(" • Synced")
                },
                style = NovaMonoTelemetry.copy(fontSize = 9.sp),
                color = Color.White.copy(alpha = 0.54f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = "Play ${event.title}",
            tint = accent,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        LiquidGlassIconButton(
            icon = Icons.Rounded.DeleteOutline,
            contentDescription = "Delete session",
            size = 34.dp,
            iconSize = 16.dp,
            tint = Color.White.copy(alpha = 0.6f),
            onClick = onDelete
        )
    }
}

private fun formatHistoryDuration(ms: Long): String {
    if (ms <= 0L) return "0s"
    val totalSec = ms / 1_000L
    val hours = totalSec / 3_600L
    val mins = (totalSec % 3_600L) / 60L
    val secs = totalSec % 60L
    return when {
        hours > 0L -> "${hours}h ${mins}m"
        mins > 0L -> "${mins}m ${secs}s"
        else -> "${secs}s"
    }
}
