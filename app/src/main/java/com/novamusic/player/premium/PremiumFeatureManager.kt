package com.novamusic.player.premium

import com.novamusic.player.auth.EntitlementVerifier
import com.novamusic.player.auth.SubscriptionEntitlement
import com.novamusic.player.auth.SubscriptionTier
import com.novamusic.player.data.model.PlaybackMode
import com.novamusic.player.data.preferences.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Authoritative catalog of NOVA MUSIC capabilities with explicit FREE vs STUDIO PRO classification.
 *
 * CRITICAL PRODUCT INVARIANTS:
 * - [ADVANCED_LISTENING_STATS] (Wrapped / listening analytics) MUST remain FREE for every user.
 * - [PREMIUM_THEMES] (Appearance & themes) MUST remain FREE for every user.
 */
enum class PremiumFeature(
    val displayName: String,
    val description: String,
    val requiresPro: Boolean
) {
    // -------- Always Free --------
    BASIC_PLAYBACK(
        displayName = "Music Player",
        description = "Local library, queues, basic shuffle & repeat controls",
        requiresPro = false
    ),
    BASIC_EQUALIZER(
        displayName = "Basic Equalizer",
        description = "Standard frequency bands and built-in EQ presets",
        requiresPro = false
    ),
    ADVANCED_LISTENING_STATS(
        displayName = "Advanced Listening Statistics",
        description = "Full listening analytics, top artists, wrapped insights & history",
        requiresPro = false
    ),
    PREMIUM_THEMES(
        displayName = "Premium Themes",
        description = "All dark Liquid Glass themes, accents & dynamic player appearances",
        requiresPro = false
    ),

    // -------- Studio PRO (Paid / Founder PRO) --------
    REVERB_SPATIAL(
        displayName = "Reverb & Spatial Effects",
        description = "Real-time Reverb Pro, 3D stereo widening & virtual surround",
        requiresPro = true
    ),
    ADVANCED_EQUALIZER(
        displayName = "Advanced Equalizer",
        description = "Bass Boost, Virtualizer, Loudness Enhancer, Preamp Gain & Custom Presets",
        requiresPro = true
    ),
    SMART_SHUFFLE(
        displayName = "Smart Shuffle",
        description = "Artist-balanced, recency-aware intelligent queue shuffling",
        requiresPro = true
    ),
    SMART_CROSSFADE(
        displayName = "Smart Crossfade",
        description = "Dual-deck equal-power overlapping track transitions (1–12s)",
        requiresPro = true
    ),
    ADVANCED_FADE(
        displayName = "Advanced Fade In / Fade Out",
        description = "Per-track custom Fade In & Fade Out overrides and advanced curves",
        requiresPro = true
    ),
    GAPLESS_PLAYBACK(
        displayName = "Gapless Playback",
        description = "Seamless zero-gap transitions across albums and live sets",
        requiresPro = true
    ),
    SMART_SILENCE_SKIP(
        displayName = "Smart Silence Skip",
        description = "Automatic dead-air edge trimming and long silent gap removal",
        requiresPro = true
    ),
    ADVANCED_AUDIO_PROCESSING(
        displayName = "Advanced Audio Processing",
        description = "Studio-grade real-time PCM DSP chain and soft-knee limiter",
        requiresPro = true
    );

    companion object {
        val paidFeatures: List<PremiumFeature>
            get() = entries.filter { it.requiresPro }

        val freeFeatures: List<PremiumFeature>
            get() = entries.filter { !it.requiresPro }
    }
}

data class PremiumAccessState(
    val signedInUid: String? = null,
    val tier: SubscriptionTier = SubscriptionTier.FREE,
    val status: String = SubscriptionEntitlement.STATUS_NONE,
    val accessType: String? = null,
    val source: String = SubscriptionEntitlement.SOURCE_NONE,
    val productId: String? = null,
    val startedAtEpochMs: Long? = null,
    val expiresAtEpochMs: Long? = null,
    val isAutoRenewing: Boolean = false,
    val isServerVerified: Boolean = false,
    val lastCheckedEpochMs: Long = 0L
) {
    val isProActive: Boolean
        get() = tier.isPaidOrFounder

    val isFounderPro: Boolean
        get() = tier == SubscriptionTier.FOUNDER_PRO

    val isLifetimeAdminPro: Boolean
        get() = tier == SubscriptionTier.PRO &&
            isServerVerified &&
            accessType?.lowercase() == SubscriptionEntitlement.ACCESS_TYPE_LIFETIME &&
            (source.lowercase() == SubscriptionEntitlement.SOURCE_ADMIN ||
                source.lowercase() == SubscriptionEntitlement.SOURCE_ADMIN_GRANT)

    val isPermanentManualPro: Boolean
        get() = tier == SubscriptionTier.PRO &&
            isServerVerified &&
            source.lowercase() == SubscriptionEntitlement.SOURCE_MANUAL &&
            (accessType?.lowercase() == SubscriptionEntitlement.ACCESS_TYPE_LIFETIME || status.lowercase() == SubscriptionEntitlement.STATUS_ACTIVE) &&
            expiresAtEpochMs == null

    val isPayPalPro: Boolean
        get() = tier == SubscriptionTier.PRO &&
            isServerVerified &&
            source.lowercase() == SubscriptionEntitlement.SOURCE_PAYPAL_SERVER

    val isPlayBillingPro: Boolean
        get() = tier == SubscriptionTier.PRO &&
            isServerVerified &&
            source.lowercase() == SubscriptionEntitlement.SOURCE_PLAY_BILLING_SERVER

    val isPermanentPro: Boolean
        get() = isFounderPro || isLifetimeAdminPro || isPermanentManualPro

    val sourceDisplayLabel: String
        get() = when {
            isFounderPro -> "Founder PRO (Permanent)"
            isPermanentManualPro -> "Manual Grant (Permanent)"
            isLifetimeAdminPro -> "Admin Grant (Lifetime)"
            tier == SubscriptionTier.PRO && (source.lowercase() == SubscriptionEntitlement.SOURCE_ADMIN || source.lowercase() == SubscriptionEntitlement.SOURCE_ADMIN_GRANT) ->
                "Admin Grant (Temporary)"
            isPayPalPro -> "PayPal Subscription"
            isPlayBillingPro -> if (accessType?.lowercase() == SubscriptionEntitlement.ACCESS_TYPE_LIFETIME) {
                "Google Play (Lifetime)"
            } else {
                "Google Play Subscription"
            }
            tier == SubscriptionTier.PRO -> "Studio PRO"
            else -> "Free Plan"
        }

    val isExpired: Boolean
        get() = !isProActive && status.lowercase() == SubscriptionEntitlement.STATUS_EXPIRED

    val badgeLabel: String
        get() = when (tier) {
            SubscriptionTier.FOUNDER_PRO -> "FOUNDER PRO"
            SubscriptionTier.PRO -> "STUDIO PRO"
            SubscriptionTier.FREE -> "FREE"
        }

    val statusDescription: String
        get() = when (tier) {
            SubscriptionTier.FOUNDER_PRO -> "Permanent Founder PRO access unlocked"
            SubscriptionTier.PRO -> when {
                isPermanentManualPro -> "Permanent Studio PRO access unlocked"
                isLifetimeAdminPro -> "Lifetime Studio PRO access unlocked"
                isPayPalPro && status.lowercase() == SubscriptionEntitlement.STATUS_CANCELED -> "PayPal subscription active until period end"
                isPayPalPro -> "Active via PayPal subscription"
                status.lowercase() == SubscriptionEntitlement.STATUS_CANCELED -> "Active until period end"
                status.lowercase() == SubscriptionEntitlement.STATUS_GRACE -> "Active (billing grace period)"
                status.lowercase() == SubscriptionEntitlement.STATUS_TRIALING -> "Trial active"
                else -> "Studio PRO membership active"
            }
            SubscriptionTier.FREE -> when {
                isExpired -> "Subscription expired • Settings preserved"
                status.lowercase() == SubscriptionEntitlement.STATUS_REVOKED -> "Subscription ended • Settings preserved"
                signedInUid.isNullOrBlank() -> "Sign in with Google to link Studio PRO"
                else -> "Free plan • Upgrade anytime to unlock Studio PRO"
            }
        }
}

/**
 * Centralized business-logic gatekeeper for all NOVA MUSIC Studio PRO features.
 *
 * Security & preservation guarantees:
 * - Reads strictly from server-verified [SubscriptionEntitlement] bound to the active Firebase UID.
 * - Never trusts a local boolean preference or client-only flag.
 * - Never deletes user audio preferences when a subscription expires; it suppresses only runtime
 *   execution and re-enables saved settings seamlessly as soon as PRO/Founder PRO is restored.
 * - Ordinary playback, Basic EQ, Advanced Listening Statistics, and Premium Themes are never blocked.
 */
class PremiumFeatureManager(
    private val currentUidProvider: () -> String?,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var latestEntitlement: SubscriptionEntitlement = SubscriptionEntitlement.FREE

    private val _accessState = MutableStateFlow(PremiumAccessState())
    val accessState: StateFlow<PremiumAccessState> = _accessState.asStateFlow()

    private val _upgradePromptFeature = MutableStateFlow<PremiumFeature?>(null)
    val upgradePromptFeature: StateFlow<PremiumFeature?> = _upgradePromptFeature.asStateFlow()

    private var entitlementObserverJob: Job? = null
    private var uidObserverJob: Job? = null

    fun bind(
        entitlementFlow: StateFlow<SubscriptionEntitlement>,
        uidFlow: StateFlow<String?>? = null
    ) {
        entitlementObserverJob?.cancel()
        entitlementObserverJob = scope.launch {
            entitlementFlow.collect { entitlement ->
                applyEntitlement(entitlement, currentUidProvider())
            }
        }
        uidObserverJob?.cancel()
        if (uidFlow != null) {
            uidObserverJob = scope.launch {
                uidFlow.collect { uid ->
                    if (uid.isNullOrBlank()) {
                        applyEntitlement(SubscriptionEntitlement.FREE, null)
                    } else {
                        applyEntitlement(latestEntitlement, uid)
                    }
                }
            }
        }
    }

    /**
     * Synchronous update entrypoint used by tests and immediate sign-out / account switches.
     */
    fun applyEntitlement(
        entitlement: SubscriptionEntitlement,
        signedInUid: String? = currentUidProvider(),
        nowEpochMs: Long = nowProvider()
    ) {
        latestEntitlement = entitlement
        val effectiveTier = if (!signedInUid.isNullOrBlank()) {
            entitlement.effectiveTierForUser(signedInUid, nowEpochMs)
        } else {
            SubscriptionTier.FREE
        }
        val isPermanentGranted = effectiveTier == SubscriptionTier.PRO &&
            (entitlement.isLifetimeAdminGrant || entitlement.isPermanentManualGrant)
        val effectiveStatus = when {
            effectiveTier == SubscriptionTier.FOUNDER_PRO -> SubscriptionEntitlement.STATUS_ACTIVE
            isPermanentGranted -> SubscriptionEntitlement.STATUS_ACTIVE
            !effectiveTier.isPaidOrFounder &&
                entitlement.tier != SubscriptionTier.FOUNDER_PRO &&
                !entitlement.isPermanent &&
                entitlement.accessType?.lowercase() != SubscriptionEntitlement.ACCESS_TYPE_LIFETIME &&
                entitlement.expiresAtEpochMs != null &&
                entitlement.expiresAtEpochMs > 0L &&
                nowEpochMs > entitlement.expiresAtEpochMs -> SubscriptionEntitlement.STATUS_EXPIRED
            else -> entitlement.status
        }
        _accessState.value = PremiumAccessState(
            signedInUid = signedInUid,
            tier = effectiveTier,
            status = effectiveStatus,
            accessType = entitlement.accessType,
            source = entitlement.source,
            productId = entitlement.productId,
            startedAtEpochMs = entitlement.startedAtEpochMs,
            expiresAtEpochMs = if (effectiveTier == SubscriptionTier.FOUNDER_PRO || isPermanentGranted) null else entitlement.expiresAtEpochMs,
            isAutoRenewing = entitlement.isAutoRenewing && effectiveTier == SubscriptionTier.PRO && !isPermanentGranted,
            isServerVerified = entitlement.isServerVerified && entitlement.uid == signedInUid,
            lastCheckedEpochMs = nowEpochMs
        )
    }

    fun revokeForSignedOutSession() {
        applyEntitlement(SubscriptionEntitlement.FREE, null, nowProvider())
    }

    /**
     * Re-evaluates clock-based expiration without calling the network.
     */
    fun refreshNow(nowEpochMs: Long = nowProvider()): PremiumAccessState {
        applyEntitlement(latestEntitlement, currentUidProvider(), nowEpochMs)
        return _accessState.value
    }

    /**
     * Authoritative business-logic entitlement check for any [PremiumFeature].
     * Always returns `true` for FREE features (including Advanced Listening Statistics & Premium Themes).
     */
    fun canUse(
        feature: PremiumFeature,
        nowEpochMs: Long = nowProvider()
    ): Boolean {
        if (!feature.requiresPro) return true
        val uid = currentUidProvider()
        val entitlement = latestEntitlement
        val allowed = EntitlementVerifier.verifyForUser(uid, entitlement, nowEpochMs)
        // Keep reactive state aligned if an active subscription just passed its expiry timestamp.
        if (!allowed && _accessState.value.isProActive) {
            applyEntitlement(entitlement, uid, nowEpochMs)
        }
        return allowed
    }

    fun isFeatureLocked(feature: PremiumFeature, nowEpochMs: Long = nowProvider()): Boolean =
        feature.requiresPro && !canUse(feature, nowEpochMs)

    fun isProActive(nowEpochMs: Long = nowProvider()): Boolean =
        EntitlementVerifier.verifyForUser(currentUidProvider(), latestEntitlement, nowEpochMs)

    fun isFounderPro(): Boolean =
        EntitlementVerifier.isFounderProForUser(currentUidProvider(), latestEntitlement)

    /**
     * Checks access and triggers an upgrade prompt request when blocked.
     */
    fun requireAccess(
        feature: PremiumFeature,
        onUpgradeRequired: ((PremiumFeature) -> Unit)? = null
    ): Boolean {
        if (canUse(feature)) return true
        _upgradePromptFeature.value = feature
        onUpgradeRequired?.invoke(feature)
        return false
    }

    fun clearUpgradePrompt() {
        _upgradePromptFeature.value = null
    }

    // -------- Safe Runtime Effective Settings (Never mutates stored DataStore settings!) --------

    fun effectiveGaplessEnabled(raw: AppSettings, nowEpochMs: Long = nowProvider()): Boolean =
        raw.gaplessPlayback && canUse(PremiumFeature.GAPLESS_PLAYBACK, nowEpochMs)

    fun effectiveSmartCrossfadeEnabled(raw: AppSettings, nowEpochMs: Long = nowProvider()): Boolean =
        raw.smoothTransitionsEnabled &&
            raw.crossfadeSeconds > 0 &&
            canUse(PremiumFeature.SMART_CROSSFADE, nowEpochMs)

    fun effectiveSmartSilenceEnabled(raw: AppSettings, nowEpochMs: Long = nowProvider()): Boolean =
        raw.smartSilenceEnabled && canUse(PremiumFeature.SMART_SILENCE_SKIP, nowEpochMs)

    fun effectivePlaybackMode(mode: PlaybackMode, nowEpochMs: Long = nowProvider()): PlaybackMode =
        if (mode == PlaybackMode.SMART_SHUFFLE && !canUse(PremiumFeature.SMART_SHUFFLE, nowEpochMs)) {
            PlaybackMode.SHUFFLE
        } else {
            mode
        }
}
