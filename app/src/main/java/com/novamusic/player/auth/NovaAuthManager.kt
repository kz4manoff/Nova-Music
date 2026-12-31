package com.novamusic.player.auth

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.novamusic.player.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Manages Google-only Firebase Authentication using Android Credential Manager.
 *
 * - Never implements email/password, anonymous, or mock login.
 * - Persists user sessions automatically through FirebaseAuth across app restarts.
 * - Immediately resets entitlements and sync state on sign-out or account switch.
 */
class NovaAuthManager(
    context: Context,
    private val entitlementRepository: EntitlementRepository,
    private val cloudSyncRepository: NovaCloudSyncRepository,
    private val rewardsRepository: RewardsRepository? = null,
    private val onAuthUidChanged: ((String?) -> Unit)? = null
) {
    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _listeningMinutesState = MutableStateFlow(ListeningMinutesState())
    val listeningMinutesState: StateFlow<ListeningMinutesState> = _listeningMinutesState.asStateFlow()

    val rewardsState: StateFlow<RewardsUiState> =
        rewardsRepository?.rewardsState ?: MutableStateFlow(RewardsUiState()).asStateFlow()

    private val firebaseAuth: FirebaseAuth? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) null else FirebaseAuth.getInstance()
    }.getOrNull()

    private val firestore: FirebaseFirestore? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) null else FirebaseFirestore.getInstance()
    }.getOrNull()

    private val credentialManager: CredentialManager by lazy {
        CredentialManager.create(appContext)
    }

    private var lastObservedUid: String? = null
    private var profileMinutesListener: ListenerRegistration? = null
    private var listeningMinutesUid: String? = null

    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        val user = auth.currentUser
        val nextUid = user?.uid
        val accountChanged = EntitlementVerifier.shouldResetOnAccountChange(lastObservedUid, nextUid)
        lastObservedUid = nextUid

        if (user == null) {
            stopProfileMinutesListener()
            entitlementRepository.resetToFree()
            cloudSyncRepository.resetState()
            rewardsRepository?.resetState()
            onAuthUidChanged?.invoke(null)
            _uiState.value = _uiState.value.copy(
                isInitialized = true,
                isLoading = false,
                isFirebaseAvailable = true,
                isGoogleSignInConfigured = resolveGoogleWebClientId() != null,
                userProfile = null,
                entitlement = SubscriptionEntitlement.FREE,
                verificationStatus = EntitlementVerificationStatus.IDLE,
                verificationMessage = null,
                syncState = CloudSyncState()
            )
            return@AuthStateListener
        }

        val profile = user.toAccountProfile()
        if (accountChanged) {
            // Immediately drop any previous account's entitlement and sync state before verifying new UID.
            stopProfileMinutesListener()
            entitlementRepository.resetToFree()
            cloudSyncRepository.resetState()
            rewardsRepository?.resetState()
            onAuthUidChanged?.invoke(profile.uid)
        }
        _uiState.value = _uiState.value.copy(
            isInitialized = true,
            isFirebaseAvailable = true,
            isGoogleSignInConfigured = resolveGoogleWebClientId() != null,
            userProfile = profile,
            hasCustomPhoto = customAvatarFile(profile.uid)?.exists() == true,
            entitlement = if (accountChanged) SubscriptionEntitlement.FREE else _uiState.value.entitlement
        )

        startProfileMinutesListener(profile.uid)
        scope.launch {
            syncProfileDocument(profile)
            entitlementRepository.startRealtimeListener(
                signedInUid = profile.uid,
                firebaseAuthProvider = { firebaseAuth }
            )
            val result = entitlementRepository.verifyEntitlementFromServer(
                signedInUid = profile.uid,
                firebaseAuthProvider = { firebaseAuth },
                triggerBackendRefresh = false
            )
            if (firebaseAuth?.currentUser?.uid == profile.uid) {
                _uiState.value = _uiState.value.copy(entitlement = result.entitlement)
            }
            val rewardsEnt = rewardsRepository?.syncAfterSignIn(
                signedInUid = profile.uid,
                firebaseAuthProvider = { firebaseAuth }
            )
            if (rewardsEnt != null && firebaseAuth?.currentUser?.uid == profile.uid) {
                entitlementRepository.verifyEntitlementFromServer(
                    signedInUid = profile.uid,
                    firebaseAuthProvider = { firebaseAuth },
                    triggerBackendRefresh = false
                )
            }
        }
    }

    init {
        val webClientId = resolveGoogleWebClientId()
        if (firebaseAuth == null) {
            _uiState.value = AuthUiState(
                isInitialized = true,
                isFirebaseAvailable = false,
                isGoogleSignInConfigured = webClientId != null
            )
        } else {
            _uiState.value = _uiState.value.copy(
                isFirebaseAvailable = true,
                isGoogleSignInConfigured = webClientId != null
            )
            firebaseAuth.addAuthStateListener(authStateListener)
        }

        scope.launch {
            entitlementRepository.entitlement.collect { verified ->
                val currentUid = firebaseAuth?.currentUser?.uid
                val safeEntitlement = if (currentUid != null && verified.uid == currentUid) {
                    verified
                } else {
                    SubscriptionEntitlement.FREE
                }
                _uiState.value = _uiState.value.copy(entitlement = safeEntitlement)
            }
        }

        scope.launch {
            entitlementRepository.verificationStatus.collect { status ->
                _uiState.value = _uiState.value.copy(verificationStatus = status)
            }
        }

        scope.launch {
            entitlementRepository.verificationMessage.collect { message ->
                _uiState.value = _uiState.value.copy(verificationMessage = message)
            }
        }

        scope.launch {
            cloudSyncRepository.syncState.collect { sync ->
                _uiState.value = _uiState.value.copy(syncState = sync)
            }
        }
    }

    val currentUid: String?
        get() = firebaseAuth?.currentUser?.uid

    fun resolveGoogleWebClientId(): String? {
        val resId = appContext.resources.getIdentifier(
            "default_web_client_id",
            "string",
            appContext.packageName
        )
        if (resId != 0) {
            val fromRes = runCatching { appContext.getString(resId) }.getOrNull()?.trim()
            if (!fromRes.isNullOrBlank()) return fromRes
        }
        return BuildConfig.GOOGLE_WEB_CLIENT_ID.trim().takeIf { it.isNotBlank() }
    }

    suspend fun signInWithGoogle(activity: Activity) {
        if (_uiState.value.isLoading) return
        clearMessages()

        val auth = firebaseAuth
        if (auth == null) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = AuthErrorMapper.MISSING_CONFIG_MESSAGE
            )
            return
        }

        val webClientId = resolveGoogleWebClientId()
        if (webClientId.isNullOrBlank()) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                isGoogleSignInConfigured = false,
                errorMessage = AuthErrorMapper.MISSING_CONFIG_MESSAGE
            )
            return
        }

        _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null, infoMessage = null)

        try {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(false)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result = credentialManager.getCredential(
                request = request,
                context = activity
            )

            val credential = result.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = AuthErrorMapper.INVALID_CREDENTIAL_MESSAGE
                )
                return
            }

            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCredential = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
            val authResult = auth.signInWithCredential(firebaseCredential).await()
            val signedInUser = authResult.user
            if (signedInUser == null) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = AuthErrorMapper.GENERIC_FAILURE_MESSAGE
                )
                return
            }

            val profile = signedInUser.toAccountProfile()
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                userProfile = profile,
                infoMessage = "Signed in as ${profile.safeDisplayName}"
            )
            startProfileMinutesListener(profile.uid)
            syncProfileDocument(profile)
            entitlementRepository.startRealtimeListener(
                signedInUid = profile.uid,
                firebaseAuthProvider = { auth }
            )
            val entitlementResult = entitlementRepository.verifyEntitlementFromServer(
                signedInUid = profile.uid,
                firebaseAuthProvider = { auth },
                triggerBackendRefresh = false
            )
            if (auth.currentUser?.uid == profile.uid) {
                _uiState.value = _uiState.value.copy(entitlement = entitlementResult.entitlement)
            }
            val rewardsEnt = rewardsRepository?.syncAfterSignIn(
                signedInUid = profile.uid,
                firebaseAuthProvider = { auth }
            )
            if (rewardsEnt != null && auth.currentUser?.uid == profile.uid) {
                val refreshed = entitlementRepository.verifyEntitlementFromServer(
                    signedInUid = profile.uid,
                    firebaseAuthProvider = { auth },
                    triggerBackendRefresh = false
                )
                if (auth.currentUser?.uid == profile.uid) {
                    _uiState.value = _uiState.value.copy(entitlement = refreshed.entitlement)
                }
            }
        } catch (_: GetCredentialCancellationException) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                infoMessage = AuthErrorMapper.CANCELLED_MESSAGE
            )
        } catch (_: NoCredentialException) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = AuthErrorMapper.NO_GOOGLE_ACCOUNT_MESSAGE
            )
        } catch (e: GoogleIdTokenParsingException) {
            Log.w(TAG, "Invalid Google ID token format", e)
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = AuthErrorMapper.INVALID_CREDENTIAL_MESSAGE
            )
        } catch (e: FirebaseNetworkException) {
            Log.w(TAG, "Network error during Google Sign-In", e)
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = AuthErrorMapper.NETWORK_ERROR_MESSAGE
            )
        } catch (e: FirebaseAuthException) {
            Log.w(TAG, "FirebaseAuth failure: ${e.errorCode}", e)
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = AuthErrorMapper.mapErrorMessage(e.errorCode, e.message)
            )
        } catch (e: GetCredentialException) {
            Log.w(TAG, "Credential Manager error: ${e.type}", e)
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = AuthErrorMapper.mapErrorMessage(e.type, e.message)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected Google Sign-In error", e)
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = AuthErrorMapper.mapErrorMessage(e.javaClass.simpleName, e.message)
            )
        }
    }

    suspend fun signOut() {
        _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null, infoMessage = null)
        runCatching { firebaseAuth?.signOut() }
        runCatching { credentialManager.clearCredentialState(ClearCredentialStateRequest()) }
        lastObservedUid = null
        stopProfileMinutesListener()
        entitlementRepository.resetToFree()
        cloudSyncRepository.resetState()
        rewardsRepository?.resetState()
        onAuthUidChanged?.invoke(null)
        _uiState.value = _uiState.value.copy(
            isLoading = false,
            userProfile = null,
            entitlement = SubscriptionEntitlement.FREE,
            verificationStatus = EntitlementVerificationStatus.IDLE,
            verificationMessage = null,
            syncState = CloudSyncState(),
            infoMessage = "Signed out securely."
        )
    }

    /**
     * Ensures the real-time entitlement listener is attached and reconciles with Firestore server
     * whenever the app returns to the foreground (e.g. after switching back from the Website Admin Panel).
     */
    fun refreshEntitlementOnForeground() {
        val uid = firebaseAuth?.currentUser?.uid ?: return
        startProfileMinutesListener(uid)
        entitlementRepository.startRealtimeListener(
            signedInUid = uid,
            firebaseAuthProvider = { firebaseAuth }
        )
        scope.launch {
            val result = entitlementRepository.verifyEntitlementFromServer(
                signedInUid = uid,
                firebaseAuthProvider = { firebaseAuth },
                triggerBackendRefresh = false
            )
            if (firebaseAuth?.currentUser?.uid == uid) {
                _uiState.value = _uiState.value.copy(entitlement = result.entitlement)
            }
            rewardsRepository?.refreshRewardsStatus(
                signedInUid = uid,
                firebaseAuthProvider = { firebaseAuth }
            )
        }
    }

    suspend fun refreshRewards() {
        val uid = firebaseAuth?.currentUser?.uid ?: return
        rewardsRepository?.refreshRewardsStatus(
            signedInUid = uid,
            firebaseAuthProvider = { firebaseAuth }
        )
    }

    suspend fun redeemGiftCode(rawCode: String): RewardsRepository.RedeemGiftCodeResult? {
        val uid = firebaseAuth?.currentUser?.uid ?: run {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Sign in with Google to redeem a gift code."
            )
            return null
        }
        val repo = rewardsRepository ?: return null
        val outcome = repo.redeemGiftCode(
            signedInUid = uid,
            rawCode = rawCode,
            firebaseAuthProvider = { firebaseAuth }
        )
        if (outcome.ok) {
            val nowMs = System.currentTimeMillis()
            val serverEntitlement = outcome.entitlement?.takeIf {
                it.uid == uid && it.isServerVerified && it.isActivePremium(uid, nowMs)
            }
            if (serverEntitlement != null && firebaseAuth?.currentUser?.uid == uid) {
                _uiState.value = _uiState.value.copy(entitlement = serverEntitlement)
            }
            val refreshed = entitlementRepository.verifyEntitlementFromServer(
                signedInUid = uid,
                firebaseAuthProvider = { firebaseAuth },
                triggerBackendRefresh = false
            )
            if (firebaseAuth?.currentUser?.uid == uid) {
                val finalEntitlement = if (
                    refreshed.verifiedFromServer &&
                    refreshed.entitlement.isActivePremium(uid, System.currentTimeMillis())
                ) {
                    refreshed.entitlement
                } else {
                    serverEntitlement ?: refreshed.entitlement
                }
                _uiState.value = _uiState.value.copy(entitlement = finalEntitlement)
            }
        }
        return outcome
    }

    fun clearRewardMessages() {
        rewardsRepository?.clearRedeemMessages()
    }

    suspend fun restorePurchases() {
        val uid = firebaseAuth?.currentUser?.uid
        if (uid.isNullOrBlank()) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Sign in with Google to restore purchases."
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            isRestoringPurchases = true,
            errorMessage = null,
            infoMessage = null
        )
        val result = entitlementRepository.verifyEntitlementFromServer(
            signedInUid = uid,
            firebaseAuthProvider = { firebaseAuth },
            triggerBackendRefresh = true
        )
        _uiState.value = _uiState.value.copy(
            isRestoringPurchases = false,
            entitlement = result.entitlement,
            infoMessage = if (result.verifiedFromServer) result.message else null,
            errorMessage = if (!result.verifiedFromServer) result.message else null
        )
    }

    suspend fun syncAccountDataNow() {
        val uid = firebaseAuth?.currentUser?.uid
        if (uid.isNullOrBlank()) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Sign in with Google to sync your account data."
            )
            return
        }
        cloudSyncRepository.syncAllToCloud(uid)
    }

    fun clearMessages() {
        _uiState.value = _uiState.value.copy(errorMessage = null, infoMessage = null)
    }

    /**
     * Updates the authenticated user's display name inside NOVA MUSIC and Firebase Auth
     * while keeping the Firebase UID and Google account identity strictly unchanged.
     */
    suspend fun updateDisplayName(rawName: String) {
        val user = firebaseAuth?.currentUser
        if (user == null) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Sign in with Google to edit your profile."
            )
            return
        }
        val validationError = ProfileValidation.validateDisplayName(rawName)
        if (validationError != null) {
            _uiState.value = _uiState.value.copy(errorMessage = validationError)
            return
        }
        val cleanName = ProfileValidation.sanitizeDisplayName(rawName)
        _uiState.value = _uiState.value.copy(
            isUpdatingProfile = true,
            errorMessage = null,
            infoMessage = null
        )
        try {
            val request = UserProfileChangeRequest.Builder()
                .setDisplayName(cleanName)
                .build()
            user.updateProfile(request).await()
            val updated = user.toAccountProfile().copy(displayName = cleanName)
            _uiState.value = _uiState.value.copy(
                isUpdatingProfile = false,
                userProfile = updated,
                infoMessage = "Display name updated."
            )
            syncProfileDocument(updated)
        } catch (err: Exception) {
            Log.w(TAG, "Failed to update display name", err)
            _uiState.value = _uiState.value.copy(
                isUpdatingProfile = false,
                errorMessage = AuthErrorMapper.mapErrorMessage(err.javaClass.simpleName, err.message)
                    .takeIf { it == AuthErrorMapper.NETWORK_ERROR_MESSAGE }
                    ?: "Could not update display name. Please try again."
            )
        }
    }

    /**
     * Saves a user-selected avatar image privately under app storage scoped strictly to the
     * authenticated Firebase UID so images persist cleanly across restarts without cross-account bleed.
     */
    suspend fun updateProfilePhoto(selectedUri: Uri?) {
        val user = firebaseAuth?.currentUser
        if (user == null || !NovaCloudPaths.isValidUid(user.uid)) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Sign in with Google to change your profile picture."
            )
            return
        }
        if (selectedUri == null) return

        _uiState.value = _uiState.value.copy(
            isUpdatingProfile = true,
            errorMessage = null,
            infoMessage = null
        )
        val savedFile = withContext(Dispatchers.IO) {
            runCatching {
                val target = customAvatarFile(user.uid) ?: return@runCatching null
                target.parentFile?.mkdirs()
                val input = appContext.contentResolver.openInputStream(selectedUri)
                    ?: return@runCatching null
                val bytes = input.use { stream ->
                    val maxBytes = 5L * 1024L * 1024L // 5 MB safety bound
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) {
                            throw IllegalArgumentException("Selected image is too large (max 5 MB).")
                        }
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                }
                if (bytes.isEmpty()) return@runCatching null
                target.writeBytes(bytes)
                target
            }.getOrNull()
        }

        if (savedFile == null || !savedFile.exists()) {
            _uiState.value = _uiState.value.copy(
                isUpdatingProfile = false,
                errorMessage = "Could not load that image. Choose a smaller photo (max 5 MB) and try again."
            )
            return
        }

        val updated = user.toAccountProfile()
        _uiState.value = _uiState.value.copy(
            isUpdatingProfile = false,
            userProfile = updated,
            hasCustomPhoto = true,
            infoMessage = "Profile picture updated."
        )
    }

    /**
     * Removes the custom local avatar for the current UID and reverts to the Google account photo.
     */
    suspend fun removeCustomProfilePhoto() {
        val user = firebaseAuth?.currentUser ?: return
        withContext(Dispatchers.IO) {
            runCatching { customAvatarFile(user.uid)?.delete() }
        }
        val updated = user.toAccountProfile()
        _uiState.value = _uiState.value.copy(
            userProfile = updated,
            hasCustomPhoto = false,
            infoMessage = "Reverted to your Google profile picture."
        )
    }

    /**
     * Reloads the authenticated FirebaseUser directly from Firebase Auth servers so updated
     * Google account information (name, email, avatar) reflects immediately with the same UID.
     */
    suspend fun refreshGoogleProfile() {
        val user = firebaseAuth?.currentUser
        if (user == null) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Sign in with Google to refresh your account."
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            isUpdatingProfile = true,
            errorMessage = null,
            infoMessage = null
        )
        try {
            user.reload().await()
            val refreshed = firebaseAuth.currentUser ?: user
            val profile = refreshed.toAccountProfile()
            _uiState.value = _uiState.value.copy(
                isUpdatingProfile = false,
                userProfile = profile,
                hasCustomPhoto = customAvatarFile(profile.uid)?.exists() == true,
                infoMessage = "Google account info refreshed."
            )
            syncProfileDocument(profile)
            val entResult = entitlementRepository.verifyEntitlementFromServer(
                signedInUid = profile.uid,
                firebaseAuthProvider = { firebaseAuth },
                triggerBackendRefresh = false
            )
            if (firebaseAuth.currentUser?.uid == profile.uid) {
                _uiState.value = _uiState.value.copy(entitlement = entResult.entitlement)
            }
        } catch (err: Exception) {
            Log.w(TAG, "Failed to refresh Google profile", err)
            _uiState.value = _uiState.value.copy(
                isUpdatingProfile = false,
                errorMessage = AuthErrorMapper.mapErrorMessage(err.javaClass.simpleName, err.message)
                    .takeIf { it == AuthErrorMapper.NETWORK_ERROR_MESSAGE }
                    ?: "Could not refresh Google account info. Please try again."
            )
        }
    }

    /**
     * Stores only non-privileged identity metadata under `users/{uid}/private/profile`.
     * Subscription tier, roles, and entitlement status are strictly forbidden here.
     */
    private suspend fun syncProfileDocument(profile: AccountProfile) = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext
        if (!NovaCloudPaths.isValidUid(profile.uid)) return@withContext
        val now = System.currentTimeMillis()
        // Never upload private device file:// URIs to Firestore; store only remote https/http URLs.
        val remotePhotoUrl = profile.photoUrl
            ?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }
            .orEmpty()
            .take(500)
        val payload = hashMapOf<String, Any>(
            "uid" to profile.uid,
            "displayName" to profile.safeDisplayName.take(120),
            "email" to profile.email.take(254),
            "photoUrl" to remotePhotoUrl,
            "createdAtEpochMs" to profile.createdAtEpochMs.coerceAtLeast(0L),
            "updatedAtEpochMs" to now
        )
        runCatching {
            db.document(NovaCloudPaths.profile(profile.uid))
                .set(payload, SetOptions.merge())
                .await()
        }.onFailure { err ->
            Log.w(TAG, "Profile metadata sync skipped: ${err.message}")
        }
    }

    /**
     * Attaches a real-time Firestore listener to `users/{uid}/private/profile` so
     * `totalListeningMinutes` synchronizes live across devices and persists across
     * logouts, logins, and app restarts.
     */
    fun startProfileMinutesListener(signedInUid: String, forceRestart: Boolean = false) {
        val db = firestore
        if (db == null || !NovaCloudPaths.isValidUid(signedInUid)) {
            _listeningMinutesState.value = ListeningMinutesState(
                uid = signedInUid,
                isLoading = false,
                errorMessage = if (db == null) "Firestore is not configured." else null
            )
            return
        }
        if (firebaseAuth?.currentUser?.uid != signedInUid) return
        if (!forceRestart && listeningMinutesUid == signedInUid && profileMinutesListener != null) {
            return
        }

        profileMinutesListener?.remove()
        profileMinutesListener = null
        listeningMinutesUid = signedInUid

        val current = _listeningMinutesState.value
        _listeningMinutesState.value = if (current.uid == signedInUid) {
            current.copy(isLoading = !current.hasLoadedFromCloud, errorMessage = null)
        } else {
            ListeningMinutesState(uid = signedInUid, isLoading = true)
        }

        profileMinutesListener = db.document(NovaCloudPaths.profile(signedInUid))
            .addSnapshotListener { snapshot, error ->
                if (firebaseAuth?.currentUser?.uid != signedInUid || listeningMinutesUid != signedInUid) {
                    return@addSnapshotListener
                }
                if (error != null) {
                    Log.w(TAG, "Listening minutes snapshot error: ${error.code}", error)
                    val prev = _listeningMinutesState.value
                    _listeningMinutesState.value = prev.copy(
                        uid = signedInUid,
                        isLoading = false,
                        errorMessage = ListeningMinutesCalculator.mapFirestoreErrorMessage(
                            errorCode = error.code.name,
                            rawMessage = error.message
                        )
                    )
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.exists()) {
                    val docUid = snapshot.getString("uid")
                    if (docUid != null && docUid != signedInUid) {
                        return@addSnapshotListener
                    }
                }
                val cloudMinutes = ListeningMinutesCalculator.clampMinutes(
                    snapshot.getLong(ListeningMinutesCalculator.FIRESTORE_FIELD_TOTAL_LISTENING_MINUTES) ?: 0L
                )
                val updatedAt = snapshot.getLong("updatedAtEpochMs") ?: 0L
                val prev = _listeningMinutesState.value
                val mergedMinutes = if (prev.uid == signedInUid) {
                    ListeningMinutesCalculator.mergeMonotonicMinutes(cloudMinutes, prev.minutes)
                } else {
                    cloudMinutes
                }
                _listeningMinutesState.value = ListeningMinutesState(
                    uid = signedInUid,
                    minutes = mergedMinutes,
                    isLoading = false,
                    hasLoadedFromCloud = true,
                    errorMessage = null,
                    lastSyncedEpochMs = updatedAt
                )
            }
    }

    private fun stopProfileMinutesListener() {
        profileMinutesListener?.remove()
        profileMinutesListener = null
        listeningMinutesUid = null
        _listeningMinutesState.value = ListeningMinutesState()
    }

    /**
     * Transactionally increases `totalListeningMinutes` on `users/{uid}/private/profile`
     * when local accumulated playback minutes exceed the cloud value. Never decreases or resets.
     */
    suspend fun syncTotalListeningMinutesIfIncreased(
        expectedUid: String,
        candidateMinutes: Long
    ) = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext
        val user = firebaseAuth?.currentUser ?: return@withContext
        if (user.uid != expectedUid || !NovaCloudPaths.isValidUid(expectedUid)) return@withContext

        val safeCandidate = ListeningMinutesCalculator.clampMinutes(candidateMinutes)
        if (safeCandidate <= 0L) return@withContext

        val profileRef = db.document(NovaCloudPaths.profile(expectedUid))
        val now = System.currentTimeMillis()
        try {
            val committedMinutes = db.runTransaction { tx ->
                val snap = tx.get(profileRef)
                if (snap.exists()) {
                    val docUid = snap.getString("uid")
                    if (!docUid.isNullOrBlank() && docUid != expectedUid) {
                        return@runTransaction null
                    }
                    val existingMinutes = ListeningMinutesCalculator.clampMinutes(
                        snap.getLong(ListeningMinutesCalculator.FIRESTORE_FIELD_TOTAL_LISTENING_MINUTES) ?: 0L
                    )
                    val merged = ListeningMinutesCalculator.mergeMonotonicMinutes(existingMinutes, safeCandidate)
                    if (merged > existingMinutes) {
                        tx.update(
                            profileRef,
                            mapOf(
                                ListeningMinutesCalculator.FIRESTORE_FIELD_TOTAL_LISTENING_MINUTES to merged,
                                "updatedAtEpochMs" to now
                            )
                        )
                    }
                    merged
                } else {
                    val profile = user.toAccountProfile()
                    val remotePhotoUrl = profile.photoUrl
                        ?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }
                        .orEmpty()
                        .take(500)
                    tx.set(
                        profileRef,
                        hashMapOf<String, Any>(
                            "uid" to expectedUid,
                            "displayName" to profile.safeDisplayName.take(120),
                            "email" to profile.email.take(254),
                            "photoUrl" to remotePhotoUrl,
                            "createdAtEpochMs" to profile.createdAtEpochMs.coerceAtLeast(0L),
                            "updatedAtEpochMs" to now,
                            ListeningMinutesCalculator.FIRESTORE_FIELD_TOTAL_LISTENING_MINUTES to safeCandidate
                        )
                    )
                    safeCandidate
                }
            }.await()

            if (committedMinutes != null && firebaseAuth.currentUser?.uid == expectedUid) {
                val prev = _listeningMinutesState.value
                val merged = if (prev.uid == expectedUid) {
                    ListeningMinutesCalculator.mergeMonotonicMinutes(committedMinutes, prev.minutes)
                } else {
                    committedMinutes
                }
                _listeningMinutesState.value = prev.copy(
                    uid = expectedUid,
                    minutes = merged,
                    isLoading = false,
                    hasLoadedFromCloud = true,
                    errorMessage = null,
                    lastSyncedEpochMs = now
                )
            }
        } catch (err: FirebaseFirestoreException) {
            Log.w(TAG, "Failed to update totalListeningMinutes: ${err.code}", err)
            if (firebaseAuth.currentUser?.uid == expectedUid) {
                _listeningMinutesState.value = _listeningMinutesState.value.copy(
                    uid = expectedUid,
                    isLoading = false,
                    errorMessage = ListeningMinutesCalculator.mapFirestoreErrorMessage(
                        errorCode = err.code.name,
                        rawMessage = err.message
                    )
                )
            }
        } catch (err: Exception) {
            Log.w(TAG, "Unexpected error updating totalListeningMinutes", err)
            if (firebaseAuth.currentUser?.uid == expectedUid) {
                _listeningMinutesState.value = _listeningMinutesState.value.copy(
                    uid = expectedUid,
                    isLoading = false,
                    errorMessage = ListeningMinutesCalculator.mapFirestoreErrorMessage(
                        errorCode = err.javaClass.simpleName,
                        rawMessage = err.message
                    )
                )
            }
        }
    }

    suspend fun retryListeningMinutesSync() {
        val uid = firebaseAuth?.currentUser?.uid ?: return
        startProfileMinutesListener(uid, forceRestart = true)
        cloudSyncRepository.syncAllToCloud(uid)
    }

    private fun customAvatarFile(uid: String): File? {
        if (!NovaCloudPaths.isValidUid(uid)) return null
        return File(File(appContext.filesDir, "avatars"), "$uid.img")
    }

    private fun FirebaseUser.toAccountProfile(): AccountProfile {
        val metadata = this.metadata
        val localAvatar = customAvatarFile(this.uid)?.takeIf { it.exists() }
        val resolvedPhoto = localAvatar?.let { Uri.fromFile(it).toString() }
            ?: this.photoUrl?.toString()?.takeIf { ProfileValidation.isSafePhotoUrl(it) }
        return AccountProfile(
            uid = this.uid,
            displayName = this.displayName.orEmpty(),
            email = this.email.orEmpty(),
            photoUrl = resolvedPhoto,
            createdAtEpochMs = metadata?.creationTimestamp ?: 0L,
            lastSignInEpochMs = metadata?.lastSignInTimestamp ?: 0L
        )
    }

    companion object {
        private const val TAG = "NovaAuthManager"
    }
}
