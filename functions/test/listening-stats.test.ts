import assert from "node:assert/strict";
import test from "node:test";
import { onRequest as restoreHandler } from "../api/stats/restore";
import { onRequest as syncHandler } from "../api/stats/sync";
import type { FirestoreClient } from "../lib/paypal/firestore";
import type { PayPalWebhookEnv } from "../lib/paypal/types";
import {
  computeAggregatesFromEvents,
  listeningEventPath,
  listeningStatsPath,
  mergeListeningEvents,
  restoreListeningStatsForUser,
  sanitizeIncomingEvent,
  syncListeningStatsForUser,
  wrappedSnapshotPath,
} from "../lib/stats/engine";

function createInMemoryFirestore(): FirestoreClient & { store: Map<string, Record<string, unknown>> } {
  const store = new Map<string, Record<string, unknown>>();
  return {
    store,
    async getDocument(path: string) {
      const found = store.get(path);
      return found ? structuredClone(found) : null;
    },
    async setDocument(path: string, data: Record<string, unknown>) {
      store.set(path, structuredClone(data));
    },
    async createDocumentIfAbsent(path: string, data: Record<string, unknown>) {
      if (store.has(path)) return false;
      store.set(path, structuredClone(data));
      return true;
    },
    async deleteDocument(path: string) {
      store.delete(path);
    },
    async listDocuments(collectionPath: string) {
      const prefix = `${collectionPath}/`;
      const out: Array<{ id: string; data: Record<string, unknown> }> = [];
      for (const [k, v] of store.entries()) {
        if (k.startsWith(prefix)) {
          const rest = k.slice(prefix.length);
          if (!rest.includes("/")) {
            out.push({ id: rest, data: structuredClone(v) });
          }
        }
      }
      return out;
    },
  };
}

const BASE_EVENT = {
  sessionId: "sess_alpha_001",
  songId: 101,
  trackKey: "track:midnight_drive",
  title: "Midnight Drive",
  artist: "Nova Synth",
  album: "Neon Horizon",
  albumId: 12,
  genre: "Synthwave",
  artworkUri: "https://example.com/art.jpg",
  trackDurationMs: 240_000,
  listenedMs: 120_000,
  startedAtMs: 1_735_689_600_000, // 2025-01-01T00:00:00Z
  endedAtMs: 1_735_689_720_000,
  localYear: 2025,
  localMonth: 1,
  localDayKey: 20250101,
  hourOfDay: 22,
  countedPlay: true,
  completed: false,
  skipped: true,
  deviceId: "phone_a",
};

test("sanitizeIncomingEvent clamps bounds and rejects invalid IDs", () => {
  assert.equal(sanitizeIncomingEvent({ ...BASE_EVENT, sessionId: "../evil" }, 1_000), null);
  assert.equal(sanitizeIncomingEvent({ ...BASE_EVENT, startedAtMs: 0 }, 1_000), null);
  const clean = sanitizeIncomingEvent(
    { ...BASE_EVENT, listenedMs: 999_999_999, hourOfDay: 99, localMonth: 40 },
    2_000,
  );
  assert.ok(clean);
  assert.equal(clean.listenedMs, 86_400_000);
  assert.equal(clean.hourOfDay, 23);
  assert.equal(clean.localMonth, 12);
});

test("mergeListeningEvents prevents double-counting and preserves completion over skip", () => {
  const first = sanitizeIncomingEvent(BASE_EVENT, 1_000)!;
  const second = sanitizeIncomingEvent(
    {
      ...BASE_EVENT,
      listenedMs: 210_000,
      startedAtMs: BASE_EVENT.startedAtMs - 5_000,
      endedAtMs: BASE_EVENT.endedAtMs + 95_000,
      completed: true,
      skipped: false,
      deviceId: "phone_b",
    },
    2_000,
  )!;

  const merged = mergeListeningEvents(first, second, 3_000);
  assert.equal(merged.listenedMs, 210_000); // max, never sum (no double-count)
  assert.equal(merged.startedAtMs, BASE_EVENT.startedAtMs - 5_000);
  assert.equal(merged.endedAtMs, BASE_EVENT.endedAtMs + 95_000);
  assert.equal(merged.completed, true);
  assert.equal(merged.skipped, false);
  assert.equal(merged.countedPlay, true);
});

test("computeAggregatesFromEvents deduplicates sessions and produces period/entity rollups", () => {
  const ev1a = sanitizeIncomingEvent(BASE_EVENT, 1_000)!;
  const ev1b = sanitizeIncomingEvent({ ...BASE_EVENT, listenedMs: 180_000, completed: true }, 1_500)!; // duplicate sessionId
  const ev2 = sanitizeIncomingEvent(
    {
      ...BASE_EVENT,
      sessionId: "sess_alpha_002",
      songId: 102,
      trackKey: "track:solar_flare",
      title: "Solar Flare",
      artist: "Lumen",
      album: "Dawn",
      genre: "Electronic",
      listenedMs: 90_000,
      startedAtMs: BASE_EVENT.startedAtMs + 86_400_000,
      endedAtMs: BASE_EVENT.startedAtMs + 86_490_000,
      localYear: 2025,
      localMonth: 2,
      localDayKey: 20250201,
      hourOfDay: 9,
      completed: false,
      skipped: false,
    },
    2_000,
  )!;

  const { lifetime, periods } = computeAggregatesFromEvents("user_1", [ev1a, ev1b, ev2], 5_000);
  assert.equal(lifetime.totalSessions, 2);
  assert.equal(lifetime.totalListeningMs, 270_000); // 180k + 90k (NOT 390k)
  assert.equal(lifetime.totalPlays, 2);
  assert.equal(lifetime.completedPlays, 1);
  assert.equal(lifetime.uniqueTracks, 2);
  assert.equal(lifetime.uniqueArtists, 2);
  assert.equal(lifetime.activeDaysCount, 2);
  assert.equal(lifetime.topTracks[0].label, "Midnight Drive");
  assert.equal(lifetime.topArtists[0].label, "Nova Synth");
  assert.equal(lifetime.topAlbums[0].label, "Neon Horizon");
  assert.equal(lifetime.topGenres[0].label, "Synthwave");
  assert.equal(lifetime.hourlyMs["22"], 180_000);
  assert.equal(lifetime.hourlyMs["9"], 90_000);

  const periodKeys = new Set(periods.map((p) => p.periodKey));
  assert.ok(periodKeys.has("day_20250101"));
  assert.ok(periodKeys.has("day_20250201"));
  assert.ok(periodKeys.has("month_2025-01"));
  assert.ok(periodKeys.has("month_2025-02"));
  assert.ok(periodKeys.has("year_2025"));
});

test("syncListeningStatsForUser and restoreListeningStatsForUser persist snapshots and isolate accounts", async () => {
  const db = createInMemoryFirestore();
  const snapshot = {
    snapshotKey: "THIS_YEAR_2025",
    period: "THIS_YEAR",
    periodKey: "2025",
    startMs: 1_735_689_600_000,
    endMs: 1_767_225_599_999,
    totalListeningMs: 120_000,
    totalPlays: 1,
    statsJson: JSON.stringify({ totalListeningMs: 120_000, totalPlays: 1 }),
  };

  // Sync user A (twice with overlapping session -> must not double count)
  const res1 = await syncListeningStatsForUser({
    uid: "uid_alice",
    db,
    rawEvents: [BASE_EVENT],
    rawSnapshots: [snapshot],
    nowEpochMs: 10_000,
  });
  assert.equal(res1.ok, true);
  assert.equal(res1.lifetime.totalListeningMs, 120_000);
  assert.ok(db.store.has(listeningStatsPath("uid_alice")));
  assert.ok(db.store.has(wrappedSnapshotPath("uid_alice", "THIS_YEAR_2025")));

  const res2 = await syncListeningStatsForUser({
    uid: "uid_alice",
    db,
    rawEvents: [{ ...BASE_EVENT, listenedMs: 200_000, completed: true }],
    nowEpochMs: 20_000,
  });
  assert.equal(res2.lifetime.totalSessions, 1);
  assert.equal(res2.lifetime.totalListeningMs, 200_000);

  // Sync user B
  await syncListeningStatsForUser({
    uid: "uid_bob",
    db,
    rawEvents: [{ ...BASE_EVENT, sessionId: "sess_bob_001", title: "Bob Track", listenedMs: 50_000 }],
    nowEpochMs: 25_000,
  });

  // Inject spoofed event inside Alice's collection with Bob's UID -> restore must ignore it
  db.store.set(listeningEventPath("uid_alice", "sess_spoof"), {
    ...BASE_EVENT,
    sessionId: "sess_spoof",
    uid: "uid_bob",
    listenedMs: 777_000,
  });

  // Reinstall restore for Alice returns only Alice's data + snapshot
  const restoredAlice = await restoreListeningStatsForUser({ uid: "uid_alice", db, nowEpochMs: 30_000 });
  assert.equal(restoredAlice.events.length, 1);
  assert.equal(restoredAlice.events[0].sessionId, "sess_alpha_001");
  assert.equal(restoredAlice.lifetime.totalListeningMs, 200_000);
  assert.equal(restoredAlice.snapshots.length, 1);
  assert.equal(restoredAlice.snapshots[0].snapshotKey, "THIS_YEAR_2025");

  // Reinstall restore for Bob returns only Bob's data
  const restoredBob = await restoreListeningStatsForUser({ uid: "uid_bob", db, nowEpochMs: 30_000 });
  assert.equal(restoredBob.events.length, 1);
  assert.equal(restoredBob.events[0].title, "Bob Track");
  assert.equal(restoredBob.snapshots.length, 0);

  // Incremental restore with sinceMs filters out older events
  const restoredSince = await restoreListeningStatsForUser({
    uid: "uid_alice",
    db,
    sinceMs: 99_999,
    nowEpochMs: 100_000,
  });
  assert.equal(restoredSince.events.length, 0);
});

test("HTTP /api/stats/sync and /api/stats/restore reject unauthenticated requests and wrong methods", async () => {
  const env = { FIREBASE_WEB_API_KEY: "test-web-key" } as unknown as PayPalWebhookEnv;
  const makeCtx = (request: Request) => ({
    request,
    env,
    params: {},
    data: {},
    next: async () => new Response("not found", { status: 404 }),
    waitUntil: () => {},
  });

  const syncGet = await syncHandler(
    makeCtx(new Request("https://nova-website-1tg.pages.dev/api/stats/sync", { method: "GET" })),
  );
  assert.equal(syncGet.status, 405);

  const syncNoAuth = await syncHandler(
    makeCtx(
      new Request("https://nova-website-1tg.pages.dev/api/stats/sync", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ events: [BASE_EVENT] }),
      }),
    ),
  );
  assert.equal(syncNoAuth.status, 401);

  const restorePost = await restoreHandler(
    makeCtx(new Request("https://nova-website-1tg.pages.dev/api/stats/restore", { method: "POST" })),
  );
  assert.equal(restorePost.status, 405);

  const restoreNoAuth = await restoreHandler(
    makeCtx(new Request("https://nova-website-1tg.pages.dev/api/stats/restore", { method: "GET" })),
  );
  assert.equal(restoreNoAuth.status, 401);
});
