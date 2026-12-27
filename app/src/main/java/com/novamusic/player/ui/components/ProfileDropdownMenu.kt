package com.novamusic.player.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil.compose.AsyncImage
import com.novamusic.player.auth.AuthUiState
import com.novamusic.player.auth.SubscriptionTier
import com.novamusic.player.ui.premium.FounderGoldGlow
import com.novamusic.player.ui.premium.FounderGoldPrimary
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.ui.theme.NovaRedGlow
import com.novamusic.player.ui.theme.NovaRedPrimary
import com.novamusic.player.ui.theme.NovaRedSecondary

data class ProfileMenuActions(
    val onViewProfile: () -> Unit,
    val onChangeProfile: () -> Unit,
    val onOpenStudioPro: () -> Unit,
    val onOpenListeningHistory: () -> Unit,
    val onOpenPlaylists: () -> Unit,
    val onOpenFavorites: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onOpenHelpSupport: () -> Unit,
    val onOpenPrivacy: () -> Unit,
    val onSignOut: () -> Unit,
    val onSignIn: () -> Unit
)

@Composable
fun ProfileAvatarMenuButton(
    authState: AuthUiState,
    actions: ProfileMenuActions,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    hasPendingUpdate: Boolean = false
) {
    val reducedMotion = LocalReducedMotion.current
    val performHaptic = rememberNovaHaptic()
    val density = LocalDensity.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val transitionState = remember { MutableTransitionState(false) }
    var showSignOutDialog by remember { mutableStateOf(false) }

    val pressScale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.88f
            transitionState.targetState -> 0.94f
            else -> 1f
        },
        animationSpec = if (reducedMotion) snap() else spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "profile_avatar_press_scale"
    )

    val isPremium = authState.isPremiumActive
    val profile = authState.userProfile
    val popupOffsetY = with(density) { (size + 8.dp).roundToPx() }

    val dismissMenu: () -> Unit = {
        transitionState.targetState = false
    }

    val invokeAndDismiss: (() -> Unit) -> Unit = { action ->
        performHaptic()
        transitionState.targetState = false
        action()
    }

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .size(size)
                .scale(pressScale)
                .clip(CircleShape)
                .background(
                    when {
                        isPremium -> Brush.linearGradient(listOf(NovaRedPrimary, NovaRedGlow))
                        profile != null -> Brush.linearGradient(
                            listOf(
                                Color(0xFF26262C),
                                NovaRedSecondary.copy(alpha = 0.42f)
                            )
                        )
                        else -> Brush.linearGradient(
                            listOf(
                                Color(0xCC1E1E22),
                                NovaRedSecondary.copy(alpha = 0.22f)
                            )
                        )
                    }
                )
                .border(
                    width = if (isPremium || transitionState.targetState) 1.5.dp else 0.9.dp,
                    brush = Brush.linearGradient(
                        colors = when {
                            isPremium -> listOf(NovaRedGlow, NovaRedPrimary, Color.White.copy(alpha = 0.45f))
                            transitionState.targetState -> listOf(Color.White.copy(alpha = 0.55f), NovaRedGlow.copy(alpha = 0.55f))
                            else -> listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.10f))
                        }
                    ),
                    shape = CircleShape
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = {
                        performHaptic()
                        transitionState.targetState = !transitionState.targetState
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (profile != null) {
                Text(
                    text = profile.initials,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    ),
                    color = Color.White,
                    maxLines = 1
                )
                if (!profile.photoUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = profile.photoUrl,
                        contentDescription = "Profile menu",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                    )
                }
            } else {
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = "Profile menu",
                    tint = Color.White,
                    modifier = Modifier.size(21.dp)
                )
            }
        }

        if (hasPendingUpdate) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(1.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(NovaRedGlow)
                    .border(1.5.dp, Color.Black.copy(alpha = 0.85f), CircleShape)
            )
        }

        if (transitionState.currentState || transitionState.targetState) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(x = 0, y = popupOffsetY),
                onDismissRequest = dismissMenu,
                properties = PopupProperties(
                    focusable = true,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = true,
                    clippingEnabled = true
                )
            ) {
                AnimatedVisibility(
                    visibleState = transitionState,
                    enter = if (reducedMotion) {
                        fadeIn(snap())
                    } else {
                        fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                            scaleIn(
                                initialScale = 0.88f,
                                transformOrigin = TransformOrigin(1f, 0f),
                                animationSpec = spring(
                                    dampingRatio = 0.84f,
                                    stiffness = Spring.StiffnessMedium
                                )
                            )
                    },
                    exit = if (reducedMotion) {
                        fadeOut(snap())
                    } else {
                        fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                            scaleOut(
                                targetScale = 0.92f,
                                transformOrigin = TransformOrigin(1f, 0f),
                                animationSpec = tween(140, easing = FastOutSlowInEasing)
                            )
                    }
                ) {
                    ProfileDropdownContent(
                        authState = authState,
                        hasPendingUpdate = hasPendingUpdate,
                        onViewProfile = { invokeAndDismiss(actions.onViewProfile) },
                        onChangeProfile = { invokeAndDismiss(actions.onChangeProfile) },
                        onOpenStudioPro = { invokeAndDismiss(actions.onOpenStudioPro) },
                        onOpenListeningHistory = { invokeAndDismiss(actions.onOpenListeningHistory) },
                        onOpenPlaylists = { invokeAndDismiss(actions.onOpenPlaylists) },
                        onOpenFavorites = { invokeAndDismiss(actions.onOpenFavorites) },
                        onOpenSettings = { invokeAndDismiss(actions.onOpenSettings) },
                        onOpenHelpSupport = { invokeAndDismiss(actions.onOpenHelpSupport) },
                        onOpenPrivacy = { invokeAndDismiss(actions.onOpenPrivacy) },
                        onSignOutClick = {
                            performHaptic()
                            transitionState.targetState = false
                            showSignOutDialog = true
                        },
                        onSignInClick = { invokeAndDismiss(actions.onSignIn) }
                    )
                }
            }
        }
    }

    if (showSignOutDialog) {
        ProfileSignOutConfirmDialog(
            email = profile?.email.orEmpty(),
            onConfirm = {
                performHaptic()
                showSignOutDialog = false
                actions.onSignOut()
            },
            onDismiss = { showSignOutDialog = false }
        )
    }
}

@Composable
private fun ProfileDropdownContent(
    authState: AuthUiState,
    hasPendingUpdate: Boolean,
    onViewProfile: () -> Unit,
    onChangeProfile: () -> Unit,
    onOpenStudioPro: () -> Unit,
    onOpenListeningHistory: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelpSupport: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onSignOutClick: () -> Unit,
    onSignInClick: () -> Unit
) {
    val profile = authState.userProfile
    val isSignedIn = authState.isSignedIn
    val effectiveTier = authState.effectiveTier
    val isFounder = effectiveTier == SubscriptionTier.FOUNDER_PRO
    val isPremium = effectiveTier.isPaidOrFounder

    LiquidGlassSurface(
        modifier = Modifier
            .widthIn(min = 248.dp, max = 282.dp)
            .heightIn(max = 560.dp),
        shape = RoundedCornerShape(24.dp),
        opaqueSurface = true,
        highlighted = isPremium,
        accentTint = when (effectiveTier) {
            SubscriptionTier.FOUNDER_PRO -> FounderGoldPrimary
            SubscriptionTier.PRO -> NovaRedPrimary
            SubscriptionTier.FREE -> null
        },
        elevation = 22.dp,
        contentPadding = PaddingValues(vertical = 10.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            // Mini account header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = if (isSignedIn) onViewProfile else onSignInClick)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                MiniMenuAvatar(
                    photoUrl = profile?.photoUrl,
                    initials = profile?.initials,
                    isPremium = isPremium
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile?.safeDisplayName ?: "NOVA Listener",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = profile?.email?.takeIf { it.isNotBlank() } ?: "Sign in with Google",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            when (effectiveTier) {
                                SubscriptionTier.FOUNDER_PRO -> FounderGoldPrimary.copy(alpha = 0.28f)
                                SubscriptionTier.PRO -> NovaRedPrimary.copy(alpha = 0.28f)
                                SubscriptionTier.FREE -> Color.White.copy(alpha = 0.08f)
                            }
                        )
                        .border(
                            width = 0.7.dp,
                            color = when (effectiveTier) {
                                SubscriptionTier.FOUNDER_PRO -> FounderGoldPrimary.copy(alpha = 0.78f)
                                SubscriptionTier.PRO -> NovaRedGlow.copy(alpha = 0.65f)
                                SubscriptionTier.FREE -> Color.White.copy(alpha = 0.14f)
                            },
                            shape = RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = when (effectiveTier) {
                            SubscriptionTier.FOUNDER_PRO -> "FOUNDER"
                            SubscriptionTier.PRO -> "PRO"
                            SubscriptionTier.FREE -> "FREE"
                        },
                        style = NovaMonoTelemetry.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                        color = when (effectiveTier) {
                            SubscriptionTier.FOUNDER_PRO -> FounderGoldGlow
                            SubscriptionTier.PRO -> Color.White
                            SubscriptionTier.FREE -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            MenuSectionDivider()

            // Section 1: Account
            MenuSectionLabel(title = "ACCOUNT")
            MenuActionRow(
                icon = Icons.Rounded.Person,
                label = "View Profile",
                onClick = onViewProfile
            )
            MenuActionRow(
                icon = Icons.Rounded.Edit,
                label = "Change Profile",
                onClick = onChangeProfile
            )

            MenuSectionDivider()

            // Section 2: Your NOVA MUSIC
            MenuSectionLabel(title = "YOUR NOVA MUSIC")
            MenuActionRow(
                icon = Icons.Rounded.AutoAwesome,
                label = if (isFounder) "FOUNDER PRO" else if (isPremium) "Studio PRO" else "Upgrade to Studio PRO",
                iconTint = when {
                    isFounder -> FounderGoldGlow
                    isPremium -> NovaRedGlow
                    else -> null
                },
                trailingBadge = when (effectiveTier) {
                    SubscriptionTier.FOUNDER_PRO -> "FOUNDER"
                    SubscriptionTier.PRO -> "ACTIVE"
                    SubscriptionTier.FREE -> "PRO"
                },
                trailingBadgeAccent = true,
                onClick = onOpenStudioPro
            )
            MenuActionRow(
                icon = Icons.Rounded.History,
                label = "Listening History",
                onClick = onOpenListeningHistory
            )
            MenuActionRow(
                icon = Icons.Rounded.QueueMusic,
                label = "Your Playlists",
                onClick = onOpenPlaylists
            )
            MenuActionRow(
                icon = Icons.Rounded.Favorite,
                label = "Favorites",
                onClick = onOpenFavorites
            )

            MenuSectionDivider()

            // Section 3: Application
            MenuSectionLabel(title = "APPLICATION")
            MenuActionRow(
                icon = Icons.Rounded.Settings,
                label = "Settings",
                showUpdateDot = hasPendingUpdate,
                onClick = onOpenSettings
            )
            MenuActionRow(
                icon = Icons.AutoMirrored.Rounded.HelpOutline,
                label = "Help & Support",
                onClick = onOpenHelpSupport
            )
            MenuActionRow(
                icon = Icons.Rounded.Policy,
                label = "Privacy",
                onClick = onOpenPrivacy
            )

            MenuSectionDivider()

            // Section 4: Account Actions
            MenuSectionLabel(title = "ACCOUNT ACTIONS")
            if (isSignedIn) {
                MenuActionRow(
                    icon = Icons.AutoMirrored.Rounded.Logout,
                    label = "Sign Out",
                    labelColor = NovaRedGlow,
                    iconTint = NovaRedGlow,
                    showChevron = false,
                    onClick = onSignOutClick
                )
            } else {
                MenuActionRow(
                    icon = Icons.AutoMirrored.Rounded.Login,
                    label = "Continue with Google",
                    labelColor = Color.White,
                    iconTint = NovaRedGlow,
                    onClick = onSignInClick
                )
            }
        }
    }
}

@Composable
private fun MiniMenuAvatar(
    photoUrl: String?,
    initials: String?,
    isPremium: Boolean
) {
    val novaColors = LocalNovaColors.current
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(
                if (isPremium) Brush.linearGradient(listOf(NovaRedPrimary, NovaRedGlow))
                else Brush.linearGradient(listOf(novaColors.recessedSurface, Color.White.copy(alpha = 0.14f)))
            )
            .border(
                width = if (isPremium) 1.2.dp else 0.8.dp,
                color = if (isPremium) NovaRedGlow.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.22f),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (!initials.isNullOrBlank()) {
            Text(
                text = initials,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                ),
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
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun MenuSectionLabel(title: String) {
    Text(
        text = title,
        style = NovaMonoTelemetry.copy(
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 3.dp)
    )
}

@Composable
private fun MenuSectionDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
        thickness = 0.6.dp,
        color = Color.White.copy(alpha = 0.09f)
    )
}

@Composable
private fun MenuActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    labelColor: Color? = null,
    iconTint: Color? = null,
    trailingBadge: String? = null,
    trailingBadgeAccent: Boolean = false,
    showUpdateDot: Boolean = false,
    showChevron: Boolean = true
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val resolvedBg = if (isPressed) {
        Color.White.copy(alpha = 0.09f)
    } else {
        Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(resolvedBg)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 9.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint ?: MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = labelColor ?: MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (showUpdateDot) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(NovaRedGlow)
            )
        }
        if (trailingBadge != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(
                        if (trailingBadgeAccent) NovaRedPrimary.copy(alpha = 0.24f)
                        else Color.White.copy(alpha = 0.08f)
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = trailingBadge,
                    style = NovaMonoTelemetry.copy(fontSize = 8.5.sp, fontWeight = FontWeight.Bold),
                    color = if (trailingBadgeAccent) NovaRedGlow else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun ProfileSignOutConfirmDialog(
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
                opaqueSurface = true,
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
