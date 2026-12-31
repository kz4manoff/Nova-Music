package com.novamusic.player.ui.support

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novamusic.player.auth.AuthUiState
import com.novamusic.player.ui.components.LiquidGlassButton
import com.novamusic.player.ui.components.LiquidGlassIconButton
import com.novamusic.player.ui.components.LiquidGlassSurface
import com.novamusic.player.ui.components.LiquidGlassTopBar
import com.novamusic.player.ui.theme.NovaMonoTelemetry
import com.novamusic.player.wrapped.WrappedRepository
import kotlinx.coroutines.launch

private data class SupportFaqItem(
    val id: String,
    val category: String,
    val question: String,
    val answer: String
)

private val NOVA_SUPPORT_FAQS = listOf(
    SupportFaqItem(
        id = "playback_yt",
        category = "Playback",
        question = "Why do YouTube discovery tracks open in the embedded player?",
        answer = "YouTube tracks are routed directly through the official embedded YouTube player to respect platform terms and provide reliable playback without extracting unofficial audio streams."
    ),
    SupportFaqItem(
        id = "studio_pro_sources",
        category = "Studio PRO",
        question = "How does NOVA verify my Studio PRO membership?",
        answer = "Studio PRO supports three unified entitlement sources: Google Play Billing subscriptions, PayPal subscriptions purchased on the official website, and manual Admin Panel grants. Sign in with the same account to sync automatically."
    ),
    SupportFaqItem(
        id = "cloud_stats_sync",
        category = "Cloud Sync",
        question = "Will my listening history and Wrapped survive reinstalling the app?",
        answer = "Yes. When signed in, your listening sessions, period rollups, and historical Wrapped snapshots sync securely per account ID. Signing back in on a new device or fresh install restores your history automatically."
    ),
    SupportFaqItem(
        id = "lyrics_translation",
        category = "Lyrics",
        question = "How do lyrics translation and word-by-word sync work?",
        answer = "Choose English, French, or Arabic inside the Lyrics screen to translate lines via MyMemory with local caching and Arabic RTL rendering. Exact word timestamps from ELRC files are used when present; otherwise you can toggle clearly labeled Estimated Word Sync."
    ),
    SupportFaqItem(
        id = "video_artwork",
        category = "Visuals",
        question = "Why is motion artwork showing a static cover?",
        answer = "Motion artwork only plays when a track has a legitimate HTTPS or local content video URL configured. If unavailable or when Reduced Motion is enabled, NOVA seamlessly displays high-resolution static album artwork."
    ),
    SupportFaqItem(
        id = "rewards_referrals",
        category = "Rewards",
        question = "How are welcome rewards, referrals, and gift codes handled?",
        answer = "All rewards are validated server-side and recorded in your account's read-only ledger. Use the Refresh Cloud action below if a newly redeemed reward has not appeared yet."
    )
)

@Composable
fun HelpSupportScreen(
    authState: AuthUiState,
    wrappedRepository: WrappedRepository,
    onBack: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenUpdates: () -> Unit,
    bottomContentPadding: Dp = 0.dp
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val accent = MaterialTheme.colorScheme.primary
    val isSyncing by wrappedRepository.isSyncing.collectAsStateWithLifecycle()
    val lastSyncResult by wrappedRepository.lastSyncResult.collectAsStateWithLifecycle()
    val activeUid by wrappedRepository.activeUid.collectAsStateWithLifecycle()

    var searchQuery by remember { mutableStateOf("") }
    var expandedFaqId by remember { mutableStateOf<String?>("cloud_stats_sync") }

    val filteredFaqs = remember(searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) NOVA_SUPPORT_FAQS
        else NOVA_SUPPORT_FAQS.filter {
            it.question.lowercase().contains(q) ||
                it.answer.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }
    }

    val openWebsite: () -> Unit = {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://nova-website-1tg.pages.dev")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            LiquidGlassTopBar(
                title = "Help & Support",
                subtitle = "FAQs, cloud sync diagnostics & official support",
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

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = bottomContentPadding + 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        placeholder = { Text("Search help topics...") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Account & Cloud Sync Diagnostics Card
                item {
                    LiquidGlassSurface(
                        shape = RoundedCornerShape(22.dp),
                        accentTint = accent,
                        highlighted = true,
                        contentPadding = PaddingValues(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudDone,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Account & Cloud Sync Diagnostics",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                            }

                            DiagnosticLine(
                                label = "ACCOUNT",
                                value = if (authState.isSignedIn) {
                                    authState.userProfile?.email?.ifBlank { authState.userProfile?.safeDisplayName.orEmpty() }.orEmpty()
                                } else "Signed out (on-device only)"
                            )
                            DiagnosticLine(
                                label = "MEMBERSHIP",
                                value = when {
                                    authState.isFounderPro -> "FOUNDER PRO"
                                    authState.isPremiumActive -> "Studio PRO"
                                    else -> "Free Tier"
                                }
                            )
                            DiagnosticLine(
                                label = "STATS SYNC",
                                value = when {
                                    isSyncing -> "Syncing now..."
                                    lastSyncResult?.success == true ->
                                        "Synced (up ${lastSyncResult?.syncedEventsCount ?: 0} / restored ${lastSyncResult?.restoredEventsCount ?: 0})"
                                    !lastSyncResult?.errorMessage.isNullOrBlank() -> "Offline / Cached"
                                    activeUid.isNotBlank() -> "Ready"
                                    else -> "Sign in required"
                                }
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                LiquidGlassButton(
                                    onClick = {
                                        if (activeUid.isBlank()) {
                                            scope.launch {
                                                snackbarHostState.showSnackbar("Sign in first to run cloud sync diagnostics.")
                                            }
                                        } else if (!isSyncing) {
                                            scope.launch {
                                                val res = wrappedRepository.syncAndRestoreForUid(activeUid)
                                                snackbarHostState.showSnackbar(
                                                    if (res.success) "Cloud sync verified (${res.restoredEventsCount} sessions)."
                                                    else res.errorMessage ?: "Cloud sync unavailable."
                                                )
                                            }
                                        }
                                    },
                                    highlighted = true,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                                        Text("Sync Now", color = Color.White, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                                LiquidGlassButton(
                                    onClick = onOpenUpdates,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Check Updates", color = Color.White, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }

                // Quick Navigation Links
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SupportQuickLinkCard(
                            icon = Icons.Rounded.OpenInBrowser,
                            label = "Website",
                            modifier = Modifier.weight(1f),
                            onClick = openWebsite
                        )
                        SupportQuickLinkCard(
                            icon = Icons.Rounded.PrivacyTip,
                            label = "Privacy",
                            modifier = Modifier.weight(1f),
                            onClick = onOpenPrivacy
                        )
                        SupportQuickLinkCard(
                            icon = Icons.Rounded.Info,
                            label = "About",
                            modifier = Modifier.weight(1f),
                            onClick = onOpenAbout
                        )
                    }
                }

                item {
                    Text(
                        text = "FREQUENTLY ASKED QUESTIONS",
                        style = NovaMonoTelemetry.copy(fontSize = 10.sp),
                        color = Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                    )
                }

                items(filteredFaqs, key = { it.id }) { faq ->
                    val expanded = expandedFaqId == faq.id
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White.copy(alpha = if (expanded) 0.09f else 0.05f))
                            .border(
                                1.dp,
                                if (expanded) accent.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f),
                                RoundedCornerShape(18.dp)
                            )
                            .clickable { expandedFaqId = if (expanded) null else faq.id }
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.HelpOutline,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = faq.category.uppercase(),
                                    style = NovaMonoTelemetry.copy(fontSize = 9.sp),
                                    color = accent
                                )
                                Text(
                                    text = faq.question,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White
                                )
                            }
                            Icon(
                                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.7f)
                            )
                        }
                        AnimatedVisibility(visible = expanded) {
                            Text(
                                text = faq.answer,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.padding(top = 10.dp, start = 28.dp)
                            )
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomContentPadding + 16.dp, start = 16.dp, end = 16.dp)
        )
    }
}

@Composable
private fun DiagnosticLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = NovaMonoTelemetry.copy(fontSize = 9.5.sp),
            color = Color.White.copy(alpha = 0.56f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White.copy(alpha = 0.9f)
        )
    }
}

@Composable
private fun SupportQuickLinkCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White.copy(alpha = 0.9f)
        )
    }
}
