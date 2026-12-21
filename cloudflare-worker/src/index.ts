import {
  hashPassword,
  randomTokenHex,
  sha256Hex,
  signStreamUrl,
  verifyPassword,
  verifyStreamSignature,
} from './auth';
import {
  isSafeObjectKey,
  parseHttpRangeHeader,
  parseReleaseDate,
  parseStatus,
  sanitizeText,
  slugifyId,
  TrackStatus,
  validateAudioUpload,
  validateCoverUpload,
} from './validation';

export interface Env {
  MUSIC_BUCKET: R2Bucket;
  MUSIC_DB: D1Database;
  ALLOWED_ORIGINS?: string;
  PUBLIC_BASE_URL?: string;
  STREAM_URL_TTL_SECONDS?: string;
  ALLOW_ADMIN_SETUP?: string;
  STREAM_SIGNING_SECRET: string;
  SESSION_SECRET?: string;
  ADMIN_EMAIL?: string;
  ADMIN_PASSWORD_HASH?: string;
}

interface TrackRow {
  id: string;
  title: string;
  artist: string;
  artist_id: string;
  album: string;
  album_id: string;
  genre: string;
  duration_ms: number;
  release_date: string | null;
  status: TrackStatus;
  audio_r2_key: string;
  audio_mime_type: string;
  audio_size_bytes: number;
  cover_r2_key: string | null;
  cover_mime_type: string | null;
  license_label: string;
  is_download_allowed: number;
  rights_confirmed: number;
  play_count: number;
  created_at: string;
  updated_at: string;
  published_at: string | null;
}

const SESSION_TTL_SEC = 12 * 60 * 60; // 12 hours

function parseAllowedOrigins(env: Env): string[] {
  return (env.ALLOWED_ORIGINS ?? '')
    .split(',')
    .map((o) => o.trim().replace(/\/+$/, ''))
    .filter(Boolean);
}

function buildCorsHeaders(request: Request, env: Env, isAuthenticatedRoute: boolean): Record<string, string> {
  const origin = request.headers.get('Origin')?.replace(/\/+$/, '') ?? '';
  const allowed = parseAllowedOrigins(env);
  const headers: Record<string, string> = {
    'Vary': 'Origin',
    'Access-Control-Allow-Methods': 'GET, HEAD, POST, PATCH, DELETE, OPTIONS',
    'Access-Control-Allow-Headers': 'Authorization, Content-Type, Range',
    'Access-Control-Expose-Headers': 'Accept-Ranges, Content-Length, Content-Range, Content-Type',
  };

  if (origin && allowed.includes(origin)) {
    headers['Access-Control-Allow-Origin'] = origin;
  } else if (!isAuthenticatedRoute && origin && allowed.length === 0) {
    // Public read-only catalog fallback when ALLOWED_ORIGINS is not configured.
    headers['Access-Control-Allow-Origin'] = '*';
  }
  return headers;
}

function jsonResponse(
  data: unknown,
  status = 200,
  corsHeaders: Record<string, string> = {},
  extraHeaders: Record<string, string> = {}
): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'X-Content-Type-Options': 'nosniff',
      ...corsHeaders,
      ...extraHeaders,
    },
  });
}

function resolvePublicBaseUrl(request: Request, env: Env): string {
  const configured = env.PUBLIC_BASE_URL?.trim().replace(/\/+$/, '');
  if (configured && configured.startsWith('https://') && !configured.includes('YOUR_SUBDOMAIN')) {
    return configured;
  }
  const reqUrl = new URL(request.url);
  return `${reqUrl.protocol}//${reqUrl.host}`;
}

async function serializeTrack(row: TrackRow, request: Request, env: Env, includeAdminFields = false) {
  const baseUrl = resolvePublicBaseUrl(request, env);
  const ttlSec = Number(env.STREAM_URL_TTL_SECONDS ?? '14400') || 14_400;
  const streamUrl = env.STREAM_SIGNING_SECRET
    ? await signStreamUrl(baseUrl, row.id, env.STREAM_SIGNING_SECRET, ttlSec)
    : null;
  const artworkUrl = row.cover_r2_key ? `${baseUrl}/api/cover/${encodeURIComponent(row.cover_r2_key)}` : null;

  const base = {
    id: row.id,
    providerId: 'nova_backend',
    title: row.title,
    artist: row.artist,
    artistId: row.artist_id,
    album: row.album,
    albumId: row.album_id,
    genre: row.genre,
    durationMs: row.duration_ms,
    releaseDate: row.release_date ?? row.published_at?.slice(0, 10) ?? row.created_at.slice(0, 10),
    artworkUrl,
    streamUrl,
    downloadUrl: row.is_download_allowed ? streamUrl : null,
    isDownloadAllowed: Boolean(row.is_download_allowed),
    licenseLabel: row.license_label,
    playCount: row.play_count,
    mimeType: row.audio_mime_type,
    sizeBytes: row.audio_size_bytes,
    sourceUrl: `${baseUrl}/api/tracks/${encodeURIComponent(row.id)}`,
    status: row.status,
    publishedAt: row.published_at,
  };

  if (!includeAdminFields) return base;
  return {
    ...base,
    audioKey: row.audio_r2_key,
    coverKey: row.cover_r2_key,
    rightsConfirmed: Boolean(row.rights_confirmed),
    createdAt: row.created_at,
    updatedAt: row.updated_at,
  };
}

function clampPagination(url: URL, defaultLimit = 20, maxLimit = 60): { limit: number; offset: number } {
  const rawLimit = Number(url.searchParams.get('limit') ?? defaultLimit);
  const rawOffset = Number(url.searchParams.get('offset') ?? 0);
  const limit = Number.isFinite(rawLimit) ? Math.max(1, Math.min(maxLimit, Math.floor(rawLimit))) : defaultLimit;
  const offset = Number.isFinite(rawOffset) ? Math.max(0, Math.floor(rawOffset)) : 0;
  return { limit, offset };
}

async function queryPublishedTracks(
  env: Env,
  opts: {
    q?: string;
    genre?: string;
    artist?: string;
    album?: string;
    sort?: 'recent' | 'popular';
    limit: number;
    offset: number;
  }
): Promise<{ rows: TrackRow[]; total: number; hasMore: boolean }> {
  const clauses: string[] = ["status = 'published'"];
  const binds: unknown[] = [];

  if (opts.q && opts.q.trim()) {
    const like = `%${opts.q.trim().toLowerCase()}%`;
    clauses.push('(LOWER(title) LIKE ? OR LOWER(artist) LIKE ? OR LOWER(album) LIKE ? OR LOWER(genre) LIKE ?)');
    binds.push(like, like, like, like);
  }
  if (opts.genre && opts.genre.trim() && opts.genre.toLowerCase() !== 'all') {
    const g = `%${opts.genre.trim().toLowerCase().replace(/_/g, ' ')}%`;
    clauses.push('LOWER(genre) LIKE ?');
    binds.push(g);
  }
  if (opts.artist && opts.artist.trim()) {
    const a = opts.artist.trim().toLowerCase();
    clauses.push('(LOWER(artist_id) = ? OR LOWER(artist) LIKE ?)');
    binds.push(a, `%${a}%`);
  }
  if (opts.album && opts.album.trim()) {
    const al = opts.album.trim().toLowerCase();
    clauses.push('(LOWER(album_id) = ? OR LOWER(album) LIKE ?)');
    binds.push(al, `%${al}%`);
  }

  const where = clauses.join(' AND ');
  const orderBy =
    opts.sort === 'popular'
      ? 'play_count DESC, COALESCE(published_at, created_at) DESC'
      : 'COALESCE(published_at, created_at) DESC, created_at DESC';

  const countRes = await env.MUSIC_DB.prepare(`SELECT COUNT(*) AS cnt FROM tracks WHERE ${where}`)
    .bind(...binds)
    .first<{ cnt: number }>();
  const total = Number(countRes?.cnt ?? 0);

  const listRes = await env.MUSIC_DB.prepare(
    `SELECT * FROM tracks WHERE ${where} ORDER BY ${orderBy} LIMIT ? OFFSET ?`
  )
    .bind(...binds, opts.limit, opts.offset)
    .all<TrackRow>();

  const rows = listRes.results ?? [];
  return { rows, total, hasMore: opts.offset + rows.length < total };
}

async function queryArtists(env: Env, request: Request, q: string, limit: number, offset: number) {
  const baseUrl = resolvePublicBaseUrl(request, env);
  const binds: unknown[] = [];
  let where = "status = 'published'";
  if (q.trim()) {
    where += ' AND LOWER(artist) LIKE ?';
    binds.push(`%${q.trim().toLowerCase()}%`);
  }
  const rows = await env.MUSIC_DB.prepare(
    `SELECT artist_id AS id, artist AS name, COUNT(*) AS track_count, MAX(cover_r2_key) AS cover_key
     FROM tracks WHERE ${where}
     GROUP BY artist_id, artist
     ORDER BY track_count DESC, artist ASC
     LIMIT ? OFFSET ?`
  )
    .bind(...binds, limit, offset)
    .all<{ id: string; name: string; track_count: number; cover_key: string | null }>();

  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    providerId: 'nova_backend',
    name: r.name,
    trackCount: Number(r.track_count),
    artworkUrl: r.cover_key ? `${baseUrl}/api/cover/${encodeURIComponent(r.cover_key)}` : null,
    isVerified: true,
    sourceUrl: `${baseUrl}/api/artists/${encodeURIComponent(r.id)}/tracks`,
  }));
  return { items, hasMore: items.length >= limit, nextOffset: items.length >= limit ? offset + items.length : null };
}

async function queryAlbums(env: Env, request: Request, q: string, limit: number, offset: number) {
  const baseUrl = resolvePublicBaseUrl(request, env);
  const binds: unknown[] = [];
  let where = "status = 'published'";
  if (q.trim()) {
    const like = `%${q.trim().toLowerCase()}%`;
    where += ' AND (LOWER(album) LIKE ? OR LOWER(artist) LIKE ?)';
    binds.push(like, like);
  }
  const rows = await env.MUSIC_DB.prepare(
    `SELECT album_id AS id, album AS title, artist, artist_id, genre,
            MAX(release_date) AS release_date, COUNT(*) AS track_count, MAX(cover_r2_key) AS cover_key
     FROM tracks WHERE ${where}
     GROUP BY album_id, album, artist, artist_id, genre
     ORDER BY MAX(COALESCE(published_at, created_at)) DESC
     LIMIT ? OFFSET ?`
  )
    .bind(...binds, limit, offset)
    .all<{
      id: string;
      title: string;
      artist: string;
      artist_id: string;
      genre: string;
      release_date: string | null;
      track_count: number;
      cover_key: string | null;
    }>();

  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    providerId: 'nova_backend',
    title: r.title,
    artist: r.artist,
    artistId: r.artist_id,
    genre: r.genre,
    releaseDate: r.release_date,
    trackCount: Number(r.track_count),
    artworkUrl: r.cover_key ? `${baseUrl}/api/cover/${encodeURIComponent(r.cover_key)}` : null,
    sourceUrl: `${baseUrl}/v1/discover/albums/${encodeURIComponent(r.id)}/tracks`,
  }));
  return { items, hasMore: items.length >= limit, nextOffset: items.length >= limit ? offset + items.length : null };
}

async function getAdminCount(env: Env): Promise<number> {
  if (env.ADMIN_EMAIL && env.ADMIN_PASSWORD_HASH) return 1;
  const row = await env.MUSIC_DB.prepare('SELECT COUNT(*) AS cnt FROM admin_accounts').first<{ cnt: number }>();
  return Number(row?.cnt ?? 0);
}

async function requireAdminSession(request: Request, env: Env): Promise<{ adminId: string; email: string } | null> {
  const authHeader = request.headers.get('Authorization') ?? '';
  const match = /^Bearer\s+([0-9a-f]{40,128})$/i.exec(authHeader.trim());
  if (!match) return null;
  const tokenHash = await sha256Hex(match[1]);
  const nowSec = Math.floor(Date.now() / 1000);
  const row = await env.MUSIC_DB.prepare(
    'SELECT admin_id, email, expires_at FROM admin_sessions WHERE token_hash = ?'
  )
    .bind(tokenHash)
    .first<{ admin_id: string; email: string; expires_at: number }>();
  if (!row || row.expires_at < nowSec) return null;
  return { adminId: row.admin_id, email: row.email };
}

function rejectDisallowedOrigin(request: Request, env: Env): boolean {
  const origin = request.headers.get('Origin')?.replace(/\/+$/, '');
  if (!origin) return false; // Non-browser clients (curl/Android) omit Origin
  const allowed = parseAllowedOrigins(env);
  if (allowed.length === 0) return false;
  return !allowed.includes(origin);
}

async function handleStreamAudio(request: Request, env: Env, trackId: string, url: URL, corsHeaders: Record<string, string>) {
  if (!env.STREAM_SIGNING_SECRET) {
    return jsonResponse({ error: 'Stream signing secret is not configured on the server.' }, 503, corsHeaders);
  }
  const exp = url.searchParams.get('exp');
  const sig = url.searchParams.get('sig');
  const valid = await verifyStreamSignature(trackId, exp, sig, env.STREAM_SIGNING_SECRET);
  if (!valid) {
    return jsonResponse({ error: 'Invalid or expired streaming URL.' }, 403, corsHeaders);
  }

  const row = await env.MUSIC_DB.prepare(
    "SELECT id, audio_r2_key, audio_mime_type, audio_size_bytes, status FROM tracks WHERE id = ?"
  )
    .bind(trackId)
    .first<Pick<TrackRow, 'id' | 'audio_r2_key' | 'audio_mime_type' | 'audio_size_bytes' | 'status'>>();

  if (!row || row.status !== 'published') {
    return jsonResponse({ error: 'Track not found or unavailable.' }, 404, corsHeaders);
  }

  const objectHead = await env.MUSIC_BUCKET.head(row.audio_r2_key);
  if (!objectHead) {
    return jsonResponse({ error: 'Audio object missing from cloud storage.' }, 404, corsHeaders);
  }

  const totalSize = objectHead.size;
  const rangeHeader = request.headers.get('Range');
  const parsedRange = parseHttpRangeHeader(rangeHeader, totalSize);

  if (parsedRange === 'unsatisfiable') {
    return new Response(null, {
      status: 416,
      headers: {
        ...corsHeaders,
        'Content-Range': `bytes */${totalSize}`,
        'Accept-Ranges': 'bytes',
      },
    });
  }

  const baseHeaders: Record<string, string> = {
    ...corsHeaders,
    'Content-Type': row.audio_mime_type || 'audio/mpeg',
    'Accept-Ranges': 'bytes',
    'Cache-Control': 'private, max-age=3600',
    'X-Content-Type-Options': 'nosniff',
  };

  if (request.method === 'HEAD') {
    if (parsedRange) {
      const length = parsedRange.end - parsedRange.start + 1;
      return new Response(null, {
        status: 206,
        headers: {
          ...baseHeaders,
          'Content-Length': String(length),
          'Content-Range': `bytes ${parsedRange.start}-${parsedRange.end}/${totalSize}`,
        },
      });
    }
    return new Response(null, {
      status: 200,
      headers: {
        ...baseHeaders,
        'Content-Length': String(totalSize),
      },
    });
  }

  if (parsedRange) {
    const length = parsedRange.end - parsedRange.start + 1;
    const object = await env.MUSIC_BUCKET.get(row.audio_r2_key, {
      range: { offset: parsedRange.start, length },
    });
    if (!object) return jsonResponse({ error: 'Audio stream unavailable.' }, 404, corsHeaders);

    return new Response(object.body, {
      status: 206,
      headers: {
        ...baseHeaders,
        'Content-Length': String(length),
        'Content-Range': `bytes ${parsedRange.start}-${parsedRange.end}/${totalSize}`,
      },
    });
  }

  // Full progressive stream (ExoPlayer / browsers typically follow with Range requests).
  const object = await env.MUSIC_BUCKET.get(row.audio_r2_key);
  if (!object) return jsonResponse({ error: 'Audio stream unavailable.' }, 404, corsHeaders);

  // Best-effort play count increment only on initial full-stream start.
  await env.MUSIC_DB.prepare('UPDATE tracks SET play_count = play_count + 1 WHERE id = ?').bind(trackId).run();

  return new Response(object.body, {
    status: 200,
    headers: {
      ...baseHeaders,
      'Content-Length': String(totalSize),
    },
  });
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, '') || '/';
    const isAdminRoute = path.startsWith('/api/admin');
    const corsHeaders = buildCorsHeaders(request, env, isAdminRoute);

    if (request.method === 'OPTIONS') {
      if (isAdminRoute && rejectDisallowedOrigin(request, env)) {
        return new Response(null, { status: 403 });
      }
      return new Response(null, { status: 204, headers: corsHeaders });
    }

    try {
      // --- Health ---
      if (path === '/api/health' && request.method === 'GET') {
        const countRes = await env.MUSIC_DB.prepare("SELECT COUNT(*) AS cnt FROM tracks WHERE status = 'published'").first<{
          cnt: number;
        }>();
        return jsonResponse(
          {
            ok: true,
            service: 'nova-music-streaming',
            storageConfigured: Boolean(env.MUSIC_BUCKET && env.MUSIC_DB && env.STREAM_SIGNING_SECRET),
            publishedTracks: Number(countRes?.cnt ?? 0),
          },
          200,
          corsHeaders
        );
      }

      // --- Cover Artwork from R2 ---
      const coverMatch = /^\/api\/cover\/(.+)$/.exec(path);
      if (coverMatch && (request.method === 'GET' || request.method === 'HEAD')) {
        const key = decodeURIComponent(coverMatch[1]);
        if (!isSafeObjectKey(key) || !key.startsWith('covers/')) {
          return jsonResponse({ error: 'Invalid cover key.' }, 400, corsHeaders);
        }
        const obj = await env.MUSIC_BUCKET.get(key);
        if (!obj) return jsonResponse({ error: 'Cover image not found.' }, 404, corsHeaders);
        return new Response(request.method === 'HEAD' ? null : obj.body, {
          status: 200,
          headers: {
            ...corsHeaders,
            'Content-Type': obj.httpMetadata?.contentType ?? 'image/jpeg',
            'Cache-Control': 'public, max-age=86400, immutable',
            'X-Content-Type-Options': 'nosniff',
          },
        });
      }

      // --- Signed Progressive Audio Streaming (HTTP Range 206 supported) ---
      const streamMatch = /^\/api\/stream\/([^/]+)$/.exec(path);
      if (streamMatch && (request.method === 'GET' || request.method === 'HEAD')) {
        return handleStreamAudio(request, env, decodeURIComponent(streamMatch[1]), url, corsHeaders);
      }

      // --- Public Cloud Catalog Endpoints ---
      if (path === '/api/tracks' && request.method === 'GET') {
        const { limit, offset } = clampPagination(url);
        const sort = url.searchParams.get('sort') === 'popular' ? 'popular' : 'recent';
        const res = await queryPublishedTracks(env, {
          q: url.searchParams.get('q') ?? undefined,
          genre: url.searchParams.get('genre') ?? undefined,
          artist: url.searchParams.get('artist') ?? undefined,
          album: url.searchParams.get('album') ?? undefined,
          sort,
          limit,
          offset,
        });
        const items = await Promise.all(res.rows.map((r) => serializeTrack(r, request, env)));
        return jsonResponse(
          { items, total: res.total, hasMore: res.hasMore, nextOffset: res.hasMore ? offset + items.length : null },
          200,
          corsHeaders
        );
      }

      const trackDetailMatch = /^\/api\/tracks\/([^/]+)$/.exec(path);
      if (trackDetailMatch && request.method === 'GET') {
        const id = decodeURIComponent(trackDetailMatch[1]);
        const row = await env.MUSIC_DB.prepare("SELECT * FROM tracks WHERE id = ? AND status = 'published'")
          .bind(id)
          .first<TrackRow>();
        if (!row) return jsonResponse({ error: 'Track not found.' }, 404, corsHeaders);
        return jsonResponse(await serializeTrack(row, request, env), 200, corsHeaders);
      }

      if (path === '/api/artists' && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 20, 60);
        return jsonResponse(await queryArtists(env, request, url.searchParams.get('q') ?? '', limit, offset), 200, corsHeaders);
      }

      const artistTracksMatch = /^\/api\/artists\/([^/]+)\/tracks$/.exec(path);
      if (artistTracksMatch && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 40, 100);
        const res = await queryPublishedTracks(env, {
          artist: decodeURIComponent(artistTracksMatch[1]),
          sort: 'popular',
          limit,
          offset,
        });
        const items = await Promise.all(res.rows.map((r) => serializeTrack(r, request, env)));
        return jsonResponse(
          { items, total: res.total, hasMore: res.hasMore, nextOffset: res.hasMore ? offset + items.length : null },
          200,
          corsHeaders
        );
      }

      // --- Android BackendProxyDiscoverProvider Contract (/v1/discover/*) ---
      if (path === '/v1/discover/featured' && request.method === 'GET') {
        const { limit } = clampPagination(url, 10, 40);
        const res = await queryPublishedTracks(env, { sort: 'popular', limit, offset: 0 });
        const items = await Promise.all(res.rows.map((r) => serializeTrack(r, request, env)));
        return jsonResponse({ items, hasMore: false }, 200, corsHeaders);
      }

      if (path === '/v1/discover/trending' && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 20, 60);
        const category = url.searchParams.get('category') ?? '';
        const genreFilter = category && category !== 'all' && category !== 'trending' && category !== 'new_releases' ? category : undefined;
        const sort = category === 'new_releases' ? 'recent' : 'popular';
        const res = await queryPublishedTracks(env, { genre: genreFilter, sort, limit, offset });
        const items = await Promise.all(res.rows.map((r) => serializeTrack(r, request, env)));
        return jsonResponse(
          { items, hasMore: res.hasMore, nextOffset: res.hasMore ? offset + items.length : null },
          200,
          corsHeaders
        );
      }

      if (path === '/v1/discover/new-releases' && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 16, 60);
        const res = await queryPublishedTracks(env, { sort: 'recent', limit, offset });
        const items = await Promise.all(res.rows.map((r) => serializeTrack(r, request, env)));
        return jsonResponse(
          { items, hasMore: res.hasMore, nextOffset: res.hasMore ? offset + items.length : null },
          200,
          corsHeaders
        );
      }

      if (path === '/v1/discover/albums' && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 12, 60);
        return jsonResponse(await queryAlbums(env, request, '', limit, offset), 200, corsHeaders);
      }

      if (path === '/v1/discover/artists' && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 12, 60);
        return jsonResponse(await queryArtists(env, request, '', limit, offset), 200, corsHeaders);
      }

      const v1AlbumTracksMatch = /^\/v1\/discover\/albums\/([^/]+)\/tracks$/.exec(path);
      if (v1AlbumTracksMatch && request.method === 'GET') {
        const res = await queryPublishedTracks(env, {
          album: decodeURIComponent(v1AlbumTracksMatch[1]),
          sort: 'recent',
          limit: 60,
          offset: 0,
        });
        const items = await Promise.all(res.rows.map((r) => serializeTrack(r, request, env)));
        return jsonResponse({ items, hasMore: false }, 200, corsHeaders);
      }

      const v1ArtistTracksMatch = /^\/v1\/discover\/artists\/([^/]+)\/tracks$/.exec(path);
      if (v1ArtistTracksMatch && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 40, 100);
        const res = await queryPublishedTracks(env, {
          artist: decodeURIComponent(v1ArtistTracksMatch[1]),
          sort: 'popular',
          limit,
          offset,
        });
        const items = await Promise.all(res.rows.map((r) => serializeTrack(r, request, env)));
        return jsonResponse(
          { items, hasMore: res.hasMore, nextOffset: res.hasMore ? offset + items.length : null },
          200,
          corsHeaders
        );
      }

      if (path === '/v1/discover/playlists' || /^\/v1\/discover\/playlists\/[^/]+\/tracks$/.test(path)) {
        return jsonResponse({ items: [], hasMore: false }, 200, corsHeaders);
      }

      if (path === '/v1/discover/recommendations' && request.method === 'GET') {
        const { limit } = clampPagination(url, 16, 40);
        const genres = (url.searchParams.get('genres') ?? '').split(',').map((s) => s.trim()).filter(Boolean);
        const res = await queryPublishedTracks(env, { genre: genres[0], sort: 'popular', limit, offset: 0 });
        const items = await Promise.all(res.rows.map((r) => serializeTrack(r, request, env)));
        return jsonResponse({ items, hasMore: false }, 200, corsHeaders);
      }

      if (path === '/v1/discover/search/tracks' && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 20, 60);
        const category = url.searchParams.get('category') ?? '';
        const genreFilter = category && category !== 'all' && category !== 'trending' && category !== 'new_releases' ? category : undefined;
        const res = await queryPublishedTracks(env, {
          q: url.searchParams.get('q') ?? undefined,
          genre: genreFilter,
          sort: category === 'new_releases' ? 'recent' : 'popular',
          limit,
          offset,
        });
        const items = await Promise.all(res.rows.map((r) => serializeTrack(r, request, env)));
        return jsonResponse(
          { items, hasMore: res.hasMore, nextOffset: res.hasMore ? offset + items.length : null },
          200,
          corsHeaders
        );
      }

      if (path === '/v1/discover/search/albums' && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 20, 60);
        return jsonResponse(await queryAlbums(env, request, url.searchParams.get('q') ?? '', limit, offset), 200, corsHeaders);
      }

      if (path === '/v1/discover/search/artists' && request.method === 'GET') {
        const { limit, offset } = clampPagination(url, 20, 60);
        return jsonResponse(await queryArtists(env, request, url.searchParams.get('q') ?? '', limit, offset), 200, corsHeaders);
      }

      if (path === '/v1/discover/search/playlists' && request.method === 'GET') {
        return jsonResponse({ items: [], hasMore: false }, 200, corsHeaders);
      }

      // --- Authenticated Admin Music Management Endpoints ---
      if (isAdminRoute) {
        if (rejectDisallowedOrigin(request, env)) {
          return jsonResponse({ error: 'Origin not allowed.' }, 403, corsHeaders);
        }

        if (path === '/api/admin/status' && request.method === 'GET') {
          const adminCount = await getAdminCount(env);
          const session = await requireAdminSession(request, env);
          return jsonResponse(
            {
              setupRequired: adminCount === 0,
              setupAllowed: adminCount === 0 && env.ALLOW_ADMIN_SETUP === 'true',
              authenticated: Boolean(session),
              email: session?.email ?? null,
              signingConfigured: Boolean(env.STREAM_SIGNING_SECRET),
            },
            200,
            corsHeaders
          );
        }

        if (path === '/api/admin/setup' && request.method === 'POST') {
          const adminCount = await getAdminCount(env);
          if (adminCount > 0 || env.ALLOW_ADMIN_SETUP !== 'true') {
            return jsonResponse({ error: 'Admin setup is disabled.' }, 403, corsHeaders);
          }
          const body = (await request.json().catch(() => null)) as { email?: string; password?: string } | null;
          const email = sanitizeText(body?.email, 160).toLowerCase();
          const password = typeof body?.password === 'string' ? body.password : '';
          if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email)) {
            return jsonResponse({ error: 'Valid admin email is required.' }, 400, corsHeaders);
          }
          if (password.length < 10) {
            return jsonResponse({ error: 'Password must be at least 10 characters.' }, 400, corsHeaders);
          }
          const id = crypto.randomUUID();
          const nowIso = new Date().toISOString();
          const passwordHash = await hashPassword(password);
          await env.MUSIC_DB.prepare(
            'INSERT INTO admin_accounts (id, email, password_hash, created_at, updated_at) VALUES (?, ?, ?, ?, ?)'
          )
            .bind(id, email, passwordHash, nowIso, nowIso)
            .run();

          const token = randomTokenHex(32);
          const tokenHash = await sha256Hex(token);
          const nowSec = Math.floor(Date.now() / 1000);
          await env.MUSIC_DB.prepare(
            'INSERT INTO admin_sessions (token_hash, admin_id, email, created_at, expires_at) VALUES (?, ?, ?, ?, ?)'
          )
            .bind(tokenHash, id, email, nowSec, nowSec + SESSION_TTL_SEC)
            .run();

          return jsonResponse({ token, email, expiresInSec: SESSION_TTL_SEC }, 201, corsHeaders);
        }

        if (path === '/api/admin/login' && request.method === 'POST') {
          const body = (await request.json().catch(() => null)) as { email?: string; password?: string } | null;
          const email = sanitizeText(body?.email, 160).toLowerCase();
          const password = typeof body?.password === 'string' ? body.password : '';
          if (!email || !password) {
            return jsonResponse({ error: 'Email and password are required.' }, 400, corsHeaders);
          }

          let adminId: string | null = null;
          let matched = false;

          if (env.ADMIN_EMAIL && env.ADMIN_PASSWORD_HASH && email === env.ADMIN_EMAIL.trim().toLowerCase()) {
            matched = await verifyPassword(password, env.ADMIN_PASSWORD_HASH);
            if (matched) adminId = 'env-admin';
          } else {
            const row = await env.MUSIC_DB.prepare(
              'SELECT id, email, password_hash FROM admin_accounts WHERE email = ?'
            )
              .bind(email)
              .first<{ id: string; email: string; password_hash: string }>();
            if (row && (await verifyPassword(password, row.password_hash))) {
              matched = true;
              adminId = row.id;
            }
          }

          if (!matched || !adminId) {
            return jsonResponse({ error: 'Invalid credentials.' }, 401, corsHeaders);
          }

          const token = randomTokenHex(32);
          const tokenHash = await sha256Hex(token);
          const nowSec = Math.floor(Date.now() / 1000);
          await env.MUSIC_DB.prepare('DELETE FROM admin_sessions WHERE expires_at < ?').bind(nowSec).run();
          await env.MUSIC_DB.prepare(
            'INSERT INTO admin_sessions (token_hash, admin_id, email, created_at, expires_at) VALUES (?, ?, ?, ?, ?)'
          )
            .bind(tokenHash, adminId, email, nowSec, nowSec + SESSION_TTL_SEC)
            .run();

          return jsonResponse({ token, email, expiresInSec: SESSION_TTL_SEC }, 200, corsHeaders);
        }

        // All remaining /api/admin/* endpoints strictly require a verified session.
        const session = await requireAdminSession(request, env);
        if (!session) {
          return jsonResponse({ error: 'Authentication required.' }, 401, corsHeaders);
        }

        if (path === '/api/admin/logout' && request.method === 'POST') {
          const authHeader = request.headers.get('Authorization') ?? '';
          const token = authHeader.replace(/^Bearer\s+/i, '').trim();
          if (token) {
            await env.MUSIC_DB.prepare('DELETE FROM admin_sessions WHERE token_hash = ?')
              .bind(await sha256Hex(token))
              .run();
          }
          return jsonResponse({ ok: true }, 200, corsHeaders);
        }

        if (path === '/api/admin/tracks' && request.method === 'GET') {
          const res = await env.MUSIC_DB.prepare(
            'SELECT * FROM tracks ORDER BY created_at DESC LIMIT 200'
          ).all<TrackRow>();
          const items = await Promise.all((res.results ?? []).map((r) => serializeTrack(r, request, env, true)));
          return jsonResponse({ items }, 200, corsHeaders);
        }

        if (path === '/api/admin/tracks' && request.method === 'POST') {
          const formData = await request.formData();
          const rightsConfirmed = String(formData.get('rightsConfirmed') ?? '').toLowerCase() === 'true';
          if (!rightsConfirmed) {
            return jsonResponse(
              { error: 'You must confirm you hold rights or permission to distribute this audio.' },
              400,
              corsHeaders
            );
          }
          const title = sanitizeText(formData.get('title'), 160);
          const artist = sanitizeText(formData.get('artist'), 140);
          const album = sanitizeText(formData.get('album'), 140) || 'Single';
          const genre = sanitizeText(formData.get('genre'), 80) || 'Music';
          const licenseLabel = sanitizeText(formData.get('licenseLabel'), 120) || 'Authorized Stream';
          const status = parseStatus(formData.get('status'), 'published');
          const releaseDate = parseReleaseDate(formData.get('releaseDate'));
          const durationMs = Math.max(0, Math.floor(Number(formData.get('durationMs') ?? 0) || 0));
          const isDownloadAllowed = String(formData.get('isDownloadAllowed') ?? '').toLowerCase() === 'true' ? 1 : 0;

          if (!title || !artist) {
            return jsonResponse({ error: 'Track title and artist name are required.' }, 400, corsHeaders);
          }

          const audioFile = formData.get('audio');
          if (!(audioFile instanceof File)) {
            return jsonResponse({ error: 'An audio file upload is required.' }, 400, corsHeaders);
          }

          const audioBytes = new Uint8Array(await audioFile.arrayBuffer());
          let validatedAudio;
          try {
            validatedAudio = validateAudioUpload(audioFile.name, audioFile.type, audioBytes);
          } catch (e) {
            return jsonResponse({ error: e instanceof Error ? e.message : 'Invalid audio file.' }, 400, corsHeaders);
          }

          const trackId = crypto.randomUUID();
          const audioKey = `audio/${trackId}.${validatedAudio.ext}`;
          await env.MUSIC_BUCKET.put(audioKey, audioBytes, {
            httpMetadata: { contentType: validatedAudio.mimeType },
          });

          let coverKey: string | null = null;
          let coverMime: string | null = null;
          const coverFile = formData.get('cover');
          if (coverFile instanceof File && coverFile.size > 0) {
            const coverBytes = new Uint8Array(await coverFile.arrayBuffer());
            try {
              const validatedCover = validateCoverUpload(coverFile.name, coverFile.type, coverBytes);
              coverKey = `covers/${trackId}.${validatedCover.ext}`;
              coverMime = validatedCover.mimeType;
              await env.MUSIC_BUCKET.put(coverKey, coverBytes, {
                httpMetadata: { contentType: validatedCover.mimeType },
              });
            } catch (e) {
              await env.MUSIC_BUCKET.delete(audioKey);
              return jsonResponse({ error: e instanceof Error ? e.message : 'Invalid cover image.' }, 400, corsHeaders);
            }
          }

          const nowIso = new Date().toISOString();
          const publishedAt = status === 'published' ? nowIso : null;
          const artistId = slugifyId(artist, 'artist');
          const albumId = slugifyId(`${artist}-${album}`, 'single');

          await env.MUSIC_DB.prepare(
            `INSERT INTO tracks (
              id, title, artist, artist_id, album, album_id, genre, duration_ms, release_date,
              status, audio_r2_key, audio_mime_type, audio_size_bytes, cover_r2_key, cover_mime_type,
              license_label, is_download_allowed, rights_confirmed, play_count, created_at, updated_at, published_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, 0, ?, ?, ?)`
          )
            .bind(
              trackId,
              title,
              artist,
              artistId,
              album,
              albumId,
              genre,
              durationMs,
              releaseDate ?? nowIso.slice(0, 10),
              status,
              audioKey,
              validatedAudio.mimeType,
              validatedAudio.sizeBytes,
              coverKey,
              coverMime,
              licenseLabel,
              isDownloadAllowed,
              nowIso,
              nowIso,
              publishedAt
            )
            .run();

          const created = await env.MUSIC_DB.prepare('SELECT * FROM tracks WHERE id = ?').bind(trackId).first<TrackRow>();
          return jsonResponse(created ? await serializeTrack(created, request, env, true) : { id: trackId }, 201, corsHeaders);
        }

        const adminTrackMatch = /^\/api\/admin\/tracks\/([^/]+)$/.exec(path);
        if (adminTrackMatch && request.method === 'PATCH') {
          const trackId = decodeURIComponent(adminTrackMatch[1]);
          const existing = await env.MUSIC_DB.prepare('SELECT * FROM tracks WHERE id = ?').bind(trackId).first<TrackRow>();
          if (!existing) return jsonResponse({ error: 'Track not found.' }, 404, corsHeaders);

          const body = (await request.json().catch(() => null)) as Record<string, unknown> | null;
          if (!body) return jsonResponse({ error: 'Invalid JSON body.' }, 400, corsHeaders);

          const title = sanitizeText(body.title ?? existing.title, 160) || existing.title;
          const artist = sanitizeText(body.artist ?? existing.artist, 140) || existing.artist;
          const album = sanitizeText(body.album ?? existing.album, 140) || existing.album;
          const genre = sanitizeText(body.genre ?? existing.genre, 80) || existing.genre;
          const licenseLabel = sanitizeText(body.licenseLabel ?? existing.license_label, 120) || existing.license_label;
          const status = parseStatus(body.status, existing.status);
          const releaseDate = body.releaseDate !== undefined ? parseReleaseDate(body.releaseDate) : existing.release_date;
          const durationMs =
            body.durationMs !== undefined ? Math.max(0, Math.floor(Number(body.durationMs) || 0)) : existing.duration_ms;
          const isDownloadAllowed =
            body.isDownloadAllowed !== undefined ? (body.isDownloadAllowed ? 1 : 0) : existing.is_download_allowed;
          const nowIso = new Date().toISOString();
          const publishedAt =
            status === 'published' ? existing.published_at ?? nowIso : existing.published_at;

          await env.MUSIC_DB.prepare(
            `UPDATE tracks SET
               title = ?, artist = ?, artist_id = ?, album = ?, album_id = ?, genre = ?,
               duration_ms = ?, release_date = ?, status = ?, license_label = ?,
               is_download_allowed = ?, updated_at = ?, published_at = ?
             WHERE id = ?`
          )
            .bind(
              title,
              artist,
              slugifyId(artist, 'artist'),
              album,
              slugifyId(`${artist}-${album}`, 'single'),
              genre,
              durationMs,
              releaseDate,
              status,
              licenseLabel,
              isDownloadAllowed,
              nowIso,
              publishedAt,
              trackId
            )
            .run();

          const updated = await env.MUSIC_DB.prepare('SELECT * FROM tracks WHERE id = ?').bind(trackId).first<TrackRow>();
          return jsonResponse(updated ? await serializeTrack(updated, request, env, true) : { ok: true }, 200, corsHeaders);
        }

        if (adminTrackMatch && request.method === 'DELETE') {
          const trackId = decodeURIComponent(adminTrackMatch[1]);
          const existing = await env.MUSIC_DB.prepare('SELECT * FROM tracks WHERE id = ?').bind(trackId).first<TrackRow>();
          if (!existing) return jsonResponse({ error: 'Track not found.' }, 404, corsHeaders);

          await env.MUSIC_DB.prepare('DELETE FROM tracks WHERE id = ?').bind(trackId).run();
          await env.MUSIC_BUCKET.delete(existing.audio_r2_key);
          if (existing.cover_r2_key) {
            await env.MUSIC_BUCKET.delete(existing.cover_r2_key);
          }
          return jsonResponse({ ok: true, id: trackId }, 200, corsHeaders);
        }
      }

      return jsonResponse({ error: 'Route not found.' }, 404, corsHeaders);
    } catch (err) {
      console.error('Worker request error:', err);
      return jsonResponse({ error: 'Internal server error.' }, 500, corsHeaders);
    }
  },
};
