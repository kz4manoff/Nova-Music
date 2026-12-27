package com.novamusic.player.auth

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import com.novamusic.player.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

data class EntitlementRefreshResult(
    val entitlement: SubscriptionEntitlement,
    val verifiedFromServer: Boolean,
    val message: String
)

/**
 * Verifies NOVA Studio Pro entitlements strictly against trusted server-side state bound to Firebase UID.
 *
 * Security & real-time guarantees:
 * - Never reads local DataStore, SharedPreferences, or client flags to unlock Premium.
 * - Attaches a real-time Firestore `addSnapshotListener` on `users/{uid}/private/entitlement`
 *   so Admin Panel grants, revocations, PayPal events, and Play Billing updates apply immediately
 *   without reinstalling the APK.
 * - Discards snapshots with `hasPendingWrites` or mismatched Firebase UID.
 * - Schedules an automatic expiration timer so temporary PRO locks at the exact expiry instant.
 * - Uses Firestore `Source.SERVER` on verification/restore so stale cache cannot spoof access.
 * - `users/{uid}/private/entitlement` is read-only for clients in `firestore.rules`.
 */
class EntitlementRepository(
    context: Context
) {
    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _entitlement = MutableStateFlow(SubscriptionEntitlement.FREE)
    val entitlement: StateFlow<SubscriptionEntitlement> = _entitlement.asStateFlow()

    @Volatile
    private var activeListenerRegistration: ListenerRegistration? = null

    @Volatile
    private var listeningUid: String? = null

    @Volatile
    private var expiryTimerJob: Job? = null

    fun resetToFree() {
        stopRealtimeListener()
        _entitlement.value = SubscriptionEntitlement.FREE
    }

    /**
     * Stops any active Firestore entitlement listener and cancels pending expiry timers.
     * Must be called immediately on sign-out or account switch to prevent cross-account bleed.
     */
    @Synchronized
    fun stopRealtimeListener() {
        expiryTimerJob?.cancel()
        expiryTimerJob = null
        activeListenerRegistration?.remove()
        activeListenerRegistration = null
        listeningUid = null
    }

    /**
     * Attaches a real-time Firestore listener strictly scoped to [signedInUid] at
     * `/users/{uid}/private/entitlement`. Re-attaches automatically when the UID changes.
     */
    @Synchronized
    fun startRealtimeListener(
        signedInUid: String,
        firebaseAuthProvider: () -> FirebaseAuth? = { safeFirebaseAuth() }
    ) {
        if (!NovaCloudPaths.isValidUid(signedInUid)) {
            resetToFree()
            return
        }
        val auth = firebaseAuthProvider()
        if (auth?.currentUser?.uid != signedInUid) {
            resetToFree()
            return
        }
        if (listeningUid == signedInUid && activeListenerRegistration != null) {
            return
        }

        stopRealtimeListener()
        val firestore = safeFirestore() ?: return
        listeningUid = signedInUid

        activeListenerRegistration = firestore
            .document(NovaCloudPaths.entitlement(signedInUid))
            .addSnapshotListener { snapshot, error ->
                // Discard stale callbacks if account changed or signed out.
                if (listeningUid != signedInUid || auth.currentUser?.uid != signedInUid) {
                    return@addSnapshotListener
                }
                if (error != null) {
                    // Do not optimistically unlock on error; keep strict server-verified state.
                    return@addSnapshotListener
                }
                if (snapshot == null) {
                    return@addSnapshotListener
                }
                // Never accept optimistic local pending writes as entitlement proof.
                if (snapshot.metadata.hasPendingWrites()) {
                    return@addSnapshotListener
                }

                val nowMs = System.currentTimeMillis()
                if (!snapshot.exists() || snapshot.data == null) {
                    val free = SubscriptionEntitlement(
                        uid = signedInUid,
                        tier = SubscriptionTier.FREE,
                        status = SubscriptionEntitlement.STATUS_NONE,
                        verifiedAtEpochMs = nowMs,
                        isServerVerified = !snapshot.metadata.isFromCache
                    )
                    applyVerifiedEntitlement(signedInUid, free, nowMs)
                    return@addSnapshotListener
                }

                val normalized = normalizeServerFields(snapshot.data.orEmpty())
                val parsed = EntitlementVerifier.fromServerMap(
                    expectedUid = signedInUid,
                    fields = normalized,
                    nowEpochMs = nowMs
                )
                applyVerifiedEntitlement(signedInUid, parsed, nowMs)
            }
    }

    private fun applyVerifiedEntitlement(
        signedInUid: String,
        parsed: SubscriptionEntitlement,
        nowMs: Long
    ) {
        _entitlement.value = parsed
        scheduleExpiryCheck(signedInUid, parsed, nowMs)
    }

    private fun scheduleExpiryCheck(
        signedInUid: String,
        entitlement: SubscriptionEntitlement,
        nowMs: Long
    ) {
        expiryTimerJob?.cancel()
        expiryTimerJob = null

        val isFounder = entitlement.isFounderProForUser(signedInUid)
        val isLifetimeAdmin = entitlement.isLifetimeAdminGrant
        val expiresAt = entitlement.expiresAtEpochMs
        if (isFounder || isLifetimeAdmin || expiresAt == null || expiresAt <= nowMs) {
            return
        }
        if (!entitlement.isActivePremium(signedInUid, nowMs)) {
            return
        }

        val delayMs = (expiresAt - nowMs) + 1_000L
        if (delayMs > MAX_TIMER_DELAY_MS) return

        expiryTimerJob = scope.launch {
            delay(delayMs)
            if (listeningUid != signedInUid) return@launch
            val checkNow = System.currentTimeMillis()
            val current = _entitlement.value
            if (current.uid == signedInUid && !current.isActivePremium(signedInUid, checkNow)) {
                _entitlement.value = current.copy(
                    tier = SubscriptionTier.FREE,
                    status = SubscriptionEntitlement.STATUS_EXPIRED,
                    isAutoRenewing = false
                )
            }
        }
    }

    /**
     * Fetches the authoritative entitlement document from Firestore server for [signedInUid].
     * Always fails closed to [SubscriptionEntitlement.FREE] on missing doc, network error, or mismatch.
     */
    suspend fun verifyEntitlementFromServer(
        signedInUid: String,
        firebaseAuthProvider: () -> FirebaseAuth? = { safeFirebaseAuth() },
        triggerBackendRefresh: Boolean = false
    ): EntitlementRefreshResult = withContext(Dispatchers.IO) {
        if (!NovaCloudPaths.isValidUid(signedInUid)) {
            resetToFree()
            return@withContext EntitlementRefreshResult(
                entitlement = SubscriptionEntitlement.FREE,
                verifiedFromServer = false,
                message = "Sign in with Google to verify your subscription."
            )
        }

        val auth = firebaseAuthProvider()
        val currentUser = auth?.currentUser
        if (currentUser == null || currentUser.uid != signedInUid) {
            resetToFree()
            return@withContext EntitlementRefreshResult(
                entitlement = SubscriptionEntitlement.FREE,
                verifiedFromServer = false,
                message = "Active Google session could not be verified."
            )
        }

        // Optional backend receipt-verification hook if configured via NOVA_PREMIUM_VERIFY_URL.
        // Authenticates strictly with a fresh Firebase ID token (never sends client-claimed tier).
        if (triggerBackendRefresh && BuildConfig.PREMIUM_VERIFY_URL.isNotBlank()) {
            runCatching {
                val idToken = currentUser.getIdToken(true).await().token
                if (!idToken.isNullOrBlank()) {
                    callBackendVerifyEndpoint(BuildConfig.PREMIUM_VERIFY_URL, idToken)
                }
            }
        }

        val firestore = safeFirestore()
            ?: run {
                _entitlement.value = SubscriptionEntitlement.FREE
                return@withContext EntitlementRefreshResult(
                    entitlement = SubscriptionEntitlement.FREE,
                    verifiedFromServer = false,
                    message = "Cloud verification is not configured in this build. Showing Free tier."
                )
            }

        return@withContext try {
            val snapshot = firestore
                .document(NovaCloudPaths.entitlement(signedInUid))
                .get(Source.SERVER)
                .await()

            val activeUserNow = auth.currentUser?.uid
            if (activeUserNow != signedInUid) {
                // Account changed mid-request; discard stale response to prevent cross-account bleed.
                _entitlement.value = SubscriptionEntitlement.FREE
                return@withContext EntitlementRefreshResult(
                    entitlement = SubscriptionEntitlement.FREE,
                    verifiedFromServer = false,
                    message = "Account changed during verification."
                )
            }

            val nowMs = System.currentTimeMillis()
            if (!snapshot.exists() || snapshot.data == null) {
                val free = SubscriptionEntitlement(
                    uid = signedInUid,
                    tier = SubscriptionTier.FREE,
                    status = SubscriptionEntitlement.STATUS_NONE,
                    verifiedAtEpochMs = nowMs,
                    isServerVerified = true
                )
                applyVerifiedEntitlement(signedInUid, free, nowMs)
                return@withContext EntitlementRefreshResult(
                    entitlement = free,
                    verifiedFromServer = true,
                    message = "No active Premium subscription found for this account."
                )
            }

            val normalized = normalizeServerFields(snapshot.data.orEmpty())
            val parsed = EntitlementVerifier.fromServerMap(
                expectedUid = signedInUid,
                fields = normalized,
                nowEpochMs = nowMs
            )
            applyVerifiedEntitlement(signedInUid, parsed, nowMs)
            val activePremium = parsed.isActivePremium(signedInUid, nowMs)
            val isFounder = parsed.isFounderProForUser(signedInUid)
            EntitlementRefreshResult(
                entitlement = parsed,
                verifiedFromServer = true,
                message = when {
                    isFounder -> "FOUNDER PRO access verified for your Google account."
                    parsed.isLifetimeAdminGrant && activePremium -> "Lifetime Studio PRO access verified for your Google account."
                    activePremium -> "Studio PRO verified for your Google account."
                    else -> "Account is on the Free plan."
                }
            )
        } catch (err: Exception) {
            // Fail closed on network/permission error — never unlock Premium optimistically.
            _entitlement.value = SubscriptionEntitlement.FREE
            EntitlementRefreshResult(
                entitlement = SubscriptionEntitlement.FREE,
                verifiedFromServer = false,
                message = AuthErrorMapper.mapErrorMessage(err.javaClass.simpleName, err.message)
                    .takeIf { it == AuthErrorMapper.NETWORK_ERROR_MESSAGE }
                    ?: "Could not reach subscription server. Showing Free tier until verified."
            )
        }
    }

    /**
     * Converts Firestore Timestamp / Date / ISO-8601 strings on timestamp fields into epoch ms
     * so Website Admin SDK writes work identically whether saved as numbers or Timestamps.
     */
    private fun normalizeServerFields(raw: Map<String, Any?>): Map<String, Any?> {
        val out = HashMap<String, Any?>(raw)
        for (key in TIMESTAMP_KEYS) {
            val epoch = toEpochMsOrNull(raw[key])
            if (epoch != null) {
                out[key] = epoch
            }
        }
        return out
    }

    private fun toEpochMsOrNull(value: Any?): Long? = when (value) {
        is Number -> value.toLong()
        is Timestamp -> value.toDate().time
        is java.util.Date -> value.time
        is String -> runCatching { Instant.parse(value.trim()).toEpochMilli() }.getOrNull()
        else -> null
    }

    companion object {
        private val TIMESTAMP_KEYS = listOf(
            "verifiedAtEpochMs",
            "startedAtEpochMs",
            "expiresAtEpochMs"
        )
        // Avoid overflow/unnecessary long timers (> 24 days); foreground resume & snapshots re-check.
        private const val MAX_TIMER_DELAY_MS = 24L * 24L * 60L * 60L * 1000L
    }

    /**
     * Submits a Google Play purchase token to the trusted verification backend along with
     * a fresh Firebase ID token, then re-reads `/users/{uid}/private/entitlement` from Firestore server.
     * Never unlocks PRO locally on the client response alone.
     */
    suspend fun verifyPlayPurchase(
        signedInUid: String,
        productId: String,
        purchaseToken: String,
        orderId: String? = null,
        isSubscription: Boolean = true,
        firebaseAuthProvider: () -> FirebaseAuth? = { safeFirebaseAuth() }
    ): EntitlementRefreshResult = withContext(Dispatchers.IO) {
        if (!NovaCloudPaths.isValidUid(signedInUid)) {
            return@withContext EntitlementRefreshResult(
                entitlement = SubscriptionEntitlement.FREE,
                verifiedFromServer = false,
                message = "Sign in with Google before completing purchase verification."
            )
        }
        val endpoint = BuildConfig.PREMIUM_VERIFY_URL.trim()
        if (endpoint.isBlank() || !endpoint.startsWith("https://")) {
            return@withContext EntitlementRefreshResult(
                entitlement = _entitlement.value,
                verifiedFromServer = false,
                message = "Subscription verification server is not configured yet. Configure NOVA_PREMIUM_VERIFY_URL to enable live Play Billing verification."
            )
        }
        val auth = firebaseAuthProvider()
        val currentUser = auth?.currentUser
        if (currentUser == null || currentUser.uid != signedInUid) {
            _entitlement.value = SubscriptionEntitlement.FREE
            return@withContext EntitlementRefreshResult(
                entitlement = SubscriptionEntitlement.FREE,
                verifiedFromServer = false,
                message = "Active Google session could not be verified."
            )
        }

        val postResult = runCatching {
            val idToken = currentUser.getIdToken(true).await().token
                ?: error("Missing Firebase ID token")
            val payload = JSONObject()
                .put("action", "verify_play_purchase")
                .put("productId", productId)
                .put("purchaseToken", purchaseToken)
                .put("isSubscription", isSubscription)
            if (!orderId.isNullOrBlank()) {
                payload.put("orderId", orderId)
            }
            callBackendVerifyEndpoint(endpoint, idToken, payload)
        }

        if (postResult.isFailure) {
            return@withContext EntitlementRefreshResult(
                entitlement = _entitlement.value,
                verifiedFromServer = false,
                message = "Could not verify purchase with server. Please try Restore Purchases in a moment."
            )
        }

        val httpCode = postResult.getOrDefault(0)
        if (httpCode !in 200..299) {
            return@withContext EntitlementRefreshResult(
                entitlement = _entitlement.value,
                verifiedFromServer = false,
                message = "Purchase verification was rejected by the server (HTTP $httpCode)."
            )
        }

        // Always confirm the final entitlement from Firestore Source.SERVER.
        verifyEntitlementFromServer(
            signedInUid = signedInUid,
            firebaseAuthProvider = firebaseAuthProvider,
            triggerBackendRefresh = false
        )
    }

    private fun callBackendVerifyEndpoint(
        endpointUrl: String,
        firebaseIdToken: String,
        payload: JSONObject = JSONObject().put("action", "restore")
    ): Int {
        val url = URL(endpointUrl)
        if (url.protocol != "https") return 0
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 10_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $firebaseIdToken")
            setRequestProperty("Content-Type", "application/json")
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    private fun safeFirebaseAuth(): FirebaseAuth? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) null
        else FirebaseAuth.getInstance()
    }.getOrNull()

    private fun safeFirestore(): FirebaseFirestore? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) null
        else FirebaseFirestore.getInstance()
    }.getOrNull()
}
