package com.novamusic.player.ui.premium

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novamusic.player.auth.SubscriptionTier
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.ui.theme.NovaRedGlow
import com.novamusic.player.ui.theme.NovaRedPrimary

val FounderGoldPrimary = Color(0xFFF5B942)
val FounderGoldGlow = Color(0xFFFFD980)

/**
 * Reusable membership badge displaying FREE, STUDIO PRO, or the distinctive gold FOUNDER PRO badge.
 */
@Composable
fun MembershipTierBadge(
    tier: SubscriptionTier,
    modifier: Modifier = Modifier,
    serverVerified: Boolean = true,
    compact: Boolean = false
) {
    val bgBrush = when (tier) {
        SubscriptionTier.FOUNDER_PRO -> Brush.horizontalGradient(
            listOf(FounderGoldPrimary.copy(alpha = 0.28f), FounderGoldGlow.copy(alpha = 0.16f))
        )
        SubscriptionTier.PRO -> Brush.horizontalGradient(
            listOf(NovaRedPrimary.copy(alpha = 0.30f), NovaRedGlow.copy(alpha = 0.18f))
        )
        SubscriptionTier.FREE -> Brush.horizontalGradient(
            listOf(Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.05f))
        )
    }
    val borderColor = when (tier) {
        SubscriptionTier.FOUNDER_PRO -> FounderGoldPrimary.copy(alpha = 0.80f)
        SubscriptionTier.PRO -> NovaRedPrimary.copy(alpha = 0.72f)
        SubscriptionTier.FREE -> Color.White.copy(alpha = 0.16f)
    }
    val contentTint = when (tier) {
        SubscriptionTier.FOUNDER_PRO -> FounderGoldGlow
        SubscriptionTier.PRO -> NovaRedGlow
        SubscriptionTier.FREE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val textColor = when (tier) {
        SubscriptionTier.FOUNDER_PRO -> FounderGoldGlow
        SubscriptionTier.PRO -> Color.White
        SubscriptionTier.FREE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon = when (tier) {
        SubscriptionTier.FOUNDER_PRO -> Icons.Rounded.WorkspacePremium
        SubscriptionTier.PRO -> Icons.Rounded.AutoAwesome
        SubscriptionTier.FREE -> Icons.Rounded.Shield
    }
    val label = when (tier) {
        SubscriptionTier.FOUNDER_PRO -> "FOUNDER PRO"
        SubscriptionTier.PRO -> "STUDIO PRO"
        SubscriptionTier.FREE -> if (compact || serverVerified) "FREE" else "FREE (UNVERIFIED)"
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(if (compact) 8.dp else 10.dp))
            .background(bgBrush)
            .border(0.8.dp, borderColor, RoundedCornerShape(if (compact) 8.dp else 10.dp))
            .padding(
                horizontal = if (compact) 6.dp else 9.dp,
                vertical = if (compact) 2.5.dp else 4.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentTint,
            modifier = Modifier.size(if (compact) 10.dp else 12.dp)
        )
        Text(
            text = label,
            style = NovaMonoTelemetry.copy(
                fontSize = if (compact) 9.sp else 10.sp,
                fontWeight = FontWeight.Bold
            ),
            color = textColor,
            maxLines = 1
        )
    }
}

/**
 * Compact inline lock icon + PRO label placed beside locked Studio PRO features.
 * Tapping opens the Studio PRO upgrade screen without interrupting playback.
 */
@Composable
fun ProLockBadge(
    modifier: Modifier = Modifier,
    label: String = "PRO",
    onClick: (() -> Unit)? = null
) {
    val baseMod = modifier
        .clip(RoundedCornerShape(8.dp))
        .background(NovaRedPrimary.copy(alpha = 0.22f))
        .border(0.7.dp, NovaRedGlow.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
    val clickableMod = if (onClick != null) baseMod.clickable(onClick = onClick) else baseMod

    Row(
        modifier = clickableMod.padding(horizontal = 6.dp, vertical = 2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = "Requires Studio PRO",
            tint = NovaRedGlow,
            modifier = Modifier.size(10.dp)
        )
        Text(
            text = label,
            style = NovaMonoTelemetry.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
            color = Color.White,
            maxLines = 1
        )
    }
}

/**
 * Compact FREE badge used to highlight capabilities that remain free for everyone
 * (Advanced Listening Statistics & Premium Themes).
 */
@Composable
fun FreeFeatureBadge(
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF4ADE80).copy(alpha = 0.16f))
            .border(0.7.dp, Color(0xFF4ADE80).copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 2.5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "FREE",
            style = NovaMonoTelemetry.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
            color = Color(0xFF86EFAC),
            maxLines = 1
        )
    }
}

/**
 * Dark Liquid Glass entry card used inside Settings, Audio Effects, and Equalizer to promote
 * Studio PRO or display active Studio PRO / Founder PRO status.
 */
@Composable
fun StudioProStatusBanner(
    tier: SubscriptionTier,
    modifier: Modifier = Modifier,
    subtitleOverride: String? = null,
    onClick: () -> Unit
) {
    val isFounder = tier == SubscriptionTier.FOUNDER_PRO
    val isPro = tier == SubscriptionTier.PRO
    val accent = if (isFounder) FounderGoldPrimary else NovaRedPrimary

    LiquidGlassSurface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        highlighted = isFounder || !tier.isPaidOrFounder,
        accentTint = accent,
        elevation = if (isFounder) 14.dp else 10.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        onClick = onClick
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(
                        Brush.linearGradient(
                            colors = when {
                                isFounder -> listOf(FounderGoldPrimary.copy(alpha = 0.90f), Color(0xFFB87914))
                                isPro -> listOf(NovaRedPrimary.copy(alpha = 0.85f), NovaRedGlow.copy(alpha = 0.55f))
                                else -> listOf(NovaRedPrimary, NovaRedGlow.copy(alpha = 0.72f))
                            }
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isFounder) Icons.Rounded.WorkspacePremium else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = if (isFounder) Color(0xFF1A1200) else Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = when (tier) {
                            SubscriptionTier.FOUNDER_PRO -> "NOVA FOUNDER PRO"
                            SubscriptionTier.PRO -> "NOVA Studio PRO"
                            SubscriptionTier.FREE -> "Upgrade to Studio PRO"
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (tier.isPaidOrFounder) {
                        MembershipTierBadge(tier = tier, compact = true)
                    }
                }
                Text(
                    text = subtitleOverride ?: when (tier) {
                        SubscriptionTier.FOUNDER_PRO -> "Permanent access to every Studio PRO audio feature"
                        SubscriptionTier.PRO -> "All advanced audio engines & Smart features unlocked"
                        SubscriptionTier.FREE -> "Reverb, Spatial, Smart Crossfade, Gapless & Advanced EQ"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = if (isFounder) FounderGoldGlow else NovaRedGlow,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
