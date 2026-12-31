import { verifyFirebaseUserIdToken } from "../../lib/entitlement/verify";
import { FirestoreApiError, createFirestoreClient } from "../../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../../lib/paypal/types";
import { buildRewardsStatus } from "../../lib/rewards/engine";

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

function resolveOrigin(request: Request): string {
  try {
    const url = new URL(request.url);
    if (url.protocol === "https:") return url.origin;
  } catch {
    // Fallback to canonical official website origin.
  }
  return "https://nova-website-1tg.pages.dev";
}

/**
 * Cloudflare Pages Function: GET / POST /api/rewards/status
 * Returns unified Studio PRO entitlement + Welcome, Invite/Referral, and Redeem Gift Code status.
 * Requires a valid Firebase ID token in `Authorization: Bearer <idToken>`.
 */
export async function onRequest(context: PagesFunctionContext<PayPalWebhookEnv>): Promise<Response> {
  const { request, env } = context;

  if (request.method !== "GET" && request.method !== "POST") {
    return jsonResponse({ ok: false, error: "METHOD_NOT_ALLOWED" }, 405, { Allow: "GET, POST" });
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
    const status = await buildRewardsStatus({
      uid: auth.uid,
      env,
      db,
      accountCreatedAtEpochMs: auth.createdAtEpochMs,
      baseUrl: resolveOrigin(request),
    });
    return jsonResponse(status, 200);
  } catch (err) {
    if (err instanceof FirestoreApiError) {
      if (err.status === 500) {
        return jsonResponse({ ok: false, error: "BACKEND_NOT_CONFIGURED", code: err.code }, 500);
      }
      return jsonResponse({ ok: false, error: "REWARDS_SERVER_UNAVAILABLE" }, 503);
    }
    console.error("Rewards status error:", err instanceof Error ? err.message : "unknown");
    return jsonResponse({ ok: false, error: "INTERNAL_ERROR" }, 500);
  }
}
