/**
 * Web Crypto authentication & time-limited signed streaming URL helpers.
 * Compatible with Cloudflare Workers runtime (zero Node built-ins required).
 */

const encoder = new TextEncoder();

export interface SignedStreamParams {
  exp: number;
  sig: string;
}

export function bytesToHex(bytes: Uint8Array): string {
  let out = '';
  for (let i = 0; i < bytes.length; i++) {
    out += bytes[i].toString(16).padStart(2, '0');
  }
  return out;
}

export function hexToBytes(hex: string): Uint8Array {
  if (!/^[0-9a-f]+$/i.test(hex) || hex.length % 2 !== 0) {
    return new Uint8Array(0);
  }
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) {
    out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  }
  return out;
}

export function timingSafeEqual(a: string, b: string): boolean {
  const ba = encoder.encode(a);
  const bb = encoder.encode(b);
  if (ba.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ba.length; i++) {
    diff |= ba[i] ^ bb[i];
  }
  return diff === 0;
}

export async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', encoder.encode(value));
  return bytesToHex(new Uint8Array(digest));
}

export function randomTokenHex(byteLength = 32): string {
  const bytes = new Uint8Array(byteLength);
  crypto.getRandomValues(bytes);
  return bytesToHex(bytes);
}

/**
 * Hashes a password with PBKDF2-HMAC-SHA256 and a random 16-byte salt.
 * Output format: `pbkdf2$<iterations>$<saltHex>$<hashHex>`.
 */
export async function hashPassword(password: string, iterations = 100_000): Promise<string> {
  const salt = new Uint8Array(16);
  crypto.getRandomValues(salt);
  const key = await crypto.subtle.importKey('raw', encoder.encode(password), 'PBKDF2', false, ['deriveBits']);
  const bits = await crypto.subtle.deriveBits(
    { name: 'PBKDF2', hash: 'SHA-256', salt, iterations },
    key,
    256
  );
  return `pbkdf2$${iterations}$${bytesToHex(salt)}$${bytesToHex(new Uint8Array(bits))}`;
}

export async function verifyPassword(password: string, storedHash: string): Promise<boolean> {
  const parts = storedHash.split('$');
  if (parts.length !== 4 || parts[0] !== 'pbkdf2') return false;
  const iterations = Number(parts[1]);
  if (!Number.isInteger(iterations) || iterations < 10_000 || iterations > 500_000) return false;
  const salt = hexToBytes(parts[2]);
  const expectedHex = parts[3].toLowerCase();
  if (salt.length < 8 || expectedHex.length !== 64) return false;
  const key = await crypto.subtle.importKey('raw', encoder.encode(password), 'PBKDF2', false, ['deriveBits']);
  const bits = await crypto.subtle.deriveBits(
    { name: 'PBKDF2', hash: 'SHA-256', salt, iterations },
    key,
    256
  );
  const actualHex = bytesToHex(new Uint8Array(bits));
  return timingSafeEqual(actualHex, expectedHex);
}

async function hmacSha256Hex(secret: string, message: string): Promise<string> {
  const key = await crypto.subtle.importKey(
    'raw',
    encoder.encode(secret),
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['sign']
  );
  const sig = await crypto.subtle.sign('HMAC', key, encoder.encode(message));
  return bytesToHex(new Uint8Array(sig));
}

export async function signStreamUrl(
  baseUrl: string,
  trackId: string,
  secret: string,
  ttlSeconds: number,
  nowSec = Math.floor(Date.now() / 1000)
): Promise<string> {
  const safeTtl = Math.max(60, Math.min(86_400, Math.floor(ttlSeconds || 14_400)));
  const exp = nowSec + safeTtl;
  const payload = `stream:${trackId}:${exp}`;
  const sig = await hmacSha256Hex(secret, payload);
  const cleanBase = baseUrl.replace(/\/+$/, '');
  return `${cleanBase}/api/stream/${encodeURIComponent(trackId)}?exp=${exp}&sig=${sig}`;
}

export async function verifyStreamSignature(
  trackId: string,
  expRaw: string | null,
  sigRaw: string | null,
  secret: string,
  nowSec = Math.floor(Date.now() / 1000)
): Promise<boolean> {
  if (!secret || !expRaw || !sigRaw) return false;
  const exp = Number(expRaw);
  if (!Number.isInteger(exp) || exp < nowSec) return false;
  if (!/^[0-9a-f]{64}$/i.test(sigRaw)) return false;
  const expected = await hmacSha256Hex(secret, `stream:${trackId}:${exp}`);
  return timingSafeEqual(sigRaw.toLowerCase(), expected.toLowerCase());
}
