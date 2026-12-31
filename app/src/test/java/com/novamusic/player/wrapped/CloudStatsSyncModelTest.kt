package com.novamusic.player.wrapped

import com.novamusic.player.auth.ListeningMinutesCalculator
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

    @Test
    fun listeningMinutes_convertsWholeMinutesWithoutRoundingUp() {
        assertEquals(0L, ListeningMinutesCalculator.msToWholeMinutes(-5_000L))
        assertEquals(0L, ListeningMinutesCalculator.msToWholeMinutes(0L))
        assertEquals(0L, ListeningMinutesCalculator.msToWholeMinutes(59_999L))
        assertEquals(1L, ListeningMinutesCalculator.msToWholeMinutes(60_000L))
        assertEquals(2L, ListeningMinutesCalculator.msToWholeMinutes(179_999L))
        assertEquals(ListeningMinutesCalculator.MAX_TOTAL_LISTENING_MINUTES, ListeningMinutesCalculator.msToWholeMinutes(Long.MAX_VALUE))
    }

    @Test
    fun listeningMinutes_mergeMonotonicPreventsResetAfterLogoutOrReinstall() {
        // Reinstall/new device has 0 local minutes while cloud preserves 145
        assertEquals(145L, ListeningMinutesCalculator.mergeMonotonicMinutes(cloudMinutes = 145L, localMinutes = 0L))
        // Offline playback adds more minutes beyond cloud snapshot
        assertEquals(160L, ListeningMinutesCalculator.mergeMonotonicMinutes(cloudMinutes = 145L, localMinutes = 160L))
        // Stale or negative values never decrease stored count
        assertEquals(145L, ListeningMinutesCalculator.mergeMonotonicMinutes(cloudMinutes = 145L, localMinutes = -10L))
    }

    @Test
    fun listeningMinutes_deduplicatedRollupDoesNotDoubleCountSessions() {
        val events = listOf(
            event(sessionId = "s_dup", listenedMs = 120_000L),
            event(sessionId = "s_dup", listenedMs = 150_000L),
            event(sessionId = "s_other", listenedMs = 90_000L)
        )
        val (lifetime, _) = CloudStatsModels.computeRollups(events)
        assertEquals(240_000L, lifetime.totalListeningMs)
        assertEquals(4L, ListeningMinutesCalculator.msToWholeMinutes(lifetime.totalListeningMs))
    }

    @Test
    fun listeningMinutes_formatsAndMapsErrorsCleanly() {
        assertEquals("0 min", ListeningMinutesCalculator.formatTotalMinutes(0L))
        assertEquals("1,240 min", ListeningMinutesCalculator.formatTotalMinutes(1_240L))
        assertTrue(
            ListeningMinutesCalculator.mapFirestoreErrorMessage("PERMISSION_DENIED", null)
                .contains("permission", ignoreCase = true)
        )
        assertTrue(
            ListeningMinutesCalculator.mapFirestoreErrorMessage("UNAVAILABLE", "offline")
                .contains("offline", ignoreCase = true)
        )
        assertTrue(
            ListeningMinutesCalculator.mapFirestoreErrorMessage("INTERNAL", "boom")
                .contains("retry", ignoreCase = true)
        )
    }
}
