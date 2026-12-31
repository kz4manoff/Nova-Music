import {
  type FirestoreClient,
  billingStatePath,
  entitlementPath,
  isValidFirestoreId,
  parseStoredEntitlement,
  paymentIndexPath,
  sanitizeDocId,
  serializeTransactionRecord,
  sha256Hex,
  subscriptionIndexPath,
  transactionPath,
  webhookEventPath,
} from "./firestore";
import { recomputeAndPersistUnifiedEntitlement } from "../rewards/engine";
import type {
  EntitlementDocument,
  EntitlementStatus,
  PayPalWebhookEnv,
  PayPalWebhookEvent,
  PayPalWebhookResource,
  SubscriptionTier,
  TransactionRecord,
} from "./types";

export interface EventProcessOutcome {
  httpStatus: number;
  body: Record<string, unknown>;
}

const SUBSCRIPTION_ACTIVATION_EVENTS = new Set([
  "BILLING.SUBSCRIPTION.ACTIVATED",
  "BILLING.SUBSCRIPTION.RE-ACTIVATED",
]);

const SUBSCRIPTION_CANCEL_EVENTS = new Set([
  "BILLING.SUBSCRIPTION.CANCELLED",
]);

const SUBSCRIPTION_EXPIRE_EVENTS = new Set([
  "BILLING.SUBSCRIPTION.EXPIRED",
]);

const SUBSCRIPTION_SUSPEND_EVENTS = new Set([
  "BILLING.SUBSCRIPTION.SUSPENDED",
]);

const PAYMENT_FAILED_EVENTS = new Set([
  "BILLING.SUBSCRIPTION.PAYMENT.FAILED",
  "PAYMENT.SALE.DENIED",
  "PAYMENT.CAPTURE.DENIED",
  "PAYMENT.CAPTURE.DECLINED",
]);

const PAYMENT_COMPLETED_EVENTS = new Set([
  "PAYMENT.SALE.COMPLETED",
  "PAYMENT.CAPTURE.COMPLETED",
]);

const REFUND_OR_REVERSAL_EVENTS = new Set([
  "PAYMENT.SALE.REFUNDED",
  "PAYMENT.SALE.REVERSED",
  "PAYMENT.CAPTURE.REFUNDED",
  "PAYMENT.CAPTURE.REVERSED",
]);

const ALL_HANDLED_EVENTS = new Set([
  ...SUBSCRIPTION_ACTIVATION_EVENTS,
  ...SUBSCRIPTION_CANCEL_EVENTS,
  ...SUBSCRIPTION_EXPIRE_EVENTS,
  ...SUBSCRIPTION_SUSPEND_EVENTS,
  ...PAYMENT_FAILED_EVENTS,
  ...PAYMENT_COMPLETED_EVENTS,
  ...REFUND_OR_REVERSAL_EVENTS,
]);

function parseEpochMs(raw: string | undefined): number {
  if (!raw) return 0;
  const parsed = Date.parse(raw);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : 0;
}

function parsePositiveAmount(resource: PayPalWebhookResource | undefined): number | null {
  const raw = resource?.amount?.total ??
    resource?.amount?.value ??
    resource?.billing_info?.last_payment?.amount?.value ??
    resource?.billing_info?.last_payment?.amount?.total;
  if (raw === undefined) return null;
  const num = Number(raw);
  if (!Number.isFinite(num)) return null;
  return num;
}

function parseFounderUids(rawEnv: string | undefined): Set<string> {
  const set = new Set<string>();
  if (!rawEnv || !rawEnv.trim()) return set;
  for (const part of rawEnv.split(",")) {
    const uid = part.trim();
    if (isValidFirestoreId(uid)) set.add(uid);
  }
  return set;
}

function parseAllowedPlanIds(rawEnv: string | undefined): Set<string> | null {
  const trimmed = (rawEnv ?? "").trim();
  if (!trimmed) return null;
  const set = new Set<string>();
  for (const part of trimmed.split(",")) {
    const planId = part.trim();
    if (planId) set.add(planId);
  }
  return set.size > 0 ? set : null;
}

function mapPlanToProductId(planId: string | undefined, env: PayPalWebhookEnv): string {
  const cleanPlan = (planId ?? "").trim();
  if (!cleanPlan) return "paypal_studio_pro";
  if (env.PAYPAL_PLAN_PRODUCT_MAP) {
    try {
      const parsed = JSON.parse(env.PAYPAL_PLAN_PRODUCT_MAP) as Record<string, unknown>;
      const mapped = parsed?.[cleanPlan];
      if (typeof mapped === "string" && mapped.trim()) {
        return mapped.trim().slice(0, 120);
      }
    } catch {
      // Ignore malformed optional override map and fall back to planId.
    }
  }
  return cleanPlan.slice(0, 120);
}

function extractSubscriptionId(eventType: string, resource: PayPalWebhookResource | undefined): string | null {
  if (!resource) return null;
  if (eventType.startsWith("BILLING.SUBSCRIPTION.") && isValidFirestoreId(resource.id)) {
    return resource.id;
  }
  if (isValidFirestoreId(resource.billing_agreement_id)) {
    return resource.billing_agreement_id;
  }
  return null;
}

function extractUpLinkResourceId(resource: PayPalWebhookResource | undefined): string | null {
  const upLink = resource?.links?.find((l) => l.rel === "up")?.href;
  if (!upLink) return null;
  try {
    const parsed = new URL(upLink);
    if (parsed.protocol !== "https:") return null;
    const segments = parsed.pathname.split("/").filter(Boolean);
    const last = segments[segments.length - 1];
    return isValidFirestoreId(last) ? last : null;
  } catch {
    return null;
  }
}

function extractPaymentResourceId(eventType: string, resource: PayPalWebhookResource | undefined): string | null {
  if (!resource) return null;
  if (!eventType.startsWith("PAYMENT.")) return null;

  if (isValidFirestoreId(resource.supplementary_data?.related_ids?.capture_id)) {
    return resource.supplementary_data.related_ids.capture_id;
  }

  // On refund/reversal events, resource.id is the new refund ID; resolve the original sale/capture via rel="up" first.
  if (REFUND_OR_REVERSAL_EVENTS.has(eventType)) {
    const parentPaymentId = extractUpLinkResourceId(resource);
    if (parentPaymentId) return parentPaymentId;
  }

  if (isValidFirestoreId(resource.id)) {
    return resource.id;
  }

  return extractUpLinkResourceId(resource);
}

function extractCustomUid(resource: PayPalWebhookResource | undefined): string | null {
  const raw = (resource?.custom_id ?? resource?.custom ?? "").trim();
  return isValidFirestoreId(raw) ? raw : null;
}

function computeNextEntitlement(params: {
  uid: string;
  eventId: string;
  eventType: string;
  eventTimeMs: number;
  nowEpochMs: number;
  resource: PayPalWebhookResource | undefined;
  existing: EntitlementDocument | null;
  productId: string;
  transactionId: string;
}): { entitlement: EntitlementDocument; txStatus: EntitlementStatus; isSubscription: boolean } {
  const { uid, eventId, eventType, eventTimeMs, nowEpochMs, resource, existing, productId, transactionId } = params;
  const startMs = parseEpochMs(resource?.start_time) ||
    parseEpochMs(resource?.create_time) ||
    existing?.startedAtEpochMs ||
    nowEpochMs;
  const nextBillingMs = parseEpochMs(resource?.billing_info?.next_billing_time);
  const existingExpiresMs = existing?.expiresAtEpochMs ?? 0;

  let tier: SubscriptionTier = "FREE";
  let status: EntitlementStatus = "none";
  let expiresAtEpochMs = existingExpiresMs;
  let isAutoRenewing = false;
  let isSubscription = eventType.startsWith("BILLING.SUBSCRIPTION.") || Boolean(resource?.billing_agreement_id);

  if (SUBSCRIPTION_ACTIVATION_EVENTS.has(eventType)) {
    tier = "PRO";
    status = "active";
    expiresAtEpochMs = nextBillingMs || existingExpiresMs;
    isAutoRenewing = true;
    isSubscription = true;
  } else if (SUBSCRIPTION_CANCEL_EVENTS.has(eventType)) {
    const stillActivePeriod = nextBillingMs > nowEpochMs
      ? nextBillingMs
      : existingExpiresMs > nowEpochMs
        ? existingExpiresMs
        : 0;
    if (stillActivePeriod > nowEpochMs) {
      tier = "PRO";
      status = "canceled";
      expiresAtEpochMs = stillActivePeriod;
    } else {
      tier = "FREE";
      status = "expired";
      expiresAtEpochMs = nextBillingMs || existingExpiresMs || nowEpochMs;
    }
    isAutoRenewing = false;
    isSubscription = true;
  } else if (SUBSCRIPTION_EXPIRE_EVENTS.has(eventType)) {
    tier = "FREE";
    status = "expired";
    expiresAtEpochMs = nextBillingMs || existingExpiresMs || nowEpochMs;
    isAutoRenewing = false;
    isSubscription = true;
  } else if (SUBSCRIPTION_SUSPEND_EVENTS.has(eventType)) {
    tier = "FREE";
    status = "on_hold";
    expiresAtEpochMs = nextBillingMs || existingExpiresMs;
    isAutoRenewing = false;
    isSubscription = true;
  } else if (PAYMENT_FAILED_EVENTS.has(eventType)) {
    tier = "FREE";
    status = "on_hold";
    expiresAtEpochMs = existingExpiresMs;
    isAutoRenewing = false;
  } else if (PAYMENT_COMPLETED_EVENTS.has(eventType)) {
    tier = "PRO";
    status = "active";
    expiresAtEpochMs = nextBillingMs || existingExpiresMs;
    isAutoRenewing = isSubscription;
  } else if (REFUND_OR_REVERSAL_EVENTS.has(eventType)) {
    tier = "FREE";
    status = "revoked";
    expiresAtEpochMs = nowEpochMs;
    isAutoRenewing = false;
  }

  return {
    entitlement: {
      uid,
      tier,
      status,
      accessType: "subscription",
      productId,
      startedAtEpochMs: startMs,
      expiresAtEpochMs,
      transactionId,
      isAutoRenewing,
      verifiedAtEpochMs: nowEpochMs,
      source: "paypal_server",
      serverVerified: true,
      isPro: tier === "PRO",
      permanent: false,
      plan: "subscription",
      provider: "paypal",
      subscriptionStatus: status,
      paypalSubscriptionId: isSubscription ? transactionId : null,
      lastEventTimeMs: eventTimeMs || nowEpochMs,
      lastEventId: eventId,
    },
    txStatus: status,
    isSubscription,
  };
}

/**
 * Processes a **PayPal-signature-verified** webhook event idempotently and updates
 * Firestore Studio PRO membership only after full event and ownership validation.
 */
export async function processVerifiedPayPalEvent(params: {
  event: PayPalWebhookEvent;
  env: PayPalWebhookEnv;
  db: FirestoreClient;
  nowEpochMs?: number;
}): Promise<EventProcessOutcome> {
  const { event, env, db } = params;
  const nowEpochMs = params.nowEpochMs ?? Date.now();
  const eventId = event.id!.trim();
  const eventType = event.event_type!.trim();
  const eventTimeMs = parseEpochMs(event.create_time) || nowEpochMs;
  const resource = event.resource;

  // Step 1: Atomic idempotency claim (fails closed on duplicate/concurrent delivery).
  const eventRefPath = webhookEventPath(eventId);
  const claimed = await db.createDocumentIfAbsent(eventRefPath, {
    eventId,
    eventType,
    status: "processing",
    claimedAtEpochMs: nowEpochMs,
    eventTimeMs,
  });
  if (!claimed) {
    const existingEvent = await db.getDocument(eventRefPath);
    const existingStatus = typeof existingEvent?.status === "string" ? existingEvent.status : "processed";
    if (existingStatus === "processing") {
      return {
        httpStatus: 409,
        body: { ok: false, duplicate: true, inProgress: true, eventId },
      };
    }
    return {
      httpStatus: 200,
      body: { ok: true, duplicate: true, status: existingStatus, eventId },
    };
  }

  try {
    // Ignore unrelated webhook event types cleanly so PayPal stops retrying them.
    if (!ALL_HANDLED_EVENTS.has(eventType)) {
      await db.setDocument(eventRefPath, {
        eventId,
        eventType,
        status: "ignored",
        reason: "unhandled_event_type",
        processedAtEpochMs: nowEpochMs,
        eventTimeMs,
      });
      return {
        httpStatus: 200,
        body: { ok: true, ignored: true, eventId, eventType },
      };
    }

    // Validate optional plan ID allowlist on subscription events.
    const allowedPlans = parseAllowedPlanIds(env.PAYPAL_ALLOWED_PLAN_IDS);
    const rawPlanId = typeof resource?.plan_id === "string" ? resource.plan_id.trim() : "";
    if (allowedPlans && eventType.startsWith("BILLING.SUBSCRIPTION.") && rawPlanId && !allowedPlans.has(rawPlanId)) {
      await db.setDocument(eventRefPath, {
        eventId,
        eventType,
        status: "ignored",
        reason: "plan_not_allowed",
        processedAtEpochMs: nowEpochMs,
        eventTimeMs,
      });
      return {
        httpStatus: 200,
        body: { ok: true, ignored: true, reason: "plan_not_allowed", eventId },
      };
    }

    // Reject completed payments with explicit zero/negative values.
    if (PAYMENT_COMPLETED_EVENTS.has(eventType)) {
      const amount = parsePositiveAmount(resource);
      if (amount !== null && amount <= 0) {
        await db.setDocument(eventRefPath, {
          eventId,
          eventType,
          status: "ignored",
          reason: "non_positive_amount",
          processedAtEpochMs: nowEpochMs,
          eventTimeMs,
        });
        return {
          httpStatus: 200,
          body: { ok: true, ignored: true, reason: "non_positive_amount", eventId },
        };
      }
    }

    // Step 2: Resolve authoritative Firebase UID from server bindings (or validated custom_id).
    const subscriptionId = extractSubscriptionId(eventType, resource);
    const paymentId = extractPaymentResourceId(eventType, resource);
    const customUid = extractCustomUid(resource);

    let boundSubUid: string | null = null;
    let boundSubPlanId: string | undefined;
    if (subscriptionId) {
      const subDoc = await db.getDocument(subscriptionIndexPath(subscriptionId));
      if (typeof subDoc?.uid === "string" && isValidFirestoreId(subDoc.uid)) {
        boundSubUid = subDoc.uid;
      }
      if (typeof subDoc?.planId === "string" && subDoc.planId.trim()) {
        boundSubPlanId = subDoc.planId.trim();
      }
    }

    let boundPayUid: string | null = null;
    let boundPayProductId: string | undefined;
    if (paymentId) {
      const payDoc = await db.getDocument(paymentIndexPath(paymentId));
      if (typeof payDoc?.uid === "string" && isValidFirestoreId(payDoc.uid)) {
        boundPayUid = payDoc.uid;
      }
      if (typeof payDoc?.productId === "string" && payDoc.productId.trim()) {
        boundPayProductId = payDoc.productId.trim();
      }
    }

    // Prevent cross-account binding hijack if payload custom_id disagrees with stored server binding.
    const existingBoundUid = boundSubUid ?? boundPayUid;
    if (existingBoundUid && customUid && existingBoundUid !== customUid) {
      await db.setDocument(eventRefPath, {
        eventId,
        eventType,
        status: "rejected",
        reason: "uid_mismatch",
        processedAtEpochMs: nowEpochMs,
        eventTimeMs,
      });
      return {
        httpStatus: 409,
        body: { ok: false, error: "UID_MISMATCH", eventId },
      };
    }

    const uid = existingBoundUid ?? customUid;
    if (!uid) {
      await db.setDocument(eventRefPath, {
        eventId,
        eventType,
        status: "ignored",
        reason: "missing_uid_binding",
        processedAtEpochMs: nowEpochMs,
        eventTimeMs,
      });
      return {
        httpStatus: 200,
        body: { ok: true, ignored: true, reason: "missing_uid_binding", eventId },
      };
    }

    // Step 3: Load existing entitlement to enforce FOUNDER PRO protection & event ordering.
    const existing = parseStoredEntitlement(await db.getDocument(entitlementPath(uid)));
    const founderUids = parseFounderUids(env.FOUNDER_PRO_UIDS);
    const isFounderProtected = founderUids.has(uid) ||
      (existing?.tier === "FOUNDER_PRO" && existing.source === "founder_grant" && existing.serverVerified);

    const productId = mapPlanToProductId(rawPlanId || boundSubPlanId || boundPayProductId, env);
    const rawTxId = (eventType.startsWith("PAYMENT.") && isValidFirestoreId(resource?.id))
      ? resource!.id!
      : (subscriptionId || eventId);
    const transactionId = sanitizeDocId(rawTxId);
    const orderId = sanitizeDocId(
      resource?.supplementary_data?.related_ids?.order_id ||
        resource?.id ||
        subscriptionId ||
        eventId,
    );

    // Record server-side lookup indices for future renewals/cancels/refunds.
    if (subscriptionId) {
      await db.setDocument(subscriptionIndexPath(subscriptionId), {
        uid,
        subscriptionId,
        planId: rawPlanId || boundSubPlanId || "",
        updatedAtEpochMs: nowEpochMs,
      });
    }
    if (paymentId) {
      await db.setDocument(paymentIndexPath(paymentId), {
        uid,
        paymentId,
        subscriptionId: subscriptionId || "",
        productId,
        updatedAtEpochMs: nowEpochMs,
      });
    }

    // Protect permanent FOUNDER PRO users from being downgraded by PayPal lifecycle events.
    if (isFounderProtected) {
      await db.setDocument(eventRefPath, {
        eventId,
        eventType,
        uid,
        status: "processed",
        reason: "founder_pro_protected",
        processedAtEpochMs: nowEpochMs,
        eventTimeMs,
      });
      return {
        httpStatus: 200,
        body: { ok: true, eventId, tier: "FOUNDER_PRO", preserved: true },
      };
    }

    // Keep manual Admin/permanent PRO grants strictly separate from PayPal subscription lifecycle events.
    // Never downgrade or overwrite an active admin or permanent manual grant when a PayPal webhook fires.
    const isActiveManualOrAdminGrant = existing != null &&
      (existing.source === "admin" || existing.source === "admin_grant" || existing.source === "manual") &&
      existing.serverVerified &&
      existing.tier === "PRO" &&
      existing.status === "active" &&
      (existing.accessType === "lifetime" ||
        existing.permanent === true ||
        existing.expiresAtEpochMs === null ||
        existing.expiresAtEpochMs === 0 ||
        existing.expiresAtEpochMs > nowEpochMs);

    if (isActiveManualOrAdminGrant) {
      await db.setDocument(eventRefPath, {
        eventId,
        eventType,
        uid,
        status: "processed",
        reason: existing.source === "manual" ? "manual_grant_preserved" : "admin_grant_preserved",
        processedAtEpochMs: nowEpochMs,
        eventTimeMs,
      });
      return {
        httpStatus: 200,
        body: { ok: true, eventId, tier: "PRO", source: existing.source, preserved: true },
      };
    }

    // Guard against stale, out-of-order webhook deliveries overwriting newer PayPal state.
    const existingBilling = parseStoredEntitlement(await db.getDocument(billingStatePath(uid)));
    const billingRef = existingBilling?.source === "paypal_server"
      ? existingBilling
      : (existing?.source === "paypal_server" ? existing : null);

    if (
      billingRef &&
      typeof billingRef.lastEventTimeMs === "number" &&
      billingRef.lastEventTimeMs > eventTimeMs
    ) {
      await db.setDocument(eventRefPath, {
        eventId,
        eventType,
        uid,
        status: "ignored",
        reason: "stale_event",
        processedAtEpochMs: nowEpochMs,
        eventTimeMs,
      });
      return {
        httpStatus: 200,
        body: { ok: true, ignored: true, stale: true, eventId },
      };
    }

    // Step 4: Compute new PayPal billing state, persist it independently, and recompute unified entitlement.
    // This guarantees PayPal lifecycle events never wipe active Welcome/Referral/Gift rewards,
    // and temporary reward expirations never wipe an active PayPal subscription.
    const { entitlement, txStatus, isSubscription } = computeNextEntitlement({
      uid,
      eventId,
      eventType,
      eventTimeMs,
      nowEpochMs,
      resource,
      existing: billingRef ?? existing,
      productId,
      transactionId,
    });

    const tokenHash = await sha256Hex(`${eventId}:${transactionId}`);
    const txRecord: TransactionRecord = {
      uid,
      transactionId,
      productId,
      orderId,
      purchaseTokenHash: tokenHash,
      isSubscription,
      status: txStatus,
      startedAtEpochMs: entitlement.startedAtEpochMs,
      expiresAtEpochMs: entitlement.expiresAtEpochMs ?? 0,
      recordedAtEpochMs: nowEpochMs,
      source: "paypal_server",
    };

    await db.setDocument(billingStatePath(uid), entitlement as unknown as Record<string, unknown>);
    const unified = await recomputeAndPersistUnifiedEntitlement({
      uid,
      env,
      db,
      nowEpochMs,
      persist: true,
      billingOverride: entitlement,
    });
    await db.setDocument(transactionPath(uid, `${transactionId}_${sanitizeDocId(eventId).slice(0, 24)}`), serializeTransactionRecord(txRecord));

    await db.setDocument(eventRefPath, {
      eventId,
      eventType,
      uid,
      tier: unified.entitlement.tier,
      entitlementStatus: unified.entitlement.status,
      billingStatus: entitlement.status,
      status: "processed",
      processedAtEpochMs: nowEpochMs,
      eventTimeMs,
    });

    return {
      httpStatus: 200,
      body: {
        ok: true,
        eventId,
        eventType,
        tier: unified.entitlement.tier,
        status: unified.entitlement.status,
      },
    };
  } catch (err) {
    // Release the processing lock on transient errors so PayPal's retry can succeed cleanly.
    await db.deleteDocument(eventRefPath).catch(() => {});
    throw err;
  }
}
