/**
 * Strict upload and metadata validation for cloud streaming tracks.
 * Rejects dangerous MIME types, mismatched extensions, oversized files, and invalid statuses.
 */

export const MAX_AUDIO_BYTES = 50 * 1024 * 1024; // 50 MB
export const MAX_COVER_BYTES = 5 * 1024 * 1024; // 5 MB

export type TrackStatus = 'draft' | 'published' | 'disabled';

export interface ValidatedAudioFile {
  ext: string;
  mimeType: string;
  sizeBytes: number;
}

export interface ValidatedCoverFile {
  ext: string;
  mimeType: string;
  sizeBytes: number;
}

const ALLOWED_AUDIO_EXTENSIONS = new Map<string, string>([
  ['mp3', 'audio/mpeg'],
  ['m4a', 'audio/mp4'],
  ['aac', 'audio/aac'],
  ['flac', 'audio/flac'],
  ['ogg', 'audio/ogg'],
  ['opus', 'audio/opus'],
  ['wav', 'audio/wav'],
]);

const ALLOWED_AUDIO_MIMES = new Set([
  'audio/mpeg',
  'audio/mp3',
  'audio/mp4',
  'audio/x-m4a',
  'audio/m4a',
  'audio/aac',
  'audio/flac',
  'audio/x-flac',
  'audio/ogg',
  'audio/opus',
  'audio/wav',
  'audio/x-wav',
  'audio/wave',
]);

const ALLOWED_IMAGE_EXTENSIONS = new Map<string, string>([
  ['jpg', 'image/jpeg'],
  ['jpeg', 'image/jpeg'],
  ['png', 'image/png'],
  ['webp', 'image/webp'],
]);

const ALLOWED_IMAGE_MIMES = new Set(['image/jpeg', 'image/png', 'image/webp']);

export function slugifyId(input: string, fallback = 'item'): string {
  const cleaned = input
    .toLowerCase()
    .trim()
    .replace(/[^a-z0-9\u0600-\u06ff]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 64);
  return cleaned || fallback;
}

export function sanitizeText(raw: unknown, maxLen: number): string {
  if (typeof raw !== 'string') return '';
  return raw.replace(/[\u0000-\u001f\u007f]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, maxLen);
}

export function parseStatus(raw: unknown, fallback: TrackStatus = 'published'): TrackStatus {
  const v = typeof raw === 'string' ? raw.trim().toLowerCase() : '';
  if (v === 'draft' || v === 'published' || v === 'disabled') return v;
  return fallback;
}

export function parseReleaseDate(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  const trimmed = raw.trim();
  if (!trimmed) return null;
  if (/^\d{4}-\d{2}-\d{2}$/.test(trimmed)) return trimmed;
  if (/^\d{4}$/.test(trimmed)) return `${trimmed}-01-01`;
  const parsed = Date.parse(trimmed);
  if (Number.isNaN(parsed)) return null;
  return new Date(parsed).toISOString().slice(0, 10);
}

function fileExtension(name: string): string {
  const base = name.split(/[\\/]/).pop() ?? '';
  const dot = base.lastIndexOf('.');
  if (dot < 0) return '';
  return base.slice(dot + 1).toLowerCase();
}

function matchesAudioMagic(header: Uint8Array, ext: string): boolean {
  if (header.length < 4) return false;
  // MP3 (ID3 tag or MPEG frame sync 0xFF 0xE0..FF)
  if (ext === 'mp3') {
    const isId3 = header[0] === 0x49 && header[1] === 0x44 && header[2] === 0x33;
    const isFrame = header[0] === 0xff && (header[1] & 0xe0) === 0xe0;
    return isId3 || isFrame;
  }
  // FLAC ('fLaC')
  if (ext === 'flac') {
    return header[0] === 0x66 && header[1] === 0x4c && header[2] === 0x61 && header[3] === 0x43;
  }
  // OGG / OPUS ('OggS')
  if (ext === 'ogg' || ext === 'opus') {
    return header[0] === 0x4f && header[1] === 0x67 && header[2] === 0x67 && header[3] === 0x53;
  }
  // WAV ('RIFF'....'WAVE')
  if (ext === 'wav') {
    return (
      header.length >= 12 &&
      header[0] === 0x52 &&
      header[1] === 0x49 &&
      header[2] === 0x46 &&
      header[3] === 0x46 &&
      header[8] === 0x57 &&
      header[9] === 0x41 &&
      header[10] === 0x56 &&
      header[11] === 0x45
    );
  }
  // M4A/MP4 ('ftyp' at offset 4) or AAC ADTS sync
  if (ext === 'm4a') {
    return (
      header.length >= 8 &&
      header[4] === 0x66 &&
      header[5] === 0x74 &&
      header[6] === 0x79 &&
      header[7] === 0x70
    );
  }
  if (ext === 'aac') {
    const isAdts = header[0] === 0xff && (header[1] & 0xf0) === 0xf0;
    const isMp4 =
      header.length >= 8 &&
      header[4] === 0x66 &&
      header[5] === 0x74 &&
      header[6] === 0x79 &&
      header[7] === 0x70;
    return isAdts || isMp4;
  }
  return false;
}

function matchesImageMagic(header: Uint8Array): 'image/jpeg' | 'image/png' | 'image/webp' | null {
  if (header.length >= 3 && header[0] === 0xff && header[1] === 0xd8 && header[2] === 0xff) {
    return 'image/jpeg';
  }
  if (
    header.length >= 8 &&
    header[0] === 0x89 &&
    header[1] === 0x50 &&
    header[2] === 0x4e &&
    header[3] === 0x47 &&
    header[4] === 0x0d &&
    header[5] === 0x0a &&
    header[6] === 0x1a &&
    header[7] === 0x0a
  ) {
    return 'image/png';
  }
  if (
    header.length >= 12 &&
    header[0] === 0x52 &&
    header[1] === 0x49 &&
    header[2] === 0x46 &&
    header[3] === 0x46 &&
    header[8] === 0x57 &&
    header[9] === 0x45 &&
    header[10] === 0x42 &&
    header[11] === 0x50
  ) {
    return 'image/webp';
  }
  return null;
}

export function validateAudioUpload(fileName: string, claimedMime: string, bytes: Uint8Array): ValidatedAudioFile {
  if (bytes.byteLength === 0) {
    throw new Error('Audio file is empty.');
  }
  if (bytes.byteLength > MAX_AUDIO_BYTES) {
    throw new Error('Audio file exceeds the 50 MB upload limit.');
  }
  const ext = fileExtension(fileName);
  const canonicalMime = ALLOWED_AUDIO_EXTENSIONS.get(ext);
  if (!canonicalMime) {
    throw new Error('Unsupported audio format. Allowed: MP3, M4A, AAC, FLAC, OGG, OPUS, WAV.');
  }
  const normalizedClaim = claimedMime.trim().toLowerCase().split(';')[0];
  if (normalizedClaim && normalizedClaim !== 'application/octet-stream' && !ALLOWED_AUDIO_MIMES.has(normalizedClaim)) {
    throw new Error('Unsupported audio MIME type.');
  }
  if (!matchesAudioMagic(bytes.subarray(0, 16), ext)) {
    throw new Error('Uploaded file content does not match the declared audio format.');
  }
  return {
    ext,
    mimeType: canonicalMime,
    sizeBytes: bytes.byteLength,
  };
}

export function validateCoverUpload(fileName: string, claimedMime: string, bytes: Uint8Array): ValidatedCoverFile {
  if (bytes.byteLength === 0) {
    throw new Error('Cover image file is empty.');
  }
  if (bytes.byteLength > MAX_COVER_BYTES) {
    throw new Error('Cover image exceeds the 5 MB upload limit.');
  }
  const ext = fileExtension(fileName);
  const extMime = ALLOWED_IMAGE_EXTENSIONS.get(ext);
  if (!extMime) {
    throw new Error('Unsupported cover image format. Allowed: JPG, PNG, WebP.');
  }
  const normalizedClaim = claimedMime.trim().toLowerCase().split(';')[0];
  if (normalizedClaim && normalizedClaim !== 'application/octet-stream' && !ALLOWED_IMAGE_MIMES.has(normalizedClaim)) {
    throw new Error('Unsupported cover image MIME type.');
  }
  const detected = matchesImageMagic(bytes.subarray(0, 16));
  if (!detected) {
    throw new Error('Uploaded cover file is not a valid JPG, PNG, or WebP image.');
  }
  return {
    ext: detected === 'image/png' ? 'png' : detected === 'image/webp' ? 'webp' : 'jpg',
    mimeType: detected,
    sizeBytes: bytes.byteLength,
  };
}

export function parseHttpRangeHeader(
  rangeHeader: string | null,
  totalSize: number
): { start: number; end: number } | 'unsatisfiable' | null {
  if (!rangeHeader) return null;
  const match = /^bytes=(\d*)-(\d*)$/i.exec(rangeHeader.trim());
  if (!match) return 'unsatisfiable';
  const startRaw = match[1];
  const endRaw = match[2];
  if (!startRaw && !endRaw) return 'unsatisfiable';

  if (!startRaw && endRaw) {
    const suffix = Number(endRaw);
    if (!Number.isInteger(suffix) || suffix <= 0) return 'unsatisfiable';
    const start = Math.max(0, totalSize - suffix);
    return { start, end: totalSize - 1 };
  }

  const start = Number(startRaw);
  const end = endRaw ? Number(endRaw) : totalSize - 1;
  if (!Number.isInteger(start) || !Number.isInteger(end) || start < 0 || start >= totalSize || end < start) {
    return 'unsatisfiable';
  }
  return { start, end: Math.min(end, totalSize - 1) };
}

export function isSafeObjectKey(key: string): boolean {
  return /^[a-z0-9][a-z0-9/_-]{2,120}\.[a-z0-9]{2,6}$/i.test(key) && !key.includes('..');
}
