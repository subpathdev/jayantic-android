package de.subpath.jayantic.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

class SpeechDetectorTest {
    private fun SpeechDetector.feedAll(frames: List<ShortArray>) = frames.map(::feed)

    @Test
    fun `silence stays silence`() {
        val d = newSpeechDetector()
        assertTrue(d.feedAll(Frames.quiet(50)).all { it == Detection.Silence })
        assertFalse(d.inSpeech)
    }

    @Test
    fun `speech starts after the onset and brings the pre-roll`() {
        val d = newSpeechDetector()
        d.feedAll(Frames.quiet(40))
        val results = d.feedAll(Frames.loud(5))
        assertTrue(results.take(4).all { it == Detection.Silence })
        val started = results[4] as Detection.Started
        // 300 ms of pre-roll (15 frames) plus the 6 frame onset window
        assertEquals(21, started.frames.size)
        assertTrue(d.inSpeech)
    }

    @Test
    fun `barge-in needs the longer onset`() {
        val d = newSpeechDetector()
        d.feedAll(Frames.quiet(10))
        d.bargeIn(true)
        val results = d.feedAll(Frames.loud(12))
        assertTrue(results.take(11).all { it == Detection.Silence })
        assertTrue(results[11] is Detection.Started)
    }

    @Test
    fun `speech chopped by the echo canceller still counts as barge-in`() {
        val d = newSpeechDetector()
        d.feedAll(Frames.quiet(10))
        d.bargeIn(true)
        // 4 voiced, 1 quiet, repeated: never 12 in a row, but 12 voiced within 15 frames
        val chopped = List(4) { Frames.loud(4) + Frames.quiet(1) }.flatten()
        assertTrue(d.feedAll(chopped).any { it is Detection.Started })
    }

    @Test
    fun `a cough shorter than the barge-in onset is ignored`() {
        val d = newSpeechDetector()
        d.feedAll(Frames.quiet(10))
        d.bargeIn(true)
        val results = d.feedAll(Frames.loud(8) + Frames.quiet(5) + Frames.loud(8))
        assertTrue(results.all { it == Detection.Silence })
    }

    @Test
    fun `utterance ends after the hangover and reports it`() {
        val d = newSpeechDetector()
        d.feedAll(Frames.quiet(10))
        d.feedAll(Frames.loud(30))
        val results = d.feedAll(Frames.quiet(25))
        assertTrue(results.take(24).all { it == Detection.Speech })
        val ended = results[24] as Detection.Ended
        assertEquals(Duration.ofMillis(500), ended.quiet)
        assertFalse(d.inSpeech)
    }

    @Test
    fun `too short speech is dropped`() {
        val d = newSpeechDetector()
        d.feedAll(Frames.quiet(10))
        d.feedAll(Frames.loud(6))
        val results = d.feedAll(Frames.quiet(25))
        assertEquals(Detection.Dropped, results.last())
    }

    @Test
    fun `a very long utterance is ended`() {
        val d = newSpeechDetector()
        d.feedAll(Frames.quiet(10))
        val results = d.feedAll(Frames.loud(1_600))
        assertTrue(results.any { it is Detection.Ended })
    }

    @Test
    fun `steady noise raises the bar so it is not speech`() {
        val d = newSpeechDetector()
        val noise = ShortArray(Frames.SIZE) { if (it % 2 == 0) 40 else -40 } // -58 dBFS, under the floor
        assertTrue(d.feedAll(List(100) { noise }).all { it == Detection.Silence })
    }
}
