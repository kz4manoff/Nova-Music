package com.novamusic.player.ui.account

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import androidx.compose.ui.res.stringResource
import com.novamusic.player.R
import com.novamusic.player.auth.AccountProfile
import com.novamusic.player.auth.AuthUiState
import com.novamusic.player.auth.CloudSyncState
import com.novamusic.player.auth.CloudSyncStatus
import com.novamusic.player.auth.ListeningMinutesCalculator
import com.novamusic.player.auth.ListeningMinutesState
import com.novamusic.player.auth.RewardDurationFormatter
import com.novamusic.player.auth.RewardsUiState
import com.novamusic.player.auth.SubscriptionTier
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LiquidGlassTopBar
import com.novamusic.player.ui.components.LocalReducedMotion
import com.novamusic.player.ui.components.rememberNovaHaptic
import com.novamusic.player.ui.premium.FounderGoldGlow
import com.novamusic.player.ui.premium.FounderGoldPrimary
import com.novamusic.player.ui.premium.MembershipTierBadge
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.ui.theme.NovaRedGlow
import com.novamusic.player.ui.theme.NovaRedPrimary
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AccountScreen(
    viewModel: AccountViewModel,
    onBack: () -> Unit,
    bottomContentPadding: Dp,
    onOpenStudioPro: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val rewardsState by viewModel.rewardsState.collectAsStateWithLifecycle()
    val listeningMinutesState by viewModel.listeningMinutesState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val reducedMotion = LocalReducedMotion.current
    val performHaptic = rememberNovaHaptic()

    var showSignOutDialog by remember { mutableStateOf(false) }
    var uidCopied by remember { mutableStateOf(false) }
    var referralCopied by remember { mutableStateOf(false) }
    var giftCodeInput by remember { mutableStateOf("") }

    LaunchedEffect(uidCopied) {
        if (uidCopied) {
            delay(2_200L)
            uidCopied = false
        }
    }

    LaunchedEffect(referralCopied) {
        if (referralCopied) {
            delay(2_200L)
            referralCopied = false
        }
    }

    LaunchedEffect(rewardsState.redeem.successMessage) {
        if (!rewardsState.redeem.successMessage.isNullOrBlank()) {
            giftCodeInput = ""
        }
    }

    val navBarInsetBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val resolvedBottomPadding = maxOf(bottomContentPadding, navBarInsetBottom) + 32.dp

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = resolvedBottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "account_header") {
            LiquidGlassTopBar(
                title = if (uiState.isSignedIn) "Account" else "Sign In",
                subtitle = if (uiState.isSignedIn) {
                    "Google identity, subscription & private cloud sync"
                } else {
                    "Google-only secure sign-in for NOVA MUSIC"
                },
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

        // Inline error or confirmation feedback banner
        item(key = "account_feedback") {
            AnimatedVisibility(
                visible = uiState.errorMessage != null || uiState.infoMessage != null,
                enter = if (reducedMotion) fadeIn(snap()) else fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = if (reducedMotion) fadeOut(snap()) else fadeOut(tween(140)) + shrinkVertically(tween(180))
            ) {
                val isError = uiState.errorMessage != null
                val message = uiState.errorMessage ?: uiState.infoMessage.orEmpty()
                AccountFeedbackBanner(
                    message = message,
                    isError = isError,
                    onDismiss = { viewModel.clearMessages() },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }

        item(key = "account_main_content") {
            AnimatedContent(
                targetState = uiState.userProfile,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        (fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                            scaleIn(initialScale = 0.96f, animationSpec = tween(260))) togetherWith
                            (fadeOut(tween(180)) + scaleOut(targetScale = 0.98f, animationSpec = tween(180)))
                    }
                },
                label = "account_auth_transition"
            ) { profile ->
                if (profile == null) {
                    GoogleSignInContent(
                        uiState = uiState,
                        onContinueWithGoogle = {
                            performHaptic()
                            if (activity != null) {
                                viewModel.signInWithGoogle(activity)
                            }
                        },
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                } else {
                    SignedInAccountContent(
                        profile = profile,
                        uiState = uiState,
                        rewardsState = rewardsState,
                        listeningMinutesState = listeningMinutesState,
                        uidCopied = uidCopied,
                        referralCopied = referralCopied,
                        giftCodeInput = giftCodeInput,
                        onGiftCodeChange = { giftCodeInput = it.uppercase().take(40) },
                        onRedeemGiftCode = {
                            performHaptic()
                            viewModel.redeemGiftCode(giftCodeInput)
                        },
                        onCopyReferralLink = {
                            performHaptic()
                            val link = rewardsState.referral.inviteLink ?: return@SignedInAccountContent
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("NOVA MUSIC Invite Link", link))
                            referralCopied = true
                        },
                        onShareReferralLink = {
                            performHaptic()
                            viewModel.shareReferralLink(context)
                        },
                        onRefreshRewards = {
                            performHaptic()
                            viewModel.refreshRewards()
                        },
                        onOpenOfficialPro = {
                            performHaptic()
                            viewModel.openOfficialProPurchasePage(context)
                        },
                        onCopyUid = {
                            performHaptic()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Firebase UID", profile.uid))
                            uidCopied = true
                        },
                        onSyncNow = {
                            performHaptic()
                            viewModel.syncAccountDataNow()
                        },
                        onRetryListeningMinutes = {
                            performHaptic()
                            viewModel.retryListeningMinutesSync()
                        },
                        onManageSubscription = {
                            performHaptic()
                            if (uiState.isPremiumActive) {
                                val launchedExternal = viewModel.openManageSubscriptions(context)
                                if (!launchedExternal) {
                                    onOpenStudioPro()
                                }
                            } else {
                                viewModel.openOfficialProPurchasePage(context)
                            }
                        },
                        onRestorePurchases = {
                            performHaptic()
                            viewModel.restorePurchases()
                        },
                        onSignOutClick = {
                            performHaptic()
                            showSignOutDialog = true
                        },
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }

    if (showSignOutDialog) {
        SignOutConfirmDialog(
            email = uiState.userProfile?.email.orEmpty(),
            onConfirm = {
                performHaptic()
                showSignOutDialog = false
                viewModel.signOut()
            },
            onDismiss = { showSignOutDialog = false }
        )
    }
}

@Composable
private fun GoogleSignInContent(
    uiState: AuthUiState,
    onContinueWithGoogle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(30.dp),
            highlighted = true,
            accentTint = NovaRedPrimary,
            elevation = 14.dp,
            contentPadding = PaddingValues(24.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(NovaRedPrimary, NovaRedGlow))
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(34.dp)
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Your NOVA Account",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Sign in with Google to link your Studio Pro membership, sync your library preferences across devices, and keep your data private to your account.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                // Modern Google-Only Sign-In button
                ContinueWithGoogleButton(
                    loading = uiState.isLoading,
                    enabled = !uiState.isLoading,
                    onClick = onContinueWithGoogle,
                    modifier = Modifier.fillMaxWidth()
                )

                if (!uiState.isGoogleSignInConfigured) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(0.7.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = NovaRedGlow,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(16.dp)
                        )
                        Text(
                            text = "Firebase setup pending: enable Google Sign-In and register your app's SHA-1 fingerprint in Firebase Console to activate live sign-in.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Security & benefits summary
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            elevation = 8.dp,
            contentPadding = PaddingValues(18.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Included With Google Sign-In",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                AccountBenefitItem(
                    icon = Icons.Rounded.Shield,
                    title = "Verified Identity & Security",
                    description = "Powered by Firebase Authentication. No separate password to create or manage."
                )
                AccountBenefitItem(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "Account-Linked Studio Pro",
                    description = "Premium access is verified on the server and follows your Google account across devices."
                )
                AccountBenefitItem(
                    icon = Icons.Rounded.CloudDone,
                    title = "Private Cloud Sync",
                    description = "Securely backs up playlists, favorites, EQ presets, Studio Pro settings, and listening history."
                )
            }
        }
    }
}

@Composable
private fun SignedInAccountContent(
    profile: AccountProfile,
    uiState: AuthUiState,
    rewardsState: RewardsUiState,
    listeningMinutesState: ListeningMinutesState,
    uidCopied: Boolean,
    referralCopied: Boolean,
    giftCodeInput: String,
    onGiftCodeChange: (String) -> Unit,
    onRedeemGiftCode: () -> Unit,
    onCopyReferralLink: () -> Unit,
    onShareReferralLink: () -> Unit,
    onRefreshRewards: () -> Unit,
    onOpenOfficialPro: () -> Unit,
    onCopyUid: () -> Unit,
    onSyncNow: () -> Unit,
    onRetryListeningMinutes: () -> Unit,
    onManageSubscription: () -> Unit,
    onRestorePurchases: () -> Unit,
    onSignOutClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tier = uiState.effectiveTier
    val isFounder = tier == SubscriptionTier.FOUNDER_PRO
    val isPremium = tier.isPaidOrFounder
    val createdDateLabel = remember(profile.createdAtEpochMs) {
        formatAccountDate(profile.createdAtEpochMs)
    }
    val expiresDateLabel = remember(uiState.entitlement.expiresAtEpochMs) {
        uiState.entitlement.expiresAtEpochMs?.takeIf { it > 0L }?.let(::formatAccountDate)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Profile Card
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            highlighted = isPremium,
            accentTint = when {
                isFounder -> FounderGoldPrimary
                isPremium -> NovaRedPrimary
                else -> null
            },
            elevation = 12.dp,
            contentPadding = PaddingValues(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ProfileAvatar(
                        photoUrl = profile.photoUrl,
                        initials = profile.initials,
                        isPremium = isPremium
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = profile.safeDisplayName,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = profile.email.ifBlank { "Google Account" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        MembershipTierBadge(tier = tier, serverVerified = uiState.entitlement.isServerVerified)
                    }
                }

                // Account metadata rows (UID + Created date)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.24f))
                        .border(0.6.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onCopyUid),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Firebase UID",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = profile.uid,
                                style = NovaMonoTelemetry.copy(fontSize = 11.sp),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = if (uidCopied) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                            contentDescription = "Copy UID",
                            tint = if (uidCopied) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "Account Created",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = createdDateLabel,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (isPremium && expiresDateLabel != null) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "Renews / Expires",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = expiresDateLabel,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = NovaRedGlow
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.6.dp)
                            .background(Color.White.copy(alpha = 0.08f))
                    )

                    val listeningError = listeningMinutesState.errorMessage
                    val formattedMinutes = remember(listeningMinutesState.minutes) {
                        ListeningMinutesCalculator.formatTotalMinutes(listeningMinutesState.minutes)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (listeningError != null) {
                                    Modifier.clickable(onClick = onRetryListeningMinutes)
                                } else {
                                    Modifier
                                }
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.account_total_listening_minutes_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (listeningMinutesState.isLoading && listeningMinutesState.minutes == 0L) {
                                        stringResource(R.string.account_total_listening_minutes_loading)
                                    } else {
                                        formattedMinutes
                                    },
                                    style = NovaMonoTelemetry.copy(
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (listeningMinutesState.isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.6.dp,
                                        color = NovaRedGlow
                                    )
                                }
                            }
                            if (listeningError != null) {
                                Text(
                                    text = listeningError,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = NovaRedGlow,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = if (listeningError != null) Icons.Rounded.ErrorOutline else Icons.Rounded.History,
                            contentDescription = if (listeningError != null) "Retry listening minutes sync" else "Total listening minutes",
                            tint = if (listeningError != null) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Subscription & Studio Pro Membership
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            elevation = 8.dp,
            contentPadding = PaddingValues(18.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = if (isPremium) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(21.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (tier) {
                                SubscriptionTier.FOUNDER_PRO -> "FOUNDER PRO Active"
                                SubscriptionTier.PRO -> "Studio PRO Active"
                                SubscriptionTier.FREE -> "NOVA Free Plan"
                            },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = when (tier) {
                                SubscriptionTier.FOUNDER_PRO -> "Permanent Founder PRO entitlement verified for your Firebase UID"
                                SubscriptionTier.PRO -> "${uiState.entitlement.sourceDisplayLabel} • Verified for your Firebase UID"
                                SubscriptionTier.FREE -> "Entitlements are verified on the server by Google account UID"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!isFounder) {
                    val actionLabel = when {
                        !isPremium -> "Upgrade to Studio PRO"
                        uiState.entitlement.isPayPalPro -> "Manage Subscription on Website"
                        uiState.entitlement.isPlayBillingPro && !uiState.entitlement.isPermanentPro -> "Manage Subscription on Google Play"
                        else -> "View Studio PRO Membership"
                    }
                    LiquidGlassButton(
                        onClick = onManageSubscription,
                        highlighted = !isPremium,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ManageAccounts,
                                contentDescription = null,
                                tint = if (!isPremium) Color.White else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = if (!isPremium) Color.White else MaterialTheme.colorScheme.onSurface
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                tint = if (!isPremium) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                if (!isFounder && !isPremium) {
                    Text(
                        text = stringResource(id = R.string.rewards_upgrade_official_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Start
                    )
                }

                LiquidGlassButton(
                    onClick = onRestorePurchases,
                    enabled = !uiState.isRestoringPurchases,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (uiState.isRestoringPurchases) {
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
                            text = if (uiState.isRestoringPurchases) "Verifying…" else "Restore Purchases",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Welcome Trial Reward Status Card
        if (rewardsState.welcomeBannerMessage != null || rewardsState.welcome.claimed) {
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                highlighted = rewardsState.welcome.active,
                accentTint = NovaRedPrimary,
                elevation = 8.dp,
                contentPadding = PaddingValues(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = if (rewardsState.welcome.active) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(id = R.string.rewards_welcome_title),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = when {
                                    rewardsState.welcome.active ->
                                        RewardDurationFormatter.formatRemaining(rewardsState.welcome.remainingMs)
                                    rewardsState.welcomeBannerMessage != null ->
                                        rewardsState.welcomeBannerMessage
                                    else -> stringResource(id = R.string.rewards_welcome_expired)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (rewardsState.welcome.active) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (rewardsState.welcomeBannerMessage != null && rewardsState.welcome.active) {
                        Text(
                            text = rewardsState.welcomeBannerMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
                        )
                    }
                }
            }
        }

        // Invite Friends Card (Unique Referral Code + Link + Native Share)
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            elevation = 8.dp,
            contentPadding = PaddingValues(18.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        tint = NovaRedGlow,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(id = R.string.rewards_invite_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(id = R.string.rewards_invite_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (rewardsState.referral.invitedRewardActive) {
                    Text(
                        text = "${stringResource(id = R.string.rewards_invite_reward_active)} • ${RewardDurationFormatter.formatRemaining(rewardsState.referral.remainingMs)}",
                        style = NovaMonoTelemetry.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = NovaRedGlow
                    )
                }

                val codeText = rewardsState.referral.referralCode ?: "—"
                val linkText = rewardsState.referral.inviteLink
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(id = R.string.rewards_invite_code_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = codeText,
                            style = NovaMonoTelemetry.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (!linkText.isNullOrBlank()) {
                            Text(
                                text = linkText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (!linkText.isNullOrBlank()) {
                        LiquidGlassButton(
                            onClick = onCopyReferralLink,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = stringResource(
                                        id = if (referralCopied) R.string.rewards_invite_copied else R.string.rewards_invite_copy
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LiquidGlassButton(
                        onClick = onShareReferralLink,
                        enabled = !rewardsState.referral.inviteLink.isNullOrBlank(),
                        highlighted = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 11.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(id = R.string.rewards_invite_share),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White
                            )
                        }
                    }

                    LiquidGlassButton(
                        onClick = onRefreshRewards,
                        enabled = !rewardsState.isLoading,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Restore,
                            contentDescription = stringResource(id = R.string.rewards_refresh),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Redeem a Gift Code Card
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            elevation = 8.dp,
            contentPadding = PaddingValues(18.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CardGiftcard,
                        contentDescription = null,
                        tint = NovaRedGlow,
                        modifier = Modifier.size(21.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(id = R.string.rewards_redeem_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(id = R.string.rewards_redeem_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (rewardsState.redeem.active && rewardsState.redeem.remainingMs > 0L) {
                    Text(
                        text = "${rewardsState.redeem.lastLabel ?: "Gift Code"} • ${RewardDurationFormatter.formatRemaining(rewardsState.redeem.remainingMs)}",
                        style = NovaMonoTelemetry.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = NovaRedGlow
                    )
                }

                OutlinedTextField(
                    value = giftCodeInput,
                    onValueChange = onGiftCodeChange,
                    placeholder = {
                        Text(
                            text = stringResource(id = R.string.rewards_redeem_placeholder),
                            style = NovaMonoTelemetry.copy(fontSize = 13.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        )
                    },
                    singleLine = true,
                    enabled = !rewardsState.redeem.isSubmitting,
                    textStyle = NovaMonoTelemetry.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NovaRedGlow,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
                        cursorColor = NovaRedGlow
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                LiquidGlassButton(
                    onClick = onRedeemGiftCode,
                    enabled = giftCodeInput.trim().length >= 6 && !rewardsState.redeem.isSubmitting,
                    highlighted = giftCodeInput.trim().length >= 6,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (rewardsState.redeem.isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.CardGiftcard,
                                contentDescription = null,
                                tint = if (giftCodeInput.trim().length >= 6) Color.White else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Text(
                            text = stringResource(
                                id = if (rewardsState.redeem.isSubmitting) {
                                    R.string.rewards_redeem_submitting
                                } else {
                                    R.string.rewards_redeem_button
                                }
                            ),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (giftCodeInput.trim().length >= 6) Color.White else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                rewardsState.redeem.successMessage?.let { successMsg ->
                    Text(
                        text = successMsg,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = Color(0xFF69F0AE)
                    )
                }
                rewardsState.redeem.errorMessage?.let { errMsg ->
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = NovaRedGlow
                    )
                }
            }
        }

        // Official Website PRO Upgrade Button (for free & temporary trial users)
        if (!isFounder && (!isPremium || uiState.entitlement.isTemporaryReward)) {
            LiquidGlassButton(
                onClick = onOpenOfficialPro,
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
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = stringResource(id = R.string.rewards_upgrade_official_cta),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                }
            }
        }

        // Private Cloud Sync Card
        CloudSyncCard(
            syncState = uiState.syncState,
            onSyncNow = onSyncNow
        )

        // Secure Sign Out
        LiquidGlassButton(
            onClick = onSignOutClick,
            enabled = !uiState.isLoading,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 13.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                    contentDescription = null,
                    tint = NovaRedGlow,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Sign Out",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = NovaRedGlow
                )
            }
        }
    }
}

@Composable
private fun CloudSyncCard(
    syncState: CloudSyncState,
    onSyncNow: () -> Unit
) {
    val isSyncing = syncState.status == CloudSyncStatus.SYNCING
    val subtitleText = when (syncState.status) {
        CloudSyncStatus.SYNCING -> "Syncing private account data…"
        CloudSyncStatus.SYNCED -> if (syncState.lastSyncedEpochMs > 0L) {
            "Last synced ${formatSyncTime(syncState.lastSyncedEpochMs)}"
        } else {
            "Private cloud backup up to date"
        }
        CloudSyncStatus.ERROR -> syncState.errorMessage ?: "Sync unavailable"
        CloudSyncStatus.IDLE -> "Playlists, favorites, EQ, Studio Pro settings & history"
    }

    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        elevation = 8.dp,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (syncState.status == CloudSyncStatus.SYNCED) {
                        Icons.Rounded.CloudDone
                    } else {
                        Icons.Rounded.CloudSync
                    },
                    contentDescription = null,
                    tint = when (syncState.status) {
                        CloudSyncStatus.SYNCED -> NovaRedGlow
                        CloudSyncStatus.ERROR -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(21.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Private Cloud Sync",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (syncState.syncedSections.isNotEmpty()) {
                Text(
                    text = "Synced: ${syncState.syncedSections.joinToString(" • ")}",
                    style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                    color = NovaRedGlow
                )
            }

            LiquidGlassButton(
                onClick = onSyncNow,
                enabled = !isSyncing,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 11.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = NovaRedGlow
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = if (isSyncing) "Syncing…" else "Sync Now",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun ContinueWithGoogleButton(
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(54.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = if (enabled) 0.96f else 0.55f))
            .border(0.8.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.2.dp,
                    color = Color(0xFF1F1F1F)
                )
                Text(
                    text = "Signing in…",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = Color(0xFF1F1F1F)
                )
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GoogleLogoMark(modifier = Modifier.size(20.dp))
                Text(
                    text = "Continue with Google",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    ),
                    color = Color(0xFF1F1F1F)
                )
            }
        }
    }
}

@Composable
private fun GoogleLogoMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = size.minDimension * 0.18f
        val inset = stroke * 0.55f
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
        val topLeft = Offset(inset, inset)
        val style = Stroke(width = stroke, cap = StrokeCap.Butt)

        drawArc(
            color = Color(0xFFEA4335),
            startAngle = -140f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = style
        )
        drawArc(
            color = Color(0xFFFBBC05),
            startAngle = 140f,
            sweepAngle = 80f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = style
        )
        drawArc(
            color = Color(0xFF34A853),
            startAngle = 45f,
            sweepAngle = 95f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = style
        )
        drawArc(
            color = Color(0xFF4285F4),
            startAngle = -40f,
            sweepAngle = 85f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = style
        )
        drawLine(
            color = Color(0xFF4285F4),
            start = Offset(size.width * 0.5f, size.height * 0.5f),
            end = Offset(size.width - inset * 0.4f, size.height * 0.5f),
            strokeWidth = stroke * 0.92f
        )
    }
}

@Composable
private fun ProfileAvatar(
    photoUrl: String?,
    initials: String,
    isPremium: Boolean
) {
    val novaColors = LocalNovaColors.current
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(
                if (isPremium) Brush.linearGradient(listOf(NovaRedPrimary, NovaRedGlow))
                else Brush.linearGradient(listOf(novaColors.recessedSurface, Color.White.copy(alpha = 0.14f)))
            )
            .border(
                width = if (isPremium) 1.5.dp else 1.dp,
                color = if (isPremium) NovaRedGlow.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.22f),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = Color.White
        )
        if (!photoUrl.isNullOrBlank()) {
            AsyncImage(
                model = photoUrl,
                contentDescription = "Google profile picture",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        }
    }
}

@Composable
private fun MembershipStatusBadge(
    tier: SubscriptionTier,
    serverVerified: Boolean
) {
    MembershipTierBadge(tier = tier, serverVerified = serverVerified)
}

@Composable
private fun AccountBenefitItem(
    icon: ImageVector,
    title: String,
    description: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = NovaRedGlow,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AccountFeedbackBanner(
    message: String,
    isError: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                else NovaRedPrimary.copy(alpha = 0.18f)
            )
            .border(
                width = 0.8.dp,
                color = if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                else NovaRedPrimary.copy(alpha = 0.52f),
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onDismiss)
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
            text = message,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SignOutConfirmDialog(
    email: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        ) {
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                highlighted = true,
                accentTint = NovaRedPrimary,
                elevation = 20.dp,
                contentPadding = PaddingValues(22.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = "Sign Out?",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (email.isNotBlank()) {
                            "Sign out of $email? Local music files remain on your device, and Studio Pro Premium features lock until a verified Premium account signs back in."
                        } else {
                            "Local music files remain on your device, and Studio Pro Premium features lock until a verified Premium account signs back in."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LiquidGlassButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        LiquidGlassButton(
                            onClick = onConfirm,
                            highlighted = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Text(
                                text = "Sign Out",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatAccountDate(epochMs: Long): String {
    if (epochMs <= 0L) return "Unknown"
    return runCatching {
        DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(Date(epochMs))
    }.getOrDefault("Unknown")
}

private fun formatSyncTime(epochMs: Long): String {
    if (epochMs <= 0L) return "Never"
    return runCatching {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault())
            .format(Date(epochMs))
    }.getOrDefault("Recently")
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
