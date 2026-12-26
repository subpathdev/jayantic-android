package de.subpath.jayantic.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A [TurnLog] that screens can watch. */
interface ObservableTurnLog : TurnLog {
    /** Newest first. */
    val results: StateFlow<List<TurnResult>>
}

/** Creates a log that keeps the newest [capacity] results in memory. */
fun newInMemoryTurnLog(capacity: Int): ObservableTurnLog {
    require(capacity > 0) { "capacity must be positive" }
    return InMemoryTurnLog(capacity)
}

private class InMemoryTurnLog(private val capacity: Int) : ObservableTurnLog {
    private val state = MutableStateFlow<List<TurnResult>>(emptyList())

    override val results: StateFlow<List<TurnResult>> = state.asStateFlow()

    override fun append(result: TurnResult) {
        state.update { (listOf(result) + it).take(capacity) }
    }

    override fun recent(): List<TurnResult> = state.value
}
