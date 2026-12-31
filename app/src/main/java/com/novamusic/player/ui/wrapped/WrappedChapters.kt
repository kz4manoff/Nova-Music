package com.novamusic.player.ui.wrapped

import android.net.Uri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novamusic.player.ui.components.LiquidGlassArtwork
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.wrapped.WrappedAnalyticsEngine
import com.novamusic.player.wrapped.WrappedPeriod
import com.novamusic.player.wrapped.WrappedShareCardType
import com.novamusic.player.wrapped.WrappedSummaryStats
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

// ─────────────────────────────────────────────────────────────────────────────
// CHAPTER 01 — WELCOME: Monumental opening poster with breathing soundwave arcs
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ChapterWelcome(
    stats: WrappedSummaryStats,
    displayName: String,
    isActive: Boolean,
    replaySeed: Int,
    onAdvance: () -> Unit
) {
    val yearLabel = remember(stats.periodRange) { WrappedFormatter.extractYear(stats.periodRange) }
    var revealed by remember(replaySeed) { mutableStateOf(false) }
    LaunchedEffect(isActive, replaySeed) {
        if (isActive) revealed = true
    }

    val titleAlpha by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "welcome_alpha"
    )
    val titleOffsetY by animateFloatAsState(
        targetValue = if (revealed) 0f else 36f,
        animationSpec = tween(800, easing = FastOutSlowInEasing),
        label = "welcome_offset"
    )

    val pulseTransition = rememberInfiniteTransition(label = "welcome_wave")
    val wavePhase by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(6_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "welcome_wave_phase"
    )

    Box(modifier = Modifier.fillMaxSize()) {
        // Animated concentric soundwave rings + monumental year watermark
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.44f
            for (i in 0..4) {
                val p = (wavePhase + i * 0.2f) % 1f
                drawCircle(
                    color = NovaWrappedPalette.NovaRed.copy(alpha = (1f - p) * 0.24f),
                    radius = size.minDimension * (0.18f + p * 0.65f),
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.2f)
                )
            }
        }

        Text(
            text = yearLabel,
            style = MaterialTheme.typography.displayLarge.copy(
                fontSize = 148.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-6).sp
            ),
            color = Color.White.copy(alpha = 0.045f),
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = (-42).dp)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 24.dp)
                .graphicsLayer {
                    alpha = titleAlpha
                    translationY = titleOffsetY
                },
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = "NOVA MUSIC PRESENTS",
                    style = NovaMonoTelemetry.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.6.sp
                    ),
                    color = NovaWrappedPalette.NovaRedGlow
                )

                Text(
                    text = "NOVA\nWRAPPED\n$yearLabel",
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontSize = 54.sp,
                        lineHeight = 52.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-1.8).sp
                    ),
                    color = Color.White
                )

                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .width(56.dp)
                        .height(3.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(NovaWrappedPalette.NovaRed, NovaWrappedPalette.NovaRedGlow)
                            )
                        )
                )

                Spacer(modifier = Modifier.height(4.dp))

                val firstWord = displayName.trim().substringBefore(' ').ifBlank { "Listener" }
                Text(
                    text = "Ready to hear your story, $firstWord?",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 30.sp
                    ),
                    color = Color.White.copy(alpha = 0.90f)
                )
                Text(
                    text = "${stats.periodRange.subtitle} • Built from your real plays",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.58f)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onAdvance)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "TAP TO BEGIN",
                    style = NovaMonoTelemetry.copy(
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.2.sp
                    ),
                    color = Color.White.copy(alpha = 0.85f)
                )
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(NovaWrappedPalette.NovaRed),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Start Wrapped",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// CHAPTER 02 — TOTAL LISTENING TIME: Colossal animated typography & spotlight
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ChapterTotalTime(
    stats: WrappedSummaryStats,
    accountTotalMinutes: Long,
    isActive: Boolean,
    replaySeed: Int
) {
    var revealed by remember(replaySeed) { mutableStateOf(false) }
    LaunchedEffect(isActive, replaySeed) {
        if (isActive) revealed = true
    }

    val isSubMinute = stats.totalListeningMs < 60_000L
    val targetCount = if (isSubMinute) {
        max(1, (stats.totalListeningMs / 1_000L).toInt())
    } else {
        (stats.totalListeningMs / 60_000L).toInt()
    }
    val animatedCount by animateIntAsState(
        targetValue = if (revealed) targetCount else 0,
        animationSpec = tween(durationMillis = 1_100, easing = FastOutSlowInEasing),
        label = "total_time_count"
    )
    val animatedPlays by animateIntAsState(
        targetValue = if (revealed) stats.totalPlays else 0,
        animationSpec = tween(durationMillis = 950, easing = FastOutSlowInEasing),
        label = "total_plays_count"
    )
    val animatedTracks by animateIntAsState(
        targetValue = if (revealed) stats.uniqueTracks else 0,
        animationSpec = tween(durationMillis = 950, easing = FastOutSlowInEasing),
        label = "total_tracks_count"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChapterEyebrow(
                indexLabel = "02",
                title = "Total Listening Time",
                accentColor = NovaWrappedPalette.NovaRed
            )
            Text(
                text = "You stayed tuned in.",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.6).sp
                ),
                color = Color.White.copy(alpha = 0.85f)
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = WrappedFormatter.formatComma(animatedCount),
                style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = if (targetCount >= 10_000) 68.sp else 86.sp,
                    lineHeight = if (targetCount >= 10_000) 68.sp else 84.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-3.5).sp
                ),
                color = Color.White,
                maxLines = 1
            )
            Text(
                text = if (isSubMinute) "SECONDS OF MUSIC" else "MINUTES OF MUSIC",
                style = NovaMonoTelemetry.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.6.sp
                ),
                color = NovaWrappedPalette.NovaRedGlow
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "That equals ${WrappedFormatter.formatEquivalentHours(stats.totalListeningMs)} of real playback.",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Medium,
                    lineHeight = 24.sp
                ),
                color = Color.White.copy(alpha = 0.78f)
            )
        }

        // Borderless editorial micro-stat footer separated only by hairlines
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(NovaWrappedPalette.Hairline)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                EditorialMiniStat(label = "PLAYS", value = WrappedFormatter.formatComma(animatedPlays))
                EditorialMiniStat(label = "TRACKS", value = WrappedFormatter.formatComma(animatedTracks))
                EditorialMiniStat(
                    label = if (stats.periodRange.period == WrappedPeriod.ALL_TIME) "ACCOUNT MIN" else "ACTIVE DAYS",
                    value = if (stats.periodRange.period == WrappedPeriod.ALL_TIME && accountTotalMinutes > 0L) {
                        WrappedFormatter.formatComma(accountTotalMinutes)
                    } else {
                        "${stats.activeDaysCount}"
                    }
                )
            }
            if (accountTotalMinutes > 0L && stats.periodRange.period != WrappedPeriod.ALL_TIME) {
                Text(
                    text = "Lifetime account total: ${WrappedFormatter.formatComma(accountTotalMinutes)} min synced",
                    style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                    color = Color.White.copy(alpha = 0.48f)
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// CHAPTER 03 — TOP ARTISTS: Hero #1 spotlight + animated Top 5 ranking lineup
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ChapterTopArtists(
    stats: WrappedSummaryStats,
    isActive: Boolean,
    replaySeed: Int
) {
    val artists = remember(stats) {
        if (stats.topArtists.isNotEmpty()) stats.topArtists.take(5)
        else listOfNotNull(stats.topArtist)
    }
    var revealed by remember(replaySeed) { mutableStateOf(false) }
    LaunchedEffect(isActive, replaySeed) {
        if (isActive) revealed = true
    }

    val topOne = artists.firstOrNull()
    val maxMs = (topOne?.totalListeningMs ?: 1L).coerceAtLeast(1L)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        ChapterEyebrow(
            indexLabel = "03",
            title = "Top Artists",
            accentColor = NovaWrappedPalette.NovaRed
        )

        if (topOne == null) {
            IncompleteDataNotice(
                title = "No artist tags yet",
                message = "Play tracks with artist metadata and your Top 5 Artists lineup will light up here."
            )
        } else {
            // Monumental #1 Artist Hero Composition
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "01",
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontSize = 160.sp,
                        fontWeight = FontWeight.Black,
                        fontStyle = FontStyle.Italic
                    ),
                    color = NovaWrappedPalette.NovaRed.copy(alpha = 0.14f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = (-8).dp, y = (-20).dp)
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = 12.dp)
                ) {
                    LiquidGlassArtwork(
                        artworkUri = topOne.artworkUri.takeIf { it.isNotBlank() }?.let(Uri::parse),
                        contentDescription = topOne.name,
                        modifier = Modifier
                            .size(164.dp)
                            .border(2.dp, NovaWrappedPalette.NovaRed.copy(alpha = 0.72f), CircleShape),
                        shape = CircleShape,
                        shadowElevation = 28.dp,
                        glowTint = NovaWrappedPalette.NovaRed,
                        fallbackIcon = Icons.Rounded.Person
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = topOne.name,
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontWeight = FontWeight.Black,
                            fontSize = 30.sp,
                            letterSpacing = (-0.8).sp
                        ),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${topOne.sharePercent}% of your listening • ${WrappedFormatter.formatCompactDuration(topOne.totalListeningMs)} • ${topOne.playCount} plays",
                        style = NovaMonoTelemetry.copy(fontSize = 10.5.sp),
                        color = NovaWrappedPalette.NovaRedGlow,
                        textAlign = TextAlign.Center
                    )
                }
            }

            val runnersUp = artists.drop(1)
            if (runnersUp.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(NovaWrappedPalette.Hairline)
                )

                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    runnersUp.forEachIndexed { idx, artist ->
                        val fraction = (artist.totalListeningMs.toFloat() / maxMs.toFloat()).coerceIn(0.12f, 1f)
                        val animatedFraction by animateFloatAsState(
                            targetValue = if (revealed) fraction else 0f,
                            animationSpec = tween(
                                durationMillis = 700,
                                delayMillis = 120 * (idx + 1),
                                easing = FastOutSlowInEasing
                            ),
                            label = "artist_bar_$idx"
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "0${artist.rank}",
                                style = NovaMonoTelemetry.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Black
                                ),
                                color = NovaWrappedPalette.NovaRedGlow,
                                modifier = Modifier.width(26.dp)
                            )
                            LiquidGlassArtwork(
                                artworkUri = artist.artworkUri.takeIf { it.isNotBlank() }?.let(Uri::parse),
                                contentDescription = artist.name,
                                modifier = Modifier.size(46.dp),
                                shape = CircleShape,
                                shadowElevation = 6.dp,
                                fallbackIcon = Icons.Rounded.Person
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = artist.name,
                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "${WrappedFormatter.formatCompactDuration(artist.totalListeningMs)}",
                                        style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                                        color = Color.White.copy(alpha = 0.72f)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color.White.copy(alpha = 0.12f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(animatedFraction)
                                            .fillMaxHeight()
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(NovaWrappedPalette.NovaCrimson, NovaWrappedPalette.NovaRedGlow)
                                                )
                                            )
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

// ─────────────────────────────────────────────────────────────────────────────
// CHAPTER 04 — TOP TRACKS: Editorial #1 sleeve showcase + hairline ranked list
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ChapterTopTracks(
    stats: WrappedSummaryStats,
    isActive: Boolean,
    replaySeed: Int,
    onPlaySong: (Long) -> Unit
) {
    val tracks = stats.topSongs.take(5)
    var revealed by remember(replaySeed) { mutableStateOf(false) }
    LaunchedEffect(isActive, replaySeed) {
        if (isActive) revealed = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        ChapterEyebrow(
            indexLabel = "04",
            title = "Top Tracks",
            accentColor = NovaWrappedPalette.NovaRed
        )

        val anthem = tracks.firstOrNull()
        if (anthem == null) {
            IncompleteDataNotice(
                title = "Your anthem is waiting",
                message = "Listen to at least 30 seconds of a track to rank your most-played songs."
            )
        } else {
            // Layered Editorial Anthem Sleeve
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = anthem.songId > 0L) { onPlaySong(anthem.songId) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    LiquidGlassArtwork(
                        artworkUri = anthem.artworkUri.takeIf { it.isNotBlank() }?.let(Uri::parse),
                        contentDescription = anthem.title,
                        modifier = Modifier
                            .size(134.dp)
                            .rotate(-2f),
                        shape = RoundedCornerShape(18.dp),
                        shadowElevation = 24.dp,
                        glowTint = NovaWrappedPalette.NovaRed,
                        fallbackIcon = Icons.Rounded.MusicNote
                    )
                    if (anthem.songId > 0L) {
                        Box(
                            modifier = Modifier
                                .offset(x = 8.dp, y = 8.dp)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(NovaWrappedPalette.NovaRed),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Play ${anthem.title}",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "#1 ANTHEM",
                        style = NovaMonoTelemetry.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.6.sp
                        ),
                        color = NovaWrappedPalette.NovaRedGlow
                    )
                    Text(
                        text = anthem.title,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Black,
                            lineHeight = 27.sp
                        ),
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = anthem.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.70f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${anthem.playCount} plays • ${WrappedFormatter.formatCompactDuration(anthem.totalListeningMs)}",
                        style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                        color = Color.White.copy(alpha = 0.56f)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(NovaWrappedPalette.Hairline)
            )

            // Borderless editorial #2–#5 list
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tracks.drop(1).forEachIndexed { idx, song ->
                    val alpha by animateFloatAsState(
                        targetValue = if (revealed) 1f else 0f,
                        animationSpec = tween(500, delayMillis = 90 * (idx + 1)),
                        label = "track_alpha_$idx"
                    )
                    val tx by animateFloatAsState(
                        targetValue = if (revealed) 0f else 28f,
                        animationSpec = tween(500, delayMillis = 90 * (idx + 1), easing = FastOutSlowInEasing),
                        label = "track_tx_$idx"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                this.alpha = alpha
                                translationX = tx
                            }
                            .clickable(enabled = song.songId > 0L) { onPlaySong(song.songId) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "${song.rank}",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Black,
                                fontStyle = FontStyle.Italic
                            ),
                            color = Color.White.copy(alpha = 0.38f),
                            modifier = Modifier.width(24.dp),
                            textAlign = TextAlign.Center
                        )
                        LiquidGlassArtwork(
                            artworkUri = song.artworkUri.takeIf { it.isNotBlank() }?.let(Uri::parse),
                            contentDescription = song.title,
                            modifier = Modifier.size(52.dp),
                            shape = RoundedCornerShape(10.dp),
                            shadowElevation = 6.dp,
                            fallbackIcon = Icons.Rounded.MusicNote
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.62f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${song.playCount}x",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = NovaWrappedPalette.NovaRedGlow
                            )
                            Text(
                                text = WrappedFormatter.formatCompactDuration(song.totalListeningMs),
                                style = NovaMonoTelemetry.copy(fontSize = 9.5.sp),
                                color = Color.White.copy(alpha = 0.50f)
                            )
                        }
                    }
                    if (idx < tracks.drop(1).lastIndex) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 36.dp)
                                .height(0.6.dp)
                                .background(NovaWrappedPalette.Hairline)
                        )
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// CHAPTER 05 — MUSIC PERSONALITY: Unique archetype poster & animated motif
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ChapterPersonality(
    stats: WrappedSummaryStats,
    isActive: Boolean,
    replaySeed: Int
) {
    val persona = stats.personality
    val identity = remember(persona?.archetypeTitle) {
        WrappedVisualResolver.personalityIdentity(persona?.archetypeTitle)
    }
    var revealed by remember(replaySeed) { mutableStateOf(false) }
    LaunchedEffect(isActive, replaySeed) {
        if (isActive) revealed = true
    }
    val scale by animateFloatAsState(
        targetValue = if (revealed) 1f else 0.88f,
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "persona_scale"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 26.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        ChapterEyebrow(
            indexLabel = "05",
            title = "Music Personality",
            accentColor = identity.primary,
            modifier = Modifier.fillMaxWidth()
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .padding(vertical = 10.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
        ) {
            PersonalityEmblemCanvas(
                identity = identity,
                modifier = Modifier.size(190.dp)
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = persona?.badgeLabel ?: identity.shortCode,
                style = NovaMonoTelemetry.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.8.sp
                ),
                color = identity.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = persona?.archetypeTitle ?: "The Rhythm Purist",
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 36.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-1.1).sp
                ),
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = persona?.description ?: "Your listening habits are shaping a signature NOVA identity.",
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                color = Color.White.copy(alpha = 0.78f),
                textAlign = TextAlign.Center
            )
        }

        val highlights = persona?.highlights.orEmpty()
        if (highlights.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(identity.primary.copy(alpha = 0.35f))
                )
                highlights.take(3).forEach { line ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(identity.primary)
                        )
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.84f)
                        )
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// CHAPTER 06 — FAVORITE GENRES: Orbital proportional constellation + spectrum bars
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ChapterGenres(
    stats: WrappedSummaryStats,
    isActive: Boolean,
    replaySeed: Int
) {
    val genres = stats.topGenres.take(5)
    var revealed by remember(replaySeed) { mutableStateOf(false) }
    LaunchedEffect(isActive, replaySeed) {
        if (isActive) revealed = true
    }

    val breathe = rememberInfiniteTransition(label = "genre_breathe")
    val phase by breathe.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(5_500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "genre_phase"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChapterEyebrow(
                indexLabel = "06",
                title = "Favorite Genres",
                accentColor = NovaWrappedPalette.NovaRose
            )
            Text(
                text = if (genres.isNotEmpty()) "Your sonic palette." else "Mapping your sound.",
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.8).sp
                ),
                color = Color.White
            )
        }

        if (!stats.hasReliableGenres || genres.isEmpty()) {
            IncompleteDataNotice(
                title = "Genre tags are still light",
                message = "Some tracks in this period didn't include genre metadata. NOVA never guesses—your map will fill in as tagged music plays."
            )
            Spacer(modifier = Modifier.height(24.dp))
        } else {
            // Kinetic Orbital Constellation Canvas
            val palette = listOf(
                Color(0xFFFF1744),
                Color(0xFFFF4D6D),
                Color(0xFFD50032),
                Color(0xFFFF6B4A),
                Color(0xFF9C1640)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val anchors = listOf(
                        Offset(w * 0.50f, h * 0.48f),
                        Offset(w * 0.22f, h * 0.34f),
                        Offset(w * 0.78f, h * 0.36f),
                        Offset(w * 0.28f, h * 0.74f),
                        Offset(w * 0.74f, h * 0.72f)
                    )
                    val maxPct = genres.maxOf { it.percent }.coerceAtLeast(1)
                    genres.forEachIndexed { idx, genre ->
                        val anchor = anchors.getOrElse(idx) { anchors.first() }
                        val driftY = 6f * sin(phase * 2f * PI.toFloat() + idx * 1.3f)
                        val rel = (genre.percent.toFloat() / maxPct.toFloat()).coerceIn(0.32f, 1f)
                        val radius = (28f + rel * 58f) * density
                        val c = palette[idx % palette.size]
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(c.copy(alpha = 0.72f), c.copy(alpha = 0.16f)),
                                center = Offset(anchor.x, anchor.y + driftY),
                                radius = radius
                            ),
                            radius = radius,
                            center = Offset(anchor.x, anchor.y + driftY)
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.28f),
                            radius = radius,
                            center = Offset(anchor.x, anchor.y + driftY),
                            style = Stroke(width = 1.4f)
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "${genres.first().percent}%",
                        style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Black),
                        color = Color.White
                    )
                    Text(
                        text = genres.first().name.uppercase(),
                        style = NovaMonoTelemetry.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                        color = Color.White.copy(alpha = 0.90f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Razor-sharp animated spectrum bars
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                genres.forEachIndexed { idx, genre ->
                    val maxPct = genres.maxOf { it.percent }.coerceAtLeast(1)
                    val targetW = (genre.percent.toFloat() / maxPct.toFloat()).coerceIn(0.08f, 1f)
                    val barW by animateFloatAsState(
                        targetValue = if (revealed) targetW else 0f,
                        animationSpec = tween(750, delayMillis = 100 * idx, easing = FastOutSlowInEasing),
                        label = "genre_bar_$idx"
                    )
                    val c = palette[idx % palette.size]
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = genre.name,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                            Text(
                                text = "${genre.percent}%  •  ${WrappedFormatter.formatCompactDuration(genre.totalListeningMs)}",
                                style = NovaMonoTelemetry.copy(fontSize = 10.5.sp),
                                color = Color.White.copy(alpha = 0.72f)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(barW)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(
                                        Brush.horizontalGradient(listOf(c, Color.White.copy(alpha = 0.90f)))
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// CHAPTER 07 — LISTENING HABITS: 24-hour waveform skyline + peak day typography
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ChapterHabits(
    stats: WrappedSummaryStats,
    isActive: Boolean,
    replaySeed: Int
) {
    var revealed by remember(replaySeed) { mutableStateOf(false) }
    LaunchedEffect(isActive, replaySeed) {
        if (isActive) revealed = true
    }

    val barProgress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(900, easing = FastOutSlowInEasing),
        label = "habits_wave"
    )
    val completionPct = remember(stats) {
        if (stats.totalSessions > 0) ((stats.completedPlays * 100.0) / stats.totalSessions).roundToInt() else 0
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChapterEyebrow(
                indexLabel = "07",
                title = "Listening Habits",
                accentColor = NovaWrappedPalette.NovaRed
            )
            Text(
                text = stats.mostActiveDayLabel.ifBlank { "Every Day" }.uppercase(),
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-1.2).sp
                ),
                color = Color.White
            )
            Text(
                text = "Your loudest day • Peak at ${WrappedAnalyticsEngine.formatHourLabel(stats.peakHour)}",
                style = MaterialTheme.typography.bodyMedium,
                color = NovaWrappedPalette.NovaRedGlow
            )
        }

        // Full-bleed 24-hour glowing waveform skyline
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stats.peakWindowLabel.ifBlank { "24-HOUR RHYTHM" }.uppercase(),
                style = NovaMonoTelemetry.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                color = Color.White.copy(alpha = 0.62f)
            )
            val hours = if (stats.hourlyActivity.size == 24) {
                stats.hourlyActivity
            } else {
                emptyList()
            }
            if (hours.isNotEmpty()) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
                    val maxMs = (hours.maxOfOrNull { it.totalListeningMs } ?: 1L).coerceAtLeast(1L)
                    val gap = 5f * density
                    val barW = ((size.width - gap * 23f) / 24f).coerceAtLeast(2f)
                    hours.forEachIndexed { idx, stat ->
                        val frac = (stat.totalListeningMs.toFloat() / maxMs.toFloat()).coerceIn(0.06f, 1f)
                        val barH = size.height * frac * barProgress
                        val x = idx * (barW + gap)
                        val isPeak = idx == stats.peakHour
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colors = if (isPeak) {
                                    listOf(Color.White, NovaWrappedPalette.NovaRed)
                                } else {
                                    listOf(
                                        NovaWrappedPalette.NovaRedGlow.copy(alpha = 0.68f),
                                        NovaWrappedPalette.NovaCrimson.copy(alpha = 0.20f)
                                    )
                                }
                            ),
                            topLeft = Offset(x, size.height - barH),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf("12 AM", "6 AM", "12 PM", "6 PM", "11 PM").forEach { label ->
                        Text(
                            text = label,
                            style = NovaMonoTelemetry.copy(fontSize = 9.sp),
                            color = Color.White.copy(alpha = 0.48f)
                        )
                    }
                }
            } else {
                Text(
                    text = "Hourly breakdown will appear once more sessions are recorded in this period.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.56f)
                )
            }
        }

        // Typographic stats matrix separated cleanly by hairlines
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(NovaWrappedPalette.Hairline))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                EditorialMiniStat(label = "TOTAL PLAYS", value = WrappedFormatter.formatComma(stats.totalPlays))
                EditorialMiniStat(label = "COMPLETION", value = "$completionPct%")
                EditorialMiniStat(label = "BEST STREAK", value = "${stats.longestStreakDays}d")
            }
            if (stats.monthlyActivity.size >= 2) {
                Box(modifier = Modifier.fillMaxWidth().height(0.6.dp).background(NovaWrappedPalette.Hairline))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    val maxMonthMs = (stats.monthlyActivity.maxOfOrNull { it.totalListeningMs } ?: 1L).coerceAtLeast(1L)
                    stats.monthlyActivity.takeLast(6).forEach { m ->
                        val frac = (m.totalListeningMs.toFloat() / maxMonthMs.toFloat()).coerceIn(0.18f, 1f)
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.55f)
                                    .height((36 * frac * barProgress).dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(NovaWrappedPalette.NovaRed.copy(alpha = 0.78f))
                            )
                            Text(
                                text = m.shortLabel.uppercase(),
                                style = NovaMonoTelemetry.copy(fontSize = 8.5.sp),
                                color = Color.White.copy(alpha = 0.55f)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// CHAPTER 08 — FINAL SUMMARY: Collector's Poster + Share Card Selector
// (Strictly ZERO private account info — safe for Instagram Stories)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ChapterFinalSummary(
    stats: WrappedSummaryStats,
    selectedCard: WrappedShareCardType,
    isGeneratingImage: Boolean,
    onSelectCard: (WrappedShareCardType) -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onReplay: () -> Unit
) {
    val yearLabel = remember(stats.periodRange) { WrappedFormatter.extractYear(stats.periodRange) }
    val identity = remember(stats.personality?.archetypeTitle) {
        WrappedVisualResolver.personalityIdentity(stats.personality?.archetypeTitle)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ChapterEyebrow(
            indexLabel = "08",
            title = "Your Wrapped Poster",
            accentColor = NovaWrappedPalette.NovaRed
        )

        // Collector's Story Poster Preview (NO email / NO UID)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF140409), Color(0xFF07070C), Color(0xFF1C050C))
                    )
                )
                .border(1.dp, NovaWrappedPalette.NovaRed.copy(alpha = 0.42f), RoundedCornerShape(26.dp))
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "NOVA MUSIC",
                        style = NovaMonoTelemetry.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 2.sp
                        ),
                        color = NovaWrappedPalette.NovaRedGlow
                    )
                    Text(
                        text = "WRAPPED $yearLabel",
                        style = NovaMonoTelemetry.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                        color = Color.White.copy(alpha = 0.65f)
                    )
                }

                when (selectedCard) {
                    WrappedShareCardType.SUMMARY -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            LiquidGlassArtwork(
                                artworkUri = stats.primaryArtworkUri.takeIf { it.isNotBlank() }?.let(Uri::parse),
                                contentDescription = "Wrapped Artwork",
                                modifier = Modifier.size(72.dp),
                                shape = RoundedCornerShape(16.dp),
                                shadowElevation = 14.dp,
                                fallbackIcon = Icons.Rounded.GraphicEq
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stats.topArtist?.name ?: "Your Sound",
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = stats.topSongs.firstOrNull()?.title ?: "${stats.uniqueTracks} unique tracks",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Box(modifier = Modifier.fillMaxWidth().height(0.7.dp).background(NovaWrappedPalette.Hairline))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            EditorialMiniStat(
                                label = "MINUTES",
                                value = WrappedFormatter.formatComma(stats.totalListeningMs / 60_000L)
                            )
                            EditorialMiniStat(
                                label = "TOP GENRE",
                                value = stats.topGenres.firstOrNull()?.name ?: "Mixed"
                            )
                            EditorialMiniStat(
                                label = "STREAK",
                                value = "${stats.longestStreakDays}d"
                            )
                        }
                        Text(
                            text = stats.personality?.archetypeTitle ?: "The Rhythm Purist",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = NovaWrappedPalette.NovaRedGlow
                        )
                    }

                    WrappedShareCardType.TOP_ARTISTS -> {
                        val list = if (stats.topArtists.isNotEmpty()) stats.topArtists.take(5) else listOfNotNull(stats.topArtist)
                        list.forEachIndexed { idx, a ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "0${idx + 1}  ${a.name}",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = if (idx == 0) NovaWrappedPalette.NovaRedGlow else Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = WrappedFormatter.formatCompactDuration(a.totalListeningMs),
                                    style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                                    color = Color.White.copy(alpha = 0.65f)
                                )
                            }
                        }
                    }

                    WrappedShareCardType.TOP_TRACKS -> {
                        stats.topSongs.take(5).forEachIndexed { idx, s ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "0${idx + 1}  ${s.title}",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = if (idx == 0) NovaWrappedPalette.NovaRedGlow else Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${s.playCount}x",
                                    style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                                    color = Color.White.copy(alpha = 0.65f)
                                )
                            }
                        }
                    }

                    WrappedShareCardType.PERSONALITY -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            PersonalityEmblemCanvas(
                                identity = identity,
                                modifier = Modifier.size(64.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stats.personality?.badgeLabel ?: identity.shortCode,
                                    style = NovaMonoTelemetry.copy(fontSize = 9.5.sp, letterSpacing = 1.6.sp),
                                    color = identity.primary
                                )
                                Text(
                                    text = stats.personality?.archetypeTitle ?: "The Rhythm Purist",
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                                    color = Color.White
                                )
                            }
                        }
                        Text(
                            text = stats.personality?.description.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Card Style Selector Strip
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(WrappedShareCardType.entries) { cardType ->
                val active = selectedCard == cardType
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (active) NovaWrappedPalette.NovaRed
                            else Color.White.copy(alpha = 0.08f)
                        )
                        .clickable { onSelectCard(cardType) }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = cardType.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = Color.White
                    )
                }
            }
        }

        // Share & Save Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(NovaWrappedPalette.NovaRed, NovaWrappedPalette.NovaCrimson)
                        )
                    )
                    .clickable(enabled = !isGeneratingImage, onClick = onShare),
                contentAlignment = Alignment.Center
            ) {
                if (isGeneratingImage) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Share Story",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .height(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.10f))
                    .clickable(enabled = !isGeneratingImage, onClick = onSave)
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = "Save Poster",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Replay Wrapped
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onReplay)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Replay,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.70f),
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Replay Wrapped",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White.copy(alpha = 0.76f)
            )
        }
    }
}

@Composable
private fun EditorialMiniStat(
    label: String,
    value: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = NovaMonoTelemetry.copy(fontSize = 9.sp, letterSpacing = 1.2.sp),
            color = Color.White.copy(alpha = 0.56f),
            maxLines = 1
        )
    }
}

@Composable
private fun IncompleteDataNotice(
    title: String,
    message: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.GraphicEq,
            contentDescription = null,
            tint = NovaWrappedPalette.NovaRedGlow.copy(alpha = 0.75f),
            modifier = Modifier.size(42.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
            textAlign = TextAlign.Center
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.65f),
            textAlign = TextAlign.Center
        )
    }
}
