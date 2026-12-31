package com.novamusic.player.auth

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.novamusic.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Server-backed client for NOVA MUSIC Welcome Rewards, Referral Invitations, and Gift Codes.
 *
 * Security guarantees:
 * - Never grants or caches Studio PRO status locally.
 * - Sends a fresh Firebase ID token (`Authorization: Bearer <idToken>`) over HTTPS only.
 * - Stores only a pending incoming referral code (from an invite link) until backend validation completes.
 */
class RewardsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _rewardsState = MutableStateFlow(
        RewardsUiState(
            referral = ReferralUiState(
                pendingIncomingCode = prefs.getString(KEY_PENDING_REFERRAL_CODE, null)
            )
        )
    )
    val rewardsState: StateFlow<RewardsUiState> = _rewardsState.asStateFlow()

    /**
     * Resolves the backend origin from BuildConfig.PREMIUM_VERIFY_URL if configured over HTTPS,
     * otherwise defaults to the official NOVA MUSIC Cloudflare Pages backend.
     */
    private fun resolveApiBaseUrl(): String {
        val rawVerifyUrl = BuildConfig.PREMIUM_VERIFY_URL.trim()
        if (rawVerifyUrl.startsWith("https://", ignoreCase = true)) {
            val origin = runCatching {
                val uri = URI(rawVerifyUrl)
                val host = uri.host
                if (!host.isNullOrBlank()) {
                    val portSuffix = if (uri.port != -1 && uri.port != 443) ":${uri.port}" else ""
                    "https://$host$portSuffix"
                } else {
                    null
                }
            }.getOrNull()
            if (!origin.isNullOrBlank()) return origin
        }
        return NovaRewardsConfig.OFFICIAL_WEBSITE_URL
    }

    /**
     * Extracts and stores a referral code from an incoming invitation URI (either
     * `https://nova-website-1tg.pages.dev/invite?ref=CODE` or `novamusic://invite?ref=CODE`).
     */
    fun captureIncomingReferralUri(uri: Uri?): String? {
        if (uri == null) return null
        val code = extractReferralCode(uri) ?: return null
        prefs.edit().putString(KEY_PENDING_REFERRAL_CODE, code).apply()
        _rewardsState.value = _rewardsState.value.copy(
            referral = _rewardsState.value.referral.copy(pendingIncomingCode = code)
        )
        return code
    }

    fun clearPendingReferralCode() {
        prefs.edit().remove(KEY_PENDING_REFERRAL_CODE).apply()
        _rewardsState.value = _rewardsState.value.copy(
            referral = _rewardsState.value.referral.copy(pendingIncomingCode = null)
        )
    }

    fun clearRedeemMessages() {
        _rewardsState.value = _rewardsState.value.copy(
            redeem = _rewardsState.value.redeem.copy(successMessage = null, errorMessage = null),
            welcomeBannerMessage = null,
            referralBannerMessage = null,
            errorMessage = null
        )
    }

    fun resetState() {
        val pending = prefs.getString(KEY_PENDING_REFERRAL_CODE, null)
        _rewardsState.value = RewardsUiState(
            referral = ReferralUiState(pendingIncomingCode = pending)
        )
    }

    /**
     * Claims the one-time 7-day welcome reward (idempotent server-side), applies any
     * pending invitation code for newly created accounts, and loads full unified rewards status.
     */
    suspend fun syncAfterSignIn(
        signedInUid: String,
        firebaseAuthProvider: () -> FirebaseAuth?
    ): SubscriptionEntitlement? {
        val token = fetchIdToken(signedInUid, firebaseAuthProvider) ?: return null
        _rewardsState.value = _rewardsState.value.copy(isLoading = true, errorMessage = null)

        var latestEntitlement: SubscriptionEntitlement? = null

        // 1. Attempt server-verified 7-day welcome reward (idempotent: existing accounts simply skip).
        val welcomeResult = requestJson(
            method = "POST",
            path = "/api/rewards/welcome",
            idToken = token
        )
        if (welcomeResult != null && welcomeResult.statusCode == 200) {
            val json = welcomeResult.json
            val granted = json?.optBoolean("granted", false) == true
            val message = json?.optString("message")?.takeIf { it.isNotBlank() }
            if (granted && message != null) {
                _rewardsState.value = _rewardsState.value.copy(welcomeBannerMessage = message)
            }
            parseEntitlementFromJson(signedInUid, json?.optJSONObject("entitlement"))?.let {
                latestEntitlement = it
            }
        }

        // 2. If user opened an invite link prior to sign-in, submit the referral code server-side once.
        val pendingCode = prefs.getString(KEY_PENDING_REFERRAL_CODE, null)?.takeIf { it.isNotBlank() }
        if (pendingCode != null) {
            val referralResult = requestJson(
                method = "POST",
                path = "/api/rewards/referral",
                idToken = token,
                body = JSONObject().put("code", pendingCode)
            )
            if (referralResult != null) {
                val json = referralResult.json
                val ok = json?.optBoolean("ok", false) == true
                val message = json?.optString("message")?.takeIf { it.isNotBlank() }
                if (ok && message != null) {
                    _rewardsState.value = _rewardsState.value.copy(referralBannerMessage = message)
                    parseEntitlementFromJson(signedInUid, json.optJSONObject("entitlement"))?.let {
                        latestEntitlement = it
                    }
                }
                // Clear pending code on any terminal backend response (200/400/403/404/409).
                if (referralResult.statusCode in 200..499) {
                    clearPendingReferralCode()
                }
            }
        }

        // 3. Refresh unified rewards status & referral invite link.
        refreshRewardsStatus(signedInUid, firebaseAuthProvider)?.let {
            latestEntitlement = it
        }
        return latestEntitlement
    }

    suspend fun refreshRewardsStatus(
        signedInUid: String,
        firebaseAuthProvider: () -> FirebaseAuth?
    ): SubscriptionEntitlement? {
        val token = fetchIdToken(signedInUid, firebaseAuthProvider) ?: run {
            _rewardsState.value = _rewardsState.value.copy(isLoading = false)
            return null
        }
        val response = requestJson(
            method = "GET",
            path = "/api/rewards/status",
            idToken = token
        )
        if (response == null || response.statusCode != 200 || response.json == null) {
            _rewardsState.value = _rewardsState.value.copy(isLoading = false)
            return null
        }

        val root = response.json
        val serverTime = root.optLong("serverTimeEpochMs", System.currentTimeMillis())
        val rewardsObj = root.optJSONObject("rewards")
        val welcomeObj = rewardsObj?.optJSONObject("welcome")
        val referralObj = rewardsObj?.optJSONObject("referral")
        val redeemObj = rewardsObj?.optJSONObject("redeem")

        val sources = buildList {
            val arr: JSONArray? = rewardsObj?.optJSONArray("activeSources")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }

        val current = _rewardsState.value
        _rewardsState.value = current.copy(
            isLoading = false,
            serverTimeEpochMs = serverTime,
            welcome = WelcomeRewardUiState(
                claimed = welcomeObj?.optBoolean("claimed", false) == true,
                active = welcomeObj?.optBoolean("active", false) == true,
                status = welcomeObj?.optString("status", "eligible").orEmpty().ifBlank { "eligible" },
                startedAtEpochMs = welcomeObj.optPositiveLong("startedAtEpochMs"),
                expiresAtEpochMs = welcomeObj.optPositiveLong("expiresAtEpochMs"),
                remainingMs = welcomeObj?.optLong("remainingMs", 0L)?.coerceAtLeast(0L) ?: 0L,
                durationMs = welcomeObj?.optLong("durationMs", NovaRewardsConfig.WELCOME_DURATION_MS)
                    ?: NovaRewardsConfig.WELCOME_DURATION_MS
            ),
            referral = ReferralUiState(
                referralCode = referralObj?.optString("referralCode")?.takeIf { it.isNotBlank() },
                inviteLink = referralObj?.optString("inviteLink")?.takeIf { it.isNotBlank() },
                appInviteLink = referralObj?.optString("appInviteLink")?.takeIf { it.isNotBlank() },
                invitedRewardClaimed = referralObj?.optBoolean("invitedRewardClaimed", false) == true,
                invitedRewardActive = referralObj?.optBoolean("invitedRewardActive", false) == true,
                expiresAtEpochMs = referralObj.optPositiveLong("expiresAtEpochMs"),
                remainingMs = referralObj?.optLong("remainingMs", 0L)?.coerceAtLeast(0L) ?: 0L,
                pendingIncomingCode = prefs.getString(KEY_PENDING_REFERRAL_CODE, null)
            ),
            redeem = current.redeem.copy(
                active = redeemObj?.optBoolean("active", false) == true,
                expiresAtEpochMs = redeemObj.optPositiveLong("expiresAtEpochMs"),
                remainingMs = redeemObj?.optLong("remainingMs", 0L)?.coerceAtLeast(0L) ?: 0L,
                lastLabel = redeemObj?.optString("lastLabel")?.takeIf { it.isNotBlank() },
                lastDurationMs = redeemObj.optPositiveLong("lastDurationMs"),
                totalRedeemedCount = redeemObj?.optInt("totalRedeemedCount", 0) ?: 0
            ),
            activeSources = sources,
            billingActive = rewardsObj?.optBoolean("billingActive", false) == true,
            billingSource = rewardsObj?.optString("billingSource")?.takeIf { it.isNotBlank() },
            officialProUrl = rewardsObj?.optString("officialProUrl")?.takeIf {
                it.startsWith("https://", ignoreCase = true)
            } ?: NovaRewardsConfig.OFFICIAL_PRO_PURCHASE_URL
        )

        return parseEntitlementFromJson(signedInUid, root.optJSONObject("entitlement"))
    }

    suspend fun redeemGiftCode(
        signedInUid: String,
        rawCode: String,
        firebaseAuthProvider: () -> FirebaseAuth?
    ): RedeemGiftCodeResult {
        val cleaned = rawCode.trim().uppercase().replace(" ", "")
        if (cleaned.length < 6) {
            val msg = "Please enter a valid gift code."
            _rewardsState.value = _rewardsState.value.copy(
                redeem = _rewardsState.value.redeem.copy(
                    isSubmitting = false,
                    successMessage = null,
                    errorMessage = msg
                )
            )
            return RedeemGiftCodeResult(ok = false, message = msg)
        }

        val token = fetchIdToken(signedInUid, firebaseAuthProvider) ?: run {
            val msg = "Sign in with Google to redeem a gift code."
            _rewardsState.value = _rewardsState.value.copy(
                redeem = _rewardsState.value.redeem.copy(
                    isSubmitting = false,
                    successMessage = null,
                    errorMessage = msg
                )
            )
            return RedeemGiftCodeResult(ok = false, message = msg)
        }

        _rewardsState.value = _rewardsState.value.copy(
            redeem = _rewardsState.value.redeem.copy(
                isSubmitting = true,
                successMessage = null,
                errorMessage = null
            )
        )

        val response = requestJson(
            method = "POST",
            path = "/api/rewards/redeem",
            idToken = token,
            body = JSONObject().put("code", cleaned)
        )
        if (response == null) {
            val msg = "Could not reach the rewards server. Check your internet connection and try again."
            _rewardsState.value = _rewardsState.value.copy(
                redeem = _rewardsState.value.redeem.copy(
                    isSubmitting = false,
                    successMessage = null,
                    errorMessage = msg
                )
            )
            return RedeemGiftCodeResult(ok = false, message = msg)
        }

        val json = response.json
        val ok = response.statusCode == 200 && json?.optBoolean("ok", false) == true
        val message = json?.optString("message")?.takeIf { it.isNotBlank() }
            ?: if (ok) "Gift code redeemed!" else "This gift code could not be redeemed."

        if (ok) {
            val durationMs = json.optPositiveLong("durationMs")
            val expiresAtMs = json.optPositiveLong("expiresAtEpochMs")
            val updatedEntitlement = parseEntitlementFromJson(signedInUid, json.optJSONObject("entitlement"))
            _rewardsState.value = _rewardsState.value.copy(
                redeem = _rewardsState.value.redeem.copy(
                    isSubmitting = false,
                    active = true,
                    expiresAtEpochMs = expiresAtMs,
                    lastDurationMs = durationMs,
                    lastLabel = json.optString("label").takeIf { it.isNotBlank() },
                    successMessage = message,
                    errorMessage = null
                )
            )
            refreshRewardsStatus(signedInUid, firebaseAuthProvider)
            return RedeemGiftCodeResult(
                ok = true,
                message = message,
                durationMs = durationMs,
                expiresAtEpochMs = expiresAtMs,
                entitlement = updatedEntitlement
            )
        }

        _rewardsState.value = _rewardsState.value.copy(
            redeem = _rewardsState.value.redeem.copy(
                isSubmitting = false,
                successMessage = null,
                errorMessage = message
            )
        )
        return RedeemGiftCodeResult(ok = false, message = message)
    }

    private suspend fun fetchIdToken(
        signedInUid: String,
        firebaseAuthProvider: () -> FirebaseAuth?
    ): String? {
        val user = firebaseAuthProvider()?.currentUser ?: return null
        if (user.uid != signedInUid) return null
        return runCatching { user.getIdToken(false).await().token }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private suspend fun requestJson(
        method: String,
        path: String,
        idToken: String,
        body: JSONObject? = null
    ): HttpJsonResponse? = withContext(Dispatchers.IO) {
        val urlString = "${resolveApiBaseUrl()}$path"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 8_000
                readTimeout = 8_000
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer $idToken")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(body.toString())
                    writer.flush()
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            val parsed = runCatching {
                if (text.isNotBlank()) JSONObject(text) else null
            }.getOrNull()
            HttpJsonResponse(statusCode = code, json = parsed)
        } catch (e: Exception) {
            Log.w(TAG, "Rewards request failed ($method $path): ${e.javaClass.simpleName}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun parseEntitlementFromJson(uid: String, obj: JSONObject?): SubscriptionEntitlement? {
        if (obj == null) return null
        val map = mutableMapOf<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.opt(key)
            map[key] = if (value == JSONObject.NULL) null else value
        }
        return EntitlementVerifier.fromServerMap(
            expectedUid = uid,
            fields = map,
            nowEpochMs = System.currentTimeMillis()
        )
    }

    private fun JSONObject?.optPositiveLong(key: String): Long? {
        if (this == null || isNull(key)) return null
        val v = optLong(key, 0L)
        return if (v > 0L) v else null
    }

    private data class HttpJsonResponse(
        val statusCode: Int,
        val json: JSONObject?
    )

    data class RedeemGiftCodeResult(
        val ok: Boolean,
        val message: String,
        val durationMs: Long? = null,
        val expiresAtEpochMs: Long? = null,
        val entitlement: SubscriptionEntitlement? = null
    )

    companion object {
        private const val TAG = "NovaRewardsRepo"
        private const val PREFS_NAME = "nova_rewards_handoff"
        private const val KEY_PENDING_REFERRAL_CODE = "pending_referral_code"

        fun extractReferralCode(uri: Uri): String? {
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            val path = uri.path?.lowercase().orEmpty()
            val isInviteLink = (scheme == "novamusic" && (host == "invite" || path.startsWith("/invite"))) ||
                (scheme == "https" && host.endsWith("nova-website-1tg.pages.dev") && path.startsWith("/invite"))
            if (!isInviteLink) return null
            val raw = uri.getQueryParameter("ref")
                ?: uri.getQueryParameter("code")
                ?: return null
            val clean = raw.trim().uppercase().replace(Regex("[^A-Z0-9-]"), "")
            return clean.takeIf { it.length in 6..24 }
        }
    }
}
