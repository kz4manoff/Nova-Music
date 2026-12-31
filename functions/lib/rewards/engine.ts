import {
  type FirestoreClient,
  adminStatePath,
  billingStatePath,
  entitlementPath,
  isValidFirestoreId,
  parseStoredEntitlement,
  redeemClaimPath,
  redeemCodePath,
  redeemCodesCollectionPath,
  referralClaimPath,
  referralCodePath,
  referralProfilePath,
  rewardAuditPath,
  rewardItemPath,
  rewardSummaryPath,
  sanitizeDocId,
  sha256Hex,
  userDocPath,
  welcomeRewardPath,
} from "../paypal/firestore";
import type {
  EntitlementDocument,
  EntitlementSource,
  PayPalWebhookEnv,
} from "../paypal/types";

export const OFFICIAL_WEBSITE_URL = "https://nova-website-1tg.pages.dev";
export const OFFICIAL_PRO_URL = "https://nova-website-1tg.pages.dev/pro";
export const WELCOME_DURATION_MS = 7 * 24 * 60 * 60 * 1000; // 7 days
export const REFERRAL_DURATION_MS = 24 * 60 * 60 * 1000; // 24 hours
export const NEW_ACCOUNT_WINDOW_MS = 24 * 60 * 60 * 1000; // 24 hours from Firebase Auth creation
export const MAX_REDEEM_DURATION_MS = 365 * 24 * 60 * 60 * 1000; // 1 year safety cap
const REFERRAL_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // No ambiguous 0/O/1/I
const MAX_CONCURRENT_REDEEM_RETRIES = 3;

export interface RewardOutcome {
  httpStatus: number;
  body: Record<string, unknown>;
}

export interface RewardSummaryDoc {
  uid: string;
  welcomeStartedAtEpochMs?: number | null;
  welcomeExpiresAtEpochMs?: number | null;
  welcomeStatus?: string;
  referralStartedAtEpochMs?: number | null;
  referralExpiresAtEpochMs?: number | null;
  referralStatus?: string;
  redeemStartedAtEpochMs?: number | null;
  redeemExpiresAtEpochMs?: number | null;
  redeemLastLabel?: string;
  redeemLastDurationMs?: number;
  redeemCount?: number;
  updatedAtEpochMs: number;
}

export interface ActiveRewardSnapshot {
  welcome: {
    claimed: boolean;
    active: boolean;
    status: "eligible" | "active" | "expired" | "ineligible_existing_account";
    startedAtEpochMs: number | null;
    expiresAtEpochMs: number | null;
    remainingMs: number;
    durationMs: number;
  };
  referral: {
    referralCode: string | null;
    inviteLink: string | null;
    appInviteLink: string | null;
    invitedRewardClaimed: boolean;
    invitedRewardActive: boolean;
    startedAtEpochMs: number | null;
    expiresAtEpochMs: number | null;
    remainingMs: number;
    durationMs: number;
  };
  redeem: {
    active: boolean;
    expiresAtEpochMs: number | null;
    remainingMs: number;
    lastLabel: string | null;
    lastDurationMs: number | null;
    totalRedeemedCount: number;
  };
  activeSources: string[];
  billingActive: boolean;
  billingSource: string | null;
  officialProUrl: string;
}

function parseCsvAllowlist(raw: string | undefined): Set<string> {
  const out = new Set<string>();
  if (!raw || !raw.trim()) return out;
  for (const part of raw.split(",")) {
    const clean = part.trim();
    if (clean) out.add(clean);
  }
  return out;
}

function asPositiveNumber(value: unknown): number | null {
  return typeof value === "number" && Number.isFinite(value) && value > 0
    ? Math.trunc(value)
    : null;
}

function randomChars(length: number): string {
  const bytes = new Uint8Array(length);
  crypto.getRandomValues(bytes);
  let out = "";
  for (let i = 0; i < length; i++) {
    out += REFERRAL_ALPHABET[bytes[i] % REFERRAL_ALPHABET.length];
  }
  return out;
}

export function normalizeReferralCode(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const cleaned = raw.trim().toUpperCase().replace(/[^A-Z0-9-]/g, "");
  if (cleaned.length < 6 || cleaned.length > 24) return null;
  if (!/^[A-Z0-9-]+$/.test(cleaned)) return null;
  return cleaned;
}

export function normalizeGiftCode(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const cleaned = raw
    .replace(/[\u200B-\u200D\uFEFF\u00A0]/g, "")
    .replace(/[\u2010-\u2015\u2212]/g, "-")
    .trim()
    .toUpperCase()
    .replace(/\s+/g, "");
  if (cleaned.length < 6 || cleaned.length > 40) return null;
  if (!/^[A-Z0-9-]+$/.test(cleaned)) return null;
  return cleaned;
}

function toFiniteNumber(value: unknown): number | undefined {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim() !== "") {
    const parsed = Number(value.trim());
    if (Number.isFinite(parsed)) return parsed;
  }
  return undefined;
}

function isGiftCodeRevoked(data: Record<string, unknown>): boolean {
  if (data.active === false) return true;
  if (data.revoked === true) return true;
  const status = typeof data.status === "string" ? data.status.trim().toLowerCase() : "";
  return status === "revoked" || status === "disabled" || status === "inactive";
}

function computeGiftCodeStatus(data: Record<string, unknown>, nowEpochMs: number): "active" | "revoked" | "expired" | "exhausted" {
  if (isGiftCodeRevoked(data)) return "revoked";
  const expiresAt = asPositiveNumber(data.expiresAtEpochMs);
  if (expiresAt !== null && nowEpochMs >= expiresAt) return "expired";
  const maxUses = asPositiveNumber(data.maxUses) ?? 1;
  const usedCount = typeof data.usedCount === "number" && Number.isFinite(data.usedCount) ? data.usedCount : 0;
  if (usedCount >= maxUses) return "exhausted";
  return "active";
}

function maskGiftCode(code: string): string {
  if (code.length <= 6) return `${code.slice(0, 2)}****`;
  return `${code.slice(0, 4)}...${code.slice(-4)}`;
}

export function isNewAccountEligible(
  accountCreatedAtEpochMs: number | null | undefined,
  nowEpochMs: number,
  windowMs: number = NEW_ACCOUNT_WINDOW_MS,
): boolean {
  if (typeof accountCreatedAtEpochMs !== "number" || !Number.isFinite(accountCreatedAtEpochMs) || accountCreatedAtEpochMs <= 0) {
    // Fail closed when account creation timestamp cannot be verified server-side.
    return false;
  }
  // Allow slight clock skew up to 5 minutes ahead of server time.
  if (accountCreatedAtEpochMs > nowEpochMs + 5 * 60 * 1000) return false;
  return nowEpochMs - accountCreatedAtEpochMs <= windowMs;
}

async function appendAuditLog(
  db: FirestoreClient,
  entry: {
    action: string;
    uid?: string;
    actorId?: string;
    source: string;
    status: string;
    detail?: string;
    durationMs?: number | null;
    expiresAtEpochMs?: number | null;
    nowEpochMs: number;
  },
): Promise<void> {
  const id = sanitizeDocId(`aud_${entry.action}_${entry.nowEpochMs}_${randomChars(6)}`);
  await db.setDocument(rewardAuditPath(id), {
    logId: id,
    action: entry.action,
    uid: entry.uid ?? "",
    actorId: entry.actorId ?? "system",
    source: entry.source,
    status: entry.status,
    detail: (entry.detail ?? "").slice(0, 240),
    durationMs: entry.durationMs ?? null,
    expiresAtEpochMs: entry.expiresAtEpochMs ?? null,
    recordedAtEpochMs: entry.nowEpochMs,
  }).catch(() => {});
}

function isDocPermanentPro(doc: EntitlementDocument | null, uid: string): boolean {
  if (!doc || doc.uid !== uid || !doc.serverVerified) return false;
  const status = String(doc.status || "").toLowerCase();
  const source = String(doc.source || "").toLowerCase();
  if (doc.tier === "FOUNDER_PRO" && source === "founder_grant" && status === "active") return true;
  if (source === "manual" && doc.permanent === true && doc.isPro === true && status === "active") return true;
  if ((source === "admin" || source === "admin_grant") && (doc.accessType === "lifetime" || doc.permanent === true) && status === "active") {
    return true;
  }
  return false;
}

function isBillingDocActive(doc: EntitlementDocument | null, uid: string, nowEpochMs: number): boolean {
  if (!doc || doc.uid !== uid || !doc.serverVerified) return false;
  const source = String(doc.source || "").toLowerCase();
  if (source !== "paypal_server" && source !== "play_billing_server") return false;
  if (doc.tier !== "PRO") return false;
  const status = String(doc.status || "").toLowerCase();
  if (status !== "active" && status !== "trialing" && status !== "grace" && status !== "canceled") return false;
  if (typeof doc.expiresAtEpochMs === "number" && doc.expiresAtEpochMs > 0 && nowEpochMs > doc.expiresAtEpochMs) {
    return false;
  }
  return true;
}

function isTempAdminOrManualActive(doc: EntitlementDocument | null, uid: string, nowEpochMs: number): boolean {
  if (!doc || doc.uid !== uid || !doc.serverVerified) return false;
  const source = String(doc.source || "").toLowerCase();
  if (source !== "admin" && source !== "admin_grant" && source !== "manual") return false;
  if (doc.tier !== "PRO" || String(doc.status || "").toLowerCase() !== "active") return false;
  if (source === "manual" && doc.isPro !== true) return false;
  return typeof doc.expiresAtEpochMs === "number" && doc.expiresAtEpochMs > nowEpochMs;
}

function docTimestampMs(doc: EntitlementDocument | null): number {
  if (!doc) return 0;
  return Math.max(doc.verifiedAtEpochMs || 0, doc.lastEventTimeMs || 0, doc.startedAtEpochMs || 0);
}

function isDocAdminRevocation(doc: EntitlementDocument | null, uid: string): boolean {
  if (!doc || doc.uid !== uid || !doc.serverVerified) return false;
  const source = String(doc.source || "").toLowerCase();
  const status = String(doc.status || "").toLowerCase();
  return (source === "admin" || source === "admin_grant") && status === "revoked";
}

function makeFreeEntitlement(uid: string, nowEpochMs: number, status: EntitlementDocument["status"] = "none"): EntitlementDocument {
  return {
    uid,
    tier: "FREE",
    status,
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
    provider: "none",
    subscriptionStatus: status,
    paypalSubscriptionId: null,
    billingActive: false,
    welcomeExpiresAtEpochMs: null,
    referralExpiresAtEpochMs: null,
    redeemExpiresAtEpochMs: null,
    activeSourcesCsv: "",
  };
}

/**
 * Pure unified entitlement resolver.
 * Guarantees:
 * - Multiple entitlement sources coexist safely.
 * - Expiring a temporary reward (welcome/referral/gift code) NEVER removes or downgrades
 *   an active PayPal subscription, Play subscription, permanent manual grant, admin grant, or Founder PRO.
 * - An expired/canceled PayPal subscription NEVER wipes a still-active welcome/referral/gift reward.
 */
export function computeUnifiedEntitlement(params: {
  uid: string;
  env: PayPalWebhookEnv;
  nowEpochMs: number;
  existingEntitlement: EntitlementDocument | null;
  userRootDoc: EntitlementDocument | null;
  billingState: EntitlementDocument | null;
  adminState: EntitlementDocument | null;
  welcomeExpiresAtEpochMs: number | null;
  welcomeStartedAtEpochMs: number | null;
  referralExpiresAtEpochMs: number | null;
  referralStartedAtEpochMs: number | null;
  redeemExpiresAtEpochMs: number | null;
  redeemStartedAtEpochMs: number | null;
}): {
  entitlement: EntitlementDocument;
  activeSources: string[];
  billingActive: boolean;
  billingSource: string | null;
} {
  const {
    uid,
    env,
    nowEpochMs,
    existingEntitlement,
    userRootDoc,
    billingState,
    adminState,
    welcomeExpiresAtEpochMs,
    welcomeStartedAtEpochMs,
    referralExpiresAtEpochMs,
    referralStartedAtEpochMs,
    redeemExpiresAtEpochMs,
    redeemStartedAtEpochMs,
  } = params;

  const activeSources: string[] = [];
  const welcomeActive = welcomeExpiresAtEpochMs !== null && welcomeExpiresAtEpochMs > nowEpochMs;
  const referralActive = referralExpiresAtEpochMs !== null && referralExpiresAtEpochMs > nowEpochMs;
  const redeemActive = redeemExpiresAtEpochMs !== null && redeemExpiresAtEpochMs > nowEpochMs;

  if (welcomeActive) activeSources.push("welcome_reward");
  if (referralActive) activeSources.push("referral_reward");
  if (redeemActive) activeSources.push("gift_code");

  // Resolve effective billing state (prefers explicit billingState shadow doc, falls back to existing entitlement if it's billing).
  const fallbackBilling =
    existingEntitlement &&
    (existingEntitlement.source === "paypal_server" || existingEntitlement.source === "play_billing_server")
      ? existingEntitlement
      : null;
  const effectiveBilling = billingState ?? fallbackBilling;
  const billingActive = isBillingDocActive(effectiveBilling, uid, nowEpochMs);
  const billingSource = billingActive ? (effectiveBilling?.source ?? null) : null;
  if (billingActive && billingSource) activeSources.push(billingSource);

  // Resolve admin / manual candidates.
  const adminCandidates = [adminState, existingEntitlement, userRootDoc].filter(
    (d): d is EntitlementDocument => d !== null && d.uid === uid,
  );
  const permanentFounderDoc = adminCandidates.find(
    (d) => d.tier === "FOUNDER_PRO" && d.source === "founder_grant" && d.serverVerified && d.status === "active",
  ) ?? null;
  const founderEnv = parseCsvAllowlist(env.FOUNDER_PRO_UIDS).has(uid);

  const rawPermanentManualOrAdmin = adminCandidates.find((d) => isDocPermanentPro(d, uid)) ?? null;
  const adminRevocationDoc = adminCandidates
    .filter((d) => isDocAdminRevocation(d, uid))
    .sort((a, b) => docTimestampMs(b) - docTimestampMs(a))[0] ?? null;
  const permanentSupersededByRevocation =
    rawPermanentManualOrAdmin !== null &&
    adminRevocationDoc !== null &&
    docTimestampMs(adminRevocationDoc) > docTimestampMs(rawPermanentManualOrAdmin);
  const permanentManualOrAdmin = permanentSupersededByRevocation ? null : rawPermanentManualOrAdmin;

  const activeTempAdmin = adminCandidates
    .filter((d) => isTempAdminOrManualActive(d, uid, nowEpochMs))
    .sort((a, b) => (b.expiresAtEpochMs ?? 0) - (a.expiresAtEpochMs ?? 0))[0] ?? null;

  if (founderEnv || permanentFounderDoc) activeSources.push("founder_grant");
  if (permanentManualOrAdmin && permanentManualOrAdmin.source !== "founder_grant") {
    activeSources.push(permanentManualOrAdmin.source);
  } else if (activeTempAdmin) {
    activeSources.push(activeTempAdmin.source);
  }

  const rewardMeta = {
    billingActive,
    welcomeExpiresAtEpochMs: welcomeExpiresAtEpochMs ?? null,
    referralExpiresAtEpochMs: referralExpiresAtEpochMs ?? null,
    redeemExpiresAtEpochMs: redeemExpiresAtEpochMs ?? null,
    activeSourcesCsv: Array.from(new Set(activeSources)).join(","),
  };

  // Priority 1: Founder PRO
  if (founderEnv || permanentFounderDoc) {
    const base = permanentFounderDoc ?? {
      uid,
      tier: "FOUNDER_PRO" as const,
      status: "active" as const,
      accessType: "lifetime" as const,
      productId: "studio_pro_founder",
      startedAtEpochMs: nowEpochMs,
      expiresAtEpochMs: null,
      transactionId: `founder_${uid}`,
      isAutoRenewing: false,
      verifiedAtEpochMs: nowEpochMs,
      source: "founder_grant" as const,
      serverVerified: true,
      isPro: true,
      permanent: true,
      plan: "permanent",
      provider: "founder",
      subscriptionStatus: "active" as const,
      paypalSubscriptionId: null,
    };
    return {
      entitlement: {
        ...base,
        uid,
        tier: "FOUNDER_PRO",
        status: "active",
        subscriptionStatus: "active",
        isPro: true,
        permanent: true,
        expiresAtEpochMs: null,
        isAutoRenewing: false,
        serverVerified: true,
        verifiedAtEpochMs: nowEpochMs,
        ...rewardMeta,
      },
      activeSources: Array.from(new Set(activeSources)),
      billingActive,
      billingSource,
    };
  }

  // Priority 2: Permanent manual / lifetime admin grant
  if (permanentManualOrAdmin) {
    return {
      entitlement: {
        ...permanentManualOrAdmin,
        uid,
        tier: "PRO",
        status: "active",
        subscriptionStatus: "active",
        accessType: "lifetime",
        isPro: true,
        permanent: true,
        plan: "permanent",
        expiresAtEpochMs: null,
        isAutoRenewing: false,
        serverVerified: true,
        verifiedAtEpochMs: nowEpochMs,
        ...rewardMeta,
      },
      activeSources: Array.from(new Set(activeSources)),
      billingActive,
      billingSource,
    };
  }

  // Priority 3: Active PayPal or Google Play subscription
  if (billingActive && effectiveBilling) {
    return {
      entitlement: {
        ...effectiveBilling,
        uid,
        tier: "PRO",
        isPro: true,
        permanent: false,
        serverVerified: true,
        verifiedAtEpochMs: nowEpochMs,
        ...rewardMeta,
      },
      activeSources: Array.from(new Set(activeSources)),
      billingActive,
      billingSource,
    };
  }

  // Priority 4: Strongest active temporary entitlement (furthest expiry across temp admin/manual, gift code, welcome, referral)
  const tempCandidates: Array<{
    source: EntitlementSource;
    provider: string;
    productId: string;
    startedAtEpochMs: number;
    expiresAtEpochMs: number;
    transactionId: string;
    plan: string;
  }> = [];

  if (activeTempAdmin && activeTempAdmin.expiresAtEpochMs) {
    tempCandidates.push({
      source: activeTempAdmin.source,
      provider: activeTempAdmin.provider || activeTempAdmin.source,
      productId: activeTempAdmin.productId || "studio_pro_admin_temporary",
      startedAtEpochMs: activeTempAdmin.startedAtEpochMs || nowEpochMs,
      expiresAtEpochMs: activeTempAdmin.expiresAtEpochMs,
      transactionId: activeTempAdmin.transactionId || `admin_${uid}`,
      plan: "temporary",
    });
  }
  if (redeemActive && redeemExpiresAtEpochMs) {
    tempCandidates.push({
      source: "gift_code",
      provider: "gift_code",
      productId: "studio_pro_gift_code",
      startedAtEpochMs: redeemStartedAtEpochMs || nowEpochMs,
      expiresAtEpochMs: redeemExpiresAtEpochMs,
      transactionId: `redeem_${uid}`,
      plan: "gift_code",
    });
  }
  if (welcomeActive && welcomeExpiresAtEpochMs) {
    tempCandidates.push({
      source: "welcome_reward",
      provider: "welcome_reward",
      productId: "studio_pro_welcome_7d",
      startedAtEpochMs: welcomeStartedAtEpochMs || nowEpochMs,
      expiresAtEpochMs: welcomeExpiresAtEpochMs,
      transactionId: `welcome_${uid}`,
      plan: "welcome_trial",
    });
  }
  if (referralActive && referralExpiresAtEpochMs) {
    tempCandidates.push({
      source: "referral_reward",
      provider: "referral_reward",
      productId: "studio_pro_referral_24h",
      startedAtEpochMs: referralStartedAtEpochMs || nowEpochMs,
      expiresAtEpochMs: referralExpiresAtEpochMs,
      transactionId: `referral_${uid}`,
      plan: "referral_reward",
    });
  }

  if (tempCandidates.length > 0) {
    tempCandidates.sort((a, b) => b.expiresAtEpochMs - a.expiresAtEpochMs);
    const best = tempCandidates[0];
    return {
      entitlement: {
        uid,
        tier: "PRO",
        status: "active",
        accessType: "temporary",
        productId: best.productId,
        startedAtEpochMs: best.startedAtEpochMs,
        expiresAtEpochMs: best.expiresAtEpochMs,
        transactionId: best.transactionId,
        isAutoRenewing: false,
        verifiedAtEpochMs: nowEpochMs,
        source: best.source,
        serverVerified: true,
        isPro: true,
        permanent: false,
        plan: best.plan,
        provider: best.provider,
        subscriptionStatus: "active",
        paypalSubscriptionId: effectiveBilling?.paypalSubscriptionId ?? null,
        ...rewardMeta,
      },
      activeSources: Array.from(new Set(activeSources)),
      billingActive,
      billingSource,
    };
  }

  // No active entitlement remains: preserve informative terminal status (revoked/expired/none)
  const hadExpiredTemp =
    (welcomeExpiresAtEpochMs !== null && welcomeExpiresAtEpochMs <= nowEpochMs) ||
    (referralExpiresAtEpochMs !== null && referralExpiresAtEpochMs <= nowEpochMs) ||
    (redeemExpiresAtEpochMs !== null && redeemExpiresAtEpochMs <= nowEpochMs);

  const billingStatus = effectiveBilling?.status;
  const nonBillingExpiredDoc = [adminState, existingEntitlement, userRootDoc].some(
    (d) =>
      d !== null &&
      d.uid === uid &&
      d.source !== "paypal_server" &&
      d.source !== "play_billing_server" &&
      (d.status === "expired" ||
        (typeof d.expiresAtEpochMs === "number" && d.expiresAtEpochMs > 0 && d.expiresAtEpochMs <= nowEpochMs)),
  );
  const nonBillingRevokedDoc =
    adminRevocationDoc !== null ||
    adminState?.status === "revoked" ||
    [existingEntitlement, userRootDoc].some(
      (d) =>
        d !== null &&
        d.uid === uid &&
        (d.source === "admin" || d.source === "admin_grant" || d.source === "manual") &&
        d.status === "revoked",
    );

  const billingExpiredByClock =
    effectiveBilling !== null &&
    effectiveBilling.uid === uid &&
    typeof effectiveBilling.expiresAtEpochMs === "number" &&
    effectiveBilling.expiresAtEpochMs > 0 &&
    effectiveBilling.expiresAtEpochMs <= nowEpochMs;

  const terminalStatus: EntitlementDocument["status"] =
    nonBillingRevokedDoc || billingStatus === "revoked"
      ? "revoked"
      : billingStatus === "on_hold"
        ? "on_hold"
        : billingStatus === "expired" || billingExpiredByClock || nonBillingExpiredDoc || hadExpiredTemp
          ? "expired"
          : "none";

  const freeDoc: EntitlementDocument = {
    ...makeFreeEntitlement(uid, nowEpochMs, terminalStatus),
    ...rewardMeta,
    paypalSubscriptionId: effectiveBilling?.paypalSubscriptionId ?? null,
    lastEventTimeMs: effectiveBilling?.lastEventTimeMs,
    lastEventId: effectiveBilling?.lastEventId,
  };
  return {
    entitlement: freeDoc,
    activeSources: [],
    billingActive: false,
    billingSource: null,
  };
}

export async function recomputeAndPersistUnifiedEntitlement(params: {
  uid: string;
  env: PayPalWebhookEnv;
  db: FirestoreClient;
  nowEpochMs?: number;
  persist?: boolean;
  billingOverride?: EntitlementDocument | null;
  adminOverride?: EntitlementDocument | null;
}): Promise<{
  entitlement: EntitlementDocument;
  activeSources: string[];
  billingActive: boolean;
  billingSource: string | null;
  welcomeDoc: Record<string, unknown> | null;
  referralProfile: Record<string, unknown> | null;
  referralClaim: Record<string, unknown> | null;
  rewardSummary: Record<string, unknown> | null;
}> {
  const { uid, env, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();
  const persist = params.persist !== false;

  const [
    rawExisting,
    rawUserRoot,
    rawBilling,
    rawAdmin,
    welcomeDoc,
    referralProfile,
    referralClaim,
    rewardSummary,
  ] = await Promise.all([
    db.getDocument(entitlementPath(uid)),
    db.getDocument(userDocPath(uid)),
    params.billingOverride !== undefined ? Promise.resolve(null) : db.getDocument(billingStatePath(uid)),
    params.adminOverride !== undefined ? Promise.resolve(null) : db.getDocument(adminStatePath(uid)),
    db.getDocument(welcomeRewardPath(uid)),
    db.getDocument(referralProfilePath(uid)),
    db.getDocument(referralClaimPath(uid)),
    db.getDocument(rewardSummaryPath(uid)),
  ]);

  const existingEntitlement = parseStoredEntitlement(rawExisting);
  const parsedUserRoot = parseStoredEntitlement(rawUserRoot);
  const userRootDoc =
    !parsedUserRoot && rawUserRoot && typeof rawUserRoot.isPro === "boolean"
      ? parseStoredEntitlement({ ...rawUserRoot, uid })
      : parsedUserRoot;
  const billingState = params.billingOverride !== undefined
    ? params.billingOverride
    : parseStoredEntitlement(rawBilling);
  const adminState = params.adminOverride !== undefined
    ? params.adminOverride
    : parseStoredEntitlement(rawAdmin);

  const welcomeExpiresAtEpochMs = asPositiveNumber(welcomeDoc?.expiresAtEpochMs) ?? asPositiveNumber(rewardSummary?.welcomeExpiresAtEpochMs);
  const welcomeStartedAtEpochMs = asPositiveNumber(welcomeDoc?.startedAtEpochMs) ?? asPositiveNumber(rewardSummary?.welcomeStartedAtEpochMs);

  const referralExpiresAtEpochMs = asPositiveNumber(referralClaim?.expiresAtEpochMs) ?? asPositiveNumber(rewardSummary?.referralExpiresAtEpochMs);
  const referralStartedAtEpochMs = asPositiveNumber(referralClaim?.startedAtEpochMs) ?? asPositiveNumber(rewardSummary?.referralStartedAtEpochMs);

  const redeemExpiresAtEpochMs = asPositiveNumber(rewardSummary?.redeemExpiresAtEpochMs);
  const redeemStartedAtEpochMs = asPositiveNumber(rewardSummary?.redeemStartedAtEpochMs);

  const resolved = computeUnifiedEntitlement({
    uid,
    env,
    nowEpochMs,
    existingEntitlement,
    userRootDoc,
    billingState,
    adminState,
    welcomeExpiresAtEpochMs,
    welcomeStartedAtEpochMs,
    referralExpiresAtEpochMs,
    referralStartedAtEpochMs,
    redeemExpiresAtEpochMs,
    redeemStartedAtEpochMs,
  });

  if (persist) {
    await db.setDocument(entitlementPath(uid), resolved.entitlement as unknown as Record<string, unknown>);
  }

  return {
    ...resolved,
    welcomeDoc,
    referralProfile,
    referralClaim,
    rewardSummary,
  };
}

/**
 * Claims the one-time 7-day Welcome Studio PRO reward for a genuinely new account.
 * Strictly atomic via `createDocumentIfAbsent` on `users/{uid}/private/welcomeReward`.
 */
export async function claimWelcomeReward(params: {
  uid: string;
  accountCreatedAtEpochMs: number | null | undefined;
  env: PayPalWebhookEnv;
  db: FirestoreClient;
  nowEpochMs?: number;
}): Promise<RewardOutcome> {
  const { uid, accountCreatedAtEpochMs, env, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();

  if (!isValidFirestoreId(uid)) {
    return { httpStatus: 400, body: { ok: false, error: "INVALID_FIREBASE_UID" } };
  }

  // Fast check if already claimed so duplicate calls return original reward details idempotently.
  const existingWelcome = await db.getDocument(welcomeRewardPath(uid));
  if (existingWelcome) {
    const startedAt = asPositiveNumber(existingWelcome.startedAtEpochMs);
    const expiresAt = asPositiveNumber(existingWelcome.expiresAtEpochMs);
    const active = expiresAt !== null && expiresAt > nowEpochMs;
    const { entitlement } = await recomputeAndPersistUnifiedEntitlement({ uid, env, db, nowEpochMs, persist: false });
    return {
      httpStatus: 200,
      body: {
        ok: true,
        granted: false,
        alreadyClaimed: true,
        status: active ? "active" : "expired",
        durationMs: WELCOME_DURATION_MS,
        startedAtEpochMs: startedAt,
        expiresAtEpochMs: expiresAt,
        remainingMs: expiresAt ? Math.max(0, expiresAt - nowEpochMs) : 0,
        entitlement,
      },
    };
  }

  // Reject existing accounts (must be within 24h of server-verified Firebase Auth creation time).
  if (!isNewAccountEligible(accountCreatedAtEpochMs, nowEpochMs)) {
    await appendAuditLog(db, {
      action: "welcome_rejected",
      uid,
      source: "welcome_reward",
      status: "rejected",
      detail: "existing_account_not_eligible",
      nowEpochMs,
    });
    return {
      httpStatus: 403,
      body: {
        ok: false,
        error: "EXISTING_ACCOUNT_NOT_ELIGIBLE",
        message: "The 7-day welcome reward is only available for newly created accounts.",
      },
    };
  }

  const startedAtEpochMs = nowEpochMs;
  const expiresAtEpochMs = nowEpochMs + WELCOME_DURATION_MS;

  // Atomic single-claim lock: immune to concurrent requests, reinstalls, logouts, and data clears.
  const created = await db.createDocumentIfAbsent(welcomeRewardPath(uid), {
    uid,
    source: "welcome_reward",
    status: "active",
    durationMs: WELCOME_DURATION_MS,
    startedAtEpochMs,
    expiresAtEpochMs,
    accountCreatedAtEpochMs: Math.trunc(accountCreatedAtEpochMs!),
    recordedAtEpochMs: nowEpochMs,
  });

  if (!created) {
    const reread = await db.getDocument(welcomeRewardPath(uid));
    const rereadExpires = asPositiveNumber(reread?.expiresAtEpochMs);
    const active = rereadExpires !== null && rereadExpires > nowEpochMs;
    const { entitlement } = await recomputeAndPersistUnifiedEntitlement({ uid, env, db, nowEpochMs, persist: false });
    return {
      httpStatus: 200,
      body: {
        ok: true,
        granted: false,
        alreadyClaimed: true,
        status: active ? "active" : "expired",
        durationMs: WELCOME_DURATION_MS,
        startedAtEpochMs: asPositiveNumber(reread?.startedAtEpochMs),
        expiresAtEpochMs: rereadExpires,
        remainingMs: rereadExpires ? Math.max(0, rereadExpires - nowEpochMs) : 0,
        entitlement,
      },
    };
  }

  const existingSummary = await db.getDocument(rewardSummaryPath(uid));
  await db.setDocument(rewardSummaryPath(uid), {
    ...(existingSummary ?? {}),
    uid,
    welcomeStartedAtEpochMs: startedAtEpochMs,
    welcomeExpiresAtEpochMs: expiresAtEpochMs,
    welcomeStatus: "active",
    updatedAtEpochMs: nowEpochMs,
  });

  await db.setDocument(rewardItemPath(uid, "welcome_7d"), {
    uid,
    rewardId: "welcome_7d",
    source: "welcome_reward",
    label: "New Account Welcome Reward (7 Days)",
    status: "active",
    durationMs: WELCOME_DURATION_MS,
    startedAtEpochMs,
    expiresAtEpochMs,
    recordedAtEpochMs: nowEpochMs,
  });

  const { entitlement } = await recomputeAndPersistUnifiedEntitlement({ uid, env, db, nowEpochMs, persist: true });

  await appendAuditLog(db, {
    action: "welcome_granted",
    uid,
    source: "welcome_reward",
    status: "granted",
    durationMs: WELCOME_DURATION_MS,
    expiresAtEpochMs,
    nowEpochMs,
  });

  return {
    httpStatus: 200,
    body: {
      ok: true,
      granted: true,
      alreadyClaimed: false,
      status: "active",
      message: "Welcome to NOVA MUSIC! You received 7 free days of Studio PRO.",
      durationMs: WELCOME_DURATION_MS,
      startedAtEpochMs,
      expiresAtEpochMs,
      remainingMs: WELCOME_DURATION_MS,
      entitlement,
    },
  };
}

/**
 * Retrieves or atomically creates a user's unique personal referral code and invitation links.
 * Never exposes any private account information to other users.
 */
export async function getOrCreateReferralProfile(params: {
  uid: string;
  baseUrl?: string;
  db: FirestoreClient;
  nowEpochMs?: number;
}): Promise<{
  referralCode: string;
  inviteLink: string;
  appInviteLink: string;
}> {
  const { uid, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();
  const baseUrl = (params.baseUrl?.trim() || OFFICIAL_WEBSITE_URL).replace(/\/+$/, "");

  const existing = await db.getDocument(referralProfilePath(uid));
  const existingCode = normalizeReferralCode(existing?.referralCode);
  if (existingCode) {
    return {
      referralCode: existingCode,
      inviteLink: `${baseUrl}/invite?ref=${encodeURIComponent(existingCode)}`,
      appInviteLink: `novamusic://invite?ref=${encodeURIComponent(existingCode)}`,
    };
  }

  for (let attempt = 0; attempt < 8; attempt++) {
    const candidate = `NOVA-${randomChars(6)}`;
    const reserved = await db.createDocumentIfAbsent(referralCodePath(candidate), {
      code: candidate,
      ownerUid: uid,
      active: true,
      createdAtEpochMs: nowEpochMs,
    });
    if (!reserved) continue;

    // Atomically attach the reserved code to the user's referral profile.
    const saved = await db.createDocumentIfAbsent(referralProfilePath(uid), {
      uid,
      referralCode: candidate,
      inviteLink: `${baseUrl}/invite?ref=${encodeURIComponent(candidate)}`,
      appInviteLink: `novamusic://invite?ref=${encodeURIComponent(candidate)}`,
      createdAtEpochMs: nowEpochMs,
    });
    if (!saved) {
      // Another concurrent call created the profile first; clean up unused code and read winner.
      await db.deleteDocument(referralCodePath(candidate)).catch(() => {});
      const winner = await db.getDocument(referralProfilePath(uid));
      const winnerCode = normalizeReferralCode(winner?.referralCode);
      if (winnerCode) {
        return {
          referralCode: winnerCode,
          inviteLink: `${baseUrl}/invite?ref=${encodeURIComponent(winnerCode)}`,
          appInviteLink: `novamusic://invite?ref=${encodeURIComponent(winnerCode)}`,
        };
      }
      continue;
    }

    return {
      referralCode: candidate,
      inviteLink: `${baseUrl}/invite?ref=${encodeURIComponent(candidate)}`,
      appInviteLink: `novamusic://invite?ref=${encodeURIComponent(candidate)}`,
    };
  }

  throw new Error("FAILED_TO_GENERATE_UNIQUE_REFERRAL_CODE");
}

/**
 * Validates a referral code and grants exactly 24 hours of Studio PRO to a genuinely new invited user.
 * Rejects self-referrals, referral loops, existing accounts, unknown codes, and duplicate claims.
 */
export async function claimReferralReward(params: {
  invitedUid: string;
  accountCreatedAtEpochMs: number | null | undefined;
  rawCode: unknown;
  env: PayPalWebhookEnv;
  db: FirestoreClient;
  nowEpochMs?: number;
}): Promise<RewardOutcome> {
  const { invitedUid, accountCreatedAtEpochMs, rawCode, env, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();

  if (!isValidFirestoreId(invitedUid)) {
    return { httpStatus: 400, body: { ok: false, error: "INVALID_FIREBASE_UID" } };
  }
  const code = normalizeReferralCode(rawCode);
  if (!code) {
    return { httpStatus: 400, body: { ok: false, error: "INVALID_REFERRAL_CODE", message: "Please enter a valid invitation code." } };
  }

  // Reject already-claimed referrals immediately.
  const existingClaim = await db.getDocument(referralClaimPath(invitedUid));
  if (existingClaim) {
    return {
      httpStatus: 409,
      body: {
        ok: false,
        error: "REFERRAL_ALREADY_CLAIMED",
        message: "An invitation reward has already been claimed for this account.",
      },
    };
  }

  // Reject existing accounts (must be newly created per Firebase Auth server metadata).
  if (!isNewAccountEligible(accountCreatedAtEpochMs, nowEpochMs)) {
    return {
      httpStatus: 403,
      body: {
        ok: false,
        error: "EXISTING_ACCOUNT_NOT_ELIGIBLE",
        message: "Invitation rewards are only available for new accounts.",
      },
    };
  }

  const codeDoc = await db.getDocument(referralCodePath(code));
  if (!codeDoc || codeDoc.active === false || typeof codeDoc.ownerUid !== "string" || !isValidFirestoreId(codeDoc.ownerUid)) {
    return {
      httpStatus: 404,
      body: {
        ok: false,
        error: "REFERRAL_CODE_NOT_FOUND",
        message: "This invitation code is invalid or no longer active.",
      },
    };
  }

  const inviterUid = codeDoc.ownerUid;

  // Block self-referrals.
  if (inviterUid === invitedUid) {
    await appendAuditLog(db, {
      action: "referral_rejected",
      uid: invitedUid,
      source: "referral_reward",
      status: "rejected",
      detail: "self_referral",
      nowEpochMs,
    });
    return {
      httpStatus: 400,
      body: {
        ok: false,
        error: "SELF_REFERRAL_NOT_ALLOWED",
        message: "You cannot use your own invitation code.",
      },
    };
  }

  // Block mutual referral loops (A invites B while B already invited A).
  const inviterPriorClaim = await db.getDocument(referralClaimPath(inviterUid));
  if (inviterPriorClaim && inviterPriorClaim.inviterUid === invitedUid) {
    await appendAuditLog(db, {
      action: "referral_rejected",
      uid: invitedUid,
      source: "referral_reward",
      status: "rejected",
      detail: "referral_loop",
      nowEpochMs,
    });
    return {
      httpStatus: 400,
      body: {
        ok: false,
        error: "REFERRAL_LOOP_NOT_ALLOWED",
        message: "This invitation cannot be redeemed.",
      },
    };
  }

  const startedAtEpochMs = nowEpochMs;
  const expiresAtEpochMs = nowEpochMs + REFERRAL_DURATION_MS;

  // Atomic claim guaranteeing strictly 1 referral reward per invited UID.
  const claimed = await db.createDocumentIfAbsent(referralClaimPath(invitedUid), {
    invitedUid,
    inviterUid,
    code,
    source: "referral_reward",
    status: "active",
    durationMs: REFERRAL_DURATION_MS,
    startedAtEpochMs,
    expiresAtEpochMs,
    accountCreatedAtEpochMs: Math.trunc(accountCreatedAtEpochMs!),
    recordedAtEpochMs: nowEpochMs,
  });
  if (!claimed) {
    return {
      httpStatus: 409,
      body: {
        ok: false,
        error: "REFERRAL_ALREADY_CLAIMED",
        message: "An invitation reward has already been claimed for this account.",
      },
    };
  }

  const existingSummary = await db.getDocument(rewardSummaryPath(invitedUid));
  await db.setDocument(rewardSummaryPath(invitedUid), {
    ...(existingSummary ?? {}),
    uid: invitedUid,
    referralStartedAtEpochMs: startedAtEpochMs,
    referralExpiresAtEpochMs: expiresAtEpochMs,
    referralStatus: "active",
    updatedAtEpochMs: nowEpochMs,
  });

  await db.setDocument(rewardItemPath(invitedUid, "referral_24h"), {
    uid: invitedUid,
    rewardId: "referral_24h",
    source: "referral_reward",
    label: "Friend Invitation Reward (24 Hours)",
    status: "active",
    durationMs: REFERRAL_DURATION_MS,
    startedAtEpochMs,
    expiresAtEpochMs,
    recordedAtEpochMs: nowEpochMs,
  });

  const { entitlement } = await recomputeAndPersistUnifiedEntitlement({
    uid: invitedUid,
    env,
    db,
    nowEpochMs,
    persist: true,
  });

  await appendAuditLog(db, {
    action: "referral_granted",
    uid: invitedUid,
    actorId: inviterUid,
    source: "referral_reward",
    status: "granted",
    detail: `code=${code}`,
    durationMs: REFERRAL_DURATION_MS,
    expiresAtEpochMs,
    nowEpochMs,
  });

  return {
    httpStatus: 200,
    body: {
      ok: true,
      granted: true,
      status: "active",
      message: "Invitation accepted! You received 24 hours of Studio PRO.",
      durationMs: REFERRAL_DURATION_MS,
      startedAtEpochMs,
      expiresAtEpochMs,
      remainingMs: REFERRAL_DURATION_MS,
      entitlement,
    },
  };
}

export interface CreateGiftCodeInput {
  rawCode?: unknown;
  label?: unknown;
  durationHours?: unknown;
  durationDays?: unknown;
  expiresAtEpochMs?: unknown;
  maxUses?: unknown;
  singleUse?: unknown;
}

/**
 * Admin-only gift code creation. Stores only the SHA-256 hash as document ID
 * plus a masked hint so plaintext codes cannot be enumerated from Firestore.
 */
export async function createGiftCodeAdmin(params: {
  actorId: string;
  input: CreateGiftCodeInput;
  db: FirestoreClient;
  nowEpochMs?: number;
}): Promise<RewardOutcome> {
  const { actorId, input, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();

  const generated = input.rawCode === undefined || input.rawCode === null || String(input.rawCode).trim() === "";
  const code = generated
    ? `NOVA-${randomChars(4)}-${randomChars(4)}-${randomChars(4)}`
    : normalizeGiftCode(input.rawCode);
  if (!code) {
    return {
      httpStatus: 400,
      body: { ok: false, error: "INVALID_GIFT_CODE_FORMAT", message: "Gift code must be 6-40 alphanumeric/hyphen characters." },
    };
  }

  const hours = toFiniteNumber(input.durationHours);
  const days = toFiniteNumber(input.durationDays);
  const durationMs = hours !== undefined
    ? Math.round(hours * 60 * 60 * 1000)
    : days !== undefined
      ? Math.round(days * 24 * 60 * 60 * 1000)
      : 0;

  if (!Number.isFinite(durationMs) || durationMs < 60 * 60 * 1000 || durationMs > MAX_REDEEM_DURATION_MS) {
    return {
      httpStatus: 400,
      body: {
        ok: false,
        error: "INVALID_DURATION",
        message: "Duration must be between 1 hour and 365 days.",
      },
    };
  }

  let expiresAtEpochMs: number | null = null;
  if (input.expiresAtEpochMs !== undefined && input.expiresAtEpochMs !== null && input.expiresAtEpochMs !== "") {
    const parsedExp = toFiniteNumber(input.expiresAtEpochMs);
    if (parsedExp === undefined || parsedExp <= nowEpochMs) {
      return {
        httpStatus: 400,
        body: {
          ok: false,
          error: "EXPIRATION_MUST_BE_IN_FUTURE",
          message: "Gift code expiration date must be in the future.",
        },
      };
    }
    expiresAtEpochMs = Math.trunc(parsedExp);
  }

  const parsedMaxUses = toFiniteNumber(input.maxUses);
  const rawMaxUses = parsedMaxUses !== undefined ? Math.trunc(parsedMaxUses) : 1;
  const singleUse = input.singleUse === false
    ? rawMaxUses <= 1
    : parsedMaxUses === undefined || rawMaxUses <= 1;
  const maxUses = singleUse ? 1 : Math.max(1, Math.min(100_000, rawMaxUses));
  const label = typeof input.label === "string" && input.label.trim()
    ? input.label.trim().slice(0, 80)
    : "Studio PRO Gift Code";

  const codeHash = await sha256Hex(code);
  const created = await db.createDocumentIfAbsent(redeemCodePath(codeHash), {
    codeHash,
    codeHint: maskGiftCode(code),
    label,
    durationMs,
    expiresAtEpochMs,
    singleUse,
    maxUses,
    usedCount: 0,
    active: true,
    status: "active",
    createdBy: actorId,
    createdAtEpochMs: nowEpochMs,
    updatedAtEpochMs: nowEpochMs,
    revokedAtEpochMs: null,
  });

  if (!created) {
    return {
      httpStatus: 409,
      body: {
        ok: false,
        error: "GIFT_CODE_ALREADY_EXISTS",
        message: "A gift code with this value already exists.",
      },
    };
  }

  await appendAuditLog(db, {
    action: "gift_code_created",
    actorId,
    source: "gift_code",
    status: "created",
    detail: `hint=${maskGiftCode(code)},maxUses=${maxUses}`,
    durationMs,
    expiresAtEpochMs,
    nowEpochMs,
  });

  return {
    httpStatus: 201,
    body: {
      ok: true,
      code, // Returned once to the admin upon creation; never stored in plaintext.
      codeHash,
      codeHint: maskGiftCode(code),
      label,
      durationMs,
      expiresAtEpochMs,
      singleUse,
      maxUses,
      usedCount: 0,
      active: true,
      status: "active",
      createdAtEpochMs: nowEpochMs,
    },
  };
}

export async function listGiftCodesAdmin(params: {
  db: FirestoreClient;
  limit?: number;
  nowEpochMs?: number;
}): Promise<RewardOutcome> {
  const { db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();
  if (!db.listDocuments) {
    return { httpStatus: 200, body: { ok: true, codes: [] } };
  }
  const docs = await db.listDocuments(redeemCodesCollectionPath(), params.limit ?? 50);
  const codes = docs
    .map(({ id, data }) => ({
      codeHash: id,
      codeHint: typeof data.codeHint === "string" ? data.codeHint : "****",
      label: typeof data.label === "string" ? data.label : "Studio PRO Gift Code",
      durationMs: asPositiveNumber(data.durationMs) ?? 0,
      expiresAtEpochMs: asPositiveNumber(data.expiresAtEpochMs),
      singleUse: data.singleUse === true,
      maxUses: asPositiveNumber(data.maxUses) ?? 1,
      usedCount: typeof data.usedCount === "number" ? data.usedCount : 0,
      active: !isGiftCodeRevoked(data),
      status: computeGiftCodeStatus(data, nowEpochMs),
      createdAtEpochMs: asPositiveNumber(data.createdAtEpochMs) ?? 0,
    }))
    .sort((a, b) => b.createdAtEpochMs - a.createdAtEpochMs);
  return { httpStatus: 200, body: { ok: true, codes } };
}

export async function setGiftCodeActiveAdmin(params: {
  actorId: string;
  codeHashOrRawCode: string;
  active: boolean;
  db: FirestoreClient;
  nowEpochMs?: number;
}): Promise<RewardOutcome> {
  const { actorId, codeHashOrRawCode, active, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();
  const trimmed = codeHashOrRawCode.trim();
  const isHexHash = /^[a-f0-9]{64}$/i.test(trimmed);
  const codeHash = isHexHash ? trimmed.toLowerCase() : await sha256Hex(normalizeGiftCode(trimmed) ?? trimmed.toUpperCase());

  const existing = await db.getDocument(redeemCodePath(codeHash));
  if (!existing) {
    return {
      httpStatus: 404,
      body: { ok: false, error: "GIFT_CODE_NOT_FOUND", message: "Gift code not found." },
    };
  }
  const nextStatus = active ? "active" : "revoked";
  await db.setDocument(redeemCodePath(codeHash), {
    ...existing,
    active,
    status: nextStatus,
    revoked: !active,
    revokedAtEpochMs: active ? null : nowEpochMs,
    updatedAtEpochMs: nowEpochMs,
    updatedBy: actorId,
  });
  await appendAuditLog(db, {
    action: active ? "gift_code_enabled" : "gift_code_revoked",
    actorId,
    source: "gift_code",
    status: nextStatus,
    detail: `hash=${codeHash.slice(0, 12)}`,
    nowEpochMs,
  });
  return { httpStatus: 200, body: { ok: true, codeHash, active, status: nextStatus } };
}

/**
 * Validates and redeems a gift code strictly server-side.
 * Enforces expiration, active status, single-use/max-uses limits via optimistic concurrency,
 * and strict per-user idempotency via atomic claim document creation.
 */
export async function redeemGiftCode(params: {
  uid: string;
  rawCode: unknown;
  env: PayPalWebhookEnv;
  db: FirestoreClient;
  nowEpochMs?: number;
}): Promise<RewardOutcome> {
  const { uid, rawCode, env, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();

  if (!isValidFirestoreId(uid)) {
    return {
      httpStatus: 400,
      body: { ok: false, error: "INVALID_FIREBASE_UID", message: "Invalid account session. Please sign in again." },
    };
  }
  const code = normalizeGiftCode(rawCode);
  if (!code) {
    return {
      httpStatus: 400,
      body: { ok: false, error: "INVALID_GIFT_CODE", message: "Please enter a valid gift code." },
    };
  }

  const codeHash = await sha256Hex(code);
  const codePath = redeemCodePath(codeHash);
  const claimPath = redeemClaimPath(codeHash, uid);

  // Quick validation before claiming.
  const initialDoc = db.getDocumentWithMeta
    ? await db.getDocumentWithMeta(codePath)
    : await db.getDocument(codePath).then((d) => (d ? { data: d, updateTime: null } : null));

  if (!initialDoc) {
    return {
      httpStatus: 404,
      body: { ok: false, error: "GIFT_CODE_NOT_FOUND", message: "Gift code not found. Please check the code and try again." },
    };
  }

  const initialData = initialDoc.data;
  if (isGiftCodeRevoked(initialData)) {
    return {
      httpStatus: 400,
      body: { ok: false, error: "GIFT_CODE_REVOKED", message: "This gift code has been revoked and can no longer be redeemed." },
    };
  }
  const codeExpiresAt = asPositiveNumber(initialData.expiresAtEpochMs);
  if (codeExpiresAt !== null && nowEpochMs >= codeExpiresAt) {
    return {
      httpStatus: 400,
      body: { ok: false, error: "GIFT_CODE_EXPIRED", message: "This gift code has expired." },
    };
  }
  const durationMs = asPositiveNumber(initialData.durationMs) ?? 0;
  if (durationMs <= 0 || durationMs > MAX_REDEEM_DURATION_MS) {
    return {
      httpStatus: 400,
      body: { ok: false, error: "INVALID_GIFT_CODE_CONFIG", message: "This gift code has an invalid duration configuration." },
    };
  }
  const maxUses = asPositiveNumber(initialData.maxUses) ?? 1;
  const initialUsed = typeof initialData.usedCount === "number" ? initialData.usedCount : 0;
  if (initialUsed >= maxUses) {
    const isExhausted = maxUses > 1;
    return {
      httpStatus: 409,
      body: {
        ok: false,
        error: isExhausted ? "GIFT_CODE_EXHAUSTED" : "GIFT_CODE_ALREADY_USED",
        message: isExhausted
          ? "This gift code has reached its redemption limit."
          : "This gift code has already been used.",
      },
    };
  }

  // Atomic per-user claim (prevents duplicate redemption by the same account).
  const claimed = await db.createDocumentIfAbsent(claimPath, {
    uid,
    codeHash,
    status: "pending",
    claimedAtEpochMs: nowEpochMs,
  });
  if (!claimed) {
    return {
      httpStatus: 409,
      body: {
        ok: false,
        error: "CODE_ALREADY_REDEEMED_BY_USER",
        message: "You have already redeemed this gift code.",
      },
    };
  }

  // Optimistic-concurrency increment of `usedCount` (safe across concurrent redemptions).
  let committed = false;
  let finalLabel = typeof initialData.label === "string" ? initialData.label : "Studio PRO Gift Code";
  let finalDurationMs = durationMs;

  try {
    for (let attempt = 0; attempt < MAX_CONCURRENT_REDEEM_RETRIES; attempt++) {
      const snap = attempt === 0
        ? initialDoc
        : db.getDocumentWithMeta
          ? await db.getDocumentWithMeta(codePath)
          : await db.getDocument(codePath).then((d) => (d ? { data: d, updateTime: null } : null));

      if (!snap) {
        await db.deleteDocument(claimPath).catch(() => {});
        return { httpStatus: 404, body: { ok: false, error: "GIFT_CODE_NOT_FOUND", message: "Gift code not found." } };
      }
      if (isGiftCodeRevoked(snap.data)) {
        await db.deleteDocument(claimPath).catch(() => {});
        return {
          httpStatus: 400,
          body: { ok: false, error: "GIFT_CODE_REVOKED", message: "This gift code has been revoked and can no longer be redeemed." },
        };
      }
      const exp = asPositiveNumber(snap.data.expiresAtEpochMs);
      if (exp !== null && nowEpochMs >= exp) {
        await db.deleteDocument(claimPath).catch(() => {});
        return { httpStatus: 400, body: { ok: false, error: "GIFT_CODE_EXPIRED", message: "This gift code has expired." } };
      }
      const used = typeof snap.data.usedCount === "number" ? snap.data.usedCount : 0;
      const limit = asPositiveNumber(snap.data.maxUses) ?? 1;
      if (used >= limit) {
        await db.deleteDocument(claimPath).catch(() => {});
        const isExhausted = limit > 1;
        return {
          httpStatus: 409,
          body: {
            ok: false,
            error: isExhausted ? "GIFT_CODE_EXHAUSTED" : "GIFT_CODE_ALREADY_USED",
            message: isExhausted
              ? "This gift code has reached its redemption limit."
              : "This gift code has already been used.",
          },
        };
      }

      finalLabel = typeof snap.data.label === "string" ? snap.data.label : finalLabel;
      finalDurationMs = asPositiveNumber(snap.data.durationMs) ?? finalDurationMs;

      const updatedData = {
        ...snap.data,
        usedCount: used + 1,
        lastRedeemedAtEpochMs: nowEpochMs,
        updatedAtEpochMs: nowEpochMs,
      };

      if (db.updateDocumentIfUnchanged) {
        const ok = await db.updateDocumentIfUnchanged(codePath, updatedData, snap.updateTime);
        if (ok) {
          committed = true;
          break;
        }
      } else {
        await db.setDocument(codePath, updatedData);
        committed = true;
        break;
      }
    }
  } catch (err) {
    if (!committed) {
      await db.deleteDocument(claimPath).catch(() => {});
    }
    throw err;
  }

  if (!committed) {
    await db.deleteDocument(claimPath).catch(() => {});
    return {
      httpStatus: 409,
      body: { ok: false, error: "GIFT_CODE_CONTENTION", message: "Please try redeeming this code again." },
    };
  }

  // Finalize claim and extend user's gift-code reward window without touching paid/admin/founder state.
  const existingSummary = await db.getDocument(rewardSummaryPath(uid));
  const existingRedeemExpiry = asPositiveNumber(existingSummary?.redeemExpiresAtEpochMs);
  const existingRedeemStart = asPositiveNumber(existingSummary?.redeemStartedAtEpochMs);
  const baseStart = existingRedeemExpiry && existingRedeemExpiry > nowEpochMs ? existingRedeemExpiry : nowEpochMs;
  const newRedeemExpiresAt = baseStart + finalDurationMs;
  const nextCount = (typeof existingSummary?.redeemCount === "number" ? existingSummary.redeemCount : 0) + 1;

  await db.setDocument(claimPath, {
    uid,
    codeHash,
    status: "redeemed",
    durationMs: finalDurationMs,
    expiresAtEpochMs: newRedeemExpiresAt,
    redeemedAtEpochMs: nowEpochMs,
  });

  await db.setDocument(rewardSummaryPath(uid), {
    ...(existingSummary ?? {}),
    uid,
    redeemStartedAtEpochMs: existingRedeemStart && existingRedeemExpiry && existingRedeemExpiry > nowEpochMs ? existingRedeemStart : nowEpochMs,
    redeemExpiresAtEpochMs: newRedeemExpiresAt,
    redeemLastLabel: finalLabel,
    redeemLastDurationMs: finalDurationMs,
    redeemCount: nextCount,
    updatedAtEpochMs: nowEpochMs,
  });

  await db.setDocument(rewardItemPath(uid, `redeem_${codeHash.slice(0, 12)}`), {
    uid,
    rewardId: `redeem_${codeHash.slice(0, 12)}`,
    source: "gift_code",
    label: finalLabel,
    status: "active",
    durationMs: finalDurationMs,
    startedAtEpochMs: nowEpochMs,
    expiresAtEpochMs: newRedeemExpiresAt,
    recordedAtEpochMs: nowEpochMs,
  });

  const { entitlement } = await recomputeAndPersistUnifiedEntitlement({ uid, env, db, nowEpochMs, persist: true });

  await appendAuditLog(db, {
    action: "gift_code_redeemed",
    uid,
    source: "gift_code",
    status: "redeemed",
    detail: `hash=${codeHash.slice(0, 12)}`,
    durationMs: finalDurationMs,
    expiresAtEpochMs: newRedeemExpiresAt,
    nowEpochMs,
  });

  return {
    httpStatus: 200,
    body: {
      ok: true,
      redeemed: true,
      label: finalLabel,
      durationMs: finalDurationMs,
      expiresAtEpochMs: newRedeemExpiresAt,
      message: `Gift code redeemed! Studio PRO extended by ${formatDurationShort(finalDurationMs)}.`,
      entitlement,
    },
  };
}

function formatDurationShort(durationMs: number): string {
  const totalHours = Math.round(durationMs / (60 * 60 * 1000));
  if (totalHours >= 24 && totalHours % 24 === 0) {
    const days = totalHours / 24;
    return days === 1 ? "1 day" : `${days} days`;
  }
  return totalHours === 1 ? "1 hour" : `${totalHours} hours`;
}

/**
 * Returns the complete unified entitlement + rewards status for both Android and website clients.
 */
export async function buildRewardsStatus(params: {
  uid: string;
  env: PayPalWebhookEnv;
  db: FirestoreClient;
  nowEpochMs?: number;
  accountCreatedAtEpochMs?: number | null;
  baseUrl?: string;
}): Promise<{
  ok: true;
  serverTimeEpochMs: number;
  entitlement: EntitlementDocument;
  rewards: ActiveRewardSnapshot;
}> {
  const { uid, env, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();
  const baseUrl = (params.baseUrl?.trim() || OFFICIAL_WEBSITE_URL).replace(/\/+$/, "");

  const resolved = await recomputeAndPersistUnifiedEntitlement({
    uid,
    env,
    db,
    nowEpochMs,
    persist: false,
  });

  // Ensure every registered user has a unique referral code & shareable invitation link.
  const referralIdentity = await getOrCreateReferralProfile({
    uid,
    baseUrl,
    db,
    nowEpochMs,
  });

  const welcomeStarted = asPositiveNumber(resolved.welcomeDoc?.startedAtEpochMs);
  const welcomeExpires = asPositiveNumber(resolved.welcomeDoc?.expiresAtEpochMs);
  const welcomeClaimed = resolved.welcomeDoc !== null;
  const welcomeActive = welcomeExpires !== null && welcomeExpires > nowEpochMs;
  const welcomeEligible = !welcomeClaimed && isNewAccountEligible(params.accountCreatedAtEpochMs, nowEpochMs);

  const referralStarted = asPositiveNumber(resolved.referralClaim?.startedAtEpochMs);
  const referralExpires = asPositiveNumber(resolved.referralClaim?.expiresAtEpochMs);
  const referralClaimed = resolved.referralClaim !== null;
  const referralActive = referralExpires !== null && referralExpires > nowEpochMs;

  const redeemExpires = asPositiveNumber(resolved.rewardSummary?.redeemExpiresAtEpochMs);
  const redeemActive = redeemExpires !== null && redeemExpires > nowEpochMs;

  return {
    ok: true,
    serverTimeEpochMs: nowEpochMs,
    entitlement: resolved.entitlement,
    rewards: {
      welcome: {
        claimed: welcomeClaimed,
        active: welcomeActive,
        status: welcomeClaimed
          ? (welcomeActive ? "active" : "expired")
          : welcomeEligible
            ? "eligible"
            : "ineligible_existing_account",
        startedAtEpochMs: welcomeStarted,
        expiresAtEpochMs: welcomeExpires,
        remainingMs: welcomeExpires ? Math.max(0, welcomeExpires - nowEpochMs) : 0,
        durationMs: WELCOME_DURATION_MS,
      },
      referral: {
        referralCode: referralIdentity.referralCode,
        inviteLink: referralIdentity.inviteLink,
        appInviteLink: referralIdentity.appInviteLink,
        invitedRewardClaimed: referralClaimed,
        invitedRewardActive: referralActive,
        startedAtEpochMs: referralStarted,
        expiresAtEpochMs: referralExpires,
        remainingMs: referralExpires ? Math.max(0, referralExpires - nowEpochMs) : 0,
        durationMs: REFERRAL_DURATION_MS,
      },
      redeem: {
        active: redeemActive,
        expiresAtEpochMs: redeemExpires,
        remainingMs: redeemExpires ? Math.max(0, redeemExpires - nowEpochMs) : 0,
        lastLabel: typeof resolved.rewardSummary?.redeemLastLabel === "string"
          ? resolved.rewardSummary.redeemLastLabel
          : null,
        lastDurationMs: asPositiveNumber(resolved.rewardSummary?.redeemLastDurationMs),
        totalRedeemedCount: typeof resolved.rewardSummary?.redeemCount === "number"
          ? resolved.rewardSummary.redeemCount
          : 0,
      },
      activeSources: resolved.activeSources,
      billingActive: resolved.billingActive,
      billingSource: resolved.billingSource,
      officialProUrl: OFFICIAL_PRO_URL,
    },
  };
}
