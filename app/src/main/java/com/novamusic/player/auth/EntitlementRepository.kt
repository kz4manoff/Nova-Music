package com.novamusic.player.auth

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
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
    val message: String,
    val verificationStatus: EntitlementVerificationStatus = if (verifiedFromServer) {
        if (entitlement.tier.isPaidOrFounder) EntitlementVerificationStatus.VERIFIED_PRO
        else EntitlementVerificationStatus.VERIFIED_FREE
    } else {
        EntitlementVerificationStatus.ERROR_SERVER
    }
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

    private val _verificationState = MutableStateFlow(EntitlementVerificationState())
    val verificationState: StateFlow<EntitlementVerificationState> = _verificationState.asStateFlow()

    @Volatile
    private var privateListenerRegistration: ListenerRegistration? = null

    @Volatile
    private var userDocListenerRegistration: ListenerRegistration? = null

    @Volatile
    private var listeningUid: String? = null

    @Volatile
    private var latestPrivateEntitlement: SubscriptionEntitlement? = null

    @Volatile
    private var latestUserDocEntitlement: SubscriptionEntitlement? = null

    @Volatile
    private var expiryTimerJob: Job? = null

    fun resetToFree() {
        stopRealtimeListener()
        _entitlement.value = SubscriptionEntitlement.FREE
        _verificationState.value = EntitlementVerificationState()
    }

    /**
     * Stops active Firestore entitlement listeners and cancels pending expiry timers.
     * Must be called immediately on sign-out or account switch to prevent cross-account bleed.
     */
    @Synchronized
    fun stopRealtimeListener() {
        expiryTimerJob?.cancel()
        expiryTimerJob = null
        privateListenerRegistration?.remove()
        privateListenerRegistration = null
        userDocListenerRegistration?.remove()
        userDocListenerRegistration = null
        latestPrivateEntitlement = null
        latestUserDocEntitlement = null
        listeningUid = null
    }

    /**
     * Attaches real-time Firestore listeners strictly scoped to [signedInUid] on both:
     *  - `/users/{uid}/private/entitlement` (canonical server / PayPal / Play Billing / Admin API doc)
     *  - `/users/{uid}` (manual / permanent Studio PRO grants written on the root user document)
     *
     * Re-attaches automatically whenever the authenticated Firebase UID changes.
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
        if (listeningUid == signedInUid &&
            privateListenerRegistration != null &&
            userDocListenerRegistration != null
        ) {
            return
        }

        stopRealtimeListener()
        val firestore = safeFirestore() ?: return
        listeningUid = signedInUid

        privateListenerRegistration = attachDocumentListener(
            firestore = firestore,
            path = NovaCloudPaths.entitlement(signedInUid),
            signedInUid = signedInUid,
            auth = auth,
            isPrivateDoc = true
        )
        userDocListenerRegistration = attachDocumentListener(
            firestore = firestore,
            path = NovaCloudPaths.userDocument(signedInUid),
            signedInUid = signedInUid,
            auth = auth,
            isPrivateDoc = false
        )
    }

    private fun attachDocumentListener(
        firestore: FirebaseFirestore,
        path: String,
        signedInUid: String,
        auth: FirebaseAuth,
        isPrivateDoc: Boolean
    ): ListenerRegistration = firestore
        .document(path)
        .addSnapshotListener { snapshot, error ->
            // Discard stale callbacks if account changed or signed out.
            if (listeningUid != signedInUid || auth.currentUser?.uid != signedInUid) {
                return@addSnapshotListener
            }
            if (error != null || snapshot == null) {
                if (error != null) {
                    val code = error.code.name
                    Log.w(TAG, "Firestore listener error on $path: code=$code message=${error.message}")
                    val nowErrMs = System.currentTimeMillis()
                    val (resolvedErrEnt, errState) = EntitlementVerifier.resolveServerFetchFailure(
                        signedInUid = signedInUid,
                        previousEntitlement = _entitlement.value,
                        errorCode = code,
                        errorMessage = error.message,
                        nowEpochMs = nowErrMs
                    )
                    if (errState.status == EntitlementVerificationStatus.ERROR_PERMISSION_DENIED ||
                        errState.status == EntitlementVerificationStatus.ERROR_UNAUTHENTICATED
                    ) {
                        // Only update error state when no other doc is actively verified PRO.
                        val current = _entitlement.value
                        if (!(current.uid == signedInUid && current.isActivePremium(signedInUid, nowErrMs))) {
                            _entitlement.value = resolvedErrEnt
                            _verificationState.value = errState
                        }
                    }
                }
                // Do not optimistically unlock or wipe out a valid entitlement from the other document.
                return@addSnapshotListener
            }
            // Never accept optimistic local pending writes as entitlement proof.
            if (snapshot.metadata.hasPendingWrites()) {
                return@addSnapshotListener
            }

            val nowMs = System.currentTimeMillis()
            val parsed: SubscriptionEntitlement? = if (!snapshot.exists() || snapshot.data == null) {
                // Never let an empty local cache snapshot erase an already-verified PRO state.
                if (snapshot.metadata.isFromCache) {
                    val current = _entitlement.value
                    if (current.uid == signedInUid && current.isActivePremium(signedInUid, nowMs)) {
                        return@addSnapshotListener
                    }
                }
                null
            } else {
                val normalized = normalizeServerFields(snapshot.data.orEmpty())
                EntitlementVerifier.fromServerMap(
                    expectedUid = signedInUid,
                    fields = normalized,
                    nowEpochMs = nowMs
                )
            }

            val resolved = synchronized(this) {
                if (listeningUid != signedInUid) return@addSnapshotListener
                if (isPrivateDoc) {
                    latestPrivateEntitlement = parsed
                } else {
                    latestUserDocEntitlement = parsed
                }
                val merged = EntitlementVerifier.resolveEffectiveEntitlement(
                    expectedUid = signedInUid,
                    privateEntitlement = latestPrivateEntitlement,
                    userDocEntitlement = latestUserDocEntitlement,
                    nowEpochMs = nowMs
                )
                if (merged === SubscriptionEntitlement.FREE) {
                    SubscriptionEntitlement(
                        uid = signedInUid,
                        tier = SubscriptionTier.FREE,
                        status = SubscriptionEntitlement.STATUS_NONE,
                        verifiedAtEpochMs = nowMs,
                        isServerVerified = !snapshot.metadata.isFromCache
                    )
                } else {
                    merged
                }
            }
            applyVerifiedEntitlement(signedInUid, resolved, nowMs)
            if (!snapshot.metadata.isFromCache) {
                val activeNow = resolved.isActivePremium(signedInUid, nowMs)
                _verificationState.value = EntitlementVerificationState(
                    status = if (activeNow) EntitlementVerificationStatus.VERIFIED_PRO else EntitlementVerificationStatus.VERIFIED_FREE,
                    message = if (activeNow) "${resolved.sourceDisplayLabel} verified." else null,
                    lastCheckedEpochMs = nowMs
                )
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

        if (entitlement.isPermanentPro || entitlement.isFounderProForUser(signedInUid)) {
            return
        }
        val expiresAt = entitlement.expiresAtEpochMs
        if (expiresAt == null || expiresAt <= nowMs) {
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
                    isAutoRenewing = false,
                    isPro = false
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
                message = "Sign in with Google to verify your subscription.",
                verificationStatus = EntitlementVerificationStatus.ERROR_UNAUTHENTICATED
            )
        }

        val auth = firebaseAuthProvider()
        val currentUser = auth?.currentUser
        if (currentUser == null || currentUser.uid != signedInUid) {
            resetToFree()
            return@withContext EntitlementRefreshResult(
                entitlement = SubscriptionEntitlement.FREE,
                verifiedFromServer = false,
                message = "Active Google session could not be verified.",
                verificationStatus = EntitlementVerificationStatus.ERROR_UNAUTHENTICATED
            )
        }

        _verificationState.value = EntitlementVerificationState(
            status = EntitlementVerificationStatus.VERIFYING,
            message = "Verifying Studio PRO membership…",
            lastCheckedEpochMs = System.currentTimeMillis()
        )

        // Optional backend receipt-verification hook if configured via NOVA_PREMIUM_VERIFY_URL.
        // Authenticates strictly with a fresh Firebase ID token (never sends client-claimed tier).
        var backendHttpCode: Int? = null
        var backendErrorDetail: String? = null
        if (triggerBackendRefresh && BuildConfig.PREMIUM_VERIFY_URL.isNotBlank()) {
            val endpoint = BuildConfig.PREMIUM_VERIFY_URL.trim()
            runCatching {
                val idToken = currentUser.getIdToken(true).await().token
                if (!idToken.isNullOrBlank()) {
                    callBackendVerifyEndpoint(endpoint, idToken)
                } else {
                    0
                }
            }.onSuccess { code ->
                backendHttpCode = code
                if (code !in 200..299) {
                    backendErrorDetail = "HTTP $code"
                    Log.w(TAG, "Backend entitlement refresh returned HTTP $code from ${safeEndpointHost(endpoint)}")
                }
            }.onFailure { err ->
                backendErrorDetail = err.javaClass.simpleName
                Log.w(TAG, "Backend entitlement refresh failed (${err.javaClass.simpleName}) at ${safeEndpointHost(endpoint)}: ${err.message}")
            }
        }

        val firestore = safeFirestore()
            ?: run {
                val state = EntitlementVerificationState(
                    status = EntitlementVerificationStatus.NOT_CONFIGURED,
                    message = EntitlementErrorMapper.NOT_CONFIGURED_MESSAGE,
                    lastCheckedEpochMs = System.currentTimeMillis()
                )
                _entitlement.value = SubscriptionEntitlement.FREE
                _verificationState.value = state
                return@withContext EntitlementRefreshResult(
                    entitlement = SubscriptionEntitlement.FREE,
                    verifiedFromServer = false,
                    message = state.message.orEmpty(),
                    verificationStatus = state.status
                )
            }

        return@withContext try {
            val privateFetch = runCatching {
                firestore.document(NovaCloudPaths.entitlement(signedInUid)).get(Source.SERVER).await()
            }
            val userDocFetch = runCatching {
                firestore.document(NovaCloudPaths.userDocument(signedInUid)).get(Source.SERVER).await()
            }

            val activeUserNow = auth.currentUser?.uid
            if (activeUserNow != signedInUid) {
                // Account changed mid-request; discard stale response to prevent cross-account bleed.
                _entitlement.value = SubscriptionEntitlement.FREE
                _verificationState.value = EntitlementVerificationState()
                return@withContext EntitlementRefreshResult(
                    entitlement = SubscriptionEntitlement.FREE,
                    verifiedFromServer = false,
                    message = "Account changed during verification.",
                    verificationStatus = EntitlementVerificationStatus.ERROR_UNAUTHENTICATED
                )
            }

            val nowMs = System.currentTimeMillis()
            if (privateFetch.isFailure && userDocFetch.isFailure) {
                val err = privateFetch.exceptionOrNull() ?: userDocFetch.exceptionOrNull()
                val errCode = extractFirestoreErrorCode(err)
                val errMsg = err?.message.orEmpty()
                Log.w(
                    TAG,
                    "Both Firestore entitlement reads failed for uid=${signedInUid.take(6)}… code=$errCode message=$errMsg backend=$backendErrorDetail"
                )
                val (resolvedEnt, errState) = EntitlementVerifier.resolveServerFetchFailure(
                    signedInUid = signedInUid,
                    previousEntitlement = _entitlement.value,
                    errorCode = errCode,
                    errorMessage = errMsg,
                    nowEpochMs = nowMs
                )
                val finalState = errState.copy(httpCode = backendHttpCode)
                _entitlement.value = resolvedEnt
                _verificationState.value = finalState
                return@withContext EntitlementRefreshResult(
                    entitlement = resolvedEnt,
                    verifiedFromServer = false,
                    message = finalState.message.orEmpty(),
                    verificationStatus = finalState.status
                )
            }

            val privateSnap = privateFetch.getOrNull()
            val userDocSnap = userDocFetch.getOrNull()

            if (privateFetch.isFailure) {
                val err = privateFetch.exceptionOrNull()
                Log.w(TAG, "Private entitlement read failed: code=${extractFirestoreErrorCode(err)} message=${err?.message}")
            }
            if (userDocFetch.isFailure) {
                val err = userDocFetch.exceptionOrNull()
                Log.w(TAG, "User document read failed: code=${extractFirestoreErrorCode(err)} message=${err?.message}")
            }

            val parsedPrivate = if (privateSnap != null && privateSnap.exists() && privateSnap.data != null) {
                EntitlementVerifier.fromServerMap(
                    expectedUid = signedInUid,
                    fields = normalizeServerFields(privateSnap.data.orEmpty()),
                    nowEpochMs = nowMs
                )
            } else {
                null
            }

            val parsedUserDoc = if (userDocSnap != null && userDocSnap.exists() && userDocSnap.data != null) {
                EntitlementVerifier.fromServerMap(
                    expectedUid = signedInUid,
                    fields = normalizeServerFields(userDocSnap.data.orEmpty()),
                    nowEpochMs = nowMs
                )
            } else {
                null
            }

            val merged = synchronized(this) {
                if (privateFetch.isSuccess) latestPrivateEntitlement = parsedPrivate
                if (userDocFetch.isSuccess) latestUserDocEntitlement = parsedUserDoc
                EntitlementVerifier.resolveEffectiveEntitlement(
                    expectedUid = signedInUid,
                    privateEntitlement = latestPrivateEntitlement,
                    userDocEntitlement = latestUserDocEntitlement,
                    nowEpochMs = nowMs
                )
            }

            val mergedIsActive = merged !== SubscriptionEntitlement.FREE &&
                merged.isActivePremium(signedInUid, nowMs)
            val partialFailure = privateFetch.isFailure || userDocFetch.isFailure

            // Never silently convert a partial Firestore read failure into "verified FREE"!
            if (!mergedIsActive && partialFailure) {
                val err = privateFetch.exceptionOrNull() ?: userDocFetch.exceptionOrNull()
                val errCode = extractFirestoreErrorCode(err)
                val (resolvedEnt, errState) = EntitlementVerifier.resolveServerFetchFailure(
                    signedInUid = signedInUid,
                    previousEntitlement = _entitlement.value,
                    errorCode = errCode,
                    errorMessage = err?.message,
                    nowEpochMs = nowMs
                )
                val finalState = errState.copy(httpCode = backendHttpCode)
                _entitlement.value = resolvedEnt
                _verificationState.value = finalState
                return@withContext EntitlementRefreshResult(
                    entitlement = resolvedEnt,
                    verifiedFromServer = false,
                    message = finalState.message.orEmpty(),
                    verificationStatus = finalState.status
                )
            }

            if (merged === SubscriptionEntitlement.FREE) {
                val free = SubscriptionEntitlement(
                    uid = signedInUid,
                    tier = SubscriptionTier.FREE,
                    status = SubscriptionEntitlement.STATUS_NONE,
                    verifiedAtEpochMs = nowMs,
                    isServerVerified = true
                )
                applyVerifiedEntitlement(signedInUid, free, nowMs)
                _verificationState.value = EntitlementVerificationState(
                    status = EntitlementVerificationStatus.VERIFIED_FREE,
                    message = "Free plan verified.",
                    httpCode = backendHttpCode,
                    lastCheckedEpochMs = nowMs
                )
                return@withContext EntitlementRefreshResult(
                    entitlement = free,
                    verifiedFromServer = true,
                    message = "No active Studio PRO membership found for this account.",
                    verificationStatus = EntitlementVerificationStatus.VERIFIED_FREE
                )
            }

            applyVerifiedEntitlement(signedInUid, merged, nowMs)
            val activePremium = merged.isActivePremium(signedInUid, nowMs)
            val isFounder = merged.isFounderProForUser(signedInUid)
            val verifiedMsg = when {
                isFounder -> "FOUNDER PRO access verified for your Google account."
                merged.isPermanentManualGrant && activePremium -> "Permanent Studio PRO access verified for your Google account."
                merged.isLifetimeAdminGrant && activePremium -> "Lifetime Studio PRO access verified for your Google account."
                merged.isPayPalPro && activePremium -> "PayPal Studio PRO subscription verified for your Google account."
                merged.isPlayBillingPro && activePremium -> "Google Play Studio PRO membership verified."
                activePremium -> "Studio PRO verified for your Google account."
                merged.status.lowercase() == SubscriptionEntitlement.STATUS_EXPIRED -> "Your Studio PRO membership has expired."
                merged.status.lowercase() == SubscriptionEntitlement.STATUS_REVOKED -> "Your Studio PRO access was revoked."
                else -> "Account is on the Free plan."
            }
            val finalStatus = if (activePremium) {
                EntitlementVerificationStatus.VERIFIED_PRO
            } else {
                EntitlementVerificationStatus.VERIFIED_FREE
            }
            _verificationState.value = EntitlementVerificationState(
                status = finalStatus,
                message = verifiedMsg,
                httpCode = backendHttpCode,
                lastCheckedEpochMs = nowMs
            )
            EntitlementRefreshResult(
                entitlement = merged,
                verifiedFromServer = true,
                message = verifiedMsg,
                verificationStatus = finalStatus
            )
        } catch (err: Exception) {
            val nowMs = System.currentTimeMillis()
            val errCode = extractFirestoreErrorCode(err)
            Log.w(TAG, "Unexpected entitlement verification failure: code=$errCode message=${err.message}")
            val (resolvedEnt, errState) = EntitlementVerifier.resolveServerFetchFailure(
                signedInUid = signedInUid,
                previousEntitlement = _entitlement.value,
                errorCode = errCode,
                errorMessage = err.message,
                nowEpochMs = nowMs
            )
            val finalState = errState.copy(httpCode = backendHttpCode)
            _entitlement.value = resolvedEnt
            _verificationState.value = finalState
            EntitlementRefreshResult(
                entitlement = resolvedEnt,
                verifiedFromServer = false,
                message = finalState.message.orEmpty(),
                verificationStatus = finalState.status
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

    private fun extractFirestoreErrorCode(err: Throwable?): String? = when (err) {
        is FirebaseFirestoreException -> err.code.name
        null -> null
        else -> err.javaClass.simpleName
    }

    private fun safeEndpointHost(endpointUrl: String): String =
        runCatching { URL(endpointUrl).host }.getOrDefault("invalid-url")

    companion object {
        private const val TAG = "EntitlementRepository"
        private val TIMESTAMP_KEYS = listOf(
            "verifiedAtEpochMs",
            "startedAtEpochMs",
            "expiresAtEpochMs",
            "updatedAtEpochMs",
            "revokedAtEpochMs",
            "createdAtEpochMs"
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
