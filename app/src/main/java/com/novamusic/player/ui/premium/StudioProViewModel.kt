package com.novamusic.player.ui.premium

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.novamusic.player.auth.AuthUiState
import com.novamusic.player.auth.NovaAuthManager
import com.novamusic.player.billing.BillingUiState
import com.novamusic.player.billing.PlayBillingManager
import com.novamusic.player.billing.StudioProPlan
import com.novamusic.player.premium.PremiumAccessState
import com.novamusic.player.premium.PremiumFeatureManager
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class StudioProViewModel(
    private val authManager: NovaAuthManager,
    private val premiumFeatureManager: PremiumFeatureManager,
    private val billingManager: PlayBillingManager
) : ViewModel() {

    val authState: StateFlow<AuthUiState> = authManager.uiState
    val accessState: StateFlow<PremiumAccessState> = premiumFeatureManager.accessState
    val billingState: StateFlow<BillingUiState> = billingManager.billingState

    fun refreshProductsAndStatus() {
        premiumFeatureManager.refreshNow()
        if (!premiumFeatureManager.accessState.value.isProActive) {
            billingManager.startAndRefreshProducts()
        }
        viewModelScope.launch {
            if (authManager.currentUid != null) {
                authManager.restorePurchases()
            }
        }
    }

    fun refreshMembership() {
        premiumFeatureManager.refreshNow()
        viewModelScope.launch {
            if (authManager.currentUid != null) {
                authManager.restorePurchases()
            }
        }
    }

    fun launchPurchase(activity: Activity, plan: StudioProPlan) {
        billingManager.launchPurchaseFlow(activity, plan)
    }

    fun restorePurchases() {
        billingManager.restorePurchases()
    }

    fun clearMessages() {
        billingManager.clearMessages()
        authManager.clearMessages()
    }

    fun openManageSubscriptions(context: Context, productId: String? = null) {
        val uri = if (!productId.isNullOrBlank()) {
            Uri.parse("https://play.google.com/store/account/subscriptions?sku=${Uri.encode(productId)}&package=${Uri.encode(context.packageName)}")
        } else {
            Uri.parse("https://play.google.com/store/account/subscriptions?package=${Uri.encode(context.packageName)}")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openManagePayPalSubscription(context: Context) {
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://nova-website-1tg.pages.dev")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}
