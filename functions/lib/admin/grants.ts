import {
  type FirestoreClient,
  adminGrantPath,
  adminStatePath,
  entitlementPath,
  isValidFirestoreId,
  parseStoredEntitlement,
  sanitizeDocId,
} from "../paypal/firestore";
import { recomputeAndPersistUnifiedEntitlement } from "../rewards/engine";
import type {
  EntitlementDocument,
  PayPalWebhookEnv,
} from "../paypal/types";

export type AdminEntitlementAction = "grant" | "revoke";
export type AdminAccessType = "temporary" | "lifetime";

export interface AdminGrantRequest {
  uid: string;
  action: AdminEntitlementAction;
  accessType?: AdminAccessType;
  expiresAtEpochMs?: number | null;
  durationDays?: number;
  reason?: string;
}

export interface AdminAuthIdentity {
  actorId: string;
  method: "admin_secret" | "firebase_id_token";
}

export interface AdminGrantOutcome {
  httpStatus: number;
  body: Record<string, unknown>;
}

const MAX_TEMP_DURATION_MS = 10 * 365 * 24 * 60 * 60 * 1000; // 10 years safety cap

function parseCsvAllowlist(raw: string | undefined): Set<string> {
  const set = new Set<string>();
  if (!raw || !raw.trim()) return set;
  for (const part of raw.split(",")) {
    const clean = part.trim();
    if (clean) set.add(clean);
  }
  return set;
}

function constantTimeEquals(a: string, b: string): boolean {
  if (a.length !== b.length || a.length === 0) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

/**
 * Authorizes an Admin Panel request strictly server-side using either:
 *  1. `ADMIN_API_SECRET` (constant-time Bearer comparison for server-to-server website calls), OR
 *  2. A verified Firebase ID token whose UID or verified email is in `ADMIN_UIDS` / `ADMIN_EMAILS`.
 * Fails closed when no admin auth mechanism is configured.
 */
export async function authorizeAdminRequest(params: {
  authHeader: string | null;
  env: PayPalWebhookEnv;
  fetchImpl?: typeof fetch;
}): Promise<{ ok: true; identity: AdminAuthIdentity } | { ok: false; status: number; error: string }> {
  const { authHeader, env } = params;
  const fetchImpl = params.fetchImpl ?? fetch;

  const adminSecret = env.ADMIN_API_SECRET?.trim() ?? "";
  const adminUids = parseCsvAllowlist(env.ADMIN_UIDS);
  const adminEmails = new Set(Array.from(parseCsvAllowlist(env.ADMIN_EMAILS)).map((e) => e.toLowerCase()));
  const webApiKey = env.FIREBASE_WEB_API_KEY?.trim() ?? "";

  if (!adminSecret && (adminUids.size === 0 && adminEmails.size === 0 || !webApiKey)) {
    return { ok: false, status: 500, error: "ADMIN_AUTH_NOT_CONFIGURED" };
  }

  if (!authHeader || !authHeader.startsWith("Bearer ")) {
    return { ok: false, status: 401, error: "MISSING_ADMIN_AUTH" };
  }
  const token = authHeader.slice("Bearer ".length).trim();
  if (!token) {
    return { ok: false, status: 401, error: "EMPTY_ADMIN_AUTH" };
  }

  // Option 1: Server-to-server secret (constant-time compare).
  if (adminSecret && constantTimeEquals(token, adminSecret)) {
    return { ok: true, identity: { actorId: "admin_panel_server", method: "admin_secret" } };
  }

  // Option 2: Verify Firebase ID token via Google Identity Toolkit and check admin allowlist.
  if (webApiKey && (adminUids.size > 0 || adminEmails.size > 0)) {
    try {
      const lookupRes = await fetchImpl(
        `https://identitytoolkit.googleapis.com/v1/accounts:lookup?key=${encodeURIComponent(webApiKey)}`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ idToken: token }),
        },
      );
      if (!lookupRes.ok) {
        return { ok: false, status: 401, error: "INVALID_ID_TOKEN" };
      }
      const data = (await lookupRes.json().catch(() => null)) as {
        users?: Array<{ localId?: string; email?: string; emailVerified?: boolean; disabled?: boolean }>;
      } | null;
      const user = data?.users?.[0];
      if (!user || !user.localId || user.disabled) {
        return { ok: false, status: 401, error: "INVALID_ADMIN_ACCOUNT" };
      }
      const uidAllowed = adminUids.has(user.localId);
      const emailAllowed = Boolean(user.email && user.emailVerified && adminEmails.has(user.email.trim().toLowerCase()));
      if (!uidAllowed && !emailAllowed) {
        return { ok: false, status: 403, error: "FORBIDDEN_NOT_ADMIN" };
      }
      return { ok: true, identity: { actorId: sanitizeDocId(user.localId), method: "firebase_id_token" } };
    } catch {
      return { ok: false, status: 503, error: "AUTH_VERIFICATION_UNAVAILABLE" };
    }
  }

  return { ok: false, status: 401, error: "INVALID_ADMIN_AUTH" };
}

export function validateAdminGrantRequest(payload: unknown): { ok: true; req: AdminGrantRequest } | { ok: false; error: string } {
  if (!payload || typeof payload !== "object" || Array.isArray(payload)) {
    return { ok: false, error: "INVALID_REQUEST_BODY" };
  }
  const raw = payload as Record<string, unknown>;
  const uid = typeof raw.uid === "string" ? raw.uid.trim() : "";
  if (!isValidFirestoreId(uid)) {
    return { ok: false, error: "INVALID_FIREBASE_UID" };
  }
  const action = raw.action;
  if (action !== "grant" && action !== "revoke") {
    return { ok: false, error: "INVALID_ACTION" };
  }

  const reason = typeof raw.reason === "string" ? raw.reason.trim().slice(0, 240) : undefined;

  if (action === "revoke") {
    return { ok: true, req: { uid, action: "revoke", reason } };
  }

  const accessType = raw.accessType;
  if (accessType !== "lifetime" && accessType !== "temporary") {
    return { ok: false, error: "INVALID_ACCESS_TYPE" };
  }

  if (accessType === "lifetime") {
    return {
      ok: true,
      req: { uid, action: "grant", accessType: "lifetime", expiresAtEpochMs: null, reason },
    };
  }

  const rawExpires = raw.expiresAtEpochMs;
  const rawDays = raw.durationDays;
  const expiresAtEpochMs = typeof rawExpires === "number" && Number.isFinite(rawExpires)
    ? Math.trunc(rawExpires)
    : undefined;
  const durationDays = typeof rawDays === "number" && Number.isFinite(rawDays)
    ? rawDays
    : undefined;

  if (expiresAtEpochMs === undefined && durationDays === undefined) {
    return { ok: false, error: "MISSING_EXPIRATION_FOR_TEMPORARY_PRO" };
  }

  return {
    ok: true,
    req: { uid, action: "grant", accessType: "temporary", expiresAtEpochMs, durationDays, reason },
  };
}

/**
 * Applies a server-authorized Studio PRO admin grant or revocation to Firestore:
 * - Writes strictly under the target Firebase UID (`/users/{uid}/private/entitlement`)
 *   so the Android app updates immediately via real-time snapshot listener.
 * - Uses `source: "admin"` and `accessType: "lifetime" | "temporary"`.
 * - Records an independent audit entry under `/users/{uid}/private/adminGrants/items/{grantId}`
 *   so manual admin grants remain strictly separate from PayPal/Play billing records.
 * - Never downgrades permanent `FOUNDER_PRO` entitlements.
 */
export async function applyAdminEntitlementChange(params: {
  req: AdminGrantRequest;
  actor: AdminAuthIdentity;
  env: PayPalWebhookEnv;
  db: FirestoreClient;
  nowEpochMs?: number;
}): Promise<AdminGrantOutcome> {
  const { req, actor, env, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();
  const existing = parseStoredEntitlement(await db.getDocument(entitlementPath(req.uid)));
  const founderUids = parseCsvAllowlist(env.FOUNDER_PRO_UIDS);
  const isFounderProtected = founderUids.has(req.uid) ||
    (existing?.tier === "FOUNDER_PRO" && existing.source === "founder_grant" && existing.serverVerified);

  const grantId = sanitizeDocId(`adm_${req.action}_${nowEpochMs}_${Math.random().toString(36).slice(2, 8)}`);

  if (req.action === "revoke") {
    if (isFounderProtected) {
      return {
        httpStatus: 409,
        body: { ok: false, error: "CANNOT_REVOKE_FOUNDER_PRO", uid: req.uid },
      };
    }

    const revokedDoc: EntitlementDocument = {
      uid: req.uid,
      tier: "FREE",
      status: "revoked",
      accessType: existing?.accessType === "lifetime" ? "lifetime" : "temporary",
      productId: "studio_pro_admin_revoked",
      startedAtEpochMs: existing?.startedAtEpochMs ?? nowEpochMs,
      expiresAtEpochMs: nowEpochMs,
      transactionId: grantId,
      isAutoRenewing: false,
      verifiedAtEpochMs: nowEpochMs,
      source: "admin",
      grantedBy: actor.actorId,
      serverVerified: true,
      isPro: false,
      permanent: false,
      plan: "free",
      provider: "admin",
      subscriptionStatus: "revoked",
    };

    await db.setDocument(adminStatePath(req.uid), revokedDoc as unknown as Record<string, unknown>);
    await db.setDocument(entitlementPath(req.uid), revokedDoc as unknown as Record<string, unknown>);
    await db.setDocument(adminGrantPath(req.uid, grantId), {
      uid: req.uid,
      grantId,
      action: "revoke",
      tier: "FREE",
      status: "revoked",
      expiresAtEpochMs: nowEpochMs,
      grantedBy: actor.actorId,
      reason: req.reason ?? "",
      recordedAtEpochMs: nowEpochMs,
      source: "admin",
    });

    return {
      httpStatus: 200,
      body: {
        ok: true,
        uid: req.uid,
        action: "revoke",
        tier: "FREE",
        status: "revoked",
        source: "admin",
        grantId,
      },
    };
  }

  // Grant action (Lifetime PRO or Temporary PRO)
  const accessType: AdminAccessType = req.accessType === "lifetime" ? "lifetime" : "temporary";
  let expiresAtEpochMs: number | null = null;

  if (accessType === "temporary") {
    const computedExpiry = req.expiresAtEpochMs !== undefined && req.expiresAtEpochMs !== null
      ? req.expiresAtEpochMs
      : nowEpochMs + Math.round((req.durationDays ?? 0) * 24 * 60 * 60 * 1000);

    if (!Number.isFinite(computedExpiry) || computedExpiry <= nowEpochMs) {
      return {
        httpStatus: 400,
        body: { ok: false, error: "EXPIRATION_MUST_BE_IN_FUTURE" },
      };
    }
    if (computedExpiry - nowEpochMs > MAX_TEMP_DURATION_MS) {
      return {
        httpStatus: 400,
        body: { ok: false, error: "TEMPORARY_DURATION_EXCEEDS_MAX" },
      };
    }
    expiresAtEpochMs = Math.trunc(computedExpiry);
  }

  const nextDoc: EntitlementDocument = {
    uid: req.uid,
    tier: "PRO",
    status: "active",
    accessType,
    productId: accessType === "lifetime" ? "studio_pro_admin_lifetime" : "studio_pro_admin_temporary",
    startedAtEpochMs: nowEpochMs,
    expiresAtEpochMs,
    transactionId: grantId,
    isAutoRenewing: false,
    verifiedAtEpochMs: nowEpochMs,
    source: "admin",
    grantedBy: actor.actorId,
    serverVerified: true,
    isPro: true,
    permanent: accessType === "lifetime",
    plan: accessType === "lifetime" ? "permanent" : "temporary",
    provider: "admin",
    subscriptionStatus: "active",
  };

  await db.setDocument(adminStatePath(req.uid), nextDoc as unknown as Record<string, unknown>);
  await recomputeAndPersistUnifiedEntitlement({
    uid: req.uid,
    env,
    db,
    nowEpochMs,
    persist: true,
    adminOverride: nextDoc,
  });
  await db.setDocument(adminGrantPath(req.uid, grantId), {
    uid: req.uid,
    grantId,
    action: "grant",
    accessType,
    tier: "PRO",
    status: "active",
    expiresAtEpochMs,
    grantedBy: actor.actorId,
    reason: req.reason ?? "",
    recordedAtEpochMs: nowEpochMs,
    source: "admin",
  });

  return {
    httpStatus: 200,
    body: {
      ok: true,
      uid: req.uid,
      action: "grant",
      tier: "PRO",
      status: "active",
      accessType,
      expiresAtEpochMs,
      source: "admin",
      grantId,
    },
  };
}
