import {
  readVerifiedEntitlementForUser,
  verifyFirebaseUserIdToken,
} from "../lib/entitlement/verify";
import { FirestoreApiError, createFirestoreClient } from "../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../lib/paypal/types";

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
 * Cloudflare Pages Function: GET / POST /api/entitlement
 *
 * Unified server-side entitlement verification endpoint for NOVA MUSIC Studio PRO.
 * - Requires a valid Firebase ID token in `Authorization: Bearer <idToken>`.
 * - Reads both `/users/{uid}/private/entitlement` and `/users/{uid}` from Firestore.
 * - Supports all 3 sources: Google Play, PayPal website subscriptions, and manual/admin grants.
 * - Returns HTTP 503/500 on backend/Firestore failures (never falsely reports FREE).
 */
export async function onRequest(context: PagesFunctionContext<PayPalWebhookEnv>): Promise<Response> {
  const { request, env } = context;

  if (request.method !== "GET" && request.method !== "POST") {
    return jsonResponse(
      { ok: false, error: "METHOD_NOT_ALLOWED" },
      405,
      { Allow: "GET, POST" },
    );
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
    const { entitlement } = await readVerifiedEntitlementForUser({
      uid: auth.uid,
      env,
      db,
    });
    return jsonResponse(
      {
        ok: true,
        verified: true,
        entitlement,
      },
      200,
    );
  } catch (err) {
    if (err instanceof FirestoreApiError) {
      if (err.status === 500) {
        console.error("Entitlement API Firebase config error:", err.code);
        return jsonResponse(
          { ok: false, error: "BACKEND_NOT_CONFIGURED", code: err.code },
          500,
        );
      }
      console.error("Entitlement API Firestore error:", err.code, err.status);
      return jsonResponse({ ok: false, error: "ENTITLEMENT_SERVER_UNAVAILABLE" }, 503);
    }
    console.error("Entitlement API unexpected error:", err instanceof Error ? err.message : "unknown");
    return jsonResponse({ ok: false, error: "INTERNAL_ERROR" }, 500);
  }
}
