package com.novamusic.player.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.novamusic.player.auth.EntitlementRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Real Google Play Billing wrapper for NOVA Studio PRO.
 *
 * Security & honesty guarantees:
 * - Queries live `ProductDetails` from Google Play Console (never fabricates prices).
 * - Never grants PRO access merely because a purchase button was tapped or a local callback fired.
 * - Forwards every purchase token + Firebase ID token to [EntitlementRepository.verifyPlayPurchase]
 *   for server-side Google Play Developer API verification before acknowledging.
 * - Gracefully handles sideloaded builds, missing Play Console products, and unconfigured backends.
 */
class PlayBillingManager(
    context: Context,
    private val entitlementRepository: EntitlementRepository,
    private val currentUidProvider: () -> String?
) : PurchasesUpdatedListener {

    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _billingState = MutableStateFlow(BillingUiState())
    val billingState: StateFlow<BillingUiState> = _billingState.asStateFlow()

    private val productDetailsById = mutableMapOf<String, ProductDetails>()

    private var billingClient: BillingClient? = null
    private var isConnecting: Boolean = false

    fun clearMessages() {
        _billingState.value = _billingState.value.copy(
            statusMessage = null,
            errorMessage = null
        )
    }

    fun startAndRefreshProducts() {
        val existing = billingClient
        if (existing != null && existing.isReady) {
            queryAllProducts(existing)
            return
        }
        if (isConnecting) return

        val client = billingClient ?: buildBillingClient().also { billingClient = it }
        isConnecting = true
        _billingState.value = _billingState.value.copy(
            connectionState = BillingConnectionState.CONNECTING,
            isLoadingProducts = true,
            errorMessage = null
        )

        runCatching {
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    isConnecting = false
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        _billingState.value = _billingState.value.copy(
                            connectionState = BillingConnectionState.READY
                        )
                        queryAllProducts(client)
                    } else {
                        _billingState.value = _billingState.value.copy(
                            connectionState = BillingConnectionState.UNAVAILABLE,
                            isLoadingProducts = false,
                            plans = BillingUiState.defaultPlaceholderPlans(),
                            statusMessage = "Google Play Billing is unavailable on this device or build."
                        )
                    }
                }

                override fun onBillingServiceDisconnected() {
                    isConnecting = false
                    _billingState.value = _billingState.value.copy(
                        connectionState = BillingConnectionState.UNAVAILABLE,
                        isLoadingProducts = false
                    )
                }
            })
        }.onFailure {
            isConnecting = false
            _billingState.value = _billingState.value.copy(
                connectionState = BillingConnectionState.UNAVAILABLE,
                isLoadingProducts = false,
                plans = BillingUiState.defaultPlaceholderPlans(),
                statusMessage = "Google Play Billing could not be initialized on this device."
            )
        }
    }

    private fun buildBillingClient(): BillingClient {
        val pendingParams = PendingPurchasesParams.newBuilder()
            .enableOneTimeProducts()
            .build()
        return BillingClient.newBuilder(appContext)
            .setListener(this)
            .enablePendingPurchases(pendingParams)
            .build()
    }

    private fun queryAllProducts(client: BillingClient) {
        scope.launch {
            _billingState.value = _billingState.value.copy(isLoadingProducts = true)
            val subsDetails = queryProductDetails(
                client = client,
                productIds = StudioProProductIds.SUBSCRIPTION_IDS,
                productType = BillingClient.ProductType.SUBS
            )
            val inAppDetails = queryProductDetails(
                client = client,
                productIds = StudioProProductIds.ONE_TIME_IDS,
                productType = BillingClient.ProductType.INAPP
            )

            productDetailsById.clear()
            subsDetails.forEach { productDetailsById[it.productId] = it }
            inAppDetails.forEach { productDetailsById[it.productId] = it }

            val resolvedPlans = BillingUiState.defaultPlaceholderPlans().map { template ->
                val details = productDetailsById[template.productId] ?: return@map template
                if (template.isSubscription) {
                    val offer = details.subscriptionOfferDetails
                        ?.firstOrNull { it.pricingPhases.pricingPhaseList.isNotEmpty() }
                    val formattedPrice = offer?.pricingPhases?.pricingPhaseList
                        ?.lastOrNull()
                        ?.formattedPrice
                    template.copy(
                        title = details.name.ifBlank { template.title },
                        description = details.description.ifBlank { template.description },
                        formattedPrice = formattedPrice,
                        isAvailableInPlayStore = !formattedPrice.isNullOrBlank() && offer != null,
                        offerToken = offer?.offerToken
                    )
                } else {
                    val formattedPrice = details.oneTimePurchaseOfferDetails?.formattedPrice
                    template.copy(
                        title = details.name.ifBlank { template.title },
                        description = details.description.ifBlank { template.description },
                        formattedPrice = formattedPrice,
                        isAvailableInPlayStore = !formattedPrice.isNullOrBlank()
                    )
                }
            }

            val anyLive = resolvedPlans.any { it.isAvailableInPlayStore }
            _billingState.value = _billingState.value.copy(
                isLoadingProducts = false,
                plans = resolvedPlans,
                statusMessage = if (anyLive) {
                    null
                } else {
                    "Live pricing will appear once products are created in Google Play Console."
                }
            )
        }
    }

    private suspend fun queryProductDetails(
        client: BillingClient,
        productIds: List<String>,
        productType: String
    ): List<ProductDetails> = suspendCancellableCoroutine { cont ->
        if (productIds.isEmpty()) {
            cont.resume(emptyList())
            return@suspendCancellableCoroutine
        }
        val products = productIds.map { id ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(id)
                .setProductType(productType)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(products)
            .build()
        client.queryProductDetailsAsync(params) { result, detailsList ->
            if (cont.isActive) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    cont.resume(detailsList)
                } else {
                    cont.resume(emptyList())
                }
            }
        }
    }

    fun launchPurchaseFlow(activity: Activity, plan: StudioProPlan) {
        val uid = currentUidProvider()
        if (uid.isNullOrBlank()) {
            _billingState.value = _billingState.value.copy(
                errorMessage = "Sign in with Google first so your Studio PRO membership stays linked to your account."
            )
            return
        }

        val client = billingClient
        val details = productDetailsById[plan.productId]
        if (client == null || !client.isReady || details == null || !plan.isAvailableInPlayStore) {
            _billingState.value = _billingState.value.copy(
                errorMessage = "This plan is not yet configured in Google Play Console."
            )
            return
        }

        val productParamsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
        if (plan.isSubscription) {
            val offerToken = plan.offerToken
            if (offerToken.isNullOrBlank()) {
                _billingState.value = _billingState.value.copy(
                    errorMessage = "Subscription offer is currently unavailable from Google Play."
                )
                return
            }
            productParamsBuilder.setOfferToken(offerToken)
        }

        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParamsBuilder.build()))
            .setObfuscatedAccountId(uid)
            .build()

        _billingState.value = _billingState.value.copy(
            isPurchaseInFlight = true,
            errorMessage = null,
            statusMessage = null
        )

        val billingResult = client.launchBillingFlow(activity, flowParams)
        if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
            _billingState.value = _billingState.value.copy(
                isPurchaseInFlight = false,
                errorMessage = "Could not open Google Play checkout (${billingResult.debugMessage.ifBlank { "Error ${billingResult.responseCode}" }})."
            )
        }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val list = purchases.orEmpty()
                if (list.isEmpty()) {
                    _billingState.value = _billingState.value.copy(isPurchaseInFlight = false)
                    return
                }
                scope.launch {
                    verifyPurchasesWithBackend(list)
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _billingState.value = _billingState.value.copy(
                    isPurchaseInFlight = false,
                    statusMessage = "Purchase canceled."
                )
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                _billingState.value = _billingState.value.copy(
                    isPurchaseInFlight = false,
                    statusMessage = "You already own this plan. Restoring your verified purchase…"
                )
                restorePurchases()
            }
            else -> {
                _billingState.value = _billingState.value.copy(
                    isPurchaseInFlight = false,
                    errorMessage = "Google Play purchase could not be completed (code ${result.responseCode})."
                )
            }
        }
    }

    fun restorePurchases() {
        val uid = currentUidProvider()
        if (uid.isNullOrBlank()) {
            _billingState.value = _billingState.value.copy(
                errorMessage = "Sign in with Google to restore purchases."
            )
            return
        }

        val client = billingClient
        if (client == null || !client.isReady) {
            // Still ask Firestore server (handles Manual, Admin, PayPal, Founder PRO & verified Play purchases).
            scope.launch {
                _billingState.value = _billingState.value.copy(
                    isVerifyingPurchase = true,
                    errorMessage = null,
                    statusMessage = null
                )
                val refresh = entitlementRepository.verifyEntitlementFromServer(
                    signedInUid = uid,
                    triggerBackendRefresh = true
                )
                _billingState.value = _billingState.value.copy(
                    isVerifyingPurchase = false,
                    statusMessage = if (refresh.verifiedFromServer) refresh.message else null,
                    errorMessage = if (refresh.verifiedFromServer) null else refresh.message
                )
            }
            return
        }

        scope.launch {
            _billingState.value = _billingState.value.copy(
                isVerifyingPurchase = true,
                errorMessage = null,
                statusMessage = null
            )
            val subs = queryOwnedPurchases(client, BillingClient.ProductType.SUBS)
            val inApps = queryOwnedPurchases(client, BillingClient.ProductType.INAPP)
            val owned = subs + inApps
            if (owned.isNotEmpty()) {
                val activeEnt = entitlementRepository.entitlement.value
                val hasNonPlayPro = activeEnt.isActivePremium(uid, System.currentTimeMillis()) &&
                    !activeEnt.isPlayBillingPro
                if (hasNonPlayPro) {
                    val refresh = entitlementRepository.verifyEntitlementFromServer(
                        signedInUid = uid,
                        triggerBackendRefresh = true
                    )
                    _billingState.value = _billingState.value.copy(
                        isVerifyingPurchase = false,
                        statusMessage = if (refresh.verifiedFromServer) refresh.message else null,
                        errorMessage = if (refresh.verifiedFromServer) null else refresh.message
                    )
                } else {
                    verifyPurchasesWithBackend(owned)
                }
            } else {
                val refresh = entitlementRepository.verifyEntitlementFromServer(
                    signedInUid = uid,
                    triggerBackendRefresh = true
                )
                _billingState.value = _billingState.value.copy(
                    isVerifyingPurchase = false,
                    statusMessage = if (refresh.verifiedFromServer) refresh.message else null,
                    errorMessage = if (refresh.verifiedFromServer) null else refresh.message
                )
            }
        }
    }

    private suspend fun queryOwnedPurchases(client: BillingClient, productType: String): List<Purchase> =
        suspendCancellableCoroutine { cont ->
            val params = QueryPurchasesParams.newBuilder()
                .setProductType(productType)
                .build()
            client.queryPurchasesAsync(params) { result, purchases ->
                if (cont.isActive) {
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        cont.resume(purchases)
                    } else {
                        cont.resume(emptyList())
                    }
                }
            }
        }

    private suspend fun verifyPurchasesWithBackend(purchases: List<Purchase>) {
        val uid = currentUidProvider()
        if (uid.isNullOrBlank()) {
            _billingState.value = _billingState.value.copy(
                isPurchaseInFlight = false,
                isVerifyingPurchase = false,
                errorMessage = "Sign in with Google to verify your purchase."
            )
            return
        }

        _billingState.value = _billingState.value.copy(
            isPurchaseInFlight = false,
            isVerifyingPurchase = true,
            errorMessage = null
        )

        var lastMessage = "No eligible purchase found."
        var anyVerified = false

        for (purchase in purchases) {
            if (purchase.purchaseState == Purchase.PurchaseState.PENDING) {
                lastMessage = "Purchase is pending approval from Google Play."
                continue
            }
            if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) continue
            val productId = purchase.products.firstOrNull() ?: continue
            val isSub = productId in StudioProProductIds.SUBSCRIPTION_IDS

            val verification = entitlementRepository.verifyPlayPurchase(
                signedInUid = uid,
                productId = productId,
                purchaseToken = purchase.purchaseToken,
                orderId = purchase.orderId,
                isSubscription = isSub
            )
            lastMessage = verification.message
            if (verification.verifiedFromServer && verification.entitlement.isActivePremium(uid, System.currentTimeMillis())) {
                anyVerified = true
                if (!purchase.isAcknowledged) {
                    acknowledgePurchaseSafely(purchase.purchaseToken)
                }
            }
        }

        val currentEntitlement = entitlementRepository.entitlement.value
        val hasExistingValidPro = currentEntitlement.isActivePremium(uid, System.currentTimeMillis()) &&
            !currentEntitlement.isPlayBillingPro

        _billingState.value = _billingState.value.copy(
            isVerifyingPurchase = false,
            statusMessage = when {
                anyVerified -> lastMessage
                hasExistingValidPro -> "Your ${currentEntitlement.sourceDisplayLabel} remains active."
                else -> null
            },
            errorMessage = if (anyVerified || hasExistingValidPro) null else lastMessage
        )
    }

    private fun acknowledgePurchaseSafely(purchaseToken: String) {
        val client = billingClient ?: return
        if (!client.isReady) return
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchaseToken)
            .build()
        client.acknowledgePurchase(params) { /* Server remains source of truth */ }
    }

    fun release() {
        runCatching { billingClient?.endConnection() }
        billingClient = null
        isConnecting = false
    }
}
