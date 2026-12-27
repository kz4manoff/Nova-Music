import { google } from "googleapis";
import {
  EntitlementDocument,
  EntitlementStatus,
  LIFETIME_PRODUCT_ID,
  NOVA_PACKAGE_NAME,
  isAllowedProductId,
  sanitizeTransactionId,
} from "./entitlement";

export interface VerifiedPlayPurchaseResult {
  entitlement: EntitlementDocument;
  orderId: string;
  isSubscription: boolean;
  shouldAcknowledge: boolean;
}

export class PlayVerificationError extends Error {
  constructor(
    public readonly statusCode: number,
    public readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

export function mapSubscriptionState(
  rawState: string | undefined | null,
  autoRenewEnabled: boolean,
  expiresAtEpochMs: number,
  nowEpochMs: number,
): EntitlementStatus {
  const isFuture = expiresAtEpochMs === 0 || expiresAtEpochMs > nowEpochMs;
  switch (rawState) {
    case "SUBSCRIPTION_STATE_ACTIVE":
      return autoRenewEnabled ? "active" : isFuture ? "canceled" : "expired";
    case "SUBSCRIPTION_STATE_IN_GRACE_PERIOD":
      return isFuture ? "grace" : "expired";
    case "SUBSCRIPTION_STATE_CANCELED":
      return isFuture ? "canceled" : "expired";
    case "SUBSCRIPTION_STATE_ON_HOLD":
      return "on_hold";
    case "SUBSCRIPTION_STATE_PAUSED":
      return "on_hold";
    case "SUBSCRIPTION_STATE_EXPIRED":
      return "expired";
    case "SUBSCRIPTION_STATE_REVOKED":
      return "revoked";
    default:
      return "expired";
  }
}

export function mapOneTimePurchaseState(
  purchaseState: number | undefined | null,
): EntitlementStatus {
  // Google Play API: 0 = Purchased, 1 = Canceled, 2 = Pending
  switch (purchaseState) {
    case 0:
      return "active";
    case 1:
      return "revoked";
    case 2:
      return "on_hold";
    default:
      return "expired";
  }
}

async function createAndroidPublisher() {
  const auth = new google.auth.GoogleAuth({
    scopes: ["https://www.googleapis.com/auth/androidpublisher"],
  });
  return google.androidpublisher({ version: "v3", auth });
}

export async function verifyPlayPurchaseWithGoogle(params: {
  uid: string;
  productId: string;
  purchaseToken: string;
  isSubscription: boolean;
  orderIdHint?: string;
  nowEpochMs?: number;
}): Promise<VerifiedPlayPurchaseResult> {
  const nowEpochMs = params.nowEpochMs ?? Date.now();
  if (!isAllowedProductId(params.productId)) {
    throw new PlayVerificationError(
      400,
      "INVALID_PRODUCT_ID",
      "Unknown Studio PRO product identifier.",
    );
  }

  const publisher = await createAndroidPublisher();

  if (params.isSubscription && params.productId !== LIFETIME_PRODUCT_ID) {
    const res = await publisher.purchases.subscriptionsv2.get({
      packageName: NOVA_PACKAGE_NAME,
      token: params.purchaseToken,
    });
    const sub = res.data;
    const obfuscatedUid = sub.externalAccountIdentifiers?.obfuscatedAccountId;
    if (obfuscatedUid && obfuscatedUid !== params.uid) {
      throw new PlayVerificationError(
        403,
        "UID_MISMATCH",
        "This purchase is bound to a different NOVA MUSIC account.",
      );
    }

    const lineItem = sub.lineItems?.find((li) => li.productId === params.productId)
      ?? sub.lineItems?.[0];
    if (!lineItem || !isAllowedProductId(lineItem.productId)) {
      throw new PlayVerificationError(
        400,
        "PRODUCT_MISMATCH",
        "Purchase does not match an active Studio PRO subscription product.",
      );
    }

    const expiryIso = lineItem.expiryTime;
    const expiresAtEpochMs = expiryIso ? Date.parse(expiryIso) : 0;
    const startIso = sub.startTime;
    const startedAtEpochMs = startIso ? Date.parse(startIso) : nowEpochMs;
    const autoRenewEnabled = Boolean(lineItem.autoRenewingPlan?.autoRenewEnabled);
    const status = mapSubscriptionState(
      sub.subscriptionState,
      autoRenewEnabled,
      Number.isFinite(expiresAtEpochMs) ? expiresAtEpochMs : 0,
      nowEpochMs,
    );
    const active = status === "active" ||
      status === "trialing" ||
      status === "grace" ||
      (status === "canceled" && expiresAtEpochMs > nowEpochMs);
    const orderId = sub.latestOrderId || params.orderIdHint || "";
    const transactionId = sanitizeTransactionId(orderId || `sub_${nowEpochMs}`);

    return {
      entitlement: {
        uid: params.uid,
        tier: active ? "PRO" : "FREE",
        status,
        accessType: "subscription",
        productId: lineItem.productId,
        startedAtEpochMs: Number.isFinite(startedAtEpochMs) ? startedAtEpochMs : nowEpochMs,
        expiresAtEpochMs: Number.isFinite(expiresAtEpochMs) && expiresAtEpochMs > 0 ? expiresAtEpochMs : null,
        transactionId,
        isAutoRenewing: autoRenewEnabled,
        verifiedAtEpochMs: nowEpochMs,
        source: "play_billing_server",
        serverVerified: true,
        isPro: active,
        permanent: false,
        plan: "subscription",
        provider: "play_billing",
        subscriptionStatus: status,
        paypalSubscriptionId: null,
      },
      orderId,
      isSubscription: true,
      shouldAcknowledge: active && sub.acknowledgementState !== "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
    };
  }

  // One-time lifetime Studio PRO purchase
  const res = await publisher.purchases.products.get({
    packageName: NOVA_PACKAGE_NAME,
    productId: params.productId,
    token: params.purchaseToken,
  });
  const product = res.data;
  if (product.obfuscatedExternalAccountId && product.obfuscatedExternalAccountId !== params.uid) {
    throw new PlayVerificationError(
      403,
      "UID_MISMATCH",
      "This lifetime purchase is bound to a different NOVA MUSIC account.",
    );
  }

  const status = mapOneTimePurchaseState(product.purchaseState);
  const active = status === "active";
  const startedAtEpochMs = product.purchaseTimeMillis
    ? Number(product.purchaseTimeMillis)
    : nowEpochMs;
  const orderId = product.orderId || params.orderIdHint || "";
  const transactionId = sanitizeTransactionId(orderId || `inapp_${nowEpochMs}`);

  return {
    entitlement: {
      uid: params.uid,
      tier: active ? "PRO" : "FREE",
      status,
      accessType: "lifetime",
      productId: params.productId,
      startedAtEpochMs: Number.isFinite(startedAtEpochMs) ? startedAtEpochMs : nowEpochMs,
      expiresAtEpochMs: null,
      transactionId,
      isAutoRenewing: false,
      verifiedAtEpochMs: nowEpochMs,
      source: "play_billing_server",
      serverVerified: true,
      isPro: active,
      permanent: active,
      plan: "lifetime",
      provider: "play_billing",
      subscriptionStatus: status,
      paypalSubscriptionId: null,
    },
    orderId,
    isSubscription: false,
    shouldAcknowledge: active && product.acknowledgementState !== 1,
  };
}

export interface DecodedPlayRtdn {
  packageName: string;
  purchaseToken?: string;
  productId?: string;
  isSubscription: boolean;
  notificationType?: number;
}

export function decodePlayRtdnMessage(base64Data: string | undefined): DecodedPlayRtdn | null {
  if (!base64Data) {
    return null;
  }
  try {
    const parsed = JSON.parse(Buffer.from(base64Data, "base64").toString("utf8"));
    if (parsed?.packageName !== NOVA_PACKAGE_NAME) {
      return null;
    }
    if (parsed.subscriptionNotification?.purchaseToken) {
      return {
        packageName: parsed.packageName,
        purchaseToken: parsed.subscriptionNotification.purchaseToken,
        productId: parsed.subscriptionNotification.subscriptionId,
        isSubscription: true,
        notificationType: parsed.subscriptionNotification.notificationType,
      };
    }
    if (parsed.oneTimeProductNotification?.purchaseToken) {
      return {
        packageName: parsed.packageName,
        purchaseToken: parsed.oneTimeProductNotification.purchaseToken,
        productId: parsed.oneTimeProductNotification.sku,
        isSubscription: false,
        notificationType: parsed.oneTimeProductNotification.notificationType,
      };
    }
    return null;
  } catch {
    return null;
  }
}
