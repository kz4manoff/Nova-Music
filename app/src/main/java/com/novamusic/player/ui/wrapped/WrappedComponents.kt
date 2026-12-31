package com.novamusic.player.ui.wrapped

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novamusic.player.database.entities.WrappedSnapshotEntity
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.wrapped.WrappedPeriod
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-bleed GPU-light animated lighting backdrop reacting smoothly to the active chapter's mood.
 */
@Composable
fun WrappedAtmosphereBackdrop(
    atmosphere: ChapterAtmosphere,
    dynamicArtworkColor: Color,
    modifier: Modifier = Modifier
) {
    val primaryGlow by animateColorAsState(
        targetValue = lerp(atmosphere.primaryGlow, dynamicArtworkColor, 0.25f),
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "wrapped_primary_glow"
    )
    val secondaryGlow by animateColorAsState(
        targetValue = atmosphere.secondaryGlow,
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "wrapped_secondary_glow"
    )
    val deepTint by animateColorAsState(
        targetValue = atmosphere.deepTint,
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "wrapped_deep_tint"
    )

    val drift = rememberInfiniteTransition(label = "wrapped_drift")
    val phase by drift.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wrapped_phase"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val rad = phase * (2f * PI.toFloat())

        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    NovaWrappedPalette.Obsidian,
                    deepTint,
                    NovaWrappedPalette.Obsidian
                )
            )
        )

        val primaryCenter = Offset(
            x = w * (0.22f + 0.14f * cos(rad)),
            y = h * (0.20f + 0.08f * sin(rad))
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primaryGlow.copy(alpha = 0.34f), Color.Transparent),
                center = primaryCenter,
                radius = w * 0.92f
            ),
            radius = w * 0.92f,
            center = primaryCenter
        )

        val secondaryCenter = Offset(
            x = w * (0.82f - 0.12f * sin(rad)),
            y = h * (0.76f + 0.08f * cos(rad))
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(secondaryGlow.copy(alpha = 0.24f), Color.Transparent),
                center = secondaryCenter,
                radius = w * 0.85f
            ),
            radius = w * 0.85f,
            center = secondaryCenter
        )

        // Subtle atmospheric horizon line
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, primaryGlow.copy(alpha = 0.18f), Color.Transparent)
            ),
            start = Offset(0f, h * 0.86f),
            end = Offset(w, h * 0.86f),
            strokeWidth = 1f
        )
    }
}

/**
 * Slim cinematic story progress bar segments across the top edge.
 */
@Composable
fun WrappedStoryProgressBar(
    totalChapters: Int,
    currentChapter: Int,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        for (i in 0 until totalChapters) {
            val target = if (i <= currentChapter) 1f else 0f
            val fill by animateFloatAsState(
                targetValue = target,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
                label = "chapter_progress_$i"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.22f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fill)
                        .fillMaxHeight()
                        .background(
                            if (i == currentChapter) accentColor else Color.White.copy(alpha = 0.90f)
                        )
                )
            }
        }
    }
}

/**
 * Minimal tracked eyebrow label for editorial chapter hierarchy.
 */
@Composable
fun ChapterEyebrow(
    indexLabel: String,
    title: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accentColor)
        )
        Text(
            text = "$indexLabel  —  ${title.uppercase()}",
            style = NovaMonoTelemetry.copy(
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.6.sp
            ),
            color = Color.White.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Unique bespoke geometric emblem rendered via Compose Canvas for each Music Personality archetype.
 */
@Composable
fun PersonalityEmblemCanvas(
    identity: PersonalityVisualIdentity,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "persona_motif")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4_800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "persona_pulse"
    )

    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.42f
        val primary = identity.primary
        val secondary = identity.secondary

        // Soft core aura
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primary.copy(alpha = 0.45f), secondary.copy(alpha = 0.14f), Color.Transparent),
                center = Offset(cx, cy),
                radius = r * 1.45f
            ),
            radius = r * 1.45f,
            center = Offset(cx, cy)
        )

        when (identity.motif) {
            PersonalityMotif.CRESCENT_WAVES -> {
                for (i in 0..3) {
                    val rr = r * (0.48f + i * 0.19f + 0.03f * sin(pulse * 2 * PI.toFloat() + i))
                    drawArc(
                        color = if (i % 2 == 0) primary.copy(alpha = 0.85f - i * 0.16f) else Color.White.copy(alpha = 0.35f - i * 0.06f),
                        startAngle = -55f + pulse * 360f * 0.15f,
                        sweepAngle = 220f,
                        useCenter = false,
                        topLeft = Offset(cx - rr, cy - rr),
                        size = Size(rr * 2, rr * 2),
                        style = Stroke(width = if (i == 0) 6f else 3f, cap = StrokeCap.Round)
                    )
                }
                drawCircle(color = Color.White.copy(alpha = 0.9f), radius = r * 0.18f, center = Offset(cx - r * 0.1f, cy - r * 0.08f))
                drawCircle(color = identity.deepBg, radius = r * 0.16f, center = Offset(cx + r * 0.02f, cy - r * 0.14f))
            }

            PersonalityMotif.DAWN_HORIZON -> {
                for (i in 0..4) {
                    val rr = r * (0.35f + i * 0.18f)
                    drawArc(
                        color = lerp(primary, secondary, i / 4f).copy(alpha = 0.9f - i * 0.16f),
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(cx - rr, cy + r * 0.15f - rr),
                        size = Size(rr * 2, rr * 2),
                        style = Stroke(width = if (i == 0) 8f else 3.5f, cap = StrokeCap.Round)
                    )
                }
                drawLine(
                    color = Color.White.copy(alpha = 0.65f),
                    start = Offset(cx - r * 1.15f, cy + r * 0.15f),
                    end = Offset(cx + r * 1.15f, cy + r * 0.15f),
                    strokeWidth = 3f,
                    cap = StrokeCap.Round
                )
            }

            PersonalityMotif.DEVOTION_RINGS -> {
                for (i in 0..4) {
                    val wobble = 0.04f * sin(pulse * 2 * PI.toFloat() + i * 0.8f)
                    val rr = r * (0.28f + i * 0.18f + wobble)
                    drawCircle(
                        color = if (i == 0) primary else primary.copy(alpha = 0.72f - i * 0.13f),
                        radius = rr,
                        center = Offset(cx, cy),
                        style = if (i == 0) androidx.compose.ui.graphics.drawscope.Fill else Stroke(width = 3.5f)
                    )
                }
            }

            PersonalityMotif.SONAR_DEPTH -> {
                for (i in 0..3) {
                    val p = (pulse + i * 0.25f) % 1f
                    drawCircle(
                        color = primary.copy(alpha = (1f - p) * 0.78f),
                        radius = r * (0.2f + p * 0.95f),
                        center = Offset(cx, cy),
                        style = Stroke(width = 4f)
                    )
                }
                drawCircle(color = Color.White, radius = r * 0.12f, center = Offset(cx, cy))
            }

            PersonalityMotif.INFINITE_LOOP -> {
                val path = Path().apply {
                    val loopW = r * 0.92f
                    val loopH = r * 0.48f
                    moveTo(cx, cy)
                    cubicTo(cx - loopW * 0.5f, cy - loopH * 1.4f, cx - loopW * 1.25f, cy + loopH * 1.1f, cx, cy)
                    cubicTo(cx + loopW * 1.25f, cy - loopH * 1.1f, cx + loopW * 0.5f, cy + loopH * 1.4f, cx, cy)
                }
                drawPath(
                    path = path,
                    brush = Brush.linearGradient(listOf(primary, Color.White.copy(alpha = 0.9f), primary)),
                    style = Stroke(width = 9f, cap = StrokeCap.Round)
                )
            }

            PersonalityMotif.STAR_COMPASS -> {
                val points = 8
                val rot = pulse * 2f * PI.toFloat() * 0.12f
                for (i in 0 until points) {
                    val angle = rot + i * (2f * PI.toFloat() / points)
                    val len = if (i % 2 == 0) r * 1.05f else r * 0.58f
                    drawLine(
                        color = if (i % 2 == 0) primary else Color.White.copy(alpha = 0.55f),
                        start = Offset(cx, cy),
                        end = Offset(cx + cos(angle) * len, cy + sin(angle) * len),
                        strokeWidth = if (i % 2 == 0) 5f else 2.5f,
                        cap = StrokeCap.Round
                    )
                }
                drawCircle(color = Color.White, radius = r * 0.13f, center = Offset(cx, cy))
            }

            PersonalityMotif.PULSE_WAVE, PersonalityMotif.QUIET_HALO -> {
                val bars = 13
                val totalW = r * 1.9f
                val step = totalW / bars
                val startX = cx - totalW / 2f + step / 2f
                for (i in 0 until bars) {
                    val dist = kotlin.math.abs(i - (bars - 1) / 2f) / ((bars - 1) / 2f)
                    val base = (1f - dist * 0.72f)
                    val wave = 0.25f * sin(pulse * 2f * PI.toFloat() + i * 0.6f)
                    val barH = r * (0.28f + (base + wave).coerceAtLeast(0.15f) * 1.15f)
                    drawLine(
                        brush = Brush.verticalGradient(listOf(Color.White, primary)),
                        start = Offset(startX + i * step, cy - barH / 2f),
                        end = Offset(startX + i * step, cy + barH / 2f),
                        strokeWidth = step * 0.42f,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

/**
 * Clean overlay drawer for selecting Wrapped timeframe or archived yearly Firestore snapshots
 * without cluttering the full-bleed story canvas.
 */
@Composable
fun WrappedPeriodSelectorOverlay(
    selectedPeriod: WrappedPeriod,
    selectedSnapshotKey: String?,
    historicalSnapshots: List<WrappedSnapshotEntity>,
    onSelectPeriod: (WrappedPeriod) -> Unit,
    onSelectSnapshot: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.74f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp))
                .background(Color(0xFF0E0E14))
                .border(
                    width = 0.8.dp,
                    color = Color.White.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Recap Timeframe",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                    color = Color.White
                )
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            WrappedPeriod.entries.forEach { period ->
                val active = selectedSnapshotKey == null && selectedPeriod == period
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (active) NovaWrappedPalette.NovaRed.copy(alpha = 0.18f)
                            else Color.White.copy(alpha = 0.05f)
                        )
                        .clickable {
                            onSelectPeriod(period)
                            onDismiss()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarMonth,
                            contentDescription = null,
                            tint = if (active) NovaWrappedPalette.NovaRedGlow else Color.White.copy(alpha = 0.55f),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = period.shortLabel,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = Color.White
                        )
                    }
                    if (active) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Selected",
                            tint = NovaWrappedPalette.NovaRedGlow,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (historicalSnapshots.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "ARCHIVED SNAPSHOTS",
                    style = NovaMonoTelemetry.copy(fontSize = 10.sp, letterSpacing = 1.4.sp),
                    color = Color.White.copy(alpha = 0.54f)
                )
                historicalSnapshots.take(6).forEach { snap ->
                    val active = selectedSnapshotKey == snap.snapshotKey
                    val label = "${snap.period.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }} • ${snap.periodKey}"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (active) NovaWrappedPalette.NovaRed.copy(alpha = 0.16f)
                                else Color.White.copy(alpha = 0.04f)
                            )
                            .clickable {
                                onSelectSnapshot(if (active) null else snap.snapshotKey)
                                onDismiss()
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = if (active) NovaWrappedPalette.NovaRedGlow else Color.White.copy(alpha = 0.45f),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.90f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (active) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = NovaWrappedPalette.NovaRedGlow,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
