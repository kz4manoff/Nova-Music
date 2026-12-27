import assert from "node:assert/strict";
import test from "node:test";
import {
  buildFounderEntitlement,
  buildFreeEntitlement,
  isAllowedProductId,
  isEntitlementActive,
  isFounderProUid,
  parseFounderProUids,
} from "../lib/entitlement.js";
import {
  decodePlayRtdnMessage,
  mapOneTimePurchaseState,
  mapSubscriptionState,
} from "../lib/playBilling.js";

test("parseFounderProUids returns empty set when secret unset and ignores invalid entries", () => {
  assert.equal(parseFounderProUids(undefined).size, 0);
  assert.equal(parseFounderProUids("  ").size, 0);
  const parsed = parseFounderProUids("uid_alpha_1, ../bad , uid_beta_2");
  assert.equal(parsed.size, 2);
  assert.equal(parsed.has("uid_alpha_1"), true);
  assert.equal(parsed.has("uid_beta_2"), true);
  assert.equal(isFounderProUid("uid_alpha_1", "uid_alpha_1,uid_beta_2"), true);
  assert.equal(isFounderProUid("uid_other", "uid_alpha_1,uid_beta_2"), false);
});

test("buildFounderEntitlement grants permanent FOUNDER_PRO access bound to UID", () => {
  const now = 1_766_800_000_000;
  const doc = buildFounderEntitlement("founder_uid_1", now);
  assert.equal(doc.tier, "FOUNDER_PRO");
  assert.equal(doc.source, "founder_grant");
  assert.equal(doc.serverVerified, true);
  assert.equal(isEntitlementActive(doc, "founder_uid_1", now + 999_999_999_999), true);
  assert.equal(isEntitlementActive(doc, "someone_else", now), false);
});

test("buildFreeEntitlement never unlocks PRO", () => {
  const doc = buildFreeEntitlement("free_uid_1", 1_766_800_000_000);
  assert.equal(doc.tier, "FREE");
  assert.equal(isEntitlementActive(doc, "free_uid_1"), false);
});

test("product allowlist restricts verification to NOVA Studio PRO SKUs", () => {
  assert.equal(isAllowedProductId("nova_studio_pro_monthly"), true);
  assert.equal(isAllowedProductId("nova_studio_pro_annual"), true);
  assert.equal(isAllowedProductId("nova_studio_pro_lifetime"), true);
  assert.equal(isAllowedProductId("fake_free_pro"), false);
});

test("Play subscription & one-time state mapping handles expiry, grace, cancel, hold, revoke", () => {
  const now = 1_766_800_000_000;
  const future = now + 86_400_000;
  const past = now - 86_400_000;

  assert.equal(mapSubscriptionState("SUBSCRIPTION_STATE_ACTIVE", true, future, now), "active");
  assert.equal(mapSubscriptionState("SUBSCRIPTION_STATE_ACTIVE", false, future, now), "canceled");
  assert.equal(mapSubscriptionState("SUBSCRIPTION_STATE_IN_GRACE_PERIOD", true, future, now), "grace");
  assert.equal(mapSubscriptionState("SUBSCRIPTION_STATE_CANCELED", false, future, now), "canceled");
  assert.equal(mapSubscriptionState("SUBSCRIPTION_STATE_CANCELED", false, past, now), "expired");
  assert.equal(mapSubscriptionState("SUBSCRIPTION_STATE_ON_HOLD", false, future, now), "on_hold");
  assert.equal(mapSubscriptionState("SUBSCRIPTION_STATE_EXPIRED", false, past, now), "expired");
  assert.equal(mapSubscriptionState("SUBSCRIPTION_STATE_REVOKED", false, future, now), "revoked");

  assert.equal(mapOneTimePurchaseState(0), "active");
  assert.equal(mapOneTimePurchaseState(1), "revoked");
  assert.equal(mapOneTimePurchaseState(2), "on_hold");
});

test("decodePlayRtdnMessage rejects wrong package and decodes subscription/product events", () => {
  const wrongPkg = Buffer.from(JSON.stringify({
    packageName: "com.other.app",
    subscriptionNotification: { purchaseToken: "tok_1234567890", subscriptionId: "nova_studio_pro_monthly" },
  })).toString("base64");
  assert.equal(decodePlayRtdnMessage(wrongPkg), null);

  const valid = Buffer.from(JSON.stringify({
    packageName: "com.novamusic.player",
    subscriptionNotification: {
      purchaseToken: "tok_1234567890",
      subscriptionId: "nova_studio_pro_monthly",
      notificationType: 2,
    },
  })).toString("base64");
  const decoded = decodePlayRtdnMessage(valid);
  assert.equal(decoded?.isSubscription, true);
  assert.equal(decoded?.productId, "nova_studio_pro_monthly");
  assert.equal(decoded?.purchaseToken, "tok_1234567890");
});
