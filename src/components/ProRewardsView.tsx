import React, { useEffect, useState } from 'react';
import {
  ArrowLeft,
  Check,
  Copy,
  ExternalLink,
  Gift,
  KeyRound,
  RefreshCw,
  Share2,
  ShieldCheck,
  Sparkles,
} from 'lucide-react';
import { LiquidGlassButton, LiquidGlassCard } from './LiquidGlass';
import { AccentOption } from '../data/novaLibrary';
import {
  captureReferralCodeFromUrl,
  clearPendingReferralCode,
  formatRemainingMs,
  getPendingReferralCode,
  GiftCodeSummary,
  normalizeGiftCodeInput,
  OFFICIAL_PRO_URL,
  rewardsApi,
  RewardsStatusResponse,
} from '../services/rewardsApi';

interface ProRewardsViewProps {
  accentHex: string;
  accent?: AccentOption;
  onBack: () => void;
}

export function ProRewardsView({ accentHex, accent, onBack }: ProRewardsViewProps) {
  const [authToken, setAuthToken] = useState('');
  const [statusData, setStatusData] = useState<RewardsStatusResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const [pendingRef, setPendingRef] = useState<string | null>(() => getPendingReferralCode());
  const [manualRefCode, setManualRefCode] = useState('');
  const [giftCode, setGiftCode] = useState('');
  const [copiedLink, setCopiedLink] = useState(false);

  // Admin code management (gated strictly by backend authorization)
  const [showAdmin, setShowAdmin] = useState(false);
  const [adminToken, setAdminToken] = useState('');
  const [adminCodes, setAdminCodes] = useState<GiftCodeSummary[]>([]);
  const [newCodeLabel, setNewCodeLabel] = useState('Community Gift');
  const [newCustomCode, setNewCustomCode] = useState('');
  const [newCodeDays, setNewCodeDays] = useState('7');
  const [newCodeMaxUses, setNewCodeMaxUses] = useState('1');
  const [newCodeExpiryDays, setNewCodeExpiryDays] = useState('30');
  const [createdCode, setCreatedCode] = useState<string | null>(null);

  useEffect(() => {
    const captured = captureReferralCodeFromUrl();
    if (captured) {
      setPendingRef(captured);
      setManualRefCode(captured);
    }
  }, []);

  const loadAccountStatus = async (tokenOverride?: string) => {
    const token = (tokenOverride ?? authToken).trim();
    if (!token) {
      setError('Provide a valid Firebase ID token to verify your account status.');
      return;
    }
    setLoading(true);
    setError(null);
    setMessage(null);
    try {
      const res = await rewardsApi.getStatus(token);
      if (res.status !== 200 || !res.data?.ok) {
        setError('Could not verify account status with the backend.');
        return;
      }
      setStatusData(res.data);
    } catch {
      setError('Network error while contacting the NOVA MUSIC backend.');
    } finally {
      setLoading(false);
    }
  };

  const handleClaimWelcome = async () => {
    if (!authToken.trim()) return;
    setLoading(true);
    setError(null);
    setMessage(null);
    try {
      const res = await rewardsApi.claimWelcome(authToken.trim());
      if (res.status === 200 && res.data?.ok) {
        setMessage(res.data.message ?? 'Welcome reward checked.');
        await loadAccountStatus(authToken.trim());
      } else {
        setError(res.data?.message ?? res.data?.error ?? 'Not eligible for welcome reward.');
      }
    } finally {
      setLoading(false);
    }
  };

  const handleClaimReferral = async () => {
    const code = (manualRefCode || pendingRef || '').trim();
    if (!authToken.trim() || !code) return;
    setLoading(true);
    setError(null);
    setMessage(null);
    try {
      const res = await rewardsApi.claimReferral(authToken.trim(), code);
      if (res.status === 200 && res.data?.ok) {
        setMessage(res.data.message ?? 'Referral reward applied!');
        clearPendingReferralCode();
        setPendingRef(null);
        await loadAccountStatus(authToken.trim());
      } else {
        setError(res.data?.message ?? res.data?.error ?? 'Referral code could not be applied.');
      }
    } finally {
      setLoading(false);
    }
  };

  const handleRedeemCode = async (e: React.FormEvent) => {
    e.preventDefault();
    const cleaned = normalizeGiftCodeInput(giftCode);
    if (!authToken.trim() || cleaned.length < 6) return;
    setLoading(true);
    setError(null);
    setMessage(null);
    try {
      const res = await rewardsApi.redeemCode(authToken.trim(), cleaned);
      if (res.status === 200 && res.data?.ok) {
        setMessage(res.data.message ?? 'Gift code redeemed!');
        setGiftCode('');
        await loadAccountStatus(authToken.trim());
      } else {
        setError(res.data?.message ?? res.data?.error ?? `Gift code could not be redeemed (HTTP ${res.status}).`);
      }
    } finally {
      setLoading(false);
    }
  };

  const handleCopyInviteLink = async () => {
    const link = statusData?.rewards.referral.inviteLink;
    if (!link) return;
    await navigator.clipboard?.writeText(link);
    setCopiedLink(true);
    window.setTimeout(() => setCopiedLink(false), 2000);
  };

  const handleLoadAdminCodes = async () => {
    if (!adminToken.trim()) return;
    setError(null);
    const res = await rewardsApi.listAdminCodes(adminToken.trim());
    if (res.status === 200 && res.data?.ok) {
      setAdminCodes(res.data.codes ?? []);
    } else {
      setError(res.data?.message ?? res.data?.error ?? `Admin authorization failed (HTTP ${res.status}).`);
    }
  };

  const handleCreateAdminCode = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!adminToken.trim()) return;
    setError(null);
    setMessage(null);
    setCreatedCode(null);
    const durationDays = Math.max(1, Math.min(365, Number(newCodeDays) || 7));
    const maxUses = Math.max(1, Math.min(100_000, Number(newCodeMaxUses) || 1));
    const expDays = Number(newCodeExpiryDays);
    const expiresAtEpochMs =
      newCodeExpiryDays.trim() !== '' && Number.isFinite(expDays) && expDays > 0
        ? Date.now() + expDays * 24 * 60 * 60 * 1000
        : null;
    const customCode = normalizeGiftCodeInput(newCustomCode);
    const res = await rewardsApi.createAdminCode(adminToken.trim(), {
      ...(customCode ? { code: customCode } : {}),
      label: newCodeLabel.trim() || 'Studio PRO Gift Code',
      durationDays,
      maxUses,
      singleUse: maxUses === 1,
      expiresAtEpochMs,
    });
    if (res.status === 201 && res.data?.ok && res.data.code) {
      setCreatedCode(res.data.code);
      setNewCustomCode('');
      await handleLoadAdminCodes();
    } else {
      setError(res.data?.message ?? res.data?.error ?? `Could not create gift code (HTTP ${res.status}).`);
    }
  };

  const handleToggleAdminCode = async (item: GiftCodeSummary) => {
    if (!adminToken.trim()) return;
    setError(null);
    setMessage(null);
    const res = await rewardsApi.setAdminCodeActive(adminToken.trim(), item.codeHash, !item.active);
    if (res.status === 200 && res.data?.ok) {
      setMessage(item.active ? `Gift code ${item.codeHint} revoked.` : `Gift code ${item.codeHint} restored.`);
      await handleLoadAdminCodes();
    } else {
      setError(res.data?.message ?? res.data?.error ?? `Could not update gift code (HTTP ${res.status}).`);
    }
  };

  const isPro = statusData?.entitlement.tier === 'PRO' || statusData?.entitlement.tier === 'FOUNDER_PRO';

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between gap-3">
        <button
          type="button"
          onClick={onBack}
          className="inline-flex items-center gap-2 rounded-full border border-white/15 bg-white/5 px-3.5 py-2 text-xs font-semibold text-white/90 hover:bg-white/10"
        >
          <ArrowLeft className="h-4 w-4" />
          Back to Player
        </button>
        <span className="text-xs font-medium text-white/60">Official Studio PRO Portal</span>
      </div>

      {/* Hero PRO Overview */}
      <LiquidGlassCard highlighted accentHex={accentHex} className="p-6 sm:p-7">
        <div className="flex flex-col gap-5 sm:flex-row sm:items-center sm:justify-between">
          <div className="space-y-2">
            <div className="inline-flex items-center gap-2 text-xs font-semibold uppercase tracking-widest" style={{ color: accentHex }}>
              <Sparkles className="h-4 w-4" />
              NOVA MUSIC Studio PRO
            </div>
            <h1 className="text-2xl font-bold tracking-tight text-white sm:text-3xl">
              {isPro ? `${statusData?.entitlement.tier.replace('_', ' ')} Active` : 'Unlock Studio PRO Audio'}
            </h1>
            <p className="max-w-xl text-sm text-slate-300">
              Purchase securely via PayPal on our official website. Your membership, 7-day welcome reward,
              24-hour friend invitation bonus, and gift codes stay synchronized across web and Android
              using your Firebase UID.
            </p>
          </div>
          <div className="flex flex-col gap-2 shrink-0">
            <a
              href={OFFICIAL_PRO_URL}
              className="inline-flex items-center justify-center gap-2 rounded-2xl px-5 py-3 text-sm font-semibold text-white transition-opacity hover:opacity-90"
              style={{ backgroundColor: accentHex }}
            >
              <ShieldCheck className="h-4 w-4" />
              Subscribe via PayPal
              <ExternalLink className="h-3.5 w-3.5" />
            </a>
            <a
              href={pendingRef ? `novamusic://invite?ref=${encodeURIComponent(pendingRef)}` : 'novamusic://account'}
              className="inline-flex items-center justify-center gap-2 rounded-2xl border border-white/15 bg-white/5 px-5 py-2.5 text-xs font-semibold text-white/90 hover:bg-white/10"
            >
              Open in NOVA MUSIC App
            </a>
          </div>
        </div>
      </LiquidGlassCard>

      {pendingRef && (
        <LiquidGlassCard className="p-4 border border-white/20">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="text-sm text-white">
              Invitation code detected: <span className="font-mono font-bold" style={{ color: accentHex }}>{pendingRef}</span>
              <span className="ml-2 text-xs text-slate-300">New accounts receive 24 hours of Studio PRO.</span>
            </div>
            <a
              href={`novamusic://invite?ref=${encodeURIComponent(pendingRef)}`}
              className="rounded-full px-4 py-1.5 text-xs font-semibold text-white"
              style={{ backgroundColor: accentHex }}
            >
              Claim in Android App
            </a>
          </div>
        </LiquidGlassCard>
      )}

      {/* Feedback */}
      {(message || error) && (
        <div
          className={`rounded-2xl border px-4 py-3 text-sm font-medium ${
            error
              ? 'border-red-500/40 bg-red-500/10 text-red-200'
              : 'border-emerald-500/40 bg-emerald-500/10 text-emerald-200'
          }`}
        >
          {error ?? message}
        </div>
      )}

      {/* Account Session Verification */}
      <LiquidGlassCard className="p-5 space-y-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white">
          <KeyRound className="h-4 w-4" style={{ color: accentHex }} />
          Verify Account & Rewards Status
        </div>
        <p className="text-xs text-slate-300">
          All rewards and entitlements are verified server-side with your Firebase ID token.
        </p>
        <div className="flex flex-col gap-2.5 sm:flex-row">
          <input
            type="password"
            value={authToken}
            onChange={(e) => setAuthToken(e.target.value)}
            placeholder="Paste Firebase ID token for account session"
            className="flex-1 rounded-xl border border-white/15 bg-black/30 px-3.5 py-2.5 text-sm text-white placeholder:text-slate-500 focus:outline-none focus:border-white/40"
          />
          <LiquidGlassButton
            highlighted
            accent={accent}
            onClick={() => void loadAccountStatus()}
            className="px-5 py-2.5 text-xs font-semibold"
          >
            <RefreshCw className={`h-3.5 w-3.5 mr-1.5 ${loading ? 'animate-spin' : ''}`} />
            Check Status
          </LiquidGlassButton>
        </div>

        {statusData && (
          <div className="grid grid-cols-1 gap-3 pt-2 sm:grid-cols-3">
            <div className="rounded-xl border border-white/10 bg-white/5 p-3">
              <div className="text-[11px] uppercase tracking-wider text-slate-400">Active Plan</div>
              <div className="mt-1 text-sm font-bold text-white">{statusData.entitlement.tier}</div>
              <div className="text-xs text-slate-300">{statusData.entitlement.source}</div>
            </div>
            <div className="rounded-xl border border-white/10 bg-white/5 p-3">
              <div className="text-[11px] uppercase tracking-wider text-slate-400">Welcome Trial (7d)</div>
              <div className="mt-1 text-sm font-bold text-white">
                {statusData.rewards.welcome.active
                  ? formatRemainingMs(statusData.rewards.welcome.remainingMs)
                  : statusData.rewards.welcome.status}
              </div>
              {!statusData.rewards.welcome.claimed && statusData.rewards.welcome.status === 'eligible' && (
                <button
                  type="button"
                  onClick={() => void handleClaimWelcome()}
                  className="mt-1.5 text-xs font-semibold underline"
                  style={{ color: accentHex }}
                >
                  Activate 7-day trial
                </button>
              )}
            </div>
            <div className="rounded-xl border border-white/10 bg-white/5 p-3">
              <div className="text-[11px] uppercase tracking-wider text-slate-400">Active Sources</div>
              <div className="mt-1 text-xs font-medium text-white">
                {statusData.rewards.activeSources.length > 0
                  ? statusData.rewards.activeSources.join(', ')
                  : 'None'}
              </div>
            </div>
          </div>
        )}
      </LiquidGlassCard>

      {/* Invite & Redeem Grid */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <LiquidGlassCard className="p-5 space-y-3">
          <div className="flex items-center gap-2 text-sm font-semibold text-white">
            <Share2 className="h-4 w-4" style={{ color: accentHex }} />
            Invite Friends — 24 Hours PRO
          </div>
          <p className="text-xs text-slate-300">
            Share your personal link. Newly created accounts receive 24 hours of Studio PRO.
          </p>

          {statusData?.rewards.referral.inviteLink && (
            <div className="flex items-center justify-between gap-2 rounded-xl border border-white/15 bg-black/30 px-3 py-2.5">
              <div className="min-w-0">
                <div className="font-mono text-xs font-bold text-white">
                  {statusData.rewards.referral.referralCode}
                </div>
                <div className="truncate text-[11px] text-slate-400">
                  {statusData.rewards.referral.inviteLink}
                </div>
              </div>
              <button
                type="button"
                onClick={() => void handleCopyInviteLink()}
                className="inline-flex items-center gap-1 rounded-lg border border-white/15 bg-white/10 px-2.5 py-1.5 text-xs font-semibold text-white hover:bg-white/20"
              >
                {copiedLink ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
                {copiedLink ? 'Copied' : 'Copy'}
              </button>
            </div>
          )}

          <div className="flex gap-2">
            <input
              type="text"
              value={manualRefCode}
              onChange={(e) => setManualRefCode(e.target.value.toUpperCase())}
              placeholder="Enter invite code (e.g. NOVA-AB12CD)"
              className="flex-1 rounded-xl border border-white/15 bg-black/30 px-3 py-2 text-xs font-mono text-white placeholder:text-slate-500"
            />
            <button
              type="button"
              disabled={!authToken.trim() || !manualRefCode.trim() || loading}
              onClick={() => void handleClaimReferral()}
              className="rounded-xl px-4 py-2 text-xs font-semibold text-white disabled:opacity-40"
              style={{ backgroundColor: accentHex }}
            >
              Apply
            </button>
          </div>
        </LiquidGlassCard>

        <LiquidGlassCard className="p-5 space-y-3">
          <div className="flex items-center gap-2 text-sm font-semibold text-white">
            <Gift className="h-4 w-4" style={{ color: accentHex }} />
            Redeem a Gift Code
          </div>
          <p className="text-xs text-slate-300">
            Enter a valid Studio PRO gift or promo code to add verified PRO time to your account.
          </p>
          <form onSubmit={(e) => void handleRedeemCode(e)} className="flex gap-2">
            <input
              type="text"
              value={giftCode}
              onChange={(e) => setGiftCode(e.target.value.toUpperCase())}
              placeholder="NOVA-XXXX-XXXX-XXXX"
              className="flex-1 rounded-xl border border-white/15 bg-black/30 px-3 py-2 text-xs font-mono text-white placeholder:text-slate-500"
            />
            <button
              type="submit"
              disabled={!authToken.trim() || giftCode.trim().length < 6 || loading}
              className="rounded-xl px-4 py-2 text-xs font-semibold text-white disabled:opacity-40"
              style={{ backgroundColor: accentHex }}
            >
              Redeem
            </button>
          </form>
          {statusData?.rewards.redeem.active && (
            <div className="text-xs font-medium text-emerald-300">
              Active gift reward: {formatRemainingMs(statusData.rewards.redeem.remainingMs)}
            </div>
          )}
        </LiquidGlassCard>
      </div>

      {/* Collapsible Admin Gift Code Console (server-enforced authorization only) */}
      <LiquidGlassCard className="p-5 space-y-3">
        <button
          type="button"
          onClick={() => setShowAdmin((prev) => !prev)}
          className="text-xs font-semibold uppercase tracking-wider text-slate-300 hover:text-white"
        >
          {showAdmin ? 'Hide Admin Gift Code Manager' : 'Admin Gift Code Manager'}
        </button>

        {showAdmin && (
          <div className="space-y-4 pt-2">
            <div className="flex flex-col gap-2 sm:flex-row">
              <input
                type="password"
                value={adminToken}
                onChange={(e) => setAdminToken(e.target.value)}
                placeholder="Admin Bearer Token (verified server-side)"
                className="flex-1 rounded-xl border border-white/15 bg-black/30 px-3 py-2 text-xs text-white"
              />
              <button
                type="button"
                onClick={() => void handleLoadAdminCodes()}
                className="rounded-xl border border-white/20 bg-white/10 px-4 py-2 text-xs font-semibold text-white hover:bg-white/20"
              >
                Load Codes
              </button>
            </div>

            <form onSubmit={(e) => void handleCreateAdminCode(e)} className="grid grid-cols-1 gap-2 sm:grid-cols-6">
              <input
                type="text"
                value={newCustomCode}
                onChange={(e) => setNewCustomCode(e.target.value.toUpperCase())}
                placeholder="Custom code (optional)"
                className="sm:col-span-2 rounded-xl border border-white/15 bg-black/30 px-3 py-2 text-xs font-mono text-white placeholder:text-slate-500"
              />
              <input
                type="text"
                value={newCodeLabel}
                onChange={(e) => setNewCodeLabel(e.target.value)}
                placeholder="Label"
                className="sm:col-span-2 rounded-xl border border-white/15 bg-black/30 px-3 py-2 text-xs text-white"
              />
              <input
                type="number"
                min={1}
                max={365}
                value={newCodeDays}
                onChange={(e) => setNewCodeDays(e.target.value)}
                placeholder="PRO days"
                title="PRO duration in days"
                className="rounded-xl border border-white/15 bg-black/30 px-3 py-2 text-xs text-white"
              />
              <input
                type="number"
                min={1}
                max={100000}
                value={newCodeMaxUses}
                onChange={(e) => setNewCodeMaxUses(e.target.value)}
                placeholder="Max uses"
                title="Maximum redemptions"
                className="rounded-xl border border-white/15 bg-black/30 px-3 py-2 text-xs text-white"
              />
              <input
                type="number"
                min={0}
                max={365}
                value={newCodeExpiryDays}
                onChange={(e) => setNewCodeExpiryDays(e.target.value)}
                placeholder="Expires in days (0 = never)"
                title="Days until code expires (0 = no expiration)"
                className="sm:col-span-3 rounded-xl border border-white/15 bg-black/30 px-3 py-2 text-xs text-white"
              />
              <button
                type="submit"
                className="sm:col-span-3 rounded-xl px-4 py-2 text-xs font-semibold text-white"
                style={{ backgroundColor: accentHex }}
              >
                {newCustomCode.trim() ? 'Create Custom Code' : 'Generate Code'}
              </button>
            </form>

            {createdCode && (
              <div className="rounded-xl border border-emerald-500/40 bg-emerald-500/10 px-4 py-3 text-xs text-emerald-100">
                Created code (shown once): <span className="font-mono font-bold">{createdCode}</span>
              </div>
            )}

            {adminCodes.length > 0 && (
              <div className="divide-y divide-white/10 rounded-xl border border-white/10">
                {adminCodes.map((item) => {
                  const statusLabel = item.status === 'revoked' || !item.active
                    ? 'Revoked'
                    : item.status === 'expired'
                      ? 'Expired'
                      : item.status === 'exhausted'
                        ? 'Limit Reached'
                        : 'Active';
                  return (
                    <div key={item.codeHash} className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-xs">
                      <div>
                        <span className="font-mono font-semibold text-white">{item.codeHint}</span>
                        <span className="ml-2 text-slate-400">{item.label}</span>
                        {item.durationMs > 0 && (
                          <span className="ml-2 text-slate-500">
                            ({Math.round(item.durationMs / (60 * 60 * 1000))}h PRO)
                          </span>
                        )}
                      </div>
                      <div className="flex items-center gap-2 text-slate-300">
                        <span>
                          {item.usedCount}/{item.maxUses} used • {statusLabel}
                        </span>
                        <button
                          type="button"
                          onClick={() => void handleToggleAdminCode(item)}
                          className={`rounded-lg border px-2.5 py-1 text-[11px] font-semibold ${
                            item.active
                              ? 'border-red-500/40 bg-red-500/10 text-red-200 hover:bg-red-500/20'
                              : 'border-emerald-500/40 bg-emerald-500/10 text-emerald-200 hover:bg-emerald-500/20'
                          }`}
                        >
                          {item.active ? 'Revoke' : 'Restore'}
                        </button>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        )}
      </LiquidGlassCard>
    </div>
  );
}
