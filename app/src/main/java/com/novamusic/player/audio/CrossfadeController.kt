package com.novamusic.player.audio

/**
 * Explicit lifecycle states for the centralized dual-deck Smart Crossfade state machine.
 */
enum class CrossfadeState {
    /** No standby deck prepared or transition running. */
    IDLE,

    /** Standby deck is preparing/buffering the upcoming track. */
    PREPARING,

    /** Standby deck is buffered (`STATE_READY`) at position 0 and awaiting overlap trigger. */
    READY,

    /** Both decks are actively playing with real-time equal-power volume interpolation. */
    CROSSFADING,

    /** Transition is temporarily paused (user pause or incoming buffer stall). */
    PAUSED,

    /** Incoming deck is being atomically promoted to primary ownership. */
    COMPLETING,

    /** Standby preparation or playback failed for the current pair; prevents retry loops. */
    FAILED
}

/**
 * Immutable snapshot describing a single active or prepared crossfade transition pair.
 */
data class CrossfadeSession(
    val generation: Long,
    val outgoingMediaId: String,
    val incomingMediaId: String,
    val incomingQueueIndex: Int,
    val isRemoteIncoming: Boolean,
    val isManualTrigger: Boolean = false,
    val effectiveDurationMs: Long = 0L,
    val incomingDurationMs: Long = 0L,
    val incomingStarted: Boolean = false,
    val pauseReason: PauseReason = PauseReason.NONE,
    val startRealtimeMs: Long = 0L,
    val pauseStartedRealtimeMs: Long = 0L,
    val pausedAccumulatedMs: Long = 0L,
    val bufferStallStartedRealtimeMs: Long = 0L,
    val lastElapsedMs: Long = 0L,
    val lastProgress: Float = 0f
) {
    enum class PauseReason {
        NONE,
        USER_PAUSED,
        BUFFERING_STALL
    }

    val transitionKey: String
        get() = "$outgoingMediaId->$incomingMediaId@$incomingQueueIndex"
}

/**
 * Output produced by a single monotonic-clock [CrossfadeController.tick] evaluation.
 */
data class CrossfadeTickResult(
    val progress: Float,
    val gains: CrossfadeGains,
    val shouldComplete: Boolean,
    val isWaitingForBuffer: Boolean,
    val bufferStallElapsedMs: Long = 0L,
    val state: CrossfadeState
)

/**
 * Action returned by [CrossfadeController.onQueueChanged] when the playback queue mutates
 * while a crossfade is prepared or active.
 */
sealed class CrossfadeQueueAction {
    data object None : CrossfadeQueueAction()
    data class UpdateIncomingIndex(val newIndex: Int) : CrossfadeQueueAction()
    data object CancelStandby : CrossfadeQueueAction()
    data object IncomingRemovedDuringActiveFade : CrossfadeQueueAction()
}

/**
 * Pure, JVM-testable centralized state machine owning NOVA MUSIC's Smart Crossfade lifecycle.
 *
 * Guarantees:
 * - Only one transition generation can be active at a time (rapid skips never collide).
 * - Incoming track starts from position 0 **exactly once** via [consumeIncomingStart].
 * - Real-time monotonic clock (`elapsedRealtimeMs`) prevents slowdown/drift during backgrounding
 *   or screen-off CPU throttling.
 * - Buffering stalls during crossfade hold transition progress instead of cutting outgoing audio early.
 * - Failed preparations are memoized per `(outgoing, incoming, index)` pair to prevent tight
 *   ExoPlayer create/destroy retry storms.
 * - Queue mutations either remap the incoming index safely or signal clean cancellation.
 */
class CrossfadeController {

    var state: CrossfadeState = CrossfadeState.IDLE
        private set

    var session: CrossfadeSession? = null
        private set

    private var generationCounter: Long = 0L
    private var failedTransitionKey: String? = null

    val currentGeneration: Long
        get() = generationCounter

    val isActiveOverlap: Boolean
        get() = state == CrossfadeState.CROSSFADING ||
            state == CrossfadeState.PAUSED ||
            state == CrossfadeState.COMPLETING

    val isBusyPreparingOrReady: Boolean
        get() = state == CrossfadeState.PREPARING || state == CrossfadeState.READY

    val hasLiveTransitionOrStandby: Boolean
        get() = state != CrossfadeState.IDLE && state != CrossfadeState.FAILED

    fun isPreparedFor(incomingMediaId: String, incomingQueueIndex: Int): Boolean {
        val s = session ?: return false
        return (state == CrossfadeState.PREPARING || state == CrossfadeState.READY) &&
            s.incomingMediaId == incomingMediaId &&
            s.incomingQueueIndex == incomingQueueIndex
    }

    fun isFailedFor(outgoingMediaId: String, incomingMediaId: String, incomingQueueIndex: Int): Boolean {
        return failedTransitionKey == "$outgoingMediaId->$incomingMediaId@$incomingQueueIndex"
    }

    /**
     * Clears any memoized failure key if the caller moved to a different track pair or toggled settings.
     */
    fun clearFailureIfDifferent(outgoingMediaId: String, incomingMediaId: String, incomingQueueIndex: Int) {
        val key = "$outgoingMediaId->$incomingMediaId@$incomingQueueIndex"
        if (failedTransitionKey != null && failedTransitionKey != key) {
            failedTransitionKey = null
            if (state == CrossfadeState.FAILED) {
                state = CrossfadeState.IDLE
                session = null
            }
        }
    }

    fun clearFailure() {
        failedTransitionKey = null
        if (state == CrossfadeState.FAILED) {
            state = CrossfadeState.IDLE
            session = null
        }
    }

    /**
     * Requests preparation of a standby deck for the upcoming track.
     *
     * Returns the new monotonic generation ID when the caller should actually allocate/prepare
     * the standby player, or `null` when preparation is redundant (already preparing/ready for the
     * exact same target) or blocked by an active transition or previous failure for that pair.
     */
    fun requestPrepare(
        outgoingMediaId: String,
        incomingMediaId: String,
        incomingQueueIndex: Int,
        isRemoteIncoming: Boolean,
        forceReplace: Boolean = false
    ): Long? {
        if (isActiveOverlap && !forceReplace) return null
        if (!forceReplace && isPreparedFor(incomingMediaId, incomingQueueIndex)) return null
        if (!forceReplace && isFailedFor(outgoingMediaId, incomingMediaId, incomingQueueIndex)) return null

        val key = "$outgoingMediaId->$incomingMediaId@$incomingQueueIndex"
        if (forceReplace && failedTransitionKey == key) {
            failedTransitionKey = null
        }

        val gen = ++generationCounter
        session = CrossfadeSession(
            generation = gen,
            outgoingMediaId = outgoingMediaId,
            incomingMediaId = incomingMediaId,
            incomingQueueIndex = incomingQueueIndex,
            isRemoteIncoming = isRemoteIncoming
        )
        state = CrossfadeState.PREPARING
        return gen
    }

    /**
     * Records that the standby deck finished buffering (`STATE_READY`) and refreshes its real
     * decoded duration so short incoming tracks are always scaled or skipped safely.
     */
    fun markPrepared(
        generation: Long,
        decodedIncomingDurationMs: Long
    ): Boolean {
        val current = session ?: return false
        if (current.generation != generation) return false
        if (state != CrossfadeState.PREPARING && state != CrossfadeState.READY) return false

        val safeIncomingDuration = decodedIncomingDurationMs.coerceAtLeast(0L)
        session = current.copy(incomingDurationMs = safeIncomingDuration)
        state = CrossfadeState.READY
        return true
    }

    /**
     * Records a preparation failure for [generation] so the transition monitor does not enter
     * an ExoPlayer create/release retry loop on corrupt or unreachable media.
     */
    fun markPrepareFailed(generation: Long): Boolean {
        val current = session ?: return false
        if (current.generation != generation) return false
        failedTransitionKey = current.transitionKey
        session = null
        state = CrossfadeState.FAILED
        return true
    }

    /**
     * Transitions a prepared session into active [CrossfadeState.CROSSFADING].
     *
     * Rejects stale generations, already-started transitions, and sub-minimum durations.
     */
    fun startCrossfade(
        generation: Long,
        effectiveDurationMs: Long,
        isManualTrigger: Boolean,
        nowRealtimeMs: Long
    ): CrossfadeSession? {
        val current = session ?: return null
        if (current.generation != generation) return null
        if (state != CrossfadeState.READY) return null
        if (effectiveDurationMs < TrackTransitionEngine.MIN_EFFECTIVE_CROSSFADE_MS) return null

        val started = current.copy(
            effectiveDurationMs = effectiveDurationMs,
            isManualTrigger = isManualTrigger,
            startRealtimeMs = nowRealtimeMs,
            pauseStartedRealtimeMs = 0L,
            pausedAccumulatedMs = 0L,
            bufferStallStartedRealtimeMs = 0L,
            lastElapsedMs = 0L,
            pauseReason = CrossfadeSession.PauseReason.NONE,
            lastProgress = 0f
        )
        session = started
        state = CrossfadeState.CROSSFADING
        return started
    }

    /**
     * Single-shot latch ensuring the incoming track is commanded to start playback from position 0
     * **exact once** per transition generation. Subsequent calls always return `false`.
     */
    fun consumeIncomingStart(generation: Long): Boolean {
        val current = session ?: return false
        if (current.generation != generation) return false
        if (current.incomingStarted) return false
        session = current.copy(incomingStarted = true)
        return true
    }

    /**
     * Advances the active transition against the real monotonic clock [nowRealtimeMs].
     *
     * - Automatically pauses/resumes the clock if the incoming deck stalls in `STATE_BUFFERING`
     *   so outgoing audio stays audible instead of dropping out prematurely.
     * - Uses un-clamped elapsed monotonic time so screen-off / CPU throttling never causes the
     *   fade curve to fall behind real audio playback.
     */
    fun tick(
        generation: Long,
        nowRealtimeMs: Long,
        outgoingIsPlaying: Boolean,
        incomingIsBuffering: Boolean,
        outgoingEnded: Boolean,
        masterVolume: Float
    ): CrossfadeTickResult? {
        val current = session ?: return null
        if (current.generation != generation) return null
        if (state != CrossfadeState.CROSSFADING && state != CrossfadeState.PAUSED) return null

        // If outgoing already ended naturally (e.g., Smart Silence trimmed tail or VBR duration
        // mismatch), immediately promote incoming at its live playback position — NEVER restart it.
        if (outgoingEnded) {
            val finalGains = TrackTransitionEngine.computeEqualPowerGains(1f, masterVolume)
            session = current.copy(lastProgress = 1f)
            return CrossfadeTickResult(
                progress = 1f,
                gains = finalGains,
                shouldComplete = true,
                isWaitingForBuffer = false,
                state = state
            )
        }

        // Hold clock cleanly on user pause or incoming buffer stall.
        if (!outgoingIsPlaying) {
            if (state != CrossfadeState.PAUSED || current.pauseReason != CrossfadeSession.PauseReason.USER_PAUSED) {
                val pauseAt = if (current.pauseStartedRealtimeMs > 0L) current.pauseStartedRealtimeMs else nowRealtimeMs
                session = current.copy(
                    pauseStartedRealtimeMs = pauseAt,
                    bufferStallStartedRealtimeMs = 0L,
                    pauseReason = CrossfadeSession.PauseReason.USER_PAUSED
                )
                state = CrossfadeState.PAUSED
            }
            val held = session ?: current
            return CrossfadeTickResult(
                progress = held.lastProgress,
                gains = TrackTransitionEngine.computeEqualPowerGains(held.lastProgress, masterVolume),
                shouldComplete = false,
                isWaitingForBuffer = false,
                bufferStallElapsedMs = 0L,
                state = state
            )
        }

        if (incomingIsBuffering) {
            val stallStart = if (current.pauseReason == CrossfadeSession.PauseReason.BUFFERING_STALL &&
                current.bufferStallStartedRealtimeMs > 0L
            ) {
                current.bufferStallStartedRealtimeMs
            } else {
                nowRealtimeMs
            }
            if (state != CrossfadeState.PAUSED ||
                current.pauseReason != CrossfadeSession.PauseReason.BUFFERING_STALL ||
                current.bufferStallStartedRealtimeMs != stallStart
            ) {
                val pauseAt = if (current.pauseStartedRealtimeMs > 0L) current.pauseStartedRealtimeMs else nowRealtimeMs
                session = current.copy(
                    pauseStartedRealtimeMs = pauseAt,
                    bufferStallStartedRealtimeMs = stallStart,
                    pauseReason = CrossfadeSession.PauseReason.BUFFERING_STALL
                )
                state = CrossfadeState.PAUSED
            }
            val held = session ?: current
            val stallElapsed = (nowRealtimeMs - stallStart).coerceAtLeast(0L)
            return CrossfadeTickResult(
                progress = held.lastProgress,
                gains = TrackTransitionEngine.computeEqualPowerGains(held.lastProgress, masterVolume),
                shouldComplete = false,
                isWaitingForBuffer = true,
                bufferStallElapsedMs = stallElapsed,
                state = state
            )
        }

        // Resume clock cleanly after either user pause or buffer recovery by anchoring
        // pausedAccumulatedMs to the exact held active elapsed time (lastElapsedMs).
        // This guarantees progress never jumps forward for the gap between the previous
        // active tick and the moment the pause/buffer stall was detected.
        val resumed = if (state == CrossfadeState.PAUSED) {
            val anchoredPausedMs = (nowRealtimeMs - current.startRealtimeMs - current.lastElapsedMs)
                .coerceAtLeast(current.pausedAccumulatedMs)
            val nextSession = current.copy(
                pauseStartedRealtimeMs = 0L,
                pausedAccumulatedMs = anchoredPausedMs,
                bufferStallStartedRealtimeMs = 0L,
                pauseReason = CrossfadeSession.PauseReason.NONE
            )
            session = nextSession
            state = CrossfadeState.CROSSFADING
            nextSession
        } else {
            current
        }

        val elapsedMs = (nowRealtimeMs - resumed.startRealtimeMs - resumed.pausedAccumulatedMs)
            .coerceAtLeast(0L)
        val duration = resumed.effectiveDurationMs.coerceAtLeast(1L)
        val progress = (elapsedMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        val gains = TrackTransitionEngine.computeEqualPowerGains(progress, masterVolume)

        session = resumed.copy(
            lastElapsedMs = elapsedMs,
            lastProgress = progress
        )
        return CrossfadeTickResult(
            progress = progress,
            gains = gains,
            shouldComplete = elapsedMs >= duration,
            isWaitingForBuffer = false,
            state = state
        )
    }

    /**
     * Explicit pause invoked by MediaSession / AudioFocus / user pause events.
     */
    fun pause(nowRealtimeMs: Long) {
        val current = session ?: return
        if (state == CrossfadeState.CROSSFADING) {
            session = current.copy(
                pauseStartedRealtimeMs = nowRealtimeMs,
                bufferStallStartedRealtimeMs = 0L,
                pauseReason = CrossfadeSession.PauseReason.USER_PAUSED
            )
            state = CrossfadeState.PAUSED
        } else if (state == CrossfadeState.PAUSED && current.pauseReason != CrossfadeSession.PauseReason.USER_PAUSED) {
            session = current.copy(
                bufferStallStartedRealtimeMs = 0L,
                pauseReason = CrossfadeSession.PauseReason.USER_PAUSED
            )
        }
    }

    /**
     * Explicit resume invoked when primary playback resumes.
     */
    fun resume(nowRealtimeMs: Long): CrossfadeSession? {
        val current = session ?: return null
        if (state != CrossfadeState.PAUSED) return null
        val anchoredPausedMs = (nowRealtimeMs - current.startRealtimeMs - current.lastElapsedMs)
            .coerceAtLeast(current.pausedAccumulatedMs)
        val resumed = current.copy(
            pauseStartedRealtimeMs = 0L,
            pausedAccumulatedMs = anchoredPausedMs,
            bufferStallStartedRealtimeMs = 0L,
            pauseReason = CrossfadeSession.PauseReason.NONE
        )
        session = resumed
        state = CrossfadeState.CROSSFADING
        return resumed
    }

    /**
     * Atomically claims promotion ownership so two triggers (e.g., animation loop and EOF listener)
     * can NEVER promote the same incoming deck twice.
     */
    fun beginComplete(generation: Long): CrossfadeSession? {
        val current = session ?: return null
        if (current.generation != generation) return null
        if (state != CrossfadeState.CROSSFADING && state != CrossfadeState.PAUSED) return null
        state = CrossfadeState.COMPLETING
        return current
    }

    /**
     * Marks promotion finished and resets cleanly back to [CrossfadeState.IDLE].
     */
    fun finishComplete(generation: Long) {
        if (session?.generation == generation || state == CrossfadeState.COMPLETING) {
            session = null
            state = CrossfadeState.IDLE
            failedTransitionKey = null
        }
    }

    /**
     * Cancels any active or prepared transition and advances [currentGeneration] so all in-flight
     * coroutines and listener callbacks from previous transitions become no-ops.
     */
    fun cancel(clearFailure: Boolean = false) {
        generationCounter++
        session = null
        state = CrossfadeState.IDLE
        if (clearFailure) {
            failedTransitionKey = null
        }
    }

    /**
     * Reconciles an active/prepared transition against a live queue mutation (add/remove/move).
     * Never silently drops queued tracks or promotes against a stale index.
     */
    fun onQueueChanged(queueMediaIds: List<String>, preferredNextIndex: Int? = null): CrossfadeQueueAction {
        val current = session ?: return CrossfadeQueueAction.None
        if (state == CrossfadeState.IDLE || state == CrossfadeState.FAILED) {
            return CrossfadeQueueAction.None
        }

        val resolvedIndex = when {
            current.incomingQueueIndex in queueMediaIds.indices &&
                queueMediaIds[current.incomingQueueIndex] == current.incomingMediaId -> current.incomingQueueIndex
            preferredNextIndex != null &&
                preferredNextIndex in queueMediaIds.indices &&
                queueMediaIds[preferredNextIndex] == current.incomingMediaId -> preferredNextIndex
            else -> queueMediaIds.indexOfFirst { it == current.incomingMediaId }
        }

        if (resolvedIndex < 0) {
            return if (isActiveOverlap) {
                CrossfadeQueueAction.IncomingRemovedDuringActiveFade
            } else {
                CrossfadeQueueAction.CancelStandby
            }
        }

        if (resolvedIndex != current.incomingQueueIndex) {
            session = current.copy(incomingQueueIndex = resolvedIndex)
            return CrossfadeQueueAction.UpdateIncomingIndex(resolvedIndex)
        }
        return CrossfadeQueueAction.None
    }
}
