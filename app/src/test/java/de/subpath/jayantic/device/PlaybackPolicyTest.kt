package de.subpath.jayantic.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPolicyTest {
    @Test
    fun `pauses for a short loss and resumes when focus returns`() {
        val focus = FocusPolicy()
        assertEquals(TrackAction.PAUSE, focus.onChange(FocusChange.LOST_FOR_NOW))
        assertTrue(focus.paused)
        assertEquals(TrackAction.NONE, focus.onChange(FocusChange.LOST_FOR_NOW))
        assertEquals(TrackAction.RESUME, focus.onChange(FocusChange.GAINED))
        assertFalse(focus.paused)
        assertFalse(focus.lost)
    }

    @Test
    fun `a permanent loss pauses and never resumes`() {
        val focus = FocusPolicy()
        assertEquals(TrackAction.PAUSE, focus.onChange(FocusChange.LOST))
        assertTrue(focus.lost)
        assertEquals(TrackAction.NONE, focus.onChange(FocusChange.GAINED))
        assertTrue(focus.lost)
    }

    @Test
    fun `ducking and gaining without a loss do nothing`() {
        val focus = FocusPolicy()
        assertEquals(TrackAction.NONE, focus.onChange(FocusChange.DUCK))
        assertEquals(TrackAction.NONE, focus.onChange(FocusChange.GAINED))
        assertFalse(focus.paused)
    }

    @Test
    fun `a stalled track is noticed after the limit`() {
        val watch = StallWatch(pollMs = 20, stallMs = 100)
        assertFalse(watch.stalled(0))
        repeat(4) { assertFalse(watch.stalled(0)) }
        assertTrue(watch.stalled(0))
    }

    @Test
    fun `a moving track is never stalled`() {
        val watch = StallWatch(pollMs = 20, stallMs = 100)
        for (position in 0L..50L) assertFalse(watch.stalled(position))
    }

    @Test
    fun `movement resets the stall count`() {
        val watch = StallWatch(pollMs = 20, stallMs = 100)
        repeat(5) { watch.stalled(7) }
        assertFalse(watch.stalled(8))
        assertFalse(watch.stalled(8))
    }
}
