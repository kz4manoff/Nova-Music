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
  | "paypal_server"
  | "founder_grant"
  | "admin"
  | "admin_grant"
  | "manual";

export type EntitlementAccessType = "subscription" | "temporary" | "lifetime";

export interface EntitlementDocument {
  uid: string;
  tier: SubscriptionTier;
  status: EntitlementStatus;
  accessType?: EntitlementAccessType;
  productId: string;
  startedAtEpochMs: number;
  expiresAtEpochMs: number | null;
  transactionId: string;
  isAutoRenewing: boolean;
  verifiedAtEpochMs: number;
  source: EntitlementSource;
  grantedBy?: string;
  serverVerified: boolean;
  isPro?: boolean;
  permanent?: boolean;
  plan?: string;
  provider?: string;
  subscriptionStatus?: EntitlementStatus;
  paypalSubscriptionId?: string | null;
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

const ACTIVE_STATUSES = new Set<string>(["active", "trialing", "grace", "canceled"]);

const TRUSTED_SOURCES = new Set<string>([
  "play_billing_server",
  "paypal_server",
  "founder_grant",
  "admin",
  "admin_grant",
  "manual",
]);

function normalizeSourceOrProvider(rawSource: unknown, rawProvider: unknown): EntitlementSource {
  const candidate = (typeof rawSource === "string" && rawSource.trim() ? rawSource : typeof rawProvider === "string" ? rawProvider : "")
    .trim()
    .toLowerCase();
  switch (candidate) {
    case "paypal":
    case "paypal_server":
      return "paypal_server";
    case "play":
    case "play_billing":
    case "google_play":
    case "play_billing_server":
      return "play_billing_server";
    case "founder":
    case "founder_grant":
      return "founder_grant";
    case "admin":
      return "admin";
    case "admin_grant":
      return "admin_grant";
    case "manual":
      return "manual";
    default:
      return "none";
  }
}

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
    accessType: "lifetime",
    productId: "founder_pro_permanent",
    startedAtEpochMs: nowEpochMs,
    expiresAtEpochMs: null,
    transactionId: `founder_${uid.slice(0, 24)}`,
    isAutoRenewing: false,
    verifiedAtEpochMs: nowEpochMs,
    source: "founder_grant",
    serverVerified: true,
    isPro: true,
    permanent: true,
    plan: "permanent",
    provider: "founder",
    subscriptionStatus: "active",
    paypalSubscriptionId: null,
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
    expiresAtEpochMs: null,
    transactionId: "",
    isAutoRenewing: false,
    verifiedAtEpochMs: nowEpochMs,
    source: "none",
    serverVerified: true,
    isPro: false,
    permanent: false,
    plan: "free",
    subscriptionStatus: "none",
    paypalSubscriptionId: null,
  };
}

/**
 * Normalizes a Firestore document from either `/users/{uid}/private/entitlement` or `/users/{uid}`
 * into the unified EntitlementDocument schema supporting Google Play, PayPal, Manual/Admin, and Founder PRO.
 */
export function normalizeStoredEntitlement(
  expectedUid: string,
  raw: Record<string, unknown> | null | undefined,
  nowEpochMs: number = Date.now(),
): EntitlementDocument | null {
  if (!raw || typeof raw.uid !== "string" || raw.uid.trim() !== expectedUid) {
    return null;
  }
  const rawIsPro = typeof raw.isPro === "boolean" ? raw.isPro : undefined;
  const rawPermanent = raw.permanent === true;
  const rawPlan = typeof raw.plan === "string" ? raw.plan.trim().toLowerCase() : undefined;
  const rawProvider = typeof raw.provider === "string" ? raw.provider.trim().toLowerCase() : undefined;
  const rawSubscriptionStatus = typeof raw.subscriptionStatus === "string" && raw.subscriptionStatus.trim()
    ? raw.subscriptionStatus.trim().toLowerCase()
    : undefined;
  const rawStatus = typeof raw.status === "string" && raw.status.trim()
    ? raw.status.trim().toLowerCase()
    : (rawSubscriptionStatus ?? "none");
  const status = rawStatus as EntitlementStatus;
  const source = normalizeSourceOrProvider(raw.source, rawProvider);

  const rawAccessType = typeof raw.accessType === "string" ? raw.accessType.trim().toLowerCase() : undefined;
  const accessType: EntitlementAccessType | undefined =
    rawAccessType === "lifetime" || rawAccessType === "temporary" || rawAccessType === "subscription"
      ? rawAccessType
      : rawPermanent || rawPlan === "permanent" || rawPlan === "lifetime"
        ? "lifetime"
        : rawPlan === "temporary" || rawPlan === "temp"
          ? "temporary"
          : rawPlan && rawPlan !== "free"
            ? "subscription"
            : undefined;

  const isPermanent = rawPermanent || rawPlan === "permanent" || rawPlan === "lifetime";
  const rawTier = typeof raw.tier === "string" ? raw.tier.trim().toUpperCase() : "";
  let tier: SubscriptionTier;
  if (rawIsPro === false) {
    tier = "FREE";
  } else if (rawIsPro === true && isPermanent && status === "active") {
    tier = source === "founder_grant" ? "FOUNDER_PRO" : "PRO";
  } else if (rawTier === "FOUNDER_PRO" || rawTier === "FOUNDER" || rawTier === "FOUNDERPRO") {
    tier = "FOUNDER_PRO";
  } else if (rawTier === "PRO" || rawTier === "PREMIUM" || rawTier === "STUDIO_PRO") {
    tier = "PRO";
  } else if (rawIsPro === true && ACTIVE_STATUSES.has(status)) {
    tier = source === "founder_grant" ? "FOUNDER_PRO" : "PRO";
  } else {
    tier = "FREE";
  }

  const isManualPermanent = source === "manual" &&
    rawIsPro === true &&
    isPermanent &&
    status === "active" &&
    raw.serverVerified !== false;

  const rawExpires = typeof raw.expiresAtEpochMs === "number" && Number.isFinite(raw.expiresAtEpochMs) && raw.expiresAtEpochMs > 0
    ? raw.expiresAtEpochMs
    : null;
  const expiresAtEpochMs = isManualPermanent || (isPermanent && (source === "admin" || source === "admin_grant"))
    ? null
    : rawExpires;

  const serverVerified = typeof raw.serverVerified === "boolean"
    ? raw.serverVerified
    : isManualPermanent;
  const docVerifiedAt = typeof raw.verifiedAtEpochMs === "number" && raw.verifiedAtEpochMs > 0
    ? raw.verifiedAtEpochMs
    : 0;
  const docUpdatedAt = typeof raw.updatedAtEpochMs === "number" && raw.updatedAtEpochMs > 0
    ? raw.updatedAtEpochMs
    : 0;
  const verifiedAtEpochMs = docVerifiedAt > 0
    ? docVerifiedAt
    : isManualPermanent
      ? (docUpdatedAt > 0 ? docUpdatedAt : nowEpochMs)
      : 0;
  const paypalSubscriptionId = typeof raw.paypalSubscriptionId === "string" && raw.paypalSubscriptionId.trim()
    ? raw.paypalSubscriptionId.trim()
    : null;

  return {
    uid: expectedUid,
    tier,
    status,
    accessType,
    productId: typeof raw.productId === "string" ? raw.productId : "",
    startedAtEpochMs: typeof raw.startedAtEpochMs === "number" ? raw.startedAtEpochMs : 0,
    expiresAtEpochMs,
    transactionId: typeof raw.transactionId === "string" ? raw.transactionId : (paypalSubscriptionId ?? ""),
    isAutoRenewing: isManualPermanent || isPermanent ? false : raw.isAutoRenewing === true,
    verifiedAtEpochMs,
    source,
    grantedBy: typeof raw.grantedBy === "string" ? raw.grantedBy : undefined,
    serverVerified,
    isPro: rawIsPro ?? (tier !== "FREE" && ACTIVE_STATUSES.has(status)),
    permanent: isPermanent,
    plan: rawPlan ?? (isPermanent ? "permanent" : undefined),
    provider: rawProvider,
    subscriptionStatus: (rawSubscriptionStatus ?? status) as EntitlementStatus,
    paypalSubscriptionId,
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
  if (!TRUSTED_SOURCES.has(doc.source)) {
    return false;
  }
  if (!ACTIVE_STATUSES.has(doc.status)) {
    return false;
  }
  if (doc.tier === "FOUNDER_PRO") {
    return doc.source === "founder_grant";
  }
  if (doc.tier !== "PRO") {
    return false;
  }

  if (doc.source === "manual") {
    if (doc.permanent || doc.accessType === "lifetime") {
      return doc.isPro !== false && doc.status === "active";
    }
    if (doc.isPro === false) return false;
    return doc.expiresAtEpochMs !== null && doc.expiresAtEpochMs > nowEpochMs;
  }

  if ((doc.source === "admin" || doc.source === "admin_grant") &&
      (doc.accessType === "lifetime" || doc.permanent)) {
    return true;
  }

  if (doc.accessType === "temporary") {
    return doc.expiresAtEpochMs !== null && doc.expiresAtEpochMs > nowEpochMs;
  }

  if (doc.status === "canceled") {
    return doc.expiresAtEpochMs !== null && doc.expiresAtEpochMs > nowEpochMs;
  }

  return doc.expiresAtEpochMs === null || doc.expiresAtEpochMs === 0 || doc.expiresAtEpochMs > nowEpochMs;
}

export function isProtectedFromPlayOverwrite(
  existing: EntitlementDocument | null,
  expectedUid: string,
  nowEpochMs: number = Date.now(),
): boolean {
  if (!existing || !isEntitlementActive(existing, expectedUid, nowEpochMs)) {
    return false;
  }
  return existing.tier === "FOUNDER_PRO" ||
    existing.source === "manual" ||
    existing.source === "admin" ||
    existing.source === "admin_grant";
}

export function resolveEffectiveEntitlement(
  expectedUid: string,
  privateDoc: EntitlementDocument | null,
  userDoc: EntitlementDocument | null,
  nowEpochMs: number = Date.now(),
): EntitlementDocument {
  const priv = privateDoc && privateDoc.uid === expectedUid ? privateDoc : null;
  const user = userDoc && userDoc.uid === expectedUid ? userDoc : null;
  if (!priv && !user) return buildFreeEntitlement(expectedUid, nowEpochMs);
  if (!priv) return user!;
  if (!user) return priv;

  const privActive = isEntitlementActive(priv, expectedUid, nowEpochMs);
  const userActive = isEntitlementActive(user, expectedUid, nowEpochMs);

  if (privActive && userActive) {
    if (priv.tier === "FOUNDER_PRO") return priv;
    if (user.tier === "FOUNDER_PRO") return user;
    const privPerm = Boolean(priv.permanent || priv.accessType === "lifetime");
    const userPerm = Boolean(user.permanent || user.accessType === "lifetime");
    if (privPerm && !userPerm) return priv;
    if (userPerm && !privPerm) return user;
    return user.verifiedAtEpochMs > priv.verifiedAtEpochMs ? user : priv;
  }

  if (privActive && !userActive) {
    const userNewerRevoke = user.status === "revoked" && user.verifiedAtEpochMs > priv.verifiedAtEpochMs;
    return userNewerRevoke ? user : priv;
  }

  if (!privActive && userActive) {
    const privAdminRevoke = priv.status === "revoked" &&
      (priv.source === "admin" || priv.source === "admin_grant") &&
      priv.verifiedAtEpochMs > user.verifiedAtEpochMs;
    return privAdminRevoke ? priv : user;
  }

  if (priv.status === "revoked") return priv;
  if (user.status === "revoked") return user;
  if (priv.status === "expired") return priv;
  if (user.status === "expired") return user;
  return priv;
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
