package com.novamusic.player.auth

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.novamusic.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class EntitlementRefreshResult(
    val entitlement: SubscriptionEntitlement,
    val verifiedFromServer: Boolean,
    val message: String
)

/**
 * Verifies NOVA Studio Pro entitlements strictly against trusted server-side state bound to Firebase UID.
 *
 * Security guarantees:
 * - Never reads local DataStore or client preferences to unlock Premium.
 * - Uses Firestore `Source.SERVER` on verification/restore so stale cache cannot spoof access.
 * - `users/{uid}/private/entitlement` is read-only for clients in `firestore.rules`; only a trusted
 *   backend (Admin SDK / Cloud Function / Cloudflare Worker) can write verified entitlements.
 */
class EntitlementRepository(
    context: Context
) {
    private val appContext: Context = context.applicationContext

    private val _entitlement = MutableStateFlow(SubscriptionEntitlement.FREE)
    val entitlement: StateFlow<SubscriptionEntitlement> = _entitlement.asStateFlow()

    fun resetToFree() {
        _entitlement.value = SubscriptionEntitlement.FREE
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
            _entitlement.value = SubscriptionEntitlement.FREE
            return@withContext EntitlementRefreshResult(
                entitlement = SubscriptionEntitlement.FREE,
                verifiedFromServer = false,
                message = "Sign in with Google to verify your subscription."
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

            if (!snapshot.exists() || snapshot.data == null) {
                val free = SubscriptionEntitlement(
                    uid = signedInUid,
                    tier = SubscriptionTier.FREE,
                    status = SubscriptionEntitlement.STATUS_NONE,
                    verifiedAtEpochMs = System.currentTimeMillis(),
                    isServerVerified = true
                )
                _entitlement.value = free
                return@withContext EntitlementRefreshResult(
                    entitlement = free,
                    verifiedFromServer = true,
                    message = "No active Premium subscription found for this account."
                )
            }

            val parsed = EntitlementVerifier.fromServerMap(
                expectedUid = signedInUid,
                fields = snapshot.data.orEmpty(),
                nowEpochMs = System.currentTimeMillis()
            )
            _entitlement.value = parsed
            val activePremium = parsed.isActivePremium(signedInUid, System.currentTimeMillis())
            EntitlementRefreshResult(
                entitlement = parsed,
                verifiedFromServer = true,
                message = if (activePremium) {
                    "NOVA Premium verified for your Google account."
                } else {
                    "Account is on the Free plan."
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

    private fun callBackendVerifyEndpoint(endpointUrl: String, firebaseIdToken: String) {
        val url = URL(endpointUrl)
        if (url.protocol != "https") return
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 8_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $firebaseIdToken")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(JSONObject().put("action", "restore").toString())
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
