package com.novamusic.player.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class NextCommandRouterTest {

    @Test
    fun routesAllSourcesToSmartCrossfadeWhenEligible() {
        val router = NextCommandRouter(duplicateDebounceMs = 320L)
        val sources = listOf(
            NextCommandSource.IN_APP,
            NextCommandSource.BLUETOOTH_MEDIA_BUTTON,
            NextCommandSource.NOTIFICATION_OR_SESSION,
            NextCommandSource.WIDGET
        )
        var t = 1_000L
        sources.forEach { source ->
            assertEquals(
                NextCommandDecision.CROSSFADE,
                router.route(source = source, nowElapsedMs = t, crossfadeEligible = true)
            )
            t += 500L
        }
    }

    @Test
    fun suppressesRapidDuplicateBluetoothBounceAcrossSources() {
        val router = NextCommandRouter(duplicateDebounceMs = 320L)
        assertEquals(
            NextCommandDecision.CROSSFADE,
            router.route(NextCommandSource.BLUETOOTH_MEDIA_BUTTON, nowElapsedMs = 2_000L, crossfadeEligible = true)
        )
        // Media3 / AVRCP double-emission arriving 80ms later must be ignored cleanly.
        assertEquals(
            NextCommandDecision.IGNORE_DUPLICATE,
            router.route(NextCommandSource.NOTIFICATION_OR_SESSION, nowElapsedMs = 2_080L, crossfadeEligible = true)
        )
        // Intentional next tap after debounce window is accepted.
        assertEquals(
            NextCommandDecision.CROSSFADE,
            router.route(NextCommandSource.BLUETOOTH_MEDIA_BUTTON, nowElapsedMs = 2_400L, crossfadeEligible = true)
        )
    }

    @Test
    fun fallsBackToInstantSkipWhenCrossfadeDisabledOrUnavailable() {
        val router = NextCommandRouter(duplicateDebounceMs = 320L)
        assertEquals(
            NextCommandDecision.INSTANT_SKIP,
            router.route(NextCommandSource.BLUETOOTH_MEDIA_BUTTON, nowElapsedMs = 5_000L, crossfadeEligible = false)
        )
        assertEquals(
            NextCommandDecision.INSTANT_SKIP,
            router.route(NextCommandSource.IN_APP, nowElapsedMs = 5_600L, crossfadeEligible = false)
        )
    }

    @Test
    fun resetClearsDebounceStateImmediately() {
        val router = NextCommandRouter(duplicateDebounceMs = 320L)
        assertEquals(
            NextCommandDecision.CROSSFADE,
            router.route(NextCommandSource.BLUETOOTH_MEDIA_BUTTON, nowElapsedMs = 10_000L, crossfadeEligible = true)
        )
        router.reset()
        assertEquals(
            NextCommandDecision.CROSSFADE,
            router.route(NextCommandSource.IN_APP, nowElapsedMs = 10_050L, crossfadeEligible = true)
        )
    }
}
