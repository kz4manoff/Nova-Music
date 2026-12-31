package com.novamusic.player.auth

/**
 * Subscription tier for a NOVA MUSIC account.
 * Authoritative status comes strictly from server-verified Firestore entitlements bound to Firebase UID.
 */
enum class SubscriptionTier(val label: String) {
    FREE("Free"),
    PRO("Studio PRO"),
    FOUNDER_PRO("FOUNDER PRO");

    val isPaidOrFounder: Boolean
        get() = this == PRO || this == FOUNDER_PRO

    companion object {
        /**
         * Parses raw backend tier strings safely, preserving backward compatibility
         * with existing "PREMIUM" records created before Studio PRO tiers.
         */
        fun fromRawString(raw: String?): SubscriptionTier = when (raw?.trim()?.uppercase()) {
            FOUNDER_PRO.name, "FOUNDER", "FOUNDERPRO" -> FOUNDER_PRO
            PRO.name, "PREMIUM", "STUDIO_PRO", "STUDIOPRO" -> PRO
            else -> FREE
        }
    }
}

/**
 * Authenticated user profile derived from Firebase Authentication (trusted identity source).
 */
data class AccountProfile(
    val uid: String,
    val displayName: String,
    val email: String,
    val photoUrl: String? = null,
    val createdAtEpochMs: Long = 0L,
    val lastSignInEpochMs: Long = 0L
) {
    val safeDisplayName: String
        get() = displayName.trim().ifBlank {
            email.substringBefore('@').takeIf { it.isNotBlank() } ?: "NOVA Listener"
        }

    val initials: String
        get() = safeDisplayName
            .split(' ')
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifBlank { "N" }
}

/**
 * Server-verified subscription entitlement associated with a single Firebase UID.
 * Clients may read their own entitlement document from Firestore, never write it.
 */
data class SubscriptionEntitlement(
    val uid: String = "",
    val tier: SubscriptionTier = SubscriptionTier.FREE,
    val status: String = STATUS_NONE,
    val accessType: String? = null,
    val productId: String? = null,
    val startedAtEpochMs: Long? = null,
    val expiresAtEpochMs: Long? = null,
    val verifiedAtEpochMs: Long = 0L,
    val source: String = SOURCE_NONE,
    val grantedBy: String? = null,
    val transactionId: String? = null,
    val isAutoRenewing: Boolean = false,
    val isServerVerified: Boolean = false,
    val isPro: Boolean = false,
    val isPermanent: Boolean = false,
    val plan: String? = null,
    val provider: String? = null,
    val subscriptionStatus: String? = null,
    val paypalSubscriptionId: String? = null,
    val welcomeExpiresAtEpochMs: Long? = null,
    val referralExpiresAtEpochMs: Long? = null,
    val redeemExpiresAtEpochMs: Long? = null,
    val activeSourcesCsv: String? = null,
    val sourceTimestampEpochMs: Long = verifiedAtEpochMs
) {
    val isFounderPro: Boolean
        get() = tier == SubscriptionTier.FOUNDER_PRO &&
            isServerVerified &&
            source.lowercase() == SOURCE_FOUNDER_GRANT

    val isAdminGranted: Boolean
        get() = isServerVerified &&
            (source.lowercase() == SOURCE_ADMIN || source.lowercase() == SOURCE_ADMIN_GRANT)

    val isLifetimeAdminGrant: Boolean
        get() = isAdminGranted &&
            tier == SubscriptionTier.PRO &&
            (accessType?.lowercase() == ACCESS_TYPE_LIFETIME || isPermanent)

    val isPermanentManualGrant: Boolean
        get() = isServerVerified &&
            tier == SubscriptionTier.PRO &&
            source.lowercase() == SOURCE_MANUAL &&
            isPro &&
            isPermanent &&
            status.lowercase() == STATUS_ACTIVE

    val isPermanentPro: Boolean
        get() = isFounderPro || isLifetimeAdminGrant || isPermanentManualGrant

    val isPayPalPro: Boolean
        get() = tier == SubscriptionTier.PRO &&
            isServerVerified &&
            source.lowercase() == SOURCE_PAYPAL_SERVER &&
            status.lowercase() in EntitlementVerifier.ACTIVE_STATUSES

    val isPlayBillingPro: Boolean
        get() = tier == SubscriptionTier.PRO &&
            isServerVerified &&
            source.lowercase() == SOURCE_PLAY_BILLING_SERVER &&
            status.lowercase() in EntitlementVerifier.ACTIVE_STATUSES

    val isTemporaryReward: Boolean
        get() = when (source.lowercase()) {
            SOURCE_WELCOME_REWARD, SOURCE_REFERRAL_REWARD, SOURCE_GIFT_CODE -> true
            else -> false
        }

    fun remainingDurationMs(nowEpochMs: Long): Long? {
        if (isPermanentPro) return null
        val exp = expiresAtEpochMs?.takeIf { it > 0L } ?: return null
        return (exp - nowEpochMs).coerceAtLeast(0L)
    }

    val sourceDisplayLabel: String
        get() = when {
            isFounderPro -> "Founder PRO (Permanent)"
            isPermanentManualGrant -> "Manual Grant (Permanent)"
            isLifetimeAdminGrant -> "Admin Grant (Lifetime)"
            isAdminGranted && tier == SubscriptionTier.PRO -> "Admin Grant (Temporary)"
            tier == SubscriptionTier.PRO && isServerVerified && source.lowercase() == SOURCE_MANUAL ->
                "Manual Grant (Temporary)"
            tier == SubscriptionTier.PRO && isServerVerified && source.lowercase() == SOURCE_WELCOME_REWARD ->
                "Welcome Reward (7 Days)"
            tier == SubscriptionTier.PRO && isServerVerified && source.lowercase() == SOURCE_REFERRAL_REWARD ->
                "Referral Reward (24 Hours)"
            tier == SubscriptionTier.PRO && isServerVerified && source.lowercase() == SOURCE_GIFT_CODE ->
                "Gift Code"
            isPayPalPro -> "PayPal Subscription"
            isPlayBillingPro -> if (accessType?.lowercase() == ACCESS_TYPE_LIFETIME) {
                "Google Play (Lifetime)"
            } else {
                "Google Play Subscription"
            }
            tier == SubscriptionTier.PRO && isServerVerified && source.lowercase() == SOURCE_STRIPE_SERVER ->
                "Stripe Subscription"
            tier == SubscriptionTier.PRO -> "Studio PRO"
            else -> "Free Plan"
        }

    fun isActivePremium(signedInUid: String?, nowEpochMs: Long): Boolean =
        EntitlementVerifier.verifyForUser(signedInUid, this, nowEpochMs)

    fun isFounderProForUser(signedInUid: String?): Boolean =
        EntitlementVerifier.isFounderProForUser(signedInUid, this)

    fun effectiveTierForUser(signedInUid: String?, nowEpochMs: Long): SubscriptionTier = when {
        isFounderProForUser(signedInUid) -> SubscriptionTier.FOUNDER_PRO
        isActivePremium(signedInUid, nowEpochMs) -> SubscriptionTier.PRO
        else -> SubscriptionTier.FREE
    }

    companion object {
        const val STATUS_NONE = "none"
        const val STATUS_ACTIVE = "active"
        const val STATUS_TRIALING = "trialing"
        const val STATUS_GRACE = "grace"
        const val STATUS_ON_HOLD = "on_hold"
        const val STATUS_CANCELED = "canceled"
        const val STATUS_EXPIRED = "expired"
        const val STATUS_REVOKED = "revoked"

        const val ACCESS_TYPE_SUBSCRIPTION = "subscription"
        const val ACCESS_TYPE_TEMPORARY = "temporary"
        const val ACCESS_TYPE_LIFETIME = "lifetime"

        const val PLAN_PERMANENT = "permanent"
        const val PLAN_LIFETIME = "lifetime"
        const val PLAN_TEMPORARY = "temporary"

        const val SOURCE_NONE = "none"
        const val SOURCE_PLAY_BILLING_SERVER = "play_billing_server"
        const val SOURCE_PAYPAL_SERVER = "paypal_server"
        const val SOURCE_STRIPE_SERVER = "stripe_server"
        const val SOURCE_FOUNDER_GRANT = "founder_grant"
        const val SOURCE_ADMIN = "admin"
        const val SOURCE_ADMIN_GRANT = "admin_grant"
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_WELCOME_REWARD = "welcome_reward"
        const val SOURCE_REFERRAL_REWARD = "referral_reward"
        const val SOURCE_GIFT_CODE = "gift_code"

        val FREE = SubscriptionEntitlement()
    }
}

/**
 * Pure, JVM-testable verifier guaranteeing Studio PRO access cannot be granted by:
 * - missing or signed-out Firebase UID
 * - mismatched UID from a previously signed-in account
 * - unverified client-side flags or local preferences
 * - expired, revoked, on-hold, or unknown subscription statuses
 *
 * Founder PRO entitlements written by the trusted backend (source == "founder_grant")
 * grant permanent Studio PRO access regardless of expiration timestamps.
 */
object EntitlementVerifier {
    internal val ACTIVE_STATUSES = setOf(
        SubscriptionEntitlement.STATUS_ACTIVE,
        SubscriptionEntitlement.STATUS_TRIALING,
        SubscriptionEntitlement.STATUS_GRACE,
        // Canceled subscriptions remain entitled until expiresAtEpochMs elapses.
        SubscriptionEntitlement.STATUS_CANCELED
    )

    private val TRUSTED_SOURCES = setOf(
        SubscriptionEntitlement.SOURCE_PLAY_BILLING_SERVER,
        SubscriptionEntitlement.SOURCE_PAYPAL_SERVER,
        SubscriptionEntitlement.SOURCE_STRIPE_SERVER,
        SubscriptionEntitlement.SOURCE_FOUNDER_GRANT,
        SubscriptionEntitlement.SOURCE_ADMIN,
        SubscriptionEntitlement.SOURCE_ADMIN_GRANT,
        SubscriptionEntitlement.SOURCE_MANUAL,
        SubscriptionEntitlement.SOURCE_WELCOME_REWARD,
        SubscriptionEntitlement.SOURCE_REFERRAL_REWARD,
        SubscriptionEntitlement.SOURCE_GIFT_CODE
    )

    private fun normalizeSourceOrProvider(rawSource: String?, rawProvider: String?): String {
        val candidate = rawSource?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            ?: rawProvider?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            ?: return SubscriptionEntitlement.SOURCE_NONE
        return when (candidate) {
            "paypal", SubscriptionEntitlement.SOURCE_PAYPAL_SERVER -> SubscriptionEntitlement.SOURCE_PAYPAL_SERVER
            "play", "play_billing", "google_play", SubscriptionEntitlement.SOURCE_PLAY_BILLING_SERVER ->
                SubscriptionEntitlement.SOURCE_PLAY_BILLING_SERVER
            "stripe", SubscriptionEntitlement.SOURCE_STRIPE_SERVER -> SubscriptionEntitlement.SOURCE_STRIPE_SERVER
            "founder", SubscriptionEntitlement.SOURCE_FOUNDER_GRANT -> SubscriptionEntitlement.SOURCE_FOUNDER_GRANT
            "welcome", "welcome_trial", SubscriptionEntitlement.SOURCE_WELCOME_REWARD ->
                SubscriptionEntitlement.SOURCE_WELCOME_REWARD
            "referral", "invite", SubscriptionEntitlement.SOURCE_REFERRAL_REWARD ->
                SubscriptionEntitlement.SOURCE_REFERRAL_REWARD
            "redeem", "gift", SubscriptionEntitlement.SOURCE_GIFT_CODE ->
                SubscriptionEntitlement.SOURCE_GIFT_CODE
            SubscriptionEntitlement.SOURCE_ADMIN -> SubscriptionEntitlement.SOURCE_ADMIN
            SubscriptionEntitlement.SOURCE_ADMIN_GRANT -> SubscriptionEntitlement.SOURCE_ADMIN_GRANT
            SubscriptionEntitlement.SOURCE_MANUAL -> SubscriptionEntitlement.SOURCE_MANUAL
            else -> candidate
        }
    }

    fun isFounderProForUser(
        signedInUid: String?,
        entitlement: SubscriptionEntitlement?
    ): Boolean {
        if (signedInUid.isNullOrBlank() || entitlement == null) return false
        if (!entitlement.isServerVerified) return false
        if (entitlement.uid != signedInUid) return false
        if (entitlement.tier != SubscriptionTier.FOUNDER_PRO) return false
        if (entitlement.source.lowercase() != SubscriptionEntitlement.SOURCE_FOUNDER_GRANT) return false
        if (entitlement.verifiedAtEpochMs <= 0L) return false
        val status = entitlement.status.lowercase()
        if (status == SubscriptionEntitlement.STATUS_REVOKED) return false
        return status in ACTIVE_STATUSES
    }

    fun verifyForUser(
        signedInUid: String?,
        entitlement: SubscriptionEntitlement?,
        nowEpochMs: Long
    ): Boolean {
        if (signedInUid.isNullOrBlank() || entitlement == null) return false
        if (!entitlement.isServerVerified) return false
        if (entitlement.uid != signedInUid) return false
        if (!entitlement.tier.isPaidOrFounder) return false
        val source = entitlement.source.lowercase()
        if (source !in TRUSTED_SOURCES) return false
        if (entitlement.verifiedAtEpochMs <= 0L) return false
        val status = entitlement.status.lowercase()
        if (status !in ACTIVE_STATUSES) return false

        // Founder PRO granted by the trusted backend is permanent (never expires by clock).
        if (entitlement.tier == SubscriptionTier.FOUNDER_PRO) {
            return source == SubscriptionEntitlement.SOURCE_FOUNDER_GRANT
        }

        val accessType = entitlement.accessType?.lowercase()
        val expiresAt = entitlement.expiresAtEpochMs

        // Permanent manual grant (isPro == true && permanent == true && subscriptionStatus == "active")
        // stays active even when expiresAtEpochMs == null and paypalSubscriptionId == null.
        if (source == SubscriptionEntitlement.SOURCE_MANUAL) {
            if (entitlement.isPermanent) {
                return entitlement.isPro && status == SubscriptionEntitlement.STATUS_ACTIVE
            }
            if (!entitlement.isPro) return false
            if (expiresAt == null || expiresAt <= 0L) return false
            return nowEpochMs <= expiresAt
        }

        // Lifetime admin-granted PRO does not expire by clock (only by explicit revocation).
        if ((accessType == SubscriptionEntitlement.ACCESS_TYPE_LIFETIME || entitlement.isPermanent) &&
            (source == SubscriptionEntitlement.SOURCE_ADMIN ||
                source == SubscriptionEntitlement.SOURCE_ADMIN_GRANT)
        ) {
            return true
        }

        // Welcome, Referral, and Gift Code rewards MUST have a positive, unexpired expiration timestamp (fail closed).
        if (source == SubscriptionEntitlement.SOURCE_WELCOME_REWARD ||
            source == SubscriptionEntitlement.SOURCE_REFERRAL_REWARD ||
            source == SubscriptionEntitlement.SOURCE_GIFT_CODE
        ) {
            if (expiresAt == null || expiresAt <= 0L) return false
            return nowEpochMs <= expiresAt
        }

        // Temporary grants MUST have a positive, unexpired expiration timestamp (fail closed).
        if (accessType == SubscriptionEntitlement.ACCESS_TYPE_TEMPORARY) {
            if (expiresAt == null || expiresAt <= 0L) return false
            return nowEpochMs <= expiresAt
        }

        if (expiresAt != null && expiresAt > 0L && nowEpochMs > expiresAt) return false
        return true
    }

    /**
     * Parses raw Firestore document fields safely without trusting client-injected booleans.
     * Supports BOTH:
     *  1. Canonical server schema (`/users/{uid}/private/entitlement`):
     *     `uid`, `tier`, `status`, `accessType`, `source`, `serverVerified`, `verifiedAtEpochMs`, `expiresAtEpochMs`.
     *  2. Manual / website user document schema (`/users/{uid}` or `/users/{uid}/private/entitlement`):
     *     `uid`, `isPro`, `permanent`, `plan`, `provider`, `subscriptionStatus`, `expiresAtEpochMs`, `paypalSubscriptionId`.
     *
     * Never requires `paypalSubscriptionId` or a non-null `expiresAtEpochMs` for permanent manual grants.
     */
    fun fromServerMap(
        expectedUid: String,
        fields: Map<String, Any?>,
        nowEpochMs: Long
    ): SubscriptionEntitlement {
        if (expectedUid.isBlank()) return SubscriptionEntitlement.FREE
        val docUid = (fields["uid"] as? String)?.trim().orEmpty()
        if (docUid != expectedUid) return SubscriptionEntitlement.FREE

        val rawIsPro = fields["isPro"] as? Boolean
        val isPermanentFlag = fields["permanent"] as? Boolean == true
        val rawPlan = (fields["plan"] as? String)?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        val rawProvider = (fields["provider"] as? String)?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        val rawSubscriptionStatus = (fields["subscriptionStatus"] as? String)?.trim()?.lowercase()
            ?.takeIf { it.isNotBlank() }
        val paypalSubscriptionId = (fields["paypalSubscriptionId"] as? String)?.trim()
            ?.takeIf { it.isNotBlank() }

        val rawStatus = (fields["status"] as? String)?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        val status = rawStatus ?: rawSubscriptionStatus ?: SubscriptionEntitlement.STATUS_NONE

        val source = normalizeSourceOrProvider(
            rawSource = fields["source"] as? String,
            rawProvider = rawProvider
        )

        val rawAccessType = (fields["accessType"] as? String)?.trim()?.lowercase()
            ?.takeIf { it.isNotBlank() }
        val accessType = when {
            rawAccessType != null -> rawAccessType
            isPermanentFlag || rawPlan == SubscriptionEntitlement.PLAN_PERMANENT || rawPlan == SubscriptionEntitlement.PLAN_LIFETIME ->
                SubscriptionEntitlement.ACCESS_TYPE_LIFETIME
            rawPlan == SubscriptionEntitlement.PLAN_TEMPORARY || rawPlan == "temp" ->
                SubscriptionEntitlement.ACCESS_TYPE_TEMPORARY
            rawPlan != null && rawPlan != "free" ->
                SubscriptionEntitlement.ACCESS_TYPE_SUBSCRIPTION
            else -> null
        }

        val explicitTierRaw = (fields["tier"] as? String)?.trim()?.takeIf { it.isNotBlank() }
        val parsedTier = when {
            rawIsPro == false -> SubscriptionTier.FREE
            rawIsPro == true && isPermanentFlag && status == SubscriptionEntitlement.STATUS_ACTIVE ->
                if (source == SubscriptionEntitlement.SOURCE_FOUNDER_GRANT) SubscriptionTier.FOUNDER_PRO else SubscriptionTier.PRO
            explicitTierRaw != null -> SubscriptionTier.fromRawString(explicitTierRaw)
            rawIsPro == true && source == SubscriptionEntitlement.SOURCE_FOUNDER_GRANT -> SubscriptionTier.FOUNDER_PRO
            rawIsPro == true && status in ACTIVE_STATUSES -> SubscriptionTier.PRO
            else -> SubscriptionTier.FREE
        }

        val docVerifiedAtMs = (fields["verifiedAtEpochMs"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 0L
        val docUpdatedAtMs = (fields["updatedAtEpochMs"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 0L
        val docRevokedAtMs = (fields["revokedAtEpochMs"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 0L
        val sourceTimestampMs = maxOf(docVerifiedAtMs, docUpdatedAtMs, docRevokedAtMs)

        val startedAtMs = (fields["startedAtEpochMs"] as? Number)?.toLong()?.takeIf { it > 0L }
        val expiresAtMs = (fields["expiresAtEpochMs"] as? Number)?.toLong()?.takeIf { it > 0L }
        val explicitServerVerified = fields["serverVerified"] as? Boolean

        val effectiveIsPro = when {
            rawIsPro != null -> rawIsPro
            parsedTier.isPaidOrFounder && status in ACTIVE_STATUSES -> true
            else -> false
        }
        val effectiveIsPermanent = isPermanentFlag ||
            rawPlan == SubscriptionEntitlement.PLAN_PERMANENT ||
            rawPlan == SubscriptionEntitlement.PLAN_LIFETIME

        // Manual permanent grants authored directly in Firestore (read-only for clients per firestore.rules)
        // omit `serverVerified` and `verifiedAtEpochMs`. Explicit `serverVerified == false` always fails closed.
        val isManualPermanentGrant = source == SubscriptionEntitlement.SOURCE_MANUAL &&
            effectiveIsPro &&
            effectiveIsPermanent &&
            status == SubscriptionEntitlement.STATUS_ACTIVE &&
            explicitServerVerified != false

        val serverFlag = when {
            explicitServerVerified != null -> explicitServerVerified
            isManualPermanentGrant -> true
            else -> false
        }
        val verifiedAtMs = when {
            docVerifiedAtMs > 0L -> docVerifiedAtMs
            docUpdatedAtMs > 0L && isManualPermanentGrant -> docUpdatedAtMs
            isManualPermanentGrant -> nowEpochMs
            else -> 0L
        }

        val productId = (fields["productId"] as? String)?.trim()?.takeIf { it.isNotBlank() }
        val grantedBy = (fields["grantedBy"] as? String)?.trim()?.takeIf { it.isNotBlank() }
        val transactionId = (fields["transactionId"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            ?: paypalSubscriptionId
        val isAutoRenewing = fields["isAutoRenewing"] as? Boolean == true
        val welcomeExpiresAtMs = (fields["welcomeExpiresAtEpochMs"] as? Number)?.toLong()?.takeIf { it > 0L }
        val referralExpiresAtMs = (fields["referralExpiresAtEpochMs"] as? Number)?.toLong()?.takeIf { it > 0L }
        val redeemExpiresAtMs = (fields["redeemExpiresAtEpochMs"] as? Number)?.toLong()?.takeIf { it > 0L }
        val activeSourcesCsv = (fields["activeSourcesCsv"] as? String)?.trim()?.takeIf { it.isNotBlank() }

        val candidate = SubscriptionEntitlement(
            uid = docUid,
            tier = parsedTier,
            status = status,
            accessType = accessType,
            productId = productId,
            startedAtEpochMs = startedAtMs,
            expiresAtEpochMs = if (effectiveIsPermanent && (source == SubscriptionEntitlement.SOURCE_MANUAL || source == SubscriptionEntitlement.SOURCE_ADMIN || source == SubscriptionEntitlement.SOURCE_ADMIN_GRANT)) null else expiresAtMs,
            verifiedAtEpochMs = verifiedAtMs,
            source = source,
            grantedBy = grantedBy,
            transactionId = transactionId,
            isAutoRenewing = isAutoRenewing && !effectiveIsPermanent,
            isServerVerified = serverFlag,
            isPro = effectiveIsPro,
            isPermanent = effectiveIsPermanent,
            plan = rawPlan,
            provider = rawProvider,
            subscriptionStatus = rawSubscriptionStatus,
            paypalSubscriptionId = paypalSubscriptionId,
            welcomeExpiresAtEpochMs = welcomeExpiresAtMs,
            referralExpiresAtEpochMs = referralExpiresAtMs,
            redeemExpiresAtEpochMs = redeemExpiresAtMs,
            activeSourcesCsv = activeSourcesCsv,
            sourceTimestampEpochMs = sourceTimestampMs
        )
        return if (verifyForUser(expectedUid, candidate, nowEpochMs)) {
            candidate
        } else {
            val isPermanentGrant = (effectiveIsPermanent &&
                (source == SubscriptionEntitlement.SOURCE_MANUAL ||
                    source == SubscriptionEntitlement.SOURCE_ADMIN ||
                    source == SubscriptionEntitlement.SOURCE_ADMIN_GRANT)) ||
                (accessType == SubscriptionEntitlement.ACCESS_TYPE_LIFETIME &&
                    (source == SubscriptionEntitlement.SOURCE_ADMIN ||
                        source == SubscriptionEntitlement.SOURCE_ADMIN_GRANT))
            val isClockExpired = parsedTier != SubscriptionTier.FOUNDER_PRO &&
                !isPermanentGrant &&
                expiresAtMs != null &&
                nowEpochMs > expiresAtMs
            SubscriptionEntitlement(
                uid = docUid,
                tier = SubscriptionTier.FREE,
                status = if (isClockExpired) {
                    SubscriptionEntitlement.STATUS_EXPIRED
                } else {
                    status
                },
                accessType = accessType,
                productId = productId,
                startedAtEpochMs = startedAtMs,
                expiresAtEpochMs = expiresAtMs,
                verifiedAtEpochMs = verifiedAtMs,
                source = source,
                grantedBy = grantedBy,
                transactionId = transactionId,
                isAutoRenewing = false,
                isServerVerified = serverFlag,
                isPro = false,
                isPermanent = effectiveIsPermanent,
                plan = rawPlan,
                provider = rawProvider,
                subscriptionStatus = if (isClockExpired) SubscriptionEntitlement.STATUS_EXPIRED else rawSubscriptionStatus,
                paypalSubscriptionId = paypalSubscriptionId,
                sourceTimestampEpochMs = sourceTimestampMs
            )
        }
    }

    /**
     * Resolves the authoritative entitlement when both `/users/{uid}/private/entitlement` and
     * `/users/{uid}` may exist for the same Firebase UID.
     *
     * Guarantees:
     * - Stale FREE / `status == "none"` or expired/revoked PayPal documents never hide a valid
     *   permanent manual PRO grant.
     * - Newer explicit admin revocations (`source in {admin, admin_grant}` && `status == "revoked"`)
     *   properly lock Studio PRO.
     * - Never mixes documents belonging to different UIDs.
     */
    fun resolveEffectiveEntitlement(
        expectedUid: String,
        privateEntitlement: SubscriptionEntitlement?,
        userDocEntitlement: SubscriptionEntitlement?,
        nowEpochMs: Long
    ): SubscriptionEntitlement {
        if (expectedUid.isBlank()) return SubscriptionEntitlement.FREE
        val priv = privateEntitlement?.takeIf { it.uid == expectedUid }
        val user = userDocEntitlement?.takeIf { it.uid == expectedUid }
        if (priv == null && user == null) return SubscriptionEntitlement.FREE
        if (priv == null) return user!!
        if (user == null) return priv

        val privActive = verifyForUser(expectedUid, priv, nowEpochMs)
        val userActive = verifyForUser(expectedUid, user, nowEpochMs)

        if (privActive && userActive) {
            if (priv.tier == SubscriptionTier.FOUNDER_PRO) return priv
            if (user.tier == SubscriptionTier.FOUNDER_PRO) return user
            if (priv.isPermanentPro && !user.isPermanentPro) return priv
            if (user.isPermanentPro && !priv.isPermanentPro) return user
            return if (user.sourceTimestampEpochMs > priv.sourceTimestampEpochMs) user else priv
        }

        if (privActive && !userActive) {
            val userExplicitlyRevoked = user.status.lowercase() == SubscriptionEntitlement.STATUS_REVOKED
            val userIsNewerRevocation = userExplicitlyRevoked &&
                user.sourceTimestampEpochMs > 0L &&
                user.sourceTimestampEpochMs > priv.sourceTimestampEpochMs
            return if (userIsNewerRevocation) user else priv
        }

        if (!privActive && userActive) {
            val privSource = priv.source.lowercase()
            val privAdminRevoked = priv.status.lowercase() == SubscriptionEntitlement.STATUS_REVOKED &&
                (privSource == SubscriptionEntitlement.SOURCE_ADMIN ||
                    privSource == SubscriptionEntitlement.SOURCE_ADMIN_GRANT)
            val privIsNewerRevocation = privAdminRevoked &&
                priv.sourceTimestampEpochMs > 0L &&
                priv.sourceTimestampEpochMs > user.sourceTimestampEpochMs
            return if (privIsNewerRevocation) priv else user
        }

        // Neither is active: preserve revoked or expired status for accurate UI feedback.
        if (priv.status.lowercase() == SubscriptionEntitlement.STATUS_REVOKED) return priv
        if (user.status.lowercase() == SubscriptionEntitlement.STATUS_REVOKED) return user
        if (priv.status.lowercase() == SubscriptionEntitlement.STATUS_EXPIRED) return priv
        if (user.status.lowercase() == SubscriptionEntitlement.STATUS_EXPIRED) return user
        return priv
    }

    /**
     * Classifies a server entitlement fetch failure without ever downgrading a valid
     * same-UID PRO entitlement on transient offline/server errors. Security/auth failures
     * (permission denied, unauthenticated) and UID mismatches always fail closed.
     */
    fun resolveServerFetchFailure(
        signedInUid: String?,
        previousEntitlement: SubscriptionEntitlement?,
        errorCode: String?,
        errorMessage: String?,
        nowEpochMs: Long
    ): Pair<SubscriptionEntitlement, EntitlementVerificationState> {
        val status = EntitlementErrorMapper.classifyStatus(errorCode, errorMessage)
        val isTransient = status == EntitlementVerificationStatus.ERROR_OFFLINE ||
            status == EntitlementVerificationStatus.ERROR_SERVER
        if (isTransient &&
            !signedInUid.isNullOrBlank() &&
            previousEntitlement != null &&
            verifyForUser(signedInUid, previousEntitlement, nowEpochMs)
        ) {
            return previousEntitlement to EntitlementVerificationState(
                status = status,
                message = EntitlementErrorMapper.PRESERVED_PRO_MESSAGE,
                preservingPreviousPro = true,
                isVerifiedFree = false
            )
        }
        return SubscriptionEntitlement.FREE to EntitlementVerificationState(
            status = status,
            message = EntitlementErrorMapper.messageForStatus(status),
            preservingPreviousPro = false,
            isVerifiedFree = false
        )
    }

    /**
     * Enforces immediate entitlement reset whenever Firebase UID changes (sign-out or account switch).
     */
    fun shouldResetOnAccountChange(previousUid: String?, nextUid: String?): Boolean =
        previousUid != nextUid
}

/**
 * Private, UID-isolated Firestore document paths synced with firestore.rules and firebase-blueprint.json.
 */
object NovaCloudPaths {
    private val VALID_UID_REGEX = Regex("^[a-zA-Z0-9_\\-]{4,128}$")

    fun isValidUid(uid: String?): Boolean = !uid.isNullOrBlank() && VALID_UID_REGEX.matches(uid)

    fun isValidDocId(docId: String?): Boolean =
        !docId.isNullOrBlank() && Regex("^[a-zA-Z0-9_\\-]{1,128}$").matches(docId)

    fun userDocument(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid"
    }

    fun profile(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/profile"
    }

    fun entitlement(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/entitlement"
    }

    fun transactionsCollection(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/transactions/items"
    }

    fun favorites(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/favorites"
    }

    fun playlistsCollection(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/playlists/items"
    }

    fun playlistDoc(uid: String, playlistId: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        require(isValidDocId(playlistId)) { "Invalid playlist document ID" }
        return "users/$uid/private/playlists/items/$playlistId"
    }

    fun equalizer(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/equalizer"
    }

    fun studioPro(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/studioPro"
    }

    fun history(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/history"
    }

    fun listeningEventsCollection(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/listeningEvents/items"
    }

    fun listeningEventDoc(uid: String, sessionId: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        require(isValidDocId(sessionId)) { "Invalid listening session ID" }
        return "users/$uid/private/listeningEvents/items/$sessionId"
    }

    fun listeningStats(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/listeningStats"
    }

    fun listeningPeriodsCollection(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/listeningPeriods/items"
    }

    fun listeningPeriodDoc(uid: String, periodKey: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        require(isValidDocId(periodKey)) { "Invalid period key" }
        return "users/$uid/private/listeningPeriods/items/$periodKey"
    }

    fun wrappedSnapshotsCollection(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/wrappedSnapshots/items"
    }

    fun wrappedSnapshotDoc(uid: String, snapshotKey: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        require(isValidDocId(snapshotKey)) { "Invalid wrapped snapshot key" }
        return "users/$uid/private/wrappedSnapshots/items/$snapshotKey"
    }
}

enum class CloudSyncStatus {
    IDLE,
    SYNCING,
    SYNCED,
    ERROR
}

data class CloudSyncState(
    val status: CloudSyncStatus = CloudSyncStatus.IDLE,
    val lastSyncedEpochMs: Long = 0L,
    val syncedSections: List<String> = emptyList(),
    val errorMessage: String? = null
)

/**
 * Maps authentication and credential exceptions into safe, concise, user-friendly messages.
 * Never leaks tokens, API keys, or internal stack traces.
 */
object AuthErrorMapper {
    const val CANCELLED_MESSAGE = "Sign-in was cancelled."
    const val NO_GOOGLE_ACCOUNT_MESSAGE = "No Google account found on this device. Add a Google account in device settings and try again."
    const val NETWORK_ERROR_MESSAGE = "Network unavailable. Check your internet connection and try again."
    const val MISSING_CONFIG_MESSAGE = "Google Sign-In is not yet configured for this build. Enable Google Sign-In and add your SHA-1 fingerprint in Firebase Console."
    const val INVALID_CREDENTIAL_MESSAGE = "Google authentication failed. Please try signing in again."
    const val ACCOUNT_DISABLED_MESSAGE = "This account has been disabled. Contact support for help."
    const val GENERIC_FAILURE_MESSAGE = "Could not complete Google Sign-In. Please try again."

    fun mapErrorMessage(errorCode: String?, rawMessage: String?): String {
        val code = errorCode?.uppercase().orEmpty()
        val msg = rawMessage?.lowercase().orEmpty()
        return when {
            code.contains("CANCEL") || msg.contains("cancel") -> CANCELLED_MESSAGE
            code.contains("NO_CREDENTIAL") || msg.contains("no credentials available") -> NO_GOOGLE_ACCOUNT_MESSAGE
            code.contains("NETWORK") || msg.contains("network") || msg.contains("unable to resolve host") -> NETWORK_ERROR_MESSAGE
            code.contains("MISSING_WEB_CLIENT_ID") || msg.contains("default_web_client_id") || msg.contains("developer_error") || msg.contains("10:") -> MISSING_CONFIG_MESSAGE
            code.contains("USER_DISABLED") || msg.contains("disabled") -> ACCOUNT_DISABLED_MESSAGE
            code.contains("INVALID_CREDENTIAL") || code.contains("INVALID_USER_TOKEN") -> INVALID_CREDENTIAL_MESSAGE
            else -> GENERIC_FAILURE_MESSAGE
        }
    }
}

enum class EntitlementVerificationStatus {
    IDLE,
    LOADING,
    VERIFIED_PRO,
    VERIFIED_FREE,
    ERROR_OFFLINE,
    ERROR_PERMISSION,
    ERROR_PERMISSION_DENIED,
    ERROR_UNAUTHENTICATED,
    ERROR_SERVER;

    val isError: Boolean
        get() = this == ERROR_OFFLINE ||
            this == ERROR_PERMISSION ||
            this == ERROR_PERMISSION_DENIED ||
            this == ERROR_UNAUTHENTICATED ||
            this == ERROR_SERVER
}

data class EntitlementVerificationState(
    val status: EntitlementVerificationStatus = EntitlementVerificationStatus.IDLE,
    val message: String? = null,
    val preservingPreviousPro: Boolean = false,
    val isVerifiedFree: Boolean = false
)

object EntitlementErrorMapper {
    const val PERMISSION_DENIED_MESSAGE =
        "Permission denied while reading subscription status from Firestore. Ensure the latest Firestore security rules are deployed."
    const val UNAUTHENTICATED_MESSAGE =
        "Your sign-in session expired. Sign in with Google again to verify your Studio PRO membership."
    const val OFFLINE_MESSAGE =
        "You appear to be offline. Connect to the internet to verify your Studio PRO membership."
    const val SERVER_ERROR_MESSAGE =
        "Could not reach subscription server. Your plan could not be verified right now — tap Restore Purchases to retry."
    const val PRESERVED_PRO_MESSAGE =
        "Subscription server temporarily unavailable. Keeping your previously verified Studio PRO access."

    fun classifyStatus(errorCode: String?, rawMessage: String?): EntitlementVerificationStatus {
        val code = errorCode?.uppercase().orEmpty()
        val msg = rawMessage?.lowercase().orEmpty()
        return when {
            code.contains("PERMISSION_DENIED") ||
                msg.contains("permission_denied") ||
                msg.contains("missing or insufficient permissions") ->
                EntitlementVerificationStatus.ERROR_PERMISSION_DENIED
            code.contains("UNAUTHENTICATED") ||
                msg.contains("unauthenticated") ||
                msg.contains("invalid authentication credentials") ->
                EntitlementVerificationStatus.ERROR_UNAUTHENTICATED
            code.contains("UNAVAILABLE") ||
                code.contains("NETWORK") ||
                msg.contains("unavailable") ||
                msg.contains("unable to resolve host") ||
                msg.contains("offline") ||
                msg.contains("timeout") ->
                EntitlementVerificationStatus.ERROR_OFFLINE
            else -> EntitlementVerificationStatus.ERROR_SERVER
        }
    }

    fun messageForStatus(status: EntitlementVerificationStatus): String = when (status) {
        EntitlementVerificationStatus.ERROR_PERMISSION,
        EntitlementVerificationStatus.ERROR_PERMISSION_DENIED -> PERMISSION_DENIED_MESSAGE
        EntitlementVerificationStatus.ERROR_UNAUTHENTICATED -> UNAUTHENTICATED_MESSAGE
        EntitlementVerificationStatus.ERROR_OFFLINE -> OFFLINE_MESSAGE
        else -> SERVER_ERROR_MESSAGE
    }
}

data class AuthUiState(
    val isInitialized: Boolean = false,
    val isLoading: Boolean = false,
    val isUpdatingProfile: Boolean = false,
    val isRestoringPurchases: Boolean = false,
    val isFirebaseAvailable: Boolean = false,
    val isGoogleSignInConfigured: Boolean = false,
    val userProfile: AccountProfile? = null,
    val hasCustomPhoto: Boolean = false,
    val entitlement: SubscriptionEntitlement = SubscriptionEntitlement.FREE,
    val verificationStatus: EntitlementVerificationStatus = EntitlementVerificationStatus.IDLE,
    val verificationMessage: String? = null,
    val syncState: CloudSyncState = CloudSyncState(),
    val errorMessage: String? = null,
    val infoMessage: String? = null
) {
    val isSignedIn: Boolean
        get() = userProfile != null && userProfile.uid.isNotBlank()

    val isPremiumActive: Boolean
        get() = isSignedIn && entitlement.isActivePremium(
            signedInUid = userProfile?.uid,
            nowEpochMs = System.currentTimeMillis()
        )

    val isFounderPro: Boolean
        get() = isSignedIn && entitlement.isFounderProForUser(userProfile?.uid)

    val effectiveTier: SubscriptionTier
        get() = if (isSignedIn) {
            entitlement.effectiveTierForUser(
                signedInUid = userProfile?.uid,
                nowEpochMs = System.currentTimeMillis()
            )
        } else {
            SubscriptionTier.FREE
        }
}

/**
 * Pure JVM-testable validation rules for user-editable profile metadata.
 * Prevents empty names, oversized Firestore payloads, and unsafe URI schemes.
 */
object ProfileValidation {
    const val MIN_DISPLAY_NAME_LENGTH = 1
    const val MAX_DISPLAY_NAME_LENGTH = 120
    const val MAX_PHOTO_URL_LENGTH = 500

    fun sanitizeDisplayName(raw: String): String =
        raw.replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
            .take(MAX_DISPLAY_NAME_LENGTH)

    fun validateDisplayName(raw: String): String? {
        val clean = sanitizeDisplayName(raw)
        return when {
            clean.length < MIN_DISPLAY_NAME_LENGTH -> "Display name cannot be empty."
            clean.length > MAX_DISPLAY_NAME_LENGTH -> "Display name must be $MAX_DISPLAY_NAME_LENGTH characters or fewer."
            else -> null
        }
    }

    fun isSafePhotoUrl(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val trimmed = raw.trim()
        if (trimmed.length > MAX_PHOTO_URL_LENGTH) return false
        val lower = trimmed.lowercase()
        return lower.startsWith("https://") ||
            lower.startsWith("http://") ||
            lower.startsWith("file://")
    }
}

data class ProfileArtistSummary(
    val name: String,
    val artworkUri: String,
    val playCount: Int,
    val totalListeningMs: Long
)

data class ProfilePlaylistSummary(
    val id: Long,
    val name: String,
    val songCount: Int,
    val artworkUri: String?
)

data class ProfileListeningStats(
    val totalListeningMs: Long = 0L,
    val totalPlays: Int = 0,
    val uniqueTracks: Int = 0,
    val uniqueArtists: Int = 0,
    val activeDaysCount: Int = 0,
    val favoriteCount: Int = 0,
    val playlistCount: Int = 0,
    val topArtists: List<ProfileArtistSummary> = emptyList(),
    val playlists: List<ProfilePlaylistSummary> = emptyList()
)

/**
 * Lifetime actual music playback time state stored on `users/{uid}/private/profile`
 * under the field `totalListeningMinutes`. Strictly separate from Studio PRO balance/minutes.
 */
data class ListeningMinutesState(
    val uid: String = "",
    val minutes: Long = 0L,
    val isLoading: Boolean = false,
    val hasLoadedFromCloud: Boolean = false,
    val errorMessage: String? = null,
    val lastSyncedEpochMs: Long = 0L
)

/**
 * Pure, JVM-testable conversion, bounds clamping, monotonic merging, and formatting helpers
 * for the account `totalListeningMinutes` Firestore field.
 */
object ListeningMinutesCalculator {
    const val FIRESTORE_FIELD_TOTAL_LISTENING_MINUTES = "totalListeningMinutes"
    const val MS_PER_MINUTE = 60_000L
    const val MAX_TOTAL_LISTENING_MINUTES = 100_000_000L

    fun clampMinutes(rawMinutes: Long): Long =
        rawMinutes.coerceIn(0L, MAX_TOTAL_LISTENING_MINUTES)

    fun msToWholeMinutes(totalListeningMs: Long): Long =
        clampMinutes(totalListeningMs.coerceAtLeast(0L) / MS_PER_MINUTE)

    fun mergeMonotonicMinutes(cloudMinutes: Long, localMinutes: Long): Long =
        maxOf(clampMinutes(cloudMinutes), clampMinutes(localMinutes))

    fun formatTotalMinutes(minutes: Long): String {
        val safe = clampMinutes(minutes)
        return String.format(java.util.Locale.US, "%,d min", safe)
    }

    fun mapFirestoreErrorMessage(errorCode: String?, rawMessage: String?): String {
        val code = errorCode?.uppercase().orEmpty()
        val msg = rawMessage?.lowercase().orEmpty()
        return when {
            code.contains("PERMISSION_DENIED") || msg.contains("permission_denied") ||
                msg.contains("missing or insufficient permissions") ->
                "Unable to sync listening minutes (permission denied)."
            code.contains("UNAVAILABLE") || code.contains("NETWORK") ||
                msg.contains("unavailable") || msg.contains("offline") ||
                msg.contains("unable to resolve host") || msg.contains("timeout") ->
                "Offline — listening minutes will sync when reconnected."
            else ->
                "Could not sync listening minutes. Tap to retry."
        }
    }
}

/**
 * Canonical endpoints for the NOVA MUSIC official website purchase flow & rewards backend.
 */
object NovaRewardsConfig {
    const val OFFICIAL_WEBSITE_URL = "https://nova-website-1tg.pages.dev"
    const val OFFICIAL_PRO_PURCHASE_URL = "https://nova-website-1tg.pages.dev/pro"
    const val WELCOME_DURATION_MS = 7L * 24L * 60L * 60L * 1000L
    const val REFERRAL_DURATION_MS = 24L * 60L * 60L * 1000L
}

object RewardDurationFormatter {
    fun formatRemaining(remainingMs: Long): String {
        if (remainingMs <= 0L) return "Expired"
        val totalMinutes = (remainingMs + 59_999L) / 60_000L
        val days = totalMinutes / (24L * 60L)
        val hours = (totalMinutes % (24L * 60L)) / 60L
        val minutes = totalMinutes % 60L
        return when {
            days > 0L && hours > 0L -> "${days}d ${hours}h left"
            days > 0L -> "${days}d left"
            hours > 0L && minutes > 0L -> "${hours}h ${minutes}m left"
            hours > 0L -> "${hours}h left"
            else -> "${minutes.coerceAtLeast(1L)}m left"
        }
    }

    fun formatDurationLabel(durationMs: Long): String {
        val totalHours = ((durationMs + 1_799_999L) / 3_600_000L).coerceAtLeast(1L)
        return when {
            totalHours >= 24L && totalHours % 24L == 0L -> {
                val days = totalHours / 24L
                if (days == 1L) "1 day" else "$days days"
            }
            totalHours == 1L -> "1 hour"
            else -> "$totalHours hours"
        }
    }
}

data class WelcomeRewardUiState(
    val claimed: Boolean = false,
    val active: Boolean = false,
    val status: String = "eligible",
    val startedAtEpochMs: Long? = null,
    val expiresAtEpochMs: Long? = null,
    val remainingMs: Long = 0L,
    val durationMs: Long = NovaRewardsConfig.WELCOME_DURATION_MS
)

data class ReferralUiState(
    val referralCode: String? = null,
    val inviteLink: String? = null,
    val appInviteLink: String? = null,
    val invitedRewardClaimed: Boolean = false,
    val invitedRewardActive: Boolean = false,
    val expiresAtEpochMs: Long? = null,
    val remainingMs: Long = 0L,
    val pendingIncomingCode: String? = null
)

data class RedeemUiState(
    val isSubmitting: Boolean = false,
    val active: Boolean = false,
    val expiresAtEpochMs: Long? = null,
    val remainingMs: Long = 0L,
    val lastLabel: String? = null,
    val lastDurationMs: Long? = null,
    val totalRedeemedCount: Int = 0,
    val successMessage: String? = null,
    val errorMessage: String? = null
)

data class RewardsUiState(
    val isLoading: Boolean = false,
    val welcome: WelcomeRewardUiState = WelcomeRewardUiState(),
    val referral: ReferralUiState = ReferralUiState(),
    val redeem: RedeemUiState = RedeemUiState(),
    val welcomeBannerMessage: String? = null,
    val referralBannerMessage: String? = null,
    val errorMessage: String? = null,
    val activeSources: List<String> = emptyList(),
    val billingActive: Boolean = false,
    val billingSource: String? = null,
    val serverTimeEpochMs: Long = 0L,
    val officialProUrl: String = NovaRewardsConfig.OFFICIAL_PRO_PURCHASE_URL
)
