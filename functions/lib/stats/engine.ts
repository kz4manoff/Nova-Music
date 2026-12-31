import type { FirestoreClient } from "../paypal/firestore";
import { isValidFirestoreId, sanitizeDocId } from "../paypal/firestore";

export interface CloudListeningEvent {
  sessionId: string;
  songId: number;
  trackKey: string;
  title: string;
  artist: string;
  album: string;
  albumId: number;
  genre: string;
  artworkUri: string;
  trackDurationMs: number;
  listenedMs: number;
  startedAtMs: number;
  endedAtMs: number;
  localYear: number;
  localMonth: number;
  localDayKey: number;
  hourOfDay: number;
  countedPlay: boolean;
  completed: boolean;
  skipped: boolean;
  deviceId?: string;
  updatedAtMs?: number;
}

export interface StatBucket {
  key: string;
  label: string;
  subtitle?: string;
  artworkUri?: string;
  listenedMs: number;
  playCount: number;
  uniqueTracks?: number;
}

export interface PeriodAggregate {
  periodKey: string;
  periodType: "day" | "month" | "year";
  totalListeningMs: number;
  totalPlays: number;
  totalSessions: number;
  completedPlays: number;
  skippedCount: number;
  uniqueTracks: number;
  uniqueArtists: number;
  updatedAtEpochMs: number;
}

export interface CloudWrappedSnapshot {
  snapshotKey: string;
  period: string;
  periodKey: string;
  startMs: number;
  endMs: number;
  totalListeningMs: number;
  totalPlays: number;
  statsJson: string;
  updatedAtEpochMs: number;
}

export interface LifetimeListeningStats {
  uid: string;
  totalListeningMs: number;
  totalPlays: number;
  totalSessions: number;
  completedPlays: number;
  skippedCount: number;
  uniqueTracks: number;
  uniqueArtists: number;
  activeDaysCount: number;
  topTracks: StatBucket[];
  topArtists: StatBucket[];
  topAlbums: StatBucket[];
  topGenres: StatBucket[];
  hourlyMs: Record<string, number>;
  updatedAtEpochMs: number;
}

const INVALID_GENRE_TOKENS = new Set([
  "",
  "unknown",
  "<unknown>",
  "unknown genre",
  "none",
  "null",
  "n/a",
  "other",
  "misc",
]);

const INVALID_ARTIST_TOKENS = new Set(["", "unknown", "<unknown>", "unknown artist"]);
const INVALID_ALBUM_TOKENS = new Set(["", "unknown", "<unknown>", "unknown album"]);

export const MAX_EVENTS_PER_SYNC = 200;
export const MAX_TOP_ITEMS = 25;
export const MAX_SNAPSHOT_JSON_LEN = 32_000;

export function listeningEventPath(uid: string, sessionId: string): string {
  return `users/${uid}/private/listeningEvents/items/${sanitizeDocId(sessionId)}`;
}

export function listeningEventsCollectionPath(uid: string): string {
  return `users/${uid}/private/listeningEvents/items`;
}

export function listeningStatsPath(uid: string): string {
  return `users/${uid}/private/listeningStats`;
}

export function listeningPeriodPath(uid: string, periodKey: string): string {
  return `users/${uid}/private/listeningPeriods/items/${sanitizeDocId(periodKey)}`;
}

export function listeningPeriodsCollectionPath(uid: string): string {
  return `users/${uid}/private/listeningPeriods/items`;
}

export function wrappedSnapshotPath(uid: string, snapshotKey: string): string {
  return `users/${uid}/private/wrappedSnapshots/items/${sanitizeDocId(snapshotKey)}`;
}

export function wrappedSnapshotsCollectionPath(uid: string): string {
  return `users/${uid}/private/wrappedSnapshots/items`;
}

function clampString(val: unknown, maxLen: number, fallback = ""): string {
  if (typeof val !== "string") return fallback;
  return val.trim().slice(0, maxLen);
}

function safeNonNegInt(val: unknown, maxVal = Number.MAX_SAFE_INTEGER): number {
  const n = typeof val === "number" ? val : Number(val);
  if (!Number.isFinite(n) || n < 0) return 0;
  return Math.min(Math.trunc(n), maxVal);
}

export function sanitizeIncomingEvent(raw: unknown, nowMs: number): CloudListeningEvent | null {
  if (!raw || typeof raw !== "object") return null;
  const obj = raw as Record<string, unknown>;
  const rawSessionId = clampString(obj.sessionId, 128);
  if (!rawSessionId || !isValidFirestoreId(rawSessionId)) return null;

  const listenedMs = safeNonNegInt(obj.listenedMs, 86_400_000); // max 24h per single session
  const startedAtMs = safeNonNegInt(obj.startedAtMs);
  if (startedAtMs <= 0) return null;
  const endedAtMs = Math.max(startedAtMs, safeNonNegInt(obj.endedAtMs, startedAtMs + 86_400_000));
  const localYear = safeNonNegInt(obj.localYear, 2100);
  const localMonth = Math.min(Math.max(safeNonNegInt(obj.localMonth, 12), 1), 12);
  const localDayKey = safeNonNegInt(obj.localDayKey, 21001231);
  const hourOfDay = Math.min(safeNonNegInt(obj.hourOfDay, 23), 23);

  const title = clampString(obj.title, 200, "Unknown Track") || "Unknown Track";
  const artist = clampString(obj.artist, 200, "Unknown Artist") || "Unknown Artist";
  const album = clampString(obj.album, 200);
  const genre = clampString(obj.genre, 80);
  const trackKey =
    clampString(obj.trackKey, 240) ||
    `meta:${title.toLowerCase()}|${artist.toLowerCase()}`;

  const completed = obj.completed === true;
  const skipped = completed ? false : obj.skipped === true;

  return {
    sessionId: rawSessionId,
    songId: safeNonNegInt(obj.songId),
    trackKey,
    title,
    artist,
    album,
    albumId: safeNonNegInt(obj.albumId),
    genre,
    artworkUri: clampString(obj.artworkUri, 500),
    trackDurationMs: safeNonNegInt(obj.trackDurationMs, 86_400_000),
    listenedMs,
    startedAtMs,
    endedAtMs,
    localYear: localYear >= 2000 ? localYear : new Date(startedAtMs).getUTCFullYear(),
    localMonth,
    localDayKey: localDayKey >= 20000101 ? localDayKey : formatDayKey(startedAtMs),
    hourOfDay,
    countedPlay: obj.countedPlay === true,
    completed,
    skipped,
    deviceId: clampString(obj.deviceId, 80),
    updatedAtMs: Math.max(safeNonNegInt(obj.updatedAtMs), nowMs),
  };
}

export function sanitizeIncomingSnapshot(raw: unknown, nowMs: number): CloudWrappedSnapshot | null {
  if (!raw || typeof raw !== "object") return null;
  const obj = raw as Record<string, unknown>;
  const snapshotKey = clampString(obj.snapshotKey, 128);
  if (!snapshotKey || !isValidFirestoreId(snapshotKey)) return null;
  const period = clampString(obj.period, 40);
  const periodKey = clampString(obj.periodKey, 40);
  const statsJson = clampString(obj.statsJson, MAX_SNAPSHOT_JSON_LEN);
  if (!period || !periodKey || !statsJson) return null;

  return {
    snapshotKey,
    period,
    periodKey,
    startMs: safeNonNegInt(obj.startMs),
    endMs: safeNonNegInt(obj.endMs),
    totalListeningMs: safeNonNegInt(obj.totalListeningMs),
    totalPlays: safeNonNegInt(obj.totalPlays),
    statsJson,
    updatedAtEpochMs: Math.max(safeNonNegInt(obj.updatedAtEpochMs), nowMs),
  };
}

function formatDayKey(epochMs: number): number {
  const d = new Date(epochMs);
  return d.getUTCFullYear() * 10_000 + (d.getUTCMonth() + 1) * 100 + d.getUTCDate();
}

export function mergeListeningEvents(
  existing: CloudListeningEvent | null,
  incoming: CloudListeningEvent,
  nowMs: number,
): CloudListeningEvent {
  if (!existing) {
    return { ...incoming, updatedAtMs: nowMs };
  }
  const completed = existing.completed || incoming.completed;
  return {
    ...incoming,
    sessionId: existing.sessionId,
    listenedMs: Math.max(existing.listenedMs, incoming.listenedMs),
    startedAtMs: Math.min(existing.startedAtMs, incoming.startedAtMs),
    endedAtMs: Math.max(existing.endedAtMs, incoming.endedAtMs),
    countedPlay: existing.countedPlay || incoming.countedPlay,
    completed,
    skipped: completed ? false : existing.skipped || incoming.skipped,
    artworkUri: incoming.artworkUri || existing.artworkUri,
    genre: incoming.genre || existing.genre,
    album: incoming.album || existing.album,
    trackDurationMs: Math.max(existing.trackDurationMs, incoming.trackDurationMs),
    updatedAtMs: nowMs,
  };
}

export function computeAggregatesFromEvents(
  uid: string,
  events: CloudListeningEvent[],
  nowMs: number,
): {
  lifetime: LifetimeListeningStats;
  periods: PeriodAggregate[];
} {
  // Strictly deduplicate by sessionId first so double-counting is mathematically impossible.
  const deduped = new Map<string, CloudListeningEvent>();
  for (const ev of events) {
    const prev = deduped.get(ev.sessionId) ?? null;
    deduped.set(ev.sessionId, mergeListeningEvents(prev, ev, nowMs));
  }

  let totalListeningMs = 0;
  let totalPlays = 0;
  let completedPlays = 0;
  let skippedCount = 0;
  const uniqueTracks = new Set<string>();
  const uniqueArtists = new Set<string>();
  const activeDays = new Set<number>();

  const trackMap = new Map<string, StatBucket>();
  const artistMap = new Map<string, StatBucket & { tracks: Set<string> }>();
  const albumMap = new Map<string, StatBucket>();
  const genreMap = new Map<string, StatBucket>();
  const hourlyMs: Record<string, number> = {};

  const periodMaps = new Map<
    string,
    {
      periodType: "day" | "month" | "year";
      totalListeningMs: number;
      totalPlays: number;
      totalSessions: number;
      completedPlays: number;
      skippedCount: number;
      tracks: Set<string>;
      artists: Set<string>;
    }
  >();

  const touchPeriod = (periodKey: string, periodType: "day" | "month" | "year", ev: CloudListeningEvent) => {
    let p = periodMaps.get(periodKey);
    if (!p) {
      p = {
        periodType,
        totalListeningMs: 0,
        totalPlays: 0,
        totalSessions: 0,
        completedPlays: 0,
        skippedCount: 0,
        tracks: new Set(),
        artists: new Set(),
      };
      periodMaps.set(periodKey, p);
    }
    p.totalListeningMs += ev.listenedMs;
    p.totalSessions += 1;
    if (ev.countedPlay) p.totalPlays += 1;
    if (ev.completed) p.completedPlays += 1;
    if (ev.skipped) p.skippedCount += 1;
    p.tracks.add(ev.trackKey);
    const artistLower = ev.artist.trim().toLowerCase();
    if (!INVALID_ARTIST_TOKENS.has(artistLower)) p.artists.add(artistLower);
  };

  for (const ev of deduped.values()) {
    totalListeningMs += ev.listenedMs;
    if (ev.countedPlay) totalPlays += 1;
    if (ev.completed) completedPlays += 1;
    if (ev.skipped) skippedCount += 1;
    uniqueTracks.add(ev.trackKey);
    activeDays.add(ev.localDayKey);

    const hKey = String(ev.hourOfDay);
    hourlyMs[hKey] = (hourlyMs[hKey] ?? 0) + ev.listenedMs;

    // Tracks
    const tBucket = trackMap.get(ev.trackKey) ?? {
      key: ev.trackKey,
      label: ev.title,
      subtitle: ev.artist,
      artworkUri: ev.artworkUri,
      listenedMs: 0,
      playCount: 0,
    };
    tBucket.listenedMs += ev.listenedMs;
    if (ev.countedPlay) tBucket.playCount += 1;
    if (!tBucket.artworkUri && ev.artworkUri) tBucket.artworkUri = ev.artworkUri;
    trackMap.set(ev.trackKey, tBucket);

    // Artists
    const artistNorm = ev.artist.trim().toLowerCase();
    if (!INVALID_ARTIST_TOKENS.has(artistNorm)) {
      uniqueArtists.add(artistNorm);
      const aBucket = artistMap.get(artistNorm) ?? {
        key: artistNorm,
        label: ev.artist,
        artworkUri: ev.artworkUri,
        listenedMs: 0,
        playCount: 0,
        tracks: new Set<string>(),
      };
      aBucket.listenedMs += ev.listenedMs;
      if (ev.countedPlay) aBucket.playCount += 1;
      aBucket.tracks.add(ev.trackKey);
      if (!aBucket.artworkUri && ev.artworkUri) aBucket.artworkUri = ev.artworkUri;
      artistMap.set(artistNorm, aBucket);
    }

    // Albums
    const albumNorm = ev.album.trim().toLowerCase();
    if (!INVALID_ALBUM_TOKENS.has(albumNorm)) {
      const albKey = `${albumNorm}|${artistNorm}`;
      const albBucket = albumMap.get(albKey) ?? {
        key: albKey,
        label: ev.album,
        subtitle: ev.artist,
        artworkUri: ev.artworkUri,
        listenedMs: 0,
        playCount: 0,
      };
      albBucket.listenedMs += ev.listenedMs;
      if (ev.countedPlay) albBucket.playCount += 1;
      if (!albBucket.artworkUri && ev.artworkUri) albBucket.artworkUri = ev.artworkUri;
      albumMap.set(albKey, albBucket);
    }

    // Genres
    const genreNorm = ev.genre.trim().toLowerCase();
    if (!INVALID_GENRE_TOKENS.has(genreNorm)) {
      const gBucket = genreMap.get(genreNorm) ?? {
        key: genreNorm,
        label: ev.genre.trim(),
        listenedMs: 0,
        playCount: 0,
      };
      gBucket.listenedMs += ev.listenedMs;
      if (ev.countedPlay) gBucket.playCount += 1;
      genreMap.set(genreNorm, gBucket);
    }

    // Daily, monthly, yearly rollups
    const monthStr = String(ev.localMonth).padStart(2, "0");
    touchPeriod(`day_${ev.localDayKey}`, "day", ev);
    touchPeriod(`month_${ev.localYear}-${monthStr}`, "month", ev);
    touchPeriod(`year_${ev.localYear}`, "year", ev);
  }

  const sortTop = (list: StatBucket[]): StatBucket[] =>
    list
      .sort((a, b) => b.listenedMs - a.listenedMs || b.playCount - a.playCount)
      .slice(0, MAX_TOP_ITEMS);

  const lifetime: LifetimeListeningStats = {
    uid,
    totalListeningMs,
    totalPlays,
    totalSessions: deduped.size,
    completedPlays,
    skippedCount,
    uniqueTracks: uniqueTracks.size,
    uniqueArtists: uniqueArtists.size,
    activeDaysCount: activeDays.size,
    topTracks: sortTop(Array.from(trackMap.values())),
    topArtists: sortTop(
      Array.from(artistMap.values()).map(({ tracks, ...rest }) => ({
        ...rest,
        uniqueTracks: tracks.size,
      })),
    ),
    topAlbums: sortTop(Array.from(albumMap.values())),
    topGenres: sortTop(Array.from(genreMap.values())),
    hourlyMs,
    updatedAtEpochMs: nowMs,
  };

  const periods: PeriodAggregate[] = Array.from(periodMaps.entries()).map(([periodKey, p]) => ({
    periodKey,
    periodType: p.periodType,
    totalListeningMs: p.totalListeningMs,
    totalPlays: p.totalPlays,
    totalSessions: p.totalSessions,
    completedPlays: p.completedPlays,
    skippedCount: p.skippedCount,
    uniqueTracks: p.tracks.size,
    uniqueArtists: p.artists.size,
    updatedAtEpochMs: nowMs,
  }));

  return { lifetime, periods };
}

function docToEvent(data: Record<string, unknown> | null, nowMs: number): CloudListeningEvent | null {
  const clean = sanitizeIncomingEvent(data, nowMs);
  if (!clean || !data) return clean;
  const storedUpdated = typeof data.updatedAtMs === "number" && Number.isFinite(data.updatedAtMs) && data.updatedAtMs > 0
    ? Math.trunc(data.updatedAtMs)
    : clean.endedAtMs;
  return { ...clean, updatedAtMs: storedUpdated };
}

function docToSnapshot(data: Record<string, unknown> | null, nowMs: number): CloudWrappedSnapshot | null {
  return sanitizeIncomingSnapshot(data, nowMs);
}

export async function syncListeningStatsForUser(params: {
  uid: string;
  db: FirestoreClient;
  rawEvents: unknown[];
  rawSnapshots?: unknown[];
  nowEpochMs?: number;
}): Promise<{
  ok: true;
  syncedEventIds: string[];
  skippedInvalidCount: number;
  syncedSnapshotKeys: string[];
  lifetime: LifetimeListeningStats;
  periodCount: number;
}> {
  const { uid, db } = params;
  const nowMs = params.nowEpochMs ?? Date.now();
  const cappedEvents = params.rawEvents.slice(0, MAX_EVENTS_PER_SYNC);
  const syncedEventIds: string[] = [];
  let skippedInvalidCount = 0;

  // 1. Merge incoming events strictly under `users/{uid}/private/listeningEvents/items/{sessionId}`
  for (const raw of cappedEvents) {
    const clean = sanitizeIncomingEvent(raw, nowMs);
    if (!clean) {
      skippedInvalidCount += 1;
      continue;
    }
    const path = listeningEventPath(uid, clean.sessionId);
    const existingRaw = await db.getDocument(path);
    const existing = docToEvent(existingRaw, nowMs);
    const merged = mergeListeningEvents(existing, clean, nowMs);
    await db.setDocument(path, {
      uid,
      ...merged,
    });
    syncedEventIds.push(merged.sessionId);
  }

  // 2. Save historical Wrapped snapshots (idempotent upsert, never destroys older snapshots)
  const syncedSnapshotKeys: string[] = [];
  for (const rawSnap of params.rawSnapshots ?? []) {
    const cleanSnap = sanitizeIncomingSnapshot(rawSnap, nowMs);
    if (!cleanSnap) continue;
    await db.setDocument(wrappedSnapshotPath(uid, cleanSnap.snapshotKey), {
      uid,
      ...cleanSnap,
    });
    syncedSnapshotKeys.push(cleanSnap.snapshotKey);
  }

  // 3. Read all events for this UID and recompute authoritative deduplicated aggregates
  const allDocs = db.listDocuments
    ? await db.listDocuments(listeningEventsCollectionPath(uid), 500)
    : [];
  const allEvents: CloudListeningEvent[] = [];
  for (const row of allDocs) {
    const ev = docToEvent(row.data, nowMs);
    if (ev) allEvents.push(ev);
  }

  const { lifetime, periods } = computeAggregatesFromEvents(uid, allEvents, nowMs);

  await db.setDocument(listeningStatsPath(uid), {
    ...lifetime,
    topTracksJson: JSON.stringify(lifetime.topTracks),
    topArtistsJson: JSON.stringify(lifetime.topArtists),
    topAlbumsJson: JSON.stringify(lifetime.topAlbums),
    topGenresJson: JSON.stringify(lifetime.topGenres),
    hourlyMsJson: JSON.stringify(lifetime.hourlyMs),
  });

  for (const period of periods) {
    await db.setDocument(listeningPeriodPath(uid, period.periodKey), {
      uid,
      ...period,
    });
  }

  return {
    ok: true,
    syncedEventIds,
    skippedInvalidCount,
    syncedSnapshotKeys,
    lifetime,
    periodCount: periods.length,
  };
}

export async function restoreListeningStatsForUser(params: {
  uid: string;
  db: FirestoreClient;
  sinceMs?: number;
  nowEpochMs?: number;
}): Promise<{
  ok: true;
  uid: string;
  events: CloudListeningEvent[];
  lifetime: LifetimeListeningStats;
  periods: PeriodAggregate[];
  snapshots: CloudWrappedSnapshot[];
  restoredAtEpochMs: number;
}> {
  const { uid, db } = params;
  const nowMs = params.nowEpochMs ?? Date.now();
  const sinceMs = Math.max(0, params.sinceMs ?? 0);

  const eventDocs = db.listDocuments
    ? await db.listDocuments(listeningEventsCollectionPath(uid), 500)
    : [];
  const allEvents: CloudListeningEvent[] = [];
  for (const row of eventDocs) {
    if (row.data.uid !== undefined && row.data.uid !== uid) continue;
    const ev = docToEvent(row.data, nowMs);
    if (ev) allEvents.push(ev);
  }

  const { lifetime, periods } = computeAggregatesFromEvents(uid, allEvents, nowMs);
  const filteredEvents = sinceMs > 0
    ? allEvents.filter((ev) => (ev.updatedAtMs ?? ev.endedAtMs) >= sinceMs)
    : allEvents;

  const snapDocs = db.listDocuments
    ? await db.listDocuments(wrappedSnapshotsCollectionPath(uid), 100)
    : [];
  const snapshots: CloudWrappedSnapshot[] = [];
  for (const row of snapDocs) {
    if (row.data.uid !== undefined && row.data.uid !== uid) continue;
    const snap = docToSnapshot(row.data, nowMs);
    if (snap) snapshots.push(snap);
  }
  snapshots.sort((a, b) => b.updatedAtEpochMs - a.updatedAtEpochMs);

  return {
    ok: true,
    uid,
    events: filteredEvents,
    lifetime,
    periods,
    snapshots,
    restoredAtEpochMs: nowMs,
  };
}
