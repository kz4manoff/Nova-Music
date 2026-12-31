import type {
  EntitlementDocument,
  PayPalWebhookEnv,
  TransactionRecord,
} from "./types";

const GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token";
const FIRESTORE_SCOPE = "https://www.googleapis.com/auth/datastore";
const UPSTREAM_TIMEOUT_MS = 10_000;

export interface ServiceAccountCredentials {
  project_id: string;
  client_email: string;
  private_key: string;
}

export class FirestoreApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

export function isValidFirestoreId(value: unknown): value is string {
  return typeof value === "string" && /^[A-Za-z0-9_-]{4,128}$/.test(value);
}

export function sanitizeDocId(raw: string, fallback = "item"): string {
  const cleaned = raw.replace(/[^A-Za-z0-9_-]/g, "_").slice(0, 128);
  return cleaned.length >= 1 ? cleaned : fallback;
}

function decodeBase64Utf8(raw: string): string | null {
  try {
    const compact = raw.replace(/\s+/g, "").replace(/-/g, "+").replace(/_/g, "/");
    if (!compact || !/^[A-Za-z0-9+/=]+$/.test(compact)) return null;
    const remainder = compact.length % 4;
    if (remainder === 1) return null;
    const padded = remainder === 0 ? compact : compact + "=".repeat(4 - remainder);
    const binary = atob(padded);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) {
      bytes[i] = binary.charCodeAt(i);
    }
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch {
    return null;
  }
}

export type ServiceAccountFormat =
  | "raw_json"
  | "escaped_json_string"
  | "base64_json";

export type ServiceAccountValidationCode =
  | "MISSING"
  | "INVALID_ENCODING"
  | "WRONG_CREDENTIAL_TYPE"
  | "MISSING_FIELDS"
  | "INVALID_CLIENT_EMAIL"
  | "INVALID_PRIVATE_KEY";

export type ServiceAccountValidationResult =
  | {
      ok: true;
      sourceVar: "FIREBASE_SERVICE_ACCOUNT_JSON" | "FIREBASE_SERVICE_ACCOUNT";
      format: ServiceAccountFormat;
      credentials: ServiceAccountCredentials;
    }
  | {
      ok: false;
      code: ServiceAccountValidationCode;
      sourceVar: "FIREBASE_SERVICE_ACCOUNT_JSON" | "FIREBASE_SERVICE_ACCOUNT" | null;
      message: string;
    };

const EXPECTED_FORMAT_HINT =
  "Provide the complete Firebase Admin SDK service_account JSON object (with type, project_id, client_email, and private_key) as a raw JSON string, escaped JSON string, or Base64-encoded JSON in FIREBASE_SERVICE_ACCOUNT_JSON.";

function tryParseJsonObject(
  text: string,
): { obj: Record<string, unknown>; escaped: boolean } | null {
  try {
    let parsed: unknown = JSON.parse(text);
    let escaped = false;
    // Support escaped / double-encoded JSON strings (e.g. "{\"type\":\"service_account\",...}").
    if (typeof parsed === "string") {
      escaped = true;
      parsed = JSON.parse(parsed);
    }
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      return null;
    }
    return { obj: parsed as Record<string, unknown>, escaped };
  } catch {
    return null;
  }
}

function isClientFirebaseConfig(obj: Record<string, unknown>): boolean {
  return (
    ("project_info" in obj && "client" in obj) ||
    ("apiKey" in obj && "authDomain" in obj)
  );
}

function hasValidPkcs8Body(normalizedKey: string): boolean {
  const match = normalizedKey.match(
    /-----BEGIN PRIVATE KEY-----([\s\S]*?)-----END PRIVATE KEY-----/,
  );
  if (!match) return false;
  const body = match[1].replace(/\s+/g, "");
  if (!body) return false;
  try {
    return atob(body).length > 0;
  } catch {
    return false;
  }
}

function validateRawServiceAccountValue(
  rawEnv: string | undefined,
  sourceVar: "FIREBASE_SERVICE_ACCOUNT_JSON" | "FIREBASE_SERVICE_ACCOUNT",
): ServiceAccountValidationResult {
  if (typeof rawEnv !== "string") {
    return {
      ok: false,
      code: "MISSING",
      sourceVar,
      message: `${sourceVar} is missing. ${EXPECTED_FORMAT_HINT}`,
    };
  }
  let cleaned = rawEnv.replace(/^\uFEFF/, "").trim();
  if (!cleaned) {
    return {
      ok: false,
      code: "MISSING",
      sourceVar,
      message: `${sourceVar} is empty. ${EXPECTED_FORMAT_HINT}`,
    };
  }

  // Strip matching outer single quotes (common when copied from .env / shell examples).
  if (cleaned.length >= 2 && cleaned.startsWith("'") && cleaned.endsWith("'")) {
    cleaned = cleaned.slice(1, -1).trim();
  }
  if (!cleaned) {
    return {
      ok: false,
      code: "MISSING",
      sourceVar,
      message: `${sourceVar} is empty. ${EXPECTED_FORMAT_HINT}`,
    };
  }

  let parsed: Record<string, unknown> | null = null;
  let format: ServiceAccountFormat = "raw_json";

  if (cleaned.startsWith("{") || cleaned.startsWith('"')) {
    const res = tryParseJsonObject(cleaned);
    if (res) {
      parsed = res.obj;
      format = res.escaped ? "escaped_json_string" : "raw_json";
    }
  }

  if (!parsed) {
    const decoded = decodeBase64Utf8(cleaned)?.replace(/^\uFEFF/, "").trim();
    if (decoded) {
      const res = tryParseJsonObject(decoded);
      if (res) {
        parsed = res.obj;
        format = "base64_json";
      }
    }
  }

  if (!parsed) {
    return {
      ok: false,
      code: "INVALID_ENCODING",
      sourceVar,
      message: `${sourceVar} is not valid JSON or Base64-encoded JSON. ${EXPECTED_FORMAT_HINT}`,
    };
  }

  // Reject client configs (google-services.json / Web firebaseConfig) or non-service-account JSON.
  if (isClientFirebaseConfig(parsed) || (parsed.type !== undefined && parsed.type !== "service_account")) {
    return {
      ok: false,
      code: "WRONG_CREDENTIAL_TYPE",
      sourceVar,
      message: `${sourceVar} does not contain a Firebase Admin SDK service_account key (do not use google-services.json or Web firebaseConfig). Download it from Firebase Console → Project settings → Service accounts → Generate new private key.`,
    };
  }

  const missing: string[] = [];
  const projectId = typeof parsed.project_id === "string" ? parsed.project_id.trim() : "";
  const clientEmail = typeof parsed.client_email === "string" ? parsed.client_email.trim() : "";
  const rawPrivateKey = typeof parsed.private_key === "string" ? parsed.private_key : "";

  if (!projectId) missing.push("project_id");
  if (!clientEmail) missing.push("client_email");
  if (!rawPrivateKey.trim()) missing.push("private_key");

  if (missing.length > 0) {
    return {
      ok: false,
      code: "MISSING_FIELDS",
      sourceVar,
      message: `${sourceVar} is missing required field(s): ${missing.join(", ")}. ${EXPECTED_FORMAT_HINT}`,
    };
  }

  if (!clientEmail.includes("@")) {
    return {
      ok: false,
      code: "INVALID_CLIENT_EMAIL",
      sourceVar,
      message: `${sourceVar} has an invalid client_email format. ${EXPECTED_FORMAT_HINT}`,
    };
  }

  const normalizedKey = rawPrivateKey.replace(/\\r\\n/g, "\n").replace(/\\n/g, "\n").trim();
  if (!hasValidPkcs8Body(normalizedKey)) {
    return {
      ok: false,
      code: "INVALID_PRIVATE_KEY",
      sourceVar,
      message: `${sourceVar} has an invalid or truncated private_key (expected a complete PKCS#8 PEM key). Re-download the JSON from Firebase Console without editing it.`,
    };
  }

  return {
    ok: true,
    sourceVar,
    format,
    credentials: {
      project_id: projectId,
      client_email: clientEmail,
      private_key: normalizedKey,
    },
  };
}

/**
 * Validates the server-side Firebase Admin SDK credential environment configuration
 * (`FIREBASE_SERVICE_ACCOUNT_JSON` preferred, `FIREBASE_SERVICE_ACCOUNT` fallback alias).
 * All error messages are strictly credential-free and safe to log.
 */
export function validateServiceAccountConfig(env: PayPalWebhookEnv): ServiceAccountValidationResult {
  const { raw, sourceVar } = resolveServiceAccountEnv(env);
  if (!sourceVar) {
    return {
      ok: false,
      code: "MISSING",
      sourceVar: null,
      message: `Missing FIREBASE_SERVICE_ACCOUNT_JSON (or FIREBASE_SERVICE_ACCOUNT). ${EXPECTED_FORMAT_HINT}`,
    };
  }
  return validateRawServiceAccountValue(raw, sourceVar);
}

/**
 * Safely parses a Firebase Service Account credential from:
 *  - Raw JSON object (single-line or pretty-printed)
 *  - Escaped / double-encoded JSON string
 *  - Base64 or Base64URL-encoded JSON (including multiline/whitespace-wrapped values)
 *
 * Strips optional UTF-8 BOM and surrounding single quotes. Validates required fields and
 * rejects non-service-account JSON files (e.g. google-services.json or Web firebaseConfig).
 * Never logs or throws credential material.
 */
export function parseServiceAccount(rawEnv: string | undefined): ServiceAccountCredentials | null {
  const result = validateRawServiceAccountValue(rawEnv, "FIREBASE_SERVICE_ACCOUNT_JSON");
  return result.ok ? result.credentials : null;
}

export function resolveServiceAccountEnv(env: PayPalWebhookEnv): {
  raw: string | undefined;
  sourceVar: "FIREBASE_SERVICE_ACCOUNT_JSON" | "FIREBASE_SERVICE_ACCOUNT" | null;
} {
  if (typeof env.FIREBASE_SERVICE_ACCOUNT_JSON === "string" && env.FIREBASE_SERVICE_ACCOUNT_JSON.trim()) {
    return { raw: env.FIREBASE_SERVICE_ACCOUNT_JSON, sourceVar: "FIREBASE_SERVICE_ACCOUNT_JSON" };
  }
  if (typeof env.FIREBASE_SERVICE_ACCOUNT === "string" && env.FIREBASE_SERVICE_ACCOUNT.trim()) {
    return { raw: env.FIREBASE_SERVICE_ACCOUNT, sourceVar: "FIREBASE_SERVICE_ACCOUNT" };
  }
  return { raw: undefined, sourceVar: null };
}

function base64UrlEncode(input: Uint8Array | string): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function pemToArrayBuffer(pem: string): ArrayBuffer {
  const match = pem.match(/-----BEGIN PRIVATE KEY-----([\s\S]*?)-----END PRIVATE KEY-----/);
  if (!match) {
    throw new FirestoreApiError(
      500,
      "INVALID_SERVICE_ACCOUNT_KEY",
      "Service account private_key is missing valid PKCS#8 PEM markers.",
    );
  }
  const base64Body = match[1].replace(/\s+/g, "");
  if (!base64Body) {
    throw new FirestoreApiError(
      500,
      "INVALID_SERVICE_ACCOUNT_KEY",
      "Service account private_key content is empty.",
    );
  }
  let binary: string;
  try {
    binary = atob(base64Body);
  } catch {
    throw new FirestoreApiError(
      500,
      "INVALID_SERVICE_ACCOUNT_KEY",
      "Service account private_key is not valid Base64-encoded PKCS#8 data.",
    );
  }
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes.buffer;
}

async function createSignedServiceAccountJwt(creds: ServiceAccountCredentials, nowSec: number): Promise<string> {
  const header = base64UrlEncode(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = base64UrlEncode(JSON.stringify({
    iss: creds.client_email,
    scope: FIRESTORE_SCOPE,
    aud: GOOGLE_TOKEN_URL,
    iat: nowSec,
    exp: nowSec + 3600,
  }));
  const signingInput = `${header}.${claim}`;
  let cryptoKey: CryptoKey;
  try {
    cryptoKey = await crypto.subtle.importKey(
      "pkcs8",
      pemToArrayBuffer(creds.private_key),
      { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
      false,
      ["sign"],
    );
  } catch (err) {
    if (err instanceof FirestoreApiError) throw err;
    throw new FirestoreApiError(
      500,
      "INVALID_SERVICE_ACCOUNT_KEY",
      "Service account private_key could not be imported as RS256 PKCS#8.",
    );
  }
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    cryptoKey,
    new TextEncoder().encode(signingInput),
  );
  return `${signingInput}.${base64UrlEncode(new Uint8Array(signature))}`;
}

export async function sha256Hex(input: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(input));
  const bytes = new Uint8Array(digest);
  let out = "";
  for (let i = 0; i < bytes.length; i++) {
    out += bytes[i].toString(16).padStart(2, "0");
  }
  return out;
}

// --- Firestore REST Value Conversion ---

type FirestoreValue =
  | { stringValue: string }
  | { integerValue: string }
  | { booleanValue: boolean }
  | { doubleValue: number }
  | { nullValue: null }
  | { arrayValue: { values?: FirestoreValue[] } }
  | { mapValue: { fields?: Record<string, FirestoreValue> } };

function toFirestoreValue(val: unknown): FirestoreValue {
  if (val === null || val === undefined) return { nullValue: null };
  if (typeof val === "boolean") return { booleanValue: val };
  if (typeof val === "number") {
    if (Number.isInteger(val)) return { integerValue: String(val) };
    return { doubleValue: val };
  }
  if (Array.isArray(val)) {
    return { arrayValue: { values: val.map((item) => toFirestoreValue(item)) } };
  }
  if (typeof val === "object") {
    return { mapValue: { fields: toFirestoreFields(val as Record<string, unknown>) } };
  }
  return { stringValue: String(val) };
}

function toFirestoreFields(obj: Record<string, unknown>): Record<string, FirestoreValue> {
  const fields: Record<string, FirestoreValue> = {};
  for (const [key, val] of Object.entries(obj)) {
    if (val !== undefined) {
      fields[key] = toFirestoreValue(val);
    }
  }
  return fields;
}

function fromFirestoreValue(val: FirestoreValue | undefined): unknown {
  if (!val) return undefined;
  if ("stringValue" in val) return val.stringValue;
  if ("integerValue" in val) return Number(val.integerValue);
  if ("doubleValue" in val) return Number(val.doubleValue);
  if ("booleanValue" in val) return val.booleanValue;
  if ("nullValue" in val) return null;
  if ("arrayValue" in val) {
    return Array.isArray(val.arrayValue?.values)
      ? val.arrayValue.values.map((item) => fromFirestoreValue(item))
      : [];
  }
  if ("mapValue" in val) {
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(val.mapValue?.fields ?? {})) {
      out[k] = fromFirestoreValue(v);
    }
    return out;
  }
  return undefined;
}

interface RawFirestoreDocument {
  name?: string;
  fields?: Record<string, FirestoreValue>;
  updateTime?: string;
}

function fromFirestoreDoc(doc: RawFirestoreDocument | null): Record<string, unknown> | null {
  if (!doc || !doc.fields) return null;
  const out: Record<string, unknown> = {};
  for (const [key, val] of Object.entries(doc.fields)) {
    out[key] = fromFirestoreValue(val);
  }
  return out;
}

async function fetchWithTimeout(url: string, init: RequestInit, fetchImpl: typeof fetch): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), UPSTREAM_TIMEOUT_MS);
  try {
    return await fetchImpl(url, { ...init, signal: controller.signal });
  } finally {
    clearTimeout(timer);
  }
}

export interface DocumentWithMeta {
  data: Record<string, unknown>;
  updateTime: string | null;
}

export interface FirestoreClient {
  getDocument(path: string): Promise<Record<string, unknown> | null>;
  getDocumentWithMeta?(path: string): Promise<DocumentWithMeta | null>;
  createDocumentIfAbsent(path: string, data: Record<string, unknown>): Promise<boolean>;
  setDocument(path: string, data: Record<string, unknown>): Promise<void>;
  updateDocumentIfUnchanged?(
    path: string,
    data: Record<string, unknown>,
    expectedUpdateTime: string | null,
  ): Promise<boolean>;
  listDocuments?(collectionPath: string, pageSize?: number): Promise<Array<{ id: string; data: Record<string, unknown> }>>;
  deleteDocument(path: string): Promise<void>;
}

/**
 * Creates a Firestore REST v1 client authenticated with a Firebase Service Account.
 * Compatible with Cloudflare Pages Functions (zero Node built-ins).
 */
export async function createFirestoreClient(
  env: PayPalWebhookEnv,
  fetchImpl: typeof fetch = fetch,
): Promise<FirestoreClient> {
  const validation = validateServiceAccountConfig(env);
  if (!validation.ok) {
    throw new FirestoreApiError(500, validation.code, validation.message);
  }
  const creds = validation.credentials;
  const projectId = (env.FIREBASE_PROJECT_ID?.trim() || creds.project_id);
  const nowSec = Math.floor(Date.now() / 1000);
  const jwt = await createSignedServiceAccountJwt(creds, nowSec);

  const tokenRes = await fetchWithTimeout(
    GOOGLE_TOKEN_URL,
    {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
        assertion: jwt,
      }).toString(),
    },
    fetchImpl,
  );
  if (!tokenRes.ok) {
    throw new FirestoreApiError(503, "GOOGLE_AUTH_FAILED", `Google OAuth token exchange failed (${tokenRes.status}).`);
  }
  const tokenJson = (await tokenRes.json().catch(() => null)) as { access_token?: unknown } | null;
  if (typeof tokenJson?.access_token !== "string" || !tokenJson.access_token.trim()) {
    throw new FirestoreApiError(503, "GOOGLE_AUTH_FAILED", "Google OAuth response missing access token.");
  }
  const accessToken = tokenJson.access_token.trim();
  const baseUrl = `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases/(default)/documents`;

  const encodePath = (path: string) =>
    path.split("/").filter(Boolean).map((seg) => encodeURIComponent(seg)).join("/");

  return {
    async getDocument(path: string): Promise<Record<string, unknown> | null> {
      const res = await fetchWithTimeout(
        `${baseUrl}/${encodePath(path)}`,
        {
          method: "GET",
          headers: { Authorization: `Bearer ${accessToken}`, Accept: "application/json" },
        },
        fetchImpl,
      );
      if (res.status === 404) return null;
      if (!res.ok) {
        throw new FirestoreApiError(503, "FIRESTORE_READ_FAILED", `Firestore GET failed (${res.status}).`);
      }
      const doc = (await res.json().catch(() => null)) as RawFirestoreDocument | null;
      return fromFirestoreDoc(doc);
    },

    async getDocumentWithMeta(path: string): Promise<DocumentWithMeta | null> {
      const res = await fetchWithTimeout(
        `${baseUrl}/${encodePath(path)}`,
        {
          method: "GET",
          headers: { Authorization: `Bearer ${accessToken}`, Accept: "application/json" },
        },
        fetchImpl,
      );
      if (res.status === 404) return null;
      if (!res.ok) {
        throw new FirestoreApiError(503, "FIRESTORE_READ_FAILED", `Firestore GET failed (${res.status}).`);
      }
      const doc = (await res.json().catch(() => null)) as RawFirestoreDocument | null;
      const data = fromFirestoreDoc(doc);
      if (!data) return null;
      return {
        data,
        updateTime: typeof doc?.updateTime === "string" ? doc.updateTime : null,
      };
    },

    async createDocumentIfAbsent(path: string, data: Record<string, unknown>): Promise<boolean> {
      // Firestore PATCH with currentDocument.exists=false is atomic and fails with 409/FAILED_PRECONDITION
      // if the document already exists — guaranteeing strict idempotency across concurrent retries.
      const res = await fetchWithTimeout(
        `${baseUrl}/${encodePath(path)}?currentDocument.exists=false`,
        {
          method: "PATCH",
          headers: {
            Authorization: `Bearer ${accessToken}`,
            "Content-Type": "application/json",
            Accept: "application/json",
          },
          body: JSON.stringify({ fields: toFirestoreFields(data) }),
        },
        fetchImpl,
      );
      if (res.status === 409) return false;
      if (res.status === 400) {
        const errBody = await res.text().catch(() => "");
        if (errBody.includes("ALREADY_EXISTS") || errBody.includes("FAILED_PRECONDITION") || errBody.includes("exists")) {
          return false;
        }
        throw new FirestoreApiError(503, "FIRESTORE_WRITE_FAILED", `Firestore atomic create failed (400).`);
      }
      if (!res.ok) {
        throw new FirestoreApiError(503, "FIRESTORE_WRITE_FAILED", `Firestore atomic create failed (${res.status}).`);
      }
      return true;
    },

    async setDocument(path: string, data: Record<string, unknown>): Promise<void> {
      const res = await fetchWithTimeout(
        `${baseUrl}/${encodePath(path)}`,
        {
          method: "PATCH",
          headers: {
            Authorization: `Bearer ${accessToken}`,
            "Content-Type": "application/json",
            Accept: "application/json",
          },
          body: JSON.stringify({ fields: toFirestoreFields(data) }),
        },
        fetchImpl,
      );
      if (!res.ok) {
        throw new FirestoreApiError(503, "FIRESTORE_WRITE_FAILED", `Firestore write failed (${res.status}).`);
      }
    },

    async updateDocumentIfUnchanged(
      path: string,
      data: Record<string, unknown>,
      expectedUpdateTime: string | null,
    ): Promise<boolean> {
      const query = expectedUpdateTime
        ? `?currentDocument.updateTime=${encodeURIComponent(expectedUpdateTime)}`
        : "";
      const res = await fetchWithTimeout(
        `${baseUrl}/${encodePath(path)}${query}`,
        {
          method: "PATCH",
          headers: {
            Authorization: `Bearer ${accessToken}`,
            "Content-Type": "application/json",
            Accept: "application/json",
          },
          body: JSON.stringify({ fields: toFirestoreFields(data) }),
        },
        fetchImpl,
      );
      if (res.status === 409 || res.status === 412) return false;
      if (res.status === 400) {
        const errBody = await res.text().catch(() => "");
        if (errBody.includes("FAILED_PRECONDITION") || errBody.includes("updateTime") || errBody.includes("ABORTED")) {
          return false;
        }
        throw new FirestoreApiError(503, "FIRESTORE_WRITE_FAILED", `Firestore conditional write failed (400).`);
      }
      if (!res.ok) {
        throw new FirestoreApiError(503, "FIRESTORE_WRITE_FAILED", `Firestore conditional write failed (${res.status}).`);
      }
      return true;
    },

    async listDocuments(
      collectionPath: string,
      pageSize = 50,
    ): Promise<Array<{ id: string; data: Record<string, unknown> }>> {
      const bounded = Math.max(1, Math.min(200, Math.trunc(pageSize)));
      const res = await fetchWithTimeout(
        `${baseUrl}/${encodePath(collectionPath)}?pageSize=${bounded}`,
        {
          method: "GET",
          headers: { Authorization: `Bearer ${accessToken}`, Accept: "application/json" },
        },
        fetchImpl,
      );
      if (res.status === 404) return [];
      if (!res.ok) {
        throw new FirestoreApiError(503, "FIRESTORE_LIST_FAILED", `Firestore list failed (${res.status}).`);
      }
      const json = (await res.json().catch(() => null)) as { documents?: RawFirestoreDocument[] } | null;
      const docs = Array.isArray(json?.documents) ? json.documents : [];
      const out: Array<{ id: string; data: Record<string, unknown> }> = [];
      for (const doc of docs) {
        const data = fromFirestoreDoc(doc);
        if (!data) continue;
        const segments = typeof doc.name === "string" ? doc.name.split("/") : [];
        const id = segments[segments.length - 1] ?? "";
        if (id) out.push({ id, data });
      }
      return out;
    },

    async deleteDocument(path: string): Promise<void> {
      const res = await fetchWithTimeout(
        `${baseUrl}/${encodePath(path)}`,
        {
          method: "DELETE",
          headers: { Authorization: `Bearer ${accessToken}` },
        },
        fetchImpl,
      );
      if (!res.ok && res.status !== 404) {
        throw new FirestoreApiError(503, "FIRESTORE_DELETE_FAILED", `Firestore delete failed (${res.status}).`);
      }
    },
  };
}

// --- Canonical Firestore Document Paths ---

export function userDocPath(uid: string): string {
  return `users/${uid}`;
}

export function entitlementPath(uid: string): string {
  return `users/${uid}/private/entitlement`;
}

export function billingStatePath(uid: string): string {
  return `users/${uid}/private/billingState`;
}

export function adminStatePath(uid: string): string {
  return `users/${uid}/private/adminState`;
}

export function welcomeRewardPath(uid: string): string {
  return `users/${uid}/private/welcomeReward`;
}

export function referralProfilePath(uid: string): string {
  return `users/${uid}/private/referral`;
}

export function rewardSummaryPath(uid: string): string {
  return `users/${uid}/private/rewardSummary`;
}

export function rewardItemsCollectionPath(uid: string): string {
  return `users/${uid}/private/rewards/items`;
}

export function rewardItemPath(uid: string, rewardId: string): string {
  return `users/${uid}/private/rewards/items/${sanitizeDocId(rewardId)}`;
}

export function referralCodePath(code: string): string {
  return `referralCodes/${sanitizeDocId(code.toUpperCase())}`;
}

export function referralClaimPath(invitedUid: string): string {
  return `referralClaims/${sanitizeDocId(invitedUid)}`;
}

export function redeemCodesCollectionPath(): string {
  return "redeemCodes";
}

export function redeemCodePath(codeHash: string): string {
  return `redeemCodes/${sanitizeDocId(codeHash)}`;
}

export function redeemClaimPath(codeHash: string, uid: string): string {
  return `redeemClaims/${sanitizeDocId(`${codeHash.slice(0, 32)}_${uid}`)}`;
}

export function rewardAuditPath(logId: string): string {
  return `rewardAuditLogs/${sanitizeDocId(logId)}`;
}

export function transactionPath(uid: string, transactionId: string): string {
  return `users/${uid}/private/transactions/items/${sanitizeDocId(transactionId)}`;
}

export function adminGrantPath(uid: string, grantId: string): string {
  return `users/${uid}/private/adminGrants/items/${sanitizeDocId(grantId)}`;
}

export function webhookEventPath(eventId: string): string {
  return `paypalWebhookEvents/${sanitizeDocId(eventId)}`;
}

export function subscriptionIndexPath(subscriptionId: string): string {
  return `paypalSubscriptions/${sanitizeDocId(subscriptionId)}`;
}

export function paymentIndexPath(paymentId: string): string {
  return `paypalPayments/${sanitizeDocId(paymentId)}`;
}

export function parseStoredEntitlement(raw: Record<string, unknown> | null): EntitlementDocument | null {
  if (!raw || typeof raw.uid !== "string") return null;
  const rawIsPro = typeof raw.isPro === "boolean" ? raw.isPro : undefined;
  const rawPermanent = raw.permanent === true;
  const rawPlan = typeof raw.plan === "string" ? raw.plan.trim().toLowerCase() : undefined;
  const rawProvider = typeof raw.provider === "string" ? raw.provider.trim().toLowerCase() : undefined;
  const rawSubscriptionStatus = typeof raw.subscriptionStatus === "string"
    ? raw.subscriptionStatus.trim().toLowerCase()
    : undefined;
  const rawStatus = typeof raw.status === "string" && raw.status.trim()
    ? raw.status.trim().toLowerCase()
    : rawSubscriptionStatus ?? "none";

  const candidateSource = (typeof raw.source === "string" && raw.source.trim() ? raw.source : rawProvider ?? "")
    .trim()
    .toLowerCase();
  const rawSource = candidateSource === "paypal" || candidateSource === "paypal_server"
    ? "paypal_server"
    : candidateSource === "play" || candidateSource === "play_billing" || candidateSource === "google_play" || candidateSource === "play_billing_server"
      ? "play_billing_server"
      : candidateSource === "founder" || candidateSource === "founder_grant"
        ? "founder_grant"
        : candidateSource === "welcome" || candidateSource === "welcome_reward" || candidateSource === "welcome_trial"
          ? "welcome_reward"
          : candidateSource === "referral" || candidateSource === "referral_reward" || candidateSource === "invite"
            ? "referral_reward"
            : candidateSource === "redeem" || candidateSource === "gift" || candidateSource === "gift_code"
              ? "gift_code"
              : candidateSource || "none";

  const rawAccessType = typeof raw.accessType === "string" ? raw.accessType : undefined;
  const accessType = rawAccessType === "lifetime" || rawAccessType === "temporary" || rawAccessType === "subscription"
    ? rawAccessType
    : rawPermanent || rawPlan === "permanent" || rawPlan === "lifetime"
      ? "lifetime"
      : rawPlan === "temporary" ||
          rawSource === "welcome_reward" ||
          rawSource === "referral_reward" ||
          rawSource === "gift_code"
        ? "temporary"
        : undefined;

  const isPermanent = rawPermanent || rawPlan === "permanent" || rawPlan === "lifetime";
  const rawTier = typeof raw.tier === "string" && raw.tier.trim()
    ? raw.tier.trim().toUpperCase()
    : rawIsPro === true && rawStatus === "active"
      ? "PRO"
      : "FREE";
  const effectiveTier = rawIsPro === false
    ? "FREE"
    : rawIsPro === true && isPermanent && rawStatus === "active"
      ? "PRO"
      : rawTier;

  const isManualPermanent = rawSource === "manual" &&
    rawIsPro === true &&
    isPermanent &&
    rawStatus === "active" &&
    raw.serverVerified !== false;

  const rawExpires = raw.expiresAtEpochMs;
  const expiresAtEpochMs = typeof rawExpires === "number" && Number.isFinite(rawExpires) && rawExpires > 0
    ? rawExpires
    : null;
  const paypalSubscriptionId = typeof raw.paypalSubscriptionId === "string" && raw.paypalSubscriptionId.trim()
    ? raw.paypalSubscriptionId.trim()
    : null;
  const optionalPositive = (v: unknown): number | null =>
    typeof v === "number" && Number.isFinite(v) && v > 0 ? v : null;

  return {
    uid: raw.uid,
    tier: effectiveTier as EntitlementDocument["tier"],
    status: rawStatus as EntitlementDocument["status"],
    accessType,
    productId: typeof raw.productId === "string" ? raw.productId : "",
    startedAtEpochMs: typeof raw.startedAtEpochMs === "number" ? raw.startedAtEpochMs : 0,
    expiresAtEpochMs: isManualPermanent ? null : expiresAtEpochMs,
    transactionId: typeof raw.transactionId === "string" ? raw.transactionId : (paypalSubscriptionId ?? ""),
    isAutoRenewing: isManualPermanent ? false : raw.isAutoRenewing === true,
    verifiedAtEpochMs: typeof raw.verifiedAtEpochMs === "number" ? raw.verifiedAtEpochMs : 0,
    source: rawSource as EntitlementDocument["source"],
    grantedBy: typeof raw.grantedBy === "string" ? raw.grantedBy : undefined,
    serverVerified: typeof raw.serverVerified === "boolean" ? raw.serverVerified : isManualPermanent,
    isPro: rawIsPro ?? (effectiveTier !== "FREE" && rawStatus === "active"),
    permanent: isPermanent,
    plan: rawPlan,
    provider: rawProvider,
    subscriptionStatus: (rawSubscriptionStatus ?? rawStatus) as EntitlementDocument["status"],
    paypalSubscriptionId,
    billingActive: typeof raw.billingActive === "boolean" ? raw.billingActive : undefined,
    welcomeExpiresAtEpochMs: optionalPositive(raw.welcomeExpiresAtEpochMs),
    referralExpiresAtEpochMs: optionalPositive(raw.referralExpiresAtEpochMs),
    redeemExpiresAtEpochMs: optionalPositive(raw.redeemExpiresAtEpochMs),
    activeSourcesCsv: typeof raw.activeSourcesCsv === "string" ? raw.activeSourcesCsv : undefined,
    lastEventTimeMs: typeof raw.lastEventTimeMs === "number" ? raw.lastEventTimeMs : undefined,
    lastEventId: typeof raw.lastEventId === "string" ? raw.lastEventId : undefined,
  };
}

export function serializeTransactionRecord(record: TransactionRecord): Record<string, unknown> {
  return {
    uid: record.uid,
    transactionId: record.transactionId,
    productId: record.productId,
    orderId: record.orderId,
    purchaseTokenHash: record.purchaseTokenHash,
    isSubscription: record.isSubscription,
    status: record.status,
    startedAtEpochMs: record.startedAtEpochMs,
    expiresAtEpochMs: record.expiresAtEpochMs,
    recordedAtEpochMs: record.recordedAtEpochMs,
    source: record.source,
  };
}
