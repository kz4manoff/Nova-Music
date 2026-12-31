import { authorizeAdminRequest } from "../../lib/admin/grants";
import { buildCorsHeaders, handleCorsPreflight } from "../../lib/http/cors";
import { FirestoreApiError, createFirestoreClient } from "../../lib/paypal/firestore";
import type { PagesFunctionContext, PayPalWebhookEnv } from "../../lib/paypal/types";
import {
  createGiftCodeAdmin,
  listGiftCodesAdmin,
  setGiftCodeActiveAdmin,
} from "../../lib/rewards/engine";

const ALLOWED_METHODS = "GET, POST, PATCH, OPTIONS";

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

function adminErrorMessage(code: string): string {
  switch (code) {
    case "ADMIN_AUTH_NOT_CONFIGURED":
    case "BACKEND_NOT_CONFIGURED":
      return "Admin authentication or Firebase credentials are not configured on the server.";
    case "MISSING_ADMIN_AUTH":
    case "EMPTY_ADMIN_AUTH":
    case "INVALID_ADMIN_AUTH":
    case "INVALID_ID_TOKEN":
    case "INVALID_ADMIN_ACCOUNT":
      return "Invalid or expired admin credentials.";
    case "FORBIDDEN_NOT_ADMIN":
      return "Your account is not authorized to manage gift codes.";
    default:
      return "Gift code admin service is temporarily unavailable.";
  }
}

export function onRequestOptions(context: PagesFunctionContext<PayPalWebhookEnv>): Response {
  return handleCorsPreflight(context.request, context.env, ALLOWED_METHODS);
}

/**
 * Cloudflare Pages Function: /api/admin/codes
 * Strictly admin-authenticated gift code management:
 * - GET   -> list gift codes metadata (hashed IDs + masked hints; never leaks user PII)
 * - POST  -> create a new gift code (configurable duration, expiration, single-use or max uses)
 * - PATCH -> enable/disable (revoke/restore) an existing gift code
 */
export async function onRequest(context: PagesFunctionContext<PayPalWebhookEnv>): Promise<Response> {
  const { request, env } = context;

  if (request.method === "OPTIONS") {
    return handleCorsPreflight(request, env, ALLOWED_METHODS);
  }

  const cors = buildCorsHeaders(request, env);

  if (request.method !== "GET" && request.method !== "POST" && request.method !== "PATCH") {
    return jsonResponse(
      { ok: false, error: "METHOD_NOT_ALLOWED", message: "Method not allowed." },
      405,
      { Allow: ALLOWED_METHODS, ...cors },
    );
  }

  const auth = await authorizeAdminRequest({
    authHeader: request.headers.get("authorization"),
    env,
  });
  if (!auth.ok) {
    return jsonResponse(
      { ok: false, error: auth.error, message: adminErrorMessage(auth.error) },
      auth.status,
      cors,
    );
  }

  try {
    const db = await createFirestoreClient(env);

    if (request.method === "GET") {
      const url = new URL(request.url);
      const rawLimit = Number(url.searchParams.get("limit") ?? "50");
      const limit = Number.isFinite(rawLimit) ? Math.max(1, Math.min(200, Math.trunc(rawLimit))) : 50;
      const outcome = await listGiftCodesAdmin({ db, limit });
      return jsonResponse(outcome.body, outcome.httpStatus, cors);
    }

    const contentType = request.headers.get("content-type") ?? "";
    if (!contentType.toLowerCase().includes("application/json")) {
      return jsonResponse(
        { ok: false, error: "INVALID_CONTENT_TYPE", message: "Request must use application/json." },
        415,
        cors,
      );
    }
    const payload = (await request.json().catch(() => null)) as Record<string, unknown> | null;
    if (!payload || typeof payload !== "object") {
      return jsonResponse(
        { ok: false, error: "INVALID_REQUEST_BODY", message: "Invalid request payload." },
        400,
        cors,
      );
    }

    if (request.method === "POST") {
      const outcome = await createGiftCodeAdmin({
        actorId: auth.identity.actorId,
        input: {
          rawCode: payload.code,
          label: payload.label,
          durationHours: payload.durationHours,
          durationDays: payload.durationDays,
          expiresAtEpochMs: payload.expiresAtEpochMs,
          maxUses: payload.maxUses,
          singleUse: payload.singleUse,
        },
        db,
      });
      return jsonResponse(outcome.body, outcome.httpStatus, cors);
    }

    // PATCH: enable/revoke gift code
    const target = typeof payload.codeHash === "string"
      ? payload.codeHash
      : typeof payload.code === "string"
        ? payload.code
        : "";
    if (!target.trim()) {
      return jsonResponse(
        { ok: false, error: "MISSING_CODE_IDENTIFIER", message: "Missing gift code identifier." },
        400,
        cors,
      );
    }
    if (typeof payload.active !== "boolean") {
      return jsonResponse(
        { ok: false, error: "INVALID_ACTIVE_FLAG", message: "Active flag must be a boolean." },
        400,
        cors,
      );
    }
    const outcome = await setGiftCodeActiveAdmin({
      actorId: auth.identity.actorId,
      codeHashOrRawCode: target,
      active: payload.active,
      db,
    });
    return jsonResponse(outcome.body, outcome.httpStatus, cors);
  } catch (err) {
    if (err instanceof FirestoreApiError) {
      if (err.status === 500) {
        return jsonResponse(
          { ok: false, error: "BACKEND_NOT_CONFIGURED", code: err.code, message: adminErrorMessage("BACKEND_NOT_CONFIGURED") },
          500,
          cors,
        );
      }
      return jsonResponse(
        { ok: false, error: "ADMIN_CODES_SERVER_UNAVAILABLE", message: adminErrorMessage("ADMIN_CODES_SERVER_UNAVAILABLE") },
        503,
        cors,
      );
    }
    console.error("Admin codes endpoint error:", err instanceof Error ? err.message : "unknown");
    return jsonResponse(
      { ok: false, error: "INTERNAL_ERROR", message: adminErrorMessage("INTERNAL_ERROR") },
      500,
      cors,
    );
  }
}
