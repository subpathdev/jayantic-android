package de.subpath.jayantic.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Duration

class EndpointerTest {
    private val rate = SampleRate.of(16_000)
    private val frame = 1_600 // 100 ms
    private val rules = Endpointing(
        minSpeechLevel = Level.of(0.02),
        noiseMargin = 1.0,
        silenceToStop = Duration.ofMillis(500),
        noSpeechTimeout = Duration.ofSeconds(1),
        maxLength = Duration.ofSeconds(2),
    )

    private class Case(val name: String, val levels: List<Double>, val end: Endpoint, val frames: Int)

    private val loud = 0.1
    private val quiet = 0.005

    private val cases = listOf(
        Case("speech then silence", List(3) { loud } + List(10) { quiet }, Endpoint.END_OF_SPEECH, 8),
        Case("silence only", List(20) { quiet }, Endpoint.NO_SPEECH, 10),
        Case("speech never stops", List(30) { loud }, Endpoint.MAX_LENGTH, 20),
        Case("a short pause doesn't end it", List(2) { loud } + List(3) { quiet } + List(2) { loud } + List(10) { quiet }, Endpoint.END_OF_SPEECH, 12),
        Case("speech starting late still counts", List(9) { quiet } + List(2) { loud } + List(10) { quiet }, Endpoint.END_OF_SPEECH, 16),
        Case("level exactly at the threshold is speech", List(1) { 0.02 } + List(10) { quiet }, Endpoint.END_OF_SPEECH, 6),
    )

    @Test
    fun `decides when the user stopped speaking`() {
        for (case in cases) {
            val endpointer = Endpointer(rules, rate)
            var frames = 0
            var end = Endpoint.CONTINUE
            for (level in case.levels) {
                frames++
                end = endpointer.feed(frame, Level.of(level))
                if (end != Endpoint.CONTINUE) break
            }
            assertEquals(case.name, case.end, end)
            assertEquals(case.name, case.frames, frames)
        }
    }

    @Test
    fun `rejects inconsistent settings`() {
        assertThrows(IllegalArgumentException::class.java) { Endpointing(minSpeechLevel = Level.SILENCE) }
        assertThrows(IllegalArgumentException::class.java) { Endpointing(noiseMargin = 0.5) }
        assertThrows(IllegalArgumentException::class.java) { Endpointing(silenceToStop = Duration.ZERO) }
        assertThrows(IllegalArgumentException::class.java) {
            Endpointing(noSpeechTimeout = Duration.ofSeconds(10), maxLength = Duration.ofSeconds(5))
        }
    }

    @Test
    fun `steady noise above the fixed level doesn't keep the recording open`() {
        // Car noise at 0.05 is above the 0.02 bar; with adaptation the speech has to rise above it.
        val adaptive = Endpointing(
            silenceToStop = Duration.ofMillis(500),
            noSpeechTimeout = Duration.ofSeconds(1),
            maxLength = Duration.ofSeconds(5),
        )
        val noisy = 0.05
        val speech = 0.3
        val endpointer = Endpointer(adaptive, rate)
        var end = Endpoint.CONTINUE
        val levels = List(6) { noisy } + List(3) { speech } + List(60) { noisy }
        var frames = 0
        for (level in levels) {
            frames++
            end = endpointer.feed(frame, Level.of(level))
            if (end != Endpoint.CONTINUE) break
        }
        assertEquals(Endpoint.END_OF_SPEECH, end)
        assertEquals(14, frames)

        // The fixed bar never sees silence in the same noise.
        val fixed = Endpointer(
            Endpointing(
                noiseMargin = 1.0,
                silenceToStop = Duration.ofMillis(500),
                noSpeechTimeout = Duration.ofSeconds(1),
                maxLength = Duration.ofSeconds(5),
            ),
            rate,
        )
        var fixedEnd = Endpoint.CONTINUE
        for (level in levels) {
            fixedEnd = fixed.feed(frame, Level.of(level))
            if (fixedEnd != Endpoint.CONTINUE) break
        }
        assertEquals(Endpoint.MAX_LENGTH, fixedEnd)
    }

    @Test
    fun `noise alone is no speech`() {
        val endpointer = Endpointer(Endpointing(noSpeechTimeout = Duration.ofSeconds(1)), rate)
        var end = Endpoint.CONTINUE
        repeat(10) { end = endpointer.feed(frame, Level.of(0.05)) }
        assertEquals(Endpoint.NO_SPEECH, end)
    }

    @Test
    fun `levels are checked`() {
        assertThrows(IllegalArgumentException::class.java) { Level.of(1.5) }
        assertThrows(IllegalArgumentException::class.java) { Level.of(-0.1) }
    }
}
