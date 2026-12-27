package com.novamusic.player.premium

import com.novamusic.player.auth.SubscriptionEntitlement
import com.novamusic.player.auth.SubscriptionTier
import com.novamusic.player.data.model.PlaybackMode
import com.novamusic.player.data.preferences.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumFeatureManagerTest {

    private val nowMs = 1_766_800_000_000L
    private val oneMonthLaterMs = nowMs + 30L * 24L * 60L * 60L * 1000L
    private val oneMinuteAgoMs = nowMs - 60_000L

    private fun managerFor(
        uid: String?,
        clockMs: () -> Long = { nowMs }
    ): PremiumFeatureManager = PremiumFeatureManager(
        currentUidProvider = { uid },
        nowProvider = clockMs
    )

    private fun proEntitlement(
        uid: String,
        expiresAt: Long = oneMonthLaterMs,
        status: String = SubscriptionEntitlement.STATUS_ACTIVE,
        source: String = SubscriptionEntitlement.SOURCE_PLAY_BILLING_SERVER,
        serverVerified: Boolean = true
    ) = SubscriptionEntitlement(
        uid = uid,
        tier = SubscriptionTier.PRO,
        status = status,
        productId = "nova_studio_pro_annual",
        startedAtEpochMs = nowMs - 3_600_000L,
        expiresAtEpochMs = expiresAt,
        verifiedAtEpochMs = nowMs - 1_000L,
        source = source,
        transactionId = "GPA.9999-8888",
        isAutoRenewing = true,
        isServerVerified = serverVerified
    )

    private fun founderEntitlement(uid: String) = SubscriptionEntitlement(
        uid = uid,
        tier = SubscriptionTier.FOUNDER_PRO,
        status = SubscriptionEntitlement.STATUS_ACTIVE,
        productId = "founder_pro_permanent",
        startedAtEpochMs = nowMs - 86_400_000L,
        expiresAtEpochMs = null,
        verifiedAtEpochMs = nowMs - 500L,
        source = SubscriptionEntitlement.SOURCE_FOUNDER_GRANT,
        isAutoRenewing = false,
        isServerVerified = true
    )

    @Test
    fun freeUsersAreBlockedFromAllStudioProFeatures() {
        val manager = managerFor("free_user_01")
        manager.applyEntitlement(SubscriptionEntitlement.FREE, "free_user_01", nowMs)

        PremiumFeature.paidFeatures.forEach { feature ->
            assertFalse("Expected FREE to be blocked from ${feature.name}", manager.canUse(feature, nowMs))
            assertTrue("Expected ${feature.name} to be marked locked for FREE", manager.isFeatureLocked(feature, nowMs))
        }
        assertFalse(manager.isProActive(nowMs))
        assertFalse(manager.isFounderPro())
        assertEquals(SubscriptionTier.FREE, manager.accessState.value.tier)
    }

    @Test
    fun alwaysFreeFeaturesRemainUnlockedForEveryoneIncludingSignedOutUsers() {
        val signedOut = managerFor(null)
        signedOut.applyEntitlement(SubscriptionEntitlement.FREE, null, nowMs)

        assertTrue(signedOut.canUse(PremiumFeature.BASIC_PLAYBACK, nowMs))
        assertTrue(signedOut.canUse(PremiumFeature.BASIC_EQUALIZER, nowMs))
        assertTrue(signedOut.canUse(PremiumFeature.ADVANCED_LISTENING_STATS, nowMs))
        assertTrue(signedOut.canUse(PremiumFeature.PREMIUM_THEMES, nowMs))

        assertFalse(PremiumFeature.ADVANCED_LISTENING_STATS.requiresPro)
        assertFalse(PremiumFeature.PREMIUM_THEMES.requiresPro)
    }

    @Test
    fun studioProUnlocksEveryPaidFeature() {
        val manager = managerFor("pro_user_01")
        manager.applyEntitlement(proEntitlement("pro_user_01"), "pro_user_01", nowMs)

        PremiumFeature.paidFeatures.forEach { feature ->
            assertTrue("Expected PRO to unlock ${feature.name}", manager.canUse(feature, nowMs))
            assertFalse(manager.isFeatureLocked(feature, nowMs))
        }
        assertTrue(manager.isProActive(nowMs))
        assertFalse(manager.isFounderPro())
        assertEquals("STUDIO PRO", manager.accessState.value.badgeLabel)
    }

    @Test
    fun founderProGrantsPermanentFullAccess() {
        val manager = managerFor("founder_user_01")
        manager.applyEntitlement(founderEntitlement("founder_user_01"), "founder_user_01", nowMs)

        val twentyYearsLater = nowMs + 20L * 365L * 24L * 60L * 60L * 1000L
        PremiumFeature.paidFeatures.forEach { feature ->
            assertTrue(manager.canUse(feature, twentyYearsLater))
        }
        assertTrue(manager.isFounderPro())
        assertEquals("FOUNDER PRO", manager.accessState.value.badgeLabel)
    }

    @Test
    fun expirationSuppressesRuntimeExecutionWithoutDeletingSavedSettingsAndRestoreReEnables() {
        var clock = nowMs
        val savedSettings = AppSettings(
            gaplessPlayback = true,
            smoothTransitionsEnabled = true,
            crossfadeSeconds = 8,
            smartSilenceEnabled = true
        )
        val manager = managerFor("sub_user_01") { clock }
        manager.applyEntitlement(proEntitlement("sub_user_01", expiresAt = oneMonthLaterMs), "sub_user_01", clock)

        // While PRO is active, runtime effective settings honor saved values
        assertTrue(manager.effectiveGaplessEnabled(savedSettings, clock))
        assertTrue(manager.effectiveSmartCrossfadeEnabled(savedSettings, clock))
        assertTrue(manager.effectiveSmartSilenceEnabled(savedSettings, clock))
        assertEquals(PlaybackMode.SMART_SHUFFLE, manager.effectivePlaybackMode(PlaybackMode.SMART_SHUFFLE, clock))

        // Subscription expires
        clock = oneMonthLaterMs + 10_000L
        assertFalse(manager.effectiveGaplessEnabled(savedSettings, clock))
        assertFalse(manager.effectiveSmartCrossfadeEnabled(savedSettings, clock))
        assertFalse(manager.effectiveSmartSilenceEnabled(savedSettings, clock))
        assertEquals(PlaybackMode.SHUFFLE, manager.effectivePlaybackMode(PlaybackMode.SMART_SHUFFLE, clock))
        assertTrue(manager.accessState.value.isExpired)

        // Saved settings object MUST remain untouched
        assertTrue(savedSettings.gaplessPlayback)
        assertTrue(savedSettings.smoothTransitionsEnabled)
        assertEquals(8, savedSettings.crossfadeSeconds)
        assertTrue(savedSettings.smartSilenceEnabled)

        // Restoring / renewing PRO seamlessly re-applies saved settings
        manager.applyEntitlement(
            proEntitlement("sub_user_01", expiresAt = clock + oneMonthLaterMs),
            "sub_user_01",
            clock
        )
        assertTrue(manager.effectiveGaplessEnabled(savedSettings, clock))
        assertTrue(manager.effectiveSmartCrossfadeEnabled(savedSettings, clock))
        assertTrue(manager.effectiveSmartSilenceEnabled(savedSettings, clock))
        assertEquals(PlaybackMode.SMART_SHUFFLE, manager.effectivePlaybackMode(PlaybackMode.SMART_SHUFFLE, clock))
    }

    @Test
    fun mismatchedUidOrSpoofedFlagsFailClosed() {
        val manager = managerFor("user_alice")
        // Entitlement belonging to a different UID
        manager.applyEntitlement(proEntitlement("user_bob"), "user_alice", nowMs)
        assertFalse(manager.canUse(PremiumFeature.SMART_CROSSFADE, nowMs))
        assertFalse(manager.isProActive(nowMs))

        // Unverified spoofed flag
        manager.applyEntitlement(
            proEntitlement("user_alice", serverVerified = false),
            "user_alice",
            nowMs
        )
        assertFalse(manager.canUse(PremiumFeature.REVERB_SPATIAL, nowMs))

        // Untrusted source
        manager.applyEntitlement(
            proEntitlement("user_alice", source = "shared_prefs"),
            "user_alice",
            nowMs
        )
        assertFalse(manager.canUse(PremiumFeature.ADVANCED_EQUALIZER, nowMs))

        // Already expired
        manager.applyEntitlement(
            proEntitlement("user_alice", expiresAt = oneMinuteAgoMs),
            "user_alice",
            nowMs
        )
        assertFalse(manager.canUse(PremiumFeature.GAPLESS_PLAYBACK, nowMs))
    }

    @Test
    fun adminLifetimeProGrantUnlocksAllFeaturesAndOnlyRevokeLocks() {
        val manager = managerFor("owner_uid_001")
        val lifetimeAdmin = SubscriptionEntitlement(
            uid = "owner_uid_001",
            tier = SubscriptionTier.PRO,
            status = SubscriptionEntitlement.STATUS_ACTIVE,
            accessType = SubscriptionEntitlement.ACCESS_TYPE_LIFETIME,
            productId = "studio_pro_admin_lifetime",
            startedAtEpochMs = nowMs - 1_000L,
            expiresAtEpochMs = null,
            verifiedAtEpochMs = nowMs,
            source = SubscriptionEntitlement.SOURCE_ADMIN,
            isAutoRenewing = false,
            isServerVerified = true
        )

        manager.applyEntitlement(lifetimeAdmin, "owner_uid_001", nowMs)
        val tenYearsLater = nowMs + 10L * 365L * 24L * 60L * 60L * 1000L
        assertTrue(manager.isProActive(tenYearsLater))
        assertTrue(manager.accessState.value.isLifetimeAdminPro)
        assertEquals("STUDIO PRO", manager.accessState.value.badgeLabel)
        PremiumFeature.paidFeatures.forEach { feature ->
            assertTrue(manager.canUse(feature, tenYearsLater))
        }

        // Another UID never inherits owner's grant on account switch
        assertFalse(lifetimeAdmin.isActivePremium("other_uid_002", nowMs))

        // Revocation from Website Admin Panel immediately locks paid features
        val revoked = lifetimeAdmin.copy(
            tier = SubscriptionTier.FREE,
            status = SubscriptionEntitlement.STATUS_REVOKED,
            expiresAtEpochMs = nowMs + 5_000L
        )
        manager.applyEntitlement(revoked, "owner_uid_001", nowMs + 5_000L)
        assertFalse(manager.isProActive(nowMs + 5_000L))
        assertFalse(manager.canUse(PremiumFeature.SMART_CROSSFADE, nowMs + 5_000L))
    }

    @Test
    fun adminTemporaryProGrantExpiresAndRequiresPositiveExpiry() {
        var clock = nowMs
        val manager = managerFor("temp_user_001") { clock }
        val tempExpiry = nowMs + 60_000L
        val tempAdmin = SubscriptionEntitlement(
            uid = "temp_user_001",
            tier = SubscriptionTier.PRO,
            status = SubscriptionEntitlement.STATUS_ACTIVE,
            accessType = SubscriptionEntitlement.ACCESS_TYPE_TEMPORARY,
            productId = "studio_pro_admin_temporary",
            startedAtEpochMs = nowMs,
            expiresAtEpochMs = tempExpiry,
            verifiedAtEpochMs = nowMs,
            source = SubscriptionEntitlement.SOURCE_ADMIN,
            isAutoRenewing = false,
            isServerVerified = true
        )

        manager.applyEntitlement(tempAdmin, "temp_user_001", clock)
        assertTrue(manager.isProActive(clock))

        // Passes expiration timestamp -> automatically locked
        clock = tempExpiry + 1_000L
        assertFalse(manager.canUse(PremiumFeature.REVERB_SPATIAL, clock))
        assertTrue(manager.accessState.value.isExpired)

        // Temporary grant missing expiresAtEpochMs MUST fail closed
        val missingExpiry = tempAdmin.copy(expiresAtEpochMs = null)
        manager.applyEntitlement(missingExpiry, "temp_user_001", nowMs)
        assertFalse(manager.isProActive(nowMs))
    }

    @Test
    fun permanentManualProUnlocksAllStudioProFeaturesWithoutExpiryOrPaypal() {
        val uid = "manual_owner_uid_01"
        val manualGrant = com.novamusic.player.auth.EntitlementVerifier.fromServerMap(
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
        val savedSettings = AppSettings(
            gaplessPlayback = true,
            smoothTransitionsEnabled = true,
            crossfadeSeconds = 8,
            smartSilenceEnabled = true
        )
        val manager = managerFor(uid)
        manager.applyEntitlement(manualGrant, uid, nowMs)

        val twentyYearsLater = nowMs + 20L * 365L * 24L * 60L * 60L * 1000L
        assertTrue(manager.isProActive(twentyYearsLater))
        assertTrue(manager.accessState.value.isPermanentPro)
        assertTrue(manager.accessState.value.isPermanentManualPro)
        assertEquals("STUDIO PRO", manager.accessState.value.badgeLabel)
        assertEquals(null, manager.accessState.value.expiresAtEpochMs)
        assertFalse(manager.accessState.value.isAutoRenewing)

        // Every single paid Studio PRO feature is unlocked
        PremiumFeature.paidFeatures.forEach { feature ->
            assertTrue("Expected permanent manual PRO to unlock ${feature.name}", manager.canUse(feature, twentyYearsLater))
            assertFalse(manager.isFeatureLocked(feature, twentyYearsLater))
        }
        assertTrue(manager.effectiveGaplessEnabled(savedSettings, twentyYearsLater))
        assertTrue(manager.effectiveSmartCrossfadeEnabled(savedSettings, twentyYearsLater))
        assertTrue(manager.effectiveSmartSilenceEnabled(savedSettings, twentyYearsLater))
        assertEquals(PlaybackMode.SMART_SHUFFLE, manager.effectivePlaybackMode(PlaybackMode.SMART_SHUFFLE, twentyYearsLater))

        // Revoked manual grant locks every paid feature while keeping free features unlocked
        val revokedManual = com.novamusic.player.auth.EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = mapOf(
                "uid" to uid,
                "isPro" to false,
                "permanent" to true,
                "plan" to "permanent",
                "provider" to "manual",
                "subscriptionStatus" to "revoked",
                "expiresAtEpochMs" to null
            ),
            nowEpochMs = nowMs
        )
        manager.applyEntitlement(revokedManual, uid, nowMs)
        assertFalse(manager.isProActive(nowMs))
        PremiumFeature.paidFeatures.forEach { feature ->
            assertFalse("Expected revoked manual PRO to lock ${feature.name}", manager.canUse(feature, nowMs))
        }
        assertTrue(manager.canUse(PremiumFeature.ADVANCED_LISTENING_STATS, nowMs))
        assertTrue(manager.canUse(PremiumFeature.PREMIUM_THEMES, nowMs))
    }
}
