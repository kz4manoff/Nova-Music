import type {
  PayPalEnvironment,
  PayPalTransmissionHeaders,
  PayPalWebhookEnv,
  PayPalWebhookEvent,
} from "./types";

const PAYPAL_API_BASES: Record<PayPalEnvironment, string> = {
  live: "https://api-m.paypal.com",
  sandbox: "https://api-m.sandbox.paypal.com",
};

const UPSTREAM_TIMEOUT_MS = 10_000;
const AUTH_ALGO_REGEX = /^[A-Za-z0-9_-]{4,64}$/;
const EVENT_ID_REGEX = /^[A-Za-z0-9._-]{4,128}$/;
const EVENT_TYPE_REGEX = /^[A-Z0-9._-]{3,128}$/;

export function resolvePayPalEnv(raw: string | undefined): PayPalEnvironment | null {
  const normalized = (raw ?? "").trim().toLowerCase();
  if (normalized === "live") return "live";
  if (normalized === "sandbox") return "sandbox";
  return null;
}

export function getPayPalApiBase(mode: PayPalEnvironment): string {
  return PAYPAL_API_BASES[mode];
}

export function isValidPayPalCertUrl(rawUrl: string): boolean {
  try {
    const parsed = new URL(rawUrl);
    if (parsed.protocol !== "https:") return false;
    const host = parsed.hostname.toLowerCase();
    // Allow only official PayPal certificate hosts (defense-in-depth).
    return host === "api.paypal.com" ||
      host === "api.sandbox.paypal.com" ||
      host === "api-m.paypal.com" ||
      host === "api-m.sandbox.paypal.com" ||
      host.endsWith(".paypal.com");
  } catch {
    return false;
  }
}

export function extractPayPalHeaders(headers: Headers): PayPalTransmissionHeaders | null {
  const authAlgo = headers.get("paypal-auth-algo")?.trim() ?? "";
  const certUrl = headers.get("paypal-cert-url")?.trim() ?? "";
  const transmissionId = headers.get("paypal-transmission-id")?.trim() ?? "";
  const transmissionSig = headers.get("paypal-transmission-sig")?.trim() ?? "";
  const transmissionTime = headers.get("paypal-transmission-time")?.trim() ?? "";

  if (!authAlgo || !certUrl || !transmissionId || !transmissionSig || !transmissionTime) {
    return null;
  }
  if (!AUTH_ALGO_REGEX.test(authAlgo)) {
    return null;
  }
  if (!isValidPayPalCertUrl(certUrl)) {
    return null;
  }
  if (transmissionId.length > 256 || transmissionSig.length > 2048 || transmissionTime.length > 64) {
    return null;
  }
  if (Number.isNaN(Date.parse(transmissionTime))) {
    return null;
  }
  return { authAlgo, certUrl, transmissionId, transmissionSig, transmissionTime };
}

export function validateWebhookEventEnvelope(payload: unknown): PayPalWebhookEvent | null {
  if (!payload || typeof payload !== "object" || Array.isArray(payload)) {
    return null;
  }
  const event = payload as PayPalWebhookEvent;
  if (typeof event.id !== "string" || !EVENT_ID_REGEX.test(event.id.trim())) {
    return null;
  }
  if (typeof event.event_type !== "string" || !EVENT_TYPE_REGEX.test(event.event_type.trim())) {
    return null;
  }
  if (event.resource !== undefined && (typeof event.resource !== "object" || event.resource === null || Array.isArray(event.resource))) {
    return null;
  }
  return event;
}

function encodeBasicAuth(clientId: string, clientSecret: string): string {
  const raw = `${clientId}:${clientSecret}`;
  const bytes = new TextEncoder().encode(raw);
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary);
}

async function fetchWithTimeout(
  url: string,
  init: RequestInit,
  fetchImpl: typeof fetch,
  timeoutMs = UPSTREAM_TIMEOUT_MS,
): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetchImpl(url, { ...init, signal: controller.signal });
  } finally {
    clearTimeout(timer);
  }
}

export type SignatureVerificationResult =
  | { status: "verified" }
  | { status: "invalid" }
  | { status: "misconfigured"; reason: string }
  | { status: "upstream_error"; reason: string };

/**
 * Verifies an incoming PayPal webhook event exclusively through PayPal's official
 * `/v1/notifications/verify-webhook-signature` API using server-side credentials.
 * Fails closed on any missing configuration, non-SUCCESS response, or network failure.
 */
export async function verifyPayPalWebhookSignature(params: {
  env: PayPalWebhookEnv;
  headers: PayPalTransmissionHeaders;
  event: PayPalWebhookEvent;
  fetchImpl?: typeof fetch;
}): Promise<SignatureVerificationResult> {
  const fetchImpl = params.fetchImpl ?? fetch;
  const mode = resolvePayPalEnv(params.env.PAYPAL_ENV);
  const webhookId = params.env.PAYPAL_WEBHOOK_ID?.trim() ?? "";
  const clientId = params.env.PAYPAL_CLIENT_ID?.trim() ?? "";
  const clientSecret = params.env.PAYPAL_CLIENT_SECRET?.trim() ?? "";

  if (!mode) {
    return { status: "misconfigured", reason: "PAYPAL_ENV must be 'live' or 'sandbox'." };
  }
  if (!webhookId || !clientId || !clientSecret) {
    return { status: "misconfigured", reason: "Missing PayPal server credentials." };
  }

  const apiBase = getPayPalApiBase(mode);

  // Step 1: Exchange server-side client credentials for a short-lived OAuth2 access token.
  let accessToken = "";
  try {
    const tokenRes = await fetchWithTimeout(
      `${apiBase}/v1/oauth2/token`,
      {
        method: "POST",
        headers: {
          Authorization: `Basic ${encodeBasicAuth(clientId, clientSecret)}`,
          "Content-Type": "application/x-www-form-urlencoded",
          Accept: "application/json",
        },
        body: "grant_type=client_credentials",
      },
      fetchImpl,
    );
    if (!tokenRes.ok) {
      return { status: "upstream_error", reason: `PayPal OAuth returned HTTP ${tokenRes.status}.` };
    }
    const tokenJson = (await tokenRes.json().catch(() => null)) as { access_token?: unknown } | null;
    if (typeof tokenJson?.access_token !== "string" || !tokenJson.access_token.trim()) {
      return { status: "upstream_error", reason: "PayPal OAuth response missing access token." };
    }
    accessToken = tokenJson.access_token.trim();
  } catch {
    return { status: "upstream_error", reason: "Unable to reach PayPal OAuth API." };
  }

  // Step 2: Verify signature against PayPal's official webhook signature verification API.
  try {
    const verifyRes = await fetchWithTimeout(
      `${apiBase}/v1/notifications/verify-webhook-signature`,
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${accessToken}`,
          "Content-Type": "application/json",
          Accept: "application/json",
        },
        body: JSON.stringify({
          auth_algo: params.headers.authAlgo,
          cert_url: params.headers.certUrl,
          transmission_id: params.headers.transmissionId,
          transmission_sig: params.headers.transmissionSig,
          transmission_time: params.headers.transmissionTime,
          webhook_id: webhookId,
          webhook_event: params.event,
        }),
      },
      fetchImpl,
    );

    if (verifyRes.status === 400 || verifyRes.status === 401 || verifyRes.status === 403 || verifyRes.status === 422) {
      return { status: "invalid" };
    }
    if (!verifyRes.ok) {
      return { status: "upstream_error", reason: `PayPal verify API returned HTTP ${verifyRes.status}.` };
    }

    const verifyJson = (await verifyRes.json().catch(() => null)) as { verification_status?: unknown } | null;
    if (verifyJson?.verification_status === "SUCCESS") {
      return { status: "verified" };
    }
    return { status: "invalid" };
  } catch {
    return { status: "upstream_error", reason: "Unable to reach PayPal verification API." };
  }
}
