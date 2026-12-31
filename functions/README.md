# NOVA MUSIC — Cloudflare Pages Functions PayPal Webhook

Implements `POST /api/paypal/webhook` for **NOVA MUSIC Studio PRO** using Cloudflare Pages Functions (Web Crypto / Fetch API — zero Node-only dependencies).

> **Important repository note:** The live `nova-website-1tg.pages.dev` Cloudflare Pages site is built from your separate `WEBSITE_REPO` repository (referenced in `.github/workflows/main.yml`). Copy this `functions/` directory into the root of that website repository and deploy to Cloudflare Pages so `/api/paypal/webhook` goes live over HTTPS.

## Handled PayPal Events

| Lifecycle | PayPal Event Types | Firestore Entitlement Update |
| --- | --- | --- |
| Activation | `BILLING.SUBSCRIPTION.ACTIVATED`, `BILLING.SUBSCRIPTION.RE-ACTIVATED` | `tier: "PRO"`, `status: "active"`, `isAutoRenewing: true` |
| Cancellation | `BILLING.SUBSCRIPTION.CANCELLED` | Keeps `PRO` (`status: "canceled"`) until `next_billing_time` / existing expiry, then `FREE` (`expired`) |
| Expiration | `BILLING.SUBSCRIPTION.EXPIRED` | `tier: "FREE"`, `status: "expired"`, `isAutoRenewing: false` |
| Suspension | `BILLING.SUBSCRIPTION.SUSPENDED` | `tier: "FREE"`, `status: "on_hold"`, `isAutoRenewing: false` |
| Failed payment | `BILLING.SUBSCRIPTION.PAYMENT.FAILED`, `PAYMENT.SALE.DENIED`, `PAYMENT.CAPTURE.DENIED`, `PAYMENT.CAPTURE.DECLINED` | `tier: "FREE"`, `status: "on_hold"`, `isAutoRenewing: false` |
| Completed payment | `PAYMENT.SALE.COMPLETED`, `PAYMENT.CAPTURE.COMPLETED` | `tier: "PRO"`, `status: "active"` (requires valid UID binding & positive amount) |
| Refund / Reversal | `PAYMENT.SALE.REFUNDED`, `PAYMENT.SALE.REVERSED`, `PAYMENT.CAPTURE.REFUNDED`, `PAYMENT.CAPTURE.REVERSED` | `tier: "FREE"`, `status: "revoked"`, `isAutoRenewing: false` |

Permanent `FOUNDER_PRO` entitlements (`source == "founder_grant"` or listed in `FOUNDER_PRO_UIDS`) are never downgraded.

## Required Cloudflare Pages Secrets / Env Vars

Configure these in **Cloudflare Dashboard → Pages → your project → Settings → Environment variables** (separate values for **Production** and **Preview/Sandbox**):

| Variable | Type | Value |
| --- | --- | --- |
| `PAYPAL_ENV` | Plaintext | `live` (Production) or `sandbox` (Preview/Sandbox) |
| `PAYPAL_WEBHOOK_ID` | Secret | Webhook ID created in PayPal Developer Dashboard for that environment |
| `PAYPAL_CLIENT_ID` | Secret | PayPal REST App Client ID |
| `PAYPAL_CLIENT_SECRET` | Secret | PayPal REST App Client Secret |
| `FIREBASE_SERVICE_ACCOUNT_JSON` | Secret | Firebase Service Account JSON (raw JSON, escaped JSON string, or Base64) for `nova-broadcast` (`FIREBASE_SERVICE_ACCOUNT` also accepted as a fallback alias) |
| `PAYPAL_ALLOWED_PLAN_IDS` | Plaintext (optional) | Comma-separated allowlist of valid Studio PRO PayPal Plan IDs |
| `PAYPAL_PLAN_PRODUCT_MAP` | Plaintext (optional) | JSON mapping PayPal `plan_id` to internal product IDs |
| `FOUNDER_PRO_UIDS` | Secret (optional) | Comma-separated real Firebase UIDs protected as permanent `FOUNDER_PRO` |

## Webhook URLs (after deploying `functions/` to Cloudflare Pages)

- **Production (configured domain in this repo):** `https://nova-website-1tg.pages.dev/api/paypal/webhook` *(not yet deployed from this workspace)*
- **Sandbox / Preview:** Same path on your Cloudflare Pages Preview / Sandbox deployment or dedicated sandbox project (`https://<preview-or-sandbox-host>/api/paypal/webhook`) configured with `PAYPAL_ENV=sandbox` and your Sandbox `PAYPAL_WEBHOOK_ID`.

## Admin Panel Studio PRO Endpoint (`POST /api/admin/entitlement`)

Allows the authorized Website Admin Panel to grant Lifetime PRO, grant Temporary PRO, or revoke PRO strictly by Firebase UID.

- Writes `/users/{uid}/private/entitlement` with `source: "admin"`, `accessType: "lifetime" | "temporary"`, `serverVerified: true`, and `expiresAtEpochMs` (`null` for lifetime, future epoch ms for temporary).
- Writes a separate audit record under `/users/{uid}/private/adminGrants/items/{grantId}` (kept strictly separate from PayPal `/paypalSubscriptions` and `/users/{uid}/private/transactions/items`).
- PayPal webhooks never overwrite or downgrade an active `source: "admin"` entitlement or `FOUNDER_PRO`.
- Requires either `ADMIN_API_SECRET` (server-to-server Bearer token) or a verified Firebase ID token matching `ADMIN_UIDS` / `ADMIN_EMAILS` (with `FIREBASE_WEB_API_KEY`).

## All Cloudflare Pages Functions to Deploy to `kz4manoff/Nova-Website`

Copy the entire `functions/` directory (`functions/api/` and `functions/lib/`) into the root of `kz4manoff/Nova-Website` and deploy to Cloudflare Pages. Missing functions cause Cloudflare Pages to return `HTTP 405 Method Not Allowed` on `POST`/`OPTIONS` and `200 text/html` (`index.html`) on `GET`.

| Route | Methods | Purpose |
| --- | --- | --- |
| `/api/rewards/redeem` | `POST`, `OPTIONS` | Redeem Studio PRO gift codes (Firebase ID token required) |
| `/api/rewards/status` | `GET`, `POST`, `OPTIONS` | Unified PRO entitlement + Welcome / Referral / Redeem status |
| `/api/rewards/welcome` | `POST`, `OPTIONS` | Claim one-time 7-day Welcome Studio PRO reward |
| `/api/rewards/referral` | `GET`, `POST`, `OPTIONS` | Fetch/create referral link (`GET`) and claim 24h invite bonus (`POST`) |
| `/api/entitlement` | `GET`, `POST`, `OPTIONS` | Unified Studio PRO entitlement verification |
| `/api/admin/codes` | `GET`, `POST`, `PATCH`, `OPTIONS` | Admin gift code management |
| `/api/admin/entitlement` | `POST`, `OPTIONS` | Admin grant/revoke Studio PRO by UID |
| `/api/paypal/webhook` | `POST` | PayPal webhook handler (server-to-server) |

Additional Cloudflare Pages environment variables for Rewards / Admin / Entitlement:
- `FIREBASE_WEB_API_KEY` (required for verifying Firebase ID tokens via Google Identity Toolkit)
- `FIREBASE_SERVICE_ACCOUNT_JSON` (required for server-side Firestore reads/writes)
- `ADMIN_UIDS` / `ADMIN_EMAILS` / `ADMIN_API_SECRET` (required for `/api/admin/codes` and `/api/admin/entitlement`)
- `ALLOWED_ORIGINS` (optional comma-separated extra browser origins allowed by CORS)

## Running Local Tests

```bash
node --import tsx --test functions/test/paypal-webhook.test.ts functions/test/admin-entitlement.test.ts functions/test/entitlement-api.test.ts functions/test/rewards-system.test.ts
```
