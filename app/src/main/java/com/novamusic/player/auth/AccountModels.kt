package com.novamusic.player.auth

/**
 * Subscription tier for a NOVA MUSIC account.
 * Authoritative status comes strictly from server-verified Firestore entitlements bound to Firebase UID.
 */
enum class SubscriptionTier(val label: String) {
    FREE("Free"),
    PREMIUM("Premium")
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
    val productId: String? = null,
    val expiresAtEpochMs: Long? = null,
    val verifiedAtEpochMs: Long = 0L,
    val source: String = SOURCE_NONE,
    val isServerVerified: Boolean = false
) {
    fun isActivePremium(signedInUid: String?, nowEpochMs: Long): Boolean =
        EntitlementVerifier.verifyForUser(signedInUid, this, nowEpochMs)

    companion object {
        const val STATUS_NONE = "none"
        const val STATUS_ACTIVE = "active"
        const val STATUS_TRIALING = "trialing"
        const val STATUS_GRACE = "grace"
        const val STATUS_EXPIRED = "expired"
        const val STATUS_REVOKED = "revoked"

        const val SOURCE_NONE = "none"
        const val SOURCE_PLAY_BILLING_SERVER = "play_billing_server"
        const val SOURCE_STRIPE_SERVER = "stripe_server"
        const val SOURCE_ADMIN_GRANT = "admin_grant"

        val FREE = SubscriptionEntitlement()
    }
}

/**
 * Pure, JVM-testable verifier guaranteeing Premium access cannot be granted by:
 * - missing or signed-out Firebase UID
 * - mismatched UID from a previously signed-in account
 * - unverified client-side flags or local preferences
 * - expired, revoked, or unknown subscription statuses
 */
object EntitlementVerifier {
    private val ACTIVE_STATUSES = setOf(
        SubscriptionEntitlement.STATUS_ACTIVE,
        SubscriptionEntitlement.STATUS_TRIALING,
        SubscriptionEntitlement.STATUS_GRACE
    )

    private val TRUSTED_SOURCES = setOf(
        SubscriptionEntitlement.SOURCE_PLAY_BILLING_SERVER,
        SubscriptionEntitlement.SOURCE_STRIPE_SERVER,
        SubscriptionEntitlement.SOURCE_ADMIN_GRANT
    )

    fun verifyForUser(
        signedInUid: String?,
        entitlement: SubscriptionEntitlement?,
        nowEpochMs: Long
    ): Boolean {
        if (signedInUid.isNullOrBlank() || entitlement == null) return false
        if (!entitlement.isServerVerified) return false
        if (entitlement.uid != signedInUid) return false
        if (entitlement.tier != SubscriptionTier.PREMIUM) return false
        if (entitlement.status.lowercase() !in ACTIVE_STATUSES) return false
        if (entitlement.source.lowercase() !in TRUSTED_SOURCES) return false
        if (entitlement.verifiedAtEpochMs <= 0L) return false
        val expiresAt = entitlement.expiresAtEpochMs
        if (expiresAt != null && expiresAt > 0L && nowEpochMs > expiresAt) return false
        return true
    }

    /**
     * Parses raw Firestore document fields safely without trusting client-injected booleans.
     * Only documents with an explicit trusted server verification marker and matching UID qualify.
     */
    fun fromServerMap(
        expectedUid: String,
        fields: Map<String, Any?>,
        nowEpochMs: Long
    ): SubscriptionEntitlement {
        if (expectedUid.isBlank()) return SubscriptionEntitlement.FREE
        val docUid = (fields["uid"] as? String)?.trim().orEmpty()
        if (docUid != expectedUid) return SubscriptionEntitlement.FREE

        val rawTier = (fields["tier"] as? String)?.trim()?.uppercase()
        val parsedTier = if (rawTier == SubscriptionTier.PREMIUM.name) {
            SubscriptionTier.PREMIUM
        } else {
            SubscriptionTier.FREE
        }
        val status = (fields["status"] as? String)?.trim()?.lowercase().orEmpty()
            .ifBlank { SubscriptionEntitlement.STATUS_NONE }
        val source = (fields["source"] as? String)?.trim()?.lowercase().orEmpty()
            .ifBlank { SubscriptionEntitlement.SOURCE_NONE }
        val verifiedAtMs = (fields["verifiedAtEpochMs"] as? Number)?.toLong() ?: 0L
        val expiresAtMs = (fields["expiresAtEpochMs"] as? Number)?.toLong()?.takeIf { it > 0L }
        val serverFlag = fields["serverVerified"] as? Boolean == true
        val productId = (fields["productId"] as? String)?.trim()?.takeIf { it.isNotBlank() }

        val candidate = SubscriptionEntitlement(
            uid = docUid,
            tier = parsedTier,
            status = status,
            productId = productId,
            expiresAtEpochMs = expiresAtMs,
            verifiedAtEpochMs = verifiedAtMs,
            source = source,
            isServerVerified = serverFlag
        )
        return if (verifyForUser(expectedUid, candidate, nowEpochMs)) {
            candidate
        } else {
            SubscriptionEntitlement(
                uid = docUid,
                tier = SubscriptionTier.FREE,
                status = if (expiresAtMs != null && nowEpochMs > expiresAtMs) {
                    SubscriptionEntitlement.STATUS_EXPIRED
                } else {
                    status
                },
                productId = productId,
                expiresAtEpochMs = expiresAtMs,
                verifiedAtEpochMs = verifiedAtMs,
                source = source,
                isServerVerified = serverFlag
            )
        }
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

    fun profile(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/profile"
    }

    fun entitlement(uid: String): String {
        require(isValidUid(uid)) { "Invalid Firebase UID" }
        return "users/$uid/private/entitlement"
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
