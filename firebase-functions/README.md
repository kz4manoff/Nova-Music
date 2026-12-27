# NOVA MUSIC — Studio PRO & FOUNDER PRO Backend (Firebase Cloud Functions v2)

This package provides the server-authoritative Google Play Billing verification and `FOUNDER_PRO` entitlement service for **NOVA MUSIC** (`com.novamusic.player`, Firebase project `nova-broadcast`).

## Security Design

- Clients **never** write to `/users/{uid}/private/entitlement` or `/users/{uid}/private/transactions/items/{txId}`.
- Every `verifyPlayPurchase` request validates a live Firebase ID token (`verifyIdToken(token, true)`).
- `FOUNDER_PRO` is granted **exclusively** from the backend secret `FOUNDER_PRO_UIDS` (comma-separated real Firebase UIDs). No UID is ever hardcoded in the Android APK or source code.
- Google Play purchases are verified server-side via the Google Play Developer API (`androidpublisher` v3) and bound to a single Firebase UID via `/playPurchaseTokens/{sha256}` (blocked from all client reads/writes by default deny-all Firestore rules).
- Real-time Developer Notifications (RTDN) handle renewals, grace periods, cancellations, holds, expirations, and revocations automatically.

## Required Setup Steps

### 1. Create Google Play Console Products (`com.novamusic.player`)
Create these exact product IDs in Google Play Console:
- `nova_studio_pro_monthly` (Subscription — monthly base plan)
- `nova_studio_pro_annual` (Subscription — annual base plan)
- `nova_studio_pro_lifetime` (One-time in-app product)

### 2. Link Play Developer API & RTDN
- Enable the **Google Play Android Developer API** in your Google Cloud project (`nova-broadcast`).
- In Play Console → **Users and permissions**, grant the Cloud Functions runtime service account access to **View financial data** and **Manage orders and subscriptions**.
- Create Pub/Sub topic `play-billing-rtdn` and configure Play Console → **Monetization setup** → Real-time developer notifications to publish to it.

### 3. Configure `FOUNDER_PRO_UIDS` Secret (with your real Firebase UID)
```bash
cd firebase-functions
npm install
firebase functions:secrets:set FOUNDER_PRO_UIDS
# Paste your real Firebase Authentication UID (comma-separated if multiple)
```

### 4. Deploy Cloud Functions & Firestore Security Rules
```bash
firebase deploy --only firestore:rules,functions --project nova-broadcast
```

### 5. Set Android Verification Endpoint
Set `NOVA_PREMIUM_VERIFY_URL` in your CI secrets / `local.properties` to the deployed HTTPS URL of `verifyPlayPurchase`:
```
https://us-central1-nova-broadcast.cloudfunctions.net/verifyPlayPurchase
```

## Running Tests
```bash
cd firebase-functions
npm test
```
