import {
  type FirestoreClient,
  isValidFirestoreId,
} from "../paypal/firestore";
import type {
  EntitlementDocument,
  EntitlementSource,
  EntitlementStatus,
  PayPalWebhookEnv,
  SubscriptionTier,
} from "../paypal/types";
import { recomputeAndPersistUnifiedEntitlement } from "../rewards/engine";

const ACTIVE_STATUSES = new Set<string>(["active", "trialing", "grace", "canceled"]);

function parseCsvAllowlist(raw: string | undefined): Set<string> {
  const out = new Set<string>();
  if (!raw || !raw.trim()) return out;
  for (const part of raw.split(",")) {
    const clean = part.trim();
    if (clean) out.add(clean);
  }
  return out;
}

export function isEntitlementActive(
  doc: EntitlementDocument | null,
  expectedUid: string,
  nowEpochMs: number,
): boolean {
  if (!doc || doc.uid !== expectedUid) return false;
  if (!doc.serverVerified) return false;
  if (doc.tier !== "PRO" && doc.tier !== "FOUNDER_PRO") return false;
  const status = String(doc.status || "").toLowerCase();
  if (!ACTIVE_STATUSES.has(status)) return false;

  const source = String(doc.source || "").toLowerCase();
  if (doc.tier === "FOUNDER_PRO") {
    return source === "founder_grant";
  }

  // Manual permanent grant from Firestore / Admin Panel (no PayPal ID or expiration required).
  if (source === "manual") {
    if (doc.permanent) {
      return doc.isPro === true && status === "active";
    }
    if (doc.isPro !== true) return false;
    return typeof doc.expiresAtEpochMs === "number" && doc.expiresAtEpochMs > nowEpochMs;
  }

  // Lifetime admin grant.
  if (
    (source === "admin" || source === "admin_grant") &&
    (doc.accessType === "lifetime" || doc.permanent)
  ) {
    return true;
  }

  // Reward grants (welcome 7d, referral 24h, gift code) MUST have a valid future expiration timestamp.
  if (
    source === "welcome_reward" ||
    source === "referral_reward" ||
    source === "gift_code"
  ) {
    return typeof doc.expiresAtEpochMs === "number" && doc.expiresAtEpochMs > nowEpochMs;
  }

  // Temporary grant MUST have a valid future expiration timestamp.
  if (doc.accessType === "temporary") {
    return typeof doc.expiresAtEpochMs === "number" && doc.expiresAtEpochMs > nowEpochMs;
  }

  if (typeof doc.expiresAtEpochMs === "number" && doc.expiresAtEpochMs > 0 && nowEpochMs > doc.expiresAtEpochMs) {
    return false;
  }

  // Google Play and PayPal active subscriptions.
  return (
    source === "play_billing_server" ||
    source === "paypal_server" ||
    source === "admin" ||
    source === "admin_grant"
  );
}

function docTimestampMs(doc: EntitlementDocument): number {
  return Math.max(
    doc.verifiedAtEpochMs || 0,
    doc.lastEventTimeMs || 0,
    doc.startedAtEpochMs || 0,
  );
}

function isPermanentDoc(doc: EntitlementDocument): boolean {
  const source = String(doc.source || "").toLowerCase();
  if (doc.tier === "FOUNDER_PRO" && source === "founder_grant") return true;
  if (source === "manual" && doc.permanent && doc.isPro === true && doc.status === "active") return true;
  if ((source === "admin" || source === "admin_grant") && (doc.accessType === "lifetime" || doc.permanent)) {
    return true;
  }
  return false;
}

/**
 * Resolves the authoritative Studio PRO entitlement across BOTH:
 *  - `/users/{uid}/private/entitlement` (PayPal, Play Billing, Admin API, Founder)
 *  - `/users/{uid}` (manual/permanent grants written directly on root user doc)
 */
export function resolveEffectiveEntitlementDoc(
  expectedUid: string,
  privateDoc: EntitlementDocument | null,
  userDoc: EntitlementDocument | null,
  nowEpochMs: number,
): EntitlementDocument {
  const priv = privateDoc && privateDoc.uid === expectedUid ? privateDoc : null;
  const user = userDoc && userDoc.uid === expectedUid ? userDoc : null;

  const freeDoc: EntitlementDocument = {
    uid: expectedUid,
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
    provider: "none",
    subscriptionStatus: "none",
    paypalSubscriptionId: null,
  };

  if (!priv && !user) return freeDoc;
  if (!priv) return normalizeFinalDoc(user!, expectedUid, nowEpochMs);
  if (!user) return normalizeFinalDoc(priv, expectedUid, nowEpochMs);

  const privActive = isEntitlementActive(priv, expectedUid, nowEpochMs);
  const userActive = isEntitlementActive(user, expectedUid, nowEpochMs);

  if (privActive && userActive) {
    if (priv.tier === "FOUNDER_PRO") return normalizeFinalDoc(priv, expectedUid, nowEpochMs);
    if (user.tier === "FOUNDER_PRO") return normalizeFinalDoc(user, expectedUid, nowEpochMs);
    if (isPermanentDoc(priv) && !isPermanentDoc(user)) return normalizeFinalDoc(priv, expectedUid, nowEpochMs);
    if (isPermanentDoc(user) && !isPermanentDoc(priv)) return normalizeFinalDoc(user, expectedUid, nowEpochMs);
    return normalizeFinalDoc(docTimestampMs(user) > docTimestampMs(priv) ? user : priv, expectedUid, nowEpochMs);
  }

  if (privActive && !userActive) {
    const userRevoked = user.status === "revoked" && docTimestampMs(user) > docTimestampMs(priv);
    return normalizeFinalDoc(userRevoked ? user : priv, expectedUid, nowEpochMs);
  }

  if (!privActive && userActive) {
    const privSource = String(priv.source || "").toLowerCase();
    const privAdminRevoked =
      priv.status === "revoked" &&
      (privSource === "admin" || privSource === "admin_grant") &&
      docTimestampMs(priv) > docTimestampMs(user);
    return normalizeFinalDoc(privAdminRevoked ? priv : user, expectedUid, nowEpochMs);
  }

  if (priv.status === "revoked") return normalizeFinalDoc(priv, expectedUid, nowEpochMs);
  if (user.status === "revoked") return normalizeFinalDoc(user, expectedUid, nowEpochMs);
  if (priv.status === "expired") return normalizeFinalDoc(priv, expectedUid, nowEpochMs);
  if (user.status === "expired") return normalizeFinalDoc(user, expectedUid, nowEpochMs);
  return normalizeFinalDoc(priv, expectedUid, nowEpochMs);
}

function normalizeFinalDoc(
  doc: EntitlementDocument,
  expectedUid: string,
  nowEpochMs: number,
): EntitlementDocument {
  const active = isEntitlementActive(doc, expectedUid, nowEpochMs);
  const permanent = active && isPermanentDoc(doc);
  const isExpired =
    !active &&
    !permanent &&
    typeof doc.expiresAtEpochMs === "number" &&
    doc.expiresAtEpochMs > 0 &&
    nowEpochMs > doc.expiresAtEpochMs;

  const status: EntitlementStatus = active
    ? (doc.status || "active")
    : isExpired
      ? "expired"
      : (doc.status || "none");
  const tier: SubscriptionTier = active ? doc.tier : "FREE";
  const source: EntitlementSource = doc.source || "none";

  return {
    ...doc,
    uid: expectedUid,
    tier,
    status,
    subscriptionStatus: status,
    isPro: active,
    permanent,
    expiresAtEpochMs: permanent ? null : doc.expiresAtEpochMs,
    isAutoRenewing: active && !permanent && doc.isAutoRenewing === true,
    source,
    serverVerified: true,
    verifiedAtEpochMs: doc.verifiedAtEpochMs > 0 ? doc.verifiedAtEpochMs : nowEpochMs,
  };
}

/**
 * Verifies a Firebase ID token strictly server-side using Google Identity Toolkit.
 * Never trusts client-supplied UIDs or claims.
 */
export async function verifyFirebaseUserIdToken(params: {
  authHeader: string | null;
  env: PayPalWebhookEnv;
  fetchImpl?: typeof fetch;
}): Promise<
  | {
      ok: true;
      uid: string;
      createdAtEpochMs: number | null;
      email: string | null;
      emailVerified: boolean;
    }
  | { ok: false; status: number; error: string }
> {
  const { authHeader, env } = params;
  const fetchImpl = params.fetchImpl ?? fetch;

  const webApiKey = env.FIREBASE_WEB_API_KEY?.trim() ?? "";
  if (!webApiKey) {
    return { ok: false, status: 500, error: "AUTH_NOT_CONFIGURED" };
  }
  if (!authHeader || !authHeader.startsWith("Bearer ")) {
    return { ok: false, status: 401, error: "MISSING_AUTH_TOKEN" };
  }
  const idToken = authHeader.slice("Bearer ".length).trim();
  if (!idToken) {
    return { ok: false, status: 401, error: "EMPTY_AUTH_TOKEN" };
  }

  try {
    const res = await fetchImpl(
      `https://identitytoolkit.googleapis.com/v1/accounts:lookup?key=${encodeURIComponent(webApiKey)}`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ idToken }),
      },
    );
    if (!res.ok) {
      return { ok: false, status: 401, error: "INVALID_ID_TOKEN" };
    }
    const json = (await res.json().catch(() => null)) as {
      users?: Array<{
        localId?: string;
        disabled?: boolean;
        createdAt?: string | number;
        email?: string;
        emailVerified?: boolean;
      }>;
    } | null;
    const user = json?.users?.[0];
    if (!user || !user.localId || user.disabled || !isValidFirestoreId(user.localId)) {
      return { ok: false, status: 401, error: "INVALID_USER_ACCOUNT" };
    }
    const parsedCreatedAt = user.createdAt !== undefined ? Number(user.createdAt) : NaN;
    const createdAtEpochMs = Number.isFinite(parsedCreatedAt) && parsedCreatedAt > 0
      ? Math.trunc(parsedCreatedAt)
      : null;
    return {
      ok: true,
      uid: user.localId,
      createdAtEpochMs,
      email: typeof user.email === "string" ? user.email.trim() : null,
      emailVerified: user.emailVerified === true,
    };
  } catch {
    return { ok: false, status: 503, error: "AUTH_VERIFICATION_UNAVAILABLE" };
  }
}

export async function readVerifiedEntitlementForUser(params: {
  uid: string;
  env: PayPalWebhookEnv;
  db: FirestoreClient;
  nowEpochMs?: number;
}): Promise<{
  ok: true;
  entitlement: EntitlementDocument;
}> {
  const { uid, env, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();

  const founderUids = parseCsvAllowlist(env.FOUNDER_PRO_UIDS);
  if (founderUids.has(uid)) {
    return {
      ok: true,
      entitlement: {
        uid,
        tier: "FOUNDER_PRO",
        status: "active",
        accessType: "lifetime",
        productId: "studio_pro_founder",
        startedAtEpochMs: nowEpochMs,
        expiresAtEpochMs: null,
        transactionId: `founder_${uid}`,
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
      },
    };
  }

  // Unified read across private entitlement, root user doc, billingState, adminState,
  // welcomeReward, referral claim, and rewardSummary (throws on real Firestore/network failure
  // so caller returns 503 instead of misreporting a FREE tier).
  const { entitlement } = await recomputeAndPersistUnifiedEntitlement({
    uid,
    env,
    db,
    nowEpochMs,
    persist: false,
  });
  return { ok: true, entitlement };
}
