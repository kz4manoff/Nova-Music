import assert from "node:assert/strict";
import test from "node:test";
import { onRequest as entitlementOnRequest } from "../api/entitlement";
import {
  readVerifiedEntitlementForUser,
  verifyFirebaseUserIdToken,
} from "../lib/entitlement/verify";
import {
  type FirestoreClient,
  entitlementPath,
  userDocPath,
} from "../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../lib/paypal/types";

class InMemoryFirestore implements FirestoreClient {
  public docs = new Map<string, Record<string, unknown>>();
  public throwOnRead: Error | null = null;

  async getDocument(path: string): Promise<Record<string, unknown> | null> {
    if (this.throwOnRead) throw this.throwOnRead;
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

const TEST_ENV: PayPalWebhookEnv = {
  FIREBASE_WEB_API_KEY: "test-web-api-key",
  FOUNDER_PRO_UIDS: "founder_uid_001",
};

const NOW_MS = 1_766_800_000_000;
const FUTURE_MS = NOW_MS + 30 * 24 * 60 * 60 * 1000;
const PAST_MS = NOW_MS - 24 * 60 * 60 * 1000;

test("Scenario 1: manual permanent grant on /users/{uid} grants PRO without PayPal ID or expiration", async () => {
  const db = new InMemoryFirestore();
  const uid = "4XapogvLpaghQ8DZLEPZkRRHf6E2";
  await db.setDocument(userDocPath(uid), {
    uid,
    isPro: true,
    permanent: true,
    plan: "permanent",
    provider: "manual",
    subscriptionStatus: "active",
    expiresAtEpochMs: null,
    paypalSubscriptionId: null,
  });

  const { entitlement } = await readVerifiedEntitlementForUser({
    uid,
    env: TEST_ENV,
    db,
    nowEpochMs: NOW_MS,
  });

  assert.equal(entitlement.tier, "PRO");
  assert.equal(entitlement.isPro, true);
  assert.equal(entitlement.permanent, true);
  assert.equal(entitlement.status, "active");
  assert.equal(entitlement.source, "manual");
  assert.equal(entitlement.expiresAtEpochMs, null);
  assert.equal(entitlement.paypalSubscriptionId, null);
  assert.equal(entitlement.serverVerified, true);
});

test("Scenario 2: active PayPal subscription on /users/{uid}/private/entitlement grants PRO", async () => {
  const db = new InMemoryFirestore();
  const uid = "paypal_uid_123";
  await db.setDocument(entitlementPath(uid), {
    uid,
    tier: "PRO",
    status: "active",
    source: "paypal_server",
    paypalSubscriptionId: "I-BW452GLLEP1G",
    productId: "studio_pro_monthly",
    startedAtEpochMs: PAST_MS,
    expiresAtEpochMs: FUTURE_MS,
    verifiedAtEpochMs: NOW_MS - 1_000,
    isAutoRenewing: true,
    serverVerified: true,
  });

  const { entitlement } = await readVerifiedEntitlementForUser({
    uid,
    env: TEST_ENV,
    db,
    nowEpochMs: NOW_MS,
  });

  assert.equal(entitlement.tier, "PRO");
  assert.equal(entitlement.isPro, true);
  assert.equal(entitlement.permanent, false);
  assert.equal(entitlement.source, "paypal_server");
  assert.equal(entitlement.paypalSubscriptionId, "I-BW452GLLEP1G");
});

test("Scenario 3: active Google Play subscription on /users/{uid}/private/entitlement grants PRO", async () => {
  const db = new InMemoryFirestore();
  const uid = "play_uid_456";
  await db.setDocument(entitlementPath(uid), {
    uid,
    tier: "PRO",
    status: "active",
    source: "play_billing_server",
    productId: "nova_studio_pro_monthly",
    transactionId: "GPA.1234-5678",
    startedAtEpochMs: PAST_MS,
    expiresAtEpochMs: FUTURE_MS,
    verifiedAtEpochMs: NOW_MS - 500,
    isAutoRenewing: true,
    serverVerified: true,
  });

  const { entitlement } = await readVerifiedEntitlementForUser({
    uid,
    env: TEST_ENV,
    db,
    nowEpochMs: NOW_MS,
  });

  assert.equal(entitlement.tier, "PRO");
  assert.equal(entitlement.isPro, true);
  assert.equal(entitlement.source, "play_billing_server");
  assert.equal(entitlement.isAutoRenewing, true);
});

test("Scenario 4: expired temporary admin grant returns FREE with expired status", async () => {
  const db = new InMemoryFirestore();
  const uid = "temp_uid_789";
  await db.setDocument(entitlementPath(uid), {
    uid,
    tier: "PRO",
    status: "active",
    accessType: "temporary",
    source: "admin",
    startedAtEpochMs: PAST_MS - 86_400_000,
    expiresAtEpochMs: PAST_MS,
    verifiedAtEpochMs: PAST_MS - 3_600_000,
    serverVerified: true,
  });

  const { entitlement } = await readVerifiedEntitlementForUser({
    uid,
    env: TEST_ENV,
    db,
    nowEpochMs: NOW_MS,
  });

  assert.equal(entitlement.tier, "FREE");
  assert.equal(entitlement.isPro, false);
  assert.equal(entitlement.status, "expired");
});

test("Scenario 5: revoked grant returns FREE with revoked status and overrides older manual grant", async () => {
  const db = new InMemoryFirestore();
  const uid = "revoked_uid_101";
  await db.setDocument(userDocPath(uid), {
    uid,
    isPro: true,
    permanent: true,
    plan: "permanent",
    provider: "manual",
    subscriptionStatus: "active",
    verifiedAtEpochMs: NOW_MS - 10_000,
  });
  await db.setDocument(entitlementPath(uid), {
    uid,
    tier: "FREE",
    status: "revoked",
    source: "admin",
    verifiedAtEpochMs: NOW_MS + 5_000,
    serverVerified: true,
  });

  const { entitlement } = await readVerifiedEntitlementForUser({
    uid,
    env: TEST_ENV,
    db,
    nowEpochMs: NOW_MS + 5_000,
  });

  assert.equal(entitlement.tier, "FREE");
  assert.equal(entitlement.isPro, false);
  assert.equal(entitlement.status, "revoked");
});

test("Scenario 6: Firestore failure rejects instead of falsely returning FREE", async () => {
  const db = new InMemoryFirestore();
  db.throwOnRead = new Error("Simulated Firestore outage");

  await assert.rejects(
    () =>
      readVerifiedEntitlementForUser({
        uid: "any_uid_202",
        env: TEST_ENV,
        db,
        nowEpochMs: NOW_MS,
      }),
    /Simulated Firestore outage/,
  );
});

test("Scenario 7: user with no documents gets verified FREE tier", async () => {
  const db = new InMemoryFirestore();
  const { entitlement } = await readVerifiedEntitlementForUser({
    uid: "free_uid_303",
    env: TEST_ENV,
    db,
    nowEpochMs: NOW_MS,
  });

  assert.equal(entitlement.tier, "FREE");
  assert.equal(entitlement.isPro, false);
  assert.equal(entitlement.status, "none");
  assert.equal(entitlement.serverVerified, true);
});

test("verifyFirebaseUserIdToken rejects missing token and validates mock lookup response", async () => {
  const missing = await verifyFirebaseUserIdToken({
    authHeader: null,
    env: TEST_ENV,
  });
  assert.equal(missing.ok, false);
  if (!missing.ok) assert.equal(missing.status, 401);

  const valid = await verifyFirebaseUserIdToken({
    authHeader: "Bearer fake-id-token",
    env: TEST_ENV,
    fetchImpl: async () =>
      new Response(JSON.stringify({ users: [{ localId: "verified_uid_1" }] }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      }),
  });
  assert.equal(valid.ok, true);
  if (valid.ok) assert.equal(valid.uid, "verified_uid_1");
});

test("entitlement endpoint rejects unsupported HTTP methods and unauthenticated requests", async () => {
  const methodCtx: PagesFunctionContext<PayPalWebhookEnv> = {
    request: new Request("https://example.com/api/entitlement", { method: "DELETE" }),
    env: TEST_ENV,
    params: {},
    data: {},
    next: async () => new Response("next", { status: 404 }),
    waitUntil: () => {},
  };
  const methodRes = await entitlementOnRequest(methodCtx);
  assert.equal(methodRes.status, 405);

  const unauthCtx: PagesFunctionContext<PayPalWebhookEnv> = {
    request: new Request("https://example.com/api/entitlement", { method: "GET" }),
    env: TEST_ENV,
    params: {},
    data: {},
    next: async () => new Response("next", { status: 404 }),
    waitUntil: () => {},
  };
  const unauthRes = await entitlementOnRequest(unauthCtx);
  assert.equal(unauthRes.status, 401);
});
