import assert from "node:assert/strict";
import test from "node:test";
import { onRequest as adminCodesOnRequest, onRequestOptions as adminCodesOptions } from "../api/admin/codes";
import { onRequest as adminEntitlementOnRequest } from "../api/admin/entitlement";
import { onRequest as entitlementOnRequest } from "../api/entitlement";
import { onRequest as redeemOnRequest, onRequestOptions as redeemOptions } from "../api/rewards/redeem";
import { onRequest as referralOnRequest } from "../api/rewards/referral";
import { onRequest as statusOnRequest } from "../api/rewards/status";
import { onRequest as welcomeOnRequest } from "../api/rewards/welcome";
import { readVerifiedEntitlementForUser } from "../lib/entitlement/verify";
import {
  type DocumentWithMeta,
  type FirestoreClient,
  entitlementPath,
  redeemCodePath,
} from "../lib/paypal/firestore";
import { processVerifiedPayPalEvent } from "../lib/paypal/handlers";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../lib/paypal/types";
import {
  OFFICIAL_PRO_URL,
  REFERRAL_DURATION_MS,
  WELCOME_DURATION_MS,
  buildRewardsStatus,
  claimReferralReward,
  claimWelcomeReward,
  createGiftCodeAdmin,
  getOrCreateReferralProfile,
  redeemGiftCode,
  setGiftCodeActiveAdmin,
} from "../lib/rewards/engine";

class VersionedInMemoryFirestore implements FirestoreClient {
  public docs = new Map<string, { data: Record<string, unknown>; version: number }>();
  private seq = 0;

  async getDocument(path: string): Promise<Record<string, unknown> | null> {
    const found = this.docs.get(path);
    return found ? { ...found.data } : null;
  }

  async getDocumentWithMeta(path: string): Promise<DocumentWithMeta | null> {
    const found = this.docs.get(path);
    return found ? { data: { ...found.data }, updateTime: `v${found.version}` } : null;
  }

  async createDocumentIfAbsent(path: string, data: Record<string, unknown>): Promise<boolean> {
    if (this.docs.has(path)) return false;
    this.docs.set(path, { data: { ...data }, version: ++this.seq });
    return true;
  }

  async setDocument(path: string, data: Record<string, unknown>): Promise<void> {
    this.docs.set(path, { data: { ...data }, version: ++this.seq });
  }

  async updateDocumentIfUnchanged(
    path: string,
    data: Record<string, unknown>,
    expectedUpdateTime: string | null,
  ): Promise<boolean> {
    const found = this.docs.get(path);
    if (!found) return false;
    if (expectedUpdateTime && `v${found.version}` !== expectedUpdateTime) return false;
    this.docs.set(path, { data: { ...data }, version: ++this.seq });
    return true;
  }

  async listDocuments(collectionPath: string): Promise<Array<{ id: string; data: Record<string, unknown> }>> {
    const prefix = `${collectionPath.replace(/\/+$/, "")}/`;
    const out: Array<{ id: string; data: Record<string, unknown> }> = [];
    for (const [key, val] of this.docs.entries()) {
      if (key.startsWith(prefix) && !key.slice(prefix.length).includes("/")) {
        out.push({ id: key.slice(prefix.length), data: { ...val.data } });
      }
    }
    return out;
  }

  async deleteDocument(path: string): Promise<void> {
    this.docs.delete(path);
  }
}

const TEST_ENV: PayPalWebhookEnv = {
  ADMIN_API_SECRET: "admin-secret-rewards-test",
  ADMIN_UIDS: "admin_rewards_01",
  FIREBASE_WEB_API_KEY: "test-web-api-key",
  FOUNDER_PRO_UIDS: "founder_rewards_01",
};

function makeContext(request: Request, env: PayPalWebhookEnv = TEST_ENV): PagesFunctionContext<PayPalWebhookEnv> {
  return {
    request,
    env,
    params: {},
    data: {},
    next: async () => new Response("next", { status: 404 }),
    waitUntil: () => {},
  };
}

test("Scenario 1 & 2: new account gets exact 7 days PRO once; existing or duplicate accounts rejected", async () => {
  const db = new VersionedInMemoryFirestore();
  const t0 = Date.parse("2026-12-30T10:00:00Z");
  const newUid = "new_user_welcome_01";

  // 1. Genuinely new account receives exact 7 days PRO.
  const firstClaim = await claimWelcomeReward({
    uid: newUid,
    accountCreatedAtEpochMs: t0 - 60_000,
    env: TEST_ENV,
    db,
    nowEpochMs: t0,
  });
  assert.equal(firstClaim.httpStatus, 200);
  assert.equal(firstClaim.body.granted, true);
  assert.equal(firstClaim.body.durationMs, WELCOME_DURATION_MS);
  assert.equal(firstClaim.body.expiresAtEpochMs, t0 + 7 * 24 * 60 * 60 * 1000);
  const ent = db.docs.get(entitlementPath(newUid))?.data;
  assert.equal(ent?.tier, "PRO");
  assert.equal(ent?.source, "welcome_reward");
  assert.equal(ent?.expiresAtEpochMs, t0 + WELCOME_DURATION_MS);

  // 2. Duplicate claim (reinstall / logout / replay) does NOT grant or extend another reward.
  const dupClaim = await claimWelcomeReward({
    uid: newUid,
    accountCreatedAtEpochMs: t0 - 60_000,
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 3 * 24 * 60 * 60 * 1000,
  });
  assert.equal(dupClaim.httpStatus, 200);
  assert.equal(dupClaim.body.granted, false);
  assert.equal(dupClaim.body.alreadyClaimed, true);
  assert.equal(dupClaim.body.expiresAtEpochMs, t0 + WELCOME_DURATION_MS);

  // Existing account (created 10 days ago) is rejected.
  const existingUid = "existing_user_02";
  const rejected = await claimWelcomeReward({
    uid: existingUid,
    accountCreatedAtEpochMs: t0 - 10 * 24 * 60 * 60 * 1000,
    env: TEST_ENV,
    db,
    nowEpochMs: t0,
  });
  assert.equal(rejected.httpStatus, 403);
  assert.equal(rejected.body.error, "EXISTING_ACCOUNT_NOT_ELIGIBLE");
  assert.equal(db.docs.has(entitlementPath(existingUid)), false);
});

test("Scenario 3, 4 & 5: referral gives new invited user 24h PRO; blocks self-referral, loops, and duplicates", async () => {
  const db = new VersionedInMemoryFirestore();
  const t0 = Date.parse("2026-12-30T12:00:00Z");
  const inviterUid = "inviter_uid_001";
  const invitedUid = "invited_uid_002";

  const inviterProfile = await getOrCreateReferralProfile({
    uid: inviterUid,
    db,
    nowEpochMs: t0,
  });
  assert.match(inviterProfile.referralCode, /^NOVA-[A-Z0-9]{6}$/);
  assert.ok(inviterProfile.inviteLink.startsWith("https://nova-website-1tg.pages.dev/invite?ref="));

  // Self-referral rejected
  const selfRef = await claimReferralReward({
    invitedUid: inviterUid,
    accountCreatedAtEpochMs: t0 - 30_000,
    rawCode: inviterProfile.referralCode,
    env: TEST_ENV,
    db,
    nowEpochMs: t0,
  });
  assert.equal(selfRef.httpStatus, 400);
  assert.equal(selfRef.body.error, "SELF_REFERRAL_NOT_ALLOWED");

  // Valid new invited user receives exact 24 hours PRO
  const validInvite = await claimReferralReward({
    invitedUid,
    accountCreatedAtEpochMs: t0 - 10_000,
    rawCode: inviterProfile.referralCode,
    env: TEST_ENV,
    db,
    nowEpochMs: t0,
  });
  assert.equal(validInvite.httpStatus, 200);
  assert.equal(validInvite.body.granted, true);
  assert.equal(validInvite.body.durationMs, REFERRAL_DURATION_MS);
  assert.equal(validInvite.body.expiresAtEpochMs, t0 + 24 * 60 * 60 * 1000);

  // Duplicate referral rejected
  const dupInvite = await claimReferralReward({
    invitedUid,
    accountCreatedAtEpochMs: t0 - 10_000,
    rawCode: inviterProfile.referralCode,
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 5_000,
  });
  assert.equal(dupInvite.httpStatus, 409);
  assert.equal(dupInvite.body.error, "REFERRAL_ALREADY_CLAIMED");

  // Referral loop (invited user trying to invite the original inviter) rejected
  const invitedProfile = await getOrCreateReferralProfile({
    uid: invitedUid,
    db,
    nowEpochMs: t0,
  });
  const loopInvite = await claimReferralReward({
    invitedUid: inviterUid,
    accountCreatedAtEpochMs: t0 - 10_000,
    rawCode: invitedProfile.referralCode,
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 10_000,
  });
  assert.equal(loopInvite.httpStatus, 400);
  assert.equal(loopInvite.body.error, "REFERRAL_LOOP_NOT_ALLOWED");
});

test("Scenario 6, 7 & 8: gift codes support custom duration, single-use rejection, expiration, and admin auth", async () => {
  const db = new VersionedInMemoryFirestore();
  const t0 = Date.parse("2026-12-30T14:00:00Z");

  // Admin endpoint fails closed without valid Authorization header
  const unauthRes = await adminCodesOnRequest(
    makeContext(
      new Request("https://nova-website-1tg.pages.dev/api/admin/codes", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ durationDays: 14 }),
      }),
    ),
  );
  assert.equal(unauthRes.status, 401);

  // Create a 14-day single-use code
  const singleRes = await createGiftCodeAdmin({
    actorId: "admin_rewards_01",
    input: { label: "VIP 14D", durationDays: 14, singleUse: true, maxUses: 1 },
    db,
    nowEpochMs: t0,
  });
  assert.equal(singleRes.httpStatus, 201);
  const singleCode = String(singleRes.body.code);

  // First redemption succeeds with exact 14 days
  const redeemOk = await redeemGiftCode({
    uid: "user_redeem_01",
    rawCode: singleCode,
    env: TEST_ENV,
    db,
    nowEpochMs: t0,
  });
  assert.equal(redeemOk.httpStatus, 200);
  assert.equal(redeemOk.body.redeemed, true);
  assert.equal(redeemOk.body.durationMs, 14 * 24 * 60 * 60 * 1000);
  assert.equal(redeemOk.body.expiresAtEpochMs, t0 + 14 * 24 * 60 * 60 * 1000);

  // Same user duplicate redemption rejected
  const dupUser = await redeemGiftCode({
    uid: "user_redeem_01",
    rawCode: singleCode,
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 1_000,
  });
  assert.equal(dupUser.httpStatus, 409);

  // Different user attempting to reuse single-use code rejected
  const reuseOther = await redeemGiftCode({
    uid: "user_redeem_02",
    rawCode: singleCode,
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 1_000,
  });
  assert.equal(reuseOther.httpStatus, 409);
  assert.equal(reuseOther.body.error, "GIFT_CODE_ALREADY_USED");

  // Expired code rejected
  const expRes = await createGiftCodeAdmin({
    actorId: "admin_rewards_01",
    input: {
      label: "Short Promo",
      durationHours: 48,
      expiresAtEpochMs: t0 + 60_000,
      singleUse: false,
      maxUses: 5,
    },
    db,
    nowEpochMs: t0,
  });
  const expCode = String(expRes.body.code);
  const expiredRedeem = await redeemGiftCode({
    uid: "user_redeem_03",
    rawCode: expCode,
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 120_000,
  });
  assert.equal(expiredRedeem.httpStatus, 400);
  assert.equal(expiredRedeem.body.error, "GIFT_CODE_EXPIRED");

  // Disabled code rejected
  await setGiftCodeActiveAdmin({
    actorId: "admin_rewards_01",
    codeHashOrRawCode: expCode,
    active: false,
    db,
    nowEpochMs: t0 + 1_000,
  });
  const codeHash = String(expRes.body.codeHash);
  assert.equal(db.docs.get(redeemCodePath(codeHash))?.data.active, false);
});

test("Scenario 9, 10, 11 & 12: PayPal & rewards coexist, reward expiry never removes PayPal, consistent status & exact /pro URL", async () => {
  const db = new VersionedInMemoryFirestore();
  const t0 = Date.parse("2026-12-30T15:00:00Z");
  const uid = "multi_source_user_01";

  // 1. User gets 7-day welcome reward
  await claimWelcomeReward({
    uid,
    accountCreatedAtEpochMs: t0 - 30_000,
    env: TEST_ENV,
    db,
    nowEpochMs: t0,
  });

  // 2. User purchases PayPal Studio PRO subscription valid for 30 days
  const nextBillingIso = new Date(t0 + 30 * 24 * 60 * 60 * 1000).toISOString();
  const ppActive = await processVerifiedPayPalEvent({
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 1_000,
    event: {
      id: "WH-EVT-MULTI-1",
      event_type: "BILLING.SUBSCRIPTION.ACTIVATED",
      create_time: new Date(t0 + 1_000).toISOString(),
      resource: {
        id: "I-SUB-MULTI-01",
        custom_id: uid,
        plan_id: "P-MONTHLY",
        billing_info: { next_billing_time: nextBillingIso },
      },
    },
  });
  assert.equal(ppActive.httpStatus, 200);

  // 3. While both are active, PayPal outranks temporary reward and both appear in activeSources
  const statusNow = await buildRewardsStatus({
    uid,
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 2_000,
    accountCreatedAtEpochMs: t0 - 30_000,
  });
  assert.equal(statusNow.entitlement.tier, "PRO");
  assert.equal(statusNow.entitlement.source, "paypal_server");
  assert.equal(statusNow.rewards.billingActive, true);
  assert.ok(statusNow.rewards.activeSources.includes("welcome_reward"));
  assert.ok(statusNow.rewards.activeSources.includes("paypal_server"));
  assert.equal(statusNow.rewards.officialProUrl, "https://nova-website-1tg.pages.dev/pro");
  assert.equal(OFFICIAL_PRO_URL, "https://nova-website-1tg.pages.dev/pro");

  // 4. Advance clock 10 days: 7-day welcome reward is EXPIRED, PayPal subscription MUST remain active!
  const tenDaysLater = t0 + 10 * 24 * 60 * 60 * 1000;
  const statusAfterWelcomeExp = await buildRewardsStatus({
    uid,
    env: TEST_ENV,
    db,
    nowEpochMs: tenDaysLater,
    accountCreatedAtEpochMs: t0 - 30_000,
  });
  const entitlementCheck = await readVerifiedEntitlementForUser({
    uid,
    env: TEST_ENV,
    db,
    nowEpochMs: tenDaysLater,
  });

  // Consistent across website status API and Android /api/entitlement endpoint
  assert.equal(statusAfterWelcomeExp.entitlement.tier, "PRO");
  assert.equal(statusAfterWelcomeExp.entitlement.source, "paypal_server");
  assert.equal(statusAfterWelcomeExp.rewards.welcome.active, false);
  assert.equal(entitlementCheck.entitlement.tier, "PRO");
  assert.equal(entitlementCheck.entitlement.source, "paypal_server");

  // 5. Conversely, if a second user's PayPal expires while their 7-day welcome reward is still active,
  // they keep PRO until the temporary reward itself expires.
  const uid2 = "temp_outlasts_pp_02";
  await claimWelcomeReward({
    uid: uid2,
    accountCreatedAtEpochMs: t0 - 30_000,
    env: TEST_ENV,
    db,
    nowEpochMs: t0,
  });
  const ppExpired = await processVerifiedPayPalEvent({
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 1_000,
    event: {
      id: "WH-EVT-MULTI-2",
      event_type: "BILLING.SUBSCRIPTION.EXPIRED",
      create_time: new Date(t0 + 1_000).toISOString(),
      resource: { id: "I-SUB-MULTI-02", custom_id: uid2 },
    },
  });
  assert.equal(ppExpired.httpStatus, 200);
  assert.equal(ppExpired.body.tier, "PRO");
  const ent2 = await readVerifiedEntitlementForUser({ uid: uid2, env: TEST_ENV, db, nowEpochMs: t0 + 2_000 });
  assert.equal(ent2.entitlement.tier, "PRO");
  assert.equal(ent2.entitlement.source, "welcome_reward");
});

test("End-to-end gift code flow: normalization, invalid, revoked/restored, exhausted, duplicate, rollback, and auth error messages", async () => {
  const db = new VersionedInMemoryFirestore();
  const t0 = Date.parse("2026-12-31T10:00:00Z");

  // 1. Admin creates a custom 2-use gift code using string numeric values (form-style)
  const created = await createGiftCodeAdmin({
    actorId: "admin_web_01",
    input: {
      rawCode: " nova–winter\u200B-2026 ",
      label: "Winter Promo",
      durationDays: "3" as unknown as number,
      maxUses: "2" as unknown as number,
      singleUse: false,
      expiresAtEpochMs: t0 + 7 * 24 * 60 * 60 * 1000,
    },
    db,
    nowEpochMs: t0,
  });
  assert.equal(created.httpStatus, 201);
  assert.equal(created.body.code, "NOVA-WINTER-2026");
  assert.equal(created.body.maxUses, 2);
  assert.equal(created.body.status, "active");

  // 2. Invalid code returns 404 GIFT_CODE_NOT_FOUND with descriptive message
  const invalidRes = await redeemGiftCode({
    uid: "android_user_01",
    rawCode: "NOVA-DOES-NOT-EXIST",
    env: TEST_ENV,
    db,
    nowEpochMs: t0,
  });
  assert.equal(invalidRes.httpStatus, 404);
  assert.equal(invalidRes.body.error, "GIFT_CODE_NOT_FOUND");
  assert.ok(String(invalidRes.body.message).toLowerCase().includes("not found"));

  // 3. Admin revokes code -> Android redemption returns GIFT_CODE_REVOKED
  const revokeRes = await setGiftCodeActiveAdmin({
    actorId: "admin_web_01",
    codeHashOrRawCode: String(created.body.codeHash),
    active: false,
    db,
    nowEpochMs: t0 + 1_000,
  });
  assert.equal(revokeRes.httpStatus, 200);
  assert.equal(revokeRes.body.status, "revoked");

  const revokedAttempt = await redeemGiftCode({
    uid: "android_user_01",
    rawCode: "NOVA-WINTER-2026",
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 2_000,
  });
  assert.equal(revokedAttempt.httpStatus, 400);
  assert.equal(revokedAttempt.body.error, "GIFT_CODE_REVOKED");
  assert.ok(String(revokedAttempt.body.message).toLowerCase().includes("revoked"));

  // 4. Admin restores code -> Android submits mixed-case code with Unicode dash & invisible char
  await setGiftCodeActiveAdmin({
    actorId: "admin_web_01",
    codeHashOrRawCode: String(created.body.codeHash),
    active: true,
    db,
    nowEpochMs: t0 + 3_000,
  });

  // 5. Simulate transient Firestore failure during updateDocumentIfUnchanged -> pending claim must roll back
  const origUpdate = db.updateDocumentIfUnchanged.bind(db);
  db.updateDocumentIfUnchanged = async () => {
    throw new Error("Simulated transient Firestore write error");
  };
  await assert.rejects(
    () =>
      redeemGiftCode({
        uid: "android_user_01",
        rawCode: "nova—winter\u00A0-2026",
        env: TEST_ENV,
        db,
        nowEpochMs: t0 + 4_000,
      }),
    /Simulated transient Firestore write error/,
  );
  db.updateDocumentIfUnchanged = origUpdate;

  // 6. User retries immediately after transient failure -> MUST succeed and activate Studio PRO
  const firstRedeem = await redeemGiftCode({
    uid: "android_user_01",
    rawCode: "  nova–winter\u200B-2026  ",
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 5_000,
  });
  assert.equal(firstRedeem.httpStatus, 200);
  assert.equal(firstRedeem.body.redeemed, true);
  assert.equal(firstRedeem.body.durationMs, 3 * 24 * 60 * 60 * 1000);
  assert.equal(firstRedeem.body.expiresAtEpochMs, t0 + 5_000 + 3 * 24 * 60 * 60 * 1000);

  // Entitlement & status endpoints confirm Studio PRO is active via gift_code
  const refreshed = await readVerifiedEntitlementForUser({
    uid: "android_user_01",
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 6_000,
  });
  assert.equal(refreshed.entitlement.tier, "PRO");
  assert.equal(refreshed.entitlement.source, "gift_code");
  assert.equal(refreshed.entitlement.isPro, true);

  // 7. Same user duplicate redemption rejected
  const dupAttempt = await redeemGiftCode({
    uid: "android_user_01",
    rawCode: "NOVA-WINTER-2026",
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 7_000,
  });
  assert.equal(dupAttempt.httpStatus, 409);
  assert.equal(dupAttempt.body.error, "CODE_ALREADY_REDEEMED_BY_USER");

  // 8. Second distinct user consumes final slot (2/2)
  const secondRedeem = await redeemGiftCode({
    uid: "android_user_02",
    rawCode: "NOVA-WINTER-2026",
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 8_000,
  });
  assert.equal(secondRedeem.httpStatus, 200);

  // 9. Third user hits multi-use redemption limit -> GIFT_CODE_EXHAUSTED
  const thirdRedeem = await redeemGiftCode({
    uid: "android_user_03",
    rawCode: "NOVA-WINTER-2026",
    env: TEST_ENV,
    db,
    nowEpochMs: t0 + 9_000,
  });
  assert.equal(thirdRedeem.httpStatus, 409);
  assert.equal(thirdRedeem.body.error, "GIFT_CODE_EXHAUSTED");
  assert.ok(String(thirdRedeem.body.message).toLowerCase().includes("limit"));
});

test("HTTP routing, OPTIONS preflight, and strict CORS allowlist on Pages Functions", async () => {
  const allowedOrigin = "https://nova-website-1tg.pages.dev";
  const untrustedOrigin = "https://evil.example";

  // 1. OPTIONS preflight on /api/rewards/redeem (both onRequest and onRequestOptions)
  for (const handler of [redeemOnRequest, redeemOptions]) {
    const res = await handler(
      makeContext(
        new Request("https://nova-website-1tg.pages.dev/api/rewards/redeem", {
          method: "OPTIONS",
          headers: {
            Origin: allowedOrigin,
            "Access-Control-Request-Method": "POST",
            "Access-Control-Request-Headers": "Authorization, Content-Type",
          },
        }),
      ),
    );
    assert.equal(res.status, 204);
    assert.equal(res.headers.get("allow"), "POST, OPTIONS");
    assert.equal(res.headers.get("access-control-allow-origin"), allowedOrigin);
    assert.equal(res.headers.get("access-control-allow-methods"), "POST, OPTIONS");
    assert.ok(res.headers.get("access-control-allow-headers")?.includes("Authorization"));
    assert.equal(res.headers.get("vary"), "Origin");
  }

  // 2. Untrusted origin must NOT receive Access-Control-Allow-Origin
  const evilPreflight = await redeemOnRequest(
    makeContext(
      new Request("https://nova-website-1tg.pages.dev/api/rewards/redeem", {
        method: "OPTIONS",
        headers: { Origin: untrustedOrigin },
      }),
    ),
  );
  assert.equal(evilPreflight.status, 204);
  assert.equal(evilPreflight.headers.get("access-control-allow-origin"), null);

  // 3. GET /api/rewards/redeem must return 405 JSON with Allow: POST, OPTIONS
  const getRes = await redeemOnRequest(
    makeContext(
      new Request("https://nova-website-1tg.pages.dev/api/rewards/redeem", {
        method: "GET",
        headers: { Origin: allowedOrigin },
      }),
    ),
  );
  assert.equal(getRes.status, 405);
  assert.equal(getRes.headers.get("allow"), "POST, OPTIONS");
  assert.equal(getRes.headers.get("access-control-allow-origin"), allowedOrigin);
  const getBody = (await getRes.json()) as Record<string, unknown>;
  assert.equal(getBody.ok, false);
  assert.equal(getBody.error, "METHOD_NOT_ALLOWED");

  // 4. POST without JSON content-type -> 415; POST without auth -> 401
  const wrongTypeRes = await redeemOnRequest(
    makeContext(
      new Request("https://nova-website-1tg.pages.dev/api/rewards/redeem", {
        method: "POST",
        headers: { Origin: allowedOrigin, "Content-Type": "text/plain" },
        body: "NOVA-TEST",
      }),
    ),
  );
  assert.equal(wrongTypeRes.status, 415);
  assert.equal(wrongTypeRes.headers.get("access-control-allow-origin"), allowedOrigin);

  const unauthRes = await redeemOnRequest(
    makeContext(
      new Request("https://nova-website-1tg.pages.dev/api/rewards/redeem", {
        method: "POST",
        headers: { Origin: allowedOrigin, "Content-Type": "application/json" },
        body: JSON.stringify({ code: "NOVA-TEST" }),
      }),
    ),
  );
  assert.equal(unauthRes.status, 401);
  assert.equal(unauthRes.headers.get("access-control-allow-origin"), allowedOrigin);

  // 5. OPTIONS preflight succeeds on all remaining authenticated endpoints
  const endpoints: Array<{
    url: string;
    handler: (ctx: PagesFunctionContext<PayPalWebhookEnv>) => Response | Promise<Response>;
    allow: string;
  }> = [
    { url: "https://nova-website-1tg.pages.dev/api/rewards/status", handler: statusOnRequest, allow: "GET, POST, OPTIONS" },
    { url: "https://nova-website-1tg.pages.dev/api/rewards/welcome", handler: welcomeOnRequest, allow: "POST, OPTIONS" },
    { url: "https://nova-website-1tg.pages.dev/api/rewards/referral", handler: referralOnRequest, allow: "GET, POST, OPTIONS" },
    { url: "https://nova-website-1tg.pages.dev/api/entitlement", handler: entitlementOnRequest, allow: "GET, POST, OPTIONS" },
    { url: "https://nova-website-1tg.pages.dev/api/admin/codes", handler: adminCodesOnRequest, allow: "GET, POST, PATCH, OPTIONS" },
    { url: "https://nova-website-1tg.pages.dev/api/admin/codes", handler: adminCodesOptions, allow: "GET, POST, PATCH, OPTIONS" },
    { url: "https://nova-website-1tg.pages.dev/api/admin/entitlement", handler: adminEntitlementOnRequest, allow: "POST, OPTIONS" },
  ];
  for (const ep of endpoints) {
    const r = await ep.handler(
      makeContext(
        new Request(ep.url, {
          method: "OPTIONS",
          headers: { Origin: "https://preview-abc.nova-website-1tg.pages.dev" },
        }),
      ),
    );
    assert.equal(r.status, 204, `Expected 204 for OPTIONS ${ep.url}`);
    assert.equal(r.headers.get("allow"), ep.allow, `Expected Allow=${ep.allow} for ${ep.url}`);
    assert.equal(
      r.headers.get("access-control-allow-origin"),
      "https://preview-abc.nova-website-1tg.pages.dev",
    );
  }
});


