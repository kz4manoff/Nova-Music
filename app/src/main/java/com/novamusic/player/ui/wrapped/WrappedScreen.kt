package com.novamusic.player.ui.wrapped

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.ui.theme.NovaRedPrimary
import com.novamusic.player.ui.theme.rememberArtworkPalette
import com.novamusic.player.wrapped.WrappedPeriod
import com.novamusic.player.wrapped.WrappedPeriodRange
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val WRAPPED_CHAPTER_COUNT = 8

@Composable
fun WrappedScreen(
    viewModel: WrappedViewModel,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var replaySeed by remember { mutableIntStateOf(0) }
    var showPeriodDrawer by remember { mutableStateOf(false) }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { WRAPPED_CHAPTER_COUNT })

    LaunchedEffect(Unit) {
        viewModel.feedbackEvents.collect { event ->
            when (event) {
                is WrappedFeedbackEvent.Message -> snackbarHostState.showSnackbar(event.text)
            }
        }
    }

    val stats = uiState.stats
    val activeChapter = pagerState.currentPage
    val atmosphere = remember(activeChapter, stats?.personality?.archetypeTitle) {
        WrappedVisualResolver.atmosphereForChapter(
            chapterIndex = activeChapter,
            personalityTitle = stats?.personality?.archetypeTitle
        )
    }

    val backdropArtworkUri = remember(stats, activeChapter) {
        val raw = when (activeChapter) {
            2 -> stats?.topArtists?.firstOrNull()?.artworkUri ?: stats?.topArtist?.artworkUri
            3 -> stats?.topSongs?.firstOrNull()?.artworkUri
            else -> stats?.primaryArtworkUri
        }
        raw?.takeIf { it.isNotBlank() }?.let(Uri::parse)
    }
    val artworkPalette = rememberArtworkPalette(
        artworkUri = backdropArtworkUri,
        fallbackAccent = NovaRedPrimary
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NovaWrappedPalette.Obsidian)
    ) {
        // Animated full-bleed atmospheric lighting responding to chapter mood + artwork
        WrappedAtmosphereBackdrop(
            atmosphere = atmosphere,
            dynamicArtworkColor = artworkPalette.primary
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top story progress segments (only when data is loaded)
            if (stats?.hasData == true) {
                WrappedStoryProgressBar(
                    totalChapters = WRAPPED_CHAPTER_COUNT,
                    currentChapter = activeChapter,
                    accentColor = atmosphere.accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            } else {
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Minimal translucent story header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "NOVA WRAPPED",
                        style = NovaMonoTelemetry.copy(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.8.sp
                        ),
                        color = Color.White
                    )
                    Text(
                        text = buildString {
                            append(
                                if (uiState.selectedSnapshotKey != null) "Archived"
                                else uiState.selectedPeriod.shortLabel
                            )
                            uiState.lastSyncLabel?.takeIf { it.isNotBlank() }?.let {
                                append(" • ")
                                append(it)
                            }
                        },
                        style = NovaMonoTelemetry.copy(fontSize = 9.5.sp),
                        color = Color.White.copy(alpha = 0.56f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Period / Historical Snapshot selector button
                MinimalHeaderIconButton(
                    icon = Icons.Rounded.CalendarMonth,
                    contentDescription = "Choose timeframe",
                    onClick = { showPeriodDrawer = true }
                )
                Spacer(modifier = Modifier.width(6.dp))

                // Cloud Sync trigger
                MinimalHeaderIconButton(
                    icon = if (uiState.isSyncingCloud) Icons.Rounded.CloudSync else Icons.Rounded.CloudDone,
                    contentDescription = "Sync Wrapped",
                    tint = if (uiState.isSignedInForCloud) NovaWrappedPalette.NovaRedGlow else Color.White.copy(alpha = 0.55f),
                    onClick = { viewModel.refreshFromCloud() }
                )
                Spacer(modifier = Modifier.width(6.dp))

                // Replay button
                if (stats?.hasData == true && activeChapter > 0) {
                    MinimalHeaderIconButton(
                        icon = Icons.Rounded.Replay,
                        contentDescription = "Replay Wrapped",
                        onClick = {
                            replaySeed++
                            scope.launch { pagerState.animateScrollToPage(0) }
                        }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }

                MinimalHeaderIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "Close Wrapped",
                    onClick = onBack
                )
            }

            // Story stage
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    uiState.isLoading || stats == null -> {
                        WrappedLoadingExperience()
                    }

                    !stats.hasData -> {
                        WrappedEmptyExperience(
                            periodRange = stats.periodRange,
                            onSelectAllTime = { viewModel.selectPeriod(WrappedPeriod.ALL_TIME) },
                            onSelectThisMonth = { viewModel.selectPeriod(WrappedPeriod.THIS_MONTH) },
                            onOpenTimeframePicker = { showPeriodDrawer = true },
                            onClose = onBack
                        )
                    }

                    else -> {
                        HorizontalPager(
                            state = pagerState,
                            beyondViewportPageCount = 1,
                            modifier = Modifier.fillMaxSize()
                        ) { pageIndex ->
                            val pageOffset = (
                                (pagerState.currentPage - pageIndex) +
                                    pagerState.currentPageOffsetFraction
                                ).coerceIn(-1f, 1f)
                            val scale = 1f - abs(pageOffset) * 0.06f
                            val alpha = (1f - abs(pageOffset) * 0.42f).coerceIn(0f, 1f)
                            val tx = pageOffset * -42f

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = tx
                                        this.alpha = alpha
                                    }
                            ) {
                                when (pageIndex) {
                                    0 -> ChapterWelcome(
                                        stats = stats,
                                        displayName = uiState.displayName,
                                        isActive = activeChapter == 0,
                                        replaySeed = replaySeed,
                                        onAdvance = {
                                            scope.launch { pagerState.animateScrollToPage(1) }
                                        }
                                    )
                                    1 -> ChapterTotalTime(
                                        stats = stats,
                                        accountTotalMinutes = uiState.accountTotalListeningMinutes,
                                        isActive = activeChapter == 1,
                                        replaySeed = replaySeed
                                    )
                                    2 -> ChapterTopArtists(
                                        stats = stats,
                                        isActive = activeChapter == 2,
                                        replaySeed = replaySeed
                                    )
                                    3 -> ChapterTopTracks(
                                        stats = stats,
                                        isActive = activeChapter == 3,
                                        replaySeed = replaySeed,
                                        onPlaySong = viewModel::playSongFromWrapped
                                    )
                                    4 -> ChapterPersonality(
                                        stats = stats,
                                        isActive = activeChapter == 4,
                                        replaySeed = replaySeed
                                    )
                                    5 -> ChapterGenres(
                                        stats = stats,
                                        isActive = activeChapter == 5,
                                        replaySeed = replaySeed
                                    )
                                    6 -> ChapterHabits(
                                        stats = stats,
                                        isActive = activeChapter == 6,
                                        replaySeed = replaySeed
                                    )
                                    7 -> ChapterFinalSummary(
                                        stats = stats,
                                        selectedCard = uiState.selectedShareCard,
                                        isGeneratingImage = uiState.isGeneratingImage,
                                        onSelectCard = viewModel::selectShareCard,
                                        onShare = { viewModel.shareWrappedImage(context) },
                                        onSave = { viewModel.saveWrappedImage(context) },
                                        onReplay = {
                                            replaySeed++
                                            scope.launch { pagerState.animateScrollToPage(0) }
                                        }
                                    )
                                }
                            }
                        }

                        // Edge tap zones for effortless story progression (leaves center interactive!)
                        if (activeChapter > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .fillMaxWidth(0.16f)
                                    .fillMaxHeight(0.68f)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        scope.launch { pagerState.animateScrollToPage(activeChapter - 1) }
                                    }
                            )
                        }
                        if (activeChapter < WRAPPED_CHAPTER_COUNT - 1 && activeChapter != 3) {
                            // Chapter 3 has full-width clickable track rows, so keep tap zone off there
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .fillMaxWidth(0.18f)
                                    .fillMaxHeight(0.68f)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        scope.launch { pagerState.animateScrollToPage(activeChapter + 1) }
                                    }
                            )
                        }
                    }
                }
            }

            // Minimal bottom chapter navigator
            if (stats?.hasData == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MinimalHeaderIconButton(
                        icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "Previous Chapter",
                        tint = Color.White.copy(alpha = if (activeChapter > 0) 0.90f else 0.24f),
                        onClick = {
                            if (activeChapter > 0) {
                                scope.launch { pagerState.animateScrollToPage(activeChapter - 1) }
                            }
                        }
                    )

                    Text(
                        text = "${activeChapter + 1} / $WRAPPED_CHAPTER_COUNT  •  SWIPE OR TAP",
                        style = NovaMonoTelemetry.copy(fontSize = 9.5.sp, letterSpacing = 1.4.sp),
                        color = Color.White.copy(alpha = 0.48f)
                    )

                    MinimalHeaderIconButton(
                        icon = if (activeChapter < WRAPPED_CHAPTER_COUNT - 1) {
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight
                        } else {
                            Icons.Rounded.Replay
                        },
                        contentDescription = if (activeChapter < WRAPPED_CHAPTER_COUNT - 1) "Next Chapter" else "Replay",
                        onClick = {
                            if (activeChapter < WRAPPED_CHAPTER_COUNT - 1) {
                                scope.launch { pagerState.animateScrollToPage(activeChapter + 1) }
                            } else {
                                replaySeed++
                                scope.launch { pagerState.animateScrollToPage(0) }
                            }
                        }
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showPeriodDrawer,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150))
        ) {
            WrappedPeriodSelectorOverlay(
                selectedPeriod = uiState.selectedPeriod,
                selectedSnapshotKey = uiState.selectedSnapshotKey,
                historicalSnapshots = uiState.historicalSnapshots,
                onSelectPeriod = { period ->
                    viewModel.selectPeriod(period)
                    replaySeed++
                    scope.launch { pagerState.scrollToPage(0) }
                },
                onSelectSnapshot = { key ->
                    viewModel.selectHistoricalSnapshot(key)
                    replaySeed++
                    scope.launch { pagerState.scrollToPage(0) }
                },
                onDismiss = { showPeriodDrawer = false }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 64.dp, start = 16.dp, end = 16.dp)
        )
    }
}

@Composable
private fun MinimalHeaderIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun WrappedLoadingExperience() {
    val pulse = rememberInfiniteTransition(label = "loading_pulse")
    val p by pulse.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1_800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "loading_p"
    )
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(180.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            for (i in 0..2) {
                val f = (p + i * 0.33f) % 1f
                drawCircle(
                    color = NovaWrappedPalette.NovaRed.copy(alpha = (1f - f) * 0.55f),
                    radius = size.minDimension * (0.15f + f * 0.35f),
                    center = c,
                    style = Stroke(width = 3f)
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "NOVA WRAPPED",
                style = NovaMonoTelemetry.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 2.4.sp
                ),
                color = Color.White
            )
            Text(
                text = "Gathering your listening story…",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.62f)
            )
        }
    }
}

@Composable
private fun WrappedEmptyExperience(
    periodRange: WrappedPeriodRange,
    onSelectAllTime: () -> Unit,
    onSelectThisMonth: () -> Unit,
    onOpenTimeframePicker: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(NovaWrappedPalette.NovaRed.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = NovaWrappedPalette.NovaRedGlow,
                modifier = Modifier.size(38.dp)
            )
        }
        Spacer(modifier = Modifier.height(22.dp))
        Text(
            text = "Your story is just starting.",
            style = MaterialTheme.typography.headlineLarge.copy(
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.8).sp
            ),
            color = Color.White,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "No verified plays found for ${periodRange.displayTitle} yet. Listen to music in NOVA MUSIC and your personalized Wrapped chapters will unlock automatically.",
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
            color = Color.White.copy(alpha = 0.68f),
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(26.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(NovaWrappedPalette.NovaRed, NovaWrappedPalette.NovaCrimson)
                    )
                )
                .clickable(onClick = onSelectAllTime),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "View All Time Wrapped",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = Color.White
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable(onClick = onSelectThisMonth),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "This Month",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable(onClick = onOpenTimeframePicker),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "More Periods",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
            }
        }
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = "Close",
            style = MaterialTheme.typography.labelLarge,
            color = Color.White.copy(alpha = 0.56f),
            modifier = Modifier.clickable(onClick = onClose).padding(8.dp)
        )
    }
}
