import { verifyFirebaseUserIdToken } from "../../lib/entitlement/verify";
import { buildCorsHeaders, handleCorsPreflight } from "../../lib/http/cors";
import { FirestoreApiError, createFirestoreClient } from "../../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../../lib/paypal/types";
import { restoreListeningStatsForUser } from "../../lib/stats/engine";

const ALLOWED_METHODS = "GET, OPTIONS";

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

export function onRequestOptions(context: PagesFunctionContext<PayPalWebhookEnv>): Response {
  return handleCorsPreflight(context.request, context.env, ALLOWED_METHODS);
}

/**
 * GET /api/stats/restore?sinceMs=0
 * Requires a valid Firebase ID token in `Authorization: Bearer <idToken>`.
 * Restores permanent cloud listening events, lifetime/period aggregates, and Wrapped snapshots.
 */
export async function onRequest(context: PagesFunctionContext<PayPalWebhookEnv>): Promise<Response> {
  const { request, env } = context;
  if (request.method === "OPTIONS") {
    return handleCorsPreflight(request, env, ALLOWED_METHODS);
  }
  const cors = buildCorsHeaders(request, env);
  if (request.method !== "GET") {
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

  const url = new URL(request.url);
  const sinceRaw = Number(url.searchParams.get("sinceMs") ?? "0");
  const sinceMs = Number.isFinite(sinceRaw) && sinceRaw > 0 ? Math.trunc(sinceRaw) : 0;

  try {
    const db = await createFirestoreClient(env);
    const result = await restoreListeningStatsForUser({
      uid: auth.uid,
      db,
      sinceMs,
    });
    return jsonResponse(result as unknown as Record<string, unknown>, 200, cors);
  } catch (err) {
    if (err instanceof FirestoreApiError && err.status === 500) {
      return jsonResponse({ ok: false, error: "BACKEND_NOT_CONFIGURED", code: err.code }, 500, cors);
    }
    return jsonResponse({ ok: false, error: "STATS_RESTORE_UNAVAILABLE" }, 503, cors);
  }
}
