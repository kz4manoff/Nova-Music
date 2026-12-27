import * as admin from "firebase-admin";
import { onRequest } from "firebase-functions/v2/https";
import { onMessagePublished } from "firebase-functions/v2/pubsub";
import { defineSecret } from "firebase-functions/params";
import {
  EntitlementDocument,
  LIFETIME_PRODUCT_ID,
  TransactionRecord,
  buildFounderEntitlement,
  entitlementDocPath,
  hashPurchaseToken,
  isAllowedProductId,
  isFounderProUid,
  isProtectedFromPlayOverwrite,
  isValidUid,
  normalizeStoredEntitlement,
  purchaseTokenIndexPath,
  resolveEffectiveEntitlement,
  transactionDocPath,
} from "./entitlement";
import {
  PlayVerificationError,
  decodePlayRtdnMessage,
  verifyPlayPurchaseWithGoogle,
} from "./playBilling";

if (!admin.apps.length) {
  admin.initializeApp();
}

const db = admin.firestore();

/**
 * Secret containing comma-separated real Firebase UIDs granted permanent FOUNDER PRO access.
 * Set via:
 *   firebase functions:secrets:set FOUNDER_PRO_UIDS
 * NEVER hardcode UIDs in source code or client APK.
 */
const FOUNDER_PRO_UIDS = defineSecret("FOUNDER_PRO_UIDS");

const PLAY_RTDN_TOPIC = "play-billing-rtdn";

function readFounderEnv(): string | undefined {
  try {
    return FOUNDER_PRO_UIDS.value() || process.env.FOUNDER_PRO_UIDS;
  } catch {
    return process.env.FOUNDER_PRO_UIDS;
  }
}

async function authenticateBearer(authHeader: string | undefined): Promise<string> {
  if (!authHeader || !authHeader.startsWith("Bearer ")) {
    throw new PlayVerificationError(401, "UNAUTHENTICATED", "Missing Firebase ID token.");
  }
  const idToken = authHeader.slice("Bearer ".length).trim();
  if (!idToken) {
    throw new PlayVerificationError(401, "UNAUTHENTICATED", "Empty Firebase ID token.");
  }
  try {
    const decoded = await admin.auth().verifyIdToken(idToken, true);
    if (!isValidUid(decoded.uid)) {
      throw new PlayVerificationError(401, "INVALID_UID", "Invalid authenticated user ID.");
    }
    return decoded.uid;
  } catch {
    throw new PlayVerificationError(401, "INVALID_TOKEN", "Invalid or expired Firebase ID token.");
  }
}

async function persistEntitlementAndTransaction(params: {
  uid: string;
  entitlement: EntitlementDocument;
  purchaseTokenHash: string;
  orderId: string;
  isSubscription: boolean;
}) {
  const entRef = db.doc(entitlementDocPath(params.uid));
  const userRef = db.doc(`users/${params.uid}`);
  const txRef = db.doc(transactionDocPath(params.uid, params.entitlement.transactionId));
  const indexRef = db.doc(purchaseTokenIndexPath(params.purchaseTokenHash));
  const nowEpochMs = Date.now();

  await db.runTransaction(async (tx) => {
    const existingIndex = await tx.get(indexRef);
    if (existingIndex.exists) {
      const boundUid = existingIndex.data()?.uid;
      if (boundUid && boundUid !== params.uid) {
        throw new PlayVerificationError(
          403,
          "TOKEN_ALREADY_CLAIMED",
          "This Google Play purchase is already linked to another NOVA MUSIC account.",
        );
      }
    }

    const existingEntSnap = await tx.get(entRef);
    const existingUserSnap = await tx.get(userRef);
    const existingPriv = existingEntSnap.exists
      ? normalizeStoredEntitlement(params.uid, existingEntSnap.data(), nowEpochMs)
      : null;
    const existingUser = existingUserSnap.exists
      ? normalizeStoredEntitlement(params.uid, existingUserSnap.data(), nowEpochMs)
      : null;
    const preserveHigherGrant = isProtectedFromPlayOverwrite(existingPriv, params.uid, nowEpochMs) ||
      isProtectedFromPlayOverwrite(existingUser, params.uid, nowEpochMs);

    const txRecord: TransactionRecord = {
      uid: params.uid,
      transactionId: params.entitlement.transactionId,
      productId: params.entitlement.productId,
      orderId: params.orderId,
      purchaseTokenHash: params.purchaseTokenHash,
      isSubscription: params.isSubscription,
      status: params.entitlement.status,
      startedAtEpochMs: params.entitlement.startedAtEpochMs,
      expiresAtEpochMs: params.entitlement.expiresAtEpochMs ?? 0,
      recordedAtEpochMs: nowEpochMs,
      source: params.entitlement.source,
    };

    if (!preserveHigherGrant) {
      tx.set(entRef, params.entitlement, { merge: false });
    }
    tx.set(txRef, txRecord, { merge: false });
    tx.set(
      indexRef,
      {
        uid: params.uid,
        productId: params.entitlement.productId,
        isSubscription: params.isSubscription,
        updatedAtEpochMs: nowEpochMs,
      },
      { merge: true },
    );
  });
}

export const verifyPlayPurchase = onRequest(
  {
    region: "us-central1",
    secrets: [FOUNDER_PRO_UIDS],
    cors: false,
    maxInstances: 10,
  },
  async (req, res) => {
    res.set("Cache-Control", "no-store");
    if (req.method !== "POST") {
      res.status(405).json({ error: "METHOD_NOT_ALLOWED" });
      return;
    }

    try {
      const uid = await authenticateBearer(req.headers.authorization);
      const body = (req.body && typeof req.body === "object") ? req.body as Record<string, unknown> : {};
      const action = typeof body.action === "string" ? body.action : "sync_entitlement";
      const founderEnv = readFounderEnv();
      const nowEpochMs = Date.now();

      // Always honor backend-configured FOUNDER PRO UID secret first (never client-supplied)
      if (isFounderProUid(uid, founderEnv)) {
        const founderDoc = buildFounderEntitlement(uid, nowEpochMs);
        await db.doc(entitlementDocPath(uid)).set(founderDoc, { merge: false });
        res.status(200).json({ entitlement: founderDoc });
        return;
      }

      if (action === "sync_entitlement" || action === "restore_purchases" || action === "restore") {
        const [privateSnap, userSnap] = await Promise.all([
          db.doc(entitlementDocPath(uid)).get(),
          db.doc(`users/${uid}`).get(),
        ]);
        const privDoc = privateSnap.exists
          ? normalizeStoredEntitlement(uid, privateSnap.data(), nowEpochMs)
          : null;
        const userDoc = userSnap.exists
          ? normalizeStoredEntitlement(uid, userSnap.data(), nowEpochMs)
          : null;
        const effective = resolveEffectiveEntitlement(uid, privDoc, userDoc, nowEpochMs);
        res.status(200).json({ entitlement: effective });
        return;
      }

      if (action !== "verify_play_purchase") {
        res.status(400).json({ error: "UNKNOWN_ACTION" });
        return;
      }

      const productId = body.productId;
      const purchaseToken = body.purchaseToken;
      const isSubscription = body.isSubscription === true;
      const orderIdHint = typeof body.orderId === "string" ? body.orderId.slice(0, 128) : "";

      if (!isAllowedProductId(productId)) {
        res.status(400).json({ error: "INVALID_PRODUCT_ID" });
        return;
      }
      if (typeof purchaseToken !== "string" || purchaseToken.length < 16 || purchaseToken.length > 2048) {
        res.status(400).json({ error: "INVALID_PURCHASE_TOKEN" });
        return;
      }

      const verified = await verifyPlayPurchaseWithGoogle({
        uid,
        productId,
        purchaseToken,
        isSubscription: isSubscription && productId !== LIFETIME_PRODUCT_ID,
        orderIdHint,
        nowEpochMs,
      });

      await persistEntitlementAndTransaction({
        uid,
        entitlement: verified.entitlement,
        purchaseTokenHash: hashPurchaseToken(purchaseToken),
        orderId: verified.orderId,
        isSubscription: verified.isSubscription,
      });

      res.status(200).json({
        entitlement: verified.entitlement,
        acknowledgedByServer: false,
      });
    } catch (err) {
      if (err instanceof PlayVerificationError) {
        res.status(err.statusCode).json({ error: err.code, message: err.message });
        return;
      }
      console.error("verifyPlayPurchase internal failure:", err instanceof Error ? err.message : "unknown");
      res.status(500).json({ error: "VERIFICATION_FAILED", message: "Unable to verify purchase right now." });
    }
  },
);

export const handlePlayRtdn = onMessagePublished(
  {
    topic: PLAY_RTDN_TOPIC,
    region: "us-central1",
    secrets: [FOUNDER_PRO_UIDS],
    maxInstances: 10,
  },
  async (event) => {
    const decoded = decodePlayRtdnMessage(event.data?.message?.data);
    if (!decoded?.purchaseToken) {
      return;
    }

    const tokenHash = hashPurchaseToken(decoded.purchaseToken);
    const indexSnap = await db.doc(purchaseTokenIndexPath(tokenHash)).get();
    if (!indexSnap.exists) {
      return;
    }

    const uid = indexSnap.data()?.uid;
    const productId = decoded.productId || indexSnap.data()?.productId;
    if (!isValidUid(uid) || !isAllowedProductId(productId)) {
      return;
    }

    // Never downgrade a backend-configured FOUNDER PRO account on subscription expiry events
    if (isFounderProUid(uid, readFounderEnv())) {
      await db.doc(entitlementDocPath(uid)).set(buildFounderEntitlement(uid), { merge: false });
      return;
    }

    const verified = await verifyPlayPurchaseWithGoogle({
      uid,
      productId,
      purchaseToken: decoded.purchaseToken,
      isSubscription: decoded.isSubscription && productId !== LIFETIME_PRODUCT_ID,
    });

    await persistEntitlementAndTransaction({
      uid,
      entitlement: verified.entitlement,
      purchaseTokenHash: tokenHash,
      orderId: verified.orderId,
      isSubscription: verified.isSubscription,
    });
  },
);
