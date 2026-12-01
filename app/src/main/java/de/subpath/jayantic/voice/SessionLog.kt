package de.subpath.jayantic.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A [SessionLog] that screens can watch. */
interface ObservableSessionLog : SessionLog {
    /** Newest first. */
    val results: StateFlow<List<SessionResult>>
}

/** Creates a log that keeps the newest [capacity] results in memory. */
fun newInMemorySessionLog(capacity: Int): ObservableSessionLog {
    require(capacity > 0) { "capacity must be positive" }
    return InMemorySessionLog(capacity)
}

private class InMemorySessionLog(private val capacity: Int) : ObservableSessionLog {
    private val state = MutableStateFlow<List<SessionResult>>(emptyList())

    override val results: StateFlow<List<SessionResult>> = state.asStateFlow()

    override fun append(result: SessionResult) {
        state.update { (listOf(result) + it).take(capacity) }
    }

    override fun recent(): List<SessionResult> = state.value
}
