/**
 * Cloudflare Pages Functions types & shared interfaces for NOVA MUSIC PayPal webhooks.
 */

export interface PayPalWebhookEnv {
  /** PayPal Webhook ID from Developer Dashboard (Live or Sandbox — must match PAYPAL_ENV). */
  PAYPAL_WEBHOOK_ID?: string;
  /** PayPal REST App Client ID (server-side secret). */
  PAYPAL_CLIENT_ID?: string;
  /** PayPal REST App Client Secret (server-side secret). */
  PAYPAL_CLIENT_SECRET?: string;
  /** Must be "live" or "sandbox". Fails closed on missing/invalid values. */
  PAYPAL_ENV?: string;
  /** Optional comma-separated allowlist of valid PayPal Billing Plan IDs for Studio PRO. */
  PAYPAL_ALLOWED_PLAN_IDS?: string;
  /** Optional mapping of PayPal plan_id -> internal product label (JSON string). */
  PAYPAL_PLAN_PRODUCT_MAP?: string;
  /**
   * Firebase Service Account JSON (raw JSON, escaped JSON string, or Base64-encoded JSON)
   * with Firestore write access. Canonical name matches `.env.example` and GitHub Actions.
   * Store as an encrypted Cloudflare Pages Secret. Never expose to client code.
   */
  FIREBASE_SERVICE_ACCOUNT_JSON?: string;
  /**
   * Optional fallback alias if deployed as `FIREBASE_SERVICE_ACCOUNT` instead of
   * `FIREBASE_SERVICE_ACCOUNT_JSON`. Prefer `FIREBASE_SERVICE_ACCOUNT_JSON`.
   */
  FIREBASE_SERVICE_ACCOUNT?: string;
  /** Optional override for Firebase project ID (defaults to service account's project_id). */
  FIREBASE_PROJECT_ID?: string;
  /** Optional comma-separated real Firebase UIDs granted permanent FOUNDER PRO access. */
  FOUNDER_PRO_UIDS?: string;
  /** Optional comma-separated Firebase UIDs authorized to grant/revoke Studio PRO via /api/admin/entitlement. */
  ADMIN_UIDS?: string;
  /** Optional comma-separated verified admin emails authorized via Firebase ID token. */
  ADMIN_EMAILS?: string;
  /** Optional server-to-server admin secret for website Admin Panel calls (Authorization: Bearer <secret>). */
  ADMIN_API_SECRET?: string;
  /** Optional Firebase Web API key (for verifying admin Firebase ID tokens when using Google Identity Toolkit). */
  FIREBASE_WEB_API_KEY?: string;
  /** Optional comma-separated extra allowed browser origins for CORS on authenticated Pages Functions. */
  ALLOWED_ORIGINS?: string;
}

export type PayPalEnvironment = "live" | "sandbox";

export type SubscriptionTier = "FREE" | "PRO" | "FOUNDER_PRO";

export type EntitlementStatus =
  | "none"
  | "active"
  | "trialing"
  | "grace"
  | "canceled"
  | "on_hold"
  | "expired"
  | "revoked";

export type EntitlementSource =
  | "none"
  | "play_billing_server"
  | "paypal_server"
  | "founder_grant"
  | "admin"
  | "admin_grant"
  | "manual"
  | "welcome_reward"
  | "referral_reward"
  | "gift_code";

export type EntitlementAccessType = "subscription" | "temporary" | "lifetime";

export interface EntitlementDocument {
  uid: string;
  tier: SubscriptionTier;
  status: EntitlementStatus;
  accessType?: EntitlementAccessType;
  productId: string;
  startedAtEpochMs: number;
  expiresAtEpochMs: number | null;
  transactionId: string;
  isAutoRenewing: boolean;
  verifiedAtEpochMs: number;
  source: EntitlementSource;
  grantedBy?: string;
  serverVerified: boolean;
  /** Compatible fields matching manual/permanent Firestore user documents. */
  isPro?: boolean;
  permanent?: boolean;
  plan?: string;
  provider?: string;
  subscriptionStatus?: EntitlementStatus;
  paypalSubscriptionId?: string | null;
  /** Unified entitlement metadata for coexisting rewards + paid/admin sources. */
  billingActive?: boolean;
  welcomeExpiresAtEpochMs?: number | null;
  referralExpiresAtEpochMs?: number | null;
  redeemExpiresAtEpochMs?: number | null;
  activeSourcesCsv?: string;
  /** Server-side metadata to prevent older delayed webhooks from overwriting newer state. */
  lastEventTimeMs?: number;
  lastEventId?: string;
}

export interface TransactionRecord {
  uid: string;
  transactionId: string;
  productId: string;
  orderId: string;
  purchaseTokenHash: string;
  isSubscription: boolean;
  status: EntitlementStatus;
  startedAtEpochMs: number;
  expiresAtEpochMs: number;
  recordedAtEpochMs: number;
  source: EntitlementSource;
}

export interface PayPalTransmissionHeaders {
  authAlgo: string;
  certUrl: string;
  transmissionId: string;
  transmissionSig: string;
  transmissionTime: string;
}

export interface PayPalMoney {
  value?: string;
  total?: string;
  currency_code?: string;
  currency?: string;
}

export interface PayPalBillingInfo {
  next_billing_time?: string;
  last_payment?: {
    amount?: PayPalMoney;
    time?: string;
  };
  failed_payments_count?: number;
}

export interface PayPalWebhookResource {
  id?: string;
  plan_id?: string;
  status?: string;
  custom_id?: string;
  custom?: string;
  billing_agreement_id?: string;
  create_time?: string;
  update_time?: string;
  start_time?: string;
  billing_info?: PayPalBillingInfo;
  amount?: PayPalMoney;
  supplementary_data?: {
    related_ids?: {
      order_id?: string;
      capture_id?: string;
      authorization_id?: string;
    };
  };
  links?: Array<{
    rel?: string;
    href?: string;
  }>;
}

export interface PayPalWebhookEvent {
  id?: string;
  event_type?: string;
  create_time?: string;
  resource_type?: string;
  summary?: string;
  resource?: PayPalWebhookResource;
}

export interface PagesFunctionContext<Env = PayPalWebhookEnv> {
  request: Request;
  env: Env;
  params: Record<string, string | string[]>;
  data: Record<string, unknown>;
  next: () => Promise<Response>;
  waitUntil: (promise: Promise<unknown>) => void;
}
