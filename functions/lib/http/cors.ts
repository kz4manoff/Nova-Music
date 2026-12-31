import type { PayPalWebhookEnv } from "../paypal/types";

const DEFAULT_ALLOWED_ORIGINS = new Set<string>([
  "https://nova-website-1tg.pages.dev",
  "http://localhost:3000",
  "http://localhost:5173",
  "http://127.0.0.1:3000",
  "http://127.0.0.1:5173",
]);

const DEFAULT_ALLOWED_HEADERS = "Authorization, Content-Type, Accept";

function isAllowedOrigin(origin: string, env: PayPalWebhookEnv): boolean {
  const normalized = origin.trim();
  if (!normalized) return false;
  if (DEFAULT_ALLOWED_ORIGINS.has(normalized)) return true;

  const extraRaw = env.ALLOWED_ORIGINS?.trim();
  if (extraRaw) {
    for (const part of extraRaw.split(",")) {
      const candidate = part.trim();
      if (candidate && candidate === normalized) return true;
    }
  }

  try {
    const parsed = new URL(normalized);
    if (
      parsed.protocol === "https:" &&
      parsed.hostname.toLowerCase().endsWith(".nova-website-1tg.pages.dev")
    ) {
      return true;
    }
  } catch {
    return false;
  }

  return false;
}

/**
 * Returns CORS headers for authenticated API responses.
 * Only reflects origins present in the explicit allowlist (never `*`).
 */
export function buildCorsHeaders(
  request: Request,
  env: PayPalWebhookEnv,
): Record<string, string> {
  const origin = request.headers.get("origin");
  if (!origin || !isAllowedOrigin(origin, env)) {
    return {};
  }
  return {
    "Access-Control-Allow-Origin": origin.trim(),
    "Access-Control-Allow-Credentials": "true",
    Vary: "Origin",
  };
}

/**
 * Handles CORS OPTIONS preflight requests without invoking authentication or mutations.
 */
export function handleCorsPreflight(
  request: Request,
  env: PayPalWebhookEnv,
  allowedMethods: string,
): Response {
  const headers: Record<string, string> = {
    Allow: allowedMethods,
    "Access-Control-Allow-Methods": allowedMethods,
    "Access-Control-Allow-Headers": DEFAULT_ALLOWED_HEADERS,
    "Access-Control-Max-Age": "86400",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    ...buildCorsHeaders(request, env),
  };
  return new Response(null, { status: 204, headers });
}
