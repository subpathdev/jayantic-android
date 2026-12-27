package de.subpath.jayantic.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Runs voice turns on a scope that outlives any screen, so a turn started from the car screen
 * or the phone service isn't cancelled when the screen goes away. One turn at a time, and none
 * while something else holds the microphone.
 */
interface TurnRunner {
    /**
     * Starts a turn and returns its job, or null if one is still running or the microphone is
     * taken (nothing is started then). [onResult] gets the result when the turn ended; it isn't called if the job was cancelled.
     */
    fun start(trigger: Trigger, requestedAt: Instant, microphone: Microphone, onResult: (TurnResult) -> Unit): Job?

    /** Cancels the running turn, if any, and returns once it has let go of the microphone. */
    suspend fun stop()
}

/** Creates a [TurnRunner] that runs [turn] in [scope] unless [microphoneTaken] says otherwise. */
fun newTurnRunner(turn: VoiceTurn, scope: CoroutineScope, microphoneTaken: () -> Boolean = { false }): TurnRunner =
    ScopedTurnRunner(turn, scope, microphoneTaken)

private class ScopedTurnRunner(
    private val turn: VoiceTurn,
    private val scope: CoroutineScope,
    private val microphoneTaken: () -> Boolean,
) : TurnRunner {
    private var current: Job? = null

    @Synchronized
    override fun start(
        trigger: Trigger,
        requestedAt: Instant,
        microphone: Microphone,
        onResult: (TurnResult) -> Unit,
    ): Job? {
        if (current?.isActive == true || microphoneTaken()) return null
        return scope.launch { onResult(turn.run(trigger, requestedAt, microphone)) }.also { current = it }
    }

    override suspend fun stop() {
        synchronized(this) { current }?.cancelAndJoin()
    }
}
