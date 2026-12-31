package com.novamusic.player.wrapped

import com.novamusic.player.database.entities.ListeningEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudStatsSyncModelTest {

    private fun event(
        sessionId: String = "s1",
        ownerUid: String = "uid_a",
        listenedMs: Long = 100_000L,
        completed: Boolean = false,
        skipped: Boolean = true,
        localYear: Int = 2025,
        localMonth: Int = 3,
        localDayKey: Int = 20250315
    ) = ListeningEventEntity(
        id = 1L,
        sessionId = sessionId,
        songId = 42L,
        trackKey = "track:echo",
        title = "Echo",
        artist = "Pulse",
        album = "Waves",
        albumId = 9L,
        genre = "Ambient",
        artworkUri = "",
        trackDurationMs = 240_000L,
        listenedMs = listenedMs,
        startedAtMs = 1_742_000_000_000L,
        endedAtMs = 1_742_000_100_000L,
        localYear = localYear,
        localMonth = localMonth,
        localDayKey = localDayKey,
        hourOfDay = 20,
        countedPlay = true,
        completed = completed,
        skipped = skipped,
        ownerUid = ownerUid,
        syncedToCloud = false,
        deviceId = "dev_1",
        updatedAtMs = 1_000L
    )

    @Test
    fun mergeEvents_preventsDoubleCountAndIsolatesOwnerUid() {
        val existing = event(ownerUid = "uid_a", listenedMs = 120_000L, completed = false, skipped = true)
        val incoming = event(ownerUid = "uid_b", listenedMs = 180_000L, completed = true, skipped = false)

        val merged = CloudStatsModels.mergeEvents(existing, incoming)
        assertEquals(180_000L, merged.listenedMs) // max, never summed
        assertEquals("uid_a", merged.ownerUid) // existing owner preserved
        assertTrue(merged.completed)
        assertFalse(merged.skipped)
    }

    @Test
    fun computeRollups_deduplicatesBySessionAndBuildsPeriodRollups() {
        val events = listOf(
            event(sessionId = "s1", listenedMs = 90_000L),
            event(sessionId = "s1", listenedMs = 150_000L, completed = true, skipped = false),
            event(sessionId = "s2", listenedMs = 60_000L, localDayKey = 20250316)
        )

        val (lifetime, periods) = CloudStatsModels.computeRollups(events)
        assertEquals(2, lifetime.totalSessions)
        assertEquals(210_000L, lifetime.totalListeningMs)
        assertEquals(1, lifetime.completedPlays)
        assertEquals(2, lifetime.activeDaysCount)

        val keys = periods.map { it.periodKey }.toSet()
        assertTrue(keys.contains("day_20250315"))
        assertTrue(keys.contains("day_20250316"))
        assertTrue(keys.contains("month_2025-03"))
        assertTrue(keys.contains("year_2025"))
    }

    @Test
    fun snapshotKeys_areSanitizedAndStable() {
        val key = CloudStatsModels.buildSnapshotKey(WrappedPeriod.THIS_YEAR, "2025")
        assertEquals("THIS_YEAR_2025", key)
    }
}
