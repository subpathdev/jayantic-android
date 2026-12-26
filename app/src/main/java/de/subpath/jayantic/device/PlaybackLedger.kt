package de.subpath.jayantic.device

import de.subpath.jayantic.call.TurnId
import java.time.Duration

/**
 * Counts how much audio of each turn went into the speaker and how much of it the speaker has
 * played, from the play head position. This is what `played_ms` of an `interrupt` is made of.
 * Plain state, no Android; the caller serialises access.
 *
 * Frames are counted on one track at a time; [newTrack] closes the old one (taken as played in
 * full, because the caller drains it first).
 */
internal class PlaybackLedger {
    private class Segment(val turn: TurnId, val start: Long, var frames: Long)

    private var rate = 0
    private var written = 0L
    private val segments = ArrayList<Segment>()
    private val carriedMs = HashMap<TurnId, Long>()
    private var latest: TurnId? = null

    /** A new track at [hz] starts counting from zero. */
    fun newTrack(hz: Int) {
        for (s in segments) carriedMs.merge(s.turn, ms(s.frames), Long::plus)
        segments.clear()
        written = 0
        rate = hz
    }

    /** [frames] more frames of [turn] were handed to the track. */
    fun onWrite(turn: TurnId, frames: Int) {
        latest = turn
        val last = segments.lastOrNull()
        if (last != null && last.turn == turn) {
            last.frames += frames
        } else {
            segments += Segment(turn, written, frames.toLong())
        }
        written += frames
    }

    /** Frames handed over and not played yet, given the play head position [head]. */
    fun pending(head: Long): Long = (written - head).coerceAtLeast(0)

    /** How much of [turn] has been played, given the play head position [head]. */
    fun played(turn: TurnId, head: Long): Duration {
        var total = carriedMs[turn] ?: 0L
        for (s in segments) {
            if (s.turn == turn) total += ms((head - s.start).coerceIn(0, s.frames))
        }
        return Duration.ofMillis(total)
    }

    /** What the newest turn has played at [head]; forgets everything, as the track was flushed. */
    fun stop(head: Long): Duration {
        val turn = latest
        val result = if (turn == null) Duration.ZERO else played(turn, head)
        segments.clear()
        carriedMs.clear()
        written = 0
        latest = null
        return result
    }

    private fun ms(frames: Long): Long = if (rate == 0) 0 else frames * 1000 / rate
}
