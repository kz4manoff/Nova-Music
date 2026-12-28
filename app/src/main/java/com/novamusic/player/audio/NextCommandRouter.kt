package com.novamusic.player.audio

/**
 * Origin of a track-advance ("Next") request routed into MusicService's centralized transition controller.
 */
enum class NextCommandSource {
    IN_APP,
    BLUETOOTH_MEDIA_BUTTON,
    NOTIFICATION_OR_SESSION,
    WIDGET
}

/**
 * Decision produced by [NextCommandRouter] for every incoming Next command.
 */
enum class NextCommandDecision {
    /** Duplicate bounce from Bluetooth AVRCP / MediaSession within the debounce window — ignore safely. */
    IGNORE_DUPLICATE,
    /** Route into Smart Crossfade (which preloads, blends smoothly, or promotes an active incoming deck). */
    CROSSFADE,
    /** Smart Crossfade disabled or unavailable — perform immediate normal skip fallback. */
    INSTANT_SKIP
}

/**
 * Pure, JVM-testable coordinator ensuring every Next command (in-app button, Bluetooth earbuds/EarPods
 * AVRCP button, lock-screen/notification controls, and widgets) passes through one unified policy with
 * duplicate-bounce suppression.
 */
class NextCommandRouter(
    private val duplicateDebounceMs: Long = DEFAULT_DUPLICATE_DEBOUNCE_MS
) {
    private var lastAcceptedElapsedMs: Long = -duplicateDebounceMs - 1L
    private var lastAcceptedSource: NextCommandSource? = null

    @Synchronized
    fun route(
        source: NextCommandSource,
        nowElapsedMs: Long,
        crossfadeEligible: Boolean
    ): NextCommandDecision {
        val elapsedSinceLast = nowElapsedMs - lastAcceptedElapsedMs
        val isRapidRepeat = lastAcceptedSource != null && elapsedSinceLast in 0 until duplicateDebounceMs
        if (isRapidRepeat) {
            return NextCommandDecision.IGNORE_DUPLICATE
        }
        lastAcceptedElapsedMs = nowElapsedMs
        lastAcceptedSource = source
        return if (crossfadeEligible) {
            NextCommandDecision.CROSSFADE
        } else {
            NextCommandDecision.INSTANT_SKIP
        }
    }

    @Synchronized
    fun reset() {
        lastAcceptedElapsedMs = -duplicateDebounceMs - 1L
        lastAcceptedSource = null
    }

    companion object {
        const val DEFAULT_DUPLICATE_DEBOUNCE_MS = 320L
    }
}
