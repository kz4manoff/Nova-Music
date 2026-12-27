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
        assertEquals("users/user_one/private/entitlement", NovaCloudPaths.entitlement("user_one"))
        assertEquals("users/user_one/private/transactions/items", NovaCloudPaths.transactionsCollection("user_one"))
        assertEquals("users/user_one/private/playlists/items/42", NovaCloudPaths.playlistDoc("user_one", "42"))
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
}
