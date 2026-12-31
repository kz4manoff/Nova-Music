import { verifyFirebaseUserIdToken } from "../../lib/entitlement/verify";
import { buildCorsHeaders, handleCorsPreflight } from "../../lib/http/cors";
import { FirestoreApiError, createFirestoreClient } from "../../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../../lib/paypal/types";
import { syncListeningStatsForUser } from "../../lib/stats/engine";

const ALLOWED_METHODS = "POST, OPTIONS";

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
 * POST /api/stats/sync
 * Requires a valid Firebase ID token in `Authorization: Bearer <idToken>`.
 * Strictly scoped to `auth.uid`; rejects mismatched UIDs and deduplicates by `sessionId`.
 */
export async function onRequest(context: PagesFunctionContext<PayPalWebhookEnv>): Promise<Response> {
  const { request, env } = context;
  if (request.method === "OPTIONS") {
    return handleCorsPreflight(request, env, ALLOWED_METHODS);
  }
  const cors = buildCorsHeaders(request, env);
  if (request.method !== "POST") {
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

  let body: { events?: unknown; snapshots?: unknown; uid?: unknown } | null = null;
  try {
    body = (await request.json()) as { events?: unknown; snapshots?: unknown; uid?: unknown };
  } catch {
    return jsonResponse({ ok: false, error: "INVALID_JSON" }, 400, cors);
  }

  if (typeof body?.uid === "string" && body.uid.trim() && body.uid.trim() !== auth.uid) {
    return jsonResponse({ ok: false, error: "UID_MISMATCH" }, 403, cors);
  }

  const events = Array.isArray(body?.events) ? body.events : [];
  const snapshots = Array.isArray(body?.snapshots) ? body.snapshots : [];

  try {
    const db = await createFirestoreClient(env);
    const result = await syncListeningStatsForUser({
      uid: auth.uid,
      db,
      rawEvents: events,
      rawSnapshots: snapshots,
    });
    return jsonResponse(result as unknown as Record<string, unknown>, 200, cors);
  } catch (err) {
    if (err instanceof FirestoreApiError && err.status === 500) {
      return jsonResponse({ ok: false, error: "BACKEND_NOT_CONFIGURED", code: err.code }, 500, cors);
    }
    return jsonResponse({ ok: false, error: "STATS_SYNC_UNAVAILABLE" }, 503, cors);
  }
}
