import { verifyFirebaseUserIdToken } from "../../lib/entitlement/verify";
import { FirestoreApiError, createFirestoreClient } from "../../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../../lib/paypal/types";
import { claimWelcomeReward } from "../../lib/rewards/engine";

function jsonResponse(
  body: Record<string, unknown>,
  status: number,
  extraHeaders: Record<string, string> = {},
): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
      ...extraHeaders,
    },
  });
}

/**
 * Cloudflare Pages Function: POST /api/rewards/welcome
 * Claims the one-time 7-day Welcome Studio PRO reward for a genuinely new Firebase account.
 * Verifies account creation time strictly server-side from Firebase Auth metadata.
 */
export async function onRequest(context: PagesFunctionContext<PayPalWebhookEnv>): Promise<Response> {
  const { request, env } = context;

  if (request.method !== "POST") {
    return jsonResponse({ ok: false, error: "METHOD_NOT_ALLOWED" }, 405, { Allow: "POST" });
  }

  const auth = await verifyFirebaseUserIdToken({
    authHeader: request.headers.get("authorization"),
    env,
  });
  if (!auth.ok) {
    return jsonResponse({ ok: false, error: auth.error }, auth.status);
  }

  try {
    const db = await createFirestoreClient(env);
    const outcome = await claimWelcomeReward({
      uid: auth.uid,
      accountCreatedAtEpochMs: auth.createdAtEpochMs,
      env,
      db,
    });
    return jsonResponse(outcome.body, outcome.httpStatus);
  } catch (err) {
    if (err instanceof FirestoreApiError) {
      if (err.status === 500) {
        return jsonResponse({ ok: false, error: "BACKEND_NOT_CONFIGURED", code: err.code }, 500);
      }
      return jsonResponse({ ok: false, error: "REWARDS_SERVER_UNAVAILABLE" }, 503);
    }
    console.error("Welcome reward error:", err instanceof Error ? err.message : "unknown");
    return jsonResponse({ ok: false, error: "INTERNAL_ERROR" }, 500);
  }
}
