package com.novamusic.player.billing

/**
 * Configurable Google Play Console product IDs for NOVA Studio PRO.
 * Create matching subscriptions/one-time products in Google Play Console before releasing billing.
 */
object StudioProProductIds {
    const val MONTHLY = "nova_studio_pro_monthly"
    const val ANNUAL = "nova_studio_pro_annual"
    const val LIFETIME = "nova_studio_pro_lifetime"

    val SUBSCRIPTION_IDS: List<String> = listOf(MONTHLY, ANNUAL)
    val ONE_TIME_IDS: List<String> = listOf(LIFETIME)
}

enum class StudioProPlanInterval(val label: String, val badge: String?) {
    MONTHLY("Monthly", null),
    ANNUAL("Annual", "Best Value"),
    LIFETIME("Lifetime", "One-Time")
}

/**
 * UI-safe plan model populated strictly from live Google Play Billing `ProductDetails`.
 * `formattedPrice` is null when Play Console products are not yet configured or Play Billing
 * is unavailable — never invent or hardcode fake prices.
 */
data class StudioProPlan(
    val productId: String,
    val title: String,
    val description: String,
    val interval: StudioProPlanInterval,
    val formattedPrice: String? = null,
    val isAvailableInPlayStore: Boolean = false,
    val isSubscription: Boolean = true,
    val offerToken: String? = null
)

enum class BillingConnectionState {
    IDLE,
    CONNECTING,
    READY,
    UNAVAILABLE
}

data class BillingUiState(
    val connectionState: BillingConnectionState = BillingConnectionState.IDLE,
    val isLoadingProducts: Boolean = false,
    val isPurchaseInFlight: Boolean = false,
    val isVerifyingPurchase: Boolean = false,
    val plans: List<StudioProPlan> = defaultPlaceholderPlans(),
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val hasLivePlayProducts: Boolean
        get() = plans.any { it.isAvailableInPlayStore && !it.formattedPrice.isNullOrBlank() }

    companion object {
        fun defaultPlaceholderPlans(): List<StudioProPlan> = listOf(
            StudioProPlan(
                productId = StudioProProductIds.MONTHLY,
                title = "Studio PRO Monthly",
                description = "Flexible monthly subscription • Cancel anytime on Google Play",
                interval = StudioProPlanInterval.MONTHLY,
                formattedPrice = null,
                isAvailableInPlayStore = false,
                isSubscription = true
            ),
            StudioProPlan(
                productId = StudioProProductIds.ANNUAL,
                title = "Studio PRO Annual",
                description = "Annual billing • Manage or cancel anytime on Google Play",
                interval = StudioProPlanInterval.ANNUAL,
                formattedPrice = null,
                isAvailableInPlayStore = false,
                isSubscription = true
            ),
            StudioProPlan(
                productId = StudioProProductIds.LIFETIME,
                title = "Studio PRO Lifetime",
                description = "Optional one-time purchase • Permanent Studio PRO access",
                interval = StudioProPlanInterval.LIFETIME,
                formattedPrice = null,
                isAvailableInPlayStore = false,
                isSubscription = false
            )
        )
    }
}
