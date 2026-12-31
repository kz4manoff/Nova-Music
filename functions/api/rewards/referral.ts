import { verifyFirebaseUserIdToken } from "../../lib/entitlement/verify";
import { buildCorsHeaders, handleCorsPreflight } from "../../lib/http/cors";
import { FirestoreApiError, createFirestoreClient } from "../../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../../lib/paypal/types";
import { claimReferralReward, getOrCreateReferralProfile } from "../../lib/rewards/engine";

const ALLOWED_METHODS = "GET, POST, OPTIONS";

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
    // Fallback to canonical website origin.
  }
  return "https://nova-website-1tg.pages.dev";
}

export function onRequestOptions(context: PagesFunctionContext<PayPalWebhookEnv>): Response {
  return handleCorsPreflight(context.request, context.env, ALLOWED_METHODS);
}

/**
 * Cloudflare Pages Function:
 * - GET  /api/rewards/referral -> fetch or generate user's unique referral code & invite link.
 * - POST /api/rewards/referral -> validate `{ code }` and grant 24 hours PRO to a new invited account.
 */
export async function onRequest(context: PagesFunctionContext<PayPalWebhookEnv>): Promise<Response> {
  const { request, env } = context;

  if (request.method === "OPTIONS") {
    return handleCorsPreflight(request, env, ALLOWED_METHODS);
  }

  const cors = buildCorsHeaders(request, env);

  if (request.method !== "GET" && request.method !== "POST") {
    return jsonResponse(
      { ok: false, error: "METHOD_NOT_ALLOWED" },
      405,
      { Allow: ALLOWED_METHODS, ...cors },
    );
  }

  const auth = await verifyFirebaseUserIdToken({
    authHeader: request.headers.get("authorization"),
    env,
  });
  if (!auth.ok) {
    return jsonResponse({ ok: false, error: auth.error }, auth.status, cors);
  }

  try {
    const db = await createFirestoreClient(env);

    if (request.method === "GET") {
      const profile = await getOrCreateReferralProfile({
        uid: auth.uid,
        baseUrl: resolveOrigin(request),
        db,
      });
      return jsonResponse({ ok: true, ...profile }, 200, cors);
    }

    const contentType = request.headers.get("content-type") ?? "";
    if (!contentType.toLowerCase().includes("application/json")) {
      return jsonResponse({ ok: false, error: "INVALID_CONTENT_TYPE" }, 415, cors);
    }
    const payload = (await request.json().catch(() => null)) as Record<string, unknown> | null;
    const outcome = await claimReferralReward({
      invitedUid: auth.uid,
      accountCreatedAtEpochMs: auth.createdAtEpochMs,
      rawCode: payload?.code,
      env,
      db,
    });
    return jsonResponse(outcome.body, outcome.httpStatus, cors);
  } catch (err) {
    if (err instanceof FirestoreApiError) {
      if (err.status === 500) {
        return jsonResponse({ ok: false, error: "BACKEND_NOT_CONFIGURED", code: err.code }, 500, cors);
      }
      return jsonResponse({ ok: false, error: "REWARDS_SERVER_UNAVAILABLE" }, 503, cors);
    }
    console.error("Referral endpoint error:", err instanceof Error ? err.message : "unknown");
    return jsonResponse({ ok: false, error: "INTERNAL_ERROR" }, 500, cors);
  }
}
