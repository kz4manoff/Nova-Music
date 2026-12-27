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

    val isPayPalPro: Boolean
        get() = isServerVerified &&
            tier == SubscriptionTier.PRO &&
            source.lowercase() == SOURCE_PAYPAL_SERVER

    val isPlayBillingPro: Boolean
        get() = isServerVerified &&
            tier == SubscriptionTier.PRO &&
            source.lowercase() == SOURCE_PLAY_BILLING_SERVER

    val isPermanentPro: Boolean
        get() = isFounderPro || isLifetimeAdminGrant || isPermanentManualGrant

    val sourceDisplayLabel: String
        get() = when {
            isFounderPro -> "Founder PRO (Permanent)"
            isPermanentManualGrant -> "Manual Grant (Permanent)"
            isLifetimeAdminGrant -> "Admin Grant (Lifetime)"
            isAdminGranted && tier == SubscriptionTier.PRO -> "Admin Grant (Temporary)"
            isPayPalPro -> "PayPal Subscription"
            isPlayBillingPro -> if (accessType?.lowercase() == ACCESS_TYPE_LIFETIME || isPermanent) {
                "Google Play (Lifetime)"
            } else {
                "Google Play Subscription"
            }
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
    private val ACTIVE_STATUSES = setOf(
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
        SubscriptionEntitlement.SOURCE_MANUAL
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
     * Evaluates the safe entitlement & verification state when Firestore/backend verification fails.
     *
     * Guarantees:
     * - Never downgrades a valid previously verified active PRO entitlement for the SAME UID
     *   during transient network, timeout, or server unavailability errors.
     * - Always fails closed on `PERMISSION_DENIED`, `UNAUTHENTICATED`, UID mismatch, or expired PRO.
     * - Never labels a failed check as verified FREE.
     */
    fun resolveServerFetchFailure(
        signedInUid: String?,
        previousEntitlement: SubscriptionEntitlement?,
        errorCode: String?,
        errorMessage: String?,
        nowEpochMs: Long
    ): Pair<SubscriptionEntitlement, EntitlementVerificationState> {
        val status = EntitlementErrorMapper.classifyStatus(errorCode, errorMessage)
        val isAuthOrPermissionError = status == EntitlementVerificationStatus.ERROR_PERMISSION_DENIED ||
            status == EntitlementVerificationStatus.ERROR_UNAUTHENTICATED
        val canPreservePrevious = !signedInUid.isNullOrBlank() &&
            !isAuthOrPermissionError &&
            previousEntitlement != null &&
            previousEntitlement.uid == signedInUid &&
            verifyForUser(signedInUid, previousEntitlement, nowEpochMs)

        if (canPreservePrevious) {
            val baseMsg = EntitlementErrorMapper.mapMessage(status, errorMessage)
            val kept = EntitlementVerificationState(
                status = status,
                message = "$baseMsg Keeping previously verified ${previousEntitlement!!.sourceDisplayLabel}.",
                errorCode = errorCode,
                lastCheckedEpochMs = nowEpochMs,
                preservingPreviousPro = true
            )
            return previousEntitlement to kept
        }

        val failedState = EntitlementVerificationState(
            status = status,
            message = EntitlementErrorMapper.mapMessage(status, errorMessage),
            errorCode = errorCode,
            lastCheckedEpochMs = nowEpochMs,
            preservingPreviousPro = false
        )
        return SubscriptionEntitlement.FREE to failedState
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
    VERIFYING,
    VERIFIED_PRO,
    VERIFIED_FREE,
    ERROR_OFFLINE,
    ERROR_PERMISSION_DENIED,
    ERROR_UNAUTHENTICATED,
    ERROR_SERVER,
    NOT_CONFIGURED
}

data class EntitlementVerificationState(
    val status: EntitlementVerificationStatus = EntitlementVerificationStatus.IDLE,
    val message: String? = null,
    val errorCode: String? = null,
    val httpCode: Int? = null,
    val lastCheckedEpochMs: Long = 0L,
    val preservingPreviousPro: Boolean = false
) {
    val isVerifying: Boolean
        get() = status == EntitlementVerificationStatus.VERIFYING

    val isVerifiedFree: Boolean
        get() = status == EntitlementVerificationStatus.VERIFIED_FREE

    val isError: Boolean
        get() = status == EntitlementVerificationStatus.ERROR_OFFLINE ||
            status == EntitlementVerificationStatus.ERROR_PERMISSION_DENIED ||
            status == EntitlementVerificationStatus.ERROR_UNAUTHENTICATED ||
            status == EntitlementVerificationStatus.ERROR_SERVER ||
            status == EntitlementVerificationStatus.NOT_CONFIGURED
}

/**
 * Classifies Firestore and backend entitlement verification failures into distinct,
 * honest, credential-free user-facing states without masking permission denials as offline errors.
 */
object EntitlementErrorMapper {
    const val OFFLINE_MESSAGE = "Network unavailable while checking Studio PRO."
    const val PERMISSION_DENIED_MESSAGE = "Subscription read was denied by Firestore security rules. Deploy updated firestore.rules for nova-broadcast."
    const val UNAUTHENTICATED_MESSAGE = "Your Google session needs to be refreshed. Sign in again to verify Studio PRO."
    const val SERVER_ERROR_MESSAGE = "Could not verify Studio PRO with the server right now."
    const val NOT_CONFIGURED_MESSAGE = "Cloud verification is not configured in this build."

    fun classifyStatus(errorCode: String?, rawMessage: String?): EntitlementVerificationStatus {
        val code = errorCode?.uppercase().orEmpty()
        val msg = rawMessage?.lowercase().orEmpty()
        return when {
            code.contains("PERMISSION_DENIED") || msg.contains("permission_denied") || msg.contains("missing or insufficient permissions") ->
                EntitlementVerificationStatus.ERROR_PERMISSION_DENIED
            code.contains("UNAUTHENTICATED") || msg.contains("unauthenticated") || msg.contains("invalid_token") || msg.contains("invalid user token") ->
                EntitlementVerificationStatus.ERROR_UNAUTHENTICATED
            code.contains("NETWORK") ||
                code.contains("UNKNOWNHOST") ||
                code.contains("CONNECTEXCEPTION") ||
                code.contains("SOCKETTIMEOUT") ||
                msg.contains("unable to resolve host") ||
                msg.contains("network") ||
                msg.contains("offline") ||
                msg.contains("failed to connect") ||
                msg.contains("timeout") ||
                msg.contains("deadline_exceeded") ||
                msg.contains("unavailable") ->
                EntitlementVerificationStatus.ERROR_OFFLINE
            else -> EntitlementVerificationStatus.ERROR_SERVER
        }
    }

    fun mapMessage(status: EntitlementVerificationStatus, rawMessage: String? = null): String = when (status) {
        EntitlementVerificationStatus.ERROR_PERMISSION_DENIED -> PERMISSION_DENIED_MESSAGE
        EntitlementVerificationStatus.ERROR_UNAUTHENTICATED -> UNAUTHENTICATED_MESSAGE
        EntitlementVerificationStatus.ERROR_OFFLINE -> OFFLINE_MESSAGE
        EntitlementVerificationStatus.NOT_CONFIGURED -> NOT_CONFIGURED_MESSAGE
        EntitlementVerificationStatus.ERROR_SERVER -> SERVER_ERROR_MESSAGE
        else -> rawMessage?.takeIf { it.isNotBlank() }.orEmpty()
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
    val verificationState: EntitlementVerificationState = EntitlementVerificationState(),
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
