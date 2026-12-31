package com.novamusic.player.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSecurityTest {

    private val nowMs = 1_766_800_000_000L
    private val oneMonthLaterMs = nowMs + 30L * 24L * 60L * 60L * 1000L
    private val yesterdayMs = nowMs - 24L * 60L * 60L * 1000L

    @Test
    fun verifyForUserAcceptsValidServerVerifiedProMatchingUid() {
        val entitlement = SubscriptionEntitlement(
            uid = "user_abc_123",
            tier = SubscriptionTier.PRO,
            status = SubscriptionEntitlement.STATUS_ACTIVE,
            productId = "nova_studio_pro_monthly",
            startedAtEpochMs = yesterdayMs,
            expiresAtEpochMs = oneMonthLaterMs,
            verifiedAtEpochMs = nowMs - 5_000L,
            source = SubscriptionEntitlement.SOURCE_PLAY_BILLING_SERVER,
            transactionId = "GPA.1234-5678",
            isAutoRenewing = true,
            isServerVerified = true
        )
        assertTrue(EntitlementVerifier.verifyForUser("user_abc_123", entitlement, nowMs))
        assertTrue(entitlement.isActivePremium("user_abc_123", nowMs))
        assertEquals(SubscriptionTier.PRO, entitlement.effectiveTierForUser("user_abc_123", nowMs))
        assertFalse(entitlement.isFounderProForUser("user_abc_123"))
    }

    @Test
    fun verifyForUserHandlesFounderProPermanentAndRejectsSpoofedFounder() {
        val founder = SubscriptionEntitlement(
            uid = "founder_uid_001",
            tier = SubscriptionTier.FOUNDER_PRO,
            status = SubscriptionEntitlement.STATUS_ACTIVE,
            productId = "founder_pro_permanent",
            startedAtEpochMs = yesterdayMs,
            expiresAtEpochMs = null,
            verifiedAtEpochMs = nowMs - 1_000L,
            source = SubscriptionEntitlement.SOURCE_FOUNDER_GRANT,
            isServerVerified = true
        )
        // Permanent access even far in the future
        val tenYearsLater = nowMs + 10L * 365L * 24L * 60L * 60L * 1000L
        assertTrue(EntitlementVerifier.verifyForUser("founder_uid_001", founder, tenYearsLater))
        assertTrue(founder.isFounderProForUser("founder_uid_001"))
        assertEquals(SubscriptionTier.FOUNDER_PRO, founder.effectiveTierForUser("founder_uid_001", tenYearsLater))

        // Reject spoofed founder without serverVerified or wrong source or wrong UID
        assertFalse(EntitlementVerifier.isFounderProForUser("other_uid", founder))
        assertFalse(EntitlementVerifier.isFounderProForUser("founder_uid_001", founder.copy(isServerVerified = false)))
        assertFalse(
            EntitlementVerifier.verifyForUser(
                "founder_uid_001",
                founder.copy(source = SubscriptionEntitlement.SOURCE_PLAY_BILLING_SERVER),
                nowMs
            )
        )
    }

    @Test
    fun verifyForUserRejectsUnverifiedSpoofedOrMismatchedEntitlements() {
        val validBase = SubscriptionEntitlement(
            uid = "user_abc_123",
            tier = SubscriptionTier.PRO,
            status = SubscriptionEntitlement.STATUS_ACTIVE,
            expiresAtEpochMs = oneMonthLaterMs,
            verifiedAtEpochMs = nowMs - 1_000L,
            source = SubscriptionEntitlement.SOURCE_PLAY_BILLING_SERVER,
            isServerVerified = true
        )

        // Signed out / blank UID
        assertFalse(EntitlementVerifier.verifyForUser(null, validBase, nowMs))
        assertFalse(EntitlementVerifier.verifyForUser("", validBase, nowMs))

        // Different account UID (account switching isolation)
        assertFalse(EntitlementVerifier.verifyForUser("user_other_999", validBase, nowMs))

        // Client-side unverified flag
        assertFalse(EntitlementVerifier.verifyForUser("user_abc_123", validBase.copy(isServerVerified = false), nowMs))

        // Untrusted source string
        assertFalse(EntitlementVerifier.verifyForUser("user_abc_123", validBase.copy(source = "local_prefs"), nowMs))

        // Missing verification timestamp
        assertFalse(EntitlementVerifier.verifyForUser("user_abc_123", validBase.copy(verifiedAtEpochMs = 0L), nowMs))

        // Expired subscription
        assertFalse(EntitlementVerifier.verifyForUser("user_abc_123", validBase.copy(expiresAtEpochMs = yesterdayMs), nowMs))

        // On-hold subscription
        assertFalse(
            EntitlementVerifier.verifyForUser(
                "user_abc_123",
                validBase.copy(status = SubscriptionEntitlement.STATUS_ON_HOLD),
                nowMs
            )
        )

        // Canceled remains active before expiry, blocked after expiry
        assertTrue(
            EntitlementVerifier.verifyForUser(
                "user_abc_123",
                validBase.copy(status = SubscriptionEntitlement.STATUS_CANCELED, expiresAtEpochMs = oneMonthLaterMs),
                nowMs
            )
        )
        assertFalse(
            EntitlementVerifier.verifyForUser(
                "user_abc_123",
                validBase.copy(status = SubscriptionEntitlement.STATUS_CANCELED, expiresAtEpochMs = yesterdayMs),
                nowMs
            )
        )

        // Revoked subscription
        assertFalse(
            EntitlementVerifier.verifyForUser(
                "user_abc_123",
                validBase.copy(status = SubscriptionEntitlement.STATUS_REVOKED),
                nowMs
            )
        )

        // Free tier even if serverVerified
        assertFalse(
            EntitlementVerifier.verifyForUser(
                "user_abc_123",
                validBase.copy(tier = SubscriptionTier.FREE),
                nowMs
            )
        )
    }

    @Test
    fun fromServerMapFailsClosedOnTamperedOrMismatchedPayload() {
        val mismatched = EntitlementVerifier.fromServerMap(
            expectedUid = "user_alice",
            fields = mapOf(
                "uid" to "user_bob",
                "tier" to "PREMIUM",
                "status" to "active",
                "source" to "play_billing_server",
                "serverVerified" to true,
                "verifiedAtEpochMs" to nowMs
            ),
            nowEpochMs = nowMs
        )
        assertEquals(SubscriptionTier.FREE, mismatched.tier)
        assertFalse(mismatched.isActivePremium("user_alice", nowMs))

        val spoofedClient = EntitlementVerifier.fromServerMap(
            expectedUid = "user_alice",
            fields = mapOf(
                "uid" to "user_alice",
                "tier" to "PREMIUM",
                "status" to "active",
                "source" to "client_override",
                "serverVerified" to false,
                "verifiedAtEpochMs" to nowMs
            ),
            nowEpochMs = nowMs
        )
        assertEquals(SubscriptionTier.FREE, spoofedClient.tier)
        assertFalse(spoofedClient.isActivePremium("user_alice", nowMs))

        val expired = EntitlementVerifier.fromServerMap(
            expectedUid = "user_alice",
            fields = mapOf(
                "uid" to "user_alice",
                "tier" to "PREMIUM",
                "status" to "active",
                "source" to "play_billing_server",
                "serverVerified" to true,
                "verifiedAtEpochMs" to nowMs - 10_000L,
                "expiresAtEpochMs" to yesterdayMs
            ),
            nowEpochMs = nowMs
        )
        assertEquals(SubscriptionTier.FREE, expired.tier)
        assertEquals(SubscriptionEntitlement.STATUS_EXPIRED, expired.status)

        val valid = EntitlementVerifier.fromServerMap(
            expectedUid = "user_alice",
            fields = mapOf(
                "uid" to "user_alice",
                "tier" to "PREMIUM",
                "status" to "active",
                "productId" to "nova_pro_yearly",
                "source" to "play_billing_server",
                "serverVerified" to true,
                "verifiedAtEpochMs" to nowMs - 2_000L,
                "expiresAtEpochMs" to oneMonthLaterMs
            ),
            nowEpochMs = nowMs
        )
        assertEquals(SubscriptionTier.PRO, valid.tier)
        assertTrue(valid.isActivePremium("user_alice", nowMs))

        // Backward compatibility: legacy "PREMIUM" maps to SubscriptionTier.PRO
        assertEquals(SubscriptionTier.PRO, SubscriptionTier.fromRawString("PREMIUM"))
        assertEquals(SubscriptionTier.FOUNDER_PRO, SubscriptionTier.fromRawString("FOUNDER_PRO"))
        assertEquals(SubscriptionTier.FREE, SubscriptionTier.fromRawString("UNKNOWN"))
    }

    @Test
    fun accountSwitchDetectionForcesEntitlementReset() {
        assertFalse(EntitlementVerifier.shouldResetOnAccountChange("uid_1", "uid_1"))
        assertTrue(EntitlementVerifier.shouldResetOnAccountChange("uid_1", "uid_2"))
        assertTrue(EntitlementVerifier.shouldResetOnAccountChange("uid_1", null))
        assertTrue(EntitlementVerifier.shouldResetOnAccountChange(null, "uid_1"))
    }

    @Test
    fun cloudPathsIsolateDistinctAccountsAndRejectInvalidIds() {
        assertTrue(NovaCloudPaths.isValidUid("abcDEF_123-xyz"))
        assertFalse(NovaCloudPaths.isValidUid("a/b/c"))
        assertFalse(NovaCloudPaths.isValidUid("../other"))
        assertFalse(NovaCloudPaths.isValidUid("ab"))

        assertNotEquals(
            NovaCloudPaths.favorites("user_one"),
            NovaCloudPaths.favorites("user_two")
        )
        assertNotEquals(
            NovaCloudPaths.entitlement("user_one"),
            NovaCloudPaths.entitlement("user_two")
        )
        assertNotEquals(
            NovaCloudPaths.playlistDoc("user_one", "42"),
            NovaCloudPaths.playlistDoc("user_two", "42")
        )
        assertEquals("users/user_one", NovaCloudPaths.userDocument("user_one"))
        assertEquals("users/user_one/private/entitlement", NovaCloudPaths.entitlement("user_one"))
        assertEquals("users/user_one/private/transactions/items", NovaCloudPaths.transactionsCollection("user_one"))
        assertEquals("users/user_one/private/playlists/items/42", NovaCloudPaths.playlistDoc("user_one", "42"))
    }

    @Test
    fun permanentManualProGrantWorksWithoutPaypalIdOrExpirationDate() {
        val manualDoc = mapOf<String, Any?>(
            "uid" to "owner_firebase_uid",
            "isPro" to true,
            "permanent" to true,
            "plan" to "permanent",
            "provider" to "manual",
            "subscriptionStatus" to "active",
            "expiresAtEpochMs" to null,
            "paypalSubscriptionId" to null
        )
        val parsed = EntitlementVerifier.fromServerMap("owner_firebase_uid", manualDoc, nowMs)
        val twentyYearsLater = nowMs + 20L * 365L * 24L * 60L * 60L * 1000L

        assertEquals(SubscriptionTier.PRO, parsed.tier)
        assertEquals(SubscriptionEntitlement.STATUS_ACTIVE, parsed.status)
        assertEquals(SubscriptionEntitlement.ACCESS_TYPE_LIFETIME, parsed.accessType)
        assertEquals(SubscriptionEntitlement.SOURCE_MANUAL, parsed.source)
        assertTrue(parsed.isPro)
        assertTrue(parsed.isPermanent)
        assertTrue(parsed.isPermanentManualGrant)
        assertTrue(parsed.isPermanentPro)
        assertEquals(null, parsed.expiresAtEpochMs)
        assertEquals(null, parsed.paypalSubscriptionId)
        assertTrue(parsed.isActivePremium("owner_firebase_uid", nowMs))
        assertTrue(parsed.isActivePremium("owner_firebase_uid", twentyYearsLater))
        assertEquals(SubscriptionTier.PRO, parsed.effectiveTierForUser("owner_firebase_uid", twentyYearsLater))

        // Must never unlock for a different UID or signed-out session
        assertFalse(parsed.isActivePremium("other_uid_999", nowMs))
        assertFalse(parsed.isActivePremium(null, nowMs))

        // Leftover tier == "FREE" must not suppress an explicit permanent active manual grant
        val staleTierField = manualDoc + ("tier" to "FREE")
        val parsedWithStaleTier = EntitlementVerifier.fromServerMap("owner_firebase_uid", staleTierField, nowMs)
        assertTrue(parsedWithStaleTier.isActivePremium("owner_firebase_uid", nowMs))

        // Revoked, expired, isPro=false, or explicitly serverVerified=false MUST fail closed
        assertFalse(
            EntitlementVerifier.fromServerMap(
                "owner_firebase_uid",
                manualDoc + ("subscriptionStatus" to "revoked"),
                nowMs
            ).isActivePremium("owner_firebase_uid", nowMs)
        )
        assertFalse(
            EntitlementVerifier.fromServerMap(
                "owner_firebase_uid",
                manualDoc + ("isPro" to false),
                nowMs
            ).isActivePremium("owner_firebase_uid", nowMs)
        )
        assertFalse(
            EntitlementVerifier.fromServerMap(
                "owner_firebase_uid",
                manualDoc + ("serverVerified" to false),
                nowMs
            ).isActivePremium("owner_firebase_uid", nowMs)
        )
    }

    @Test
    fun temporaryExpiredRevokedAndPaypalActiveEntitlementsEvaluateAccurately() {
        // Active PayPal subscription (canonical server schema)
        val paypalActive = EntitlementVerifier.fromServerMap(
            expectedUid = "paypal_user_1",
            fields = mapOf(
                "uid" to "paypal_user_1",
                "tier" to "PRO",
                "status" to "active",
                "source" to "paypal_server",
                "paypalSubscriptionId" to "I-BW452GLLEP1G",
                "verifiedAtEpochMs" to nowMs - 1_000L,
                "expiresAtEpochMs" to oneMonthLaterMs,
                "serverVerified" to true
            ),
            nowEpochMs = nowMs
        )
        assertTrue(paypalActive.isActivePremium("paypal_user_1", nowMs))
        assertEquals(SubscriptionTier.PRO, paypalActive.tier)
        assertEquals("I-BW452GLLEP1G", paypalActive.paypalSubscriptionId)

        // Expired temporary PRO
        val expiredTemp = EntitlementVerifier.fromServerMap(
            expectedUid = "temp_user_1",
            fields = mapOf(
                "uid" to "temp_user_1",
                "tier" to "PRO",
                "status" to "active",
                "accessType" to "temporary",
                "source" to "admin",
                "verifiedAtEpochMs" to yesterdayMs,
                "expiresAtEpochMs" to yesterdayMs + 3_600_000L,
                "serverVerified" to true
            ),
            nowEpochMs = nowMs
        )
        assertFalse(expiredTemp.isActivePremium("temp_user_1", nowMs))
        assertEquals(SubscriptionTier.FREE, expiredTemp.tier)
        assertEquals(SubscriptionEntitlement.STATUS_EXPIRED, expiredTemp.status)

        // Revoked PRO
        val revoked = EntitlementVerifier.fromServerMap(
            expectedUid = "revoked_user_1",
            fields = mapOf(
                "uid" to "revoked_user_1",
                "tier" to "FREE",
                "status" to "revoked",
                "source" to "admin",
                "verifiedAtEpochMs" to nowMs,
                "serverVerified" to true
            ),
            nowEpochMs = nowMs
        )
        assertFalse(revoked.isActivePremium("revoked_user_1", nowMs))
        assertEquals(SubscriptionEntitlement.STATUS_REVOKED, revoked.status)
    }

    @Test
    fun resolveEffectiveEntitlementPreservesManualPermanentProAgainstStaleFreeOrPaypalRevoked() {
        val uid = "owner_uid_42"
        val manualPermanent = EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = mapOf(
                "uid" to uid,
                "isPro" to true,
                "permanent" to true,
                "plan" to "permanent",
                "provider" to "manual",
                "subscriptionStatus" to "active",
                "expiresAtEpochMs" to null
            ),
            nowEpochMs = nowMs
        )
        val staleFreePrivate = SubscriptionEntitlement(
            uid = uid,
            tier = SubscriptionTier.FREE,
            status = SubscriptionEntitlement.STATUS_NONE,
            verifiedAtEpochMs = nowMs,
            isServerVerified = true
        )
        val resolvedOverFree = EntitlementVerifier.resolveEffectiveEntitlement(
            expectedUid = uid,
            privateEntitlement = staleFreePrivate,
            userDocEntitlement = manualPermanent,
            nowEpochMs = nowMs
        )
        assertTrue(resolvedOverFree.isActivePremium(uid, nowMs))
        assertTrue(resolvedOverFree.isPermanentManualGrant)

        val paypalRevoked = EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = mapOf(
                "uid" to uid,
                "tier" to "FREE",
                "status" to "revoked",
                "source" to "paypal_server",
                "verifiedAtEpochMs" to nowMs - 1_000L,
                "serverVerified" to true
            ),
            nowEpochMs = nowMs
        )
        val resolvedOverPaypal = EntitlementVerifier.resolveEffectiveEntitlement(
            expectedUid = uid,
            privateEntitlement = paypalRevoked,
            userDocEntitlement = manualPermanent,
            nowEpochMs = nowMs
        )
        assertTrue(resolvedOverPaypal.isActivePremium(uid, nowMs))

        // Newer explicit admin revocation properly locks the account
        val adminRevoked = EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = mapOf(
                "uid" to uid,
                "tier" to "FREE",
                "status" to "revoked",
                "source" to "admin",
                "verifiedAtEpochMs" to nowMs + 5_000L,
                "serverVerified" to true
            ),
            nowEpochMs = nowMs + 5_000L
        )
        val resolvedAfterAdminRevoke = EntitlementVerifier.resolveEffectiveEntitlement(
            expectedUid = uid,
            privateEntitlement = adminRevoked,
            userDocEntitlement = manualPermanent,
            nowEpochMs = nowMs + 5_000L
        )
        assertFalse(resolvedAfterAdminRevoke.isActivePremium(uid, nowMs + 5_000L))
        assertEquals(SubscriptionEntitlement.STATUS_REVOKED, resolvedAfterAdminRevoke.status)
    }

    @Test
    fun entitlementErrorMapperAndServerFailurePreserveValidProOnlyOnTransientErrors() {
        val uid = "4XapogvLpaghQ8DZLEPZkRRHf6E2"
        val manualPro = EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = mapOf(
                "uid" to uid,
                "isPro" to true,
                "permanent" to true,
                "plan" to "permanent",
                "provider" to "manual",
                "subscriptionStatus" to "active",
                "expiresAtEpochMs" to null,
                "paypalSubscriptionId" to null
            ),
            nowEpochMs = nowMs
        )
        assertTrue(manualPro.isPermanentManualGrant)
        assertFalse(manualPro.isPayPalPro)
        assertFalse(manualPro.isPlayBillingPro)
        assertEquals("Manual Grant (Permanent)", manualPro.sourceDisplayLabel)

        // Scenario 2 & 3 source flags
        val paypalPro = EntitlementVerifier.fromServerMap(
            expectedUid = "pp_uid_1",
            fields = mapOf(
                "uid" to "pp_uid_1",
                "tier" to "PRO",
                "status" to "active",
                "provider" to "paypal",
                "paypalSubscriptionId" to "I-SUB-123",
                "verifiedAtEpochMs" to nowMs - 500L,
                "expiresAtEpochMs" to oneMonthLaterMs,
                "serverVerified" to true
            ),
            nowEpochMs = nowMs
        )
        assertTrue(paypalPro.isPayPalPro)
        assertFalse(paypalPro.isPlayBillingPro)
        assertEquals("PayPal Subscription", paypalPro.sourceDisplayLabel)

        val playPro = EntitlementVerifier.fromServerMap(
            expectedUid = "play_uid_1",
            fields = mapOf(
                "uid" to "play_uid_1",
                "tier" to "PRO",
                "status" to "active",
                "source" to "play_billing_server",
                "productId" to "nova_studio_pro_annual",
                "verifiedAtEpochMs" to nowMs - 500L,
                "expiresAtEpochMs" to oneMonthLaterMs,
                "serverVerified" to true
            ),
            nowEpochMs = nowMs
        )
        assertTrue(playPro.isPlayBillingPro)
        assertFalse(playPro.isPayPalPro)
        assertEquals("Google Play Subscription", playPro.sourceDisplayLabel)

        // Scenario 6: Offline / server error while previously verified PRO preserves PRO for same UID
        val (offlineEnt, offlineState) = EntitlementVerifier.resolveServerFetchFailure(
            signedInUid = uid,
            previousEntitlement = manualPro,
            errorCode = "UNAVAILABLE",
            errorMessage = "Service unavailable",
            nowEpochMs = nowMs
        )
        assertTrue(offlineEnt.isActivePremium(uid, nowMs))
        assertEquals(EntitlementVerificationStatus.ERROR_OFFLINE, offlineState.status)
        assertTrue(offlineState.preservingPreviousPro)
        assertFalse(offlineState.isVerifiedFree)

        val (serverEnt, serverState) = EntitlementVerifier.resolveServerFetchFailure(
            signedInUid = uid,
            previousEntitlement = manualPro,
            errorCode = "INTERNAL",
            errorMessage = "500 internal error",
            nowEpochMs = nowMs
        )
        assertTrue(serverEnt.isActivePremium(uid, nowMs))
        assertEquals(EntitlementVerificationStatus.ERROR_SERVER, serverState.status)
        assertTrue(serverState.preservingPreviousPro)

        // Permission denied MUST NOT be masked as offline and MUST fail closed
        val (deniedEnt, deniedState) = EntitlementVerifier.resolveServerFetchFailure(
            signedInUid = uid,
            previousEntitlement = manualPro,
            errorCode = "PERMISSION_DENIED",
            errorMessage = "Missing or insufficient permissions.",
            nowEpochMs = nowMs
        )
        assertFalse(deniedEnt.isActivePremium(uid, nowMs))
        assertEquals(EntitlementVerificationStatus.ERROR_PERMISSION_DENIED, deniedState.status)
        assertFalse(deniedState.preservingPreviousPro)
        assertEquals(EntitlementErrorMapper.PERMISSION_DENIED_MESSAGE, deniedState.message)

        // Unauthenticated MUST fail closed
        val (unauthEnt, unauthState) = EntitlementVerifier.resolveServerFetchFailure(
            signedInUid = uid,
            previousEntitlement = manualPro,
            errorCode = "UNAUTHENTICATED",
            errorMessage = "Request had invalid authentication credentials",
            nowEpochMs = nowMs
        )
        assertFalse(unauthEnt.isActivePremium(uid, nowMs))
        assertEquals(EntitlementVerificationStatus.ERROR_UNAUTHENTICATED, unauthState.status)
        assertFalse(unauthState.preservingPreviousPro)

        // Mismatched UID must NEVER preserve another account's PRO on network error
        val (mismatchEnt, mismatchState) = EntitlementVerifier.resolveServerFetchFailure(
            signedInUid = "different_uid_999",
            previousEntitlement = manualPro,
            errorCode = "NETWORK",
            errorMessage = "Unable to resolve host",
            nowEpochMs = nowMs
        )
        assertFalse(mismatchEnt.isActivePremium("different_uid_999", nowMs))
        assertFalse(mismatchState.preservingPreviousPro)
        assertFalse(mismatchState.isVerifiedFree)

        // Expired temporary PRO must NOT be preserved during offline error
        val expiredPlay = playPro.copy(expiresAtEpochMs = yesterdayMs)
        val (expiredEnt, expiredState) = EntitlementVerifier.resolveServerFetchFailure(
            signedInUid = "play_uid_1",
            previousEntitlement = expiredPlay,
            errorCode = "NETWORK",
            errorMessage = "network offline",
            nowEpochMs = nowMs
        )
        assertFalse(expiredEnt.isActivePremium("play_uid_1", nowMs))
        assertFalse(expiredState.preservingPreviousPro)

        // Scenario 7: Genuinely free account parses cleanly to FREE
        val freeAccount = EntitlementVerifier.fromServerMap(
            expectedUid = "free_uid_1",
            fields = mapOf(
                "uid" to "free_uid_1",
                "isPro" to false,
                "permanent" to false,
                "plan" to "free",
                "subscriptionStatus" to "none",
                "serverVerified" to true,
                "verifiedAtEpochMs" to nowMs
            ),
            nowEpochMs = nowMs
        )
        assertFalse(freeAccount.isActivePremium("free_uid_1", nowMs))
        assertEquals(SubscriptionTier.FREE, freeAccount.tier)
        assertEquals("Free Plan", freeAccount.sourceDisplayLabel)
    }

    @Test
    fun authErrorMapperReturnsSafeUserFriendlyMessages() {
        assertEquals(
            AuthErrorMapper.CANCELLED_MESSAGE,
            AuthErrorMapper.mapErrorMessage("GET_CREDENTIAL_CANCELLED", "user cancelled")
        )
        assertEquals(
            AuthErrorMapper.NO_GOOGLE_ACCOUNT_MESSAGE,
            AuthErrorMapper.mapErrorMessage("NO_CREDENTIAL", "No credentials available")
        )
        assertEquals(
            AuthErrorMapper.NETWORK_ERROR_MESSAGE,
            AuthErrorMapper.mapErrorMessage("FirebaseNetworkException", "A network error occurred")
        )
        assertEquals(
            AuthErrorMapper.MISSING_CONFIG_MESSAGE,
            AuthErrorMapper.mapErrorMessage("MISSING_WEB_CLIENT_ID", "default_web_client_id missing")
        )
        assertEquals(
            AuthErrorMapper.INVALID_CREDENTIAL_MESSAGE,
            AuthErrorMapper.mapErrorMessage("ERROR_INVALID_CREDENTIAL", "bad token")
        )
        assertEquals(
            AuthErrorMapper.ACCOUNT_DISABLED_MESSAGE,
            AuthErrorMapper.mapErrorMessage("ERROR_USER_DISABLED", "account disabled")
        )
        // Generic unknown errors never echo raw sensitive text
        assertEquals(
            AuthErrorMapper.GENERIC_FAILURE_MESSAGE,
            AuthErrorMapper.mapErrorMessage("UNKNOWN", "secret_internal_token_12345")
        )
    }

    @Test
    fun accountProfileFallsBackGracefullyWhenDisplayNameBlank() {
        val profile = AccountProfile(
            uid = "uid_listener_1",
            displayName = " ",
            email = "rayane@example.com"
        )
        assertEquals("rayane", profile.safeDisplayName)
        assertEquals("R", profile.initials)

        val named = AccountProfile(
            uid = "uid_listener_2",
            displayName = "Rayane Nova",
            email = "rayane@example.com"
        )
        assertEquals("Rayane Nova", named.safeDisplayName)
        assertEquals("RN", named.initials)
    }

    @Test
    fun profileValidationSanitizesNamesAndEnforcesBounds() {
        assertEquals("Rayane Nova", ProfileValidation.sanitizeDisplayName("  Rayane\n\t  Nova  "))
        assertEquals(
            ProfileValidation.MAX_DISPLAY_NAME_LENGTH,
            ProfileValidation.sanitizeDisplayName("A".repeat(200)).length
        )
        assertTrue(ProfileValidation.validateDisplayName("   ") != null)
        assertTrue(ProfileValidation.validateDisplayName("\n\t") != null)
        assertEquals(null, ProfileValidation.validateDisplayName("NOVA Listener"))
        assertEquals(null, ProfileValidation.validateDisplayName("A".repeat(ProfileValidation.MAX_DISPLAY_NAME_LENGTH)))
    }

    @Test
    fun profileValidationAllowsOnlySafePhotoUrlSchemes() {
        assertTrue(ProfileValidation.isSafePhotoUrl("https://lh3.googleusercontent.com/a/photo"))
        assertTrue(ProfileValidation.isSafePhotoUrl("http://example.com/avatar.jpg"))
        assertTrue(ProfileValidation.isSafePhotoUrl("file:///data/user/0/com.novamusic.player/files/avatars/uid.img"))

        assertFalse(ProfileValidation.isSafePhotoUrl(null))
        assertFalse(ProfileValidation.isSafePhotoUrl(""))
        assertFalse(ProfileValidation.isSafePhotoUrl("javascript:alert(1)"))
        assertFalse(ProfileValidation.isSafePhotoUrl("data:image/png;base64,iVBORw0KGgo="))
        assertFalse(ProfileValidation.isSafePhotoUrl("content://media/external/images/1"))
        assertFalse(
            ProfileValidation.isSafePhotoUrl("https://example.com/" + "a".repeat(ProfileValidation.MAX_PHOTO_URL_LENGTH))
        )
    }

    @Test
    fun entitlementVerificationStatusDistinguishesLoadingFreeAndTransientErrors() {
        val defaultUi = AuthUiState()
        assertEquals(EntitlementVerificationStatus.IDLE, defaultUi.verificationStatus)
        assertEquals(null, defaultUi.verificationMessage)

        val offlineUi = AuthUiState(
            verificationStatus = EntitlementVerificationStatus.ERROR_OFFLINE,
            verificationMessage = "Offline"
        )
        assertNotEquals(EntitlementVerificationStatus.VERIFIED_FREE, offlineUi.verificationStatus)
        assertNotEquals(EntitlementVerificationStatus.VERIFIED_PRO, offlineUi.verificationStatus)
        assertEquals(EntitlementVerificationStatus.ERROR_OFFLINE, offlineUi.verificationStatus)

        val permissionUi = AuthUiState(
            verificationStatus = EntitlementVerificationStatus.ERROR_PERMISSION,
            verificationMessage = "Permission denied"
        )
        assertNotEquals(EntitlementVerificationStatus.VERIFIED_FREE, permissionUi.verificationStatus)
        assertEquals(EntitlementVerificationStatus.ERROR_PERMISSION, permissionUi.verificationStatus)

        val serverErrorUi = AuthUiState(
            verificationStatus = EntitlementVerificationStatus.ERROR_SERVER,
            verificationMessage = "Server unavailable"
        )
        assertNotEquals(EntitlementVerificationStatus.VERIFIED_FREE, serverErrorUi.verificationStatus)
        assertEquals(EntitlementVerificationStatus.ERROR_SERVER, serverErrorUi.verificationStatus)
    }

    @Test
    fun rewardSourcesRequireValidFutureExpirationAndFormatLabels() {
        val now = 1_767_000_000_000L
        val uid = "reward_user_001"

        val activeWelcome = EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = mapOf(
                "uid" to uid,
                "tier" to "PRO",
                "status" to "active",
                "source" to "welcome_reward",
                "serverVerified" to true,
                "verifiedAtEpochMs" to now,
                "expiresAtEpochMs" to now + NovaRewardsConfig.WELCOME_DURATION_MS
            ),
            nowEpochMs = now
        )
        assertTrue(activeWelcome.isActivePremium(uid, now))
        assertTrue(activeWelcome.isTemporaryReward)
        assertEquals("Welcome Reward (7 Days)", activeWelcome.sourceDisplayLabel)

        val expiredWelcome = EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = mapOf(
                "uid" to uid,
                "tier" to "PRO",
                "status" to "active",
                "source" to "welcome_reward",
                "serverVerified" to true,
                "verifiedAtEpochMs" to now - 10_000L,
                "expiresAtEpochMs" to now - 1_000L
            ),
            nowEpochMs = now
        )
        assertFalse(expiredWelcome.isActivePremium(uid, now))
        assertEquals(SubscriptionEntitlement.STATUS_EXPIRED, expiredWelcome.status)

        val missingExpiryReferral = EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = mapOf(
                "uid" to uid,
                "tier" to "PRO",
                "status" to "active",
                "source" to "referral_reward",
                "serverVerified" to true,
                "verifiedAtEpochMs" to now
            ),
            nowEpochMs = now
        )
        assertFalse(missingExpiryReferral.isActivePremium(uid, now))

        val activeGift = EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = mapOf(
                "uid" to uid,
                "tier" to "PRO",
                "status" to "active",
                "source" to "gift_code",
                "serverVerified" to true,
                "verifiedAtEpochMs" to now,
                "expiresAtEpochMs" to now + 3L * 24L * 60L * 60L * 1000L
            ),
            nowEpochMs = now
        )
        assertTrue(activeGift.isActivePremium(uid, now))
        assertEquals("Gift Code", activeGift.sourceDisplayLabel)

        assertEquals("https://nova-website-1tg.pages.dev/pro", NovaRewardsConfig.OFFICIAL_PRO_PURCHASE_URL)
        assertEquals("7d left", RewardDurationFormatter.formatRemaining(NovaRewardsConfig.WELCOME_DURATION_MS))
        assertEquals("1d left", RewardDurationFormatter.formatRemaining(NovaRewardsConfig.REFERRAL_DURATION_MS))
        assertEquals("Expired", RewardDurationFormatter.formatRemaining(0L))
    }

    @Test
    fun rewardsRepoRoutingNormalizationAndErrorMapping() {
        // Cloud Functions verifyPlayPurchase URL must NOT hijack rewards requests away from Pages backend.
        assertEquals(
            "https://nova-website-1tg.pages.dev",
            RewardsRepository.resolveRewardsBaseUrl("https://us-central1-novamusic-prod.cloudfunctions.net/verifyPlayPurchase")
        )
        assertEquals(
            "https://nova-website-1tg.pages.dev",
            RewardsRepository.resolveRewardsBaseUrl("https://verifyplaypurchase-abc123.a.run.app")
        )
        assertEquals(
            "https://nova-website-1tg.pages.dev",
            RewardsRepository.resolveRewardsBaseUrl("")
        )
        assertEquals(
            "https://nova-website-1tg.pages.dev",
            RewardsRepository.resolveRewardsBaseUrl("https://nova-website-1tg.pages.dev/api/entitlement")
        )

        // Normalization matches backend (case-insensitive, whitespace, zero-width chars, Unicode dashes).
        assertEquals(
            "NOVA-WINTER-2026",
            RewardsRepository.normalizeGiftCode("  nova\u2013winter\u200B\u00A0- 2026 \n")
        )

        // Distinct error messages never degrade to generic fallback.
        assertEquals(
            "This gift code has expired.",
            RewardsRepository.mapRedeemErrorMessage(400, "GIFT_CODE_EXPIRED", null)
        )
        assertEquals(
            "This gift code has been revoked and can no longer be redeemed.",
            RewardsRepository.mapRedeemErrorMessage(400, "GIFT_CODE_REVOKED", null)
        )
        assertEquals(
            "This gift code has reached its redemption limit.",
            RewardsRepository.mapRedeemErrorMessage(409, "GIFT_CODE_EXHAUSTED", null)
        )
        assertEquals(
            "Custom server message",
            RewardsRepository.mapRedeemErrorMessage(400, "GIFT_CODE_REVOKED", "Custom server message")
        )
        assertTrue(
            RewardsRepository.mapRedeemErrorMessage(404, null, null).contains("404")
        )
        assertTrue(
            RewardsRepository.mapRedeemErrorMessage(401, "INVALID_ID_TOKEN", null).contains("session", ignoreCase = true)
        )
    }
}
