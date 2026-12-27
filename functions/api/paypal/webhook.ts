import { FirestoreApiError, createFirestoreClient } from "../../lib/paypal/firestore";
import { processVerifiedPayPalEvent } from "../../lib/paypal/handlers";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../../lib/paypal/types";
import {
  extractPayPalHeaders,
  validateWebhookEventEnvelope,
  verifyPayPalWebhookSignature,
} from "../../lib/paypal/verify";

const MAX_BODY_BYTES = 256 * 1024; // 256 KB limit for PayPal webhook payloads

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

/**
 * Cloudflare Pages Function: POST /api/paypal/webhook
 *
 * Security guarantees:
 * - Strictly POST-only (returns 405 with Allow: POST for other methods).
 * - Verifies every event via PayPal's official `/v1/notifications/verify-webhook-signature` API
 *   using server-side PAYPAL_WEBHOOK_ID, PAYPAL_CLIENT_ID, and PAYPAL_CLIENT_SECRET.
 * - Never trusts unverified payloads, client flags, or browser redirects.
 * - Enforces atomic idempotency via `/paypalWebhookEvents/{eventId}` before updating Firestore.
 * - Protects permanent FOUNDER PRO entitlements from downgrade.
 */
export async function onRequest(context: PagesFunctionContext<PayPalWebhookEnv>): Promise<Response> {
  const { request, env } = context;

  if (request.method !== "POST") {
    return jsonResponse(
      { ok: false, error: "METHOD_NOT_ALLOWED" },
      405,
      { Allow: "POST" },
    );
  }

  const contentType = (request.headers.get("content-type") ?? "").toLowerCase();
  if (!contentType.includes("application/json")) {
    return jsonResponse({ ok: false, error: "UNSUPPORTED_MEDIA_TYPE" }, 415);
  }

  const declaredLength = Number(request.headers.get("content-length") ?? "0");
  if (Number.isFinite(declaredLength) && declaredLength > MAX_BODY_BYTES) {
    return jsonResponse({ ok: false, error: "PAYLOAD_TOO_LARGE" }, 413);
  }

  const transmissionHeaders = extractPayPalHeaders(request.headers);
  if (!transmissionHeaders) {
    return jsonResponse({ ok: false, error: "MISSING_OR_INVALID_PAYPAL_HEADERS" }, 400);
  }

  let rawBody = "";
  try {
    rawBody = await request.text();
  } catch {
    return jsonResponse({ ok: false, error: "UNREADABLE_BODY" }, 400);
  }

  if (new TextEncoder().encode(rawBody).byteLength > MAX_BODY_BYTES) {
    return jsonResponse({ ok: false, error: "PAYLOAD_TOO_LARGE" }, 413);
  }

  let parsedJson: unknown;
  try {
    parsedJson = JSON.parse(rawBody);
  } catch {
    return jsonResponse({ ok: false, error: "INVALID_JSON" }, 400);
  }

  const event = validateWebhookEventEnvelope(parsedJson);
  if (!event) {
    return jsonResponse({ ok: false, error: "INVALID_WEBHOOK_EVENT" }, 400);
  }

  // Verify authenticity via PayPal's official webhook signature verification API.
  const verification = await verifyPayPalWebhookSignature({
    env,
    headers: transmissionHeaders,
    event,
  });

  if (verification.status === "misconfigured") {
    console.error("PayPal webhook misconfigured:", verification.reason);
    return jsonResponse({ ok: false, error: "WEBHOOK_NOT_CONFIGURED" }, 500);
  }
  if (verification.status === "upstream_error") {
    console.error("PayPal webhook verification upstream failure:", verification.reason);
    return jsonResponse({ ok: false, error: "VERIFICATION_UNAVAILABLE" }, 503);
  }
  if (verification.status === "invalid") {
    return jsonResponse({ ok: false, error: "INVALID_WEBHOOK_SIGNATURE" }, 401);
  }

  // Signature verified! Connect to Firestore Admin REST API and process idempotently.
  try {
    const db = await createFirestoreClient(env);
    const outcome = await processVerifiedPayPalEvent({ event, env, db });
    return jsonResponse(outcome.body, outcome.httpStatus);
  } catch (err) {
    if (err instanceof FirestoreApiError) {
      if (err.status === 500) {
        console.error("PayPal webhook Firebase config error:", err.code, err.message);
        return jsonResponse(
          {
            ok: false,
            error: "BACKEND_NOT_CONFIGURED",
            code: err.code,
            hint: err.message,
          },
          500,
        );
      }
      console.error("PayPal webhook Firestore error:", err.code, err.status);
      return jsonResponse({ ok: false, error: "BACKEND_UNAVAILABLE" }, 503);
    }
    console.error("PayPal webhook unexpected error:", err instanceof Error ? err.message : "unknown");
    return jsonResponse({ ok: false, error: "INTERNAL_ERROR" }, 500);
  }
}
