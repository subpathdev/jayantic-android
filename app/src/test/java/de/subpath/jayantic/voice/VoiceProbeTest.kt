package de.subpath.jayantic.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val RATE = 1_000
private val T0: Instant = Instant.parse("2026-11-29T10:00:00Z")

/** A clock that moves forward by [step] on every read. */
private class StepClock(private var now: Instant, private val step: Duration) : Clock {
    override fun now(): Instant = now.also { now = now.plus(step) }
}

/** Plays back [chunks]; then repeats the last one. A chunk of null means "read error". */
private class FakeMicrophone(
    private val chunks: List<ShortArray?>,
    private val failOpen: Boolean = false,
    private val onRead: () -> Unit = {},
) : Microphone {
    override val name = "fake"
    var closed = false

    override fun open(): MicrophoneStream {
        if (failOpen) throw MicrophoneUnavailableException("denied")
        return object : MicrophoneStream {
            private var i = 0

            override fun read(buffer: ShortArray): Int {
                onRead()
                val chunk = chunks[minOf(i++, chunks.lastIndex)] ?: return -3
                chunk.copyInto(buffer, endIndex = minOf(chunk.size, buffer.size))
                return minOf(chunk.size, buffer.size)
            }

            override fun close() {
                closed = true
            }
        }
    }
}

private fun probe(locked: Boolean = false, log: SessionLog = newInMemorySessionLog(10)) = newVoiceProbe(
    lockState = { locked },
    log = log,
    clock = StepClock(T0.plusMillis(200), Duration.ofMillis(10)),
    length = Duration.ofSeconds(1),
    sampleRate = RATE,
)

class VoiceProbeTest {
    private data class Case(
        val name: String,
        val mic: FakeMicrophone,
        val outcome: Outcome,
        val samples: Long,
        val peak: Double,
        val error: String?,
        val closed: Boolean = true,
    )

    @Test
    fun outcomes() {
        val loud = ShortArray(100) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        val cases = listOf(
            Case("sound", FakeMicrophone(listOf(loud)), Outcome.RECORDED, 1_000, 1.0, null),
            Case("only zeros", FakeMicrophone(listOf(ShortArray(100))), Outcome.SILENCED, 1_000, 0.0, null),
            Case("open refused", FakeMicrophone(emptyList(), failOpen = true), Outcome.FAILED, 0, 0.0, "denied", closed = false),
            Case(
                "read error",
                FakeMicrophone(listOf(loud, null)),
                Outcome.FAILED,
                100,
                1.0,
                "read failed with code -3",
            ),
        )
        for (c in cases) {
            val r = probe().run(Trigger.PHONE_BUTTON, T0, c.mic)
            assertEquals(c.name, c.outcome, r.outcome)
            assertEquals(c.name, c.samples, r.samples)
            assertEquals(c.name, c.peak, r.peak, 1e-9)
            assertEquals(c.name, c.error, r.error)
            assertEquals(c.name, c.closed, c.mic.closed)
        }
    }

    @Test
    fun timings() {
        val r = probe(locked = true).run(Trigger.CAR_SCREEN, T0, FakeMicrophone(listOf(ShortArray(100) { 1 })))
        assertEquals(true, r.lockedAtStart)
        assertEquals(Trigger.CAR_SCREEN, r.trigger)
        assertEquals(Duration.ofMillis(200), r.startLatency)
        assertEquals(Duration.ofMillis(10), r.firstSampleLatency)
        assertEquals(Duration.ofSeconds(1), r.recorded)
    }

    @Test
    fun noFirstSampleWhenOpenFails() {
        val r = probe().run(Trigger.PHONE_BUTTON, T0, FakeMicrophone(emptyList(), failOpen = true))
        assertNull(r.firstSampleLatency)
    }

    @Test
    fun secondSessionIsBusyWhileOneRuns() {
        val log = newInMemorySessionLog(10)
        val p = probe(log = log)
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = FakeMicrophone(listOf(ShortArray(100) { 1 }), onRead = {
            reading.countDown()
            release.await(5, TimeUnit.SECONDS)
        })
        val first = thread { p.run(Trigger.PHONE_BUTTON, T0, slow) }
        reading.await(5, TimeUnit.SECONDS)
        val second = p.run(Trigger.CAR_SCREEN, T0, FakeMicrophone(listOf(ShortArray(100))))
        release.countDown()
        first.join()

        assertEquals(Outcome.BUSY, second.outcome)
        assertEquals(listOf(Outcome.RECORDED, Outcome.BUSY), log.recent().map { it.outcome })
    }

    @Test
    fun rejectsBadConfig() {
        assertThrows(IllegalArgumentException::class.java) {
            newVoiceProbe({ false }, newInMemorySessionLog(1), { T0 }, Duration.ZERO, RATE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            newVoiceProbe({ false }, newInMemorySessionLog(1), { T0 }, Duration.ofSeconds(1), 0)
        }
    }
}

class SessionLogTest {
    @Test
    fun keepsNewestFirstUpToCapacity() {
        val log = newInMemorySessionLog(2)
        val p = probe(log = log)
        for (t in listOf(Trigger.PHONE_BUTTON, Trigger.CAR_SCREEN, Trigger.PHONE_BUTTON)) {
            p.run(t, T0, FakeMicrophone(listOf(ShortArray(100))))
        }
        assertEquals(listOf(Trigger.PHONE_BUTTON, Trigger.CAR_SCREEN), log.recent().map { it.trigger })
        assertEquals(log.recent(), log.results.value)
    }
}
