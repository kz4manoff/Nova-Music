package com.novamusic.player.ui.player

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.audio.LyricsDisplayMode
import com.novamusic.player.audio.LyricsLanguage
import com.novamusic.player.audio.LyricsTranslationService
import com.novamusic.player.data.model.LyricsLine
import com.novamusic.player.data.model.LyricsSource
import com.novamusic.player.data.model.LyricsSyncPrecision
import com.novamusic.player.data.model.Song
import com.novamusic.player.ui.components.DefaultNovaGestureConfig
import com.novamusic.player.ui.components.LiquidGlassArtwork
import com.novamusic.player.ui.components.LiquidGlassBackdrop
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LiquidGlassTopBar
import com.novamusic.player.ui.components.LocalReducedMotion
import com.novamusic.player.ui.components.novaDirectionalDrag
import com.novamusic.player.ui.components.rememberNovaHaptic
import com.novamusic.player.ui.components.shouldTriggerVerticalDismiss
import com.novamusic.player.ui.theme.LocalArtworkPalette
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.utils.FormatUtils

@Composable
fun LyricsScreen(
    song: Song,
    viewModel: PlayerViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lyricsResult by viewModel.displayLyricsResult.collectAsStateWithLifecycle()
    val activeLineIndex by viewModel.activeLyricIndex.collectAsStateWithLifecycle()
    val activeWordIndex by viewModel.activeWordIndex.collectAsStateWithLifecycle()
    val rawLyricsForEdit by viewModel.rawLyricsForEdit.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val experimentalWordSync by viewModel.experimentalWordSyncEnabled.collectAsStateWithLifecycle()
    val displayMode by viewModel.lyricsDisplayMode.collectAsStateWithLifecycle()
    val targetLanguage by viewModel.translationTargetLanguage.collectAsStateWithLifecycle()
    val translatedLines by viewModel.translatedLines.collectAsStateWithLifecycle()
    val translationLoading by viewModel.translationLoading.collectAsStateWithLifecycle()
    val translationError by viewModel.translationError.collectAsStateWithLifecycle()
    val translationAttribution by viewModel.translationAttribution.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    val accent = MaterialTheme.colorScheme.primary
    val artworkPalette = LocalArtworkPalette.current
    val lyricGlowPrimary by animateColorAsState(
        targetValue = artworkPalette.glow,
        animationSpec = tween(durationMillis = 480),
        label = "lyric_glow_primary"
    )
    val lyricGlowSecondary by animateColorAsState(
        targetValue = artworkPalette.primary,
        animationSpec = tween(durationMillis = 480),
        label = "lyric_glow_secondary"
    )
    val novaColors = LocalNovaColors.current
    val reducedMotion = LocalReducedMotion.current
    val density = LocalDensity.current
    val performHaptic = rememberNovaHaptic()
    val gestureConfig = DefaultNovaGestureConfig

    var showEditorDialog by remember { mutableStateOf(false) }
    var verticalDragOffset by remember { mutableFloatStateOf(0f) }

    val maxDismissDragPx = with(density) { 420.dp.toPx() }
    val dismissDistanceThresholdPx = with(density) { gestureConfig.verticalDismissDistanceDp.toPx() }
    val dismissVelocityThresholdPx = with(density) { gestureConfig.verticalDismissVelocityDpPerSec.dp.toPx() }

    val animatedDragOffset by animateFloatAsState(
        targetValue = verticalDragOffset,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium),
        label = "lyrics_collapse_drag"
    )
    val collapseFraction = (animatedDragOffset / maxDismissDragPx).coerceIn(0f, 1f)
    val dragScale = if (reducedMotion) 1f else 1f - collapseFraction * 0.06f
    val dragAlpha = (1f - collapseFraction * 0.14f).coerceIn(0.84f, 1f)
    val dragCorners = (collapseFraction * 30f).dp

    val finishVerticalDismiss: (Float) -> Unit = { velocityY ->
        if (shouldTriggerVerticalDismiss(
                offsetYPx = verticalDragOffset,
                velocityYPx = velocityY,
                distanceThresholdPx = dismissDistanceThresholdPx,
                velocityThresholdPx = dismissVelocityThresholdPx
            )
        ) {
            performHaptic()
            verticalDragOffset = 0f
            onBack()
        } else {
            verticalDragOffset = 0f
        }
    }

    val lyricsNestedScroll = remember(listState, maxDismissDragPx, dismissDistanceThresholdPx, dismissVelocityThresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (verticalDragOffset > 0f && available.y < 0f && source == NestedScrollSource.UserInput) {
                    val consumedY = maxOf(available.y, -verticalDragOffset)
                    verticalDragOffset = (verticalDragOffset + consumedY).coerceAtLeast(0f)
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                if (atTop && available.y > 0f && source == NestedScrollSource.UserInput) {
                    verticalDragOffset = (verticalDragOffset + available.y).coerceIn(0f, maxDismissDragPx)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (verticalDragOffset > 0f) {
                    finishVerticalDismiss(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (verticalDragOffset > 0f) {
                    finishVerticalDismiss(available.y)
                }
                return Velocity.Zero
            }
        }
    }

    val lrcPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLrcFile(context, song, uri)
        }
    }

    LaunchedEffect(song.id) {
        viewModel.loadLyricsForSong(context, song)
    }

    LaunchedEffect(activeLineIndex) {
        if (activeLineIndex >= 0 && activeLineIndex < lyricsResult.lines.size) {
            listState.animateScrollToItem(index = (activeLineIndex - 2).coerceAtLeast(0))
        }
    }

    val isTranslationRtl = LyricsTranslationService.isRtlLanguage(targetLanguage.code)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = animatedDragOffset
                scaleX = dragScale
                scaleY = dragScale
                alpha = dragAlpha
            }
            .clip(RoundedCornerShape(topStart = dragCorners, topEnd = dragCorners))
            .novaDirectionalDrag(
                key = "lyrics_dismiss",
                enableVertical = true,
                enableHorizontal = false,
                edgeExclusionDp = gestureConfig.edgeExclusionDp,
                directionLockRatio = gestureConfig.directionLockRatio,
                onVerticalDrag = { deltaY ->
                    verticalDragOffset = (verticalDragOffset + deltaY).coerceIn(0f, maxDismissDragPx)
                },
                onVerticalEnd = { velocityY -> finishVerticalDismiss(velocityY) },
                onVerticalCancel = { verticalDragOffset = 0f }
            )
    ) {
        LiquidGlassBackdrop(
            artworkUri = song.artworkUri,
            isPlaying = playerState.isPlaying,
            intensity = 1.28f
        )

        Column(modifier = Modifier.fillMaxSize()) {
            val sourceLabel = when (lyricsResult.source) {
                LyricsSource.LRC_FILE -> "Synced LRC"
                LyricsSource.EMBEDDED -> "Embedded Tag"
                LyricsSource.MANUAL -> if (lyricsResult.isSynchronized) "Imported LRC" else "Manual"
                LyricsSource.NONE -> "No Lyrics"
            }

            LiquidGlassTopBar(
                title = song.title,
                subtitle = "${song.artist} • $sourceLabel",
                leadingAction = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiquidGlassIconButton(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            size = 40.dp,
                            iconSize = 20.dp,
                            onClick = onBack
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        LiquidGlassArtwork(
                            artworkUri = song.artworkUri,
                            contentDescription = song.album,
                            modifier = Modifier.size(42.dp),
                            shape = RoundedCornerShape(11.dp),
                            shadowElevation = 10.dp
                        )
                    }
                },
                trailingActions = {
                    LiquidGlassIconButton(
                        icon = Icons.Rounded.FileOpen,
                        contentDescription = "Import .lrc",
                        size = 38.dp,
                        iconSize = 18.dp,
                        onClick = { lrcPickerLauncher.launch(arrayOf("*/*")) }
                    )
                    LiquidGlassIconButton(
                        icon = Icons.Rounded.Edit,
                        contentDescription = "Edit Lyrics",
                        size = 38.dp,
                        iconSize = 18.dp,
                        onClick = { showEditorDialog = true }
                    )
                }
            )

            if (lyricsResult.lines.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(30.dp),
                        contentPadding = PaddingValues(28.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lyrics,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "No Offline Lyrics Available",
                                style = MaterialTheme.typography.headlineSmall,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Place a matching .lrc file next to the song, embed lyrics in the audio tag, or paste lyrics manually.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(22.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                LiquidGlassButton(
                                    onClick = { lrcPickerLauncher.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Import .lrc", style = MaterialTheme.typography.labelLarge)
                                }
                                LiquidGlassButton(
                                    onClick = { showEditorDialog = true },
                                    highlighted = true,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        "Add Lyrics",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Compact Translation & Experimental Word-Sync control bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LyricsLanguage.entries.forEach { lang ->
                            val isSelected = targetLanguage == lang && translatedLines.isNotEmpty()
                            LyricsControlPill(
                                label = lang.label,
                                selected = isSelected,
                                accent = accent,
                                icon = if (targetLanguage == lang) Icons.Rounded.Translate else null,
                                onClick = {
                                    viewModel.translateCurrentLyrics(context, song, lang)
                                }
                            )
                        }

                        if (lyricsResult.isSynchronized) {
                            val syncLabel = when (lyricsResult.syncPrecision) {
                                LyricsSyncPrecision.WORD_EXACT -> "Exact Word Sync"
                                LyricsSyncPrecision.WORD_ESTIMATED -> "Estimated Sync"
                                LyricsSyncPrecision.LINE -> if (experimentalWordSync) "Estimated Sync" else "Word Sync (Exp)"
                                LyricsSyncPrecision.NONE -> "Line Sync"
                            }
                            LyricsControlPill(
                                label = syncLabel,
                                selected = lyricsResult.syncPrecision == LyricsSyncPrecision.WORD_EXACT || experimentalWordSync,
                                accent = accent,
                                icon = Icons.Rounded.GraphicEq,
                                onClick = {
                                    if (lyricsResult.syncPrecision != LyricsSyncPrecision.WORD_EXACT) {
                                        viewModel.setExperimentalWordSync(!experimentalWordSync)
                                    }
                                }
                            )
                        }
                    }

                    if (translatedLines.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LyricsDisplayMode.entries.forEach { mode ->
                                LyricsControlPill(
                                    label = mode.label,
                                    selected = displayMode == mode,
                                    accent = accent,
                                    onClick = { viewModel.setLyricsDisplayMode(mode) }
                                )
                            }
                        }
                    }

                    when {
                        translationLoading -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.8.dp,
                                    color = accent
                                )
                                Text(
                                    text = "Translating lyrics to ${targetLanguage.label}...",
                                    style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        !translationError.isNullOrBlank() -> {
                            Text(
                                text = translationError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        !translationAttribution.isNullOrBlank() && displayMode != LyricsDisplayMode.ORIGINAL -> {
                            Text(
                                text = translationAttribution.orEmpty(),
                                style = NovaMonoTelemetry.copy(fontSize = 9.5.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                            )
                        }
                    }
                }

                // Synchronized Open Floating Lyrics with word-level highlighting + translation modes
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(lyricsNestedScroll),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    itemsIndexed(lyricsResult.lines) { index, line ->
                        val isActive = index == activeLineIndex
                        val translatedLine = translatedLines.getOrNull(index)?.takeIf { it.isNotBlank() }
                        val textColor by animateColorAsState(
                            targetValue = when {
                                isActive -> MaterialTheme.colorScheme.onBackground
                                lyricsResult.isSynchronized && activeLineIndex > index ->
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)
                                else -> MaterialTheme.colorScheme.onBackground.copy(alpha = 0.56f)
                            },
                            animationSpec = tween(260),
                            label = "lyric_color"
                        )
                        val lineScale by animateFloatAsState(
                            targetValue = if (isActive) 1.04f else 0.98f,
                            animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
                            label = "lyric_scale"
                        )
                        val glowAlpha by animateFloatAsState(
                            targetValue = if (isActive) 1f else 0f,
                            animationSpec = tween(durationMillis = if (isActive) 340 else 220),
                            label = "lyric_glow_alpha"
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .scale(lineScale)
                                .clip(RoundedCornerShape(20.dp))
                                .background(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(
                                            lyricGlowPrimary.copy(alpha = 0.20f * glowAlpha),
                                            lyricGlowSecondary.copy(alpha = 0.11f * glowAlpha),
                                            Color.Transparent
                                        )
                                    )
                                )
                                .then(
                                    if (line.timestampMs != null) {
                                        Modifier.clickable { line.timestampMs.let { viewModel.seekTo(it) } }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(horizontal = if (isActive) 14.dp else 4.dp, vertical = if (isActive) 10.dp else 4.dp)
                        ) {
                            if (line.timestampMs != null && isActive) {
                                val precisionSuffix = when (lyricsResult.syncPrecision) {
                                    LyricsSyncPrecision.WORD_EXACT -> " • WORD SYNC"
                                    LyricsSyncPrecision.WORD_ESTIMATED -> " • ESTIMATED"
                                    else -> ""
                                }
                                Text(
                                    text = FormatUtils.formatDuration(line.timestampMs) + precisionSuffix,
                                    style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                                    color = lyricGlowPrimary,
                                    modifier = Modifier.padding(bottom = 3.dp)
                                )
                            }

                            val showOriginal = displayMode != LyricsDisplayMode.TRANSLATION_ONLY || translatedLine == null
                            val showTranslation = displayMode != LyricsDisplayMode.ORIGINAL && translatedLine != null

                            if (showOriginal) {
                                LyricLineText(
                                    line = line,
                                    isActive = isActive,
                                    activeWordIndex = if (isActive) activeWordIndex else -1,
                                    baseColor = textColor,
                                    accentColor = lyricGlowPrimary,
                                    glowColor = lyricGlowPrimary,
                                    glowAlpha = glowAlpha,
                                    highlightWords = line.words.isNotEmpty() &&
                                        (lyricsResult.syncPrecision == LyricsSyncPrecision.WORD_EXACT || experimentalWordSync)
                                )
                            }

                            if (showTranslation && translatedLine != null) {
                                val dir = if (isTranslationRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                                val translationShadow = if (isActive && glowAlpha > 0.02f && !reducedMotion) {
                                    Shadow(
                                        color = lyricGlowPrimary.copy(alpha = 0.45f * glowAlpha),
                                        offset = Offset.Zero,
                                        blurRadius = 16f
                                    )
                                } else {
                                    null
                                }
                                CompositionLocalProvider(LocalLayoutDirection provides dir) {
                                    Text(
                                        text = translatedLine,
                                        style = if (displayMode == LyricsDisplayMode.TRANSLATION_ONLY) {
                                            if (isActive) {
                                                MaterialTheme.typography.headlineMedium.copy(
                                                    fontWeight = FontWeight.ExtraBold,
                                                    fontSize = 26.sp,
                                                    lineHeight = 34.sp,
                                                    shadow = translationShadow
                                                )
                                            } else {
                                                MaterialTheme.typography.headlineSmall.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 22.sp,
                                                    lineHeight = 30.sp
                                                )
                                            }
                                        } else {
                                            MaterialTheme.typography.bodyLarge.copy(
                                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                                fontSize = 17.sp,
                                                lineHeight = 24.sp,
                                                shadow = translationShadow
                                            )
                                        },
                                        color = if (displayMode == LyricsDisplayMode.TRANSLATION_ONLY) {
                                            textColor
                                        } else if (isActive) {
                                            lyricGlowPrimary.copy(alpha = 0.94f)
                                        } else {
                                            textColor.copy(alpha = 0.72f)
                                        },
                                        textAlign = if (isTranslationRtl) TextAlign.Start else TextAlign.Start,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = if (showOriginal) 5.dp else 0.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditorDialog) {
        var draft by remember(rawLyricsForEdit) { mutableStateOf(rawLyricsForEdit) }
        AlertDialog(
            onDismissRequest = { showEditorDialog = false },
            containerColor = novaColors.elevatedSurface,
            title = { Text("Edit / Paste Lyrics", style = MaterialTheme.typography.titleLarge) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Paste plain lyrics, [mm:ss.xx] LRC, or <mm:ss.xx>word ELRC...") },
                    minLines = 8,
                    maxLines = 14,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveManualLyrics(context, song, draft)
                        showEditorDialog = false
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditorDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun LyricLineText(
    line: LyricsLine,
    isActive: Boolean,
    activeWordIndex: Int,
    baseColor: Color,
    accentColor: Color,
    glowColor: Color,
    glowAlpha: Float,
    highlightWords: Boolean
) {
    val activeShadow = if (isActive && glowAlpha > 0.02f) {
        Shadow(
            color = glowColor.copy(alpha = 0.62f * glowAlpha),
            offset = Offset.Zero,
            blurRadius = 22f
        )
    } else {
        null
    }
    val style = if (isActive) {
        MaterialTheme.typography.headlineMedium.copy(
            fontWeight = FontWeight.ExtraBold,
            fontSize = 27.sp,
            lineHeight = 33.sp,
            shadow = activeShadow
        )
    } else {
        MaterialTheme.typography.headlineSmall.copy(
            fontWeight = FontWeight.Bold,
            fontSize = 23.sp,
            lineHeight = 29.sp
        )
    }

    if (isActive && highlightWords && line.words.isNotEmpty()) {
        val annotated = remember(line.words, activeWordIndex, baseColor, accentColor, glowColor, glowAlpha) {
            buildAnnotatedString {
                line.words.forEachIndexed { idx, word ->
                    if (idx > 0) append(' ')
                    val wordColor = when {
                        idx < activeWordIndex -> accentColor.copy(alpha = 0.90f)
                        idx == activeWordIndex -> Color.White
                        else -> baseColor.copy(alpha = 0.44f)
                    }
                    val wordShadow = when {
                        idx == activeWordIndex && glowAlpha > 0.02f -> Shadow(
                            color = glowColor.copy(alpha = 0.85f * glowAlpha),
                            offset = Offset.Zero,
                            blurRadius = 24f
                        )
                        idx < activeWordIndex && glowAlpha > 0.02f -> Shadow(
                            color = glowColor.copy(alpha = 0.35f * glowAlpha),
                            offset = Offset.Zero,
                            blurRadius = 12f
                        )
                        else -> null
                    }
                    withStyle(SpanStyle(color = wordColor, shadow = wordShadow)) {
                        append(word.text)
                    }
                }
            }
        }
        Text(text = annotated, style = style)
    } else {
        Text(text = line.text, style = style, color = baseColor)
    }
}

@Composable
private fun LyricsControlPill(
    label: String,
    selected: Boolean,
    accent: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f))
            .border(
                width = 0.9.dp,
                color = if (selected) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
                modifier = Modifier.size(14.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = if (selected) Color.White else Color.White.copy(alpha = 0.78f)
        )
    }
}
