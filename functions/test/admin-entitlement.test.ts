import assert from "node:assert/strict";
import test from "node:test";
import { onRequest as adminOnRequest } from "../api/admin/entitlement";
import {
  applyAdminEntitlementChange,
  authorizeAdminRequest,
  validateAdminGrantRequest,
} from "../lib/admin/grants";
import {
  type FirestoreClient,
  adminGrantPath,
  entitlementPath,
  parseStoredEntitlement,
} from "../lib/paypal/firestore";
import { processVerifiedPayPalEvent } from "../lib/paypal/handlers";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../lib/paypal/types";

class InMemoryFirestore implements FirestoreClient {
  public docs = new Map<string, Record<string, unknown>>();

  async getDocument(path: string): Promise<Record<string, unknown> | null> {
    const found = this.docs.get(path);
    return found ? { ...found } : null;
  }

  async createDocumentIfAbsent(path: string, data: Record<string, unknown>): Promise<boolean> {
    if (this.docs.has(path)) return false;
    this.docs.set(path, { ...data });
    return true;
  }

  async setDocument(path: string, data: Record<string, unknown>): Promise<void> {
    this.docs.set(path, { ...data });
  }

  async deleteDocument(path: string): Promise<void> {
    this.docs.delete(path);
  }
}

const ADMIN_ENV: PayPalWebhookEnv = {
  ADMIN_API_SECRET: "test-admin-secret-value-123456",
  ADMIN_UIDS: "admin_uid_001",
  ADMIN_EMAILS: "owner@example.com",
  FIREBASE_WEB_API_KEY: "test-web-api-key",
  FOUNDER_PRO_UIDS: "founder_uid_001",
};

function makeContext(request: Request, env: PayPalWebhookEnv = ADMIN_ENV): PagesFunctionContext<PayPalWebhookEnv> {
  return {
    request,
    env,
    params: {},
    data: {},
    next: async () => new Response("next", { status: 404 }),
    waitUntil: () => {},
  };
}

test("authorizeAdminRequest fails closed and validates admin secret or Firebase ID token", async () => {
  // Missing config -> 500
  const unconfigured = await authorizeAdminRequest({ authHeader: "Bearer x", env: {} });
  assert.equal(unconfigured.ok, false);
  if (!unconfigured.ok) assert.equal(unconfigured.status, 500);

  // Missing header -> 401
  const missing = await authorizeAdminRequest({ authHeader: null, env: ADMIN_ENV });
  assert.equal(missing.ok, false);
  if (!missing.ok) assert.equal(missing.status, 401);

  // Valid admin secret -> ok
  const secretOk = await authorizeAdminRequest({
    authHeader: `Bearer ${ADMIN_ENV.ADMIN_API_SECRET}`,
    env: ADMIN_ENV,
  });
  assert.equal(secretOk.ok, true);
  if (secretOk.ok) assert.equal(secretOk.identity.method, "admin_secret");

  // Non-admin Firebase user -> 403
  const nonAdmin = await authorizeAdminRequest({
    authHeader: "Bearer user-id-token",
    env: ADMIN_ENV,
    fetchImpl: async () =>
      new Response(JSON.stringify({ users: [{ localId: "regular_uid_9", email: "user@example.com", emailVerified: true }] }), { status: 200 }),
  });
  assert.equal(nonAdmin.ok, false);
  if (!nonAdmin.ok) assert.equal(nonAdmin.status, 403);

  // Authorized admin Firebase UID -> ok
  const adminTokenOk = await authorizeAdminRequest({
    authHeader: "Bearer admin-id-token",
    env: ADMIN_ENV,
    fetchImpl: async () =>
      new Response(JSON.stringify({ users: [{ localId: "admin_uid_001", email: "owner@example.com", emailVerified: true }] }), { status: 200 }),
  });
  assert.equal(adminTokenOk.ok, true);
  if (adminTokenOk.ok) assert.equal(adminTokenOk.identity.actorId, "admin_uid_001");
});

test("POST /api/admin/entitlement enforces method, content-type, auth, and validation", async () => {
  const getRes = await adminOnRequest(makeContext(new Request("https://nova-website-1tg.pages.dev/api/admin/entitlement", { method: "GET" })));
  assert.equal(getRes.status, 405);

  const unauthRes = await adminOnRequest(makeContext(new Request("https://nova-website-1tg.pages.dev/api/admin/entitlement", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ uid: "user_a_1234", action: "grant", accessType: "lifetime" }),
  })));
  assert.equal(unauthRes.status, 401);

  assert.equal(validateAdminGrantRequest({ uid: "../evil", action: "grant", accessType: "lifetime" }).ok, false);
  assert.equal(validateAdminGrantRequest({ uid: "user_a_1234", action: "grant", accessType: "temporary" }).ok, false);
});

test("admin grants support Lifetime PRO, Temporary PRO, UID isolation, revoke, Founder protection, and PayPal separation", async () => {
  const db = new InMemoryFirestore();
  const t0 = Date.parse("2026-12-27T12:00:00Z");
  const uidA = "user_alpha_001";
  const uidB = "user_beta_002";
  const actor = { actorId: "admin_uid_001", method: "firebase_id_token" as const };

  // 1. Grant Lifetime PRO to UID A
  const lifetimeRes = await applyAdminEntitlementChange({
    req: { uid: uidA, action: "grant", accessType: "lifetime", reason: "Owner lifetime grant" },
    actor,
    env: ADMIN_ENV,
    db,
    nowEpochMs: t0,
  });
  assert.equal(lifetimeRes.httpStatus, 200);
  const entA = db.docs.get(entitlementPath(uidA));
  assert.equal(entA?.uid, uidA);
  assert.equal(entA?.tier, "PRO");
  assert.equal(entA?.status, "active");
  assert.equal(entA?.accessType, "lifetime");
  assert.equal(entA?.expiresAtEpochMs, null);
  assert.equal(entA?.source, "admin");
  assert.equal(entA?.serverVerified, true);
  assert.equal(entA?.isPro, true);
  assert.equal(entA?.permanent, true);
  assert.equal(entA?.plan, "permanent");
  assert.equal(entA?.provider, "admin");
  assert.equal(entA?.subscriptionStatus, "active");
  assert.equal(db.docs.has(adminGrantPath(uidA, String(lifetimeRes.body.grantId))), true);

  // 2. Grant Temporary PRO to UID B (isolated from UID A)
  const tempExpiry = t0 + 7 * 24 * 60 * 60 * 1000;
  const tempRes = await applyAdminEntitlementChange({
    req: { uid: uidB, action: "grant", accessType: "temporary", expiresAtEpochMs: tempExpiry },
    actor,
    env: ADMIN_ENV,
    db,
    nowEpochMs: t0,
  });
  assert.equal(tempRes.httpStatus, 200);
  const entB = db.docs.get(entitlementPath(uidB));
  assert.equal(entB?.uid, uidB);
  assert.equal(entB?.tier, "PRO");
  assert.equal(entB?.accessType, "temporary");
  assert.equal(entB?.expiresAtEpochMs, tempExpiry);
  assert.equal(entB?.source, "admin");

  // Past expiry for Temporary PRO is rejected
  const pastTemp = await applyAdminEntitlementChange({
    req: { uid: uidB, action: "grant", accessType: "temporary", expiresAtEpochMs: t0 - 1_000 },
    actor,
    env: ADMIN_ENV,
    db,
    nowEpochMs: t0,
  });
  assert.equal(pastTemp.httpStatus, 400);

  // 3. PayPal lifecycle webhook does NOT overwrite or downgrade active Admin PRO grant
  const paypalCancel = await processVerifiedPayPalEvent({
    env: ADMIN_ENV,
    db,
    nowEpochMs: t0 + 1_000,
    event: {
      id: "WH-EVT-PP-EXPIRE",
      event_type: "BILLING.SUBSCRIPTION.EXPIRED",
      create_time: "2026-12-27T12:00:01Z",
      resource: { id: "I-SUB-ADMIN-SEP", custom_id: uidA },
    },
  });
  assert.equal(paypalCancel.httpStatus, 200);
  assert.equal(paypalCancel.body.preserved, true);
  assert.equal(db.docs.get(entitlementPath(uidA))?.tier, "PRO");
  assert.equal(db.docs.get(entitlementPath(uidA))?.source, "admin");

  // 4. Revoke PRO for UID A locks UID A while leaving UID B untouched
  const revokeRes = await applyAdminEntitlementChange({
    req: { uid: uidA, action: "revoke", reason: "Test revoke" },
    actor,
    env: ADMIN_ENV,
    db,
    nowEpochMs: t0 + 2_000,
  });
  assert.equal(revokeRes.httpStatus, 200);
  assert.equal(db.docs.get(entitlementPath(uidA))?.tier, "FREE");
  assert.equal(db.docs.get(entitlementPath(uidA))?.status, "revoked");
  assert.equal(db.docs.get(entitlementPath(uidB))?.tier, "PRO");

  // 5. FOUNDER PRO cannot be revoked by Admin endpoint
  await db.setDocument(entitlementPath("founder_uid_001"), {
    uid: "founder_uid_001",
    tier: "FOUNDER_PRO",
    status: "active",
    source: "founder_grant",
    serverVerified: true,
    verifiedAtEpochMs: t0,
  });
  const founderRevoke = await applyAdminEntitlementChange({
    req: { uid: "founder_uid_001", action: "revoke" },
    actor,
    env: ADMIN_ENV,
    db,
    nowEpochMs: t0 + 3_000,
  });
  assert.equal(founderRevoke.httpStatus, 409);
  assert.equal(db.docs.get(entitlementPath("founder_uid_001"))?.tier, "FOUNDER_PRO");

  // 6. Manual permanent Firestore grant parses accurately and is protected from PayPal downgrades
  const manualUid = "manual_perm_uid_001";
  const manualDoc = {
    uid: manualUid,
    isPro: true,
    permanent: true,
    plan: "permanent",
    provider: "manual",
    subscriptionStatus: "active",
    expiresAtEpochMs: null,
    paypalSubscriptionId: null,
  };
  const parsedManual = parseStoredEntitlement(manualDoc);
  assert.equal(parsedManual?.tier, "PRO");
  assert.equal(parsedManual?.status, "active");
  assert.equal(parsedManual?.source, "manual");
  assert.equal(parsedManual?.accessType, "lifetime");
  assert.equal(parsedManual?.expiresAtEpochMs, null);
  assert.equal(parsedManual?.serverVerified, true);
  assert.equal(parsedManual?.isPro, true);
  assert.equal(parsedManual?.permanent, true);

  await db.setDocument(entitlementPath(manualUid), manualDoc);
  const paypalOverManual = await processVerifiedPayPalEvent({
    env: ADMIN_ENV,
    db,
    nowEpochMs: t0 + 4_000,
    event: {
      id: "WH-EVT-PP-MANUAL",
      event_type: "BILLING.SUBSCRIPTION.CANCELLED",
      create_time: "2026-12-27T12:00:04Z",
      resource: { id: "I-SUB-MANUAL-SEP", custom_id: manualUid },
    },
  });
  assert.equal(paypalOverManual.httpStatus, 200);
  assert.equal(paypalOverManual.body.preserved, true);
  assert.equal(db.docs.get(entitlementPath(manualUid))?.isPro, true);

  // 7. PayPal active subscription writes unified schema fields
  const ppUid = "paypal_active_uid_001";
  const ppActivated = await processVerifiedPayPalEvent({
    env: ADMIN_ENV,
    db,
    nowEpochMs: t0 + 5_000,
    event: {
      id: "WH-EVT-PP-ACTIVE",
      event_type: "BILLING.SUBSCRIPTION.ACTIVATED",
      create_time: "2026-12-27T12:00:05Z",
      resource: {
        id: "I-SUB-ACTIVE-001",
        custom_id: ppUid,
        plan_id: "P-TEST-MONTHLY",
        billing_info: {
          next_billing_time: "2027-01-27T12:00:05Z",
        },
      },
    },
  });
  assert.equal(ppActivated.httpStatus, 200);
  const ppEnt = db.docs.get(entitlementPath(ppUid));
  assert.equal(ppEnt?.tier, "PRO");
  assert.equal(ppEnt?.status, "active");
  assert.equal(ppEnt?.source, "paypal_server");
  assert.equal(ppEnt?.isPro, true);
  assert.equal(ppEnt?.permanent, false);
  assert.equal(ppEnt?.provider, "paypal");
  assert.equal(ppEnt?.subscriptionStatus, "active");
  assert.equal(ppEnt?.paypalSubscriptionId, "I-SUB-ACTIVE-001");

  // 8. Alias normalization handles Google Play & PayPal provider variants
  const parsedPlayAlias = parseStoredEntitlement({
    uid: "play_alias_uid",
    tier: "PRO",
    status: "active",
    provider: "google_play",
    serverVerified: true,
    verifiedAtEpochMs: t0,
    expiresAtEpochMs: t0 + 86_400_000,
  });
  assert.equal(parsedPlayAlias?.source, "play_billing_server");

  const parsedPayPalAlias = parseStoredEntitlement({
    uid: "paypal_alias_uid",
    tier: "PRO",
    status: "active",
    provider: "paypal",
    paypalSubscriptionId: "I-SUB-ALIAS",
    serverVerified: true,
    verifiedAtEpochMs: t0,
    expiresAtEpochMs: t0 + 86_400_000,
  });
  assert.equal(parsedPayPalAlias?.source, "paypal_server");
});
