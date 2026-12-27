package com.novamusic.player.ui.account

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.novamusic.player.auth.AccountProfile
import com.novamusic.player.auth.ProfileArtistSummary
import com.novamusic.player.auth.ProfileListeningStats
import com.novamusic.player.auth.ProfilePlaylistSummary
import com.novamusic.player.auth.ProfileValidation
import com.novamusic.player.auth.SubscriptionTier
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LiquidGlassTopBar
import com.novamusic.player.ui.components.LocalReducedMotion
import com.novamusic.player.ui.components.rememberNovaHaptic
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
fun ViewProfileScreen(
    viewModel: AccountViewModel,
    onBack: () -> Unit,
    onOpenChangeProfile: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onOpenWrapped: () -> Unit,
    bottomContentPadding: Dp
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val stats by viewModel.profileStats.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val performHaptic = rememberNovaHaptic()
    val navBarInsetBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val resolvedBottomPadding = maxOf(bottomContentPadding, navBarInsetBottom) + 32.dp

    var uidCopied by remember { mutableStateOf(false) }
    LaunchedEffect(uidCopied) {
        if (uidCopied) {
            delay(2_200L)
            uidCopied = false
        }
    }

    val profile = uiState.userProfile
    val effectiveTier = uiState.effectiveTier
    val isPremium = effectiveTier.isPaidOrFounder

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = resolvedBottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "profile_topbar") {
            LiquidGlassTopBar(
                title = "Profile",
                subtitle = if (profile != null) {
                    "Your account, stats & favorites"
                } else {
                    "Listening stats & NOVA account"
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

        // Hero identity card
        item(key = "profile_hero") {
            ProfileHeroCard(
                profile = profile,
                tier = effectiveTier,
                isServerVerified = uiState.entitlement.isServerVerified,
                onEditProfile = {
                    performHaptic()
                    onOpenChangeProfile()
                },
                onOpenAccount = {
                    performHaptic()
                    onOpenAccount()
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Account Information (when signed in)
        if (profile != null) {
            item(key = "profile_account_info") {
                ProfileAccountInfoCard(
                    profile = profile,
                    isPremium = isPremium,
                    isServerVerified = uiState.entitlement.isServerVerified,
                    uidCopied = uidCopied,
                    onCopyUid = {
                        performHaptic()
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Firebase UID", profile.uid))
                        uidCopied = true
                    },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }

        // Real Listening Statistics
        item(key = "profile_stats") {
            ProfileListeningStatsCard(
                stats = stats,
                onOpenWrapped = {
                    performHaptic()
                    onOpenWrapped()
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Favorite Artists
        item(key = "profile_artists") {
            ProfileFavoriteArtistsSection(
                artists = stats.topArtists,
                onOpenArtist = { artistName ->
                    performHaptic()
                    onOpenArtist(artistName)
                }
            )
        }

        // Playlists
        item(key = "profile_playlists") {
            ProfilePlaylistsSection(
                playlists = stats.playlists,
                onOpenPlaylist = { playlistId ->
                    performHaptic()
                    onOpenPlaylist(playlistId)
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

@Composable
fun ChangeProfileScreen(
    viewModel: AccountViewModel,
    onBack: () -> Unit,
    bottomContentPadding: Dp
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val focusManager = LocalFocusManager.current
    val reducedMotion = LocalReducedMotion.current
    val performHaptic = rememberNovaHaptic()
    val navBarInsetBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val resolvedBottomPadding = maxOf(bottomContentPadding, navBarInsetBottom) + 32.dp

    val profile = uiState.userProfile
    val isPremium = uiState.isPremiumActive

    var draftName by rememberSaveable(profile?.uid) {
        mutableStateOf(profile?.displayName.orEmpty())
    }
    LaunchedEffect(profile?.displayName, profile?.uid) {
        if (profile != null && draftName.isBlank()) {
            draftName = profile.displayName
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            viewModel.updateProfilePhoto(uri)
        }
    }

    val nameValidationError = remember(draftName) {
        ProfileValidation.validateDisplayName(draftName)
    }
    val sanitizedDraft = remember(draftName) {
        ProfileValidation.sanitizeDisplayName(draftName)
    }
    val hasNameChange = profile != null && sanitizedDraft != profile.displayName.trim()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = resolvedBottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "change_profile_topbar") {
            LiquidGlassTopBar(
                title = "Change Profile",
                subtitle = if (profile != null) {
                    "Customize your display name & photo"
                } else {
                    "Sign in with Google to edit your profile"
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

        // Inline error or confirmation banner
        item(key = "change_profile_feedback") {
            AnimatedVisibility(
                visible = uiState.errorMessage != null || uiState.infoMessage != null,
                enter = if (reducedMotion) fadeIn(snap()) else fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = if (reducedMotion) fadeOut(snap()) else fadeOut(tween(140)) + shrinkVertically(tween(180))
            ) {
                val isError = uiState.errorMessage != null
                val message = uiState.errorMessage ?: uiState.infoMessage.orEmpty()
                ProfileFeedbackBanner(
                    message = message,
                    isError = isError,
                    onDismiss = { viewModel.clearMessages() },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }

        if (profile == null) {
            item(key = "change_profile_signed_out") {
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(26.dp),
                    highlighted = true,
                    accentTint = NovaRedPrimary,
                    elevation = 12.dp,
                    contentPadding = PaddingValues(24.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ProfileAvatarCircle(
                            photoUrl = null,
                            initials = null,
                            isPremium = false,
                            size = 76.dp
                        )
                        Text(
                            text = "Sign In Required",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Continue with your Google account to customize your display name, profile photo, and sync settings securely.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        LiquidGlassButton(
                            onClick = {
                                performHaptic()
                                if (activity != null) {
                                    viewModel.signInWithGoogle(activity)
                                }
                            },
                            enabled = !uiState.isLoading && activity != null,
                            highlighted = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Text(
                                text = if (uiState.isLoading) "Signing in…" else "Continue with Google",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White
                            )
                        }
                    }
                }
            }
        } else {
            // Avatar editor card
            item(key = "change_profile_avatar") {
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(26.dp),
                    highlighted = isPremium,
                    accentTint = if (isPremium) NovaRedPrimary else null,
                    elevation = 10.dp,
                    contentPadding = PaddingValues(20.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ProfileAvatarCircle(
                            photoUrl = profile.photoUrl,
                            initials = profile.initials,
                            isPremium = isPremium,
                            size = 92.dp
                        )
                        Text(
                            text = if (uiState.hasCustomPhoto) {
                                "Using custom NOVA photo"
                            } else {
                                "Using Google account photo"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            LiquidGlassButton(
                                onClick = {
                                    performHaptic()
                                    photoPickerLauncher.launch("image/*")
                                },
                                enabled = !uiState.isUpdatingProfile,
                                highlighted = true,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(vertical = 12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PhotoLibrary,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Choose Photo",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White
                                    )
                                }
                            }
                            if (uiState.hasCustomPhoto) {
                                LiquidGlassButton(
                                    onClick = {
                                        performHaptic()
                                        viewModel.removeCustomProfilePhoto()
                                    },
                                    enabled = !uiState.isUpdatingProfile,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(vertical = 12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Restore,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "Revert",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Display Name editor card
            item(key = "change_profile_name") {
                LiquidGlassSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(24.dp),
                    elevation = 8.dp,
                    contentPadding = PaddingValues(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Display Name",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        OutlinedTextField(
                            value = draftName,
                            onValueChange = { updated ->
                                if (updated.length <= ProfileValidation.MAX_DISPLAY_NAME_LENGTH) {
                                    draftName = updated
                                }
                            },
                            singleLine = true,
                            label = { Text("Name inside NOVA MUSIC") },
                            isError = nameValidationError != null && draftName.isNotEmpty(),
                            supportingText = {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = nameValidationError ?: "Saved to your Firebase account profile",
                                        color = if (nameValidationError != null && draftName.isNotEmpty()) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    Text(
                                        text = "${draftName.length}/${ProfileValidation.MAX_DISPLAY_NAME_LENGTH}",
                                        style = NovaMonoTelemetry.copy(fontSize = 10.sp)
                                    )
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    focusManager.clearFocus()
                                    if (hasNameChange && nameValidationError == null && !uiState.isUpdatingProfile) {
                                        viewModel.updateDisplayName(draftName)
                                    }
                                }
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = NovaRedGlow,
                                unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                                focusedLabelColor = NovaRedGlow,
                                cursorColor = NovaRedGlow,
                                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        LiquidGlassButton(
                            onClick = {
                                performHaptic()
                                focusManager.clearFocus()
                                viewModel.updateDisplayName(draftName)
                            },
                            enabled = hasNameChange && nameValidationError == null && !uiState.isUpdatingProfile,
                            highlighted = hasNameChange && nameValidationError == null,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (uiState.isUpdatingProfile) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = if (hasNameChange && nameValidationError == null) {
                                            Color.White
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = if (uiState.isUpdatingProfile) "Saving…" else "Save Display Name",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (hasNameChange && nameValidationError == null) {
                                        Color.White
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Refresh Google profile + Locked identity + Switch Google account
            item(key = "change_profile_identity") {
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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = NovaRedGlow,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Google Identity",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black.copy(alpha = 0.24f))
                                .border(0.6.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column {
                                Text(
                                    text = "Email (read-only)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = profile.email.ifBlank { "Google Account" },
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Column {
                                Text(
                                    text = "Firebase UID (locked)",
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
                            Text(
                                text = "Your Firebase UID never changes when editing your profile.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                            )
                        }

                        LiquidGlassButton(
                            onClick = {
                                performHaptic()
                                viewModel.refreshGoogleProfile()
                            },
                            enabled = !uiState.isUpdatingProfile && !uiState.isLoading,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Refresh Google Account Info",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        LiquidGlassButton(
                            onClick = {
                                performHaptic()
                                if (activity != null) {
                                    viewModel.switchGoogleAccount(activity)
                                }
                            },
                            enabled = !uiState.isLoading && !uiState.isUpdatingProfile && activity != null,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapHoriz,
                                    contentDescription = null,
                                    tint = NovaRedGlow,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (uiState.isLoading) "Switching…" else "Switch Google Account",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = NovaRedGlow
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileHeroCard(
    profile: AccountProfile?,
    tier: SubscriptionTier,
    isServerVerified: Boolean,
    onEditProfile: () -> Unit,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isPremium = tier.isPaidOrFounder
    val isFounder = tier == SubscriptionTier.FOUNDER_PRO
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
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
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ProfileAvatarCircle(
                    photoUrl = profile?.photoUrl,
                    initials = profile?.initials,
                    isPremium = isPremium,
                    size = 76.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile?.safeDisplayName ?: "NOVA Listener",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = profile?.email?.takeIf { it.isNotBlank() } ?: "Not signed in",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(7.dp))
                    MembershipTierBadge(
                        tier = tier,
                        serverVerified = isServerVerified
                    )
                }
            }

            if (profile != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LiquidGlassButton(
                        onClick = onEditProfile,
                        highlighted = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 11.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Change Profile",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White
                            )
                        }
                    }
                    LiquidGlassButton(
                        onClick = onOpenAccount,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 11.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ManageAccounts,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Account",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            } else {
                LiquidGlassButton(
                    onClick = onOpenAccount,
                    highlighted = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    Text(
                        text = "Continue with Google",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileAccountInfoCard(
    profile: AccountProfile,
    isPremium: Boolean,
    isServerVerified: Boolean,
    uidCopied: Boolean,
    onCopyUid: () -> Unit,
    modifier: Modifier = Modifier
) {
    val createdLabel = remember(profile.createdAtEpochMs) { formatProfileDate(profile.createdAtEpochMs) }
    val lastSignInLabel = remember(profile.lastSignInEpochMs) { formatProfileDate(profile.lastSignInEpochMs) }

    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        elevation = 8.dp,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Account Information",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onCopyUid)
                    .background(Color.Black.copy(alpha = 0.22f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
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
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Member Since",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = createdLabel,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Last Sign-In",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = lastSignInLabel,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Membership Status",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ProfileTierBadge(isPremium = isPremium, serverVerified = isServerVerified)
            }
        }
    }
}

@Composable
private fun ProfileListeningStatsCard(
    stats: ProfileListeningStats,
    onOpenWrapped: () -> Unit,
    modifier: Modifier = Modifier
) {
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        elevation = 8.dp,
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Listening Statistics",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "ALL TIME",
                    style = NovaMonoTelemetry.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                    color = NovaRedGlow
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ProfileStatTile(
                    label = "Total Time",
                    value = formatProfileListeningTime(stats.totalListeningMs),
                    modifier = Modifier.weight(1f)
                )
                ProfileStatTile(
                    label = "Plays",
                    value = stats.totalPlays.toString(),
                    modifier = Modifier.weight(1f)
                )
                ProfileStatTile(
                    label = "Tracks",
                    value = stats.uniqueTracks.toString(),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ProfileStatTile(
                    label = "Active Days",
                    value = stats.activeDaysCount.toString(),
                    modifier = Modifier.weight(1f)
                )
                ProfileStatTile(
                    label = "Favorites",
                    value = stats.favoriteCount.toString(),
                    modifier = Modifier.weight(1f)
                )
                ProfileStatTile(
                    label = "Playlists",
                    value = stats.playlistCount.toString(),
                    modifier = Modifier.weight(1f)
                )
            }

            LiquidGlassButton(
                onClick = onOpenWrapped,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 11.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = NovaRedGlow,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "View Full Listening History",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.24f))
            .border(0.6.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 11.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ProfileFavoriteArtistsSection(
    artists: List<ProfileArtistSummary>,
    onOpenArtist: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Favorite Artists",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        if (artists.isEmpty()) {
            LiquidGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(20.dp),
                elevation = 6.dp,
                contentPadding = PaddingValues(16.dp)
            ) {
                Text(
                    text = "Play music to discover your top favorite artists here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(artists, key = { it.name.lowercase() }) { artist ->
                    LiquidGlassSurface(
                        modifier = Modifier.width(126.dp),
                        shape = RoundedCornerShape(20.dp),
                        elevation = 6.dp,
                        onClick = { onOpenArtist(artist.name) },
                        contentPadding = PaddingValues(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.08f))
                                    .border(0.8.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(28.dp)
                                )
                                if (artist.artworkUri.isNotBlank()) {
                                    AsyncImage(
                                        model = artist.artworkUri,
                                        contentDescription = artist.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                    )
                                }
                            }
                            Text(
                                text = artist.name,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "${artist.playCount} plays",
                                style = NovaMonoTelemetry.copy(fontSize = 9.5.sp),
                                color = NovaRedGlow,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfilePlaylistsSection(
    playlists: List<ProfilePlaylistSummary>,
    onOpenPlaylist: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Your Playlists",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface
        )
        if (playlists.isEmpty()) {
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                elevation = 6.dp,
                contentPadding = PaddingValues(16.dp)
            ) {
                Text(
                    text = "Create playlists in NOVA MUSIC to see them listed on your profile.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                playlists.forEach { playlist ->
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        elevation = 6.dp,
                        onClick = { onOpenPlaylist(playlist.id) },
                        contentPadding = PaddingValues(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.08f))
                                    .border(0.6.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.QueueMusic,
                                    contentDescription = null,
                                    tint = NovaRedGlow,
                                    modifier = Modifier.size(22.dp)
                                )
                                if (!playlist.artworkUri.isNullOrBlank()) {
                                    AsyncImage(
                                        model = playlist.artworkUri,
                                        contentDescription = playlist.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(12.dp))
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = playlist.name,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (playlist.songCount == 1) "1 track" else "${playlist.songCount} tracks",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileAvatarCircle(
    photoUrl: String?,
    initials: String?,
    isPremium: Boolean,
    size: Dp
) {
    val novaColors = LocalNovaColors.current
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(
                if (isPremium) Brush.linearGradient(listOf(NovaRedPrimary, NovaRedGlow))
                else Brush.linearGradient(listOf(novaColors.recessedSurface, Color.White.copy(alpha = 0.14f)))
            )
            .border(
                width = if (isPremium) 1.8.dp else 1.dp,
                color = if (isPremium) NovaRedGlow.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.24f),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (!initials.isNullOrBlank()) {
            Text(
                text = initials,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = Color.White
            )
            if (!photoUrl.isNullOrBlank()) {
                AsyncImage(
                    model = photoUrl,
                    contentDescription = "Profile photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            }
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(size * 0.48f)
            )
        }
    }
}

@Composable
private fun ProfileTierBadge(
    isPremium: Boolean,
    serverVerified: Boolean
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (isPremium) NovaRedPrimary.copy(alpha = 0.28f)
                else Color.White.copy(alpha = 0.08f)
            )
            .border(
                width = 0.8.dp,
                color = if (isPremium) NovaRedPrimary.copy(alpha = 0.72f)
                else Color.White.copy(alpha = 0.16f),
                shape = RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = if (isPremium) Icons.Rounded.AutoAwesome else Icons.Rounded.Shield,
            contentDescription = null,
            tint = if (isPremium) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = if (isPremium) "PREMIUM" else if (serverVerified) "FREE PLAN" else "FREE",
            style = NovaMonoTelemetry.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
            color = if (isPremium) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ProfileFeedbackBanner(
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

private fun formatProfileDate(epochMs: Long): String {
    if (epochMs <= 0L) return "Unknown"
    return runCatching {
        DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(Date(epochMs))
    }.getOrDefault("Unknown")
}

private fun formatProfileListeningTime(totalMs: Long): String {
    if (totalMs <= 0L) return "0m"
    val totalMinutes = totalMs / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours >= 1L && minutes > 0L -> "${hours}h ${minutes}m"
        hours >= 1L -> "${hours}h"
        totalMinutes >= 1L -> "${totalMinutes}m"
        else -> "<1m"
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
