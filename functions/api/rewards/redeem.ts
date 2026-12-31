import { verifyFirebaseUserIdToken } from "../../lib/entitlement/verify";
import { FirestoreApiError, createFirestoreClient } from "../../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../../lib/paypal/types";
import { redeemGiftCode } from "../../lib/rewards/engine";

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

function errorMessageForCode(code: string): string {
  switch (code) {
    case "MISSING_AUTH_TOKEN":
    case "EMPTY_AUTH_TOKEN":
      return "Please sign in with Google to redeem a gift code.";
    case "INVALID_ID_TOKEN":
    case "INVALID_USER_ACCOUNT":
      return "Your sign-in session expired. Please sign in again and retry.";
    case "AUTH_NOT_CONFIGURED":
    case "BACKEND_NOT_CONFIGURED":
      return "Gift code verification is temporarily unavailable on the server.";
    case "AUTH_VERIFICATION_UNAVAILABLE":
    case "REWARDS_SERVER_UNAVAILABLE":
      return "Rewards server is temporarily unavailable. Please try again in a moment.";
    default:
      return "Could not redeem this gift code right now. Please try again.";
  }
}

/**
 * Cloudflare Pages Function: POST /api/rewards/redeem
 * Validates and redeems a single-use or limited-use Studio PRO gift code server-side.
 */
export async function onRequest(context: PagesFunctionContext<PayPalWebhookEnv>): Promise<Response> {
  const { request, env } = context;

  if (request.method !== "POST") {
    return jsonResponse(
      { ok: false, error: "METHOD_NOT_ALLOWED", message: "Method not allowed." },
      405,
      { Allow: "POST" },
    );
  }

  const contentType = request.headers.get("content-type") ?? "";
  if (!contentType.toLowerCase().includes("application/json")) {
    return jsonResponse(
      { ok: false, error: "INVALID_CONTENT_TYPE", message: "Request must use application/json." },
      415,
    );
  }

  const auth = await verifyFirebaseUserIdToken({
    authHeader: request.headers.get("authorization"),
    env,
  });
  if (!auth.ok) {
    return jsonResponse(
      { ok: false, error: auth.error, message: errorMessageForCode(auth.error) },
      auth.status,
    );
  }

  const payload = (await request.json().catch(() => null)) as Record<string, unknown> | null;
  if (!payload || typeof payload !== "object") {
    return jsonResponse(
      { ok: false, error: "INVALID_REQUEST_BODY", message: "Invalid request payload." },
      400,
    );
  }

  try {
    const db = await createFirestoreClient(env);
    const outcome = await redeemGiftCode({
      uid: auth.uid,
      rawCode: payload.code,
      env,
      db,
    });
    return jsonResponse(outcome.body, outcome.httpStatus);
  } catch (err) {
    if (err instanceof FirestoreApiError) {
      if (err.status === 500) {
        return jsonResponse(
          {
            ok: false,
            error: "BACKEND_NOT_CONFIGURED",
            code: err.code,
            message: errorMessageForCode("BACKEND_NOT_CONFIGURED"),
          },
          500,
        );
      }
      return jsonResponse(
        {
          ok: false,
          error: "REWARDS_SERVER_UNAVAILABLE",
          message: errorMessageForCode("REWARDS_SERVER_UNAVAILABLE"),
        },
        503,
      );
    }
    console.error("Redeem gift code error:", err instanceof Error ? err.message : "unknown");
    return jsonResponse(
      { ok: false, error: "INTERNAL_ERROR", message: errorMessageForCode("INTERNAL_ERROR") },
      500,
    );
  }
}
