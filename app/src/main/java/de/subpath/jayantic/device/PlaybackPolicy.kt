package de.subpath.jayantic.device

/** What happened to our audio focus, in the app's words. */
internal enum class FocusChange {
    /** Focus is ours (again). */
    GAINED,

    /** Someone took it for good (a call, another assistant, music). */
    LOST,

    /** Someone took it for a moment and may give it back. */
    LOST_FOR_NOW,

    /** Another app wants to play quietly over us; the system ducks us, nothing to do. */
    DUCK,
}

/**
 * Decides what playback does when the audio focus changes: pause while focus is gone for a
 * moment, resume when it returns, give up when it is gone for good. Plain state, no Android.
 */
internal class FocusPolicy {
    @Volatile
    var paused = false
        private set
    @Volatile
    var lost = false
        private set

    /** Applies [change]; returns what the track should do now. */
    fun onChange(change: FocusChange): TrackAction = when (change) {
        FocusChange.GAINED -> if (paused && !lost) {
            paused = false
            TrackAction.RESUME
        } else {
            TrackAction.NONE
        }
        FocusChange.LOST -> {
            lost = true
            paused = true
            TrackAction.PAUSE
        }
        FocusChange.LOST_FOR_NOW -> if (paused) {
            TrackAction.NONE
        } else {
            paused = true
            TrackAction.PAUSE
        }
        FocusChange.DUCK -> TrackAction.NONE
    }
}

internal enum class TrackAction { NONE, PAUSE, RESUME }

/**
 * Notices a track whose play position stopped moving (the output went away), so waiting for
 * it to finish can't hang a turn. Plain counter, no Android.
 */
internal class StallWatch(private val pollMs: Long, private val stallMs: Long) {
    private var last = -1L
    private var still = 0

    /** Reports the play position after each poll; returns true once it hasn't moved for [stallMs]. */
    fun stalled(position: Long): Boolean {
        still = if (position == last) still + 1 else 0
        last = position
        return still * pollMs >= stallMs
    }
}
