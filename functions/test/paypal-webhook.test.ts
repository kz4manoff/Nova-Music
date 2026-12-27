import assert from "node:assert/strict";
import test from "node:test";
import { onRequest } from "../api/paypal/webhook";
import {
  type FirestoreClient,
  createFirestoreClient,
  entitlementPath,
  parseServiceAccount,
  paymentIndexPath,
  resolveServiceAccountEnv,
  subscriptionIndexPath,
  validateServiceAccountConfig,
  webhookEventPath,
} from "../lib/paypal/firestore";
import { processVerifiedPayPalEvent } from "../lib/paypal/handlers";
import type { PagesFunctionContext, PayPalWebhookEnv, PayPalWebhookEvent } from "../lib/paypal/types";
import {
  extractPayPalHeaders,
  isValidPayPalCertUrl,
  resolvePayPalEnv,
  validateWebhookEventEnvelope,
  verifyPayPalWebhookSignature,
} from "../lib/paypal/verify";

class InMemoryFirestore implements FirestoreClient {
  public docs = new Map<string, Record<string, unknown>>();
  public writes: string[] = [];
  public failNextSet = false;

  async getDocument(path: string): Promise<Record<string, unknown> | null> {
    const found = this.docs.get(path);
    return found ? { ...found } : null;
  }

  async createDocumentIfAbsent(path: string, data: Record<string, unknown>): Promise<boolean> {
    if (this.docs.has(path)) return false;
    this.docs.set(path, { ...data });
    this.writes.push(`CREATE:${path}`);
    return true;
  }

  async setDocument(path: string, data: Record<string, unknown>): Promise<void> {
    if (this.failNextSet) {
      this.failNextSet = false;
      throw new Error("TRANSIENT_FIRESTORE_FAILURE");
    }
    this.docs.set(path, { ...data });
    this.writes.push(`SET:${path}`);
  }

  async deleteDocument(path: string): Promise<void> {
    this.docs.delete(path);
    this.writes.push(`DELETE:${path}`);
  }
}

const VALID_HEADERS = {
  "content-type": "application/json",
  "paypal-auth-algo": "SHA256withRSA",
  "paypal-cert-url": "https://api.sandbox.paypal.com/v1/notifications/certs/CERT-360caa42-fca2a594-1d93a270",
  "paypal-transmission-id": "tx-id-12345",
  "paypal-transmission-sig": "base64-sig-value",
  "paypal-transmission-time": "2026-12-27T12:00:00Z",
};

const BASE_ENV: PayPalWebhookEnv = {
  PAYPAL_ENV: "sandbox",
  PAYPAL_WEBHOOK_ID: "WH-TEST-12345",
  PAYPAL_CLIENT_ID: "client-id-test",
  PAYPAL_CLIENT_SECRET: "client-secret-test",
};

function makeContext(request: Request, env: PayPalWebhookEnv = BASE_ENV): PagesFunctionContext<PayPalWebhookEnv> {
  return {
    request,
    env,
    params: {},
    data: {},
    next: async () => new Response("next", { status: 404 }),
    waitUntil: () => {},
  };
}

test("resolvePayPalEnv fails closed on missing or invalid environment values", () => {
  assert.equal(resolvePayPalEnv("live"), "live");
  assert.equal(resolvePayPalEnv("LIVE"), "live");
  assert.equal(resolvePayPalEnv("sandbox"), "sandbox");
  assert.equal(resolvePayPalEnv(undefined), null);
  assert.equal(resolvePayPalEnv("staging"), null);
});

test("extractPayPalHeaders enforces HTTPS official PayPal cert host and complete headers", () => {
  const valid = extractPayPalHeaders(new Headers(VALID_HEADERS));
  assert.ok(valid);
  assert.equal(valid.authAlgo, "SHA256withRSA");

  assert.equal(isValidPayPalCertUrl("https://api.paypal.com/v1/notifications/certs/abc"), true);
  assert.equal(isValidPayPalCertUrl("https://api.sandbox.paypal.com/v1/notifications/certs/abc"), true);
  assert.equal(isValidPayPalCertUrl("http://api.paypal.com/v1/notifications/certs/abc"), false);
  assert.equal(isValidPayPalCertUrl("https://evil.example.com/paypal.com/cert"), false);
  assert.equal(isValidPayPalCertUrl("https://169.254.169.254/latest/meta-data"), false);

  const missingSig = new Headers(VALID_HEADERS);
  missingSig.delete("paypal-transmission-sig");
  assert.equal(extractPayPalHeaders(missingSig), null);

  const badCert = new Headers({ ...VALID_HEADERS, "paypal-cert-url": "https://attacker.example/cert" });
  assert.equal(extractPayPalHeaders(badCert), null);
});

test("validateWebhookEventEnvelope accepts valid PayPal events and rejects malformed shapes", () => {
  assert.ok(validateWebhookEventEnvelope({ id: "WH-EVT-001", event_type: "BILLING.SUBSCRIPTION.ACTIVATED", resource: { id: "I-SUB123" } }));
  assert.equal(validateWebhookEventEnvelope(null), null);
  assert.equal(validateWebhookEventEnvelope([]), null);
  assert.equal(validateWebhookEventEnvelope({ id: "../evil", event_type: "BILLING.SUBSCRIPTION.ACTIVATED" }), null);
  assert.equal(validateWebhookEventEnvelope({ id: "WH-EVT-001", event_type: "lowercase_bad" }), null);
});

test("verifyPayPalWebhookSignature verifies via official PayPal API and fails closed", async () => {
  const headers = extractPayPalHeaders(new Headers(VALID_HEADERS))!;
  const event: PayPalWebhookEvent = { id: "WH-EVT-001", event_type: "BILLING.SUBSCRIPTION.ACTIVATED" };

  // Missing env -> misconfigured
  const missing = await verifyPayPalWebhookSignature({ env: {}, headers, event });
  assert.equal(missing.status, "misconfigured");

  // Live SUCCESS path
  const seenUrls: string[] = [];
  const okRes = await verifyPayPalWebhookSignature({
    env: { ...BASE_ENV, PAYPAL_ENV: "live" },
    headers,
    event,
    fetchImpl: async (input) => {
      const url = String(input);
      seenUrls.push(url);
      if (url.endsWith("/v1/oauth2/token")) {
        return new Response(JSON.stringify({ access_token: "tok_live_123" }), { status: 200 });
      }
      return new Response(JSON.stringify({ verification_status: "SUCCESS" }), { status: 200 });
    },
  });
  assert.equal(okRes.status, "verified");
  assert.deepEqual(seenUrls, [
    "https://api-m.paypal.com/v1/oauth2/token",
    "https://api-m.paypal.com/v1/notifications/verify-webhook-signature",
  ]);

  // PayPal FAILURE -> invalid
  const failRes = await verifyPayPalWebhookSignature({
    env: BASE_ENV,
    headers,
    event,
    fetchImpl: async (input) => {
      const url = String(input);
      if (url.endsWith("/v1/oauth2/token")) {
        return new Response(JSON.stringify({ access_token: "tok_sbx_123" }), { status: 200 });
      }
      return new Response(JSON.stringify({ verification_status: "FAILURE" }), { status: 200 });
    },
  });
  assert.equal(failRes.status, "invalid");

  // PayPal 503 -> upstream_error
  const errRes = await verifyPayPalWebhookSignature({
    env: BASE_ENV,
    headers,
    event,
    fetchImpl: async () => new Response("down", { status: 503 }),
  });
  assert.equal(errRes.status, "upstream_error");
});

test("POST /api/paypal/webhook enforces method, content-type, size, headers, and signature", async () => {
  const getRes = await onRequest(makeContext(new Request("https://nova-website-1tg.pages.dev/api/paypal/webhook", { method: "GET" })));
  assert.equal(getRes.status, 405);
  assert.equal(getRes.headers.get("allow"), "POST");

  const textRes = await onRequest(makeContext(new Request("https://nova-website-1tg.pages.dev/api/paypal/webhook", {
    method: "POST",
    headers: { "content-type": "text/plain" },
    body: "hi",
  })));
  assert.equal(textRes.status, 415);

  const noHeaderRes = await onRequest(makeContext(new Request("https://nova-website-1tg.pages.dev/api/paypal/webhook", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ id: "WH-1234", event_type: "BILLING.SUBSCRIPTION.ACTIVATED" }),
  })));
  assert.equal(noHeaderRes.status, 400);

  const bigRes = await onRequest(makeContext(new Request("https://nova-website-1tg.pages.dev/api/paypal/webhook", {
    method: "POST",
    headers: { ...VALID_HEADERS, "content-length": "300000" },
    body: "{}",
  })));
  assert.equal(bigRes.status, 413);

  // Invalid signature -> 401
  const origFetch = globalThis.fetch;
  globalThis.fetch = async (input) => {
    const url = String(input);
    if (url.endsWith("/v1/oauth2/token")) {
      return new Response(JSON.stringify({ access_token: "tok" }), { status: 200 });
    }
    return new Response(JSON.stringify({ verification_status: "FAILURE" }), { status: 200 });
  };
  try {
    const badSigRes = await onRequest(makeContext(new Request("https://nova-website-1tg.pages.dev/api/paypal/webhook", {
      method: "POST",
      headers: VALID_HEADERS,
      body: JSON.stringify({ id: "WH-EVT-BAD", event_type: "BILLING.SUBSCRIPTION.ACTIVATED", resource: { id: "I-SUB1", custom_id: "user_alice_1" } }),
    })));
    assert.equal(badSigRes.status, 401);
  } finally {
    globalThis.fetch = origFetch;
  }
});

test("subscription lifecycle, idempotency, payments, refunds, UID mismatch, and Founder PRO protection", async () => {
  const db = new InMemoryFirestore();
  const t0 = Date.parse("2026-12-27T12:00:00Z");
  const futureIso = "2027-01-27T12:00:00Z";
  const pastIso = "2026-12-01T12:00:00Z";
  const uid = "user_alice_1";
  const subId = "I-SUB123456";
  const env: PayPalWebhookEnv = {
    ...BASE_ENV,
    PAYPAL_ALLOWED_PLAN_IDS: "P-PRO-MONTHLY",
  };

  // 1. Activate subscription
  const activated = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0,
    event: {
      id: "WH-EVT-ACTIVATE",
      event_type: "BILLING.SUBSCRIPTION.ACTIVATED",
      create_time: "2026-12-27T12:00:00Z",
      resource: {
        id: subId,
        plan_id: "P-PRO-MONTHLY",
        custom_id: uid,
        start_time: "2026-12-27T12:00:00Z",
        billing_info: { next_billing_time: futureIso },
      },
    },
  });
  assert.equal(activated.httpStatus, 200);
  assert.equal(db.docs.get(entitlementPath(uid))?.tier, "PRO");
  assert.equal(db.docs.get(entitlementPath(uid))?.status, "active");
  assert.equal(db.docs.get(entitlementPath(uid))?.source, "paypal_server");
  assert.equal(db.docs.get(subscriptionIndexPath(subId))?.uid, uid);

  // 2. Duplicate delivery is idempotent (no overwrite)
  const writesBeforeDup = db.writes.length;
  const dup = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 1_000,
    event: {
      id: "WH-EVT-ACTIVATE",
      event_type: "BILLING.SUBSCRIPTION.ACTIVATED",
      create_time: "2026-12-27T12:00:00Z",
      resource: { id: subId, plan_id: "P-PRO-MONTHLY", custom_id: uid },
    },
  });
  assert.equal(dup.httpStatus, 200);
  assert.equal(dup.body.duplicate, true);
  assert.equal(db.writes.length, writesBeforeDup);

  // 3. Cross-account custom_id hijack attempt rejected
  const hijack = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 2_000,
    event: {
      id: "WH-EVT-HIJACK",
      event_type: "BILLING.SUBSCRIPTION.ACTIVATED",
      create_time: "2026-12-27T12:01:00Z",
      resource: { id: subId, plan_id: "P-PRO-MONTHLY", custom_id: "user_attacker_9" },
    },
  });
  assert.equal(hijack.httpStatus, 409);
  assert.equal(db.docs.get(subscriptionIndexPath(subId))?.uid, uid);

  // 4. Stale out-of-order event ignored
  const stale = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 3_000,
    event: {
      id: "WH-EVT-STALE",
      event_type: "BILLING.SUBSCRIPTION.EXPIRED",
      create_time: "2026-12-26T00:00:00Z",
      resource: { id: subId },
    },
  });
  assert.equal(stale.httpStatus, 200);
  assert.equal(stale.body.stale, true);
  assert.equal(db.docs.get(entitlementPath(uid))?.tier, "PRO");

  // 5. Completed payment without custom_id resolves UID via subscription binding
  const payment = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 4_000,
    event: {
      id: "WH-EVT-SALE",
      event_type: "PAYMENT.SALE.COMPLETED",
      create_time: "2026-12-27T12:02:00Z",
      resource: {
        id: "SALE_999888",
        billing_agreement_id: subId,
        amount: { total: "4.99", currency: "USD" },
      },
    },
  });
  assert.equal(payment.httpStatus, 200);
  assert.equal(db.docs.get(paymentIndexPath("SALE_999888"))?.uid, uid);
  assert.equal(db.docs.get(entitlementPath(uid))?.tier, "PRO");

  // 6. Cancel with future next_billing_time retains PRO as canceled until period end
  const cancelFuture = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 5_000,
    event: {
      id: "WH-EVT-CANCEL-FUTURE",
      event_type: "BILLING.SUBSCRIPTION.CANCELLED",
      create_time: "2026-12-27T12:03:00Z",
      resource: {
        id: subId,
        billing_info: { next_billing_time: futureIso },
      },
    },
  });
  assert.equal(cancelFuture.httpStatus, 200);
  assert.equal(db.docs.get(entitlementPath(uid))?.tier, "PRO");
  assert.equal(db.docs.get(entitlementPath(uid))?.status, "canceled");
  assert.equal(db.docs.get(entitlementPath(uid))?.isAutoRenewing, false);

  // 7. Payment failure pauses PRO safely (on_hold)
  const failed = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 6_000,
    event: {
      id: "WH-EVT-FAIL",
      event_type: "BILLING.SUBSCRIPTION.PAYMENT.FAILED",
      create_time: "2026-12-27T12:04:00Z",
      resource: { id: subId },
    },
  });
  assert.equal(failed.httpStatus, 200);
  assert.equal(db.docs.get(entitlementPath(uid))?.tier, "FREE");
  assert.equal(db.docs.get(entitlementPath(uid))?.status, "on_hold");

  // 8. Refund via PayPal links[rel=up] revokes membership
  const refunded = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 7_000,
    event: {
      id: "WH-EVT-REFUND",
      event_type: "PAYMENT.SALE.REFUNDED",
      create_time: "2026-12-27T12:05:00Z",
      resource: {
        id: "REFUND_111",
        links: [{ rel: "up", href: "https://api-m.sandbox.paypal.com/v1/payments/sale/SALE_999888" }],
      },
    },
  });
  assert.equal(refunded.httpStatus, 200);
  assert.equal(db.docs.get(entitlementPath(uid))?.tier, "FREE");
  assert.equal(db.docs.get(entitlementPath(uid))?.status, "revoked");

  // 9. Suspended & expired events update cleanly
  await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 8_000,
    event: {
      id: "WH-EVT-SUSPEND",
      event_type: "BILLING.SUBSCRIPTION.SUSPENDED",
      create_time: "2026-12-27T12:06:00Z",
      resource: { id: subId },
    },
  });
  assert.equal(db.docs.get(entitlementPath(uid))?.status, "on_hold");

  await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 9_000,
    event: {
      id: "WH-EVT-EXPIRE",
      event_type: "BILLING.SUBSCRIPTION.EXPIRED",
      create_time: "2026-12-27T12:07:00Z",
      resource: { id: subId, billing_info: { next_billing_time: pastIso } },
    },
  });
  assert.equal(db.docs.get(entitlementPath(uid))?.tier, "FREE");
  assert.equal(db.docs.get(entitlementPath(uid))?.status, "expired");

  // 10. Non-positive completed payment ignored
  const zeroPay = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 10_000,
    event: {
      id: "WH-EVT-ZERO",
      event_type: "PAYMENT.CAPTURE.COMPLETED",
      create_time: "2026-12-27T12:08:00Z",
      resource: { id: "CAP_ZERO", custom_id: uid, amount: { value: "0.00", currency_code: "USD" } },
    },
  });
  assert.equal(zeroPay.body.ignored, true);
  assert.equal(db.docs.get(entitlementPath(uid))?.tier, "FREE");

  // 11. Plan allowlist rejects unauthorized plans
  const badPlan = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 11_000,
    event: {
      id: "WH-EVT-BADPLAN",
      event_type: "BILLING.SUBSCRIPTION.ACTIVATED",
      create_time: "2026-12-27T12:09:00Z",
      resource: { id: "I-CHEAPPLAN", plan_id: "P-CHEAP-001", custom_id: uid },
    },
  });
  assert.equal(badPlan.body.ignored, true);
  assert.equal(badPlan.body.reason, "plan_not_allowed");

  // 12. Founder PRO is never downgraded by PayPal refunds/expiries
  const founderUid = "founder_uid_001";
  await db.setDocument(entitlementPath(founderUid), {
    uid: founderUid,
    tier: "FOUNDER_PRO",
    status: "active",
    productId: "founder_pro_permanent",
    source: "founder_grant",
    serverVerified: true,
    verifiedAtEpochMs: t0,
  });
  const founderAttempt = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 12_000,
    event: {
      id: "WH-EVT-FOUNDER-REFUND",
      event_type: "PAYMENT.CAPTURE.REFUNDED",
      create_time: "2026-12-27T12:10:00Z",
      resource: { id: "CAP_F1", custom_id: founderUid },
    },
  });
  assert.equal(founderAttempt.body.preserved, true);
  assert.equal(db.docs.get(entitlementPath(founderUid))?.tier, "FOUNDER_PRO");

  // 13. Concurrent in-progress duplicate returns 409
  await db.setDocument(webhookEventPath("WH-EVT-INFLIGHT"), { eventId: "WH-EVT-INFLIGHT", status: "processing" });
  const inflight = await processVerifiedPayPalEvent({
    env,
    db,
    nowEpochMs: t0 + 13_000,
    event: { id: "WH-EVT-INFLIGHT", event_type: "BILLING.SUBSCRIPTION.ACTIVATED", resource: { id: subId } },
  });
  assert.equal(inflight.httpStatus, 409);

  // 14. Transient error releases processing lock so PayPal retry succeeds
  db.failNextSet = true;
  await assert.rejects(() =>
    processVerifiedPayPalEvent({
      env,
      db,
      nowEpochMs: t0 + 14_000,
      event: { id: "WH-EVT-RETRY", event_type: "BILLING.SUBSCRIPTION.EXPIRED", resource: { id: subId } },
    }),
  );
  assert.equal(db.docs.has(webhookEventPath("WH-EVT-RETRY")), false);
});

test("parseServiceAccount and resolveServiceAccountEnv handle raw, escaped, and Base64 formats safely", async () => {
  // Generate an ephemeral RSA key strictly at test runtime (no hardcoded private keys).
  const keyPair = await crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256",
    },
    true,
    ["sign", "verify"],
  );
  const pkcs8 = new Uint8Array(await crypto.subtle.exportKey("pkcs8", keyPair.privateKey));
  let bin = "";
  for (let i = 0; i < pkcs8.length; i++) bin += String.fromCharCode(pkcs8[i]);
  const b64Key = btoa(bin).replace(/(.{64})/g, "$1\n");
  const pem = `-----BEGIN PRIVATE KEY-----\n${b64Key}\n-----END PRIVATE KEY-----\n`;

  const rawObj = {
    type: "service_account",
    project_id: "nova-broadcast",
    client_email: "firebase-adminsdk-test@nova-broadcast.iam.gserviceaccount.com",
    private_key: pem,
  };
  const rawJson = JSON.stringify(rawObj);

  // 1. Raw JSON
  const parsedRaw = parseServiceAccount(rawJson);
  assert.ok(parsedRaw);
  assert.equal(parsedRaw.project_id, "nova-broadcast");

  // 2. Raw JSON with UTF-8 BOM and outer single quotes
  assert.ok(parseServiceAccount(`\uFEFF'${rawJson}'`));

  // 3. Escaped / double-encoded JSON string
  const escapedJson = JSON.stringify(rawJson);
  assert.ok(parseServiceAccount(escapedJson));

  // 4. Standard Base64
  const stdB64 = btoa(rawJson);
  assert.ok(parseServiceAccount(stdB64));

  // 5. Multiline Base64URL without padding
  const urlSafeMultiline = stdB64.replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "").replace(/(.{40})/g, "$1\n");
  assert.ok(parseServiceAccount(urlSafeMultiline));

  // 6. Rejects wrong JSON types and malformed keys
  assert.equal(parseServiceAccount(""), null);
  assert.equal(parseServiceAccount("{}"), null);
  assert.equal(parseServiceAccount(JSON.stringify({ project_info: { project_id: "nova-broadcast" } })), null);
  assert.equal(parseServiceAccount(JSON.stringify({ ...rawObj, type: "authorized_user" })), null);
  assert.equal(parseServiceAccount(JSON.stringify({ ...rawObj, client_email: "not-an-email" })), null);
  assert.equal(parseServiceAccount(JSON.stringify({ ...rawObj, private_key: "-----BEGIN PRIVATE KEY-----\ntruncated" })), null);
  assert.equal(parseServiceAccount("not-valid-base64!!!"), null);

  // 7. Env resolution prefers FIREBASE_SERVICE_ACCOUNT_JSON and falls back to FIREBASE_SERVICE_ACCOUNT
  assert.equal(resolveServiceAccountEnv({ FIREBASE_SERVICE_ACCOUNT_JSON: rawJson, FIREBASE_SERVICE_ACCOUNT: "other" }).sourceVar, "FIREBASE_SERVICE_ACCOUNT_JSON");
  assert.equal(resolveServiceAccountEnv({ FIREBASE_SERVICE_ACCOUNT: rawJson }).sourceVar, "FIREBASE_SERVICE_ACCOUNT");
  assert.equal(resolveServiceAccountEnv({}).sourceVar, null);

  // 8. End-to-end RS256 JWT signing with fallback env var (mocked Google OAuth token endpoint)
  let capturedGrant = "";
  const client = await createFirestoreClient(
    { FIREBASE_SERVICE_ACCOUNT: stdB64 },
    async (input, init) => {
      assert.equal(String(input), "https://oauth2.googleapis.com/token");
      capturedGrant = String(init?.body ?? "");
      return new Response(JSON.stringify({ access_token: "mock-token" }), { status: 200 });
    },
  );
  assert.ok(client);
  assert.ok(capturedGrant.includes("assertion="));

  // 9. validateServiceAccountConfig returns clear, credential-free error codes & messages
  const missingRes = validateServiceAccountConfig({});
  assert.equal(missingRes.ok, false);
  if (!missingRes.ok) assert.equal(missingRes.code, "MISSING");

  const secretMarker = "DO_NOT_LEAK_SECRET_VALUE_987654";
  const badEncRes = validateServiceAccountConfig({ FIREBASE_SERVICE_ACCOUNT: secretMarker });
  assert.equal(badEncRes.ok, false);
  if (!badEncRes.ok) {
    assert.equal(badEncRes.code, "INVALID_ENCODING");
    assert.equal(badEncRes.message.includes(secretMarker), false);
  }

  const clientCfgRes = validateServiceAccountConfig({
    FIREBASE_SERVICE_ACCOUNT_JSON: JSON.stringify({ project_info: { project_id: "nova-broadcast" }, client: [] }),
  });
  assert.equal(clientCfgRes.ok, false);
  if (!clientCfgRes.ok) assert.equal(clientCfgRes.code, "WRONG_CREDENTIAL_TYPE");

  const missingFieldsRes = validateServiceAccountConfig({
    FIREBASE_SERVICE_ACCOUNT_JSON: JSON.stringify({ type: "service_account", project_id: "nova-broadcast" }),
  });
  assert.equal(missingFieldsRes.ok, false);
  if (!missingFieldsRes.ok) {
    assert.equal(missingFieldsRes.code, "MISSING_FIELDS");
    assert.ok(missingFieldsRes.message.includes("client_email"));
    assert.ok(missingFieldsRes.message.includes("private_key"));
  }

  const badEmailRes = validateServiceAccountConfig({
    FIREBASE_SERVICE_ACCOUNT_JSON: JSON.stringify({ ...rawObj, client_email: "not-an-email" }),
  });
  assert.equal(badEmailRes.ok, false);
  if (!badEmailRes.ok) {
    assert.equal(badEmailRes.code, "INVALID_CLIENT_EMAIL");
    assert.equal(badEmailRes.message.includes("not-an-email"), false);
  }

  const badKeyRes = validateServiceAccountConfig({
    FIREBASE_SERVICE_ACCOUNT_JSON: JSON.stringify({ ...rawObj, private_key: "-----BEGIN PRIVATE KEY-----\nSECRET_KEY_FRAGMENT_1234" }),
  });
  assert.equal(badKeyRes.ok, false);
  if (!badKeyRes.ok) {
    assert.equal(badKeyRes.code, "INVALID_PRIVATE_KEY");
    assert.equal(badKeyRes.message.includes("SECRET_KEY_FRAGMENT_1234"), false);
  }

  // 10. Verified webhook with malformed FIREBASE_SERVICE_ACCOUNT returns safe 500 code + hint
  const origFetch = globalThis.fetch;
  globalThis.fetch = async (input) => {
    const url = String(input);
    if (url.endsWith("/v1/oauth2/token")) {
      return new Response(JSON.stringify({ access_token: "tok" }), { status: 200 });
    }
    return new Response(JSON.stringify({ verification_status: "SUCCESS" }), { status: 200 });
  };
  try {
    const res = await onRequest(
      makeContext(
        new Request("https://nova-website-1tg.pages.dev/api/paypal/webhook", {
          method: "POST",
          headers: VALID_HEADERS,
          body: JSON.stringify({ id: "WH-EVT-CFG", event_type: "BILLING.SUBSCRIPTION.ACTIVATED", resource: { id: "I-SUB1" } }),
        }),
        { ...BASE_ENV, FIREBASE_SERVICE_ACCOUNT: secretMarker },
      ),
    );
    assert.equal(res.status, 500);
    const bodyText = await res.text();
    assert.equal(bodyText.includes(secretMarker), false);
    const body = JSON.parse(bodyText) as { error: string; code: string; hint: string };
    assert.equal(body.error, "BACKEND_NOT_CONFIGURED");
    assert.equal(body.code, "INVALID_ENCODING");
    assert.ok(body.hint.includes("FIREBASE_SERVICE_ACCOUNT_JSON"));
  } finally {
    globalThis.fetch = origFetch;
  }
});
