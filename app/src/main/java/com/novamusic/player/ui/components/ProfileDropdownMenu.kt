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
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import coil.compose.AsyncImage
import com.novamusic.player.auth.AuthUiState
import com.novamusic.player.auth.SubscriptionEntitlement
import com.novamusic.player.auth.SubscriptionTier
import com.novamusic.player.ui.premium.FounderGoldGlow
import com.novamusic.player.ui.premium.FounderGoldPrimary
import com.novamusic.player.ui.theme.LocalNovaColors
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.ui.theme.NovaRedGlow
import com.novamusic.player.ui.theme.NovaRedPrimary
import com.novamusic.player.ui.theme.NovaRedSecondary
import kotlin.math.roundToInt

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

internal enum class MembershipBadgeStatus(val label: String) {
    FOUNDER("FOUNDER"),
    ACTIVE("ACTIVE"),
    EXPIRED("EXPIRED"),
    FREE("FREE")
}

internal fun resolveMembershipBadgeStatus(
    authState: AuthUiState,
    nowEpochMs: Long = System.currentTimeMillis()
): MembershipBadgeStatus {
    val effectiveTier = if (authState.isSignedIn) {
        authState.entitlement.effectiveTierForUser(
            signedInUid = authState.userProfile?.uid,
            nowEpochMs = nowEpochMs
        )
    } else {
        SubscriptionTier.FREE
    }
    if (effectiveTier == SubscriptionTier.FOUNDER_PRO) return MembershipBadgeStatus.FOUNDER
    if (effectiveTier == SubscriptionTier.PRO) return MembershipBadgeStatus.ACTIVE

    val ent = authState.entitlement
    val statusLower = ent.status.trim().lowercase()
    val subStatusLower = ent.subscriptionStatus?.trim()?.lowercase().orEmpty()
    val isRevoked = statusLower == SubscriptionEntitlement.STATUS_REVOKED ||
        subStatusLower == SubscriptionEntitlement.STATUS_REVOKED
    val hasExpiredTimestamp = ent.expiresAtEpochMs?.let { it in 1L..nowEpochMs } == true

    if (
        authState.isSignedIn &&
        !isRevoked &&
        (statusLower == SubscriptionEntitlement.STATUS_EXPIRED ||
            subStatusLower == SubscriptionEntitlement.STATUS_EXPIRED ||
            (hasExpiredTimestamp && ent.source != SubscriptionEntitlement.SOURCE_NONE))
    ) {
        return MembershipBadgeStatus.EXPIRED
    }
    return MembershipBadgeStatus.FREE
}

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
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    var isDrawerMounted by remember { mutableStateOf(false) }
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

    val openDrawer: () -> Unit = {
        performHaptic()
        isDrawerMounted = true
        transitionState.targetState = true
    }

    val dismissDrawer: () -> Unit = {
        transitionState.targetState = false
    }

    val invokeAndDismiss: (() -> Unit) -> Unit = { action ->
        performHaptic()
        transitionState.targetState = false
        action()
    }

    LaunchedEffect(
        isDrawerMounted,
        transitionState.isIdle,
        transitionState.currentState,
        transitionState.targetState
    ) {
        if (
            isDrawerMounted &&
            transitionState.isIdle &&
            !transitionState.currentState &&
            !transitionState.targetState
        ) {
            isDrawerMounted = false
        }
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
                            transitionState.targetState -> listOf(
                                Color.White.copy(alpha = 0.55f),
                                NovaRedGlow.copy(alpha = 0.55f)
                            )
                            else -> listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.10f))
                        }
                    ),
                    shape = CircleShape
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = openDrawer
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
                        contentDescription = "Open account menu",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                    )
                }
            } else {
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = "Open account menu",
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
    }

    if (isDrawerMounted) {
        AccountSideDrawerOverlay(
            transitionState = transitionState,
            reducedMotion = reducedMotion,
            authState = authState,
            hasPendingUpdate = hasPendingUpdate,
            onDismiss = dismissDrawer,
            onViewProfile = { invokeAndDismiss(actions.onViewProfile) },
            onEditProfile = { invokeAndDismiss(actions.onChangeProfile) },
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
private fun AccountSideDrawerOverlay(
    transitionState: MutableTransitionState<Boolean>,
    reducedMotion: Boolean,
    authState: AuthUiState,
    hasPendingUpdate: Boolean,
    onDismiss: () -> Unit,
    onViewProfile: () -> Unit,
    onEditProfile: () -> Unit,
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
    val density = LocalDensity.current
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val dismissThresholdPx = remember(density) { with(density) { 88.dp.toPx() } }
    val settledDragOffset by animateFloatAsState(
        targetValue = dragOffsetPx,
        animationSpec = if (dragOffsetPx == 0f && !reducedMotion) {
            spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
        } else {
            snap()
        },
        label = "account_drawer_drag_offset"
    )

    LaunchedEffect(transitionState.targetState) {
        if (transitionState.targetState) {
            dragOffsetPx = 0f
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false
        )
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val drawerWidth = if (maxWidth >= 600.dp) {
                376.dp
            } else {
                (maxWidth * 0.84f).coerceIn(284.dp, 356.dp)
            }

            // Dark translucent scrim behind the drawer
            AnimatedVisibility(
                visibleState = transitionState,
                enter = if (reducedMotion) {
                    fadeIn(snap())
                } else {
                    fadeIn(tween(durationMillis = 240, easing = FastOutSlowInEasing))
                },
                exit = if (reducedMotion) {
                    fadeOut(snap())
                } else {
                    fadeOut(tween(durationMillis = 200, easing = FastOutSlowInEasing))
                },
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.64f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss
                        )
                )
            }

            // Right-side slide-out drawer panel
            AnimatedVisibility(
                visibleState = transitionState,
                enter = if (reducedMotion) {
                    fadeIn(snap())
                } else {
                    slideInHorizontally(
                        initialOffsetX = { fullWidth -> fullWidth },
                        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                    ) + fadeIn(tween(durationMillis = 200, easing = FastOutSlowInEasing))
                },
                exit = if (reducedMotion) {
                    fadeOut(snap())
                } else {
                    slideOutHorizontally(
                        targetOffsetX = { fullWidth -> fullWidth },
                        animationSpec = tween(durationMillis = 230, easing = FastOutSlowInEasing)
                    ) + fadeOut(tween(durationMillis = 180, easing = FastOutSlowInEasing))
                },
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                val drawerShape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
                Box(
                    modifier = Modifier
                        .width(drawerWidth)
                        .fillMaxHeight()
                        .offset { IntOffset(x = settledDragOffset.roundToInt().coerceAtLeast(0), y = 0) }
                        .draggable(
                            orientation = Orientation.Horizontal,
                            state = rememberDraggableState { delta ->
                                dragOffsetPx = (dragOffsetPx + delta).coerceAtLeast(0f)
                            },
                            onDragStopped = { velocity ->
                                if (dragOffsetPx > dismissThresholdPx || velocity > 900f) {
                                    onDismiss()
                                } else {
                                    dragOffsetPx = 0f
                                }
                            }
                        )
                        .clip(drawerShape)
                        .background(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color(0xF815151A),
                                    Color(0xFA0E0E12),
                                    Color(0xFC08080A)
                                )
                            )
                        )
                        .border(
                            width = 0.85.dp,
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.22f),
                                    Color.White.copy(alpha = 0.08f),
                                    Color.White.copy(alpha = 0.04f)
                                )
                            ),
                            shape = drawerShape
                        )
                        // Swallow taps inside the panel so they never dismiss via scrim
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    AccountDrawerContent(
                        authState = authState,
                        hasPendingUpdate = hasPendingUpdate,
                        onDismiss = onDismiss,
                        onViewProfile = onViewProfile,
                        onEditProfile = onEditProfile,
                        onOpenStudioPro = onOpenStudioPro,
                        onOpenListeningHistory = onOpenListeningHistory,
                        onOpenPlaylists = onOpenPlaylists,
                        onOpenFavorites = onOpenFavorites,
                        onOpenSettings = onOpenSettings,
                        onOpenHelpSupport = onOpenHelpSupport,
                        onOpenPrivacy = onOpenPrivacy,
                        onSignOutClick = onSignOutClick,
                        onSignInClick = onSignInClick
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountDrawerContent(
    authState: AuthUiState,
    hasPendingUpdate: Boolean,
    onDismiss: () -> Unit,
    onViewProfile: () -> Unit,
    onEditProfile: () -> Unit,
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
    val membershipStatus = resolveMembershipBadgeStatus(authState)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // A. ACCOUNT HEADER (fixed at top)
        AccountDrawerHeader(
            displayName = profile?.safeDisplayName ?: "NOVA Listener",
            email = profile?.email?.takeIf { it.isNotBlank() } ?: "Sign in with Google",
            photoUrl = profile?.photoUrl,
            initials = profile?.initials,
            effectiveTier = effectiveTier,
            isPremium = isPremium,
            onHeaderClick = if (isSignedIn) onViewProfile else onSignInClick,
            onCloseClick = onDismiss
        )

        DrawerSectionDivider()

        // Scrollable middle sections
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp)
        ) {
            // B. MY ACCOUNT
            DrawerSectionLabel(title = "MY ACCOUNT")
            DrawerActionRow(
                icon = Icons.Rounded.Person,
                label = "View Profile",
                onClick = onViewProfile
            )
            DrawerActionRow(
                icon = Icons.Rounded.Edit,
                label = "Edit Profile",
                onClick = onEditProfile
            )

            DrawerSectionDivider(verticalPadding = 8.dp)

            // C. MY MUSIC
            DrawerSectionLabel(title = "MY MUSIC")
            DrawerActionRow(
                icon = Icons.Rounded.History,
                label = "Listening History",
                onClick = onOpenListeningHistory
            )
            DrawerActionRow(
                icon = Icons.Rounded.QueueMusic,
                label = "My Playlists",
                onClick = onOpenPlaylists
            )
            DrawerActionRow(
                icon = Icons.Rounded.Favorite,
                label = "Favorites",
                onClick = onOpenFavorites
            )

            DrawerSectionDivider(verticalPadding = 8.dp)

            // D. MEMBERSHIP
            DrawerSectionLabel(title = "MEMBERSHIP")
            DrawerMembershipCard(
                isFounder = isFounder,
                status = membershipStatus,
                onClick = onOpenStudioPro
            )

            DrawerSectionDivider(verticalPadding = 8.dp)

            // E. PREFERENCES & SUPPORT
            DrawerSectionLabel(title = "PREFERENCES & SUPPORT")
            DrawerActionRow(
                icon = Icons.Rounded.Settings,
                label = "Settings",
                showUpdateDot = hasPendingUpdate,
                onClick = onOpenSettings
            )
            DrawerActionRow(
                icon = Icons.AutoMirrored.Rounded.HelpOutline,
                label = "Help & Support",
                onClick = onOpenHelpSupport
            )
            DrawerActionRow(
                icon = Icons.Rounded.Policy,
                label = "Privacy",
                onClick = onOpenPrivacy
            )
        }

        // F. ACCOUNT ACTIONS (pinned cleanly at bottom)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawLine(
                        color = Color.White.copy(alpha = 0.08f),
                        start = Offset(0f, 0f),
                        end = Offset(size.width, 0f),
                        strokeWidth = 1f
                    )
                }
                .background(Color.Black.copy(alpha = 0.24f))
                .padding(top = 6.dp, bottom = 12.dp)
        ) {
            DrawerSectionLabel(title = "ACCOUNT ACTIONS")
            if (isSignedIn) {
                DrawerActionRow(
                    icon = Icons.AutoMirrored.Rounded.Logout,
                    label = "Sign Out",
                    labelColor = NovaRedGlow,
                    iconTint = NovaRedGlow,
                    iconContainerColor = NovaRedPrimary.copy(alpha = 0.14f),
                    showChevron = false,
                    onClick = onSignOutClick
                )
            } else {
                DrawerActionRow(
                    icon = Icons.AutoMirrored.Rounded.Login,
                    label = "Continue with Google",
                    labelColor = Color.White,
                    iconTint = NovaRedGlow,
                    iconContainerColor = NovaRedPrimary.copy(alpha = 0.16f),
                    onClick = onSignInClick
                )
            }
        }
    }
}

@Composable
private fun AccountDrawerHeader(
    displayName: String,
    email: String,
    photoUrl: String?,
    initials: String?,
    effectiveTier: SubscriptionTier,
    isPremium: Boolean,
    onHeaderClick: () -> Unit,
    onCloseClick: () -> Unit
) {
    val isFounder = effectiveTier == SubscriptionTier.FOUNDER_PRO
    val closeInteraction = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onHeaderClick)
            .padding(start = 18.dp, end = 12.dp, top = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        DrawerProfileAvatar(
            photoUrl = photoUrl,
            initials = initials,
            effectiveTier = effectiveTier
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.5.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isPremium) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (isFounder) FounderGoldPrimary.copy(alpha = 0.24f)
                                else NovaRedPrimary.copy(alpha = 0.26f)
                            )
                            .border(
                                width = 0.75.dp,
                                color = if (isFounder) FounderGoldPrimary.copy(alpha = 0.72f)
                                else NovaRedGlow.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (isFounder) "FOUNDER" else "PRO",
                            style = NovaMonoTelemetry.copy(
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp
                            ),
                            color = if (isFounder) FounderGoldGlow else Color.White
                        )
                    }
                }
            }
            Text(
                text = email,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.06f))
                .border(0.7.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                .clickable(
                    interactionSource = closeInteraction,
                    indication = null,
                    onClick = onCloseClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close account menu",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun DrawerProfileAvatar(
    photoUrl: String?,
    initials: String?,
    effectiveTier: SubscriptionTier
) {
    val novaColors = LocalNovaColors.current
    val isFounder = effectiveTier == SubscriptionTier.FOUNDER_PRO
    val isPremium = effectiveTier.isPaidOrFounder

    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(
                when {
                    isFounder -> Brush.linearGradient(listOf(FounderGoldPrimary, FounderGoldGlow))
                    isPremium -> Brush.linearGradient(listOf(NovaRedPrimary, NovaRedGlow))
                    else -> Brush.linearGradient(
                        listOf(novaColors.recessedSurface, Color.White.copy(alpha = 0.14f))
                    )
                }
            )
            .border(
                width = if (isPremium) 1.5.dp else 0.9.dp,
                color = when {
                    isFounder -> FounderGoldGlow.copy(alpha = 0.9f)
                    isPremium -> NovaRedGlow.copy(alpha = 0.85f)
                    else -> Color.White.copy(alpha = 0.24f)
                },
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (!initials.isNullOrBlank()) {
            Text(
                text = initials,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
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
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(25.dp)
            )
        }
    }
}

@Composable
private fun DrawerMembershipCard(
    isFounder: Boolean,
    status: MembershipBadgeStatus,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val isActive = status == MembershipBadgeStatus.ACTIVE || status == MembershipBadgeStatus.FOUNDER
    val accentColor = if (isFounder) FounderGoldPrimary else NovaRedPrimary
    val accentGlow = if (isFounder) FounderGoldGlow else NovaRedGlow

    val badgeBg = when (status) {
        MembershipBadgeStatus.FOUNDER -> FounderGoldPrimary.copy(alpha = 0.26f)
        MembershipBadgeStatus.ACTIVE -> NovaRedPrimary.copy(alpha = 0.28f)
        MembershipBadgeStatus.EXPIRED -> Color(0x33FF9F43)
        MembershipBadgeStatus.FREE -> Color.White.copy(alpha = 0.08f)
    }
    val badgeBorder = when (status) {
        MembershipBadgeStatus.FOUNDER -> FounderGoldPrimary.copy(alpha = 0.7f)
        MembershipBadgeStatus.ACTIVE -> NovaRedGlow.copy(alpha = 0.65f)
        MembershipBadgeStatus.EXPIRED -> Color(0x66FF9F43)
        MembershipBadgeStatus.FREE -> Color.White.copy(alpha = 0.14f)
    }
    val badgeTextColor = when (status) {
        MembershipBadgeStatus.FOUNDER -> FounderGoldGlow
        MembershipBadgeStatus.ACTIVE -> Color.White
        MembershipBadgeStatus.EXPIRED -> Color(0xFFFFC178)
        MembershipBadgeStatus.FREE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val subtitle = when (status) {
        MembershipBadgeStatus.FOUNDER -> "Permanent Studio PRO access"
        MembershipBadgeStatus.ACTIVE -> "All Studio PRO audio unlocked"
        MembershipBadgeStatus.EXPIRED -> "Renew to restore Studio PRO"
        MembershipBadgeStatus.FREE -> "Unlock EQ, Crossfade & Spatial"
    }

    val cardShape = RoundedCornerShape(18.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .scale(if (isPressed) 0.98f else 1f)
            .clip(cardShape)
            .background(
                Brush.linearGradient(
                    colors = if (isActive) {
                        listOf(
                            accentColor.copy(alpha = 0.22f),
                            Color(0xFF191418),
                            Color(0xFF121216)
                        )
                    } else {
                        listOf(
                            NovaRedPrimary.copy(alpha = 0.12f),
                            Color(0xFF161418),
                            Color(0xFF111115)
                        )
                    }
                )
            )
            .border(
                width = if (isActive) 1.dp else 0.8.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        accentGlow.copy(alpha = if (isActive) 0.55f else 0.30f),
                        Color.White.copy(alpha = 0.08f)
                    )
                ),
                shape = cardShape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 13.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(accentColor.copy(alpha = 0.20f))
                .border(0.7.dp, accentGlow.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = accentGlow,
                modifier = Modifier.size(20.dp)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text(
                    text = if (isFounder) "FOUNDER PRO" else "Studio PRO",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeBg)
                        .border(0.6.dp, badgeBorder, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 1.5.dp)
                ) {
                    Text(
                        text = status.label,
                        style = NovaMonoTelemetry.copy(
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp
                        ),
                        color = badgeTextColor
                    )
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.55f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun DrawerSectionLabel(title: String) {
    Text(
        text = title,
        style = NovaMonoTelemetry.copy(
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.05.sp
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
        modifier = Modifier.padding(start = 20.dp, end = 18.dp, top = 8.dp, bottom = 4.dp)
    )
}

@Composable
private fun DrawerSectionDivider(verticalPadding: Dp = 4.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 18.dp, vertical = verticalPadding),
        thickness = 0.6.dp,
        color = Color.White.copy(alpha = 0.08f)
    )
}

@Composable
private fun DrawerActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    labelColor: Color? = null,
    iconTint: Color? = null,
    iconContainerColor: Color = Color.White.copy(alpha = 0.05f),
    showUpdateDot: Boolean = false,
    showChevron: Boolean = true
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 1.5.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (isPressed) Color.White.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconContainerColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint ?: MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Medium,
                fontSize = 14.5.sp
            ),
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
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f),
                modifier = Modifier.size(17.dp)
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
