package de.subpath.jayantic.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Runs voice turns on a scope that outlives any screen, so a turn started from the car screen
 * or the phone service isn't cancelled when the screen goes away. One turn at a time.
 */
interface TurnRunner {
    /**
     * Starts a turn and returns its job, or null if one is still running (nothing is started
     * then). [onResult] gets the result when the turn ended; it isn't called if the job was cancelled.
     */
    fun start(trigger: Trigger, requestedAt: Instant, microphone: Microphone, onResult: (TurnResult) -> Unit): Job?
}

/** Creates a [TurnRunner] that runs [turn] in [scope]. */
fun newTurnRunner(turn: VoiceTurn, scope: CoroutineScope): TurnRunner = ScopedTurnRunner(turn, scope)

private class ScopedTurnRunner(private val turn: VoiceTurn, private val scope: CoroutineScope) : TurnRunner {
    private var current: Job? = null

    @Synchronized
    override fun start(
        trigger: Trigger,
        requestedAt: Instant,
        microphone: Microphone,
        onResult: (TurnResult) -> Unit,
    ): Job? {
        if (current?.isActive == true) return null
        return scope.launch { onResult(turn.run(trigger, requestedAt, microphone)) }.also { current = it }
    }
}
