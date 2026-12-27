import * as crypto from "crypto";

export const NOVA_PACKAGE_NAME = "com.novamusic.player";

export const ALLOWED_PRODUCT_IDS = new Set<string>([
  "nova_studio_pro_monthly",
  "nova_studio_pro_annual",
  "nova_studio_pro_lifetime",
]);

export const LIFETIME_PRODUCT_ID = "nova_studio_pro_lifetime";

export type SubscriptionTier = "FREE" | "PRO" | "FOUNDER_PRO";

export type EntitlementStatus =
  | "none"
  | "active"
  | "trialing"
  | "grace"
  | "canceled"
  | "on_hold"
  | "expired"
  | "revoked";

export type EntitlementSource =
  | "none"
  | "play_billing_server"
  | "founder_grant";

export interface EntitlementDocument {
  uid: string;
  tier: SubscriptionTier;
  status: EntitlementStatus;
  productId: string;
  startedAtEpochMs: number;
  expiresAtEpochMs: number;
  transactionId: string;
  isAutoRenewing: boolean;
  verifiedAtEpochMs: number;
  source: EntitlementSource;
  serverVerified: boolean;
}

export interface TransactionRecord {
  uid: string;
  transactionId: string;
  productId: string;
  orderId: string;
  purchaseTokenHash: string;
  isSubscription: boolean;
  status: EntitlementStatus;
  startedAtEpochMs: number;
  expiresAtEpochMs: number;
  recordedAtEpochMs: number;
  source: EntitlementSource;
}

const UID_REGEX = /^[a-zA-Z0-9_-]{4,128}$/;

export function isValidUid(uid: unknown): uid is string {
  return typeof uid === "string" && UID_REGEX.test(uid);
}

export function isAllowedProductId(productId: unknown): productId is string {
  return typeof productId === "string" && ALLOWED_PRODUCT_IDS.has(productId);
}

export function hashPurchaseToken(purchaseToken: string): string {
  return crypto.createHash("sha256").update(purchaseToken).digest("hex");
}

export function sanitizeTransactionId(raw: string): string {
  const cleaned = raw.replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 128);
  return cleaned.length >= 1 ? cleaned : `tx_${Date.now()}`;
}

/**
 * Parses the backend-only FOUNDER_PRO_UIDS secret (comma-separated Firebase UIDs).
 * Never hardcodes or invents UIDs; returns an empty set when unset.
 */
export function parseFounderProUids(rawEnv: string | undefined): Set<string> {
  const result = new Set<string>();
  if (!rawEnv || !rawEnv.trim()) {
    return result;
  }
  for (const part of rawEnv.split(",")) {
    const uid = part.trim();
    if (isValidUid(uid)) {
      result.add(uid);
    }
  }
  return result;
}

export function isFounderProUid(uid: string, rawEnv: string | undefined): boolean {
  if (!isValidUid(uid)) {
    return false;
  }
  return parseFounderProUids(rawEnv).has(uid);
}

export function buildFounderEntitlement(
  uid: string,
  nowEpochMs: number = Date.now(),
): EntitlementDocument {
  return {
    uid,
    tier: "FOUNDER_PRO",
    status: "active",
    productId: "founder_pro_permanent",
    startedAtEpochMs: nowEpochMs,
    expiresAtEpochMs: 0,
    transactionId: `founder_${uid.slice(0, 24)}`,
    isAutoRenewing: false,
    verifiedAtEpochMs: nowEpochMs,
    source: "founder_grant",
    serverVerified: true,
  };
}

export function buildFreeEntitlement(
  uid: string,
  nowEpochMs: number = Date.now(),
): EntitlementDocument {
  return {
    uid,
    tier: "FREE",
    status: "none",
    productId: "",
    startedAtEpochMs: 0,
    expiresAtEpochMs: 0,
    transactionId: "",
    isAutoRenewing: false,
    verifiedAtEpochMs: nowEpochMs,
    source: "none",
    serverVerified: true,
  };
}

export function isEntitlementActive(
  doc: EntitlementDocument,
  expectedUid: string,
  nowEpochMs: number = Date.now(),
): boolean {
  if (!doc.serverVerified || doc.uid !== expectedUid) {
    return false;
  }
  if (doc.tier === "FOUNDER_PRO" && doc.source === "founder_grant") {
    return doc.status === "active";
  }
  if (doc.tier !== "PRO" || doc.source !== "play_billing_server") {
    return false;
  }
  if (doc.status === "active" || doc.status === "trialing" || doc.status === "grace") {
    return doc.expiresAtEpochMs === 0 || doc.expiresAtEpochMs > nowEpochMs;
  }
  if (doc.status === "canceled") {
    return doc.expiresAtEpochMs > nowEpochMs;
  }
  return false;
}

export function entitlementDocPath(uid: string): string {
  return `users/${uid}/private/entitlement`;
}

export function transactionDocPath(uid: string, transactionId: string): string {
  return `users/${uid}/private/transactions/items/${sanitizeTransactionId(transactionId)}`;
}

export function purchaseTokenIndexPath(purchaseTokenHash: string): string {
  return `playPurchaseTokens/${purchaseTokenHash}`;
}
