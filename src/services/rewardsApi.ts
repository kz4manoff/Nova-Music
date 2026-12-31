export const OFFICIAL_PRO_URL = 'https://nova-website-1tg.pages.dev/pro';

export interface UnifiedEntitlementResponse {
  uid: string;
  tier: 'FREE' | 'PRO' | 'FOUNDER_PRO';
  status: string;
  source: string;
  isPro?: boolean;
  permanent?: boolean;
  expiresAtEpochMs: number | null;
  billingActive?: boolean;
  activeSourcesCsv?: string;
}

export interface RewardsStatusResponse {
  ok: boolean;
  serverTimeEpochMs: number;
  entitlement: UnifiedEntitlementResponse;
  rewards: {
    welcome: {
      claimed: boolean;
      active: boolean;
      status: string;
      startedAtEpochMs: number | null;
      expiresAtEpochMs: number | null;
      remainingMs: number;
      durationMs: number;
    };
    referral: {
      referralCode: string | null;
      inviteLink: string | null;
      appInviteLink: string | null;
      invitedRewardClaimed: boolean;
      invitedRewardActive: boolean;
      startedAtEpochMs: number | null;
      expiresAtEpochMs: number | null;
      remainingMs: number;
      durationMs: number;
    };
    redeem: {
      active: boolean;
      expiresAtEpochMs: number | null;
      remainingMs: number;
      lastLabel: string | null;
      lastDurationMs: number | null;
      totalRedeemedCount: number;
    };
    activeSources: string[];
    billingActive: boolean;
    billingSource: string | null;
    officialProUrl: string;
  };
}

export interface GiftCodeSummary {
  codeHash: string;
  codeHint: string;
  label: string;
  durationMs: number;
  expiresAtEpochMs: number | null;
  singleUse: boolean;
  maxUses: number;
  usedCount: number;
  active: boolean;
  status?: 'active' | 'revoked' | 'expired' | 'exhausted';
  createdAtEpochMs: number;
}

export function normalizeGiftCodeInput(raw: string): string {
  return raw
    .replace(/[\u200B-\u200D\uFEFF\u00A0]/g, '')
    .replace(/[\u2010-\u2015\u2212]/g, '-')
    .trim()
    .toUpperCase()
    .replace(/\s+/g, '');
}

const PENDING_REF_KEY = 'nova_pending_referral_code';

export function captureReferralCodeFromUrl(): string | null {
  try {
    const params = new URLSearchParams(window.location.search);
    const raw = params.get('ref') ?? params.get('code');
    if (!raw) return null;
    const cleaned = raw.trim().toUpperCase().replace(/[^A-Z0-9-]/g, '');
    if (cleaned.length < 6 || cleaned.length > 24) return null;
    window.localStorage.setItem(PENDING_REF_KEY, cleaned);
    return cleaned;
  } catch {
    return null;
  }
}

export function getPendingReferralCode(): string | null {
  try {
    return window.localStorage.getItem(PENDING_REF_KEY);
  } catch {
    return null;
  }
}

export function clearPendingReferralCode(): void {
  try {
    window.localStorage.removeItem(PENDING_REF_KEY);
  } catch {
    // Ignore storage errors.
  }
}

export function formatRemainingMs(remainingMs: number): string {
  if (remainingMs <= 0) return 'Expired';
  const totalMinutes = Math.ceil(remainingMs / 60_000);
  const days = Math.floor(totalMinutes / (24 * 60));
  const hours = Math.floor((totalMinutes % (24 * 60)) / 60);
  const minutes = totalMinutes % 60;
  if (days > 0 && hours > 0) return `${days}d ${hours}h left`;
  if (days > 0) return `${days}d left`;
  if (hours > 0 && minutes > 0) return `${hours}h ${minutes}m left`;
  if (hours > 0) return `${hours}h left`;
  return `${Math.max(1, minutes)}m left`;
}

async function apiFetch<T>(
  path: string,
  token: string,
  init?: RequestInit
): Promise<{ status: number; data: T | null }> {
  const headers: Record<string, string> = {
    Accept: 'application/json',
    Authorization: `Bearer ${token}`,
    ...(init?.headers as Record<string, string> | undefined),
  };
  if (init?.body && !headers['Content-Type']) {
    headers['Content-Type'] = 'application/json';
  }
  const res = await fetch(path, { ...init, headers });
  const data = (await res.json().catch(() => null)) as T | null;
  return { status: res.status, data };
}

export const rewardsApi = {
  getStatus: (token: string) =>
    apiFetch<RewardsStatusResponse>('/api/rewards/status', token, { method: 'GET' }),

  claimWelcome: (token: string) =>
    apiFetch<{ ok: boolean; granted?: boolean; message?: string; error?: string }>(
      '/api/rewards/welcome',
      token,
      { method: 'POST' }
    ),

  claimReferral: (token: string, code: string) =>
    apiFetch<{ ok: boolean; granted?: boolean; message?: string; error?: string }>(
      '/api/rewards/referral',
      token,
      { method: 'POST', body: JSON.stringify({ code }) }
    ),

  redeemCode: (token: string, code: string) =>
    apiFetch<{ ok: boolean; redeemed?: boolean; message?: string; error?: string; durationMs?: number; expiresAtEpochMs?: number }>(
      '/api/rewards/redeem',
      token,
      { method: 'POST', body: JSON.stringify({ code: normalizeGiftCodeInput(code) }) }
    ),

  listAdminCodes: (token: string) =>
    apiFetch<{ ok: boolean; codes?: GiftCodeSummary[]; error?: string; message?: string }>(
      '/api/admin/codes',
      token,
      { method: 'GET' }
    ),

  createAdminCode: (
    token: string,
    payload: {
      code?: string;
      label?: string;
      durationHours?: number;
      durationDays?: number;
      expiresAtEpochMs?: number | null;
      singleUse?: boolean;
      maxUses?: number;
    }
  ) =>
    apiFetch<{ ok: boolean; code?: string; codeHint?: string; error?: string; message?: string }>(
      '/api/admin/codes',
      token,
      {
        method: 'POST',
        body: JSON.stringify({
          ...payload,
          ...(payload.code ? { code: normalizeGiftCodeInput(payload.code) } : {}),
        }),
      }
    ),

  setAdminCodeActive: (token: string, codeHash: string, active: boolean) =>
    apiFetch<{ ok: boolean; status?: string; error?: string; message?: string }>(
      '/api/admin/codes',
      token,
      { method: 'PATCH', body: JSON.stringify({ codeHash, active }) }
    ),
};
