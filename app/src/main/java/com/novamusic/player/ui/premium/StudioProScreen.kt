package com.novamusic.player.ui.premium

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.WorkspacePremium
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.auth.SubscriptionTier
import com.novamusic.player.billing.StudioProPlan
import com.novamusic.player.billing.StudioProProductIds
import com.novamusic.player.premium.PremiumFeature
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LiquidGlassTopBar
import com.novamusic.player.ui.components.rememberNovaHaptic
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.ui.theme.NovaRedGlow
import com.novamusic.player.ui.theme.NovaRedPrimary
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun StudioProScreen(
    viewModel: StudioProViewModel,
    onBack: () -> Unit,
    onOpenAccount: () -> Unit,
    bottomContentPadding: Dp,
    highlightedFeature: PremiumFeature? = null
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val accessState by viewModel.accessState.collectAsStateWithLifecycle()
    val billingState by viewModel.billingState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findStudioProActivity() }
    val performHaptic = rememberNovaHaptic()

    var selectedProductId by remember { mutableStateOf(StudioProProductIds.ANNUAL) }

    LaunchedEffect(Unit) {
        viewModel.refreshProductsAndStatus()
    }

    val tier = accessState.tier
    val isFounder = tier == SubscriptionTier.FOUNDER_PRO
    val isPro = tier == SubscriptionTier.PRO
    val isActiveMembership = isPro || isFounder
    val isVerifying = authState.isRestoringPurchases || authState.verificationState.isVerifying
    val verificationState = authState.verificationState
    val navBarInsetBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val resolvedBottomPadding = maxOf(bottomContentPadding, navBarInsetBottom) + 32.dp
    val selectedPlan = billingState.plans.firstOrNull { it.productId == selectedProductId }
        ?: billingState.plans.firstOrNull()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = resolvedBottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "pro_topbar") {
            LiquidGlassTopBar(
                title = "NOVA Studio PRO",
                subtitle = "Studio audio engines & intelligent playback",
                leadingAction = {
                    LiquidGlassIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        size = 40.dp,
                        iconSize = 20.dp,
                        onClick = onBack
                    )
                }
            )
        }

        // Inline feedback banner (verification errors shown with exact classification)
        val verificationError = if (verificationState.isError && !isVerifying) {
            verificationState.message
        } else {
            null
        }
        val feedbackError = verificationError ?: billingState.errorMessage ?: authState.errorMessage
        val feedbackInfo = if (feedbackError.isNullOrBlank()) {
            billingState.statusMessage ?: authState.infoMessage
        } else {
            null
        }
        if (!feedbackError.isNullOrBlank() || !feedbackInfo.isNullOrBlank()) {
            item(key = "pro_feedback") {
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    val isError = !feedbackError.isNullOrBlank()
                    val msg = feedbackError ?: feedbackInfo.orEmpty()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                                else NovaRedPrimary.copy(alpha = 0.16f)
                            )
                            .border(
                                0.8.dp,
                                if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                                else NovaRedGlow.copy(alpha = 0.45f),
                                RoundedCornerShape(16.dp)
                            )
                            .clickable { viewModel.clearMessages() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = if (isError) MaterialTheme.colorScheme.error else NovaRedGlow,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Hero Membership Status Card
        item(key = "pro_hero") {
            val accent = if (isFounder) FounderGoldPrimary else NovaRedPrimary
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(30.dp),
                highlighted = true,
                accentTint = accent,
                elevation = 16.dp,
                contentPadding = PaddingValues(22.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    if (isFounder) listOf(FounderGoldPrimary, Color(0xFFB87914))
                                    else listOf(NovaRedPrimary, NovaRedGlow)
                                )
                            )
                            .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isFounder) Icons.Rounded.WorkspacePremium else Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = if (isFounder) Color(0xFF1A1200) else Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    if (isVerifying && !isActiveMembership) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = NovaRedGlow
                            )
                            Text(
                                text = "Verifying Studio PRO membership…",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        MembershipTierBadge(
                            tier = tier,
                            serverVerified = accessState.isServerVerified && !verificationState.isError
                        )
                    }

                    Text(
                        text = when {
                            isVerifying && !isActiveMembership -> "Checking Membership Status"
                            tier == SubscriptionTier.FOUNDER_PRO -> "Permanent Founder Access"
                            tier == SubscriptionTier.PRO -> "Studio PRO Is Active"
                            else -> "Unlock NOVA Studio PRO"
                        },
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    Text(
                        text = when {
                            isVerifying && !isActiveMembership ->
                                "Confirming your Google Play, PayPal, or admin-granted Studio PRO access…"
                            highlightedFeature != null && !accessState.isProActive ->
                                "${highlightedFeature.displayName} requires Studio PRO. Upgrade once on Google Play or link an existing membership to unlock every Studio audio engine."
                            else -> accessState.statusDescription
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    if (isPro && accessState.isPermanentPro) {
                        Text(
                            text = if (accessState.isPermanentManualPro) {
                                "Permanent access • Verified for your account"
                            } else {
                                "Lifetime access • Verified by NOVA Admin"
                            },
                            style = NovaMonoTelemetry.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = NovaRedGlow
                        )
                    } else if (isPro && accessState.expiresAtEpochMs != null) {
                        val expiryText = remember(accessState.expiresAtEpochMs) {
                            formatProDate(accessState.expiresAtEpochMs ?: 0L)
                        }
                        Text(
                            text = if (accessState.isAutoRenewing) {
                                "Renews on $expiryText"
                            } else {
                                "Access until $expiryText"
                            },
                            style = NovaMonoTelemetry.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = NovaRedGlow
                        )
                    }

                    if (!authState.isSignedIn) {
                        LiquidGlassButton(
                            onClick = {
                                performHaptic()
                                onOpenAccount()
                            },
                            highlighted = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Text(
                                text = "Sign in with Google to Link Membership",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }

        // Active Membership Details Card (replaces Google Play purchase UI for active PRO & Founder PRO)
        if (isActiveMembership) {
            item(key = "pro_active_membership") {
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(26.dp),
                    highlighted = true,
                    accentTint = if (isFounder) FounderGoldPrimary else NovaRedPrimary,
                    elevation = 10.dp,
                    contentPadding = PaddingValues(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Active Membership",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Access Source",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = accessState.sourceDisplayLabel,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isFounder) FounderGoldGlow else NovaRedGlow
                            )
                        }
                        if (accessState.isPermanentPro) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Duration",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Permanent • No expiry",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        } else if (accessState.expiresAtEpochMs != null) {
                            val expiryText = remember(accessState.expiresAtEpochMs) {
                                formatProDate(accessState.expiresAtEpochMs ?: 0L)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (accessState.isAutoRenewing) "Renews On" else "Valid Until",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = expiryText,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        if (accessState.isPlayBillingPro && !accessState.isPermanentPro) {
                            LiquidGlassButton(
                                onClick = {
                                    performHaptic()
                                    viewModel.openManageSubscriptions(context, accessState.productId)
                                },
                                highlighted = true,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(vertical = 13.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ManageAccounts,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Manage Subscription on Google Play",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.85f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        } else if (accessState.isPayPalPro) {
                            LiquidGlassButton(
                                onClick = {
                                    performHaptic()
                                    viewModel.openManagePayPalSubscription(context)
                                },
                                highlighted = true,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(vertical = 13.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ManageAccounts,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Manage Subscription on NOVA Website",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.85f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        LiquidGlassButton(
                            onClick = {
                                performHaptic()
                                viewModel.refreshMembership()
                            },
                            enabled = !isVerifying,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isVerifying) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = NovaRedGlow
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Restore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = if (isVerifying) "Refreshing Membership…" else "Refresh Membership",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        } else if (!isVerifying || !authState.isSignedIn) {
            // Subscription Plans (only shown when user does NOT have active Studio PRO / Founder PRO)
            item(key = "pro_plans") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Choose Your Plan",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    if (billingState.isLoadingProducts) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = NovaRedGlow
                            )
                            Spacer(modifier = Modifier.size(10.dp))
                            Text(
                                text = "Loading live prices from Google Play…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    billingState.plans.forEach { plan ->
                        PlanSelectionCard(
                            plan = plan,
                            selected = selectedProductId == plan.productId,
                            isCurrentPlan = false,
                            onClick = {
                                performHaptic()
                                selectedProductId = plan.productId
                            }
                        )
                    }

                    val busy = billingState.isPurchaseInFlight || billingState.isVerifyingPurchase
                    val canLaunchCheckout = authState.isSignedIn &&
                        selectedPlan != null &&
                        selectedPlan.isAvailableInPlayStore &&
                        !busy

                    LiquidGlassButton(
                        onClick = {
                            performHaptic()
                            if (!authState.isSignedIn) {
                                onOpenAccount()
                            } else if (activity != null && selectedPlan != null) {
                                viewModel.launchPurchase(activity, selectedPlan)
                            }
                        },
                        enabled = !busy && (!authState.isSignedIn || (selectedPlan?.isAvailableInPlayStore == true)),
                        highlighted = canLaunchCheckout || !authState.isSignedIn,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 14.dp)
                    ) {
                        if (busy) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                                Text(
                                    text = if (billingState.isVerifyingPurchase) {
                                        "Verifying with server…"
                                    } else {
                                        "Opening Google Play…"
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                            }
                        } else {
                            Text(
                                text = when {
                                    !authState.isSignedIn -> "Sign in with Google to Upgrade"
                                    canLaunchCheckout -> "Upgrade with Google Play • ${selectedPlan?.formattedPrice}"
                                    else -> "Pricing Available Once Play Billing Is Live"
                                },
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = if (canLaunchCheckout || !authState.isSignedIn) {
                                    Color.White
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    if (!billingState.hasLivePlayProducts && !billingState.isLoadingProducts) {
                        Text(
                            text = "Prices are fetched directly from Google Play Console (`${StudioProProductIds.MONTHLY}`, `${StudioProProductIds.ANNUAL}`, `${StudioProProductIds.LIFETIME}`). No placeholder prices are charged.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    LiquidGlassButton(
                        onClick = {
                            performHaptic()
                            viewModel.restorePurchases()
                        },
                        enabled = !billingState.isVerifyingPurchase && !isVerifying,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Restore Purchases",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Studio PRO Features Breakdown
        item(key = "pro_features_list") {
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(26.dp),
                elevation = 10.dp,
                contentPadding = PaddingValues(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = "Included in Studio PRO",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FeatureComparisonRow(
                        icon = Icons.Rounded.Waves,
                        title = "Reverb & Spatial Effects",
                        description = "Reverb Pro, 3D stereo widening & virtual surround",
                        unlocked = accessState.isProActive,
                        isFreeFeature = false
                    )
                    FeatureComparisonRow(
                        icon = Icons.Rounded.GraphicEq,
                        title = "Advanced Equalizer",
                        description = "Bass Boost, Virtualizer, Loudness, Preamp & Custom Presets",
                        unlocked = accessState.isProActive,
                        isFreeFeature = false
                    )
                    FeatureComparisonRow(
                        icon = Icons.Rounded.Shuffle,
                        title = "Smart Shuffle",
                        description = "Intelligent artist-balanced queue ordering",
                        unlocked = accessState.isProActive,
                        isFreeFeature = false
                    )
                    FeatureComparisonRow(
                        icon = Icons.Rounded.SwapHoriz,
                        title = "Smart Crossfade",
                        description = "Dual-deck equal-power overlapping transitions (1–12s)",
                        unlocked = accessState.isProActive,
                        isFreeFeature = false
                    )
                    FeatureComparisonRow(
                        icon = Icons.Rounded.Tune,
                        title = "Advanced Fade In / Fade Out",
                        description = "Per-track custom Fade In & Fade Out overrides",
                        unlocked = accessState.isProActive,
                        isFreeFeature = false
                    )
                    FeatureComparisonRow(
                        icon = Icons.Rounded.SurroundSound,
                        title = "Gapless Playback",
                        description = "Zero-gap album and live-set playback",
                        unlocked = accessState.isProActive,
                        isFreeFeature = false
                    )
                    FeatureComparisonRow(
                        icon = Icons.Rounded.SkipNext,
                        title = "Smart Silence Skip",
                        description = "Intelligent dead-air edge and gap trimming",
                        unlocked = accessState.isProActive,
                        isFreeFeature = false
                    )
                }
            }
        }

        // Always Free Guarantee Card
        item(key = "always_free_card") {
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(24.dp),
                elevation = 8.dp,
                contentPadding = PaddingValues(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Always Free for Everyone",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        FreeFeatureBadge()
                    }
                    FeatureComparisonRow(
                        icon = Icons.Rounded.QueryStats,
                        title = "Advanced Listening Statistics",
                        description = "Full listening analytics, top artists & Wrapped insights",
                        unlocked = true,
                        isFreeFeature = true
                    )
                    FeatureComparisonRow(
                        icon = Icons.Rounded.Palette,
                        title = "Premium Themes",
                        description = "All dark Liquid Glass themes, accents & appearances",
                        unlocked = true,
                        isFreeFeature = true
                    )
                    FeatureComparisonRow(
                        icon = Icons.Rounded.GraphicEq,
                        title = "Basic Player & Basic Equalizer",
                        description = "Standard playback, shuffle, repeat, band sliders & built-in presets",
                        unlocked = true,
                        isFreeFeature = true
                    )
                }
            }
        }

        item(key = "pro_security_note") {
            Text(
                text = "Memberships are verified on the server and linked to your Google account UID. " +
                    "If a subscription expires, your audio preferences remain safely saved and restore automatically when you resubscribe.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
        }
    }
}

@Composable
private fun PlanSelectionCard(
    plan: StudioProPlan,
    selected: Boolean,
    isCurrentPlan: Boolean,
    onClick: () -> Unit
) {
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        highlighted = selected || isCurrentPlan,
        accentTint = NovaRedPrimary,
        elevation = if (selected) 12.dp else 6.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = plan.interval.label,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val tag = if (isCurrentPlan) "ACTIVE" else plan.interval.badge
                    if (!tag.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(NovaRedPrimary.copy(alpha = 0.25f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = tag.uppercase(),
                                style = NovaMonoTelemetry.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                                color = NovaRedGlow
                            )
                        }
                    }
                }
                Text(
                    text = plan.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = plan.formattedPrice ?: "Play Store",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (plan.isAvailableInPlayStore) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (plan.isAvailableInPlayStore) {
                        if (plan.isSubscription) "per period" else "one-time"
                    } else {
                        "Unconfigured"
                    },
                    style = NovaMonoTelemetry.copy(fontSize = 9.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FeatureComparisonRow(
    icon: ImageVector,
    title: String,
    description: String,
    unlocked: Boolean,
    isFreeFeature: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(
                    when {
                        isFreeFeature -> Color(0xFF4ADE80).copy(alpha = 0.14f)
                        unlocked -> NovaRedPrimary.copy(alpha = 0.20f)
                        else -> Color.White.copy(alpha = 0.06f)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = when {
                    isFreeFeature -> Color(0xFF86EFAC)
                    unlocked -> NovaRedGlow
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = if (unlocked) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
            contentDescription = null,
            tint = when {
                isFreeFeature -> Color(0xFF86EFAC)
                unlocked -> NovaRedGlow
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
            },
            modifier = Modifier.size(18.dp)
        )
    }
}

private fun formatProDate(epochMs: Long): String {
    if (epochMs <= 0L) return "Unknown"
    return runCatching {
        DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(Date(epochMs))
    }.getOrDefault("Unknown")
}

private tailrec fun Context.findStudioProActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findStudioProActivity()
    else -> null
}
