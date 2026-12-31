import {
  applyAdminEntitlementChange,
  authorizeAdminRequest,
  validateAdminGrantRequest,
} from "../../lib/admin/grants";
import { buildCorsHeaders, handleCorsPreflight } from "../../lib/http/cors";
import { FirestoreApiError, createFirestoreClient } from "../../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../../lib/paypal/types";

const MAX_BODY_BYTES = 16 * 1024;
const ALLOWED_METHODS = "POST, OPTIONS";

function jsonResponse(body: Record<string, unknown>, status: number, extraHeaders: Record<string, string> = {}): Response {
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
 * Cloudflare Pages Function: POST /api/admin/entitlement
 *
 * Allows the authorized NOVA MUSIC Website Admin Panel to grant Lifetime PRO,
 * grant Temporary PRO, or revoke PRO strictly by Firebase UID.
 *
 * Writes directly to `/users/{uid}/private/entitlement` (with `source: "admin"`)
 * so connected Android clients unlock/lock Studio PRO in real time, and writes a
 * separate audit log under `/users/{uid}/private/adminGrants/items/{grantId}`.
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

  const contentType = (request.headers.get("content-type") ?? "").toLowerCase();
  if (!contentType.includes("application/json")) {
    return jsonResponse({ ok: false, error: "UNSUPPORTED_MEDIA_TYPE" }, 415, cors);
  }

  const auth = await authorizeAdminRequest({
    authHeader: request.headers.get("authorization"),
    env,
  });
  if (!auth.ok) {
    return jsonResponse({ ok: false, error: auth.error }, auth.status, cors);
  }

  let rawBody = "";
  try {
    rawBody = await request.text();
  } catch {
    return jsonResponse({ ok: false, error: "UNREADABLE_BODY" }, 400, cors);
  }
  if (new TextEncoder().encode(rawBody).byteLength > MAX_BODY_BYTES) {
    return jsonResponse({ ok: false, error: "PAYLOAD_TOO_LARGE" }, 413, cors);
  }

  let parsedJson: unknown;
  try {
    parsedJson = JSON.parse(rawBody);
  } catch {
    return jsonResponse({ ok: false, error: "INVALID_JSON" }, 400, cors);
  }

  const validated = validateAdminGrantRequest(parsedJson);
  if (!validated.ok) {
    return jsonResponse({ ok: false, error: validated.error }, 400, cors);
  }

  try {
    const db = await createFirestoreClient(env);
    const outcome = await applyAdminEntitlementChange({
      req: validated.req,
      actor: auth.identity,
      env,
      db,
    });
    return jsonResponse(outcome.body, outcome.httpStatus, cors);
  } catch (err) {
    if (err instanceof FirestoreApiError) {
      if (err.status === 500) {
        console.error("Admin entitlement Firebase config error:", err.code, err.message);
        return jsonResponse(
          { ok: false, error: "BACKEND_NOT_CONFIGURED", code: err.code, hint: err.message },
          500,
          cors,
        );
      }
      console.error("Admin entitlement Firestore error:", err.code, err.status);
      return jsonResponse({ ok: false, error: "BACKEND_UNAVAILABLE" }, 503, cors);
    }
    console.error("Admin entitlement unexpected error:", err instanceof Error ? err.message : "unknown");
    return jsonResponse({ ok: false, error: "INTERNAL_ERROR" }, 500, cors);
  }
}
